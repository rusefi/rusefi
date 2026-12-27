package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleUnaryOperator;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The speed-up after the owner's dyno day with test build 10 ("Changes should be quicker ... Adjusting faster if the
 * AFR is farther from target"): a load test that ignores the V-twin's MAP pulsing, a written cell that keeps half of
 * its data, and the fast rule for a cell far from its target.
 */
class VeFastRuleTest {
    /**
     * The default limits with the leave-alone band these tests were written with ({@link VeOldLimits#BAND}, 0.5 %): the
     * owner's 2 % default must not move how the tool learns here.
     */
    private static final VeLimits DEFAULTS = VeLimits.DEFAULTS.withDoneWithin(VeOldLimits.BAND);

    private static final boolean METRIC = true;
    private static final int REAR = 0;

    private static VeAutotune tune(IniFileModel ini) {
        return VeOldLimits.tune(new VeAutotune(ini, VeAutotuneTestModel.image(METRIC), ini.getVeAnalyzeMaps().get(REAR)));
    }

    /** Seconds the rear table learned and set aside as a transient, over frames of {@code dt} with this load. */
    private static double[] settle(DoubleUnaryOperator load, double seconds, double dt) throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune rear = tune(ini);
        VeAutotuneEngine engine = new VeAutotuneEngine(ini, Collections.singletonList(rear));
        double[] counted = new double[3];
        engine.setListener(point -> {
            if (point.time < 1) {
                return;
            }
            if (rear.reason == null) {
                counted[0] += point.seconds;
                if (Double.isNaN(counted[2])) {
                    counted[2] = point.time;
                }
            } else if (rear.reason == VeRejectReason.TRANSIENT) {
                counted[1] += point.seconds;
            }
        });
        counted[2] = Double.NaN;
        for (int i = 0; i * dt < seconds; i++) {
            double t = i * dt;
            Map<String, Double> f = frame(METRIC, 2000, load.applyAsDouble(t), 1.0, 1.0);
            engine.add(new VeAutotuneFrame(t, f, true, true));
        }
        engine.finish();
        return counted;
    }

    // P1: the load-steadiness band

    @Test
    void aSteadyEngineWhoseLoadSwingsEightPercentFromFrameToFrameIsLearned() throws IniParsingException {
        // MAP pulsing of a V-twin at 48 kPa: every other 20 Hz frame reads 8 % higher, the mean does not move. No frame
        // to frame change reaches the load rate's step (LOAD_RATE over RATE_WINDOW), so only the band can set it aside.
        double[] seconds = settle(t -> Math.round(t / 0.05) % 2 == 0 ? 48 : 48 * 1.08, 8, 0.05);
        assertTrue(seconds[0] > 6.5, "learned " + seconds[0] + " s, set aside " + seconds[1] + " s");
        assertEquals(0, seconds[1], 1e-9, "set aside as a transient");
    }

    @Test
    void aLoadThatMovesMoreThanTenPercentInsideTheWindowIsSetAside() throws IniParsingException {
        // The same pulsing, 11 % from frame to frame: still more than the band, so the wall film cannot be trusted.
        double[] seconds = settle(t -> Math.round(t / 0.05) % 2 == 0 ? 46 : 46 * 1.11, 8, 0.05);
        assertEquals(0, seconds[0], 1e-9, "learned");
        assertTrue(seconds[1] > 6.5, "set aside " + seconds[1] + " s");
        assertEquals(0.10, VeAutotuneEngine.LOAD_SETTLE, 1e-12);
    }

    @Test
    void aRealLoadStepStillWaitsItsSettleTime() throws IniParsingException {
        // 40 kPa, then at 4 s a step to 52 kPa (30 %): a load event, and the wall film's settle window after it.
        double step = 4;
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune rear = tune(ini);
        VeAutotuneEngine engine = new VeAutotuneEngine(ini, Collections.singletonList(rear));
        double[] firstAfter = {Double.NaN};
        engine.setListener(point -> {
            if (point.time >= step && rear.reason == null && Double.isNaN(firstAfter[0])) {
                firstAfter[0] = point.time;
            }
        });
        for (int i = 0; i * 0.05 < 8; i++) {
            double t = i * 0.05;
            engine.add(new VeAutotuneFrame(t, frame(METRIC, 2000, t < step ? 40 : 52, 1.0, 1.0), true, true));
        }
        engine.finish();
        double settle = VeAutotuneEngine.settleSeconds(2000);
        assertTrue(firstAfter[0] - step >= settle - 1e-9, "first learned point " + (firstAfter[0] - step)
            + " s after the step, settle " + settle + " s");
        assertTrue(firstAfter[0] - step < settle + 0.5, "learned again " + (firstAfter[0] - step) + " s after");
    }

    // P2: a written cell keeps half of its data

    /** One full-weight point: a 25 Hz frame. */
    private static final double FULL = VeCellStatistics.SAMPLE_SECONDS;
    /** A point on the cell (0, 0) of the square (0, 0), and one halfway to (0, 1). */
    private static final double[] ON_CELL = {1, 0, 0, 0};
    private static final double[] HALFWAY = {0.5, 0.5, 0, 0};

    private static Double[][] table(double cell) {
        return new Double[][]{{cell, 50.0}, {50.0, 50.0}};
    }

    @Test
    void aWrittenCellKeepsHalfOfItsWeightAndItsNeedIsWhatRemains() {
        VeCellStatistics stats = new VeCellStatistics(2, 2);
        for (int i = 0; i < 40; i++) {
            stats.add(0, 0, 0, 1.10, 1, FULL, ON_CELL);
        }
        // The cell needs 10 % more; half of it is written.
        stats.veChanged(Collections.singletonList(new int[]{0, 0}), table(50), table(52.5));
        VeCellStatistics.Summary kept = stats.summary(0, 0);
        assertEquals(40 * VeCellStatistics.KEEP_SHARE, kept.weight, 1e-9);
        assertEquals(20, kept.weight, 1e-9);
        // Rescaled to the new fuel: what remains is 1.10 / 1.05, about 4.8 % more.
        assertEquals(1.10 / 1.05, kept.factor, VeCellStatistics.BIN_WIDTH);
        // Nothing came after the write yet.
        assertEquals(0, stats.freshSummary(0, 0).weight, 1e-12);
        assertTrue(stats.keepsWrittenData(0, 0));
        for (int i = 0; i < 5; i++) {
            stats.add(0, 0, 0, 1.0476, 1, FULL, ON_CELL);
        }
        assertEquals(25, stats.summary(0, 0).weight, 1e-9);
        assertEquals(5, stats.freshSummary(0, 0).weight, 1e-9);
    }

    @Test
    void aSecondWriteDoesNotCountTheSameReadingsTwice() {
        VeCellStatistics stats = new VeCellStatistics(2, 2);
        for (int i = 0; i < 40; i++) {
            stats.add(0, 0, 0, 1.10, 1, FULL, ON_CELL);
        }
        stats.veChanged(Collections.singletonList(new int[]{0, 0}), table(50), table(52.5));
        stats.veChanged(Collections.singletonList(new int[]{0, 0}), table(52.5), table(55));
        // A quarter of the readings' weight after two writes, rescaled twice: on target.
        assertEquals(10, stats.summary(0, 0).weight, 1e-9);
        assertEquals(1.0, stats.summary(0, 0).factor, VeCellStatistics.BIN_WIDTH);
        assertEquals(0, stats.freshSummary(0, 0).weight, 1e-12);
    }

    @Test
    void aSecondWriteStartsTheReadingsSinceTheWriteAgain() {
        VeCellStatistics stats = new VeCellStatistics(2, 2);
        for (int i = 0; i < 40; i++) {
            stats.add(0, 0, 0, 1.10, 1, FULL, ON_CELL);
        }
        stats.veChanged(Collections.singletonList(new int[]{0, 0}), table(50), table(52.5));
        for (int i = 0; i < 8; i++) {
            stats.add(0, 0, 0, 1.0476, 1, FULL, ON_CELL);
        }
        assertEquals(8, stats.freshSummary(0, 0).weight, 1e-9);
        stats.veChanged(Collections.singletonList(new int[]{0, 0}), table(52.5), table(55));
        // The readings since the first write ran with other fuel: done is measured on readings after this one only.
        assertTrue(stats.keepsWrittenData(0, 0));
        assertEquals(0, stats.freshSummary(0, 0).weight, 1e-12);
        stats.add(0, 0, 0, 1.0, 1, FULL, ON_CELL);
        assertEquals(1, stats.freshSummary(0, 0).weight, 1e-9);
        assertEquals(1.0, stats.freshSummary(0, 0).factor, VeCellStatistics.BIN_WIDTH);
    }

    @Test
    void theReadingsSinceAWriteAreRescaledAtANeighboursWrite() {
        VeCellStatistics stats = new VeCellStatistics(2, 2);
        for (int i = 0; i < 40; i++) {
            stats.add(0, 0, 0, 1.10, 1, FULL, ON_CELL);
        }
        stats.veChanged(Collections.singletonList(new int[]{0, 0}), table(50), table(55));
        for (int i = 0; i < 10; i++) {
            stats.add(0, 0, 0, 1.0, 1, FULL, HALFWAY);
        }
        assertEquals(1.0, stats.freshSummary(0, 0).factor, VeCellStatistics.BIN_WIDTH);
        // The neighbour (0, 1) gets 10 % more: the readings halfway ran with 52.5 and get 55 now.
        stats.veChanged(Collections.singletonList(new int[]{0, 1}), new Double[][]{{55.0, 50.0}, {50.0, 50.0}},
            new Double[][]{{55.0, 55.0}, {50.0, 50.0}});
        assertEquals(10, stats.freshSummary(0, 0).weight, 1e-9);
        assertEquals(52.5 / 55, stats.freshSummary(0, 0).factor, VeCellStatistics.BIN_WIDTH);
    }

    @Test
    void neighboursKeepAllOfTheirDataRescaledAsBefore() {
        VeCellStatistics stats = new VeCellStatistics(2, 2);
        for (int i = 0; i < 40; i++) {
            stats.add(0, 1, 1, 1.00, 1, FULL, HALFWAY);
        }
        stats.veChanged(Collections.singletonList(new int[]{0, 0}), table(50), table(52.5));
        VeCellStatistics.Summary neighbour = stats.summary(0, 1);
        assertEquals(40, neighbour.weight, 1e-9);
        // Its points ran halfway between the two cells: their fuel rose by 2.5 %.
        assertEquals(1.0 / 1.025, neighbour.factor, VeCellStatistics.BIN_WIDTH);
        assertFalse(stats.keepsWrittenData(0, 1));
        assertSame(stats.summary(0, 1), stats.freshSummary(0, 1));
    }

    @Test
    void clearingTheCellOrEverythingEmptiesTheKeptData() {
        VeCellStatistics stats = new VeCellStatistics(2, 2);
        for (int i = 0; i < 40; i++) {
            stats.add(0, 0, 0, 1.10, 1, FULL, ON_CELL);
            stats.add(1, 1, 3, 1.10, 1, FULL, new double[]{0, 0, 0, 1});
        }
        stats.veChanged(java.util.Arrays.asList(new int[]{0, 0}, new int[]{1, 1}), table(50),
            new Double[][]{{52.5, 50.0}, {50.0, 52.5}});
        stats.clear(0, 0);
        assertEquals(0, stats.summary(0, 0).weightAll, 1e-12);
        assertEquals(0, stats.freshSummary(0, 0).weightAll, 1e-12);
        assertFalse(stats.keepsWrittenData(0, 0));
        assertTrue(stats.summary(1, 1).weight > 0);
        stats.clear();
        assertEquals(0, stats.summary(1, 1).weightAll, 1e-12);
        assertEquals(0, stats.storedBins());
    }

    /** The rear table at 50 kPa, 2000 rpm (cell 1/1, light load), with the default limits. */
    private static final int ROW = 1;
    private static final int COL = 1;
    private static final double FRAME = VeAutotune.NOMINAL_FRAME_SECONDS;

    /** A table and the tune image it writes, fed as the ECU runs its VE: the wideband reads needed over the VE. */
    private static final class Cell {
        final ConfigurationImage working = VeAutotuneTestModel.image(METRIC);
        final VeAutotune tune;
        double time;

        Cell(VeLimits limits, int row) throws IniParsingException {
            IniFileModel ini = VeAutotuneTestModel.ini();
            tune = new VeAutotune(ini, working, ini.getVeAnalyzeMaps().get(REAR));
            tune.setLimits(limits);
            this.row = row;
        }

        final int row;

        double ve() {
            return tune.ve.values[row][COL];
        }

        /** {@code frames} readings while the engine needs this VE; the ECU runs the cell's VE as written. */
        void feed(double needed, int frames) {
            for (int i = 0; i < frames; i++) {
                double lambda = needed / ve();
                Map<String, Double> point = frame(METRIC, 2000, VeAutotuneTestModel.LOAD_BINS_KPA[row], lambda, lambda);
                point.put("currentVe", ve());
                assertTrue(tune.learn(point, lambda, lambda, null, null, false, true, FRAME, time),
                    () -> "rejected: " + tune.reason);
                time += FRAME;
            }
        }

        VeCellProposal proposal() {
            return tune.proposal(row, COL);
        }

        /** Writes the proposal's value as the ECU takes it. */
        void write(double value) {
            tune.writeVe(working, row, COL, value);
            assertEquals(1, tune.reloadVe(working, time).size());
        }
    }

    // Point 2: done stays a measurement

    @Test
    void aCellWrittenOnPlentyOfDataIsNotDoneOnItsKeptDataAlone() throws IniParsingException {
        Cell cell = new Cell(DEFAULTS, ROW);
        cell.feed(53, 2 * VeAutotuneTestModel.FULL_FRAMES);
        VeCellProposal first = cell.proposal();
        assertEquals(53.0, first.newVe, 1e-9);
        cell.write(first.newVe);
        // The kept half reads on target: nothing to write, but that is a prediction, not a measurement.
        VeCellProposal written = cell.proposal();
        assertEquals(VeAutotuneTestModel.FULL_FRAMES, written.weight, 1e-6);
        assertEquals(0, written.needPercent, 0.1);
        assertEquals(VeCellProposal.Status.LOW_DATA, written.status);
        assertTrue(written.checking);
        assertEquals(written.oldVe, written.newVe, 1e-12);
        cell.feed(53, (int) VeAutotune.MIN_WEIGHT - 1);
        assertEquals(VeCellProposal.Status.LOW_DATA, cell.proposal().status);
        assertTrue(cell.proposal().checking);
        // Readings since the write with the weight a cell is done on: now it is measured.
        cell.feed(53, 1);
        assertEquals(VeCellProposal.Status.WITHIN_DEADBAND, cell.proposal().status);
        assertFalse(cell.proposal().checking);
    }

    @Test
    void doneNeedsTheReadingsSinceTheWriteWithinTheBand() throws IniParsingException {
        Cell cell = new Cell(DEFAULTS, ROW);
        cell.feed(53, 2 * VeAutotuneTestModel.FULL_FRAMES);
        cell.write(cell.proposal().newVe);
        // The engine reads 1 % lean since the write: with the kept data inside the 0.5 % band, nothing is written, but
        // the cell is not done either.
        cell.feed(53 * 1.01, 5);
        VeCellProposal checking = cell.proposal();
        assertTrue(Math.abs(checking.needPercent) < VeOldLimits.BAND, "need " + checking.needPercent);
        assertEquals(VeCellProposal.Status.LOW_DATA, checking.status);
        assertTrue(checking.checking);
        assertEquals(checking.oldVe, checking.newVe, 1e-12);
    }

    @Test
    void aCellNeverWrittenIsDoneAsBefore() throws IniParsingException {
        Cell cell = new Cell(DEFAULTS, ROW);
        cell.feed(50, (int) VeAutotune.MIN_WEIGHT);
        assertEquals(VeCellProposal.Status.WITHIN_DEADBAND, cell.proposal().status);
        assertFalse(cell.proposal().checking);
    }

    // P3: the fast rule

    /** The rear table at 90 kPa: a high-load row with the default limits. */
    private static final int HIGH_ROW = 3;

    @Test
    void theFastRuleIsThreePercentEitherWayAtWeightTen() throws IniParsingException {
        VeAutotune tune = new Cell(DEFAULTS, ROW).tune;
        assertEquals(0.03, VeAutotune.FAR_NEED, 1e-12);
        assertEquals(10, VeAutotune.FAST_WEIGHT, 1e-12);
        assertEquals(10, tune.fullWeight(0.03), 1e-12);
        assertEquals(10, tune.fullWeight(-0.03), 1e-12);
        assertEquals(10, tune.fullWeight(0.25), 1e-12);
        assertEquals(VeAutotune.FULL_WEIGHT, tune.fullWeight(0.029), 1e-12);
        assertEquals(VeAutotune.FULL_WEIGHT, tune.fullWeight(-0.029), 1e-12);
        assertEquals(VeAutotune.FULL_WEIGHT, tune.fullWeight(Double.NaN), 1e-12);
    }

    @Test
    void aNeedOfThreePercentGetsItsFullChangeAtWeightTen() throws IniParsingException {
        // 3.02 %: the mean of readings that each read exactly 3 % comes out a rounding error under it.
        Cell cell = new Cell(DEFAULTS, ROW);
        cell.feed(50 * 1.0302, (int) VeAutotune.FAST_WEIGHT);
        VeCellProposal far = cell.proposal();
        assertEquals(VeAutotune.FAST_WEIGHT, far.weight, 1e-9);
        assertEquals(3.02, far.needPercent, 1e-6);
        assertEquals(VeCellProposal.Status.UPDATED, far.status);
        assertEquals(3.02, far.wantedPercent, 1e-6);
        assertEquals(51.5, far.newVe, 1e-9);
        assertEquals(3.02, VeTableCells.needs(far), 1e-6, "the tooltip's measured need is the need, not the share "
            + "of the old blend at weight 25");
    }

    @Test
    void aNeedJustUnderThreePercentGetsItsShareAsBefore() throws IniParsingException {
        Cell cell = new Cell(DEFAULTS, ROW);
        cell.feed(50 * 1.029, (int) VeAutotune.FAST_WEIGHT);
        VeCellProposal near = cell.proposal();
        assertEquals(2.9, near.needPercent, 1e-6);
        assertEquals(2.9 * VeAutotune.FAST_WEIGHT / VeAutotune.FULL_WEIGHT, near.wantedPercent, 1e-6);
        assertTrue(near.newVe < 51, "new VE " + near.newVe);
        assertEquals(2.9, VeTableCells.needs(near), 1e-6, "the tooltip's measured need is the need, not the share");
    }

    @Test
    void aFarCellIsDueAtAHoldAtWeightTenANearOneAtTwentyFive() throws IniParsingException {
        Cell far = new Cell(DEFAULTS, ROW);
        far.feed(53, (int) VeAutotune.FAST_WEIGHT);
        Cell near = new Cell(DEFAULTS, ROW);
        near.feed(51, (int) VeAutotune.FAST_WEIGHT);
        VeLiveSession session = new VeLiveSession(java.util.Arrays.asList(far.tune, near.tune),
            new boolean[]{true, true}, far.working, DEFAULTS);
        assertEquals(VeAutotune.FAST_WEIGHT, session.dueWeight(0, session.proposal(0, ROW, COL)), 1e-12);
        assertEquals(VeLiveSession.DUE_WEIGHT, session.dueWeight(1, session.proposal(1, ROW, COL)), 1e-12);
        assertEquals(25, VeLiveSession.DUE_WEIGHT, 1e-12);
    }

    @Test
    void takingFuelOutAtHighLoadIsFastToo() throws IniParsingException {
        // The owner's decision (21 December, "Fast everywhere"): the fast rule holds both ways at every load, also for
        // taking fuel out at high load, knowing that after a short false rich reading there the engine runs lean more
        // often. No slower pace for any direction or load.
        Cell cell = new Cell(DEFAULTS, HIGH_ROW);
        assertTrue(cell.tune.highLoadRows(DEFAULTS)[HIGH_ROW]);
        cell.feed(47.5, (int) VeAutotune.FAST_WEIGHT);
        VeCellProposal rich = cell.proposal();
        assertEquals(-5.0, rich.needPercent, 1e-6);
        assertEquals(47.5, rich.newVe, 1e-9);
    }

    @Test
    void theOwnersLimitsStillCapAFastStep() throws IniParsingException {
        VeLimits small = DEFAULTS.withPercents(new double[]{1, 1, 50, 50, 1, 1});
        Cell lean = new Cell(small, ROW);
        lean.feed(55, (int) VeAutotune.FAST_WEIGHT);
        assertEquals(VeCellProposal.Status.LIMITED, lean.proposal().status);
        assertEquals(50.5, lean.proposal().newVe, 1e-9);
        Cell rich = new Cell(small, HIGH_ROW);
        rich.feed(45, (int) VeAutotune.FAST_WEIGHT);
        assertEquals(VeCellProposal.Status.LIMITED, rich.proposal().status);
        assertEquals(49.5, rich.proposal().newVe, 1e-9);
    }

    // Point 4: at high load a lean reading always gets fuel

    /** The proposal adds fuel: it is written as it is. */
    private static boolean adds(VeCellProposal cell) {
        return VeAutotune.addsFuel(cell);
    }

    @Test
    void aLeanCellAtHighLoadGetsItsFirstFuelNoLaterAndInNoSmallerStepThanBefore() throws IniParsingException {
        for (double percent : new double[]{0.6, 1, 2, 2.9, 3, 5, 10, 25}) {
            Cell now = new Cell(DEFAULTS, HIGH_ROW);
            Cell before = new Cell(DEFAULTS, HIGH_ROW);
            before.tune.slowRuleForUnitTest();
            int nowFirst = -1;
            int beforeFirst = -1;
            double nowStep = Double.NaN;
            double beforeStep = Double.NaN;
            for (int frame = 0; frame < 60 && beforeFirst < 0; frame++) {
                now.feed(50 * (1 + percent / 100), 1);
                before.feed(50 * (1 + percent / 100), 1);
                if (nowFirst < 0 && adds(now.proposal())) {
                    nowFirst = frame;
                    nowStep = now.proposal().newVe;
                }
                if (adds(before.proposal())) {
                    beforeFirst = frame;
                    beforeStep = before.proposal().newVe;
                }
            }
            String where = percent + " % lean";
            assertTrue(beforeFirst >= 0, where + ": no fuel before");
            assertTrue(nowFirst >= 0 && nowFirst <= beforeFirst, where + ": first fuel at frame " + nowFirst
                + ", before " + beforeFirst);
            if (nowFirst == beforeFirst) {
                assertTrue(nowStep >= beforeStep, where + ": step " + nowStep + ", before " + beforeStep);
            }
            // At the frame the old rule gave its first fuel, the new one offers at least as much.
            assertTrue(now.proposal().newVe >= beforeStep, where + ": " + now.proposal().newVe + " < " + beforeStep);
        }
    }

    @Test
    void atHighLoadKeptDataNeverHoldsBackOrShrinksAnAddition() throws IniParsingException {
        for (double again : new double[]{1, 2, 4, 8}) {
            Cell kept = new Cell(DEFAULTS, HIGH_ROW);
            Cell dropped = new Cell(DEFAULTS, HIGH_ROW);
            dropped.tune.stats.keepShareForUnitTest(0);
            dropped.tune.leanStats.keepShareForUnitTest(0);
            // The engine needs 5 % more: both write the whole of it.
            for (Cell cell : new Cell[]{kept, dropped}) {
                cell.feed(52.5, (int) VeAutotune.FAST_WEIGHT);
                assertEquals(52.5, cell.proposal().newVe, 1e-9);
                cell.write(52.5);
            }
            assertTrue(kept.tune.stats.keepsWrittenData(HIGH_ROW, COL));
            // Then it needs more again: the data the written cell kept says it is right.
            String where = again + " % more again";
            int writes = 0;
            for (int frame = 0; frame < 80; frame++) {
                for (Cell cell : new Cell[]{kept, dropped}) {
                    cell.feed(52.5 * (1 + again / 100), 1);
                }
                VeCellProposal withKept = kept.proposal();
                VeCellProposal without = dropped.proposal();
                if (adds(without)) {
                    assertTrue(adds(withKept), where + ", frame " + frame + ": held back");
                    assertTrue(withKept.newVe >= without.newVe, where + ", frame " + frame + ": " + withKept.newVe
                        + " < " + without.newVe);
                    for (Cell cell : new Cell[]{kept, dropped}) {
                        cell.write(without.newVe);
                    }
                    writes++;
                }
            }
            assertTrue(writes > 0, where);
        }
    }

    /**
     * [tag:ve_kept_data_never_holds_fuel] A high-load cell 10 % lean, written +5 % on 100 frames: its kept data offer
     * the rest (55.00). The fresh readings that follow add fuel too, from frame 5 on in a smaller step on little
     * weight; the offer never falls below what all of the cell's data offer. At light load the cell goes by all of its
     * data, as before.
     */
    @Test
    void theOfferOfAWrittenHighLoadCellNeverFallsWhenAFreshReadingAddsFuel() throws IniParsingException {
        for (int row : new int[]{ROW, HIGH_ROW}) {
            Cell cell = new Cell(DEFAULTS, row);
            cell.feed(55, 100);
            assertEquals(55.0, cell.proposal().newVe, 1e-9);
            cell.write(52.5);
            double offer = cell.proposal().newVe;
            assertEquals(55.0, offer, 1e-9, "row " + row + ": the kept data offer the rest");
            for (int frame = 1; frame <= 12; frame++) {
                cell.feed(55, 1);
                VeCellProposal now = cell.proposal();
                String where = "row " + row + ", fresh frame " + frame + ": " + now.newVe + " w=" + now.weight;
                assertTrue(adds(now), where);
                assertTrue(now.newVe >= offer - 1e-9, where + " < " + offer);
                assertTrue(now.weight >= 50 + frame - 1e-9, where + ": decided on all of its data");
                offer = now.newVe;
            }
        }
    }

    /**
     * The reviewer's sequence: step limit 5 % at high load, the engine needs 15 % more. A 0.1 s reading there counts
     * 2.5 samples ([tag:ve_high_load_real_time]), so the first step comes on 4 readings (the fast rule's weight 10).
     * After it the kept data reach the fast rule's weight 2 readings later, the fresh data alone 4 readings later: the
     * cell is due at the sooner of the two, with the larger offer.
     */
    @Test
    void aWrittenHighLoadCellIsDueNoLaterThanWithAllItsDataOrWithTheFreshDataAlone() throws IniParsingException {
        VeLimits limits = DEFAULTS.withPercents(new double[]{5, 2, 50, 50, 5, 5});
        Cell kept = new Cell(limits, HIGH_ROW);
        Cell dropped = new Cell(limits, HIGH_ROW);
        dropped.tune.stats.keepShareForUnitTest(0);
        dropped.tune.leanStats.keepShareForUnitTest(0);
        double reading = kept.tune.stats.weight(HIGH_ROW, 1, FRAME);
        assertEquals(2.5, reading, 1e-9);
        for (Cell cell : new Cell[]{kept, dropped}) {
            cell.feed(50 * 1.15, (int) Math.round(VeAutotune.FAST_WEIGHT / reading));
            assertEquals(52.5, cell.proposal().newVe, 1e-9);
            cell.write(52.5);
        }
        double keptWeight = kept.proposal().weight;
        assertEquals(VeAutotune.FAST_WEIGHT * VeCellStatistics.KEEP_SHARE, keptWeight, 1e-9);
        int keptDue = -1;
        int droppedDue = -1;
        for (int frame = 1; frame <= 15; frame++) {
            kept.feed(50 * 1.15, 1);
            dropped.feed(50 * 1.15, 1);
            VeCellProposal k = kept.proposal();
            VeCellProposal d = dropped.proposal();
            boolean dueK = adds(k) && k.weight >= kept.tune.fullWeight(k.needPercent / 100);
            boolean dueD = adds(d) && d.weight >= dropped.tune.fullWeight(d.needPercent / 100);
            if (keptDue < 0 && dueK) {
                keptDue = frame;
                assertEquals(55.1, k.newVe, 1e-9, "the step limit's whole step on all of the data");
            }
            if (droppedDue < 0 && dueD) {
                droppedDue = frame;
            }
            if (adds(d)) {
                assertTrue(adds(k) && k.newVe >= d.newVe - 1e-9, "frame " + frame + ": " + k.newVe + " < " + d.newVe);
            }
        }
        assertEquals((int) Math.round((VeAutotune.FAST_WEIGHT - keptWeight) / reading), keptDue,
            "due on all of its data");
        assertEquals((int) Math.round(VeAutotune.FAST_WEIGHT / reading), droppedDue, "due on the fresh data alone");
    }

    @Test
    void atLightLoadTheKeptDataGivesTheNextCorrectionSooner() throws IniParsingException {
        // P2: after a write that went too far, the kept data at light load corrects it on a few new readings.
        Cell kept = new Cell(DEFAULTS, ROW);
        Cell dropped = new Cell(DEFAULTS, ROW);
        dropped.tune.stats.keepShareForUnitTest(0);
        dropped.tune.leanStats.keepShareForUnitTest(0);
        for (Cell cell : new Cell[]{kept, dropped}) {
            cell.feed(55, 2 * VeAutotuneTestModel.FULL_FRAMES);
            cell.write(52.5);
        }
        int keptFirst = -1;
        int droppedFirst = -1;
        for (int frame = 0; frame < 60; frame++) {
            kept.feed(55, 1);
            dropped.feed(55, 1);
            if (keptFirst < 0 && kept.proposal().learned()) {
                keptFirst = frame;
            }
            if (droppedFirst < 0 && dropped.proposal().learned()) {
                droppedFirst = frame;
            }
        }
        assertTrue(keptFirst >= 0 && keptFirst < droppedFirst, "kept " + keptFirst + ", dropped " + droppedFirst);
    }

    // Guards on the simulated engine, fixed seeds

    /** Per frame of 50 ms, a MAP pulse of the size the owner's logs show: about 1 kPa from frame to frame. */
    private static double pulse(long seed, double time) {
        return 0.75 * new java.util.Random(seed * 1_000_003L + (long) Math.floor(time / 0.05)).nextGaussian();
    }

    @Test
    void aSteadyHoldWithTheLogsMapPulsingSetsLittleAsideForLoad() throws IniParsingException {
        for (long seed = 1; seed <= 3; seed++) {
            for (double kpa : new double[]{40, 45}) {
                VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> 1.0, 0.3);
                long s = seed;
                VeLiveDyno.Scenario hold = t -> new double[]{2000, kpa + pulse(s, t), 30, 0};
                dyno.run(hold, 2);
                double[] seconds = new double[2];
                dyno.engine.setListener(j -> {
                    if (j.engineReason == null) {
                        seconds[0] += j.seconds;
                        if (dyno.tunes.get(0).reason == VeRejectReason.TRANSIENT) {
                            seconds[1] += j.seconds;
                        }
                    }
                });
                dyno.run(hold, 30);
                double share = seconds[1] / seconds[0];
                assertTrue(share < 0.10, "seed " + seed + ", " + kpa + " kPa: " + share + " set aside for load");
            }
        }
    }

    /** Seconds from Start until cylinder c's cell is within 2 % of the truth and stays there; NaN when never. */
    private static double[] within2(boolean slow, long seed, int row, int col, double truth, double seconds)
            throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> truth, 0.3);
        dyno.limit(DEFAULTS);
        if (slow) {
            for (VeAutotune tune : dyno.tunes) {
                tune.slowRuleForUnitTest();
            }
        }
        double[] first = {Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN};
        dyno.onWrite = write -> {
            int c = (int) write[1];
            if ((int) write[2] == row && (int) write[3] == col && Double.isNaN(first[2 + c])) {
                first[2 + c] = write[0];
                first[4 + c] = write[5] / write[4] - 1;
            }
        };
        VeLiveDyno.Scenario hold = VeLiveDyno.hold(row, col);
        dyno.run(hold, 2);
        dyno.startLive();
        double start = dyno.time;
        while (dyno.time < start + seconds) {
            dyno.run(hold, 0.1);
            for (int c = 0; c < 2; c++) {
                boolean in = Math.abs(dyno.cellError(c, row, col)) < 0.02;
                if (!in) {
                    first[c] = Double.NaN;
                } else if (Double.isNaN(first[c])) {
                    first[c] = dyno.time - start;
                }
            }
        }
        for (int c = 0; c < 2; c++) {
            first[2 + c] -= start;
        }
        return first;
    }

    @Test
    void aLightLoadCellTenPercentOffIsWithinTwoPercentSoonerThanBefore() throws IniParsingException {
        for (long seed = 1; seed <= 3; seed++) {
            for (double truth : new double[]{1.10, 1 / 1.10}) {
                double[] now = within2(false, seed, ROW, COL, truth, 30);
                double[] before = within2(true, seed, ROW, COL, truth, 30);
                for (int c = 0; c < 2; c++) {
                    String where = "seed " + seed + ", truth " + truth + ", cylinder " + c;
                    assertTrue(now[c] < before[c], where + ": " + now[c] + " s, before " + before[c] + " s");
                }
            }
        }
    }

    @Test
    void aLeanCellAtHighLoadGetsItsFirstFuelNoLaterAndNoLessOnTheSimulatedEngine() throws IniParsingException {
        for (long seed = 1; seed <= 3; seed++) {
            for (double truth : new double[]{1.02, 1.05, 1.10, 1.25}) {
                double[] now = within2(false, seed, HIGH_ROW, COL, truth, 20);
                double[] before = within2(true, seed, HIGH_ROW, COL, truth, 20);
                for (int c = 0; c < 2; c++) {
                    String where = "seed " + seed + ", truth " + truth + ", cylinder " + c;
                    assertTrue(now[2 + c] <= before[2 + c] + 1e-9, where + ": first fuel " + now[2 + c]
                        + " s, before " + before[2 + c] + " s");
                    if (Math.abs(now[2 + c] - before[2 + c]) < 1e-9) {
                        assertTrue(now[4 + c] >= before[4 + c] - 1e-9, where + ": first step " + now[4 + c]
                            + ", before " + before[4 + c]);
                    }
                }
            }
        }
    }
}
