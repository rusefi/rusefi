package com.rusefi.io.tcp;

import com.rusefi.Listener;
import com.rusefi.TestHelper;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.IniFileProvider;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.LinkManager;
import com.rusefi.proxy.MockIniFileProvider;
import org.junit.jupiter.api.Test;

import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static com.rusefi.config.generated.VariableRegistryValues.TS_SIGNATURE;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Opt-in local workerd check: no Cloudflare account, Internet relay, or physical ECU. */
class LocalSupportRelayIntegrationTest {
    @Test
    void ownerTunnelStaysAvailableWhileWaitingForOperator() throws Exception {
        String backendUrl = System.getenv("RUSEFI_LOCAL_RELAY_URL");
        assumeTrue(backendUrl != null && !backendUrl.isEmpty());
        IniFileProvider previous = BinaryProtocol.iniFileProvider;
        MockIniFileProvider.install();
        LinkManager owner = new LinkManager().setNeedPullData(false);
        try (TestHelper.VirtualController ecu = TestHelper.createVirtualController(
                 TestHelper.prepareImage(0), 0, Listener.empty(), new BinaryProtocolServer.Context() {
                     @Override
                     public int getTimeout() {
                         return 30_000;
                     }
                 })) {
            try {
                BinaryProtocol usbSide = connect(owner, "127.0.0.1:" + ecu.getPort());
                try (LocalReadOnlyEcuServer localSupport = new LocalReadOnlyEcuServer(owner, 0)) {
                    URI backend = URI.create(backendUrl);
                    LocalSupportRelaySession session = LocalSupportRelaySession.create(backend);
                    CountDownLatch ended = new CountDownLatch(1);
                    try (LocalSupportRelayOwner ignored = new LocalSupportRelayOwner(
                             LocalSupportRelaySession.socketUri(backend, session.getCode(), "owner"),
                             session.getOwnerSecret(), localSupport.getLocalPort(),
                             status -> {
                                 if (status.startsWith("owner-relay-ended")) {
                                     ended.countDown();
                                 }
                             })) {
                        // Same idle interval as the passing bad-behavior characterization.
                        assertFalse(ended.await(12, TimeUnit.SECONDS), "idle owner must stay available");
                        assertFalse(usbSide.isClosed(), "owner ECU link must remain open");
                    }
                }
            } finally {
                owner.close();
            }
        } finally {
            BinaryProtocol.iniFileProvider = previous;
        }
    }

