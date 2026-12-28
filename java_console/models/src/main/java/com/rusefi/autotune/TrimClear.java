package com.rusefi.autotune;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;

/**
 * [tag:ve_lean_rescue] Carries out the rich-only trim clear that {@link LeanRescue} decides, for one live session, on
 * one thread (the EDT in the console): read that table's trims; set every cell of the plan to exactly 0 in the ECU's
 * RAM, one request per cell, in the plan's order ({@link LeanRescue#plan}: the square at the point first); read them
 * back; send the ECU's own save command once. It never writes a VE, a positive value or any value but 0, and never a
 * cell the read did not show negative. It plans nothing unless the read is proven to be the trims the ECU keeps, or
 * the engine has run, on this connection ({@link ApplySequence.Ecu#trimsLoadProven}): stored trims that land later could make a planned cell
 * positive.
 * <p>
 * Adding fuel through VE writes never waits for any of this: a step goes out only while no VE upload waits
 * ({@link Facts#uploadWaits}), and the trim read gives way between its pieces. Once an upload waits, no further cell is
 * written; the read-back and the save wait for the link, at most {@link #STEP_WAIT_SECONDS}. A step goes out only while
 * its facts hold, asked fresh before each: the setting on and live tuning writing, the engine running (not for the
 * read-back), the same connection. While the tune learns trims, a cell gets its 0 only while the read it was planned
 * from is fresh enough ({@link #fresh}) that the ECU's own learning cannot have raised the cell to 0 or above. A cell
 * write still waiting on the link is decided again on the link's thread right before it goes out
 * ({@link ApplySequence.Ecu#zeroTrimCell}): it is not sent after Stop or the setting going off ({@link #stop}, called
 * at once), once the newest frame does not show the engine running ({@link Facts#runningOnLink}), or once the read is
 * too old for it. A lost link, Stop or an engine stop ends the clear where it is: every such state adds fuel compared
 * with before, and nothing is resumed; the next decision reads afresh. Read-back decides cell by cell: at or above
 * {@link LeanRescue#CLEAR_BELOW} is cleared (the ECU's own learning may have moved it); a written cell that still
 * holds its old value shows that the ECU does not take trim writes, and the rescue is off until the next Start. The
 * only memory that decides anything is the cool-down (when each table's last clear began) and that "off"; the
 * records of the clears are kept for Details and decide nothing.
 */
final class TrimClear {
    /** The read-back and the save wait at most this long for the link. */
    static final double STEP_WAIT_SECONDS = 5;
    /** A read or the save the ECU never answers ends the clear after this long. */
    static final double NO_ANSWER_SECONDS = 10;
    /** A cell write the ECU does not answer within this long ends the writing; the read-back decides. */
    static final double CELL_NO_ANSWER_SECONDS = 1;
    /** While the tune learns trims, a cell gets its 0 only from a read asked for at most this long ago. */
    static final double MAX_READ_AGE = 0.5;
    /**
     * While the ECU learns trims, how fast it can raise one: toward its short-term trim, which the firmware clamps to
     * at most +25 % (MAX_ADJ in closed_loop_fuel_cell.cpp), with a time constant of at least 1 s (getIntegratorGain
     * in long_term_fuel_trim.cpp).
     */
    static final double MAX_CORRECTION = 0.25;
    static final double LEARN_TIME_CONSTANT = 1;
    /**
     * While the tune learns trims, the time a cell write may take from the last check of its read's age, on the link's
     * thread, to the ECU's RAM: a write goes out only while the read stays fresh for this long after.
     */
    static final double LINK_SLACK = 0.15;

    /** The facts each step is decided from, asked fresh. */
    interface Facts {
        /** The setting is on and live tuning writes. */
        boolean on();

        /** Fresh live data shows the engine running. */
        boolean running();

        /** The ECU learns trims with this tune: a trim can rise between the read and the write. */
        boolean learns();

        /** A VE upload is on its way or a richer write is due: it goes first. Asked on this thread. */
        boolean uploadWaits();

