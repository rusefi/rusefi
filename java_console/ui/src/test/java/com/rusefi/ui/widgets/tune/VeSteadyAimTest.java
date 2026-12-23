package com.rusefi.ui.widgets.tune;

import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.function.DoubleUnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The cell target box's steadied point ({@link VeSteadyAim}) on synthetic traces made from the first bike session's
 * statistics ({@link VeIdleTrace}; no recorded data): at an idle it changes its words and its cell a few times a
 * minute instead of several times a second, a deliberate move of one cell still shows within about half a second, the
 * wander says "touching" and "BETWEEN" from known traces, and a point that does not move reads as the raw aim.
 */
public class VeSteadyAimTest {
    /** The bike's VE axes near idle. */
    static final VeCellAim.Axis RPM = VeCellAim.Axis.rpm(new Double[]{800.0, 900.0, 1000.0, 1125.0, 1250.0, 1500.0,
        1750.0, 2000.0}, 8);
    static final VeCellAim.Axis LOAD = VeCellAim.Axis.load(new Double[]{34.0, 38.0, 40.0, 45.0, 50.0, 55.0, 60.0}, 7,
        "kPa", 1);
    private static final double[] RATES = {9, 20, 25};
    private static final int SEEDS = 6;
    private static final double MINUTES = 5;
    /** The first seconds are left out of the counts: the box starts from the first frame. */
    private static final double WARM_UP = 10;

    /**
     * Changes per minute of the box's cell, of its state (the cell or the first word: ON CELL, TOWARD, BETWEEN) and of
     * its words (the cell or the whole state line, the neighbours it names included), steadied and raw.
     */
    static final class Flips {
        double cell;
        double state;
        double words;
        double rawState;
        double rawCell;
        double rawWords;
    }

    static Flips idleFlips(double hz) {
        Flips flips = new Flips();
        double minutes = 0;
        for (int seed = 0; seed < SEEDS; seed++) {
            VeIdleTrace idle = new VeIdleTrace(seed, MINUTES * 60 + 1);
            VeSteadyAim steady = new VeSteadyAim();
            VeCellAim raw = null;
            VeCellAim lastSteady = null;
            VeCellAim lastRaw = null;
            int frames = (int) Math.floor(MINUTES * 60 * hz);
            for (int i = 0; i < frames; i++) {
                double t = i / hz;
                double rpm = idle.rpm(t);
                double load = idle.load(t);
                VeCellAim aim = steady.add(t, RPM, LOAD, rpm, load);
                raw = VeCellAim.next(raw, RPM, LOAD, rpm, load);
                if (t < WARM_UP) {
                    lastSteady = aim;
                    lastRaw = raw;
                    continue;
                }
                flips.cell += cellChanged(lastSteady, aim) ? 1 : 0;
                flips.words += wordsChanged(lastSteady, aim) ? 1 : 0;
                flips.state += stateChanged(lastSteady, aim) ? 1 : 0;
                flips.rawCell += cellChanged(lastRaw, raw) ? 1 : 0;
                flips.rawState += stateChanged(lastRaw, raw) ? 1 : 0;
                flips.rawWords += wordsChanged(lastRaw, raw) ? 1 : 0;
                lastSteady = aim;
                lastRaw = raw;
            }
            minutes += MINUTES - WARM_UP / 60;
        }
        flips.cell /= minutes;
        flips.state /= minutes;
        flips.rawState /= minutes;
        flips.words /= minutes;
        flips.rawCell /= minutes;
        flips.rawWords /= minutes;
        return flips;
    }

    private static boolean cellChanged(VeCellAim before, VeCellAim now) {
        return before.row() != now.row() || before.column() != now.column();
    }

    private static boolean stateChanged(VeCellAim before, VeCellAim now) {
        return cellChanged(before, now) || !firstWord(before).equals(firstWord(now));
    }

    private static String firstWord(VeCellAim aim) {
        String text = aim.stateText();
        int space = text.indexOf(' ');
        return space < 0 ? text : text.substring(0, space);
    }

    private static boolean wordsChanged(VeCellAim before, VeCellAim now) {
        return cellChanged(before, now) || !before.stateText().equals(now.stateText());
    }

