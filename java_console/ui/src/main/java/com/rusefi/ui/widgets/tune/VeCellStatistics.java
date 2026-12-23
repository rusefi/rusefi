package com.rusefi.ui.widgets.tune;

import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.List;

/**
 * Weighted robust statistics of the correction factor F per VE cell, for one table: weighted lower median,
 * MAD x 1.4826, points further than {@link #OUTLIER_MAD_K} x max(MAD, {@link #MAD_FLOOR}) from the median dropped,
 * weighted mean of the rest. Weights are time-equivalent, in 25 Hz samples of {@link #SAMPLE_SECONDS}: one point
 * counts {@code corner weight x min(1, dt / 0.04 s)}, so live data slower than 25 readings a second fills a cell more
 * slowly. In the {@link #timeWeightedRows time-weighted rows} (the table's high-load rows,
 * [tag:ve_high_load_real_time]) a point counts the time it covers, {@code corner weight x min(3, dt / 0.04 s)}, up to
 * {@link #TIME_WEIGHTED_MAX_SAMPLES} samples (0.12 s), so a wide-open pull fills its cells as fast at a full data log's
 * 9 readings a second as at 25, and a stalled link cannot make one reading count for more.
 * <p>
 * Each cell keeps a histogram of F over {@link #FACTOR_MIN}..{@link #FACTOR_MAX} in bins of {@link #BIN_WIDTH},
 * with the weight and the weighted F of each bin, so memory stays bounded for a ride of any length and the mean
 * of the kept points is exact. Medians are taken at bin means, so a point within one bin of the outlier limit
 * may be kept or dropped differently than with every point stored. Cells and bin ranges grow on first use.
 * <p>
 * A point is spread over the four corners of its table square, and each cell keeps the points of each of its four
 * squares apart ({@link #QUADS} parts), with the points' mean interpolation weight of every corner of that square.
 * When VE cells change ({@link #veChanged}), every cell of the squares around a changed cell keeps its points, each
 * part rescaled by the fuel its points get now over the fuel they ran with (the ECU's bilinear VE at the part's mean
 * weights), so a pull's data is not lost to the writes of the cells next to it. A changed cell itself keeps
 * {@link #KEEP_SHARE} of the weight of its rescaled points: they still say what the cell needs after the write, so the
 * next correction comes sooner, but the new fuel is measured again; a written cell whose data rest on an edge
 * ({@link Summary#edge}) keeps none, since those points say only how far off it at least was. Next to all of its
 * data a written cell keeps the points that came after its last write apart ({@link #freshSummary}): what tells that
 * the new fuel is right ([tag:ve_done_measured]) and what an addition at high load is decided on
 * ([tag:ve_kept_data_never_holds_fuel]).
 * <p>
 * A cell also remembers that it became done ({@link #doneHeld}, [tag:ve_done_hold]): the mark lives and dies with the
 * cell's own data, so clearing the cell, writing it or rescaling its data to a neighbour's new fuel ends it,
 * and a new tune, a changed table or Reset data, which start from new statistics, never carry it over.
 */
