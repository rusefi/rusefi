package com.rusefi.io.tcp;

import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.config.generated.Integration;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.LinkManager;
import com.rusefi.io.commands.GetOutputsCommand;
import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Opt-in read-only bench check. Never runs in the ordinary unit-test suite.
 * Set RUSEFI_BENCH_PORT only after verifying the target and exclusive ownership of the port.
 */
class LocalReadOnlyEcuHardwareTest {
    @Test
    void twoConnectionsShareOneUaefiProPort() throws Exception {
        String port = System.getenv("RUSEFI_BENCH_PORT");
        assumeTrue(port != null && !port.isEmpty(), "Requires an explicitly identified bench port");

        LinkManager owner = new LinkManager().setNeedPullData(false);
        LinkManager operator = new LinkManager().setNeedPullData(false).setNotifyGlobalStatusOnClose(false);
        try {
            BinaryProtocol ecu = connect(owner, port);
            assertTrue(ecu.signature.toLowerCase(Locale.ROOT).contains("uaefi"),
                "Unexpected ECU: " + ecu.signature);
            assertNotNull(ecu.getControllerConfiguration());
            System.out.println("Bench ECU signature: " + ecu.signature);

            try (LocalReadOnlyEcuServer support = new LocalReadOnlyEcuServer(owner, 0)) {
                BinaryProtocol remote = connect(operator, "127.0.0.1:" + support.getLocalPort());
                assertEquals(ecu.signature, remote.signature);
                assertArrayEquals(ecu.getControllerConfiguration().getContent(),
                    remote.getControllerConfiguration().getContent());

                byte[] localOutputs = owner.COMMUNICATION_EXECUTOR.submit(() ->
                    ecu.executeCommand(Integration.TS_OUTPUT_COMMAND,
                        GetOutputsCommand.createRequest(0, 4, ecu.getWireByteOrder()),
                        "bench local outputs")).get(10, TimeUnit.SECONDS);
                byte[] remoteOutputs = operator.COMMUNICATION_EXECUTOR.submit(() ->
                    remote.executeCommand(Integration.TS_OUTPUT_COMMAND,
                        GetOutputsCommand.createRequest(0, 4, remote.getWireByteOrder()),
                        "bench remote outputs")).get(10, TimeUnit.SECONDS);
                assertNotNull(localOutputs);
                assertNotNull(remoteOutputs);
                assertEquals(5, localOutputs.length);
                assertEquals(5, remoteOutputs.length);
                assertEquals(Integration.TS_RESPONSE_OK, remoteOutputs[0]);

                operator.close();
                assertFalse(ecu.isClosed(), "remote detach must leave the owner's ECU port open");
                LinkManager reattached = new LinkManager().setNeedPullData(false)
                    .setNotifyGlobalStatusOnClose(false);
                try {
                    assertEquals(ecu.signature,
                        connect(reattached, "127.0.0.1:" + support.getLocalPort()).signature);
                    assertFalse(ecu.isClosed());
                } finally {
                    reattached.close();
                }
            }
        } finally {
            operator.close();
            owner.close();
        }
    }

    private static BinaryProtocol connect(LinkManager manager, String port) throws Exception {
        CountDownLatch finished = new CountDownLatch(1);
        AtomicReference<String> failure = new AtomicReference<>();
        manager.startAndConnect(port, new ConnectionStatusLogic.Listener() {
            @Override
            public void onConnectionStatus(boolean isConnected) { }

            @Override
            public void onConnectionEstablished() {
                finished.countDown();
            }

            @Override
            public void onConnectionFailed(String reason) {
                failure.set(reason);
                finished.countDown();
            }
        });
        assertTrue(finished.await(60, TimeUnit.SECONDS), "Timed out connecting to " + port);
        assertNull(failure.get(), "Cannot connect to " + port);
        return assertDoesNotThrow(() -> java.util.Objects.requireNonNull(manager.getBinaryProtocol()));
    }
}
