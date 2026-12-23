package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.LOAD_BINS_KPA;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.RPM_BINS;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_trim_other_load] Live tuning of tables whose VE runs on another load than the ECU's learned trims (a VE
 * override): no trim read counts, and none is waited for. The trim that counts for a cell is the most negative trim
 * the ECU applied to the readings in the cell's data, as the frames report it; the trim floor ([tag:ve_trim_floor])
 * takes fuel out with that trim exactly as with a trim read. Made-up axes and frames only (the {@link VeLiveDyno}).
 */
class VeTrimOtherLoadTest {
    /** A mid-load cell: 70 kPa, 3000 RPM, below high load (leaner step 5 %). */
    private static final int MID_ROW = 2;
    private static final int MID_COL = 2;
    /** A high-load cell: 90 kPa, 3000 RPM (leaner step 2 %). */
    private static final int HIGH_ROW = 3;

    /** The dyno with fixed trims the ECU applies everywhere, its tables on another load than the trims. */
    private static VeLiveDyno dyno(long seed, double ratio, double trim) throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> ratio, 0.3);
        dyno.trims = new double[][][]{VeAutotuneTestModel.trims(trim), VeAutotuneTestModel.trims(trim)};
        dyno.trimsOnOtherLoad = true;
        return dyno;
    }

    /** The trim the frames report for a uniform trim, as the console reads it back (percent over 100). */
    private static double reported(double trim) {
        return 100 * trim / 100;
    }

    /** Runs the hold and returns, per table, the first change sent for the cell that takes fuel out; null for none. */
    private static VeLiveSession.Change[] firstLeaner(VeLiveDyno dyno, VeLiveDyno.Scenario where, double seconds,
                                                      int row, int col) {
        VeLiveSession.Change[] first = new VeLiveSession.Change[2];
        VeLiveSession.Write seen = dyno.session.lastSentForUnitTest;
        double end = dyno.time + seconds;
        while (dyno.time < end) {
            dyno.run(where, 0.1);
            VeLiveSession.Write write = dyno.session.lastSentForUnitTest;
            if (write == null || write == seen) {
                continue;
            }
            seen = write;
            for (VeLiveSession.Change change : write.changes) {
                if (change.row == row && change.col == col && change.newVe < change.oldVe
                        && first[change.table] == null) {
                    first[change.table] = change;
                }
            }
        }
        return first;
    }

    /** The trim floor's value for a change, as {@link VeTrimFloor#floor} gives it on the table's 0.1 grid. */
    private static double floor(VeLiveSession.Change change, double trim, double step) {
        return VeTrimFloor.floor(change.factor, change.oldVe, trim, 1, step, 0.1);
    }

    /**
     * T -3 %, a cell that needs 10 % less, leaner step 5 %, no enrichment: the floor (0.9 x 0.95 / 0.97 of the old VE)
     * lies below the step, so the cell gets its leaner write, bounded by the step limit only.
     */
    @Test
    void aSmallAppliedTrimLetsTheLeanerWriteGoByTheStepLimitOnly() throws IniParsingException {
        VeLiveDyno dyno = dyno(41, 0.90, -0.03);
        VeLiveDyno.Scenario mid = VeLiveDyno.hold(MID_ROW, MID_COL);
        dyno.run(mid, 5);
        dyno.startLive();
        VeLiveSession.Change[] first = firstLeaner(dyno, mid, 15, MID_ROW, MID_COL);
        for (int c = 0; c < 2; c++) {
            List<Double> values = dyno.history()[c][MID_ROW][MID_COL];
            String where = "cylinder " + c + ": " + values + ", hold "
                + dyno.session.proposal(c, MID_ROW, MID_COL).trimHold;
            assertNotNull(first[c], "no leaner write: " + where);
            assertEquals(Math.round(first[c].oldVe * 0.95 * 10) / 10.0, first[c].newVe, 1e-9, where);
            assertTrue(floor(first[c], reported(-0.03), 0.05) < first[c].newVe, where);
        }
    }

    /**
     * T -8 % and a cell that needs 4 % less: the floor (F x old x 0.95 / 0.92) lies between the wanted value and the old
     * VE, so the write is cut to it. (With a cell that needs 10 % less the floor 0.9 x 0.95 / 0.92 = 0.929 lies below
     * the 5 % step, and the step alone bounds the write.)
     */
    @Test
    void aLargerAppliedTrimCutsTheWriteToTheFloor() throws IniParsingException {
        VeLiveDyno dyno = dyno(42, 0.96, -0.08);
        VeLiveDyno.Scenario mid = VeLiveDyno.hold(MID_ROW, MID_COL);
        dyno.run(mid, 5);
        dyno.startLive();
        VeLiveSession.Change[] first = firstLeaner(dyno, mid, 15, MID_ROW, MID_COL);
        for (int c = 0; c < 2; c++) {
            String where = "cylinder " + c + ": " + dyno.history()[c][MID_ROW][MID_COL] + ", hold "
                + dyno.session.proposal(c, MID_ROW, MID_COL).trimHold;
            assertNotNull(first[c], "no leaner write: " + where);
            double floor = floor(first[c], reported(-0.08), 0.05);
            assertEquals(floor, first[c].newVe, 1e-6, where);
            assertTrue(floor > first[c].factor * first[c].oldVe + 0.5, where + ": the floor binds");
        }
    }

    /**
     * T -20 %: the floor lies above the old VE, so nothing is written; the cell is held with the hold's trim shown, and
     * the words do not send the tuner to Move trims, which a VE override refuses.
     */
    @Test
    void aLargeAppliedTrimHoldsTheCellAndSaysItsTrim() throws IniParsingException {
        VeLiveDyno dyno = dyno(43, 0.96, -0.20);
        VeLiveDyno.Scenario mid = VeLiveDyno.hold(MID_ROW, MID_COL);
        dyno.run(mid, 5);
        dyno.startLive();
        dyno.run(mid, 15);
        for (int c = 0; c < 2; c++) {
            String where = "cylinder " + c + ": " + dyno.history()[c][MID_ROW][MID_COL];
            assertEquals(1, dyno.history()[c][MID_ROW][MID_COL].size(), where);
            VeCellProposal cell = dyno.session.proposal(c, MID_ROW, MID_COL);
            assertEquals(VeCellProposal.TrimHold.HELD, cell.trimHold, where);
            assertEquals(reported(-0.20), cell.holdingTrim, 1e-9, where);
        }
        VeTableCells cells = VeTestCells.of(dyno.session, VeOldLimits.LIMITS);
        assertEquals("Trim -20 % holds it - move on",
            VeCockpit.cellStatus(cells.source(), 0, MID_ROW, MID_COL).text);
        String sentence = cells.sentence(0, MID_ROW, MID_COL);
        assertEquals("Held: the ECU's trim already takes 20 % out here. The ECU does not give this trim back by itself, "
            + "and with a VE override the trims cannot be moved into the VE, so the VE stays up to 5 % ahead of the trim "
            + "(2 % at high load).", sentence);
        assertTrue(cells.numbers(0, MID_ROW, MID_COL).contains("; ECU trim -20.0 % stays"),
            cells.numbers(0, MID_ROW, MID_COL));
        assertEquals(1, dyno.session.heldByTrim(0));
    }

    /** Holds a cell 4 % rich with a -20 % trim applied until the floor holds it, and gives its tooltip sentence. */
    private static String heldSentence(VeLiveDyno dyno, int row, int col) {
        VeLiveDyno.Scenario hold = VeLiveDyno.hold(row, col);
        dyno.run(hold, 5);
        dyno.startLive();
        dyno.run(hold, 15);
        VeTableCells cells = VeTestCells.of(dyno.session, VeOldLimits.LIMITS);
        String sentence = cells.sentence(0, row, col);
        for (int c = 0; c < 2; c++) {
            String where = "cylinder " + c + " at " + row + "/" + col + ": " + dyno.history()[c][row][col];
            assertEquals(VeCellProposal.TrimHold.HELD, dyno.session.proposal(c, row, col).trimHold, where);
            assertEquals(1, dyno.history()[c][row][col].size(), where);
            assertEquals(sentence, cells.sentence(c, row, col), where);
        }
        return sentence;
    }

    /**
     * [tag:ve_trim_other_load] Whether the ECU gives a held cell's trim back is the table's fact, not the VE cell's: the
     * trim belongs to a cell of another load. With learning on, an ordinary cell and one in the top load row (which the
     * firmware never learns in the trim table's own index) say the same; it is a hope, not a promise, as the ECU does
     * not learn everywhere. A kept session gives no trim back until after Stop. (Learning off:
     * {@link #aLargeAppliedTrimHoldsTheCellAndSaysItsTrim}.)
     */
    @Test
    void whetherTheEcuGivesTheTrimBackIsTheTablesFact() throws IniParsingException {
        String follows = "Held: the ECU's trim already takes 20 % out here. The VE follows if the ECU gives it back.";
        VeLiveDyno learning = dyno(49, 0.96, -0.20);
        learning.learnsForUnitTest = true;
        assertEquals(follows, heldSentence(learning, MID_ROW, MID_COL));
        VeLiveDyno top = dyno(50, 0.96, -0.20);
        top.learnsForUnitTest = true;
        assertEquals(LOAD_BINS_KPA.length - 1, HIGH_ROW);
        assertEquals(follows, heldSentence(top, HIGH_ROW, MID_COL));
        assertFalse(top.session.ecuRelearns(0, HIGH_ROW, MID_COL), "the trim table's own top row is not learned");

        // Keep-armed: the ECU learns no trims during the session and learns again after Stop.
        VeLiveDyno kept = dyno(51, 0.96, -0.20);
        kept.detector = true;
        kept.keepArmed = true;
        kept.closedLoop = true;
        kept.learning = true;
        // The closed loop never wakes: the frames' trims stay as set.
        kept.closedLoopDelay = Double.POSITIVE_INFINITY;
        assertEquals("Held: the ECU's trim already takes 20 % out here. " + VeTableCells.TRIM_BACK_AFTER_STOP,
            heldSentence(kept, MID_ROW, MID_COL));
        assertFalse(kept.sessionLearns());
        assertTrue(kept.session.learnsAfterStop);
    }

    /**
     * [tag:ve_trim_floor] R5 with the applied trim: at high load (leaner step 2 %) a trim of -3.1 % cuts a cell that
     * needs 2.5 % less at the floor F x old x 0.98 / 0.969.
     */
    @Test
    void atHighLoadTheAppliedTrimCutsAtTheFloor() throws IniParsingException {
        VeLiveDyno dyno = dyno(44, 0.975, -0.031);
        VeLiveDyno.Scenario high = VeLiveDyno.hold(HIGH_ROW, MID_COL);
        dyno.run(high, 5);
        dyno.startLive();
        assertTrue(dyno.session.highLoad(0, HIGH_ROW));
        VeLiveSession.Change[] first = firstLeaner(dyno, high, 20, HIGH_ROW, MID_COL);
        for (int c = 0; c < 2; c++) {
            String where = "cylinder " + c + ": " + dyno.history()[c][HIGH_ROW][MID_COL] + ", hold "
                + dyno.session.proposal(c, HIGH_ROW, MID_COL).trimHold;
            assertNotNull(first[c], "no leaner write: " + where);
            double floor = floor(first[c], reported(-0.031), 0.02);
            assertEquals(floor, first[c].newVe, 1e-6, where);
            assertTrue(floor > first[c].oldVe * 0.98 + 0.1, where + ": the floor binds, not the 2 % step");
        }
    }

    /**
     * Readings at -1 % and at -6 % in the cell's data: the -6 % counts. Once the cell is written its data starts again,
     * and then only the new readings (at -1 %) count.
     */
    @Test
    void theMostNegativeTrimInTheCellsDataCountsUntilItsDataStartsAgain() throws IniParsingException {
        VeLiveDyno dyno = dyno(45, 0.96, -0.01);
        VeLiveDyno.Scenario mid = VeLiveDyno.hold(MID_ROW, MID_COL);
        dyno.run(mid, 3);
        dyno.trims = new double[][][]{VeAutotuneTestModel.trims(-0.06), VeAutotuneTestModel.trims(-0.06)};
        dyno.run(mid, 1.5);
        dyno.startLive();
        for (int c = 0; c < 2; c++) {
            VeCellProposal cell = dyno.session.proposal(c, MID_ROW, MID_COL);
            assertEquals(VeCellProposal.TrimHold.CUT, cell.trimHold, "cylinder " + c);
            assertEquals(reported(-0.06), cell.holdingTrim, 1e-9, "cylinder " + c);
        }
        dyno.trims = new double[][][]{VeAutotuneTestModel.trims(-0.01), VeAutotuneTestModel.trims(-0.01)};
        VeLiveSession.Change[] first = firstLeaner(dyno, mid, 25, MID_ROW, MID_COL);
        for (int c = 0; c < 2; c++) {
            List<Double> values = dyno.history()[c][MID_ROW][MID_COL];
            String where = "cylinder " + c + ": " + values;
            assertNotNull(first[c], where);
            assertEquals(floor(first[c], reported(-0.06), 0.05), first[c].newVe, 1e-6, where);
            // Counted with -6 % the floor would now hold the cell where it is; with -1 % it reaches the true VE.
            double truth = dyno.trueVe(c, RPM_BINS[MID_COL], LOAD_BINS_KPA[MID_ROW]);
            assertTrue(values.size() >= 3, where);
            assertEquals(0, values.get(values.size() - 1) / truth - 1, 0.01, where);
        }
    }

    /**
     * An INI that does not report the trim the ECU applies: nothing counts the trim, so no fuel is taken out, the cell
     * says the trims do not fit and the line says why, as before.
     */
    @Test
    void withoutTheAppliedTrimNoFuelIsTakenOutAndTheLineSaysWhy() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(46, (c, rpm, load) -> 0.90, 0.3, VeAutotuneTestModel.noAppliedTrimIni());
        dyno.trims = new double[][][]{VeAutotuneTestModel.trims(-0.03), VeAutotuneTestModel.trims(-0.03)};
        dyno.trimsOnOtherLoad = true;
        VeLiveDyno.Scenario mid = VeLiveDyno.hold(MID_ROW, MID_COL);
        dyno.run(mid, 5);
        dyno.startLive();
        dyno.run(mid, 15);
        for (int c = 0; c < 2; c++) {
            assertEquals(1, dyno.history()[c][MID_ROW][MID_COL].size(), "cylinder " + c);
            assertEquals(VeCellProposal.TrimHold.MISMATCH, dyno.session.proposal(c, MID_ROW, MID_COL).trimHold);
        }
        assertEquals(VeAutotunePane.TRIMS_OTHER_LOAD, VeAutotunePane.trimsUnread(dyno.session, false));
        VeTableCells cells = VeTestCells.of(dyno.session, VeOldLimits.LIMITS);
        assertEquals(VeCockpit.TRIMS_MISMATCH, VeCockpit.cellStatus(cells.source(), 0, MID_ROW, MID_COL).text);
    }

    /** Every write of a ride: {time, cylinder, row, col, VE before, VE after}. */
    private static List<double[]> ride(double ratio, boolean otherLoad, double seconds) throws IniParsingException {
        VeLiveDyno dyno = dyno(47, ratio, -0.03);
        dyno.trimsOnOtherLoad = otherLoad;
        List<double[]> writes = new ArrayList<>();
        dyno.onWrite = w -> writes.add(w.clone());
        VeLiveDyno.Scenario mid = VeLiveDyno.hold(MID_ROW, MID_COL);
        dyno.run(mid, 5);
        dyno.startLive();
        dyno.run(mid, seconds);
        dyno.run(VeLiveDyno.hold(1, 3), seconds);
        return writes;
    }

    /**
     * R1: a lean cell on such a table gets each addition at the same moment and with the same VE as on a table whose
     * trims are read and counted.
     */
    @Test
    void aLeanCellGetsItsAdditionsExactlyAsOnTheSameLoad() throws IniParsingException {
        List<double[]> same = ride(1.12 * 0.97, false, 20);
        List<double[]> other = ride(1.12 * 0.97, true, 20);
        assertFalse(same.isEmpty());
        assertEquals(same.size(), other.size());
        for (int i = 0; i < same.size(); i++) {
            assertArrayEquals(same.get(i), other.get(i), 1e-12, "write " + i);
            assertTrue(other.get(i)[5] > other.get(i)[4], "an addition");
        }
    }

    /**
     * A steady hold that reads 12 % rich with a -3 % trim applied (the true VE is 14.6 % below the table's, inside the
     * owner's 15 % session limit): the cell's VE reaches the true VE within 1 %, step by step within the limits. The
     * trim stays on top of it, as with a trim read, until the ECU gives it back ([tag:ve_trim_floor]).
     */
    @Test
    void aRichHoldReachesTheTrueVeWithinOnePercent() throws IniParsingException {
        VeLiveDyno dyno = dyno(48, 0.88 * 0.97, -0.03);
        VeLiveDyno.Scenario mid = VeLiveDyno.hold(MID_ROW, MID_COL);
        dyno.run(mid, 5);
        dyno.startLive();
        dyno.run(mid, 60);
        for (int c = 0; c < 2; c++) {
            List<Double> values = dyno.history()[c][MID_ROW][MID_COL];
            String where = "cylinder " + c + ": " + values;
            assertEquals(0, dyno.cellError(c, MID_ROW, MID_COL), 0.01, where);
            for (int i = 1; i < values.size(); i++) {
                assertTrue(values.get(i) >= values.get(i - 1) * 0.95 - 0.05 - 1e-9, where);
                assertTrue(values.get(i) >= values.get(0) * 0.85 - 1e-9, where);
            }
        }
    }

    /** A frame between breakpoints (2500 RPM, 60 kPa: a quarter to each of rows 1 and 2, columns 1 and 2). */
    private static Map<String, Double> between(double appliedPercent) {
        return appliedFrame(2500, 60, appliedPercent);
    }

    /** A steady rich frame at a point, with the ECU applying this trim (percent); NaN leaves the trim unreported. */
    private static Map<String, Double> appliedFrame(double rpm, double load, double appliedPercent) {
        Map<String, Double> frame = new HashMap<>(VeAutotuneTestModel.frame(true, rpm, load, 0.95, 0.95));
        if (Double.isNaN(appliedPercent)) {
            frame.remove("ltftCorrecting");
        } else {
            frame.put("ltftCorrecting", 1.0);
            frame.put("ltftCorrection1", appliedPercent);
            frame.put("ltftCorrection2", appliedPercent);
        }
        return frame;
    }

    private static VeAutotune rear(IniFileModel ini, ConfigurationImage image) {
        return VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0)));
    }

    /**
     * The record per cell: every corner cell a reading is spread to gets its applied trim, the most negative one counts,
     * a reading without a reported trim makes the record unknown, and it starts again where the cell's data does: a
     * cell live tuning wrote, or one an outside edit cleared. A cell whose data was only rescaled keeps it.
     */
    @Test
    void eachCellKeepsTheMostNegativeAppliedTrimOfItsData() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.image(true);
        VeAutotune tune = rear(ini, image);
        assertTrue(Double.isNaN(tune.floorAppliedTrim(1, 1)), "no data yet");
        assertTrue(tune.sample(between(-2), true));
        int[][] corners = {{1, 1}, {1, 2}, {2, 1}, {2, 2}};
        for (int[] cell : corners) {
            assertEquals(-0.02, tune.floorAppliedTrim(cell[0], cell[1]), 1e-9, Arrays.toString(cell));
        }
        assertTrue(Double.isNaN(tune.floorAppliedTrim(0, 0)), "a cell the reading did not reach");
        tune.sample(between(-5), true);
        tune.sample(between(-1), true);
        tune.sample(between(3), true);
        for (int[] cell : corners) {
            assertEquals(-0.05, tune.floorAppliedTrim(cell[0], cell[1]), 1e-9, Arrays.toString(cell));
        }
        // On a breakpoint only that cell gets the reading.
        tune.sample(appliedFrame(1000, 30, -7), true);
        assertEquals(-0.07, tune.floorAppliedTrim(0, 0), 1e-9);
        assertTrue(Double.isNaN(tune.floorAppliedTrim(0, 1)));
        // The ECU applies no trim (ltftCorrecting 0): 0 counts, not the channel's value.
        tune.sample(appliedFrame(5000, 90, -9), true);
        Map<String, Double> notApplied = appliedFrame(5000, 90, -9);
        notApplied.put("ltftCorrecting", 0.0);
        VeAutotune off = rear(ini, image);
        off.sample(notApplied, true);
        assertEquals(0, off.floorAppliedTrim(3, 4), 1e-12);
        // A reading without a reported trim: unknown until the cell's data starts again.
        tune.sample(between(Double.NaN), true);
        tune.sample(between(-1), true);
        for (int[] cell : corners) {
            assertTrue(Double.isNaN(tune.floorAppliedTrim(cell[0], cell[1])), Arrays.toString(cell));
        }
        // Live tuning writes cell 1/1: its data starts again; the cells next to it keep theirs, rescaled.
        ConfigurationImage written = image.clone();
        tune.writeVe(written, 1, 1, tune.ve.values[1][1] - 2);
        // These frames carry no time: the ECU runs the new values from before the first of them.
        assertEquals(1, tune.reloadVe(written, Double.NEGATIVE_INFINITY).size());
        assertTrue(Double.isNaN(tune.floorAppliedTrim(1, 1)), "empty");
        // The ECU runs the written cell: a quarter of 48 and three quarters of 50 at this point.
        Map<String, Double> afterWrite = between(-1);
        afterWrite.put("currentVe", 49.5);
        assertTrue(tune.sample(afterWrite, true));
        assertEquals(-0.01, tune.floorAppliedTrim(1, 1), 1e-9);
        assertTrue(Double.isNaN(tune.floorAppliedTrim(1, 2)), "kept its data, so still unknown");
        // An outside edit of cell 2/2 clears it and the cells next to it.
        ConfigurationImage edited = written.clone();
        tune.writeVe(edited, 2, 2, tune.ve.values[2][2] + 2);
        tune.handEdited(edited);
        tune.editReached(Double.NEGATIVE_INFINITY);
        for (int[] cell : corners) {
            assertTrue(Double.isNaN(tune.floorAppliedTrim(cell[0], cell[1])), "cleared " + Arrays.toString(cell));
        }
        // The ECU runs the edit too: 48, 50, 50 and 52 around the point.
        assertTrue(tune.sample(between(-4), true));
        for (int[] cell : corners) {
            assertEquals(-0.04, tune.floorAppliedTrim(cell[0], cell[1]), 1e-9, Arrays.toString(cell));
        }
        // An INI that does not report the applied trim: never known.
        IniFileModel unreported = VeAutotuneTestModel.noAppliedTrimIni();
        VeAutotune blind = rear(unreported, image);
        blind.sample(between(-2), true);
        assertTrue(Double.isNaN(blind.floorAppliedTrim(1, 1)));
    }

    /**
     * The record is bookkeeping next to the factor: the factor, the statistics and the proposals of a table are the same
     * whatever trim the frames report, once the factor itself is the same.
     */
    @Test
    void theRecordChangesNoOtherNumber() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.image(true);
        VeAutotune with = rear(ini, image);
        VeAutotune without = rear(ini, image);
        for (int i = 0; i < 40; i++) {
            // 0.95 / 0.97 x 0.97 = 0.95: the same factor with and without the trim.
            Map<String, Double> trimmed = between(-3);
            trimmed.put("lambdaValue", 0.95 / 0.97);
            trimmed.put("veAnalyzeAfrLambda1", 0.95 / 0.97);
            Map<String, Double> plain = between(0);
            with.sample(trimmed, true);
            without.sample(plain, true);
        }
        for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
            for (int col = 0; col < RPM_BINS.length; col++) {
                VeCellProposal a = with.proposal(row, col);
                VeCellProposal b = without.proposal(row, col);
                assertEquals(b.status, a.status);
                assertEquals(b.factor, a.factor, 1e-9);
                assertEquals(b.weight, a.weight, 1e-9);
                assertEquals(b.newVe, a.newVe, 1e-9);
            }
        }
    }

    /**
     * The Start window for a tune with a VE override (TPS on speed density), learned trims that are not zero, the
     * tuning detector, closed loop and the long-term trim correction on: every trims sentence is true for it, no Move
     * trims advice, and the trims paragraph shows with the first one on a low screen at 150 %.
     */
    @Test
    void theStartWindowSaysWhatIsTrueUnderAVeOverride() throws Exception {
        VeLiveWindow.Suspended off = new VeLiveWindow.Suspended(true, true, true, false);
        String text = VeLiveWindow.text(VeOldLimits.LIMITS, "from 80 %", VeLiveWindow.Trims.LEARNED, false, false,
            false, false, false, off, true, VeLiveWindow.TrimLoad.OTHER, "");
        String[] parts = text.split("\n\n");
        assertEquals(VeLiveWindow.TRIMS_STAY + " " + VeLiveWindow.TRIMS_KEPT + " " + VeLiveWindow.TRIMS_ROAD_OTHER_LOAD,
            parts[1]);
        assertFalse(text.contains(VeAutotunePane.MOVE_TRIMS_BUTTON), text);
        assertFalse(text.contains("moved with the engine stopped"), text);
        assertFalse(text.contains("only adds fuel"), text);
        String unread = VeLiveWindow.text(VeOldLimits.LIMITS, "from 80 %", VeLiveWindow.Trims.UNREAD, false, false,
            false, false, false, off, true, VeLiveWindow.TrimLoad.OTHER, "");
        assertEquals(VeLiveWindow.TRIMS_UNREAD_OTHER_LOAD + " " + VeLiveWindow.TRIMS_KEPT, unread.split("\n\n")[1]);
        String stuck = VeLiveWindow.text(VeOldLimits.LIMITS, "from 80 %", VeLiveWindow.Trims.LEARNED, false, false,
            false, false, false, null, false, VeLiveWindow.TrimLoad.OTHER, "");
        assertTrue(stuck.contains(VeLiveWindow.TRIMS_STUCK_OTHER_LOAD), stuck);
        String learns = VeLiveWindow.text(VeOldLimits.LIMITS, "from 80 %", VeLiveWindow.Trims.LEARNED, false, false,
            true, false, false, null, false, VeLiveWindow.TrimLoad.OTHER, "");
        assertTrue(learns.contains(VeLiveWindow.TRIMS_FOLLOW_OTHER_LOAD), learns);
        assertFalse(learns.contains("top load row"), learns);
        String uncounted = VeLiveWindow.text(VeOldLimits.LIMITS, "from 80 %", VeLiveWindow.Trims.LEARNED, false, false,
            false, false, false, off, true, VeLiveWindow.TrimLoad.OTHER_UNCOUNTED, "");
        assertEquals(VeLiveWindow.TRIMS_OTHER_LOAD_UNCOUNTED, uncounted.split("\n\n")[1]);
        for (String window : new String[]{stuck, learns, uncounted, unread}) {
            assertFalse(window.contains(VeAutotunePane.MOVE_TRIMS_BUTTON), window);
            assertFalse(window.contains("moved with the engine stopped"), window);
        }
        SwingUtilities.invokeAndWait(() -> {
            Font normal = UIManager.getFont("Label.font");
            Font base = normal != null ? normal : new JLabel().getFont();
            UIManager.put("Label.font", new javax.swing.plaf.FontUIResource(base.deriveFont(base.getSize2D() * 1.5f)));
            try {
                boolean[] chosen = {true, true};
                List<String> tables = Arrays.asList("Rear VE Table", "Front VE Table");
                int room = 720 - 40 - 255;
                JComponent low = VeLiveWindow.content(tables, chosen, text, room);
                assertTrue(low.getPreferredSize().height <= room, low.getPreferredSize().height + " > " + room);
                JScrollPane scroll = (JScrollPane) low.getComponent(1);
                JComponent firstTwo = VeLiveWindow.content(tables, chosen, parts[0] + "\n\n" + parts[1], 4000);
                JComponent boxes = (JComponent) low.getComponent(0);
                int shown = firstTwo.getPreferredSize().height - boxes.getPreferredSize().height;
                assertTrue(shown <= scroll.getPreferredSize().height, "the first two paragraphs take " + shown
                    + " px of the " + scroll.getPreferredSize().height + " px shown");
            } finally {
                UIManager.put("Label.font", normal);
            }
        });
    }
}
