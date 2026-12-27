package com.rusefi.autotune;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** Robust per-cell statistics against small hand-computed cases. */
class CellStatisticsTest {
    /** One full-weight point: a 25 Hz frame. */
    private static final double FULL = CellStatistics.SAMPLE_SECONDS;

    @Test
    void medianMadOutlierCutAndMeanByHand() {
        CellStatistics stats = new CellStatistics(1, 1);
        stats.add(0, 0, 1.00, 1, FULL);
        stats.add(0, 0, 1.02, 1, FULL);
        stats.add(0, 0, 1.04, 1, 2 * FULL);
        stats.add(0, 0, 1.04, 1, FULL);
        stats.add(0, 0, 1.30, 1, FULL / 2);
        CellStatistics.Summary s = stats.summary(0, 0);
        // Weights 1, 1, 1 (capped at one sample), 1, 0.5: total 4.5, the lower median is the first value whose
        // cumulative weight reaches 2.25.
        assertEquals(1.04, s.median, 1e-12);
        // |f - m| = 0.04, 0.02, 0, 0, 0.26: the cumulative weight reaches 2.25 at 0.02.
        assertEquals(1.4826 * 0.02, s.mad, 1e-9);
        // Kept within 3 x 0.0297: 1.30 is dropped.
        assertEquals(4, s.weight, 1e-12);
        assertEquals(0.5, s.outlierWeight, 1e-12);
        assertEquals(4.5, s.weightAll, 1e-12);
        assertEquals((1.00 + 1.02 + 2 * 1.04) / 4, s.factor, 1e-12);
        assertEquals(Math.sqrt((0.025 * 0.025 + 0.005 * 0.005 + 2 * 0.015 * 0.015) / 4), s.spread, 1e-9);
        // Every point with a corner weight of at least 0.25 is a hit, outliers included.
        assertEquals(5, s.hits);
        assertEquals(5.5 * FULL, s.seconds, 1e-12);
    }

    @Test
    void lowerMedianOfAnEvenSplit() {
        CellStatistics stats = new CellStatistics(1, 1);
        stats.add(0, 0, 1.00, 1, FULL);
        stats.add(0, 0, 1.10, 1, FULL);
        CellStatistics.Summary s = stats.summary(0, 0);
        assertEquals(1.00, s.median, 1e-12);
        // MAD 0 is floored at 0.01: 1.10 is 0.10 away, more than 3 x 0.01.
        assertEquals(0, s.mad, 1e-12);
        assertEquals(1.00, s.factor, 1e-12);
        assertEquals(1, s.weight, 1e-12);
    }

    @Test
    void bimodalDataFollowsTheHeavierMode() {
        CellStatistics stats = new CellStatistics(1, 1);
        for (int i = 0; i < 60; i++) {
            stats.add(0, 0, 1.00, 1, FULL);
        }
        for (int i = 0; i < 40; i++) {
            stats.add(0, 0, 1.10, 1, FULL);
        }
        CellStatistics.Summary s = stats.summary(0, 0);
        assertEquals(1.00, s.factor, 1e-12);
        assertEquals(60, s.weight, 1e-12);
        assertEquals(40, s.outlierWeight, 1e-12);
    }

    @Test
    void noiseWithinThreeMadsIsAveraged() {
        CellStatistics stats = new CellStatistics(1, 1);
        Random random = new Random(3);
        double sum = 0;
        for (int i = 0; i < 1000; i++) {
            double f = 1.05 + 0.01 * (random.nextDouble() - 0.5);
            sum += f;
            stats.add(0, 0, f, 1, FULL);
        }
        CellStatistics.Summary s = stats.summary(0, 0);
        // Uniform noise never reaches 3 MAD: everything is kept and the mean is exact despite the histogram.
        assertEquals(1000, s.weight, 1e-9);
        assertEquals(sum / 1000, s.factor, 1e-12);
    }

