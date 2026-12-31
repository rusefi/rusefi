package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.rusefi.autotune.AutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/** Checks when a written cell can show fresh error statistics and how hand edits invalidate nearby evidence. */
class WrittenCellNumbersTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    private static final int COL = 1;
    private static final Limits LIMITS = Limits.DEFAULTS.withDoneWithin(0.5);
    private static final double FRAME = Autotune.NOMINAL_FRAME_SECONDS;

    /** One cell fed at its own operating point, as the ECU runs its VE. */
    private static final class Cell {
        final ConfigurationImage working = AutotuneTestModel.image(METRIC);
        final Autotune tune;
        final int row;
        double time;

        Cell(int row) throws IniParsingException {
            IniFileModel ini = AutotuneTestModel.ini();
            tune = new Autotune(ini, working, ini.getVeAnalyzeMaps().get(REAR));
            tune.setLimits(LIMITS);
            this.row = row;
        }

        double ve() {
            return tune.ve.values[row][COL];
        }

        void feed(double needed, int frames) {
            for (int i = 0; i < frames; i++) {
                double lambda = needed / ve();
                Map<String, Double> point = frame(METRIC, 2000, AutotuneTestModel.LOAD_BINS_KPA[row], lambda,
                    lambda);
                point.put("currentVe", ve());
                assertTrue(tune.learn(point, lambda, lambda, null, null, false, true, FRAME, time),
                    () -> "rejected: " + tune.reason);
                time += FRAME;
            }
        }

        void write(double value) {
            tune.writeVe(working, row, COL, value);
            assertEquals(1, tune.reloadVe(working, time).size());
        }

        AutotuneSession.Cell snapshot(int r, int col) {
            return new AutotuneSession.Cell(tune, r, col, null, tune.proposal(r, col), 0, Double.NaN);
        }
    }

    @Test
    void errorWaitsForFreshWeightAtEachLoad() throws IniParsingException {
        for (int row : new int[]{1, 3}) {
            Cell cell = new Cell(row);
            cell.feed(55, 100);
            assertEquals(10, cell.snapshot(row, COL).errorPercent, 1e-6);
            cell.write(55);
            assertTrue(cell.snapshot(row, COL).dataCleared);
            int readings = (int) Math.ceil(Autotune.MIN_WEIGHT / cell.tune.stats.weight(row, 1, FRAME) - 1e-9);
            assertEquals(row == 3 ? 2 : 5, readings);
            for (int i = 0; i <= 12; i++) {
                AutotuneSession.Cell current = cell.snapshot(row, COL);
                assertEquals(i * FRAME, current.steadySeconds, 1e-6);
                assertEquals(i < readings, current.measuringAgain);
                if (i < readings) {
                    assertTrue(Double.isNaN(current.errorPercent));
                } else {
                    assertEquals(3, current.errorPercent, 1e-6);
                }
                cell.feed(55 * 1.03, 1);
            }
        }
    }

    @Test
    void handEditClearsNeighborsWithData() throws IniParsingException {
        Cell cell = new Cell(1);
        cell.feed(55, 100);
        ConfigurationImage edited = cell.working.clone();
        cell.tune.writeVe(edited, 2, COL, cell.tune.ve.values[2][COL] + 2);
        cell.tune.handEdited(edited);
        cell.tune.editReached(cell.time);
        assertTrue(cell.snapshot(1, COL).dataCleared);
        assertTrue(cell.snapshot(2, COL).dataCleared);
        assertFalse(cell.snapshot(3, COL).dataCleared);
        assertEquals(0, cell.snapshot(1, COL).steadySeconds);
        cell.feed(55, 5);
        assertEquals(0.5, cell.snapshot(1, COL).steadySeconds, 1e-6);
    }

    @Test
    void eachInterpolatedCellGetsFullSteadyDuration() throws IniParsingException {
        Cell cell = new Cell(1);
        Map<String, Double> point = frame(true, 2500, 60, 1.02, 1.02);
        for (int i = 0; i < 100; i++) {
            assertTrue(cell.tune.sample(point, true, FRAME));
        }
        for (int row = 1; row <= 2; row++) {
            for (int col = 1; col <= 2; col++) {
                assertEquals(10, cell.snapshot(row, col).steadySeconds, 1e-6);
            }
        }
    }
}
