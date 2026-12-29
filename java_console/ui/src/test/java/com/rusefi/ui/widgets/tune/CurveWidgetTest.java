package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.field.ArrayIniField;
import com.rusefi.ini.reader.IniFileReaderUtil;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class CurveWidgetTest {
    @Test
    public void primingValuesRemainVisibleAndEditable() throws Throwable {
        // Issue #9191: screenshot values are valid (0..1250 mg), but the INI plot ends at 150.
        // All loaded points must be visible, and edits must respect field limits, not plot bounds.
        IniFileModel ini = readPrimingIni();
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(24);
        ArrayIniField xField = (ArrayIniField) ini.findIniField("primeBins").get();
        ArrayIniField yField = (ArrayIniField) ini.findIniField("primeValues").get();
        Double[] temperatures = {-40.0, -20.0, 0.0, 20.0, 40.0, 60.0, 80.0, 100.0};
        Double[] masses = {755.0, 605.0, 265.0, 140.0, 75.0, 50.0, 45.0, 40.0};
        ConfigurationImageGetterSetter.setArrayValues(xField, image, temperatures);
        ConfigurationImageGetterSetter.setArrayValues(yField, image, masses);
        byte[] original = image.getContent().clone();

        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = new CurveWidget(ini.getCurves().get("primingPulse"), ini, image);
            JTable table = findTable(widget.getContentPane());
            CurveWidget.CurveCanvas canvas = (CurveWidget.CurveCanvas) widget.getContentPane().getComponent(0);
            AtomicInteger edits = new AtomicInteger();
            widget.setOnEdit(edits::incrementAndGet);
            for (Dimension size : new Dimension[]{new Dimension(470, 360), new Dimension(300, 180),
                    new Dimension(1560, 185)}) {
                canvas.setSize(size);
                for (int row = 0; row < masses.length; row++) {
                    assertEquals(masses[row], Double.valueOf(table.getValueAt(row, 1).toString()));
                    table.changeSelection(row, 1, false, false);
                    BufferedImage rendered = render(canvas);
                    assertTrue(hasColor(rendered, CalibrationColorPalette.selection()), "visible point " + row + " at " + size);
                    assertFalse(hasCurveOutsidePlot(rendered), "curve must stay inside the plot");
                }
            }
            assertArrayEquals(original, image.getContent(), "opening and painting must not modify the tune");

            edit(table, 0, 1, "760");
            assertEquals("760", table.getValueAt(0, 1));
            assertEquals(760.0, ConfigurationImageGetterSetter.getArrayValues(yField, image)[0][0]);
            assertEquals(1, edits.get());

            canvas.setSize(470, 360);
            Point start = canvas.worldToCanvas(20, 140);
            Point end = canvas.worldToCanvas(20, 760);
            canvas.dispatchEvent(new MouseEvent(canvas, MouseEvent.MOUSE_PRESSED, 0, 0, start.x, start.y, 1, false));
            canvas.dispatchEvent(new MouseEvent(canvas, MouseEvent.MOUSE_DRAGGED, 0, 0, end.x, end.y, 0, false));
            canvas.dispatchEvent(new MouseEvent(canvas, MouseEvent.MOUSE_RELEASED, 0, 0, end.x, end.y, 1, false));
            assertEquals(760.0, ConfigurationImageGetterSetter.getArrayValues(yField, image)[3][0]);
            assertEquals(2, edits.get());
            assertEquals(605.0, ConfigurationImageGetterSetter.getArrayValues(yField, image)[1][0]);

            edit(table, 0, 1, "1400");
            assertEquals("1250", table.getValueAt(0, 1));
            assertEquals(1250.0, ConfigurationImageGetterSetter.getArrayValues(yField, image)[0][0]);
            edit(table, 0, 1, "-5");
            assertEquals("0", table.getValueAt(0, 1));
            edit(table, 7, 0, "135");
            assertEquals("135", table.getValueAt(7, 0));
        });
    }

    private static IniFileModel readPrimingIni() throws Throwable {
        String text = "[Constants]\npage = 1\n"
            + "primeBins = array, S16, 0, [8], \"C\", 1, 0, -40, 150, 0\n"
            + "primeValues = array, U08, 16, [8], \"mg\", 5, 0, 0, 1250, 0\n"
            + "[CurveEditor]\ncurve = primingPulse, \"Priming pulse fuel mass\"\n"
            + "columnLabel = \"Coolant\", \"Prime Pulse\"\n"
            + "xAxis = -40, 120, 9\nyAxis = 0, 150, 9\n"
            + "xBins = primeBins\nyBins = primeValues\n";
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(meta.getnPages()).thenReturn(1);
        when(meta.getPageSize(0)).thenReturn(24);
        when(meta.getSignature()).thenReturn("test");
        return IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII))), "test", meta);
    }

    @Test
    public void pcVariableAxisBinsAreShownAndFixed() throws Throwable {
        // Issue #10626: "Boost control open loop gear adder" takes its X bins from gearCountArray,
        // a [PcVariables] array with a defaultValue. Such bins have no tune storage: the curve
        // shows the INI values and only the Y values can be edited.
        String text = "[Constants]\npage = 1\n"
            + "gearBasedOpenLoopBoostAdder = array, S08, 0, [10], \"%\", 0.5, 0, -63, 63, 1\n"
            + "[PcVariables]\n"
            + "gearCountArray = array, S08, [10], \"Gear\", 1, 0, -1, { 10 - 2 }, 0, noMsqSave\n"
            + "[ConstantsExtensions]\n"
            + "defaultValue = gearCountArray, -1 0 1 2 3 4 5 6 7 8\n"
            + "readOnly = gearCountArray\n"
            + "[CurveEditor]\ncurve = boostOpenLoopGearAdderCurve, \"Boost Open Loop gear-based modifier\"\n"
            + "columnLabel = \"Gear\", \"duty cycle\"\n"
            + "xAxis = 0, 100, 11\nyAxis = 0, 100, 5\n"
            + "xBins = gearCountArray, tcuCurrentGear\nyBins = gearBasedOpenLoopBoostAdder\n";
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(meta.getnPages()).thenReturn(1);
        when(meta.getPageSize(0)).thenReturn(16);
        when(meta.getSignature()).thenReturn("test");
        IniFileModel ini = IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII))), "test", meta);
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(16);
        ArrayIniField yField = (ArrayIniField) ini.findIniField("gearBasedOpenLoopBoostAdder").get();
        ConfigurationImageGetterSetter.setArrayValues(yField, image,
            new Double[]{0.0, 0.0, 5.0, 10.0, 15.0, 20.0, 20.0, 20.0, 20.0, 20.0});
        byte[] original = image.getContent().clone();

        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = new CurveWidget(ini.getCurves().get("boostOpenLoopGearAdderCurve"), ini, image);
            JTable table = findTable(widget.getContentPane());
            CurveWidget.CurveCanvas canvas = (CurveWidget.CurveCanvas) widget.getContentPane().getComponent(0);
            canvas.setSize(470, 360);
            assertEquals(10, table.getRowCount());
            for (int row = 0; row < 10; row++) {
                assertEquals(String.valueOf(row - 1), table.getValueAt(row, 0));
                assertFalse(table.isCellEditable(row, 0), "gear numbers are fixed");
                assertTrue(table.isCellEditable(row, 1));
            }
            assertEquals("5.0", table.getValueAt(2, 1));
            assertFalse(hasCurveOutsidePlot(render(canvas)), "curve must stay inside the plot");
            assertArrayEquals(original, image.getContent(), "opening and painting must not modify the tune");

            // The gear bins share offset 0 with nothing: writing them must not touch the tune.
            edit(table, 3, 0, "7");
            assertEquals("2", table.getValueAt(3, 0));
            assertArrayEquals(original, image.getContent());

            Point start = canvas.worldToCanvas(2, 10);
            Point end = canvas.worldToCanvas(5, 30);
            canvas.dispatchEvent(new MouseEvent(canvas, MouseEvent.MOUSE_PRESSED, 0, 0, start.x, start.y, 1, false));
            canvas.dispatchEvent(new MouseEvent(canvas, MouseEvent.MOUSE_DRAGGED, 0, 0, end.x, end.y, 0, false));
            canvas.dispatchEvent(new MouseEvent(canvas, MouseEvent.MOUSE_RELEASED, 0, 0, end.x, end.y, 1, false));
            assertEquals("2", table.getValueAt(3, 0), "dragging a point keeps its gear");
            assertEquals(30.0, ConfigurationImageGetterSetter.getArrayValues(yField, image)[3][0]);
            assertEquals(5.0, ConfigurationImageGetterSetter.getArrayValues(yField, image)[2][0]);
        });
    }

    @Test
    public void fieldLimitsResolveExpressionsWithoutUsingPlotBounds() throws Throwable {
        String text = "[Constants]\npage = 1\n"
            + "xBins = array, S16, 0, [2], \"C\", 1, 0, -100, { fieldHigh }, 0\n"
            + "yBins = array, F32, 4, [2], \"mg\", 1, 0\n"
            + "metric = scalar, U08, 12, \"\", 1, 0, 0, 1, 0\n"
            + "[OutputChannels]\nfieldHigh = { metric ? 200 : 400 }\n"
            + "[CurveEditor]\ncurve = limits, \"Field limits\"\n"
            + "xAxis = -40, 120, 9\nyAxis = -10, 10, 9\nxBins = xBins\nyBins = yBins\n";
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(meta.getnPages()).thenReturn(1);
        when(meta.getPageSize(0)).thenReturn(16);
        when(meta.getSignature()).thenReturn("test");
        IniFileModel ini = IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII))), "test", meta);
        for (int mode = 0; mode < 3; mode++) {
            // A missing image must not turn an unresolved bound into zero or a plot-axis limit.
            // readNumericValue currently requests four bytes even for the U08 flag at offset 12.
            ConfigurationImage image = mode == 2 ? null : ConfigurationImageTestHelper.newLittleEndian(16);
            if (image != null) {
                image.getContent()[12] = (byte) mode;
                ConfigurationImageGetterSetter.setArrayValues((ArrayIniField) ini.findIniField("xBins").get(),
                    image, new Double[]{-50.0, 150.0});
                ConfigurationImageGetterSetter.setArrayValues((ArrayIniField) ini.findIniField("yBins").get(),
                    image, new Double[]{-25.0, 55.0});
            }
            int expectedMax = mode == 0 ? 400 : mode == 1 ? 200 : 999;
            SwingUtilities.invokeAndWait(() -> {
                CurveWidget widget = new CurveWidget(ini.getCurves().get("limits"), ini, image);
                JTable table = findTable(widget.getContentPane());
                JPanel canvas = (JPanel) widget.getContentPane().getComponent(0);
                canvas.setSize(470, 360);
                for (int row = 0; row < 2; row++) {
                    table.changeSelection(row, 1, false, false);
                    assertTrue(hasColor(render(canvas), CalibrationColorPalette.selection()));
                }
                edit(table, 0, 0, "-999");
                assertEquals("-100", table.getValueAt(0, 0));
                edit(table, 1, 0, "999");
                assertEquals(Integer.toString(expectedMax), table.getValueAt(1, 0));
                edit(table, 0, 1, "-500");
                assertEquals("-500", table.getValueAt(0, 1));
                edit(table, 1, 1, "1000");
                assertEquals("1000", table.getValueAt(1, 1));
                table.changeSelection(1, 1, false, false);
                assertTrue(hasColor(render(canvas), CalibrationColorPalette.selection()));
                AtomicInteger edits = new AtomicInteger();
                widget.setOnEdit(edits::incrementAndGet);
                for (String invalid : new String[]{"NaN", "Infinity", "-Infinity"}) {
                    edit(table, 1, 1, invalid);
                    assertEquals("1000", table.getValueAt(1, 1));
                }
                assertEquals(0, edits.get());
                if (image != null) {
                    assertArrayEquals(new Double[][]{{-500.0}, {1000.0}},
                        ConfigurationImageGetterSetter.getArrayValues((ArrayIniField) ini.findIniField("yBins").get(), image));
                }
            });
        }
    }

    @Test
    public void draggingUsesOneScaleUntilRelease() throws Throwable {
        IniFileModel ini = readPrimingIni();
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(24);
        ArrayIniField xField = (ArrayIniField) ini.findIniField("primeBins").get();
        ArrayIniField yField = (ArrayIniField) ini.findIniField("primeValues").get();
        ConfigurationImageGetterSetter.setArrayValues(xField, image,
            new Double[]{-40.0, -20.0, 0.0, 20.0, 40.0, 60.0, 80.0, 100.0});
        ConfigurationImageGetterSetter.setArrayValues(yField, image,
            new Double[]{755.0, 605.0, 265.0, 140.0, 75.0, 50.0, 45.0, 40.0});
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = new CurveWidget(ini.getCurves().get("primingPulse"), ini, image);
            CurveWidget.CurveCanvas canvas = (CurveWidget.CurveCanvas) widget.getContentPane().getComponent(0);
            canvas.setSize(470, 360);
            JTable table = findTable(widget.getContentPane());
            table.changeSelection(3, 1, false, false);
            Point start = canvas.worldToCanvas(20, 140);
            Point end = canvas.worldToCanvas(20, 1200);
            canvas.dispatchEvent(new MouseEvent(canvas, MouseEvent.MOUSE_PRESSED, 0, 0, start.x, start.y, 1, false));
            for (int i = 0; i < 2; i++) {
                canvas.dispatchEvent(new MouseEvent(canvas, MouseEvent.MOUSE_DRAGGED, 0, 0, end.x, end.y, 0, false));
                assertEquals("800", table.getValueAt(3, 1), "an off-plot drag stops at the plot's top");
                assertEquals(end, canvas.worldToCanvas(20, 1200), "scale stays fixed during the gesture");
                assertFalse(hasCurveOutsidePlot(render(canvas)), "off-plot drag must not paint over the title");
            }
            canvas.dispatchEvent(new MouseEvent(canvas, MouseEvent.MOUSE_RELEASED, 0, 0, end.x, end.y, 1, false));
            assertEquals(800.0, ConfigurationImageGetterSetter.getArrayValues(yField, image)[3][0]);
            assertEquals(end, canvas.worldToCanvas(20, 1200), "the scale does not change on release");
            assertTrue(hasColor(render(canvas), CalibrationColorPalette.selection()), "released point is visible");
        });
    }

    /** The priming curve: the first point (-40 C, 755 mg) is the tallest, so it sets the Y scale. */
    private static ConfigurationImage primingImage(IniFileModel ini) {
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(24);
        ConfigurationImageGetterSetter.setArrayValues((ArrayIniField) ini.findIniField("primeBins").get(), image,
            new Double[]{-40.0, -20.0, 0.0, 20.0, 40.0, 60.0, 80.0, 100.0});
        ConfigurationImageGetterSetter.setArrayValues((ArrayIniField) ini.findIniField("primeValues").get(), image,
            new Double[]{755.0, 605.0, 265.0, 140.0, 75.0, 50.0, 45.0, 40.0});
        return image;
    }

    private static void drag(JPanel canvas, Point from, Point to) {
        canvas.dispatchEvent(new MouseEvent(canvas, MouseEvent.MOUSE_PRESSED, 0, 0, from.x, from.y, 1, false));
        canvas.dispatchEvent(new MouseEvent(canvas, MouseEvent.MOUSE_DRAGGED, 0, 0, to.x, to.y, 0, false));
        canvas.dispatchEvent(new MouseEvent(canvas, MouseEvent.MOUSE_RELEASED, 0, 0, to.x, to.y, 1, false));
    }

    @Test
    public void descendingXAxisKeepsBinsAscendingWhenDraggingAndFitting() throws Throwable {
        IniFileModel ini = readCurveIni("[Constants]\npage = 1\n"
            + "efficiency = array, U08, 0, [4], \"%\", 0.5, 0, 50, 100, 1\n"
            + "retard = array, U16, 4, [4], \"deg\", 0.1, 0, 0, 180, 1\n"
            + "[CurveEditor]\ncurve = sparkCurve, \"Target Spark Efficiency\"\n"
            + "columnLabel = \"Target efficiency (%)\", \"Retard (deg)\"\n"
            + "xAxis = 100, 50, 11\nyAxis = 0, 40, 9\n"
            + "xBins = efficiency\nyBins = retard\n");
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(20);
        ConfigurationImageGetterSetter.setArrayValues((ArrayIniField) ini.findIniField("efficiency").get(), image,
            new Double[]{60.0, 70.0, 90.0, 100.0});
        ConfigurationImageGetterSetter.setArrayValues((ArrayIniField) ini.findIniField("retard").get(), image,
            new Double[]{33.0, 27.0, 14.0, 0.0});

        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = new CurveWidget(ini.getCurves().get("sparkCurve"), ini, image);
            CurveWidget.CurveCanvas canvas = (CurveWidget.CurveCanvas) widget.getContentPane().getComponent(0);
            canvas.setSize(570, 300);
            render(canvas);
            Point left = canvas.worldToCanvas(100, 0);
            Point right = canvas.worldToCanvas(50, 0);
            assertTrue(left.x < right.x);
            assertEquals((left.x + right.x) / 2, canvas.worldToCanvas(75, 0).x);
            assertEquals(120, Byte.toUnsignedInt(image.getContent()[0]));
            assertEquals(200, Byte.toUnsignedInt(image.getContent()[3]));

            Point from = canvas.worldToCanvas(70, 27);
            drag(canvas, from, canvas.worldToCanvas(75.5, 27));
            assertEquals(151, Byte.toUnsignedInt(image.getContent()[1]));
            assertEquals(270, image.getByteBuffer(6, 2).getShort());

            widget.getFitToLimitsButtonForTests().doClick();
            assertEquals(left.x, canvas.worldToCanvas(100, 0).x);
            assertEquals(right.x, canvas.worldToCanvas(50, 0).x);
        });
    }

    @Test
    public void grabbingAPointOffCentreAndDraggingStraightDownKeepsItsX() throws Throwable {
        // The point moves by the drag, not to the mouse: a vertical drag that grabbed the point
        // 4 px right of its centre keeps it at -40 C (it used to snap to -38 C).
        IniFileModel ini = readPrimingIni();
        ConfigurationImage image = primingImage(ini);
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = new CurveWidget(ini.getCurves().get("primingPulse"), ini, image);
            CurveWidget.CurveCanvas canvas = (CurveWidget.CurveCanvas) widget.getContentPane().getComponent(0);
            canvas.setSize(470, 360);
            Point first = canvas.worldToCanvas(-40, 755);
            drag(canvas, new Point(first.x + 4, first.y), new Point(first.x + 4, first.y + 30));
            assertEquals(-40.0, ConfigurationImageGetterSetter.getArrayValues(
                (ArrayIniField) ini.findIniField("primeBins").get(), image)[0][0]);
        });
    }

    @Test
    public void releasingADragOfTheTallestPointKeepsTheScale() throws Throwable {
        // Lowering the tallest point used to refit the Y axis on release (0..800 -> 0..700), so points
        // whose values did not change jumped on screen. The scale now only grows while editing.
        IniFileModel ini = readPrimingIni();
        ConfigurationImage image = primingImage(ini);
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = new CurveWidget(ini.getCurves().get("primingPulse"), ini, image);
            CurveWidget.CurveCanvas canvas = (CurveWidget.CurveCanvas) widget.getContentPane().getComponent(0);
            canvas.setSize(470, 360);
            Point second = canvas.worldToCanvas(-20, 605);
            Point first = canvas.worldToCanvas(-40, 755);
            drag(canvas, first, new Point(first.x, first.y + 30));
            assertEquals(605.0, ConfigurationImageGetterSetter.getArrayValues(
                (ArrayIniField) ini.findIniField("primeValues").get(), image)[1][0], "the second point's value is unchanged");
            assertEquals(second, canvas.worldToCanvas(-20, 605), "and it stays where it was drawn");
        });
    }

    @Test
    public void notBurnedCountAppearingKeepsTheCurveHeight() throws Throwable {
        // The "1 cell not burned" line under the table is reserved while hidden: when it appeared on the
        // first edit, the window grew the row it shares with the plot and the curve looked taller.
        IniFileModel ini = readPrimingIni();
        ConfigurationImage burned = primingImage(ini);
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = new CurveWidget(ini.getCurves().get("primingPulse"), ini, burned.clone());
            widget.setBurnedImage(() -> burned);
            int before = widget.getContentPane().getPreferredSize().height;
            JTable table = findTable(widget.getContentPane());
            edit(table, 1, 1, "500");
            widget.refreshUnburnedMarks();
            assertEquals("1 cell not burned", widget.getUnburnedCountLabelForTests().getText());
            assertEquals(before, widget.getContentPane().getPreferredSize().height,
                "the curve's panel asks for the same height once the label shows");
        });
    }

    /** Like the IAT fuel multiplier: values may go 0..5, the INI plots 0..2. */
    private static IniFileModel readRatioIni() throws Throwable {
        String text = "[Constants]\npage = 1\n"
            + "ratioBins = array, F32, 0, [4], \"C\", 1, 0, -40, 150, 0\n"
            + "ratioValues = array, F32, 16, [4], \"ratio\", 1, 0, 0, 5, 2\n"
            + "[CurveEditor]\ncurve = ratioCurve, \"Ratio\"\n"
            + "columnLabel = \"Temperature\", \"Ratio\"\n"
            + "xAxis = -40, 120, 9\nyAxis = 0, 2, 11\n"
            + "xBins = ratioBins\nyBins = ratioValues\n";
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(meta.getnPages()).thenReturn(1);
        when(meta.getPageSize(0)).thenReturn(32);
        when(meta.getSignature()).thenReturn("test");
        return IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII))), "test", meta);
    }

    private static ConfigurationImage ratioImage(IniFileModel ini) {
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(32);
        ConfigurationImageGetterSetter.setArrayValues((ArrayIniField) ini.findIniField("ratioBins").get(), image,
            new Double[]{-40.0, 0.0, 40.0, 80.0});
        ConfigurationImageGetterSetter.setArrayValues((ArrayIniField) ini.findIniField("ratioValues").get(), image,
            new Double[]{1.0, 1.0, 1.0, 1.0});
        return image;
    }

    @Test
    public void draggingAPointAboveThePlotStopsAtItsEdge() throws Throwable {
        // The point used to follow the mouse up to the field limit (5), out of the plot (0..2), and on
        // release the scale grew, so the whole curve was drawn smaller. It now stops at the plot's top.
        IniFileModel ini = readRatioIni();
        ConfigurationImage image = ratioImage(ini);
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = new CurveWidget(ini.getCurves().get("ratioCurve"), ini, image);
            CurveWidget.CurveCanvas canvas = (CurveWidget.CurveCanvas) widget.getContentPane().getComponent(0);
            canvas.setSize(470, 360);
            Point still = canvas.worldToCanvas(-40, 1.0);
            Point second = canvas.worldToCanvas(0, 1.0);
            drag(canvas, second, canvas.worldToCanvas(0, 3.0));
            assertEquals(2.0, ConfigurationImageGetterSetter.getArrayValues(
                (ArrayIniField) ini.findIniField("ratioValues").get(), image)[1][0], "the value stops at the plot's top");
            assertEquals(still, canvas.worldToCanvas(-40, 1.0), "a point that did not change stays where it was drawn");
        });
    }

    /** A curve beside a VE blend table is narrow: its toolbar wraps "Fit to limits" onto a second line and grows to show it. */
    @Test
    public void narrowCurveToolbarShowsTheWrappedFitToLimitsButton() throws Throwable {
        IniFileModel ini = readRatioIni();
        ConfigurationImage image = ratioImage(ini);
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = new CurveWidget(ini.getCurves().get("ratioCurve"), ini, image);
            JPanel content = widget.getContentPane();
            JToggleButton fit = widget.getFitToLimitsButtonForTests();
            assertTrue(fit.getParent().isVisible() && fit.isVisible(), "the curve has limits to fit to");
            Container toolbar = fit.getParent().getParent();
            // between its minimum and preferred widths, as beside a VE blend table on a laptop
            content.setSize((toolbar.getPreferredSize().width + toolbar.getMinimumSize().width) / 2, 500);
            for (int pass = 0; pass < 3; pass++) {
                layOutTree(content);
            }
            Container group = fit.getParent();
            assertTrue(group.getY() > 0, "Fit to limits wrapped onto a second line");
            assertTrue(group.getY() + group.getHeight() <= toolbar.getHeight() - toolbar.getInsets().bottom,
                "the toolbar is two lines tall, so the wrapped button shows whole");
            assertTrue(group.getX() + group.getWidth() <= toolbar.getWidth(), "and inside its width");
        });
    }

    private static void layOutTree(Container container) {
        container.doLayout();
        for (Component child : container.getComponents()) {
            if (child instanceof Container) {
                layOutTree((Container) child);
            }
        }
    }

    @Test
    public void fitToLimitsPlotsTheWholeRangeSoADragReachesTheLimit() throws Throwable {
        IniFileModel ini = readRatioIni();
        ConfigurationImage image = ratioImage(ini);
        ArrayIniField values = (ArrayIniField) ini.findIniField("ratioValues").get();
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = new CurveWidget(ini.getCurves().get("ratioCurve"), ini, image);
            CurveWidget.CurveCanvas canvas = (CurveWidget.CurveCanvas) widget.getContentPane().getComponent(0);
            canvas.setSize(470, 360);
            JToggleButton fit = widget.getFitToLimitsButtonForTests();
            assertTrue(fit.getParent().getParent().isVisible(), "the toggle shows for a field with limits");
            assertFalse(fit.isSelected(), "curves open at the INI's suggested range");
            Point top = canvas.worldToCanvas(0, 2);

            fit.doClick();
            assertTrue(canvas.worldToCanvas(0, 2).y > top.y, "2.0 is no longer the top of the plot");
            drag(canvas, canvas.worldToCanvas(0, 1.0), canvas.worldToCanvas(0, 5.0));
            assertEquals(5.0, ConfigurationImageGetterSetter.getArrayValues(values, image)[1][0], 0.05,
                "a drag reaches the field's limit");

            fit.doClick();
            assertEquals(5.0, ConfigurationImageGetterSetter.getArrayValues(values, image)[1][0], 0.05,
                "switching back keeps the values");
            Point five = canvas.worldToCanvas(0, 5.0);
            assertTrue(five.y >= 20, "the INI range widens to keep a value beyond it on the plot");
        });
    }

    @Test
    public void curveValuesAreCenteredLikeTableValues() throws Throwable {
        IniFileModel ini = readPrimingIni();
        ConfigurationImage image = primingImage(ini);
        SwingUtilities.invokeAndWait(() -> {
            JTable table = findTable(new CurveWidget(ini.getCurves().get("primingPulse"), ini, image).getContentPane());
            for (int column = 0; column < 2; column++) {
                JLabel cell = (JLabel) table.prepareRenderer(table.getCellRenderer(0, column), 0, column);
                assertEquals(SwingConstants.CENTER, cell.getHorizontalAlignment(), "column " + column);
            }
        });
    }

    @Test
    public void curveValuesKeepTheIniDigits() {
        // Like table values: 1.00 beside 0.72, not 1.0 beside 0.72, and never scientific notation.
        assertEquals("1.00", CurveWidget.formatValue(1.0, 2));
        assertEquals("0.72", CurveWidget.formatValue(0.72, 2));
        assertEquals("-40.0", CurveWidget.formatValue(-40, 1));
        assertEquals("0.0001", CurveWidget.formatValue(0.0001, 4));
        assertEquals("755", CurveWidget.formatValue(755.4, 0));
    }

    private static BufferedImage render(JPanel canvas) {
        BufferedImage image = new BufferedImage(canvas.getWidth(), canvas.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            canvas.paint(graphics);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    private static boolean hasColor(BufferedImage image, Color color) {
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (image.getRGB(x, y) == color.getRGB()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasCurveOutsidePlot(BufferedImage image) {
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (x >= 50 && x <= image.getWidth() - 20 && y >= 20 && y <= image.getHeight() - 40) {
                    continue;
                }
                Color pixel = new Color(image.getRGB(x, y));
                int red = pixel.getRed();
                int green = pixel.getGreen();
                int blue = pixel.getBlue();
                // Include antialiased orange/green/magenta over black; exclude red labels and white text.
                if ((red > green && green > 0 && blue == 0)
                        || (green > red && red == blue) || (red == blue && red > green)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Test
    public void referenceMapUsesInterfaceUnits() throws Throwable {
        String text = "[Constants]\npage = 1\n"
            + "metric = bits, U08, 0, [1:1], \"Imperial\", \"Metric\"\n"
            + "rpm = array, U16, 2, [2], \"RPM\", 1, 0, 0, 9000, 0\n"
            + "map = array, F32, 6, [2], \"MAP\", {metric ? 1 : 0.145038}, 0, 0, {metric ? 650 : 650 * 0.145038}, 2\n"
            + "[CurveEditor]\ncurve = referenceMap, \"Reference MAP\"\n"
            + "xAxis = 0, 9000, 10\nyAxis = 0, {metric ? 400 : 58}, 9\n"
            + "xBins = rpm\nyBins = map\n";
        IniFileModel ini = readCurveIni(text);
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(20);
        image.getByteBuffer(6, 4).putFloat(101.3f);
        image.getByteBuffer(10, 4).putFloat(128.5f);
        ConfigurationImage burned = image.clone();
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = new CurveWidget(ini.getCurves().get("referenceMap"), ini, image);
            widget.setBurnedImage(() -> burned);
            widget.setRamImage(() -> burned);
            JTable table = findTable(widget.getContentPane());
            assertArrayEquals(burned.getContent(), image.getContent());
            assertEquals("14.69", table.getValueAt(0, 1));
            assertEquals("18.64", table.getValueAt(1, 1));
            edit(table, 0, 1, "18.64");
            assertEquals(18.64 / 0.145038, image.getByteBuffer(6, 4).getFloat(), 0.001);
            assertEquals("14.69", widget.burnedCellText(0, 1));
            assertEquals("14.69", widget.ramCellText(0, 1));
            assertNull(widget.burnedCellText(1, 1));

            // The field allows 650 kPa, even though the suggested plot ends at 58 psi.
            edit(table, 0, 1, "128.5");
            assertEquals("94.27", table.getValueAt(0, 1));
            assertEquals(650, image.getByteBuffer(6, 4).getFloat(), 0.001);

            // Reuse the same INI in Metric mode without carrying over the Imperial scale.
            image.getContent()[0] = 2;
            CurveWidget metric = new CurveWidget(ini.getCurves().get("referenceMap"), ini, image);
            JTable metricTable = findTable(metric.getContentPane());
            assertEquals("650.00", metricTable.getValueAt(0, 1));
            edit(metricTable, 0, 1, "128.5");
            assertEquals(128.5, image.getByteBuffer(6, 4).getFloat(), 0.001);

            // A secondary page has its own data, but the selector is on the main page.
            CurveWidget secondary = new CurveWidget(ini.getCurves().get("referenceMap"), ini, burned, image, true);
            assertEquals("101.30", findTable(secondary.getContentPane()).getValueAt(0, 1));
        });
    }

    @Test
    public void temperatureBinsTranslateBeforeScaling() throws Throwable {
        String text = "[Constants]\npage = 1\n"
            + "metric = scalar, U08, 0, \"\", 1, 0, 0, 1, 0\n"
            + "temp = array, S16, 2, [2], \"Temp\", {metric ? 1 : 1.8}, {metric ? 0 : 17.77777}, -40, 482, 0\n"
            + "rpm = array, U16, 6, [2], \"RPM\", 1, 0, 0, 9000, 0\n"
            + "[CurveEditor]\ncurve = warmup, \"Warmup\"\n"
            + "xAxis = -40, 248, 9\nyAxis = 0, 9000, 10\n"
            + "xBins = temp\nyBins = rpm\n";
        IniFileModel ini = readCurveIni(text);
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(20);
        image.getByteBuffer(4, 2).putShort((short) 100);
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = new CurveWidget(ini.getCurves().get("warmup"), ini, image);
            JTable table = findTable(widget.getContentPane());
            assertEquals("32", table.getValueAt(0, 0));
            assertEquals("212", table.getValueAt(1, 0));
            edit(table, 0, 0, "68");
            assertEquals(20, image.getByteBuffer(2, 2).getShort());
            assertEquals(100, image.getByteBuffer(4, 2).getShort());
        });
    }

    @Test
    public void coolantLimitEdit() throws Throwable {
        IniFileModel ini = readIni();
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(20);
        image.getContent()[16] = 1; // Metric interface
        ArrayIniField xField = (ArrayIniField) ini.findIniField("cltRevLimitRpmBins").get();
        ArrayIniField yField = (ArrayIniField) ini.findIniField("cltRevLimitRpm").get();
        ConfigurationImageGetterSetter.setArrayValues(xField, image, new Double[]{-20.0, 0.0, 11.0, 11.0});
        ConfigurationImageGetterSetter.setArrayValues(yField, image, new Double[]{3000.0, 6000.0, 6000.0, 2000.0});

        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = new CurveWidget(ini.getCurves().get("cltRevLimitCurve"), ini, image);
            AtomicInteger edits = new AtomicInteger();
            widget.setOnEdit(edits::incrementAndGet);
            JTable table = findTable(widget.getContentPane());
            table.changeSelection(3, 0, false, false);
            assertTrue(table.editCellAt(3, 0));
            ((JTextField) table.getEditorComponent()).setText("115");
            assertTrue(table.getCellEditor().stopCellEditing());

            // Issue #10218: the fix must preserve the entered 115 in the table and tune.
            assertEquals("115", table.getValueAt(3, 0));
            assertArrayEquals(new Double[][]{{-20.0}, {0.0}, {11.0}, {115.0}},
                ConfigurationImageGetterSetter.getArrayValues(xField, image));
            assertArrayEquals(new Double[][]{{3000.0}, {6000.0}, {6000.0}, {2000.0}},
                ConfigurationImageGetterSetter.getArrayValues(yField, image));
            assertEquals(1, edits.get());

            // The selected 115 C / 2000 RPM point must be visible on the -40..120 plot.
            table.changeSelection(3, 0, false, false);
            JPanel canvas = (JPanel) widget.getContentPane().getComponent(0);
            canvas.setSize(470, 360);
            BufferedImage rendered = new BufferedImage(470, 360, BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = rendered.createGraphics();
            try {
                canvas.paint(graphics);
            } finally {
                graphics.dispose();
            }
            assertEquals(CalibrationColorPalette.selection().getRGB(), rendered.getRGB(437, 245));

            canvas.dispatchEvent(new MouseEvent(canvas, MouseEvent.MOUSE_PRESSED, 0, 0, 437, 245, 1, false));
            canvas.dispatchEvent(new MouseEvent(canvas, MouseEvent.MOUSE_DRAGGED, 0, 0, 450, 95, 0, false));
            canvas.dispatchEvent(new MouseEvent(canvas, MouseEvent.MOUSE_RELEASED, 0, 0, 450, 95, 1, false));
            assertEquals(120.0, ConfigurationImageGetterSetter.getArrayValues(xField, image)[3][0]);
            assertEquals(6000.0, ConfigurationImageGetterSetter.getArrayValues(yField, image)[3][0]);
            assertEquals(2, edits.get());
        });
    }

    @Test
    public void metricEditsRespectResolvedLimitsAndNeighbours() throws Throwable {
        checkCoolantLimits(1, 200);
    }

    @Test
    public void imperialEditsRespectResolvedLimitsAndNeighbours() throws Throwable {
        checkCoolantLimits(0, 200);
    }

    private static void checkCoolantLimits(int metric, int maximum) throws Throwable {
        IniFileModel ini = readIni();
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(20);
        image.getContent()[16] = (byte) metric;
        ArrayIniField xField = (ArrayIniField) ini.findIniField("cltRevLimitRpmBins").get();
        ConfigurationImageGetterSetter.setArrayValues(xField, image, new Double[]{-20.0, 0.0, 11.0, 115.0});
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = new CurveWidget(ini.getCurves().get("cltRevLimitCurve"), ini, image);
            JTable table = findTable(widget.getContentPane());
            edit(table, 3, 0, "999");
            assertEquals(Integer.toString(maximum), table.getValueAt(3, 0));
            edit(table, 0, 0, "-100");
            assertEquals("-40", table.getValueAt(0, 0));
            edit(table, 1, 0, "100");
            assertEquals("11", table.getValueAt(1, 0));
            edit(table, 2, 1, "9000");
            assertEquals("9000", table.getValueAt(2, 1));
            assertEquals((double) maximum, ConfigurationImageGetterSetter.getArrayValues(xField, image)[3][0]);
        });
    }

    @Test
    public void axisExpressionsUseEachTuneWithoutChangingIniMetadata() throws Throwable {
        IniFileModel ini = readIni();
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(20);
        image.getContent()[16] = 1;
        assertEquals(120, ini.getCurves().get("cltRevLimitCurve").getxAxis().resolve(ini, image).getMax());
        image.getContent()[16] = 0;
        assertEquals(248, ini.getCurves().get("cltRevLimitCurve").getxAxis().resolve(ini, image).getMax());
        assertEquals(496.0, ExpressionEvaluator.evaluateNumericExpression("{ nestedLimit }", ini, image));
        assertNull(ExpressionEvaluator.evaluateNumericExpression("{ cyclicA }", ini, image));
        assertNull(ExpressionEvaluator.evaluateNumericExpression("{ unknownLimit }", ini, image));
    }

    /** Users with regional settings type a comma as the decimal separator. */
    @Test
    public void commaDecimalSeparator() throws Throwable {
        String text = "[Constants]\npage = 1\n"
            + "curveBins = array, F32, 0, [2], \"C\", 1, 0, 0, 100, 1\n"
            + "curveValues = array, F32, 8, [2], \"%\", 1, 0, 0, 100, 1\n"
            + "[CurveEditor]\ncurve = c, \"Curve\"\ncolumnLabel = \"X\", \"Y\"\n"
            + "xAxis = 0, 100, 5\nyAxis = 0, 100, 5\nxBins = curveBins\nyBins = curveValues\n";
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(meta.getnPages()).thenReturn(1);
        when(meta.getPageSize(0)).thenReturn(16);
        when(meta.getSignature()).thenReturn("test");
        IniFileModel ini = IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII))), "test", meta);
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(16);
        ArrayIniField xField = (ArrayIniField) ini.findIniField("curveBins").get();
        ArrayIniField yField = (ArrayIniField) ini.findIniField("curveValues").get();
        ConfigurationImageGetterSetter.setArrayValues(xField, image, new Double[]{10.0, 20.0});
        ConfigurationImageGetterSetter.setArrayValues(yField, image, new Double[]{50.0, 60.0});

        SwingUtilities.invokeAndWait(() -> {
            JTable table = findTable(new CurveWidget(ini.getCurves().get("c"), ini, image).getContentPane());
            edit(table, 0, 1, "52,5");
            assertEquals(52.5, ConfigurationImageGetterSetter.getArrayValues(yField, image)[0][0], 0.001, "value");
            edit(table, 1, 0, "25,5");
            assertEquals(25.5, ConfigurationImageGetterSetter.getArrayValues(xField, image)[1][0], 0.001, "axis");
        });
    }

    @Test
    public void selectedCellsKeepTheirColourUnderTheTintAndGetOneOutline() throws Throwable {
        IniFileModel ini = readIni();
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(20);
        SwingUtilities.invokeAndWait(() -> {
            JTable table = findTable(new CurveWidget(ini.getCurves().get("cltRevLimitCurve"), ini, image).getContentPane());
            Color unselected = table.prepareRenderer(table.getCellRenderer(0, 1), 0, 1).getBackground();
            table.changeSelection(0, 1, false, false);
            table.changeSelection(1, 1, false, true);

            JComponent first = (JComponent) table.prepareRenderer(table.getCellRenderer(0, 1), 0, 1);
            assertEquals(CalibrationColorPalette.selected(unselected), first.getBackground());
            javax.swing.border.Border outline = ((javax.swing.border.CompoundBorder) first.getBorder()).getOutsideBorder();
            assertEquals(new Insets(2, 2, 0, 2), outline.getBorderInsets(first), "no line between the two selected cells");
        });
    }

    private static void edit(JTable table, int row, int column, String value) {
        table.changeSelection(row, column, false, false);
        table.setValueAt(value, row, column);
    }

    private static IniFileModel readIni() throws Throwable {
        String text = "[Constants]\npage = 1\n"
            + "cltRevLimitRpmBins = array, S16, 0, [4], \"C\", 1, 0, -40, 200, 0\n"
            + "cltRevLimitRpm = array, U16, 8, [4], \"RPM\", 1, 0, 0, 20000, 0\n"
            + "useMetricOnInterface = scalar, U08, 16, \"\", 1, 0, 0, 1, 0\n"
            + "[OutputChannels]\ncltHighXaxis = { useMetricOnInterface ? 120 : 248 }\n"
            + "nestedLimit = { cltHighXaxis * 2 }\ncyclicA = { cyclicB }\ncyclicB = { cyclicA }\n"
            + "[CurveEditor]\ncurve = cltRevLimitCurve, \"Engine Temperature RPM Limit\"\n"
            + "columnLabel = \"Coolant\", \"RPM Limit\"\n"
            + "xAxis = -40, { cltHighXaxis }, 9\nyAxis = 0, 8000, 9\n"
            + "xBins = cltRevLimitRpmBins\nyBins = cltRevLimitRpm\n";
        return readCurveIni(text);
    }

    private static IniFileModel readCurveIni(String text) throws Throwable {
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(meta.getnPages()).thenReturn(1);
        when(meta.getPageSize(0)).thenReturn(20);
        when(meta.getSignature()).thenReturn("test");
        return IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII))), "test", meta);
    }

    private static JTable findTable(Container container) {
        for (Component child : container.getComponents()) {
            if (child instanceof JTable) {
                return (JTable) child;
            }
            if (child instanceof Container) {
                JTable table = findTable((Container) child);
                if (table != null) {
                    return table;
                }
            }
        }
        return null;
    }
}
