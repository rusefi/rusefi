package com.rusefi.ui.widgets.tune;

import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.function.LongSupplier;

/**
 * What the VE Autotune table shows for every cell of every table: the value of each {@link View}, the cell's
 * {@link Mark}s and when live tuning last wrote it. The values are taken only when the data, a write, a lock or the
 * limits changed, and at most every {@link #RECOMPUTE_MILLIS} while data streams in, so painting only reads them.
 * The plain sentence and the numbers of a cell are made when something asks for them.
 */
final class VeTableCells {
    /** What the cells show; one unit per view. */
    enum View {
        VE("ve", "VE"),
        CHANGE("change", "Change %"),
        /** How far the cell still reads from its target, signed: + lean ({@link #needs}). */
        ERROR("error", "AFR error"),
        DATA("data", "Data"),
        /** [tag:ve_cell_need] What each cell still needs ({@link VeCellNeed}); a number only where it is still off. */
        TODO("todo", "To do");

        /** How the choice is saved. */
        final String key;
        final String label;

        View(String key, String label) {
            this.key = key;
            this.label = label;
        }
    }

    /** What a cell's status means for the operator; each has its own shape in the table. */
    enum Mark {
        DONE("Done"),
        /**
         * [tag:ve_cell_marks] VE Autotune wrote the cell, live or by Apply, and it still holds that value: a hollow
         * badge in the done badge's corner, which a done cell's badge covers.
         */
        TOUCHED("Touched"),
        LIMITED("Limited"),
        SESSION_LIMIT("Session limit"),
        HELD("Held"),
        LOCKED("Locked"),
        WRITTEN("Just written");

        final String label;

        Mark(String label) {
            this.label = label;
        }
    }

    /** Where the cells come from: the pane's tables and its live session. */
    interface Source {
        int count();

        VeAutotune tune(int table);

        /** What the cell offers now: within the live session's limits while it writes. */
        VeCellProposal proposal(int table, int row, int col);

        /** The cell's fuel change since live tuning's Start as a fraction; NaN while no live session holds the table. */
        double sinceStart(int table, int row, int col);

        /** Live tuning writes now. */
        boolean live();

        VeLimits limits();

        /** Changes whenever something shown changed that the tables' update counters do not count, such as a write. */
        long stamp();

        /** The operator edited the cell by hand during the live session: its change counts from their value. */
        default boolean handEdited(int table, int row, int col) {
            return false;
        }

        /** Some cell shown was edited by hand during the live session. */
        default boolean anyHandEdited() {
            return false;
        }

        /** Live tuning takes no more fuel out of this table in its session ({@link VeLiveSession#removalStop}). */
        default boolean takesNoFuelOut(int table) {
            return false;
        }

        /** [tag:ve_cell_need] A live session runs and does not write this table. */
        default boolean notChosen(int table) {
            return false;
        }

        /**
         * [tag:ve_fill_mark] While live tuning writes the table: the cell's data against the weight at which it is due,
         * by whichever proposal decides it ({@link VeLiveSession#dueShare}); NaN outside a session, where the cell's
         * own proposal says it.
         */
        default double dueShare(int table, int row, int col) {
            return Double.NaN;
        }

        /**
         * [tag:ve_cell_marks] The cell's touched mark kept between sessions ({@link VeCellMemory}), for its VE now;
         * null for none.
         */
        @Nullable
        default VeCellMemory.Mark remembered(int table, int row, int col) {
            return null;
        }

        /**
         * [tag:ve_cell_marks] Clears the touched marks of these cells of the table, or of all its cells with null.
         * @return how many cells lost a mark
         */
        default int clearMarks(int table, @Nullable java.util.List<int[]> cells) {
            return 0;
        }
    }

    /** While only the collected data changes, the cells are taken again at most this often. */
    static final long RECOMPUTE_MILLIS = 200;
    /** How long a cell live tuning wrote stays marked, fading out. */
    static final long WRITTEN_MILLIS = 3000;

    /** One table's cells as shown; rows and columns as stored (row 0 = lowest load). */
    static final class Table {
        final int rows;
        final int cols;
        final double[][] ve;
        /** Percent: since Start while a live session holds the table, else the proposed change. */
        final double[][] change;
        final double[][] seconds;
        /** Bits of {@link Mark}, {@link Mark#WRITTEN} excluded: that one fades by time. */
        final int[][] marks;
        /** A limited or session-limit cell asks for less fuel. */
        final boolean[][] leaner;
        final long[][] writtenAt;
        /** Percent the cell still reads from its target, + lean ({@link #needs}); NaN with too little data. */
        final double[][] error;
        /**
         * [tag:ve_range_edge] -1 where {@link #error} rests on the rich edge of what a reading measures, +1 on the lean
         * edge, else 0 ({@link #errorEdge}).
         */
        final int[][] edge;
        /** The cell reads within its leave-alone band ([tag:ve_autotune_done_within]): its error shows neutral. */
        final boolean[][] inBand;
        /**
         * [tag:ve_fill_mark] A cell toward which a change builds, with no status shape ({@link #fill}): its data
         * against the weight of its whole change ({@link VeAutotune#fullWeight}), on {@link #FILL_STEPS} steps, 1 when
         * the change is due; 0 for no mark.
         */
        final double[][] fill;
        /**
         * [tag:ve_fill_mark] A change builds toward the cell ({@link BuildUp#COLLECTING}, {@link BuildUp#BUILDING},
         * {@link BuildUp#MEASURED}), with no status shape: its mark shows, as the empty outline below a quarter of its
         * data.
         */
        final boolean[][] builds;
        /** [tag:ve_cell_need] What each cell still needs, taken with everything else here. */
        final VeCellNeed[][] need;
        private final String[][][] text;
        /** The change view shows the change since Start. */
        boolean sinceStart;
        /** Outside a live session: some cell's VE would change with Apply. */
        boolean proposes;
        double veMin;
        double veMax;

        Table(int rows, int cols) {
            this.rows = rows;
            this.cols = cols;
            ve = nan(rows, cols);
            change = nan(rows, cols);
            seconds = nan(rows, cols);
            marks = new int[rows][cols];
            leaner = new boolean[rows][cols];
            writtenAt = new long[rows][cols];
            error = nan(rows, cols);
            edge = new int[rows][cols];
            inBand = new boolean[rows][cols];
            fill = new double[rows][cols];
            builds = new boolean[rows][cols];
            need = new VeCellNeed[rows][cols];
            for (VeCellNeed[] row : need) {
                java.util.Arrays.fill(row, VeCellNeed.NONE);
            }
            for (long[] row : writtenAt) {
                java.util.Arrays.fill(row, Long.MIN_VALUE);
            }
            text = new String[View.values().length][rows][cols];
            for (String[][] view : text) {
                for (String[] row : view) {
                    java.util.Arrays.fill(row, "");
                }
            }
        }

