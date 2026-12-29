package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.rusefi.autotune.AutotuneTestModel.LOAD_BINS_KPA;
import static com.rusefi.autotune.AutotuneTestModel.RPM_BINS;
import static com.rusefi.autotune.AutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Fuel is taken out only as far as a cell reads rich beyond what fuel added on flagged readings next to it can explain
 * ([tag:ve_flagged_fuel_excess]); a cell's own such fuel comes out on its own rich readings as any fuel does.
 */
class FlaggedFuelTest {
    private static final boolean METRIC = true;
    private static final double FRAME = Autotune.NOMINAL_FRAME_SECONDS;
    /** The test tables' warning row (90 kPa) and the row below it (70 kPa). */
    private static final int HIGH_ROW = 3;
    private static final int BELOW_ROW = 2;

    private static Autotune rear() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        Autotune tune = AutotuneTestModel.withTestLimits(new Autotune(ini, AutotuneTestModel.image(METRIC),
            ini.getVeAnalyzeMaps().get(0)));
        tune.setLimits(AutotuneTestModel.TEST_LIMITS);
        return tune;
    }

    /** [tag:ve_lug_filter] Holds 1000 rpm from 55 kPa for another rule: the lugging filter is off. */
    private static Autotune withoutLugFilter(Autotune tune) {
        tune.setLimits(tune.limits().withoutLugFilter());
        return tune;
    }

    /** {@code count} clean frames at a point that read {@code lambda} against a target of 1. */
    private static void learn(Autotune tune, double rpm, double load, double lambda, int count) {
        Map<String, Double> f = frame(METRIC, rpm, load, lambda, lambda);
        for (int i = 0; i < count; i++) {
            tune.learn(f, f.get("veAnalyzeAfrLambda1"), f.get("lambdaValue"), null, null, false, true, FRAME);
        }
    }

    /** Full weight at a cell's own breakpoint. */
    private static void cell(Autotune tune, int row, int col, double lambda) {
        learn(tune, RPM_BINS[col], LOAD_BINS_KPA[row], lambda, 30);
    }

    /** The removal the data asks for at full weight, from the factor times 1 + E, without a step limit. */
    private static double fromFactor(Autotune tune, double old, double factor) {
        double grid = tune.grid();
        return Math.rint(old * factor / grid) * grid;
    }

    @Test
    void rebuildKeepsOnlyFlaggedFuelAndApplyRecordsItsRemoval() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        ConfigurationImage image = AutotuneTestModel.image(true);
        AutotuneSession before = new AutotuneSession(ini, image);
        Autotune rear = before.selectedReview(new boolean[]{true, true}).plan.tables.get(0).tune;
        rear.flaggedFuelSent(1, 1, 50, 55, Double.NaN);
        cell(rear, 1, 1, .9);
        ApplyReview review = before.selectedReview(new boolean[]{true, true});
        CellProposal removal = review.plan.tables.get(0).cells[1][1];
        assertTrue(removal.takesOut());
        AutotuneSession next = new AutotuneSession(ini, image);
        next.inheritFlaggedFuel(before, true);
        AutotuneSession.Result result = next.snapshot();
        assertEquals(10, result.tables.get(0).cell(1, 1).flaggedFuelPercent, 1e-9);
        assertEquals(0, result.tables.get(1).cell(1, 1).flaggedFuelPercent);
        assertEquals(0, result.tables.get(0).cell(1, 1).hits);
        next.recordAppliedFuel(review);
        assertEquals(10, before.snapshot().tables.get(0).cell(1, 1).flaggedFuelPercent, 1e-9);
        assertTrue(next.snapshot().tables.get(0).cell(1, 1).flaggedFuelPercent < 10);
        review.plan.write(image);
        assertFalse(before.resumePreview(image, true));
        assertTrue(before.resumePreview(AutotuneTestModel.image(true), true));
        AutotuneSession different = new AutotuneSession(ini, image);
        different.inheritFlaggedFuel(before, true);
        assertEquals(0, different.snapshot().tables.get(0).cell(1, 1).flaggedFuelPercent);
    }

    @Test
    void aStepOnlyOneGridStepLargerStillLetsFuelOutLessByWhatItExplains() throws IniParsingException {
        // The flagged readings made the corner's step one grid step larger than its clean data asked for. Its
        // neighbours take out less by what that explains; the corner's own rich reading takes out as it reads.
        Autotune tune = withoutLugFilter(rear());
        Autotune plain = withoutLugFilter(rear());
        plain.ignoreFlaggedFuelForUnitTest();
        for (Autotune t : Arrays.asList(tune, plain)) {
            t.flaggedFuelSent(HIGH_ROW, 0, 50, 50.1, 50);
            cell(t, HIGH_ROW, 0, 0.99);
            cell(t, BELOW_ROW, 0, 0.96);
            cell(t, BELOW_ROW, 1, 0.96);
        }
        assertEquals(50.1 / 50, tune.flaggedFuel(HIGH_ROW, 0), 1e-12);
        assertEquals(0.002, tune.flaggedExcess(BELOW_ROW, 1), 1e-12, "the diagonal neighbour, in the row below");
        assertEquals(0, tune.flaggedExcess(1, 1), 1e-12, "two rows away");
        assertEquals(0, tune.flaggedExcess(HIGH_ROW, 0), 0, "the cell's own flagged fuel does not count");
        same(plain.proposal(HIGH_ROW, 0), tune.proposal(HIGH_ROW, 0), "the fed cell itself");
        int[][] cells = {{BELOW_ROW, 0}, {BELOW_ROW, 1}};
        for (int[] c : cells) {
            CellProposal cell = tune.proposal(c[0], c[1]);
            CellProposal was = plain.proposal(c[0], c[1]);
            String where = c[0] + "/" + c[1];
            assertTrue(cell.takesOut(), where + " " + cell.status);
            assertEquals(0.002, cell.flaggedExcess, 1e-12);
            assertEquals(was.factor, cell.factor, 1e-12, "the factor shown is the one measured");
            assertEquals(fromFactor(tune, 50, cell.factor * 1.002), cell.newVe, 1e-9, where);
            assertEquals(fromFactor(tune, 50, was.factor), was.newVe, 1e-9, where);
            assertEquals(was.newVe + 0.1, cell.newVe, 1e-9, where + ": less by what the excess explains");
        }
    }

    @Test
    void aCellRichBeyondTheExcessLosesTheCorrectedAmountWithinTheUsualLimits() throws IniParsingException {
        Autotune tune = withoutLugFilter(rear());
        tune.flaggedFuelSent(HIGH_ROW, 0, 50, 51, Double.NaN);
        cell(tune, BELOW_ROW, 0, 0.90);
        cell(tune, HIGH_ROW, 1, 0.93);
        assertEquals(0.02, tune.flaggedExcess(BELOW_ROW, 0), 1e-12);
        // Within the step limits: 5 % per update here, 2 % at high load.
        CellProposal below = tune.proposal(BELOW_ROW, 0);
        assertEquals(CellProposal.Status.LIMITED, below.status);
        assertEquals(47.5, below.newVe, 1e-9);
        CellProposal high = tune.proposal(HIGH_ROW, 1);
        assertEquals(CellProposal.Status.LIMITED, high.status);
        assertEquals(49.0, high.newVe, 1e-9);
        // Without a step limit the whole corrected need: 50 x 0.90 x 1.02 = 45.9 in place of 45.0.
        tune.stepLimitForHarness = Double.POSITIVE_INFINITY;
        assertEquals(45.9, tune.proposal(BELOW_ROW, 0).newVe, 1e-9);
        assertEquals(fromFactor(tune, 50, tune.proposal(HIGH_ROW, 1).factor * 1.02),
            tune.proposal(HIGH_ROW, 1).newVe, 1e-9);
    }

    @Test
    void additionsAreUntouched() throws IniParsingException {
        Autotune tune = withoutLugFilter(rear());
        Autotune plain = withoutLugFilter(rear());
        plain.ignoreFlaggedFuelForUnitTest();
        for (Autotune t : Arrays.asList(tune, plain)) {
            t.flaggedFuelSent(HIGH_ROW, 0, 50, 57.5, Double.NaN);
            cell(t, HIGH_ROW, 0, 1.06);
            cell(t, HIGH_ROW, 1, 1.03);
            cell(t, BELOW_ROW, 0, 1.08);
            cell(t, BELOW_ROW, 1, 1.004);
        }
        for (int[] c : new int[][]{{HIGH_ROW, 0}, {HIGH_ROW, 1}, {BELOW_ROW, 0}, {BELOW_ROW, 1}}) {
            same(plain.proposal(c[0], c[1]), tune.proposal(c[0], c[1]), c[0] + "/" + c[1]);
        }
        assertTrue(Autotune.addsFuel(tune.proposal(BELOW_ROW, 0)));
    }

    private static void same(CellProposal expected, CellProposal actual, String where) {
        assertEquals(expected.status, actual.status, where);
        assertEquals(expected.newVe, actual.newVe, 0, where);
        assertEquals(expected.wantedPercent, actual.wantedPercent, 0, where);
        assertEquals(expected.factor, actual.factor, 0, where);
        assertEquals(expected.doneHeld, actual.doneHeld, where);
        assertEquals(expected.trimOnlyVe, actual.trimOnlyVe, 0, where);
    }

    @Test
    void aNeighbourThatReadsRichOnlyByTheFlaggedFuelIsHeldNotDoneTheFedCellIsNot() throws IniParsingException {
        Autotune tune = rear();
        Autotune plain = rear();
        plain.ignoreFlaggedFuelForUnitTest();
        for (Autotune t : Arrays.asList(tune, plain)) {
            t.flaggedFuelSent(HIGH_ROW, 0, 50, 57.5, Double.NaN);
            // 3/0 reads 13 % rich, as much as its 15 % explain; its neighbour reads rich within the tolerance.
            cell(t, HIGH_ROW, 0, 0.87);
            cell(t, BELOW_ROW, 1, 0.997);
            cell(t, 1, 1, 0.997);
        }
        // The fed cell's own rich reading takes fuel out as any cell's does.
        CellProposal fed = tune.proposal(HIGH_ROW, 0);
        assertFalse(fed.heldForFlaggedFuel(), fed.status + " " + fed.newVe);
        assertTrue(fed.takesOut(), fed.status + " " + fed.newVe);
        same(plain.proposal(HIGH_ROW, 0), fed, "the fed cell");
        CellProposal neighbour = tune.proposal(BELOW_ROW, 1);
        assertTrue(neighbour.heldForFlaggedFuel(), "not done: read with the flagged fuel taken away it is lean");
        assertEquals(CellProposal.Status.WITHIN_DEADBAND, tune.proposal(1, 1).status, "out of reach: done");
        assertTrue(tune.shownProposal(BELOW_ROW, 1).heldForFlaggedFuel());
        assertFalse(tune.shownProposal(HIGH_ROW, 0).heldForFlaggedFuel());
        // A done cell whose need stays within the tolerance with the flagged fuel taken away stays done.
        Autotune small = rear();
        small.flaggedFuelSent(HIGH_ROW, 0, 50, 50.05, Double.NaN);
        cell(small, BELOW_ROW, 1, 0.998);
        assertEquals(CellProposal.Status.WITHIN_DEADBAND, small.proposal(BELOW_ROW, 1).status);
    }

    /**
     * What a removal leaves of a cell's flagged fuel when it took nearly all of it out is not listed in Details: only
     * flagged fuel of more than one grid step of the table's VE is.
     */
    @Test
    void detailsLeaveOutARemainderOfFlaggedFuelBelowOneGridStep() throws IniParsingException {
        Autotune tune = rear();
        tune.flaggedFuelSent(HIGH_ROW, 0, 50, 57.5, Double.NaN);
        tune.flaggedFuelTakenOut(HIGH_ROW, 0, 57.5, 50.01);
        assertTrue(tune.flaggedFuel(HIGH_ROW, 0) > 1);
        assertEquals(0.1, tune.grid(), 1e-12);
        assertEquals(0, reported(tune));
        // One grid step of a VE of 50 is 0.2 %: +0.15 % is not listed, +0.4 % is.
        assertEquals(50, tune.ve.values[HIGH_ROW][0], 1e-9);
        Autotune step = rear();
        step.flaggedFuelSent(HIGH_ROW, 0, 50, 50 * 1.0015, Double.NaN);
        assertEquals(0, reported(step));
        Autotune above = rear();
        above.flaggedFuelSent(HIGH_ROW, 0, 50, 50 * 1.004, Double.NaN);
        assertEquals(.4, reported(above), 1e-9);
    }

    private double reported(Autotune tune) {
        return new AutotuneSession.Table(tune, java.util.Collections.emptyMap(), Double.NaN, null, 0)
            .cell(HIGH_ROW, 0).flaggedFuelPercent;
    }

    /**
     * The bound: the cells around fuel added on flagged readings (here at a corner, an edge and inside) are fed the same
     * frames as a table without that fuel, on an engine that needs 1.5 % less fuel than that table. Where they take
     * fuel out, none ends leaner than in that table; elsewhere every proposal is the same.
     */
    @Test
    void noRemovalGoesFurtherThanWithoutTheFlaggedFuel() throws IniParsingException {
        for (int[] fed : new int[][]{{HIGH_ROW, 0}, {HIGH_ROW, 2}, {1, 2}}) {
            for (double gain : new double[]{1.002, 1.03, 1.15}) {
                Autotune with = rear();
                Autotune without = rear();
                Autotune ignoring = rear();
                ignoring.ignoreFlaggedFuelForUnitTest();
                for (Autotune t : Arrays.asList(with, ignoring)) {
                    double old = t.ve.values[fed[0]][fed[1]];
                    double fedVe = Math.rint(old * gain / t.grid()) * t.grid();
                    t.ve.values[fed[0]][fed[1]] = fedVe;
                    t.flaggedFuelSent(fed[0], fed[1], old, fedVe, Double.NaN);
                }
                // Every point between the breakpoints.
                for (double load = LOAD_BINS_KPA[0]; load <= LOAD_BINS_KPA[3] + 1e-9; load += 5) {
                    for (double rpm = RPM_BINS[0]; rpm <= RPM_BINS[4] + 1e-9; rpm += 250) {
                        double truth = 0.985 * fuel(without, rpm, load) * (1 + 0.01 * Math.sin(rpm / 700 + load / 9));
                        for (Autotune t : Arrays.asList(with, without, ignoring)) {
                            learn(t, rpm, load, truth / fuel(t, rpm, load), 3);
                        }
                    }
                }
                String what = String.format(Locale.ROOT, "fed %d/%d x %.3f", fed[0], fed[1], gain);
                boolean leanerWithout = false;
                for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
                    for (int col = 0; col < RPM_BINS.length; col++) {
                        CellProposal cell = with.proposal(row, col);
                        CellProposal cf = without.proposal(row, col);
                        String where = what + ", cell " + row + "/" + col + ": " + cell.status + " " + cell.newVe
                            + " against " + cf.status + " " + cf.newVe;
                        if (Math.abs(row - fed[0]) > 1 || Math.abs(col - fed[1]) > 1) {
                            same(cf, cell, where);
                            continue;
                        }
                        assertTrue(cell.newVe >= cf.newVe - 1e-9, where);
                        leanerWithout |= ignoring.proposal(row, col).newVe < cf.newVe - 1e-9;
                    }
                }
                if (gain > 1.01) {
                    assertTrue(leanerWithout, what + ": without the rule some cell ends leaner");
                }
            }
        }
    }

    /**
     * A neighbour that reads richer than the cell would without the flagged fuel (0.95 x 1.02) does not hold the
     * cell's removal back: only a neighbour held back by its own limits does.
     */
    @Test
    void aRicherNeighbourDoesNotHoldACellNextToFlaggedFuel() throws IniParsingException {
        double now = 100;
        // Fed 0/0 is 1/1's diagonal neighbour; 1/2 is out of its reach.
        assertEquals(Boolean.TRUE, due(0.955, now), "1/2 at 0.955 reads richer than 0.969, and the removal is due");
        assertEquals(Boolean.TRUE, due(Double.NaN, now), "without that neighbour the removal is due");
        assertEquals(Boolean.TRUE, due(0.962, now), "a neighbour that reads about the same does not hold it");
    }

    /**
     * Whether rear 1/1, reading 0.95 at full weight next to fuel added at 0/0 on flagged readings (E = 0.02), is due
     * with its neighbour 1/2 reading {@code neighbour} (NaN for none); null when it is not due.
     */
    private static Boolean due(double neighbour, double now) throws IniParsingException {
        Autotune tune = rear();
        tune.flaggedFuelSent(0, 0, 50, 51, Double.NaN);
        assertEquals(0.02, tune.flaggedExcess(1, 1), 1e-12);
        assertEquals(0, tune.flaggedExcess(1, 2), 0);
        tune.newestFrame(frame(METRIC, RPM_BINS[1], LOAD_BINS_KPA[1], 1, 1));
        double[] square = {1, 0, 0, 0};
        for (int i = 0; i < 30; i++) {
            tune.stats.add(1, 1, 0, 0.95, 1, CellStatistics.SAMPLE_SECONDS, square);
        }
        for (int i = 0; i < 2 && !Double.isNaN(neighbour); i++) {
            tune.stats.add(1, 2, 0, neighbour, 1, CellStatistics.SAMPLE_SECONDS, square);
        }
        assertTrue(tune.proposal(1, 1).takesOut());
        LiveSession session = new LiveSession(java.util.Collections.singletonList(tune), new boolean[]{true},
            AutotuneTestModel.image(METRIC), AutotuneTestModel.TEST_LIMITS);
        return session.due(0, 1, 1, now) ? Boolean.TRUE : null;
    }

    /** The VE the ECU interpolates at a point from the table as it is. */
    private static double fuel(Autotune tune, double rpm, double load) {
        return TableRebin.lookup(tune.ve.x, tune.ve.y, tune.ve.values, rpm, load);
    }

    @Test
    void withoutFlaggedFuelNearbyEveryProposalIsAsBefore() throws IniParsingException {
        Autotune tune = rear();
        Autotune plain = rear();
        plain.ignoreFlaggedFuelForUnitTest();
        for (Autotune t : Arrays.asList(tune, plain)) {
            t.flaggedFuelSent(0, 4, 50, 52, Double.NaN);
            for (double load = LOAD_BINS_KPA[0]; load <= LOAD_BINS_KPA[3] + 1e-9; load += 10) {
                for (double rpm = RPM_BINS[0]; rpm <= RPM_BINS[4] + 1e-9; rpm += 500) {
                    learn(t, rpm, load, 0.95 + 0.1 * Math.sin(rpm / 900 + load / 13), 4);
                }
            }
        }
        for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
            for (int col = 0; col < RPM_BINS.length; col++) {
                if (row <= 1 && col >= 3) {
                    continue;
                }
                assertEquals(0, tune.flaggedExcess(row, col), 0);
                same(plain.proposal(row, col), tune.proposal(row, col), row + "/" + col);
                same(plain.proposal(row, col, 0.04, false, true, AutotuneTestModel.TEST_LIMITS),
                    tune.proposal(row, col, 0.04, false, true, AutotuneTestModel.TEST_LIMITS), row + "/" + col + " with a trim");
            }
        }
        // Writes that add no more than the clean data asked for leave the ratio at exactly 1.
        tune.flaggedFuelSent(1, 1, 50, 51, 51);
        tune.flaggedFuelSent(1, 1, 51, 51, Double.NaN);
        assertEquals(1, tune.flaggedFuel(1, 1), 0);
    }

    @Test
    void applyWithTheEngineStoppedTakesOutOnlyWhatTheFlaggedFuelDoesNotExplain() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        ConfigurationImage image = AutotuneTestModel.ltftCorrecting(AutotuneTestModel.image(METRIC));
        List<Autotune> tunes = new ArrayList<>();
        List<Autotune> plain = new ArrayList<>();
        for (List<Autotune> list : Arrays.asList(tunes, plain)) {
            list.add(withoutLugFilter(AutotuneTestModel.withTestLimits(new Autotune(ini, image, ini.getVeAnalyzeMaps().get(0)))));
            list.add(withoutLugFilter(AutotuneTestModel.withTestLimits(new Autotune(ini, image, ini.getVeAnalyzeMaps().get(1)))));
            list.get(0).flaggedFuelSent(HIGH_ROW, 0, 50, 52.5, Double.NaN);
        }
        plain.get(0).ignoreFlaggedFuelForUnitTest();
        double trim = 0.04;
        double[][] trims = new double[LOAD_BINS_KPA.length][RPM_BINS.length];
        for (double[] row : trims) {
            Arrays.fill(row, trim);
        }
        for (List<Autotune> list : Arrays.asList(tunes, plain)) {
            // F = 0.97 at 2/1 (3/0's diagonal neighbour) and 0.995 at 2/0, measured with the trim on top.
            for (int[] c : new int[][]{{BELOW_ROW, 1, 970}, {BELOW_ROW, 0, 995}}) {
                Map<String, Double> f = frame(METRIC, RPM_BINS[c[1]], LOAD_BINS_KPA[c[0]], c[2] / 1000.0 / (1 + trim),
                    1.0);
                f.put("ltftCorrecting", 1.0);
                f.put("ltftCorrection1", trim * 100);
                f.put("currentVe", Double.NaN);
                f.put("ve2value", Double.NaN);
                for (int i = 0; i < 30; i++) {
                    list.get(0).learn(f, f.get("veAnalyzeAfrLambda1"), f.get("lambdaValue"), null, null, false, true,
                        FRAME);
                }
            }
        }
        double[][][] bankTrims = {trims, trims};
        ApplyPlan plan = new ApplyPlan(image, tunes, bankTrims, new boolean[]{true, true}, AutotuneTestModel.TEST_LIMITS);
        ApplyPlan was = new ApplyPlan(image, plain, bankTrims, new boolean[]{true, true}, AutotuneTestModel.TEST_LIMITS);
        // The need with the trim moved in: F x (1 + E) / (1 + trim) - 1.
        CellProposal diagonal = plan.tables.get(0).cells[BELOW_ROW][1];
        assertEquals(0.97, diagonal.factor, 1e-9);
        assertEquals((0.97 * 1.05 / (1 + trim) - 1) * 100, diagonal.wantedPercent, 1e-9);
        assertTrue(diagonal.takesOut());
        // 52 (the trim moved in) x 0.97 x 1.05 / 1.04 = 50.9, where without the rule the 5 % step limit leaves 49.4.
        assertEquals(50.9, diagonal.newVe, 1e-9);
        assertEquals(49.4, was.tables.get(0).cells[BELOW_ROW][1].newVe, 1e-9);
        assertEquals(50.9, plan.tables.get(0).newValues[BELOW_ROW][1], 1e-9);
        // 0.995 x 1.05 / 1.04 reads no more rich than the flagged fuel explains: the trim moves in, no fuel is taken
        // out.
        CellProposal held = plan.tables.get(0).cells[BELOW_ROW][0];
        assertTrue(held.heldForFlaggedFuel(), held.status + " " + held.newVe);
        assertEquals(held.trimOnlyVe, plan.tables.get(0).newValues[BELOW_ROW][0], 1e-9);
        assertEquals(52.0, held.trimOnlyVe, 1e-9);
        assertTrue(was.tables.get(0).cells[BELOW_ROW][0].takesOut());
    }

    // On the simulated dyno: exhaust reversion at full load when lugging, whose lean readings are false.

    /** Lean and chattering whatever the fuel at 1000 rpm and full load on the rear, until it stops. */
    private static LiveDyno.Reversion lugging(double[] until) {
        return (c, time, rpm, load, reading) -> c != 0 || load < 80 || time > until[0] ? reading
            : 1.12 + 0.035 * Math.sin(2 * Math.PI * 7.3 * time);
    }

    /** Part load first (lean there, so the rear's wideband proves itself), then lugging at 3/0, then riding around it. */
    private static List<ReversionHighLoadTest.Write> fedThenRidden(LiveDyno dyno, double[] until) {
        return fedThenRidden(dyno, until, null);
    }

    /** @param check runs every {@link LiveDyno#TICK} of the ride; null for none */
    private static List<ReversionHighLoadTest.Write> fedThenRidden(LiveDyno dyno, double[] until,
                                                                     Runnable check) {
        List<ReversionHighLoadTest.Write> writes = new ArrayList<>();
        dyno.onWrite = w -> writes.add(new ReversionHighLoadTest.Write(w));
        dyno.stft = true;
        dyno.reversion = lugging(until);
        dyno.run(LiveDyno.hold(0, 0), 2);
        dyno.startLive();
        for (int row = 0; row < 2; row++) {
            for (int col = 0; col < RPM_BINS.length; col++) {
                dyno.run(LiveDyno.hold(row, col), 6);
            }
        }
        dyno.run(LiveDyno.hold(HIGH_ROW, 0), 12);
        until[0] = dyno.time;
        ride(dyno, check);
        return writes;
    }

    /** Around 3/0 and between its neighbours, twice. */
    private static void ride(LiveDyno dyno, Runnable check) {
        double[][] points = {{1000, 90}, {1500, 90}, {1000, 80}, {1500, 80}, {2000, 90}, {2000, 80}, {1000, 70},
            {1500, 70}, {2000, 70}, {1000, 90}, {1500, 85}, {1250, 75}};
        for (int k = 0; k < 2; k++) {
            for (double[] p : points) {
                if (check == null) {
                    dyno.run(t -> new double[]{p[0], p[1], 60, 0}, 8);
                    continue;
                }
                double end = dyno.time + 8;
                while (dyno.time < end - 1e-9) {
                    dyno.run(t -> new double[]{p[0], p[1], 60, 0}, LiveDyno.TICK);
                    check.run();
                }
            }
        }
    }

    private static final LiveDyno.Truth LEAN_PART_LOAD = (c, rpm, load) -> load < 60 ? 1.06 : 1;

    private static double removedAround(List<ReversionHighLoadTest.Write> writes, double after) {
        double removed = 0;
        for (ReversionHighLoadTest.Write w : writes) {
            if (w.time > after && w.cylinder == 0 && w.row >= BELOW_ROW && w.col <= 1 && !w.adds()) {
                removed += w.before - w.after;
            }
        }
        return removed;
    }

    /**
     * Fuel a neighbour of 3/0 (rows 2 and 3, columns 0 and 1, not 3/0 itself) has less at the end than when the lugging
     * ended, summed over the neighbours. A neighbour may still lose fuel it got after the lugging: a written cell keeps
     * half of its data, and its own readings take back an addition that went past its need (2/0 gets +0.7 at 151 s and
     * loses 0.3 at 227 s with the test limits).
     */
    private static double removedFromNeighbours(List<ReversionHighLoadTest.Write> writes, double after) {
        Map<String, double[]> cells = new HashMap<>();
        for (ReversionHighLoadTest.Write w : writes) {
            if (w.time > after && w.cylinder == 0 && w.row >= BELOW_ROW && w.col <= 1
                    && !(w.row == HIGH_ROW && w.col == 0)) {
                cells.computeIfAbsent(w.row + "/" + w.col, k -> new double[]{w.before, w.after})[1] = w.after;
            }
        }
        double removed = 0;
        for (double[] cell : cells.values()) {
            removed += Math.max(0, cell[0] - cell[1]);
        }
        return removed;
    }

    /**
     * The lugging scenario end to end: the fuel added on the false lean readings at 3/0 comes out of 3/0 on its own
     * clean rich readings, while its neighbours, which read it only through interpolation, keep theirs: at no time is
     * any cell of the neighbourhood more than 2 % lean, and 3/0 ends within the band. With the test limits and with
     * the default ones at a 2 % band.
     */
    @Test
    void falseLeanReadingsAtFullLoadComeOutOfTheFedCellOnItsOwnReadingsAndNoNeighbourIsLeaned()
            throws IniParsingException {
        for (boolean defaults : new boolean[]{false, true}) {
            double[] until = {Double.POSITIVE_INFINITY};
            LiveDyno dyno = new LiveDyno(7, LEAN_PART_LOAD, 0.3);
            // [tag:ve_lug_filter] Holds 1000 rpm from 55 kPa for another rule: the lugging filter is off.
            dyno.limit((defaults ? Limits.DEFAULTS.withDoneWithin(2) : dyno.limits).withoutLugFilter());
            double[] worst = {0};
            double[] fedAtEnd = {Double.NaN};
            List<ReversionHighLoadTest.Write> writes = fedThenRidden(dyno, until, () -> {
                for (int row = BELOW_ROW; row <= HIGH_ROW; row++) {
                    for (int col = 0; col <= 1; col++) {
                        worst[0] = Math.min(worst[0], dyno.cellError(0, row, col));
                    }
                }
            });
            String what = (defaults ? "default limits: " : "test limits: ") + writes;
            Autotune rear = dyno.tunes.get(0);
            double fed = writes.stream().filter(w -> w.time <= until[0] && w.cylinder == 0 && w.row == HIGH_ROW
                && w.col == 0).mapToDouble(w -> w.after).max().orElse(Double.NaN);
            assertTrue(fed > 64 * 1.25, "the lugging fed 3/0: " + what);
            assertTrue(writes.stream().anyMatch(w -> w.time > until[0] && w.row == HIGH_ROW && w.col == 0
                && !w.adds()), "3/0's own rich readings take fuel out: " + what);
            assertEquals(0, removedFromNeighbours(writes, until[0]), 1e-9, "its neighbours keep theirs: " + what);
            assertTrue(worst[0] >= -0.02, "never more than 2 % lean: " + worst[0] + " " + what);
            fedAtEnd[0] = dyno.cellError(0, HIGH_ROW, 0);
            // [tag:ve_range_edge] At the default limits 3/0 reads 64 / 96 = 0.67 at its session limit, which counts at
            // 0.70: its first removal takes 30 % at once and keeps none of those edge readings, and it settles from the
            // rich side; its last write leaves 65.4 for a need of 64 (+2.19 %). The flagged-fuel record follows the
            // writes (each lean-only addition above the clean one grows it, each removal shrinks it) and ends at the
            // cell's own excess, 65.4 / 64, so it is held to the same tolerance as the cell.
            assertEquals(0, fedAtEnd[0], defaults ? 0.025 : 0.02, "3/0 ends within the band: " + what);
            assertEquals(1, rear.flaggedFuel(HIGH_ROW, 0), defaults ? 0.025 : 0.02,
                "its flagged fuel came out with it");
            assertFalse(dyno.session.proposal(0, HIGH_ROW, 0).heldForFlaggedFuel());
        }

        // Without the rule the clean readings take fuel out of 3/0 and its neighbours, also in the row below.
        double[] off = {Double.POSITIVE_INFINITY};
        LiveDyno before = new LiveDyno(7, LEAN_PART_LOAD, 0.3);
        before.limit(before.limits.withoutLugFilter());
        for (Autotune tune : before.tunes) {
            tune.ignoreFlaggedFuelForUnitTest();
        }
        List<ReversionHighLoadTest.Write> old = fedThenRidden(before, off);
        assertTrue(removedAround(old, off[0]) > 5, String.valueOf(old));
        assertTrue(old.stream().anyMatch(w -> w.time > off[0] && w.row == BELOW_ROW && w.col <= 1 && !w.adds()),
            String.valueOf(old));
        double need = before.trueVe(0, RPM_BINS[0], LOAD_BINS_KPA[BELOW_ROW]);
        assertTrue(old.stream().anyMatch(w -> w.row == BELOW_ROW && w.col == 0 && w.after < need - 1),
            "the row below runs leaner than the engine needs");
    }

    /**
     * Clean or flagged frames at 90 kPa / 3000 rpm, as live tuning takes them in, the clock running from
     * {@code time}.
     */
    private static void learnLive(Autotune tune, double lambda, int count, boolean flagged, double[] time) {
        for (int i = 0; i < count; i++) {
            Map<String, Double> f = frame(METRIC, 3000, LOAD_BINS_KPA[HIGH_ROW], lambda, lambda);
            f.put("currentVe", tune.ve.values[HIGH_ROW][2]);
            tune.newestFrame(f);
            tune.learn(f, lambda, lambda, null, null, flagged, true, FRAME, time[0]);
            time[0] += FRAME;
        }
    }

    /**
     * [tag:ve_range_edge] [tag:ve_reversion_adds_fuel] A flagged reading further lean than the range counts at its
     * edge like a clean one: the 90 kPa cell whose only readings are flagged and read 1.8 times its fuel gets fuel,
     * at most the range's +45 % in its first step, with limits that would let more through. Once that step is in, its
     * readings still read far lean, and it gets fuel again, within the session limit.
     */
    @Test
    void aFlaggedFarLeanCellInAWarningRowGetsFuelInSteps() throws IniParsingException {
        int col = 2;
        Limits limits = Limits.DEFAULTS.withPercents(new double[]{60, 60, 60, 60, 60, 60});
        ConfigurationImage working = AutotuneTestModel.image(METRIC);
        IniFileModel ini = AutotuneTestModel.ini();
        Autotune tune = new Autotune(ini, working, ini.getVeAnalyzeMaps().get(0));
        tune.setLimits(limits);
        LiveSession session = new LiveSession(java.util.Collections.singletonList(tune), new boolean[]{true},
            working, limits);
        double[] time = {10};
        learnLive(tune, 1.8, 40, true, time);

        CellProposal offered = session.proposal(0, HIGH_ROW, col);
        assertTrue(offered.newVe > 50, offered.status + " " + offered.newVe);
        assertTrue(offered.newVe <= 50 * CellStatistics.FACTOR_MAX + 1e-6, offered.status + " " + offered.newVe);

        // The first step is in; the engine still needs 1.8 times the fuel at Start, so its readings still read lean.
        tune.writeVe(working, HIGH_ROW, col, offered.newVe);
        assertEquals(1, tune.reloadVe(working, time[0]).size());
        double first = tune.ve.values[HIGH_ROW][col];
        learnLive(tune, 50 * 1.8 / first, 40, true, time);
        CellProposal second = session.proposal(0, HIGH_ROW, col);
        String what = second.status + " " + first + " -> " + second.newVe;
        assertEquals(first, second.oldVe, 1e-9, what);
        assertTrue(second.newVe > first, what);
        assertTrue(second.newVe <= 50 * (1 + limits.maxSessionUp(true)) + 1e-6, what);
    }

    /**
     * [tag:ve_lean_adds_or_clean_decides] Where the lean proposal does not raise the VE, the clean proposal decides,
     * so a lean proposal that the session limit clips to "no change" never hides a removal that is ready. The 90 kPa
     * cell sits at its +5 % session limit; its clean readings scatter around 5 % rich, and flagged lean readings
     * (29 % of its data, below the 40 % that would hold it for reversion) pull the lean data's mean past what the cell
     * has: the lean data ask for fuel, the clean data take it out, and the session offers the removal.
     */
    @Test
    void aLeanProposalAtTheSessionLimitThatAddsNothingNeverStandsInForTheCleanRemoval() throws IniParsingException {
        int col = 2;
        Limits limits = Limits.DEFAULTS.withPercents(new double[]{50, 50, 50, 50, 50, 5});
        ConfigurationImage working = AutotuneTestModel.image(METRIC);
        IniFileModel ini = AutotuneTestModel.ini();
        Autotune tune = new Autotune(ini, working, ini.getVeAnalyzeMaps().get(0));
        tune.setLimits(limits);
        LiveSession session = new LiveSession(java.util.Collections.singletonList(tune), new boolean[]{true},
            working, limits);
        assertEquals(50, tune.ve.values[HIGH_ROW][col], 1e-9);
        tune.writeVe(working, HIGH_ROW, col, 52.5);
        tune.reloadVe(working, 0);
        double[] time = {10};
        for (double lambda : new double[]{0.85, 0.90, 0.95, 1.00, 1.05}) {
            learnLive(tune, lambda, 8, false, time);
        }
        learnLive(tune, 1.25, 16, true, time);

        CellProposal lean = tune.leanAddition(HIGH_ROW, col, 0, false, false, limits);
        assertNotNull(lean, "the lean data ask for fuel");
        assertTrue(lean.newVe > 52.5, String.valueOf(lean.newVe));
        CellProposal clean = tune.cleanProposal(HIGH_ROW, col, 0, false, false, limits);
        assertTrue(clean.takesOut(), clean.status + " " + clean.newVe);
        assertEquals(16.0 / 56, clean.reversionShare, 1e-9, "below the reversion hold");
        assertTrue(clean.reversionShare < ReversionGate.CELL_HOLD_SHARE);

        CellProposal offered = session.proposal(0, HIGH_ROW, col);
        assertEquals(clean.newVe, offered.newVe, 1e-9, "the removal, not the clipped addition: " + offered.status);
        assertTrue(offered.newVe < 52.5, offered.status + " " + offered.newVe);
    }

    /**
     * The rear held at high-load cell 3/2, which is right: false lean readings flagged as reversion for a few seconds
     * make the tool add fuel there, then clean readings show the cell rich by that fuel.
     * @param rule false: taking fuel out ignores the flagged fuel, as for a cell that reads rich by fuel from any other
     *             source
     * @return per write of the rear after the false readings began, {time from their end, row, col, before, after}; and
     *         last {seconds from their end until the cell is within 2 % for good (NaN for never), its error at the
     *         end, 1 if it is held for flagged fuel at the end}
     */
    private static List<double[]> shortFalseLeanReading(boolean rule) throws IniParsingException {
        int col = 2;
        double[] window = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
        LiveDyno dyno = new LiveDyno(7, LEAN_PART_LOAD, 0.3);
        if (!rule) {
            for (Autotune tune : dyno.tunes) {
                tune.ignoreFlaggedFuelForUnitTest();
            }
        }
        List<double[]> all = new ArrayList<>();
        dyno.onWrite = all::add;
        dyno.stft = true;
        dyno.reversion = (c, time, rpm, load, reading) -> c != 0 || time < window[0] || time > window[1] ? reading
            : 1.12 + 0.035 * Math.sin(2 * Math.PI * 7.3 * time);
        dyno.run(LiveDyno.hold(0, 0), 2);
        dyno.startLive();
        for (int row = 0; row < 2; row++) {
            for (int c = 0; c < RPM_BINS.length; c++) {
                dyno.run(LiveDyno.hold(row, c), 6);
            }
        }
        dyno.run(LiveDyno.hold(HIGH_ROW, col), 4);
        window[0] = dyno.time;
        window[1] = dyno.time + 4;
        double back = Double.NaN;
        while (dyno.time < window[1] + 60) {
            dyno.run(LiveDyno.hold(HIGH_ROW, col), LiveDyno.TICK);
            boolean within = dyno.time > window[1] && Math.abs(dyno.cellError(0, HIGH_ROW, col)) <= 0.02;
            if (!within) {
                back = Double.NaN;
            } else if (Double.isNaN(back)) {
                back = dyno.time - window[1];
            }
        }
        List<double[]> writes = new ArrayList<>();
        for (double[] w : all) {
            if ((int) w[1] == 0 && w[0] >= window[0]) {
                writes.add(new double[]{w[0] - window[1], w[2], w[3], w[4], w[5]});
            }
        }
        writes.add(new double[]{back, dyno.cellError(0, HIGH_ROW, col),
            dyno.session.proposal(0, HIGH_ROW, col).heldForFlaggedFuel() ? 1 : 0});
        return writes;
    }

    @Test
    void aShortFalseLeanReadingAtHighLoadComesOutOnTheCellsOwnRichReadings() throws IniParsingException {
        List<double[]> writes = shortFalseLeanReading(true);
        double[] end = writes.remove(writes.size() - 1);
        String all = writes.stream().map(Arrays::toString).reduce("", String::concat);
        assertTrue(writes.get(0)[4] > writes.get(0)[3] * 1.1, "the false readings add fuel: " + all);
        assertTrue(writes.size() > 1, "fuel comes out: " + all);
        assertFalse(Double.isNaN(end[0]), "back within 2 %: " + all);
        assertEquals(0, end[1], 0.02, "the cell ends within the band: " + all);
        assertEquals(0, end[2], 0, "not held for its own flagged fuel");
        // As fast as a cell rich by the same fuel from anywhere else (taking fuel out ignores the flagged fuel).
        List<double[]> without = shortFalseLeanReading(false);
        double[] usual = without.remove(without.size() - 1);
        assertTrue(usual[0] < 20, "the usual time for a rich cell: " + usual[0]);
        assertEquals(usual[0], end[0], LiveDyno.TICK + 1e-9, "the usual time for a rich cell: " + all);
    }

    /** Every removal sent shrinks the cell's flagged fuel by the same ratio, never below none. */
    @Test
    void aRemovalShrinksTheCellsFlaggedFuelByItsRatio() throws IniParsingException {
        Autotune tune = rear();
        tune.flaggedFuelSent(HIGH_ROW, 0, 50, 57.5, Double.NaN);
        tune.flaggedFuelTakenOut(HIGH_ROW, 0, 57.5, 55);
        assertEquals(1.15 * 55 / 57.5, tune.flaggedFuel(HIGH_ROW, 0), 1e-12);
        tune.flaggedFuelTakenOut(HIGH_ROW, 0, 55, 55.5);
        assertEquals(1.15 * 55 / 57.5, tune.flaggedFuel(HIGH_ROW, 0), 1e-12, "an addition is not a removal");
        tune.flaggedFuelTakenOut(HIGH_ROW, 0, 55, 40);
        assertEquals(1, tune.flaggedFuel(HIGH_ROW, 0), 0, "never below none");
        tune.flaggedFuelTakenOut(1, 1, 50, 45);
        assertEquals(1, tune.flaggedFuel(1, 1), 0);
    }

    /** Apply's removals shrink the flagged fuel the same way, in the tables read again after it. */
    @Test
    void applysRemovalShrinksTheCellsFlaggedFuel() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        ConfigurationImage image = AutotuneTestModel.image(METRIC);
        List<Autotune> tunes = new ArrayList<>();
        tunes.add(AutotuneTestModel.withTestLimits(new Autotune(ini, image, ini.getVeAnalyzeMaps().get(0))));
        tunes.add(AutotuneTestModel.withTestLimits(new Autotune(ini, image, ini.getVeAnalyzeMaps().get(1))));
        Autotune rear = tunes.get(0);
        rear.setLimits(AutotuneTestModel.TEST_LIMITS);
        rear.flaggedFuelSent(1, 1, 50, 55, Double.NaN);
        cell(rear, 1, 1, 0.90);
        ApplyPlan plan = new ApplyPlan(image, tunes, null, new boolean[]{true, true}, AutotuneTestModel.TEST_LIMITS);
        CellProposal cell = plan.tables.get(0).cells[1][1];
        assertTrue(cell.takesOut(), cell.status + " " + cell.newVe);
        Autotune into = AutotuneTestModel.withTestLimits(new Autotune(ini, image, ini.getVeAnalyzeMaps().get(0)));
        into.restoreFlaggedFuel(rear.flaggedFuel());
        plan.tables.get(0).recordFlaggedFuel(into);
        assertEquals(1.1 * cell.newVe / cell.trimOnlyVe, into.flaggedFuel(1, 1), 1e-12);
    }

    @Test
    void restoreGoesBackToTheFlaggedFuelOfStartStopAndStartKeepIt() throws IniParsingException {
        double[] until = {Double.POSITIVE_INFINITY};
        LiveDyno dyno = new LiveDyno(7, LEAN_PART_LOAD, 0.3);
        dyno.stft = true;
        dyno.reversion = lugging(until);
        dyno.run(LiveDyno.hold(HIGH_ROW, 0), 2);
        Autotune rear = dyno.tunes.get(0);
        for (int session = 0; session < 2; session++) {
            dyno.startLive();
            until[0] = Double.POSITIVE_INFINITY;
            dyno.run(LiveDyno.hold(HIGH_ROW, 0), 4);
            double fed = rear.flaggedFuel(HIGH_ROW, 0);
            assertTrue(fed > 1.1, String.valueOf(fed));
            if (session == 0) {
                // Restore of this session's Start: no fuel added on flagged readings is left.
                until[0] = dyno.time;
                assertTrue(dyno.writer.restore(dyno.time));
                assertEquals(fed, rear.flaggedFuel(HIGH_ROW, 0), 0, "until the ECU holds the starting VE");
                dyno.run(LiveDyno.hold(HIGH_ROW, 0), 2);
                assertEquals(LiveWriter.State.RESTORED, dyno.writer.state());
                assertEquals(1, rear.flaggedFuel(HIGH_ROW, 0), 0);
                assertEquals(64, rear.ve.values[HIGH_ROW][0], 1e-9);
                continue;
            }
            until[0] = dyno.time;
            dyno.writer.stop("Stopped.");
            dyno.run(LiveDyno.hold(HIGH_ROW, 0), 1);
            fed = rear.flaggedFuel(HIGH_ROW, 0);
            double ve = rear.ve.values[HIGH_ROW][0];
            dyno.startLive();
            assertEquals(fed, rear.flaggedFuel(HIGH_ROW, 0), 0, "Stop and Start keep it");
            // Restore of the new session's Start brings back a VE that still holds that fuel.
            assertTrue(dyno.writer.restore(dyno.time));
            dyno.run(LiveDyno.hold(HIGH_ROW, 0), 2);
            assertEquals(LiveWriter.State.RESTORED, dyno.writer.state());
            assertEquals(ve, rear.ve.values[HIGH_ROW][0], 1e-9);
            assertEquals(fed, rear.flaggedFuel(HIGH_ROW, 0), 0);
        }
    }
}
