package com.rusefi.ui.widgets.tune;

import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/** The floor of a leaner live write under the ECU's trim ([tag:ve_trim_floor]), case by case. */
class VeTrimFloorTest {
    private static final double GRID = 0.1;

    /** wanted, old, F, T, C, x, expected outcome, expected value. */
    private static final Object[][] CASES = {
        // A positive or zero trim with C at least 1 never restricts.
        {45.0, 50.0, 0.90, 0.10, 1.00, 0.05, VeTrimFloor.Outcome.FREE, 45.0},
        {45.0, 50.0, 0.90, 0.00, 1.00, 0.05, VeTrimFloor.Outcome.FREE, 45.0},
        {45.0, 50.0, 0.90, 0.00, 1.00, 0.00, VeTrimFloor.Outcome.FREE, 45.0},
        {45.0, 50.0, 0.90, 0.00, 1.04, 0.00, VeTrimFloor.Outcome.FREE, 45.0},
        // C below 1 with no trim: 0.9 x 50 / 0.95 = 47.37 -> 47.4, between wanted and old.
        {45.0, 50.0, 0.90, 0.00, 0.95, 0.00, VeTrimFloor.Outcome.CUT, 47.4},
        // A right negative trim: 0.9 x 50 x 0.95 / 0.9 = 47.5 with the step, 50 (no write) strict.
        {45.0, 50.0, 0.90, -0.10, 1.00, 0.05, VeTrimFloor.Outcome.CUT, 47.5},
        {47.5, 50.0, 0.90, -0.10, 1.00, 0.05, VeTrimFloor.Outcome.FREE, 47.5},
        {45.0, 50.0, 0.90, -0.10, 1.00, 0.00, VeTrimFloor.Outcome.BLOCKED, 50.0},
        // Once one step ahead, the same trim holds the cell: 0.9 / 0.95 x 47.5 x 0.95 / 0.9 = 47.5, the old VE.
        {45.1, 47.5, 0.90 / 0.95, -0.10, 1.00, 0.05, VeTrimFloor.Outcome.BLOCKED, 47.5},
        // The high-load step of 2 %: 0.9 x 50 x 0.98 / 0.9 = 49.0.
        {49.0, 50.0, 0.90, -0.10, 1.00, 0.02, VeTrimFloor.Outcome.FREE, 49.0},
        {48.0, 50.0, 0.90, -0.10, 1.00, 0.02, VeTrimFloor.Outcome.CUT, 49.0},
        // A small negative trim under hot-air enrichment does not restrict: 0.9 x 50 x 0.95 / (0.98 x 1.04) = 41.95.
        {45.0, 50.0, 0.90, -0.02, 1.04, 0.05, VeTrimFloor.Outcome.FREE, 45.0},
        // C above 1 makes room, C below 1 takes it away: 0.9 x 50 x 0.95 / (0.9 x 0.98) = 48.47 -> 48.5.
        {45.0, 50.0, 0.90, -0.10, 0.98, 0.05, VeTrimFloor.Outcome.CUT, 48.5},
        {45.0, 50.0, 0.90, -0.10, 1.10, 0.05, VeTrimFloor.Outcome.FREE, 45.0},
        // Rounded up to the grid: 0.91 x 50 x 0.95 / 0.9 = 48.03 -> 48.1, never down to 48.0.
        {45.5, 50.0, 0.91, -0.10, 1.00, 0.05, VeTrimFloor.Outcome.CUT, 48.1},
        // At or above the old VE: nothing is written.
        {45.0, 50.0, 0.90, -0.20, 1.00, 0.05, VeTrimFloor.Outcome.BLOCKED, 50.0},
        // A leaner value rounded half a grid step below F x old with T 0, C 1 and x 0: 0.9003 x 60 = 54.018 -> 54.1.
        {54.0, 60.0, 0.9003, 0.00, 1.00, 0.00, VeTrimFloor.Outcome.CUT, 54.1},
        // Not leaner: not the floor's business.
        {52.0, 50.0, 1.04, -0.20, 1.00, 0.05, VeTrimFloor.Outcome.FREE, 52.0},
    };

