package com.rusefi.ui.widgets.tune;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Objects;

/**
 * The steadied operating point the cell target box shows ({@link VeCellTarget}): its cell, its words and the engine's
 * recent wander around it, and the point its crosshair is drawn at ({@link Drawn}). Display only: nothing that decides
 * a write reads it; the table's own tracer and dashed outline follow the raw point ({@link VeCellGrid#aim}).
 * <p>
 * At a real idle the point jumps a quarter of an RPM bin from one frame to the next and wanders a whole bin over a
 * minute, so the raw aim changed its words and its cell several times a second. Here, per frame on the frames' own
 * clock:
 * <ul>
 * <li>an exponential average of the point with {@link #DISPLAY_SECONDS}, restarted after a pause longer than
 * {@link VeAutotuneEngine#MAX_GAP} or a frame whose time goes back. It is the box's own: the averaged point that tells
 * a held idle ({@link VeAutotune#AVERAGE_SECONDS}, [tag:ve_hold_average]) decides writes and is never read here, so
 * nothing on the screen can change a write;</li>
 * <li>the points since the engine settled, at most {@link #REGION_SECONDS}: a move of the average away from their
 * median by more than {@link #MOVE_WANDER} times their wander (at least {@link #MOVE_MIN}, at most {@link #MOVE_MAX}
 * of a bin) starts them afresh from the last {@link #MOVE_KEEP_SECONDS};</li>
 * <li>for {@link VeAutotune#HOLD_SECONDS} after a move the box follows the average, with bands widened by half the
 * wander before the move, so a deliberate move of one cell shows within about half a second, also from a wandering
 * idle; otherwise (and from the first point on) it shows the points' median, and the cell, the state and the named
 * neighbours keep their place against bands widened by the whole wander
 * ({@link VeCellAim#next(VeCellAim, VeCellAim.Axis, VeCellAim.Axis, double, double, double, double)}); when most of
 * the points are in a neighbour that is the cell, whatever the bands kept;</li>
 * <li>the middle {@link #WANDER_LOW}-{@link #WANDER_HIGH} of the points per axis is the {@link VeCellAim.Wander}: the
 * ellipse in the box, "touching" each neighbour that holds at least {@link #TOUCH_SHARE} of the points (both of an
 * axis where the wander reaches both), and "BETWEEN 1000 and 1125 rpm" when one holds at least {@link #TWO_SHARE}.</li>
 * </ul>
 * A point that does not move reads exactly as the raw aim. Every number is in seconds or bins, none in frames. A pause
 * in the frames, no point, other axes or {@link #clear} start it all afresh, so a lost link or a restart cannot leave
 * it showing an old place.
 */
final class VeSteadyAim {
    /** Longest stretch of settled points the median, the wander and the words come from. */
    static final double REGION_SECONDS = 10;
    /** The share of the settled points below the wander's low and high edge: its middle 80 %. */
    static final double WANDER_LOW = 0.1;
    static final double WANDER_HIGH = 0.9;
    /** The average left the settled points' median by this many times their wander: the engine moved on. */
    static final double MOVE_WANDER = 4;
    /** Bins the average must move at least (a steady point) and at most (a wide wander) for that. */
    static final double MOVE_MIN = 0.1;
    static final double MOVE_MAX = 0.55;
    /**
     * Time constant of the box's own average of the point, display only. Shorter than the averaged point that tells a
     * held idle ({@link VeAutotune#AVERAGE_SECONDS}, [tag:ve_hold_average]): the box must show a deliberate move of one
     * cell within about half a second even from a wandering idle, and its median and bands keep it steady at the idle.
     */
    static final double DISPLAY_SECONDS = 0.3;
    /** At a move the settled points start afresh from the points of this last stretch. */
    static final double MOVE_KEEP_SECONDS = 0.5;
    /** Share of the settled points in a neighbour from which the wander touches it, and below which it lets go. */
    static final double TOUCH_SHARE = 0.1;
    static final double TOUCH_KEEP = 0.05;
    /** Share of the settled points in a neighbour from which the engine covers both cells about equally. */
    static final double TWO_SHARE = 0.4;
    static final double TWO_KEEP = 0.25;
    /** Most points kept, whatever the frame rate: 10 s at 100 frames a second. */
    static final int MAX_POINTS = 1000;
    /**
     * Time constant of the point the box draws its crosshair at ({@link Drawn}), in seconds whatever the frame rate.
     * Display only, as everything here: the cell, the words and the wander above do not read it.
     */
    static final double CROSSHAIR_SECONDS = 0.5;