        double value(View view, int row, int col) {
            switch (view) {
                case CHANGE:
                    return change[row][col];
                case DATA:
                    return seconds[row][col];
                case ERROR:
                    return error[row][col];
                case TODO:
                    return need[row][col].look == VeCellNeed.Look.STILL_OFF ? error[row][col] : Double.NaN;
                default:
                    return ve[row][col];
            }
        }

        String text(View view, int row, int col) {
            return text[view.ordinal()][row][col];
        }

        boolean has(int row, int col, Mark mark) {
            return (marks[row][col] & 1 << mark.ordinal()) != 0;
        }

        private static double[][] nan(int rows, int cols) {
            double[][] values = new double[rows][cols];
            for (double[] row : values) {
                java.util.Arrays.fill(row, Double.NaN);
            }
            return values;
        }
    }

    /** A cell whose look changed; the table repaints only these. */
    interface Changed {
        void cell(int table, int row, int col);
    }

    private final Source source;
    private final LongSupplier clock;
    final Table[] tables;
    private final int[] updates;
    /** Per table: it could not be learned at all when its cells were taken ({@link VeAutotune#stopMessage}). */
    private final boolean[] stopped;
    private long computedAt = Long.MIN_VALUE;
    private long stamp;
    private boolean live;
    private VeLimits limits;
    private boolean dirty = true;

    VeTableCells(Source source, LongSupplier clock) {
        this.source = source;
        this.clock = clock;
        tables = new Table[source.count()];
        updates = new int[tables.length];
        stopped = new boolean[tables.length];
        for (int t = 0; t < tables.length; t++) {
            VeAutotune tune = source.tune(t);
            tables[t] = new Table(tune.ve.y.length, tune.ve.x.length);
        }
    }

    Source source() {
        return source;
    }

    /** The time on the tables' clock, in milliseconds. */
    long now() {
        return clock.getAsLong();
    }

    /** Something shown changed that {@link Source#stamp} does not count: take the cells at the next refresh. */
    void invalidate() {
        dirty = true;
    }

    /**
     * Takes the cells again when something changed, and reports every cell whose look changed, written cells that
     * fade included.
     * @return true when the colour scale of a table moved, so every cell of it changed
     */
    boolean refresh(Changed changed) {
        long now = clock.getAsLong();
        boolean due = dirty || source.stamp() != stamp || source.live() != live || source.limits() != limits;
        boolean data = false;
        for (int t = 0; t < tables.length; t++) {
            data |= source.tune(t).updates != updates[t];
            due |= (source.tune(t).stopMessage() != null) != stopped[t];
        }
        boolean scale = false;
        if (due || data && now - computedAt >= RECOMPUTE_MILLIS) {
            scale = compute(now, changed);
        }
        for (int t = 0; t < tables.length; t++) {
            Table table = tables[t];
            for (int row = 0; row < table.rows; row++) {
                for (int col = 0; col < table.cols; col++) {
                    long at = table.writtenAt[row][col];
                    if (at != Long.MIN_VALUE && now - at <= WRITTEN_MILLIS + RECOMPUTE_MILLIS) {
                        changed.cell(t, row, col);
                    }
                }
            }
        }
        return scale;
    }

    private boolean compute(long now, Changed changed) {
        dirty = false;
        computedAt = now;
        stamp = source.stamp();
        live = source.live();
        limits = source.limits();
        boolean scale = false;
        for (int t = 0; t < tables.length; t++) {
            VeAutotune tune = source.tune(t);
            updates[t] = tune.updates;
            stopped[t] = tune.stopMessage() != null;
            Table table = tables[t];
            double min = Double.POSITIVE_INFINITY;
            double max = Double.NEGATIVE_INFINITY;
            boolean sinceStart = !Double.isNaN(source.sinceStart(t, 0, 0));
            boolean viewChanged = sinceStart != table.sinceStart;
            table.sinceStart = sinceStart;
            boolean proposes = false;
            for (int row = 0; row < table.rows; row++) {
                for (int col = 0; col < table.cols; col++) {
                    VeCellProposal cell = source.proposal(t, row, col);
                    double ve = sinceStart ? tune.ve.values[row][col] : cell.newVe;
                    double change = sinceStart ? source.sinceStart(t, row, col) * 100 : cell.offeredPercent;
                    double seconds = tune.secondsSinceChange(row, col);
                    proposes |= !sinceStart && cell.newVe != cell.oldVe;
                    int status = marks(cell);
                    double error = error(tune, row, col, cell);
                    int edge = errorEdge(tune, row, col, cell);
                    boolean inBand = !Double.isNaN(error) && Math.abs(error) < doneWithin(t, row, cell) * 100;
                    double fill = status == 0 ? fill(source, t, row, col, cell) : 0;
                    boolean builds = status == 0 && builds(buildUp(source, t, row, col, cell));
                    // [tag:ve_cell_marks] Done is this session's judgement; touched comes from the kept marks.
                    int marks = status | touchedMark(source, t, row, col);
                    boolean leaner = cell.newVe < cell.oldVe || cell.newVe == cell.oldVe && cell.wantedPercent < 0;
                    VeCellNeed need = VeCellNeed.of(source, t, row, col, cell);
                    boolean look = viewChanged || marks != table.marks[row][col] || leaner != table.leaner[row][col]
                        || inBand != table.inBand[row][col] || fill != table.fill[row][col]
                        || builds != table.builds[row][col] || need != table.need[row][col];
                    if (!same(ve, table.ve[row][col])) {
                        if (live && !viewChanged && !Double.isNaN(table.ve[row][col])) {
                            table.writtenAt[row][col] = now;
                        }
                        table.ve[row][col] = ve;
                        table.text[View.VE.ordinal()][row][col] = veText(ve);
                        look = true;
                    }
                    if (!same(change, table.change[row][col])) {
                        table.change[row][col] = change;
                        table.text[View.CHANGE.ordinal()][row][col] = changeText(change);
                        look = true;
                    }
                    String data = dataText(seconds, tune.dataCleared(row, col));
                    if (!same(seconds, table.seconds[row][col])
                            || !data.equals(table.text[View.DATA.ordinal()][row][col])) {
                        table.seconds[row][col] = seconds;
                        table.text[View.DATA.ordinal()][row][col] = data;
                        look = true;
                    }
                    if (!same(error, table.error[row][col]) || edge != table.edge[row][col]) {
                        table.error[row][col] = error;
                        table.edge[row][col] = edge;
                        table.text[View.ERROR.ordinal()][row][col] = cellErrorText(error, edge);
                        look = true;
                    }
                    table.need[row][col] = need;
                    table.text[View.TODO.ordinal()][row][col] = need.look == VeCellNeed.Look.STILL_OFF
                        ? table.text[View.ERROR.ordinal()][row][col] : "";
                    table.inBand[row][col] = inBand;
                    table.fill[row][col] = fill;
                    table.builds[row][col] = builds;
                    table.marks[row][col] = marks;
                    table.leaner[row][col] = leaner;
                    if (look) {
                        changed.cell(t, row, col);
                    }
                    if (Double.isFinite(ve)) {
                        min = Math.min(min, ve);
                        max = Math.max(max, ve);
                    }
                }
            }
            table.proposes = proposes;
            if (min != table.veMin || max != table.veMax) {
                table.veMin = min;
                table.veMax = max;
                scale = true;
            }
        }
        return scale;
    }

