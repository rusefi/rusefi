package com.rusefi.ui.widgets.tune;

import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.LOAD_BINS_KPA;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.RPM_BINS;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_autotune_step_limits] The default change limits are TunerStudio's: a cell may move at most 50 % from its
 * fuel at Start, richer or leaner, at any load, and one update may make all of that. Limits stored before, which were
 * the old defaults (5, 2, 15, 6, 15, 30) and carry no marker, read as never chosen; any other stored set is kept.
 * The trim floor ([tag:ve_trim_floor]) keeps its own step of 5 % (2 % in high-load rows). Made-up axes and frames.
 */
class VeTunerStudioLimitsTest {
    /** A mid-load cell: 70 kPa, 3000 RPM, below high load. */
    private static final int MID_ROW = 2;
    private static final int MID_COL = 2;
    /** A high-load cell: 90 kPa, 3000 RPM. */
    private static final int HIGH_ROW = 3;
    /** TunerStudio's limits, written out: six times 50 %. */
    private static final double[] FIFTY = {50, 50, 50, 50, 50, 50};
    private static final VeLimits TS = VeLimits.DEFAULTS.withPercents(FIFTY).withDoneWithin(VeOldLimits.BAND);
    /**
     * The default limits with the leave-alone band these dyno tests were written with ({@link VeOldLimits#BAND}): they
     * are about the change limits, and their final checks must not depend on the band.
     */
    private static final VeLimits DYNO = VeLimits.DEFAULTS.withDoneWithin(VeOldLimits.BAND);

    @Test
    void theDefaultsAreSixTimesFiftyPercentAndAValidSet() {
        assertArrayEquals(FIFTY, VeLimits.DEFAULTS.percents(), 0);
        assertTrue(VeLimits.valid(FIFTY));
        for (String problem : VeLimits.problems(FIFTY)) {
            assertNull(problem);
        }
        for (VeLimits.Setting setting : VeLimits.Setting.values()) {
            assertTrue(setting.allows(50), setting.label);
            assertEquals(50, setting.defaultPercent, 0, setting.label);
        }
        assertEquals("+50 % / -50 % per update", VeLimits.DEFAULTS.stepText());
        assertEquals("+50 % / -50 % per session", VeLimits.DEFAULTS.sessionText());
        // The high load start stays as it was; the leave-alone band is the owner's 2 %.
        assertEquals(75, VeLimits.DEFAULTS.highLoadKpa, 0);
        assertEquals(2, VeLimits.DEFAULTS.doneWithinPercent, 1e-12);
    }