    @Test
    void cases() {
        for (Object[] c : CASES) {
            VeTrimFloor.Result result = VeTrimFloor.limit((double) c[0], (double) c[1], (double) c[2], (double) c[3],
                (double) c[4], (double) c[5], GRID);
            String where = String.format(Locale.ROOT, "wanted %s old %s F %s T %s C %s x %s", c[0], c[1], c[2], c[3],
                c[4], c[5]);
            assertEquals(c[6], result.outcome, where);
            assertEquals((double) c[7], result.value, 1e-9, where);
            if (result.value < (double) c[1]) {
                // A leaner value it lets out keeps the base fuel within one step of what was measured.
                double base = result.value * (1 + (double) c[3]) * (double) c[4];
                assertTrue(base >= (double) c[2] * (double) c[1] * (1 - (double) c[5]) - 1e-9, where);
            }
        }
    }

    @Test
    void unusableInputsTakeNoFuelOutAndNeverThrow() {
        double[][] bad = {
            {Double.NaN, -0.1, 1, 0.05}, {0.9, Double.NaN, 1, 0.05}, {0.9, -0.1, Double.NaN, 0.05},
            {0.9, -0.1, 1, Double.NaN}, {0.9, -1.0, 1, 0.05}, {0.9, -1.5, 1, 0.05}, {0.9, -0.1, 0, 0.05},
            {0.9, -0.1, -1, 0.05}, {0, -0.1, 1, 0.05}, {-0.9, -0.1, 1, 0.05}, {0.9, -0.1, 1, -0.01},
            {0.9, -0.1, 1, 1}, {Double.POSITIVE_INFINITY, 0, 1, 0.05}, {0.9, 0, Double.POSITIVE_INFINITY, 0.05},
        };
        for (double[] b : bad) {
            VeTrimFloor.Result result = VeTrimFloor.limit(45, 50, b[0], b[1], b[2], b[3], GRID);
            String where = java.util.Arrays.toString(b);
            assertEquals(VeTrimFloor.Outcome.BLOCKED, result.outcome, where);
            assertEquals(50, result.value, 1e-9, where);
            assertTrue(Double.isNaN(VeTrimFloor.floor(b[0], 50, b[1], b[2], b[3], GRID)), where);
        }
        assertEquals(VeTrimFloor.Outcome.BLOCKED, VeTrimFloor.limit(Double.NEGATIVE_INFINITY, 50, 0.9, -0.1, 1, 0.05,
            GRID).outcome);
        assertEquals(VeTrimFloor.Outcome.BLOCKED, VeTrimFloor.limit(45, 50, 0.9, -0.1, 1, 0.05, Double.NaN).outcome);
        // An unusable wanted or old VE is no write either, whatever the trim.
        VeTrimFloor.Result nanWanted = VeTrimFloor.limit(Double.NaN, 50, 0.9, -0.1, 1, 0.05, GRID);
        assertEquals(VeTrimFloor.Outcome.BLOCKED, nanWanted.outcome);
        assertEquals(50, nanWanted.value, 1e-9);
        VeTrimFloor.Result nanOld = VeTrimFloor.limit(45, Double.NaN, 0.9, -0.1, 1, 0.05, GRID);
        assertEquals(VeTrimFloor.Outcome.BLOCKED, nanOld.outcome);
        assertTrue(Double.isNaN(nanOld.value), "the old VE, not 45");
        assertEquals(VeTrimFloor.Outcome.BLOCKED, VeTrimFloor.limit(45, Double.POSITIVE_INFINITY, 0.9, 0, 1, 0.05,
            GRID).outcome);
    }

    @Test
    void aFloatTableIsNotRounded() {
        assertEquals(47.5, VeTrimFloor.floor(0.9, 50, -0.1, 1, 0.05, 0), 1e-9);
        assertEquals(VeTrimFloor.Outcome.CUT, VeTrimFloor.limit(45, 50, 0.91, -0.1, 1, 0.05, 0).outcome);
        assertEquals(0.91 * 50 * 0.95 / 0.9, VeTrimFloor.limit(45, 50, 0.91, -0.1, 1, 0.05, 0).value, 1e-9);
    }
}
