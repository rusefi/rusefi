package com.rusefi.autotune;

import java.util.Properties;
import org.jetbrains.annotations.Nullable;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;

/**
 * What the console must remember about learned trims that were moved into the VE and cleared in the ECU's RAM while its
 * flash may still hold them: they come back at the next key cycle, on top of a VE that already contains them. Saved
 * with the console's preferences, so that a console restart does not forget it; one record, bounded in size.
 * <p>
 * The trims belong to {@link #trimFreeVe}, the VE from before they were moved; {@link #movedVe} is the VE they were
 * moved into. A VE burned since contains them when it comes from the moved VE (in most cells the move changed, near
 * the moved value: {@link #derivedFrom}) and no cell the in-between VE raises is back at its trim-free value
 * ({@link #burned}, kept as digests). The in-between VE written before the trims are cleared ({@link #bridgeVe}) holds the positive
 * ones, so it and VEs that come from it the same way count as containing them. A trim-free VE edited by hand does not.
 * VE Autotune's own later writes on top of a VE that holds them are followed exactly ({@link #wrote}), however far
 * live tuning or an Apply moves the cells.
 * The record is also the move itself ([tag:ve_trim_move]): while {@link #moving}, Start or Apply finishes it with the
 * same plan. On a connection, after a Burn and on Start or Apply the ECU's VE and trims decide ({@link #check}), for
 * this console run and after a restart alike.
 */
final class TrimDebt {
    static final String NODE = "ltft_debt";
    /** Burned VEs remembered; older ones are dropped. */
    static final int MAX_BURNED = 8;
    /** Trim sets of earlier moves carried over; older ones are dropped. */
    static final int MAX_EARLIER = 3;
    private static final String VERSION = "2";

    /** What the ECU's VE and trims say. */
    enum Check {
        /** A move began and did not finish: Start or Apply finishes it. */
        UNFINISHED,
        /** The trims cannot be recognised as the old ones ({@link TrimMove#stored}): nothing is cleared. */
        NOT_BACK,
        /** The trim-free VE with the trims cleared (an Undo, or an early save): Start or Apply writes the moved VE. */
        LOST,
        /** The old trims on the VE they belong to: fuel is as before they were moved. */
        BELONG,
        /** The old trims, or those of an earlier move, came back on a burned VE that already contains them. */
        CLEAR,
        /** Old trims on a VE edited from the trim-free one, and none that contains them burned: nothing is owed. */
        NEVER_BURNED,
        /** The old trims on a VE the console does not know: it cannot tell whether they count twice. */
        UNKNOWN
    }

    /** The firmware and VE table layout ({offset, size} per table) of the ECU, stamped when saved; null before. */
    @Nullable
    private String signature;
    @Nullable
    private int[][] tables;
    final byte[][] trimFreeVe;
    /** The VE of the Apply or live Start that moved the trims into it, in {@link #trimFreeVe} order. */
    final byte[][] movedVe;
    /** The in-between VE of that Apply or Start: in every cell the larger of the trim-free and the moved value. */
    final byte[][] bridgeVe;
    /** The trims the ECU's flash holds as far as the console knows, per bank, as fractions. */
    final double[][][] flashTrims;
    /**
     * Trims earlier moves put into the VE {@link #trimFreeVe} comes from, newest first, which the ECU's flash may still
     * hold: the save of their clear is not proven to have landed.
     */
    private final List<double[][][]> earlierTrims = new ArrayList<>();
    private final List<String> burned = new ArrayList<>();
    /**
     * The newest VE that VE Autotune itself wrote on top of one that holds the trims ({@link #wrote}), in
     * {@link #trimFreeVe} order; null before.
     */
    @Nullable
    private byte[][] writtenVe;
    /** The ECU took the command to save the cleared trims after a VE that contains them was burned. */
    boolean saved;
    /** The move began and has not reached DONE. */
    boolean moving;

    /** @param bridgeVe the in-between VE, or null when it is the moved one */
    TrimDebt(byte[][] trimFreeVe, double[][][] flashTrims, byte[][] movedVe, @Nullable byte[][] bridgeVe) {
        this.trimFreeVe = trimFreeVe;
        this.flashTrims = flashTrims;
        this.movedVe = movedVe;
        this.bridgeVe = bridgeVe != null ? bridgeVe : movedVe;
    }

