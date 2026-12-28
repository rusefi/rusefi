package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.RawIniFile;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniFileReaderUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Tables whose INI scale depends on a setting: AFR or lambda values, psi or kPa and °F or °C axes. */
class TuningTableUnitsTest {
    private static final int METRIC = 2;
    private static final int LAMBDA = 4;
    private static final int LOAD = 6;
    private static final int TARGET = 10;
    private static final int TEMPERATURE = 14;

    private IniFileModel ini;
    private ConfigurationImage image;
    private TuningTableView view;

    @BeforeEach
    void setUp() throws Throwable {
        String text = "[Constants]\npage = 1\n"
            + "metric = bits, U08, 0, [1:1], \"Imperial\", \"Metric\"\n"
            + "useLambda = bits, U08, 0, [2:2], \"AFR\", \"Lambda\"\n"
            + "rpm = array, U16, 2, [2], \"RPM\", 1, 0, 0, 8000, 0\n"
            + "load = array, U16, " + LOAD + ", [2], \"load\", {metric ? 1 : 0.145038}, 0, 0, {metric ? 650 : 650 * 0.145038}, 0\n"
            + "target = array, U08, " + TARGET + ", [2x2], \"target\", { useLambda ? 1/147 : 1/10 }, 0,"
            + " {useLambda ? 0.6 : 0}, {useLambda ? 1.5 : 25}, 2\n"
            + "temperature = array, S16, " + TEMPERATURE + ", [2], \"temperature\", {metric ? 1 : 1.8}, {metric ? 0 : 17.77777},"
            + " -40, {metric ? 250 : 250 * 1.8 + 32}, 0\n"
            + "[TableEditor]\n"
            + "table = byLoad, byLoadMap, \"Target\", 1\nxBins = rpm, RPMValue\nyBins = load, MAPValue\nzBins = target\n"
            + "table = byTemperature, byTemperatureMap, \"Target\", 1\nxBins = rpm, RPMValue\nyBins = temperature, CLTValue\nzBins = target\n";
        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(meta.getnPages()).thenReturn(1);
        when(meta.getPageSize(0)).thenReturn(20);
        when(meta.getSignature()).thenReturn("test");
        ini = IniFileReaderUtil.readIniFile(lines, "synthetic.ini", meta);

        image = ConfigurationImageTestHelper.newLittleEndian(20);
        putShort(2, 1000);
        putShort(4, 2000);
        putShort(LOAD, 100);
        putShort(LOAD + 2, 245);
        for (int cell = 0; cell < 4; cell++) {
            image.getContent()[TARGET + cell] = (byte) 147;
        }
        putShort(TEMPERATURE, 0);
        putShort(TEMPERATURE + 2, 100);
    }

    @Test
    void targetCellsInAfr() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTable table = open("byLoad", 0);
            // wrong: the tune shows AFR, so this is 14.70
            assertEquals("1.00", table.getValueAt(0, 1));
            table.setValueAt("13.5", 0, 1);
            // wrong: AFR 13.5 is stored as 135; 255 is AFR 25.5
            assertEquals(255, image.getContent()[TARGET + 2] & 0xFF);
        });
    }

    @Test
    void targetCellsInLambda() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTable table = open("byLoad", LAMBDA);
            assertEquals("1.00", table.getValueAt(0, 1));
            table.setValueAt("0.9", 0, 1);
            assertEquals(132, image.getContent()[TARGET + 2] & 0xFF);
        });
    }

    @Test
    void loadAxisInPsi() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTable table = open("byLoad", 0);
            // wrong: 245 kPa is 36 psi
            assertEquals("245", table.getValueAt(0, 0));
            table.setValueAt("245", 0, 0);
            // wrong: entering the shown value again must keep it
            assertEquals(94, getShort(LOAD + 2));
            table.setValueAt("30", 0, 0);
            // wrong: 30 psi is 207 kPa
            assertEquals(30, getShort(LOAD + 2));
        });
    }

    @Test
    void loadAxisInKpa() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTable table = open("byLoad", METRIC);
            assertEquals("245", table.getValueAt(0, 0));
            table.setValueAt("250", 0, 0);
            assertEquals(250, getShort(LOAD + 2));
        });
    }

    @Test
    void temperatureAxisInFahrenheit() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTable table = open("byTemperature", 0);
            // wrong: 100 °C is 212 °F
            assertEquals("100", table.getValueAt(0, 0));
            table.setValueAt("194", 0, 0);
            // wrong: 194 °F is 90 °C
            assertEquals(194, getShort(TEMPERATURE + 2));
        });
    }

    private JTable open(String tableName, int settings) {
        image.getContent()[0] = (byte) settings;
        view = new TuningTableView("Target", false, new Node());
        view.displayTable(ini, tableName, image);
        return view.getTableForTests();
    }

    private void putShort(int offset, int value) {
        image.getByteBuffer(offset, 2).putShort((short) value);
    }

    private int getShort(int offset) {
        return image.getByteBuffer(offset, 2).getShort();
    }
}
