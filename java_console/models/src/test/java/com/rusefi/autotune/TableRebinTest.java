package com.rusefi.autotune;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Checks that changing breakpoints preserves interpolated table values and clamps beyond the old axes. */
class TableRebinTest {
    private static final Double[] RPM = {1000.0, 4000.0, 4700.0, 7000.0};
    private static final Double[] LOAD = {20.0, 100.0};
    private static final Double[][] VE = {
        {40.0, 60.0, 70.0, 80.0},
        {80.0, 90.0, 95.0, 100.0},
    };

    @Test
    void sameAxesKeepTheTable() {
        assertArrayEquals(VE, TableRebin.resample(RPM, LOAD, VE, RPM, LOAD));
    }

    @Test
    void newBreakpointTakesTheValueTheEcuAlreadyUsed() {
        Double[] rpm = {1000.0, 4700.0, 5850.0, 7000.0};
        Double[][] result = TableRebin.resample(RPM, LOAD, VE, rpm, LOAD);
        assertArrayEquals(new Double[]{40.0, 70.0, 75.0, 80.0}, result[0]);
        assertArrayEquals(new Double[]{80.0, 95.0, 97.5, 100.0}, result[1]);
    }

    @Test
    void bothAxesInterpolateBilinearly() {
        Double[][] result = TableRebin.resample(RPM, LOAD, VE, new Double[]{2500.0, 7000.0}, new Double[]{60.0, 100.0});
        // halfway between 1000 and 4000: 50 at 20 kPa, 85 at 100 kPa; halfway in load: 67.5
        assertEquals(67.5, result[0][0], 1e-9);
        assertEquals(90.0, result[0][1], 1e-9);
        assertEquals(85.0, result[1][0], 1e-9);
        assertEquals(100.0, result[1][1], 1e-9);
    }

    @Test
    void breakpointsOutsideTheOldAxisTakeTheEdgeValue() {
        Double[][] result = TableRebin.resample(RPM, LOAD, VE, new Double[]{500.0, 9000.0}, new Double[]{10.0, 250.0});
        assertArrayEquals(new Double[]{40.0, 80.0}, result[0]);
        assertArrayEquals(new Double[]{80.0, 100.0}, result[1]);
    }

    @Test
    void everyNewCellMatchesTheOldTableLookup() {
        Double[] rpm = TableRebin.evenlySpaced(800, 7200, 9);
        Double[] load = TableRebin.evenlySpaced(10, 110, 5);
        Double[][] result = TableRebin.resample(RPM, LOAD, VE, rpm, load);
        for (int y = 0; y < load.length; y++) {
            for (int x = 0; x < rpm.length; x++) {
                assertEquals(TableRebin.lookup(RPM, LOAD, VE, rpm[x], load[y]), result[y][x], 1e-9);
            }
        }
    }

    @Test
    void curvesResampleTheSameWay() {
        Double[] bins = {-40.0, 0.0, 80.0};
        Double[] values = {150.0, 130.0, 100.0};
        assertArrayEquals(new Double[]{150.0, 140.0, 115.0, 100.0},
            TableRebin.resample(bins, values, new Double[]{-50.0, -20.0, 40.0, 120.0}));
    }

    @Test
    void matchesFirmwareSearchOnAnAxisThatIsNotIncreasing() {
        // getBin stops at the first bin above the value: 2500 falls between 1000 and 3000
        Double[] bins = {1000.0, 3000.0, 2000.0, 4000.0};
        Double[] values = {10.0, 30.0, 20.0, 40.0};
        assertEquals(25.0, TableRebin.lookup(bins, values, 2500), 1e-9);
    }

    @Test
    void singleRowTableKeepsItsRow() {
        Double[][] result = TableRebin.resample(new Double[]{0.0, 10.0}, new Double[]{5.0}, new Double[][]{{1.0, 3.0}},
            new Double[]{0.0, 5.0}, new Double[]{5.0});
        assertArrayEquals(new Double[]{1.0, 2.0}, result[0]);
    }

    @Test
    void axisErrorsExplainWhatCannotBeStored() {
        assertNull(TableRebin.axisError(RPM, 0, 18000));
        assertEquals("Breakpoint 3 (4000) must be greater than breakpoint 2 (4000)",
            TableRebin.axisError(new Double[]{1000.0, 4000.0, 4000.0}, 0, 18000));
        assertEquals("Breakpoint 2 (20000) is outside 0 to 18000",
            TableRebin.axisError(new Double[]{1000.0, 20000.0}, 0, 18000));
        assertEquals("Breakpoint 1 is not a number",
            TableRebin.axisError(new Double[]{Double.NaN, 1.0}, 0, 18000));
        assertEquals("Breakpoint 2 is not a number",
            TableRebin.axisError(new Double[]{1.0, null}, 0, 18000));
        assertEquals("Breakpoint 1 (-0.5) is outside 0 to 18000",
            TableRebin.axisError(new Double[]{-0.5, 1.0}, 0, 18000));
    }

    @Test
    void evenlySpacedIncludesBothEnds() {
        assertArrayEquals(new Double[]{4700.0, 5275.0, 5850.0, 6425.0, 7000.0},
            TableRebin.evenlySpaced(4700, 7000, 5));
    }
}
