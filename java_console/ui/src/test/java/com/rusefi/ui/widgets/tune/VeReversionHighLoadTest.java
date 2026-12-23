package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntToDoubleFunction;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.LOAD_BINS_KPA;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.RPM_BINS;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/** At high load a lean reading is never set aside as exhaust reversion ([tag:ve_reversion_adds_fuel]). */
class VeReversionHighLoadTest {
    /** The test tables' only row from where high load starts by default (75 kPa): 90 kPa. */
    static final int HIGH_ROW = 3;

    /** Reversion-like readings on the rear: lean by 15 %, chattering 0.08 between neighbouring frames. */
    static VeLiveDyno.Reversion lean(double fromKpa, double toKpa) {
        return (c, time, rpm, load, reading) -> c != 0 || load < fromKpa || load > toKpa ? reading
            : reading * 1.15 + ((long) Math.floor(time / 0.025) % 2 == 0 ? 0.04 : -0.04);
    }

    /** Short lean spikes on the rear in the lugging zone: the readings around them read as the sensor does. */
    static VeLiveDyno.Reversion pulses(double fromKpa) {
        return (c, time, rpm, load, reading) -> c != 0 || load < fromKpa || rpm > VeReversionGate.LUG_MAX_RPM
            || time % 0.6 > 0.05 ? reading : reading + 0.3;
    }

    interface Run {
        void run(VeLiveDyno dyno);
    }

    /** One dyno session and the reversion it sees. */
    static final class Scenario {
        final String name;
        final VeLiveDyno.Truth truth;
        final boolean stft;
        final VeLiveDyno.Reversion reversion;
        final Run run;
        /** The dyno's noise. */
        final long seed;

        Scenario(String name, VeLiveDyno.Truth truth, boolean stft, VeLiveDyno.Reversion reversion, Run run) {
            this(name, truth, stft, reversion, run, 7);
        }

        Scenario(String name, VeLiveDyno.Truth truth, boolean stft, VeLiveDyno.Reversion reversion, Run run,
                 long seed) {
            this.name = name;
            this.truth = truth;
            this.stft = stft;
            this.reversion = reversion;
            this.run = run;
            this.seed = seed;
        }
    }

