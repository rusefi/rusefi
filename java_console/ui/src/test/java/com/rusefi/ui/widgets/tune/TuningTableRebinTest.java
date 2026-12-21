package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.TableModel;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.ini.field.PcVariableArrayIniField;
import com.rusefi.config.FieldType;
import com.rusefi.core.preferences.storage.Node;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** {@link TuningTableView#applyRebin}: axes and resampled values written as one edit. */
class TuningTableRebinTest {
    private final ArrayIniField timing = new ArrayIniField("timing", 0, FieldType.UINT8, 3, 2, "", 1, "0", "255", "0");
    private final ArrayIniField rpm = new ArrayIniField("rpm", 0, FieldType.UINT16, 3, 1, "RPM", 1, "0", "8000", "0");
    private final ArrayIniField load = new ArrayIniField("load", 6, FieldType.UINT16, 1, 2, "kPa", 1, "0", "300", "0");
    private final ConfigurationImage timingImage = ConfigurationImageTestHelper.newLittleEndian(6);
    private final ConfigurationImage axisImage = ConfigurationImageTestHelper.newLittleEndian(10);
    private final IniFileModel ini = mock(IniFileModel.class);
    private final AtomicInteger edits = new AtomicInteger();

    TuningTableRebinTest() {
        ConfigurationImageGetterSetter.setArrayValues(timing, timingImage,
            new Double[][]{{10.0, 20.0, 30.0}, {40.0, 50.0, 60.0}});
        ConfigurationImageGetterSetter.setArrayValues(rpm, axisImage, new Double[][]{{1000.0, 2500.0, 6000.0}});
        ConfigurationImageGetterSetter.setArrayValues(load, axisImage, new Double[][]{{40.0}, {120.0}});
        TableModel definition = mock(TableModel.class);
        when(ini.getTable("ignition")).thenReturn(definition);
        when(definition.getZBinsConstant()).thenReturn("timing");
        when(definition.getXBinsConstant()).thenReturn("rpm");
        when(definition.getYBinsConstant()).thenReturn("load");
        when(ini.findIniField("timing")).thenReturn(Optional.of(timing));
        when(ini.findIniField("rpm")).thenReturn(Optional.of(rpm));
        when(ini.findIniField("load")).thenReturn(Optional.of(load));
    }

    @Test
    void xAxisRebinKeepsTheValuesTheEcuUsed() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TuningTableView view = view(new Node(), false);
            // 4250.4 is stored as 4250; the values are resampled there
            assertNull(view.applyRebin(new Double[]{1000.0, 4250.4, 6000.0}, null));
            assertArrayEquals(new Double[]{1000.0, 4250.0, 6000.0}, storedRpm());
            assertArrayEquals(new Double[]{40.0, 120.0}, storedLoad());
            assertArrayEquals(new Double[][]{{10.0, 25.0, 30.0}, {40.0, 55.0, 60.0}}, storedTiming());
            assertEquals(1, edits.get(), "One notification for axis and values");
            JTable table = view.getTableForTests();
            assertEquals("4250", table.getColumnName(2));
            assertEquals("55", table.getValueAt(0, 2), "The top row is the highest load");
        });
    }

    @Test
    void bothAxesRebinTogether() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TuningTableView view = view(new Node(), false);
            assertNull(view.applyRebin(new Double[]{1000.0, 4250.0, 6000.0}, new Double[]{80.0, 120.0}));
            assertArrayEquals(new Double[]{80.0, 120.0}, storedLoad());
            assertArrayEquals(new Double[][]{{25.0, 40.0, 45.0}, {40.0, 55.0, 60.0}}, storedTiming());
            assertEquals("80", view.getTableForTests().getValueAt(1, 0));
            assertEquals(1, edits.get());
        });
    }

    @Test
    void shownOrientationMapsBackToStoredAxes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            settings.getChild("ignition").setBoolProperty("flip_xy", true);
            settings.getChild("ignition").setBoolProperty("invert_x", true);
            TuningTableView view = view(settings, false);
            JTable table = view.getTableForTests();
            assertEquals("120", table.getColumnName(1), "Shown X is load, highest first");
            // shown in displayed (inverted) order: stored load becomes 80, 120
            assertNull(view.applyRebin(new Double[]{120.0, 80.0}, null));
            assertArrayEquals(new Double[]{80.0, 120.0}, storedLoad());
            assertArrayEquals(new Double[]{1000.0, 2500.0, 6000.0}, storedRpm());
            assertArrayEquals(new Double[][]{{25.0, 35.0, 45.0}, {40.0, 50.0, 60.0}}, storedTiming());
            assertEquals("80", table.getColumnName(2));
        });
    }

    @Test
    void invalidBreakpointsWriteNothing() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TuningTableView view = view(new Node(), false);
            byte[] values = timingImage.getContent().clone();
            byte[] axes = axisImage.getContent().clone();
            assertEquals("X axis: Breakpoint 3 (2000) must be greater than breakpoint 2 (2500)",
                view.applyRebin(new Double[]{1000.0, 2500.0, 2000.0}, null));
            assertEquals("X axis: Breakpoint 3 (9000) is outside 0 to 8000",
                view.applyRebin(new Double[]{1000.0, 2500.0, 9000.0}, null));
            assertEquals("The X axis needs 3 breakpoints",
                view.applyRebin(new Double[]{1000.0, 6000.0}, null));
            assertEquals("X axis: Breakpoint 2 (1000) must be greater than breakpoint 1 (1000)"
                    + " once stored with the axis precision",
                view.applyRebin(new Double[]{1000.0, 1000.4, 6000.0}, null));
            // a valid X with an invalid Y writes neither
            assertEquals("Y axis: Breakpoint 2 (40) must be greater than breakpoint 1 (80)",
                view.applyRebin(new Double[]{1000.0, 4250.0, 6000.0}, new Double[]{80.0, 40.0}));
            assertNull(view.applyRebin(new Double[]{1000.0, 2500.0, 6000.0}, new Double[]{40.0, 120.0}),
                "Unchanged axes are not an error");
            assertArrayEquals(values, timingImage.getContent());
            assertArrayEquals(axes, axisImage.getContent());
            assertEquals(0, edits.get());
        });
    }

    @Test
    void fixedAxesAndReadOnlyTablesCannotBeRebinned() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            assertEquals("This table cannot be edited",
                view(new Node(), true).applyRebin(new Double[]{1000.0, 4250.0, 6000.0}, null));
            PcVariableArrayIniField fixed = mock(PcVariableArrayIniField.class);
            when(fixed.getRows()).thenReturn(1);
            when(fixed.getCols()).thenReturn(3);
            when(fixed.getValues()).thenReturn(new Double[][]{{1000.0, 2500.0, 6000.0}});
            when(ini.findIniField("rpm")).thenReturn(Optional.of(fixed));
            TuningTableView view = view(new Node(), false);
            assertEquals("The X axis breakpoints are fixed and cannot be changed",
                view.applyRebin(new Double[]{1000.0, 4250.0, 6000.0}, null));
            assertNull(view.applyRebin(null, new Double[]{80.0, 120.0}), "The other axis still re-bins");
            assertArrayEquals(new Double[][]{{25.0, 35.0, 45.0}, {40.0, 50.0, 60.0}}, storedTiming());
        });
    }

    @Test
    void rebinButtonOpensTheDialogAndAppliesIt() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicInteger dialogs = new AtomicInteger();
            TuningTableView view = new TuningTableView("Ignition timing", false, new Node()) {
                @Override
                protected boolean showRebinDialog(RebinPanel panel) {
                    dialogs.incrementAndGet();
                    assertTrue(panel.isInputValid());
                    assertEquals("2500", panel.fieldForTests(true, 1).getText());
                    panel.fieldForTests(true, 1).setText("4250");
                    assertTrue(panel.isInputValid());
                    return true;
                }
            };
            view.displayTable(ini, "ignition", timingImage, axisImage);
            view.setOnEdit(edits::incrementAndGet);
            findButton(view.getContent(), "Rebin…").doClick();
            assertEquals(1, dialogs.get());
            assertArrayEquals(new Double[]{1000.0, 4250.0, 6000.0}, storedRpm());
            assertArrayEquals(new Double[][]{{10.0, 25.0, 30.0}, {40.0, 55.0, 60.0}}, storedTiming());
            assertEquals(1, edits.get());

            assertNull(findButton(view(new Node(), true).getContent(), "Rebin…"), "Read-only tables have no Rebin");
        });
    }

    @Test
    void cancelledDialogWritesNothing() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TuningTableView view = new TuningTableView("Ignition timing", false, new Node()) {
                @Override
                protected boolean showRebinDialog(RebinPanel panel) {
                    panel.fieldForTests(true, 1).setText("4250");
                    return false;
                }
            };
            view.displayTable(ini, "ignition", timingImage, axisImage);
            view.setOnEdit(edits::incrementAndGet);
            byte[] values = timingImage.getContent().clone();
            findButton(view.getContent(), "Rebin…").doClick();
            assertArrayEquals(values, timingImage.getContent());
            assertEquals(0, edits.get());
        });
    }

    @Test
    void dialogChecksEveryChange() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            RebinPanel panel = view(new Node(), false).createRebinPanel();
            AtomicInteger invalid = new AtomicInteger();
            panel.setOnValidityChange(valid -> {
                if (!valid) {
                    invalid.incrementAndGet();
                }
            });
            JTextField last = panel.fieldForTests(true, 2);
            last.setText("2000");
            assertFalse(panel.isInputValid());
            assertEquals("X axis: Breakpoint 3 (2000) must be greater than breakpoint 2 (2500)", panel.statusText());
            assertTrue(invalid.get() > 0, "OK is disabled");
            last.setText("abc");
            assertEquals("X axis: Breakpoint 3 is not a number", panel.statusText());
            last.setText("6000,5");
            assertTrue(panel.isInputValid(), "A comma is a decimal separator");
            panel.fieldForTests(false, 0).setText("200");
            assertEquals("Y axis: Breakpoint 2 (120) must be greater than breakpoint 1 (200)", panel.statusText());
            panel.resetForTests(false);
            assertTrue(panel.isInputValid());
            assertArrayEquals(new Double[]{40.0, 120.0}, panel.storedY());
        });
    }

    @Test
    void spreadEvenlyKeepsTheEnds() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            RebinPanel panel = view(new Node(), false).createRebinPanel();
            panel.fieldForTests(true, 0).setText("2000");
            panel.spreadEvenlyForTests(true);
            assertArrayEquals(new Double[]{2000.0, 4000.0, 6000.0}, panel.storedX());
            panel.resetForTests(true);
            assertArrayEquals(new Double[]{1000.0, 2500.0, 6000.0}, panel.storedX());
        });
    }

    @Test
    void dialogListsInvertedAxesLowToHigh() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            settings.getChild("ignition").setBoolProperty("flip_xy", true);
            settings.getChild("ignition").setBoolProperty("invert_x", true);
            TuningTableView view = new TuningTableView("Ignition timing", false, settings) {
                @Override
                protected boolean showRebinDialog(RebinPanel panel) {
                    // shown X is load, highest first in the grid, but low to high here
                    assertEquals("40", panel.fieldForTests(true, 0).getText());
                    panel.fieldForTests(true, 0).setText("80");
                    return panel.isInputValid();
                }
            };
            view.displayTable(ini, "ignition", timingImage, axisImage);
            findButton(view.getContent(), "Rebin…").doClick();
            assertArrayEquals(new Double[]{80.0, 120.0}, storedLoad());
            assertArrayEquals(new Double[][]{{25.0, 35.0, 45.0}, {40.0, 50.0, 60.0}}, storedTiming());
        });
    }

    @Test
    void fixedAxisIsShownButKept() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PcVariableArrayIniField fixed = mock(PcVariableArrayIniField.class);
            when(fixed.getRows()).thenReturn(1);
            when(fixed.getCols()).thenReturn(3);
            when(fixed.getValues()).thenReturn(new Double[][]{{1000.0, 2500.0, 6000.0}});
            when(ini.findIniField("rpm")).thenReturn(Optional.of(fixed));
            RebinPanel panel = view(new Node(), false).createRebinPanel();
            assertFalse(panel.fieldForTests(true, 0).isEditable());
            assertNull(panel.storedX());
            assertTrue(panel.isInputValid());
        });
    }

    private static JButton findButton(Container container, String text) {
        for (Component component : container.getComponents()) {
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

    private TuningTableView view(Node settings, boolean viewMode) {
        TuningTableView view = new TuningTableView("Ignition timing", viewMode, settings);
        view.displayTable(ini, "ignition", timingImage, axisImage);
        view.setOnEdit(edits::incrementAndGet);
        return view;
    }

    private Double[][] storedTiming() {
        return ConfigurationImageGetterSetter.getArrayValues(timing, timingImage);
    }

    private Double[] storedRpm() {
        return ConfigurationImageGetterSetter.getArrayValues(rpm, axisImage)[0];
    }

    private Double[] storedLoad() {
        Double[][] values = ConfigurationImageGetterSetter.getArrayValues(load, axisImage);
        return new Double[]{values[0][0], values[1][0]};
    }
}