    @Test
    public void anIdleLikeTheSessionsChangesTheBoxAFewTimesAMinute() {
        StringBuilder report = new StringBuilder();
        for (double hz : RATES) {
            Flips flips = idleFlips(hz);
            report.append(String.format(Locale.ROOT, "%2.0f Hz: cell %.1f/min, state %.1f/min, words %.1f/min (raw: "
                + "cell %.1f/min, state %.1f/min, words %.1f/min)%n", hz, flips.cell, flips.state, flips.words,
                flips.rawCell, flips.rawState, flips.rawWords));
            // The raw aim at this idle changes several times a second, as on the bike.
            assertTrue(flips.rawState > 100, report.toString());
            assertTrue(flips.cell <= 2.5, report.toString());
            // Up to six changes of the first word a minute: the price of showing a move from the idle's wander
            // within about half a second (aMoveFromAWanderingIdleShowsWithinAboutHalfASecond).
            assertTrue(flips.state <= 6, report.toString());
            assertTrue(flips.words <= 10, report.toString());
        }
        System.out.print("VeSteadyAimTest idle:\n" + report);
    }

    /**
     * Seconds after a move of one cell ended until the box shows the new cell for good, the worst of the seeds: from
     * the 1000 rpm / 50 kPa cell's centre to the next one up in RPM or load, as a ramp, with the idle's frame-to-frame
     * jitter on top.
     */
    static double moveShows(double hz, double ramp, boolean rpmAxis) {
        double worst = Double.NEGATIVE_INFINITY;
        double start = 10;
        for (int seed = 0; seed < SEEDS; seed++) {
            VeIdleTrace jitter = VeIdleTrace.jitter(seed, start + ramp + 5);
            VeSteadyAim steady = new VeSteadyAim();
            double shown = Double.NaN;
            int frames = (int) Math.floor((start + ramp + 4) * hz);
            for (int i = 0; i < frames; i++) {
                double t = i / hz;
                double f = Math.max(0, Math.min(1, (t - start) / ramp));
                double rpm = jitter.rpm(t) - VeIdleTrace.RPM + 1000 + (rpmAxis ? 125 * f : 0);
                double load = jitter.load(t) + (rpmAxis ? 0 : 5 * f);
                VeCellAim aim = steady.add(t, RPM, LOAD, rpm, load);
                boolean there = rpmAxis ? aim.column() == 3 && aim.row() == 4 : aim.column() == 2 && aim.row() == 5;
                if (t >= start && there && Double.isNaN(shown)) {
                    shown = t - (start + ramp);
                } else if (!there && t > start + ramp) {
                    shown = Double.NaN;
                }
            }
            assertFalse(Double.isNaN(shown), "seed " + seed + " never showed the new cell for good");
            worst = Math.max(worst, shown);
        }
        return worst;
    }

    @Test
    public void aDeliberateMoveOfOneCellShowsWithinHalfASecond() {
        StringBuilder report = new StringBuilder();
        for (double hz : RATES) {
            for (double ramp : new double[]{0.5, 1}) {
                double rpm = moveShows(hz, ramp, true);
                double load = moveShows(hz, ramp, false);
                report.append(String.format(Locale.ROOT, "%2.0f Hz, %.1f s move: RPM %+.2f s, load %+.2f s%n", hz,
                    ramp, rpm, load));
                assertTrue(rpm <= 0.5 && load <= 0.5, report.toString());
            }
        }
        System.out.print("VeSteadyAimTest move (after the move ended):\n" + report);
    }

    /**
     * Seconds after a move of one cell ended until the box shows the new cell for good, from the full idle wander
     * (fast jitter and slow wander) centred anywhere within 0.35 of a bin of a cell's centre, up and down, in RPM
     * and in load, as a 0.5 s and a 1 s ramp. A move counts where the engine's own place (its one-second mean)
     * changes cell and stays at least 0.15 of a bin inside the new one for the next 4 s: a move that ends near an edge
     * is the engine between two cells, not a move into one.
     * @return the times, one per such move, sorted
     */
    static double[] movesFromTheIdle(double hz) {
        java.util.List<Double> times = new java.util.ArrayList<>();
        for (double ramp : new double[]{0.5, 1}) {
            for (int axis = 0; axis < 2; axis++) {
                for (int dir = -1; dir <= 1; dir += 2) {
                    for (int seed = 0; seed < 60; seed++) {
                        double shown = moveFromTheIdle(hz, ramp, axis == 0, dir, seed);
                        if (!Double.isNaN(shown)) {
                            times.add(shown);
                        }
                    }
                }
            }
        }
        double[] sorted = times.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        return sorted;
    }

