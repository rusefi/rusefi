package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * [tag:ve_high_load_real_time] In the rows from "High load starts at" upwards a reading counts the time it covers, up
 * to {@link VeCellStatistics#TIME_WEIGHTED_MAX_SAMPLES} samples of {@link VeCellStatistics#SAMPLE_SECONDS}; below them
 * it counts at most one sample, as {@link VeRealTimeWeightTest} pins. A wide-open pull at a full data log's 9.17
 * readings a second so fills its cells as fast as at 25 readings a second.
 */
class VeHighLoadRealTimeTest {
    /** Frames a second while the console records a full data log. */
    private static final double FULL_LOG_HZ = 9.17;
    /** One reading of a full data log. */
    private static final double FULL_LOG_SECONDS = 0.109;

    private static boolean[] rows(int count, int... timeWeighted) {
        boolean[] rows = new boolean[count];
        for (int row : timeWeighted) {
            rows[row] = true;
        }
        return rows;
    }

    @Test
    void aReadingInATimeWeightedRowCountsTheTimeItCoversUpToThreeSamples() {
        double[][] cases = {{FULL_LOG_SECONDS, 2.725}, {0.04, 1}, {0.02, 0.5}, {0.5, 3}, {0.12, 3}, {0, 0},
            {-0.1, 0}};
        for (double[] c : cases) {
            VeCellStatistics stats = new VeCellStatistics(2, 1);
            stats.timeWeightedRows(rows(2, 1));
            stats.add(1, 0, 1.0, 1, c[0]);
            assertEquals(c[1], stats.summary(1, 0).weight, 1e-9, "add, " + c[0] + " s");
            stats.addUnused(1, 0, 1, c[0], false);
            assertEquals(2 * c[1], stats.summary(1, 0).weightAll, 1e-9, "addUnused, " + c[0] + " s");
            // The corner share multiplies.
            VeCellStatistics corner = new VeCellStatistics(2, 1);
            corner.timeWeightedRows(rows(2, 1));
            corner.add(1, 0, 1.0, 0.5, c[0]);
            corner.addUnused(1, 0, 0.5, c[0], true);
            assertEquals(0.5 * c[1], corner.summary(1, 0).weight, 1e-9, "add, corner 0.5, " + c[0] + " s");
            assertEquals(c[1], corner.summary(1, 0).weightAll, 1e-9, "both, corner 0.5, " + c[0] + " s");
        }
    }

    @Test
    void everyOtherRowAndNoRowsSetCountAtMostOneSample() {
        double[][] cases = {{FULL_LOG_SECONDS, 1}, {0.04, 1}, {0.02, 0.5}, {0.5, 1}, {0, 0}, {-0.1, 0}};
        for (double[] c : cases) {
            VeCellStatistics other = new VeCellStatistics(2, 1);
            other.timeWeightedRows(rows(2, 1));
            other.add(0, 0, 1.0, 1, c[0]);
            other.addUnused(0, 0, 1, c[0], false);
            assertEquals(c[1], other.summary(0, 0).weight, 1e-9, "other row, add, " + c[0] + " s");
            assertEquals(2 * c[1], other.summary(0, 0).weightAll, 1e-9, "other row, both, " + c[0] + " s");
            VeCellStatistics none = new VeCellStatistics(2, 1);
            none.add(1, 0, 1.0, 1, c[0]);
            none.addUnused(1, 0, 1, c[0], false);
            assertEquals(c[1], none.summary(1, 0).weight, 1e-9, "no rows, add, " + c[0] + " s");
            assertEquals(2 * c[1], none.summary(1, 0).weightAll, 1e-9, "no rows, both, " + c[0] + " s");
        }
    }

    @Test
    void theTablesTimeWeightTheirHighLoadRowsInBothStatistics() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune tune = new VeAutotune(ini, VeAutotuneTestModel.image(true), ini.getVeAnalyzeMaps().get(0));
        boolean[] high = tune.highLoadRows(tune.limits());
        for (int row = 0; row < high.length; row++) {
            assertEquals(high[row], tune.stats.timeWeighted(row), "clean statistics, row " + row);
            assertEquals(high[row], tune.leanStats.timeWeighted(row), "lean statistics, row " + row);
        }
        assertTrue(high[3] && !high[2], Arrays.toString(high));
    }

    /** The clean weight of the cell at 2000 rpm and this load after 8 s of one steady signal at this rate. */
    private static double steadyWeight(double hz, double loadKpa, int row) throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.image(true);
        VeAutotune rear = VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0)));
        VeAutotune front = VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(1)));
        VeAutotuneEngine engine = new VeAutotuneEngine(ini, Arrays.asList(rear, front));
        int frames = (int) Math.round(8 * hz);
        for (int i = 0; i <= frames; i++) {
            engine.add(new VeAutotuneFrame(i / hz, VeAutotuneTestModel.frame(true, 2000, loadKpa, 1.0, 1.0), true,
                true));
        }
        engine.finish();
        return rear.proposal(row, 1).weight;
    }

    @Test
    void aSteadyHighLoadCellGetsTheSameWeightAt9And25ReadingsASecond() throws IniParsingException {
        double slowHigh = steadyWeight(FULL_LOG_HZ, 90, 3);
        double fastHigh = steadyWeight(25, 90, 3);
        double slowPart = steadyWeight(FULL_LOG_HZ, 50, 1);
        double fastPart = steadyWeight(25, 50, 1);
        String what = String.format(Locale.ROOT, "high load %.2f at 9.17/s, %.2f at 25/s; part load %.2f and %.2f",
            slowHigh, fastHigh, slowPart, fastPart);
        System.out.println(what);
        assertTrue(fastHigh > 100, what);
        // Within one reading of 0.109 s.
        assertEquals(fastHigh, slowHigh, FULL_LOG_SECONDS / VeCellStatistics.SAMPLE_SECONDS + 1e-9, what);
        // Part load as before: one sample a reading, 25 / 9.17 = 2.7 times less.
        assertEquals(25 / FULL_LOG_HZ, fastPart / slowPart, 0.05, what);
    }

    @Test
    void movingHighLoadMovesTheRuleAtOnceAndACellKeepsWhatItCollected() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune tune = new VeAutotune(ini, VeAutotuneTestModel.image(true), ini.getVeAnalyzeMaps().get(0));
        tune.setLimits(VeLimits.DEFAULTS);
        tune.stats.add(2, 1, 1.0, 1, FULL_LOG_SECONDS);
        tune.stats.add(3, 1, 1.0, 1, FULL_LOG_SECONDS);
        assertEquals(1, tune.stats.summary(2, 1).weight, 1e-9, "70 kPa is below high load");
        assertEquals(2.725, tune.stats.summary(3, 1).weight, 1e-9, "90 kPa is high load");
        // High load now starts at 60 kPa: the 70 kPa row is time-weighted from the next reading on.
        tune.setLimits(VeLimits.DEFAULTS.withHighLoadKpa(60));
        assertTrue(tune.stats.timeWeighted(2) && tune.leanStats.timeWeighted(2));
        tune.stats.add(2, 1, 1.0, 1, FULL_LOG_SECONDS);
        assertEquals(1 + 2.725, tune.stats.summary(2, 1).weight, 1e-9, "the old reading keeps its weight");
        // And back above 90 kPa: the 90 kPa row counts one sample a reading again, its data stays as collected.
        tune.setLimits(VeLimits.DEFAULTS.withHighLoadKpa(95));
        assertFalse(tune.stats.timeWeighted(3) || tune.leanStats.timeWeighted(3));
        tune.stats.add(3, 1, 1.0, 1, FULL_LOG_SECONDS);
        assertEquals(2.725 + 1, tune.stats.summary(3, 1).weight, 1e-9);
    }

    /** Wide-open pulls on the dyno at 9.17 readings a second, as a full data log records. */
    private static final double[] PULL_RPM = {2500, 2750, 3000, 3250, 3500};
    private static final double[] PULL_LOAD = {50, 70, 85, 100};
    private static final double PULL_RATE = 400;
    private static final double PULL_FROM = 2300;
    private static final double PULL_TO = 3700;
    /** One pull of {@link VeLiveDyno#pulls}: 3.5 s pulling, 3 s overrun, 1.5 s settling. */
    private static final double CYCLE = (PULL_TO - PULL_FROM) / PULL_RATE + 3 + 1.5;
    private static final int WOT_ROW = 3;
    private static final long[] SEEDS = {101, 102, 103, 104};

    /** Per write in the 100 kPa row while live: time since Start, cylinder, column, old VE, new VE. */
    private static List<double[]> wideOpen(long seed, double lean, VeLimits limits, double seconds)
        throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> lean, 0.3, false, PULL_RPM, PULL_LOAD);
        dyno.limit(limits);
        dyno.pollHz = FULL_LOG_HZ;
        VeLiveDyno.Scenario pulls = VeLiveDyno.pulls(PULL_RATE, PULL_FROM, PULL_TO, 100, 100);
        List<double[]> writes = new ArrayList<>();
        double[] start = {Double.NaN};
        dyno.onWrite = w -> {
            if (!Double.isNaN(start[0]) && (int) w[2] == WOT_ROW) {
                writes.add(new double[]{w[0] - start[0], w[1], w[3], w[4], w[5]});
            }
        };
        dyno.run(pulls, 1);
        start[0] = dyno.time;
        dyno.startLive();
        dyno.run(pulls, seconds);
        return writes;
    }

    /** Of the 2 cylinders x 3 cells the pull crosses in full (2750-3250 rpm), how many were written. */
    private static int cellsWritten(List<double[]> writes, double before) {
        boolean[][] written = new boolean[2][PULL_RPM.length];
        int count = 0;
        for (double[] w : writes) {
            int c = (int) w[1];
            int col = (int) w[2];
            if (w[0] < before && col >= 1 && col <= 3 && !written[c][col]) {
                written[c][col] = true;
                count++;
            }
        }
        return count;
    }

    @Test
    void oneWideOpenPullAtAFullLogsRateWritesA2PercentLeanCell() throws IniParsingException {
        // The 5 % band leaves the cell alone for its error, yet a lean high-load cell still gets fuel (0.5 % rule).
        VeLimits limits = VeLimits.DEFAULTS.withDoneWithin(5);
        StringBuilder what = new StringBuilder();
        int afterOne = 0;
        int afterTwo = 0;
        for (long seed : SEEDS) {
            List<double[]> writes = wideOpen(seed, 1.02, limits, 2 * CYCLE);
            afterOne += cellsWritten(writes, CYCLE);
            afterTwo += cellsWritten(writes, 2 * CYCLE);
            for (double[] w : writes) {
                assertTrue(w[4] > w[3], "every write adds fuel: " + Arrays.toString(w));
            }
        }
        what.append(String.format(Locale.ROOT, "cells written after pull 1: %d, after pull 2: %d of %d", afterOne,
            afterTwo, 6 * SEEDS.length));
        System.out.println(what);
        // At 9.17 readings a second every crossed cell is written in the first pull (it took two before).
        assertEquals(6 * SEEDS.length, afterOne, what.toString());
    }

    @Test
    void aWideOpenWriteKeepsToTheOwnersLimit() throws IniParsingException {
        // Richer per update at high load 1 %; the cells are 5 % lean.
        VeLimits limits = VeLimits.DEFAULTS.withPercents(new double[]{50, 50, 50, 50, 1, 50}).withDoneWithin(5);
        int written = 0;
        for (long seed : SEEDS) {
            List<double[]> writes = wideOpen(seed, 1.05, limits, CYCLE);
            written += cellsWritten(writes, CYCLE);
            for (double[] w : writes) {
                double step = w[4] / w[3] - 1;
                assertTrue(step > 0 && step <= 0.01 + 0.1 / w[3] + 1e-9, "step " + 100 * step + " %: "
                    + Arrays.toString(w));
            }
        }
        assertEquals(6 * SEEDS.length, written, "every crossed cell is written in the first pull, by the limit");
    }

    /** Every write of a part-load ride at 9.17 readings a second, with or without time-weighted high-load rows. */
    private static List<double[]> partLoadRide(boolean timeWeighted) throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(5, VeLiveSessionTest.SMOOTH, 0.3);
        dyno.pollHz = 25;
        dyno.keptHz = FULL_LOG_HZ;
        List<double[]> writes = new ArrayList<>();
        dyno.onWrite = w -> writes.add(w.clone());
        dyno.run(VeLiveDyno.hold(1, 1), 2);
        dyno.startLive();
        if (!timeWeighted) {
            for (VeAutotune tune : dyno.tunes) {
                tune.stats.timeWeightedRows(null);
                tune.leanStats.timeWeightedRows(null);
            }
        }
        VeLiveDyno.Scenario[] parts = {VeLiveDyno.hold(1, 1), VeLiveDyno.hold(2, 3), VeLiveDyno.hold(2, 2),
            VeLiveDyno.hold(0, 1), VeLiveDyno.pulls(1000, 1200, 4800, 35, 65)};
        double[] seconds = {8, 8, 8, 8, 6 * 7.8};
        for (int i = 0; i < parts.length; i++) {
            dyno.run(parts[i], seconds[i]);
        }
        for (VeAutotune tune : dyno.tunes) {
            for (int row = 0; row < VeAutotuneTestModel.LOAD_BINS_KPA.length; row++) {
                assertEquals(timeWeighted && tune.highLoadRows(tune.limits())[row], tune.stats.timeWeighted(row));
            }
        }
        return writes;
    }

    @Test
    void aPartLoadRideIsWriteForWriteTheSameWithAndWithoutTheRule() throws IniParsingException {
        List<double[]> with = partLoadRide(true);
        List<double[]> without = partLoadRide(false);
        assertFalse(with.isEmpty(), "the ride writes");
        assertEquals(without.size(), with.size());
        for (int i = 0; i < with.size(); i++) {
            assertEquals(Arrays.toString(without.get(i)), Arrays.toString(with.get(i)), "write " + i);
            assertTrue(with.get(i)[2] < 3, "a part-load write: " + Arrays.toString(with.get(i)));
        }
    }
}
