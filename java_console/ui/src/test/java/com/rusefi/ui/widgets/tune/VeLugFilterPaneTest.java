package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/** New test 7: what the screen says of the lugging filter ([tag:ve_lug_filter]). */
class VeLugFilterPaneTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    /** One cell whose whole box lies in the zone: 800 rpm (up to 1200) at 65 kPa (from 55 up to 75). */
    private static final double[] RPM = {800, 1200, 2000, 3000, 4000};
    private static final double[] LOAD = {30, 55, 65, 75};
    static final String CELL_LINE = "Not learned: lugging, to 1300 rpm, from 55 kPa";

    private static VeAutotuneLivePaneTest.Rig rig(ConfigurationImage image, VeLimits limits) throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        Node settings = new Node();
        limits.save(settings);
        VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, image, null, settings);
        rig.pane.statusClock = () -> rig.time;
        return rig;
    }

    private static Map<String, Double> lugging() {
        return frame(METRIC, 1000, 60, 1.08, 1.08);
    }

    @Test
    void theCardSaysTheEngineLugsAndTheSummaryListsItsSeconds() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try {
                VeAutotuneLivePaneTest.Rig rig = rig(VeAutotuneTestModel.image(METRIC), VeOldLimits.LIMITS);
                rig.frames(lugging(), 1);
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive());
                rig.frames(lugging(), 3);
                for (int t = 0; t < 2; t++) {
                    assertEquals("waiting: engine lugging", rig.pane.statusStrip.textForUnitTest(t));
                }
                String summary = rig.pane.builtIn.getText();
                System.out.println("summary: " + summary);
                assertTrue(summary.contains(VeRejectReason.LUGGING.text + ": "), summary);
                assertTrue(summary.contains(", steady 0 s"), summary);
                // Readings outside the zone are learned again.
                rig.frames(frame(METRIC, 2000, 50, 1.08, 1.08), 2);
                assertEquals("learning", rig.pane.statusStrip.textForUnitTest(REAR));
            } catch (IniParsingException e) {
                throw new AssertionError(e);
            }
        });
    }

    @Test
    void aCellThatGetsNoReadingSaysSoInItsBoxAndTooltip() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try {
                ConfigurationImage image = VeAutotuneTestModel.withBins(VeAutotuneTestModel.image(METRIC), RPM, LOAD);
                VeAutotuneLivePaneTest.Rig on = rig(image, VeOldLimits.LIMITS);
                VeAutotuneLivePaneTest.Rig off = rig(image, VeOldLimits.LIMITS.withoutLugFilter());
                for (VeAutotuneLivePaneTest.Rig rig : new VeAutotuneLivePaneTest.Rig[]{on, off}) {
                    rig.frames(frame(METRIC, 2000, 50, 1.0, 1.0), 1);
                }
                VeTableCells cells = on.pane.tableView.cells();
                VeTableCells.Source source = cells.source();
                VeTableCells.Source plain = off.pane.tableView.cells().source();
                assertEquals(CELL_LINE, VeCockpit.detail(source, REAR, 2, 0, VeTableCells.View.VE));
                assertEquals(CELL_LINE + ".", cells.sentence(REAR, 2, 0));
                assertEquals(VeCockpit.NO_DATA, VeCockpit.cellStatus(source, REAR, 2, 0).text, "no new status");
                // The cell next to it still gets readings from above 1300 rpm: nothing new.
                for (int[] edge : new int[][]{{2, 1}, {1, 0}, {3, 0}}) {
                    assertEquals(VeCockpit.detail(plain, REAR, edge[0], edge[1], VeTableCells.View.VE),
                        VeCockpit.detail(source, REAR, edge[0], edge[1], VeTableCells.View.VE));
                    assertEquals(off.pane.tableView.cells().sentence(REAR, edge[0], edge[1]),
                        cells.sentence(REAR, edge[0], edge[1]));
                }
                // With the filter off the cell says what it said before.
                assertEquals(off.pane.tableView.cells().sentence(REAR, 1, 1), cells.sentence(REAR, 1, 1));
                assertFalse(off.pane.tableView.cells().sentence(REAR, 2, 0).contains("lugging"));
            } catch (IniParsingException e) {
                throw new AssertionError(e);
            }
        });
    }

    @Test
    void theStartWindowNamesTheZone() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try {
                String sentence = "Not learned while lugging: at or below 1300 rpm, from 55 to 75 kPa.";
                VeAutotuneLivePaneTest.Rig rig = rig(VeAutotuneTestModel.image(METRIC), VeOldLimits.LIMITS);
                rig.frames(frame(METRIC, 2000, 50, 1.0, 1.0), 1);
                rig.pane.start.doClick();
                assertTrue(rig.windowText.contains(VeLiveWindow.LOCKED_NEVER_WRITTEN + " " + sentence),
                    rig.windowText);
                VeAutotuneLivePaneTest.Rig off = rig(VeAutotuneTestModel.image(METRIC),
                    VeOldLimits.LIMITS.withoutLugFilter());
                off.frames(frame(METRIC, 2000, 50, 1.0, 1.0), 1);
                off.pane.start.doClick();
                assertFalse(off.windowText.contains("lugging"), off.windowText);
                assertEquals(rig.windowText.replace(" " + sentence, ""), off.windowText);
            } catch (IniParsingException e) {
                throw new AssertionError(e);
            }
        });
    }

    /** The row where "High load starts at" is edited. */
    @Test
    void theSettingsRow() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            java.util.List<VeLimits> given = new java.util.ArrayList<>();
            VeLimitsPanel panel = new VeLimitsPanel(VeLimits.DEFAULTS, false, given::add);
            assertEquals(VeLimits.LUG_LABEL, panel.lugOn.getText());
            assertTrue(panel.lugOn.isSelected());
            assertEquals("1300", panel.lugRpm.getText());
            assertEquals("55", panel.lugKpa.getText());
            assertEquals("up to 75 kPa", panel.lugTop.getText());
            assertFalse(panel.lugNote.isVisible());
            assertTrue(panel.lugOn.getToolTipText().contains("If your engine idles in this range, raise the load or "
                + "switch this off."), panel.lugOn.getToolTipText());
            assertTrue(panel.lugOn.getToolTipText().contains("75 kPa"), panel.lugOn.getToolTipText());

            panel.lugKpa.setText("80");
            assertEquals(80, panel.limits().lugKpa, 0, "not refused");
            assertEquals("No zone: from 75 kPa up every reading is learned.", panel.lugNote.getText());
            assertTrue(panel.lugNote.isVisible());
            assertNull(panel.problem());
            panel.lugKpa.setText("55");
            panel.highLoad.setText("60");
            assertEquals("up to 60 kPa", panel.lugTop.getText());
            panel.highLoad.setText("75");

            panel.lugRpm.setText("fast");
            assertEquals("Enter a number, such as 1300.", panel.lugMessage.getText());
            assertEquals("Fix the change limits first, then apply. Do not learn while lugging: Enter a number, such "
                + "as 1300.", panel.problem());
            assertEquals(1300, panel.limits().lugRpm, 0, "the limits in force stay");
            panel.lugRpm.setText("1200");
            assertNull(panel.problem());
            assertEquals(1200, panel.limits().lugRpm, 0);
            panel.lugOn.doClick();
            assertFalse(panel.limits().lugOn);
            panel.defaults.doClick();
            assertEquals(VeLimits.DEFAULTS, panel.limits());
            assertTrue(panel.lugOn.isSelected());

            panel.setEditable(false);
            assertFalse(panel.lugOn.isEnabled());
            assertFalse(panel.lugRpm.isEnabled());
            panel.setEditable(true);
            assertTrue(panel.lugKpa.isEnabled());

            // A table whose load is not MAP: the row is disabled and says why.
            ConfigurationImage image = VeAutotuneTestModel.image(METRIC);
            image.getContent()[138] = 2;
            panel.setTable(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0)));
            assertFalse(panel.lugOn.isEnabled());
            assertFalse(panel.lugKpa.isEnabled());
            assertEquals(VeLimitsPanel.LUG_NOT_MAP, panel.lugNote.getText());
            assertTrue(panel.lugNote.isVisible());
        });
    }

    /** The pane stores the setting with the other limits. */
    @Test
    void thePaneStoresTheSetting() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try {
                Node settings = new Node();
                VeOldLimits.LIMITS.save(settings);
                VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(VeAutotuneTestModel.ini(),
                    VeAutotuneTestModel.image(METRIC), null, settings);
                rig.pane.limitsPanel.lugOn.doClick();
                rig.pane.limitsPanel.lugRpm.setText("1100");
                VeLimits saved = VeLimits.load(settings);
                assertFalse(saved.lugOn);
                assertEquals(1100, saved.lugRpm, 0);
                assertEquals(VeOldLimits.LIMITS.withLugFilter(false, 1100, 55), saved);
            } catch (IniParsingException e) {
                throw new AssertionError(e);
            }
        });
    }
}
