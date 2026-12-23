package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.rusefi.core.preferences.storage.Node;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.nio.ByteOrder;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The move of the learned trims into the VE ([tag:ve_trim_move]) against a model ECU and a model operator, for random
 * sequences of events. The ECU interpolates VE and trims bilinearly, takes uploads a few cells at a time, answers
 * requests one by one (or loses them), learns toward its need while the engine runs, saves its trims by itself, loads
 * them from an SD card that USB may hold (pending, failed and late loads), restarts on key cycles; the operator edits
 * and undoes in Tuning, burns, restarts the console, starts the engine, switches the write mode and presses Start.
 * The press does what the pane does: the record ({@link VeTrimDebt}) decides whether it finishes the recorded move or
 * makes a fresh plan from the VE and trims the ECU runs now.
 * <p>
 * After every event: no write or command of the move went out with RPM above 0; no cell and no point between cells
 * gets less fuel than min(before, target) unless the operator edited, undid, or switched the ignition off; after DONE
 * the ECU runs the target with the trims cleared; a STOP's message says true things about the VE and the trims. At
 * the end the operator does what the last message says, with the engine stopped: Start ends in DONE within a few
 * presses, with the trims cleared and no trim counted twice.
 */
class VeApplyFuelModelTest {
    private static final int ROWS = 4;
    private static final int COLS = 5;
    private static final int TABLES = 2;
    private static final int CELL = 2;
    private static final int[] OFFSETS = {16, 16 + ROWS * COLS * CELL + 8};
    private static final int[] CELL_SIZES = {CELL, CELL};
    private static final int IMAGE_SIZE = 128;
    private static final int RUNS = 20000;
    private static final int EVENTS = 120;
    /** Relative: floating point rounding; far below the 0.1 step of a stored VE. */
    private static final double TOLERANCE = 1e-6;
    /** "Cleared" trims are within {@link VeTrimMove#CLEARED_TRIM}; a claim about fuel holds within that. */
    private static final double CLAIM = VeTrimMove.CLEARED_TRIM + 0.001;

    enum Event {
        TICK, DELIVER, LOSE, ENGINE, KEY_CYCLE, RECONNECT, HAND_EDIT, UNDO, REDO, BURN, STORAGE_FREE, STORAGE_HELD,
        CONSOLE_RESTART, MANUAL, EDITS_REFUSED, PRESS,
        /** Weeks on the road: the engine runs long, the ECU learns in many cells and saves, with key cycles. */
        ROAD
    }

    /** The firmware's LTFT limits as floats: maxAdd, maxRemove and deadband are settings in 0.1 % steps. */
    private static final float MAX_ADD = 0.01f * 20.0f;
    private static final float MAX_REMOVE = -0.01f * 15.0f;
    private static final float DEADBAND = 0.01f * 0.5f;
    /** The short-term trim's limit. */
    private static final double STFT_LIMIT = 0.25;
    /** The wideband's noise as the short-term trim sees it. */
    private static final double LAMBDA_NOISE = 0.003;

    /** A request on its way: what it does in the ECU, then its answer. */
    private static final class Pending {
        final Runnable effect;
        final Runnable answer;

        Pending(Runnable effect, Runnable answer) {
            this.effect = effect;
            this.answer = answer;
        }
    }

    static double value(byte[] table, int cell) {
        return ((table[cell * CELL] & 0xFF) | (table[cell * CELL + 1] & 0xFF) << 8) / 10.0;
    }

    static void set(byte[] table, int cell, double value) {
        int raw = (int) Math.round(Math.max(1, Math.min(6000, value)) * 10);
        table[cell * CELL] = (byte) raw;
        table[cell * CELL + 1] = (byte) (raw >> 8);
    }

    /** Tuning (working tune, grouped undo, uploads) and the ECU (RAM, trims, flash, storage). */
    static final class ModelEcu implements VeApplySequence.Ecu {
        final Random random;
        ConfigurationImage working;
        ConfigurationImage ram;
        byte[] flash;
        /** float32 values, as the firmware keeps, saves and loads them bit for bit. */
        double[][][] trims;
        double[][][] flashTrims;
        /**
         * Per cell, where its value comes from: a stamp, new on every learning step and every clear. Saved and loaded
         * with the trims; for the assertions only.
         */
        int[][][] tags;
        int[][][] flashTags;
        int stamp;
        /** The stamp of the last reset. */
        int lastReset;
        /** Resets the ECU took. */
        int resets;
        Object connection = new Object();
        double rpm;
        boolean manual;
        boolean editsAllowed = true;
        /** USB holds the SD card: loads and saves wait. */
        boolean storageHeld;
        boolean queuedLoad;
        boolean queuedSave;
        /**
         * The firmware's ltftLoadError: set on nearly every power-up with an SD card, also when the stored trims then
         * load late but before the console reads them ([tag:ve_trim_load]).
         */
        boolean loadError;
        int hits;
        /** What the console's connection proved about the load, as the pane keeps it. */
        final VeLtftTrims.Proof proof = new VeLtftTrims.Proof();
        /** The record's check runs: its answers come back at once. */
        boolean immediate;
        final Deque<Pending> pending = new ArrayDeque<>();
        final Deque<ConfigurationImage> undo = new ArrayDeque<>();
        final Deque<ConfigurationImage> redo = new ArrayDeque<>();
        Object lastGroup;
        /** A write or command of the move went out while the engine ran. */
        String violation;
        boolean learnedSinceRead;

