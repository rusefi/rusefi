package com.rusefi.io.tcp;

import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.IniMemberNotFound;
import com.opensr5.ini.field.ScalarIniField;
import com.rusefi.binaryprotocol.test.TcpServerSandbox;
import com.rusefi.config.FieldType;
import com.rusefi.config.generated.Integration;
import com.rusefi.core.WellKnownGauges;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
