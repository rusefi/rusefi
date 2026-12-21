package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.CurveModel;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.TableModel;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.ini.field.IniField;
import com.rusefi.config.FieldType;
import com.rusefi.core.preferences.storage.Node;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** [tag:rebin_shared_axes] A re-bin also re-bins the other tables in the tune page that use the axis. */
class TuningTableRebinSharedTest {
    private final ArrayIniField timing = values("timing", 0);
    private final ArrayIniField rpm = new ArrayIniField("rpm", 6, FieldType.UINT16, 3, 1, "RPM", 1, "0", "8000", "0");
    private final ArrayIniField load = new ArrayIniField("load", 12, FieldType.UINT16, 1, 2, "kPa", 1, "0", "300", "0");
    private final ArrayIniField trim2 = values("trim2", 16);
    private final ArrayIniField load2 = new ArrayIniField("load2", 22, FieldType.UINT16, 1, 2, "%", 1, "0", "100", "0");
    private final ArrayIniField rpmOnly = values("rpmOnly", 26);
    private final ArrayIniField ltft = values("ltft", 0);
    private final ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(32);
    private final IniFileModel ini = mock(IniFileModel.class);
    private final Map<String, IniField> fields = new LinkedHashMap<>();

    TuningTableRebinSharedTest() {
        ltft.setPageIndex(1);
        ConfigurationImageGetterSetter.setArrayValues(timing, image, new Double[][]{{10.0, 20.0, 30.0}, {40.0, 50.0, 60.0}});
        ConfigurationImageGetterSetter.setArrayValues(rpm, image, new Double[][]{{1000.0, 2500.0, 6000.0}});
        ConfigurationImageGetterSetter.setArrayValues(load, image, new Double[][]{{40.0}, {120.0}});
        ConfigurationImageGetterSetter.setArrayValues(trim2, image, new Double[][]{{0.0, 4.0, 8.0}, {2.0, 6.0, 10.0}});
        ConfigurationImageGetterSetter.setArrayValues(load2, image, new Double[][]{{0.0}, {100.0}});
        ConfigurationImageGetterSetter.setArrayValues(rpmOnly, image,
            new Double[][]{{100.0, 110.0, 120.0}, {130.0, 140.0, 150.0}});
        for (ArrayIniField field : new ArrayIniField[]{timing, rpm, load, trim2, load2, rpmOnly, ltft}) {
            fields.put(field.getName(), field);
        }
        when(ini.findIniField(anyString())).thenAnswer(call -> Optional.ofNullable(fields.get(call.<String>getArgument(0))));
        Map<String, TableModel> tables = new LinkedHashMap<>();
        tables.put("ignition", table("ignition", "Ignition", "rpm", "load", "timing"));
        tables.put("trim2", table("trim2", "Cylinder 2 trim", "rpm", "load", "trim2"));
        tables.put("rpmOnly", table("rpmOnly", "RPM only", "rpm", "load2", "rpmOnly"));
        tables.put("ltft", table("ltft", "LTFT bank 1", "rpm", "load", "ltft"));
        tables.put("ignitionAgain", table("ignitionAgain", "Ignition (map)", "rpm", "load", "timing"));
        tables.put("unrelated", table("unrelated", "Unrelated", "load2", "load2", "rpmOnly"));
        when(ini.getTables()).thenReturn(tables);
        when(ini.getTable(anyString())).thenAnswer(call -> tables.get(call.<String>getArgument(0)));
        Map<String, CurveModel> curves = new LinkedHashMap<>();
        curves.put("rpmCurve", new CurveModel("rpmCurve", "RPM curve", "RPM", "", null, null, "rpm", "load2"));
        curves.put("otherCurve", new CurveModel("otherCurve", "Other curve", "", "", null, null, "load2", "load"));
        when(ini.getCurves()).thenReturn(curves);
    }