    @Test
    void twoConsoleConnectionsShareOneSimulatedEcuThroughLocalWorker() throws Exception {
        String backendUrl = System.getenv("RUSEFI_LOCAL_RELAY_URL");
        assumeTrue(backendUrl != null && !backendUrl.isEmpty(),
            "Start wrangler dev --local, then set RUSEFI_LOCAL_RELAY_URL=http://localhost:<port>");
        URI backend = URI.create(backendUrl);
        IniFileProvider previous = BinaryProtocol.iniFileProvider;
        MockIniFileProvider.install();
        LinkManager owner = new LinkManager().setNeedPullData(false);
        try (TestHelper.VirtualController ecu = TestHelper.createVirtualController(
                 TestHelper.prepareImage(0), 0, Listener.empty(), new BinaryProtocolServer.Context() {
                     @Override
                     public int getTimeout() {
                         return 30_000;
                     }
                 })) {
            try {
                BinaryProtocol usbSide = connect(owner, "127.0.0.1:" + ecu.getPort());
                assertEquals(TS_SIGNATURE, usbSide.signature);
                try (LocalReadOnlyEcuServer localSupport = new LocalReadOnlyEcuServer(owner, 0);
                     ServerSocket operatorListener = LocalSupportRelayTunnel.listenForOperator(0)) {
                    LocalSupportRelaySession session = LocalSupportRelaySession.create(backend);
                    CountDownLatch detached = new CountDownLatch(1);
                    CountDownLatch ownerReconnected = new CountDownLatch(1);
                    CountDownLatch ownerReconnectedAgain = new CountDownLatch(1);
                    java.util.concurrent.atomic.AtomicInteger reconnects = new java.util.concurrent.atomic.AtomicInteger();
                    try (LocalSupportRelayOwner ownerTunnel = new LocalSupportRelayOwner(
                            LocalSupportRelaySession.socketUri(backend, session.getCode(), "owner"),
                            session.getOwnerSecret(), localSupport.getLocalPort(),
                            status -> {
                                if (status.contains("\"peerConnected\":false")) {
                                    detached.countDown();
                                }
                                if ("owner-relay-reconnected".equals(status)) {
                                    if (reconnects.incrementAndGet() == 1) {
                                        ownerReconnected.countDown();
                                    } else {
                                        ownerReconnectedAgain.countDown();
                                    }
                                }
                            })) {
                        char[] wrong = new char[]{'B', 'B', 'B', '-', 'B', 'B', 'B'};
                        try (ServerSocket denied = LocalSupportRelayTunnel.listenForOperator(0);
                             Socket probe = new Socket("127.0.0.1", denied.getLocalPort());
                             Socket accepted = denied.accept()) {
                            assertThrows(java.io.IOException.class, () -> LocalSupportRelayTunnel.connectOperator(
                                LocalSupportRelaySession.socketUri(backend, session.getCode(), "operator"),
                                new String(wrong), accepted, ignored -> {}));
                        }
                        Thread.sleep(12_000); // the operator may join after the owner's idle packet timeout
                        attach(backend, session, operatorListener, usbSide);
                        assertTrue(detached.await(5, TimeUnit.SECONDS), "owner must see remote detach");
                        assertTrue(ownerReconnected.await(5, TimeUnit.SECONDS), "owner must rotate its local stream");
                        assertFalse(usbSide.isClosed(), "remote detach must not close the owner");
                        attach(backend, session, operatorListener, usbSide);
                        assertTrue(ownerReconnectedAgain.await(5, TimeUnit.SECONDS));
                        assertTrue(ownerTunnel.revokeAndAwait(5, TimeUnit.SECONDS));
                    }
                }
            } finally {
                owner.close();
            }
        } finally {
            BinaryProtocol.iniFileProvider = previous;
        }
    }

    private static void attach(URI backend, LocalSupportRelaySession session,
                               ServerSocket operatorListener, BinaryProtocol ownerProtocol) throws Exception {
        LinkManager operator = new LinkManager().setNeedPullData(false)
            .setNotifyGlobalStatusOnClose(false);
        CompletableFuture<LocalSupportRelayTunnel> operatorTunnel = CompletableFuture.supplyAsync(() -> {
            try {
                Socket socket = operatorListener.accept();
                return LocalSupportRelayTunnel.connectOperator(
                    LocalSupportRelaySession.socketUri(backend, session.getCode(), "operator"),
                    session.getPassword().toLowerCase(Locale.ROOT), socket, ignored -> {});
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        try {
            BinaryProtocol remote = connect(operator,
                "127.0.0.1:" + operatorListener.getLocalPort());
            assertEquals(ownerProtocol.signature, remote.signature);
            assertArrayEquals(ownerProtocol.getControllerConfiguration().getContent(),
                remote.getControllerConfiguration().getContent());
            assertFalse(ownerProtocol.isClosed());
        } finally {
            operator.close();
            operatorTunnel.get(20, TimeUnit.SECONDS).close();
        }
    }

    private static BinaryProtocol connect(LinkManager manager, String address) throws Exception {
        CountDownLatch finished = new CountDownLatch(1);
        AtomicReference<String> failed = new AtomicReference<>();
        manager.startAndConnect(address, new ConnectionStatusLogic.Listener() {
            @Override
            public void onConnectionStatus(boolean connected) { }

            @Override
            public void onConnectionEstablished() {
                finished.countDown();
            }

            @Override
            public void onConnectionFailed(String reason) {
                failed.set(reason);
                finished.countDown();
            }
        });
        assertTrue(finished.await(30, TimeUnit.SECONDS), "Timed out connecting to " + address);
        assertNull(failed.get(), "Failed connecting to " + address);
        return java.util.Objects.requireNonNull(manager.getBinaryProtocol());
    }
}