    @Nullable
    private VeCellAim.Axis rpmAxis;
    @Nullable
    private VeCellAim.Axis loadAxis;
    /** {time, rpm, load, column position, row position} of each settled point, oldest first. */
    private final ArrayDeque<double[]> points = new ArrayDeque<>();
    private double averageRpm = Double.NaN;
    private double averageLoad = Double.NaN;
    private double lastTime = Double.NaN;
    /** When the settled points started: the first point, or the newest move. */
    private double settledAt = Double.NaN;
    /**
     * The wander before the newest move, in bins: half of it widens the bands of the first
     * {@link VeAutotune#HOLD_SECONDS} after the move, so that the engine's own jitter does not flip the box while the
     * new place settles; 0 at a start.
     */
    private double settledWander;
    /** A move started the settled points (not the first point): the box follows the average for a while. */
    private boolean afterMove;
    private VeCellAim aim = VeCellAim.NONE;
    /** Moves counted since the start, for tests. */
    private int moves;
    /** The crosshair's own average ({@link #CROSSHAIR_SECONDS}) and the newest reading it moves toward. */
    private double drawnRpm = Double.NaN;
    private double drawnLoad = Double.NaN;
    private double heldRpm = Double.NaN;
    private double heldLoad = Double.NaN;
    /** Counts the fresh starts, so that the box snaps instead of gliding from a place before a pause. */
    private int run;

    /** The newest steadied aim; {@link VeCellAim#NONE} before any point. */
    VeCellAim aim() {
        return aim;
    }

    int movesForUnitTest() {
        return moves;
    }

    /** Where the box draws its crosshair from: null before any point, or without one. */
    @Nullable
    Drawn drawn() {
        if (Double.isNaN(drawnRpm) || rpmAxis == null || loadAxis == null || !aim.hasPoint()) {
            return null;
        }
        return new Drawn(run, lastTime, rpmAxis, loadAxis, drawnRpm, drawnLoad, heldRpm, heldLoad);
    }

    /** No live data: the next point starts afresh. */
    void clear() {
        points.clear();
        averageRpm = Double.NaN;
        averageLoad = Double.NaN;
        lastTime = Double.NaN;
        settledAt = Double.NaN;
        settledWander = 0;
        afterMove = false;
        aim = VeCellAim.NONE;
        drawnRpm = Double.NaN;
        drawnLoad = Double.NaN;
        heldRpm = Double.NaN;
        heldLoad = Double.NaN;
        run++;
    }