    /** One move of {@link #movesFromTheIdle}; NaN where it does not count; infinite where the box never shows it. */
    private static double moveFromTheIdle(double hz, double ramp, boolean rpmAxis, int dir, int seed) {
        java.util.Random random = new java.util.Random(seed * 31L + 7);
        double offset = (random.nextDouble() - 0.5) * 0.7;
        double meanRpm = rpmAxis ? 1000 + offset * 110 : VeIdleTrace.RPM;
        double meanLoad = rpmAxis ? VeIdleTrace.LOAD : 50 + offset * 5;
        double size = rpmAxis ? (dir > 0 ? 125 : -100) : 5 * dir;
        double start = 30 + seed * 0.37;
        double end = start + ramp;
        VeIdleTrace idle = new VeIdleTrace(seed, end + 12, meanRpm, meanLoad, 1);
        VeCellAim.Axis axis = rpmAxis ? RPM : LOAD;
        DoubleUnaryOperator moved = t -> size * Math.max(0, Math.min(1, (t - start) / ramp));
        DoubleUnaryOperator place = t -> {
            double sum = 0;
            int n = 0;
            for (double u = t - 0.5; u <= t + 0.5; u += 0.01) {
                sum += (rpmAxis ? idle.rpm(u) : idle.load(u)) + moved.applyAsDouble(u);
                n++;
            }
            Double position = axis.position(sum / n);
            return position == null ? Double.NaN : position;
        };
        long before = Math.round(place.applyAsDouble(start - 1));
        for (double t = start - 1; t <= start; t += 0.05) {
            if (Math.round(place.applyAsDouble(t)) != before) {
                return Double.NaN;
            }
        }
        long after = Math.round(place.applyAsDouble(end + 0.5));
        if (after == before) {
            return Double.NaN;
        }
        for (double t = end + 0.5; t <= end + 4; t += 0.05) {
            double p = place.applyAsDouble(t);
            if (Math.round(p) != after || Math.abs(p - after) > 0.35) {
                return Double.NaN;
            }
        }
        VeSteadyAim steady = new VeSteadyAim();
        double shown = Double.POSITIVE_INFINITY;
        for (int i = 0; i < (int) ((end + 4) * hz); i++) {
            double t = i / hz;
            VeCellAim aim = steady.add(t, RPM, LOAD, idle.rpm(t) + (rpmAxis ? moved.applyAsDouble(t) : 0),
                idle.load(t) + (rpmAxis ? 0 : moved.applyAsDouble(t)));
            if (t < start) {
                continue;
            }
            boolean on = (rpmAxis ? aim.column() : aim.row()) == after;
            if (on && Double.isInfinite(shown)) {
                shown = t - end;
            } else if (!on) {
                shown = Double.POSITIVE_INFINITY;
            }
        }
        return shown;
    }

    @Test
    public void aMoveFromAWanderingIdleShowsWithinAboutHalfASecond() {
        StringBuilder report = new StringBuilder();
        for (double hz : RATES) {
            double[] times = movesFromTheIdle(hz);
            double late = java.util.Arrays.stream(times).filter(t -> t > 0.5).count() / (double) times.length;
            double p90 = times[(int) Math.floor(0.9 * (times.length - 1))];
            double worst = times[times.length - 1];
            report.append(String.format(Locale.ROOT, "%2.0f Hz: %d moves, 90 %% within %.2f s, %.0f %% after more than "
                + "0.5 s, the slowest %.2f s%n", hz, times.length, p90, late * 100, worst));
            assertTrue(times.length > 250, report.toString());
            assertTrue(p90 <= 0.5, report.toString());
            assertTrue(late <= 0.1, report.toString());
            assertTrue(worst <= 1.2, report.toString());
        }
        System.out.print("VeSteadyAimTest move from the idle wander (after the move ended):\n" + report);
    }

    @Test
    public void aWanderIntoBothNeighboursNamesBoth() {
        // 915-1085 rpm around 1000: a fifth of the points below the edge at 950, an eighth past 1062.5.
        VeCellAim both = sawtooth(915, 1085, 50, 15);
        assertEquals(2, both.column());
        assertEquals("ON CELL - touching 900 and 1125 rpm", both.stateText());
        assertEquals("ON CELL", both.shortStateText());
        assertTrue(both.reaches(VeCellAim.Side.LEFT));
        assertTrue(both.reaches(VeCellAim.Side.RIGHT));
        assertFalse(both.reaches(VeCellAim.Side.TOP));
        // Leaning to one side with a fifth of the points on the other: the words never send the tuner both ways.
        VeCellAim skewed = trace(t -> (t * 2) % 1 < 0.8 ? 1044 : 930, t -> 50, 15);
        String text = skewed.stateText();
        assertFalse(text.contains("TOWARD") && text.contains("900"), text);
        assertTrue(skewed.reaches(VeCellAim.Side.LEFT), "the ring and its mark still show the wander");
    }