    @Test
    void dialogListsTheTablesSharingEachAxis() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            RebinPanel panel = view("ignition").createRebinPanel();
            String x = panel.sharedNoteForTests(true);
            assertTrue(x.startsWith("Shared with Cylinder 2 trim, RPM only: re-binned too"), x);
            assertTrue(x.contains("Also used by LTFT bank 1, RPM curve, which cannot be re-binned here"), x);
            String y = panel.sharedNoteForTests(false);
            assertTrue(y.startsWith("Shared with Cylinder 2 trim: re-binned too"), y);
            assertTrue(y.contains("Also used by LTFT bank 1, which"), y);
            assertFalse(y.contains("Other curve"), "Only curves using the axis as their X are listed");
        });
    }

    @Test
    void rebinningAnAxisRebinsEveryTableUsingIt() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TuningTableView view = view("ignition");
            AtomicInteger edits = new AtomicInteger();
            AtomicInteger sharedEdits = new AtomicInteger();
            view.setOnEdit(edits::incrementAndGet);
            view.setOnSharedTablesEdit(sharedEdits::incrementAndGet);
            TuningTableView trimView = view("trim2");

            assertNull(view.applyRebin(new Double[]{1000.0, 4250.0, 6000.0}, null));
            assertArrayEquals(new Double[][]{{10.0, 25.0, 30.0}, {40.0, 55.0, 60.0}}, stored(timing));
            assertArrayEquals(new Double[][]{{0.0, 6.0, 8.0}, {2.0, 8.0, 10.0}}, stored(trim2));
            assertArrayEquals(new Double[][]{{100.0, 115.0, 120.0}, {130.0, 145.0, 150.0}}, stored(rpmOnly),
                "A table sharing only the X axis keeps its own Y axis");
            assertArrayEquals(new Double[][]{{0.0}, {100.0}}, stored(load2));
            assertEquals(1, edits.get());
            assertEquals(1, sharedEdits.get());

            assertEquals("2500", trimView.getTableForTests().getColumnName(2), "Not reloaded yet");
            trimView.reloadFromImage();
            assertEquals("4250", trimView.getTableForTests().getColumnName(2));
            assertEquals("8", trimView.getTableForTests().getValueAt(0, 2));

            assertNull(view.applyRebin(null, new Double[]{80.0, 120.0}));
            assertArrayEquals(new Double[][]{{1.0, 7.0, 9.0}, {2.0, 8.0, 10.0}}, stored(trim2));
            assertArrayEquals(new Double[][]{{100.0, 115.0, 120.0}, {130.0, 145.0, 150.0}}, stored(rpmOnly),
                "A table not using the changed axis is left alone");
            assertEquals(2, sharedEdits.get());
        });
    }

    @Test
    void axisUsedOnlyByThisTableDoesNotReloadOthers() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TuningTableView view = view("rpmOnly");
            AtomicInteger sharedEdits = new AtomicInteger();
            view.setOnSharedTablesEdit(sharedEdits::incrementAndGet);
            String note = view.createRebinPanel().sharedNoteForTests(false);
            assertTrue(note.startsWith("Also used by Other curve, which"), note);
            assertNull(view.applyRebin(null, new Double[]{0.0, 50.0}));
            assertArrayEquals(new Double[][]{{100.0, 110.0, 120.0}, {115.0, 125.0, 135.0}}, stored(rpmOnly));
            assertArrayEquals(new Double[][]{{0.0, 4.0, 8.0}, {2.0, 6.0, 10.0}}, stored(trim2));
            assertEquals(0, sharedEdits.get());
        });
    }

    @Test
    void realIniSharesVeAxesWithLearnedTrimsAndTrimAxesAcrossCylinders() throws Exception, com.rusefi.ini.reader.IniParsingException {
        IniFileModel real;
        try (java.io.InputStream stream = getClass().getResourceAsStream("/january.ini")) {
            com.opensr5.ini.RawIniFile raw = com.rusefi.ini.reader.IniFileReaderUtil.read(stream, "january.ini");
            real = com.rusefi.ini.reader.IniFileReaderUtil.readIniFile(raw, "january.ini",
                new com.opensr5.ini.IniFileMetaInfoImpl(raw));
        }
        ConfigurationImage tune = com.rusefi.tune.xml.Msq.readTune(new java.io.File(
            getClass().getResource("/january_tune.msq").toURI()).getAbsolutePath()).asImage(real);
        SwingUtilities.invokeAndWait(() -> {
            TuningTableView ve = new TuningTableView("VE", false, new Node());
            ve.displayTable(real, "veTableTbl", tune);
            RebinPanel vePanel = ve.createRebinPanel();
            assertTrue(vePanel.sharedNoteForTests(true).startsWith(
                "Also used by Long Term Fuel Trim Bank 1, Long Term Fuel Trim Bank 2, which cannot be re-binned"),
                vePanel.sharedNoteForTests(true));

            TuningTableView trim = new TuningTableView("Trim", false, new Node());
            trim.displayTable(real, "ignTrimTbl1", tune);
            String note = trim.createRebinPanel().sharedNoteForTests(true);
            assertTrue(note.startsWith("Shared with Ign trim cyl 3, Ign trim cyl 4,"), note);
            assertTrue(note.contains("Ign trim cyl 9, Ign trim cyl 10, Ign trim cyl 11, Ign trim cyl 12, "
                + "Ignition trim cyl 2: re-binned too"), note);
            assertFalse(note.contains("Also used by"), note);
        });
    }

    private TuningTableView view(String table) {
        TuningTableView view = new TuningTableView(table, false, new Node());
        view.displayTable(ini, table, image);
        return view;
    }

    private Double[][] stored(ArrayIniField field) {
        return ConfigurationImageGetterSetter.getArrayValues(field, image);
    }

    private static ArrayIniField values(String name, int offset) {
        return new ArrayIniField(name, offset, FieldType.UINT8, 3, 2, "", 1, "0", "255", "0");
    }

    private static TableModel table(String id, String title, String x, String y, String z) {
        return new TableModel(id, null, title, null, "", "", x, null, false, y, null, false, z,
            null, null, null, null);
    }
}