final class VeCellStatistics {
    static final double FACTOR_MIN = 0.70;
    static final double FACTOR_MAX = 1.45;
    static final double BIN_WIDTH = 0.0005;
    static final int BINS = (int) Math.round((FACTOR_MAX - FACTOR_MIN) / BIN_WIDTH);
    /**
     * One point counts min(1, dt / this) samples, min({@link #TIME_WEIGHTED_MAX_SAMPLES}, dt / this) in a
     * time-weighted row.
     */
    static final double SAMPLE_SECONDS = 0.04;
    /** [tag:ve_high_load_real_time] In a time-weighted row one point counts at most this many samples. */
    static final double TIME_WEIGHTED_MAX_SAMPLES = 3;
    static final double OUTLIER_MAD_K = 3;
    static final double MAD_FLOOR = 0.01;
    static final double MAD_SCALE = 1.4826;
    /** Corner weights at or below this are not counted at all. */
    static final double MIN_CORNER = 1e-6;
    /** A point counts as a hit of a cell when that cell's corner weight is at least this. */
    static final double HIT_CORNER = 0.25;
    private static final int GROW = 64;
    /**
     * [tag:ve_done_hold] A done cell's hold lapses once it holds this many times the data it was last within the
     * tolerance with; it is judged by the tolerance again then, and held again from there if it is within it.
     */
    static final double DONE_HOLD_GROWTH = 2;
    /** Parts per cell: the point's square had this cell as corner (dy, dx), part dy x 2 + dx. */
    static final int QUADS = 4;
    /**
     * The share of its weight a written cell's own points keep, rescaled to its new fuel ({@link #veChanged}): half, so
     * a cell written on plenty of data is corrected again on the next few readings instead of collecting from nothing,
     * and the readings of one write count less with every further write of the cell.
     */
    static final double KEEP_SHARE = 0.5;

    private final Cell[][] cells;
    /** {@link #KEEP_SHARE}; harness seam: 0 drops a written cell's data, as before the kept data. */
    private double keepShare = KEEP_SHARE;

    VeCellStatistics(int rows, int columns) {
        cells = new Cell[rows][columns];
    }

    void keepShareForUnitTest(double share) {
        keepShare = share;
    }

    /** Rows whose points count the time they cover ({@link #weight(int, double, double)}); null for none. */
    @Nullable
    private boolean[] timeWeightedRows;

    /**
     * [tag:ve_high_load_real_time] The rows whose points from now on count the time they cover, up to
     * {@link #TIME_WEIGHTED_MAX_SAMPLES}; null for none. The points a cell holds keep the weight they were counted
     * with.
     */
    void timeWeightedRows(@Nullable boolean[] rows) {
        timeWeightedRows = rows;
    }

    boolean timeWeighted(int row) {
        return timeWeightedRows != null && row >= 0 && row < timeWeightedRows.length && timeWeightedRows[row];
    }

    /** A point's weight in this row: {@link #weight(double, double)}, or the time it covers in a time-weighted row. */
    double weight(int row, double corner, double seconds) {
        if (timeWeighted(row)) {
            return corner * Math.min(TIME_WEIGHTED_MAX_SAMPLES, Math.max(0, seconds) / SAMPLE_SECONDS);
        }
        return weight(corner, seconds);
    }

    static double weight(double corner, double seconds) {
        return corner * Math.min(1, Math.max(0, seconds) / SAMPLE_SECONDS);
    }

    static boolean inRange(double factor) {
        return factor >= FACTOR_MIN && factor <= FACTOR_MAX;
    }

    /**
     * [tag:ve_range_edge] The factor a reading is learned with: one past {@link #FACTOR_MIN} or {@link #FACTOR_MAX}
     * counts at that edge, since the cell is at least that far off; a cell far off is so corrected in steps.
     */
    static double limited(double factor) {
        return Math.max(FACTOR_MIN, Math.min(FACTOR_MAX, factor));
    }

    /**
     * [tag:ve_range_edge] -1 for a factor in the lowest bin or past {@link #FACTOR_MIN}, +1 in the highest bin or past
     * {@link #FACTOR_MAX}, else 0 (also for NaN): the one rule for a reading and for a cell's data
     * ({@link Summary#edge}), since a reading counted at the edge lands in the edge bin.
     */
    static int edge(double factor) {
        if (Double.isNaN(factor)) {
            return 0;
        }
        int bin = bin(factor);
        return bin == 0 ? -1 : bin == BINS - 1 ? 1 : 0;
    }

    /** The histogram bin a factor is counted in; one past the range counts in the bin at its edge. */
    private static int bin(double factor) {
        return Math.min(BINS - 1, Math.max(0, (int) Math.floor((factor - FACTOR_MIN) / BIN_WIDTH)));
    }