    private static boolean same(double a, double b) {
        return a == b || Double.isNaN(a) && Double.isNaN(b);
    }

    private static int marks(VeCellProposal cell) {
        switch (cell.status) {
            case WITHIN_DEADBAND:
                return 1 << Mark.DONE.ordinal();
            case LIMITED:
                return 1 << Mark.LIMITED.ordinal();
            case SESSION_LIMIT:
                return 1 << Mark.SESSION_LIMIT.ordinal();
            case REVERSION_HELD:
                return 1 << Mark.HELD.ordinal();
            case LOCKED:
                return 1 << Mark.LOCKED.ordinal();
            default:
                return 0;
        }
    }

    /**
     * [tag:ve_done_measured] In a cell's numbers in place of its measured error, from its last change until the
     * readings since reach {@link VeAutotune#MIN_WEIGHT}.
     */
    static final String MEASURED_AGAIN = "AFR error: just changed, being measured again";
    /** After the steady data of a changed cell: whose data it counts. */
    static final String SINCE_CHANGE = " since its last change";

    /**
     * [tag:ve_done_measured] The AFR error view's number for a cell of this table: for a written cell what the
     * readings since its last write measure, NaN while they are too few ({@link VeAutotune#measuredAgain}); for a cell
     * never written {@link #error(VeCellProposal)}.
     */
    static double error(VeAutotune tune, int row, int col, VeCellProposal cell) {
        if (tune.measuredAgain(row, col)) {
            return Double.NaN;
        }
        double since = tune.measuredSinceWritePercent(row, col, cell.trim);
        return Double.isNaN(since) ? error(cell) : since;
    }

    /**
     * [tag:ve_range_edge] Whether the AFR error view's number of the cell ({@link #error(VeAutotune, int, int,
     * VeCellProposal)}) rests on an edge of what one reading measures: -1 rich, +1 lean, 0 not, or no number.
     */
    static int errorEdge(VeAutotune tune, int row, int col, VeCellProposal cell) {
        return Double.isNaN(error(tune, row, col, cell)) ? 0 : tune.errorEdge(row, col, cell);
    }

    /** The AFR error view's number: the full measured need, NaN while the cell has too little data to say. */
    static double error(VeCellProposal cell) {
        double needs = needs(cell);
        return cell.weight >= VeAutotune.MIN_WEIGHT && Double.isFinite(needs) ? needs : Double.NaN;
    }

    /**
     * [tag:ve_fill_mark] What a cell shows of a change building up, the same for its fill mark and its line in the cell
     * box ({@link VeCockpit#detail}): only a cell toward which a change builds shows one.
     */
    enum BuildUp {
        /** Nothing to show: no data, a status that says it all, or a leaner write that waits for the trims. */
        NONE,
        /** Too little data to say anything (below {@link VeAutotune#MIN_WEIGHT}): the mark builds, no number. */
        COLLECTING,
        /** A change builds up: the mark, what the cell wants and how much of its data is there. */
        BUILDING,
        /** Reads inside its leave-alone band: no change comes. */
        INSIDE,
        /**
         * Just changed, and the data it kept says it is right, or at high load asks for fuel out that waits for the
         * readings since ([tag:ve_removal_waits_for_since_write]): its readings since the change are still too few to
         * judge ([tag:ve_done_measured]).
         */
        CHECKING,
        /**
         * Just changed, the data it kept says it is right or asks for fuel out that waits, and its readings since the
         * change measure an error outside its band: that error, and more data first ([tag:ve_done_measured]).
         */
        MEASURED,
        /** Wants less fuel where live tuning takes no more fuel out of the table ({@link Source#takesNoFuelOut}). */
        NO_FUEL_OUT
    }

    /** [tag:ve_fill_mark] Which {@link BuildUp} the cell shows. */
    static BuildUp buildUp(Source source, int table, int row, int col, VeCellProposal cell) {
        boolean collecting = cell.status == VeCellProposal.Status.LOW_DATA;
        if (!(cell.weight > 0) || cell.waitsForTrims() || !collecting && !VeCockpit.changes(cell)) {
            return BuildUp.NONE;
        }
        if (cell.checking) {
            // [tag:ve_done_measured] Checking only while the readings since the change are too few to judge; then
            // what they measure.
            double since = source.tune(table).measuredSinceWritePercent(row, col, cell.trim);
            if (Double.isNaN(since)) {
                return BuildUp.CHECKING;
            }
            double band = source.tune(table).doneWithin(row, since / 100, source.limits());
            return Math.abs(since) < band * 100 ? BuildUp.INSIDE : BuildUp.MEASURED;
        }
        double need = needs(cell);
        if (cell.weight < VeAutotune.MIN_WEIGHT || !Double.isFinite(need)) {
            return BuildUp.COLLECTING;
        }
        double within = source.tune(table).doneWithin(row, need / 100, source.limits());
        if (Math.abs(need) < within * 100) {
            return BuildUp.INSIDE;
        }
        if (removalRefused(source, table, cell)) {
            return BuildUp.NO_FUEL_OUT;
        }
        // Never a number below the smallest step written.
        return Math.abs(wants(source, table, row, cell)) >= Math.min(within, VeAutotune.DEADBAND) * 100
            ? BuildUp.BUILDING : BuildUp.COLLECTING;
    }

    /**
     * [tag:ve_fill_mark] The cell wants less fuel where live tuning takes no more fuel out of its table
     * ({@link Source#takesNoFuelOut}): its removal does not go out. The one answer for the cell box's line and status,
     * the tooltip sentence, the cockpit's count of changing cells and the fill mark.
     */
    static boolean removalRefused(Source source, int table, VeCellProposal cell) {
        return needs(cell) < 0 && source.takesNoFuelOut(table);
    }

    /** [tag:ve_cell_marks] {@link Mark#TOUCHED} as a bit when the cell holds a kept touched mark, else 0. */
    static int touchedMark(Source source, int table, int row, int col) {
        return source.remembered(table, row, col) != null ? 1 << Mark.TOUCHED.ordinal() : 0;
    }