    @Test
    public void aPointThatDoesNotMoveReadsAsTheRawAim() {
        double[][] points = {{1000, 50}, {1036, 50}, {1100, 50}, {1060, 47.4}, {1075, 52}, {700, 50}, {1000, 70},
            {2500, 20}};
        for (double[] p : points) {
            VeSteadyAim steady = new VeSteadyAim();
            VeCellAim raw = null;
            for (int i = 0; i < 25 * 12; i++) {
                VeCellAim aim = steady.add(i / 25.0, RPM, LOAD, p[0], p[1]);
                raw = VeCellAim.next(raw, RPM, LOAD, p[0], p[1]);
                String at = p[0] + "/" + p[1] + " at " + i;
                assertEquals(raw.stateText(), aim.stateText(), at);
                assertEquals(raw.state, aim.state, at);
                assertEquals(raw.row(), aim.row(), at);
                assertEquals(raw.column(), aim.column(), at);
                assertEquals(raw.dx(), aim.dx(), 1e-9, at);
                assertEquals(raw.dy(), aim.dy(), 1e-9, at);
                assertEquals(raw.offsetsText(), aim.offsetsText(), at);
                assertNotNull(aim.wander, at);
                assertEquals(aim.wander.xLow, aim.wander.xHigh, 1e-9, at);
                assertEquals(aim.wander.yLow, aim.wander.yHigh, 1e-9, at);
                for (VeCellAim.Side side : VeCellAim.Side.values()) {
                    assertFalse(aim.reaches(side), at);
                }
                assertEquals(raw, aim.withWander(null), at);
            }
            assertEquals(0, steady.movesForUnitTest());
        }
        // A steady point that steps a little inside the cell: the crosshair follows the average at once, and the box
        // reads as the raw aim again once the new place has settled.
        VeSteadyAim steady = new VeSteadyAim();
        for (int i = 0; i < 25 * 12; i++) {
            steady.add(i / 25.0, RPM, LOAD, 1000, 50);
        }
        VeCellAim aim = VeCellAim.NONE;
        int step = 25 * 12;
        int i = step;
        for (; (i - step) / 25.0 < VeSteadyAim.DISPLAY_SECONDS; i++) {
            aim = steady.add(i / 25.0, RPM, LOAD, 1040, 50);
        }
        // After one time constant of the box's average about two thirds of the step, as an exponential average goes.
        assertTrue(aim.dx() > 0.32 * 0.55 && aim.dx() < 0.32 * 0.75, "dx " + aim.dx());
        for (; i < step + 13; i++) {
            aim = steady.add(i / 25.0, RPM, LOAD, 1040, 50);
        }
        assertTrue(aim.dx() > 0.32 * 0.75 && aim.dx() < 0.32, "most of the way after half a second: " + aim.dx());
        assertEquals(1, steady.movesForUnitTest());
        for (; i < 25 * 14; i++) {
            aim = steady.add(i / 25.0, RPM, LOAD, 1040, 50);
        }
        assertEquals(VeCellAim.of(RPM, LOAD, 1040, 50).stateText(), aim.stateText());
        assertEquals(0.32, aim.dx(), 1e-9);
    }

    /** A known wander: the RPM runs up a sawtooth from {@code low} to {@code high} twice a second at 25 Hz. */
    private static VeCellAim sawtooth(double low, double high, double load, double seconds) {
        return trace(t -> low + (high - low) * ((t * 2) % 1), t -> load, seconds);
    }

    private static VeCellAim trace(DoubleUnaryOperator rpm, DoubleUnaryOperator load, double seconds) {
        VeSteadyAim steady = new VeSteadyAim();
        VeCellAim aim = VeCellAim.NONE;
        for (int i = 0; i < seconds * 25; i++) {
            double t = i / 25.0;
            aim = steady.add(t, RPM, LOAD, rpm.applyAsDouble(t), load.applyAsDouble(t));
        }
        return aim;
    }

