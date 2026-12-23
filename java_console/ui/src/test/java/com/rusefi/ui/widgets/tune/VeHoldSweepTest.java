package com.rusefi.ui.widgets.tune;

import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.DoubleUnaryOperator;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.LOAD_BINS_KPA;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.RPM_BINS;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_hold_average] A real sweep still counts as passing with the averaged hold: pulls at 200 to 1000 rpm/s, slow
 * rolls at 50 rpm/s through the bike's idle cells and the test model's wide ones, and a throttle blip from idle. Each
 * runs today (the hold on the point itself, {@link VeAutotune#averageHold} false) and now, with the same seed, and the
 * numbers are printed side by side: how much of the sweep holds, the writes, and how close the table ends to the
 * truth. A write counts as one at a hold of the averaged point only when the session says so at the time it decided
 * the write ({@link VeLiveSession#averageOnlyHoldForUnitTest} at the judged time the writer used).
 */
class VeHoldSweepTest {
    /** What one run did: the share of the sweep's judged points that held, the writes, and the table at the end. */
    static final class Sweep {
        double judged;
        double held;
        int writes;
        double moved;
        int leanerAtAverageHold;
        int atAverageHold;
        double error;
        double lean;
        int reversals;

        double holdShare() {
            return judged == 0 ? 0 : held / judged;
        }

        String text() {
            return String.format(Locale.ROOT, "held %5.1f %%, writes %d (%.1f %% moved, %d at an averaged hold, %d of "
                + "them leaner), worst %.2f %%, lean %.2f %%, reversals %d", holdShare() * 100, writes, moved * 100,
                atAverageHold, leanerAtAverageHold, error * 100, lean * 100, reversals);
        }
    }

    private static void average(VeLiveDyno dyno, boolean average) {
        for (VeAutotune tune : dyno.tunes) {
            tune.averageHold = average;
        }
    }

    /** Counts the writes into {@code sweep} while {@code counts} says the time of the write's decision counts. */
    private static void countWrites(VeLiveDyno dyno, Sweep sweep, DoubleUnaryOperator counts) {
        dyno.onWrite = w -> {
            double judged = dyno.engine.judgedTime;
            if (Double.isNaN(counts.applyAsDouble(judged))) {
                return;
            }
            boolean atAverage = dyno.session.averageOnlyHoldForUnitTest((int) w[1], (int) w[2], (int) w[3], judged);
            sweep.writes++;
            sweep.moved += Math.abs(w[5] / w[4] - 1);
            sweep.atAverageHold += atAverage ? 1 : 0;
            sweep.leanerAtAverageHold += atAverage && w[5] < w[4] ? 1 : 0;
        };
    }

    /** The pulls of {@link VeLiveSessionTest}: the same seeds, rates and errors, today or now, at {@code hz} frames. */
    static Sweep pulls(long seed, double rate, boolean stft, double delayError, boolean average, double to, double hz)
            throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(seed, VeLiveSessionTest.SMOOTH, 0.3);
        dyno.pollHz = hz;
        average(dyno, average);
        dyno.stft = stft;
        dyno.delayError = delayError;
        Sweep sweep = new Sweep();
        countWrites(dyno, sweep, t -> t);
        VeLiveSessionTest.pulls(dyno, rate, 20, j -> {
            sweep.judged++;
            sweep.held += dyno.tunes.get(0).holding(j.time) ? 1 : 0;
        });
        sweep.error = VeLiveSessionTest.pullError(dyno, VeLiveSessionTest.PULL_FROM, to);
        sweep.lean = VeLiveSessionTest.pullLean(dyno, VeLiveSessionTest.PULL_FROM, to);
        sweep.reversals = VeLiveSessionTest.reversals(dyno);
        return sweep;
    }

    /**
     * Pulls at 200 to 1000 rpm/s from a settled start, at 20 and at 9 frames a second (a full data log polled every
     * 100 ms): the writes and the table at the end are today's, the share of
     * the pull that holds rises by at most half a percentage point (the averaged point stays within half the
     * tolerance of where it settled for at most about 0.2 s of the start of a slow pull, where only fuel may be added),
     * and no fuel is taken out at a hold of the averaged point.
     */
    @Test
    void pullsStillPassAndLearnAsToday() throws IniParsingException {
        StringBuilder table = new StringBuilder("pull | today | now\n");
        Object[][] cases = {
            {2L, 200.0, false, 0.0, 4600.0}, {2L, 200.0, true, 0.0, 4600.0},
            {2L, 300.0, false, 0.0, 4600.0}, {2L, 300.0, true, 0.0, 4600.0},
            {2L, 400.0, false, 0.0, 4600.0}, {2L, 400.0, true, 0.0, 4600.0},
            {2L, 600.0, false, 0.0, 4600.0}, {2L, 600.0, true, 0.0, 4600.0},
            {2L, 700.0, false, 0.0, 4600.0}, {2L, 700.0, true, 0.0, 4600.0},
            {3L, 1000.0, false, -0.05, 4100.0}, {3L, 1000.0, false, 0.0, 4100.0}, {3L, 1000.0, false, 0.05, 4100.0},
        };
        List<String> failed = new ArrayList<>();
        for (double hz : new double[]{20, 9}) {
            for (Object[] c : cases) {
                long seed = (Long) c[0];
                double rate = (Double) c[1];
                boolean stft = (Boolean) c[2];
                double delayError = (Double) c[3];
                double to = (Double) c[4];
                Sweep today = pulls(seed, rate, stft, delayError, false, to, hz);
                Sweep now = pulls(seed, rate, stft, delayError, true, to, hz);
                String what = String.format(Locale.ROOT, "%2.0f Hz, %4.0f rpm/s, STFT %-5s, delay error %+.2f s", hz,
                    rate, stft, delayError);
                table.append(what).append(" | ").append(today.text()).append(" | ").append(now.text()).append('\n');
                boolean passes = now.holdShare() <= today.holdShare() + 0.005
                    && now.error <= today.error + 1e-9 && now.lean <= today.lean + 1e-9
                    && now.reversals <= today.reversals && now.leanerAtAverageHold == 0
                    && now.writes == today.writes && Math.abs(now.moved - today.moved) <= 1e-9;
                if (!passes) {
                    failed.add(what);
                }
            }
        }
        System.out.println(table);
        assertTrue(failed.isEmpty(), failed + "\n" + table);
    }

    /**
     * RPM rolling at {@code rate} between two speeds at a fixed load, with the bike idle's frame-to-frame jitter on
     * top (not its slow wander, which over a second can stop a roll as well as the throttle can).
     */
    private static VeLiveDyno.Scenario roll(double from, double to, double rate, double load, double settle,
                                            VeIdleTrace jitter) {
        double up = (to - from) / rate;
        double cycle = 2 * (settle + up);
        return t -> {
            double inCycle = t % cycle;
            double rpm;
            if (inCycle < settle) {
                rpm = from;
            } else if (inCycle < settle + up) {
                rpm = from + rate * (inCycle - settle);
            } else if (inCycle < 2 * settle + up) {
                rpm = to;
            } else {
                rpm = to - rate * (inCycle - 2 * settle - up);
            }
            double wobble = jitter == null ? 0 : jitter.rpm(t) - VeIdleTrace.RPM;
            double loadWobble = jitter == null ? 0 : jitter.load(t) - VeIdleTrace.LOAD;
            return new double[]{rpm + wobble, load + loadWobble, VeIdleTrace.TPS, 0};
        };
    }

    /**
     * A roll at 50 rpm/s, today or now, where the true VE over the table's rises by 6 % from {@code from} to
     * {@code to} around {@code level}: a cell written from one side of it is off by the gradient. The sweep holds the
     * rolling part's judged points and the writes decided while rolling; its error and lean are the worst along the
     * roll at the end.
     */
    static Sweep roll(double[] rpmBins, double[] loadBins, double from, double to, double load, boolean jitter,
                      boolean average, double level) throws IniParsingException {
        VeLiveDyno.Truth truth = (c, rpm, l) -> level * (1 + 0.06 * (Math.max(from, Math.min(to, rpm)) - from)
            / (to - from));
        VeLiveDyno dyno = new VeLiveDyno(5, truth, 0.3, false, rpmBins, loadBins);
        average(dyno, average);
        double rate = 50;
        double settle = 3;
        double up = (to - from) / rate;
        double cycle = 2 * (settle + up);
        VeIdleTrace wobble = jitter ? VeIdleTrace.jitter(5, 6 * cycle + 2) : null;
        VeLiveDyno.Scenario roll = roll(from, to, rate, load, settle, wobble);
        dyno.run(roll, 1);
        dyno.startLive();
        Sweep sweep = new Sweep();
        DoubleUnaryOperator rolling = time -> {
            double t = time % cycle;
            return t > settle && t < settle + up ? t - settle : t > 2 * settle + up ? t - 2 * settle - up : Double.NaN;
        };
        dyno.engine.setListener(j -> {
            if (!Double.isNaN(rolling.applyAsDouble(j.time)) && j.engineReason == null) {
                sweep.judged++;
                sweep.held += dyno.tunes.get(0).holding(j.time) ? 1 : 0;
            }
        });
        countWrites(dyno, sweep, rolling);
        dyno.run(roll, 5 * cycle);
        for (int c = 0; c < 2; c++) {
            for (double rpm = from; rpm <= to; rpm += 5) {
                double error = dyno.pointError(c, rpm, load);
                sweep.error = Math.max(sweep.error, Math.abs(error));
                sweep.lean = Math.max(sweep.lean, -error);
            }
        }
        sweep.reversals = VeHoldSweepTest.reversals(dyno);
        return sweep;
    }

    private static int reversals(VeLiveDyno dyno) {
        int count = 0;
        for (int c = 0; c < 2; c++) {
            for (int row = 0; row < dyno.loadBins.length; row++) {
                for (int col = 0; col < dyno.rpmBins.length; col++) {
                    count += dyno.reversals(c, row, col);
                }
            }
        }
        return count;
    }

    /**
     * A slow roll at 50 rpm/s through cells where the table is 5 % rich or 5 % lean, with a gradient across the cells,
     * through the bike's idle cells (100 and 125 rpm apart, a hold tolerance of 25 and 31 rpm) and the test model's
     * 1000 rpm cells (100 rpm), with and without the idle's frame-to-frame jitter on top. The averaged point holds
     * only where it stays within half the point's tolerance, which a 50 rpm/s roll leaves within half a second
     * through the bike's cells and within a second through the wide ones; only the jitter's residue in the average
     * makes it hold now and then. Below the high-load rows a cell with its full weight is written at such a hold
     * whatever the seam says ([tag:ve_idle_average_hold]), so with the jitter some leaner writes go out there
     * (printed): on seed 5 the bike's cells with the jitter run 0.51 % lean along the roll with the table rich and
     * 2.84 % with it lean, the test model's 0.42 % with it lean, the same today and now. The seam's share of the roll
     * that holds rises by at most 7 points, the lean along the roll by at most 0.6 % and the error of a rich table
     * by at most 0.15 %.
     */
    @Test
    void aSlowRollStillPasses() throws IniParsingException {
        StringBuilder table = new StringBuilder("roll at 50 rpm/s | today | now\n");
        double[][] axes = {VeIdleHoldTest.BIKE_RPM, VeIdleHoldTest.BIKE_LOAD, RPM_BINS, LOAD_BINS_KPA};
        String[] names = {"bike idle cells 800-1250 rpm", "test model cells 2000-4000 rpm"};
        List<String> failed = new ArrayList<>();
        double[][] spans = {{800, 1250, 50}, {2000, 4000, 50}};
        for (int a = 0; a < 2; a++) {
            for (boolean jitter : new boolean[]{false, true}) {
                for (double level : new double[]{0.95, 1 / 0.95}) {
                    Sweep today = roll(axes[2 * a], axes[2 * a + 1], spans[a][0], spans[a][1], spans[a][2], jitter,
                        false, level);
                    Sweep now = roll(axes[2 * a], axes[2 * a + 1], spans[a][0], spans[a][1], spans[a][2], jitter,
                        true, level);
                    String what = names[a] + (jitter ? ", jitter" : "") + (level < 1 ? ", table rich" : ", table lean");
                    table.append(what).append(" | ").append(today.text()).append(" | ").append(now.text())
                        .append('\n');
                    boolean passes = now.holdShare() <= today.holdShare() + 0.07 && now.lean <= today.lean + 0.006
                        && (level > 1 || now.error <= today.error + 0.0015);
                    if (!passes) {
                        failed.add(what);
                    }
                }
            }
        }
        System.out.println(table);
        assertTrue(failed.isEmpty(), failed + "\n" + table);
    }

    /**
     * A throttle blip from the wandering idle (TPS 3 to 35 %, RPM up 900 in 0.3 s and back in 0.6 s), where the table
     * is 5 % lean or 5 % rich: from 0.2 s after its start until 1 s after the RPM came back no judged point holds,
     * today or now (the average leaves half the tolerance soon after the RPM leaves the tolerance, which it does at
     * once), no fuel is taken out at a hold from the blip's start on, and with the table lean no cell is written at a
     * hold then.
     */
    @Test
    void aThrottleBlipDoesNotHold() throws IniParsingException {
        StringBuilder table = new StringBuilder("blip | held during the blip and the second after, today / now | "
            + "writes at a hold then, today / now | leaner writes at a hold then, today / now\n");
        for (double level : new double[]{1 / 0.95, 0.95}) {
            for (long seed = 21; seed <= 24; seed++) {
                int[][] counts = new int[2][5];
                for (int k = 0; k < 2; k++) {
                    boolean average = k == 1;
                    VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> level, 0.3, false,
                        VeIdleHoldTest.BIKE_RPM, VeIdleHoldTest.BIKE_LOAD);
                    dyno.ecuNoise = new double[][]{{0.048, 0}, {0.017, 0.18}};
                    average(dyno, average);
                    VeIdleTrace idle = new VeIdleTrace(seed, 40);
                    double blipAt = 20;
                    VeLiveDyno.Scenario blip = t -> {
                        double[] point = idle.at(t);
                        double since = t - blipAt;
                        if (since >= 0 && since < 0.9) {
                            point[0] += since < 0.3 ? 900 * since / 0.3 : 900 * (0.9 - since) / 0.6;
                            point[2] = since < 0.3 ? 35 : VeIdleTrace.TPS;
                            point[1] = Math.min(55, point[1] + (since < 0.3 ? 5 : 0));
                        }
                        return point;
                    };
                    dyno.run(blip, 5);
                    dyno.startLive();
                    int[] mine = counts[k];
                    dyno.engine.setListener(j -> {
                        if (j.time >= blipAt && j.time <= blipAt + 1.9) {
                            boolean held = dyno.tunes.get(0).holding(j.time);
                            mine[0]++;
                            mine[1] += held ? 1 : 0;
                            mine[3] += held && j.time >= blipAt + 0.2 ? 1 : 0;
                        }
                    });
                    dyno.onWrite = w -> {
                        double now = dyno.engine.judgedTime;
                        if (now >= blipAt && now <= blipAt + 1.9
                                && dyno.tunes.get((int) w[1]).holding(now, (int) w[2], (int) w[3])) {
                            mine[2]++;
                            mine[4] += w[5] < w[4] ? 1 : 0;
                        }
                    };
                    dyno.run(blip, 30);
                }
                String what = (level > 1 ? "table lean" : "table rich") + ", seed " + seed;
                table.append(String.format(Locale.ROOT, "%s | %d of %d / %d of %d | %d / %d | %d / %d%n", what,
                    counts[0][1], counts[0][0], counts[1][1], counts[1][0], counts[0][2], counts[1][2], counts[0][4],
                    counts[1][4]));
                assertEquals(0, counts[0][3], what + " today");
                assertEquals(0, counts[1][3], what + " now");
                assertEquals(0, counts[0][4], what + " today");
                assertEquals(0, counts[1][4], what + " now");
                if (level > 1) {
                    assertEquals(0, counts[0][2], what + " today");
                    assertEquals(0, counts[1][2], what + " now");
                }
            }
        }
        System.out.println(table);
    }
}
