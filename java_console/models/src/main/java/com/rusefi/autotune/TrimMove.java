package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;

/**
 * [tag:ve_trim_move] The one decision of moving the ECU's learned trims into the VE: from facts read fresh on the present
 * connection, what to do next. Pure and total: the executor reads the facts, asks, acts, and
 * asks again, until DONE or a STOP.
 * <p>
 * Per cell: old VE o, target VE n (with the trims in), in-between VE b = max(o, n); t the trims the plan moved. The ECU
 * fuels every point with VE x (1 + trim), both interpolated with the same non-negative weights. The order is in-between,
 * clear, target: the in-between VE with the trims gives at least o x (1 + t), the fuel before; without them at least n,
 * the target. So whenever the move stops and whenever the engine starts, no point gets less fuel than both the fuel
 * before and the target. Everything is done with the engine stopped: no fuel is burned and nothing is learned meanwhile.
 */
final class TrimMove {
    /** What the ECU's RAM holds, confirmed equal to the working tune. */
    enum Ve {
        OLD, BETWEEN, TARGET,
        /** Every cell holds its old, in-between or target value. */
        MIXED,
        /** Some cell holds none of them. */
        OTHER,
        /** The ECU's RAM does not hold the working tune's VE yet. */
        SENDING
    }

    /** The learned trims read now. */
    enum Trims {
        /** The trims the plan moved. */
        MOVED,
        /** Every trim within {@link #CLEARED_TRIM}. */
        CLEAR,
        OTHER,
        /** Unreadable, or not proven to be the ones the ECU keeps ([tag:ve_trim_load]). */
        UNKNOWN
    }

    enum Action {
        WRITE_BETWEEN, CLEAR_TRIMS, WRITE_TARGET, DONE,
        /** Wait until the ECU's RAM holds the working tune's VE, then ask again. */
        WAIT,
        /** The connection was lost or changed, or an answer did not come. */
        STOP_LINK,
        STOP_RUNNING,
        /** Tuning is in manual write mode. */
        STOP_MANUAL,
        /** Too many steps, or the move took too long. */
        STOP_TIME,
        STOP_UNKNOWN,
        /** The VE or the trims are neither of the plan: it does not fit any more. */
        STOP_UNFIT,
        /** The read right after this move's clear still shows the moved trims: the reset does not work. */
        STOP_NOT_CLEARED;

        boolean stops() {
            return ordinal() >= STOP_LINK.ordinal();
        }
    }

    /** Writes and the clear of one move: in-between, clear, target, and room for lost writes. */
    static final int MAX_STEPS = 6;
    /** One deadline for the whole move. */
    static final double SECONDS = 20;
    /** A trim within this counts as cleared. */
    static final double CLEARED_TRIM = 0.01;
    /** Trims within this of the moved ones are the moved ones. */
    static final double SAME_TRIM = 0.005;
    /**
     * A stored trim read back within this is the same float32: the ECU saves and loads its trims bit for bit; this
     * covers the console's float to double and x 100 conversions and the record's float encoding (below 3e-8).
     */
    static final double EXACT_TRIM = 1e-6;
    /** Cells that must hold exactly their moved trim ({@link #stored}), or all that tell when fewer do. */
    static final int TELLING_CELLS = 3;
    /** Trims on a step of this say nothing: the reset's zero, the limits maxAdd and maxRemove, values typed in. */
    private static final double SETTING_STEP = 0.001;
    /** Cells per bank the ECU may have learned since a reset, for {@link #nearZero}. */
    static final int FRESH_CELLS = 2;

    private TrimMove() {
    }

    /** What the executor knows right before it acts. */
    static final class Facts {
        /** Connected, on the connection the move began on. */
        final boolean link;
        /** Live RPM 0 on fresh live data. */
        final boolean stopped;
        final boolean automatic;
        /** Within {@link #SECONDS} and {@link #MAX_STEPS}. */
        final boolean inTime;
        final Ve ve;
        final Trims trims;
        /** The operator chose to write the plan's VE over tables changed outside the move ({@link Ve#OTHER}). */
        final boolean overwrite;
        /** The trims were read right after this move's clear. */
        final boolean afterClear;

