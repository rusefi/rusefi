package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.field.ArrayIniField;
import com.rusefi.config.Field;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * What one Apply writes: for every VE table the new value of every cell, from the tune it was planned on, the
 * ECU's learned trims, the collected statistics, cell locks and the tables the user chose. Immutable once built.
 * <p>
 * Apply clears the learned trims of both banks, so each cell's trim moves into its VE (also in locked, held and
 * unchosen cells and tables): the fuel stays what it is today unless the ride data changes it, and then by at most
 * the step limit of the cell in the plan's {@link Limits}.
 * <p>
 * Until the trims are cleared, a cell's trim counts on top of the VE it was moved into, so a cell with a negative
 * trim would run lean. The VE therefore goes through the {@link #bridgeBytes in-between VE}, in every cell the larger
 * of the old and the new value ({@link #movePlan}, [tag:ve_trim_move]).
 * <p>
 * [tag:ve_trim_left_out] Unless the tuner ticks it, a large negative trim at high load ({@link #isLeftOut}) is not
 * folded in: the cell keeps at least its old VE and its trim is cleared with the rest, so it runs richer. At high
 * load such a trim is more likely the ECU taking out hot-air or warm-up enrichment than a VE that is too rich. A
 * positive trim is always folded in.
 */
final class ApplyPlan {
    /** Front and rear VE of a cell may differ by this factor before Apply warns. */
    static final double MAX_CYLINDER_RATIO = 1.30;
    /** Fewer changed cells than this get a warning. */
    static final int FEW_CELLS = 5;
    /** A trim this small is no trim. */
    static final double NO_TRIM = 1e-6;
    /** A negative trim at least this large at high load is left out unless the tuner folds it ({@link #isLeftOut}). */
    static final double LEFT_OUT_TRIM = 0.10;
    /** The firmware's largest trim that takes fuel out, as a fraction. */
    static final double FIRMWARE_REMOVE_LIMIT = 0.25;

    final List<Table> tables;
    /** The limits this plan keeps to. */
    final Limits limits;
    /** The learned trims are moved into the VE and then cleared. */
    final boolean movesTrims;
    /** Large negative high-load trims are folded into the VE too ([tag:ve_trim_left_out]). */
    final boolean foldsHighLoad;
    /** Why this plan must not be applied, or null. */
    @Nullable
    final String refusal;
    /** Cells whose new front/rear VE ratio is outside 1 / {@link #MAX_CYLINDER_RATIO} .. {@link #MAX_CYLINDER_RATIO}. */
    final int ratioCells;
    final int ratioRow;
    final int ratioCol;
    /** Second table's VE over the first's in the worst such cell. */
    final double worstRatio;

    /**
     * @param baseline the working tune the tables and statistics belong to
     * @param bankTrims per bank (index 0 is bank 1) the ECU's trims as fractions, [row][col]; null when the ECU does
     *                  not add trims to the fuel
     * @param selected per table, whether the ride data may change it
     * @param limits the step limits and the high-load start in force
     */
    ApplyPlan(ConfigurationImage baseline, List<Autotune> tunes, @Nullable double[][][] bankTrims,
                boolean[] selected, Limits limits) {
        this(baseline, tunes, bankTrims, selected, limits, false, FIRMWARE_REMOVE_LIMIT);
    }

    /**
     * @param foldHighLoad fold large negative high-load trims into the VE as well ([tag:ve_trim_left_out])
     * @param removeLimit the largest trim the ECU may take out, as a fraction: a trim there counts as large
     */
    ApplyPlan(ConfigurationImage baseline, List<Autotune> tunes, @Nullable double[][][] bankTrims,
                boolean[] selected, Limits limits, boolean foldHighLoad, double removeLimit) {
        this.limits = limits;
        this.foldsHighLoad = foldHighLoad;
        List<Table> built = new ArrayList<>();
        String problem = null;
        boolean anyTrim = false;
        boolean[] usedBanks = new boolean[bankTrims == null ? 0 : bankTrims.length];
        for (int i = 0; i < tunes.size(); i++) {
            Autotune tune = tunes.get(i);
            double[][] trims = null;
            if (bankTrims != null) {
                int bank = tune.trimBank;
                if (bank < 1 || bank > bankTrims.length) {
                    problem = tune.ve.title + " cannot take the learned trims: its fuel bank is unknown. Turn off "
                        + "Apply Correction under Long term fuel trim in Tuning, or set the cylinder's bank.";
                } else if (bankTrims[bank - 1].length != tune.ve.y.length
                        || bankTrims[bank - 1][0].length != tune.ve.x.length) {
                    problem = "The learned trim table has another size than " + tune.ve.title
                        + ", so the trims cannot be moved into it.";
                } else {
                    trims = bankTrims[bank - 1];
                    usedBanks[bank - 1] = true;
                }
            }
            Table table = new Table(baseline, tune, trims, i < selected.length && selected[i], limits, foldHighLoad,
                removeLimit);
            anyTrim |= table.anyTrim;
            built.add(table);
        }
        for (int bank = 0; bankTrims != null && problem == null && bank < bankTrims.length; bank++) {
            if (!usedBanks[bank] && hasTrim(bankTrims[bank])) {
                problem = String.format(Locale.ROOT, "Bank %d has learned trims but no VE table of its own, so they "
                    + "cannot be moved into the VE. Turn off Apply Correction under Long term fuel trim in Tuning to apply.", bank + 1);
            }
        }
        tables = Collections.unmodifiableList(built);
        movesTrims = bankTrims != null && anyTrim;
        refusal = problem;
        int count = 0;
        int worstRow = -1;
        int worstCol = -1;
        double worst = 1;
        if (tables.size() == 2 && tables.get(0).newValues.length == tables.get(1).newValues.length
                && tables.get(0).newValues[0].length == tables.get(1).newValues[0].length) {
            Table first = tables.get(0);
            Table second = tables.get(1);
            for (int row = 0; row < first.newValues.length; row++) {
                for (int col = 0; col < first.newValues[row].length; col++) {
                    double before = second.tune.ve.values[row][col] / first.tune.ve.values[row][col];
                    double after = second.newValues[row][col] / first.newValues[row][col];
                    if (Math.abs(Math.log(after)) > Math.log(MAX_CYLINDER_RATIO) && after != before) {
                        count++;
                        if (Math.abs(Math.log(after)) > Math.abs(Math.log(worst))) {
                            worst = after;
                            worstRow = row;
                            worstCol = col;
                        }
                    }
                }
            }
        }
        ratioCells = count;
        ratioRow = worstRow;
        ratioCol = worstCol;
        worstRatio = worst;
    }

    private static boolean hasTrim(double[][] trims) {
        for (double[] row : trims) {
            for (double trim : row) {
                if (Math.abs(trim) > NO_TRIM) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The ride data changes some cell of a chosen table. */
    boolean learnsAnything() {
        return learnedCells() > 0;
    }

    int learnedCells() {
        int count = 0;
        for (Table table : tables) {
            count += table.learned;
        }
        return count;
    }

    int highLoadCells() {
        int count = 0;
        for (Table table : tables) {
            count += table.highLoadLearned;
        }
        return count;
    }

    /**
     * A trim this plan leaves out of the VE unless the tuner folds it: negative, at least {@link #LEFT_OUT_TRIM} or at
     * the ECU's remove limit, in a high-load row.
     */
    static boolean isLeftOut(double trim, boolean highLoad, double removeLimit) {
        double large = Math.min(LEFT_OUT_TRIM, Double.isFinite(removeLimit) && removeLimit > 0 ? removeLimit
            : FIRMWARE_REMOVE_LIMIT);
        return highLoad && trim <= -large + 1e-6;
    }

    /** The cell's large negative high-load trim is cleared without being folded in ([tag:ve_trim_left_out]). */
    boolean leavesOut(int table, int row, int col) {
        return tables.get(table).leftOutCells[row][col];
    }

    /** Cells whose large negative high-load trim is cleared without being folded in ([tag:ve_trim_left_out]). */
    int leftOutCells() {
        int count = 0;
        for (Table table : tables) {
            count += table.leftOut;
        }
        return count;
    }

    /**
     * Where the left-out cells are and the largest of their trims, such as "75-100 kPa, 1500-6500 rpm; largest -23 %
     * in the front table at 5000 rpm / 100 kPa (that cell gets 30 % more fuel)"; null when none is left out.
     */
    @Nullable
    String leftOutWhere() {
        Table worst = null;
        double lowLoad = Double.POSITIVE_INFINITY;
        double highLoad = Double.NEGATIVE_INFINITY;
        double lowRpm = Double.POSITIVE_INFINITY;
        double highRpm = Double.NEGATIVE_INFINITY;
        for (Table table : tables) {
            if (table.leftOut == 0) {
                continue;
            }
            Autotune tune = table.tune;
            lowLoad = Math.min(lowLoad, tune.ve.y[table.leftRows[0]]);
            highLoad = Math.max(highLoad, tune.ve.y[table.leftRows[1]]);
            lowRpm = Math.min(lowRpm, tune.ve.x[table.leftCols[0]]);
            highRpm = Math.max(highRpm, tune.ve.x[table.leftCols[1]]);
            if (worst == null || table.worstTrim < worst.worstTrim) {
                worst = table;
            }
        }
        if (worst == null) {
            return null;
        }
        Autotune tune = worst.tune;
        String unit = tune.loadUnit.isEmpty() ? "" : " " + tune.loadUnit;
        return range(lowLoad, highLoad, tune.ve.yRatio) + unit + ", " + range(lowRpm, highRpm, 1) + " rpm; largest "
            + Limits.number(Math.round(worst.worstTrim * 1000) / 10.0) + " % in " + tableName(tune) + " at "
            + Limits.number(tune.ve.x[worst.worstCell[1]]) + " rpm / "
            + Limits.number(tune.ve.y[worst.worstCell[0]], tune.ve.yRatio) + unit + " (that cell gets "
            + Limits.number(Math.round(worst.worstGain * 10) / 10.0) + " % more fuel)";
    }

    /** "the rear table" for a cylinder's table, else the table's title. */
    private static String tableName(Autotune tune) {
        String lower = tune.ve.title.toLowerCase(Locale.ROOT);
        return lower.contains("rear") ? "the rear table" : lower.contains("front") ? "the front table" : tune.ve.title;
    }

    /** The most negative left-out trim, as a fraction; 0 when none is left out. */
    double leftOutWorstTrim() {
        double worst = 0;
        for (Table table : tables) {
            if (table.leftOut > 0) {
                worst = Math.min(worst, table.worstTrim);
            }
        }
        return worst;
    }

    private static String range(double low, double high, double ratio) {
        String from = Limits.number(low, ratio);
        String to = Limits.number(high, ratio);
        return from.equals(to) ? from : from + "-" + to;
    }

    /** The most fuel a left-out cell gains against today, in percent. */
    double leftOutGainPercent() {
        double most = 0;
        for (Table table : tables) {
            most = Math.max(most, table.leftOutGain);
        }
        return most;
    }

    int trimBoundedCells() {
        int count = 0;
        for (Table table : tables) {
            count += table.trimBounded;
        }
        return count;
    }

    /** Writes the new VE of every table. */
    void write(ConfigurationImage image) {
        for (Table table : tables) {
            table.copy(table.newBytes, image);
        }
    }

    /**
     * The move of the learned trims ([tag:ve_trim_move]): the old, in-between and new VE tables.
     * @param trims the trims this plan moved, per bank
     */
    TrimMove.Plan movePlan(double[][][] trims) {
        int[] offsets = new int[tables.size()];
        int[] cellSizes = new int[tables.size()];
        for (int i = 0; i < tables.size(); i++) {
            offsets[i] = tables.get(i).tune.ve.field.getOffset();
            cellSizes[i] = tables.get(i).cellSize();
        }
        return new TrimMove.Plan(oldBytes(), bridgeBytes(), newBytes(), trims, offsets, cellSizes);
    }

    /** The image holds exactly the planned VE tables. */
    boolean holdsNew(@Nullable ConfigurationImage image) {
        return image != null && Arrays.deepEquals(veBytes(image), newBytes());
    }

    /** The plan changes at least one stored VE value. */
    boolean changesVe() {
        return !Arrays.deepEquals(newBytes(), oldBytes());
    }

    /** Of the cells this plan changes, more than half hold their old value in the image, as after an Undo. */
    boolean mostlyOld(@Nullable ConfigurationImage image) {
        byte[][] ve = veBytes(image);
        if (ve == null) {
            return false;
        }
        int changed = 0;
        int old = 0;
        for (int i = 0; i < tables.size(); i++) {
            Table table = tables.get(i);
            int size = table.cellSize();
            for (int at = 0; at < table.oldBytes.length; at += size) {
                if (!sameCell(table.oldBytes, table.newBytes, at, size)) {
                    changed++;
                    old += sameCell(ve[i], table.oldBytes, at, size) ? 1 : 0;
                }
            }
        }
        return old * 2 > changed;
    }

    private static boolean sameCell(byte[] a, byte[] b, int at, int size) {
        for (int i = at; i < at + size; i++) {
            if (a[i] != b[i]) {
                return false;
            }
        }
        return true;
    }

    /** The stored bytes of every VE table in the image; null for a missing image. */
    @Nullable
    byte[][] veBytes(@Nullable ConfigurationImage image) {
        if (image == null) {
            return null;
        }
        byte[][] bytes = new byte[tables.size()][];
        for (int i = 0; i < tables.size(); i++) {
            ArrayIniField field = tables.get(i).tune.ve.field;
            if (image.getSize() < field.getOffset() + field.getSize()) {
                return null;
            }
            bytes[i] = image.getRange(field.getOffset(), field.getSize());
        }
        return bytes;
    }

    /** The stored bytes of every VE table after this plan, in {@link #veBytes} order. */
    byte[][] newBytes() {
        byte[][] bytes = new byte[tables.size()][];
        for (int i = 0; i < tables.size(); i++) {
            bytes[i] = tables.get(i).newBytes;
        }
        return bytes;
    }

    /** The stored bytes of every in-between VE table, in {@link #veBytes} order. */
    byte[][] bridgeBytes() {
        byte[][] bytes = new byte[tables.size()][];
        for (int i = 0; i < tables.size(); i++) {
            bytes[i] = tables.get(i).bridgeBytes;
        }
        return bytes;
    }

    /** The stored bytes of every VE table before this plan, in {@link #veBytes} order. */
    byte[][] oldBytes() {
        byte[][] bytes = new byte[tables.size()][];
        for (int i = 0; i < tables.size(); i++) {
            bytes[i] = tables.get(i).oldBytes;
        }
        return bytes;
    }

    /** One VE table's part of the plan. */
    static final class Table {
        final Autotune tune;
        final boolean selected;
        /** Per cell what the table offers with the trims of this plan. */
        final CellProposal[][] cells;
        final double[][] newValues;
        private final byte[] oldBytes;
        private final byte[] newBytes;
        /** In every cell the larger of the old and the new value. */
        private final byte[] bridgeBytes;
        /** Cells the ride data changes, and the smallest and largest such fuel change in percent. */
        final int learned;
        final double minPercent;
        final double maxPercent;
        /** Changed cells that got less than measured: a step limit or the table's minimum or maximum. */
        final int limited;
        final int highLoadLearned;
        /** Cells whose stored value changes only by taking their trim. */
        final int trimMoved;
        final int trimBounded;
        /**
         * Cells left out of the fold ([tag:ve_trim_left_out]), and the most fuel one of them gains over today with
         * the value it is written, in percent.
         */
        final int leftOut;
        final double leftOutGain;
        /** The cells left out of the fold. */
        private final boolean[][] leftOutCells;
        /** The first and last row and column holding a left-out cell. */
        final int[] leftRows = {-1, -1};
        final int[] leftCols = {-1, -1};
        /** The most negative left-out trim, its cell {row, col} and that cell's fuel gain in percent. */
        double worstTrim;
        final int[] worstCell = {-1, -1};
        double worstGain;
        private final boolean anyTrim;
        /**
         * [tag:ve_flagged_fuel_excess] Per cell this plan writes an addition from flagged readings into
         * ({@link Autotune#leanAddition}): {row, col, the fuel before as a VE (its trim-only VE), the VE written, what
         * the clean data would have written if it adds fuel or NaN}.
         */
        private final List<double[]> leanAdditions = new ArrayList<>();
        /**
         * [tag:ve_flagged_fuel_excess] Per cell whose data this plan takes fuel out of: {row, col, the fuel before
         * as a VE (its trim-only VE), the VE written}.
         */
        private final List<double[]> removals = new ArrayList<>();

        Table(ConfigurationImage baseline, Autotune tune, @Nullable double[][] trims, boolean selected,
              Limits limits, boolean foldHighLoad, double removeLimit) {
            this.tune = tune;
            this.selected = selected;
            int rows = tune.ve.y.length;
            int cols = tune.ve.x.length;
            cells = new CellProposal[rows][cols];
            leftOutCells = new boolean[rows][cols];
            newValues = new double[rows][cols];
            ConfigurationImage image = baseline.clone();
            ConfigurationImage bridge = baseline.clone();
            ArrayIniField field = tune.ve.field;
            oldBytes = image.getRange(field.getOffset(), field.getSize());
            int learnedCount = 0;
            int limitedCount = 0;
            int highLoad = 0;
            int moved = 0;
            int bounded = 0;
            int left = 0;
            double gain = 0;
            boolean[] highLoadRows = tune.highLoadRows(limits);
            boolean trimmed = false;
            double low = Double.POSITIVE_INFINITY;
            double high = Double.NEGATIVE_INFINITY;
            for (int row = 0; row < rows; row++) {
                for (int col = 0; col < cols; col++) {
                    double trim = trims == null ? 0 : trims[row][col];
                    trimmed |= Math.abs(trim) > NO_TRIM;
                    // [tag:ve_removal_waits_for_since_write] A removal that waits while live tuning runs waits here.
                    CellProposal cell = tune.heldForReadingsSinceWrite(row, col,
                        tune.proposal(row, col, trim, tune.isLocked(row, col), true, limits), limits);
                    cells[row][col] = cell;
                    boolean learns = selected && cell.learned();
                    double value = learns ? cell.newVe : cell.trimOnlyVe;
                    boolean keptOld = false;
                    if (!foldHighLoad && isLeftOut(trim, highLoadRows[row], removeLimit)) {
                        // The trim is cleared, not folded: the cell keeps at least its VE and runs richer.
                        if (value < cell.oldVe) {
                            value = cell.oldVe;
                            keptOld = true;
                        }
                        left++;
                        leftOutCells[row][col] = true;
                        double cellGain = (value / (cell.oldVe * (1 + trim)) - 1) * 100;
                        gain = Math.max(gain, cellGain);
                        leftRows[0] = leftRows[0] < 0 ? row : Math.min(leftRows[0], row);
                        leftRows[1] = Math.max(leftRows[1], row);
                        leftCols[0] = leftCols[0] < 0 ? col : Math.min(leftCols[0], col);
                        leftCols[1] = Math.max(leftCols[1], col);
                        if (worstCell[0] < 0 || trim < worstTrim) {
                            worstTrim = trim;
                            worstCell[0] = row;
                            worstCell[1] = col;
                            worstGain = cellGain;
                        }
                    }
                    newValues[row][col] = value;
                    if (learns && !keptOld && value > cell.trimOnlyVe) {
                        noteLeanAddition(row, col, trim, cell, value, limits,
                            !foldHighLoad && isLeftOut(trim, highLoadRows[row], removeLimit));
                    } else if (learns && value < cell.trimOnlyVe) {
                        removals.add(new double[]{row, col, cell.trimOnlyVe, value});
                    }
                    // A left-out cell set back to its old VE takes none of its data: not in the applied range.
                    if (learns && !keptOld) {
                        learnedCount++;
                        low = Math.min(low, cell.offeredPercent);
                        high = Math.max(high, cell.offeredPercent);
                        if (cell.status == CellProposal.Status.LIMITED) {
                            limitedCount++;
                        }
                        if (tune.highLoadRows(limits)[row]) {
                            highLoad++;
                        }
                    } else if (!keptOld && cell.trimOnlyVe != cell.oldVe) {
                        moved++;
                    }
                    if (cell.trimBounded) {
                        bounded++;
                    }
                    if (value != cell.oldVe) {
                        set(image, field, row, col, value);
                    }
                    if (value > cell.oldVe) {
                        set(bridge, field, row, col, value);
                    }
                }
            }
            newBytes = image.getRange(field.getOffset(), field.getSize());
            bridgeBytes = bridge.getRange(field.getOffset(), field.getSize());
            learned = learnedCount;
            minPercent = learnedCount == 0 ? 0 : low;
            maxPercent = learnedCount == 0 ? 0 : high;
            limited = limitedCount;
            highLoadLearned = highLoad;
            trimMoved = moved;
            trimBounded = bounded;
            leftOut = left;
            leftOutGain = gain;
            anyTrim = trimmed;
        }

        /**
         * Notes the cell when its value is the addition from flagged readings, with what the clean data would have
         * written instead: in a left-out cell ([tag:ve_trim_left_out]) at least its old VE.
         */
        private void noteLeanAddition(int row, int col, double trim, CellProposal cell, double value, Limits limits,
                                      boolean leftOut) {
            boolean lock = tune.isLocked(row, col);
            CellProposal lean = tune.leanAddition(row, col, trim, lock, true, limits);
            if (lean == null || lean.newVe != cell.newVe) {
                return;
            }
            CellProposal clean = tune.cleanProposal(row, col, trim, lock, true, limits);
            double cleanVe = Autotune.addsFuel(clean) ? clean.newVe : Double.NaN;
            if (leftOut) {
                cleanVe = Double.isNaN(cleanVe) ? cell.oldVe : Math.max(cleanVe, cell.oldVe);
            }
            leanAdditions.add(new double[]{row, col, cell.trimOnlyVe, value, cleanVe});
        }

        /**
         * [tag:ve_flagged_fuel_excess] Records in {@code into}, this table read again once the plan was applied, the
         * fuel the plan's additions from flagged readings added, and the fuel its removals took out, as a live write of
         * them does.
         */
        void recordFlaggedFuel(Autotune into) {
            for (double[] lean : leanAdditions) {
                into.flaggedFuelSent((int) lean[0], (int) lean[1], lean[2], lean[3], lean[4]);
            }
            for (double[] removal : removals) {
                into.flaggedFuelTakenOut((int) removal[0], (int) removal[1], removal[2], removal[3]);
            }
        }

        private static void set(ConfigurationImage image, ArrayIniField field, int row, int col, double value) {
            ConfigurationImage.setScalarValue(image.getByteBuffer(field.getOffset(row, col),
                field.getType().getStorageSize()), field.getType(), Double.toString(value), Field.NO_BIT_OFFSET,
                field.getMultiplier(), 0);
        }

        private void copy(byte[] bytes, ConfigurationImage image) {
            System.arraycopy(bytes, 0, image.getContent(), tune.ve.field.getOffset(), bytes.length);
        }

        private int cellSize() {
            return tune.ve.field.getType().getStorageSize();
        }
    }
}