        ModelEcu(ConfigurationImage image, double[][][] trims, Random random) {
            this.random = random;
            working = image.clone();
            ram = image.clone();
            flash = image.getContent().clone();
            this.trims = copy(trims);
            flashTrims = copy(trims);
            tags = new int[TABLES][ROWS][COLS];
            flashTags = new int[TABLES][ROWS][COLS];
        }

        @Override
        public boolean edit(Consumer<ConfigurationImage> edit) {
            return edit(edit, new Object());
        }

        @Override
        public boolean edit(Consumer<ConfigurationImage> edit, Object group) {
            if (!editsAllowed) {
                return false;
            }
            if (rpm > 0) {
                violation = "write with the engine running";
            }
            operatorEdit(edit, group);
            return true;
        }

        void operatorEdit(Consumer<ConfigurationImage> edit, Object group) {
            ConfigurationImage edited = working.clone();
            edit.accept(edited);
            if (group != lastGroup || undo.isEmpty()) {
                undo.push(working);
            }
            lastGroup = group;
            redo.clear();
            working = edited;
        }

        @Override
        public ConfigurationImage working() {
            return working;
        }

        @Override
        public ConfigurationImage ram() {
            return connection == null ? null : ram;
        }

        @Override
        public Object connection() {
            return connection;
        }

        @Override
        public boolean manualWrite() {
            return manual;
        }

        @Override
        public boolean engineStopped() {
            return connection != null && rpm == 0;
        }

        private void request(Runnable effect, Runnable answer) {
            if (connection == null) {
                answer.run();
                return;
            }
            Pending request = new Pending(effect, answer);
            if (immediate) {
                request.effect.run();
                request.answer.run();
            } else {
                pending.add(request);
            }
        }

        @Override
        public void readTrims(Consumer<double[][][]> result) {
            if (connection == null) {
                result.accept(null);
                return;
            }
            double[][][][] read = new double[1][][][];
            request(() -> {
                read[0] = copy(trims);
                learnedSinceRead = false;
            }, () -> result.accept(read[0]));
        }

        Map<String, Double> channels() {
            Map<String, Double> channels = new HashMap<>();
            channels.put(VeLtftTrims.LOAD_PENDING, 0.0);
            channels.put(VeLtftTrims.LOAD_ERROR, loadError ? 1.0 : 0.0);
            channels.put(VeLtftTrims.HITS, (double) hits);
            channels.put(VeLtftTrims.SD_PRESENT, 1.0);
            return channels;
        }

        @Override
        public VeLtftTrims.Load trimLoad(@Nullable double[][][] read) {
            return proof.load(channels(), read, connection);
        }

        @Override
        public void resetTrims(Consumer<Boolean> result) {
            if (rpm > 0 && !immediate) {
                // The record's check clears old trims on a burned VE that contains them at any RPM; the move never.
                violation = "reset with the engine running";
            }
            request(() -> {
                trims = zero();
                hits = 0;
                resets++;
                lastReset = ++stamp;
                tags = tags(lastReset);
            }, () -> result.accept(connection != null));
        }

        @Override
        public void saveTrims(Consumer<Boolean> result) {
            request(this::save, () -> result.accept(true));
        }

        void save() {
            if (storageHeld) {
                queuedSave = true;
            } else {
                flashTrims = copy(trims);
                flashTags = copy(tags);
            }
        }

        /** Delivers the oldest request; when lost, its effect may still happen, its answer never comes. */
        void deliver(boolean lose) {
            Pending next = pending.poll();
            if (next == null) {
                return;
            }
            if (!lose || random.nextBoolean()) {
                next.effect.run();
            }
            if (!lose) {
                next.answer.run();
            }
        }

        /** Tuning uploads a few cells that differ between the working tune and RAM. */
        void upload() {
            if (connection == null || manual) {
                return;
            }
            byte[] from = working.getContent();
            byte[] to = ram.getContent();
            int budget = 1 + random.nextInt(12);
            for (int at = 0; at < from.length && budget > 0; at += CELL) {
                if (from[at] != to[at] || from[at + 1] != to[at + 1]) {
                    to[at] = from[at];
                    to[at + 1] = from[at + 1];
                    budget--;
                }
            }
        }