        Facts(boolean link, boolean stopped, boolean automatic, boolean inTime, Ve ve, Trims trims, boolean overwrite,
                boolean afterClear) {
            this.link = link;
            this.stopped = stopped;
            this.automatic = automatic;
            this.inTime = inTime;
            this.ve = ve;
            this.trims = trims;
            this.overwrite = overwrite;
            this.afterClear = afterClear;
        }
    }

    static Action next(Facts facts) {
        if (!facts.link) {
            return Action.STOP_LINK;
        }
        if (!facts.stopped) {
            return Action.STOP_RUNNING;
        }
        if (!facts.automatic) {
            return Action.STOP_MANUAL;
        }
        if (!facts.inTime) {
            return Action.STOP_TIME;
        }
        if (facts.afterClear && facts.trims == Trims.MOVED && facts.ve != Ve.SENDING) {
            // A second clear would do the same: the move clears once.
            return Action.STOP_NOT_CLEARED;
        }
        return next(facts.ve, facts.trims, facts.overwrite);
    }

    /**
     * The table. When the in-between VE equals the target in every cell, the RAM is classified TARGET; when it equals
     * the old VE (no cell goes up), BETWEEN. Every write is the whole table, so a mix always becomes one of the three.
     * With the trims cleared, any VE but the in-between one and the target goes to the in-between one first: an upload
     * lands a few cells at a time, and a cell going straight from old to target goes down where its trim was negative
     * while a neighbour with a positive trim still waits to go up.
     */
    static Action next(Ve ve, Trims trims, boolean overwrite) {
        if (ve == Ve.SENDING) {
            return Action.WAIT;
        }
        if (trims == Trims.UNKNOWN) {
            return Action.STOP_UNKNOWN;
        }
        if (trims == Trims.OTHER || ve == Ve.OTHER && !overwrite) {
            return Action.STOP_UNFIT;
        }
        if (trims == Trims.MOVED) {
            return ve == Ve.BETWEEN || ve == Ve.TARGET ? Action.CLEAR_TRIMS : Action.WRITE_BETWEEN;
        }
        return ve == Ve.TARGET ? Action.DONE : ve == Ve.BETWEEN ? Action.WRITE_TARGET : Action.WRITE_BETWEEN;
    }

    /**
     * @param moved the trims the plan moved
     * @param loaded the ECU keeps the trims read ([tag:ve_trim_load])
     */
    static Trims trims(double[][][] moved, @Nullable double[][][] read, boolean loaded) {
        if (read == null || !loaded) {
            return Trims.UNKNOWN;
        }
        // The reset sets every trim to exactly zero: a read of zeros is CLEAR even for tiny moved trims, so a clear
        // never repeats and tiny trims are cleared too.
        if (within(read, ApplyPlan.NO_TRIM)) {
            return Trims.CLEAR;
        }
        if (same(moved, read)) {
            return Trims.MOVED;
        }
        return within(read, CLEARED_TRIM) ? Trims.CLEAR : Trims.OTHER;
    }

