package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.ini.field.IniField;
import org.jetbrains.annotations.Nullable;

import java.nio.ByteOrder;

/**
 * Where the ECU keeps its learned long-term fuel trims (ltft_table_bank1/2, a page of their own, the VE tables'
 * shape) and how to read and clear them. The firmware multiplies each bank's fuel by 1 + trim while
 * ltft_correctionEnabled is on; the reset command clears both banks in RAM only, and the text command
 * {@link #SAVE_COMMAND} queues the cleared trims for flash.
 */
final class VeLtftTrims {
    static final String[] TABLES = {"ltft_table_bank1", "ltft_table_bank2"};
    static final String CORRECTION_ENABLED = "ltft_correctionEnabled";
    static final String RESET_COMMAND = "cmd_ltft_reset";
    static final String SAVE_COMMAND = "ltftwrite";
    static final String VE_OVERRIDE = "veOverrideMode";
    static final String FUEL_ALGORITHM = "fuelAlgorithm";
    /** veOverrideMode values: None, MAP, TPS. */
    static final double VE_OVERRIDE_NONE = 0;
    static final double VE_OVERRIDE_MAP = 1;
    static final double VE_OVERRIDE_TPS = 2;
    /** fuelAlgorithm values whose fueling load is MAP, TPS. */
    static final double SPEED_DENSITY = 0;
    static final double ALPHA_N = 2;
    /** The INI allows up to 35 %; anything beyond means the read went wrong. */
    static final double MAX_TRIM = 0.36;
    final ArrayIniField[] fields;
    /** TS page identifier, byte offset and length of the read that covers both tables. */
    final int page;
    final int offset;
    final int size;

    private VeLtftTrims(ArrayIniField[] fields) {
        this.fields = fields;
        page = fields[0].getPageIndex();
        int start = Integer.MAX_VALUE;
        int end = 0;
        for (ArrayIniField field : fields) {
            start = Math.min(start, field.getOffset());
            end = Math.max(end, field.getOffset() + field.getSize());
        }
        offset = start;
        size = end - start;
    }

    /** Null when the INI lacks either trim table or they are not on one page of their own. */
    @Nullable
    static VeLtftTrims of(IniFileModel ini) {
        ArrayIniField[] fields = new ArrayIniField[TABLES.length];
        for (int bank = 0; bank < TABLES.length; bank++) {
            IniField field = ini.findIniField(TABLES[bank]).orElse(null);
            if (!(field instanceof ArrayIniField) || field.getPageIndex() == 0
                    || field.getPageIndex() != (fields[0] == null ? field.getPageIndex() : fields[0].getPageIndex())) {
                return null;
            }
            fields[bank] = (ArrayIniField) field;
        }
        return new VeLtftTrims(fields);
    }

    /** The ECU adds the learned trims to the fuel. */
    static boolean correctionEnabled(IniFileModel ini, ConfigurationImage image) {
        Double enabled = VeAutotune.setting(ini, image, CORRECTION_ENABLED);
        return enabled != null && enabled >= 0.5;
    }

    /**
     * The firmware looks the trims up at the fueling load, the VE at the VE override's load: a trim cell belongs to
     * the VE cell with the same index only when both are the same load.
     */
    static boolean veUsesFuelingLoad(IniFileModel ini, ConfigurationImage image) {
        Double override = VeAutotune.setting(ini, image, VE_OVERRIDE);
        if (override == null || override == VE_OVERRIDE_NONE) {
            return true;
        }
        Double algorithm = VeAutotune.setting(ini, image, FUEL_ALGORITHM);
        return algorithm != null && (override == VE_OVERRIDE_MAP && algorithm == SPEED_DENSITY
            || override == VE_OVERRIDE_TPS && algorithm == ALPHA_N);
    }

    /** Output channels that tell whether the ECU loaded its stored trims. */
    static final String LOAD_PENDING = "ltftLoadPending";
    static final String LOAD_ERROR = "ltftLoadError";
    static final String HITS = "ltftCntHit";
    static final String SD_PRESENT = "sd_present";
    /** Seconds since the ECU started. */
    static final String UPTIME = "seconds";
    static final String[] LOAD_CHANNELS = {LOAD_PENDING, LOAD_ERROR, HITS, SD_PRESENT, UPTIME};

