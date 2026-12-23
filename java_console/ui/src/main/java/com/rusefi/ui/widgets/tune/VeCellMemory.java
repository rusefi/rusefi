package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.IniField;
import com.rusefi.core.preferences.storage.Node;
import org.jetbrains.annotations.Nullable;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * [tag:ve_cell_marks] The touched marks VE Autotune keeps between sessions, display only: which cells it changed (a live
 * write, or an Apply that landed) and still hold the value it wrote, with the time of that write. Done is this
 * session's own judgement of its data and is not kept here. Nothing it holds changes what is learned, decided, limited
 * or written.
 * <p>
 * One set per ECU and VE field, saved in a child of the feature's settings node ({@link #NODE}): the ECU is known by a
 * one-way hash of its MCU unique id, else of the tune's VIN, else all ECUs without either share one set
 * ({@link #identity}). A cell's mark holds only while the cell's VE equals the value stored with it, so any change
 * outside the tool (an edit in Tuning, another tune, Undo, Restore starting VE, a power cycle back to a burned VE)
 * drops it; a change of the table's axes or size drops the table's marks. At most {@link #MAX_ECUS} ECUs are kept;
 * the set used least recently goes first. A stored set that cannot be read is ignored.
 */
final class VeCellMemory {
    /** The child of the feature's settings node that holds every set. */
    static final String NODE = "cell_marks";
    /** ECUs whose marks are kept; the one used least recently is dropped first. */
    static final int MAX_ECUS = 20;
    /** The set of every ECU that tells neither its MCU unique id nor a VIN. */
    static final String SHARED = "shared";
    /** The settings are written at most this often while marks change, unless a save is forced. */
    static final long SAVE_MILLIS = 15_000;
    /** A stored set of another version is ignored. */
    static final String VERSION = "2";
    /** Bytes of one stored cell ({@link #encode}). */
    private static final int CELL_BYTES = 16;
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH);

    /** One touched cell: VE Autotune wrote it, live or by Apply, and it holds that value. */
    static final class Mark {
        /** The cell's VE as VE Autotune wrote it, as the table reads it from the field. */
        double value;
        /** When it was written, epoch milliseconds. */
        long writtenAt;
    }

    /** One VE field's marks for the ECU in use. */
    private static final class Table {
        final double[] x;
        final double[] y;
        final Mark[][] cells;
        /** Values VE Autotune's Apply is about to write, per cell; NaN for none. */
        final double[][] expected;
        boolean changed;

        Table(double[] x, double[] y) {
            this.x = x.clone();
            this.y = y.clone();
            cells = new Mark[y.length][x.length];
            expected = new double[y.length][x.length];
            for (double[] row : expected) {
                Arrays.fill(row, Double.NaN);
            }
        }
    }

    private final Node node;
    private String ecu = SHARED;
    private final Map<String, Table> tables = new HashMap<>();
    /** Counts every change of a mark, so that views know when to look again. */
    private long version;
    private boolean dirty;
    private long savedAt = Long.MIN_VALUE / 2;

    /** @param node the feature's settings node; the sets live in its child {@link #NODE} */
    VeCellMemory(Node node) {
        this.node = node;
    }

    long version() {
        return version;
    }

    /** The ECU whose marks are in use ({@link #identity}). */
    String ecu() {
        return ecu;
    }

    /**
     * The marks of this ECU's VE field with these axes; a stored set of other axes or size is dropped, one that cannot be
     * read is ignored. Another ECU puts every table of the one before away.
     */
    void use(String ecu, String field, double[] x, double[] y, long now) {
        if (!ecu.equals(this.ecu)) {
            flushInto(now);
            tables.clear();
            this.ecu = ecu;
        }
        Table held = tables.get(field);
        if (held != null && Arrays.equals(held.x, x) && Arrays.equals(held.y, y)) {
            return;
        }
        Node stored = stored(key(ecu, field));
        Table table = stored == null ? null : load(stored, x, y);
        if (table != null) {
            // Used now: the set used least recently is the first to go.
            stored.setProperty("used", Long.toString(now));
        } else {
            table = new Table(x, y);
            // Axes or size changed, or nothing readable was stored: whatever was stored goes at the next save.
            table.changed = stored != null;
            dirty |= table.changed;
        }
        tables.put(field, table);
        version++;
    }

    /** The stored child of this key, or null; nothing is created. */
    @Nullable
    private Node stored(String key) {
        Object marks = node.getConfig().get(NODE);
        Object child = marks instanceof Node ? ((Node) marks).getConfig().get(key) : null;
        return child instanceof Node ? (Node) child : null;
    }

    @Nullable
    private Table table(String field) {
        return tables.get(field);
    }

    /** The cell's mark for its VE now, or null. */
    @Nullable
    Mark at(String field, int row, int col, double value) {
        Table table = table(field);
        if (table == null || row >= table.cells.length || col >= table.cells[row].length) {
            return null;
        }
        Mark mark = table.cells[row][col];
        return mark != null && mark.value == value ? mark : null;
    }

    /** VE Autotune wrote the cell: it is touched with its new value and the time of the write. */
    void wrote(String field, int row, int col, double value, long now) {
        Table table = table(field);
        if (table == null || row >= table.cells.length || col >= table.cells[row].length) {
            return;
        }
        Mark mark = table.cells[row][col];
        if (mark == null) {
            mark = new Mark();
            table.cells[row][col] = mark;
        }
        mark.value = value;
        mark.writtenAt = now;
        table.expected[row][col] = Double.NaN;
        changed(table);
    }

    /** VE Autotune's Apply is about to give the cell this value: once the cell holds it, it is the tool's write. */
    void expect(String field, int row, int col, double value) {
        Table table = table(field);
        if (table != null && row < table.expected.length && col < table.expected[row].length) {
            table.expected[row][col] = value;
        }
    }

    /** The Apply that was expected did not land: no value counts as the tool's any more. */
    void dropExpected() {
        for (Table table : tables.values()) {
            for (double[] row : table.expected) {
                Arrays.fill(row, Double.NaN);
            }
        }
    }

    /**
     * The cell's VE now. A cell that holds the value an Apply was to give it is the tool's write; another value than the
     * stored one drops the mark.
     */
    void check(String field, int row, int col, double value, long now) {
        Table table = table(field);
        if (table == null || row >= table.cells.length || col >= table.cells[row].length) {
            return;
        }
        if (table.expected[row][col] == value) {
            wrote(field, row, col, value, now);
            return;
        }
        Mark mark = table.cells[row][col];
        if (mark != null && mark.value != value) {
            table.cells[row][col] = null;
            changed(table);
        }
    }

    /**
     * The operator clears marks: these cells, or with null every cell of the field.
     * @return how many cells lost a mark
     */
    int clear(String field, @Nullable List<int[]> cells) {
        Table table = table(field);
        if (table == null) {
            return 0;
        }
        int cleared = 0;
        for (int row = 0; row < table.cells.length; row++) {
            for (int col = 0; col < table.cells[row].length; col++) {
                if (table.cells[row][col] != null && (cells == null || contains(cells, row, col))) {
                    table.cells[row][col] = null;
                    cleared++;
                }
            }
        }
        if (cleared > 0) {
            changed(table);
        }
        return cleared;
    }

    private static boolean contains(List<int[]> cells, int row, int col) {
        for (int[] cell : cells) {
            if (cell[0] == row && cell[1] == col) {
                return true;
            }
        }
        return false;
    }

    private void changed(Table table) {
        table.changed = true;
        dirty = true;
        version++;
    }

    /** A mark was added or dropped since the last save. */
    boolean dirty() {
        return dirty;
    }

    /**
     * Writes the changed sets into the settings node when a mark was added or dropped, at most every
     * {@link #SAVE_MILLIS} unless {@code force}.
     * @return the settings node changed, so the console's preferences are to be written
     */
    boolean save(long now, boolean force) {
        if (!dirty || !force && now - savedAt < SAVE_MILLIS) {
            return false;
        }
        savedAt = now;
        dirty = false;
        Node marks = node.getChild(NODE);
        for (Map.Entry<String, Table> entry : tables.entrySet()) {
            Table table = entry.getValue();
            if (table.changed) {
                if (empty(table)) {
                    marks.getConfig().remove(key(ecu, entry.getKey()));
                } else {
                    store(marks.getChild(key(ecu, entry.getKey())), entry.getKey(), table, now);
                }
                table.changed = false;
            }
        }
        prune(marks, ecu);
        return true;
    }

    /** Puts every changed set of the ECU in use into {@code marks} before another ECU is used. */
    private void flushInto(long now) {
        if (dirty) {
            save(now, true);
        }
    }

    private static boolean empty(Table table) {
        for (Mark[] row : table.cells) {
            for (Mark mark : row) {
                if (mark != null) {
                    return false;
                }
            }
        }
        return true;
    }

    static String key(String ecu, String field) {
        return ecu + "." + field;
    }

    /** Keeps the {@link #MAX_ECUS} ECUs used most recently, {@code current} always. */
    static void prune(Node marks, String current) {
        Map<String, Long> used = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : marks.getConfig().entrySet()) {
            long at = Long.MIN_VALUE;
            String ecu = null;
            if (entry.getValue() instanceof Node) {
                Node child = (Node) entry.getValue();
                ecu = child.getProperty("ecu", null);
                at = parseLong(child.getProperty("used", null));
            }
            if (ecu == null) {
                // Not a set this class wrote: counted by its key's ECU part, and dropped with that ECU.
                int dot = entry.getKey().indexOf('.');
                ecu = dot > 0 ? entry.getKey().substring(0, dot) : entry.getKey();
            }
            Long before = used.get(ecu);
            used.put(ecu, before == null ? at : Math.max(before, at));
        }
        used.put(current, Long.MAX_VALUE);
        List<Map.Entry<String, Long>> order = new ArrayList<>(used.entrySet());
        order.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
        List<String> dropped = new ArrayList<>();
        for (int i = MAX_ECUS; i < order.size(); i++) {
            dropped.add(order.get(i).getKey());
        }
        if (dropped.isEmpty()) {
            return;
        }
        marks.getConfig().entrySet().removeIf(entry -> {
            String ecu = entry.getValue() instanceof Node ? ((Node) entry.getValue()).getProperty("ecu", null) : null;
            if (ecu == null) {
                int dot = entry.getKey().indexOf('.');
                ecu = dot > 0 ? entry.getKey().substring(0, dot) : entry.getKey();
            }
            return dropped.contains(ecu);
        });
    }

    private static long parseLong(@Nullable String text) {
        try {
            return text == null ? Long.MIN_VALUE : Long.parseLong(text);
        } catch (NumberFormatException e) {
            return Long.MIN_VALUE;
        }
    }

    private void store(Node child, String field, Table table, long now) {
        child.getConfig().clear();
        child.setProperty("version", VERSION);
        child.setProperty("ecu", ecu);
        child.setProperty("field", field);
        child.setProperty("rpm_bins", numbers(table.x));
        child.setProperty("load_bins", numbers(table.y));
        child.setProperty("used", Long.toString(now));
        child.setProperty("cells", encode(table.cells));
    }

    private static String numbers(double[] values) {
        StringBuilder text = new StringBuilder();
        for (double value : values) {
            text.append(text.length() == 0 ? "" : ",").append(value);
        }
        return text.toString();
    }

    private static double[] numbers(String text) {
        String[] parts = text.split(",");
        double[] values = new double[parts.length];
        for (int i = 0; i < parts.length; i++) {
            values[i] = Double.parseDouble(parts[i]);
        }
        return values;
    }

    /** Per touched cell: row and column (16 bits each), the VE (64 bits), when written (32-bit epoch seconds). */
    static String encode(Mark[][] cells) {
        int count = 0;
        for (Mark[] row : cells) {
            for (Mark mark : row) {
                count += mark != null ? 1 : 0;
            }
        }
        ByteBuffer buffer = ByteBuffer.allocate(count * CELL_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        for (int row = 0; row < cells.length; row++) {
            for (int col = 0; col < cells[row].length; col++) {
                Mark mark = cells[row][col];
                if (mark == null) {
                    continue;
                }
                buffer.putShort((short) row).putShort((short) col);
                buffer.putDouble(mark.value);
                buffer.putInt((int) (mark.writtenAt / 1000));
            }
        }
        return Base64.getEncoder().encodeToString(buffer.array());
    }

    /** The stored set when it fits these axes and reads whole; null otherwise, never an exception. */
    @Nullable
    private static Table load(Node child, double[] x, double[] y) {
        try {
            if (!VERSION.equals(child.getProperty("version", null))) {
                return null;
            }
            if (!Arrays.equals(numbers(child.getProperty("rpm_bins")), x)
                    || !Arrays.equals(numbers(child.getProperty("load_bins")), y)) {
                return null;
            }
            byte[] raw = Base64.getDecoder().decode(child.getProperty("cells").getBytes(StandardCharsets.US_ASCII));
            if (raw.length % CELL_BYTES != 0) {
                return null;
            }
            Table table = new Table(x, y);
            ByteBuffer buffer = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
            while (buffer.hasRemaining()) {
                int row = buffer.getShort();
                int col = buffer.getShort();
                Mark mark = new Mark();
                mark.value = buffer.getDouble();
                mark.writtenAt = (buffer.getInt() & 0xFFFFFFFFL) * 1000;
                if (row < 0 || row >= y.length || col < 0 || col >= x.length || table.cells[row][col] != null
                        || !(mark.value >= 0)) {
                    return null;
                }
                table.cells[row][col] = mark;
            }
            return table;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Every cell's mark of a field, for tests. */
    @Nullable
    Mark[][] cellsForUnitTest(String field) {
        Table table = table(field);
        return table == null ? null : table.cells;
    }

    /**
     * Who the ECU is: a one-way hash of the MCU unique id the firmware puts into the tune it reports
     * ({@code device_uid1..3}), else of the tune's VIN ({@code vinNumber}), else {@link #SHARED}. Only the hash is kept.
     */
    static String identity(@Nullable IniFileModel ini, @Nullable ConfigurationImage image) {
        if (ini == null || image == null) {
            return SHARED;
        }
        byte[] uid = bytes(ini, image, "device_uid1", "device_uid2", "device_uid3");
        if (uid != null && !blank(uid)) {
            return hash("uid", uid);
        }
        byte[] vin = bytes(ini, image, "vinNumber");
        if (vin != null && !blank(vin)) {
            return hash("vin", new String(vin, StandardCharsets.US_ASCII).trim().getBytes(StandardCharsets.US_ASCII));
        }
        return SHARED;
    }

    /** The bytes of these fields one after the other, or null when one is missing or outside the image. */
    @Nullable
    private static byte[] bytes(IniFileModel ini, ConfigurationImage image, String... names) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] content = image.getContent();
        for (String name : names) {
            IniField field = ini.getAllIniFields().get(name);
            if (field == null) {
                return null;
            }
            int size = field.getSize();
            if (field.getOffset() < 0 || size <= 0 || field.getOffset() + size > content.length) {
                return null;
            }
            out.write(content, field.getOffset(), size);
        }
        return out.toByteArray();
    }

    /** Only zeros, spaces or 0xFF: no value. */
    private static boolean blank(byte[] bytes) {
        for (byte b : bytes) {
            if (b != 0 && b != ' ' && b != (byte) 0xFF) {
                return false;
            }
        }
        return true;
    }

    private static String hash(String kind, byte[] value) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(kind.getBytes(StandardCharsets.US_ASCII));
            sha.update((byte) 0);
            sha.update(value);
            StringBuilder text = new StringBuilder();
            byte[] digest = sha.digest();
            for (int i = 0; i < 8; i++) {
                text.append(String.format("%02x", digest[i] & 0xFF));
            }
            return text.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A mark's time as the screen gives it: "21 Dec 08:47". */
    static String when(long millis) {
        return WHEN.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()));
    }
}