    @Test
    void weightIsTimeAtAnyFrameRate() {
        for (double hz : new double[]{25, 50, 100, 209, 500}) {
            CellStatistics stats = new CellStatistics(1, 1);
            int frames = (int) Math.round(hz);
            for (int i = 0; i < frames; i++) {
                stats.add(0, 0, 1.0, 1, 1 / hz);
            }
            // One second of data is 25 samples of 25 Hz.
            assertEquals(25, stats.summary(0, 0).weight, 1e-9, hz + " Hz");
            assertEquals(1, stats.summary(0, 0).seconds, 1e-9, hz + " Hz");
        }
        // Slower than 25 Hz, each frame still counts one sample: it is one independent reading.
        CellStatistics slow = new CellStatistics(1, 1);
        for (int i = 0; i < 10; i++) {
            slow.add(0, 0, 1.0, 1, 0.1);
        }
        assertEquals(10, slow.summary(0, 0).weight, 1e-9);
    }

    @Test
    void cornerWeightsScaleTheSampleAndTinyCornersAreIgnored() {
        CellStatistics stats = new CellStatistics(1, 2);
        stats.add(0, 0, 1.0, 0.75, FULL);
        stats.add(0, 1, 1.0, 0.2, FULL);
        stats.add(0, 1, 1.5 - 0.4, 1e-7, FULL);
        assertEquals(0.75, stats.summary(0, 0).weight, 1e-12);
        assertEquals(1, stats.summary(0, 0).hits);
        assertEquals(0.2, stats.summary(0, 1).weight, 1e-12);
        assertEquals(0, stats.summary(0, 1).hits);
        assertEquals(1.0, stats.summary(0, 1).factor, 1e-12);
    }

    @Test
    void outOfRangeFactorsAreNotLearned() {
        CellStatistics stats = new CellStatistics(1, 1);
        assertFalse(CellStatistics.inRange(0.69));
        assertFalse(CellStatistics.inRange(1.46));
        assertTrue(CellStatistics.inRange(0.70));
        assertTrue(CellStatistics.inRange(1.45));
        stats.add(0, 0, 1.46, 1, FULL);
        assertSame(CellStatistics.Summary.EMPTY, stats.summary(0, 0));
        stats.add(0, 0, 1.45, 1, FULL);
        assertEquals(1.45, stats.summary(0, 0).factor, 1e-12);
    }

    @Test
    void unusedPointsCountInTheTotalAndTheReversionShare() {
        CellStatistics stats = new CellStatistics(1, 1);
        stats.add(0, 0, 1.0, 1, FULL);
        stats.addUnused(0, 0, 1, FULL, true);
        stats.addUnused(0, 0, 0.5, FULL, true);
        stats.addUnused(0, 0, 1, FULL, false);
        CellStatistics.Summary s = stats.summary(0, 0);
        assertEquals(1, s.weight, 1e-12);
        assertEquals(3.5, s.weightAll, 1e-12);
        assertEquals(1.5 / 3.5, s.reversionShare(), 1e-12);
    }

    @Test
    void oneCellOrEverythingCanBeCleared() {
        CellStatistics stats = new CellStatistics(2, 2);
        stats.add(0, 0, 1.0, 1, FULL);
        stats.add(1, 1, 1.1, 1, FULL);
        stats.clear(0, 0);
        assertEquals(0, stats.summary(0, 0).weightAll, 1e-12);
        assertEquals(1.1, stats.summary(1, 1).factor, 1e-12);
        stats.clear();
        assertEquals(0, stats.summary(1, 1).weightAll, 1e-12);
        assertEquals(0, stats.storedBins());
    }

    @Test
    void memoryStaysBoundedForAnyRideLength() {
        CellStatistics stats = new CellStatistics(16, 24);
        Random random = new Random(7);
        for (int i = 0; i < 2_000_000; i++) {
            double f = 0.70 + 0.75 * random.nextDouble();
            stats.add(random.nextInt(16), random.nextInt(24), f, random.nextDouble(), FULL);
        }
        assertTrue(stats.storedBins() <= 16L * 24 * CellStatistics.BINS, "bins " + stats.storedBins());
        // A narrow spread keeps only the bins it touches.
        CellStatistics narrow = new CellStatistics(1, 1);
        for (int i = 0; i < 100_000; i++) {
            narrow.add(0, 0, 1.0 + 0.01 * random.nextGaussian(), 1, FULL);
        }
        assertTrue(narrow.storedBins() < CellStatistics.BINS / 4, "bins " + narrow.storedBins());
    }