    @Test
    public void aWanderIntoTheNextCellSaysTouching() {
        // 980-1080 rpm: the middle 80 % reaches 1070, past the edge at 1062.5; 17.5 % of the points are in 1125.
        VeCellAim aim = sawtooth(980, 1080, 50, 15);
        assertEquals(2, aim.column());
        assertEquals(4, aim.row());
        assertEquals(VeCellAim.State.ON_CELL, aim.state);
        assertEquals("ON CELL - touching 1125 rpm", aim.stateText());
        assertNotNull(aim.wander);
        assertEquals((990 - 1000) / 125.0, aim.wander.xLow, 0.05);
        assertEquals((1070 - 1000) / 125.0, aim.wander.xHigh, 0.05);
        assertEquals(0, aim.wander.yLow, 1e-9);
        assertTrue(aim.reaches(VeCellAim.Side.RIGHT));
        assertFalse(aim.reaches(VeCellAim.Side.LEFT));
        assertFalse(aim.reaches(VeCellAim.Side.TOP));

        // Within the cell: no touching.
        VeCellAim inside = sawtooth(960, 1050, 50, 15);
        assertEquals("ON CELL", inside.stateText());
        assertFalse(inside.reaches(VeCellAim.Side.RIGHT));

        // Toward the lower load, wandering into it: named once.
        VeCellAim load = trace(t -> 1000, t -> 46.8 + 3.2 * ((t * 2) % 1), 15);
        assertEquals(4, load.row());
        assertEquals("TOWARD 45 kPa", load.stateText());
        assertTrue(load.reaches(VeCellAim.Side.BOTTOM));

        // On the cell, touching both neighbours of one corner.
        VeCellAim both = trace(t -> 960 + 120 * ((t * 2) % 1), t -> 47.5 + 5.7 * ((t * 3) % 1), 15);
        assertEquals("ON CELL - touching 1125 rpm, 55 kPa", both.stateText());
        assertTrue(both.reaches(VeCellAim.Side.RIGHT));
        assertTrue(both.reaches(VeCellAim.Side.TOP));
    }

    @Test
    public void anEngineOnTwoCellsAboutEquallySaysSoAndDoesNotFlip() {
        VeSteadyAim steady = new VeSteadyAim();
        String first = null;
        int column = -1;
        for (int i = 0; i < 25 * 40; i++) {
            double t = i / 25.0;
            VeCellAim aim = steady.add(t, RPM, LOAD, 1000 + 125 * ((t * 2) % 1), 50);
            if (t < 5) {
                continue;
            }
            if (first == null) {
                first = aim.stateText();
                column = aim.column();
            }
            assertEquals("BETWEEN 1000 and 1125 rpm", aim.stateText(), "at " + t);
            assertEquals(column, aim.column(), "at " + t);
        }
        assertTrue(column == 2 || column == 3);
        // Both labels on that axis... the cell's own is not a label; the neighbour shown is marked.
        VeCellAim aim = sawtooth(1000, 1125, 50, 15);
        assertTrue(aim.reaches(aim.column() == 2 ? VeCellAim.Side.RIGHT : VeCellAim.Side.LEFT));
        // Two cells on both axes: the plain words of four.
        VeCellAim four = trace(t -> 1000 + 125 * ((t * 2) % 1), t -> 50 + 5 * ((t * 3) % 1), 15);
        assertEquals("BETWEEN CELLS", four.stateText());
    }

    @Test
    public void noPointOrAPauseStartsAfresh() {
        VeSteadyAim steady = new VeSteadyAim();
        for (int i = 0; i < 250; i++) {
            steady.add(i / 25.0, RPM, LOAD, 1000, 50);
        }
        assertTrue(steady.aim().hasPoint());
        assertSame(VeCellAim.NONE, steady.add(10, RPM, LOAD, Double.NaN, 50));
        assertSame(VeCellAim.NO_LOAD_READING, steady.add(10.04, RPM, LOAD, 1000, Double.NaN));
        // A point after a pause longer than the engine's frame gap shows where it is, not where it was.
        for (int i = 0; i < 250; i++) {
            steady.add(11 + i / 25.0, RPM, LOAD, 1000, 50);
        }
        VeCellAim after = steady.add(21 + VeAutotuneEngine.MAX_GAP + 0.01, RPM, LOAD, 1250, 55);
        assertEquals(4, after.column());
        assertEquals(5, after.row());
        assertEquals("ON CELL", after.stateText());
        // Other axes: no history either.
        VeCellAim.Axis other = VeCellAim.Axis.rpm(new Double[]{1000.0, 1500.0}, 2);
        assertEquals(1, steady.add(21.4, other, LOAD, 1500, 55).column());
        steady.clear();
        assertSame(VeCellAim.NONE, steady.aim());
        assertNull(steady.aim().wander);
    }
}
