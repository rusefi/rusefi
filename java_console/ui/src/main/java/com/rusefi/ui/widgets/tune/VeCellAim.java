package com.rusefi.ui.widgets.tune;

import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.Objects;

/**
 * Where the engine runs against the nearest VE cell: the cell, how far from its centre and how much of each sample
 * it gets. The ECU interpolates between the four cells around the operating point, and VE Autotune spreads each sample
 * over them with the same weights, so a cell learns fastest when the engine runs on its own RPM and load. Pure and
 * immutable; {@link VeCellTarget} paints it.
 * <p>
 * Offsets are in bins from the cell's centre in the direction of the values: plus is higher RPM or higher load, also
 * on an axis whose values run downwards. Positions come from {@link LiveOperatingPoint#axisPosition}, so a value
 * beyond the axis sits on the edge cell and is reported as outside the table.
 * <p>
 * An aim of the steadied point ({@link VeSteadyAim}) also carries the engine's recent {@link Wander}: how far it
 * reached over the cell, which neighbour it reaches into ("touching") and when it covers the cell and a neighbour
 * about equally ("BETWEEN 1000 and 1125 rpm"). A raw aim has none and reads as it always did.
 */
final class VeCellAim {
    enum State {
        /** No running point. */
        NONE,
        /** The nearest cell gets at least {@link #ON_CELL_SHARE} of every sample. */
        ON_CELL,
        /** It gets most of each sample, but a neighbour gets a fair part. */
        LEANING,
        /** The neighbours together get more of each sample than the nearest cell. */
        BETWEEN
    }

    /** Three quarters or more: the cell learns at most a third slower than at its centre and barely feeds a neighbour. */
    static final double ON_CELL_SHARE = 0.75;
    /** Half or more: the nearest cell still gets the larger part of each sample. */
    static final double LEANING_SHARE = 0.5;
    /** Share a state or the nearest cell keeps against the next one, so a point on a boundary does not flicker. */
    static final double HYSTERESIS = 0.03;
    /**
     * An offset on one axis counts as leaning toward that neighbour from here: with this offset on both axes the point
     * just leaves the on-cell zone along the diagonal.
     */
    static final double LEAN_OFFSET = 1 - Math.sqrt(ON_CELL_SHARE);

    /** Why there is no point: no RPM, no load reading, or a table axis that cannot be used. */
    static final String NO_POINT = "No engine speed yet";
    static final String NO_LOAD = "No load reading";
    static final String NO_AXIS = "Table axis unreadable";

    /** One table axis in display units, the bins the table uses only. */
    static final class Axis {
        private final double[] values;
        final String unit;
        /** The load's display ratio for its decimals; NaN for RPM, which shows whole numbers. */
        private final double ratio;

        private Axis(double[] values, String unit, double ratio) {
            this.values = values;
            this.unit = unit;
            this.ratio = ratio;
        }

        static Axis rpm(Double[] bins, int count) {
            return new Axis(copy(bins, count), "rpm", Double.NaN);
        }

        static Axis load(Double[] bins, int count, String unit, double ratio) {
            return new Axis(copy(bins, count), unit == null ? "" : unit, ratio);
        }

        /** The values as the table stores them, for {@link LiveOperatingPoint#axisPosition}. */
        private Double[] boxedValues;

        /** Where a value sits along the axis as a stored index with a fraction; null where the axis is unusable. */
        @Nullable
        Double position(double value) {
            return LiveOperatingPoint.axisPosition(boxed(), size(), value);
        }

        private static double[] copy(Double[] bins, int count) {
            if (bins == null) {
                return new double[0];
            }
            int size = Math.max(0, Math.min(bins.length, count));
            double[] values = new double[size];
            for (int i = 0; i < size; i++) {
                values[i] = bins[i] == null ? Double.NaN : bins[i];
            }
            return values;
        }

        int size() {
            return values.length;
        }

        double value(int index) {
            return values[index];
        }

        /** +1 when the values grow with the index (also when they are equal), else -1. */
        int direction() {
            return values.length < 2 || values[values.length - 1] >= values[0] ? 1 : -1;
        }