    /**
     * The record of a new move. It replaces {@code earlier}; when the VE it starts from contains the earlier move's
     * trims, those may still be in flash, so they are carried over with the ones the earlier record carries: their
     * return counts twice there as well. When the new move starts from the same VE (that move stopped before a write),
     * only the ones the earlier record carries are.
     */
    static TrimDebt next(@Nullable TrimDebt earlier, byte[][] trimFreeVe, double[][][] flashTrims, byte[][] movedVe,
            @Nullable byte[][] bridgeVe) {
        TrimDebt debt = new TrimDebt(trimFreeVe, flashTrims, movedVe, bridgeVe);
        boolean holds = earlier != null && earlier.holdsTrims(trimFreeVe);
        if (holds) {
            debt.earlierTrims.add(earlier.flashTrims);
        }
        if (holds || earlier != null && Arrays.deepEquals(trimFreeVe, earlier.trimFreeVe)) {
            debt.earlierTrims.addAll(earlier.earlierTrims);
        }
        while (debt.earlierTrims.size() > MAX_EARLIER) {
            debt.earlierTrims.remove(debt.earlierTrims.size() - 1);
        }
        return debt;
    }

    List<String> burned() {
        return Collections.unmodifiableList(burned);
    }

    /**
     * A VE was burned; it is remembered when it contains the trims ({@link #holdsTrims}) in every cell the in-between
     * VE raises. A cell there still at its trim-free value (an upload that landed in part) would lose its positive trim
     * when the trims are cleared; in the VE VE Autotune last wrote ({@link #wrote}), which landed whole, such a cell is
     * the value it chose with the trims cleared. Any other VE burned replaces the remembered ones in flash, so they are
     * forgotten.
     */
    void burned(byte[][] ve) {
        if (!holdsTrims(ve)) {
            burned.clear();
            return;
        }
        boolean written = writtenVe != null && Arrays.deepEquals(ve, writtenVe);
        for (int table = 0; table < ve.length && !written; table++) {
            int size = cellSize(table);
            for (int at = 0; at + size <= ve[table].length; at += size) {
                long free = value(trimFreeVe[table], at, size);
                if (value(bridgeVe[table], at, size) != free && value(ve[table], at, size) == free) {
                    burned.clear();
                    return;
                }
            }
        }
        String digest = digest(ve);
        burned.remove(digest);
        burned.add(digest);
        while (burned.size() > MAX_BURNED) {
            burned.remove(0);
        }
    }

    /**
     * VE Autotune's own confirmed write outside a move (live tuning, an Apply without trims, Restore of the starting
     * VE) turned {@code before} into {@code after}: when {@code before} holds the trims, so does {@code after}, however
     * far the write moved the cells. The trim-free VE never does.
     */
    void wrote(byte[][] before, byte[][] after) {
        if (!moving && holdsTrims(before) && !Arrays.deepEquals(after, trimFreeVe) && fits(after)) {
            writtenVe = copy(after);
        }
    }

    @Nullable
    byte[][] writtenVe() {
        return writtenVe;
    }

    /** The VE has the trim-free VE's layout. */
    private boolean fits(byte[][] ve) {
        if (ve.length != trimFreeVe.length) {
            return false;
        }
        for (int table = 0; table < ve.length; table++) {
            if (ve[table].length != trimFreeVe[table].length) {
                return false;
            }
        }
        return true;
    }

    private static byte[][] copy(byte[][] ve) {
        byte[][] copy = new byte[ve.length][];
        for (int table = 0; table < ve.length; table++) {
            copy[table] = ve[table].clone();
        }
        return copy;
    }

    /** A burned VE that contains the trims. */
    boolean containsTrims(byte[][] ve) {
        return burned.contains(digest(ve));
    }

    /**
     * The VE comes from the moved VE or the in-between one, not from the trim-free one: it holds trims. Later changes of
     * the moved cells keep it so; a hand edit of the trim-free VE does not. When no cell goes up, the in-between VE is
     * the trim-free one, which does not hold them. The VE VE Autotune last wrote on top of one that holds them
     * ({@link #wrote}) holds them too, and so does one that comes from it the same way.
     */
    boolean holdsTrims(byte[][] ve) {
        return derivedFrom(ve, movedVe) || !Arrays.deepEquals(bridgeVe, trimFreeVe) && Arrays.deepEquals(ve, bridgeVe)
            || derivedFrom(ve, bridgeVe)
            || writtenVe != null && (Arrays.deepEquals(ve, writtenVe) || derivedFrom(ve, writtenVe));
    }

