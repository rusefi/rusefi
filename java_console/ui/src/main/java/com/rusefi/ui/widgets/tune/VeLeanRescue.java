package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * [tag:ve_lean_rescue] The rich-only trim clear, the decisions only (no Swing, no ECU). An old negative trim the ECU
 * cannot unlearn takes fuel from a cylinder for as long as it exists; while closed loop runs its short-term trim hides
 * that, and with the short-term trim off (after a start, cold, after a cut) the cylinder runs lean by the trim. Live
 * tuning's own measurement is blind to it: the VE is right, so F reads 1. When the ECU's short-term trim holds a
 * cylinder up over a long-term trim that takes fuel out here and now, the trims of the block around the point are set
 * to exactly 0, which only ever adds fuel ({@link VeTrimClear} carries it out).
 * <p>
 * {@link #triggers} decides from the frames alone: for the last {@link #HOLD_SECONDS} the engine runs, the ECU's closed
 * loop is correcting, its short-term trim on this cylinder is at least {@link #MIN_STFT} on every frame and the
 * long-term trim it applies at the point at most {@link #MAX_APPLIED_TRIM}; over the last {@link #LOOK_BACK_SECONDS}
 * no cut of any kind, the mean of lambda over target between {@link #MIN_RATIO} and {@link #MAX_RATIO}, the RPM and
 * load known on every frame, and no gap in the frames; the last clear of the table at least
 * {@link #COOL_DOWN_SECONDS} ago. The short-term trim is not asked to be constant or at its limit: the rear sensor is
 * too busy for that. {@link #plan} picks the cells. Nothing is
 * remembered here beyond the frames of the last seconds.
 */
final class VeLeanRescue {
    static final double HOLD_SECONDS = 1.0;
    /** The lambda mean and the cut check look back this far; the frames must cover it without a gap. */
    static final double LOOK_BACK_SECONDS = 2.0;
    /** Two frames further apart than this are a gap: the console polls every 50 to 100 ms. */
    static final double MAX_FRAME_GAP = 0.25;
    /** The short-term trim on every frame of {@link #HOLD_SECONDS}, as a fraction: +5 %. */
    static final double MIN_STFT = 0.05;
    /** The long-term trim the ECU applies at the point on every frame of {@link #HOLD_SECONDS}: -2 % or less. */
    static final double MAX_APPLIED_TRIM = -0.02;
    /** The cylinder does not read rich (2 s mean of lambda over target), nor like free air. */
    static final double MIN_RATIO = 0.98;
    static final double MAX_RATIO = 1.30;
    static final double COOL_DOWN_SECONDS = 3;
    /** A trim below this (-0.5 %) is cleared; one at or above it counts as cleared. */
    static final double CLEAR_BELOW = -0.005;
    /** Engine running: at least this RPM. */
    static final double MIN_RPM = VeSampleGates.MIN_RPM;
    /** The ECU's closed-loop state; 0 is "Enabled", every other value says why it does not correct. */
    static final String CORRECTION_STATE = "stftCorrectionState";
    /**
     * Of the sample gates' cut checks ({@link VeSampleGates#CUT_CHECKS}, each used where the INI declares it), the
     * ones the INI must declare, else the rescue stays off: fuel cut (also the rev limiter's), overrun cut, spark cut
     * (also the rev limiter's) and launch. A missing value on one of these counts as a cut.
     */
    static final List<String> REQUIRED_CUTS = Collections.unmodifiableList(java.util.Arrays.asList("fuelCutReason",
        "dfcoActive", "sparkCutReason", "isLaunchCondition"));
    private static final double TOLERANCE = 1e-6;

    /** One live frame as the rescue sees it for one cylinder. */
    static final class Sample {
        final double time;
        final boolean running;
        /** The ECU's closed loop is correcting (its state channel says enabled). */
        final boolean correcting;
        /** Some cut or launch is active, or the frame does not say. */
        final boolean cut;
        /** The short-term trim applied to this cylinder, as a fraction. */
        final double stft;
        /** The long-term trim the ECU applies to this cylinder at the point, as a fraction. */
        final double appliedTrim;
        /** Lambda over target from the cylinder's own reading; NaN when its wideband cannot be used. */
        final double ratio;
        /** RPM and load in the table's axis units. */
        final double x;
        final double y;

        Sample(double time, boolean running, boolean correcting, boolean cut, double stft, double appliedTrim,
               double ratio, double x, double y) {
            this.time = time;
            this.running = running;
            this.correcting = correcting;
            this.cut = cut;
            this.stft = stft;
            this.appliedTrim = appliedTrim;
            this.ratio = ratio;
            this.x = x;
            this.y = y;
        }
    }

    /**
     * Whether a clear of this cylinder's table is due now, the time of the newest sample.
     * @param samples the cylinder's samples in time order
     * @param lastClear when the table's last clear began, on the samples' clock; negative infinity for never
     */
    static boolean triggers(List<Sample> samples, double lastClear) {
        if (samples.isEmpty()) {
            return false;
        }
        double now = samples.get(samples.size() - 1).time;
        if (!(now - lastClear >= COOL_DOWN_SECONDS)) {
            return false;
        }
        double sum = 0;
        int count = 0;
        double newer = Double.NaN;
        boolean covered = false;
        for (int i = samples.size() - 1; i >= 0 && !covered; i--) {
            Sample s = samples.get(i);
            if (!Double.isNaN(newer) && newer - s.time > MAX_FRAME_GAP + TOLERANCE) {
                return false;
            }
            newer = s.time;
            // Where the point is must be known on every frame: the block is planned around it.
            if (s.cut || !Double.isFinite(s.ratio) || !Double.isFinite(s.x) || !Double.isFinite(s.y)) {
                return false;
            }
            sum += s.ratio;
            count++;
            if (s.time >= now - HOLD_SECONDS - TOLERANCE && !(s.running && s.correcting
                    && s.stft >= MIN_STFT - TOLERANCE && s.appliedTrim <= MAX_APPLIED_TRIM + TOLERANCE)) {
                return false;
            }
            covered = s.time <= now - LOOK_BACK_SECONDS + TOLERANCE;
        }
        double mean = sum / count;
        return covered && mean >= MIN_RATIO - TOLERANCE && mean <= MAX_RATIO + TOLERANCE;
    }

    /** One trim cell to set to 0, with the trim it held when read. */
    static final class Cell {
        final int row;
        final int col;
        final double old;
        /** The cell's RPM and load in the table's axis units; NaN when not known. */
        final double rpm;
        final double load;

        Cell(int row, int col, double old) {
            this(row, col, old, Double.NaN, Double.NaN);
        }

        Cell(int row, int col, double old, double rpm, double load) {
            this.row = row;
            this.col = col;
            this.old = old;
            this.rpm = rpm;
            this.load = load;
        }
    }

    /**
     * The cells to set to exactly 0: those of the 4 x 4 block around the square the point is in (two cells each way,
     * clipped at the table's edges; the point wanders, and the short-term trim is one value per region) whose trim is
     * below {@link #CLEAR_BELOW}. Never a cell that is not negative; empty when none is. In the order they are written:
     * the square's own cells first (they set the trim the ECU applies at the point), then the rest of the block; in
     * each, the most negative first.
     * @param trims the table's trims as read, [row][col] as fractions
     * @param row the lower row of the square, as {@link TableRebin#bin} gives it
     * @param col the lower column of the square
     */
    static List<Cell> plan(double[][] trims, int row, int col) {
        List<Cell> cells = new ArrayList<>();
        if (trims.length == 0) {
            return cells;
        }
        int rows = trims.length;
        int cols = trims[0].length;
        List<Cell> rest = new ArrayList<>();
        for (int r = Math.max(0, row - 1); r <= Math.min(rows - 1, row + 2); r++) {
            for (int c = Math.max(0, col - 1); c <= Math.min(cols - 1, col + 2); c++) {
                double trim = trims[r][c];
                if (trim < CLEAR_BELOW) {
                    boolean square = (r == row || r == row + 1) && (c == col || c == col + 1);
                    (square ? cells : rest).add(new Cell(r, c, trim));
                }
            }
        }
        // Stable sorts: equal trims keep row by row order.
        cells.sort((a, b) -> Double.compare(a.old, b.old));
        rest.sort((a, b) -> Double.compare(a.old, b.old));
        cells.addAll(rest);
        return cells;
    }

    /** {@link #plan} at a point given in the table's axis units. */
    static List<Cell> plan(double[][] trims, VeAutotune.Grid ve, double x, double y) {
        List<Cell> cells = new ArrayList<>();
        for (Cell cell : plan(trims, TableRebin.bin(y, ve.y).index, TableRebin.bin(x, ve.x).index)) {
            cells.add(new Cell(cell.row, cell.col, cell.old, ve.x[cell.col], ve.y[cell.row]));
        }
        return cells;
    }

    final List<VeAutotune> tunes;
    /** Why the rescue cannot run with this INI, or null. */
    @Nullable
    final String unavailable;
    /** The cut channels used, as the INI spells them. */
    final List<String> cutChannels = new ArrayList<>();
    /** Per cut channel, how its value tells a cut, and whether a missing value counts as one. */
    private final List<VeSampleGates.Kind> cutKinds = new ArrayList<>();
    private final List<Boolean> cutRequired = new ArrayList<>();
    @Nullable
    private final String correction;
    private final List<ArrayDeque<Sample>> history = new ArrayList<>();

    VeLeanRescue(IniFileModel ini, List<VeAutotune> tunes) {
        this.tunes = tunes;
        correction = VeMapChannels.declared(ini, CORRECTION_STATE);
        List<String> missing = new ArrayList<>();
        if (correction == null) {
            missing.add(CORRECTION_STATE);
        }
        // The required ones first, then the others.
        List<VeSampleGates.CutCheck> checks = new ArrayList<>();
        for (boolean required : new boolean[]{true, false}) {
            for (VeSampleGates.CutCheck check : VeSampleGates.CUT_CHECKS) {
                if (REQUIRED_CUTS.contains(check.name) == required) {
                    checks.add(check);
                }
            }
        }
        for (VeSampleGates.CutCheck check : checks) {
            String channel = VeMapChannels.declared(ini, check.name);
            boolean required = REQUIRED_CUTS.contains(check.name);
            if (channel == null) {
                if (required) {
                    missing.add(check.name);
                }
            } else {
                cutChannels.add(channel);
                cutKinds.add(check.kind);
                cutRequired.add(required);
            }
        }
        boolean trims = true;
        for (VeAutotune tune : tunes) {
            history.add(new ArrayDeque<>());
            trims &= tune.reportsAppliedTrim();
        }
        if (!missing.isEmpty()) {
            unavailable = "the INI does not report " + String.join(", ", missing) + ", so a cut or the ECU's closed "
                + "loop cannot be told from a lean cylinder.";
        } else if (!trims) {
            unavailable = "the INI does not report the long-term trim each cylinder gets.";
        } else {
            unavailable = null;
        }
    }

    /** The cuts the channels tell, in plain words and in the order given, each once. */
    static String cutNames(List<String> channels) {
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        for (String channel : channels) {
            String name = channel.toLowerCase(java.util.Locale.ROOT);
            if (name.startsWith("fuelcut")) {
                names.add("fuel cut");
            } else if (name.startsWith("dfco")) {
                names.add("overrun cut");
            } else if (name.startsWith("sparkcut")) {
                names.add("spark cut");
            } else if (name.contains("rollinglaunch")) {
                names.add("rolling launch");
            } else if (name.contains("launch")) {
                names.add("launch");
            } else if (name.startsWith("lua")) {
                names.add("Lua spark skips");
            } else if (name.contains("traction")) {
                names.add("traction-control skips");
            } else {
                names.add(channel);
            }
        }
        return String.join(", ", names);
    }

    /** Adds the channels the rescue reads to the set the console polls. */
    void channels(java.util.Set<String> names) {
        if (correction != null) {
            names.add(correction);
        }
        names.addAll(cutChannels);
    }

    /**
     * One live frame, per table.
     * @param wideband per table, why its wideband reading cannot be used now, or null
     */
    void add(VeAutotuneFrame frame, VeRejectReason[] wideband) {
        if (unavailable != null) {
            return;
        }
        double rpm = frame.get(VeSampleGates.RPM);
        boolean running = rpm >= MIN_RPM;
        boolean correcting = frame.get(correction) == 0;
        boolean cut = false;
        for (int i = 0; i < cutChannels.size(); i++) {
            double value = frame.get(cutChannels.get(i));
            // A required channel the frame lacks may hide a cut.
            cut |= cutRequired.get(i) && !Double.isFinite(value) || VeSampleGates.active(cutKinds.get(i), value);
        }
        for (int t = 0; t < tunes.size(); t++) {
            VeAutotune tune = tunes.get(t);
            double ratio = t < wideband.length && wideband[t] != null ? Double.NaN : tune.leanness(frame.values);
            ArrayDeque<Sample> samples = history.get(t);
            samples.addLast(new Sample(frame.time, running, correcting, cut, tune.stft(frame.values) - 1,
                tune.appliedTrim(frame.values), ratio, tune.ve.xValue(frame.values), tune.ve.yValue(frame.values)));
            while (!samples.isEmpty() && samples.peekFirst().time < frame.time - LOOK_BACK_SECONDS - 1) {
                samples.removeFirst();
            }
        }
    }

    /** The table's recent samples in time order. */
    List<Sample> samples(int table) {
        return table < history.size() ? new ArrayList<>(history.get(table)) : Collections.emptyList();
    }

    /** The table's newest sample, or null. */
    @Nullable
    Sample newest(int table) {
        return table < history.size() ? history.get(table).peekLast() : null;
    }
}