        /**
         * The ECU learns in one cell while the engine runs, as the firmware does: the fuel is VE x STFT x LTFT, the
         * short-term trim (fast) makes up what the engine needs, and the long-term trim integrates toward the
         * short-term one outside its deadband, within its limits, in float32. So it settles where both are equal, at about half
         * of the correction needed. The short-term trim follows a noisy wideband, so where learning stops is never
         * the same float twice. Saves now and then.
         */
        void learn(double[][] need) {
            if (rpm == 0) {
                return;
            }
            int table = random.nextInt(TABLES);
            int cell = random.nextInt(ROWS * COLS);
            double ve = value(ram.getRange(OFFSETS[table], ROWS * COLS * CELL), cell);
            double[] row = trims[table][cell / COLS];
            for (int step = 1 + random.nextInt(6); step > 0; step--) {
                float trim = (float) row[cell % COLS];
                double stft = Math.max(-STFT_LIMIT, Math.min(STFT_LIMIT, need[table][cell] / ve / (1 + trim) - 1
                    + LAMBDA_NOISE * random.nextGaussian()));
                if (Math.abs(stft) < DEADBAND) {
                    return;
                }
                float gain = (float) (0.05 + 0.3 * random.nextDouble());
                float learned = trim + gain * ((float) stft - trim);
                row[cell % COLS] = Math.max(MAX_REMOVE, Math.min(MAX_ADD, learned));
                tags[table][cell / COLS][cell % COLS] = ++stamp;
                learnedSinceRead = true;
                if (++hits % 5 == 0) {
                    save();
                }
            }
        }

        int[][][] tags(int value) {
            int[][][] tags = new int[TABLES][ROWS][COLS];
            for (int[][] bank : tags) {
                for (int[] row : bank) {
                    Arrays.fill(row, value);
                }
            }
            return tags;
        }

        void keyCycle() {
            pending.clear();
            ram = new ConfigurationImage(flash.clone(), ByteOrder.LITTLE_ENDIAN);
            rpm = 0;
            hits = 0;
            if (storageHeld) {
                trims = zero();
                tags = tags(++stamp);
                loadError = true;
                queuedLoad = true;
            } else {
                // Mostly the late load after the error, already landed: the common power-up.
                trims = copy(flashTrims);
                tags = copy(flashTags);
                loadError = random.nextInt(4) != 0;
                queuedLoad = false;
            }
            connection = new Object();
            if (random.nextBoolean()) {
                // Tuning adopts the ECU's tune; otherwise it sends its own, a few cells at a time.
                working = ram.clone();
            }
        }

        void storageFree() {
            storageHeld = false;
            if (queuedLoad) {
                // A read queued before a write is served first.
                trims = copy(flashTrims);
                tags = copy(flashTags);
                queuedLoad = false;
            }
            if (queuedSave) {
                flashTrims = copy(trims);
                flashTags = copy(tags);
                queuedSave = false;
            }
        }
    }

    static double[][][] zero() {
        return new double[TABLES][ROWS][COLS];
    }

    static int[][][] copy(int[][][] tags) {
        int[][][] copy = new int[tags.length][][];
        for (int bank = 0; bank < tags.length; bank++) {
            copy[bank] = new int[tags[bank].length][];
            for (int row = 0; row < tags[bank].length; row++) {
                copy[bank][row] = tags[bank][row].clone();
            }
        }
        return copy;
    }

    static double[][][] copy(double[][][] trims) {
        double[][][] copy = new double[trims.length][][];
        for (int bank = 0; bank < trims.length; bank++) {
            copy[bank] = new double[trims[bank].length][];
            for (int row = 0; row < trims[bank].length; row++) {
                copy[bank][row] = trims[bank][row].clone();
            }
        }
        return copy;
    }

    /** Fuel per table at cell centres, between neighbours and in the middle of every four cells. */
    static double[][] fuel(byte[][] ve, double[][][] trims) {
        double[][] values = new double[TABLES][ROWS * COLS];
        for (int t = 0; t < TABLES; t++) {
            for (int cell = 0; cell < ROWS * COLS; cell++) {
                values[t][cell] = value(ve[t], cell);
            }
        }
        return fuel(values, trims);
    }

    static double[][] fuel(double[][] ve, double[][][] trims) {
        double[][] fuel = new double[TABLES][];
        for (int t = 0; t < TABLES; t++) {
            double[] points = new double[ROWS * COLS * 4];
            int n = 0;
            for (int row = 0; row < ROWS; row++) {
                for (int col = 0; col < COLS; col++) {
                    for (int k = 0; k < 4; k++) {
                        int r2 = Math.min(ROWS - 1, row + (k == 2 || k == 3 ? 1 : 0));
                        int c2 = Math.min(COLS - 1, col + (k == 1 || k == 3 ? 1 : 0));
                        double v = 0;
                        double trim = 0;
                        int[][] corners = {{row, col}, {row, c2}, {r2, col}, {r2, c2}};
                        for (int[] corner : corners) {
                            v += ve[t][corner[0] * COLS + corner[1]] / 4;
                            trim += trims[t][corner[0]][corner[1]] / 4;
                        }
                        points[n++] = v * (1 + trim);
                    }
                }
            }
            fuel[t] = points;
        }
        return fuel;
    }

    /** One run: the model, the record, the sequence and what was promised. */
    private static final class Run {
        final Random random;
        final ModelEcu ecu;
        final Node settings = new Node();
        @Nullable
        VeTrimDebt record;
        /** Where each of the record's trims comes from, and the newest stamp when they were read. */
        int[][][] recordTags;
        int recordStamp;
        /** Checks after DONE that found the old trims recognisable and cleared them; that found none and left them. */
        int oldCleared;
        int honestKept;
        @Nullable
        VeApplySequence sequence;
        @Nullable
        VeTrimMove.Plan plan;
        /** No point may get less fuel than this; null after an operator's edit, Undo, Redo, or Burn and key cycle. */
        @Nullable
        double[][] floor;
        /** What the ECU needs per cell: the fuel before the first Start. */
        final double[][] need;
        /** The trims in the ECU's RAM were cleared on this connection by a move or the record's check. */
        boolean clearedHere;
        /** The pane's check of the record ran on this connection. */
        Object checkedOn;
        double time;
        int presses;
        /** What the last sequence said, for a failure. */
        String said = "";
        /** The events so far, for a failure. */
        final StringBuilder history = new StringBuilder();
        int done;
        int stops;