    /** A learned point; {@code factor} must be {@link #inRange in range}. */
    void add(int row, int column, double factor, double corner, double seconds) {
        add(row, column, 0, factor, corner, seconds);
    }

    /** @param part which corner of the point's square this cell is, see {@link #QUADS} */
    void add(int row, int column, int part, double factor, double corner, double seconds) {
        add(row, column, part, factor, corner, seconds, null);
    }

    /**
     * @param square the point's interpolation weight of each corner of its square, in part order; null when unknown,
     *               and then the part is dropped instead of rescaled when a corner's VE changes
     */
    void add(int row, int column, int part, double factor, double corner, double seconds, @Nullable double[] square) {
        add(row, column, part, factor, corner, seconds, square, false);
    }

    /**
     * @param flagged the exhaust reversion check flagged the point, and it is learned all the same
     *                ([tag:ve_reversion_below_warning_rows]): its weight counts in {@link Summary#flaggedWeight}
     */
    void add(int row, int column, int part, double factor, double corner, double seconds, @Nullable double[] square,
             boolean flagged) {
        if (corner <= MIN_CORNER || !inRange(factor)) {
            return;
        }
        double weight = weight(row, corner, seconds);
        Cell cell = cell(row, column);
        add(cell.part(part), factor, weight, corner, seconds, square, flagged);
        if (cell.fresh != null) {
            add(cell.freshPart(part), factor, weight, corner, seconds, square, flagged);
        }
        cell.changed();
    }

    private static void add(Part data, double factor, double weight, double corner, double seconds,
                            @Nullable double[] square, boolean flagged) {
        data.add(factor, weight);
        if (flagged) {
            data.flaggedWeight += weight;
        }
        if (square == null) {
            data.cornersKnown = false;
        } else {
            for (int k = 0; k < QUADS; k++) {
                data.corners[k] += weight * square[k];
            }
        }
        data.weightAll += weight;
        data.seconds += corner * seconds;
        data.time += seconds;
        if (corner >= HIT_CORNER) {
            data.hits++;
            data.ownWeight += weight;
        }
    }

    /**
     * A point that passed every check but is not learned: held for exhaust reversion.
     * It counts in the cell's total weight, which the reversion share and the data status are based on.
     */
    void addUnused(int row, int column, double corner, double seconds, boolean reversion) {
        addUnused(row, column, 0, corner, seconds, reversion);
    }

    void addUnused(int row, int column, int part, double corner, double seconds, boolean reversion) {
        if (corner <= MIN_CORNER) {
            return;
        }
        double weight = weight(row, corner, seconds);
        Cell cell = cell(row, column);
        addUnused(cell.part(part), weight, reversion);
        if (cell.fresh != null) {
            addUnused(cell.freshPart(part), weight, reversion);
        }
        cell.changed();
    }

    private static void addUnused(Part data, double weight, boolean reversion) {
        data.weightAll += weight;
        if (reversion) {
            data.reversionWeight += weight;
        }
    }

    Summary summary(int row, int column) {
        Cell cell = cells[row][column];
        if (cell == null) {
            return Summary.EMPTY;
        }
        if (cell.summary == null) {
            cell.summary = cell.summarize();
        }
        return cell.summary;
    }

    /**
     * [tag:ve_done_measured] What the cell's points since its last write say ({@link #veChanged}): its whole data while
     * it was never written, and then only what came after the write, rescaled to its neighbours' writes since.
     */
    Summary freshSummary(int row, int column) {
        Cell cell = cells[row][column];
        if (cell == null) {
            return Summary.EMPTY;
        }
        if (cell.fresh == null) {
            return summary(row, column);
        }
        if (cell.freshSummary == null) {
            cell.freshSummary = Cell.summarize(cell.fresh);
        }
        return cell.freshSummary;
    }

    /** The cell holds points from before its last write ({@link #KEEP_SHARE}), so {@link #freshSummary} differs. */
    boolean keepsWrittenData(int row, int column) {
        Cell cell = cells[row][column];
        return cell != null && cell.fresh != null;
    }

