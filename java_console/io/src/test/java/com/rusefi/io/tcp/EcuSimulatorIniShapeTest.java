package com.rusefi.io.tcp;

import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.IniMemberNotFound;
import com.opensr5.ini.field.ScalarIniField;
import com.rusefi.Listener;
import com.rusefi.binaryprotocol.IoHelper;
import com.rusefi.binaryprotocol.test.TcpServerSandbox;
import com.rusefi.config.FieldType;
import com.rusefi.config.generated.Integration;
import com.rusefi.core.WellKnownGauges;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.Socket;
import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Java ECU as the sandboxes build it: pages and output channels are shaped by the .ini
 */
public class EcuSimulatorIniShapeTest {
    private static final int[] PAGE_IDENTIFIERS = {EcuSimulator.PAGE_SETTINGS, EcuSimulator.PAGE_SCATTER_OFFSETS, EcuSimulator.PAGE_LUA};
    private static final int[] PAGE_SIZES = {5000, 256, 700};
    private static final int OCH_BLOCK_SIZE = 900;
    private static final int SECONDS_OFFSET = 8;

    private static IniFileModel createIni() throws IniMemberNotFound {
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(meta.getnPages()).thenReturn(PAGE_SIZES.length);
        when(meta.getOchBlockSize()).thenReturn(OCH_BLOCK_SIZE);
        for (int i = 0; i < PAGE_SIZES.length; i++) {
            when(meta.getPageSize(i)).thenReturn(PAGE_SIZES[i]);
            when(meta.getPageIdentifier(i)).thenReturn(PAGE_IDENTIFIERS[i]);
        }
        IniFileModel ini = mock(IniFileModel.class);
        when(ini.getMetaInfo()).thenReturn(meta);
        when(ini.getSignature()).thenReturn("rusEFI sandbox");
        String seconds = WellKnownGauges.SECONDS.getOutputChannelName();
        when(ini.getOutputChannel(seconds)).thenReturn(new ScalarIniField(seconds, SECONDS_OFFSET, "s", FieldType.INT, 1, "0", 0));
        return ini;
    }

    private static byte[] read(int page, int offset) {
        return new byte[]{Integration.TS_READ_COMMAND, (byte) page, (byte) (page >> 8), (byte) offset, (byte) (offset >> 8), 1, 0};
    }

    @Test
    public void everyIniPageIsServed() throws IniMemberNotFound {
        EcuSimulator simulator = TcpServerSandbox.createSimulator(createIni());

        assertEquals("rusEFI sandbox\0", new String(simulator.handlePlainCommand((byte) Integration.TS_QUERY_COMMAND).getBytes()));
        for (int i = 0; i < PAGE_SIZES.length; i++) {
            byte[] page = simulator.getPage(PAGE_IDENTIFIERS[i]);
            assertNotNull(page, "page " + i);
            assertEquals(PAGE_SIZES[i], page.length);
            // last byte of the page is readable, the one after it is not
            assertEquals(Integration.TS_RESPONSE_OK, simulator.handleCrcCommand(read(PAGE_IDENTIFIERS[i], PAGE_SIZES[i] - 1)).getCode(), "page " + i);
            assertEquals(Integration.TS_RESPONSE_OUT_OF_RANGE, simulator.handleCrcCommand(read(PAGE_IDENTIFIERS[i], PAGE_SIZES[i])).getCode(), "page " + i);
        }
    }

    @Test
    public void tcpWritesUpdateRamAndBurnsSnapshotOnlyTheRequestedPage() throws Exception {
        EcuSimulator simulator = TcpServerSandbox.createSimulator(createIni());
        try (ServerSocketReference server = new BinaryProtocolServer().start(
                simulator, 0, Listener.empty(), new BinaryProtocolServer.Context());
             TcpIoStream client = new TcpIoStream("sandbox test", new Socket("127.0.0.1", server.getLocalPort()))) {
            byte[] write = {Integration.TS_CHUNK_WRITE_COMMAND, 0, 0, 1, 0, 1, 0, 42};
            assertArrayEquals(new byte[]{Integration.TS_RESPONSE_OK}, exchange(client, write));
            assertArrayEquals(new byte[]{Integration.TS_RESPONSE_OK, 42}, exchange(client, read(0, 1)));
            assertNull(simulator.getBurnedPage(EcuSimulator.PAGE_SETTINGS));

            byte[] expected = new byte[PAGE_SIZES[0]];
            expected[1] = 42;
            byte[] crc = exchange(client,
                new byte[]{Integration.TS_CRC_CHECK_COMMAND, 0, 0, 0, 0, (byte) expected.length, (byte) (expected.length >> 8)});
            assertEquals(5, crc.length);
            assertEquals(Integration.TS_RESPONSE_OK, crc[0]);
            assertEquals(IoHelper.getCrc32(expected), ByteBuffer.wrap(crc, 1, 4).getInt());

            byte[] burn = {Integration.TS_BURN_COMMAND, 0, 0};
            assertArrayEquals(new byte[]{Integration.TS_RESPONSE_BURN_OK}, exchange(client, burn));
            assertArrayEquals(expected, simulator.getBurnedPage(EcuSimulator.PAGE_SETTINGS));
            assertNull(simulator.getBurnedPage(EcuSimulator.PAGE_LUA));

            write[7] = 17;
            assertArrayEquals(new byte[]{Integration.TS_RESPONSE_OK}, exchange(client, write));
            assertArrayEquals(new byte[]{Integration.TS_RESPONSE_OK, 17}, exchange(client, read(0, 1)));
            assertArrayEquals(new byte[]{Integration.TS_RESPONSE_OK}, exchange(client,
                new byte[]{Integration.TS_CHUNK_WRITE_COMMAND, 0, 4, 0, 0, 1, 0, 23}));
            assertArrayEquals(new byte[]{Integration.TS_RESPONSE_BURN_OK},
                exchange(client, new byte[]{Integration.TS_BURN_COMMAND, 0, 4}));
            byte[] expectedLua = new byte[PAGE_SIZES[2]];
            expectedLua[0] = 23;
            assertArrayEquals(expectedLua, simulator.getBurnedPage(EcuSimulator.PAGE_LUA));
            assertArrayEquals(expected, simulator.getBurnedPage(EcuSimulator.PAGE_SETTINGS));
        }
    }

    private static byte[] exchange(TcpIoStream client, byte[] request) throws IOException {
        client.sendPacket(request);
        return client.readPacket().getPacket();
    }

    @Test
    public void uptimeGaugeIsAlive() throws IniMemberNotFound, InterruptedException {
        EcuSimulator simulator = TcpServerSandbox.createSimulator(createIni());
        Thread.sleep(1100);

        byte[] response = simulator.handleCrcCommand(new byte[]{Integration.TS_OUTPUT_ALL_COMMAND}).getBytes();
        assertEquals(1 + OCH_BLOCK_SIZE, response.length);
        assertEquals(1, response[1 + SECONDS_OFFSET]);
    }

    @Test
    public void iniWithoutUptimeGauge() throws IniMemberNotFound {
        IniFileModel ini = createIni();
        when(ini.getOutputChannel(WellKnownGauges.SECONDS.getOutputChannelName())).thenThrow(new IniMemberNotFound("seconds"));
        EcuSimulator simulator = TcpServerSandbox.createSimulator(ini);
        assertEquals(1 + OCH_BLOCK_SIZE, simulator.handleCrcCommand(new byte[]{Integration.TS_OUTPUT_ALL_COMMAND}).getBytes().length);
    }
}
