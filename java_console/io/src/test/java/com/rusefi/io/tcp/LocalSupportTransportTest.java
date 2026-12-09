package com.rusefi.io.tcp;

import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.config.generated.Integration;
import com.rusefi.io.LinkManager;
import org.junit.jupiter.api.Test;

import java.net.Socket;

import static com.rusefi.config.generated.VariableRegistryValues.TS_RESPONSE_BURN_OK;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LocalSupportTransportTest {
    @Test
    void characterizesExistingProxyWithTwoConcurrentClients() throws Exception {
        // Characterization: the local server admits multiple clients, but a burn
        // is only acknowledged by this proxy. It does not execute a USB-side firmware/tune job.
        LinkManager owner = mock(LinkManager.class);
        when(owner.getBinaryProtocol()).thenReturn(mock(BinaryProtocol.class));
        try (ServerSocketReference server = new BinaryProtocolServer().start(
                owner, 0, ignored -> {}, new BinaryProtocolServer.Context());
             TcpIoStream first = new TcpIoStream("first", new Socket(TcpConnector.LOCALHOST, server.getLocalPort()));
             TcpIoStream second = new TcpIoStream("second", new Socket(TcpConnector.LOCALHOST, server.getLocalPort()))) {
            first.sendPacket(new byte[]{(byte) Integration.TS_GET_FIRMWARE_VERSION});
            assertArrayEquals(("\0rusEFI proxy").getBytes(), first.readPacket().getPacket());

            second.sendPacket(new byte[]{(byte) Integration.TS_GET_FIRMWARE_VERSION});
            assertArrayEquals(("\0rusEFI proxy").getBytes(), second.readPacket().getPacket());

            first.sendPacket(new byte[]{(byte) Integration.TS_BURN_COMMAND});
            assertEquals(TS_RESPONSE_BURN_OK, first.readPacket().getPacket()[0]);

            first.close();
            second.sendPacket(new byte[]{(byte) Integration.TS_GET_FIRMWARE_VERSION});
            assertArrayEquals(("\0rusEFI proxy").getBytes(), second.readPacket().getPacket());
        }
    }
}