        double lowest() {
            double lowest = Double.POSITIVE_INFINITY;
            for (double v : values) {
                lowest = Math.min(lowest, v);
            }
            return lowest;
        }

        double highest() {
            double highest = Double.NEGATIVE_INFINITY;
            for (double v : values) {
                highest = Math.max(highest, v);
            }
            return highest;
        }

        /** "1500" or "40" or "1.25". */
        String number(double value) {
            return Double.isNaN(ratio) ? VeLimits.number(Math.rint(value)) : VeLimits.number(value, ratio);
        }

        /** "1500 rpm" or "40 kPa". */
        String withUnit(double value) {
            return number(value) + (unit.isEmpty() ? "" : " " + unit);
        }

        /**
         * The step the cell target box rounds its offsets line to ({@link VeCalmAim#rounded}): 10 rpm, 0.5 of a load
         * shown with one decimal (kPa), 0.05 of one shown with two.
         */
        double offsetStep() {
            if (Double.isNaN(ratio)) {
                return 10;
            }
            return Math.abs(ratio - 1) < 1e-9 ? 0.5 : 0.05;
        }

        /** "+60 rpm", "-2 kPa", "0 rpm". */
        String offset(double value) {
            String number = number(value);
            if (number.equals("-0")) {
                number = "0";
            }
            String signed = value > 0 && !number.equals("0") ? "+" + number : number;
            return signed + (unit.isEmpty() ? "" : " " + unit);
        }