    /** A dyno with the default limits, its true VE this share of the ECU's everywhere. */
    private static VeLiveDyno dyno(long seed, double ratio) throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> ratio, 0.3);
        dyno.limit(DYNO);
        return dyno;
    }

    /** The first change sent for the cell per table, after Start; null where none came. */
    private static VeLiveSession.Change[] firstChange(VeLiveDyno dyno, VeLiveDyno.Scenario where, double seconds,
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
                if (change.row == row && change.col == col && first[change.table] == null) {
                    first[change.table] = change;
                }
            }
        }
        return first;
    }

    /**
     * A cell 21 % rich with full data: its whole need goes out in one leaner write, and the session does not stop it
     * at 15 % (with the old defaults: 5 % per update, at most 15 % per session).
     */
    @Test
    void aCellTwentyOnePercentRichGetsItsWholeNeedInOneWrite() throws IniParsingException {
        wholeNeedInOneWrite(MID_ROW, 61);
    }

    /** The same at high load (with the old defaults: 2 % per update, at most 6 % per session). */
    @Test
    void atHighLoadTooACellTwentyOnePercentRichGetsItsWholeNeedInOneWrite() throws IniParsingException {
        wholeNeedInOneWrite(HIGH_ROW, 62);
    }

    private static void wholeNeedInOneWrite(int row, long seed) throws IniParsingException {
        VeLiveDyno dyno = dyno(seed, 0.79);
        VeLiveDyno.Scenario hold = VeLiveDyno.hold(row, MID_COL);
        dyno.run(hold, 5);
        dyno.startLive();
        assertEquals(row == HIGH_ROW, dyno.session.highLoad(0, row));
        VeLiveSession.Change[] first = firstChange(dyno, hold, 15, row, MID_COL);
        dyno.run(hold, 30);
        for (int c = 0; c < 2; c++) {
            List<Double> values = dyno.history()[c][row][MID_COL];
            String where = "cylinder " + c + ": " + values + ", " + dyno.session.proposal(c, row, MID_COL).status;
            assertNotNull(first[c], "no write: " + where);
            assertTrue(first[c].newVe < first[c].oldVe, where);
            assertEquals(first[c].factor * first[c].oldVe, first[c].newVe, 0.1, where + ": the whole need at once");
            double truth = dyno.trueVe(c, RPM_BINS[MID_COL], LOAD_BINS_KPA[row]);
            double start = values.get(0);
            assertTrue(values.get(values.size() - 1) < start * 0.85 - 0.5, where + ": not stopped at 15 %");
            assertEquals(0, values.get(values.size() - 1) / truth - 1, 0.02, where);
            assertNotEquals(VeCellProposal.Status.SESSION_LIMIT, dyno.session.proposal(c, row, MID_COL).status, where);
        }
    }

    /**
     * A cell whose true VE is 60 % above its Start value: one update adds up to 50 %, and the session stops it at
     * 50 % above its Start value, with the session limit's words. (A single reading measures at most
     * {@link VeCellStatistics#FACTOR_MAX}, so the truth moves in two steps: 30 % first, then 60 %.)
     */
    @Test
    void aCellThatNeedsSixtyPercentStopsAtFiftyPercentFromItsStartValue() throws IniParsingException {
        double[] truth = {1.3};
        VeLiveDyno dyno = new VeLiveDyno(63, (c, rpm, load) -> truth[0], 0.3);
        dyno.limit(DYNO);
        VeLiveDyno.Scenario hold = VeLiveDyno.hold(MID_ROW, MID_COL);
        dyno.run(hold, 5);
        dyno.startLive();
        dyno.run(hold, 20);
        truth[0] = 1.6;
        dyno.run(hold, 30);
        for (int c = 0; c < 2; c++) {
            List<Double> values = dyno.history()[c][MID_ROW][MID_COL];
            VeCellProposal cell = dyno.session.proposal(c, MID_ROW, MID_COL);
            String where = "cylinder " + c + ": " + values + ", " + cell.status;
            double start = values.get(0);
            assertTrue(values.size() >= 3, where);
            assertEquals(start * 1.3, values.get(1), 0.6, where + ": the first need at once");
            assertEquals(start * 1.5, values.get(values.size() - 1), 0.1, where);
            assertEquals(VeCellProposal.Status.SESSION_LIMIT, cell.status, where);
        }
        VeTableCells cells = VeTestCells.of(dyno.session, DYNO);
        String sentence = cells.sentence(0, MID_ROW, MID_COL);
        assertTrue(sentence.endsWith(" % lean - Stop, then press Start again to go further. First check what else reads "
            + "lean: spark (plugs, coils), an exhaust leak, injectors at full duty, low fuel pressure, or the wideband "
            + "itself. Live tuning moves a cell's fuel at most +50 % / -50 % per session."),
            sentence);
    }

    private static void storeSix(Node node, double... values) {
        for (VeLimits.Setting setting : VeLimits.Setting.values()) {
            node.setProperty(setting.key, Double.toString(values[setting.ordinal()]));
        }
    }

    @Test
    void nothingStoredGivesTheNewDefaults() {
        Node node = new Node();
        assertArrayEquals(FIFTY, VeLimits.load(node).percents(), 0);
        assertFalse(VeLimits.damaged(node));
    }

    /** The six old defaults, stored without the marker, as every save wrote them before: never chosen. */
    @Test
    void theSixOldDefaultsWithoutTheMarkerReadAsNeverChosen() {
        Node node = new Node();
        storeSix(node, 5, 2, 15, 6, 15, 30);
        node.setProperty(VeLimits.HIGH_LOAD_KPA_KEY, "62.5");
        node.setProperty(VeLimits.DONE_WITHIN_KEY, "1.5");
        VeLimits read = VeLimits.load(node);
        assertArrayEquals(FIFTY, read.percents(), 0);
        assertFalse(VeLimits.damaged(node), "a set read as never chosen is not damaged");
        // The high-load start and the done tolerance are the user's, as before.
        assertEquals(62.5, read.highLoadKpa, 0);
        assertEquals(1.5, read.doneWithinPercent, 0);
        // Saved again, the set carries the marker: the same numbers stored again by the user are then kept.
        Node again = new Node();
        read.withPercents(new double[]{5, 2, 15, 6, 15, 30}).save(again);
        assertArrayEquals(new double[]{5, 2, 15, 6, 15, 30}, VeLimits.load(again).percents(), 0);
        assertFalse(VeLimits.damaged(again));
    }

    @Test
    void aStoredSetThatDiffersInOneValueIsKeptExactly() {
        Node node = new Node();
        storeSix(node, 5, 2, 20, 6, 15, 30);
        assertArrayEquals(new double[]{5, 2, 20, 6, 15, 30}, VeLimits.load(node).percents(), 0);
        assertFalse(VeLimits.damaged(node));
    }

    @Test
    void theOldDefaultsSavedByTodaysCodeAreKeptExactly() {
        Node node = VeOldLimits.node();
        assertEquals(VeOldLimits.LIMITS, VeLimits.load(node));
        assertFalse(VeLimits.damaged(node));
    }

    @Test
    void aPerUpdateValueOfFortyLoads() {
        Node node = new Node();
        VeLimits forty = VeLimits.DEFAULTS.withPercents(new double[]{40, 40, 50, 50, 40, 50});
        forty.save(node);
        assertEquals(forty, VeLimits.load(node));
        assertFalse(VeLimits.damaged(node));
        assertNull(VeLimits.problems(forty.percents())[VeLimits.Setting.STEP.ordinal()]);
        assertEquals("Enter 0.5 to 50 %.", VeLimits.problems(new double[]{51, 2, 50, 6, 51, 50})[0]);
    }

    /** The first leaner write of a cell held with these limits and a uniform trim, read from the table or applied. */
    private static VeLiveSession.Change[] firstLeaner(VeLimits limits, boolean otherLoad, int row, double ratio,
                                                      double trim, long seed) throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> ratio, 0.3);
        dyno.limit(limits);
        dyno.trims = new double[][][]{VeAutotuneTestModel.trims(trim), VeAutotuneTestModel.trims(trim)};
        dyno.trimsOnOtherLoad = otherLoad;
        VeLiveDyno.Scenario hold = VeLiveDyno.hold(row, MID_COL);
        dyno.run(hold, 5);
        dyno.startLive();
        VeLiveSession.Change[] first = firstChange(dyno, hold, 25, row, MID_COL);
        for (int c = 0; c < 2; c++) {
            assertNotNull(first[c], "no write in cylinder " + c + " with " + limits + ": "
                + dyno.history()[c][row][MID_COL] + ", " + dyno.session.proposal(c, row, MID_COL).trimHold);
            assertTrue(first[c].newVe < first[c].oldVe, "cylinder " + c);
        }
        return first;
    }

    private static void sameCut(boolean otherLoad, int row, double ratio, double trim, long seed)
            throws IniParsingException {
        VeLiveSession.Change[] old = firstLeaner(VeOldLimits.LIMITS, otherLoad, row, ratio, trim, seed);
        VeLiveSession.Change[] ts = firstLeaner(TS, otherLoad, row, ratio, trim, seed);
        for (int c = 0; c < 2; c++) {
            String where = "cylinder " + c + (otherLoad ? ", applied trim " : ", table read ") + trim + ": old "
                + old[c].oldVe + " -> " + old[c].newVe + ", now " + ts[c].oldVe + " -> " + ts[c].newVe;
            assertEquals(old[c].oldVe, ts[c].oldVe, 1e-9, where);
            assertEquals(old[c].newVe, ts[c].newVe, 1e-9, where);
            assertTrue(old[c].newVe > old[c].factor * old[c].oldVe + 0.2, where + ": the floor binds");
        }
    }

    /** -8 %, a cell 4 % rich: cut at the same floor with TunerStudio's limits as with the old ones. */
    @Test
    void theFloorCutsAtTheSameValueWithATableRead() throws IniParsingException {
        sameCut(false, MID_ROW, 0.96, -0.08, 71);
    }

    @Test
    void theFloorCutsAtTheSameValueWithTheAppliedTrim() throws IniParsingException {
        sameCut(true, MID_ROW, 0.96, -0.08, 72);
    }

    /** A high-load row, -3.1 %, a cell 2.5 % rich: the floor's own step there is 2 %. */
    @Test
    void atHighLoadTheFloorCutsAtTheSameValue() throws IniParsingException {
        sameCut(false, HIGH_ROW, 0.975, -0.031, 73);
        sameCut(true, HIGH_ROW, 0.975, -0.031, 74);
    }

    @Test
    void theFloorsAllowanceIsTheSmallerOfTheRowsLeanerStepAndItsOwn() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(75, (c, rpm, load) -> 0.96, 0.3);
        dyno.limit(TS);
        dyno.startLive();
        assertEquals(0.05, dyno.session.allowance(0, MID_ROW), 1e-12);
        assertEquals(0.02, dyno.session.allowance(0, HIGH_ROW), 1e-12);
        VeLiveDyno careful = new VeLiveDyno(76, (c, rpm, load) -> 0.96, 0.3);
        careful.limit(DYNO.withPercents(new double[]{1, 1, 50, 50, 50, 50}));
        careful.startLive();
        assertEquals(0.01, careful.session.allowance(0, MID_ROW), 1e-12);
        assertEquals(0.01, careful.session.allowance(0, HIGH_ROW), 1e-12);
        VeLiveDyno old = new VeLiveDyno(77, (c, rpm, load) -> 0.96, 0.3);
        old.limit(VeOldLimits.LIMITS);
        old.startLive();
        assertEquals(0.05, old.session.allowance(0, MID_ROW), 1e-12);
        assertEquals(0.02, old.session.allowance(0, HIGH_ROW), 1e-12);
        // The high-load row's own leaner step counts there, not the step of the other rows.
        VeLiveDyno highOnly = new VeLiveDyno(78, (c, rpm, load) -> 0.96, 0.3);
        highOnly.limit(HIGH_LOAD_ONE_PERCENT);
        highOnly.startLive();
        assertEquals(0.05, highOnly.session.allowance(0, MID_ROW), 1e-12);
        assertEquals(0.01, highOnly.session.allowance(0, HIGH_ROW), 1e-12);
    }

    /** 50 % everywhere except 1 % per update leaner at high load. */
    private static final VeLimits HIGH_LOAD_ONE_PERCENT = DYNO.withPercents(
        new double[]{50, 1, 50, 50, 50, 50});

    /**
     * A high-load cell 3 % rich under a trim of -3.5 %, with a leaner step of 1 % at high load: the floor cuts the
     * write. With x = 0.01 the floor is F x old VE x 0.99 / 0.965, about 0.995 x old VE for F = 0.97, so the cell
     * comes down by about 0.5 %, not by the whole 1 % step (with x = 0.02 the floor would be 0.985 x old VE and the
     * whole 1 % would go out).
     */
    @Test
    void atHighLoadTheRowsOwnSmallerLeanerStepIsTheFloorsAllowance() throws IniParsingException {
        VeLiveSession.Change[] first = firstLeaner(HIGH_LOAD_ONE_PERCENT, false, HIGH_ROW, 0.97, -0.035, 79);
        for (int c = 0; c < 2; c++) {
            VeLiveSession.Change change = first[c];
            double floor = change.factor * change.oldVe * 0.99 / 0.965;
            String where = "cylinder " + c + ": F " + change.factor + ", " + change.oldVe + " -> " + change.newVe
                + ", floor " + floor;
            assertTrue(change.newVe >= floor - 1e-9, where + ": at or above the floor");
            assertTrue(change.newVe > change.oldVe * 0.99 + 0.1, where + ": cut, not the whole 1 % step");
        }
    }

    /**
     * Next to limits of 50 % per update, every text about the trim floor says how big its step is: at most 5 %, 2 % at
     * high load (a user's smaller leaner step makes it smaller, which "at most" and "up to" cover).
     */
    @Test
    void theTrimFloorTextsSayHowBigItsStepIs() {
        String more = "Where a trim already takes fuel out, live tuning takes out at most 5 % more (2 % at high load)";
        assertEquals(more + " and then waits for the ECU to give the trim back. In the top load row, the top RPM column "
            + "and on closed throttle (engine braking) the ECU does not give it back, so those cells stay up to that "
            + "much ahead of the trim.", VeLiveWindow.TRIMS_FOLLOW);
        assertEquals(more + ". The ECU does not learn trims with this tune, so those cells stay there until the trims "
            + "are moved with the engine stopped.", VeLiveWindow.TRIMS_STUCK);
        assertEquals(more + ". The ECU learns no trims during the session, so those cells can run up to that much lean "
            + "until its closed loop and trims have caught up after Stop. That can take a few minutes of riding in those "
            + "cells. Where a trim adds fuel, those cells run rich by that trim until the ECU has taken it back. Above "
            + "the short-term trim limit (5 % by default) that takes longer: at idle, with the default trim settings, up "
            + "to an hour.", VeLiveWindow.TRIMS_KEPT);
        assertEquals(more + ". The ECU does not learn trims with this tune, so those cells stay there until the trims "
            + "are moved with the engine stopped, or until live tuning clears them as follows.",
            VeLiveWindow.TRIMS_STUCK_CLEARED);
        assertEquals(more + " and then waits for the ECU to give the trim back. Where the ECU does not learn, as on "
            + "closed throttle (engine braking), those cells stay up to that much ahead of the trim.",
            VeLiveWindow.TRIMS_FOLLOW_OTHER_LOAD);
        assertEquals(more + ". The ECU does not learn trims with this tune, so those cells stay up to that much ahead of "
            + "the trim.", VeLiveWindow.TRIMS_STUCK_OTHER_LOAD);
        assertEquals("The ECU does not give this trim back by itself, and with a VE override the trims cannot be moved "
            + "into the VE, so the VE stays up to 5 % ahead of the trim (2 % at high load).",
            VeTableCells.TRIM_STAYS_OTHER_LOAD);
        for (String text : new String[]{VeLiveWindow.TRIMS_FOLLOW, VeLiveWindow.TRIMS_STUCK, VeLiveWindow.TRIMS_KEPT,
            VeLiveWindow.TRIMS_STUCK_CLEARED, VeLiveWindow.TRIMS_FOLLOW_OTHER_LOAD, VeLiveWindow.TRIMS_STUCK_OTHER_LOAD,
            VeTableCells.TRIM_STAYS_OTHER_LOAD}) {
            assertFalse(text.contains("one more step") || text.contains("one step"), text);
        }
    }

    /** Each change limit's tooltip names its range and its default of 50 %. */
    @Test
    void theTooltipsSayTheDefaultIsFiftyPercent() throws Exception {
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            VeLimitsPanel panel = new VeLimitsPanel(VeLimits.DEFAULTS, true, limits -> {
            });
            assertEquals(VeLiveWindow.html("0.5 to 50 %, default 50 %."),
                panel.fields[VeLimits.Setting.STEP.ordinal()].getToolTipText());
            assertEquals(VeLiveWindow.html("1 to 50 %, default 50 %."),
                panel.fields[VeLimits.Setting.SESSION.ordinal()].getToolTipText());
            for (VeLimits.Setting setting : VeLimits.Setting.values()) {
                String tip = panel.fields[setting.ordinal()].getToolTipText();
                assertTrue(tip.contains(", default 50&nbsp;%."), setting.label + ": " + tip);
            }
        });
    }
}