    /**
     * In most cells where {@code source} differs from the trim-free VE, the VE is closer to the source value than to the
     * trim-free one and within twice the move from the source value: the moved value, or one live tuning or a hand edit
     * changed since. A VE from before the move, or another tune, is not, unless it fuels like the source there.
     */
    private boolean derivedFrom(byte[][] ve, byte[][] source) {
        int[] cells = cells(ve, source);
        return cells[2] * 2 > cells[0];
    }

    /** At least half of the cells the moved and the in-between VE change still hold their trim-free value. */
    private boolean fromTrimFree(byte[][] ve) {
        int[] moved = cells(ve, movedVe);
        int[] bridge = cells(ve, bridgeVe);
        return !Arrays.deepEquals(ve, bridgeVe) && moved[1] * 2 >= moved[0] && bridge[1] * 2 >= bridge[0];
    }

    /**
     * {cells where {@code source} differs from the trim-free VE, of them those where {@code ve} holds the trim-free
     * value, those where it comes from the source ({@link #derivedFrom})}; all zero when the layouts differ.
     */
    private int[] cells(byte[][] ve, byte[][] source) {
        int[] cells = new int[3];
        if (ve.length != trimFreeVe.length || ve.length != source.length) {
            return cells;
        }
        for (int table = 0; table < ve.length; table++) {
            if (ve[table].length != trimFreeVe[table].length || ve[table].length != source[table].length) {
                return new int[3];
            }
            int size = cellSize(table);
            for (int at = 0; at + size <= ve[table].length; at += size) {
                long free = value(trimFreeVe[table], at, size);
                long moved = value(source[table], at, size);
                long now = value(ve[table], at, size);
                if (moved != free) {
                    cells[0]++;
                    if (now == free) {
                        cells[1]++;
                    } else if (Math.abs(now - moved) < Math.abs(now - free)
                            && Math.abs(now - moved) <= 2 * Math.abs(moved - free)) {
                        cells[2]++;
                    }
                }
            }
        }
        return cells;
    }

    /** Bytes per VE cell: the trims have the VE tables' shape ({@link ApplyPlan} refuses others), else 1. */
    private int cellSize(int table) {
        int count = flashTrims[0].length * flashTrims[0][0].length;
        int bytes = trimFreeVe[table].length;
        return count > 0 && bytes >= count && bytes % count == 0 ? bytes / count : 1;
    }

    /** A cell as the ECU stores it: unsigned, little endian; for a positive float the bits order like the values. */
    private static long value(byte[] table, int at, int size) {
        long value = 0;
        for (int i = size - 1; i >= 0; i--) {
            value = value << 8 | table[at + i] & 0xFF;
        }
        return value;
    }

    /**
     * The VE is one this record knows: the trim-free one, the moved one, the in-between one, the one VE Autotune
     * last wrote ({@link #wrote}) or a burned one that contains the trims.
     */
    boolean knows(byte[][] ve) {
        return Arrays.deepEquals(ve, trimFreeVe) || Arrays.deepEquals(ve, movedVe) || Arrays.deepEquals(ve, bridgeVe)
            || writtenVe != null && Arrays.deepEquals(ve, writtenVe) || containsTrims(ve);
    }

    /**
     * @param ve the VE tables the ECU's RAM holds, in {@link #tables} order
     * @param trims the trims the ECU holds now, proven loaded
     */
    Check check(byte[][] ve, double[][][] trims) {
        // A power-up loads the last save, which may lag the trims read when they were moved.
        boolean back = TrimMove.stored(flashTrims, trims);
        boolean trimFree = Arrays.deepEquals(ve, trimFreeVe);
        if (back && containsTrims(ve)) {
            // A key cycle on a burned VE that contains them counts them twice, finished move or not.
            return Check.CLEAR;
        }
        boolean earlierBack = earlierTrims.stream().anyMatch(earlier -> TrimMove.stored(earlier, trims));
        if (!back && earlierBack) {
            // Every VE this record knows comes from one that contains the earlier trims, but only a burned one that
            // contains its own holds them in every cell they raise, and is in flash, where the cleared trims are saved.
            return containsTrims(ve) ? Check.CLEAR : Check.UNKNOWN;
        }
        // [tag:ve_trim_move] Resumed only where the move's decision goes on: trims moved or strictly cleared.
        TrimMove.Trims move = TrimMove.trims(flashTrims, trims, true);
        if (moving && (move == TrimMove.Trims.CLEAR || move == TrimMove.Trims.MOVED && !trimFree)) {
            return Check.UNFINISHED;
        }
        if (move == TrimMove.Trims.CLEAR && trimFree && !Arrays.deepEquals(ve, movedVe)
                && !TrimMove.nearZero(flashTrims)) {
            return Check.LOST;
        }
        if (!back) {
            return Check.NOT_BACK;
        }
        if (earlierBack) {
            // This move was made with earlier trims back on a VE that contains them: they do not belong there.
            return containsTrims(ve) ? Check.CLEAR : Check.UNKNOWN;
        }
        if (trimFree) {
            return Check.BELONG;
        }
        return burned.isEmpty() && fromTrimFree(ve) ? Check.NEVER_BURNED : Check.UNKNOWN;
    }