        /**
         * Asked on the link's thread right before a cell write goes out: the newest frame is fresh and shows the
         * engine running.
         */
        boolean runningOnLink();

        /** {@link #uploadWaits} for a read on the link, asked between its pieces on the link's thread. */
        default java.util.function.BooleanSupplier giveWay() {
            return this::uploadWaits;
        }
    }

    enum Step {
        IDLE, READING, WRITING, CHECKING, SAVING
    }

    /** What one clear did, for the line and Details. */
    static final class Record {
        final int table;
        /** The trims' bank, counted from 1. */
        final int bank;
        final String cylinder;
        /** When it began, on the wall clock, for Details. */
        final long wallMillis;
        /** The short-term trim the ECU added, as a fraction, and where (table axis units). */
        final double stft;
        final double rpm;
        final double load;
        final String loadUnit;
        /** The cells to clear, the most negative first. */
        final List<LeanRescue.Cell> planned = new ArrayList<>();
        /** The first cells of the plan whose write went out (acknowledged, refused or not answered). */
        int sent;
        /** Of those, the ECU acknowledged this many. */
        int written;
        /** The one whose answer never came, or -1. */
        int unanswered = -1;
        int cleared;
        boolean checked;
        boolean refused;
        boolean saveSent;
        @Nullable
        Boolean saved;
        /** Why it ended before its last step, or null. */
        @Nullable
        String ended;

        Record(int table, int bank, String cylinder, long wallMillis, double stft, double rpm, double load,
               String loadUnit) {
            this.table = table;
            this.bank = bank;
            this.cylinder = cylinder;
            this.wallMillis = wallMillis;
            this.stft = stft;
            this.rpm = rpm;
            this.load = load;
            this.loadUnit = loadUnit;
        }

        /** The most negative trim of the cells sent, as a fraction. */
        double largest() {
            double largest = 0;
            for (int i = 0; i < sent && i < planned.size(); i++) {
                largest = Math.min(largest, planned.get(i).old);
            }
            return largest;
        }
    }

    private final ApplySequence.Ecu ecu;
    private final Facts facts;
    private final DoubleSupplier clock;
    private final java.util.function.LongSupplier wallClock;
    /** Each read-back, with when it was asked for: the session counts it as a trim read. */
    private final ReadBack readBack;
    /** A clear that planned cells ended. */
    private final Consumer<Record> done;
    private final List<Record> records = new ArrayList<>();
    private final double[] lastBegun;
    @Nullable
    private String off;
    private Step step = Step.IDLE;
    /** Counts requests, so that only the newest answer counts. */
    private int request;
    /** The cell write that may still go out on the link; 0 for none. Read on the link's thread. */
    private volatile int mayGo;
    /** A request is out and not answered. */
    private boolean waiting;
    private double askedAt = Double.NaN;
    private double dueAt = Double.NaN;
    /** When the read the plan comes from was asked for. */
    private double readAt = Double.NaN;
    @Nullable
    private Object connection;
    @Nullable
    private Record record;
    private int next;

    /** The session counts the read-back as a fresh trim read. */
    interface ReadBack {
        void read(double[][][] trims, double requestedAt);
    }

    /**
     * @param clock the live session's clock; also read on the link's thread
     * @param wallClock milliseconds of the wall clock, for the time Details shows
     */
    TrimClear(ApplySequence.Ecu ecu, int tables, Facts facts, DoubleSupplier clock,
                java.util.function.LongSupplier wallClock, ReadBack readBack, Consumer<Record> done) {
        this.ecu = ecu;
        this.facts = facts;
        this.clock = clock;
        this.wallClock = wallClock;
        this.readBack = readBack;
        this.done = done;
        lastBegun = new double[tables];
        java.util.Arrays.fill(lastBegun, Double.NEGATIVE_INFINITY);
    }

    boolean busy() {
        return step != Step.IDLE;
    }

    Step step() {
        return step;
    }

    /** Why no clear runs until the next Start, or null. */
    @Nullable
    String off() {
        return off;
    }

    /** The clears of this session that planned cells, oldest first. */
    List<Record> records() {
        return Collections.unmodifiableList(records);
    }