    /** Whether the trims in the ECU's RAM are the stored ones, as far as the console can tell. */
    enum Load {
        /** Loaded, or this firmware does not say. */
        LOADED,
        /** The ECU is still reading its stored trims. */
        PENDING,
        /**
         * The ECU gave up its wait for the stored trims, and nothing shows yet that they landed: no read showed them,
         * and the engine has not been seen to run on this connection.
         */
        UNPROVEN
    }

    /**
     * After the firmware gives up waiting for the stored trims (5 s after engine start) it runs with zero trims,
     * but the read request stays queued and runs whenever the storage becomes free. A late load is proven when a
     * trim is not zero although nothing was learned since start, or when there is no SD card to load from. The firmware
     * never clears ltftLoadError, so with the error on this rule alone cannot see a load of zeros or one followed by
     * learning; {@link Proof} also counts the engine having run.
     * @param latest the newest live frame
     * @param trims the trims last read, or null
     */
    static Load load(java.util.Map<String, Double> latest, @Nullable double[][][] trims) {
        double pending = VeAutotuneFrame.value(latest, LOAD_PENDING);
        double error = VeAutotuneFrame.value(latest, LOAD_ERROR);
        if (pending >= 0.5) {
            return Load.PENDING;
        }
        if (!(error >= 0.5)) {
            return Load.LOADED;
        }
        if (VeAutotuneFrame.value(latest, SD_PRESENT) == 0) {
            return Load.LOADED;
        }
        return shown(latest, trims) ? Load.LOADED : Load.UNPROVEN;
    }

    /** Some trim is not zero although nothing was learned since start: the stored trims have landed. */
    private static boolean shown(java.util.Map<String, Double> latest, @Nullable double[][][] trims) {
        boolean anyTrim = false;
        for (double[][] bank : trims == null ? new double[0][][] : trims) {
            for (double[] row : bank) {
                for (double trim : row) {
                    anyTrim |= Math.abs(trim) > VeApplyPlan.NO_TRIM;
                }
            }
        }
        return anyTrim && VeAutotuneFrame.value(latest, HITS) == 0;
    }

    /**
     * [tag:ve_trim_load] What a connection proved about the load. The firmware queues one read of the stored trims per
     * power-up: once a read was proven LOADED, that read was served, and no later load can come on the same
     * connection. So a proof holds for the whole connection, also after a reset zeroed the trims and the hit count, or
     * learning raised it. The firmware sets ltftLoadError on nearly every power-up with an SD card, because its 5 s
     * wait is counted from an engine start that has not happened, while the card registers later.
     * One read of the stored trims is queued per power-up. A flash chip serves it within a second of ignition on, so
     * once the engine has run ({@link #RUN_SECONDS}, or a hit counted) the trims the ECU shows are the real ones, for
     * the whole connection. The one case this does not cover: a board that keeps its trims on the SD card alone while
     * USB holds the card; accepted.
     */
    static final class Proof {
        @Nullable
        private Object provenOn;
        @Nullable
        private Object acceptedOn;
        /** [tag:ve_trim_load] The engine counts as run after this long at {@link VeLeanRescue#MIN_RPM} or more. */
        static final double RUN_SECONDS = 2;
        /** A longer step between two frames starts the run again: what happened in it was not seen. */
        static final double RUN_GAP_SECONDS = LiveChannelFeed.STALE_MILLIS / 1000.0;
        /** The engine has run on this connection. */
        @Nullable
        private Object ranOn;
        /** A read on this connection showed stored trims that had landed. */
        @Nullable
        private Object landedOn;
        @Nullable
        private Object runningOn;
        private double runningSince;
        private double runningLast;
        @Nullable
        private Object uptimeOn;
        private double uptime;
        private int restarts;