        Run(long seed) {
            random = new Random(seed);
            ConfigurationImage image = new ConfigurationImage(IMAGE_SIZE, ByteOrder.LITTLE_ENDIAN);
            double[][][] trims = zero();
            int sign = random.nextInt(3);
            need = new double[TABLES][ROWS * COLS];
            for (int t = 0; t < TABLES; t++) {
                byte[] table = new byte[ROWS * COLS * CELL];
                for (int cell = 0; cell < ROWS * COLS; cell++) {
                    set(table, cell, 30 + random.nextInt(600) / 10.0);
                    // Learned trims, settled: as the firmware leaves them, at half of the correction needed (float32),
                    // some never learned, some at a limit.
                    boolean positive = sign == 0 || sign == 2 && random.nextBoolean();
                    int kind = random.nextInt(10);
                    double trim = kind < 2 ? 0 : kind == 2 ? (positive ? MAX_ADD : MAX_REMOVE)
                        : (float) ((positive ? 1 : -1) * (0.002 + 0.14 * random.nextDouble()));
                    trims[t][cell / COLS][cell % COLS] = trim;
                    need[t][cell] = value(table, cell) * (1 + trim) * (1 + trim);
                }
                System.arraycopy(table, 0, image.getContent(), OFFSETS[t], table.length);
            }
            ecu = new ModelEcu(image, trims, random);
            ecu.storageHeld = random.nextInt(4) == 0;
            ecu.loadError = random.nextInt(4) != 0;
        }

        byte[][] ve(ConfigurationImage image) {
            byte[][] ve = new byte[TABLES][];
            for (int t = 0; t < TABLES; t++) {
                ve[t] = image.getRange(OFFSETS[t], ROWS * COLS * CELL);
            }
            return ve;
        }

        double[][] fuelNow() {
            return fuel(ve(ecu.ram), ecu.trims);
        }

        /** What the pane does on Start: finish the recorded move, or make a fresh plan from what the ECU runs now. */
        void press(boolean learned) {
            if (sequence != null && sequence.busy() || !ecu.engineStopped() || ecu.manual) {
                // The pane refuses: the move needs the engine stopped and automatic writes.
                return;
            }
            presses++;
            double[][][] read = copy(ecu.trims);
            if (ecu.trimLoad(read) != VeLtftTrims.Load.LOADED) {
                return;
            }
            byte[][] veNow = ve(ecu.ram);
            // As the pane: a record not resumed stays until a fresh plan's record replaces it.
            boolean resume = record != null && VeTrimDebt.resumes(record.check(veNow, read));
            double[][] fuelAtPress = fuelNow();
            boolean overwrite = false;
            if (resume) {
                plan = record.plan(OFFSETS, CELL_SIZES);
                overwrite = plan.classify(ecu.ram, ecu.working) == VeTrimMove.Ve.OTHER;
            } else {
                if (VeTrimMove.within(read, VeApplyPlan.NO_TRIM) && !learned) {
                    return;
                }
                if (!Arrays.deepEquals(veNow, ve(ecu.working))) {
                    // The pane refuses until the ECU runs the working tune.
                    return;
                }
                byte[][] target = new byte[TABLES][];
                byte[][] between = new byte[TABLES][];
                for (int t = 0; t < TABLES; t++) {
                    target[t] = veNow[t].clone();
                    between[t] = veNow[t].clone();
                    for (int cell = 0; cell < ROWS * COLS; cell++) {
                        double change = learned && random.nextInt(4) == 0 ? 1 + (random.nextInt(11) - 5) / 100.0 : 1;
                        double v = value(veNow[t], cell);
                        set(target[t], cell, v * (1 + read[t][cell / COLS][cell % COLS]) * change);
                        if (value(target[t], cell) > v) {
                            set(between[t], cell, value(target[t], cell));
                        }
                        if (change == 1) {
                            // A fresh plan keeps the present fuel, but for the stored rounding.
                            assertEquals(v * (1 + read[t][cell / COLS][cell % COLS]), value(target[t], cell), 0.05 + 1e-9);
                        }
                    }
                }
                plan = new VeTrimMove.Plan(veNow, between, target, read, OFFSETS, CELL_SIZES);
                // As the pane: a chained move carries over trims the flash may still hold.
                record = VeTrimDebt.next(record, veNow, read, target, between);
                recordTags = copy(ecu.tags);
                recordStamp = ecu.stamp;
            }
            if (overwrite || !Arrays.deepEquals(veNow, ve(ecu.working))) {
                // Finishing over the operator's own edits, as they confirmed, or Tuning still sends theirs: their
                // edit sets the floor aside until the next press.
                floor = null;
            } else if (floor == null || !resume) {
                double[][] target = fuel(plan.target, zero());
                // Trims learned since a clear, within its tolerance, are the ECU's own and stay on top.
                double[][] kept = fuel(plan.target, VeTrimMove.within(read, VeTrimMove.CLEARED_TRIM) ? read : zero());
                floor = new double[TABLES][];
                for (int t = 0; t < TABLES; t++) {
                    floor[t] = new double[target[t].length];
                    for (int i = 0; i < target[t].length; i++) {
                        floor[t][i] = Math.min(fuelAtPress[t][i], Math.min(target[t][i], kept[t][i]));
                    }
                }
            }
            history.append("[resume=").append(resume).append(" V=").append(plan.classify(ecu.ram, ecu.working))
                .append(" kind=").append(plan.kind(ve(ecu.ram))).append(" T=").append(VeTrimMove.trims(plan.trims, read, true))
                .append(" ow=").append(overwrite).append("] ");
            record.moving = true;
            clearedHere = false;
            checkedOn = ecu.connection;
            sequence = new VeApplySequence(plan, 0, true, overwrite, ecu);
            sequence.start(time);
            settle();
        }

