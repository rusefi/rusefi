package com.rusefi.ui.widgets.tune;

import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.LOAD_BINS_KPA;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.RPM_BINS;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Live tuning against the {@link VeLiveDyno} with the firmware's closed loop (STFT per region, LTFT learning the
 * nearest cell, the tune's enrichment C on top): the ECU's trims are counted and never moved, and a leaner write never
 * leaves a cell's base fuel more than one leaner step short ([tag:ve_trim_floor]).
 */
class VeTrimLiveLoopTest {
    /** The idle cell: 50 kPa, 1000 RPM. */
    static final int IDLE_ROW = 1;
    static final int IDLE_COL = 0;
    /** A mid-load cell: 70 kPa, 3000 RPM, below high load. */
    static final int MID_ROW = 2;
    static final int MID_COL = 2;
    /** Rounding to the table's 0.1 grid, as a share of the VE. */
    private static final double GRID_SHARE = 0.003;

    private static VeLiveDyno idleDyno(double rich, long seed) throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> 1 / rich, 0.3);
        dyno.closedLoop = true;
        dyno.learning = true;
        dyno.enrichment = 1.04;
        dyno.trims = new double[][][]{VeAutotuneTestModel.trims(0), VeAutotuneTestModel.trims(0)};
        return dyno;
    }

    /** Runs sessions of this length with Stop and Start between them, holding one cell. */
    private static void sessions(VeLiveDyno dyno, VeLiveDyno.Scenario where, int count, double seconds) {
        for (int session = 0; session < count; session++) {
            dyno.startLive();
            dyno.run(where, seconds);
            dyno.writer.stop("Stopped.");
            dyno.run(where, 5);
        }
    }

    /** The sum of the relative steps that went against the step before. */
    static double reversalSum(List<Double> values) {
        double sum = 0;
        double last = 0;
        for (int i = 1; i < values.size(); i++) {
            double step = values.get(i) / values.get(i - 1) - 1;
            if (step != 0 && last != 0 && Math.signum(step) != Math.signum(last)) {
                sum += Math.abs(step);
            }
            if (step != 0) {
                last = step;
            }
        }
        return sum;
    }

    /**
     * Hot idle, C 1.04, learning on, the VE 5 % rich and 5 % lean, quiet widebands: across six sessions with Stop and
     * Start between them the VE ends within 1.5 % of the true VE and the tool reverses its own writes at most twice
     * (2 % of VE in all).
     */
    @Test
    void hotIdleConvergesWithoutTugOfWar() throws IniParsingException {
        for (double rich : new double[]{1.05, 0.95}) {
            VeLiveDyno dyno = idleDyno(rich, 21);
            VeLiveDyno.Scenario idle = VeLiveDyno.hold(IDLE_ROW, IDLE_COL);
            // Closed loop wakes and learns first, as on the bike.
            dyno.run(idle, 35);
            sessions(dyno, idle, 6, 60);
            for (int c = 0; c < 2; c++) {
                List<Double> values = dyno.history()[c][IDLE_ROW][IDLE_COL];
                String where = describe(dyno, 21, rich, c);
                assertEquals(0, dyno.cellError(c, IDLE_ROW, IDLE_COL), 0.015, where);
                assertTrue(dyno.reversals(c, IDLE_ROW, IDLE_COL) <= 2, where);
                assertTrue(reversalSum(values) <= 0.02, where);
            }
        }
    }

    /**
     * The same hot idle with the bike's widebands as model.py has them (rear 4.7 % white, front 1.4 % with a 0.18 s
     * time constant; the ECU's closed loop and the frames see the same reading) and closed loop waking 30 s after the
     * start, seeds 21 to 24. The ECU learns its trims (to about -2 % on the front, -4 % on the rear) and the tool's
     * writes are mostly those of the same engine whose ECU learns nothing. Over seeds 21 to 32 the learning adds no
     * reversal in 47 of the 48 cases; in one (seed 22, rear, VE +5 %) the rear's noise gives 10 reversals against 6
     * and 10.3 % of VE reversed against 7.7 %, so the learning adds at most 5 reversals and 3 % of VE here. Whatever
     * the tool reverses there is its own answer to the sensor's noise, a dither around the true VE: the front ends
     * within 0.5 % of it and never leaves 1.4 % after its first write. The rear dithers on its noise as well (seed 22
     * at VE +5 % ends 2.0 % lean of the true VE): whatever it writes leaves it no further from the true VE than at
     * Start, but for a grid step.
     */
    @Test
    void hotIdleWithTheBikesWidebandsLearningAddsNoReversal() throws IniParsingException {
        VeLiveDyno.Scenario idle = VeLiveDyno.hold(IDLE_ROW, IDLE_COL);
        for (long seed = 21; seed <= 24; seed++) {
            for (double rich : new double[]{1.05, 0.95}) {
                VeLiveDyno dyno = idleDyno(rich, seed);
                dyno.modelWidebands();
                dyno.run(idle, 35);
                sessions(dyno, idle, 6, 60);
                VeLiveDyno control = idleDyno(rich, seed);
                control.modelWidebands();
                control.learning = false;
                control.run(idle, 35);
                sessions(control, idle, 6, 60);
                for (int c = 0; c < 2; c++) {
                    List<Double> values = dyno.history()[c][IDLE_ROW][IDLE_COL];
                    String where = describe(dyno, seed, rich, c);
                    assertTrue(Math.abs(dyno.trims[c][IDLE_ROW][IDLE_COL]) > 0.005, "the ECU learned: " + where);
                    List<Double> alone = control.history()[c][IDLE_ROW][IDLE_COL];
                    String both = where + "; without learning " + alone;
                    assertTrue(dyno.reversals(c, IDLE_ROW, IDLE_COL) <= control.reversals(c, IDLE_ROW, IDLE_COL) + 5,
                        both);
                    assertTrue(reversalSum(values) <= reversalSum(alone) + 0.03, both);
                    double truth = dyno.trueVe(c, RPM_BINS[IDLE_COL], LOAD_BINS_KPA[IDLE_ROW]);
                    if (c == 1) {
                        assertEquals(0, dyno.cellError(c, IDLE_ROW, IDLE_COL), 0.015, where);
                        for (int i = 1; i < values.size(); i++) {
                            assertEquals(1, values.get(i) / truth, 0.02, where);
                        }
                    } else {
                        double startError = Math.abs(values.get(0) / truth - 1);
                        assertTrue(Math.abs(dyno.cellError(c, IDLE_ROW, IDLE_COL)) <= startError + GRID_SHARE, where);
                    }
                }
            }
        }
    }

    private static String describe(VeLiveDyno dyno, long seed, double rich, int c) {
        List<Double> values = dyno.history()[c][IDLE_ROW][IDLE_COL];
        return String.format(Locale.ROOT, "seed %d, VE %+.0f %%, cylinder %d: %s; reversals %d, sum %.1f %%, VE error "
            + "%+.2f %%, trim %+.2f %%", seed, (rich - 1) * 100, c, values, dyno.reversals(c, IDLE_ROW, IDLE_COL),
            reversalSum(values) * 100, dyno.cellError(c, IDLE_ROW, IDLE_COL) * 100,
            dyno.trims[c][IDLE_ROW][IDLE_COL] * 100);
    }

    /**
     * Runs the dyno in small steps. At every leaner write of the cell it checks the floor against the session's own
     * measurement: new VE x (1 + T) x C >= F x old VE x (1 - step), with T the trim read the write counted on, so that
     * a floor rounded down by one grid step fails. At every step it checks that the cell's base fuel, VE x (1 + trim)
     * x C, is at least (1 - step) x the true VE wherever live tuning lowered the VE, short only by what the newest
     * leaner write's measured F x old VE fell short of the true VE. Returns the smallest margin of the first check.
     */
    private static double runChecked(VeLiveDyno dyno, VeLiveDyno.Scenario where, double seconds, int row, int col,
                                     double step) {
        double worst = Double.POSITIVE_INFINITY;
        double truthRow = LOAD_BINS_KPA[row];
        double truthCol = RPM_BINS[col];
        double[] start = {dyno.ecuVe(dyno.ecu.ram, 0, truthCol, truthRow), dyno.ecuVe(dyno.ecu.ram, 1, truthCol,
            truthRow)};
        double[] shortfall = {0, 0};
        VeLiveSession.Write seen = dyno.session.lastSentForUnitTest;
        double end = dyno.time + seconds;
        while (dyno.time < end) {
            dyno.run(where, 0.1);
            VeLiveSession.Write write = dyno.session.lastSentForUnitTest;
            if (write != null && write != seen) {
                seen = write;
                for (VeLiveSession.Change change : write.changes) {
                    if (change.row != row || change.col != col || !(change.newVe < change.oldVe)) {
                        continue;
                    }
                    double trim = dyno.session.sentTrimsForUnitTest[change.table][row][col];
                    double c = dyno.tunes.get(change.table).floorEnrichment(row, col);
                    double floor = change.factor * change.oldVe * (1 - step);
                    worst = Math.min(worst, change.newVe * (1 + trim) * c / floor - 1);
                    double truth = dyno.trueVe(change.table, truthCol, truthRow);
                    shortfall[change.table] = Math.max(0, 1 - change.factor * change.oldVe / truth);
                }
            }
            for (int c = 0; c < 2; c++) {
                double ve = dyno.ecuVe(dyno.ecu.ram, c, truthCol, truthRow);
                if (!(ve < start[c])) {
                    continue;
                }
                double base = ve * (1 + dyno.trims[c][row][col]) * dyno.enrichment;
                double least = (1 - step) * dyno.trueVe(c, truthCol, truthRow) * (1 - shortfall[c]);
                assertTrue(base >= least - 1e-9, String.format(Locale.ROOT, "cylinder %d at %.1f s: base fuel %.4f "
                    + "below one step short of the true VE, %.4f", c, dyno.time, base, least));
            }
        }
        return worst;
    }

    @Test
    void aRightTrimThatCannotUnlearnLetsTheVeLeadByOneStepOnly() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(22, (c, rpm, load) -> 0.90, 0.3);
        dyno.closedLoop = true;
        dyno.learning = false;
        dyno.trims = new double[][][]{VeAutotuneTestModel.trims(-0.10), VeAutotuneTestModel.trims(-0.10)};
        VeLiveDyno.Scenario mid = VeLiveDyno.hold(MID_ROW, MID_COL);
        dyno.run(mid, 5);
        dyno.startLive();
        double margin = runChecked(dyno, mid, 60, MID_ROW, MID_COL, 0.05);
        assertTrue(margin >= -1e-9, "a write below the floor: " + margin);
        for (int c = 0; c < 2; c++) {
            List<Double> values = dyno.history()[c][MID_ROW][MID_COL];
            String where = "cylinder " + c + ": " + values;
            // One leaner step of 5 %, then held by the trim for the rest of the session.
            assertEquals(values.get(0) * 0.95, values.get(values.size() - 1), 0.1 + 1e-9, where);
            VeCellProposal cell = dyno.session.proposal(c, MID_ROW, MID_COL);
            assertEquals(VeCellProposal.TrimHold.HELD, cell.trimHold, where);
            assertFalse(cell.trimLearns, where);
            assertEquals(-0.10, cell.holdingTrim, 1e-9, where);
        }
        // What the cell says: held by the trim, and that with learning off it will not move by itself.
        VeTableCells cells = VeTestCells.of(dyno.session, VeOldLimits.LIMITS);
        assertEquals("Held: the ECU's trim already takes 10 % out here. The ECU does not give this trim back by itself "
            + "here, so the VE stays up to 5 % ahead of the trim (2 % at high load) until the trims are moved with the "
            + "engine stopped.",
            cells.sentence(0, MID_ROW, MID_COL));
        assertTrue(cells.numbers(0, MID_ROW, MID_COL).contains("; ECU trim -10.0 % stays"),
            cells.numbers(0, MID_ROW, MID_COL));
        VeCockpit.CellStatus status = VeCockpit.cellStatus(cells.source(), 0, MID_ROW, MID_COL);
        // The box says the trim and that only Move trims frees the cell, as the ECU does not learn here.
        assertEquals("Trim -10 % holds it - Move trims", status.text);
        assertFalse(VeCockpit.changes(dyno.session.proposal(0, MID_ROW, MID_COL)), "not counted as changing");
        assertEquals(1, dyno.session.heldByTrim(0));
    }

    /**
     * A leaner step limit of 0 at high load takes no fuel out there, whatever the trim (the step limit, not the
     * floor).
     */
    @Test
    void aZeroLeanerStepLimitTakesNoFuelOutAtHighLoad() throws IniParsingException {
        double[] percent = new double[VeLimits.Setting.values().length];
        for (VeLimits.Setting setting : VeLimits.Setting.values()) {
            percent[setting.ordinal()] = VeOldLimits.LIMITS.percent(setting);
        }
        percent[VeLimits.Setting.STEP_LEANER_HIGH_LOAD.ordinal()] = 0;
        VeLiveDyno dyno = new VeLiveDyno(23, (c, rpm, load) -> 0.90, 0.3);
        dyno.limit(new VeLimits(percent, VeLimits.DEFAULT_HIGH_LOAD_KPA, Double.NaN, null));
        dyno.closedLoop = true;
        dyno.learning = false;
        dyno.trims = new double[][][]{VeAutotuneTestModel.trims(-0.10), VeAutotuneTestModel.trims(-0.10)};
        VeLiveDyno.Scenario high = VeLiveDyno.hold(3, MID_COL);
        dyno.run(high, 5);
        dyno.startLive();
        dyno.run(high, 40);
        for (int c = 0; c < 2; c++) {
            assertEquals(1, dyno.history()[c][3][MID_COL].size(), "cylinder " + c);
        }
    }

    /**
     * The strict floor (allowance 0) in the session, with the step limit still 5 %: under a right -10 % trim that
     * cannot unlearn the floor blocks every leaner write, so the cell keeps its VE and says it is held by the trim.
     */
    @Test
    void theStrictFloorWritesNothingLeanerUnderARightTrim() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(23, (c, rpm, load) -> 0.90, 0.3);
        dyno.closedLoop = true;
        dyno.learning = false;
        dyno.trims = new double[][][]{VeAutotuneTestModel.trims(-0.10), VeAutotuneTestModel.trims(-0.10)};
        VeLiveDyno.Scenario mid = VeLiveDyno.hold(MID_ROW, MID_COL);
        dyno.run(mid, 5);
        dyno.startLive();
        dyno.session.allowanceForUnitTest = 0;
        double margin = runChecked(dyno, mid, 40, MID_ROW, MID_COL, 0);
        assertTrue(margin == Double.POSITIVE_INFINITY, "a leaner value was written: " + margin);
        for (int c = 0; c < 2; c++) {
            List<Double> values = dyno.history()[c][MID_ROW][MID_COL];
            assertEquals(1, values.size(), "cylinder " + c + ": " + values);
            VeCellProposal cell = dyno.session.proposal(c, MID_ROW, MID_COL);
            assertEquals(VeCellProposal.TrimHold.HELD, cell.trimHold, "cylinder " + c);
            assertEquals(cell.oldVe, cell.newVe, 1e-9);
            // The step limit alone would have taken 5 % out: the floor is what holds it.
            VeCellProposal unfloored = dyno.tunes.get(c).proposal(MID_ROW, MID_COL, 0, false, false,
                VeOldLimits.LIMITS);
            assertTrue(unfloored.newVe < unfloored.oldVe, unfloored.newVe + " " + unfloored.oldVe);
        }
    }

    /**
     * Learning on, but the ECU never gives a trim back in the top load row and the top RPM column (the firmware's
     * learning hole in their upper half): a cell held there says it stays one step ahead; elsewhere it follows.
     */
    @Test
    void aHeldCellTheEcuCannotLearnSaysItStays() throws IniParsingException {
        int top = LOAD_BINS_KPA.length - 1;
        VeLiveDyno dyno = new VeLiveDyno(31, (c, rpm, load) -> 0.90, 0.3);
        dyno.trims = new double[][][]{VeAutotuneTestModel.trims(-0.10), VeAutotuneTestModel.trims(-0.10)};
        dyno.closedLoop = true;
        dyno.learning = true;
        VeLiveDyno.Scenario mid = VeLiveDyno.hold(MID_ROW, MID_COL);
        dyno.run(mid, 2);
        dyno.startLive();
        dyno.run(mid, 2);
        assertTrue(dyno.session.ecuRelearns(0, MID_ROW, MID_COL));
        assertFalse(dyno.session.ecuRelearns(0, top, MID_COL), "the top load row");
        assertFalse(dyno.session.ecuRelearns(0, MID_ROW, RPM_BINS.length - 1), "the top RPM column");
        VeCellProposal held = new VeCellProposal(VeCellProposal.Status.UPDATED, 0.95, 0, 10, 5, 0, -5, 50, 47.5)
            .heldByTrim(VeCellProposal.TrimHold.HELD, 50, -0.10, dyno.session.ecuRelearns(0, top, MID_COL));
        assertEquals("Held: the ECU's trim already takes 10 % out here. The ECU does not give this trim back by "
            + "itself here, so the VE stays up to 5 % ahead of the trim (2 % at high load) until the trims are moved "
            + "with the engine stopped.",
            VeTableCells.held(held));
    }

    /**
     * No trim, but the tune's temperature correction below 1 already takes fuel out: the floor holds the cell, and it
     * is said as held by the correction, not by an ECU trim.
     */
    @Test
    void aCellHeldByTheTemperatureCorrectionAloneIsNotBlamedOnATrim() throws IniParsingException {
        // C 0.9 and a true VE 3 % below the table's: F 0.97, the floor 0.97 x 0.95 / 0.9 = 1.02 x the old VE.
        VeLiveDyno dyno = new VeLiveDyno(32, (c, rpm, load) -> 0.97, 0.3);
        dyno.trims = new double[][][]{VeAutotuneTestModel.trims(0), VeAutotuneTestModel.trims(0)};
        dyno.enrichment = 0.90;
        VeLiveDyno.Scenario mid = VeLiveDyno.hold(MID_ROW, MID_COL);
        dyno.run(mid, 2);
        dyno.startLive();
        dyno.run(mid, 40);
        VeCellProposal cell = dyno.session.proposal(0, MID_ROW, MID_COL);
        assertEquals(VeCellProposal.TrimHold.HELD, cell.trimHold, dyno.history()[0][MID_ROW][MID_COL].toString());
        assertFalse(cell.heldByTrim());
        assertEquals(1, dyno.history()[0][MID_ROW][MID_COL].size(), "nothing taken out");
        VeTableCells cells = VeTestCells.of(dyno.session, VeOldLimits.LIMITS);
        assertEquals("Held: the tune's temperature corrections already take fuel out here. Live tuning takes no "
            + "more out.", cells.sentence(0, MID_ROW, MID_COL));
        assertEquals(VeCockpit.HELD_BY_CORRECTION, VeCockpit.cellStatus(cells.source(), 0, MID_ROW, MID_COL).text);
        assertEquals(0, dyno.session.heldByTrim(0));
        assertTrue(dyno.session.summary().get(0).contains("held by the temperature corrections"),
            dyno.session.summary().get(0));
        assertFalse(dyno.session.summary().get(0).contains("held by the ECU's trims"), dyno.session.summary().get(0));
    }

    /**
     * The Start window with learned trims says what happens to them, whether the ECU learns them or not; before a
     * session on this connection it says what to do about trims learned on the road, after one to leave them; with
     * trims that could not be read it says that only fuel is added until they are.
     */
    @Test
    void theStartWindowSaysWhetherHeldCellsFollow() {
        String learns = VeLiveWindow.text(VeOldLimits.LIMITS, "from 75 kPa", true, false, true, false);
        String stuck = VeLiveWindow.text(VeOldLimits.LIMITS, "from 75 kPa", true, false, false, false);
        assertTrue(learns.contains(VeLiveWindow.TRIMS_FOLLOW), learns);
        assertTrue(learns.contains("closed throttle (engine braking)"), learns);
        assertFalse(learns.contains("overrun"), learns);
        // TRIMS_STAY says it; the paragraph that repeats it is left out.
        assertFalse(learns.contains("The ECU keeps learning trims during the session"), learns);
        assertTrue(stuck.contains(VeLiveWindow.TRIMS_STUCK), stuck);
        assertFalse(stuck.contains("give the trim back"), stuck);
        assertTrue(stuck.contains(VeLiveWindow.TRIMS_ROAD), stuck);
        assertTrue(VeLiveWindow.TRIMS_ROAD.startsWith("If these trims were learned on the road"));
        String after = VeLiveWindow.text(VeOldLimits.LIMITS, "from 75 kPa", VeLiveWindow.Trims.LEARNED, true, false,
            true, false, "");
        assertFalse(after.contains(VeLiveWindow.TRIMS_ROAD), after);
        assertTrue(after.contains(VeLiveWindow.TRIMS_STAY + " " + VeLiveWindow.TRIMS_FOLLOW + " "
            + VeLiveWindow.TRIMS_LEAVE), after);
        String unread = VeLiveWindow.text(VeOldLimits.LIMITS, "from 75 kPa", VeLiveWindow.Trims.UNREAD, false, false,
            true, false, "");
        assertEquals(VeLiveWindow.TRIMS_UNREAD + " " + VeLiveWindow.TRIMS_FOLLOW, unread.split("\n\n")[1], unread);
        String none = VeLiveWindow.text(VeOldLimits.LIMITS, "from 75 kPa", VeLiveWindow.Trims.NONE, false, false,
            true, false, "");
        assertTrue(none.contains("The ECU keeps learning trims during the session"), none);
        // Turning closed loop off would leave held cells held: the window does not suggest it, and with "Suspend
        // corrections after VE edits" off it says what is true and advises no setting either way.
        String closedLoop = VeLiveWindow.text(VeOldLimits.LIMITS, "from 75 kPa", true, false, true, true);
        assertTrue(closedLoop.contains(VeLiveWindow.CLOSED_LOOP_ON), closedLoop);
        assertFalse(closedLoop.contains("Turn that setting"), closedLoop);
        assertFalse(closedLoop.contains("overshoot"), closedLoop);
        // The ECU holds it off by itself with that setting on: the window never says to turn it off in the tune.
        assertFalse(closedLoop.replace(VeLiveWindow.CLOSED_LOOP_ON, "").contains("closed loop off"), closedLoop);
    }

    @Test
    void aWrongTrimThatCannotUnlearnTakesNoFuelOutAndRicherWritesGoOn() throws IniParsingException {
        // Rear: VE right under a wrong -10 % trim. Front: VE 5 % low under the same trim.
        VeLiveDyno dyno = new VeLiveDyno(24, (c, rpm, load) -> c == 0 ? 1.0 : 1.05, 0.3);
        dyno.closedLoop = true;
        dyno.learning = false;
        dyno.trims = new double[][][]{VeAutotuneTestModel.trims(-0.10), VeAutotuneTestModel.trims(-0.10)};
        VeLiveDyno.Scenario mid = VeLiveDyno.hold(MID_ROW, MID_COL);
        dyno.run(mid, 5);
        dyno.startLive();
        dyno.run(mid, 60);
        List<Double> rear = dyno.history()[0][MID_ROW][MID_COL];
        for (int i = 1; i < rear.size(); i++) {
            assertTrue(rear.get(i) >= rear.get(i - 1), "fuel taken out: " + rear);
        }
        assertEquals(0, dyno.cellError(1, MID_ROW, MID_COL), 0.01, dyno.history()[1][MID_ROW][MID_COL].toString());
    }

    @Test
    void aRightTrimTheEcuUnlearnsIsFollowedOneStepBehind() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(25, (c, rpm, load) -> 0.80, 0.3);
        dyno.closedLoop = true;
        dyno.learning = true;
        dyno.trims = new double[][][]{VeAutotuneTestModel.trims(-0.20), VeAutotuneTestModel.trims(-0.20)};
        VeLiveDyno.Scenario mid = VeLiveDyno.hold(MID_ROW, MID_COL);
        dyno.run(mid, 5);
        double worst = Double.POSITIVE_INFINITY;
        for (int session = 0; session < 3; session++) {
            dyno.startLive();
            worst = Math.min(worst, runChecked(dyno, mid, 60, MID_ROW, MID_COL, 0.05));
            dyno.writer.stop("Stopped.");
            dyno.run(mid, 2);
        }
        assertTrue(worst >= -1e-9, "a write below the floor: " + worst);
        assertEquals("Held: the ECU's trim already takes 5 % out here. The VE follows as the ECU gives it back.",
            VeTableCells.held(new VeCellProposal(VeCellProposal.Status.UPDATED, 0.95, 0, 10, 5, 0, -5, 50, 47.5)
                .heldByTrim(VeCellProposal.TrimHold.HELD, 50, -0.05, true)));
        for (int c = 0; c < 2; c++) {
            String where = "cylinder " + c + ": " + dyno.history()[c][MID_ROW][MID_COL] + " trim "
                + dyno.trims[c][MID_ROW][MID_COL];
            assertEquals(0, dyno.cellError(c, MID_ROW, MID_COL), 0.015, where);
            assertEquals(0, dyno.trims[c][MID_ROW][MID_COL], 0.01, where);
        }
    }

    @Test
    void aPositiveTrimWithTheVeLowRaisesTheVeAtOnce() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(26, (c, rpm, load) -> 1.04, 0.3);
        dyno.closedLoop = true;
        dyno.learning = false;
        dyno.trims = new double[][][]{VeAutotuneTestModel.trims(0.04), VeAutotuneTestModel.trims(0.04)};
        VeLiveDyno.Scenario mid = VeLiveDyno.hold(MID_ROW, MID_COL);
        dyno.run(mid, 5);
        dyno.startLive();
        dyno.run(mid, 15);
        for (int c = 0; c < 2; c++) {
            List<Double> values = dyno.history()[c][MID_ROW][MID_COL];
            // F = lambda / target x STFT x (1 + trim) = 1 x 1 x 1.04: the need is +4 %, not 0.
            assertEquals(values.get(0) * 1.04, values.get(1), 0.1 + 1e-9, "cylinder " + c + ": " + values);
        }
    }

    @Test
    void aFailedTrimReadStopsLeanerWritesOfItsTableOnly() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(27, (c, rpm, load) -> 0.92, 0.3);
        dyno.trims = new double[][][]{VeAutotuneTestModel.trims(0), VeAutotuneTestModel.trims(0)};
        dyno.trimReadFails[0] = true;
        VeLiveDyno.Scenario mid = VeLiveDyno.hold(MID_ROW, MID_COL);
        dyno.run(mid, 2);
        dyno.startLive();
        dyno.run(mid, 30);
        assertEquals(1, dyno.history()[0][MID_ROW][MID_COL].size(), "no fuel taken out without the rear's trims");
        assertTrue(dyno.history()[1][MID_ROW][MID_COL].size() > 1, "the front takes fuel out");
        assertTrue(dyno.session.trimsUnreadSeconds(0) >= 25, "said: " + dyno.session.trimsUnreadSeconds(0));
        assertTrue(Double.isNaN(dyno.session.trimsUnreadSeconds(1)));
        assertEquals(VeCellProposal.TrimHold.UNREAD, dyno.session.proposal(0, MID_ROW, MID_COL).trimHold);
        // Only the rear's trims are unread: the line names it, and the read failed, so it says the ECU did not answer.
        String line = VeAutotunePane.trimsUnread(dyno.session, true);
        assertTrue(line.matches("Rear: trims not read for \\d+ s \\(the ECU did not answer in time\\): fuel is only "
            + "added, none taken out\\."), line);
        // Put off for writes that add fuel, the same gap says so and does not blame the ECU.
        String putOff = VeAutotunePane.trimsUnread(dyno.session, false);
        assertTrue(putOff.matches("Rear: trims not read for \\d+ s while fuel is added: none is taken out until they "
            + "are\\."), putOff);
        VeTableCells cells = VeTestCells.of(dyno.session, VeOldLimits.LIMITS);
        assertTrue(cells.sentence(0, MID_ROW, MID_COL).contains("but no fuel is taken out until the ECU's learned "
            + "trims are read"), cells.sentence(0, MID_ROW, MID_COL));
        assertEquals(VeCockpit.TRIMS_UNREAD, VeCockpit.cellStatus(cells.source(), 0, MID_ROW, MID_COL).text);
        // A good read lets the rear follow.
        dyno.trimReadFails[0] = false;
        dyno.run(mid, 10);
        assertTrue(dyno.history()[0][MID_ROW][MID_COL].size() > 1);
        assertTrue(Double.isNaN(dyno.session.trimsUnreadSeconds(0)));
        assertNull(VeAutotunePane.trimsUnread(dyno.session, true));
    }

    /**
     * Trim reads that come back, but later than a leaner write may count on them (a slow link): no leaner write goes
     * out, the line says the trims are not read and the cell waits, instead of showing a change that never comes.
     */
    @Test
    void lateTrimReadsTakeNoFuelOutAndAreSaid() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(30, (c, rpm, load) -> 0.92, 0.3);
        dyno.trims = new double[][][]{VeAutotuneTestModel.trims(0), VeAutotuneTestModel.trims(0)};
        dyno.trimReadLag = 2;
        VeLiveDyno.Scenario mid = VeLiveDyno.hold(MID_ROW, MID_COL);
        dyno.run(mid, 2);
        dyno.startLive();
        dyno.run(mid, 30);
        for (int c = 0; c < 2; c++) {
            assertEquals(1, dyno.history()[c][MID_ROW][MID_COL].size(), "cylinder " + c);
            assertTrue(dyno.session.trimsUnreadSeconds(c) >= 25, "said: " + dyno.session.trimsUnreadSeconds(c));
            assertEquals(VeCellProposal.TrimHold.UNREAD, dyno.session.proposal(c, MID_ROW, MID_COL).trimHold);
        }
        assertNotNull(VeAutotunePane.trimsUnread(dyno.session, true));
        // Reads that come in time let the cells follow.
        dyno.trimReadLag = 0;
        dyno.run(mid, 10);
        assertTrue(dyno.history()[0][MID_ROW][MID_COL].size() > 1);
        assertNull(VeAutotunePane.trimsUnread(dyno.session, true));
    }

    @Test
    void addingFuelNeverWaitsForATrimRead() throws IniParsingException {
        List<Double>[][][] with = null;
        for (boolean fails : new boolean[]{false, true}) {
            VeLiveDyno dyno = new VeLiveDyno(28, (c, rpm, load) -> 1.08, 0.3);
            dyno.trims = new double[][][]{VeAutotuneTestModel.trims(-0.03), VeAutotuneTestModel.trims(0.02)};
            dyno.trimReadFails[0] = fails;
            dyno.trimReadFails[1] = fails;
            if (fails) {
                dyno.trimReadSeconds = 1e9;
            }
            dyno.run(VeLiveDyno.hold(MID_ROW, MID_COL), 2);
            dyno.startLive();
            dyno.run(VeLiveDyno.hold(MID_ROW, MID_COL), 20);
            dyno.run(VeLiveDyno.hold(1, 3), 20);
            if (with == null) {
                with = dyno.history();
                assertTrue(with[0][MID_ROW][MID_COL].size() > 1);
            } else {
                for (int c = 0; c < 2; c++) {
                    for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
                        for (int col = 0; col < RPM_BINS.length; col++) {
                            assertEquals(with[c][row][col], dyno.history()[c][row][col], c + " " + row + "/" + col);
                        }
                    }
                }
            }
        }
    }

    @Test
    void sessionLimitsCountOnTheVeAtStart() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(29, (c, rpm, load) -> 1.30, 0.3);
        dyno.trims = new double[][][]{VeAutotuneTestModel.trims(0.10), VeAutotuneTestModel.trims(0.10)};
        VeLiveDyno.Scenario mid = VeLiveDyno.hold(MID_ROW, MID_COL);
        dyno.run(mid, 2);
        dyno.startLive();
        dyno.run(mid, 20);
        // The ECU's trim drops mid-session: the limit stays 15 % on the VE at Start, not on VE x (1 + trim).
        dyno.trims = new double[][][]{VeAutotuneTestModel.trims(0), VeAutotuneTestModel.trims(0)};
        dyno.run(mid, 20);
        for (int c = 0; c < 2; c++) {
            List<Double> values = dyno.history()[c][MID_ROW][MID_COL];
            double top = values.get(0) * (1 + VeOldLimits.LIMITS.maxSessionUp(false));
            assertEquals(Math.floor(top * 10 + 1e-9) / 10, values.get(values.size() - 1), 1e-9, values.toString());
            assertEquals(VeCellProposal.Status.SESSION_LIMIT, dyno.session.proposal(c, MID_ROW, MID_COL).status);
        }
    }

    /**
     * [tag:ve_trim_floor] A live trim read goes in pieces and asks before each whether an upload waits: once one does,
     * no further piece is read, so the upload waits for at most the piece on the link.
     */
    @Test
    void aLiveTrimReadStopsBetweenItsPiecesOnceAnUploadWaits() {
        List<Integer> asked = new java.util.ArrayList<>();
        boolean[] waits = {false};
        VeLtftTrims.PieceReader reader = (offset, size) -> {
            asked.add(offset);
            // An upload becomes due while the first piece is on the link.
            waits[0] = true;
            return new byte[size];
        };
        assertSame(VeLtftTrims.GAVE_WAY_BYTES, VeLtftTrims.readGivingWay(reader, 100, 1000, 256, () -> waits[0]));
        assertEquals(java.util.Collections.singletonList(100), asked);
        // Without an upload every piece is read, each at most the piece size.
        asked.clear();
        waits[0] = false;
        VeLtftTrims.PieceReader quiet = (offset, size) -> {
            asked.add(size);
            return new byte[size];
        };
        assertEquals(1000, VeLtftTrims.readGivingWay(quiet, 100, 1000, 256, () -> false).length);
        assertEquals(java.util.Arrays.asList(256, 256, 256, 232), asked);
        // A failed piece fails the read.
        assertNull(VeLtftTrims.readGivingWay((offset, size) -> null, 0, 10, 4, () -> false));
    }

    /**
     * [tag:ve_trim_floor] A leaner write counts only on a trim read asked for strictly after it became due: a read of
     * the same tick may have gone out before the frames that made the cell due, so it does not let the write go; a
     * later one does.
     */
    @Test
    void aTrimReadOfTheTickTheWriteBecameDueDoesNotLetItGo() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(33, (c, rpm, load) -> 0.92, 0.3);
        dyno.trims = new double[][][]{VeAutotuneTestModel.trims(0), VeAutotuneTestModel.trims(0)};
        VeLiveDyno.Scenario mid = VeLiveDyno.hold(MID_ROW, MID_COL);
        dyno.run(mid, 2);
        // The dyno reads the trims once at Start; from then on only this test does.
        dyno.trimReadSeconds = 1e9;
        dyno.startLive();
        for (int i = 0; i < 4000 && !dyno.session.wantsTrims(0); i++) {
            dyno.run(mid, 0.01);
        }
        double due = dyno.session.trimWantedSinceForUnitTest(0);
        assertFalse(Double.isNaN(due), "a leaner write waits for the trims");
        int written = dyno.history()[0][MID_ROW][MID_COL].size();
        dyno.session.trimsRead(0, dyno.trims[0], due, false);
        dyno.run(mid, 1);
        assertEquals(written, dyno.history()[0][MID_ROW][MID_COL].size(), "a read of the same tick lets nothing go");
        dyno.session.trimsRead(0, dyno.trims[0], dyno.time - 0.05, false);
        dyno.run(mid, 1);
        assertTrue(dyno.history()[0][MID_ROW][MID_COL].size() > written, "a later read lets the write go");
    }
}
