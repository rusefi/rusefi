package com.rusefi.ui.widgets.tune;

import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_idle_average_hold] A held idle on the bike's axes near idle (RPM 800, 900, 1000, 1125, 1250; load 40, 45,
 * 50, 55 kPa) with the first session's jitter ({@link VeIdleTrace}) and widebands (rear 4.8 % white, front 1.7 % with
 * a 0.18 s time constant): the idle cell 1000 rpm / 50 kPa and its neighbours 5 % off, held for 60 s (and 10 minutes),
 * at 9, 20 and 25 frames a second, closed loop off and closed loop on with trim learning on. The point itself rarely
 * holds still there, and the 10 % load band leaves no gap in the data for the passed rule; below the high-load rows a
 * cell with its full weight is written while the averaged point holds next to it, adding fuel and taking it out alike.
 * The still idle (no jitter, the same widebands) is what the tool does when nothing but the wideband noise moves: the
 * noise the writes follow.
 */
class VeIdleHoldTest {
    static final double[] BIKE_RPM = {800, 900, 1000, 1125, 1250};
    static final double[] BIKE_LOAD = {40, 45, 50, 55};
    static final int IDLE_ROW = 2;
    static final int IDLE_COL = 2;
    static final double SESSION_SECONDS = 60;
    static final double CHUNK = 0.1;
    static final long[] SEEDS = {11, 12, 13, 14, 15, 16};
    static final double[] FRAME_RATES = {9, 20, 25};
    /** The true VE over the ECU's: the ECU's VE 5 % low (the cell reads lean) and 5 % high (rich). */
    static final double[] RATIOS = {1 / 0.95, 1 / 1.05};
    static final String[] CYLINDERS = {"rear", "front"};
    /** Where {@link Result#errors} holds the idle's mixture error and the error at the mean idle point. */
    static final int MIXTURE = 3;
    static final int POINT = 5;
    /** Points of the trace per {@link #CHUNK} that the idle's mixture error averages over. */
    static final int MIXTURE_POINTS = 5;
    /** How long a write takes to reach the ECU's RAM on the simulated link. */
    static final double UPLOAD_SECONDS = 0.3;
    /** A high-load start below the idle row: the same idle, its rows now high load. */
    static final double HIGH_LOAD_FROM_KPA = 45;

    /**
     * One cell write: when after Start, how much (share of the VE), the cell's data then, and the hold when the
     * session decided it (at the judged time the writer used).
     */
    static final class Write {
        final double time;
        final double step;
        final double weight;
        final double spread;
        /** The point itself held next to the cell. */
        final boolean still;
        /** The cell had the full weight at a hold that only the averaged point showed. */
        final boolean averageOnly;
        /** No new data had reached the cell or its neighbours for a while: the engine went past it. */
        final boolean passed;
        /** The RPM spread (standard deviation) of the frames on the cell since its last write. */
        final double rpmSpread;

        Write(double time, double step, double weight, double spread, boolean still, boolean averageOnly,
              boolean passed, double rpmSpread) {
            this.time = time;
            this.step = step;
            this.weight = weight;
            this.spread = spread;
            this.still = still;
            this.averageOnly = averageOnly;
            this.passed = passed;
            this.rpmSpread = rpmSpread;
        }

        /** Written only because the averaged point held: neither the point itself held nor had the engine gone past. */
        boolean byAverageOnly() {
            return averageOnly && !still && !passed;
        }
    }

    /** What one held idle did to the idle cell of each cylinder. */
    static final class Result {
        final List<List<Write>> writes = Arrays.asList(new ArrayList<>(), new ArrayList<>());
        /**
         * Every {@link #CHUNK}: time after Start, cell error per cylinder, the idle's mixture error per cylinder (what
         * the ECU's RAM delivers over what the engine needs, averaged over the trace's own points in the chunk: the
         * mixture the wandering idle runs, through all four corners around it), and the error at the mean idle point
         * alone (on the 50 kPa breakpoint, so only that row counts) per cylinder.
         */
        final List<double[]> errors = new ArrayList<>();
        /**
         * At the end, per cylinder, the error of the side cells at 45 and 55 kPa next to the idle cell and its 1125 rpm
         * neighbour: the leanest and the richest of them.
         */
        final double[][] sides = new double[2][2];
        /** Clean frames on which the point itself held next to the idle cell, and the averaged point. */
        double stillFrames;
        double averageFrames;
        double judgedFrames;
        /** Writes of every cell, per cylinder. */
        final int[] allWrites = new int[2];

        double stillShare() {
            return judgedFrames == 0 ? 0 : stillFrames / judgedFrames;
        }

        double averageShare() {
            return judgedFrames == 0 ? 0 : averageFrames / judgedFrames;
        }

        /** Seconds after Start until the cell first comes within {@code within}; infinite when it never does. */
        double timeWithin(int c, double within) {
            for (double[] e : errors) {
                if (Math.abs(e[1 + c]) <= within) {
                    return e[0];
                }
            }
            return Double.POSITIVE_INFINITY;
        }

