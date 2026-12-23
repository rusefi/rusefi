package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_autotune_done_within] The error band, "Leave alone within ± X % AFR error": a cell that reads closer to its
 * target than this is not corrected and shows as done. Its default, the value stored before the default changed, its
 * name on every screen, what it means in AFR or lambda at the target under the engine, and that it can change while
 * live tuning runs, taking effect at once.
 */
class VeLeaveAloneBandTest {
    private static final boolean METRIC = true;
    private static final int LIGHT_ROW = 2;
    private static final int COL = 2;

    @Test
    void theDefaultIsTwoPercentAndTheSmallestWrittenStepStaysTheDeadband() {
        assertEquals(2, VeLimits.DEFAULT_DONE_WITHIN_PERCENT, 0);
        assertEquals(2, VeLimits.DEFAULTS.doneWithinPercent, 0);
        assertEquals(0.005, VeAutotune.DEADBAND, 0, "the smallest step written and the high-load lean rule stay");
    }

    @Test
    void aStoredOldDefaultReadsAsTheNewDefaultAndAValueTheOperatorChoseStays() {
        assertEquals(2, VeLimits.load(new Node()).doneWithinPercent, 0, "nothing stored");

        // Saved by an earlier build: every save wrote the band, the old default 0.5 included, without a marker.
        Node old = new Node();
        VeOldLimits.LIMITS.save(old);
        old.getConfig().remove(VeLimits.DONE_WITHIN_MARKER_KEY);
        old.setProperty(VeLimits.DONE_WITHIN_KEY, "0.5");
        assertEquals(2, VeLimits.load(old).doneWithinPercent, 0, "the old default without the marker");
        assertEquals(5, VeLimits.load(old).percent(VeLimits.Setting.STEP), 0, "the other limits stay");
        assertFalse(VeLimits.damaged(old), "the old default is not damaged");

        Node chosen = new Node();
        chosen.setProperty(VeLimits.DONE_WITHIN_KEY, "1.5");
        assertEquals(1.5, VeLimits.load(chosen).doneWithinPercent, 0, "another value is the operator's own");
        assertFalse(VeLimits.damaged(chosen));

        // Today's save writes the marker: 0.5 chosen now stays 0.5.
        Node saved = new Node();
        VeLimits.DEFAULTS.withDoneWithin(0.5).save(saved);
        assertNotNull(saved.getProperty(VeLimits.DONE_WITHIN_MARKER_KEY, null));
        assertEquals(0.5, VeLimits.load(saved).doneWithinPercent, 0);
        assertFalse(VeLimits.damaged(saved));
        VeLimits.DEFAULTS.save(saved);
        assertEquals(VeLimits.DEFAULTS, VeLimits.load(saved));
    }

    @Test
    void theBandIsNamedForWhatItDoesOnTheLimitsLineAndTheMarks() {
        assertEquals("; leave alone within ± 2 % AFR error", VeLimits.DEFAULTS.doneWithinText(),
            "the limits line names the band always, the default too");
        assertEquals("; leave alone within ± 0.5 % AFR error", VeOldLimits.LIMITS.doneWithinText());
        assertEquals("Done: reads within ± 2 % AFR error of its target, so it is left alone; from 75 kPa up, a lean "
            + "cell only within ± 0.5 %", VeTableView.markTip(VeTableCells.Mark.DONE, VeLimits.DEFAULTS));
        assertEquals("Done: reads within ± 0.5 % AFR error of its target, so it is left alone",
            VeTableView.markTip(VeTableCells.Mark.DONE, VeOldLimits.LIMITS));
    }