        /** After the sequence acted: DONE updates the record, as the pane does. */
        void settle() {
            if (sequence == null || sequence.busy()) {
                return;
            }
            said = sequence.message();
            if (sequence.phase() == VeApplySequence.Phase.APPLIED && record.moving) {
                record.moving = false;
                record.saved = false;
                clearedHere = true;
                done++;
                assertArrayEquals(plan.target, plan.ve(ecu.ram), "DONE with the target in RAM");
                assertArrayEquals(plan.target, plan.ve(ecu.working), "DONE with the target in Tuning");
                assertTrue(VeTrimMove.within(ecu.trims, VeTrimMove.CLEARED_TRIM), "DONE with the trims cleared");
            } else if (sequence.phase() == VeApplySequence.Phase.FAILED && record.moving) {
                stops++;
                checkMessage(sequence.message());
                record.moving = true;
            }
            sequence = null;
        }

        /** The STOP message says true things about the VE and the trims at this moment. */
        void checkMessage(String message) {
            assertTrue(message.contains("press Start live tuning again to finish."), message);
            byte[][] ve = plan.ve(ecu.ram());
            if (ve == null) {
                assertTrue(message.contains("It is not known which VE the ECU runs now."), message);
                return;
            }
            VeTrimMove.Ve kind = plan.kind(ve);
            String[] runs = {"runs the VE from before", "runs the in-between VE", "runs the new VE", "runs a mix",
                "runs VE tables changed outside"};
            assertTrue(message.contains(runs[kind.ordinal()]), kind + ": " + message);
            if (ecu.learnedSinceRead) {
                return;
            }
            if (message.contains("still count on top")) {
                assertTrue(VeTrimMove.same(plan.trims, ecu.trims), message);
            }
            if (message.contains("trims are cleared")) {
                assertTrue(VeTrimMove.within(ecu.trims, VeTrimMove.CLEARED_TRIM), message);
            }
            double[][] fuel = fuelNow();
            double[][] before = fuel(plan.old, plan.trims);
            double[][] target = fuel(plan.target, zero());
            for (int t = 0; t < TABLES; t++) {
                for (int i = 0; i < fuel[t].length; i++) {
                    double f = fuel[t][i];
                    if (message.contains("fuel is as before")) {
                        assertEquals(before[t][i], f, CLAIM * before[t][i], message);
                    }
                    if (message.contains("no cell gets less fuel than before Start, some get more")) {
                        assertTrue(f >= before[t][i] * (1 - CLAIM), message);
                    }
                    if (message.contains("no cell gets less fuel than planned")) {
                        assertTrue(f >= target[t][i] * (1 - CLAIM), message);
                    }
                    if (message.contains("fuel is as planned")) {
                        assertEquals(target[t][i], f, CLAIM * target[t][i], message);
                    }
                    if (message.contains("if they are the moved ones or cleared, no cell gets less fuel")
                            && VeTrimMove.trims(plan.trims, ecu.trims, true) != VeTrimMove.Trims.OTHER) {
                        assertTrue(f >= Math.min(before[t][i], target[t][i]) * (1 - CLAIM), message);
                    }
                }
            }
        }