    /**
     * One frame.
     * @param time the frame's time in seconds, on the frames' clock
     * @return the steadied aim
     */
    VeCellAim add(double time, VeCellAim.Axis rpmAxis, VeCellAim.Axis loadAxis, double rpm, double load) {
        Double px = Double.isFinite(rpm) ? rpmAxis.position(rpm) : null;
        Double py = Double.isFinite(load) ? loadAxis.position(load) : null;
        if (px == null || py == null || !Double.isFinite(time)) {
            clear();
            aim = VeCellAim.of(rpmAxis, loadAxis, rpm, load);
            return aim;
        }
        double since = time - lastTime;
        if (!(since >= 0 && since <= VeAutotuneEngine.MAX_GAP) || !rpmAxis.equals(this.rpmAxis)
                || !loadAxis.equals(this.loadAxis)) {
            clear();
            this.rpmAxis = rpmAxis;
            this.loadAxis = loadAxis;
            averageRpm = rpm;
            averageLoad = load;
            settledAt = time;
            drawnRpm = rpm;
            drawnLoad = load;
        } else {
            double share = 1 - Math.exp(-since / DISPLAY_SECONDS);
            averageRpm += share * (rpm - averageRpm);
            averageLoad += share * (load - averageLoad);
            // The crosshair's average holds the previous reading until this one, as Drawn#at carries it, so the
            // drawn point goes on without a step when a frame comes.
            double drawnShare = 1 - Math.exp(-since / CROSSHAIR_SECONDS);
            drawnRpm += drawnShare * (heldRpm - drawnRpm);
            drawnLoad += drawnShare * (heldLoad - drawnLoad);
        }
        heldRpm = rpm;
        heldLoad = load;
        lastTime = time;
        points.addLast(new double[]{time, rpm, load, px, py});
        drop(time - REGION_SECONDS);
        while (points.size() > MAX_POINTS) {
            points.removeFirst();
        }

        Region region = new Region(points);
        Double ax = rpmAxis.position(averageRpm);
        Double ay = loadAxis.position(averageLoad);
        if (ax != null && ay != null && (Math.abs(ax - region.median(3)) > moveLimit(region.wander(3))
                || Math.abs(ay - region.median(4)) > moveLimit(region.wander(4)))) {
            moves++;
            if (time - settledAt >= VeAutotune.HOLD_SECONDS) {
                settledWander = Math.max(region.wander(3), region.wander(4));
            }
            settledAt = time;
            afterMove = true;
            drop(time - MOVE_KEEP_SECONDS);
            region = new Region(points);
        }

        // After a start there is no old place to leave: the points' median from the first frame on, with the plain
        // bands for the first second.
        boolean young = afterMove && time - settledAt < VeAutotune.HOLD_SECONDS;
        // The first second after a start has too few points for their wander to widen the bands: the plain ones.
        double wander = !afterMove && time - settledAt < VeAutotune.HOLD_SECONDS ? 0
            : Math.max(region.wander(3), region.wander(4));
        VeCellAim previous = aim.hasPoint() ? aim : null;
        VeCellAim base = young
            ? VeCellAim.next(previous, rpmAxis, loadAxis, averageRpm, averageLoad,
                VeCellAim.HYSTERESIS + settledWander / 2, settledWander / 2)
            : VeCellAim.next(previous, rpmAxis, loadAxis, region.median(1), region.median(2),
                VeCellAim.HYSTERESIS + wander, wander);
        if (!base.hasPoint()) {
            aim = base;
            return aim;
        }
        if (!young && (inNeighbour(region, 3, base.column()) > 1 - TWO_SHARE
                || inNeighbour(region, 4, base.row()) > 1 - TWO_SHARE)) {
            // Most of the points are in the neighbour: that is the cell now, whatever the band kept.
            base = VeCellAim.next(null, rpmAxis, loadAxis, region.median(1), region.median(2));
        }
        boolean sameCell = previous != null && previous.wander != null && previous.row() == base.row()
            && previous.column() == base.column();
        int[] x = cover(region, 3, base.column(), rpmAxis.direction(), sameCell ? previous.wander.touchX : 0,
            sameCell ? previous.wander.twoX : 0);
        int[] y = cover(region, 4, base.row(), loadAxis.direction(), sameCell ? previous.wander.touchY : 0,
            sameCell ? previous.wander.twoY : 0);
        double[] xs = edges(region, 3, base.column(), rpmAxis.direction());
        double[] ys = edges(region, 4, base.row(), loadAxis.direction());
        aim = base.withWander(new VeCellAim.Wander(xs[0], xs[1], ys[0], ys[1], x[0], y[0], x[1], y[1]));
        return aim;
    }

    private static double moveLimit(double wander) {
        return Math.max(MOVE_MIN, Math.min(MOVE_MAX, MOVE_WANDER * wander));
    }

    private void drop(double before) {
        while (points.size() > 1 && points.peekFirst()[0] < before) {
            points.removeFirst();
        }
    }

    /** The share of the points in the cell's neighbour that has more of them. */
    private static double inNeighbour(Region region, int field, int index) {
        int above = 0;
        int below = 0;
        for (double[] point : region.points) {
            if (point[field] > index + 0.5) {
                above++;
            } else if (point[field] < index - 0.5) {
                below++;
            }
        }
        return Math.max(above, below) / (double) Math.max(1, region.points.length);
    }

    /**
     * {touch, two}: the neighbours (in the direction of the values, as {@link VeCellAim.Wander#touchX}) the points
     * reach into, each on its own, and the one they cover about as much as the cell, with the bands to let go of one
     * named before.
     */
    private static int[] cover(Region region, int field, int index, int direction, int touchBefore, int twoBefore) {
        int above = 0;
        int below = 0;
        for (double[] point : region.points) {
            if (point[field] > index + 0.5) {
                above++;
            } else if (point[field] < index - 0.5) {
                below++;
            }
        }
        double total = Math.max(1, region.points.length);
        int touch = 0;
        // In stored order; +1 is toward the higher values only on an axis whose values grow.
        for (int stored = -1; stored <= 1; stored += 2) {
            double share = (stored > 0 ? above : below) / total;
            int side = stored * direction;
            if (share > 0 && share >= (VeCellAim.Wander.has(touchBefore, side) ? TOUCH_KEEP : TOUCH_SHARE)) {
                touch |= VeCellAim.Wander.bit(side);
            }
        }
        int stored = above >= below ? 1 : -1;
        double share = Math.max(above, below) / total;
        int side = stored * direction;
        int two = share >= (twoBefore == side ? TWO_KEEP : TWO_SHARE) && share > 0 ? side : 0;
        return new int[]{touch, two};
    }