    @Test
    void theSettingSaysWhatItDoesAndThatALeanHighLoadCellStillGetsFuel() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeLimitsPanel panel = new VeLimitsPanel(VeLimits.DEFAULTS, false, limits -> { });
            assertEquals("Leave alone within ±", panel.doneWithinLabel.getText());
            assertEquals("% AFR error", panel.doneWithinUnit.getText());
            assertEquals("2", panel.doneWithin.getText());
            String tip = panel.doneWithin.getToolTipText().replace("&nbsp;", " ");
            assertTrue(tip.contains("A cell that reads closer to its target than this is not corrected and shows as "
                + "done."), tip);
            assertTrue(tip.contains("From 75 kPa up a lean cell gets fuel once over 0.5 % lean (or over "
                + "this band, if smaller)."), tip);
            assertTrue(panel.doneWithinText.getText().contains("is not corrected and shows as done"),
                panel.doneWithinText.getText());
            panel.doneWithin.setText("8");
            assertEquals("Fix the change limits first, then apply. Leave alone within: Enter 0.2 to 5 %.",
                panel.problem());
        });
    }

    @Test
    void besideTheEntryTheBandReadsInAfrOrLambdaAtTheTargetUnderTheEngine() throws Exception {
        assertEquals("= ±0.29 AFR at 14.6", VeLimits.bandAt(2, 14.6));
        assertEquals("= ±0.07 AFR at 14.7", VeLimits.bandAt(0.5, 14.7));
        assertEquals("= ±0.020 λ at 1.00", VeLimits.bandAt(2, 1.0));
        assertEquals("= ±0.017 λ at 0.85", VeLimits.bandAt(2, 0.85));
        assertEquals("", VeLimits.bandAt(2, Double.NaN), "no target, no hint");
        SwingUtilities.invokeAndWait(() -> {
            VeLimitsPanel panel = new VeLimitsPanel(VeLimits.DEFAULTS, false, limits -> { });
            assertEquals("", panel.bandAt.getText());
            panel.showTarget(14.6);
            assertEquals("= ±0.29 AFR at 14.6", panel.bandAt.getText());
            panel.doneWithin.setText("3");
            assertEquals("= ±0.44 AFR at 14.6", panel.bandAt.getText(), "follows the entry");
            panel.showTarget(Double.NaN);
            assertEquals("", panel.bandAt.getText());
        });
    }

    @Test
    void whileLiveTuningWritesOnlyTheBandCanChangeAndTheNoteSaysSo() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            List<VeLimits> given = new ArrayList<>();
            VeLimitsPanel panel = new VeLimitsPanel(VeOldLimits.LIMITS, false, given::add);
            panel.setEditable(false);
            assertTrue(panel.doneWithin.isEnabled(), "the band stays open");
            assertFalse(panel.fields[VeLimits.Setting.STEP.ordinal()].isEnabled());
            assertFalse(panel.highLoad.isEnabled());
            assertFalse(panel.defaults.isEnabled());
            assertEquals(VeLimitsPanel.LOCKED, panel.note.getText());
            assertEquals("Live tuning is writing with these limits. Press Stop to change them. The leave-alone band "
                + "can change now and takes effect at once.", VeLimitsPanel.LOCKED);
            panel.doneWithin.setText("3");
            assertEquals(1, given.size());
            assertEquals(VeOldLimits.LIMITS.withDoneWithin(3), given.get(0), "only the band changes");
        });
    }

    @Test
    void aBandChangedWhileLiveTuningRunsCountsAtOnceForTheTableAndTheSession() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune tune = VeOldLimits.tune(new VeAutotune(ini, VeAutotuneTestModel.image(METRIC),
            ini.getVeAnalyzeMaps().get(0)));
        Map<String, Double> point = frame(METRIC, 3000, 70, 1.02, 1.02);
        for (int i = 0; i < 2 * VeAutotuneTestModel.FULL_FRAMES; i++) {
            assertTrue(tune.sample(point, true, VeAutotune.NOMINAL_FRAME_SECONDS));
        }
        // The session's limits are the ones at Start: 0.5 %.
        assertEquals(VeCellProposal.Status.UPDATED, tune.proposal(LIGHT_ROW, COL, 0, false, false,
            VeOldLimits.LIMITS).status);
        tune.setBandInForce(3);
        VeCellProposal cell = tune.proposal(LIGHT_ROW, COL, 0, false, false, VeOldLimits.LIMITS);
        assertEquals(VeCellProposal.Status.WITHIN_DEADBAND, cell.status, "2 % lean inside the band now in force");
        assertEquals(cell.oldVe, cell.newVe, 0);
        assertEquals(0.03, tune.doneWithin(LIGHT_ROW, 0.02, VeOldLimits.LIMITS), 1e-12);
        assertEquals(VeAutotune.DEADBAND, tune.doneWithin(3, 0.02, VeOldLimits.LIMITS), 1e-12,
            "a lean reading at high load keeps the deadband");
    }

    @Test
    void thePaneTakesABandTypedWhileLiveTuningWritesAndWritesNothingInsideIt() throws Exception,
        IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        double[] after = new double[2];
        for (int run = 0; run < 2; run++) {
            int r = run;
            SwingUtilities.invokeAndWait(() -> {
                Node settings = new Node();
                VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC),
                    null, settings);
                rig.frames(frame(METRIC, 2000, 50, 1.08, 1.08), 1);
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive());
                VeLimitsPanel panel = rig.pane.limitsPanel;
                assertTrue(panel.doneWithin.isEnabled());
                assertFalse(panel.fields[VeLimits.Setting.STEP.ordinal()].isEnabled());
                if (r == 1) {
                    panel.doneWithin.setText("3");
                    assertEquals(3, rig.pane.limits.doneWithinPercent, 0);
                    assertTrue(rig.pane.limitsLine.getText().endsWith("; leave alone within ± 3 % AFR error."),
                        rig.pane.limitsLine.getText());
                    assertEquals(3, VeLimits.load(settings).doneWithinPercent, 0, "saved");
                }
                rig.frames(frame(METRIC, 3000, 70, 1.02, 1.02), 10);
                after[r] = rig.rear(LIGHT_ROW, COL);
                if (r == 1) {
                    assertEquals(VeCellProposal.Status.WITHIN_DEADBAND,
                        rig.pane.writer.session.proposal(0, LIGHT_ROW, COL).status);
                    assertFalse(rig.pane.limitsPanel.bandAt.getText().isEmpty(), "the target under the engine");
                }
            });
        }
        assertTrue(after[0] > VeAutotuneTestModel.REAR_VE, "with 0.5 % the 2 % lean cell is written: " + after[0]);
        assertEquals(VeAutotuneTestModel.REAR_VE, after[1], 1e-9, "inside the 3 % band typed while live: left alone");
    }
}