    /** After a check: trims that belong to the VE end a move; the record goes unless it carries earlier trims. */
    boolean settled(Check check) {
        if (check != Check.BELONG && check != Check.NEVER_BURNED) {
            return false;
        }
        moving = false;
        return earlierTrims.isEmpty();
    }

    /** Start or Apply finishes this move, or writes its VE again after it was undone. */
    static boolean resumes(Check check) {
        return check == Check.UNFINISHED || check == Check.LOST;
    }

    /** After a Burn of this VE, with the trims in the ECU's RAM known cleared, the ECU saves them. */
    boolean savesAfterBurn(byte[][] ve) {
        return !moving && holdsTrims(ve);
    }

    /** The move as the sequence runs it. */
    TrimMove.Plan plan(int[] offsets, int[] cellSizes) {
        return new TrimMove.Plan(trimFreeVe, bridgeVe, movedVe, flashTrims, offsets, cellSizes);
    }

    /** The record is about an ECU with this firmware and these VE tables. */
    boolean fits(@Nullable String signature, int[][] tables) {
        return this.signature != null && this.signature.equals(signature) && Arrays.deepEquals(this.tables, tables);
    }

    static String digest(byte[][] ve) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            for (byte[] table : ve) {
                sha.update(ByteBuffer.allocate(4).putInt(table.length).array());
                sha.update(table);
            }
            StringBuilder text = new StringBuilder();
            for (byte b : sha.digest()) {
                text.append(String.format("%02x", b & 0xFF));
            }
            return text.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Saves the record for the ECU with this firmware and VE table layout. */
    void save(Properties node, String signature, int[][] tables) {
        this.signature = signature;
        this.tables = tables;
        node.clear();
        node.setProperty("version", VERSION);
        node.setProperty("signature", signature);
        StringBuilder layout = new StringBuilder();
        int size = 0;
        for (int[] table : tables) {
            layout.append(layout.length() == 0 ? "" : ",").append(table[0]).append(':').append(table[1]);
            size += table[1];
        }
        node.setProperty("tables", layout.toString());
        node.setProperty("trim_free_ve", encode(trimFreeVe, size));
        node.setProperty("moved_ve", encode(movedVe, size));
        node.setProperty("bridge_ve", encode(bridgeVe, size));
        if (writtenVe != null) {
            node.setProperty("written_ve", encode(writtenVe, size));
        }
        int banks = flashTrims.length;
        int rows = flashTrims[0].length;
        int cols = flashTrims[0][0].length;
        node.setProperty("trims_shape", banks + "x" + rows + "x" + cols);
        node.setProperty("flash_trims", encode(flashTrims, banks * rows * cols));
        if (!earlierTrims.isEmpty()) {
            List<String> sets = new ArrayList<>();
            for (double[][][] earlier : earlierTrims) {
                sets.add(encode(earlier, banks * rows * cols));
            }
            node.setProperty("earlier_trims", String.join(",", sets));
        }
        node.setProperty("burned", String.join(",", burned));
        node.setProperty("saved", Boolean.toString(saved));
        node.setProperty("moving", Boolean.toString(moving));
    }