    /** The wander's low and high edge in bins from the cell's centre, toward higher values. */
    private static double[] edges(Region region, int field, int index, int direction) {
        double low = (region.quantile(field, WANDER_LOW) - index) * direction;
        double high = (region.quantile(field, WANDER_HIGH) - index) * direction;
        return new double[]{Math.min(low, high) == 0 ? 0 : Math.min(low, high), Math.max(low, high)};
    }

    /**
     * The point the box draws its crosshair at: an exponential average of the readings with
     * {@link #CROSSHAIR_SECONDS}, each reading held until the next, carried to any later time. One point, never the
     * median: the crosshair does not swap between two places when the engine moves. Immutable.
     */
    static final class Drawn {
        /** Bins from the newest reading at which the drawn point counts as there: nothing moves any more. */
        static final double SETTLED_BINS = 0.003;
        /** Counts the fresh starts of the aim: another run is no place to glide from. */
        final int run;
        /** The newest frame's time, on the frames' clock. */
        final double time;
        final VeCellAim.Axis rpmAxis;
        final VeCellAim.Axis loadAxis;
        private final double rpm;
        private final double load;
        private final double heldRpm;
        private final double heldLoad;

        Drawn(int run, double time, VeCellAim.Axis rpmAxis, VeCellAim.Axis loadAxis, double rpm, double load,
              double heldRpm, double heldLoad) {
            this.run = run;
            this.time = time;
            this.rpmAxis = rpmAxis;
            this.loadAxis = loadAxis;
            this.rpm = rpm;
            this.load = load;
            this.heldRpm = heldRpm;
            this.heldLoad = heldLoad;
        }

        /** {RPM, load} of the drawn point at this time on the frames' clock; at the newest frame before it. */
        double[] valuesAt(double at) {
            double share = 1 - Math.exp(-Math.max(0, at - time) / CROSSHAIR_SECONDS);
            return new double[]{rpm + share * (heldRpm - rpm), load + share * (heldLoad - load)};
        }

        /** {column, row} as stored positions with a fraction at this time; null where an axis cannot place it. */
        @Nullable
        double[] at(double at) {
            double[] values = valuesAt(at);
            Double x = rpmAxis.position(values[0]);
            Double y = loadAxis.position(values[1]);
            return x == null || y == null ? null : new double[]{x, y};
        }

        /** The drawn point has reached the newest reading by this time. */
        boolean settled(double at) {
            double[] now = at(at);
            Double x = rpmAxis.position(heldRpm);
            Double y = loadAxis.position(heldLoad);
            return now == null || x == null || y == null
                || Math.abs(now[0] - x) < SETTLED_BINS && Math.abs(now[1] - y) < SETTLED_BINS;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Drawn)) {
                return false;
            }
            Drawn other = (Drawn) o;
            return run == other.run && Double.compare(time, other.time) == 0 && Double.compare(rpm, other.rpm) == 0
                && Double.compare(load, other.load) == 0 && Double.compare(heldRpm, other.heldRpm) == 0
                && Double.compare(heldLoad, other.heldLoad) == 0 && rpmAxis.equals(other.rpmAxis)
                && loadAxis.equals(other.loadAxis);
        }

        @Override
        public int hashCode() {
            return Objects.hash(run, time, rpm, load, heldRpm, heldLoad);
        }
    }

    /** The settled points' order statistics. */
    private static final class Region {
        final double[][] points;
        private final double[][] sorted = new double[5][];

        Region(ArrayDeque<double[]> source) {
            points = new double[source.size()][];
            Iterator<double[]> it = source.iterator();
            for (int i = 0; it.hasNext(); i++) {
                points[i] = it.next();
            }
        }

        private double[] sorted(int field) {
            if (sorted[field] == null) {
                double[] values = new double[points.length];
                for (int i = 0; i < points.length; i++) {
                    values[i] = points[i][field];
                }
                Arrays.sort(values);
                sorted[field] = values;
            }
            return sorted[field];
        }

        /** Linear between the ranks. */
        double quantile(int field, double q) {
            double[] values = sorted(field);
            double rank = q * (values.length - 1);
            int low = (int) Math.floor(rank);
            int high = Math.min(values.length - 1, low + 1);
            return values[low] + (values[high] - values[low]) * (rank - low);
        }

        double median(int field) {
            return quantile(field, 0.5);
        }

        /** Half the middle 80 % in bins. */
        double wander(int field) {
            return (quantile(field, WANDER_HIGH) - quantile(field, WANDER_LOW)) / 2;
        }
    }
}