    void clear(int row, int column) {
        cells[row][column] = null;
    }

    /**
     * [tag:ve_done_hold] The cell became done with its need judged against a fuel with this trim (the ECU's trim moved
     * in by Apply, 0 for live tuning), was not judged otherwise in that view since, and holds less than
     * {@link #DONE_HOLD_GROWTH} times the data it was last within the tolerance with: the hold rides out the scatter
     * of an estimate, not a change of the engine's need that the old data outweighs. Without data, no mark.
     */
    boolean doneHeld(int row, int column, double trim) {
        Cell cell = cells[row][column];
        return cell != null && Double.compare(cell.doneTrim, trim) == 0;
    }

    /** {@link #doneHeld(int, int, double)} for a cell that holds {@code weight} now. */
    boolean doneHeld(int row, int column, double trim, double weight) {
        Cell cell = cells[row][column];
        return doneHeld(row, column, trim) && weight < DONE_HOLD_GROWTH * cell.doneWeight;
    }

    /**
     * Records a judgement of the cell with this trim: {@code within} the tolerance marks it done with the data it
     * holds now, {@code done} without being within keeps the mark as it was, otherwise the mark ends. A judgement with
     * another trim than the mark's (the other view) leaves the mark alone, also when it is within the tolerance.
     * Without data there is nothing to mark.
     */
    void holdDone(int row, int column, double trim, boolean within, boolean done, double weight) {
        Cell cell = cells[row][column];
        if (cell == null) {
            return;
        }
        if (!Double.isNaN(cell.doneTrim) && Double.compare(cell.doneTrim, trim) != 0) {
            return;
        }
        if (within) {
            cell.doneTrim = trim;
            cell.doneWeight = weight;
        } else if (!done && Double.compare(cell.doneTrim, trim) == 0) {
            cell.doneTrim = Double.NaN;
        }
    }

    /**
     * How much the fuel of the cell's points changes when the VE goes from {@code before} to {@code after}: the
     * weighted mean over its parts of the ECU's interpolated VE ratio at each part's mean corner weights. A cell's
     * points sit between it and its neighbours, so they see only part of the cell's own change. NaN without points.
     */
    double fuelRatio(int row, int column, Double[][] before, Double[][] after) {
        Cell cell = cells[row][column];
        double weight = 0;
        double sum = 0;
        for (int k = 0; cell != null && k < QUADS; k++) {
            Part part = cell.parts[k];
            int qy = row - k / 2;
            int qx = column - k % 2;
            if (part == null || qy < 0 || qx < 0 || qy + 1 >= before.length || qx + 1 >= before[qy].length) {
                continue;
            }
            double[] old = new double[QUADS];
            double[] now = new double[QUADS];
            for (int i = 0; i < QUADS; i++) {
                old[i] = before[qy + i / 2][qx + i % 2];
                now[i] = after[qy + i / 2][qx + i % 2];
            }
            double ratio = part.ratio(old, now);
            double total = part.learnedWeight();
            if (Double.isFinite(ratio) && total > 0) {
                weight += total;
                sum += total * ratio;
            }
        }
        return weight > 0 ? sum / weight : Double.NaN;
    }

    /**
     * Some VE cells changed. Every cell of each square around a changed cell keeps the points measured there, rescaled
     * to the fuel the ECU delivers now; a changed cell keeps {@link #KEEP_SHARE} of their weight, and from here on its
     * points since this write apart ({@link #freshSummary}).
     * @param changed the changed cells as {row, column}
     * @param before the VE values before the change, [row][column]
     * @param after the VE values now
     */
    void veChanged(List<int[]> changed, Double[][] before, Double[][] after) {
        veChanged(changed, before, after, keepShare);
    }