        /**
         * The pane checks the record on every new connection while no move runs. After a DONE, with the load proven:
         * (a) old trims back on a burned VE that contains them are cleared when they can be recognised: enough cells
         * that say something hold exactly the moved value ({@link #recognisable}); (b) trims of which none comes from
         * before the move are never cleared.
         */
        void connectionCheck() {
            if (record == null || ecu.connection == null || ecu.connection == checkedOn
                    || sequence != null && sequence.busy()) {
                return;
            }
            checkedOn = ecu.connection;
            clearedHere = false;
            boolean afterDone = !record.moving;
            boolean old = false;
            for (int t = 0; t < TABLES; t++) {
                for (int row = 0; row < ROWS; row++) {
                    for (int col = 0; col < COLS; col++) {
                        old |= ecu.trims[t][row][col] != 0 && ecu.tags[t][row][col] <= recordStamp;
                    }
                }
            }
            boolean recognisable = recognisable();
            boolean contains = record.containsTrims(ve(ecu.ram));
            int resets = ecu.resets;
            ecu.immediate = true;
            VeTrimDebtCheck check = new VeTrimDebtCheck(record, ecu, this::ve);
            check.start(time);
            ecu.immediate = false;
            if (afterDone && check.result() != null) {
                if (recognisable && contains) {
                    assertEquals(VeTrimDebt.Check.CLEAR, check.result(), "old trims back on a VE that contains them: "
                        + check.message() + " after " + history);
                    assertTrue(VeTrimMove.within(ecu.trims, VeApplyPlan.NO_TRIM), check.message());
                    oldCleared++;
                }
                if (!old) {
                    assertEquals(resets, ecu.resets, "trims learned after the move were cleared: " + check.message()
                        + " after " + history);
                    honestKept++;
                }
            }
            if (check.result() == VeTrimDebt.Check.BELONG || check.result() == VeTrimDebt.Check.NEVER_BURNED) {
                record = null;
            }
            clearedHere = check.mayStillOwe();
        }

        /**
         * At least three of the record's cells that say something hold exactly the trim the record moved (by where the
         * value comes from, not by its value), or all of them when there are fewer. A cell says nothing when its moved
         * trim is about zero, at a step of 0.1 % (limits, typed values) or shared with another cell.
         */
        private boolean recognisable() {
            double[][][] moved = record.flashTrims;
            int telling = 0;
            int back = 0;
            for (int t = 0; t < TABLES; t++) {
                for (int row = 0; row < ROWS; row++) {
                    for (int col = 0; col < COLS; col++) {
                        double value = moved[t][row][col];
                        boolean says = Math.abs(value * 1000 - Math.rint(value * 1000)) > 1e-3;
                        for (int t2 = 0; t2 < TABLES && says; t2++) {
                            for (int r2 = 0; r2 < ROWS; r2++) {
                                for (int c2 = 0; c2 < COLS; c2++) {
                                    says &= t2 == t && r2 == row && c2 == col || moved[t2][r2][c2] != value;
                                }
                            }
                        }
                        if (says) {
                            telling++;
                            if (ecu.tags[t][row][col] == recordTags[t][row][col]) {
                                back++;
                            }
                        }
                    }
                }
            }
            return telling > 0 && back >= Math.min(3, telling);
        }

        /**
         * A session of live tuning after DONE, as one confirmed write: every cell 5 % to 15 % richer or leaner, mostly
         * farther from the move than its trim; the record follows it as the pane does ({@link VeTrimDebt#wrote}).
         */
        void liveWrite() {
            history.append("LIVE ");
            byte[][] before = ve(ecu.ram);
            ecu.operatorEdit(image -> {
                for (int t = 0; t < TABLES; t++) {
                    byte[] ve = image.getRange(OFFSETS[t], ROWS * COLS * CELL);
                    for (int cell = 0; cell < ROWS * COLS; cell++) {
                        double change = 0.05 + 0.1 * random.nextDouble();
                        set(ve, cell, value(ve, cell) * (random.nextBoolean() ? 1 + change : 1 - change));
                    }
                    System.arraycopy(ve, 0, image.getContent(), OFFSETS[t], ve.length);
                }
            }, new Object());
            ecu.ram = ecu.working.clone();
            floor = null;
            if (record != null) {
                record.wrote(before, ve(ecu.ram));
            }
        }

        void burn() {
            ecu.ram = ecu.working.clone();
            ecu.flash = ecu.working.getContent().clone();
            if (record == null) {
                return;
            }
            byte[][] ve = ve(ecu.working);
            record.burned(ve);
            if (sequence == null && clearedHere && ecu.trimLoad(null) == VeLtftTrims.Load.LOADED
                    && record.savesAfterBurn(ve)) {
                ecu.save();
                record.saved = true;
            }
        }

        void checkFloor() {
            assertNull(ecu.violation);
            if (floor == null) {
                return;
            }
            double[][] fuel = fuelNow();
            for (int t = 0; t < TABLES; t++) {
                for (int i = 0; i < fuel[t].length; i++) {
                    assertTrue(fuel[t][i] >= floor[t][i] * (1 - TOLERANCE), "table " + t + " point " + i + ": "
                        + fuel[t][i] + " < " + floor[t][i] + " after " + history + "; trims " + VeTrimMove.trims(plan.trims, ecu.trims,
                        true) + ", VE " + plan.kind(ve(ecu.ram)));
                }
            }
        }

