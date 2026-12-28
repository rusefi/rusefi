package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.Map;

import static com.rusefi.autotune.AutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_restore_drops_data] Restore starting VE is the operator's undo: the cells it changes keep none of the data
 * that led to the undone correction, so the next Start does not write it back; the cells next to them keep their data
 * rescaled to the restored fuel, as at any write.
 */
class RestoreDropsDataTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    /** The default limits with the band the learning tests were written with. */
    private static final Limits DEFAULTS = Limits.DEFAULTS.withDoneWithin(0.5);

    @Test
    void restoreClearsTheFirstWriteEvenWhenDroppedOrUnconfirmed() throws IniParsingException {
        for (boolean inFlight : new boolean[]{false, true}) {
            for (boolean lost : new boolean[]{false, true}) {
                LiveDyno dyno = new LiveDyno(11, (c, rpm, load) -> 1, .3);
                LiveDyno.Scenario hold = LiveDyno.hold(1, 1);
                dyno.stuck[0] = 1.10;
                dyno.run(hold, 2);
                dyno.startLive();
                while (!dyno.writer.inFlight() && dyno.time < 20) {
                    dyno.run(hold, .05);
                }
                assertTrue(dyno.writer.inFlight());
                if (!inFlight) {
                    dyno.run(hold, .5);
                    assertFalse(dyno.writer.inFlight());
                }
                Autotune rear = dyno.tunes.get(REAR);
                assertTrue(rear.stats.summary(1, 1).weight > 0);
                if (inFlight && lost) {
                    // RAM has received the first write but the writer has not yet observed it.
                    dyno.ecu.update(dyno.time + dyno.ecu.uploadDelay);
                }
                dyno.ecu.lose = lost;
                dyno.stuck[0] = 1;
                assertTrue(dyno.writer.restore(dyno.time));
                while (dyno.writer.inFlight() && dyno.time < 40) {
                    dyno.run(hold, .05);
                }
                assertEquals(lost ? LiveWriter.State.STOPPED : LiveWriter.State.RESTORED, dyno.writer.state());
                assertTrue(dyno.session.holdsStart(dyno.ecu.working));
                assertEquals(0, rear.stats.summary(1, 1).weight, 1e-9);
                if (!lost) {
                    int edits = dyno.ecu.edits;
                    dyno.startLive();
                    dyno.run(hold, 5);
                    assertEquals(edits, dyno.ecu.edits);
                }
            }
        }
    }

    /** A table with one cell in view, a session over it, and the ECU's VE as the session wrote it. */
    private static final class Table {
        final ConfigurationImage working = AutotuneTestModel.image(METRIC);
        final Autotune tune;
        final LiveSession session;
        final int row;
        final int col = 1;
        double time;

        Table(int row) throws IniParsingException {
            IniFileModel ini = AutotuneTestModel.ini();
            tune = new Autotune(ini, working, ini.getVeAnalyzeMaps().get(REAR));
            tune.setLimits(DEFAULTS);
            session = new LiveSession(Collections.singletonList(tune), new boolean[]{true}, working.clone(),
                DEFAULTS);
            this.row = row;
        }

        double ve() {
            return tune.ve.values[row][col];
        }

        /** Readings that say the engine needs this VE, whatever the cell holds: a wideband stuck off by that much. */
        void feed(double needed, int frames) {
            for (int i = 0; i < frames; i++) {
                double lambda = needed / ve();
                Map<String, Double> point = frame(METRIC, 2000, AutotuneTestModel.LOAD_BINS_KPA[row], lambda,
                    lambda);
                point.put("currentVe", ve());
                tune.learn(point, lambda, lambda, null, null, false, true, Autotune.NOMINAL_FRAME_SECONDS, time);
                time += Autotune.NOMINAL_FRAME_SECONDS;
            }
        }

        /**
         * Steady readings of this lambda at a point that need not sit on a breakpoint; {@code flagged}: flagged for
         * exhaust reversion. The point carries no ECU VE, so nothing compares it with the tables.
         */
        void feedAt(double rpm, double kpa, double lambda, boolean flagged, int frames) {
            for (int i = 0; i < frames; i++) {
                Map<String, Double> point = frame(METRIC, rpm, kpa, lambda, lambda);
                point.remove("currentVe");
                tune.learn(point, lambda, lambda, null, null, flagged, true, Autotune.NOMINAL_FRAME_SECONDS, time);
                time += Autotune.NOMINAL_FRAME_SECONDS;
            }
        }

        /** Restore: the session's tables take the VE of Start back. */
        void restore() {
            session.restore(working);
            session.restored(working, time);
        }

        boolean changes() {
            CellProposal p = tune.proposal(row, col);
            return p.newVe != p.oldVe && (p.status == CellProposal.Status.UPDATED
                || p.status == CellProposal.Status.LIMITED) && p.weight >= tune.fullWeight(p.needPercent / 100);
        }

        /** A live write the ECU took. */
        void write(double value) {
            tune.writeVe(working, row, col, value);
            session.confirmed(working, time);
        }
    }

    /**
     * The reviewer's table case, in a light row (1) and a high-load row (3): a wideband stuck 3 % rich leans the cell,
     * which is then held for 100 or 600 frames on the false reading; Restore puts back 50. The cell then holds no data,
     * and with the wideband right again nothing is written in 600 frames.
     */
    @Test
    void atTableLevelARestoredCellHoldsNoDataAndARightReadingWritesNothing() throws IniParsingException {
        for (int row : new int[]{1, 3}) {
            for (int hold : new int[]{100, 600}) {
                Table t = new Table(row);
                for (int f = 0; f < hold; f++) {
                    t.feed(48.5, 1);
                    if (t.changes()) {
                        t.write(t.tune.proposal(row, t.col).newVe);
                    }
                }
                String what = "row " + row + ", hold " + hold;
                assertTrue(t.ve() < 49, what + ": leaned on the false reading, " + t.ve());
                t.tune.writeVe(t.working, row, t.col, 50.0);
                t.session.restored(t.working, t.time);
                assertEquals(50.0, t.ve(), 1e-9, what);
                assertEquals(0, t.tune.stats.summary(row, t.col).weight, 1e-9, what);
                assertFalse(t.tune.stats.keepsWrittenData(row, t.col), what);
                int writes = 0;
                for (int f = 0; f < 600; f++) {
                    t.feed(50, 1);
                    if (t.changes()) {
                        writes++;
                        t.write(t.tune.proposal(row, t.col).newVe);
                    }
                }
                assertEquals(0, writes, what);
                assertEquals(50.0, t.ve(), 1e-9, what);
            }
        }
    }

    /**
     * Restore drops the restored cell's data with flagged readings learned too ({@code leanStats}), not only its clean
     * data: a high-load cell fed flagged lean readings, written, then restored, holds none of them.
     */
    @Test
    void aRestoredCellKeepsNoneOfItsFlaggedLeanData() throws IniParsingException {
        Table t = new Table(3);
        t.feedAt(2000, 90, 1.06, true, 40);
        assertTrue(t.tune.leanStats.summary(3, 1).weight > 0, "flagged lean readings are learned at high load");
        t.write(52.5);
        t.feedAt(2000, 90, 1.06, true, 20);
        assertTrue(t.tune.leanStats.summary(3, 1).weight > 0);
        t.restore();
        assertEquals(50.0, t.ve(), 1e-9);
        assertEquals(0, t.tune.leanStats.summary(3, 1).weight, 1e-9);
        assertFalse(t.tune.leanStats.keepsWrittenData(3, 1));
    }

    /**
     * A Restore that drops a write still on its way drops that write's cells' flagged lean data too: the high-load
     * cell fed flagged lean readings, whose 52.5 the tables never took, holds none of them after Restore and asks for
     * nothing.
     */
    @Test
    void aDroppedWritesCellKeepsNoneOfItsFlaggedLeanDataOnRestore() throws IniParsingException {
        Table t = new Table(3);
        t.feedAt(2000, 90, 1.06, true, 40);
        assertTrue(t.tune.leanStats.summary(3, 1).weight > 0, "flagged lean readings are learned at high load");
        ConfigurationImage dropped = t.working.clone();
        t.tune.writeVe(dropped, 3, 1, 52.5);
        t.session.restored(t.working, t.time, t.session.veBytes(dropped));
        assertEquals(50.0, t.ve(), 1e-9);
        assertEquals(0, t.tune.leanStats.summary(3, 1).weight, 1e-9);
        CellProposal cell = t.session.proposal(0, 3, 1);
        assertEquals(CellProposal.Status.NO_DATA, cell.status, cell.status + " " + cell.newVe);
    }

    /**
     * Readings between the breakpoints reach four cells; one of them is written and then restored. The other three keep
     * their data, rescaled back to the restored fuel: the same weight and the same factor as before the write.
     */
    @Test
    void theCellsNextToARestoredCellKeepTheirDataRescaledToTheRestoredFuel() throws IniParsingException {
        Table t = new Table(1);
        t.feedAt(2500, 60, 1.04, false, 60);
        int[][] neighbours = {{1, 2}, {2, 1}, {2, 2}};
        double[][] before = new double[neighbours.length][];
        for (int i = 0; i < neighbours.length; i++) {
            CellStatistics.Summary s = t.tune.stats.summary(neighbours[i][0], neighbours[i][1]);
            assertTrue(s.weight > 0, "the reading reaches " + neighbours[i][0] + "/" + neighbours[i][1]);
            before[i] = new double[]{s.weight, s.factor};
        }
        t.write(52.5);
        CellStatistics.Summary written = t.tune.stats.summary(2, 2);
        assertNotEquals(before[2][1], written.factor, 1e-6, "a write rescales its neighbours");
        t.restore();
        for (int i = 0; i < neighbours.length; i++) {
            CellStatistics.Summary s = t.tune.stats.summary(neighbours[i][0], neighbours[i][1]);
            String what = neighbours[i][0] + "/" + neighbours[i][1];
            assertEquals(before[i][0], s.weight, 1e-9, what + " weight");
            assertEquals(before[i][1], s.factor, 1e-9, what + " factor");
        }
        assertEquals(0, t.tune.stats.summary(1, 1).weight, 1e-9);
    }

    /**
     * [tag:ve_done_measured] What a written cell's readings since its write measure is in percent of its fuel with the
     * cell's trim: with a +4 % trim the same readings ask for 4 % less of the VE.
     */
    @Test
    void theErrorSinceAWriteCountsTheCellsTrim() throws IniParsingException {
        Table t = new Table(1);
        t.feed(53, 40);
        t.write(52.5);
        t.feedAt(2000, 50, 1.03, false, 20);
        double none = t.tune.measuredSinceWritePercent(1, 1, 0);
        double trimmed = t.tune.measuredSinceWritePercent(1, 1, 0.04);
        assertTrue(Double.isFinite(none), "measured again: " + none);
        assertEquals(((1 + none / 100) / 1.04 - 1) * 100, trimmed, 1e-9);
        assertNotEquals(none, trimmed, 1);
    }
}