    /**
     * {@link #veChanged(List, Double[][], Double[][])} where the changed cells keep {@code keepShare} of their weight;
     * 0 leaves them no data, as Restore starting VE does ([tag:ve_restore_drops_data]).
     */
    void veChanged(List<int[]> changed, Double[][] before, Double[][] after, double keepShare) {
        int rows = cells.length;
        int columns = rows == 0 ? 0 : cells[0].length;
        boolean[][] isChanged = new boolean[rows][columns];
        boolean[][] squares = new boolean[Math.max(0, rows - 1)][Math.max(0, columns - 1)];
        for (int[] cell : changed) {
            isChanged[cell[0]][cell[1]] = true;
            for (int qy = cell[0] - 1; qy <= cell[0]; qy++) {
                for (int qx = cell[1] - 1; qx <= cell[1]; qx++) {
                    if (qy >= 0 && qx >= 0 && qy < rows - 1 && qx < columns - 1) {
                        squares[qy][qx] = true;
                    }
                }
            }
        }
        // [tag:ve_range_edge] A written cell whose data rest on an edge keeps none of them: an edge reading says "at
        // least this far off", so rescaled to the new fuel it would read as exact and call a cell right that is not.
        boolean[][] onEdge = new boolean[rows][columns];
        for (int[] cell : changed) {
            onEdge[cell[0]][cell[1]] = summary(cell[0], cell[1]).edge() != 0;
        }
        for (int qy = 0; qy < squares.length; qy++) {
            for (int qx = 0; qx < squares[qy].length; qx++) {
                if (!squares[qy][qx]) {
                    continue;
                }
                double[] old = new double[QUADS];
                double[] now = new double[QUADS];
                for (int k = 0; k < QUADS; k++) {
                    old[k] = before[qy + k / 2][qx + k % 2];
                    now[k] = after[qy + k / 2][qx + k % 2];
                }
                for (int k = 0; k < QUADS; k++) {
                    int r = qy + k / 2;
                    int c = qx + k % 2;
                    Cell cell = cells[r][c];
                    if (cell == null) {
                        continue;
                    }
                    if (cell.fresh != null && cell.fresh[k] != null) {
                        // A written cell's points since its write: dropped at its next write, rescaled at a neighbour's.
                        cell.fresh[k] = isChanged[r][c] ? null : cell.fresh[k].rescaled(old, now);
                    }
                    if (cell.parts[k] == null) {
                        continue;
                    }
                    if (isChanged[r][c]) {
                        Part kept = keepShare > 0 && !onEdge[r][c] ? cell.parts[k].rescaled(old, now) : null;
                        cell.parts[k] = kept != null ? kept.discounted(keepShare) : null;
                    } else {
                        cell.parts[k] = cell.parts[k].rescaled(old, now);
                    }
                    cell.changed();
                    // [tag:ve_done_hold] Its data now stands for other fuel: done is judged afresh.
                    cell.doneTrim = Double.NaN;
                }
            }
        }
        for (int[] cell : changed) {
            Cell written = cells[cell[0]][cell[1]];
            if (keepShare > 0 && written != null) {
                // [tag:ve_done_measured] What comes after the write is kept apart from here on.
                written.fresh = new Part[QUADS];
                written.changed();
            } else {
                cells[cell[0]][cell[1]] = null;
            }
        }
    }

    void clear() {
        for (Cell[] row : cells) {
            Arrays.fill(row, null);
        }
    }

    /** Doubles held in histograms, for the memory bound. */
    long storedBins() {
        long sum = 0;
        for (Cell[] row : cells) {
            for (Cell cell : row) {
                for (int part = 0; cell != null && part < QUADS; part++) {
                    sum += cell.parts[part] == null ? 0 : cell.parts[part].weights.length;
                    sum += cell.fresh == null || cell.fresh[part] == null ? 0 : cell.fresh[part].weights.length;
                }
            }
        }
        return sum;
    }

    private Cell cell(int row, int column) {
        Cell cell = cells[row][column];
        if (cell == null) {
            cell = new Cell();
            cells[row][column] = cell;
        }
        return cell;
    }