    /** [tag:ve_cell_marks] A touched cell's sentence, before the time of the write: "The tool changed this cell on ". */
    static final String CHANGED_ON = "The tool changed this cell on ";

    /**
     * [tag:ve_cell_marks] A touched cell's sentence, for the end of its tooltip and the cell box: "The tool changed this
     * cell on 21 Dec 08:47", true in and after the session; empty for a cell without a touched mark.
     */
    static String changedText(Source source, int table, int row, int col) {
        VeCellMemory.Mark mark = source.remembered(table, row, col);
        return mark == null ? "" : CHANGED_ON + VeCellMemory.when(mark.writtenAt);
    }

    /**
     * The whole change in percent the cell's data asks for after the operator's step limits: what a write at its full
     * data makes, not the share blended so far. A limited cell whose limit already binds below the blended step keeps
     * the step it offers.
     */
    static double wants(Source source, int table, int row, VeCellProposal cell) {
        VeLimits limits = source.limits();
        boolean high = source.tune(table).highLoadRows(limits)[row];
        double wants = Math.max(-limits.maxStepDown(high) * 100, Math.min(limits.maxStepUp(high) * 100, needs(cell)));
        if (cell.status == VeCellProposal.Status.LIMITED
                && Math.abs(cell.offeredPercent) < Math.abs(cell.wantedPercent)) {
            return cell.offeredPercent;
        }
        return wants;
    }

    /**
     * How much of the data the cell's whole change needs is there, in whole percent rounded down: 100 only once its
     * weight reaches {@link VeAutotune#fullWeight} of its need, the weight it is written at, never before.
     */
    static int dataPercent(VeAutotune tune, VeCellProposal cell) {
        double full = tune.fullWeight(needs(cell) / 100);
        if (cell.weight >= full) {
            return 100;
        }
        return percent(cell.weight / full);
    }

    /**
     * [tag:ve_fill_mark] {@link #dataPercent(VeAutotune, VeCellProposal)} as the cell is due: in a live session by the
     * proposal that decides it ({@link Source#dueShare}), so it is 100 whenever the change is due by its weight under
     * any rule that sends it at a hold.
     */
    static int dataPercent(Source source, int table, int row, int col, VeCellProposal cell) {
        double share = source.dueShare(table, row, col);
        if (Double.isNaN(share)) {
            return dataPercent(source.tune(table), cell);
        }
        return share >= 1 ? 100 : percent(share);
    }

    /** A share below 1 in whole percent rounded down, at most 99. */
    private static int percent(double share) {
        return (int) Math.min(99, Math.floor(100 * share + 1e-9));
    }

    /**
     * [tag:ve_fill_mark] The fill of a cell toward which a change builds ({@link BuildUp#COLLECTING} or
     * {@link BuildUp#BUILDING}): its share of the data its whole change needs, rounded down to {@link #FILL_STEPS}, so
     * that it repaints only when the mark moves and is full only once the change is due; 0 for no mark.
     */
    static double fill(Source source, int table, int row, int col, VeCellProposal cell) {
        BuildUp state = buildUp(source, table, row, col, cell);
        if (state != BuildUp.COLLECTING && state != BuildUp.BUILDING) {
            return 0;
        }
        int percent = dataPercent(source, table, row, col, cell);
        if (percent >= 100) {
            return 1;
        }
        return Math.min(FILL_STEPS - 1, Math.floor(percent * FILL_STEPS / 100.0)) / FILL_STEPS;
    }

    /** [tag:ve_fill_mark] A change builds toward a cell in this state: its mark shows, empty or filled. */
    static boolean builds(BuildUp state) {
        return state == BuildUp.COLLECTING || state == BuildUp.BUILDING || state == BuildUp.MEASURED;
    }

    /** How strongly a written cell is still marked: 1 right after the write, 0 once it faded. */
    double written(int table, int row, int col) {
        long at = tables[table].writtenAt[row][col];
        if (at == Long.MIN_VALUE) {
            return 0;
        }
        return Math.max(0, 1 - (clock.getAsLong() - at) / (double) WRITTEN_MILLIS);
    }

    /** Cells of the table that carry the mark now. */
    int count(int table, Mark mark) {
        Table cells = tables[table];
        int count = 0;
        for (int row = 0; row < cells.rows; row++) {
            for (int col = 0; col < cells.cols; col++) {
                if (mark == Mark.WRITTEN ? written(table, row, col) > 0 : cells.has(row, col, mark)) {
                    count++;
                }
            }
        }
        return count;
    }

    /** [tag:ve_cell_need] Cells of the table with this look. */
    int count(int table, VeCellNeed.Look look) {
        int count = 0;
        for (VeCellNeed[] row : tables[table].need) {
            for (VeCellNeed need : row) {
                if (need.look == look) {
                    count++;
                }
            }
        }
        return count;
    }

    static String veText(double ve) {
        return Double.isFinite(ve) ? String.format(Locale.ROOT, "%.1f", ve) : "";
    }

    /** With its sign; blank where nothing changes. */
    static String changeText(double percent) {
        if (!Double.isFinite(percent) || Math.abs(percent) < 0.05) {
            return "";
        }
        return String.format(Locale.ROOT, Math.abs(percent) < 99.95 ? "%+.1f" : "%+.0f", percent);
    }

    /**
     * Blank where the cell holds no steady data and nothing cleared any since the tab read this tune.
     * @param cleared the cell's data was cleared ({@link VeAutotune#dataCleared}): its seconds count again from there,
     *                and "0.0" says so, where a blank would read as a cell without data all along
     */
    static String dataText(double seconds, boolean cleared) {
        if (!(seconds >= 0.05)) {
            return cleared ? "0.0" : "";
        }
        return String.format(Locale.ROOT, seconds < 999.95 ? "%.1f" : "%.0f", seconds);
    }

    /** The fill mark moves in quarters: at the mark sizes of a large table finer steps cannot be told apart. */
    static final int FILL_STEPS = 4;

    /** The AFR error view's text: signed, blank with too little data. */
    static String errorText(double percent) {
        if (!Double.isFinite(percent)) {
            return "";
        }
        // look-9: a value that rounds to zero has no sign, never "-0.0".
        String text = String.format(Locale.ROOT, Math.abs(percent) < 99.95 ? "%+.1f" : "%+.0f", percent);
        return text.equals("+0.0") || text.equals("-0.0") ? "0.0" : text;
    }

