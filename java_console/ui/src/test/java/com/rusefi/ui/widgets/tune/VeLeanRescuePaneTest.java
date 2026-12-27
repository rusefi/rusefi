package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.trims;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * [tag:ve_lean_rescue] The rich-only trim clear in the tab: the trigger from live frames, the line, Details, the
 * setting, the Start window, a richer VE write that never waits for it; and Restore starting VE on a running engine.
 */
class VeLeanRescuePaneTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;

    /**
     * At 2000 rpm and 50 kPa (cell 1/1, where the rig's engine follows the ECU's RAM): the ECU's closed loop adds
     * {@code stft} to the rear over a learned trim it applies; the rear's wideband reads the target.
     */
    private static Map<String, Double> starved(double stft, double appliedTrim) {
        Map<String, Double> frame = VeAutotuneTestModel.rescueFrame(2000, 50, 1.0, 1.0);
        frame.put("Gego", 100 * (1 + stft));
        frame.put("egoCorrectionForVeAnalyze", 100 * (1 + stft));
        frame.put("ltftCorrecting", 1.0);
        frame.put("ltftCorrection1", 100 * appliedTrim);
        return frame;
    }

    private static VeAutotuneLivePaneTest.Rig rig(double[][][] trims, Node settings) throws IniParsingException {
        VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(VeAutotuneTestModel.rescueIni(),
            VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)), trims, settings);
        rig.ecu.running = true;
        rig.pane.wallClock = () -> Math.round(rig.time * 1000);
        return rig;
    }

    private static Node rescueOff() {
        Node settings = new Node();
        settings.setProperty(VeSettingsSection.RESCUE_KEY, "false");
        return settings;
    }

    /** Every trim the rig's ECU took was 0, into the rear's bank, in a cell that held a negative trim. */
    private static void onlyZero(VeAutotuneLivePaneTest.Rig rig, double[][][] before) {
        for (double[] write : rig.ecu.trimWrites) {
            assertEquals(1, write[0], 0, "the rear's bank");
            assertEquals(0, write[3], 0);
            assertTrue(before[0][(int) write[1]][(int) write[2]] < VeLeanRescue.CLEAR_BELOW);
        }
    }

    @Test
    void aStarvedCylinderGetsItsOldTrimsClearedOnceAndTheLineSaysSo() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            double[][][] trims = {trims(-0.18), trims(0)};
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(VeApplySequenceTest.FakeEcu.copy(trims), new Node());
            Map<String, Double> starved = starved(0.22, -0.18);
            rig.frames(starved, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            assertTrue(rig.windowText.contains(VeLiveWindow.CLEARS_TRIMS), rig.windowText);
            assertTrue(rig.ecu.trimWrites.isEmpty());
            rig.frames(starved, 1.5);
            assertTrue(rig.ecu.trimWrites.isEmpty(), "not before 2 s of frames");
            rig.frames(starved, 1.5);
            // The 4 x 4 block around cell 1/1: rows 0 to 3, columns 0 to 3 of the rear's bank, once.
            assertEquals(16, rig.ecu.trimWrites.size());
            onlyZero(rig, trims);
            assertEquals(1, rig.ecu.saves);
            assertEquals(0, rig.ecu.trims[0][1][1], 0);
            assertEquals(-0.18, rig.ecu.trims[0][0][4], 1e-12, "outside the block");
            String line = rig.pane.trimClearState.getText();
            assertEquals("Rear: cleared 16 old ECU trims near 2000 rpm, 50 kPa (largest -18 %); the ECU's short-term "
                + "trim was adding +22 % to make up for them. This only adds fuel; nothing to do. The ECU was asked to "
                + "save them.", line);
            // The next decisions find the block cleared: no more writes, no more saves.
            rig.frames(starved, 10);
            assertEquals(16, rig.ecu.trimWrites.size());
            assertEquals(1, rig.ecu.saves);
            assertEquals(1, rig.pane.trimClear.records().size());
            long wall = rig.pane.trimClear.records().get(0).wallMillis;
            assertTrue(wall >= 1000 && wall <= Math.round(rig.time * 1000), "Details' time is the pane's wall clock: "
                + wall);
            // Details keeps the clear and the largest negative trims the ECU holds now.
            String details = rig.pane.detailsText();
            assertTrue(details.contains(VeSettingsSection.RESCUE_TEXT + " (only adds fuel)"), details);
            assertTrue(details.contains("Clears this session: 1"), details);
            assertTrue(details.contains("Rear near 2000 rpm, 50 kPa: ECU adding +22 %; 16 trims below -0.5 % "
                + "(largest -18 %), 16 written; read back: 16 cleared; save asked for. Now: 16 of 16 still at 0 or "
                + "above -0.5 %."), details);
            assertTrue(details.contains("Clears this session: 1 (kept until the next Start, also over a key cycle "
                + "with the console left open"), details);
            assertTrue(details.contains("Largest negative trims in the ECU now (read at every connect and during "
                + "live tuning): Rear -18 % at 5000 rpm / 30 kPa"), details);
            assertTrue(details.contains("Front none below -0.5 %"), details);
            assertTrue(details.contains("Cuts it waits for: fuel cut, overrun cut, spark cut, launch"), details);
            String section = details.substring(details.indexOf(VeSettingsSection.RESCUE_TEXT));
            section = section.substring(0, section.indexOf("\nStatus\n"));
            assertFalse(section.contains("dfcoActive"), "no raw channel names: " + section);
            assertTrue(details.contains("\n  Closed loop: off in the tune, so its trims do not move."), details);
            // The Messages list of Details holds the line too.
            assertTrue(details.startsWith("Messages\n"), details);
            assertTrue(details.substring(0, details.indexOf(VeSettingsSection.RESCUE_TEXT)).contains("Rear: cleared 16"),
                details);
            // The line goes after 30 s.
            rig.frames(starved, VeAutotunePane.TRIM_CLEAR_SHOW_SECONDS);
            assertEquals("", rig.pane.trimClearState.getText());
            assertNotNull(rig.pane.detailsText());
        });
    }

    /** No trim clear goes out while a tune review is open in Tuning; it comes once the review closes. */
    @Test
    void noTrimClearWhileATuneReviewIsOpen() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(new double[][][]{trims(-0.18), trims(0)}, new Node());
            Map<String, Double> starved = starved(0.22, -0.18);
            rig.frames(starved, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.context.setTuneReviewInProgress(true);
            rig.pane.refresh();
            rig.frames(starved, 8);
            assertTrue(rig.ecu.trimWrites.isEmpty(), "no trim clear during the review");
            assertEquals(0, rig.ecu.saves);
            rig.context.setTuneReviewInProgress(false);
            rig.pane.refresh();
            rig.frames(starved, 4);
            assertEquals(16, rig.ecu.trimWrites.size(), "the clear comes after the review");
        });
    }

    @Test
    void theLineDoesNotPushOutTheLeanWarning() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(new double[][][]{trims(-0.18), trims(0)}, new Node());
            Map<String, Double> starved = starved(0.22, -0.18);
            rig.frames(starved, 1);
            rig.pane.start.doClick();
            rig.frames(starved, 3);
            assertFalse(rig.pane.trimClearState.getText().isEmpty());
            // Its own label, beside live tuning's line, which keeps whatever it says.
            assertTrue(rig.pane.trimClearState != rig.pane.liveState);
            String live = rig.pane.liveState.getText();
            assertFalse(live.contains("cleared"), live);
        });
    }

    @Test
    void settingOffOrPreviewOnlyNeverWritesATrim() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(new double[][][]{trims(-0.18), trims(0)}, rescueOff());
            assertFalse(rig.pane.settingsSection.rescue.isSelected());
            Map<String, Double> starved = starved(0.22, -0.18);
            rig.frames(starved, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            assertFalse(rig.windowText.contains(VeLiveWindow.CLEARS_TRIMS), rig.windowText);
            rig.frames(starved, 20);
            assertTrue(rig.ecu.trimWrites.isEmpty());
            assertEquals(0, rig.ecu.saves);
            // With the setting off the clear does not even read the trims (they would hold up live tuning's own).
            assertEquals(Double.NEGATIVE_INFINITY, rig.pane.trimClear.lastBegun(REAR), 0);
            assertEquals(Double.NEGATIVE_INFINITY, rig.pane.trimClear.lastBegun(1), 0);
            assertTrue(rig.pane.detailsText().contains("Off: the setting is off."), rig.pane.detailsText());
            rig.pane.start.doClick();
            // Preview only, the setting on: nothing is written either.
            rig.pane.settingsSection.rescue.setSelected(true);
            rig.pane.collect.setSelected(true);
            rig.frames(starved, 20);
            assertTrue(rig.ecu.trimWrites.isEmpty());
            assertEquals(0, rig.ecu.saves);
        });
    }

    @Test
    void theSettingIsOnByDefaultSavedAndSaysWhatItDoes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(new double[][][]{trims(0), trims(0)}, settings);
            VeSettingsSection section = rig.pane.settingsSection;
            assertTrue(section.rescue.isSelected());
            assertEquals("Clear old ECU trims that starve a lean cylinder", section.rescue.getText());
            String tip = section.rescue.getToolTipText();
            assertTrue(tip.contains("only ever adds fuel"), tip);
            assertTrue(tip.contains("changes what the ECU has learned"), tip);
            section.rescue.setSelected(false);
            assertEquals("false", settings.getProperty(VeSettingsSection.RESCUE_KEY, null));
            section.rescue.setSelected(true);
            assertEquals("true", settings.getProperty(VeSettingsSection.RESCUE_KEY, null));
            assertTrue(tip.contains("an old trim can then keep a cylinder lean after a start, a fuel cut or at idle"),
                tip);
            assertTrue(section.toggle.getAccessibleContext().getAccessibleName().contains("ECU trims"));
        });
        // A damaged or missing stored value means the default: on. Only "false" switches it off.
        for (String stored : new String[]{"True ", "1", "yes", "garbage", " FALSE "}) {
            assertEquals(!stored.trim().equalsIgnoreCase("false"), VeSettingsSection.rescueOn(stored), stored);
        }
        assertTrue(VeSettingsSection.rescueOn(null));
        SwingUtilities.invokeAndWait(() -> {
            Node damaged = new Node();
            damaged.setProperty(VeSettingsSection.RESCUE_KEY, "1");
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(new double[][][]{trims(0), trims(0)}, damaged);
            assertTrue(rig.pane.settingsSection.rescue.isSelected());
        });
    }

    @Test
    void switchingItOnMidSessionEndsTheHoldOfTheClearedCells() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            // A wrong -10 % rear trim: the closed loop adds 6 % over it, so live tuning reads the VE 4.6 % rich, and
            // the floor holds that leaner write back.
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(new double[][][]{trims(-0.10), trims(0)}, rescueOff());
            Map<String, Double> starved = starved(0.06, -0.10);
            rig.frames(starved, 1);
            rig.pane.start.doClick();
            rig.frames(starved, 30);
            VeCellProposal held = rig.pane.writer.session.proposal(REAR, 1, 1);
            assertEquals(VeCellProposal.TrimHold.HELD, held.trimHold, rig.pane.liveState.getText());
            double before = rig.rear(1, 1);
            rig.pane.settingsSection.rescue.setSelected(true);
            rig.frames(starved, 3);
            assertEquals(16, rig.ecu.trimWrites.size());
            // The read-back counts as the session's newest read: the cleared cell is no longer held.
            VeCellProposal after = rig.pane.writer.session.proposal(REAR, 1, 1);
            assertFalse(after.trimHold == VeCellProposal.TrimHold.HELD, String.valueOf(after.trimHold));
            rig.frames(starved, 10);
            assertTrue(rig.rear(1, 1) < before, "the VE follows by the leaner limits");
            assertTrue(rig.rear(1, 1) >= before * 0.95 - 0.1 - 1e-9, "one leaner step: " + rig.rear(1, 1));
        });
    }

    /**
     * A richer VE write that becomes due while a clear's trim read is on the link goes out at the same moment as
     * without the clear.
     */
    @Test
    void aRicherWriteDueDuringAClearGoesOutWithoutWaiting() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            String[] firstRicher = new String[2];
            boolean[] busyAtRicher = new boolean[2];
            for (int run = 0; run < 2; run++) {
                VeAutotuneLivePaneTest.Rig rig = rigOrFail(new double[][][]{trims(-0.18), trims(0)},
                    run == 0 ? rescueOff() : new Node());
                rig.ecu.holdReads = true;
                Map<String, Double> starved = starved(0.22, -0.18);
                rig.frames(starved, 1);
                rig.pane.start.doClick();
                rig.frames(starved, 3);
                if (run == 1) {
                    assertNotNull(rig.pane.trimClear);
                    assertTrue(rig.pane.trimClear.busy(), "the clear's read is on the link");
                }
                // The rear now runs 8 % lean: a richer write becomes due while the read stays on the link.
                Map<String, Double> lean = starved(0.22, -0.18);
                lean.put("lambdaValue", 1.08);
                lean.put("veAnalyzeAfrLambda1", 1.08);
                lean.put("afrGasolineScale", 1.08 * VeAutotuneTestModel.STOICH_AFR);
                for (int i = 0; i < 100 && firstRicher[run] == null; i++) {
                    rig.frames(lean, VeAutotunePane.TEST_FRAME_SECONDS);
                    for (String event : rig.events) {
                        if (event.startsWith("richer@")) {
                            firstRicher[run] = event;
                            busyAtRicher[run] = rig.pane.trimClear != null && rig.pane.trimClear.busy();
                            break;
                        }
                    }
                }
                assertNotNull(firstRicher[run], "run " + run + ": " + rig.events);
                assertTrue(rig.ecu.trimWrites.isEmpty(), "no trim written ahead of the richer write");
                if (run == 1) {
                    assertTrue(busyAtRicher[run], "the clear was still busy");
                    // The read gives way to the upload: nothing is planned on it.
                    rig.ecu.answerHeldRead();
                }
            }
            assertEquals(firstRicher[0], firstRicher[1], "the same moment with and without the clear");
        });
    }

    @Test
    void anIniWithoutTheClosedLoopStateLeavesItOffAndDetailsSaysWhy() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig;
            try {
                rig = new VeAutotuneLivePaneTest.Rig(VeAutotuneTestModel.ini(),
                    VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                    new double[][][]{trims(-0.18), trims(0)});
            } catch (IniParsingException e) {
                throw new IllegalStateException(e);
            }
            rig.ecu.running = true;
            Map<String, Double> starved = starved(0.22, -0.18);
            rig.frames(starved, 1);
            rig.pane.start.doClick();
            assertFalse(rig.windowText.contains(VeLiveWindow.CLEARS_TRIMS), rig.windowText);
            rig.frames(starved, 10);
            assertTrue(rig.ecu.trimWrites.isEmpty());
            String details = rig.pane.detailsText();
            assertTrue(details.contains("Off: the INI does not report stftCorrectionState, isLaunchCondition, so a cut "
                + "or the ECU's closed loop cannot be told from a lean cylinder."), details);
        });
    }

    @Test
    void aRefusedClearSaysSoOnceAndStopsUntilTheNextStart() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(new double[][][]{trims(-0.18), trims(0)}, new Node());
            rig.ecu.trimWritesHold = false;
            Map<String, Double> starved = starved(0.22, -0.18);
            rig.frames(starved, 1);
            rig.pane.start.doClick();
            rig.frames(starved, 3);
            assertEquals(16, rig.ecu.trimWrites.size());
            String line = rig.pane.trimClearState.getText();
            assertTrue(line.startsWith("Rear: the ECU did not take the clear of an old trim near 2000 rpm, 50 kPa"),
                line);
            assertTrue(line.endsWith("until the next Start."), line);
            rig.frames(starved, 20);
            assertEquals(16, rig.ecu.trimWrites.size(), "no retry");
            assertEquals(0, rig.ecu.saves);
            assertTrue(rig.pane.detailsText().contains("Off until the next Start"), rig.pane.detailsText());
            // The line goes after 30 s, so that the message area does not keep a line for the rest of the session;
            // Details keeps it.
            rig.frames(starved, 10);
            assertEquals("", rig.pane.trimClearState.getText());
            assertTrue(rig.pane.detailsText().contains("Off until the next Start: Rear: the ECU did not take the clear"),
                rig.pane.detailsText());
            // Stop and Start: a new session tries again.
            rig.pane.start.doClick();
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            rig.frames(starved, 3);
            assertEquals(32, rig.ecu.trimWrites.size());
        });
    }

    // Correction A: the Start window says what the tune's closed loop does in each state and advises neither.

    @Test
    void theStartWindowTellsTheClosedLoopStateWithoutAdvice() {
        String off = VeLiveWindow.text(VeOldLimits.LIMITS, "from 75 kPa", VeLiveWindow.Trims.NONE, false, false, false,
            true, true, "");
        assertTrue(off.contains("Closed loop keeps correcting while live tuning writes (\"Suspend corrections after VE "
            + "edits\" is off). Live tuning counts the ECU's short-term and long-term corrections in what it "
            + "measures. For dyno tuning, switch it on in the tune before Start: the ECU then holds closed loop off "
            + "while the tab writes."), off);
        // Exactly where the closed loop goes on correcting: not with the setting on, nor with closed loop off.
        for (boolean[] state : new boolean[][]{{true, false, true}, {false, true, true}, {false, false, true},
                {false, false, false}}) {
            String details = VeAutotunePane.closedLoopState(state[0], state[1], state[2], true);
            assertEquals(state[0], details.contains(" For dyno tuning, switch it on in the tune before Start: the "
                + "ECU then holds closed loop off while the tab writes."), details);
        }
        assertFalse(VeLiveWindow.text(VeOldLimits.LIMITS, "from 75 kPa", VeLiveWindow.Trims.NONE, false, false, false,
            false, true, "").contains("For dyno tuning"));
        assertTrue(off.contains(VeLiveWindow.CLEARS_TRIMS), off);
        // Details where no session keeps the suspend armed (a remote session): old trims wait only where they would be
        // cleared.
        assertEquals(VeLiveWindow.CORRECTIONS_PAUSED + VeLiveWindow.NOT_CLEARED + ".",
            VeAutotunePane.closedLoopState(false, true, true, true));
        assertEquals(VeLiveWindow.CORRECTIONS_PAUSED + ".", VeAutotunePane.closedLoopState(false, true, true, false));
        assertEquals(VeLiveWindow.CLOSED_LOOP_ON, VeAutotunePane.closedLoopState(true, false, true, true));
        assertFalse(off.contains("Turn that setting"), off);
        assertFalse(off.contains("overshoot"), off);
        assertTrue(VeLiveWindow.CLEARS_TRIMS.endsWith("this only ever adds fuel."));
    }

    // Correction B: Restore starting VE on a running engine says what it takes out and asks.

    private static Map<String, Double> lean() {
        return frame(METRIC, 2000, 50, 1.08, 1.08);
    }

    /** Fresh or stale live data is told on the rig's own clock, so that a pause of the test machine changes nothing. */
    private static VeAutotuneLivePaneTest.Rig plainRig() {
        try {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(VeAutotuneTestModel.ini(),
                VeAutotuneTestModel.image(METRIC), null);
            rig.pane.wallClock = () -> Math.round(rig.time * 1000);
            return rig;
        } catch (IniParsingException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void restoreOnARunningEngineThatTakesFuelOutAsksFirst() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = plainRig();
            rig.frames(lean(), 1);
            double start = rig.rear(1, 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 12);
            rig.pane.start.doClick();
            double tuned = rig.rear(1, 1);
            assertTrue(tuned > start);
            rig.restoreAnswer = false;
            rig.pane.restore.doClick();
            rig.frames(lean(), 0.2);
            assertNotNull(rig.restoreText);
            assertTrue(rig.restoreText.matches("The engine is running\\. Restoring gives \\d+ cells? less VE than the "
                + "ECU runs now, up to [\\d.]+ % less\\. Restore\\?"), rig.restoreText);
            assertTrue(rig.restoreText.contains("up to " + VeLimits.number(Math.round((1 - start / tuned) * 1000)
                / 10.0) + " % less"), rig.restoreText);
            assertEquals(tuned, rig.rear(1, 1), 1e-9, "Cancel restores nothing");
            assertTrue(rig.pane.restore.isEnabled());
            assertTrue(rig.pane.liveState.getText().startsWith("Nothing was restored."), rig.pane.liveState.getText());
            rig.restoreText = null;
            rig.restoreAnswer = true;
            rig.pane.restore.doClick();
            rig.frames(lean(), 0.2);
            assertNotNull(rig.restoreText);
            assertEquals(start, rig.rear(1, 1), 1e-9);
        });
    }

    @Test
    void restoreWithTheEngineStoppedOrAddingFuelOnlyAsksNothing() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = plainRig();
            rig.frames(lean(), 1);
            double start = rig.rear(1, 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 12);
            rig.pane.start.doClick();
            rig.stopped();
            rig.restoreAnswer = false;
            rig.pane.restore.doClick();
            rig.stopped();
            assertNull(rig.restoreText, "the engine is stopped");
            assertEquals(start, rig.rear(1, 1), 1e-9);

            // A session that only took fuel out: Restore adds fuel everywhere and asks nothing.
            VeAutotuneLivePaneTest.Rig rich = plainRig();
            Map<String, Double> rich90 = frame(METRIC, 2000, 50, 0.90, 0.90);
            rich.frames(rich90, 1);
            double richStart = rich.rear(1, 1);
            rich.pane.start.doClick();
            rich.frames(rich90, 30);
            rich.pane.start.doClick();
            assertTrue(rich.rear(1, 1) < richStart, "took fuel out");
            rich.restoreAnswer = false;
            rich.pane.restore.doClick();
            rich.frames(rich90, 0.2);
            assertNull(rich.restoreText);
            assertEquals(richStart, rich.rear(1, 1), 1e-9);
        });
    }

    private static VeAutotuneLivePaneTest.Rig rigOrFail(double[][][] trims, Node settings) {
        try {
            return rig(trims, settings);
        } catch (IniParsingException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void restoreAsksAgainstWhatHoldsWhenTheAnswerComes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            // Live tuning still writes while the question is open: what Restore takes out grows, so nothing is
            // restored.
            VeAutotuneLivePaneTest.Rig rig = plainRig();
            rig.frames(lean(), 1);
            double start = rig.rear(1, 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 12);
            assertTrue(rig.pane.liveActive());
            rig.whileAsked = () -> rig.frames(frame(METRIC, 2000, 50, 1.15, 1.15), 10);
            rig.restoreAnswer = true;
            double asked = rig.rear(1, 1);
            rig.pane.restore.doClick();
            assertNotNull(rig.restoreText);
            assertTrue(rig.rear(1, 1) > asked, "live tuning added fuel during the question");
            assertTrue(rig.rear(1, 1) > start, "nothing was restored");
            assertTrue(rig.pane.liveState.getText().startsWith("Nothing was restored: live tuning added fuel while the "
                + "question was open"), rig.pane.liveState.getText());

            // The session goes meanwhile (as when the ECU comes back with another INI): nothing is restored.
            VeAutotuneLivePaneTest.Rig again = plainRig();
            again.frames(lean(), 1);
            again.pane.start.doClick();
            again.frames(lean(), 12);
            again.pane.start.doClick();
            double tuned = again.rear(1, 1);
            again.whileAsked = () -> again.pane.writer = null;
            again.pane.restore.doClick();
            assertNotNull(again.restoreText);
            assertEquals(tuned, again.rear(1, 1), 1e-9);
            assertTrue(again.pane.liveState.getText().contains("live tuning started again or the ECU changed"),
                again.pane.liveState.getText());
        });
    }

    @Test
    void restoreAsksWhenLiveDataDoesNotShowTheEngineStopped() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = plainRig();
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 12);
            rig.pane.start.doClick();
            double tuned = rig.rear(1, 1);
            // The link is up, but no frame came for 3 s: the engine may still run.
            rig.time += 3;
            assertFalse(rig.pane.engineStopped());
            assertFalse(rig.pane.engineRunning());
            rig.restoreAnswer = false;
            rig.pane.restore.doClick();
            assertNotNull(rig.restoreText);
            assertTrue(rig.restoreText.startsWith("Live data does not show the engine stopped. Restoring gives "),
                rig.restoreText);
            assertEquals(tuned, rig.rear(1, 1), 1e-9);
        });
    }

    /**
     * With the clear on, the checks that the ECU's trims are unchanged take a negative trim that now reads 0 as no
     * change, decided from the reads alone: a link lost after 5 of 16 cells and a reconnect stop no removals; after a
     * saved clear and an ECU restart Restore starting VE works. With the setting off they are as before.
     */
    @Test
    void aNegativeTrimNowAtZeroIsNoChangeOfTheEcusTrims() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(new double[][][]{trims(-0.18), trims(0)}, new Node());
            int[] writes = {0};
            rig.ecu.afterTrimWrite = () -> {
                if (++writes[0] == 5) {
                    rig.disconnect();
                }
            };
            Map<String, Double> starved = starved(0.22, -0.18);
            rig.frames(starved, 1);
            rig.pane.start.doClick();
            rig.frames(starved, 3);
            assertEquals(5, rig.ecu.trimWrites.size());
            assertFalse(rig.pane.trimClear.records().get(0).checked, "no read-back: the link was lost");
            rig.ecu.afterTrimWrite = () -> {
            };
            rig.frames(starved, 0.3);
            rig.ecu.connection = new Object();
            rig.link();
            rig.pane.refresh();
            rig.frames(starved, 2);
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertNull(rig.pane.writer.session.removalStop(REAR), rig.pane.writer.session.removalStop(REAR));
            assertNull(rig.pane.writer.session.removalStop(1));
            assertFalse(rig.pane.liveState.getText().contains("may have loaded old trims"), rig.pane.liveState.getText());
        });
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(new double[][][]{trims(-0.18), trims(0)}, new Node());
            // The rear also reads 8 % lean, so that live tuning writes it richer and Restore has something to do.
            Map<String, Double> starved = starved(0.22, -0.18);
            starved.put("lambdaValue", 1.08);
            starved.put("veAnalyzeAfrLambda1", 1.08);
            starved.put("afrGasolineScale", 1.08 * VeAutotuneTestModel.STOICH_AFR);
            rig.frames(starved, 1);
            rig.pane.start.doClick();
            rig.frames(starved, 12);
            assertEquals(1, rig.ecu.saves, "the clear was saved");
            assertTrue(rig.pane.restore.isEnabled() || rig.pane.writer.session.writes > 0, "live tuning wrote");
            // A key cycle: the ECU restarts and loads its stored trims, which hold the clear.
            Map<String, Double> loading = new java.util.HashMap<>(starved);
            loading.put(VeLtftTrims.LOAD_PENDING, 1.0);
            rig.frames(loading, 0.3);
            assertFalse(rig.pane.liveActive(), "the restart ends the session");
            rig.frames(starved, 1);
            rig.pane.restore.doClick();
            String note = rig.pane.liveState.getText();
            assertFalse(note.contains("Nothing was written"), note);
            assertTrue(note.contains("apart from old negative trims that are now cleared"), note);
        });
        SwingUtilities.invokeAndWait(() -> {
            // The setting off: five cells that read 0 after a reconnect are a change, as without the clear.
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(new double[][][]{trims(-0.18), trims(0)}, rescueOff());
            Map<String, Double> starved = starved(0.22, -0.18);
            rig.frames(starved, 1);
            rig.pane.start.doClick();
            rig.frames(starved, 3);
            rig.disconnect();
            for (int col = 0; col < 5; col++) {
                rig.ecu.trims[0][1][col] = 0;
            }
            rig.frames(starved, 0.3);
            rig.ecu.connection = new Object();
            rig.link();
            rig.pane.refresh();
            rig.frames(starved, 2);
            assertTrue(rig.ecu.trimWrites.isEmpty());
            assertNotNull(rig.pane.writer.session.removalStop(REAR));
        });
    }

    /** Frames one by one until the clear's first cell write waits on the link. */
    private static void untilAWriteWaits(VeAutotuneLivePaneTest.Rig rig, Map<String, Double> frame) {
        rig.ecu.holdTrimWrites = true;
        for (int i = 0; i < 100 && rig.ecu.heldTrimWrites.isEmpty(); i++) {
            rig.frames(frame, VeAutotunePane.TEST_FRAME_SECONDS);
        }
        assertEquals(1, rig.ecu.heldTrimWrites.size(), "a cell write waits on the link");
    }

    /**
     * Stop and switching the setting off hold back a cell write already waiting on the link at once, not at the
     * next tick.
     */
    @Test
    void stopOrTheSettingOffHoldsBackAWriteOnTheLinkAtOnce() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(new double[][][]{trims(-0.18), trims(0)}, new Node());
            Map<String, Double> starved = starved(0.22, -0.18);
            rig.frames(starved, 1);
            rig.pane.start.doClick();
            untilAWriteWaits(rig, starved);
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            rig.ecu.releaseTrimWrite();
            assertTrue(rig.ecu.trimWrites.isEmpty(), "Stop: not sent");
            assertEquals(1, rig.ecu.trimWritesHeldBack);

            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            untilAWriteWaits(rig, starved);
            rig.pane.settingsSection.rescue.setSelected(false);
            rig.ecu.releaseTrimWrite();
            assertTrue(rig.ecu.trimWrites.isEmpty(), "setting off: not sent");
            assertEquals(2, rig.ecu.trimWritesHeldBack);
            rig.frames(starved, 5);
            assertTrue(rig.ecu.trimWrites.isEmpty());
        });
    }

    /** A frame that shows the engine stopped holds back a cell write waiting on the link before any tick. */
    @Test
    void anEngineStopInTheNewestFrameHoldsBackAWriteOnTheLink() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(new double[][][]{trims(-0.18), trims(0)}, new Node());
            Map<String, Double> starved = starved(0.22, -0.18);
            rig.frames(starved, 1);
            rig.pane.start.doClick();
            untilAWriteWaits(rig, starved);
            Map<String, Double> stopped = starved(0.22, -0.18);
            stopped.put("RPMValue", 0.0);
            rig.pane.showFrame(stopped);
            rig.ecu.releaseTrimWrite();
            assertTrue(rig.ecu.trimWrites.isEmpty(), "the engine stopped: not sent");
            assertEquals(1, rig.ecu.trimWritesHeldBack);
        });
    }

    /**
     * Without trim learning in the tune the ECU cannot move a trim, so on a serial link of 40 ms per request piece
     * one clear clears the whole 4 x 4 block, the square at the point first.
     */
    @Test
    void withoutLearningOneClearOnASlowLinkClearsTheWholeBlockSquareFirst() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig;
            try {
                rig = new VeAutotuneLivePaneTest.Rig(VeAutotuneTestModel.rescueIni(
                    VeAutotuneTestModel.MASTER_SIGNATURE, true), VeAutotuneTestModel.ltftCorrecting(
                    VeAutotuneTestModel.image(METRIC)), new double[][][]{trims(-0.18), trims(0)}, new Node());
            } catch (IniParsingException e) {
                throw new IllegalStateException(e);
            }
            VeAutotuneLivePaneTest.Rig linked = rig;
            rig.ecu.running = true;
            rig.pane.wallClock = () -> Math.round(linked.time * 1000);
            Map<String, Double> starved = starved(0.22, -0.18);
            rig.frames(starved, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            rig.ecu.link = new VeApplySequenceTest.FakeEcu.Link(0.04, () -> linked.time);
            rig.frames(starved, 6);
            assertEquals(1, rig.pane.trimClear.records().size());
            VeTrimClear.Record record = rig.pane.trimClear.records().get(0);
            assertEquals(16, record.cleared, String.valueOf(record.ended));
            assertNull(record.ended);
            java.util.List<String> writes = new java.util.ArrayList<>(rig.ecu.log);
            writes.removeIf(e -> !e.startsWith("write"));
            assertEquals(16, writes.size());
            assertEquals(java.util.Arrays.asList("write 1 1 1", "write 1 1 2", "write 1 2 1", "write 1 2 2"),
                writes.subList(0, 4), "the square at 2000 rpm, 50 kPa first");
            onlyZero(rig, new double[][][]{trims(-0.18), trims(0)});
        });
    }

    /** Other firmware ends the session: the clear's line goes with it and does not stay up. */
    @Test
    void anotherIniTakesTheLineAway() throws Exception, IniParsingException {
        IniFileModel other = VeAutotuneTestModel.rescueIni("rusEFI master.2026.12.20.hd81.other", false);
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(new double[][][]{trims(-0.18), trims(0)}, new Node());
            Map<String, Double> starved = starved(0.22, -0.18);
            rig.frames(starved, 1);
            rig.pane.start.doClick();
            rig.frames(starved, 3);
            assertTrue(rig.pane.trimClearState.getText().startsWith("Rear: cleared"), rig.pane.trimClearState.getText());
            rig.linkIni = other;
            rig.pane.refresh();
            assertNull(rig.pane.writer, "the session is gone");
            assertEquals("", rig.pane.trimClearState.getText());
            rig.frames(starved, 1);
            rig.pane.refresh();
            assertEquals("", rig.pane.trimClearState.getText());
        });
    }

    /**
     * [tag:ve_trim_load] While the ECU may still load its stored trims later, no old trim is cleared, also when the
     * tuner accepted that risk for live tuning: Details says it waits. Once the load is proven, it clears.
     */
    @Test
    void aLoadNotProvenWaits() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(new double[][][]{trims(-0.18), trims(0)}, new Node());
            rig.ecu.load = VeLtftTrims.Load.UNPROVEN;
            Map<String, Double> starved = starved(0.22, -0.18);
            rig.frames(starved, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            rig.frames(starved, 5);
            assertTrue(rig.ecu.trimWrites.isEmpty());
            assertTrue(rig.pane.detailsText().contains("Waiting: old trims can be cleared once the engine has run for a "
                + "few seconds."), rig.pane.detailsText());
            rig.ecu.load = VeLtftTrims.Load.LOADED;
            rig.frames(starved, 4);
            assertEquals(16, rig.ecu.trimWrites.size());

            // The pane's own rule: the wait for the stored trims timed out and the ECU learned since. It ran, so the
            // trims it shows are the real ones, and nobody is asked.
            VeAutotuneLivePaneTest.Rig ran = rigOrFail(new double[][][]{trims(-0.18), trims(0)}, new Node());
            ran.ecu.loads = ran.pane::trimLoad;
            Map<String, Double> learned = starved(0.22, -0.18);
            learned.put(VeLtftTrims.LOAD_PENDING, 0.0);
            learned.put(VeLtftTrims.LOAD_ERROR, 1.0);
            learned.put(VeLtftTrims.SD_PRESENT, 1.0);
            learned.put(VeLtftTrims.HITS, 5.0);
            ran.confirmAnswer = true;
            ran.frames(learned, 1);
            ran.pane.start.doClick();
            assertTrue(ran.pane.liveActive(), ran.pane.liveState.getText());
            ran.frames(learned, 5);
            assertEquals(16, ran.ecu.trimWrites.size(), ran.pane.detailsText());
            assertNull(ran.confirmText);
        });
    }

    /**
     * The Start window does not contradict itself while old trims can be cleared: the trims paragraph says they are
     * counted and the clear's sentence stands in it, once.
     */
    @Test
    void theStartWindowSaysOnceWhatHappensToTheTrims() {
        for (VeLiveWindow.Trims trims : VeLiveWindow.Trims.values()) {
            for (boolean learn : new boolean[]{false, true}) {
                String text = VeLiveWindow.text(VeOldLimits.LIMITS, "from 75 kPa", trims, false, false, learn,
                    true, true, "");
                String what = trims + " learn " + learn + ": " + text;
                assertFalse(text.contains("nothing is moved"), what);
                assertFalse(text.contains("leaves them in place"), what);
                assertFalse(text.contains("stay where they are"), what);
                assertEquals(text.indexOf(VeLiveWindow.CLEARS_TRIMS), text.lastIndexOf(VeLiveWindow.CLEARS_TRIMS), what);
                assertTrue(text.contains(VeLiveWindow.CLEARS_TRIMS), what);
                if (trims != VeLiveWindow.Trims.NONE) {
                    String paragraph = text.split("\n\n")[1];
                    assertTrue(paragraph.contains(VeLiveWindow.CLEARS_TRIMS), what);
                    assertTrue(paragraph.contains("counted"), what);
                }
                // With the setting off the window says what it said before.
                String off = VeLiveWindow.text(VeOldLimits.LIMITS, "from 75 kPa", trims, false, false, learn,
                    true, false, "");
                assertFalse(off.contains(VeLiveWindow.CLEARS_TRIMS), off);
                if (trims == VeLiveWindow.Trims.LEARNED) {
                    assertTrue(off.contains(VeLiveWindow.TRIMS_STAY), off);
                }
            }
        }
    }

    /**
     * [tag:ve_trim_floor] Adding fuel never waits for the clear, proven on one serial link that carries the reads,
     * the cell writes, the save and the VE uploads in the order sent, each request piece taking 40 ms. The rear turns
     * lean at different moments, so that its first richer write is sent while the clear reads, writes, reads back or
     * saves. Every upload that adds fuel reaches the ECU at most one request piece after it would without the clear,
     * and at most two pieces after it was sent (its own and one already on the link); the first one is sent at the
     * same moment with and without the clear. Also with a reconnect in the middle of a clear.
     */
    @Test
    void aRicherUploadNeverWaitsBehindTheClearOnTheLink() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            double piece = 0.04;
            java.util.Set<VeTrimClear.Step> seen = java.util.EnumSet.noneOf(VeTrimClear.Step.class);
            for (int offset = 0; offset <= 30; offset++) {
                double[][] first = new double[2][];
                for (int run = 0; run < 2; run++) {
                    VeAutotuneLivePaneTest.Rig rig = rigOrFail(new double[][][]{trims(-0.18), trims(0)},
                        run == 0 ? rescueOff() : new Node());
                    linkedRun(rig, piece, offset * 0.1, false);
                    assertFalse(rig.richerUploads.isEmpty(), "offset " + offset + " run " + run);
                    reachedInTime(rig, piece, "offset " + offset + " run " + run);
                    first[run] = rig.richerUploads.get(0);
                    if (run == 1) {
                        seen.add(rig.clearSteps.get(0));
                        seen.add(rig.sendSteps.get(0));
                        assertTrue(rig.ecu.trimWrites.size() > 0, "the clear ran");
                    }
                }
                assertEquals(first[0][0], first[1][0], 1e-9, "offset " + offset + ": sent at the same moment");
                assertTrue(first[1][1] <= first[0][1] + piece + 1e-9, "offset " + offset + ": reached " + first[1][1]
                    + " vs " + first[0][1]);
            }
            for (VeTrimClear.Step step : new VeTrimClear.Step[]{VeTrimClear.Step.READING, VeTrimClear.Step.WRITING,
                    VeTrimClear.Step.CHECKING, VeTrimClear.Step.SAVING}) {
                assertTrue(seen.contains(step), "a richer write sent while the clear was " + step + ": " + seen);
            }
            // A reconnect while the clear writes: the uploads after it do not wait either.
            for (int offset = 0; offset <= 10; offset++) {
                VeAutotuneLivePaneTest.Rig rig = rigOrFail(new double[][][]{trims(-0.18), trims(0)}, new Node());
                linkedRun(rig, piece, 1.5 + offset * 0.1, true);
                assertFalse(rig.richerUploads.isEmpty());
                reachedInTime(rig, piece, "reconnect offset " + offset);
            }
        });
    }

    /** Every upload that adds fuel reached the ECU within two request pieces (one still on its way at the end). */
    private static void reachedInTime(VeAutotuneLivePaneTest.Rig rig, double piece, String what) {
        for (double[] upload : rig.richerUploads) {
            double reached = Double.isNaN(upload[1]) ? rig.time : upload[1];
            assertTrue(reached - upload[0] <= 2 * piece + 1e-9, what + ": sent " + upload[0] + " reached " + upload[1]);
        }
    }

    /**
     * Starts live tuning on a link of {@code piece} s per request piece, runs starved frames and turns the rear 8 %
     * lean {@code leanAfter} s after Start; with {@code reconnect}, the connection is replaced once the clear writes.
     */
    private static void linkedRun(VeAutotuneLivePaneTest.Rig rig, double piece, double leanAfter, boolean reconnect) {
        Map<String, Double> starved = starved(0.22, -0.18);
        rig.frames(starved, 1);
        rig.pane.start.doClick();
        assertTrue(rig.pane.liveActive());
        rig.ecu.link = new VeApplySequenceTest.FakeEcu.Link(piece, () -> rig.time);
        Map<String, Double> lean = starved(0.22, -0.18);
        lean.put("lambdaValue", 1.08);
        lean.put("veAnalyzeAfrLambda1", 1.08);
        lean.put("afrGasolineScale", 1.08 * VeAutotuneTestModel.STOICH_AFR);
        rig.frames(starved, leanAfter);
        boolean reconnected = !reconnect;
        for (int i = 0; i < 60; i++) {
            if (!reconnected && rig.pane.trimClear.step() == VeTrimClear.Step.WRITING) {
                rig.ecu.connection = new Object();
                rig.link();
                rig.pane.refresh();
                reconnected = true;
            }
            rig.frames(lean, VeAutotunePane.TEST_FRAME_SECONDS);
        }
    }

    /** "The engine runs" is asked of fresh live data: stale frames with a running RPM allow no trim write. */
    @Test
    void staleLiveDataAllowsNoTrimWrite() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(new double[][][]{trims(-0.18), trims(0)}, new Node());
            Map<String, Double> starved = starved(0.22, -0.18);
            rig.frames(starved, 1);
            rig.pane.start.doClick();
            rig.ecu.holdReads = true;
            rig.frames(starved, 3);
            assertTrue(rig.pane.trimClear.busy(), "the clear's read is on the link");
            // No frame for 2 s; the newest still shows 2000 rpm.
            rig.time += 2;
            assertFalse(rig.pane.engineRunning());
            rig.ecu.answerHeldRead();
            assertTrue(rig.ecu.trimWrites.isEmpty(), "no write on stale live data");
        });
    }
}