    /** What one cell's data says. Weights are in 25 Hz samples. */
    static final class Summary {
        static final Summary EMPTY = new Summary(Double.NaN, Double.NaN, Double.NaN, Double.NaN, 0, 0, 0, 0, 0, 0, 0);
        /** Weighted mean F of the kept points, NaN without any. */
        final double factor;
        final double median;
        /** MAD x 1.4826 around {@link #median}. */
        final double mad;
        /** Weighted standard deviation of the kept points. */
        final double spread;
        /** Weight of the kept points. */
        final double weight;
        /** Weight of the dropped outliers. */
        final double outlierWeight;
        /** Weight of every point that passed the checks, reversion and out-of-range ones included. */
        final double weightAll;
        final double reversionWeight;
        /**
         * [tag:ve_reversion_below_warning_rows] Weight of the learned points that the exhaust reversion check flagged;
         * display only.
         */
        double flaggedWeight;
        /** Running time learned, corner weight x frame duration. */
        final double seconds;
        /**
         * Real running time of the learned points, each frame's whole duration whatever its corner weight; display
         * only, the learning uses the weights.
         */
        double time;
        final int hits;
        /**
         * Weight of the learned points that were {@link #hits} of this cell. Points with a small corner weight here
         * are decided by the neighbouring cells, so they cannot show that this cell's own VE is right.
         */
        final double ownWeight;

        Summary(double factor, double median, double mad, double spread, double weight, double outlierWeight,
                double weightAll, double reversionWeight, double seconds, int hits, double ownWeight) {
            this.factor = factor;
            this.median = median;
            this.mad = mad;
            this.spread = spread;
            this.weight = weight;
            this.outlierWeight = outlierWeight;
            this.weightAll = weightAll;
            this.reversionWeight = reversionWeight;
            this.seconds = seconds;
            this.hits = hits;
            this.ownWeight = ownWeight;
        }

        double reversionShare() {
            return weightAll > 0 ? reversionWeight / weightAll : 0;
        }

        /** [tag:ve_reversion_below_warning_rows] The share of the data learned although flagged; display only. */
        double flaggedShare() {
            return weightAll > 0 ? flaggedWeight / weightAll : 0;
        }

        /**
         * [tag:ve_range_edge] {@link VeCellStatistics#edge(double)} of the {@link #median}: -1 when it lies in the
         * lowest bin, at the rich edge {@link #FACTOR_MIN}, +1 in the highest, at the lean edge {@link #FACTOR_MAX},
         * else 0 (also without data): at least half of the data read at or past that edge, so the cell is at least as
         * far off as the data say.
         */
        int edge() {
            return VeCellStatistics.edge(median);
        }
    }

    private static final class Cell {
        final Part[] parts = new Part[QUADS];
        Summary summary;
        /**
         * [tag:ve_done_measured] Since the cell's last write ({@link #veChanged}): its points from then on, part by
         * part; null while it was never written, when they are all of {@link #parts}.
         */
        @Nullable
        Part[] fresh;
        @Nullable
        Summary freshSummary;
        /** The trim the cell became done with ({@link #holdDone}); NaN while it is not held done. */
        double doneTrim = Double.NaN;
        /** The cell's data weight when it was last within the tolerance. */
        double doneWeight;

        Part part(int part) {
            if (parts[part] == null) {
                parts[part] = new Part();
            }
            return parts[part];
        }

        Part freshPart(int part) {
            if (fresh[part] == null) {
                fresh[part] = new Part();
            }
            return fresh[part];
        }

        void changed() {
            summary = null;
            freshSummary = null;
        }

        Summary summarize() {
            return summarize(parts);
        }