        private Double[] boxed() {
            if (boxedValues == null) {
                Double[] boxed = new Double[values.length];
                for (int i = 0; i < values.length; i++) {
                    boxed[i] = values[i];
                }
                boxedValues = boxed;
            }
            return boxedValues;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Axis)) {
                return false;
            }
            Axis other = (Axis) o;
            return Arrays.equals(values, other.values) && unit.equals(other.unit)
                && Double.compare(ratio, other.ratio) == 0;
        }

        @Override
        public int hashCode() {
            return Objects.hash(Arrays.hashCode(values), unit, ratio);
        }
    }

    /** Where the point is along one axis. */
    static final class Along {
        /** The nearest cell's index on this axis, as stored. */
        final int index;
        /** Bins from the cell's centre, plus toward higher values; about -0.5..0.5. */
        final double offset;
        /** -1 below the axis' lowest value, +1 above its highest, 0 inside. */
        final int outside;
        /** The running value in display units. */
        final double value;
        /** -1 toward the lower neighbour, +1 toward the higher one, 0 for neither. */
        final int lean;

        Along(int index, double offset, int outside, double value, int lean) {
            this.index = index;
            this.offset = offset;
            this.outside = outside;
            this.value = value;
            this.lean = lean;
        }

        Along withLean(int lean) {
            return new Along(index, offset, outside, value, lean);
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Along)) {
                return false;
            }
            Along other = (Along) o;
            return index == other.index && Double.compare(offset, other.offset) == 0 && outside == other.outside
                && Double.compare(value, other.value) == 0 && lean == other.lean;
        }

        @Override
        public int hashCode() {
            return Objects.hash(index, offset, outside, value, lean);
        }
    }

    /**
     * Where the engine went over the last seconds against the aim's cell, per axis in bins from the cell's centre
     * toward higher values: the middle {@link VeSteadyAim#WANDER_LOW} to {@link VeSteadyAim#WANDER_HIGH} of its
     * points. Immutable.
     */
    static final class Wander {
        final double xLow;
        final double xHigh;
        final double yLow;
        final double yHigh;
        /**
         * The neighbours the wander reaches into on each axis, each on its own: {@link #bit} of -1 for the lower one,
         * of +1 for the higher one, both or none (0).
         */
        final int touchX;
        final int touchY;
        /**
         * The neighbour the engine covers about as much as the cell itself on each axis: -1 the lower one, +1 the
         * higher one, 0 none.
         */
        final int twoX;
        final int twoY;

        Wander(double xLow, double xHigh, double yLow, double yHigh, int touchX, int touchY, int twoX, int twoY) {
            this.xLow = xLow;
            this.xHigh = xHigh;
            this.yLow = yLow;
            this.yHigh = yHigh;
            this.touchX = touchX;
            this.touchY = touchY;
            this.twoX = twoX;
            this.twoY = twoY;
        }

        /** The bit of {@link #touchX} for the neighbour toward lower (-1) or higher (+1) values; 0 for none. */
        static int bit(int toward) {
            return toward < 0 ? 1 : toward > 0 ? 2 : 0;
        }

        /** The touch bits hold the neighbour toward lower (-1) or higher (+1) values. */
        static boolean has(int touch, int toward) {
            return toward != 0 && (touch & bit(toward)) != 0;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Wander)) {
                return false;
            }
            Wander other = (Wander) o;
            return Double.compare(xLow, other.xLow) == 0 && Double.compare(xHigh, other.xHigh) == 0
                && Double.compare(yLow, other.yLow) == 0 && Double.compare(yHigh, other.yHigh) == 0
                && touchX == other.touchX && touchY == other.touchY && twoX == other.twoX && twoY == other.twoY;
        }

        @Override
        public int hashCode() {
            return Objects.hash(xLow, xHigh, yLow, yHigh, touchX, touchY, twoX, twoY);
        }
    }

    /** No engine speed. */
    static final VeCellAim NONE = new VeCellAim(State.NONE, null, null, null, null, 0, NO_POINT);
    /** An engine speed, but no load reading. */
    static final VeCellAim NO_LOAD_READING = new VeCellAim(State.NONE, null, null, null, null, 0, NO_LOAD);
    /** A reading, but the table's RPM or load bins cannot be used. */
    static final VeCellAim BAD_AXIS = new VeCellAim(State.NONE, null, null, null, null, 0, NO_AXIS);
    /** [tag:ve_engine_stopped] The engine does not turn: no cell to aim at, whatever the load reads. */
    static final String ENGINE_STOPPED = "Engine stopped";
    static final VeCellAim STOPPED = new VeCellAim(State.NONE, null, null, null, null, 0, ENGINE_STOPPED);
    /**
     * [tag:ve_engine_stopped] The engine turns below the lowest RPM learned (cranking, or an idle that dips): no cell
     * to aim at, and the number is the tool's own limit (words-5).
     */
    static final String BELOW_MIN_RPM = "RPM below " + VeLimits.number(VeSampleGates.MIN_RPM);
    static final VeCellAim BELOW_RPM = new VeCellAim(State.NONE, null, null, null, null, 0, BELOW_MIN_RPM);

    /**
     * [tag:ve_engine_stopped] {@link #STOPPED} at RPM 0, {@link #BELOW_RPM} above 0 and below the lowest RPM learned,
     * else null; NaN (no RPM) is no claim.
     */
    @Nullable
    static VeCellAim notRunning(double rpm) {
        if (!(rpm < VeSampleGates.MIN_RPM)) {
            return null;
        }
        return rpm > 0 ? BELOW_RPM : STOPPED;
    }

    final State state;
    /** The RPM axis (columns) and the load axis (stored rows); null for {@link State#NONE}. */
    @Nullable
    final Axis xAxis;
    @Nullable
    final Axis yAxis;
    @Nullable
    final Along x;
    @Nullable
    final Along y;
    /** The nearest cell's interpolation weight {@code (1-|dx|)(1-|dy|)}; 0 without a point. */
    final double share;
    /** What {@link #stateText()} says without a point; empty with one. */
    private final String noPoint;
    /** The steadied point's recent wander; null for a raw point. */
    @Nullable
    final Wander wander;

    private VeCellAim(State state, @Nullable Axis xAxis, @Nullable Axis yAxis, @Nullable Along x, @Nullable Along y,
                      double share) {
        this(state, xAxis, yAxis, x, y, share, "");
    }

    private VeCellAim(State state, @Nullable Axis xAxis, @Nullable Axis yAxis, @Nullable Along x, @Nullable Along y,
                      double share, String noPoint) {
        this(state, xAxis, yAxis, x, y, share, noPoint, null);
    }

    private VeCellAim(State state, @Nullable Axis xAxis, @Nullable Axis yAxis, @Nullable Along x, @Nullable Along y,
                      double share, String noPoint, @Nullable Wander wander) {
        this.noPoint = noPoint;
        this.wander = wander;
        this.state = state;
        this.xAxis = xAxis;
        this.yAxis = yAxis;
        this.x = x;
        this.y = y;
        this.share = share;
    }

    /** The aim without a previous one, so without hysteresis. */
    static VeCellAim of(Axis rpmAxis, Axis loadAxis, double rpm, double load) {
        return next(null, rpmAxis, loadAxis, rpm, load);
    }

    /**
     * The aim for a new point. Against the previous aim on the same axes the nearest cell and the state change only
     * when the new one is better by {@link #HYSTERESIS} of share.
     */
    static VeCellAim next(@Nullable VeCellAim previous, Axis rpmAxis, Axis loadAxis, double rpm, double load) {
        return next(previous, rpmAxis, loadAxis, rpm, load, HYSTERESIS, 0);
    }

    /** The widest share band of {@link #next(VeCellAim, Axis, Axis, double, double, double, double)}. */
    static final double MAX_HYSTERESIS = 0.22;
    /** The widest neighbour band of the same: a neighbour stays named down to a quarter of {@link #LEAN_OFFSET}. */
    static final double MAX_LEAN_HYSTERESIS = 0.12;

    /**
     * {@link #next} with wider bands, for the steadied point ({@link VeSteadyAim}).
     * @param hysteresis share the nearest cell and the state keep against the next one; {@link #HYSTERESIS} for a
     *                   raw point
     * @param leanHysteresis bins past {@link #LEAN_OFFSET} at which a neighbour is named, and below it at which one
     *                       named before stays named; 0 for a raw point
     * Both bands are capped ({@link #MAX_HYSTERESIS}, {@link #MAX_LEAN_HYSTERESIS}), so that however far the point
     * wanders, a point back at the centre of its cell always reads ON CELL with no neighbour named.
     */
    static VeCellAim next(@Nullable VeCellAim previous, Axis rpmAxis, Axis loadAxis, double rpm, double load,
                          double hysteresis, double leanHysteresis) {
        hysteresis = Math.min(hysteresis, MAX_HYSTERESIS);
        leanHysteresis = Math.min(leanHysteresis, MAX_LEAN_HYSTERESIS);
        Double px = LiveOperatingPoint.axisPosition(rpmAxis.boxed(), rpmAxis.size(), rpm);
        Double py = LiveOperatingPoint.axisPosition(loadAxis.boxed(), loadAxis.size(), load);
        if (px == null || py == null) {
            return noPoint(rpm, load, px);
        }
        int column = nearest(px, rpmAxis.size());
        int row = nearest(py, loadAxis.size());
        boolean same = previous != null && previous.state != State.NONE && rpmAxis.equals(previous.xAxis)
            && loadAxis.equals(previous.yAxis);
        if (same && (previous.x.index != column || previous.y.index != row)) {
            double fromX = Math.abs(px - previous.x.index);
            double fromY = Math.abs(py - previous.y.index);
            if (fromX < 1 && fromY < 1) {
                double kept = (1 - fromX) * (1 - fromY);
                double best = (1 - Math.abs(px - column)) * (1 - Math.abs(py - row));
                if (kept >= best - hysteresis) {
                    column = previous.x.index;
                    row = previous.y.index;
                }
            }
        }
        Along alongX = along(rpmAxis, px, column, rpm);
        Along alongY = along(loadAxis, py, row, load);
        double share = (1 - Math.abs(alongX.offset)) * (1 - Math.abs(alongY.offset));
        State state = stateOf(share);
        if (same && previous.x.index == column && previous.y.index == row && previous.state != state
                && share >= lower(previous.state) - hysteresis && share < upper(previous.state) + hysteresis) {
            state = previous.state;
        }
        if (state != State.ON_CELL) {
            boolean kept = same && previous.x.index == column && previous.y.index == row;
            int leanX = leans(alongX.offset, kept ? previous.x.lean : 0, leanHysteresis);
            int leanY = leans(alongY.offset, kept ? previous.y.lean : 0, leanHysteresis);
            if (leanX == 0 && leanY == 0) {
                if (Math.abs(alongX.offset) >= Math.abs(alongY.offset)) {
                    leanX = sign(alongX.offset);
                } else {
                    leanY = sign(alongY.offset);
                }
            }
            alongX = alongX.withLean(neighbour(rpmAxis, alongX.index, leanX) < 0 ? 0 : leanX);
            alongY = alongY.withLean(neighbour(loadAxis, alongY.index, leanY) < 0 ? 0 : leanY);
        }
        return new VeCellAim(state, rpmAxis, loadAxis, alongX, alongY, share);
    }

    /** Toward which neighbour an offset leans: past {@link #LEAN_OFFSET} by the band, less for one named before. */
    private static int leans(double offset, int before, double hysteresis) {
        double need = before != 0 && before == sign(offset) ? LEAN_OFFSET - hysteresis : LEAN_OFFSET + hysteresis;
        return Math.abs(offset) >= need ? sign(offset) : 0;
    }

    /** This aim with the steadied point's wander; an aim without a point stays as it is. */
    VeCellAim withWander(@Nullable Wander wander) {
        return x == null ? this : new VeCellAim(state, xAxis, yAxis, x, y, share, noPoint, wander);
    }

    /** The aim without a point, saying which input is missing: engine speed first, then load, then the axes. */
    private static VeCellAim noPoint(double rpm, double load, @Nullable Double px) {
        if (!Double.isFinite(rpm)) {
            return NONE;
        }
        if (px == null) {
            return BAD_AXIS;
        }
        return Double.isFinite(load) ? BAD_AXIS : NO_LOAD_READING;
    }

    private static int nearest(double position, int size) {
        return (int) Math.max(0, Math.min(size - 1, Math.round(position)));
    }

    private static Along along(Axis axis, double position, int index, double value) {
        double offset = (position - index) * axis.direction();
        int outside = value < axis.lowest() ? -1 : value > axis.highest() ? 1 : 0;
        return new Along(index, offset == 0 ? 0 : offset, outside, value, 0);
    }

    private static int sign(double value) {
        return value > 0 ? 1 : value < 0 ? -1 : 0;
    }

    static State stateOf(double share) {
        if (share >= ON_CELL_SHARE) {
            return State.ON_CELL;
        }
        return share >= LEANING_SHARE ? State.LEANING : State.BETWEEN;
    }

    private static double lower(State state) {
        switch (state) {
            case ON_CELL:
                return ON_CELL_SHARE;
            case LEANING:
                return LEANING_SHARE;
            default:
                return Double.NEGATIVE_INFINITY;
        }
    }

    private static double upper(State state) {
        switch (state) {
            case LEANING:
                return ON_CELL_SHARE;
            case BETWEEN:
                return LEANING_SHARE;
            default:
                return Double.POSITIVE_INFINITY;
        }
    }

    /** The stored index of the neighbour toward higher (+1) or lower (-1) values, or -1 where the table ends. */
    private static int neighbour(Axis axis, int index, int toward) {
        if (toward == 0) {
            return -1;
        }
        int next = index + toward * axis.direction();
        return next >= 0 && next < axis.size() ? next : -1;
    }

    boolean hasPoint() {
        return state != State.NONE;
    }

    /** The nearest cell's stored row (load) and column (RPM); -1 without a point. */
    int row() {
        return y == null ? -1 : y.index;
    }

    int column() {
        return x == null ? -1 : x.index;
    }

    /** Bins from the cell's centre toward higher RPM; 0 without a point. */
    double dx() {
        return x == null ? 0 : x.offset;
    }

    /** Bins from the cell's centre toward higher load; 0 without a point. */
    double dy() {
        return y == null ? 0 : y.offset;
    }

    boolean outside() {
        return x != null && (x.outside != 0 || y.outside != 0);
    }

    /** The running RPM and load less the cell's own, in display units; NaN without a point. */
    double rpmOffset() {
        return x == null ? Double.NaN : x.value - xAxis.value(x.index);
    }

    double loadOffset() {
        return y == null ? Double.NaN : y.value - yAxis.value(y.index);
    }

    enum Side {
        /** Lower RPM. */
        LEFT,
        /** Higher RPM. */
        RIGHT,
        /** Higher load. */
        TOP,
        /** Lower load. */
        BOTTOM
    }

    /** The neighbour's axis value on that side, as the table shows it, or null where the table ends. */
    @Nullable
    String neighbourText(Side side) {
        if (x == null) {
            return null;
        }
        boolean rpm = side == Side.LEFT || side == Side.RIGHT;
        Axis axis = rpm ? xAxis : yAxis;
        int index = rpm ? x.index : y.index;
        int next = neighbour(axis, index, side == Side.RIGHT || side == Side.TOP ? 1 : -1);
        return next < 0 ? null : axis.number(axis.value(next));
    }

    /** "1500 rpm - 40 kPa"; empty without a point. */
    String caption() {
        if (x == null) {
            return "";
        }
        return xAxis.withUnit(xAxis.value(x.index)) + " - " + yAxis.withUnit(yAxis.value(y.index));
    }

    /**
     * "ON CELL", "TOWARD 1750 rpm", "BETWEEN CELLS", "Below the table: under 800 rpm"... Not "leaning": in a fuel tool
     * that reads as a lean mixture. With a {@link Wander}: "ON CELL - touching 1125 rpm" when the engine's wander
     * reaches into a neighbour, "BETWEEN 1000 and 1125 rpm" when it covers the cell and that neighbour about equally.
     */
    String stateText() {
        if (x == null) {
            return noPoint;
        }
        if (outside()) {
            return outsideText();
        }
        if (wander != null && (wander.twoX != 0 || wander.twoY != 0)) {
            if (wander.twoX != 0 && wander.twoY != 0) {
                return "BETWEEN CELLS";
            }
            return wander.twoX != 0 ? "BETWEEN " + pair(xAxis, x.index, wander.twoX)
                : "BETWEEN " + pair(yAxis, y.index, wander.twoY);
        }
        switch (state) {
            case ON_CELL:
                return "ON CELL" + touching(0, 0);
            case LEANING:
                return "TOWARD " + leanText() + touching(x.lean, y.lean);
            default:
                return "BETWEEN CELLS";
        }
    }

    /** "1000 and 1125 rpm": the cell's and its neighbour's values, lower first. */
    private static String pair(Axis axis, int index, int toward) {
        double own = axis.value(index);
        double other = axis.value(neighbour(axis, index, toward));
        return axis.number(Math.min(own, other)) + " and " + axis.withUnit(Math.max(own, other));
    }

    /**
     * " - touching 1125 rpm" (or "1000 and 1250 rpm" where the wander reaches both sides) for the neighbours the wander
     * reaches into, on the axes the words do not name a neighbour of yet; else empty. On an axis that TOWARD names,
     * a touch of the other side is left out: the words never send the tuner two ways at once.
     */
    private String touching(int namedX, int namedY) {
        if (wander == null) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        if (namedX == 0) {
            text.append(touched(xAxis, x.index, wander.touchX));
        }
        if (namedY == 0) {
            String load = touched(yAxis, y.index, wander.touchY);
            if (text.length() > 0 && !load.isEmpty()) {
                text.append(", ");
            }
            text.append(load);
        }
        return text.length() == 0 ? "" : " - touching " + text;
    }

    /** "1125 rpm", "1000 and 1250 rpm" for the touched neighbours of one axis that exist; else empty. */
    private static String touched(Axis axis, int index, int touch) {
        int lower = Wander.has(touch, -1) ? neighbour(axis, index, -1) : -1;
        int higher = Wander.has(touch, 1) ? neighbour(axis, index, 1) : -1;
        if (lower >= 0 && higher >= 0) {
            return axis.number(axis.value(lower)) + " and " + axis.withUnit(axis.value(higher));
        }
        int one = Math.max(lower, higher);
        return one < 0 ? "" : axis.withUnit(axis.value(one));
    }

    /**
     * {@link #stateText()} without what the wander adds to it: "ON CELL" for "ON CELL - touching 1125 rpm", "TOWARD
     * 1250 rpm" for "TOWARD 1250 rpm - touching 55 kPa" and "BETWEEN CELLS" for "BETWEEN 1000 and 1125 rpm", for where
     * the whole words do not fit beside the cell's own RPM and load.
     */
    String shortStateText() {
        String text = stateText();
        if (x == null || wander == null || outside()) {
            return text;
        }
        if (wander.twoX != 0 || wander.twoY != 0) {
            return "BETWEEN CELLS";
        }
        int tail = text.indexOf(" - touching ");
        return tail < 0 ? text : text.substring(0, tail);
    }

    /** The words say the engine is about as much in a neighbour as in the cell (a "BETWEEN" of the wander). */
    boolean coversTwo() {
        return x != null && !outside() && wander != null && (wander.twoX != 0 || wander.twoY != 0);
    }

    /** The wander reaches into the neighbour on that side, or covers it about as much as the cell. */
    boolean reaches(Side side) {
        if (wander == null || x == null) {
            return false;
        }
        boolean rpm = side == Side.LEFT || side == Side.RIGHT;
        int toward = side == Side.RIGHT || side == Side.TOP ? 1 : -1;
        int touch = rpm ? wander.touchX : wander.touchY;
        int two = rpm ? wander.twoX : wander.twoY;
        return (Wander.has(touch, toward) || two == toward) && neighbourText(side) != null;
    }

    /** The neighbours it leans to: "1750 rpm", "45 kPa" or "1750 rpm, 45 kPa"; empty for none. */
    String leanText() {
        if (x == null) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        if (x.lean != 0) {
            text.append(xAxis.withUnit(xAxis.value(neighbour(xAxis, x.index, x.lean))));
        }
        if (y.lean != 0) {
            if (text.length() > 0) {
                text.append(", ");
            }
            text.append(yAxis.withUnit(yAxis.value(neighbour(yAxis, y.index, y.lean))));
        }
        return text.toString();
    }

    private String outsideText() {
        String rpm = x.outside < 0 ? "under " + xAxis.withUnit(xAxis.lowest())
            : x.outside > 0 ? "over " + xAxis.withUnit(xAxis.highest()) : "";
        String load = y.outside < 0 ? "under " + yAxis.withUnit(yAxis.lowest())
            : y.outside > 0 ? "over " + yAxis.withUnit(yAxis.highest()) : "";
        if (!rpm.isEmpty() && !load.isEmpty()) {
            return "Outside the table: " + rpm + ", " + load;
        }
        int side = rpm.isEmpty() ? y.outside : x.outside;
        return (side < 0 ? "Below" : "Above") + " the table: " + (rpm.isEmpty() ? load : rpm);
    }

    /** "+60 rpm, -2 kPa": the running point against the cell's own values; empty without a point. */
    String offsetsText() {
        if (x == null) {
            return "";
        }
        return xAxis.offset(rpmOffset()) + ", " + yAxis.offset(loadOffset());
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof VeCellAim)) {
            return false;
        }
        VeCellAim other = (VeCellAim) o;
        return state == other.state && noPoint.equals(other.noPoint) && Double.compare(share, other.share) == 0
            && Objects.equals(x, other.x) && Objects.equals(wander, other.wander)
            && Objects.equals(y, other.y) && Objects.equals(xAxis, other.xAxis) && Objects.equals(yAxis, other.yAxis);
    }

    @Override
    public int hashCode() {
        return Objects.hash(state, share, x, y);
    }

    @Override
    public String toString() {
        return state + (x == null ? " " + noPoint : " " + caption() + " " + offsetsText());
    }
}