        void event(Event event) {
            history.append(event).append(sequence == null ? "" : "/" + sequence.phase()).append(' ');
            switch (event) {
                case TICK:
                    time += 0.5 + random.nextDouble() * 2;
                    ecu.upload();
                    if (ecu.rpm > 0) {
                        // The ECU's own closed loop moves fuel toward what the engine needs; the move never writes
                        // while the engine runs (checked on its own), and the next press sets the floor again.
                        floor = null;
                    }
                    ecu.learn(need);
                    if (sequence != null) {
                        sequence.tick(time);
                    }
                    break;
                case DELIVER:
                case LOSE:
                    ecu.deliver(event == Event.LOSE);
                    break;
                case ENGINE:
                    ecu.rpm = ecu.rpm > 0 ? 0 : 1500;
                    break;
                case KEY_CYCLE:
                    ecu.keyCycle();
                    clearedHere = false;
                    // The ECU drops what was not burned and runs its flash VE with the trims it saved, perhaps the
                    // cleared ones: the notices to burn before switching off and the record's check cover that.
                    floor = null;
                    break;
                case RECONNECT:
                    ecu.pending.clear();
                    ecu.connection = new Object();
                    clearedHere = false;
                    break;
                case HAND_EDIT:
                    int table = random.nextInt(TABLES);
                    int cell = random.nextInt(ROWS * COLS);
                    double change = 0.8 + random.nextDouble() * 0.4;
                    ecu.operatorEdit(image -> {
                        byte[] ve = image.getRange(OFFSETS[table], ROWS * COLS * CELL);
                        set(ve, cell, value(ve, cell) * change);
                        System.arraycopy(ve, 0, image.getContent(), OFFSETS[table], ve.length);
                    }, new Object());
                    floor = null;
                    break;
                case UNDO:
                case REDO:
                    Deque<ConfigurationImage> from = event == Event.UNDO ? ecu.undo : ecu.redo;
                    Deque<ConfigurationImage> to = event == Event.UNDO ? ecu.redo : ecu.undo;
                    if (!from.isEmpty()) {
                        to.push(ecu.working);
                        ecu.working = from.pop();
                        ecu.lastGroup = null;
                        floor = null;
                    }
                    break;
                case BURN:
                    burn();
                    break;
                case STORAGE_FREE:
                    double[][][] before = copy(ecu.trims);
                    ecu.storageFree();
                    if (!Arrays.deepEquals(before, ecu.trims)) {
                        // A late load of the stored trims ([tag:ve_trim_load]): the ECU's doing, said as UNPROVEN.
                        floor = null;
                    }
                    break;
                case STORAGE_HELD:
                    ecu.storageHeld = true;
                    break;
                case CONSOLE_RESTART:
                    // The sequence is gone; the record comes back from the preferences, which the pane writes on
                    // every change of it.
                    sequence = null;
                    ecu.pending.clear();
                    if (record != null) {
                        record.save(settings, "sig", new int[][]{{OFFSETS[0], ROWS * COLS * CELL},
                            {OFFSETS[1], ROWS * COLS * CELL}});
                    } else {
                        VeTrimDebt.clear(settings);
                    }
                    record = VeTrimDebt.load(settings);
                    checkedOn = null;
                    clearedHere = false;
                    break;
                case MANUAL:
                    ecu.manual = !ecu.manual;
                    break;
                case EDITS_REFUSED:
                    ecu.editsAllowed = !ecu.editsAllowed;
                    break;
                case ROAD:
                    // Away from the console: USB unplugged, a few rides with key cycles; then the console connects.
                    ecu.storageFree();
                    for (int ride = 0; ride < 3; ride++) {
                        ecu.keyCycle();
                        ecu.rpm = 1500;
                        for (int i = 0; i < 150; i++) {
                            ecu.learn(need);
                        }
                        ecu.rpm = 0;
                    }
                    ecu.keyCycle();
                    clearedHere = false;
                    floor = null;
                    break;
                case PRESS:
                    press(false);
                    break;
                default:
                    throw new IllegalStateException(event.toString());
            }
            settle();
            connectionCheck();
            checkFloor();
        }

        /** Answers and ticks, with the engine stopped, until the sequence ends. */
        void complete() {
            for (int i = 0; i < 30 && sequence != null; i++) {
                while (!ecu.pending.isEmpty()) {
                    event(Event.DELIVER);
                }
                event(Event.TICK);
            }
        }

        /** The operator does what the last message says, with the engine stopped, until the move is done. */
        void finish() {
            ecu.rpm = 0;
            ecu.manual = false;
            ecu.editsAllowed = true;
            while (!ecu.pending.isEmpty()) {
                ecu.deliver(false);
            }
            for (int i = 0; i < 30; i++) {
                event(Event.TICK);
                while (!ecu.pending.isEmpty()) {
                    event(Event.DELIVER);
                }
            }
            for (int attempt = 0; attempt < 4 && !settled(); attempt++) {
                if (ecu.trimLoad(copy(ecu.trims)) == VeLtftTrims.Load.UNPROVEN) {
                    // "Unplug USB, switch the ignition off and on, wait 10 seconds and plug USB in again."
                    ecu.storageFree();
                    event(Event.KEY_CYCLE);
                    ecu.working = ecu.ram.clone();
                    if (ecu.trimLoad(copy(ecu.trims)) == VeLtftTrims.Load.UNPROVEN) {
                        // Stored trims all zero cannot prove the load; with USB unplugged it has landed, and the
                        // operator goes on in the window that asks.
                        ecu.proof.accept(ecu.connection);
                    }
                }
                press(false);
                for (int i = 0; i < 30 && sequence != null; i++) {
                    while (!ecu.pending.isEmpty()) {
                        event(Event.DELIVER);
                    }
                    event(Event.TICK);
                }
            }
            assertTrue(settled(), "a dead end: " + said + " / check " + (record == null ? null
                : record.check(ve(ecu.ram), ecu.trims)) + " / load " + ecu.trimLoad(ecu.trims) + " / after " + history);
        }

