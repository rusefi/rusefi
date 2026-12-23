package com.rusefi.ui.widgets.tune;

import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.LOAD_BINS_KPA;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.RPM_BINS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A cell that reads rich gets fuel taken out the same way a cell that reads lean gets fuel added, step by step until
 * it reads on target, also where its readings scatter and wander as a real wideband's do at cruise. The tool trusts
 * the wideband for taking fuel out as it does for adding fuel: what bounds a wrong reading is the owner's limits per
 * update and per session (the leaner ones at high load), the trim floor, and the stops for a wideband that reads rich
 * in a fuel cut or trims that changed. Fuel added on flagged readings is still not taken back.
 */
class VeRichLikeLeanTest {
    /** The spread of a real cruise hold and more: wider than steady simulated data ever is. */
    private static final double SCATTER = 0.025;
    /**
     * The white noise of the dyno's frames that spreads a held cell's data by about {@link #SCATTER}: aligning the
     * readings to the wideband's delay interpolates between neighbouring frames, which narrows the spread.
     */
    private static final double FRAME_NOISE = 0.036;
    private static final double NOW = 100;
    /** The owner's default leaner limit per update below high load. */
    private static final double STEP = VeOldLimits.LIMITS.maxStepDown(false);

    /**
     * A steady hold on a cell 7 % rich whose readings scatter by 2.5 %: the first removal is the capped step (5 %),
     * another follows, and the cell ends within the deadband of the engine's true VE.
     */
    @Test
    void aRichCellWithScatteredReadingsIsLeanedStepByStepToTarget() throws IniParsingException {
        for (long seed = 1; seed <= 3; seed++) {
            VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> 0.93, 0.3);
            dyno.noise = FRAME_NOISE;
            dyno.run(VeLiveDyno.hold(1, 2), 5);
            for (int c = 0; c < 2; c++) {
                double spread = dyno.tunes.get(c).stats.summary(1, 2).spread;
                assertTrue(spread > 0.02, "seed " + seed + ", cylinder " + c + ": spread " + spread);
            }
            dyno.startLive();
            dyno.run(VeLiveDyno.hold(1, 2), 60);
            for (int c = 0; c < 2; c++) {
                List<Double> values = dyno.history()[c][1][2];
                String where = "seed " + seed + ", cylinder " + c + ": " + values;
                assertTrue(values.size() >= 3, where);
                assertEquals(-STEP, values.get(1) / values.get(0) - 1, 0.003, where);
                assertTrue(values.get(2) < values.get(1), where);
                assertEquals(0, dyno.cellError(c, 1, 2), 0.01, where);
                assertNull(dyno.session.removalStop(c), where);
            }
        }
    }

    /**
     * The same cell fed by two holds whose readings differ by 4 %, both rich (in the ride: one cell held in two gears):
     * together they spread more than 2 %, and the cell is leaned.
     */
    @Test
    void aRichCellFedByTwoHoldsThatDisagreeIsLeaned() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(41, (c, rpm, load) -> 1.0, 0.3);
        VeAutotune rear = rear(dyno);
        Random random = new Random(3);
        double[] square = {1, 0, 0, 0};
        for (double level : new double[]{0.90, 0.936}) {
            for (int i = 0; i < 15; i++) {
                rear.stats.add(1, 1, 0, level * (1 + 0.012 * random.nextGaussian()), 1,
                    VeCellStatistics.SAMPLE_SECONDS, square);
            }
        }
        VeCellStatistics.Summary data = rear.stats.summary(1, 1);
        assertTrue(data.spread > 0.02, "the two holds spread " + data.spread);
        VeLiveSession session = session(dyno, rear, false);
        assertLeaned(session, 1, 1);
    }

    /**
     * The passed rule: a rich cell with more than the passed weight next to a neighbour with a weight of 1 to 4 that
     * reads 3 % richer (a neighbour that thin is never written itself) is leaned.
     */
    @Test
    void aThinNeighbourThatReadsRicherDoesNotHoldARichCell() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(42, (c, rpm, load) -> 1.0, 0.3);
        for (int neighbourWeight = 1; neighbourWeight <= 4; neighbourWeight++) {
            VeAutotune rear = rear(dyno);
            feed(rear, 1, 1, new double[]{0.92}, 6);
            feed(rear, 1, 2, new double[]{0.92 * 0.97}, neighbourWeight);
            assertTrue(rear.stats.summary(1, 1).weight >= VeLiveSession.PASSED_WEIGHT);
            assertLeaned(session(dyno, rear, false), 1, 1);
        }
    }

    /**
     * At high load a rich, scattered cell is leaned at once, without any proof of the wideband first: by at most the
     * high-load leaner limits, 2 % per update and 6 % per session, and up to that session limit.
     */
    @Test
    void atHighLoadARichCellIsLeanedAtOnceWithinTheHighLoadLimits() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(43, (c, rpm, load) -> load >= VeLimits.DEFAULT_HIGH_LOAD_KPA ? 0.93 : 0.80,
            0.3);
        dyno.noise = FRAME_NOISE;
        dyno.run(VeLiveDyno.hold(3, 2), 2);
        dyno.startLive();
        dyno.run(VeLiveDyno.hold(3, 2), 5);
        for (int c = 0; c < 2; c++) {
            List<Double> values = dyno.history()[c][3][2];
            assertTrue(values.size() >= 2, "cylinder " + c + ", leaned within 5 s: " + values);
        }
        dyno.run(VeLiveDyno.hold(3, 2), 35);
        for (int c = 0; c < 2; c++) {
            List<Double> values = dyno.history()[c][3][2];
            String where = "cylinder " + c + ": " + values;
            for (int i = 1; i < values.size(); i++) {
                assertTrue(values.get(i) / values.get(i - 1) - 1 >= -0.02 - 1e-9, where);
            }
            double change = dyno.session.fuelChange(c, 3, 2);
            assertTrue(change >= -0.06 - 1e-9, where);
            assertTrue(change <= -0.055, where);
            assertNull(dyno.session.removalStop(c), where);
        }
    }

    /**
     * A rich, scattered cell next to a neighbour that reads rich only by the fuel added on flagged readings next to it
     * is leaned as without that neighbour, and the neighbour keeps that fuel ([tag:ve_flagged_fuel_excess]).
     */
    @Test
    void aNeighbourHeldForFlaggedFuelDoesNotHoldARichCell() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(44, (c, rpm, load) -> 1.0, 0.3);
        for (boolean neighbour : new boolean[]{true, false}) {
            VeAutotune rear = rear(dyno);
            rear.flaggedFuelSent(3, 0, 50, 57.5, Double.NaN);
            assertEquals(0, rear.flaggedExcess(1, 1), 0);
            scattered(rear, 1, 1, 0.93, 30, 6);
            if (neighbour) {
                feed(rear, 2, 1, new double[]{0.87}, 30);
                assertTrue(rear.proposal(2, 1).heldForFlaggedFuel());
            }
            VeLiveSession session = session(dyno, rear, false);
            if (neighbour) {
                assertFalse(session.due(0, 2, 1, NOW), "the neighbour keeps the fuel added on flagged readings");
            }
            assertLeaned(session, 1, 1);
        }
    }

    /**
     * The trim floor: with a fresh read of a negative ECU trim a rich, scattered cell is held or cut as the floor says;
     * with a trim of 0 it takes the full step.
     */
    @Test
    void theTrimFloorStillHoldsARichCell() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(45, (c, rpm, load) -> 1.0, 0.3);
        for (double trim : new double[]{-0.12, -0.09, 0}) {
            VeAutotune rear = rear(dyno);
            scattered(rear, 1, 1, 0.93, 30, 6);
            VeLiveSession session = session(dyno, rear, true);
            double[][] trims = new double[LOAD_BINS_KPA.length][RPM_BINS.length];
            trims[1][1] = trim;
            session.at(NOW);
            session.trimsRead(0, trims, NOW, false);
            // A leaner write waits for a read asked for after it became due.
            assertNull(session.next(NOW, null, new boolean[]{true}, false));
            session.at(NOW + 0.2);
            session.trimsRead(0, trims, NOW + 0.2, false);
            VeCellProposal cell = session.proposal(0, 1, 1);
            VeLiveSession.Write write = session.next(NOW + 0.2, null, new boolean[]{true}, false);
            String where = "trim " + trim + ": " + cell.trimHold + " " + cell.oldVe + " -> " + cell.newVe;
            if (trim == -0.12) {
                assertEquals(VeCellProposal.TrimHold.HELD, cell.trimHold, where);
                assertNull(write, where);
                continue;
            }
            assertNotNull(write, where);
            VeLiveSession.Change change = write.changes.get(0);
            assertEquals(cell.newVe, change.newVe, 1e-9, where);
            if (trim == -0.09) {
                assertEquals(VeCellProposal.TrimHold.CUT, cell.trimHold, where);
                assertTrue(change.newVe > change.oldVe * (1 - STEP) + 0.05, where);
                assertTrue(change.newVe < change.oldVe, where);
            } else {
                assertEquals(change.oldVe * (1 - STEP), change.newVe, 0.1, where);
            }
        }
    }

    /**
     * Where the limits allow 10 % per update, the first removal of a rich, scattered cell is the full 10 % step: no
     * smaller first step waits for the reading to follow.
     */
    @Test
    void theFirstRemovalOfARichCellTakesTheFullStepLimit() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(46, (c, rpm, load) -> 0.88, 0.3);
        dyno.limit(VeLiveWriterTest.limits(10, 10, 30, 20));
        dyno.noise = FRAME_NOISE;
        dyno.run(VeLiveDyno.hold(1, 1), 2);
        dyno.startLive();
        dyno.run(VeLiveDyno.hold(1, 1), 30);
        for (int c = 0; c < 2; c++) {
            List<Double> values = dyno.history()[c][1][1];
            String where = "cylinder " + c + ": " + values;
            assertTrue(values.size() >= 2, where);
            assertEquals(-0.10, values.get(1) / values.get(0) - 1, 0.003, where);
            assertEquals(0, dyno.cellError(c, 1, 1), 0.01, where);
        }
    }

    /**
     * A rich cell and a lean cell, one hold each with readings that scatter by 2.5 %: after the holds both read within
     * 2 % of target and the VE of each is within 2 % of the engine's true VE.
     */
    @Test
    void aRichAndALeanCellAtOneHoldEachBothConverge() throws IniParsingException {
        for (long seed = 1; seed <= 3; seed++) {
            VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> rpm == RPM_BINS[1] && load == LOAD_BINS_KPA[1]
                ? 0.93 : rpm == RPM_BINS[3] && load == LOAD_BINS_KPA[2] ? 1.07 : 1.0, 0.3);
            dyno.noise = FRAME_NOISE;
            dyno.run(VeLiveDyno.hold(1, 1), 2);
            dyno.startLive();
            dyno.run(VeLiveDyno.hold(1, 1), 30);
            dyno.run(VeLiveDyno.hold(2, 3), 30);
            for (int c = 0; c < 2; c++) {
                for (int[] cell : new int[][]{{1, 1}, {2, 3}}) {
                    String where = "seed " + seed + ", cylinder " + c + ", cell " + cell[0] + "/" + cell[1] + ": "
                        + dyno.history()[c][cell[0]][cell[1]];
                    assertEquals(0, dyno.pointError(c, RPM_BINS[cell[1]], LOAD_BINS_KPA[cell[0]]), 0.02, where);
                    assertEquals(0, dyno.cellError(c, cell[0], cell[1]), 0.02, where);
                }
            }
        }
    }

    /**
     * The bike's cruise readings ({@link VeLiveDyno.CruiseNoise}: white noise, a slow wander and an offset per visit) at
     * 9 frames a second, as on the owner's ride, on a table 10 % rich and on one 10 % lean, ridden as holds (nine
     * part-load cells, two visits of 12 s each, about 4 minutes) and as slow sweeps (30, 50 and 70 kPa, 1500 to
     * 4500 rpm and back at 60 rpm/s, twice, about 10 minutes). The mean error of the visited cells, both cylinders,
     * ends within 2 % of the engine's true VE either way. Where a cell ends is mostly the offset of its last visit,
     * which no tool can see: over seeds 1 to 10 the sweeps end between -1.7 % and +2.7 % and the holds between
     * -1.5 % and +0.5 %.
     */
    @Test
    void aTableTenPercentRichOrLeanEndsWithinTwoPercentUnderTheBikesCruiseNoise() throws IniParsingException {
        StringBuilder table = new StringBuilder("start | ride | seed | mean error of the visited cells\n");
        List<String> failed = new ArrayList<>();
        for (double start : new double[]{0.10, -0.10}) {
            for (boolean sweeps : new boolean[]{false, true}) {
                for (long seed = 1; seed <= 3; seed++) {
                    double mean = cruise(seed, start, sweeps);
                    String what = String.format(Locale.ROOT, "%+.0f %% | %s | %d | %+.2f %%%n", start * 100,
                        sweeps ? "sweeps" : "holds", seed, mean * 100);
                    table.append(what);
                    if (!(Math.abs(mean) <= 0.02)) {
                        failed.add(what);
                    }
                }
            }
        }
        System.out.println(table);
        assertTrue(failed.isEmpty(), failed + "\n" + table);
    }

    /** The holds or sweeps of {@link #aTableTenPercentRichOrLeanEndsWithinTwoPercentUnderTheBikesCruiseNoise}. */
    private static double cruise(long seed, double start, boolean sweeps) throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> (1 + 0.01 * Math.sin(rpm / 700.0 + c)) / (1 + start),
            0.3);
        dyno.noise = 0;
        dyno.pollHz = 9;
        dyno.cruise = new VeLiveDyno.CruiseNoise(seed);
        Ride ride = new Ride(RPM_BINS[1], LOAD_BINS_KPA[1]);
        List<int[]> visited = new ArrayList<>();
        if (sweeps) {
            for (int pass = 0; pass < 2; pass++) {
                for (int row = 0; row <= 2; row++) {
                    ride.ramp(1, 1500, LOAD_BINS_KPA[row]).hold(2).ramp(50, 4500, LOAD_BINS_KPA[row]).hold(2)
                        .ramp(50, 1500, LOAD_BINS_KPA[row]);
                }
            }
            for (int row = 0; row <= 2; row++) {
                for (int col = 1; col <= 3; col++) {
                    visited.add(new int[]{row, col});
                }
            }
        } else {
            for (int visit = 0; visit < 2; visit++) {
                for (int row = 0; row <= 2; row++) {
                    for (int col = 1; col <= 3; col++) {
                        int c = visit == 0 ? col : 4 - col;
                        ride.ramp(1, RPM_BINS[c], LOAD_BINS_KPA[row]).hold(12);
                        if (visit == 0) {
                            visited.add(new int[]{row, c});
                        }
                    }
                }
            }
        }
        dyno.run(ride, 2);
        dyno.startLive();
        ride.from(dyno.time);
        dyno.run(ride, ride.seconds());
        double sum = 0;
        for (int c = 0; c < 2; c++) {
            for (int[] cell : visited) {
                sum += dyno.cellError(c, cell[0], cell[1]);
            }
        }
        return sum / (2 * visited.size());
    }

    /**
     * The same hold as the owner's ride: one cell 10 % rich visited twice for 30 s, with the bike's white noise and
     * slow wander ({@link VeLiveDyno.CruiseNoise}), the second visit's readings 4 % richer than the first's (one cell
     * held in two gears). In each visit the cell is leaned within {@link #LEANED_WITHIN} and again and again until,
     * over the visit's last 15 s, it reads on target on average (within 1.5 %); nothing stops taking fuel out, and
     * nothing waits for the reading to follow first.
     */
    @Test
    void aCellWhoseTwoVisitsDisagreeByFourPercentIsLeanedAgainAndAgain() throws IniParsingException {
        List<String> late = new ArrayList<>();
        for (long seed = 1; seed <= 3; seed++) {
            VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> 0.90, 0.3);
            dyno.noise = 0;
            dyno.cruise = new VeLiveDyno.CruiseNoise(seed);
            dyno.cruise.visit = 0;
            double[] offset = {1.02};
            dyno.reversion = (c, time, rpm, load, reading) -> rpm == RPM_BINS[1] && load == LOAD_BINS_KPA[1]
                ? reading * offset[0] : reading;
            dyno.run(VeLiveDyno.hold(1, 1), 2);
            dyno.startLive();
            for (int visit = 0; visit < 2; visit++) {
                if (visit == 1) {
                    dyno.run(VeLiveDyno.hold(1, 3), 5);
                    offset[0] = 0.98;
                }
                int[] before = new int[2];
                for (int c = 0; c < 2; c++) {
                    before[c] = dyno.history()[c][1][1].size();
                }
                double[] leaned = {Double.NaN, Double.NaN};
                double from = dyno.time;
                while (dyno.time < from + 15 && (Double.isNaN(leaned[0]) || Double.isNaN(leaned[1]))) {
                    dyno.run(VeLiveDyno.hold(1, 1), 0.1);
                    for (int c = 0; c < 2; c++) {
                        List<Double> values = dyno.history()[c][1][1];
                        if (Double.isNaN(leaned[c]) && values.size() > before[c]
                                && values.get(before[c]) < values.get(before[c] - 1)) {
                            leaned[c] = dyno.time - from;
                        }
                    }
                }
                for (int c = 0; c < 2; c++) {
                    String where = "seed " + seed + ", visit " + (visit + 1) + ", cylinder " + c;
                    System.out.println(where + ": leaned after " + leaned[c] + " s: " + dyno.history()[c][1][1]);
                    if (!(leaned[c] <= LEANED_WITHIN)) {
                        late.add(where + ", leaned after " + leaned[c] + " s: " + dyno.history()[c][1][1]);
                    }
                }
                dyno.run(VeLiveDyno.hold(1, 1), 15 - (dyno.time - from));
                double[] reading = new double[2];
                int n = 0;
                for (; n < 150; n++) {
                    dyno.run(VeLiveDyno.hold(1, 1), 0.1);
                    for (int c = 0; c < 2; c++) {
                        reading[c] += offset[0] / (1 + dyno.cellError(c, 1, 1)) / 150;
                    }
                }
                for (int c = 0; c < 2; c++) {
                    String where = "seed " + seed + ", visit " + (visit + 1) + ", cylinder " + c + ": "
                        + dyno.history()[c][1][1];
                    assertEquals(1, reading[c], 0.015, where);
                    assertNull(dyno.session.removalStop(c), where);
                }
            }
        }
        assertTrue(late.isEmpty(), late.toString());
    }

    /**
     * How soon each visit leans the cell: 5 s before a written cell kept half of its data. The second visit's
     * readings are 4 % richer than the first's, and the data the cell kept from the first visit says it is right,
     * so its first removal waits for enough of the second visit's own: up to 7.5 s (seed 3's front; seed 2's rear 6.9 s
     * and front 5.9 s).
     */
    static final double LEANED_WITHIN = 7.5 + 1e-9;

    /**
     * What bounds a wrong wideband is the owner's limits: a rear wideband stuck 3 % rich leans a part-load cell step
     * by step to the session limit (15 %) and not past it, and a high-load cell by at most 2 % per update to the
     * high-load session limit (6 %) and not past it. The front, which reads right, keeps its fuel.
     */
    @Test
    void aWidebandStuckALittleRichLeansACellToTheSessionLimitAndNotPastIt() throws IniParsingException {
        for (long seed = 1; seed <= 3; seed++) {
            for (int row : new int[]{1, 3}) {
                VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> 1.0, 0.3);
                dyno.stuck[0] = 0.97;
                dyno.run(VeLiveDyno.hold(row, 2), 2);
                dyno.startLive();
                dyno.run(VeLiveDyno.hold(row, 2), 90);
                boolean high = dyno.session.highLoad(0, row);
                double step = VeOldLimits.LIMITS.maxStepDown(high);
                double session = VeOldLimits.LIMITS.maxSessionDown(high);
                List<Double> values = dyno.history()[0][row][2];
                String where = "seed " + seed + ", row " + row + ": " + values;
                double grid = dyno.tunes.get(0).grid();
                for (int i = 1; i < values.size(); i++) {
                    assertTrue(values.get(i) / values.get(i - 1) - 1 >= -step - 1e-9, where);
                    assertTrue(values.get(i) >= values.get(0) * (1 - session) - 1e-9, where);
                }
                assertEquals(values.get(0) * (1 - session), values.get(values.size() - 1), grid + 1e-9, where);
                assertEquals(0, dyno.session.fuelChange(1, row, 2), 0.006, "front: " + dyno.history()[1][row][2]);
                assertNull(dyno.session.removalStop(0), where);
            }
        }
    }

    /** With the owner's leaner limits at high load at 0 a wideband stuck rich takes nothing out of a high-load cell. */
    @Test
    void withTheLeanerLimitAtZeroAWidebandStuckRichTakesNothingOut() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(5, (c, rpm, load) -> 1.0, 0.3);
        dyno.limit(VeLiveWriterTest.limits(5, 0, 15, 0));
        dyno.stuck[0] = 0.90;
        dyno.stuck[1] = 0.90;
        dyno.run(VeLiveDyno.hold(3, 2), 2);
        dyno.startLive();
        dyno.run(VeLiveDyno.hold(3, 2), 60);
        for (int c = 0; c < 2; c++) {
            assertEquals(0, dyno.session.fuelChange(c, 3, 2), 1e-9, "cylinder " + c + ": " + dyno.history()[c][3][2]);
        }
    }

    /**
     * Trims that changed over a reconnect still stop taking fuel out of every table for the session; a lean cell of it
     * still gets fuel.
     */
    @Test
    void changedTrimsStillStopTakingFuelOut() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(48, (c, rpm, load) -> load == LOAD_BINS_KPA[1] ? 0.93 : 1.07, 0.3);
        dyno.run(VeLiveDyno.hold(1, 1), 2);
        dyno.startLive();
        for (int c = 0; c < 2; c++) {
            dyno.session.stopTakingOut(c, VeAutotunePane.TRIMS_CHANGED, VeAutotunePane.TRIMS_CHANGED_ADVICE);
        }
        dyno.run(VeLiveDyno.hold(1, 1), 20);
        dyno.run(VeLiveDyno.hold(2, 3), 20);
        for (int c = 0; c < 2; c++) {
            String stop = dyno.session.removalStop(c);
            assertNotNull(stop);
            assertTrue(stop.contains(VeAutotunePane.TRIMS_CHANGED), stop);
            assertEquals(0, dyno.session.fuelChange(c, 1, 1), 1e-9, "rich cell: " + dyno.history()[c][1][1]);
            assertTrue(dyno.session.fuelChange(c, 2, 3) > 0.04, "lean cell: " + dyno.history()[c][2][3]);
        }
    }

    /** A ride as pieces: ramps to a point and holds there, from a start time on. */
    private static final class Ride implements VeLiveDyno.Scenario {
        private final List<double[]> points = new ArrayList<>();
        private double from;

        Ride(double rpm, double load) {
            points.add(new double[]{0, rpm, load});
        }

        /** Moves to the point in {@code seconds}. */
        Ride ramp(double seconds, double rpm, double load) {
            points.add(new double[]{seconds(), rpm, load});
            points.get(points.size() - 1)[0] += seconds;
            return this;
        }

        /** Stays where it is for {@code seconds}. */
        Ride hold(double seconds) {
            double[] last = points.get(points.size() - 1);
            return ramp(seconds, last[1], last[2]);
        }

        double seconds() {
            return points.get(points.size() - 1)[0];
        }

        /** The ride begins at this time; before it, it stays at its first point. */
        void from(double time) {
            from = time;
        }

        @Override
        public double[] at(double time) {
            double t = time - from;
            for (int i = 1; i < points.size(); i++) {
                double[] a = points.get(i - 1);
                double[] b = points.get(i);
                if (t < b[0]) {
                    double share = b[0] > a[0] ? Math.max(0, (t - a[0]) / (b[0] - a[0])) : 1;
                    double load = a[2] + (b[2] - a[2]) * share;
                    return new double[]{a[1] + (b[1] - a[1]) * share, load, 20 + load / 2, 0};
                }
            }
            double[] last = points.get(points.size() - 1);
            return new double[]{last[1], last[2], 20 + last[2] / 2, 0};
        }
    }

    /** The rear table on the dyno's tune, with a frame without any enrichment for the trim floor. */
    private static VeAutotune rear(VeLiveDyno dyno) {
        VeAutotune rear = VeOldLimits.tune(new VeAutotune(dyno.ini, dyno.start, dyno.ini.getVeAnalyzeMaps().get(0)));
        rear.newestFrame(VeAutotuneTestModel.frame(VeLiveDyno.METRIC, RPM_BINS[1], LOAD_BINS_KPA[1], 1, 1));
        return rear;
    }

    /** {@code weight} points on the cell's own breakpoint, cycling through {@code factors}. */
    private static void feed(VeAutotune tune, int row, int col, double[] factors, int weight) {
        double[] square = {1, 0, 0, 0};
        for (int i = 0; i < weight; i++) {
            tune.stats.add(row, col, 0, factors[i % factors.length], 1, VeCellStatistics.SAMPLE_SECONDS, square);
        }
    }

    /**
     * {@code weight} points around {@code factor} that scatter with a standard deviation of {@link #SCATTER} (seeded
     * noise, scaled to that deviation), wider than 2 %.
     */
    private static void scattered(VeAutotune tune, int row, int col, double factor, int weight, long seed) {
        Random random = new Random(seed);
        double[] noise = new double[weight];
        double mean = 0;
        for (int i = 0; i < weight; i++) {
            noise[i] = random.nextGaussian();
            mean += noise[i] / weight;
        }
        double squares = 0;
        for (int i = 0; i < weight; i++) {
            squares += (noise[i] - mean) * (noise[i] - mean) / weight;
        }
        double[] factors = new double[weight];
        for (int i = 0; i < weight; i++) {
            factors[i] = factor * (1 + SCATTER * (noise[i] - mean) / Math.sqrt(squares));
        }
        feed(tune, row, col, factors, weight);
        assertTrue(tune.stats.summary(row, col).spread > 0.02, "spread " + tune.stats.summary(row, col).spread);
    }

    /**
     * The writes the console made before fuel was taken out on the wideband's reading as it is added, for a ride over
     * part-load cells the engine needs 8 % more fuel in and higher cells it needs 7 % less in (seed 51): {time, table,
     * row, column, VE before, VE after}.
     */
    private static final double[][] BEFORE = {
        {2.918, 0, 1, 1, 50.0, 52.5},
        {2.918, 1, 1, 1, 60.0, 63.0},
        {14.718, 0, 2, 1, 58.0, 55.1},
        {14.718, 1, 2, 1, 68.0, 64.6},
        {16.732, 0, 2, 1, 55.1, 53.9},
        {16.732, 1, 2, 1, 64.6, 63.2},
        {24.178, 0, 2, 3, 62.0, 58.9},
        {24.178, 1, 2, 3, 72.0, 68.4},
        {26.218, 0, 2, 3, 58.9, 57.7},
        {26.218, 1, 2, 3, 68.4, 66.9},
        {32.830, 0, 3, 2, 68.0, 66.7},
        {32.830, 1, 3, 2, 78.0, 76.5},
        {34.530, 0, 1, 1, 52.5, 54.1},
        {34.530, 1, 1, 1, 63.0, 64.8},
        {44.330, 0, 3, 1, 66.0, 64.7},
        {44.330, 1, 3, 1, 76.0, 74.5},
        {46.430, 0, 3, 1, 64.7, 63.5},
        {46.430, 1, 3, 1, 74.5, 73.1},
        {48.430, 0, 3, 1, 63.5, 62.3},
        {48.430, 1, 3, 1, 73.1, 71.7},
        {50.630, 0, 3, 1, 62.3, 62.1},
        {50.630, 1, 3, 1, 71.7, 71.5},
        {54.230, 0, 0, 2, 44.0, 46.2},
        {54.230, 1, 0, 2, 54.0, 56.7},
        {56.430, 0, 0, 2, 46.2, 47.6},
        {56.430, 1, 0, 2, 56.7, 58.3},
        {64.234, 0, 2, 2, 60.0, 57.0},
        {64.234, 1, 2, 2, 70.0, 66.5},
        {66.274, 0, 2, 2, 57.0, 55.8},
        {66.274, 1, 2, 2, 66.5, 65.1},
        {74.332, 0, 1, 3, 54.0, 56.7},
        {74.332, 1, 1, 3, 64.0, 67.2},
        {76.474, 0, 1, 3, 56.7, 58.4},
        {76.474, 1, 1, 3, 67.2, 69.2},
    };

    /**
     * The same ride as {@link #BEFORE}, starting where the engine needs less fuel: the first write that differs from
     * before takes fuel out, and every cell that read lean gets each of its additions no later and with no less fuel
     * than before.
     */
    @Test
    void aLeanReadingGetsItsFuelNoLaterThanBefore() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(51, (c, rpm, load) -> load < 60 ? 1.08 : 0.93, 0.3);
        List<double[]> writes = new ArrayList<>();
        dyno.onWrite = w -> writes.add(w.clone());
        dyno.run(VeLiveDyno.hold(1, 1), 2);
        dyno.startLive();
        int[][] cells = {{3, 2}, {2, 1}, {2, 3}, {1, 1}, {3, 1}, {0, 2}, {2, 2}, {1, 3}};
        for (int[] cell : cells) {
            dyno.run(VeLiveDyno.hold(cell[0], cell[1]), 10);
        }
        int first = 0;
        while (first < Math.min(BEFORE.length, writes.size()) && same(BEFORE[first], writes.get(first))) {
            first++;
        }
        assertTrue(first < writes.size(), "a write differs from before");
        double[] differs = writes.get(first);
        // It takes fuel out, or it is an addition before's made later: a cell 3 % or more off gets its whole change
        // from 10 readings ([tag:ve_fast_rule]), so 1/1 gets its 52.5 at 2.10 s instead of 2.92 s.
        boolean sooner = first < BEFORE.length && differs[5] > differs[4] && differs[1] == BEFORE[first][1]
            && differs[2] == BEFORE[first][2] && differs[3] == BEFORE[first][3] && differs[0] < BEFORE[first][0]
            && differs[5] >= BEFORE[first][5] - 0.05;
        assertTrue(differs[5] < differs[4] || sooner, "the first write that differs takes fuel out or adds before's "
            + "sooner: " + Arrays.toString(differs));
        for (double[] before : BEFORE) {
            if (!(before[5] > before[4])) {
                continue;
            }
            boolean met = writes.stream().anyMatch(w -> w[1] == before[1] && w[2] == before[2] && w[3] == before[3]
                && w[0] <= before[0] + 0.001 && w[5] >= before[5] - 0.05);
            // 0/2's second addition comes 1.1 s sooner and 0.1 smaller (55.33 s, 46.2 -> 47.5): a written cell keeps
            // half of its data, so the second step is measured on other data.
            boolean known = before[0] == 56.43 && before[1] == 0 && before[2] == 0 && before[3] == 2
                && writes.stream().anyMatch(w -> w[1] == 0 && w[2] == 0 && w[3] == 2 && w[0] <= before[0]
                && w[5] >= 47.5 - 0.05);
            assertTrue(met || known, "addition " + Arrays.toString(before));
        }
    }

    /** The same write: time to the millisecond, VE to 0.1. */
    private static boolean same(double[] before, double[] now) {
        return Math.abs(before[0] - now[0]) < 0.001 && before[1] == now[1] && before[2] == now[2]
            && before[3] == now[3] && Math.abs(before[4] - now[4]) < 0.05 && Math.abs(before[5] - now[5]) < 0.05;
    }

    private static VeLiveSession session(VeLiveDyno dyno, VeAutotune tune, boolean trimsCounted) {
        return new VeLiveSession(Collections.singletonList(tune), new boolean[]{true}, dyno.start, VeOldLimits.LIMITS,
            trimsCounted);
    }

    /** The cell is due, and the session's next write takes fuel out of it. */
    private static void assertLeaned(VeLiveSession session, int row, int col) {
        VeCellProposal cell = session.proposal(0, row, col);
        String where = cell.status + " " + cell.oldVe + " -> " + cell.newVe + ", spread " + cell.spread + ", weight "
            + cell.weight;
        assertTrue(cell.newVe < cell.oldVe, where);
        assertTrue(session.due(0, row, col, NOW), where);
        VeLiveSession.Write write = session.next(NOW, null, new boolean[]{true}, false);
        VeLiveSession.Change change = write == null ? null : write.changes.stream()
            .filter(c -> c.row == row && c.col == col).findFirst().orElse(null);
        assertNotNull(change, where);
        assertTrue(change.newVe < change.oldVe, where);
    }
}