    /** Every trim within {@link #SAME_TRIM} of the given ones. */
    static boolean same(@Nullable double[][][] given, double[][][] read) {
        if (given == null || read.length < given.length) {
            return false;
        }
        for (int bank = 0; bank < given.length; bank++) {
            if (read[bank].length != given[bank].length) {
                return false;
            }
            for (int row = 0; row < given[bank].length; row++) {
                if (read[bank][row].length != given[bank][row].length) {
                    return false;
                }
                for (int col = 0; col < given[bank][row].length; col++) {
                    if (!(Math.abs(read[bank][row][col] - given[bank][row][col]) <= SAME_TRIM)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /**
     * The trims a power-up loaded are the moved ones or an older save of them. The ECU saves its trims every 1000
     * learning hits and loads them bit for bit, so every cell not learned since that save holds exactly its moved
     * value, while a trim learned since practically never does: at least {@link #TELLING_CELLS} cells that tell hold
     * exactly their moved trim, or all that tell when fewer do. A cell tells when its moved trim is unique in the moved
     * trims and not on a {@link #SETTING_STEP} ({@link #telling}). Trims learned again in every telling cell are not
     * recognised.
     */
    static boolean stored(@Nullable double[][][] moved, double[][][] read) {
        if (moved == null || read.length < moved.length) {
            return false;
        }
        boolean[][][] telling = telling(moved);
        int cells = 0;
        int exact = 0;
        for (int bank = 0; bank < moved.length; bank++) {
            if (read[bank].length != moved[bank].length) {
                return false;
            }
            for (int row = 0; row < moved[bank].length; row++) {
                if (read[bank][row].length != moved[bank][row].length) {
                    return false;
                }
                for (int col = 0; col < moved[bank][row].length; col++) {
                    if (telling[bank][row][col]) {
                        cells++;
                        if (Math.abs(read[bank][row][col] - moved[bank][row][col]) <= EXACT_TRIM) {
                            exact++;
                        }
                    }
                }
            }
        }
        return cells > 0 && exact >= Math.min(TELLING_CELLS, cells);
    }

    /** The cells of the moved trims that tell them from learned ones ({@link #stored}). */
    static int tellingCells(double[][][] moved) {
        int cells = 0;
        for (boolean[][] bank : telling(moved)) {
            for (boolean[] row : bank) {
                for (boolean tells : row) {
                    cells += tells ? 1 : 0;
                }
            }
        }
        return cells;
    }

    /**
     * Per cell, whether its trim tells the moved trims from learned ones: not on a {@link #SETTING_STEP} (about zero,
     * clamped at a limit, typed in) and no other cell holds it.
     */
    private static boolean[][][] telling(double[][][] trims) {
        int count = 0;
        for (double[][] bank : trims) {
            for (double[] row : bank) {
                count += row.length;
            }
        }
        double[] sorted = new double[count];
        int at = 0;
        for (double[][] bank : trims) {
            for (double[] row : bank) {
                for (double trim : row) {
                    sorted[at++] = trim;
                }
            }
        }
        Arrays.sort(sorted);
        boolean[][][] telling = new boolean[trims.length][][];
        for (int bank = 0; bank < trims.length; bank++) {
            telling[bank] = new boolean[trims[bank].length][];
            for (int row = 0; row < trims[bank].length; row++) {
                telling[bank][row] = new boolean[trims[bank][row].length];
                for (int col = 0; col < trims[bank][row].length; col++) {
                    double trim = trims[bank][row][col];
                    double steps = trim / SETTING_STEP;
                    telling[bank][row][col] = Math.abs(steps - Math.rint(steps)) * SETTING_STEP > EXACT_TRIM
                        && firstAbove(sorted, trim + EXACT_TRIM) - firstAbove(sorted, trim - EXACT_TRIM) == 1;
                }
            }
        }
        return telling;
    }

    /** The index of the first sorted value above {@code value}. */
    private static int firstAbove(double[] sorted, double value) {
        int low = 0;
        int high = sorted.length;
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (sorted[mid] <= value) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        return low;
    }

    /** Every trim within the limit. */
    static boolean within(double[][][] trims, double limit) {
        for (double[][] bank : trims) {
            for (double[] row : bank) {
                for (double trim : row) {
                    if (!(Math.abs(trim) <= limit)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /** About zero everywhere, but for {@link #FRESH_CELLS} cells per bank the ECU learned since. */
    static boolean nearZero(double[][][] trims) {
        for (double[][] bank : trims) {
            int fresh = 0;
            for (double[] row : bank) {
                for (double trim : row) {
                    if (!(Math.abs(trim) <= CLEARED_TRIM)) {
                        fresh++;
                    }
                }
            }
            if (fresh > FRESH_CELLS) {
                return false;
            }
        }
        return true;
    }

    /** Every cell that had a trim lost it, and the read is {@link #nearZero}. */
    static boolean cleared(double[][][] before, double[][][] after) {
        if (after.length < before.length) {
            return false;
        }
        for (int bank = 0; bank < before.length; bank++) {
            for (int row = 0; row < before[bank].length; row++) {
                for (int col = 0; col < before[bank][row].length; col++) {
                    double was = before[bank][row][col];
                    if (Math.abs(was) > CLEARED_TRIM && Math.abs(after[bank][row][col] - was) < 1e-6) {
                        return false;
                    }
                }
            }
        }
        return nearZero(after);
    }

    /** One move: the stored VE tables old, in-between and target, the trims moved, and where the tables are. */
    static final class Plan {
        final byte[][] old;
        final byte[][] between;
        final byte[][] target;
        final double[][][] trims;
        private final int[] offsets;
        private final int[] cellSizes;

        Plan(byte[][] old, byte[][] between, byte[][] target, double[][][] trims, int[] offsets, int[] cellSizes) {
            this.old = old;
            this.between = between;
            this.target = target;
            this.trims = trims;
            this.offsets = offsets;
            this.cellSizes = cellSizes;
        }

        boolean fits(int[][] layout) {
            if (offsets.length != layout.length) {
                return false;
            }
            for (int i = 0; i < offsets.length; i++) {
                if (offsets[i] != layout[i][0] || old[i].length != layout[i][1]
                        || cellSizes[i] <= 0 || old[i].length % cellSizes[i] != 0) {
                    return false;
                }
            }
            return true;
        }

        /** The VE goes in two steps: some cell's target is below its old value. */
        boolean bridges() {
            return !Arrays.deepEquals(between, target);
        }

        /** The stored VE tables of the image; null without one. */
        @Nullable
        byte[][] ve(@Nullable ConfigurationImage image) {
            if (image == null) {
                return null;
            }
            byte[][] tables = new byte[offsets.length][];
            for (int i = 0; i < offsets.length; i++) {
                if (image.getSize() < offsets[i] + old[i].length) {
                    return null;
                }
                tables[i] = image.getRange(offsets[i], old[i].length);
            }
            return tables;
        }

        void write(ConfigurationImage image, byte[][] tables) {
            for (int i = 0; i < offsets.length; i++) {
                System.arraycopy(tables[i], 0, image.getContent(), offsets[i], tables[i].length);
            }
        }

        /** {@link Ve#SENDING} while the RAM's VE is not the working tune's. */
        Ve classify(@Nullable ConfigurationImage ram, @Nullable ConfigurationImage working) {
            byte[][] inRam = ve(ram);
            if (inRam == null || !Arrays.deepEquals(inRam, ve(working))) {
                return Ve.SENDING;
            }
            return kind(inRam);
        }

        /** What the tables are, whether the ECU's RAM holds them or not. */
        Ve kind(byte[][] ve) {
            if (Arrays.deepEquals(ve, target)) {
                return Ve.TARGET;
            }
            if (Arrays.deepEquals(ve, between)) {
                return Ve.BETWEEN;
            }
            if (Arrays.deepEquals(ve, old)) {
                return Ve.OLD;
            }
            for (int table = 0; table < ve.length; table++) {
                for (int at = 0; at < ve[table].length; at += cellSizes[table]) {
                    if (!sameCell(ve, target, table, at) && !sameCell(ve, between, table, at)
                            && !sameCell(ve, old, table, at)) {
                        return Ve.OTHER;
                    }
                }
            }
            return Ve.MIXED;
        }

        /** Some cell of {@code ve} holds its value of {@code value}, and that differs from its value of {@code unlike}. */
        boolean someCell(byte[][] ve, byte[][] value, byte[][] unlike) {
            for (int table = 0; table < ve.length; table++) {
                for (int at = 0; at < ve[table].length; at += cellSizes[table]) {
                    if (sameCell(ve, value, table, at) && !sameCell(value, unlike, table, at)) {
                        return true;
                    }
                }
            }
            return false;
        }

        private boolean sameCell(byte[][] a, byte[][] b, int table, int at) {
            for (int i = 0; i < cellSizes[table]; i++) {
                if (a[table][at + i] != b[table][at + i]) {
                    return false;
                }
            }
            return true;
        }
    }
}