        /** The parts' histograms added up over the bins any of them holds. */
        static Summary summarize(Part[] parts) {
            int first = Integer.MAX_VALUE;
            int end = 0;
            double weightAll = 0;
            double reversionWeight = 0;
            double flaggedWeight = 0;
            double seconds = 0;
            double time = 0;
            int hits = 0;
            double ownWeight = 0;
            for (Part part : parts) {
                if (part == null) {
                    continue;
                }
                time += part.time;
                ownWeight += part.ownWeight;
                weightAll += part.weightAll;
                reversionWeight += part.reversionWeight;
                flaggedWeight += part.flaggedWeight;
                seconds += part.seconds;
                hits += part.hits;
                if (part.weights.length > 0) {
                    first = Math.min(first, part.first);
                    end = Math.max(end, part.first + part.weights.length);
                }
            }
            Part sum = new Part();
            if (first < end) {
                sum.first = first;
                sum.weights = new double[end - first];
                sum.weightedFactors = new double[end - first];
                for (Part part : parts) {
                    for (int i = 0; part != null && i < part.weights.length; i++) {
                        sum.weights[part.first - first + i] += part.weights[i];
                        sum.weightedFactors[part.first - first + i] += part.weightedFactors[i];
                    }
                }
            }
            sum.weightAll = weightAll;
            sum.reversionWeight = reversionWeight;
            sum.flaggedWeight = flaggedWeight;
            sum.seconds = seconds;
            sum.time = time;
            sum.hits = hits;
            sum.ownWeight = ownWeight;
            return sum.summarize();
        }
    }

    /** The points of one cell from one of its squares. */
    private static final class Part {
        /** Histogram bin of index 0 of the arrays. */
        int first;
        double[] weights = new double[0];
        double[] weightedFactors = new double[0];
        double weightAll;
        double reversionWeight;
        /** {@link Summary#flaggedWeight}. */
        double flaggedWeight;
        double seconds;
        /** {@link Summary#time}: every frame counts its whole duration, also in a kept share. */
        double time;
        int hits;
        double ownWeight;
        /** Per corner of the square, the learned weight times the points' interpolation weight of that corner. */
        final double[] corners = new double[QUADS];
        /** Every learned point came with its corner weights. */
        boolean cornersKnown = true;

        /** Every weight of the part times {@code share} ({@link #KEEP_SHARE}); its points and their count stay. */
        Part discounted(double share) {
            for (int i = 0; i < weights.length; i++) {
                weights[i] *= share;
                weightedFactors[i] *= share;
            }
            weightAll *= share;
            reversionWeight *= share;
            flaggedWeight *= share;
            ownWeight *= share;
            seconds *= share;
            for (int k = 0; k < QUADS; k++) {
                corners[k] *= share;
            }
            return this;
        }

        /**
         * The same points after the VE of the square's corners changed from {@code old} to {@code now}: each point's
         * fuel changed by the ECU's interpolated VE ratio, taken at the part's mean corner weights. Null when that is
         * not known, so the points are dropped.
         */
        @Nullable
        Part rescaled(double[] old, double[] now) {
            double total = learnedWeight();
            double ratio = ratio(old, now);
            if (!(total > 0) || !(ratio > 0) || !Double.isFinite(ratio)) {
                return weightAll > 0 && !(total > 0) ? this : null;
            }
            Part part = new Part();
            for (int i = 0; i < weights.length; i++) {
                if (weights[i] > 0) {
                    part.add(weightedFactors[i] / weights[i] / ratio, weights[i]);
                }
            }
            part.weightAll = weightAll;
            part.reversionWeight = reversionWeight;
            part.flaggedWeight = flaggedWeight;
            part.seconds = seconds;
            part.time = time;
            part.hits = hits;
            part.ownWeight = ownWeight;
            System.arraycopy(corners, 0, part.corners, 0, QUADS);
            return part;
        }

        double learnedWeight() {
            double total = 0;
            for (double w : weights) {
                total += w;
            }
            return total;
        }

