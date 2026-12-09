package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.ArrayIniField;
import com.rusefi.ini.reader.IniFileReaderUtil;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.Container;
import java.awt.event.ActionEvent;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Interpolate and Smooth on curves: the selected Y values, as on a table's value cells. */
class CurveInterpolateSmoothTest {
    private static final double TOLERANCE = 1e-4;
    private final IniFileModel ini;
    private final ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(40);
    private final ArrayIniField bins;
    private final ArrayIniField values;

    CurveInterpolateSmoothTest() throws Throwable {
        String text = "[Constants]\npage = 1\n"
            + "warmupBins = array, F32, 0, [5], \"C\", 1, 0, -40, 150, 0\n"
            + "warmupValues = array, F32, 20, [5], \"%\", 1, 0, 0, 200, 2\n"
            + "[CurveEditor]\ncurve = warmupCurve, \"Warmup\"\n"
            + "columnLabel = \"Coolant\", \"Enrichment\"\n"
            + "xAxis = -40, 120, 9\nyAxis = 0, 200, 11\n"
            + "xBins = warmupBins\nyBins = warmupValues\n";
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(meta.getnPages()).thenReturn(1);
        when(meta.getPageSize(0)).thenReturn(40);
        when(meta.getSignature()).thenReturn("test");
        ini = IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII))), "test", meta);
        bins = (ArrayIniField) ini.findIniField("warmupBins").get();
        values = (ArrayIniField) ini.findIniField("warmupValues").get();
        // unevenly spaced on purpose: 40 degrees apart, then 20
        ConfigurationImageGetterSetter.setArrayValues(bins, image, new Double[]{-40.0, 0.0, 40.0, 60.0, 80.0});
        ConfigurationImageGetterSetter.setArrayValues(values, image, new Double[]{0.0, 7.0, 7.0, 7.0, 120.0});
    }

    @Test
    void interpolateMakesAStraightLineByXValue() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = curve();
            StringBuilder events = new StringBuilder();
            widget.setOnEdit(() -> events.append('e'));
            widget.setOnUndoBoundary(() -> events.append('|'));
            JTable table = widget.getTableForTests();
            table.setRowSelectionInterval(0, 4);
            table.setColumnSelectionInterval(1, 1);

            pressKey(table, "I");
            // 0 → 120 over −40 … 80 °C: by temperature, not 30 per point
            assertValues(new double[]{0, 40, 80, 100, 120}, stored(values));
            assertArrayEquals(new Double[]{-40.0, 0.0, 40.0, 60.0, 80.0}, stored(bins), "X breakpoints are never changed");
            assertEquals("|e|", events.toString(), "one edit, its own undo step");
            assertArrayEquals(new int[]{0, 1, 2, 3, 4}, table.getSelectedRows(), "the selection stays");

            pressKey(table, "I");
            assertEquals("|e|", events.toString(), "a line already straight is no edit");
        });
    }

    @Test
    void interpolateUsesOnlyTheSelectedRange() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = curve();
            JTable table = widget.getTableForTests();
            table.setRowSelectionInterval(1, 4);
            table.setColumnSelectionInterval(0, 1);
            pressKey(table, "I");
            // 7 at 0 °C → 120 at 80 °C
            assertValues(new double[]{0, 7, 63.5, 91.75, 120}, stored(values));
        });
    }

    @Test
    void interpolatePlacesPointsEvenlyWhenXDoesNotRise() throws Exception {
        ConfigurationImageGetterSetter.setArrayValues(bins, image, new Double[]{-40.0, 0.0, 0.0, 60.0, 80.0});
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = curve();
            JTable table = widget.getTableForTests();
            table.setRowSelectionInterval(0, 4);
            table.setColumnSelectionInterval(1, 1);
            pressKey(table, "I");
            assertValues(new double[]{0, 30, 60, 90, 120}, stored(values));
        });
    }

    @Test
    void interpolateNeedsThreeSelectedValues() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = curve();
            JTable table = widget.getTableForTests();
            table.setRowSelectionInterval(3, 4);
            table.setColumnSelectionInterval(1, 1);
            pressKey(table, "I");
            assertValues(new double[]{0, 7, 7, 7, 120}, stored(values));
        });
    }

    @Test
    void smoothPullsTowardTheNeighboursFromBeforeTheClick() throws Exception {
        ConfigurationImageGetterSetter.setArrayValues(values, image, new Double[]{10.0, 10.0, 50.0, 10.0, 10.0});
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = curve();
            StringBuilder events = new StringBuilder();
            widget.setOnEdit(() -> events.append('e'));
            widget.setOnUndoBoundary(() -> events.append('|'));
            JTable table = widget.getTableForTests();
            table.setRowSelectionInterval(1, 3);
            table.setColumnSelectionInterval(1, 1);

            pressKey(table, "S");
            // 0.75 × own + 0.25 × average of the points before and after, all from before the click
            assertValues(new double[]{10, 15, 40, 15, 10}, stored(values));
            assertEquals("|e|", events.toString());
        });
    }

    @Test
    void smoothAnEndPointUsesItsOneNeighbour() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = curve();
            JTable table = widget.getTableForTests();
            table.setRowSelectionInterval(4, 4);
            table.setColumnSelectionInterval(1, 1);
            pressKey(table, "S");
            assertValues(new double[]{0, 7, 7, 7, 91.75}, stored(values));
        });
    }

    @Test
    void onlyTheXColumnSelectedChangesNothing() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = curve();
            JTable table = widget.getTableForTests();
            table.setRowSelectionInterval(0, 4);
            table.setColumnSelectionInterval(0, 0);
            pressKey(table, "I");
            pressKey(table, "S");
            assertValues(new double[]{0, 7, 7, 7, 120}, stored(values));
            assertArrayEquals(new Double[]{-40.0, 0.0, 40.0, 60.0, 80.0}, stored(bins));
        });
    }

    @Test
    void buttonsDoWhatTheKeysDo() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = curve();
            JTable table = widget.getTableForTests();
            table.setRowSelectionInterval(0, 4);
            table.setColumnSelectionInterval(1, 1);
            findButton(widget.getContentPane(), "Interpolate").doClick();
            assertValues(new double[]{0, 40, 80, 100, 120}, stored(values));
            table.setRowSelectionInterval(4, 4);
            findButton(widget.getContentPane(), "Smooth").doClick();
            assertValues(new double[]{0, 40, 80, 100, 115}, stored(values));
        });
    }

    @Test
    void readOnlyCurvesHaveNoInterpolateOrSmooth() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = new CurveWidget(ini.getCurves().get("warmupCurve"), ini, image, image, true);
            JTable table = widget.getTableForTests();
            assertNull(table.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke("I")));
            assertNull(table.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke("S")));
            assertNull(findButton(widget.getContentPane(), "Interpolate"));
            assertNull(findButton(widget.getContentPane(), "Smooth"));
            table.setRowSelectionInterval(0, 4);
            table.setColumnSelectionInterval(1, 1);
            widget.interpolateSelection();
            widget.smoothSelection();
            assertValues(new double[]{0, 7, 7, 7, 120}, stored(values));
        });
    }

    private CurveWidget curve() {
        return new CurveWidget(ini.getCurves().get("warmupCurve"), ini, image);
    }

    private static void assertValues(double[] expected, Double[] actual) {
        assertEquals(expected.length, actual.length);
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], actual[i], TOLERANCE, "point " + i);
        }
    }

    private Double[] stored(ArrayIniField field) {
        Double[][] cells = ConfigurationImageGetterSetter.getArrayValues(field, image);
        Double[] flat = new Double[cells.length * cells[0].length];
        int index = 0;
        for (Double[] row : cells) {
            for (Double value : row) {
                flat[index++] = value;
            }
        }
        return flat;
    }

    private static JButton findButton(Container container, String text) {
        for (java.awt.Component component : container.getComponents()) {
            if (component instanceof JButton && text.equals(((JButton) component).getText())) {
                return (JButton) component;
            }
            if (component instanceof Container) {
                JButton found = findButton((Container) component, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static void pressKey(JComponent component, String key) {
        KeyStroke stroke = KeyStroke.getKeyStroke(key);
        Object actionKey = component.getInputMap(JComponent.WHEN_FOCUSED).get(stroke);
        Action action = component.getActionMap().get(actionKey);
        assertNotNull(action, "Missing action for " + key);
        action.actionPerformed(new ActionEvent(component, ActionEvent.ACTION_PERFORMED, key));
    }
}