    /** When the table's last clear began, on the samples' clock; negative infinity before any. */
    double lastBegun(int table) {
        return lastBegun[table];
    }

    private double now() {
        return clock.getAsDouble();
    }

    /**
     * How old the read a cell that held {@code old} was planned from may be when its 0 is sent. Without trim learning
     * the ECU cannot move a trim: any age. While it learns: at most {@link #MAX_READ_AGE}, and young enough that its
     * learning at the fastest rate the firmware allows cannot have raised the cell to 0 by {@link #LINK_SLACK} later.
     */
    static double maxReadAge(double old, boolean learns) {
        if (!learns) {
            return Double.POSITIVE_INFINITY;
        }
        return Math.min(MAX_READ_AGE, LEARN_TIME_CONSTANT * -old / (MAX_CORRECTION - old)) - LINK_SLACK;
    }

    /** Whether a cell that held {@code old} when read may still get its 0 from a read this old ({@link #maxReadAge}). */
    static boolean fresh(double old, double readAge, boolean learns) {
        return readAge <= maxReadAge(old, learns);
    }

    /**
     * Begins a clear of the first table whose frames call for one ({@link LeanRescue#triggers}), unless a clear
     * runs, the rescue is off, the setting is off or a VE upload waits.
     * @param writable whether live tuning writes the table
     * @return whether one began
     */
    boolean maybeBegin(LeanRescue frames, List<Autotune> tunes, java.util.function.IntPredicate writable) {
        if (busy() || off != null || !facts.on() || facts.uploadWaits()) {
            return false;
        }
        for (int t = 0; t < tunes.size(); t++) {
            LeanRescue.Sample newest = frames.newest(t);
            if (newest != null && writable.test(t) && LeanRescue.triggers(frames.samples(t), lastBegun[t])) {
                begin(t, tunes.get(t), newest);
                return true;
            }
        }
        return false;
    }

    /**
     * Begins a clear of the table: reads the trims first. The caller decided it ({@link LeanRescue#triggers}) with
     * the facts holding and no upload waiting.
     * @param at the newest sample, for where the point is
     */
    void begin(int table, Autotune tune, LeanRescue.Sample at) {
        if (busy() || off != null) {
            return;
        }
        lastBegun[table] = at.time;
        connection = ecu.connection();
        record = new Record(table, tune.trimBank, cylinderName(tune.ve.title), wallClock.getAsLong(),
            at.stft, at.x, at.y, tune.loadUnit);
        Record clear = record;
        step = Step.READING;
        int id = ask();
        readAt = askedAt;
        ecu.readTrims(read -> {
            if (id == request) {
                waiting = false;
                planned(clear, tune, at, read);
            }
        }, facts.giveWay());
    }

    private int ask() {
        waiting = true;
        askedAt = now();
        return ++request;
    }

    private void planned(Record clear, Autotune tune, LeanRescue.Sample at, @Nullable double[][][] read) {
        int bank = clear.bank;
        boolean fits = read != null && read != ApplySequence.Ecu.GAVE_WAY && bank >= 1 && bank <= read.length
            && read[bank - 1].length == tune.ve.y.length && read[bank - 1].length > 0
            && read[bank - 1][0].length == tune.ve.x.length;
        // Stored trims that may still land later could make a planned cell positive: no plan from such a read.
        if (!fits || !sameConnection() || !facts.on() || !facts.running() || !ecu.trimsLoadProven(read)) {
            // Nothing was written: nothing to say.
            reset();
            return;
        }
        clear.planned.addAll(LeanRescue.plan(read[bank - 1], tune.ve, at.x, at.y));
        if (clear.planned.isEmpty()) {
            reset();
            return;
        }
        records.add(clear);
        step = Step.WRITING;
        next = 0;
        writeNext();
    }