    static void holdEveryCell(VeLiveDyno dyno) {
        dyno.run(VeLiveDyno.hold(0, 0), 2);
        dyno.startLive();
        for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
            for (int col = 0; col < RPM_BINS.length; col++) {
                dyno.run(VeLiveDyno.hold(row, col), 8);
            }
        }
    }

    static void holdRows(VeLiveDyno dyno, int from, int to, double seconds) {
        dyno.run(VeLiveDyno.hold(from, 0), 2);
        dyno.startLive();
        for (int row = from; row <= to; row++) {
            for (int col = 0; col < RPM_BINS.length; col++) {
                dyno.run(VeLiveDyno.hold(row, col), seconds);
            }
        }
    }

    /** Full-throttle-like pulls through the high-load row. */
    static void highPulls(VeLiveDyno dyno) {
        VeLiveDyno.Scenario pulls = VeLiveDyno.pulls(300, 1000, 4800, 72, 95);
        dyno.run(pulls, 1);
        dyno.startLive();
        dyno.run(pulls, 4 * ((4800 - 1000) / 300.0 + 4.5));
    }

    static final VeLiveDyno.Truth FLAT = (c, rpm, load) -> 1;
    /** The rear really needs 8 % more fuel at high load. */
    static final VeLiveDyno.Truth LEAN_HIGH = (c, rpm, load) -> c == 0 && load >= 80 ? 1.08 : 1;
    static final VeLiveDyno.Reversion NONE = (c, time, rpm, load, reading) -> reading;

    static List<Scenario> scenarios() {
        List<Scenario> list = new ArrayList<>();
        list.add(new Scenario("every cell, smooth", VeLiveSessionTest.SMOOTH, false, NONE,
            VeReversionHighLoadTest::holdEveryCell));
        list.add(new Scenario("every cell, smooth, STFT", VeLiveSessionTest.SMOOTH, true, NONE,
            VeReversionHighLoadTest::holdEveryCell));
        list.add(new Scenario("part-load pulls", VeLiveSessionTest.SMOOTH, false, NONE,
            dyno -> VeLiveSessionTest.pulls(dyno, 400, 4)));
        list.add(new Scenario("every cell, reversion at high load, STFT", VeLiveSessionTest.SMOOTH, true,
            lean(80, 200), VeReversionHighLoadTest::holdEveryCell));
        list.add(new Scenario("high-load pulls, reversion at high load, STFT", VeLiveSessionTest.SMOOTH, true,
            lean(80, 200), VeReversionHighLoadTest::highPulls));
        list.add(new Scenario("high-load pulls, reversion at high load", LEAN_HIGH, false, lean(80, 200),
            VeReversionHighLoadTest::highPulls));
        list.add(new Scenario("high rows, really lean and reversion, STFT", LEAN_HIGH, true, lean(80, 200),
            dyno -> holdRows(dyno, 2, 3, 8)));
        list.add(new Scenario("reversion one row below, STFT", VeLiveSessionTest.SMOOTH, true, lean(60, 75),
            dyno -> holdRows(dyno, 1, 3, 8)));
        list.add(new Scenario("lean pulses when lugging at high load", FLAT, false, pulses(60),
            dyno -> holdRows(dyno, 2, 3, 10)));
        return list;
    }

    // The rule on the tables: the gate's flags as the engine hands them over, or one point at a time.

    private static final boolean METRIC = true;
    private static final double HZ = 100;
    private static final double FRAME = VeAutotune.NOMINAL_FRAME_SECONDS;
    /** The row below the warning rows: 70 kPa. */
    private static final int BELOW_ROW = 2;
    private static final int COLUMN = 2;

    /** Both cylinders' tables and the engine that judges their points. */
    private static final class Ride {
        final VeAutotune rear;
        final VeAutotune front;
        final VeAutotuneEngine engine;

        Ride(VeLimits limits, boolean rule) throws IniParsingException {
            IniFileModel ini = VeAutotuneTestModel.ini();
            rear = VeOldLimits.tune(new VeAutotune(ini, VeAutotuneTestModel.image(METRIC),
                ini.getVeAnalyzeMaps().get(0)));
            front = VeOldLimits.tune(new VeAutotune(ini, VeAutotuneTestModel.image(METRIC),
                ini.getVeAnalyzeMaps().get(1)));
            for (VeAutotune tune : Arrays.asList(rear, front)) {
                tune.setLimits(limits);
                if (!rule) {
                    tune.keepReversionHoldForUnitTest();
                }
            }
            engine = new VeAutotuneEngine(ini, Arrays.asList(rear, front));
        }

        /** Eight steady seconds at one operating point; lambdas per frame index, as the sensors read them. */
        Ride run(double rpm, double load, IntToDoubleFunction rearLambda, IntToDoubleFunction frontLambda,
                 double rearEgo) {
            for (int i = 0; i <= 8 * HZ; i++) {
                Map<String, Double> f = frame(METRIC, rpm, load, rearLambda.applyAsDouble(i),
                    frontLambda.applyAsDouble(i));
                f.put("Gego", rearEgo);
                f.put("egoCorrectionForVeAnalyze", rearEgo);
                engine.add(new VeAutotuneFrame(i / HZ, f, true, true));
            }
            engine.finish();
            return this;
        }

        double reversionSeconds() {
            return rear.rejectSeconds[VeRejectReason.REVERSION.ordinal()];
        }

        int evidence(VeReversionGate.Evidence kind) {
            return engine.reversion[0].evidence[kind.ordinal()];
        }
    }

    /** Lean, chattering 0.06 between neighbouring frames. */
    private static IntToDoubleFunction chattering(double lambda) {
        return i -> lambda + (i % 2 == 0 ? 0.03 : -0.03);
    }

    private static IntToDoubleFunction steady(double lambda) {
        return i -> lambda + 0.002 * Math.sin(i * 0.7);
    }

    /**
     * Reversion-like readings on the rear: lean and chattering with the short-term trim at its limit (+25 % without
     * the stft settings), and an implied VE 50 x 1.375 = 68.8 against the front's 60 x 0.86 = 51.6, 1.33 times.
     */
    private static Ride reversionLike(double load, VeLimits limits, boolean rule) throws IniParsingException {
        return new Ride(limits, rule).run(3000, load, chattering(1.10), steady(0.86), 125);
    }

    private static int row(double kpa) {
        for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
            if (LOAD_BINS_KPA[row] == kpa) {
                return row;
            }
        }
        throw new IllegalArgumentException("no breakpoint " + kpa);
    }

    @Test
    void reversionLikeLeanReadingAtHighLoadIsLearnedAndAddsFuel() throws IniParsingException {
        Ride ride = reversionLike(90, VeOldLimits.LIMITS, true);
        // The gate still flags every piece of evidence; the readings are learned all the same.
        assertTrue(ride.evidence(VeReversionGate.Evidence.PERSISTENT) > 0);
        assertTrue(ride.evidence(VeReversionGate.Evidence.NOISY) > 0);
        assertTrue(ride.evidence(VeReversionGate.Evidence.RAIL) > 0);
        assertTrue(ride.evidence(VeReversionGate.Evidence.IMPLAUSIBLE) > 0);
        assertTrue(ride.rear.reversionLearnedSeconds > 6, "learned " + ride.rear.reversionLearnedSeconds);
        assertEquals(0, ride.reversionSeconds(), 1e-9, "no exhaust reversion reason is reported");
        VeCellProposal rear = ride.rear.proposal(HIGH_ROW, COLUMN);
        // +15 % per update at high load: the richer limit, as for any lean cell there.
        assertEquals(VeCellProposal.Status.LIMITED, rear.status);
        assertEquals(50 * 1.15, rear.newVe, 1e-9);
        assertTrue(rear.factor > 1.3, "factor " + rear.factor);
        assertTrue(ride.rear.ready());

        // Before the rule the same readings held the cell: nothing was proposed.
        Ride before = reversionLike(90, VeOldLimits.LIMITS, false);
        assertEquals(VeCellProposal.Status.REVERSION_HELD, before.rear.proposal(HIGH_ROW, COLUMN).status);
        assertEquals(50, before.rear.proposal(HIGH_ROW, COLUMN).newVe, 1e-9);
        assertTrue(before.reversionSeconds() > 6);
        assertEquals(0, before.rear.reversionLearnedSeconds, 1e-9);
    }

    /**
     * One row below, the same readings are learned as clean ones and hold nothing back
     * ([tag:ve_reversion_below_warning_rows]), with the high-load rule or without it; the cell tells that they looked
     * like reversion.
     */
    @Test
    void theSameReadingsOneRowBelowAreLearnedAndTold() throws IniParsingException {
        for (boolean rule : new boolean[]{true, false}) {
            Ride ride = reversionLike(LOAD_BINS_KPA[BELOW_ROW], VeOldLimits.LIMITS, rule);
            VeCellProposal rear = ride.rear.proposal(BELOW_ROW, COLUMN);
            assertTrue(VeAutotune.addsFuel(rear), "rule " + rule + ": " + rear.status + " " + rear.newVe);
            assertEquals(0, rear.reversionShare, 1e-9);
            assertTrue(ride.rear.flaggedShare(BELOW_ROW, COLUMN) > 0.75, "flagged "
                + ride.rear.flaggedShare(BELOW_ROW, COLUMN));
            assertEquals(0, ride.reversionSeconds(), 1e-9);
            assertEquals(0, ride.rear.reversionLearnedSeconds, 1e-9, "counted only in the warning rows");
            assertTrue(ride.rear.ready());
        }
    }

    /** The rear's table alone, fed one point at a time with the flag as given. */
    private static VeAutotune rear(VeLimits limits) throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune tune = VeOldLimits.tune(new VeAutotune(ini, VeAutotuneTestModel.image(METRIC),
            ini.getVeAnalyzeMaps().get(0)));
        tune.setLimits(limits);
        return tune;
    }

    private static void learn(VeAutotune tune, double rpm, double load, double lambda, int count, boolean flagged) {
        Map<String, Double> f = frame(METRIC, rpm, load, lambda, lambda);
        for (int i = 0; i < count; i++) {
            tune.learn(f, f.get("veAnalyzeAfrLambda1"), f.get("lambdaValue"), null, null, flagged, true, FRAME);
        }
    }

    @Test
    void flaggedReadingsOnTargetOrRichStaySetAsideAndHoldOnlyTakingFuelOut() throws IniParsingException {
        // The gate widens its flag to neighbours that read on target or rich: those stay set aside at high load too.
        VeAutotune tune = rear(VeOldLimits.LIMITS);
        learn(tune, 3000, 90, 1.0, 10, true);
        learn(tune, 3000, 90, 0.97, 12, false);
        VeCellProposal held = tune.proposal(HIGH_ROW, COLUMN);
        assertEquals(VeCellProposal.Status.REVERSION_HELD, held.status, "no fuel is taken out");
        assertEquals(10.0 / 22, held.reversionShare, 1e-9);
        assertEquals(50, held.newVe, 1e-9);
        assertEquals(0, tune.reversionLearnedSeconds, 1e-9);
        assertEquals(10 * FRAME, tune.rejectSeconds[VeRejectReason.REVERSION.ordinal()], 1e-9);
        assertEquals(0, tune.leanStats.summary(HIGH_ROW, COLUMN).weight - tune.stats.summary(HIGH_ROW, COLUMN).weight,
            1e-9, "the flagged ones are not learned");

        // A lean reading in the same cell still adds fuel, flagged or not.
        learn(tune, 3000, 90, 1.12, 30, true);
        VeCellProposal adds = tune.proposal(HIGH_ROW, COLUMN);
        assertTrue(VeAutotune.addsFuel(adds), adds.status + " " + adds.newVe);
        assertTrue(adds.newVe > 50);
        assertEquals(30 * FRAME, tune.reversionLearnedSeconds, 1e-9);
        assertEquals(10 * FRAME, tune.rejectSeconds[VeRejectReason.REVERSION.ordinal()], 1e-9,
            "a lean flagged reading learned everywhere it reaches is no reject");
        // The clean data alone would still be held.
        assertEquals(VeCellProposal.Status.REVERSION_HELD,
            tune.cleanProposal(HIGH_ROW, COLUMN, 0, false, true, VeOldLimits.LIMITS).status);

        VeAutotune clean = rear(VeOldLimits.LIMITS);
        learn(clean, 3000, 90, 1.0, 10, true);
        learn(clean, 3000, 90, 1.12, 30, false);
        assertTrue(VeAutotune.addsFuel(clean.proposal(HIGH_ROW, COLUMN)), "a clean lean reading adds as well");
    }

    /**
     * A flagged point between a warning row and the row below is learned in both: in the warning row's cells by the
     * flagged readings' own statistics, in the lower cells as clean readings
     * ([tag:ve_reversion_below_warning_rows]); nothing is set aside or held.
     */
    @Test
    void aPointBetweenAWarningRowAndTheRowBelowIsLearnedInBothRows() throws IniParsingException {
        VeAutotune tune = rear(VeOldLimits.LIMITS);
        // 80 kPa sits halfway between 70 (row 2) and 90 kPa (row 3); 2000 rpm is column 1's breakpoint.
        learn(tune, 2000, 80, 1.1, 20, true);
        assertTrue(tune.leanStats.summary(HIGH_ROW, 1).weight > 0);
        assertEquals(0, tune.stats.summary(HIGH_ROW, 1).weight, 1e-12);
        // [tag:ve_reversion_below_warning_rows] The lower half is learned as clean.
        assertTrue(tune.stats.summary(BELOW_ROW, 1).weight > 0);
        assertEquals(0, tune.stats.summary(BELOW_ROW, 1).reversionShare(), 1e-12);
        assertEquals(1.0, tune.flaggedShare(BELOW_ROW, 1), 1e-12);
        // Each half of the point counts once, by the share its cells got: learned above at high load, learned below
        // as clean; nothing was set aside.
        assertEquals(10 * FRAME, tune.reversionLearnedSeconds, 1e-9);
        assertEquals(0, tune.rejectSeconds[VeRejectReason.REVERSION.ordinal()], 1e-9);
        assertEquals(VeRejectReason.REVERSION, tune.reason);
        assertNotEquals(VeCellProposal.Status.REVERSION_HELD, tune.proposal(BELOW_ROW, 1).status);
        assertNotEquals(VeCellProposal.Status.REVERSION_HELD, tune.proposal(HIGH_ROW, 1).status);
    }

    /** [tag:ve_autotune_guarded_rows] Raising where high load starts never lifts a warning row. */
    @Test
    void warningRowsFollowWhereHighLoadStarts() throws IniParsingException {
        // Raised above its default the setting leaves 90 kPa a warning row with the normal limits: +5 % per update.
        VeLimits raised = VeOldLimits.LIMITS.withHighLoadKpa(95);
        Ride high = reversionLike(90, raised, true);
        assertFalse(high.rear.highLoadRows(raised)[HIGH_ROW]);
        assertTrue(high.rear.guardedRows(raised)[HIGH_ROW]);
        assertEquals(VeCellProposal.Status.LIMITED, high.rear.proposal(HIGH_ROW, COLUMN).status);
        assertEquals(50 * 1.05, high.rear.proposal(HIGH_ROW, COLUMN).newVe, 1e-9);
        assertEquals(0, high.reversionSeconds(), 1e-9);

        // Lowered, the rule starts at the setting, with the richer limits there; the row below it learns the readings
        // as clean ones ([tag:ve_reversion_below_warning_rows]), with the normal limits.
        VeLimits lowered = VeOldLimits.LIMITS.withHighLoadKpa(60);
        Ride from = reversionLike(LOAD_BINS_KPA[BELOW_ROW], lowered, true);
        assertTrue(from.rear.highLoadRows(lowered)[BELOW_ROW]);
        assertEquals(50 * 1.15, from.rear.proposal(BELOW_ROW, COLUMN).newVe, 1e-9);
        assertEquals(0, from.rear.flaggedShare(BELOW_ROW, COLUMN), 1e-9, "a warning row learns them to add fuel");
        Ride below = reversionLike(50, lowered, true);
        assertFalse(below.rear.guardedRows(lowered)[row(50)]);
        assertEquals(50 * 1.05, below.rear.proposal(row(50), COLUMN).newVe, 1e-9);
        assertTrue(below.rear.flaggedShare(row(50), COLUMN) > 0.75);
    }

    @Test
    void flaggedWeightFromBeforeNeverHoldsAWarningRowAgainstAddingFuel() throws IniParsingException {
        VeAutotune tune = rear(VeOldLimits.LIMITS);
        // At 70 kPa with the default start the flagged half is learned as clean ([tag:ve_reversion_below_warning_rows]).
        learn(tune, 3000, 70, 1.1, 15, true);
        learn(tune, 3000, 70, 1.1, 15, false);
        assertTrue(VeAutotune.addsFuel(tune.proposal(BELOW_ROW, COLUMN)));
        // Where high load starts at 60 kPa the same data, kept when the limits change, adds fuel: no flagged weight
        // from before holds the cell.
        VeLimits lowered = VeOldLimits.LIMITS.withHighLoadKpa(60);
        tune.setLimits(lowered);
        VeCellProposal cell = tune.proposal(BELOW_ROW, COLUMN);
        assertEquals(0, cell.reversionShare, 1e-9);
        assertTrue(VeAutotune.addsFuel(cell), cell.status + " " + cell.newVe);
        assertEquals(50 * 1.1, cell.newVe, 1e-9, "all 30 readings 10 % lean: the whole step");
        // Nor does it hold rich data from before against taking fuel out: fuel comes out.
        VeAutotune rich = rear(VeOldLimits.LIMITS);
        learn(rich, 3000, 70, 0.9, 15, true);
        learn(rich, 3000, 70, 0.9, 15, false);
        rich.setLimits(lowered);
        VeCellProposal leaner = rich.proposal(BELOW_ROW, COLUMN);
        assertEquals(0, leaner.reversionShare, 1e-9);
        assertEquals(VeCellProposal.Status.LIMITED, leaner.status, leaner.status + " " + leaner.newVe);
        assertTrue(leaner.newVe < leaner.oldVe, leaner.status + " " + leaner.oldVe + " -> " + leaner.newVe);
    }

    @Test
    void heldCellsSayWhatTheHoldKeepsBack() throws IniParsingException {
        VeAutotune tune = rear(VeOldLimits.LIMITS);
        learn(tune, 3000, 90, 0.95, 10, true);
        learn(tune, 3000, 90, 0.95, 10, false);
        learn(tune, 3000, 70, 0.95, 10, true);
        learn(tune, 3000, 70, 0.95, 10, false);
        VeTableCells cells = VeTestCells.of(VeOldLimits.LIMITS, tune);
        assertEquals(VeCellProposal.Status.REVERSION_HELD, tune.proposal(HIGH_ROW, COLUMN).status);
        assertEquals("Held: exhaust reversion gives false lean readings here, so no fuel is taken out. Here a lean "
            + "reading still gets fuel.", cells.sentence(0, HIGH_ROW, COLUMN));
        // [tag:ve_reversion_below_warning_rows] Below the warning rows nothing is held; the cell tells of the flags.
        assertEquals("Needs about 5 % less fuel, more than one step may change: Apply takes out 5 %. 50 % of these "
            + "readings look like exhaust reversion; fuel added here may be too much.", cells.sentence(0, BELOW_ROW,
            COLUMN));
        // One line for every kind of held cell: the cell's own tooltip says which.
        assertEquals("Held: exhaust reversion keeps fuel from being taken out here; point at the cell to see why",
            VeTableView.markTip(VeTableCells.Mark.HELD));
    }

    @Test
    void aHeldCellWhoseLeanReadingsAreStillTooFewSaysItIsCollecting() throws IniParsingException {
        // Flagged on-target readings hold the clean data; three flagged lean ones are too few to add fuel yet.
        VeAutotune tune = rear(VeOldLimits.LIMITS);
        learn(tune, 3000, 90, 1.0, 10, true);
        learn(tune, 3000, 90, 1.12, 3, true);
        assertEquals(VeCellProposal.Status.REVERSION_HELD,
            tune.cleanProposal(HIGH_ROW, COLUMN, 0, false, true, VeOldLimits.LIMITS).status);
        // In a warning row the cell is not held from fuel: it collects, as the LEAN card's "adding fuel" says.
        assertEquals(VeCellProposal.Status.LOW_DATA, tune.proposal(HIGH_ROW, COLUMN).status);
        VeTableCells cells = VeTestCells.of(VeOldLimits.LIMITS, tune);
        assertEquals(VeCockpit.COLLECTING, VeCockpit.cellStatus(cells.source(), 0, HIGH_ROW, COLUMN).text,
            "the cockpit box");
        // Below the warning rows the same readings are learned as clean ones ([tag:ve_reversion_below_warning_rows]).
        learn(tune, 3000, 70, 1.0, 10, true);
        learn(tune, 3000, 70, 1.12, 3, true);
        assertNotEquals(VeCellProposal.Status.REVERSION_HELD, tune.proposal(BELOW_ROW, COLUMN).status);
        assertEquals(13, tune.hits(BELOW_ROW, COLUMN));
    }

    // The rule live, on the simulated dyno.

    /**
     * Lugging at full load (1000 rpm, 90 kPa): the rear reads lean and chatters whatever its fuel, its short-term trim
     * sits at the limit, and its implied VE grows to well over 1.30 times the front's.
     */
    private static final VeLiveDyno.Reversion LUGGING = (c, time, rpm, load, reading) -> c != 0 || load < 80 ? reading
        : 1.12 + 0.035 * Math.sin(2 * Math.PI * 7.3 * time);

    /** The rear's VE at the lugging cell after every write, with the time. */
    private static List<double[]> lugging(VeLiveDyno dyno, double seconds, List<String> fuel) {
        List<double[]> writes = new ArrayList<>();
        dyno.onWrite = w -> {
            if (w[1] == 0 && w[2] == HIGH_ROW && w[3] == 0) {
                writes.add(new double[]{w[0], w[5]});
            }
        };
        VeLiveDyno.Scenario lug = VeLiveDyno.hold(HIGH_ROW, 0);
        dyno.run(lug, 2);
        dyno.startLive();
        for (double t = 0; t < seconds; t += 0.5) {
            dyno.run(lug, 0.5);
            fuel.add(dyno.session.noMoreFuel(0, HIGH_ROW, 0));
        }
        return writes;
    }

    @Test
    void reversionWhenLuggingAtFullLoadGetsFuelAtThePaceOfALeanCellUpToTheSessionLimit() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(7, FLAT, 0.3);
        dyno.stft = true;
        dyno.reversion = LUGGING;
        List<String> reasons = new ArrayList<>();
        List<double[]> writes = lugging(dyno, 30, reasons);
        // A cylinder that really is that lean there and reads steady: the gate does not flag it.
        VeLiveDyno lean = new VeLiveDyno(7, (c, rpm, load) -> c == 0 && load >= 80 ? 1.4 : 1, 0.3);
        List<double[]> control = lugging(lean, 30, new ArrayList<>());
        assertEquals(0, lean.tunes.get(0).reversionLearnedSeconds, 1e-9);

        VeAutotune rear = dyno.tunes.get(0);
        VeReversionGate gate = dyno.engine.reversion[0];
        assertTrue(rear.reversionLearnedSeconds > 10, "flagged and learned " + rear.reversionLearnedSeconds);
        for (VeReversionGate.Evidence kind : new VeReversionGate.Evidence[]{VeReversionGate.Evidence.NOISY,
            VeReversionGate.Evidence.RAIL, VeReversionGate.Evidence.PRONE, VeReversionGate.Evidence.IMPLAUSIBLE}) {
            assertTrue(gate.evidence[kind.ordinal()] > 0, kind.name());
        }
        double start = dyno.ecuVe(dyno.start, 0, RPM_BINS[0], LOAD_BINS_KPA[HIGH_ROW]);
        double top = Math.floor(start * 1.30 * 10 + 1e-9) / 10;
        // Up to the session limit for adding fuel at high load, +30 % by default, in as many updates as the truly
        // lean cell and no later.
        assertEquals(top, writes.get(writes.size() - 1)[1], 1e-9, describe(writes));
        assertEquals(top, control.get(control.size() - 1)[1], 1e-9, describe(control));
        assertEquals(control.size(), writes.size(), describe(writes) + " / " + describe(control));
        for (int i = 0; i < writes.size(); i++) {
            assertTrue(writes.get(i)[0] <= control.get(i)[0] + 1e-9, describe(writes) + " / " + describe(control));
        }
        // The card says fuel is added ("LEAN at high load: adding fuel") until the limit, then names the limit.
        int reached = reasons.indexOf("the cell reached the limit for one session (+30 %)");
        assertTrue(reached > 0, String.valueOf(reasons));
        for (int i = 0; i < reasons.size(); i++) {
            if (i < reached) {
                assertNull(reasons.get(i), String.valueOf(reasons));
            } else {
                assertEquals("the cell reached the limit for one session (+30 %)", reasons.get(i));
            }
        }
        assertFalse(reasons.contains("the cell is held for exhaust reversion"));

        // Before the rule the cell was held and the card said "no more fuel here".
        VeLiveDyno old = new VeLiveDyno(7, FLAT, 0.3);
        old.stft = true;
        old.reversion = LUGGING;
        for (VeAutotune tune : old.tunes) {
            tune.keepReversionHoldForUnitTest();
        }
        System.out.println("RV1 lugging with reversion: " + describe(writes) + "/ truly lean: " + describe(control));
        List<String> held = new ArrayList<>();
        List<double[]> none = lugging(old, 30, held);
        assertTrue(none.size() < writes.size(), describe(none));
        assertEquals("the cell is held for exhaust reversion", held.get(held.size() - 1));
    }

    private static String describe(List<double[]> writes) {
        StringBuilder text = new StringBuilder();
        for (double[] write : writes) {
            text.append(String.format(Locale.ROOT, "%.2f s: %.1f; ", write[0], write[1]));
        }
        return text.toString();
    }

    /** One write of one cell. */
    static final class Write {
        final double time;
        final int cylinder;
        final int row;
        final int col;
        final double before;
        final double after;

        Write(double[] w) {
            time = w[0];
            cylinder = (int) w[1];
            row = (int) w[2];
            col = (int) w[3];
            before = w[4];
            after = w[5];
        }

        boolean sameCell(Write other) {
            return cylinder == other.cylinder && row == other.row && col == other.col;
        }

        boolean adds() {
            return after > before;
        }

        @Override
        public String toString() {
            return String.format(Locale.ROOT, "%.3f %d %d %d %.1f %.1f", time, cylinder, row, col, before, after);
        }
    }

    /** The writes of a scenario, with the rule or with the reversion hold kept as it was before it. */
    static List<Write> writes(Scenario scenario, boolean rule) throws IniParsingException {
        return run(scenario, rule).writes;
    }

    static final class Result {
        final VeLiveDyno dyno;
        final List<Write> writes = new ArrayList<>();
        /** Writes sent whose changes only flagged readings made due ([tag:ve_reversion_adds_fuel]). */
        int flaggedOnlyWrites;

        Result(VeLiveDyno dyno) {
            this.dyno = dyno;
        }

        double learnedFlagged(int cylinder) {
            return dyno.tunes.get(cylinder).reversionLearnedSeconds;
        }
    }

    static Result run(Scenario scenario, boolean rule) throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(scenario.seed, scenario.truth, 0.3);
        // [tag:ve_lug_filter] The scenarios hold 1000 rpm from 55 kPa for other rules: the lugging filter is off.
        dyno.limit(dyno.limits.withoutLugFilter());
        dyno.stft = scenario.stft;
        dyno.reversion = scenario.reversion;
        if (!rule) {
            for (VeAutotune tune : dyno.tunes) {
                tune.keepReversionHoldForUnitTest();
            }
        }
        Result result = new Result(dyno);
        VeLiveSession.Write[] counted = {null};
        dyno.onWrite = w -> {
            result.writes.add(new Write(w));
            // The edit comes before the write counts as sent: the one sent before it is the newest one now.
            VeLiveSession.Write last = dyno.session.lastSentForUnitTest;
            if (last != null && last != counted[0]) {
                counted[0] = last;
                result.flaggedOnlyWrites += last.flaggedOnly() ? 1 : 0;
            }
        };
        scenario.run.run(dyno);
        VeLiveSession.Write last = dyno.session == null ? null : dyno.session.lastSentForUnitTest;
        if (last != null && last != counted[0]) {
            result.flaggedOnlyWrites += last.flaggedOnly() ? 1 : 0;
        }
        return result;
    }

    /** The VE of a cell after every write up to (and with {@code with}, including) a time. */
    static double ve(List<Write> writes, Write cell, double time, boolean with, double start) {
        double value = start;
        for (Write write : writes) {
            if (write.time < time || with && write.time == time) {
                if (write.sameCell(cell)) {
                    value = write.after;
                }
            }
        }
        return value;
    }

    static double startVe(VeLiveDyno dyno, Write cell) {
        return dyno.tunes.get(cell.cylinder) == null ? Double.NaN
            : dyno.ecuVe(dyno.start, cell.cylinder, RPM_BINS[cell.col], LOAD_BINS_KPA[cell.row]);
    }

    /**
     * Rule 7, compared with the hold as it was. Up to the first write that differs both runs see the same frames:
     * that write must be an addition in a warning row, no later than before, and where before wrote the same cell then
     * no smaller. After it the engine runs other fuel, so the frames differ and so may every later write. With
     * {@code strict} the scenario must also never leave a cell with less fuel than before at any moment, and a removal
     * that differs must come no earlier than the same cell's matching removal before and leave it no leaner.
     */
    static String compare(Scenario scenario, boolean strict) throws IniParsingException {
        Result before = run(scenario, false);
        Result after = run(scenario, true);
        List<Write> old = before.writes;
        List<Write> now = after.writes;
        boolean[] warning = after.dyno.tunes.get(0).guardedRows(after.dyno.limits);
        int i = 0;
        while (i < old.size() && i < now.size() && old.get(i).toString().equals(now.get(i).toString())) {
            i++;
        }
        StringBuilder text = new StringBuilder(String.format(Locale.ROOT, "%s: %d writes before, %d now, the same up "
            + "to %d; flagged readings learned %.1f s rear, %.1f s front", scenario.name, old.size(), now.size(), i,
            after.learnedFlagged(0), after.learnedFlagged(1)));
        if (i == old.size() && i == now.size()) {
            return text.toString();
        }
        assertTrue(i < now.size(), scenario.name + ": a write of before is missing: " + old.get(i));
        Write first = now.get(i);
        assertTrue(first.adds() && warning[first.row], scenario.name + ": the first difference is " + first
            + (i < old.size() ? " in place of " + old.get(i) : ""));
        if (i < old.size()) {
            Write was = old.get(i);
            assertTrue(first.time <= was.time, scenario.name + ": later than before: " + first + " / " + was);
            assertFalse(was.sameCell(first) && was.adds() && first.after < was.after
                    && !listed(SMALLER_FIRST_ADDITIONS, scenario.name, first),
                scenario.name + ": less fuel than before: " + first + " in place of " + was);
        }
        text.append("; first difference ").append(first).append(i < old.size() ? " in place of " + old.get(i) : "");
        int removals = 0;
        for (Write write : now) {
            if (write.adds() || old.stream().anyMatch(w -> w.toString().equals(write.toString()))) {
                continue;
            }
            removals++;
            assertTrue(write.time > first.time, scenario.name + ": a removal before the first addition: " + write);
            if (strict && !shiftedRemoval(scenario.name, write, old)) {
                double start = startVe(after.dyno, write);
                // A removal the cell did not get before takes back only fuel this run added beyond before's: a
                // written cell keeps half of its data, so an addition larger than before's is corrected by its own
                // data (high-load pulls: 3/1 got 67.7 then 68.1 where before it got 67.3 then 67.7, and 68.1 comes
                // back to 67.7).
                Write was = matchingRemoval(old, now, write);
                assertTrue(was != null || write.after >= ve(old, write, write.time, true, start) - 1e-9,
                    scenario.name + ": a removal the cell did not get before: " + write);
                assertTrue(was == null || write.time >= was.time, scenario.name + ": a removal sooner than before: "
                    + write + " / " + was);
                assertTrue(write.after >= ve(old, write, write.time, true, start) - 1e-9,
                    scenario.name + ": a removal leaves the cell leaner than before: " + write);
            }
        }
        for (Write write : old) {
            if (now.stream().noneMatch(w -> w.toString().equals(write.toString()))) {
                text.append("\n  only before: ").append(write);
            }
        }
        for (Write write : now) {
            if (old.stream().noneMatch(w -> w.toString().equals(write.toString()))) {
                text.append("\n  only now:    ").append(write);
            }
        }
        text.append("\n ");
        int additions = 0;
        for (Write write : now) {
            if (write.adds() && old.stream().noneMatch(w -> w.toString().equals(write.toString()))) {
                additions++;
            }
        }
        double worst = worstShortfall(before, after);
        if (strict) {
            double allowed = SHIFTED_SHORTFALL.getOrDefault(scenario.name, 0.0);
            assertTrue(worst <= allowed + 1e-9, scenario.name + ": " + shortfall(before, after));
        }
        return text.append(String.format(Locale.ROOT, "; %d additions and %d removals differ; %s", additions, removals,
            shortfall(before, after))).toString();
    }

    /** The removal before the rule that matches {@code removal}: the same cell's removal with the same count. */
    private static Write matchingRemoval(List<Write> old, List<Write> now, Write removal) {
        int count = 0;
        for (Write write : now) {
            if (write == removal) {
                break;
            }
            if (write.sameCell(removal) && !write.adds()) {
                count++;
            }
        }
        for (Write write : old) {
            if (write.sameCell(removal) && !write.adds() && count-- == 0) {
                return write;
            }
        }
        return null;
    }

    /** The largest share of fuel a cell had less than before at any write's moment; 0 when never. */
    static double worstShortfall(Result before, Result after) {
        double worst = 0;
        List<Write> all = new ArrayList<>(before.writes);
        all.addAll(after.writes);
        for (Write moment : all) {
            for (Write cell : all) {
                double start = startVe(after.dyno, cell);
                double old = ve(before.writes, cell, moment.time, true, start);
                double now = ve(after.writes, cell, moment.time, true, start);
                worst = Math.max(worst, 1 - now / old);
            }
        }
        return worst;
    }

    /**
     * Where the rule leaves a cell with less fuel than before at some moment: the largest shortfall of its VE against
     * the VE without the rule, over every write's time, and where.
     */
    static String shortfall(Result before, Result after) {
        double worst = 0;
        String where = "never less fuel than before";
        List<Write> all = new ArrayList<>(before.writes);
        all.addAll(after.writes);
        for (Write moment : all) {
            for (Write cell : all) {
                double start = startVe(after.dyno, cell);
                double old = ve(before.writes, cell, moment.time, true, start);
                double now = ve(after.writes, cell, moment.time, true, start);
                if (1 - now / old > worst + 1e-12) {
                    worst = 1 - now / old;
                    where = String.format(Locale.ROOT, "at most %.2f %% less fuel than before (cylinder %d, cell %d/%d "
                        + "at %.3f s: %.1f against %.1f)", 100 * worst, cell.cylinder, cell.row, cell.col, moment.time,
                        now, old);
                }
            }
        }
        return where;
    }

    /**
     * The measured worst shortfall against the hold as it was, where the two runs' writes differ in size and so in when
     * the writer's decisions go out (a written cell keeps half of its data, a cell 3 % or more off is due from 10
     * readings, and a clean high-load addition goes out on the next tick, [tag:ve_high_load_addition_now]); every
     * other scenario never has less fuel than before. No addition of the rule's run waits for the decisions' pace.
     */
    private static final Map<String, Double> SHIFTED_SHORTFALL = new HashMap<>();

    static {
        // 3/1 is 0.42 % leaner (70.7 against 71.0) from 65.458 s, where before's third addition there is larger.
        SHIFTED_SHORTFALL.put("high-load pulls, reversion at high load", 0.00423);
        // Before's 3/3 loses fuel at 50.330 s (83.1 -> 82.5) and its data since that write, which the reversion reads
        // lean, add 3.9 % at 66.478 s (85.7); the rule's run does not take that fuel out and keeps 83.1, more than
        // before for those 16 s and 3.03 % less from 66.478 s (1.2 % less after before's removal to 84.1 at 67.498 s).
        SHIFTED_SHORTFALL.put("high-load pulls, reversion at high load, STFT", 0.03034);
        // The front's 3/1 gets 0.5 % at 136.984 s where before gets 3.6 % at 137.084 s (SMALLER_FIRST_ADDITIONS): 2.85 %
        // less fuel until the rule's run adds the rest at 138.984 s.
        SHIFTED_SHORTFALL.put("every cell, reversion at high load, STFT", 0.02851);
    }

    /**
     * The removals measured to come sooner or to leave a cell leaner than with the hold as it was, each {scenario,
     * cylinder, row, col, time, VE after}, all in the scenario with every cell and reversion at high load. The rear's
     * high-load additions go out at other moments than before's, which moves the decisions' pace, so the front's 3/3
     * loses the same fuel (80.0 -> 78.4) 0.3 s sooner, at 148.684 s against 148.984 s: only a shift. The rule's run
     * adds more to the rear's 3/3 (83.6 at 147.984 s against 83.5, 86.4 at 149.284 s against 86.3), and its clean
     * data take it back 0.2 below before's at the same moments (85.3 at 151.484 s against 85.5, 83.6 at 152.484 s
     * against 83.8) until the next addition. In the high-load pulls with reversion and STFT both runs add to the
     * rear's 3/3 at 66.478 s and take fuel out of its 3/4 in the same decision, the rule's run 0.1 more (84.1 -> 83.5
     * against 84.1 -> 83.6): its data differ by the other writes' moments. In the high-load
     * pulls with reversion the rear's 3/3 loses fuel at 67.498 s in both runs, from 89.4, to 87.8 against 87.9: its
     * data differ by the other writes' moments.
     */
    private static final Object[][] SHIFTED_REMOVALS = {
        {"high-load pulls, reversion at high load", 0, 3, 3, 67.498, 87.8},
        {"high-load pulls, reversion at high load, STFT", 0, 3, 4, 66.478, 83.5},
        {"every cell, reversion at high load, STFT", 1, 3, 3, 148.684, 78.4},
        {"every cell, reversion at high load, STFT", 0, 3, 3, 151.484, 85.3},
        {"every cell, reversion at high load, STFT", 0, 3, 3, 152.484, 83.6},
    };

    /**
     * [tag:ve_removal_waits_for_since_write] The first differences measured to add less than the hold as it was, each
     * {scenario, cylinder, row, col, time, VE after}. In the scenario with every cell and reversion at high load the
     * front's 3/1 is no longer leaned at 136.084 s on its kept data in either run. The rule's run then adds 0.5 % at
     * 136.984 s on all of its data, the flagged readings counted ([tag:ve_reversion_adds_fuel]), where the run with
     * the hold waits 0.1 s and adds 3.6 % on its readings since the last write; the rule's run adds the rest at
     * 138.984 s (SHIFTED_SHORTFALL). Before the waiting rule both runs took fuel out at 136.084 s first.
     */
    private static final Object[][] SMALLER_FIRST_ADDITIONS = {
        {"every cell, reversion at high load, STFT", 0, 3, 1, 136.984, 81.8},
    };

    private static boolean shiftedRemoval(String scenario, Write removal, List<Write> old) {
        return listed(SHIFTED_REMOVALS, scenario, removal);
    }

    private static boolean listed(Object[][] list, String scenario, Write write) {
        for (Object[] listed : list) {
            if (listed[0].equals(scenario) && write.cylinder == (int) listed[1] && write.row == (int) listed[2]
                    && write.col == (int) listed[3] && Math.abs(write.time - (double) listed[4]) < 1e-6
                    && Math.abs(write.after - (double) listed[5]) < 1e-6) {
                return true;
            }
        }
        return false;
    }

    @Test
    void leanerWritesNeverSoonerLargerOrNewer() throws IniParsingException {
        for (Scenario scenario : scenarios()) {
            System.out.println("RV1 " + compare(scenario, true));
        }
    }

    /**
     * A record of each scenario's writes with {@link VeAutotune#keepReversionHoldForUnitTest} set: count and digest of
     * today's output, with the fast rule, the kept data and the 10 % load band. The seam keeps the reversion hold in
     * the warning rows only; below them flagged readings are learned whatever it says
     * ([tag:ve_reversion_below_warning_rows]).
     */
    private static final int[][] FROZEN = {
        {47, 879585844}, {47, 1837840082}, {30, 108786125}, {70, 134115069}, {41, -2139735396}, {31, -1111339234},
        {28, 24271163}, {50, -1072682256}, {0, 0}};

    /**
     * The scenarios write exactly the recorded writes ({@link #FROZEN}): a record, not a rule, so that any change to
     * what they write shows here.
     */
    @Test
    void theScenariosWriteAsRecordedWithTheHoldSeam() throws IniParsingException {
        List<Scenario> scenarios = scenarios();
        assertEquals(FROZEN.length, scenarios.size());
        for (int s = 0; s < scenarios.size(); s++) {
            Scenario scenario = scenarios.get(s);
            List<String> lines = new ArrayList<>();
            for (Write write : writes(scenario, false)) {
                lines.add(write.toString());
            }
            assertEquals(FROZEN[s][0], lines.size(), scenario.name);
            assertEquals(FROZEN[s][1], String.join(";", lines).hashCode(), scenario.name);
        }
    }

    /** Rows 3 and 2 in turn, column by column, eight seconds each. */
    static void highRowsByColumn(VeLiveDyno dyno) {
        dyno.run(VeLiveDyno.hold(HIGH_ROW, 0), 2);
        dyno.startLive();
        for (int col = 0; col < RPM_BINS.length; col++) {
            dyno.run(VeLiveDyno.hold(HIGH_ROW, col), 8);
            dyno.run(VeLiveDyno.hold(BELOW_ROW, col), 8);
        }
    }

    /** Reversion-like readings on the rear from {@code fromKpa}: lean by the gain, chattering by twice the amount. */
    static VeLiveDyno.Reversion chatter(double gain, double amount, double fromKpa) {
        return (c, time, rpm, load, reading) -> c != 0 || load < fromKpa ? reading
            : reading * gain + ((long) Math.floor(time / 0.025) % 2 == 0 ? amount : -amount);
    }

    /** The first time each cell got fuel added. */
    private static Map<String, Write> firstAdditions(List<Write> writes) {
        Map<String, Write> first = new java.util.LinkedHashMap<>();
        for (Write write : writes) {
            if (write.adds()) {
                first.putIfAbsent(write.cylinder + "/" + write.row + "/" + write.col, write);
            }
        }
        return first;
    }

    @Test
    void aWriteOnlyFlaggedReadingsMadeDueDelaysNoOtherAddition() throws IniParsingException {
        // The rear is rich at high load and its reversion reads about on target; the gate also flags the front, which
        // really reads lean there. The front's 3/0 gets fuel the hold kept from it before.
        VeLiveDyno.Truth rearRich = (c, rpm, load) -> c == 0 && load >= 80 ? 0.93
            : VeLiveSessionTest.SMOOTH.ratio(c, rpm, load);
        Scenario scenario = new Scenario("rear rich at high load, reversion about on target, STFT", rearRich, true,
            chatter(1.07, 0.06, 80), VeReversionHighLoadTest::highRowsByColumn, 2);
        Result before = run(scenario, false);
        Result after = run(scenario, true);
        Map<String, Write> old = firstAdditions(before.writes);
        Map<String, Write> now = firstAdditions(after.writes);
        assertTrue(now.containsKey("1/3/0") && !old.containsKey("1/3/0"), String.valueOf(now));
        // That write keeps every other write's pace ([tag:ve_reversion_adds_fuel]): no cell gets its fuel later.
        for (Map.Entry<String, Write> cell : old.entrySet()) {
            Write was = cell.getValue();
            Write is = now.get(cell.getKey());
            assertNotNull(is, "no addition any more: " + was);
            assertTrue(is.time <= was.time + 1e-9, "later than before: " + is + " / " + was);
        }
        System.out.println("RV1 " + compare(scenario, false));
    }

    @Test
    void aCellFedOnFlaggedReadingsLosesFuelOnItsOwnRichReadingsAndStillGetsFuelOnLeanOnes()
            throws IniParsingException {
        // The rear's reversion reads 15 % lean at high load: the rule feeds the held 3/0 on those readings. Later the
        // clean readings there read it rich: its own flagged fuel does not hold it ([tag:ve_flagged_fuel_excess]), so
        // fuel comes out as from any rich cell, and lean readings there still add fuel. (With the hold as it was the
        // cell gets 73.6 at 3.2 s and 80.8 at 4.9 s, and from 6.4 s on loses fuel too: it is not held there any more.)
        // Seed 4: with seed 1 the clean data's addition, which goes out on the next tick
        // ([tag:ve_high_load_addition_now]), comes before any flagged one, so that cell is never fed on flagged
        // readings.
        VeLiveDyno.Truth frontLean = (c, rpm, load) -> c == 1 && load >= 80 ? 1.08
            : VeLiveSessionTest.SMOOTH.ratio(c, rpm, load);
        Scenario scenario = new Scenario("front lean at high load, rear reversion, STFT", frontLean, true,
            chatter(1.15, 0.04, 80), VeReversionHighLoadTest::highRowsByColumn, 4);
        Result before = run(scenario, false);
        Result after = run(scenario, true);
        Write cell = new Write(new double[]{0, 0, HIGH_ROW, 0, 0, 0});
        assertTrue(after.dyno.tunes.get(0).flaggedFuel(HIGH_ROW, 0) > 1, "fed on flagged readings");
        assertTrue(after.writes.stream().anyMatch(w -> w.sameCell(cell) && w.adds()
            && before.writes.stream().noneMatch(o -> o.toString().equals(w.toString()))), "fuel the hold kept back");
        double removal = after.writes.stream().filter(w -> w.sameCell(cell) && !w.adds()).mapToDouble(w -> w.time)
            .min().orElse(Double.NaN);
        assertFalse(Double.isNaN(removal), "its own rich readings take fuel out: " + after.writes);
        // Lean readings there add fuel before the rich ones take it out, and again after: a cell 3 % or more off gets
        // its whole change from 10 readings ([tag:ve_fast_rule]), so 3/0 has 78.2 at 3.2 s and 81.0 at 4.7 s, loses
        // fuel from 6.5 s on (79.4) and gets it again at 6.8 s (79.9) and 9.3 s (77.3).
        assertTrue(after.writes.stream().anyMatch(w -> w.sameCell(cell) && w.adds() && w.time > 3
                && w.time < removal), "a lean reading gets fuel before the first removal: " + after.writes);
        assertTrue(after.writes.stream().anyMatch(w -> w.sameCell(cell) && w.adds() && w.time > removal),
            "a lean reading still gets fuel after the first removal: " + after.writes);
        System.out.println("RV1 " + compare(scenario, false));
    }

    /**
     * Fuel is taken out of a table only {@link VeLiveWriter#WRITE_INTERVAL} after the last write of any kind to it,
     * also after a write that only flagged readings made due and that moves no other pace: so the frames behind a
     * removal ran with the table's newest fuel that long. Without the averaged hold too (the default). A clean
     * high-load addition sent outside the pace counts so only for the cells it changed
     * ([tag:ve_high_load_addition_now]); in these runs none falls within a second before another cell's removal.
     */
    @Test
    void fuelIsTakenOutOnlyASecondAfterTheLastWriteToItsTable() throws IniParsingException {
        VeLiveDyno.Truth rearRich = (c, rpm, load) -> c == 0 && load >= 80 ? 0.93
            : VeLiveSessionTest.SMOOTH.ratio(c, rpm, load);
        VeLiveDyno.Truth frontRich = (c, rpm, load) -> c == 1 && load >= 80 ? 0.92
            : VeLiveSessionTest.SMOOTH.ratio(c, rpm, load);
        List<Scenario> list = Arrays.asList(
            new Scenario("rear rich at high load, reversion about on target, STFT", rearRich, true,
                chatter(1.07, 0.06, 80), VeReversionHighLoadTest::highRowsByColumn, 2),
            new Scenario("front rich at high load, rear reversion, STFT", frontRich, true,
                chatter(1.15, 0.04, 80), VeReversionHighLoadTest::highRowsByColumn, 20));
        int flaggedOnly = 0;
        for (Scenario scenario : list) {
            Result result = run(scenario, true);
            List<Write> writes = result.writes;
            for (Write removal : writes) {
                if (removal.adds()) {
                    continue;
                }
                for (Write write : writes) {
                    assertFalse(write.cylinder == removal.cylinder && write.time < removal.time
                        && removal.time - write.time < VeLiveWriter.WRITE_INTERVAL - 1e-9,
                        scenario.name + ": " + removal + " after " + write);
                }
            }
            flaggedOnly += result.flaggedOnlyWrites;
        }
        assertTrue(flaggedOnly > 0, "writes that only flagged readings made due ran");
    }

    /**
     * A removal that waited only for its table to settle after a write that moved no pace moves the decisions' pace
     * no further than to when it first became due, as it would have gone out then without that write: so no addition
     * waits longer for it. The front's cell {@link #QUEUED_ROW}/{@link #QUEUED_COL} collects rich data while locked
     * and is unlocked once the ECU holds the front's write of flagged readings alone (0.3 s and 0.6 s uploads), so
     * its removal is due less than {@link VeLiveWriter#WRITE_INTERVAL} after that write. No fuel goes out at high
     * load (leaner limits there 0), so nothing else moves the pace.
     */
    @Test
    void aRemovalThatWaitedForItsTableToSettleMovesNoPaceBeyondWhenItWasDue() throws IniParsingException {
        for (double upload : new double[]{0.3, 0.6}) {
            VeLiveDyno.Truth truth = (c, rpm, load) -> c == 1 && rpm == RPM_BINS[QUEUED_COL]
                && load == LOAD_BINS_KPA[QUEUED_ROW] ? 0.92 : c == 0 && load >= 80 ? 0.93 : load < 60 ? 1.08
                : VeLiveSessionTest.SMOOTH.ratio(c, rpm, load);
            VeLiveDyno dyno = new VeLiveDyno(2, truth, upload);
            dyno.stft = true;
            dyno.limit(VeLiveWriterTest.limits(5, 0, 15, 0));
            dyno.reversion = chatter(1.07, 0.06, 80);
            dyno.tunes.get(1).setLocked(QUEUED_ROW, QUEUED_COL, true);
            // The rear's cell there too: it reads 8 % lean and keeps half of its data, so its additions would join
            // every write of the first seconds and none would be of flagged readings alone.
            dyno.tunes.get(0).setLocked(QUEUED_ROW, QUEUED_COL, true);
            dyno.run(VeLiveDyno.hold(QUEUED_ROW, QUEUED_COL), 4);
            dyno.run(VeLiveDyno.hold(HIGH_ROW, 0), 2);
            dyno.startLive();
            while (!(dyno.writer.inFlight() && dyno.session.lastSentForUnitTest != null
                    && dyno.session.lastSentForUnitTest.flaggedOnly()) && dyno.time < 20) {
                dyno.run(VeLiveDyno.hold(HIGH_ROW, 0), VeLiveDyno.TICK);
            }
            VeLiveSession.Write flight = dyno.session.lastSentForUnitTest;
            assertTrue(dyno.writer.inFlight() && flight.flaggedOnly(), "a write of flagged readings alone uploads");
            while (dyno.writer.inFlight()) {
                tick(dyno, VeLiveDyno.hold(HIGH_ROW, 0));
            }
            dyno.tunes.get(1).setLocked(QUEUED_ROW, QUEUED_COL, false);
            double pace = dyno.writer.sentAtForUnitTest();
            double sentAt = Double.NaN;
            while (dyno.session.lastSentForUnitTest == flight && dyno.time < 20) {
                sentAt = tick(dyno, VeLiveDyno.hold(HIGH_ROW, 0));
            }
            VeLiveSession.Write write = dyno.session.lastSentForUnitTest;
            String where = String.format(Locale.ROOT, "%.1f s uploads: %s", upload, describe(write));
            assertTrue(write.changes.stream().allMatch(c -> c.table == 1 && c.row == QUEUED_ROW && c.col == QUEUED_COL
                && c.newVe < c.oldVe && !Double.isNaN(c.deferredSince)), "a removal waited for its table to settle: "
                + where);
            double due = write.changes.get(0).deferredSince;
            assertTrue(due > pace && due < sentAt, where);
            assertEquals(Math.max(pace, due), dyno.writer.sentAtForUnitTest(), 1e-9, where);
        }
    }

    /**
     * With the averaged hold (between the decisions), a change that only flagged readings made due moves no addition
     * pace of its table, also when it rides in one write with clean changes of the other table.
     */
    @Test
    void aFlaggedChangeInAMixedWriteMovesNoAdditionPaceOfItsTable() throws IniParsingException {
        VeLiveDyno.Truth frontLean = (c, rpm, load) -> c == 1 && load >= 80 ? 1.08
            : VeLiveSessionTest.SMOOTH.ratio(c, rpm, load);
        int mixed = 0;
        for (long seed : new long[]{3, 4}) {
            VeLiveDyno dyno = new VeLiveDyno(seed, frontLean, 0.3);
            dyno.stft = true;
            dyno.reversion = chatter(1.15, 0.04, 80);
            for (VeAutotune tune : dyno.tunes) {
                tune.averageHold = true;
            }
            List<String> problems = new ArrayList<>();
            int[] count = {0};
            VeLiveSession.Write[] seen = {null};
            double[][] before = {null};
            dyno.onWrite = w -> {
                VeLiveSession.Write last = dyno.session.lastSentForUnitTest;
                if (last == seen[0]) {
                    return;
                }
                // The write sent before this edit has its pace set by now.
                if (last != null && before[0] != null) {
                    for (int t = 0; t < 2; t++) {
                        int table = t;
                        boolean onlyFlagged = last.changes.stream().anyMatch(c -> c.table == table)
                            && last.changes.stream().filter(c -> c.table == table).allMatch(c -> c.flagged);
                        boolean other = last.changes.stream().anyMatch(c -> c.table != table && !c.flagged);
                        if (onlyFlagged && other) {
                            count[0]++;
                            if (dyno.writer.addedAtForUnitTest(table) != before[0][table]) {
                                problems.add(String.format(Locale.ROOT, "table %d: added at %.3f, was %.3f", table,
                                    dyno.writer.addedAtForUnitTest(table), before[0][table]));
                            }
                        }
                    }
                }
                seen[0] = last;
                before[0] = new double[]{dyno.writer.addedAtForUnitTest(0), dyno.writer.addedAtForUnitTest(1)};
            };
            holdEveryCell(dyno);
            assertTrue(problems.isEmpty(), "seed " + seed + ": " + problems);
            mixed += count[0];
        }
        assertTrue(mixed > 0, "a write carried a flagged change of one table with clean changes of the other");
    }

    /** The cell that collects lean data while locked, far from the warning row's first column. */
    static final int QUEUED_ROW = 1;
    static final int QUEUED_COL = 3;

    /**
     * Without the averaged hold (the default): both cylinders lean at part load, the rear rich at high load with its
     * reversion about on target, so the front's 3/0 gets fuel on flagged readings alone (seed 2), in a write that takes
     * 1.5 s to reach the ECU; no fuel goes out at high load (leaner limits there 0). Cell {@link #QUEUED_ROW}/{@link
     * #QUEUED_COL} of both tables collected lean data while locked; the one of {@code table} is unlocked on the tick
     * that write goes out, and the next tick, with the engine far from it, finds it due. Returned after that tick; {@code dueAt} gets that tick's time.
     */
    static VeLiveDyno flaggedOnlyUpload(int table, double[] dueAt) throws IniParsingException {
        return flaggedOnlyUpload(table, dueAt, 0, new double[]{1.08});
    }

    /**
     * {@link #flaggedOnlyUpload(int, double[])}, with the cell unlocked only after {@code ticks} ticks of the upload,
     * and both cylinders' need below 60 kPa read from {@code partLoad} (1.08 at first), so a test can change it.
     */
    static VeLiveDyno flaggedOnlyUpload(int table, double[] dueAt, int ticks, double[] partLoad)
            throws IniParsingException {
        VeLiveDyno.Truth truth = (c, rpm, load) -> c == 0 && load >= 80 ? 0.93 : load < 60 ? partLoad[0]
            : VeLiveSessionTest.SMOOTH.ratio(c, rpm, load);
        VeLiveDyno dyno = new VeLiveDyno(2, truth, 1.5);
        dyno.stft = true;
        // No fuel goes out at high load, so the rear's rich high-load cell changes no write here.
        dyno.limit(VeLiveWriterTest.limits(5, 0, 15, 0));
        dyno.reversion = chatter(1.07, 0.06, 80);
        dyno.tunes.get(0).setLocked(QUEUED_ROW, QUEUED_COL, true);
        dyno.tunes.get(1).setLocked(QUEUED_ROW, QUEUED_COL, true);
        dyno.run(VeLiveDyno.hold(QUEUED_ROW, QUEUED_COL), 4);
        dyno.run(VeLiveDyno.hold(HIGH_ROW, 0), 2);
        dyno.startLive();
        while (!(dyno.writer.inFlight() && dyno.session.lastSentForUnitTest != null
                && dyno.session.lastSentForUnitTest.flaggedOnly()) && dyno.time < 20) {
            dyno.run(VeLiveDyno.hold(HIGH_ROW, 0), VeLiveDyno.TICK);
        }
        VeLiveSession.Write flight = dyno.session.lastSentForUnitTest;
        assertTrue(dyno.writer.inFlight() && flight.flaggedOnly(), "a write of flagged readings alone uploads");
        assertTrue(flight.changes.stream().allMatch(c -> c.table == 1 && c.row == HIGH_ROW && c.col == 0),
            describe(flight));
        for (int i = 0; i < ticks; i++) {
            tick(dyno, VeLiveDyno.hold(HIGH_ROW, 0));
            assertTrue(dyno.writer.inFlight(), "still uploading after " + (i + 1) + " ticks");
        }
        dyno.tunes.get(table).setLocked(QUEUED_ROW, QUEUED_COL, false);
        // The tick a clean addition there is due, while the upload goes on.
        int edits = dyno.ecu.edits;
        dueAt[0] = tick(dyno, VeLiveDyno.hold(HIGH_ROW, 0));
        assertEquals(edits, dyno.ecu.edits);
        assertTrue(dyno.writer.inFlight());
        assertTrue(queuedCell(dyno.session.adding(dyno.engine.judgedTime, null, false), table),
            "the clean addition is due during the upload");
        return dyno;
    }

    /** Runs the dyno up to and with its next tick of the writer; that tick's time. */
    static double tick(VeLiveDyno dyno, VeLiveDyno.Scenario scenario) {
        double before = dyno.writer.tickedAtForUnitTest();
        while (dyno.writer.tickedAtForUnitTest() == before) {
            dyno.run(scenario, VeLiveDyno.PLANT_STEP);
        }
        return dyno.writer.tickedAtForUnitTest();
    }

    static boolean queuedCell(VeLiveSession.Write write, int table) {
        return write != null && write.changes.stream().anyMatch(c -> c.table == table && c.row == QUEUED_ROW
            && c.col == QUEUED_COL && c.newVe > c.oldVe && !c.flagged);
    }

    static String describe(VeLiveSession.Write write) {
        StringBuilder text = new StringBuilder();
        for (VeLiveSession.Change c : write.changes) {
            text.append(String.format(Locale.ROOT, "[table %d %d/%d %.1f->%.1f%s]", c.table, c.row, c.col, c.oldVe,
                c.newVe, c.flagged ? " flagged" : ""));
        }
        return text.toString();
    }

    /**
     * Without the averaged hold (the default), a fuel addition that becomes due while a write of flagged readings alone
     * uploads waits for it and goes out on the tick that sees the ECU hold it, also when what made it due ended during
     * the upload: in the other cylinder's table and in the same one. Its pace counts from when it became due, so the
     * write after it may go {@link VeLiveWriter#WRITE_INTERVAL} after that, as without the wait.
     */
    @Test
    void anAdditionDueWhileAFlaggedOnlyWriteUploadsGoesOutOnceTheEcuHoldsIt() throws IniParsingException {
        for (int table : new int[]{0, 1}) {
            String which = table == 0 ? "the other table" : "the same table";
            double[] dueAt = {Double.NaN};
            VeLiveDyno dyno = flaggedOnlyUpload(table, dueAt);
            VeLiveSession.Write flight = dyno.session.lastSentForUnitTest;
            int confirmed = dyno.session.writes;
            boolean lapsed = false;
            while (dyno.session.writes == confirmed && dyno.time < 20) {
                lapsed |= !queuedCell(dyno.session.adding(dyno.engine.judgedTime, null, false), table);
                // The engine rides to the cell: its new data end the pass that made it due.
                tick(dyno, VeLiveDyno.hold(QUEUED_ROW, QUEUED_COL));
            }
            assertTrue(lapsed, which + ": not due any more before the ECU holds the write");
            VeLiveSession.Write sent = dyno.session.lastSentForUnitTest;
            double confirmedAt = dyno.writer.tickedAtForUnitTest();
            assertTrue(sent != flight && queuedCell(sent, table), which + ": nothing for the cell on the tick at "
                + String.format(Locale.ROOT, "%.3f that saw the ECU hold the write, due since %.3f", confirmedAt,
                dueAt[0]) + (sent == flight ? "" : ": " + describe(sent)));
            assertTrue(dyno.writer.inFlight());
            assertEquals(dueAt[0], dyno.writer.sentAtForUnitTest(), 1e-9, which + ": the pace counts from when it "
                + "was due");
            assertTrue(dueAt[0] < confirmedAt - VeLiveDyno.TICK);
            // The next write may go a second after it was due, not a second after it went out.
            int sentWrites = dyno.session.writes;
            VeLiveSession.Write queued = sent;
            double next = Double.NaN;
            while (Double.isNaN(next) && dyno.time < 30) {
                double at = tick(dyno, VeLiveDyno.hold(QUEUED_ROW, QUEUED_COL));
                if (dyno.session.lastSentForUnitTest != queued) {
                    next = at;
                }
            }
            assertTrue(dyno.session.writes > sentWrites);
            assertTrue(next - dueAt[0] >= VeLiveWriter.WRITE_INTERVAL - 1e-9, which + ": " + next);
            System.out.println(String.format(Locale.ROOT, "RV3 %s: due at %.3f, sent at %.3f, next write at %.3f",
                which, dueAt[0], confirmedAt, next));
        }
    }

    /**
     * Without the averaged hold, an addition that waited for an upload of flagged readings alone goes out on the tick
     * that sees the ECU hold it with at least the VE it was due with: it would have gone out then with that VE, so the
     * wait never leaves the cell with less fuel. Rear rich at high load, flagged readings at high load, no fuel taken
     * out at high load (leaner limits there 0); seed 19 with 0.6 s uploads and seed 25 with 0.9 s uploads.
     */
    @Test
    void anAdditionThatWaitedForAFlaggedOnlyUploadGoesOutWithAtLeastItsValue() throws IniParsingException {
        List<String> problems = new ArrayList<>();
        // Seed 25 instead of 20: a written cell keeps half of its data, and seed 20's ride has no addition waiting.
        int waited = waitedAdditions(19, 0.6, problems) + waitedAdditions(25, 0.9, problems);
        assertTrue(problems.isEmpty(), problems.toString());
        assertTrue(waited >= 2, "additions that waited: " + waited);
    }

    /**
     * The high rows cell by cell, the rear rich at high load: every clean addition that waited for an upload and whose
     * cell still holds the VE it was due on, against the write that followed; what went out with less goes into
     * {@code problems}. The number of such additions.
     */
    private static int waitedAdditions(long seed, double upload, List<String> problems) throws IniParsingException {
        VeLiveDyno.Truth rearRichHigh = (c, rpm, load) -> c == 0 && load >= 80 ? 0.93
            : VeLiveSessionTest.SMOOTH.ratio(c, rpm, load);
        VeLiveDyno dyno = new VeLiveDyno(seed, rearRichHigh, upload);
        dyno.stft = true;
        dyno.limit(VeLiveWriterTest.limits(5, 0, 15, 0));
        dyno.reversion = chatter(1.07, 0.06, 80);
        VeLiveSession.Write[] seen = {null, null};
        int[] count = {0};
        VeLiveDyno.Scenario[] at = {VeLiveDyno.hold(HIGH_ROW, 0)};
        VeLiveDyno.Scenario watched = time -> {
            if (dyno.session != null) {
                VeLiveSession.Write sent = dyno.session.lastSentForUnitTest;
                boolean dropped = seen[0] != null && sent == seen[1] && dyno.writer.waitingForUnitTest() == null
                    && !dyno.writer.inFlight();
                if (seen[0] != null && (sent != seen[1] || dropped)) {
                    for (VeLiveSession.Change queued : seen[0].changes) {
                        if (queued.flagged
                                || dyno.tunes.get(queued.table).ve.values[queued.row][queued.col] != queued.oldVe) {
                            // Flagged, or the cell of the write the ECU took.
                            continue;
                        }
                        count[0]++;
                        VeLiveSession.Change out = sent == seen[1] ? null : sent.changes.stream()
                            .filter(c -> same(c, queued)).findFirst().orElse(null);
                        if (out == null || out.newVe < queued.newVe - 1e-9) {
                            problems.add(String.format(Locale.ROOT, "seed %d, %.1f s uploads: table %d %d/%d waited "
                                + "with %.1f -> %.1f, at %.3f %s", seed, upload, queued.table, queued.row, queued.col,
                                queued.oldVe, queued.newVe, time, out == null ? "nothing went out"
                                : String.format(Locale.ROOT, "%.1f -> %.1f went out", out.oldVe, out.newVe)));
                        }
                    }
                }
                seen[1] = sent;
                seen[0] = dyno.writer.waitingForUnitTest();
            }
            return at[0].at(time);
        };
        dyno.run(watched, 2);
        dyno.startLive();
        for (int col = 0; col < RPM_BINS.length; col++) {
            at[0] = VeLiveDyno.hold(HIGH_ROW, col);
            dyno.run(watched, 8);
            at[0] = VeLiveDyno.hold(BELOW_ROW, col);
            dyno.run(watched, 8);
        }
        return count[0];
    }

    private static boolean same(VeLiveSession.Change a, VeLiveSession.Change b) {
        return a.table == b.table && a.row == b.row && a.col == b.col;
    }

    /**
     * Without the averaged hold, the cells of the write of flagged readings alone that is in flight never wait for it,
     * and an addition that waited counts its pace from when it became due itself, not from when something else began
     * to wait: the queued cell is unlocked four ticks into the upload.
     */
    @Test
    void theWaitOfAnAdditionCountsFromWhenItBecameDueItself() throws IniParsingException {
        double[] dueAt = {Double.NaN};
        VeLiveDyno dyno = flaggedOnlyUpload(0, dueAt, 4, new double[]{1.08});
        VeLiveSession.Write flight = dyno.session.lastSentForUnitTest;
        double firstTick = Double.NaN;
        List<String> inFlightQueued = new ArrayList<>();
        int confirmed = dyno.session.writes;
        while (dyno.session.writes == confirmed && dyno.time < 20) {
            VeLiveSession.Write waiting = dyno.writer.waitingForUnitTest();
            if (waiting != null && waiting.changes.stream().anyMatch(c -> flight.changes.stream()
                    .anyMatch(f -> same(f, c)))) {
                inFlightQueued.add(String.format(Locale.ROOT, "%.3f", dyno.writer.tickedAtForUnitTest()));
            }
            tick(dyno, VeLiveDyno.hold(QUEUED_ROW, QUEUED_COL));
        }
        VeLiveSession.Write sent = dyno.session.lastSentForUnitTest;
        assertTrue(sent != flight && queuedCell(sent, 0), describe(sent));
        assertTrue(inFlightQueued.isEmpty(), "the cell in flight waited for itself at " + inFlightQueued);
        assertEquals(dueAt[0], dyno.writer.sentAtForUnitTest(), 1e-9, String.format(Locale.ROOT, "the pace counts "
            + "from when the addition was due, %.3f", dueAt[0]));
    }

    /**
     * With the averaged hold, additions of flagged readings alone that an averaged hold made due do not set the tables
     * apart ([tag:ve_reversion_adds_fuel]): the code without the rule never sent them. The point jitters by 120 rpm
     * at 1 Hz in the warning row, so only the averaged point holds; in a warning row that hold makes an addition due in
     * the session's own decisions ([tag:ve_idle_average_hold]). The rear's cell {@link #QUEUED_ROW}/{@link
     * #QUEUED_COL} collected lean data while locked and is unlocked when the front's flagged-only addition is due, so a
     * clean decision of the rear goes out in the same write.
     */
    @Test
    void flaggedOnlyAdditionsOfAnAveragedHoldDoNotSetTheTablesApart() throws IniParsingException {
        VeLiveDyno.Truth truth = (c, rpm, load) -> c == 0 && load >= 80 ? 0.93 : load < 60 ? 1.08
            : VeLiveSessionTest.SMOOTH.ratio(c, rpm, load);
        VeLiveDyno dyno = new VeLiveDyno(2, truth, 0.3);
        dyno.stft = true;
        dyno.reversion = chatter(1.07, 0.06, 80);
        for (VeAutotune tune : dyno.tunes) {
            tune.averageHold = true;
            tune.setLocked(QUEUED_ROW, QUEUED_COL, true);
        }
        VeLiveDyno.Scenario wobble = time -> new double[]{RPM_BINS[0] + 120 * Math.sin(2 * Math.PI * time),
            LOAD_BINS_KPA[HIGH_ROW], 30, 0};
        dyno.run(VeLiveDyno.hold(QUEUED_ROW, QUEUED_COL), 4);
        dyno.run(wobble, 2);
        dyno.startLive();
        boolean[] unlocked = {false};
        VeLiveSession.Write[] first = {null};
        VeLiveDyno.Scenario watched = time -> {
            if (!unlocked[0] && !dyno.writer.inFlight()) {
                VeLiveSession.Write extra = dyno.session.adding(dyno.engine.judgedTime, new boolean[]{true, true},
                    true);
                if (extra != null && extra.flaggedOnly()
                        && extra.changes.stream().allMatch(c -> c.table == 1 && c.row == HIGH_ROW)) {
                    dyno.tunes.get(0).setLocked(QUEUED_ROW, QUEUED_COL, false);
                    unlocked[0] = true;
                }
            }
            if (first[0] == null) {
                first[0] = dyno.session.lastSentForUnitTest;
            }
            return wobble.at(time);
        };
        dyno.run(watched, 6);
        assertTrue(unlocked[0], "the front's flagged-only addition came due");
        VeLiveSession.Write write = first[0];
        assertNotNull(write);
        assertTrue(queuedCell(write, 0), describe(write));
        assertTrue(write.changes.stream().anyMatch(c -> c.table == 1 && c.flagged), describe(write));
        assertFalse(dyno.writer.tablesApartForUnitTest(), describe(write));
    }
}
