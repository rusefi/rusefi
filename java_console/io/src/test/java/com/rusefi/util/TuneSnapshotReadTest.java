package com.rusefi.util;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.config.generated.Integration;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.io.IoStream;
import com.rusefi.io.LinkManager;
import com.rusefi.io.tcp.EcuSimulator;
import com.rusefi.tune.xml.Msq;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** What reading the ECU's tune costs on the link when the console already has a copy of it, #10929. */
class TuneSnapshotReadTest {
    private static final int MAIN_SIZE = 3000;
    private static final int LUA_SIZE = 2000;
    private static final int BLOCK = 1024;
    private static final int MAIN_READS = 3;
    private static final int LUA_READS = 2;

    private final LinkManager link = new LinkManager();
    private final byte[] ecuMain = new byte[MAIN_SIZE];
    private final byte[] ecuLua = new byte[LUA_SIZE];
    private IniFileModel ini;
    private BinaryProtocol protocol;
    private int reads;
    private boolean checksums = true;

    @BeforeEach
    void setUp() throws Exception {
        ini = ini();
        ecuMain[0] = 11;
        ecuMain[MAIN_SIZE - 1] = 12;
        ecuLua[LUA_SIZE - 1] = 13;
        protocol = spy(new BinaryProtocol(link, mock(IoStream.class)));
        protocol.setIniFileForUnitTest(ini);
        protocol.setConfigurationImage(new ConfigurationImage(ecuMain.clone(), ByteOrder.LITTLE_ENDIAN));
        doReturn(false).when(protocol).isSinglePageController();
        doAnswer(call -> {
            char opcode = call.getArgument(0);
            byte[] arguments = call.getArgument(1);
            if (opcode == Integration.TS_READ_COMMAND) {
                reads++;
            } else if (!checksums) {
                return new byte[]{(byte) Integration.TS_RESPONSE_UNRECOGNIZED_COMMAND};
            }
            byte[] packet = new byte[arguments.length + 1];
            packet[0] = (byte) opcode;
            System.arraycopy(arguments, 0, packet, 1, arguments.length);
            return new EcuSimulator(ecuMain, new byte[0]).setPage(EcuSimulator.PAGE_LUA, ecuLua)
                .handleCrcCommand(packet).getBytes();
        }).when(protocol).executeCommand(anyChar(), any(byte[].class), anyString());
    }

    @AfterEach
    void tearDown() {
        link.COMMUNICATION_EXECUTOR.shutdownNow();
    }

    @Test
    void anUnchangedTuneIsNotReadAgain() throws Exception {
        // the console has the main page since it connected
        assertTune(11, 12, 13, LUA_READS);
        assertTune(11, 12, 13, 0);
    }

    @Test
    void aPageChangedInTheEcuIsRead() throws Exception {
        assertTune(11, 12, 13, LUA_READS);
        ecuMain[MAIN_SIZE - 1] = 22;
        assertTune(11, 22, 13, MAIN_READS);
        ecuLua[LUA_SIZE - 1] = 33;
        assertTune(11, 22, 33, LUA_READS);
    }

    /** The first bytes of a page, as the Tuning tab reads for one table, are not a copy of the page. */
    @Test
    void aPartialReadKeepsTheWholePage() throws Exception {
        assertTune(11, 12, 13, LUA_READS);
        assertNotNull(protocol.readFromPage(EcuSimulator.PAGE_LUA, 0, 10));
        assertTune(11, 12, 13, 0);
    }

    @Test
    void withoutChecksumsEveryPageIsRead() throws Exception {
        checksums = false;
        assertTune(11, 12, 13, MAIN_READS + LUA_READS);
        assertTune(11, 12, 13, MAIN_READS + LUA_READS);
    }

    private void assertTune(int first, int last, int lua, int expectedReads) throws Exception {
        reads = 0;
        Msq tune = TuneSnapshot.read(link, protocol, ini);
        assertEquals(first, value(tune, "first"));
        assertEquals(last, value(tune, "last"));
        assertEquals(lua, value(tune, "luaLast"));
        assertEquals(expectedReads, reads, "read requests");
    }

    private static int value(Msq tune, String name) {
        return (int) Double.parseDouble(tune.getConstantsAsMap().get(name).getValue());
    }

    private static IniFileModel ini() throws Exception {
        String text = "[Constants]\nblockingFactor = " + BLOCK + "\npage = 1\n"
            + "first = scalar, U08, 0, \"\", 1, 0, 0, 255, 0\n"
            + "last = scalar, U08, " + (MAIN_SIZE - 1) + ", \"\", 1, 0, 0, 255, 0\n"
            + "page = 2\n"
            + "luaLast = scalar, U08, " + (LUA_SIZE - 1) + ", \"\", 1, 0, 0, 255, 0\n";
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(meta.getnPages()).thenReturn(2);
        when(meta.getPageSize(0)).thenReturn(MAIN_SIZE);
        when(meta.getPageSize(1)).thenReturn(LUA_SIZE);
        when(meta.getPageIdentifier(1)).thenReturn(EcuSimulator.PAGE_LUA);
        when(meta.getSignature()).thenReturn("test");
        try {
            return IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
                new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII))), "pages.ini", meta);
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }
}