    private void writeNext() {
        Record clear = record;
        if (next >= clear.planned.size()) {
            check();
            return;
        }
        if (!sameConnection()) {
            end("the link to the ECU was lost");
            return;
        }
        if (!facts.on()) {
            end("live tuning stopped or the setting was switched off");
            return;
        }
        if (!facts.running()) {
            end("the engine stopped");
            return;
        }
        if (facts.uploadWaits()) {
            clear.ended = "a VE write needed the link";
            check();
            return;
        }
        // The next cell in the plan's order that may still get its 0 from this read; a more negative one may where a
        // less negative one may not any more.
        boolean learns = facts.learns();
        double age = now() - readAt;
        int fresh = next;
        while (fresh < clear.planned.size() && !fresh(clear.planned.get(fresh).old, age, learns)) {
            fresh++;
        }
        if (fresh == clear.planned.size()) {
            clear.ended = "the trims read were too old for the other cells";
            check();
            return;
        }
        clear.planned.add(next, clear.planned.remove(fresh));
        LeanRescue.Cell cell = clear.planned.get(next);
        LtftTrims.ZeroCell bytes = ecu.zeroCell(clear.bank, cell.row, cell.col);
        if (bytes == null) {
            clear.ended = "this ECU's trims cannot be written";
            check();
            return;
        }
        int id = ask();
        mayGo = id;
        int index = next;
        // Decided again on the link's thread right before it goes out: Stop and the setting through mayGo, the engine
        // by the newest frame, the read's age by the clock.
        double deadline = readAt + maxReadAge(cell.old, learns);
        ecu.zeroTrimCell(bytes, () -> mayGo == id && facts.runningOnLink() && clock.getAsDouble() <= deadline, ok -> {
            if (id != request) {
                return;
            }
            waiting = false;
            mayGo = 0;
            if (ok == null) {
                clear.ended = "a trim write was held back: it waited on the link too long";
                check();
                return;
            }
            clear.sent = index + 1;
            next = index + 1;
            if (!ok) {
                clear.ended = "the ECU did not acknowledge a trim write";
                check();
            } else {
                clear.written++;
                writeNext();
            }
        });
    }

    /** The read-back, once the link is free. */
    private void check() {
        if (record.sent == 0) {
            end(record.ended);
            return;
        }
        step = Step.CHECKING;
        dueAt = now();
        tryCheck();
    }

    private void tryCheck() {
        Record clear = record;
        if (!sameConnection()) {
            end("the link to the ECU was lost before the read-back");
            return;
        }
        if (!(now() - dueAt <= STEP_WAIT_SECONDS)) {
            end("the read-back could not go out: VE writes kept the link busy");
            return;
        }
        if (facts.uploadWaits()) {
            return;
        }
        int id = ask();
        double asked = askedAt;
        ecu.readTrims(read -> {
            if (id != request) {
                return;
            }
            waiting = false;
            if (read == ApplySequence.Ecu.GAVE_WAY) {
                // Stopped for a VE upload before it read anything: it goes out again once the link is free.
                return;
            }
            checked(clear, read, asked);
        }, facts.giveWay());
    }

    private void checked(Record clear, @Nullable double[][][] read, double asked) {
        if (read == null || clear.bank > read.length) {
            end("the read-back failed");
            return;
        }
        clear.checked = true;
        double[][] trims = read[clear.bank - 1];
        // A late load of the stored trims brings the old values back too: only a proven load shows a refusal.
        boolean loaded = ecu.trimLoad(read) == LtftTrims.Load.LOADED;
        boolean oldBack = false;
        for (int i = 0; i < clear.sent; i++) {
            LeanRescue.Cell cell = clear.planned.get(i);
            double value = trims[cell.row][cell.col];
            if (value >= LeanRescue.CLEAR_BELOW) {
                clear.cleared++;
            } else if (i != clear.unanswered && Math.abs(value - cell.old) < 1e-6) {
                oldBack = true;
            }
        }
        clear.refused = oldBack && loaded;
        readBack.read(read, asked);
        if (clear.refused) {
            off = String.format(Locale.ROOT, "%s: the ECU did not take the clear of an old trim near %s, so old "
                + "trims are not cleared again until the next Start.", clear.cylinder, where(clear));
            end(null);
            return;
        }
        if (oldBack && clear.ended == null) {
            clear.ended = "the ECU may have loaded its stored trims meanwhile";
        }
        if (clear.cleared == 0) {
            end(null);
            return;
        }
        step = Step.SAVING;
        dueAt = now();
        trySave();
    }

