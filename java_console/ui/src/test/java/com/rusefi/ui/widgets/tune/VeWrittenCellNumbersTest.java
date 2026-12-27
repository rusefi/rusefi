package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_done_measured] What a cell shows after a write: the AFR error view and the cell's numbers say what was
 * measured since the change, the steady-data seconds are the readings since the change, and the cockpit's counts say
 * what a just-changed cell is doing.
 */
class VeWrittenCellNumbersTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    private static final int COL = 1;
    private static final VeLimits LIMITS = VeLimits.DEFAULTS.withDoneWithin(VeOldLimits.BAND);
    private static final double FRAME = VeAutotune.NOMINAL_FRAME_SECONDS;

    /** One cell fed at its own operating point, as the ECU runs its VE. */
    private static final class Cell {
        final ConfigurationImage working = VeAutotuneTestModel.image(METRIC);
        final VeAutotune tune;
        final VeTableCells cells;
        final int row;
        double time;

        Cell(int row) throws IniParsingException {
            IniFileModel ini = VeAutotuneTestModel.ini();
            tune = new VeAutotune(ini, working, ini.getVeAnalyzeMaps().get(REAR));
            tune.setLimits(LIMITS);
            cells = VeTestCells.of(LIMITS, tune);
            this.row = row;
        }

        double ve() {
            return tune.ve.values[row][COL];
        }

        void feed(double needed, int frames) {
            for (int i = 0; i < frames; i++) {
                double lambda = needed / ve();
                Map<String, Double> point = frame(METRIC, 2000, VeAutotuneTestModel.LOAD_BINS_KPA[row], lambda,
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

        VeTableCells.Table taken() {
            cells.invalidate();
            cells.refresh((table, r, c) -> { });
            return cells.tables[REAR];
        }

        String error() {
            return taken().text(VeTableCells.View.ERROR, row, COL);
        }

        String data() {
            return taken().text(VeTableCells.View.DATA, row, COL);
        }

        String numbers() {
            return cells.numbers(REAR, row, COL);
        }
    }

    /**
     * A cell 10 % lean is written to its full need; then the engine needs 3 % more (the kept data still say it is
     * right). Until the readings since the write reach the minimum weight the AFR error view is blank and the numbers
     * say the cell was just changed; from there on the view shows what those readings measure, +3 %. In a light row
     * and a high-load row alike; a 0.1 s reading counts 1 sample in the light row and 2.5 in the high-load row
     * ([tag:ve_high_load_real_time]), so the minimum weight takes 5 and 2 readings. A cell never written shows its
     * error from all of its data, as before.
     */
    @Test
    void aWrittenCellIsBlankInTheAfrErrorViewUntilItsReadingsSinceTheChangeReachTheMinimumWeight()
            throws IniParsingException {
        for (int row : new int[]{1, 3}) {
            Cell cell = new Cell(row);
            cell.feed(55, 100);
            assertEquals("+10.0", cell.error(), "row " + row + ": never written, all of its data");
            assertTrue(cell.numbers().contains("; measured +10.0 %"), cell.numbers());
            cell.write(55);
            assertEquals("", cell.error(), "row " + row + ": no reading since the change");
            assertTrue(cell.numbers().contains("; " + VeTableCells.MEASURED_AGAIN), cell.numbers());
            assertFalse(cell.numbers().contains("; measured"), cell.numbers());
            double needed = 55 * 1.03;
            int readings = (int) Math.ceil(VeAutotune.MIN_WEIGHT / cell.tune.stats.weight(row, 1, FRAME) - 1e-9);
            assertEquals(row == 3 ? 2 : 5, readings, "row " + row);
            cell.feed(needed, readings - 1);
            assertEquals("", cell.error(), "row " + row + ": too little since the change");
            assertTrue(cell.numbers().contains("; " + VeTableCells.MEASURED_AGAIN), cell.numbers());
            cell.feed(needed, 1);
            assertEquals("+3.0", cell.error(), "row " + row + ": measured since the change");
            assertTrue(cell.numbers().contains("; measured +3.0 %"), cell.numbers());
            assertFalse(cell.numbers().contains(VeTableCells.MEASURED_AGAIN), cell.numbers());
        }
    }

    /**
     * A hand edit clears the data of its cell and of the cells next to it: "0.0" in both. A cell next to it that held
     * no data lost none and stays blank. Tables read anew start blank again.
     */
    @Test
    void aCellWhoseDataAHandEditBesideItClearedShowsZeroUntilTheTuneIsReadAnew() throws IniParsingException {
        Cell cell = new Cell(1);
        cell.feed(55, 100);
        assertEquals("10.0", cell.data());
        assertEquals("", cell.taken().text(VeTableCells.View.DATA, 3, COL));
        ConfigurationImage edited = cell.working.clone();
        cell.tune.writeVe(edited, 2, COL, cell.tune.ve.values[2][COL] + 2);
        cell.tune.handEdited(edited);
        cell.tune.editReached(cell.time);
        assertEquals("0.0", cell.data(), "its data was cleared by the edit beside it");
        assertEquals("0.0", cell.taken().text(VeTableCells.View.DATA, 2, COL), "the edited cell");
        assertEquals("", cell.taken().text(VeTableCells.View.DATA, 3, COL), "never held data");
        cell.feed(55, 5);
        assertEquals("0.5", cell.data());
        assertEquals("", new Cell(1).data(), "read anew: every cell is blank");
    }

    /**
     * The steady-data seconds are the readings since the cell's last change: 10 s of frames show 10.0 s, a write
     * starts them again from 0 (never half of before), and each reading since adds its 0.1 s, also in a high-load row
     * where the readings since the write decide its addition ([tag:ve_kept_data_never_holds_fuel]).
     */
    @Test
    void theSteadyDataSecondsAreTheReadingsSinceTheLastChange() throws IniParsingException {
        for (int row : new int[]{1, 3}) {
            Cell cell = new Cell(row);
            assertEquals("", cell.data(), "row " + row + ": never run here");
            cell.feed(55, 100);
            assertEquals("10.0", cell.data(), "row " + row);
            assertTrue(cell.numbers().contains("; 10.0 s of steady data"), cell.numbers());
            assertFalse(cell.numbers().contains(VeTableCells.SINCE_CHANGE), "never changed: " + cell.numbers());
            cell.write(52.5);
            assertEquals("0.0", cell.data(), "row " + row + ": none since the change, never as if it never ran");
            assertTrue(cell.numbers().contains("; no steady data" + VeTableCells.SINCE_CHANGE), cell.numbers());
            for (int frame = 1; frame <= 12; frame++) {
                cell.feed(55, 1);
                String seconds = String.format(java.util.Locale.ROOT, "%.1f", frame * FRAME);
                assertEquals(seconds, cell.data(), "row " + row + ", fresh frame " + frame);
                assertTrue(cell.numbers().contains("; " + seconds + " s of steady data" + VeTableCells.SINCE_CHANGE),
                    cell.numbers());
            }
        }
    }

    /**
     * The steady-data seconds are real time: 10 s held between breakpoints show 10.0 s in each of the four cells the
     * point feeds, not their share of it by closeness; the table's total stays the real time.
     */
    @Test
    void tenSecondsHeldBetweenBreakpointsShowTenSecondsInEachCell() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune tune = new VeAutotune(ini, VeAutotuneTestModel.image(METRIC), ini.getVeAnalyzeMaps().get(REAR));
        tune.setLimits(LIMITS);
        Map<String, Double> point = frame(METRIC, 2500, 60, 1.02, 1.02);
        for (int i = 0; i < 100; i++) {
            assertTrue(tune.sample(point, true, FRAME));
        }
        VeTableCells cells = VeTestCells.of(LIMITS, tune);
        cells.invalidate();
        cells.refresh((table, r, c) -> { });
        for (int row = 1; row <= 2; row++) {
            for (int col = 1; col <= 2; col++) {
                assertEquals(10.0, tune.secondsSinceChange(row, col), 1e-9, row + "/" + col);
                assertEquals("10.0", cells.tables[REAR].text(VeTableCells.View.DATA, row, col), row + "/" + col);
                assertTrue(cells.numbers(REAR, row, col).contains("; 10.0 s of steady data"),
                    cells.numbers(REAR, row, col));
            }
        }
        assertEquals(10.0, tune.seconds(1, 1) + tune.seconds(1, 2) + tune.seconds(2, 1) + tune.seconds(2, 2), 1e-9,
            "the table's total stays the real time");
    }

    /** The box's data share counts all of the cell's data; the Data view and the numbers the data since its change. */
    @Test
    void eachDataTextSaysWhoseDataItCounts() {
        assertTrue(VeCellTarget.TIP.contains(VeCellTarget.ALL_DATA), VeCellTarget.TIP);
        assertEquals("Steady data since each cell's last change, seconds",
            VeTableView.captionText(VeTableCells.View.DATA, true, false));
        assertTrue(VeTableView.DATA_TIP.contains(VeTableCells.SINCE_CHANGE), VeTableView.DATA_TIP);
    }

    /** The cockpit's counts tip and the AFR error view's tip say what a just-changed cell is doing. */
    @Test
    void theTipsSayAJustChangedCellIsMeasuredAgain() {
        assertTrue(VeCockpit.COUNTS_TIP.contains("collecting (not enough steady data yet, or just changed and being "
            + "measured again)"), VeCockpit.COUNTS_TIP);
        assertTrue(VeTableView.ERROR_TIP.contains("blank until the cell has enough data, and after a change until it "
            + "has enough data since the change"), VeTableView.ERROR_TIP);
    }
}