        /** Largest |cell error| ({@code point} false) or |idle mixture error| from {@code from} seconds on. */
        double worstAfter(int c, double from, boolean point) {
            double worst = 0;
            for (double[] e : errors) {
                if (e[0] >= from) {
                    worst = Math.max(worst, Math.abs(e[(point ? 3 : 1) + c]));
                }
            }
            return worst;
        }

        /** Seconds after Start of the idle cell's first write that moves it {@code richer} or leaner; infinite: none. */
        double first(int c, boolean richer) {
            for (Write w : writes.get(c)) {
                if (richer ? w.step > 0 : w.step < 0) {
                    return w.time;
                }
            }
            return Double.POSITIVE_INFINITY;
        }

        /** Direction changes of the cell's writes from {@code from} seconds on. */
        int reversalsAfter(int c, double from) {
            int count = 0;
            double last = 0;
            for (Write w : writes.get(c)) {
                double sign = Math.signum(w.step);
                if (w.time >= from && last != 0 && sign != 0 && sign != last) {
                    count++;
                }
                last = sign == 0 ? last : sign;
            }
            return count;
        }
    }

    static VeLiveDyno bikeDyno(long seed, double ratio, double hz, boolean closedLoop) throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> ratio, UPLOAD_SECONDS, false, BIKE_RPM, BIKE_LOAD);
        dyno.pollHz = hz;
        dyno.ecuNoise = new double[][]{{0.048, 0}, {0.017, 0.18}};
        if (closedLoop) {
            dyno.closedLoop = true;
            dyno.learning = true;
            dyno.trims = new double[][][]{VeAutotuneTestModel.trims(0), VeAutotuneTestModel.trims(0)};
        }
        return dyno;
    }

    /**
     * Idles on the idle cell (with closed loop on long enough for the ECU to learn first), starts live tuning and
     * holds the idle there for {@code seconds}, with the dyno's limits.
     * @param jitter how far the idle wanders, as a share of the session's; 0 holds it still at its mean
     */
    static Result idle(long seed, double ratio, double hz, boolean closedLoop, double jitter, double seconds)
            throws IniParsingException {
        return idle(seed, ratio, hz, closedLoop, jitter, seconds, Double.NaN);
    }

    /**
     * {@link #idle(long, double, double, boolean, double, double)}
     * @param highLoadKpa where high load starts; NaN keeps the dyno's limits
     */
    static Result idle(long seed, double ratio, double hz, boolean closedLoop, double jitter, double seconds,
                       double highLoadKpa) throws IniParsingException {
        VeLiveDyno dyno = bikeDyno(seed, ratio, hz, closedLoop);
        if (!Double.isNaN(highLoadKpa)) {
            dyno.limit(VeOldLimits.LIMITS.withHighLoadKpa(highLoadKpa));
        }
        double before = closedLoop ? 35 : 5;
        VeIdleTrace trace = new VeIdleTrace(seed, before + seconds + 1, VeIdleTrace.RPM, VeIdleTrace.LOAD, jitter);
        Result result = new Result();
        dyno.run(trace, before);
        dyno.startLive();
        double start = dyno.time;
        // The RPM of the clean frames since the idle cell's last write, per cylinder: n, sum, sum of squares.
        double[][] rpm = new double[2][3];
        dyno.engine.setListener(j -> {
            if (j.engineReason == null) {
                result.judgedFrames++;
                VeAutotune tune = dyno.tunes.get(0);
                if (tune.holdingStill(j.time, IDLE_ROW, IDLE_COL)) {
                    result.stillFrames++;
                }
                if (tune.averageHolds(j.time, IDLE_ROW, IDLE_COL)) {
                    result.averageFrames++;
                }
                double now = trace.rpm(j.time);
                for (double[] r : rpm) {
                    r[0]++;
                    r[1] += now;
                    r[2] += now * now;
                }
            }
        });
        dyno.onWrite = w -> {
            int c = (int) w[1];
            result.allWrites[c]++;
            if ((int) w[2] == IDLE_ROW && (int) w[3] == IDLE_COL) {
                double judged = dyno.engine.judgedTime;
                VeCellProposal cell = dyno.session.proposal(c, IDLE_ROW, IDLE_COL);
                double[] r = rpm[c];
                double mean = r[1] / r[0];
                result.writes.get(c).add(new Write(w[0] - start, w[5] / w[4] - 1, cell.weight, cell.spread,
                    dyno.tunes.get(c).holdingStill(judged, IDLE_ROW, IDLE_COL),
                    dyno.session.averageOnlyHoldForUnitTest(c, IDLE_ROW, IDLE_COL, judged),
                    dyno.session.passedForUnitTest(c, IDLE_ROW, IDLE_COL, judged),
                    Math.sqrt(Math.max(0, r[2] / r[0] - mean * mean))));
                Arrays.fill(r, 0);
            }
        };
        while (dyno.time < start + seconds) {
            double[] mixture = new double[2];
            for (int k = 0; k < MIXTURE_POINTS; k++) {
                dyno.run(trace, CHUNK / MIXTURE_POINTS);
                for (int c = 0; c < 2; c++) {
                    mixture[c] += dyno.pointError(c, trace.rpm(dyno.time), trace.load(dyno.time)) / MIXTURE_POINTS;
                }
            }
            result.errors.add(new double[]{dyno.time - start, dyno.cellError(0, IDLE_ROW, IDLE_COL),
                dyno.cellError(1, IDLE_ROW, IDLE_COL), mixture[0], mixture[1],
                dyno.pointError(0, VeIdleTrace.RPM, VeIdleTrace.LOAD), dyno.pointError(1, VeIdleTrace.RPM,
                VeIdleTrace.LOAD)});
        }
        for (int c = 0; c < 2; c++) {
            for (int row : new int[]{IDLE_ROW - 1, IDLE_ROW + 1}) {
                for (int col = IDLE_COL; col <= IDLE_COL + 1; col++) {
                    result.sides[c][0] = Math.min(result.sides[c][0], dyno.cellError(c, row, col));
                    result.sides[c][1] = Math.max(result.sides[c][1], dyno.cellError(c, row, col));
                }
            }
        }
        return result;
    }

    /** Every run of the matrices, kept for the tests that read them: the wandering idle and the still idle. */
    private static final Map<String, Result> RUNS = new HashMap<>();

    /** @param kind "idle" (the wandering idle), "still" (no jitter) or "high" (the idle rows high load) */
    static synchronized Result run(String kind, long seed, double ratio, double hz, boolean closedLoop,
                                   double seconds) throws IniParsingException {
        String key = kind + seed + "/" + ratio + "/" + hz + "/" + closedLoop + "/" + seconds;
        Result result = RUNS.get(key);
        if (result == null) {
            result = idle(seed, ratio, hz, closedLoop, kind.equals("still") ? 0 : 1, seconds,
                kind.equals("high") ? HIGH_LOAD_FROM_KPA : Double.NaN);
            RUNS.put(key, result);
        }
        return result;
    }

    static Result run(String kind, long seed, double ratio, double hz, boolean closedLoop) throws IniParsingException {
        return run(kind, seed, ratio, hz, closedLoop, SESSION_SECONDS);
    }

    private static String config(double hz, boolean closedLoop, double ratio, int c) {
        return String.format(Locale.ROOT, "%2.0f Hz, closed loop %-3s, VE %+.0f %%, %-5s", hz,
            closedLoop ? "on" : "off", (1 / ratio - 1) * 100, CYLINDERS[c]);
    }

    private static double median(List<Double> values) {
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        return sorted.get(sorted.size() / 2);
    }

    private static String seconds(double value) {
        return Double.isInfinite(value) ? "never" : String.format(Locale.ROOT, "%.1f s", value);
    }

    @Test
    void theTraceHasTheSessionsStatistics() {
        VeIdleTrace trace = new VeIdleTrace(7, 610);
        int n = 0;
        double sumSq = 0;
        double previous = Double.NaN;
        List<Double> rpm = new ArrayList<>();
        List<Double> load = new ArrayList<>();
        List<Integer> visits = new ArrayList<>();
        int visit = 0;
        boolean lastHigh = false;
        for (double t = 0; t < 600; t += 1 / 9.2) {
            double now = trace.rpm(t);
            boolean high = now > (1000 + 1125) / 2.0;
            if (!Double.isNaN(previous)) {
                sumSq += (now - previous) * (now - previous);
                n++;
                if (high != lastHigh) {
                    visits.add(visit);
                    visit = 0;
                }
            }
            visit++;
            lastHigh = high;
            previous = now;
            rpm.add(now);
            load.add(trace.load(t));
        }
        double frameStep = Math.sqrt(sumSq / n);
        Collections.sort(rpm);
        Collections.sort(load);
        Collections.sort(visits);
        double p5 = rpm.get(rpm.size() / 20);
        double p95 = rpm.get(rpm.size() * 19 / 20);
        double loadSpan = load.get(load.size() * 19 / 20) - load.get(load.size() / 20);
        int medianVisit = visits.get(visits.size() / 2);
        int visit90 = visits.get(visits.size() * 9 / 10);
        System.out.printf(Locale.ROOT, "trace: frame step %.1f rpm, 5-95 %% %.0f-%.0f rpm, load span %.2f kPa, nearest "
            + "cell visits median %d frames, 90th %d%n", frameStep, p5, p95, loadSpan, medianVisit, visit90);
        assertEquals(36, frameStep, 3);
        assertEquals(974, p5, 12);
        assertEquals(1099, p95, 12);
        assertEquals(2.8, loadSpan, 0.4);
        assertEquals(2, medianVisit, 1);
        assertEquals(8, visit90, 3);
    }

    /** The least share of the idle's clean frames on which the averaged point holds. */
    static final double HELD_SHARE = 0.15;

    /**
     * The point itself holds next to the idle cell on a few percent of the idle's clean frames at most (none at 20 and
     * 25 a second, where more frames fall in each second), as on the bike; the averaged point holds on a sixth to two
     * fifths of them ({@link #HELD_SHARE} at least), at each frame rate and with closed loop on and off.
     */
    @Test
    void aHeldIdleIsRecognisedAtNineTwentyAndTwentyFiveFrames() throws IniParsingException {
        List<String> failed = new ArrayList<>();
        for (double hz : FRAME_RATES) {
            for (boolean closedLoop : new boolean[]{false, true}) {
                for (long seed : SEEDS) {
                    Result idle = run("idle", seed, RATIOS[0], hz, closedLoop);
                    String what = String.format(Locale.ROOT, "seed %d, %.0f Hz, closed loop %s: the point held %.1f "
                            + "%%, the averaged point %.1f %%", seed, hz, closedLoop, idle.stillShare() * 100,
                        idle.averageShare() * 100);
                    System.out.println(what);
                    if (!(idle.stillShare() < 0.06 && idle.averageShare() > HELD_SHARE)) {
                        failed.add(what);
                    }
                }
            }
        }
        assertTrue(failed.isEmpty(), failed.toString());
    }

    /** The median time in which the front idle cell comes within 1 %, whichever way it was 5 % off. */
    static final double WITHIN_MEDIAN_SECONDS = 6;

    /**
     * The idle cell 5 % off, lean or rich: the front comes within 1 % after a median of at most
     * {@link #WITHIN_MEDIAN_SECONDS} at every frame rate, closed loop on or off (measured 1.0 to 1.7 s, and 5.5 s at
     * 9 frames a second with closed loop on from a rich start). Printed for both cylinders: the median time to within
     * 1 %, the writes of the idle cell and how many were sent only by the averaged hold. The rear's 4.8 % wideband
     * noise reads as exhaust reversion around the idle; below the warning rows that holds nothing back
     * ([tag:ve_reversion_below_warning_rows]).
     */
    @Test
    void theIdleCellComesWithinOnePercentInSecondsLeanOrRich() throws IniParsingException {
        StringBuilder table = new StringBuilder("config | within 1 % (median of 6) | writes of the idle cell (by the "
            + "averaged hold only)\n");
        List<String> failed = new ArrayList<>();
        for (double hz : FRAME_RATES) {
            for (boolean closedLoop : new boolean[]{false, true}) {
                for (double ratio : RATIOS) {
                    for (int c = 0; c < 2; c++) {
                        List<Double> within = new ArrayList<>();
                        int writes = 0;
                        int average = 0;
                        for (long seed : SEEDS) {
                            Result idle = run("idle", seed, ratio, hz, closedLoop);
                            within.add(idle.timeWithin(c, 0.01));
                            writes += idle.writes.get(c).size();
                            for (Write w : idle.writes.get(c)) {
                                average += w.byAverageOnly() ? 1 : 0;
                            }
                        }
                        table.append(String.format(Locale.ROOT, "%s | %s | %d (%d)%n", config(hz, closedLoop, ratio,
                            c), seconds(median(within)), writes, average));
                        if (c == 1 && !(median(within) <= WITHIN_MEDIAN_SECONDS)) {
                            failed.add(config(hz, closedLoop, ratio, c) + ": " + within);
                        }
                    }
                }
            }
        }
        System.out.println(table);
        assertTrue(failed.isEmpty(), failed + "\n" + table);
    }

    /**
     * After the front cell first came within 1 %, the writes follow the wideband noise. Each write at a hold stands on
     * about a second of data (the full weight), which with these widebands scatters by about 1 %; a still idle with
     * the same widebands shows what that alone does. Over all cases the front turns round no more often than at the
     * still idle; its idle point runs at most {@link #LEAN_OVERSHOOT} lean of the truth once within 1 % (measured up
     * to 3.0 % at 9 frames a second after a rich start: the averaged hold takes fuel out on about a second of data, at
     * the still idle 1.2 %) and at most {@link #RICH_NOISE} further rich than at the still idle.
     */
    @Test
    void afterwardsTheWritesFollowTheNoise() throws IniParsingException {
        StringBuilder table = new StringBuilder("front: config | idle point after within 1 %, worst lean idle / still "
            + "| worst rich idle / still | cell worst idle / still | reversals idle / still\n");
        int allIdle = 0;
        int allStill = 0;
        List<String> failed = new ArrayList<>();
        for (double hz : FRAME_RATES) {
            for (boolean closedLoop : new boolean[]{false, true}) {
                for (double ratio : RATIOS) {
                    double[] lean = new double[2];
                    double[] rich = new double[2];
                    double[] cell = new double[2];
                    int[] reversals = new int[2];
                    for (long seed : SEEDS) {
                        Result[] runs = {run("idle", seed, ratio, hz, closedLoop), run("still", seed, ratio, hz,
                            closedLoop)};
                        for (int k = 0; k < 2; k++) {
                            double from = runs[k].timeWithin(1, 0.01);
                            for (double[] e : runs[k].errors) {
                                if (e[0] >= from) {
                                    lean[k] = Math.max(lean[k], -e[POINT + 1]);
                                    rich[k] = Math.max(rich[k], e[POINT + 1]);
                                }
                            }
                            cell[k] = Math.max(cell[k], runs[k].worstAfter(1, from, false));
                            reversals[k] += runs[k].reversalsAfter(1, from);
                        }
                    }
                    String what = config(hz, closedLoop, ratio, 1);
                    table.append(String.format(Locale.ROOT, "%s | %.2f / %.2f %% | %.2f / %.2f %% | %.2f / %.2f %% | "
                            + "%d / %d%n", what, lean[0] * 100, lean[1] * 100, rich[0] * 100, rich[1] * 100,
                        cell[0] * 100, cell[1] * 100, reversals[0], reversals[1]));
                    allIdle += reversals[0];
                    allStill += reversals[1];
                    if (!(lean[0] <= LEAN_OVERSHOOT && rich[0] <= rich[1] + RICH_NOISE)) {
                        failed.add(what);
                    }
                }
            }
        }
        System.out.println(table);
        assertTrue(failed.isEmpty(), failed + "\n" + table);
        assertTrue(allIdle <= allStill, allIdle + " against " + allStill + "\n" + table);
    }

    /** How far lean of the truth the front's idle point may run once it came within 1 %. */
    static final double LEAN_OVERSHOOT = 0.031;

    /** The long idle: 10 minutes, read at 5 and 10. */
    static final double LONG_SECONDS = 600;
    static final long[] LONG_SEEDS = {21, 22, 23};
    /** The true VE over the ECU's at Start: right, the ECU's 5 % low (lean) and 5 % high (rich). */
    static final double[] LONG_RATIOS = {1, 1 / 0.95, 1 / 1.05};

    /** The mean of the idle's mixture error of cylinder {@code c} over the {@code seconds} before {@code at}. */
    static double mixtureBefore(Result result, int c, double at, double seconds) {
        double sum = 0;
        int n = 0;
        for (double[] e : result.errors) {
            if (e[0] > at - seconds - 1e-9 && e[0] <= at + 1e-9) {
                sum += e[MIXTURE + c];
                n++;
            }
        }
        return sum / n;
    }

    static Result longRun(long seed, double ratio, double hz, boolean closedLoop) throws IniParsingException {
        return run("idle", seed, ratio, hz, closedLoop, LONG_SECONDS);
    }

    /** How far from the truth the idle's mixture may end, from a rich start (mean of the seeds, both cylinders). */
    static final double RICH_END = 0.01;

    /**
     * The three cases where the idle stayed rich while removals needed the point itself to hold (20 frames a second
     * with closed loop on, 25 with closed loop off and on), the idle cell and its neighbours 5 % rich at Start: the
     * idle's mixture of each cylinder (the mean of the last 30 s before 5 and before 10 minutes, then of the seeds)
     * is within {@link #RICH_END} of the truth at 5 and at 10 minutes.
     */
    @Test
    void aRichIdleComesWithinOnePercentAtFiveAndTenMinutes() throws IniParsingException {
        double rich = LONG_RATIOS[2];
        Object[][] cases = {{20.0, true}, {25.0, false}, {25.0, true}};
        StringBuilder table = new StringBuilder("config | mixture at 5 / 10 min (mean of the seeds)\n");
        List<String> failed = new ArrayList<>();
        for (Object[] k : cases) {
            double hz = (Double) k[0];
            boolean closedLoop = (Boolean) k[1];
            for (int c = 0; c < 2; c++) {
                double half = 0;
                double end = 0;
                for (long seed : LONG_SEEDS) {
                    Result idle = longRun(seed, rich, hz, closedLoop);
                    half += mixtureBefore(idle, c, LONG_SECONDS / 2, 30) / LONG_SEEDS.length;
                    end += mixtureBefore(idle, c, LONG_SECONDS, 30) / LONG_SEEDS.length;
                }
                String what = String.format(Locale.ROOT, "%s | %+.2f / %+.2f %%", config(hz, closedLoop, rich, c),
                    half * 100, end * 100);
                table.append(what).append('\n');
                if (!(Math.abs(half) <= RICH_END && Math.abs(end) <= RICH_END)) {
                    failed.add(what);
                }
            }
        }
        System.out.println(table);
        assertTrue(failed.isEmpty(), failed + "\n" + table);
    }

    /** The front idle cell's first fuel from a lean start, at the latest. */
    static final double FIRST_FUEL_SECONDS = 6;
    /**
     * The rear idle cell's first fuel from a lean start, at the latest: its 4.8 % wideband noise reads as exhaust
     * reversion around the idle, which below the warning rows holds nothing back
     * ([tag:ve_reversion_below_warning_rows]).
     */
    static final double REAR_FIRST_FUEL_SECONDS = 10;

    /**
     * The idle cell and its neighbours 5 % lean at Start, at 9, 20 and 25 frames a second, closed loop off and on,
     * seeds 21 to 23: in every run the front idle cell gets its first fuel within {@link #FIRST_FUEL_SECONDS}
     * (measured 0.0 to 5.9 s), although the point itself never holds still there and the data never pauses, and the
     * rear's within {@link #REAR_FIRST_FUEL_SECONDS}. From a rich start each cylinder takes its first fuel out within
     * 10 s (printed).
     */
    @Test
    void aLeanIdleCellGetsItsFirstFuelWithinSeconds() throws IniParsingException {
        StringBuilder table = new StringBuilder("config | first fuel from a lean start, per seed | first removal from "
            + "a rich start, per seed\n");
        List<String> failed = new ArrayList<>();
        for (double hz : FRAME_RATES) {
            for (boolean closedLoop : new boolean[]{false, true}) {
                for (int c = 0; c < 2; c++) {
                    List<String> lean = new ArrayList<>();
                    List<String> rich = new ArrayList<>();
                    for (long seed : LONG_SEEDS) {
                        double first = longRun(seed, LONG_RATIOS[1], hz, closedLoop).first(c, true);
                        lean.add(seconds(first));
                        rich.add(seconds(longRun(seed, LONG_RATIOS[2], hz, closedLoop).first(c, false)));
                        if (!(first <= (c == 1 ? FIRST_FUEL_SECONDS : REAR_FIRST_FUEL_SECONDS))) {
                            failed.add(config(hz, closedLoop, LONG_RATIOS[1], c) + ", seed " + seed + ": " + first);
                        }
                    }
                    table.append(config(hz, closedLoop, LONG_RATIOS[1], c)).append(" | ").append(lean).append(" | ")
                        .append(rich).append('\n');
                }
            }
        }
        System.out.println(table);
        assertTrue(failed.isEmpty(), failed + "\n" + table);
    }

    /**
     * A held idle for 10 minutes, at 9, 20 and 25 frames a second, closed loop off and on, the idle cell and its
     * neighbours right at Start, 5 % lean or 5 % rich: where the idle's mixture ends (the mean of the last 30 s before
     * 5 and before 10 minutes) for each cylinder, and the writes a minute. Asserted per run for the front: it ends
     * within {@link #LONG_END} of the truth at 10 minutes, and from a right start it grows richer from 5 to 10 minutes
     * by no more than {@link #LONG_DRIFT}: the rich bias levels off.
     */
    @Test
    void aLongIdleLevelsOff() throws IniParsingException {
        StringBuilder table = new StringBuilder("config | front mixture at 5 / 10 min (10 min lowest to highest of the "
            + "seeds) | front side cells at 45 and 55 kPa after 10 min, leanest and richest || rear mixture at 5 / 10 "
            + "min (means of the seeds) | writes a minute, all cells, front / rear\n");
        List<String> failed = new ArrayList<>();
        for (double hz : FRAME_RATES) {
            for (boolean closedLoop : new boolean[]{false, true}) {
                for (double ratio : LONG_RATIOS) {
                    double[][] sum = new double[2][2];
                    double[] worstEnd = {Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY};
                    double[] sides = new double[2];
                    double[] writes = new double[2];
                    for (long seed : LONG_SEEDS) {
                        Result idle = longRun(seed, ratio, hz, closedLoop);
                        for (int c = 0; c < 2; c++) {
                            sum[c][0] += mixtureBefore(idle, c, LONG_SECONDS / 2, 30) / LONG_SEEDS.length;
                            sum[c][1] += mixtureBefore(idle, c, LONG_SECONDS, 30) / LONG_SEEDS.length;
                            writes[c] += idle.allWrites[c] / (LONG_SECONDS / 60) / LONG_SEEDS.length;
                        }
                        sides[0] = Math.min(sides[0], idle.sides[1][0]);
                        sides[1] = Math.max(sides[1], idle.sides[1][1]);
                        double half = mixtureBefore(idle, 1, LONG_SECONDS / 2, 30);
                        double end = mixtureBefore(idle, 1, LONG_SECONDS, 30);
                        worstEnd[0] = Math.min(worstEnd[0], end);
                        worstEnd[1] = Math.max(worstEnd[1], end);
                        String what = config(hz, closedLoop, ratio, 1) + String.format(Locale.ROOT, ", seed %d: front "
                            + "%+.2f %% at 5 min, %+.2f %% at 10 min", seed, half * 100, end * 100);
                        if (!(Math.abs(end) <= LONG_END && (ratio != 1 || end - half <= LONG_DRIFT))) {
                            failed.add(what);
                        }
                    }
                    table.append(String.format(Locale.ROOT, "%s | %+.2f / %+.2f %% (%+.2f to %+.2f) | %+.1f to %+.1f "
                            + "%% || %+.2f / %+.2f %% | %.1f / %.1f%n",
                        config(hz, closedLoop, ratio, 1).replace(", front", ""), sum[1][0] * 100, sum[1][1] * 100,
                        worstEnd[0] * 100, worstEnd[1] * 100, sides[0] * 100, sides[1] * 100, sum[0][0] * 100,
                        sum[0][1] * 100, writes[1], writes[0]));
                }
            }
        }
        System.out.println(table);
        assertTrue(failed.isEmpty(), failed + "\n" + table);
    }

    /** How far from the truth the front's idle mixture may end after 10 minutes. */
    static final double LONG_END = 0.01;
    /** How much richer the front's idle mixture may grow from 5 to 10 minutes. */
    static final double LONG_DRIFT = 0.005;

    /**
     * How much further rich of the truth than at the still idle the front's idle point may run once it came within
     * 1 %: two standard deviations of one full-weight estimate of the front (1.7 % noise with a 0.18 s time constant
     * over about a second of data: about 1 %).
     */
    static final double RICH_NOISE = 0.02;

    /**
     * [tag:ve_idle_average_hold] Below the high-load rows a removal goes out at a hold that only the averaged point
     * shows, as an addition does: from a rich start, at every frame rate, closed loop off and on, some of the idle
     * cell's leaner writes are sent by the averaged hold alone. With high load starting at
     * {@link #HIGH_LOAD_FROM_KPA}, the same idle's rows are high load and no leaner write goes out by the averaged hold
     * alone there: each needs the point itself to hold, or the engine to go past the cell, as before.
     */
    @Test
    void aRemovalAtAnAveragedHoldGoesOutBelowHighLoadAndNotInAHighLoadRow() throws IniParsingException {
        int[] leaner = new int[2];
        int[] averageOnly = new int[2];
        List<Double> weight = new ArrayList<>();
        List<Double> spread = new ArrayList<>();
        for (int k = 0; k < 2; k++) {
            for (double hz : FRAME_RATES) {
                for (boolean closedLoop : new boolean[]{false, true}) {
                    for (long seed : SEEDS) {
                        Result idle = run(k == 0 ? "idle" : "high", seed, RATIOS[1], hz, closedLoop);
                        for (int c = 0; c < 2; c++) {
                            for (Write w : idle.writes.get(c)) {
                                if (w.step < 0) {
                                    leaner[k]++;
                                    averageOnly[k] += w.byAverageOnly() ? 1 : 0;
                                    if (k == 0) {
                                        weight.add(w.weight);
                                        spread.add(w.spread);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        String what = String.format(Locale.ROOT, "leaner writes below high load %d (%d at a hold of the averaged point "
                + "only; weight median %.1f, spread median %.2f %%), in high-load rows %d (%d)", leaner[0],
            averageOnly[0], median(weight), median(spread) * 100, leaner[1], averageOnly[1]);
        System.out.println(what);
        assertTrue(averageOnly[0] > 0, what);
        assertEquals(0, averageOnly[1], what);
    }

    /** How lean of the truth a cell around a hunting idle may run. */
    static final double HUNT_LEANEST = 0.02;

    /**
     * [tag:ve_idle_average_hold] An idle that hunts across a whole cell (RPM 60 around the mean at 1 Hz, or 100 at
     * 2 Hz, plus the frame-to-frame jitter) with a VE that is right at the breakpoints and a mixture that swings with
     * the RPM between them (up to 2 % more fuel needed midway, which the bilinear table cannot follow), so that a
     * cell's data from the hunt reads it lean of its own breakpoint's need. The averaged point holds now and then; no
     * removal at such a hold leaves the cell lean of the truth (removals that leave it rich of the truth are allowed
     * and counted in the printed table), and no cell around the idle runs more than
     * {@link #HUNT_LEANEST} lean. The rear's noisy wideband reads as exhaust reversion now and then; those readings are
     * learned ([tag:ve_reversion_below_warning_rows]), and where they added more fuel than the cell needs, a removal at
     * an averaged hold takes some of it back (20 frames a second, 60 rpm at 1 Hz, seed 32: the rear's 2/2 and 2/3 from
     * +1.8 and +2.4 % rich to +1.0 and +1.8 %).
     */
    @Test
    void aHuntingIdleThatReadsLeanIsLeftLeanByNoRemovalAtAnAveragedHold() throws IniParsingException {
        StringBuilder table = new StringBuilder("hunt | held by the averaged point | leaner writes (at an averaged "
            + "hold only, of them leaving the cell lean) | leanest cell\n");
        double[][] hunts = {{60, 1}, {100, 2}};
        for (double hz : FRAME_RATES) {
            for (double[] hunt : hunts) {
                for (long seed : new long[]{31, 32}) {
                    VeLiveDyno dyno = new VeLiveDyno(seed, (c, r, l) -> 1 + 0.01 * Math.sin(2 * Math.PI
                        * (r - BIKE_RPM[IDLE_COL]) / (BIKE_RPM[IDLE_COL + 1] - BIKE_RPM[IDLE_COL]) - Math.PI / 2)
                        + 0.01, 0.3, false, BIKE_RPM, BIKE_LOAD);
                    dyno.pollHz = hz;
                    dyno.ecuNoise = new double[][]{{0.048, 0}, {0.015, 0.18}};
                    VeLiveDyno.Scenario idle = VeIdleTrace.hunting(seed, 70, hunt[0], hunt[1]);
                    dyno.run(idle, 5);
                    dyno.startLive();
                    double[] frames = new double[2];
                    dyno.engine.setListener(j -> {
                        if (j.engineReason == null) {
                            frames[0]++;
                            frames[1] += dyno.tunes.get(1).averageHolds(j.time) ? 1 : 0;
                        }
                    });
                    int[] mine = new int[3];
                    dyno.onWrite = w -> {
                        if (w[5] < w[4]) {
                            mine[0]++;
                            int c = (int) w[1];
                            int row = (int) w[2];
                            int col = (int) w[3];
                            double judged = dyno.engine.judgedTime;
                            boolean averageOnly = dyno.session.averageOnlyHoldForUnitTest(c, row, col, judged)
                                && !dyno.tunes.get(c).holdingStill(judged, row, col)
                                && !dyno.session.passedForUnitTest(c, row, col, judged);
                            mine[1] += averageOnly ? 1 : 0;
                            // The cell's error once this write is in: below 0 it runs lean of the truth.
                            double after = (1 + dyno.cellError(c, row, col)) * w[5] / w[4] - 1;
                            mine[2] += averageOnly && after < -1e-9 ? 1 : 0;
                        }
                    };
                    double worst = 0;
                    double start = dyno.time;
                    while (dyno.time < start + SESSION_SECONDS) {
                        dyno.run(idle, CHUNK);
                        for (int c = 0; c < 2; c++) {
                            for (int col = IDLE_COL; col <= IDLE_COL + 1; col++) {
                                worst = Math.max(worst, -dyno.cellError(c, IDLE_ROW, col));
                            }
                        }
                    }
                    String what = String.format(Locale.ROOT, "%2.0f Hz, %3.0f rpm at %.0f Hz, seed %d", hz, hunt[0],
                        hunt[1], seed);
                    table.append(String.format(Locale.ROOT, "%s | %.1f %% | %d (%d, %d) | %.2f %%%n", what,
                        frames[1] / frames[0] * 100, mine[0], mine[1], mine[2], worst * 100));
                    assertEquals(0, mine[2], what + "\n" + table);
                    assertTrue(worst <= HUNT_LEANEST, what + "\n" + table);
                }
            }
        }
        System.out.println(table);
    }

    /** Feeds {@code tune} 25 frames a second from {@code from} for {@code seconds}, the RPM 150 around 2500. */
    private static double jittered(VeAutotune tune, double from, double seconds) {
        double time = from;
        for (int i = 0; time < from + seconds; i++, time += 0.04) {
            Map<String, Double> frame = VeAutotuneTestModel.frame(true, i % 2 == 0 ? 2650 : 2350, 60, 1.0, 1.0);
            frame.put("currentVe", TableRebin.lookup(tune.ve.x, tune.ve.y, tune.ve.values, 2500, 60));
            tune.learn(frame, 1.0, 1.0, null, null, false, true, 0.04, time);
        }
        return time - 0.04;
    }

    /**
     * [tag:ve_hold_average] The averaged point holds where the point itself jumps out of the tolerance every frame. A
     * pause in the frames longer than {@link VeAutotuneEngine#MAX_GAP} (a lost link, a console that stopped) starts
     * the average afresh, so the hold has to be seen again for a second; a shorter one keeps it.
     */
    @Test
    void aPauseInTheFramesStartsTheAveragedHoldAfresh() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(9, (c, rpm, load) -> 1.0, 0.3);
        dyno.run(t -> new double[]{4500, 80, 30, 0}, 1);
        VeAutotune tune = dyno.tunes.get(0);
        double start = dyno.time + 1;
        double last = jittered(tune, start, 3);
        assertTrue(tune.averageHolds(last), "the averaged point holds");
        assertTrue(tune.averageHolds(last, 1, 1), "at the cell next to the point");
        assertFalse(tune.holdingStill(last, 1, 1), "the point itself never holds");
        last = jittered(tune, last + 0.2, 0.04);
        assertTrue(tune.averageHolds(last), "a pause shorter than the gap keeps the hold");
        last = jittered(tune, last + VeAutotuneEngine.MAX_GAP + 0.05, 0.04);
        assertFalse(tune.averageHolds(last), "a longer pause starts it afresh");
        double again = last;
        last = jittered(tune, last + 0.04, 0.9);
        assertFalse(tune.averageHolds(last), "not within a second of the pause");
        last = jittered(tune, last + 0.04, 2);
        assertTrue(tune.averageHolds(last), "it holds again " + (last - again) + " s later");
    }
}
