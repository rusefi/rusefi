package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * [tag:ve_done_hold] With the hold switched on ({@link VeAutotune#holdDoneForUnitTest}), a cell that became done stays
 * done while it needs less fuel by less than twice the tolerance and holds less than twice the data it was last within
 * the tolerance with, until its data is reset; a need for more fuel past the tolerance ends it at once. The console
 * makes every tune with the hold off: held data delays fuel for a cell that turns lean afterwards
 * ({@link #aDoneCellThatTurnsLeanGetsItsFuelNoLaterThanWithoutAHold}).
 */
class VeDoneHoldTest {
    private static final boolean METRIC = true;
    private static final double FRAME = VeAutotune.NOMINAL_FRAME_SECONDS;
    /** Rows of the test table: 30, 50, 70 and 90 kPa; only 90 kPa is high load by default. */
    private static final int LIGHT_ROW = 1;
    private static final int HIGH_ROW = 3;
    private static final int COL = 1;
    private static final double[] LOADS = {30, 50, 70, 90};
    /** Frames on target before the need moves: the cell is done with this weight, and held up to twice it. */
    private static final int DONE_FRAMES = 2 * VeAutotuneTestModel.FULL_FRAMES;
    /** Frames after it: 30 of 80, so the need is 3/8 of the new frames' own. */
    private static final int MOVED_FRAMES = 30;

    private static ConfigurationImage image;

    private static VeAutotune rear(VeLimits limits) throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        image = VeAutotuneTestModel.image(METRIC);
        VeAutotune tune = VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0)));
        tune.setLimits(limits);
        tune.holdDoneForUnitTest();
        return tune;
    }

    private static void feed(VeAutotune tune, int row, double lambda, int frames) {
        Map<String, Double> point = frame(METRIC, 2000, LOADS[row], lambda, lambda);
        for (int i = 0; i < frames; i++) {
            assertTrue(tune.sample(point, true, FRAME));
        }
    }

    /**
     * Done on target, then {@link #MOVED_FRAMES} frames whose own need is {@code percent}, so the cell needs 3/8 of it;
     * the same data fed to a tune that never judged the cell on the way.
     */
    private static VeAutotune[] doneThenMoved(VeLimits limits, int row, double percent) throws IniParsingException {
        VeAutotune held = rear(limits);
        VeAutotune fresh = rear(limits);
        for (VeAutotune tune : new VeAutotune[]{held, fresh}) {
            feed(tune, row, 1.0, DONE_FRAMES);
        }
        assertEquals(VeCellProposal.Status.WITHIN_DEADBAND, held.proposal(row, COL).status);
        assertFalse(held.proposal(row, COL).doneHeld, "within the tolerance: done as before");
        for (VeAutotune tune : new VeAutotune[]{held, fresh}) {
            feed(tune, row, 1 + percent / 100, MOVED_FRAMES);
        }
        return new VeAutotune[]{held, fresh};
    }

    private static double needPercent(VeCellProposal cell) {
        return VeTableCells.needs(cell);
    }

    @Test
    void theRuleHoldsOnlyLessFuelAndOnlyUpToTwiceTheTolerance() {
        double tolerance = VeAutotune.DEADBAND;
        assertFalse(VeAutotune.done(-0.0075, tolerance, tolerance, false), "not done before: as today");
        assertTrue(VeAutotune.done(-0.0075, tolerance, tolerance, true));
        assertTrue(VeAutotune.done(-0.0045, tolerance, tolerance, false));
        assertFalse(VeAutotune.done(-0.0100, tolerance, tolerance, true), "twice the tolerance is outside");
        assertFalse(VeAutotune.done(0.0055, tolerance, tolerance, true), "more fuel is never held");
        assertTrue(VeAutotune.done(0.0045, tolerance, tolerance, true));
        // A 3 % tolerance at high load: lean is done only within 0.5 % and never held; rich holds up to 6 %.
        assertFalse(VeAutotune.done(0.006, 0.005, 0.03, true));
        assertTrue(VeAutotune.done(-0.05, 0.03, 0.03, true));
        assertFalse(VeAutotune.done(-0.06, 0.03, 0.03, true));
    }

    @Test
    void aDoneCellHoldsARichNeedUpToTwiceTheToleranceAndThenLetsGo() throws IniParsingException {
        // 2 % rich frames: the cell needs 0.75 % less, outside the 0.5 % tolerance, inside twice it.
        VeAutotune[] pair = doneThenMoved(VeOldLimits.LIMITS, LIGHT_ROW, -2);
        VeCellProposal held = pair[0].proposal(LIGHT_ROW, COL);
        VeCellProposal fresh = pair[1].proposal(LIGHT_ROW, COL);
        assertEquals(-0.75, needPercent(held), 0.05);
        assertEquals(needPercent(fresh), needPercent(held), 1e-12, "the same data");
        assertEquals(VeCellProposal.Status.WITHIN_DEADBAND, held.status);
        assertTrue(held.doneHeld);
        assertEquals(held.oldVe, held.newVe, 0, "no fuel taken out");
        assertFalse(held.learned());
        assertEquals(VeCellProposal.Status.UPDATED, fresh.status, "never done: it takes the fuel out, as before");
        assertTrue(fresh.newVe < fresh.oldVe);
        assertFalse(fresh.doneHeld);
        assertTrue(pair[0].proposal(LIGHT_ROW, COL).doneHeld, "asked again, it stays held");
        assertEquals("Done: the fuel here came inside the leave-alone band (± 0.5 % AFR error) and now needs about "
                + "0.7 % less. A done cell "
                + "stays done while it needs less than 1 % less, until twice as much data has come in or a cell next "
                + "to it changes; no fuel is taken out meanwhile. Fuel is still added as soon as it needs more than "
                + "0.5 % more.",
            VeTestCells.of(VeOldLimits.LIMITS, pair[0]).sentence(0, LIGHT_ROW, COL));

        // Past twice the tolerance it lets go and takes the fuel out as before.
        VeAutotune tune = pair[0];
        feed(tune, LIGHT_ROW, 0.975, 16);
        VeCellProposal out = tune.proposal(LIGHT_ROW, COL);
        assertTrue(needPercent(out) < -1, "need " + needPercent(out));
        assertTrue(out.weight < VeCellStatistics.DONE_HOLD_GROWTH * DONE_FRAMES, "not the lapse");
        assertEquals(VeCellProposal.Status.UPDATED, out.status);
        assertTrue(out.newVe < out.oldVe);
        assertFalse(out.doneHeld);
        assertFalse(tune.stats.doneHeld(LIGHT_ROW, COL, 0), "the hold ended");
    }

    @Test
    void theHoldLapsesOnceTheCellHoldsTwiceTheDataItWasDoneWith() throws IniParsingException {
        VeAutotune tune = doneThenMoved(VeOldLimits.LIMITS, LIGHT_ROW, -2)[0];
        assertTrue(tune.proposal(LIGHT_ROW, COL).doneHeld);
        // The need stays 0.75 % less while the data grows to twice what the cell was done with.
        int frames = 0;
        VeCellProposal cell = tune.proposal(LIGHT_ROW, COL);
        while (cell.doneHeld && frames < 1000) {
            feed(tune, LIGHT_ROW, 0.9925, 1);
            frames++;
            cell = tune.proposal(LIGHT_ROW, COL);
        }
        assertEquals(VeCellStatistics.DONE_HOLD_GROWTH * DONE_FRAMES, cell.weight, 1.01);
        assertEquals(-0.75, needPercent(cell), 0.05);
        assertEquals(VeCellProposal.Status.UPDATED, cell.status, "judged by the tolerance again: fuel out");
        assertTrue(frames > 0);
    }

    @Test
    void aLeanNeedPastTheToleranceEndsDoneAtOnceInEveryRowAndIsWrittenAsBefore() throws IniParsingException {
        for (int row : new int[]{LIGHT_ROW, HIGH_ROW}) {
            // 2.1 % lean frames: the cell needs 0.8 % more.
            VeAutotune[] pair = doneThenMoved(VeOldLimits.LIMITS, row, 2.1);
            VeCellProposal held = pair[0].proposal(row, COL);
            VeCellProposal fresh = pair[1].proposal(row, COL);
            String at = "row " + row + ": need " + needPercent(held);
            assertTrue(needPercent(held) > 0.5 && needPercent(held) < 1, at);
            assertFalse(held.doneHeld, at);
            assertEquals(fresh.status, held.status, at);
            assertEquals(fresh.newVe, held.newVe, 0, at + ": the same fuel as a cell that was never done");
            assertTrue(held.newVe > held.oldVe, at + ": fuel added");
            assertTrue(held.learned(), at);
        }
    }

    @Test
    void atHighLoadOnlyRichNeedsAreHeld() throws IniParsingException {
        VeAutotune[] rich = doneThenMoved(VeOldLimits.LIMITS, HIGH_ROW, -2);
        VeCellProposal cell = rich[0].proposal(HIGH_ROW, COL);
        assertEquals(-0.75, needPercent(cell), 0.05);
        assertEquals(VeCellProposal.Status.WITHIN_DEADBAND, cell.status);
        assertTrue(cell.doneHeld);
        assertEquals(cell.oldVe, cell.newVe, 0);
        assertNotEquals(VeCellProposal.Status.WITHIN_DEADBAND, rich[1].proposal(HIGH_ROW, COL).status);

        // The same held cell turning lean past the tolerance: done ends at once and fuel goes in.
        VeAutotune tune = rich[0];
        feed(tune, HIGH_ROW, 1.03, 40);
        VeCellProposal lean = tune.proposal(HIGH_ROW, COL);
        assertTrue(needPercent(lean) > 0.5, "need " + needPercent(lean));
        assertFalse(lean.doneHeld);
        assertTrue(lean.learned());
        assertTrue(lean.newVe > lean.oldVe);
    }

    @Test
    void liveTuningHoldsTheSameCellAndWritesNothingThere() throws IniParsingException {
        VeAutotune[] pair = doneThenMoved(VeOldLimits.LIMITS, LIGHT_ROW, -2);
        VeLiveSession held = new VeLiveSession(Collections.singletonList(pair[0]), new boolean[]{true}, image,
            VeOldLimits.LIMITS);
        VeLiveSession fresh = new VeLiveSession(Collections.singletonList(pair[1]), new boolean[]{true}, image,
            VeOldLimits.LIMITS);
        VeCellProposal live = held.proposal(0, LIGHT_ROW, COL);
        assertEquals(VeCellProposal.Status.WITHIN_DEADBAND, live.status);
        assertTrue(live.doneHeld);
        assertFalse(held.due(0, LIGHT_ROW, COL, 1e9), "nothing to write");
        // Never done, live tuning would take the fuel out here once its other rules let it (here the trim floor
        // holds it back without a read of the ECU's trims).
        VeCellProposal never = fresh.proposal(0, LIGHT_ROW, COL);
        assertNotEquals(VeCellProposal.Status.WITHIN_DEADBAND, never.status);
        assertTrue(never.wantedPercent < -0.5);
    }

    @Test
    void newDataForTheCellEndsTheHold() throws IniParsingException {
        // The cell's data cleared (Reset data, a new tune and a changed table start new statistics altogether).
        VeAutotune tune = doneThenMoved(VeOldLimits.LIMITS, LIGHT_ROW, -2)[0];
        assertTrue(tune.proposal(LIGHT_ROW, COL).doneHeld);
        tune.stats.clear(LIGHT_ROW, COL);
        assertFalse(tune.stats.doneHeld(LIGHT_ROW, COL, 0));
        feed(tune, LIGHT_ROW, 0.9925, DONE_FRAMES);
        VeCellProposal after = tune.proposal(LIGHT_ROW, COL);
        assertFalse(after.doneHeld);
        assertEquals(VeCellProposal.Status.UPDATED, after.status, "measured again: judged afresh");

        VeAutotune all = doneThenMoved(VeOldLimits.LIMITS, LIGHT_ROW, -2)[0];
        assertTrue(all.proposal(LIGHT_ROW, COL).doneHeld);
        all.stats.clear();
        assertFalse(all.stats.doneHeld(LIGHT_ROW, COL, 0));

        // A write to a neighbour rescales the cell's data to the fuel it gets now: judged afresh too.
        VeAutotune rescaled = doneThenMoved(VeOldLimits.LIMITS, LIGHT_ROW, -2)[0];
        assertTrue(rescaled.proposal(LIGHT_ROW, COL).doneHeld);
        Double[][] before = new Double[rescaled.ve.values.length][];
        Double[][] now = new Double[before.length][];
        for (int r = 0; r < before.length; r++) {
            before[r] = rescaled.ve.values[r].clone();
            now[r] = rescaled.ve.values[r].clone();
        }
        now[LIGHT_ROW][COL + 1] = before[LIGHT_ROW][COL + 1] + 0.5;
        rescaled.stats.veChanged(Collections.singletonList(new int[]{LIGHT_ROW, COL + 1}), before, now);
        assertFalse(rescaled.stats.doneHeld(LIGHT_ROW, COL, 0));
    }

    @Test
    void anotherViewOfTheCellNeitherTakesNorEndsTheHold() throws IniParsingException {
        VeAutotune tune = doneThenMoved(VeOldLimits.LIMITS, LIGHT_ROW, -2)[0];
        assertTrue(tune.proposal(LIGHT_ROW, COL).doneHeld);
        // Judged against a fuel with a 3 % trim (Apply's preview) the same data needs about 3.6 % less: no hold
        // there, and the live view's hold stays.
        VeCellProposal preview = tune.proposal(LIGHT_ROW, COL, 0.03, false);
        assertFalse(preview.doneHeld);
        assertNotEquals(VeCellProposal.Status.WITHIN_DEADBAND, preview.status);
        assertTrue(tune.stats.doneHeld(LIGHT_ROW, COL, 0));
        assertTrue(tune.proposal(LIGHT_ROW, COL).doneHeld);
        // Judged against a fuel 0.7 % leaner the same data is within the tolerance: that view takes no mark of its
        // own, and the live view's stays.
        VeCellProposal inside = tune.proposal(LIGHT_ROW, COL, -0.007, false);
        assertEquals(VeCellProposal.Status.WITHIN_DEADBAND, inside.status);
        assertTrue(Math.abs(needPercent(inside)) < 0.5, "need " + needPercent(inside));
        assertTrue(tune.stats.doneHeld(LIGHT_ROW, COL, 0), "the live view's mark stays");
        assertFalse(tune.stats.doneHeld(LIGHT_ROW, COL, -0.007));
        assertTrue(tune.proposal(LIGHT_ROW, COL).doneHeld);
    }

    /** How a cell that is done, then a little rich, then lean fares: when its first fuel goes in, how long it is lean. */
    private static final class LeanAfterRich {
        /** Frames after the engine turned lean until the first write that adds fuel; -1 for none. */
        int firstAddition = -1;
        /** Frames after the engine turned lean that ran leaner than the lean tolerance. */
        int leanFrames;
        int writes;

        @Override
        public String toString() {
            return String.format(Locale.ROOT, "first fuel in after %d frames, %d frames lean, %d writes", firstAddition,
                leanFrames, writes);
        }
    }

    private enum Hold {
        /** The tune as the console makes it. */
        DEFAULT,
        /** The hold switched on, its mark ended before every judgement: the rule without any hold. */
        NEVER,
        /** The hold switched on. */
        ON
    }

    /**
     * One cell under a live-tuning-like loop: every frame is judged, and a change is written at once (the cell's data
     * then starts again). The engine runs on the cell's target for {@link #DONE_FRAMES}, then needs {@code richPercent}
     * less fuel for {@code richFrames}, then {@code leanPercent} more; the wideband reads the fuel the cell gets now
     * against what the engine needs.
     */
    private static LeanAfterRich leanAfterRich(VeLimits limits, int row, double richPercent, int richFrames,
                                               double leanPercent, Hold hold) throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage working = VeAutotuneTestModel.image(METRIC);
        VeAutotune tune = VeOldLimits.tune(new VeAutotune(ini, working, ini.getVeAnalyzeMaps().get(0)));
        tune.setLimits(limits);
        if (hold != Hold.DEFAULT) {
            tune.holdDoneForUnitTest();
        }
        double start = tune.ve.values[row][COL];
        double leanTolerance = tune.doneWithin(row, 1, limits);
        LeanAfterRich result = new LeanAfterRich();
        int leanAfter = DONE_FRAMES + richFrames;
        double time = 0;
        for (int i = 0; i < leanAfter + 3000; i++) {
            double needed = i < DONE_FRAMES ? start : i < leanAfter ? start * (1 - richPercent / 100)
                : start * (1 + leanPercent / 100);
            double lambda = needed / tune.ve.values[row][COL];
            if (i >= leanAfter && lambda - 1 > leanTolerance) {
                result.leanFrames++;
            }
            Map<String, Double> point = frame(METRIC, 2000, LOADS[row], lambda, lambda);
            // The ECU runs the cell's VE as written.
            point.put("currentVe", tune.ve.values[row][COL]);
            tune.learn(point, lambda, lambda, null, null, false, true, FRAME, time);
            time += FRAME;
            if (hold == Hold.NEVER) {
                tune.stats.holdDone(row, COL, 0, false, false, 0);
            }
            VeCellProposal cell = tune.proposal(row, COL);
            if ((cell.status == VeCellProposal.Status.UPDATED || cell.status == VeCellProposal.Status.LIMITED)
                    && cell.newVe != cell.oldVe) {
                tune.writeVe(working, row, COL, cell.newVe);
                tune.reloadVe(working, time);
                result.writes++;
                if (i >= leanAfter && cell.newVe > cell.oldVe && result.firstAddition < 0) {
                    result.firstAddition = i - leanAfter;
                }
            }
        }
        return result;
    }

    /**
     * [tag:ve_done_hold] The hold is off as the console makes a tune: a cell that was done, then read a little rich
     * (between one and two tolerances) and then turns lean gets its first fuel exactly when, and is lean exactly as
     * long as, without any hold, at a light and a guarded high-load row, with the 0.5 % and a 3 % tolerance. With the
     * hold on, its old rich data delays the first fuel there.
     */
    @Test
    void aDoneCellThatTurnsLeanGetsItsFuelNoLaterThanWithoutAHold() throws IniParsingException {
        StringBuilder report = new StringBuilder();
        boolean onIsLater = false;
        for (double tolerance : new double[]{0.5, 3}) {
            VeLimits limits = VeOldLimits.LIMITS.withDoneWithin(tolerance);
            for (int row : new int[]{LIGHT_ROW, HIGH_ROW}) {
                for (double lean : new double[]{5, 10}) {
                    double rich = 1.9 * tolerance;
                    LeanAfterRich never = leanAfterRich(limits, row, rich, 100, lean, Hold.NEVER);
                    LeanAfterRich shipped = leanAfterRich(limits, row, rich, 100, lean, Hold.DEFAULT);
                    LeanAfterRich on = leanAfterRich(limits, row, rich, 100, lean, Hold.ON);
                    String at = String.format(Locale.ROOT, "tolerance %.1f %%, row %d, %.1f %% rich then %.0f %% "
                        + "lean: without a hold %s; as shipped %s; hold on %s", tolerance, row, rich, lean, never,
                        shipped, on);
                    report.append(at).append('\n');
                    assertTrue(never.firstAddition >= 0, at);
                    assertTrue(shipped.firstAddition >= 0 && shipped.firstAddition <= never.firstAddition, at);
                    assertTrue(shipped.leanFrames <= never.leanFrames, at);
                    onIsLater |= on.firstAddition < 0 || on.firstAddition > never.firstAddition
                        || on.leanFrames > never.leanFrames;
                }
            }
        }
        System.out.print("VeDoneHoldTest done, rich, then lean:\n" + report);
        assertTrue(onIsLater, "the hold on delays fuel somewhere, which is why it is off:\n" + report);
    }

    @Test
    void theDoneCountsCountTheHeldCell() throws IniParsingException {
        VeAutotune tune = doneThenMoved(VeOldLimits.LIMITS, LIGHT_ROW, -2)[0];
        assertTrue(tune.proposal(LIGHT_ROW, COL).doneHeld);
        VeTableCells cells = VeTestCells.of(VeOldLimits.LIMITS, tune);
        cells.refresh((t, r, c) -> {
        });
        assertEquals(1, cells.count(0, VeTableCells.Mark.DONE));
        assertTrue(cells.tables[0].has(LIGHT_ROW, COL, VeTableCells.Mark.DONE));
        assertEquals(VeCockpit.DONE, VeCockpit.cellStatus(cells.source(), 0, LIGHT_ROW, COL).text);
    }

    /**
     * One idle cell under live tuning for an hour at 25 frames a second: each frame's need is a slow wander (4 s, as
     * the idle's slow part) and white noise, each giving half the variance of a 10 s mean that scatters by
     * {@code scatter} percent, about a true need of 0. The cell's estimate is the mean of its frames since its last
     * write, as the statistics keep it; it is judged every frame with {@link VeAutotune#done} once it holds
     * {@link VeAutotune#MIN_WEIGHT} frames, a need past the tolerance whose blended step reaches it is written (the
     * cell's data then starts again), and the hold lapses at twice the data the cell was last within the tolerance
     * with, as {@link VeCellStatistics#doneHeld} does.
     * @return Done flips, fuel-out writes and fuel-in writes per minute
     */
    static double[] liveIdle(double scatter, boolean hold, long seed) {
        double hz = 25;
        double tau = 4;
        double window = 10;
        // The 10 s mean of an Ornstein-Uhlenbeck wander has the variance sigma^2 2 tau / T (1 - tau / T (1 - e^-T/tau)).
        double share = 2 * tau / window * (1 - tau / window * (1 - Math.exp(-window / tau)));
        double slowSigma = scatter / 100 / Math.sqrt(2 * share);
        double whiteSigma = scatter / 100 / Math.sqrt(2) * Math.sqrt(window * hz);
        double a = Math.exp(-1 / (hz * tau));
        Random random = new Random(seed);
        double slow = 0;
        double tolerance = VeAutotune.DEADBAND;
        double sum = 0;
        int count = 0;
        boolean held = false;
        int doneCount = 0;
        boolean shown = false;
        int flips = 0;
        int outWrites = 0;
        int inWrites = 0;
        int frames = (int) (3600 * hz);
        for (int i = 0; i < frames; i++) {
            slow = a * slow + Math.sqrt(1 - a * a) * slowSigma * random.nextGaussian();
            sum += slow + whiteSigma * random.nextGaussian();
            count++;
            if (count < VeAutotune.MIN_WEIGHT) {
                continue;
            }
            double need = sum / count;
            boolean wasDone = hold && held && count < VeCellStatistics.DONE_HOLD_GROWTH * doneCount;
            boolean done = VeAutotune.done(need, tolerance, tolerance, wasDone);
            if (done && Math.abs(need) < tolerance) {
                held = true;
                doneCount = count;
            } else if (!done) {
                held = false;
            }
            if (done != shown) {
                flips++;
                shown = done;
            }
            double wanted = need * Math.min(1, count / VeAutotune.FULL_WEIGHT);
            if (!done && Math.abs(wanted) >= tolerance) {
                if (need < 0) {
                    outWrites++;
                } else {
                    inWrites++;
                }
                sum = 0;
                count = 0;
                held = false;
            }
        }
        return new double[]{flips / 60.0, outWrites / 60.0, inWrites / 60.0};
    }

    @Test
    void aNoisyIdleEstimateFlipsTheMarkLessAndTakesLessFuelOutOnNoise() {
        StringBuilder report = new StringBuilder();
        double[] today = new double[3];
        double[] now = new double[3];
        int seeds = 4;
        for (long seed = 1; seed <= seeds; seed++) {
            double[] before = liveIdle(0.6, false, seed);
            double[] after = liveIdle(0.6, true, seed);
            report.append(String.format(Locale.ROOT, "seed %d: today %.2f flips/min (%.2f writes out, %.2f in); held "
                    + "%.2f flips/min (%.2f out, %.2f in)%n", seed, before[0], before[1], before[2], after[0],
                after[1], after[2]));
            for (int k = 0; k < 3; k++) {
                today[k] += before[k] / seeds;
                now[k] += after[k] / seeds;
            }
        }
        report.append(String.format(Locale.ROOT, "mean: today %.2f flips/min (%.2f out, %.2f in); held %.2f flips/min "
            + "(%.2f out, %.2f in)%n", today[0], today[1], today[2], now[0], now[1], now[2]));
        System.out.print("VeDoneHoldTest live idle cell, 0.6 % scatter:\n" + report);
        assertTrue(now[0] < today[0] * 0.8, report.toString());
        assertTrue(now[1] < today[1], "fewer writes out on noise: " + report);
    }
}