    /**
     * [tag:ve_range_edge] The AFR error view's text of a cell: {@link #errorText(double)}, with "<" before it where the
     * number rests on the rich edge of what a reading measures and ">" on the lean edge: the cell is at least that far
     * off, "<-30.0", ">+45.0".
     * @param edge {@link #errorEdge}
     */
    static String cellErrorText(double percent, int edge) {
        String text = errorText(percent);
        // On an edge whole per cent, so that the text fits a cell of the Both view: "<-30", ">+45".
        return text.isEmpty() || edge == 0 ? text
            : (edge < 0 ? "<" : ">") + String.format(Locale.ROOT, "%+.0f", percent);
    }

    /**
     * [tag:ve_after_stop] Who makes a cell's coming change: "the next update " while live tuning writes, "a new Start "
     * after Stop (nothing is sent then), "Apply " outside a session.
     */
    static String whoChanges(Source source, boolean session) {
        return !session ? "Apply " : source.live() ? "the next update " : "a new Start ";
    }

    /** [tag:ve_session_limit_step] Before what a cell at its session limit still reads. */
    static final String AT_SESSION_LIMIT = "At this session's limit";
    /**
     * [tag:ve_session_limit_step] What the operator can do about it outside live tuning. A cell is at its session limit
     * only while live tuning runs (the live session makes that state), so the screen does not show this.
     */
    static final String START_AGAIN = " - press Start again to go further";
    /** [tag:ve_session_limit_step] What the operator can do about it while live tuning runs (the button reads Stop). */
    static final String STOP_THEN_START_AGAIN = " - Stop, then press Start again to go further";
    /**
     * [tag:ve_session_limit_step] The advice after the sentence for a cell that still reads lean: a misfire, an exhaust
     * leak, injectors at full duty, low fuel pressure or the wideband itself read lean too, and more fuel cures none.
     */
    static final String CHECK_WHAT_ELSE_READS_LEAN = "First check what else reads lean: spark (plugs, coils), an "
        + "exhaust leak, injectors at full duty, low fuel pressure, or the wideband itself.";
    /**
     * [tag:ve_session_limit_step] The advice for a cell that still reads rich or has no reading outside its band: the
     * causes of {@link #CHECK_WHAT_ELSE_READS_LEAN} read lean, never rich, so they are not named here.
     */
    static final String CHECK_ENGINE_AND_WIDEBAND = "Check the engine and the wideband reading first.";

    /**
     * [tag:ve_session_limit_step] The sentence: "At this session's limit, still reads 12 % lean - Stop, then press Start
     * again to go further", shown while live tuning runs, the only time a cell is at its session limit; without a
     * reading outside its band "At this session's limit - ...".
     */
    static String sessionLimitText(Source source, int table, int row, int col, VeCellProposal cell) {
        String still = stillOff(source, table, row, col, cell);
        return AT_SESSION_LIMIT + (still.isEmpty() ? "" : ", still reads " + still)
            + (source.live() ? STOP_THEN_START_AGAIN : START_AGAIN);
    }

    /**
     * [tag:ve_session_limit_step] The cell box's line, short enough for the box (look-2): "Session limit, still 12 %
     * lean - Stop, then Start", shown while live tuning runs, the only time a cell is at its session limit; on an edge
     * of what a reading measures without "still" (screen-1), "Session limit, more than 45 % lean - Stop, then Start".
     * The sentence ({@link #sessionLimitText}) says it in full, with its advice ({@link #sessionLimitAdvice}).
     */
    static String sessionLimitLine(Source source, int table, int row, int col, VeCellProposal cell) {
        String still = stillOff(source, table, row, col, cell);
        boolean edge = errorEdge(source.tune(table), row, col, cell) != 0;
        return "Session limit" + (still.isEmpty() ? "" : (edge ? ", " : ", still ") + still)
            + (source.live() ? " - Stop, then Start" : " - Start again");
    }

    /**
     * [tag:ve_session_limit_step] The advice after the sentence ({@link #sessionLimitText}): what else reads lean where
     * the cell still reads lean ({@link #stillOff} words "lean", on an edge too), else the general advice.
     */
    static String sessionLimitAdvice(Source source, int table, int row, int col, VeCellProposal cell) {
        return stillOffError(source, table, row, col, cell) > 0 ? CHECK_WHAT_ELSE_READS_LEAN
            : CHECK_ENGINE_AND_WIDEBAND;
    }

    /** How far off the cell still reads, "12 % lean" or "more than 45 % lean"; empty without a reading off target. */
    private static String stillOff(Source source, int table, int row, int col, VeCellProposal cell) {
        double error = stillOffError(source, table, row, col, cell);
        if (Double.isNaN(error)) {
            return "";
        }
        return errorEdge(source.tune(table), row, col, cell) != 0 ? farText(error)
            : amount(error) + " % " + (error < 0 ? "rich" : "lean");
    }

    /** The error {@link #stillOff} words: below 0 rich, above 0 lean; NaN without a reading off target. */
    private static double stillOffError(Source source, int table, int row, int col, VeCellProposal cell) {
        return stillOffError(source.tune(table), row, col, cell);
    }

    /** [tag:ve_result_card] The same number for the result card at Stop. */
    static double stillOffError(VeAutotune tune, int row, int col, VeCellProposal cell) {
        double error = error(tune, row, col, cell);
        return Double.isFinite(error) && Math.abs(error) >= 0.05 ? error : Double.NaN;
    }

    /** [tag:ve_range_edge] A number on an edge in words: "more than 30 % rich", "more than 45 % lean". */
    static String farText(double percent) {
        return "more than " + amount(percent) + " % " + (percent < 0 ? "rich" : "lean");
    }

    /**
     * The AFR error with its difference at the cell's target: "+3.1 % (+0.45 AFR)", in lambda "+2.0 % (+0.020 λ)";
     * the per cent alone without a target. AFR when the target is above 3, as the cards show it.
     */
    static String errorText(double percent, double target) {
        String error = errorText(percent) + " %";
        String afr = afrText(percent, target);
        return afr.isEmpty() ? error : error + " " + afr;
    }

    /** The AFR error's difference at the cell's target alone: "(+0.45 AFR)", "(+0.020 λ)"; empty without a target. */
    static String afrText(double percent, double target) {
        return afrText(percent, target, 0);
    }

    /** screen-3: an AFR or lambda difference that rounds to zero, "+0.00" or "-0.000". */
    private static final java.util.regex.Pattern SIGNED_ZERO = java.util.regex.Pattern.compile("[+-]0\\.0+");

    /**
     * [tag:ve_range_edge] {@link #afrText(double, double)} with "<" or ">" before the difference where the number
     * rests on an edge of what a reading measures: "(<-0.300 λ)".
     * @param edge {@link #errorEdge}
     */
    static String afrText(double percent, double target, int edge) {
        if (!(target > 0) || !Double.isFinite(percent)) {
            return "";
        }
        double difference = target * percent / 100;
        String mark = edge < 0 ? "<" : edge > 0 ? ">" : "";
        String number = String.format(Locale.ROOT, target > 3 ? "%+.2f" : "%+.3f", difference);
        // screen-3: a difference that rounds to zero has no sign, "(0.00 AFR)", as the per cent before it.
        if (SIGNED_ZERO.matcher(number).matches()) {
            number = number.substring(1);
        }
        return "(" + mark + number + (target > 3 ? " AFR)" : " λ)");
    }