        /** The ECU's interpolated VE after over before, at the part's mean corner weights; NaN when unknown. */
        double ratio(double[] old, double[] now) {
            double before = 0;
            double after = 0;
            for (int k = 0; k < QUADS; k++) {
                before += corners[k] * old[k];
                after += corners[k] * now[k];
            }
            return cornersKnown && before > 0 ? after / before : Double.NaN;
        }

        void add(double factor, double weight) {
            int bin = bin(factor);
            reserve(bin);
            weights[bin - first] += weight;
            weightedFactors[bin - first] += weight * factor;
        }

        private void reserve(int bin) {
            if (weights.length == 0) {
                first = Math.max(0, bin - GROW / 2);
                int size = Math.min(BINS, first + GROW) - first;
                weights = new double[size];
                weightedFactors = new double[size];
                return;
            }
            int last = first + weights.length - 1;
            if (bin >= first && bin <= last) {
                return;
            }
            int newFirst = bin < first ? Math.max(0, bin - GROW) : first;
            int newLast = bin > last ? Math.min(BINS - 1, bin + GROW) : last;
            double[] w = new double[newLast - newFirst + 1];
            double[] wf = new double[w.length];
            System.arraycopy(weights, 0, w, first - newFirst, weights.length);
            System.arraycopy(weightedFactors, 0, wf, first - newFirst, weights.length);
            first = newFirst;
            weights = w;
            weightedFactors = wf;
        }

        Summary summarize() {
            int n = weights.length;
            double total = 0;
            for (double w : weights) {
                total += w;
            }
            if (!(total > 0)) {
                return timed(new Summary(Double.NaN, Double.NaN, Double.NaN, Double.NaN, 0, 0, weightAll,
                    reversionWeight, seconds, hits, ownWeight));
            }
            double[] values = new double[n];
            for (int i = 0; i < n; i++) {
                values[i] = weights[i] > 0 ? weightedFactors[i] / weights[i] : Double.NaN;
            }
            // Lower weighted median: the first value whose cumulative weight reaches half of the total.
            int middle = -1;
            double cumulative = 0;
            for (int i = 0; i < n; i++) {
                if (weights[i] > 0) {
                    cumulative += weights[i];
                    middle = i;
                    if (cumulative >= total * 0.5) {
                        break;
                    }
                }
            }
            double median = values[middle];
            // Deviations grow outwards from the median bin on both sides: merge the two sorted runs.
            int left = middle;
            int right = middle + 1;
            cumulative = 0;
            double deviation = 0;
            while (cumulative < total * 0.5) {
                while (left >= 0 && weights[left] <= 0) {
                    left--;
                }
                while (right < n && weights[right] <= 0) {
                    right++;
                }
                double leftDeviation = left >= 0 ? median - values[left] : Double.POSITIVE_INFINITY;
                double rightDeviation = right < n ? values[right] - median : Double.POSITIVE_INFINITY;
                if (leftDeviation <= rightDeviation) {
                    deviation = leftDeviation;
                    cumulative += weights[left--];
                } else {
                    deviation = rightDeviation;
                    cumulative += weights[right++];
                }
            }
            double mad = MAD_SCALE * deviation;
            double limit = OUTLIER_MAD_K * Math.max(mad, MAD_FLOOR);
            double kept = 0;
            double sum = 0;
            for (int i = 0; i < n; i++) {
                if (weights[i] > 0 && Math.abs(values[i] - median) <= limit) {
                    kept += weights[i];
                    sum += weightedFactors[i];
                }
            }
            double mean = sum / kept;
            double squares = 0;
            for (int i = 0; i < n; i++) {
                if (weights[i] > 0 && Math.abs(values[i] - median) <= limit) {
                    squares += weights[i] * (values[i] - mean) * (values[i] - mean);
                }
            }
            return timed(new Summary(mean, median, mad, Math.sqrt(squares / kept), kept, total - kept, weightAll,
                reversionWeight, seconds, hits, ownWeight));
        }

        private Summary timed(Summary summary) {
            summary.time = time;
            summary.flaggedWeight = flaggedWeight;
            return summary;
        }
    }
}
