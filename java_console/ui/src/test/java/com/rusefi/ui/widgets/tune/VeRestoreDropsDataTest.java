package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.Collections;
import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_restore_drops_data] Restore starting VE is the operator's undo: the cells it changes keep none of the data
 * that led to the undone correction, so the next Start does not write it back; the cells next to them keep their data
 * rescaled to the restored fuel, as at any write.
 */
class VeRestoreDropsDataTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    /** The default limits with the band the learning tests were written with ({@link VeOldLimits#BAND}). */
    private static final VeLimits DEFAULTS = VeLimits.DEFAULTS.withDoneWithin(VeOldLimits.BAND);

    /**
     * The reviewer's pane case: the wideband reads a false 8 % lean at 2000 rpm and 50 kPa, live tuning runs 12 s,
     * then Stop and Restore (and, the other way, Restore while live tuning runs). The cell is back at its starting VE
     * with no data. Start again with a right reading: nothing is written within 5 s.
     */
    @Test
    void aRestoreLeavesNoDataInTheRestoredCellsSoTheNextStartWritesNothing() throws Exception,
            IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        for (boolean stopFirst : new boolean[]{true, false}) {
            SwingUtilities.invokeAndWait(() -> {
                VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC),
                    null);
                Map<String, Double> lean = frame(METRIC, 2000, 50, 1.08, 1.08);
                rig.frames(lean, 1);
                double before = rig.rear(1, 1);
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive(), rig.notes.toString());
                rig.frames(lean, 12);
                assertTrue(rig.rear(1, 1) > before * 1.05, "live tuning added fuel: " + rig.rear(1, 1));
                if (stopFirst) {
                    rig.pane.start.doClick();
                    assertFalse(rig.pane.liveActive());
                    rig.frames(lean, 5);
                }
                VeAutotune rear = rig.pane.tunesForUnitTest().get(REAR);
                assertTrue(rear.stats.summary(1, 1).weight > 0, "the cell holds data before Restore");
                rig.pane.restore.doClick();
                rig.frames(lean, 0.2);
                String what = (stopFirst ? "after Stop: " : "while live: ") + rig.pane.liveState.getText();
                assertFalse(rig.pane.liveActive(), what);
                assertEquals(before, rig.rear(1, 1), 1e-9, what);
                rear = rig.pane.tunesForUnitTest().get(REAR);
                assertEquals(0, rear.stats.summary(1, 1).weight, 1e-9, what);
                assertFalse(rear.stats.keepsWrittenData(1, 1), what);
                assertEquals(VeCellProposal.Status.NO_DATA, rear.proposal(1, 1).status, what);
                // Start again: the reading is right now (the 8 % lean was false).
                Map<String, Double> right = frame(METRIC, 2000, 50, 1.0, 1.0);
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive(), rig.notes.toString());
                for (int i = 0; i < 10; i++) {
                    rig.frames(right, 0.5);
                    assertEquals(before, rig.rear(1, 1), 1e-9, what + ", " + (0.5 * (i + 1)) + " s after Start");
                }
            });
        }
    }

    /**
     * A Restore the ECU does not take: live tuning added fuel to the 8 % lean cell, then Tuning stops uploading and
     * Restore's upload is not taken within the confirm time, so live tuning stops. Both cases: the last live write had
     * reached the ECU, or it was still on its way and Restore dropped it. The tables follow the starting VE Restore put
     * in the tune and the restored cell keeps no data; while the ECU still runs the old VE nothing is learned there.
     * Once Tuning's upload brings the starting VE to the ECU, the next Start with a right reading writes nothing within
     * 5 s.
     */
    @Test
    void aRestoreTheEcuDoesNotTakeLeavesTheRestoredCellNoData() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        for (boolean inFlight : new boolean[]{false, true}) {
            SwingUtilities.invokeAndWait(() -> {
                VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC),
                    null);
                Map<String, Double> lean = frame(METRIC, 2000, 50, 1.08, 1.08);
                rig.frames(lean, 1);
                double before = rig.rear(1, 1);
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive(), rig.notes.toString());
                while (rig.rear(1, 1) < before * 1.05 && rig.time < 30) {
                    rig.frames(lean, 0.1);
                }
                rig.ecu.upload = false;
                if (inFlight) {
                    int edits = rig.ecu.edits;
                    while (rig.ecu.edits == edits && rig.time < 60) {
                        rig.frames(lean, 0.1);
                    }
                    assertTrue(rig.pane.writer.inFlight(), "a live write is on its way");
                }
                String what = (inFlight ? "write on its way: " : "write taken: ");
                double ran = rig.rear(1, 1);
                assertTrue(ran > before, what + "live tuning added fuel: " + ran);
                assertTrue(rig.pane.restore.isEnabled(), what + rig.pane.liveState.getText());
                rig.pane.restore.doClick();
                Map<String, Double> right = frame(METRIC, 2000, 50, 1.0, 1.0);
                rig.frames(right, VeLiveWriter.CONFIRM_SECONDS + 1);
                what += rig.pane.liveState.getText();
                assertFalse(rig.pane.liveActive(), what);
                assertEquals(ran, rig.rear(1, 1), 1e-9, "the ECU did not take Restore: " + what);
                VeAutotune rear = rig.pane.tunesForUnitTest().get(REAR);
                assertEquals(before, rear.ve.values[1][1], 1e-9, "the tables follow the tune's starting VE: " + what);
                assertEquals(0, rear.stats.summary(1, 1).weight, 1e-9, what);
                assertEquals(0, rear.leanStats.summary(1, 1).weight, 1e-9, what);
                rig.frames(right, 1);
                assertEquals(0, rear.stats.summary(1, 1).weight, 1e-9, "the ECU runs another VE: " + what);
                rig.ecu.upload = true;
                rig.ecu.ram = rig.ecu.working.clone();
                rig.frames(right, 0.2);
                assertEquals(before, rig.rear(1, 1), 1e-9, "Tuning's upload brought the starting VE");
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive(), rig.notes.toString());
                for (int i = 0; i < 10; i++) {
                    rig.frames(right, 0.5);
                    assertEquals(before, rig.rear(1, 1), 1e-9, what + ", " + (0.5 * (i + 1)) + " s after Start");
                }
            });
        }
    }

    /**
     * The reviewer's case of a Restore while the cell's first live write is still in flight (sent, not confirmed), also
     * after Stop: the dropped write never reaches the tables, yet the cell it was changing keeps no data either. Both
     * outcomes of the dropped write: it never landed, or the ECU's RAM already held it. The ECU ends on the starting VE,
     * and with a right reading the next Start writes nothing within 5 s.
     */
    @Test
    void aRestoreWhileTheFirstWriteIsInFlightLeavesThatCellNoData() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        for (boolean stopFirst : new boolean[]{false, true}) {
            for (boolean landed : new boolean[]{false, true}) {
                SwingUtilities.invokeAndWait(() -> {
                    VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini,
                        VeAutotuneTestModel.image(METRIC), null);
                    Map<String, Double> lean = frame(METRIC, 2000, 50, 1.08, 1.08);
                    rig.frames(lean, 1);
                    double before = rig.rear(1, 1);
                    rig.pane.start.doClick();
                    assertTrue(rig.pane.liveActive(), rig.notes.toString());
                    rig.ecu.upload = false;
                    int edits = rig.ecu.edits;
                    for (int i = 0; i < 400 && rig.ecu.edits == edits; i++) {
                        rig.frames(lean, 0.1);
                    }
                    String what = (stopFirst ? "after Stop" : "while live") + (landed ? ", landed" : ", not landed");
                    assertTrue(rig.ecu.edits > edits, what + ": a live write was sent");
                    VeAutotune rear = rig.pane.tunesForUnitTest().get(REAR);
                    assertEquals(before, rear.ve.values[1][1], 1e-9, what + ": the tables do not hold it yet");
                    if (landed) {
                        // The ECU's RAM holds the write; no tick has confirmed it yet.
                        rig.ecu.ram = rig.ecu.working.clone();
                    }
                    if (stopFirst) {
                        rig.pane.start.doClick();
                        assertFalse(rig.pane.liveActive(), what);
                    }
                    rig.ecu.upload = true;
                    rig.pane.restore.doClick();
                    rig.frames(lean, 0.2);
                    what += ": " + rig.pane.liveState.getText();
                    assertFalse(rig.pane.liveActive(), what);
                    assertEquals(before, rig.rear(1, 1), 1e-9, what);
                    rear = rig.pane.tunesForUnitTest().get(REAR);
                    assertEquals(0, rear.stats.summary(1, 1).weight, 1e-9, what);
                    assertEquals(VeCellProposal.Status.NO_DATA, rear.proposal(1, 1).status, what);
                    Map<String, Double> right = frame(METRIC, 2000, 50, 1.0, 1.0);
                    rig.pane.start.doClick();
                    assertTrue(rig.pane.liveActive(), rig.notes.toString());
                    for (int i = 0; i < 10; i++) {
                        rig.frames(right, 0.5);
                        assertEquals(before, rig.rear(1, 1), 1e-9, what + ", " + (0.5 * (i + 1)) + " s after Start");
                    }
                });
            }
        }
    }

    /** A table with one cell in view, a session over it, and the ECU's VE as the session wrote it. */
    private static final class Table {
        final ConfigurationImage working = VeAutotuneTestModel.image(METRIC);
        final VeAutotune tune;
        final VeLiveSession session;
        final int row;
        final int col = 1;
        double time;

        Table(int row) throws IniParsingException {
            IniFileModel ini = VeAutotuneTestModel.ini();
            tune = new VeAutotune(ini, working, ini.getVeAnalyzeMaps().get(REAR));
            tune.setLimits(DEFAULTS);
            session = new VeLiveSession(Collections.singletonList(tune), new boolean[]{true}, working.clone(),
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
                Map<String, Double> point = frame(METRIC, 2000, VeAutotuneTestModel.LOAD_BINS_KPA[row], lambda,
                    lambda);
                point.put("currentVe", ve());
                tune.learn(point, lambda, lambda, null, null, false, true, VeAutotune.NOMINAL_FRAME_SECONDS, time);
                time += VeAutotune.NOMINAL_FRAME_SECONDS;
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
                tune.learn(point, lambda, lambda, null, null, flagged, true, VeAutotune.NOMINAL_FRAME_SECONDS, time);
                time += VeAutotune.NOMINAL_FRAME_SECONDS;
            }
        }

        /** Restore: the session's tables take the VE of Start back. */
        void restore() {
            session.restore(working);
            session.restored(working, time);
        }

        boolean changes() {
            VeCellProposal p = tune.proposal(row, col);
            return p.newVe != p.oldVe && (p.status == VeCellProposal.Status.UPDATED
                || p.status == VeCellProposal.Status.LIMITED) && p.weight >= tune.fullWeight(p.needPercent / 100);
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
        VeCellProposal cell = t.session.proposal(0, 3, 1);
        assertEquals(VeCellProposal.Status.NO_DATA, cell.status, cell.status + " " + cell.newVe);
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
            VeCellStatistics.Summary s = t.tune.stats.summary(neighbours[i][0], neighbours[i][1]);
            assertTrue(s.weight > 0, "the reading reaches " + neighbours[i][0] + "/" + neighbours[i][1]);
            before[i] = new double[]{s.weight, s.factor};
        }
        t.write(52.5);
        VeCellStatistics.Summary written = t.tune.stats.summary(2, 2);
        assertNotEquals(before[2][1], written.factor, 1e-6, "a write rescales its neighbours");
        t.restore();
        for (int i = 0; i < neighbours.length; i++) {
            VeCellStatistics.Summary s = t.tune.stats.summary(neighbours[i][0], neighbours[i][1]);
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