    /**
     * What the AFR error is, for the view's tooltip, the band's setting and the notes: the cell's own fuel, not the
     * wideband with the ECU's corrections on.
     */
    static final String AFR_ERROR_MEANS = "The AFR error is how far the cell's own fuel is off: the error the wideband "
        + "would read with the ECU's own corrections (closed loop, trims) taken out, so a cell that closed loop holds "
        + "on target still shows its error.";

    /**
     * [tag:ve_range_edge] What a "<" or ">" before a cell's AFR error means, for the view's tooltip: the cell reads
     * further off than one reading measures.
     */
    static final String AFR_ERROR_EDGE = "A < or > before the number: the cell reads further off than one reading can "
        + "measure (" + farText(VeCellStatistics.FACTOR_MIN * 100 - 100) + " or " + farText(VeCellStatistics.FACTOR_MAX
        * 100 - 100) + "), so it is at least that far off and is corrected in steps.";

    /** A percentage as the sentences say it: "4", "0.5", "12". */
    static String amount(double percent) {
        double value = Math.abs(percent);
        return value >= 9.95 ? String.format(Locale.ROOT, "%.0f", value)
            : VeLimits.number(Math.rint(value * 10) / 10);
    }

    /**
     * The change the cell's data asks for, in percent of its fuel now, before blending; NaN without clean data. Read
     * from the data ({@link VeCellProposal#needPercent}): the blend depends on the need ({@link VeAutotune#fullWeight}).
     */
    static double needs(VeCellProposal cell) {
        return cell.needPercent;
    }

    /** The tolerance the cell is judged done by ([tag:ve_autotune_done_within]), as a fraction. */
    private double doneWithin(int table, int row, VeCellProposal cell) {
        double needs = needs(cell);
        return source.tune(table).doneWithin(row, Double.isNaN(needs) ? 0 : needs / 100, source.limits());
    }

    /**
     * [tag:ve_done_measured] The start of the sentence of a cell whose data from before its last write reads within the
     * tolerance; the tolerance follows.
     */
    static final String CHECKING_TEXT = "Checking: the fuel here was just changed, and the data it kept says it is "
        + "right; it is done once readings taken since the change show it inside the leave-alone band (± ";

    /**
     * [tag:ve_removal_waits_for_since_write] The start of the sentence of a cell being checked whose data from before
     * its last write ask for fuel out at high load; the amount follows, then {@link #WAITS_SINCE_WRITE_FEW} or
     * {@link #WAITS_SINCE_WRITE_MEASURED}.
     */
    static final String WAITS_SINCE_WRITE_TEXT = "Checking: the fuel here was just changed, and the data it kept asks "
        + "for about %s %% less; at high load fuel comes out only once readings taken since the change read rich "
        + "themselves";
    /** After {@link #WAITS_SINCE_WRITE_TEXT} while those readings are too few to judge. */
    static final String WAITS_SINCE_WRITE_FEW = ", and there are too few of them yet";
    /** After {@link #WAITS_SINCE_WRITE_TEXT}: what those readings measure. */
    static final String WAITS_SINCE_WRITE_MEASURED = "; they measure %+.1f %% so far";

    /**
     * [tag:ve_removal_waits_for_since_write] A cell being checked ({@link VeCellProposal#checking}) whose data from
     * before its last write ask for fuel out beyond its tolerance: its removal waits for the readings since the write
     * ({@link VeLiveSession#shownProposal}). A cell checked because its kept data read within the tolerance does not.
     */
    private boolean waitsForReadingsSinceWrite(int table, int row, VeCellProposal cell) {
        double needs = needs(cell);
        return cell.checking && needs < 0 && !(Math.abs(needs) < doneWithin(table, row, cell) * 100);
    }

    /**
     * [tag:ve_range_edge] The Details line of a table's cells whose AFR error rests on an edge of what one reading
     * measures, each with how far it is at least off; null when none does.
     */
    @Nullable
    static String farOffDetails(Source source, int table) {
        VeAutotune tune = source.tune(table);
        java.util.List<String> cells = new java.util.ArrayList<>();
        String unit = tune.loadUnit.isEmpty() ? "" : " " + tune.loadUnit;
        for (int row = 0; row < tune.ve.y.length; row++) {
            for (int col = 0; col < tune.ve.x.length; col++) {
                VeCellProposal cell = source.proposal(table, row, col);
                if (errorEdge(tune, row, col, cell) != 0) {
                    cells.add(VeLimits.number(tune.ve.y[row], tune.ve.yRatio) + unit + " "
                        + VeLimits.number(tune.ve.x[col]) + " rpm " + farText(error(tune, row, col, cell)));
                }
            }
        }
        if (cells.isEmpty()) {
            return null;
        }
        return "  " + tune.ve.title + ": " + cells.size() + (cells.size() == 1 ? " cell reads" : " cells read")
            + " further off than one reading can measure, so " + (cells.size() == 1 ? "it is" : "they are")
            + " corrected in steps: " + String.join(", ", cells);
    }

    /**
     * [tag:ve_fill_mark] After what a cell asks for where the session refuses its removal ({@link #removalRefused}):
     * the status line says why.
     */
    static final String NO_FUEL_OUT_SENTENCE = ", but live tuning takes no more fuel out of this table in this session";

    /**
     * The cell's state in one plain sentence; where a share of its readings looked like exhaust reversion and was
     * learned all the same, a second sentence says so ([tag:ve_reversion_below_warning_rows]).
     */
    String sentence(int table, int row, int col) {
        String note = flaggedNote(source.tune(table), row, col);
        String text = note == null ? state(table, row, col) : state(table, row, col) + " " + note;
        String lug = source.tune(table).lugCellLine(row, col);
        if (lug != null) {
            // [tag:ve_lug_filter] The cell gets no reading at this setting: one line first, in place of "no data".
            text = source.proposal(table, row, col).status == VeCellProposal.Status.NO_DATA && note == null ? lug + "."
                : lug + ". " + text;
        }
        // [tag:ve_cell_marks] When the tool changed it.
        String changed = changedText(source, table, row, col);
        return changed.isEmpty() ? text : text + " " + changed + ".";
    }