    private void trySave() {
        Record clear = record;
        if (!sameConnection()) {
            end("the link to the ECU was lost before the save");
            return;
        }
        if (!facts.on() || !facts.running()) {
            end("live tuning stopped, the setting was switched off or the engine stopped before the save");
            return;
        }
        if (!(now() - dueAt <= STEP_WAIT_SECONDS)) {
            end("the save could not go out: VE writes kept the link busy");
            return;
        }
        if (facts.uploadWaits()) {
            return;
        }
        int id = ask();
        clear.saveSent = true;
        ecu.saveTrims(ok -> {
            if (id != request) {
                return;
            }
            waiting = false;
            clear.saved = ok;
            end(null);
        });
    }

    /**
     * Goes on with a step that waits for the link, holds back a cell write still waiting on the link once it may no
     * longer go out, and ends a clear the ECU never answers.
     */
    void tick() {
        double now = now();
        if (step == Step.IDLE) {
            return;
        }
        if (waiting) {
            if (step == Step.WRITING) {
                LeanRescue.Cell cell = record.planned.get(next);
                if (mayGo != 0 && !(facts.on() && facts.running() && sameConnection()
                        && fresh(cell.old, now - readAt, facts.learns()))) {
                    mayGo = 0;
                }
                if (now - askedAt > CELL_NO_ANSWER_SECONDS) {
                    // It may have reached the ECU: the read-back decides, the cell is not judged as refused.
                    request++;
                    waiting = false;
                    mayGo = 0;
                    record.unanswered = next;
                    record.sent = next + 1;
                    record.ended = "the ECU did not answer a trim write";
                    check();
                }
                return;
            }
            if (now - askedAt > NO_ANSWER_SECONDS) {
                request++;
                waiting = false;
                if (record != null && records.contains(record)) {
                    end("the ECU did not answer");
                } else {
                    reset();
                }
            }
            return;
        }
        if (step == Step.CHECKING) {
            tryCheck();
        } else if (step == Step.SAVING) {
            trySave();
        }
    }

    /** Stop or a lost session: the clear ends where it is; an answer still on its way is not waited for. */
    void stop() {
        mayGo = 0;
        if (step != Step.IDLE) {
            request++;
            waiting = false;
            if (record != null && records.contains(record)) {
                end("live tuning stopped");
            } else {
                reset();
            }
        }
    }

    private void end(@Nullable String why) {
        Record clear = record;
        if (clear != null && clear.ended == null) {
            clear.ended = why;
        }
        reset();
        if (clear != null && records.contains(clear)) {
            done.accept(clear);
        }
    }

    private void reset() {
        step = Step.IDLE;
        record = null;
        waiting = false;
        mayGo = 0;
    }

    private boolean sameConnection() {
        Object current = ecu.connection();
        return current != null && current == connection;
    }

    /** "5500 rpm, 98 kPa". */
    static String where(Record clear) {
        return String.format(Locale.ROOT, "%.0f rpm, %s %s", clear.rpm,
            Limits.number(Math.round(clear.load * 10) / 10.0), clear.loadUnit);
    }

    /** "-18 %", one decimal below 10 %. */
    static String percent(double fraction) {
        double percent = fraction * 100;
        double shown = Math.abs(percent) < 10 ? Math.round(percent * 10) / 10.0 : Math.round(percent);
        return Limits.number(shown) + " %";
    }