        /**
         * One live frame.
         * @return whether the engine counts as run on this connection from this frame on, and did not before
         */
        boolean frame(VeAutotuneFrame frame, @Nullable Object connection) {
            if (connection == null || frame.values.isEmpty()) {
                return false;
            }
            double up = frame.get(UPTIME);
            if (connection == uptimeOn && up < uptime) {
                // The ECU restarted on a link that outlived it.
                forget();
            }
            if (!Double.isNaN(up)) {
                uptimeOn = connection;
                uptime = up;
            }
            if (frame.get(LOAD_PENDING) >= 0.5) {
                // The ECU powered up again and queued a new read.
                forget();
                return false;
            }
            boolean running = frame.get(VeSampleGates.RPM) >= VeLeanRescue.MIN_RPM;
            double step = frame.time - runningLast;
            if (!running) {
                runningOn = null;
            } else if (connection != runningOn || !(step >= 0 && step <= RUN_GAP_SECONDS)) {
                runningOn = connection;
                runningSince = frame.time;
            }
            runningLast = frame.time;
            // The ECU counts a hit only while it learns, so only once the engine ran.
            boolean ran = frame.get(HITS) > 0 || running && frame.time - runningSince >= RUN_SECONDS;
            if (connection == ranOn || !ran) {
                return false;
            }
            ranOn = connection;
            return true;
        }

        /** Counts what {@link #forget} was told: trims read at another count are of a power-up before. */
        int restarts() {
            return restarts;
        }

        /** The ECU restarted: what was known, and every read of the trims so far, is about the power-up before. */
        void forget() {
            restarts++;
            provenOn = null;
            acceptedOn = null;
            ranOn = null;
            landedOn = null;
            runningOn = null;
        }

        /**
         * A read of the trims taken now may be from before the stored ones landed: the ECU gave up its wait for them
         * (ltftLoadError), the engine has not run on this connection, and no read showed them. Also without an SD card,
         * as a flash chip serves them only once the ignition is on.
         */
        boolean beforeRun(java.util.Map<String, Double> latest, @Nullable Object connection) {
            return connection != null && connection != ranOn && connection != landedOn
                && VeAutotuneFrame.value(latest, LOAD_ERROR) >= 0.5;
        }

        private void landed(java.util.Map<String, Double> latest, @Nullable double[][][] trims, Object connection) {
            if (!latest.isEmpty() && shown(latest, trims)) {
                landedOn = connection;
            }
        }

        /**
         * @param latest the newest live frame; an empty one proves nothing
         * @param connection the connection the trims were read on, or null
         */
        Load load(java.util.Map<String, Double> latest, @Nullable double[][][] trims, @Nullable Object connection) {
            Load load = VeLtftTrims.load(latest, trims);
            if (connection == null) {
                return load;
            }
            if (load != Load.PENDING) {
                landed(latest, trims, connection);
            }
            if (load == Load.LOADED && !latest.isEmpty()) {
                provenOn = connection;
            }
            return load == Load.UNPROVEN && (connection == provenOn || connection == ranOn || connection == acceptedOn)
                ? Load.LOADED : load;
        }

        /**
         * [tag:ve_lean_rescue] The load is proven for these trims on this connection, not only accepted by the user: no
         * stored trims can land over them later.
         */
        boolean proven(java.util.Map<String, Double> latest, @Nullable double[][][] trims, @Nullable Object connection) {
            Load load = VeLtftTrims.load(latest, trims);
            if (connection == null || load == Load.PENDING) {
                return false;
            }
            landed(latest, trims, connection);
            if (load == Load.LOADED && !latest.isEmpty()) {
                provenOn = connection;
            }
            return connection == provenOn || connection == ranOn;
        }

        /** The user chose to go on on this connection although a load may still land later. */
        void accept(@Nullable Object connection) {
            acceptedOn = connection;
        }

        boolean accepted(@Nullable Object connection) {
            return connection != null && connection == acceptedOn;
        }
    }

    /** The INI's reset command as opcode and payload bytes, or null when the INI has none. */
    @Nullable
    static byte[] resetCommand(IniFileModel ini) {
        String text = ini.getControllerCommands().get(RESET_COMMAND);
        byte[] bytes = text == null ? null : CalibrationDialogWidget.decodeIniCommandBytes(text);
        return bytes == null || bytes.length < 1 ? null : bytes;
    }