    /**
     * [tag:ve_reversion_below_warning_rows] The sentence for a cell of which at least
     * {@link VeAutotune#FLAGGED_NOTE_SHARE} of the readings looked like exhaust reversion and were learned all the
     * same, such as "25 % of these readings look like exhaust reversion; fuel added here may be too much."; null
     * otherwise.
     */
    @Nullable
    static String flaggedNote(VeAutotune tune, int row, int col) {
        double share = tune.flaggedShare(row, col);
        if (!(share >= VeAutotune.FLAGGED_NOTE_SHARE)) {
            return null;
        }
        return Math.round(share * 100) + " % of these readings look like exhaust reversion; fuel added here may be "
            + "too much.";
    }

    private String state(int table, int row, int col) {
        VeCellProposal cell = source.proposal(table, row, col);
        double since = source.sinceStart(table, row, col) * 100;
        boolean session = !Double.isNaN(since);
        String sofar = !session ? "" : Math.abs(since) < 0.05 ? "none added so far"
            : amount(since) + " % " + (since > 0 ? "added" : "taken out") + " so far";
        double needs = needs(cell);
        // [tag:ve_range_edge] On an edge of what a reading measures the cell needs at least this much.
        String about = source.tune(table).dataEdge(row, col, cell) != 0 ? "Needs more than " : "Needs about ";
        String asks = Double.isNaN(needs) ? "" : about + amount(needs) + " % " + (needs >= 0 ? "more" : "less")
            + " fuel";
        // [tag:ve_after_stop] After Stop nothing is sent: what Start would do is named as that.
        String next = whoChanges(source, session) + (cell.offeredPercent >= 0 ? "adds " : "takes out ")
            + amount(cell.offeredPercent) + " %";
        if (cell.trimHold == VeCellProposal.TrimHold.UNREAD) {
            return asks + ", but no fuel is taken out until the ECU's learned trims are read"
                + (session ? "; " + sofar : "") + ".";
        }
        if (cell.trimHold == VeCellProposal.TrimHold.MISMATCH) {
            return asks + ", but no fuel is taken out: the ECU's learned trims do not match this table's cells (a VE "
                + "override or another table size), so live tuning only adds fuel here" + (session ? "; " + sofar : "")
                + ".";
        }
        if (cell.leftOut) {
            return String.format(Locale.ROOT, "Apply clears the learned trim of -%s %% here without moving it into the "
                + "VE (a large trim at high load may be wrong), so the cell gets %s %% more fuel until you tune it "
                + "live.", amount(cell.trim * 100), amount(cell.offeredPercent));
        }
        switch (cell.status) {
            case LOCKED:
                return "Locked: live tuning and Apply leave this cell's VE as it is until you unlock it, the console "
                    + "closes, or until an ECU with another tune or other firmware is connected.";
            case REVERSION_HELD:
                if (cell.heldForFlaggedFuel()) {
                    // [tag:ve_flagged_fuel_excess]
                    return "Held: fuel was added next to this cell where readings looked like exhaust reversion. "
                        + "That fuel can make this cell read rich, so no fuel is taken out here while the cell next "
                        + "to it holds it. If this cell reads lean, it still gets fuel.";
                }
                // [tag:ve_reversion_adds_fuel] At high load the hold only keeps fuel from being taken out.
                return source.tune(table).addsFuelThroughReversion(row, source.limits())
                    ? "Held: exhaust reversion gives false lean readings here, so no fuel is taken out. Here a lean "
                    + "reading still gets fuel."
                    : "Held: exhaust reversion gives false lean readings here, so this cell is left alone.";
            case WITHIN_DEADBAND:
                if (cell.doneHeld) {
                    // [tag:ve_done_hold] Says what the hold keeps back (fuel out) and what it never does (fuel in).
                    // The band in force, as the setting names it.
                    double tolerance = source.tune(table).band(source.limits()) * 100;
                    return "Done: the fuel here came inside the leave-alone band (± " + VeLimits.number(tolerance)
                        + " % AFR error) and now needs about " + amount(needs) + " % less. A done cell stays done "
                        + "while it needs less than " + VeLimits.number(VeAutotune.DONE_HOLD * tolerance) + " % less, "
                        + "until twice as much data has come in or a cell next to it changes; no fuel is taken out "
                        + "meanwhile. Fuel is still added as soon as it needs more than "
                        + VeLimits.number(source.tune(table).doneWithin(row, 1, source.limits()) * 100) + " % more"
                        + (session ? "; " + sofar : "") + ".";
                }
                return "Done: reads within ± " + VeLimits.number(doneWithin(table, row, cell) * 100)
                    + " % AFR error of its target, so it is left alone" + (session ? "; " + sofar : "") + ".";
            case SESSION_LIMIT:
                if (VeCockpit.lastStep(cell)) {
                    // [tag:ve_session_limit_step] The step to the limit is still to go out.
                    return asks + "; " + next + ", the last step this session allows" + (session ? "; " + sofar : "")
                        + ".";
                }
                // [tag:ve_session_limit_step] One bracket only: the limits' own.
                return sessionLimitText(source, table, row, col, cell) + ". "
                    + sessionLimitAdvice(source, table, row, col, cell) + " Live tuning moves a cell's fuel at most "
                    + source.limits().sessionText() + ".";
            case LIMITED:
                if (cell.trimHold == VeCellProposal.TrimHold.HELD) {
                    return held(cell);
                }
                if (removalRefused(source, table, cell)) {
                    return asks + NO_FUEL_OUT_SENTENCE + (session ? "; " + sofar : "") + ".";
                }
                if (cell.trimHold == VeCellProposal.TrimHold.CUT) {
                    return asks + ", but " + takesOut(cell) + ", so " + next + (session ? "; " + sofar : "") + ".";
                }
                if (!(Math.abs(cell.offeredPercent) >= 0.05)) {
                    return asks + (needs < 0 ? ", but no fuel is taken out here: the limit at high load is 0 %."
                        : ", but its VE is at the limit the tune allows.");
                }
                return asks + ", more than one step may change: " + next + (session ? "; " + sofar : "") + ".";
            case UPDATED:
                if (removalRefused(source, table, cell)) {
                    return asks + NO_FUEL_OUT_SENTENCE + (session ? "; " + sofar : "") + ".";
                }
                return asks + "; " + next + (session ? "; " + sofar : "") + ".";
            case LOW_DATA:
                if (cell.checking && waitsForReadingsSinceWrite(table, row, cell)) {
                    // [tag:ve_removal_waits_for_since_write] Kept data from before the write ask for fuel out.
                    double measured = source.tune(table).measuredSinceWritePercent(row, col, cell.trim);
                    return String.format(Locale.ROOT, WAITS_SINCE_WRITE_TEXT, amount(needs))
                        + (Double.isNaN(measured) ? WAITS_SINCE_WRITE_FEW
                        : String.format(Locale.ROOT, WAITS_SINCE_WRITE_MEASURED, measured))
                        + (session ? "; " + sofar : "") + ".";
                }
                if (cell.checking) {
                    // [tag:ve_done_measured] Kept data from before the write reads within the tolerance.
                    return CHECKING_TEXT + VeLimits.number(doneWithin(table, row, cell) * 100) + " % AFR error)"
                        + (session ? "; " + sofar : "") + ".";
                }
                if (cell.weight >= VeAutotune.MIN_WEIGHT && Math.abs(needs) < doneWithin(table, row, cell) * 100) {
                    // Done waits for data of the cell itself ([tag:ve_autotune_own_data]).
                    return "Collecting: the data here comes mostly from the cells next to it; ride closer to this "
                        + "cell" + (session ? "; " + sofar : "") + ".";
                }
                return "Collecting: not enough steady data here yet" + (session ? "; " + sofar : "") + ".";
            default:
                return "No steady data here yet" + (session ? "; " + sofar : "") + ".";
        }
    }

