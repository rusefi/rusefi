package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The wordings of {@link VeWordingTest} that need seams the screen texts gained with them. */
class VeWordingSeamTest {
    private static final boolean METRIC = true;

    /** W2: the clock time of the data line. */
    @Test
    void theClockTimeOfTheDataLine() {
        assertEquals("08:47", VeAutotunePane.clockTime(java.time.LocalDate.now().atTime(8, 47)
            .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()));
        assertEquals("Collected data cleared: x", VeWordingTest.unstamped("Collected data cleared at 08:47: x"));
    }

    /** W15: the texts name the load where the warning rows start, as {@link VeLimits#warningRows} counts them. */
    @Test
    void theWarningRowsAreNamedByTheirLoad() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune tune = new VeAutotune(ini, VeAutotuneTestModel.image(METRIC), ini.getVeAnalyzeMaps().get(0));
        for (double kpa : new double[]{VeLimits.DEFAULT_HIGH_LOAD_KPA + 20, VeLimits.DEFAULT_HIGH_LOAD_KPA,
                VeLimits.DEFAULT_HIGH_LOAD_KPA - 30}) {
            VeLimits limits = VeLimits.DEFAULTS.withHighLoadKpa(kpa);
            boolean[] rows = tune.warningRows(limits);
            String load = tune.warningLoad(limits);
            assertNotNull(load, kpa + " kPa");
            double named = Double.parseDouble(load.replace(" kPa", ""));
            for (int row = 0; row < rows.length; row++) {
                assertEquals(tune.ve.y[row] >= named - 1e-6, rows[row], kpa + " kPa, row " + row + ": " + load);
            }
            assertEquals("from " + load + " up", VeLimits.warningFrom(load));
            assertEquals("Below " + load, VeLimits.belowWarning(load));
            assertTrue(VeLimitsPanel.doneWithinText(load).contains("From " + load + " up a lean cell gets fuel"));
            assertTrue(VeLiveWindow.leanKeepsFuel(load).contains("from " + load + " up you are told"));
        }
        assertFalse(VeLimitsPanel.DONE_WITHIN_TEXT.contains("default high-load start"), VeLimitsPanel.DONE_WITHIN_TEXT);
    }

    /**
     * words-3: the Done legend's tip names the load of the shown table's first warning row, as the band text, the Start
     * window and Details do: one load on one screen, in the table's unit.
     */
    @Test
    void theDoneLegendNamesTheShownTablesWarningLoad() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            for (boolean metric : new boolean[]{true, false}) {
                com.rusefi.core.preferences.storage.Node settings = new com.rusefi.core.preferences.storage.Node();
                VeLimits.DEFAULTS.save(settings);
                VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(metric),
                    null, settings);
                rig.pane.tableView.textForUnitTest(0, VeTableCells.View.VE, 0, 0);
                VeAutotune tune = rig.pane.tunesForUnitTest().get(0);
                String load = tune.warningLoad(VeLimits.DEFAULTS);
                assertNotNull(load);
                String tip = rig.pane.tableView.legend.get(VeTableCells.Mark.DONE).getToolTipText();
                assertTrue(tip.contains(VeLimits.warningFrom(load) + ", a lean cell"), metric + ": " + load + ": " + tip);
                assertTrue(VeLimitsPanel.doneWithinText(load).contains(VeLimits.warningFromStart(load)), load);
            }
        });
    }

    /** W5: the wrapped text glues a number to its unit. */
    @Test
    void numbersStayWithTheirUnits() {
        assertEquals("about 20\u00a0s after\u00a0Stop, 4\u00a0% at 75\u00a0kPa",
            VeMessageArea.unbroken("about 20 s after Stop, 4 % at 75 kPa"));
    }

    /** W7: the load read-out keeps one decimal in kPa, two in psi, never "-0.0". */
    @Test
    void theLoadTextKeepsItsDecimals() {
        assertEquals("49.0", VeCockpit.loadText(49, 1));
        assertEquals("0.0", VeCockpit.loadText(-0.01, 1));
        assertEquals("7.25", VeCockpit.loadText(7.25, 0.145));
    }

    /** W10: the button's text. */
    @Test
    void theCylinderButtonText() {
        assertEquals("Rear", VeTableView.cylinderButtonText("Rear", 0));
        assertEquals("Rear \u00b7 21", VeTableView.cylinderButtonText("Rear", 21));
    }
}