    /**
     * The calm line after a clear: which cylinder, how many trims were cleared, where, the largest, what the ECU's
     * short-term trim was adding to make up for them; that there is nothing to do; and whether the ECU was asked to
     * keep them.
     */
    static String line(Record clear) {
        String count = clear.cleared == clear.planned.size() ? String.valueOf(clear.cleared)
            : clear.cleared + " of " + clear.planned.size();
        String text = String.format(Locale.ROOT, "%s: cleared %s old ECU %s near %s (largest %s); the ECU's short-term "
                + "trim was adding +%s to make up for them. This only adds fuel; nothing to do.", clear.cylinder, count,
            clear.planned.size() == 1 ? "trim" : "trims", where(clear), percent(clear.largest()),
            percent(clear.stft));
        if (clear.cleared > 0 && clear.cleared < clear.planned.size()) {
            text += " The rest follow by themselves if needed.";
        }
        if (clear.cleared > 0 && Boolean.TRUE.equals(clear.saved)) {
            text += " The ECU was asked to save them.";
        } else if (clear.cleared > 0) {
            text += " Not saved in the ECU: a key cycle may bring them back.";
        }
        return text;
    }

    /**
     * One entry of Details per clear, with what the newest read shows of its cells now.
     * @param now the bank's trims as last read, or null
     */
    static String detail(Record clear, @Nullable double[][] now) {
        String time = new java.text.SimpleDateFormat("HH:mm:ss", Locale.ROOT)
            .format(new java.util.Date(clear.wallMillis));
        StringBuilder text = new StringBuilder(String.format(Locale.ROOT, "%s %s near %s: ECU adding +%s; %d %s below "
                + "-0.5 %% (largest %s), %d written", time, clear.cylinder, where(clear), percent(clear.stft),
            clear.planned.size(), clear.planned.size() == 1 ? "trim" : "trims", percent(largestPlanned(clear)),
            clear.written));
        if (clear.unanswered >= 0) {
            text.append(", 1 not answered");
        }
        text.append(!clear.checked ? "; not read back" : clear.refused ? "; read back: the ECU kept the old value"
            : "; read back: " + clear.cleared + " cleared");
        text.append(clear.saveSent ? (Boolean.TRUE.equals(clear.saved) ? "; save asked for"
            : "; save asked for, not confirmed") : "; not saved");
        if (clear.ended != null) {
            text.append(" (").append(clear.ended).append(')');
        }
        String nowText = nowText(clear, now);
        if (nowText != null) {
            text.append(". Now: ").append(nowText);
        }
        StringBuilder cells = new StringBuilder();
        for (LeanRescue.Cell cell : clear.planned) {
            String at = Double.isFinite(cell.rpm) && Double.isFinite(cell.load)
                ? Limits.number(cell.rpm) + "/" + Limits.number(cell.load)
                : "row " + (cell.row + 1) + " column " + (cell.col + 1);
            cells.append(cells.length() == 0 ? "" : ", ").append(at).append(' ').append(percent(cell.old));
        }
        return text.append(". Cells (rpm/").append(clear.loadUnit).append("): ").append(cells).toString();
    }

    /** What the newest read shows of the cells a clear sent a 0 to; null when it sent none or nothing was read. */
    @Nullable
    static String nowText(Record clear, @Nullable double[][] now) {
        if (clear.sent == 0 || now == null) {
            return null;
        }
        int back = 0;
        double largest = 0;
        for (int i = 0; i < clear.sent; i++) {
            LeanRescue.Cell cell = clear.planned.get(i);
            if (cell.row >= now.length || cell.col >= now[cell.row].length) {
                return null;
            }
            double value = now[cell.row][cell.col];
            if (value < LeanRescue.CLEAR_BELOW) {
                back++;
                largest = Math.min(largest, value);
            }
        }
        if (back == 0) {
            return clear.sent + " of " + clear.sent + " still at 0 or above -0.5 %";
        }
        return String.format(Locale.ROOT, "%d of %d back below -0.5 %% (largest %s): the ECU did not keep the clear",
            back, clear.sent, percent(largest));
    }

    private static double largestPlanned(Record clear) {
        double largest = 0;
        for (LeanRescue.Cell cell : clear.planned) {
            largest = Math.min(largest, cell.old);
        }
        return largest;
    }

    static String cylinderName(String title) {
        String lower = title.toLowerCase(Locale.ROOT);
        if (lower.contains("rear")) {
            return "Rear";
        }
        if (lower.contains("front")) {
            return "Front";
        }
        return title;
    }
}
