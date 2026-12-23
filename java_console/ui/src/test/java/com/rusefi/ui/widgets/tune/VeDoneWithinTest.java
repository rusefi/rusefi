package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_autotune_done_within] The leave-alone band, at which a cell counts as done: judged on the full measured need,
 * never wider than the deadband for a lean reading at high load, saved with the limits and open while live tuning runs.
 */
class VeDoneWithinTest {
    private static final boolean METRIC = true;
    private static final double FRAME = VeAutotune.NOMINAL_FRAME_SECONDS;
    /** Rows of the test table: 30, 50, 70 and 90 kPa; only 90 kPa is high load by default. */
    private static final int LIGHT_ROW = 1;
    private static final int HIGH_ROW = 3;
    private static final int COL = 1;
    private static final double[] LOADS = {30, 50, 70, 90};

    private static VeAutotune rear(VeLimits limits) throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.image(METRIC);
        VeAutotune tune = VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0)));
        tune.setLimits(limits);
        return tune;
    }

    private static void feed(VeAutotune tune, int row, double lambda, int frames) {
        Map<String, Double> point = frame(METRIC, 2000, LOADS[row], lambda, lambda);
        for (int i = 0; i < frames; i++) {
            assertTrue(tune.sample(point, true, FRAME));
        }
    }

    private static VeLimits within(double percent) {
        return VeOldLimits.LIMITS.withDoneWithin(percent);
    }

    @Test
    void theOldLimitsBandIsTheDeadbandAndTheLimitsLineAlwaysNamesTheBand() {
        assertEquals(VeAutotune.DEADBAND, VeOldLimits.LIMITS.doneWithin(), 1e-12);
        assertEquals("; leave alone within ± 0.5 % AFR error", VeOldLimits.LIMITS.doneWithinText(),
            "the limits line names it always");
        assertEquals("; leave alone within ± 2.5 % AFR error", within(2.5).doneWithinText());
        assertEquals("Done: reads within ± 2 % AFR error of its target, so it is left alone; from 75 kPa up, a lean "
            + "cell only within ± 0.5 %", VeTableView.markTip(VeTableCells.Mark.DONE));
        assertEquals(VeTableView.markTip(VeTableCells.Mark.DONE),
            VeTableView.markTip(VeTableCells.Mark.DONE, VeLimits.DEFAULTS));
        assertEquals("Done: reads within ± 3 % AFR error of its target, so it is left alone; from 75 kPa up, a lean "
            + "cell only within ± 0.5 %", VeTableView.markTip(VeTableCells.Mark.DONE, within(3)));
    }

    @Test
    void aWiderToleranceMarksMoreCellsDoneAndWritesNothingInsideIt() throws IniParsingException {
        for (double lambda : new double[]{1.02, 0.98, 1.029, 0.971}) {
            VeAutotune normal = rear(VeOldLimits.LIMITS);
            feed(normal, LIGHT_ROW, lambda, VeAutotuneTestModel.FULL_FRAMES);
            assertEquals(VeCellProposal.Status.UPDATED, normal.proposal(LIGHT_ROW, COL).status, "default: " + lambda);

            VeAutotune rough = rear(within(3));
            feed(rough, LIGHT_ROW, lambda, VeAutotuneTestModel.FULL_FRAMES);
            VeCellProposal cell = rough.proposal(LIGHT_ROW, COL);
            assertEquals(VeCellProposal.Status.WITHIN_DEADBAND, cell.status, "3 %: " + lambda);
            assertEquals(cell.oldVe, cell.newVe, 0, "nothing written inside the tolerance");
            assertFalse(cell.learned());
            assertFalse(rough.ready());
            assertEquals("Done: reads within ± 3 % AFR error of its target, so it is left alone.",
                VeTestCells.of(within(3), rough).sentence(0, LIGHT_ROW, COL));
        }
        // Outside the tolerance it changes as by default.
        VeAutotune rough = rear(within(3));
        feed(rough, LIGHT_ROW, 1.04, VeAutotuneTestModel.FULL_FRAMES);
        assertEquals(VeCellProposal.Status.UPDATED, rough.proposal(LIGHT_ROW, COL).status);
        assertEquals(52.0, rough.proposal(LIGHT_ROW, COL).newVe, 1e-9);
    }

    @Test
    void littleDataIsNotDoneWhileTheFullNeedIsOutsideTheTolerance() throws IniParsingException {
        // 2 % lean with 5 frames: the blended step is 0.4 %, too small to write, but the cell needs 2 %.
        VeAutotune tune = rear(VeOldLimits.LIMITS);
        feed(tune, LIGHT_ROW, 1.02, (int) VeAutotune.MIN_WEIGHT);
        VeCellProposal cell = tune.proposal(LIGHT_ROW, COL);
        assertEquals(0.4, cell.wantedPercent, 1e-9);
        assertEquals(VeCellProposal.Status.LOW_DATA, cell.status, "collecting, not done");
        assertEquals(cell.oldVe, cell.newVe, 0);
        assertEquals("Collecting: not enough steady data here yet.",
            VeTestCells.of(VeOldLimits.LIMITS, tune).sentence(0, LIGHT_ROW, COL));
        feed(tune, LIGHT_ROW, 1.02, VeAutotuneTestModel.FULL_FRAMES);
        assertEquals(VeCellProposal.Status.UPDATED, tune.proposal(LIGHT_ROW, COL).status, "full data changes it");

        // With 3 %: 4 % lean on 5 frames blends to a 2 % step (5 of the 10 readings at which a need from 3 % gets all of
        // it), inside the tolerance, but the need is outside it.
        VeAutotune rough = rear(within(3));
        feed(rough, LIGHT_ROW, 1.04, (int) VeAutotune.MIN_WEIGHT);
        VeCellProposal far = rough.proposal(LIGHT_ROW, COL);
        assertEquals(2, far.wantedPercent, 1e-9);
        assertEquals(VeCellProposal.Status.UPDATED, far.status, "never done while 4 % off");
        assertEquals(51.0, far.newVe, 1e-9);
    }

    @Test
    void aLeanHighLoadCellIsDoneOnlyWithinTheDeadband() throws IniParsingException {
        VeAutotune lean = rear(within(5));
        feed(lean, HIGH_ROW, 1.02, VeAutotuneTestModel.FULL_FRAMES);
        VeCellProposal cell = lean.proposal(HIGH_ROW, COL);
        assertEquals(VeCellProposal.Status.UPDATED, cell.status, "lean at high load gets its fuel");
        assertTrue(cell.newVe > cell.oldVe);
        assertEquals(VeAutotune.DEADBAND, lean.doneWithin(HIGH_ROW, 0.02, within(5)), 1e-12);
        assertEquals(0.05, lean.doneWithin(HIGH_ROW, -0.02, within(5)), 1e-12);
        assertEquals(0.05, lean.doneWithin(LIGHT_ROW, 0.02, within(5)), 1e-12);
        // A smaller tolerance than the deadband holds for lean too.
        assertEquals(0.003, lean.doneWithin(HIGH_ROW, 0.02, within(0.3)), 1e-12);

        // Inside the deadband it is done, and says so with the tolerance it was judged by.
        VeAutotune close = rear(within(5));
        feed(close, HIGH_ROW, 1.004, VeAutotuneTestModel.FULL_FRAMES);
        assertEquals(VeCellProposal.Status.WITHIN_DEADBAND, close.proposal(HIGH_ROW, COL).status);
        assertEquals("Done: reads within ± 0.5 % AFR error of its target, so it is left alone.",
            VeTestCells.of(within(5), close).sentence(0, HIGH_ROW, COL));

        // Raising where high load starts does not widen it: lean readings are warned of from the default rows.
        VeLimits raised = within(5).withHighLoadKpa(95);
        VeAutotune moved = rear(raised);
        assertFalse(moved.highLoadRows(raised)[HIGH_ROW]);
        feed(moved, HIGH_ROW, 1.02, VeAutotuneTestModel.FULL_FRAMES);
        assertEquals(VeCellProposal.Status.UPDATED, moved.proposal(HIGH_ROW, COL).status);
    }

    @Test
    void aRichHighLoadCellIsDoneWithinTheSetting() throws IniParsingException {
        VeAutotune rich = rear(within(3));
        feed(rich, HIGH_ROW, 0.98, VeAutotuneTestModel.FULL_FRAMES);
        VeCellProposal cell = rich.proposal(HIGH_ROW, COL);
        assertEquals(VeCellProposal.Status.WITHIN_DEADBAND, cell.status);
        assertEquals(cell.oldVe, cell.newVe, 0);
        VeAutotune normal = rear(VeOldLimits.LIMITS);
        feed(normal, HIGH_ROW, 0.98, VeAutotuneTestModel.FULL_FRAMES);
        assertTrue(normal.proposal(HIGH_ROW, COL).newVe < normal.proposal(HIGH_ROW, COL).oldVe, "default takes out");
    }

    @Test
    void aRichHighLoadCellBetweenATightToleranceAndTheDeadbandWithNoLeanerLimitIsLimitedNotCollecting()
        throws IniParsingException {
        // Done within 0.3 %, no leaner change at high load, 0.4 % rich with full data.
        VeLimits limits = within(0.3).withPercents(new double[]{5, 0, 15, 0, 15, 30});
        VeAutotune tune = rear(limits);
        feed(tune, HIGH_ROW, 0.996, 4 * VeAutotuneTestModel.FULL_FRAMES);
        VeCellProposal cell = tune.proposal(HIGH_ROW, COL);
        assertEquals(VeCellProposal.Status.LIMITED, cell.status, "it has all its data and can never be written");
        assertEquals(cell.oldVe, cell.newVe, 0);
        assertFalse(cell.learned());
        String sentence = VeTestCells.of(limits, tune).sentence(0, HIGH_ROW, COL);
        assertTrue(sentence.endsWith(", but no fuel is taken out here: the limit at high load is 0 %."), sentence);
        // With the default tolerance the same cell is done.
        VeLimits normal = VeOldLimits.LIMITS.withPercents(new double[]{5, 0, 15, 0, 15, 30});
        VeAutotune done = rear(normal);
        feed(done, HIGH_ROW, 0.996, 4 * VeAutotuneTestModel.FULL_FRAMES);
        assertEquals(VeCellProposal.Status.WITHIN_DEADBAND, done.proposal(HIGH_ROW, COL).status);
        // Little data on the same cell is still collecting: the blended step is below the tolerance.
        VeAutotune little = rear(limits);
        feed(little, HIGH_ROW, 0.996, (int) VeAutotune.MIN_WEIGHT);
        assertEquals(VeCellProposal.Status.LOW_DATA, little.proposal(HIGH_ROW, COL).status);
    }

    @Test
    void liveTuningWritesNothingInsideTheToleranceButStillAddsFuelForALeanHighLoadCell() throws IniParsingException {
        VeLiveDyno inside = new VeLiveDyno(11, (c, rpm, load) -> load >= 85 ? 0.98 : 1.02, 0.3);
        inside.limit(within(3));
        inside.run(VeLiveDyno.hold(1, 2), 2);
        inside.startLive();
        inside.run(VeLiveDyno.hold(1, 2), 20);
        inside.run(VeLiveDyno.hold(3, 2), 20);
        for (int c = 0; c < 2; c++) {
            assertEquals(1, inside.history()[c][1][2].size(), "2 % lean at light load is done within 3 %");
            assertEquals(1, inside.history()[c][3][2].size(), "2 % rich at high load is done within 3 %");
        }

        VeLiveDyno lean = new VeLiveDyno(12, (c, rpm, load) -> 1.02, 0.3);
        lean.limit(within(3));
        lean.run(VeLiveDyno.hold(3, 2), 2);
        lean.startLive();
        lean.run(VeLiveDyno.hold(3, 2), 20);
        for (int c = 0; c < 2; c++) {
            assertTrue(lean.history()[c][3][2].size() > 1, "2 % lean at high load gets its fuel");
            assertTrue(lean.session.fuelChange(c, 3, 2) > 0.015, "cylinder " + c);
        }
    }

    @Test
    void theSettingSurvivesASaveAndADamagedValueIsItsDefault() {
        Node node = new Node();
        assertEquals(VeLimits.DEFAULT_DONE_WITHIN_PERCENT, VeLimits.load(node).doneWithinPercent, 0);
        VeLimits mine = within(2.5).withHighLoadKpa(80);
        mine.save(node);
        assertEquals(mine, VeLimits.load(node));
        assertEquals(2.5, VeLimits.load(node).doneWithinPercent, 0);
        assertFalse(VeLimits.damaged(node));
        assertNotEquals(VeOldLimits.LIMITS, within(2.5));

        for (String damaged : new String[]{"two", "9", "0.1", "NaN"}) {
            node.setProperty(VeLimits.DONE_WITHIN_KEY, damaged);
            VeLimits read = VeLimits.load(node);
            assertEquals(VeLimits.DEFAULT_DONE_WITHIN_PERCENT, read.doneWithinPercent, 0, damaged);
            assertEquals(80, read.highLoadKpa, 0, "the other limits stay");
            assertTrue(VeLimits.damaged(node), damaged);
        }
        assertNull(VeLimits.doneWithinProblem(0.2));
        assertNull(VeLimits.doneWithinProblem(5));
        assertEquals("Enter 0.2 to 5 %.", VeLimits.doneWithinProblem(5.5));
        assertEquals("Enter a number, such as 0,5 or 2.", VeLimits.doneWithinProblem(Double.NaN));
    }

    @Test
    void thePanelTakesTheSettingExplainsItAndKeepsItOpenWhileLive() throws Exception {
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            List<VeLimits> given = new ArrayList<>();
            VeLimitsPanel panel = new VeLimitsPanel(VeOldLimits.LIMITS, false, given::add);
            assertEquals("0.5", panel.doneWithin.getText());
            assertTrue(panel.doneWithinText.getText().contains("A cell that reads closer to its target than this is not "
                + "corrected and shows as done. AFR error: the cell's own fuel, closed loop and trims taken out. "
                + "Larger is faster and rougher."), panel.doneWithinText.getText());
            assertTrue(panel.doneWithinText.getText().contains("From 75 kPa up a lean cell gets fuel once over 0.5"),
                panel.doneWithinText.getText());
            String tip = panel.doneWithin.getToolTipText();
            assertTrue(tip.contains("Lean warnings never wait for this setting."), tip);
            // [tag:ve_autotune_done_within] Below those rows the tolerance holds for lean too, so the tooltip says so.
            assertTrue(tip.contains("Below 75 kPa, a cell that reads lean by less than this also counts as done"),
                tip);
            assertFalse(tip.contains("adding fuel never wait"), tip);
            panel.doneWithin.setText("2,5");
            assertEquals(1, given.size());
            assertEquals(2.5, given.get(0).doneWithinPercent, 0);
            assertEquals(2.5, panel.limits().doneWithinPercent, 0);

            panel.doneWithin.setText("8");
            assertEquals("Enter 0.2 to 5 %.", panel.doneWithinMessage.getText());
            assertEquals("Fix the change limits first, then apply. Leave alone within: Enter 0.2 to 5 %.",
                panel.problem());
            assertEquals(2.5, panel.limits().doneWithinPercent, 0, "the value in force stays");
            assertEquals(1, given.size());
            assertEquals(VeLimitsPanel.INVALID, panel.note.getText());

            // Another limit typed while this one is broken is not put in force either.
            panel.fields[VeLimits.Setting.STEP.ordinal()].setText("4");
            assertEquals(1, given.size());
            panel.doneWithin.setText("1");
            assertEquals(2, given.size());
            assertEquals(1, panel.limits().doneWithinPercent, 0);
            assertEquals(4, panel.limits().percent(VeLimits.Setting.STEP), 0);

            panel.setEditable(false);
            assertTrue(panel.doneWithin.isEnabled(), "open while live tuning writes ([tag:ve_band_live])");
            assertFalse(panel.fields[VeLimits.Setting.STEP.ordinal()].isEnabled(), "the other limits are locked");
            assertEquals(VeLimitsPanel.LOCKED, panel.note.getText());
            panel.setEditable(true);
            assertTrue(panel.doneWithin.isEnabled());

            panel.defaults.doClick();
            assertEquals("2", panel.doneWithin.getText());
            assertEquals(VeLimits.DEFAULTS, panel.limits());
        });
    }
}