    @Test
    void histogramMedianIsWithinOneBinOfTheExactOne() {
        Random random = new Random(11);
        for (int run = 0; run < 50; run++) {
            CellStatistics stats = new CellStatistics(1, 1);
            int n = 5 + random.nextInt(200);
            double[] values = new double[n];
            for (int i = 0; i < n; i++) {
                values[i] = 0.9 + 0.2 * random.nextDouble();
                stats.add(0, 0, values[i], 1, FULL);
            }
            java.util.Arrays.sort(values);
            double exact = values[(n + 1) / 2 - 1];
            assertEquals(exact, stats.summary(0, 0).median, CellStatistics.BIN_WIDTH);
        }
    }

    /**
     * [tag:ve_range_edge] One rule says whether a factor is at an edge: a reading and a cell whose data all read the
     * same say the same, at the edges, inside the edge bins and past the range.
     */
    @Test
    void aReadingAndItsCellAgreeWhetherTheyAreAtAnEdge() {
        double inside = CellStatistics.BIN_WIDTH / 2;
        for (double factor : new double[]{0.60, CellStatistics.FACTOR_MIN, CellStatistics.FACTOR_MIN + inside,
                CellStatistics.FACTOR_MIN + 2 * CellStatistics.BIN_WIDTH, 1.0,
                CellStatistics.FACTOR_MAX - 2 * CellStatistics.BIN_WIDTH, CellStatistics.FACTOR_MAX - inside,
                CellStatistics.FACTOR_MAX, 1.60}) {
            CellStatistics stats = new CellStatistics(1, 1);
            stats.add(0, 0, CellStatistics.limited(factor), 1, 10 * FULL);
            assertEquals(stats.summary(0, 0).edge(), CellStatistics.edge(factor), "factor " + factor);
        }
        assertEquals(0, CellStatistics.edge(Double.NaN));
        assertEquals(0, new CellStatistics(1, 1).summary(0, 0).edge(), "no data");
    }

    @Test
    void highLoadWeightIsCappedAndAppliesOnlyToNewReadings() {
        CellStatistics stats = new CellStatistics(2, 1);
        stats.add(1, 0, 1, 1, 0.25);
        stats.timeWeightedRows(new boolean[]{false, true});
        stats.add(1, 0, 1, 1, 0.25);
        assertEquals(4, stats.summary(1, 0).weight, 1e-12);
        assertEquals(1, stats.weight(0, 1, 0.25), 1e-12);
        assertEquals(1.25, stats.weight(1, 0.5, 0.10), 1e-12);
    }

    @Test
    void changingOneCornerRescalesSharedReadingsButDiscountsOnlyThatCorner() {
        CellStatistics stats = new CellStatistics(2, 2);
        double[] corners = {0.5, 0.5, 0, 0};
        stats.add(0, 0, 0, 1.10, 0.5, FULL, corners);
        stats.add(0, 1, 1, 1.10, 0.5, FULL, corners);
        Double[][] before = {{50.0, 50.0}, {50.0, 50.0}};
        Double[][] after = {{60.0, 50.0}, {50.0, 50.0}};
        stats.veChanged(java.util.Collections.singletonList(new int[]{0, 0}), before, after);
        assertEquals(1.0, stats.summary(0, 0).factor, 1e-12);
        assertEquals(1.0, stats.summary(0, 1).factor, 1e-12);
        assertEquals(0.25, stats.summary(0, 0).weight, 1e-12);
        assertEquals(0.5, stats.summary(0, 1).weight, 1e-12);
    }
}