    private static String encode(double[][][] trims, int count) {
        ByteBuffer buffer = ByteBuffer.allocate(count * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (double[][] bank : trims) {
            for (double[] row : bank) {
                for (double trim : row) {
                    buffer.putFloat((float) trim);
                }
            }
        }
        return Base64.getEncoder().encodeToString(buffer.array());
    }

    /** The trims of an encoded set, or null when it does not fit the shape or a trim is not plausible. */
    @Nullable
    private static double[][][] decode(String text, int banks, int rows, int cols) {
        byte[] raw = Base64.getDecoder().decode(text.getBytes(StandardCharsets.US_ASCII));
        if (banks <= 0 || rows <= 0 || cols <= 0
                || raw.length != Math.multiplyExact(Math.multiplyExact(banks, rows), Math.multiplyExact(cols, 4))) {
            return null;
        }
        ByteBuffer buffer = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        double[][][] trims = new double[banks][rows][cols];
        for (double[][] bank : trims) {
            for (double[] row : bank) {
                for (int col = 0; col < cols; col++) {
                    row[col] = buffer.getFloat();
                    if (!(Math.abs(row[col]) <= LtftTrims.MAX_TRIM)) {
                        return null;
                    }
                }
            }
        }
        return trims;
    }

    private static String encode(byte[][] tables, int size) {
        ByteBuffer ve = ByteBuffer.allocate(size);
        for (byte[] table : tables) {
            ve.put(table);
        }
        return Base64.getEncoder().encodeToString(ve.array());
    }

    /** The tables of an encoded VE, or null when it does not fit the layout. */
    @Nullable
    private static byte[][] decode(String text, int[][] tables, int size) {
        byte[] ve = Base64.getDecoder().decode(text.getBytes(StandardCharsets.US_ASCII));
        if (ve.length != size) {
            return null;
        }
        byte[][] result = new byte[tables.length][];
        int at = 0;
        for (int i = 0; i < tables.length; i++) {
            result[i] = Arrays.copyOfRange(ve, at, at + tables[i][1]);
            at += tables[i][1];
        }
        return result;
    }

    static void clear(Properties node) {
        node.clear();
    }

    /** True when the node holds something that {@link #load} cannot read. */
    static boolean damaged(Properties node) {
        return !node.isEmpty() && load(node) == null;
    }

    /** The saved record, or null when there is none or it cannot be read. */
    @Nullable
    static TrimDebt load(Properties node) {
        try {
            if (!VERSION.equals(node.getProperty("version", null))) {
                return null;
            }
            String signature = node.getProperty("signature", null);
            if (signature == null) {
                return null;
            }
            String[] parts = node.getProperty("tables").split(",");
            int[][] tables = new int[parts.length][];
            int size = 0;
            for (int i = 0; i < parts.length; i++) {
                String[] pair = parts[i].split(":");
                tables[i] = new int[]{Integer.parseInt(pair[0]), Integer.parseInt(pair[1])};
                if (tables[i][0] < 0 || tables[i][1] <= 0) {
                    return null;
                }
                size += tables[i][1];
            }
            byte[][] trimFree = decode(node.getProperty("trim_free_ve"), tables, size);
            byte[][] moved = decode(node.getProperty("moved_ve"), tables, size);
            String bridgeText = node.getProperty("bridge_ve", null);
            byte[][] bridge = bridgeText == null ? null : decode(bridgeText, tables, size);
            if (trimFree == null || moved == null || bridgeText != null && bridge == null) {
                return null;
            }
            String[] shape = node.getProperty("trims_shape").split("x");
            int banks = Integer.parseInt(shape[0]);
            int rows = Integer.parseInt(shape[1]);
            int cols = Integer.parseInt(shape[2]);
            double[][][] trims = decode(node.getProperty("flash_trims"), banks, rows, cols);
            if (trims == null) {
                return null;
            }
            TrimDebt debt = new TrimDebt(trimFree, trims, moved, bridge);
            String writtenText = node.getProperty("written_ve", null);
            if (writtenText != null) {
                debt.writtenVe = decode(writtenText, tables, size);
                if (debt.writtenVe == null) {
                    return null;
                }
            }
            String earlierText = node.getProperty("earlier_trims", null);
            for (String set : earlierText == null ? new String[0] : earlierText.split(",")) {
                double[][][] earlier = decode(set, banks, rows, cols);
                if (earlier == null || debt.earlierTrims.size() == MAX_EARLIER) {
                    return null;
                }
                debt.earlierTrims.add(earlier);
            }
            debt.signature = signature;
            debt.tables = tables;
            String burned = node.getProperty("burned");
            for (String digest : burned.isEmpty() ? new String[0] : burned.split(",")) {
                if (!digest.matches("[0-9a-f]{64}")) {
                    return null;
                }
                debt.burned.add(digest);
            }
            while (debt.burned.size() > MAX_BURNED) {
                debt.burned.remove(0);
            }
            debt.saved = Boolean.parseBoolean(node.getProperty("saved"));
            debt.moving = Boolean.parseBoolean(node.getProperty("moving"));
            return debt;
        } catch (RuntimeException e) {
            return null;
        }
    }
}
