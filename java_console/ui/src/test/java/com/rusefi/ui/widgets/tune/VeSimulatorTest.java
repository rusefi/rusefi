package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.ArrayIniField;
import com.rusefi.autotune.AutotuneSession;
import com.rusefi.autotune.CellProposal;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ini.reader.IniParsingException;
import com.rusefi.io.tcp.TcpIoStream;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.net.Socket;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Read-only integration with the native firmware simulator on its default loopback port. */
class VeSimulatorTest {
    @Test
    @EnabledIfSystemProperty(named = "veSimulatorIni", matches = ".+")
    void previewMatchesTheControllerPage() throws Exception, IniParsingException {
        IniFileModel ini = IniFileReaderUtil.readIniFileChecked(System.getProperty("veSimulatorIni"));
        UIContext context = new UIContext();
        context.iniFileState.setIniFileModelForTest(ini);
        try (TcpIoStream stream = new TcpIoStream("VE simulator", new Socket("127.0.0.1", 29001))) {
            assertEquals(ini.getSignature(), BinaryProtocol.getSignature(stream));
            BinaryProtocol protocol = new BinaryProtocol(context.getLinkManager(), stream);
            protocol.setIniFileForUnitTest(ini);
            int size = ini.getMetaInfo().getPageSize(0);
            byte[][] pages = new byte[2][];
            context.getLinkManager().submit(() -> {
                pages[0] = protocol.readFromPage(0, 0, size);
                pages[1] = protocol.readCurrentPage(0, size);
            }).get(30, TimeUnit.SECONDS);
            assertNotNull(pages[0]);
            assertArrayEquals(pages[0], pages[1]);
            ConfigurationImage image = new ConfigurationImage(pages[0], ini.getByteOrder());
            AutotuneSession session = new AutotuneSession(ini, image);
            AutotuneSession.Result preview = session.snapshot();
            assertFalse(preview.tables.isEmpty());
            for (AutotuneSession.Table table : preview.tables) {
                ArrayIniField field = (ArrayIniField) ini.getIniField(table.name);
                Double[][] values = ConfigurationImageGetterSetter.getArrayValues(field, image);
                assertEquals(values.length * values[0].length, table.cells.size());
                for (AutotuneSession.Cell cell : table.cells) {
                    assertEquals(CellProposal.Status.NO_DATA, cell.proposal.status);
                    assertEquals(values[cell.row][cell.column], cell.proposal.oldVe, 1e-6);
                }
            }
        }
    }
}