        /**
         * Nothing is left to move: no trims count on top of the VE, and no recorded move waits to be finished or
         * written again; the VE is the move's target or the operator's own.
         */
        private boolean settled() {
            return VeTrimMove.within(ecu.trims, VeApplyPlan.NO_TRIM) && (record == null
                || !record.moving && !VeTrimDebt.resumes(record.check(ve(ecu.ram), ecu.trims)));
        }
    }

    @Test
    void theMoveIsNeverLeanAlwaysTellsTheTruthAndAlwaysFinishes() {
        Event[] events = Event.values();
        int[] weights = new int[events.length];
        Arrays.fill(weights, 2);
        weights[Event.TICK.ordinal()] = 30;
        weights[Event.DELIVER.ordinal()] = 30;
        weights[Event.LOSE.ordinal()] = 2;
        weights[Event.PRESS.ordinal()] = 4;
        int total = Arrays.stream(weights).sum();
        long runs = 0;
        long eventCount = 0;
        long done = 0;
        long stops = 0;
        long oldCleared = 0;
        long honestKept = 0;
        for (long seed = 1; seed <= RUNS; seed++) {
            Run run = new Run(seed);
            try {
                run.press(seed % 3 == 0);
                for (int i = 0; i < EVENTS; i++) {
                    int pick = run.random.nextInt(total);
                    int e = 0;
                    while (pick >= weights[e]) {
                        pick -= weights[e];
                        e++;
                    }
                    run.event(events[e]);
                    eventCount++;
                }
                run.finish();
            } catch (AssertionError e) {
                throw new AssertionError("seed " + seed + ": " + e.getMessage(), e);
            }
            runs++;
            done += run.done;
            stops += run.stops;
            oldCleared += run.oldCleared;
            honestKept += run.honestKept;
        }
        assertEquals(RUNS, runs);
        assertTrue(stops > RUNS, "the events stop many moves: " + stops);
        // Every run settles (checked in finish); most of them by a move that reached DONE.
        assertTrue(done > RUNS / 2, "moves done: " + done);
        // Both connection checks after DONE are exercised often.
        assertTrue(oldCleared > RUNS / 200, "old trims recognised and cleared: " + oldCleared);
        assertTrue(honestKept > RUNS / 10, "trims learned after the move kept: " + honestKept);
        System.out.println("VeApplyFuelModelTest: " + runs + " runs, " + eventCount + " events, " + done + " DONE, "
            + stops + " STOP, " + oldCleared + " old trims cleared, " + honestKept + " checks kept honest trims");
    }

    /**
     * After DONE and Burn: the save of the cleared trims lands, or it waits while USB holds the SD card and the key
     * cycle loads the old trims first; then rides away from the console (learning, saves, key cycles), over the old
     * trims or over cleared ones, and a connection. Every connection asserts (a) and (b) of
     * {@link Run#connectionCheck}. In half of the runs live tuning writes far from the move before the Burn: that VE
     * still counts as containing the trims.
     */
    @Test
    void afterDoneAndBurnOldTrimsBackAreClearedAndTrimsLearnedSinceAreKept() {
        long oldCleared = 0;
        long honestKept = 0;
        long live = 0;
        long liveContains = 0;
        for (long seed = 1; seed <= 2000; seed++) {
            Run run = new Run(seed);
            try {
                run.ecu.storageHeld = false;
                run.press(false);
                run.complete();
                if (run.done == 0) {
                    continue;
                }
                int variant = (int) (seed % 4);
                run.ecu.storageHeld = variant != 0;
                boolean liveTuned = seed % 8 >= 4 && run.record != null;
                if (liveTuned) {
                    run.liveWrite();
                }
                run.event(Event.BURN);
                if (liveTuned) {
                    live++;
                    liveContains += run.record != null && run.record.containsTrims(run.ve(run.ecu.ram)) ? 1 : 0;
                }
                if (variant != 0) {
                    // The save waits; the key cycle queues the load before it, so the old trims come back.
                    run.event(Event.KEY_CYCLE);
                    run.event(Event.STORAGE_FREE);
                }
                run.event(variant >= 2 ? Event.ROAD : Event.RECONNECT);
                if (variant == 3) {
                    run.event(Event.ROAD);
                }
                run.finish();
            } catch (AssertionError e) {
                throw new AssertionError("seed " + seed + ": " + e.getMessage(), e);
            }
            oldCleared += run.oldCleared;
            honestKept += run.honestKept;
        }
        assertTrue(oldCleared > 300, "old trims recognised and cleared: " + oldCleared);
        assertTrue(honestKept > 300, "trims learned after the move kept: " + honestKept);
        // A raised cell written back to exactly its trim-free value makes a Burn not count (VeTrimDebt#burned).
        assertTrue(live > 500 && liveContains > live * 0.95, "burned live-tuned VEs that contain the trims: "
            + liveContains + " of " + live);
        System.out.println("VeApplyFuelModelTest after DONE and Burn: " + oldCleared + " old trims cleared, "
            + honestKept + " checks kept honest trims, " + liveContains + " of " + live + " live-tuned VEs burned "
            + "contain the trims");
    }
}