    /**
     * Trims per bank as fractions, [bank][row][col] in the VE tables' orientation; null when the data is short or a
     * value is not a plausible trim.
     * @param data the bytes from {@link #offset}, {@link #size} long
     * @param order [tag:image_byte_order] the byte order of the main page
     */
    @Nullable
    double[][][] parse(@Nullable byte[] data, ByteOrder order) {
        if (data == null || data.length != size) {
            return null;
        }
        byte[] bytes = new byte[offset + size];
        System.arraycopy(data, 0, bytes, offset, size);
        ConfigurationImage image = new ConfigurationImage(bytes, order);
        double[][][] trims = new double[fields.length][][];
        for (int bank = 0; bank < fields.length; bank++) {
            Double[][] values = ConfigurationImageGetterSetter.getArrayValues(fields[bank], image);
            trims[bank] = new double[values.length][];
            for (int row = 0; row < values.length; row++) {
                trims[bank][row] = new double[values[row].length];
                for (int col = 0; col < values[row].length; col++) {
                    double trim = values[row][col] / fields[bank].getMultiplier();
                    if (!(Math.abs(trim) <= MAX_TRIM)) {
                        return null;
                    }
                    trims[bank][row][col] = trim;
                }
            }
        }
        return trims;
    }

    /**
     * [tag:ve_lean_rescue] Where one trim cell sits on {@link #page} and the bytes that set it to exactly 0, the only
     * value the console ever writes to a trim.
     */
    static final class ZeroCell {
        /** The cell it is meant for: the bank counted from 1. */
        final int bank;
        final int row;
        final int col;
        /** The TS page identifier, the byte offset on it and the bytes to write there. */
        final int page;
        final int offset;
        final byte[] bytes;

        ZeroCell(int bank, int row, int col, int page, int offset, byte[] bytes) {
            this.bank = bank;
            this.row = row;
            this.col = col;
            this.page = page;
            this.offset = offset;
            this.bytes = bytes;
        }
    }

    /**
     * @param bank counted from 1, as {@link VeAutotune#trimBank}
     * @param order [tag:image_byte_order] the byte order of the main page
     * @return null for a bank or cell the tables do not have, and for a table whose INI shifts its values (a
     *         translation), which {@link #parse} does not read either
     */
    @Nullable
    ZeroCell zeroCell(int bank, int row, int col, ByteOrder order) {
        if (bank < 1 || bank > fields.length) {
            return null;
        }
        ArrayIniField field = fields[bank - 1];
        if (row < 0 || col < 0 || row >= field.getRows() || col >= field.getCols() || field.getTranslate() != 0
                || field.getTranslateExpression() != null) {
            return null;
        }
        int size = field.getType().getStorageSize();
        byte[] bytes = new byte[size];
        ConfigurationImage.setScalarValue(java.nio.ByteBuffer.wrap(bytes).order(order), field.getType(), "0",
            com.rusefi.config.Field.NO_BIT_OFFSET, field.getMultiplier(), 0);
        return new ZeroCell(bank, row, col, page, field.getOffset(row, col), bytes);
    }

    /** Reads part of the trims' page: {@code size} bytes from {@code offset}; null when the read failed. */
    interface PieceReader {
        @Nullable
        byte[] read(int offset, int size);
    }

    /** The answer of {@link #readGivingWay} that stopped for an upload. */
    static final byte[] GAVE_WAY_BYTES = new byte[0];

    /**
     * [tag:ve_trim_floor] Reads {@code size} bytes from {@code offset} in pieces of at most {@code piece} bytes, and
     * before each piece asks {@code giveWay}: once it says an upload waits, no further piece is read, so the upload
     * waits for at most the piece on the link.
     * @return the bytes; null when a piece failed; {@link #GAVE_WAY_BYTES} when it gave way
     */
    @Nullable
    static byte[] readGivingWay(PieceReader reader, int offset, int size, int piece,
                                java.util.function.BooleanSupplier giveWay) {
        byte[] data = new byte[size];
        int step = Math.max(1, piece);
        for (int done = 0; done < size; done += step) {
            if (giveWay.getAsBoolean()) {
                return GAVE_WAY_BYTES;
            }
            int count = Math.min(step, size - done);
            byte[] part = reader.read(offset + done, count);
            if (part == null || part.length != count) {
                return null;
            }
            System.arraycopy(part, 0, data, done, count);
        }
        return data;
    }
}