    /**
     * A cell whose leaner write the ECU's trim holds back ([tag:ve_trim_floor]): what holds it, and whether it moves
     * by itself.
     */
    static String held(VeCellProposal cell) {
        String why = "Held: " + takesOut(cell) + ".";
        if (!cell.heldByTrim()) {
            return why + " Live tuning takes no more out.";
        }
        if (cell.trimBackAfterStop) {
            // [tag:ve_keep_armed_learns_no_trims] The session keeps the ECU's suspend: no trim comes back before Stop.
            return why + " " + TRIM_BACK_AFTER_STOP;
        }
        if (cell.trimLearns) {
            // [tag:ve_trim_other_load] Under a VE override the trim belongs to a cell of another load, which the ECU
            // may never learn: a hope, not a promise.
            return why + " " + (cell.trimOnOtherLoad ? TRIM_FOLLOWS_OTHER_LOAD
                : "The VE follows as the ECU gives it back.");
        }
        // [tag:ve_trim_other_load] Move trims refuses a VE override: it is no way out there.
        return why + (cell.trimOnOtherLoad ? " " + TRIM_STAYS_OTHER_LOAD : " The ECU does not give this trim back by "
            + "itself here, so the VE stays " + VeTrimFloor.AHEAD_TEXT + " until the trims are moved with the engine "
            + "stopped.");
    }

    /** [tag:ve_trim_other_load] What a cell held by a trim does while the ECU learns its trims, under a VE override. */
    static final String TRIM_FOLLOWS_OTHER_LOAD = "The VE follows if the ECU gives it back.";

    /** [tag:ve_trim_other_load] Why a cell held by a trim that the ECU does not give back stays, under a VE override. */
    static final String TRIM_STAYS_OTHER_LOAD = "The ECU does not give this trim back by itself, and with a VE override "
        + "the trims cannot be moved into the VE, so the VE stays " + VeTrimFloor.AHEAD_TEXT + ".";

    /** [tag:ve_keep_armed_learns_no_trims] Why a cell held by a trim in a kept session moves only after Stop. */
    static final String TRIM_BACK_AFTER_STOP = "The ECU gives no trim back until after Stop.";

    /** A cell the operator edited by hand during the session, in its numbers. */
    static final String HAND_EDITED_TIP = "you edited this cell by hand, so its change counts from your value";

    /** What already takes fuel out of the cell: the ECU's trim, or the tune's temperature corrections. */
    private static String takesOut(VeCellProposal cell) {
        return cell.heldByTrim() ? "the ECU's trim already takes " + amount(-cell.holdingTrim * 100)
            + " % out here" : "the tune's temperature corrections already take fuel out here";
    }

    /** The cell's numbers, after the sentence. */
    String numbers(int table, int row, int col) {
        VeCellProposal cell = source.proposal(table, row, col);
        VeAutotune tune = source.tune(table);
        double since = source.sinceStart(table, row, col) * 100;
        StringBuilder text = new StringBuilder();
        text.append(String.format(Locale.ROOT, "VE %.1f", cell.oldVe));
        // The same rule as the line and the status: no change where the removal is refused or the trims are unread;
        // [tag:ve_after_stop] after Stop what Start would do.
        if (cell.newVe != cell.oldVe && VeCockpit.changes(cell) && !removalRefused(source, table, cell)) {
            text.append(String.format(Locale.ROOT, ", %s %.1f (%+.1f %% fuel)", Double.isNaN(since) ? "after Apply"
                : source.live() ? "next update" : "after Start", cell.newVe, cell.offeredPercent));
        }
        if (Math.abs(since) >= 0.05) {
            text.append(String.format(Locale.ROOT, "; fuel %+.1f %% since Start", since));
        }
        if (!Double.isNaN(since) && source.handEdited(table, row, col)) {
            text.append("; ").append(HAND_EDITED_TIP);
        }
        if (cell.leftOut) {
            text.append(String.format(Locale.ROOT, "; learned trim %+.1f %% is cleared, not moved in (high load): "
                + "%+.1f %% fuel until tuned live", cell.trim * 100, cell.offeredPercent));
        } else if (cell.trim != 0) {
            text.append(String.format(Locale.ROOT, "; learned trim %+.1f %% moves into the VE", cell.trim * 100));
        }
        if (cell.trimHold == VeCellProposal.TrimHold.HELD || cell.trimHold == VeCellProposal.TrimHold.CUT) {
            text.append(String.format(Locale.ROOT, "; ECU trim %+.1f %% stays", cell.holdingTrim * 100));
        }
        double seconds = tune.secondsSinceChange(row, col);
        String whose = tune.everChanged(row, col) ? SINCE_CHANGE : "";
        text.append(seconds >= 0.05 ? String.format(Locale.ROOT, "; %.1f s of steady data", seconds) + whose
            : "; no steady data" + whose);
        double error = error(tune, row, col, cell);
        if (tune.measuredAgain(row, col)) {
            text.append("; ").append(MEASURED_AGAIN);
        } else if (!Double.isNaN(error) && seconds >= 0.05) {
            // The AFR error view's number, with its difference at the cell's target.
            int edge = errorEdge(tune, row, col, cell);
            text.append("; measured ").append(edge == 0 ? errorText(error, tune.targetAt(row, col))
                : farText(error) + " " + afrText(error, tune.targetAt(row, col), edge));
        }
        return text.append("; ").append(place(table, row, col)).append('.').toString();
    }

    /** Where the cell is: "3000 rpm, 60 kPa". */
    String place(int table, int row, int col) {
        VeAutotune tune = source.tune(table);
        return String.format(Locale.ROOT, "%s rpm, %s%s", VeLimits.number(tune.ve.x[col]),
            VeLimits.number(tune.ve.y[row], tune.ve.yRatio), tune.loadUnit.isEmpty() ? "" : " " + tune.loadUnit);
    }
}
