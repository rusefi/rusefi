package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Carries one Apply, or the trim move of live tuning's Start, to the ECU; driven by {@link #tick} on one thread (the
 * EDT in the console). A plan without learned trims is written as one undo step and confirmed once the ECU's RAM holds
 * it. A plan with learned trims is a move ([tag:ve_trim_move]): with the engine stopped, the sequence reads the facts,
 * asks {@link TrimMove#next} and does what it says, until DONE or a STOP. A STOP is final; pressing Start or Apply
 * again is the only way on. What the ECU's flash holds afterwards is the record's business ({@link TrimDebt}).
 */
public final class ApplySequence {
    /** The ECU as the sequence needs it. Callbacks come back on the sequence's thread. */
    public interface Ecu {
        /** Edits the working tune as one undo step; false when Tuning takes no edits now. */
        boolean edit(Consumer<ConfigurationImage> edit);

        /** Edits the working tune; edits of one group that follow each other share one undo step; false as above. */
        default boolean edit(Consumer<ConfigurationImage> edit, Object group) {
            return edit(edit);
        }

        @Nullable
        ConfigurationImage working();

        /** What the ECU's RAM holds as far as the console knows; null while not connected. */
        @Nullable
        ConfigurationImage ram();

        /** Identity of the current connection, null while not connected; another one after a reconnect. */
        @Nullable
        Object connection();

        /** Edits wait for Write in Tuning. */
        boolean manualWrite();

        /** Fresh live data shows RPM 0 with the ECU powered. */
        boolean engineStopped();

        /** The trims per bank as fractions, or null when the read failed. */
        void readTrims(Consumer<double[][][]> result);

        /** The answer of a {@link #readTrims(Consumer, java.util.function.BooleanSupplier)} that gave way. */
        double[][][] GAVE_WAY = new double[0][][];

        /**
         * [tag:ve_trim_floor] A live read of the trims that gives way to a VE upload: it reads in pieces and, once
         * {@code giveWay} says an upload waits, stops before the next piece and answers {@link #GAVE_WAY}.
         */
        default void readTrims(Consumer<double[][][]> result, java.util.function.BooleanSupplier giveWay) {
            readTrims(result);
        }

        /**
         * Whether trims read now are the ones the ECU keeps ([tag:ve_trim_load]): PENDING while it may still load its
         * stored trims over them, or cannot tell yet; UNPROVEN when it gave up its wait for them and nothing shows that
         * they landed: no read showed them, nor has the engine run on this connection. Once a read showed them or the
         * engine has run, and also once the user accepted the risk on this connection, they count as LOADED.
         * @param read the trims just read, or null
         */
        default LtftTrims.Load trimLoad(@Nullable double[][][] read) {
            return LtftTrims.Load.LOADED;
        }

        /** Sends the reset command; false when the ECU did not answer. */
        void resetTrims(Consumer<Boolean> result);

        /** Asks the ECU to save the trims to flash; false when it did not take the command. */
        void saveTrims(Consumer<Boolean> result);

        /**
         * [tag:ve_lean_rescue] Whether the trims read are the ones the ECU keeps, proven on this connection or the engine
         * has run on it ([tag:ve_trim_load]): no stored trims can land over them later. A risk the user accepted does
         * not count.
         * @param read the trims just read, or null
         */
        default boolean trimsLoadProven(@Nullable double[][][] read) {
            return trimLoad(read) == LtftTrims.Load.LOADED;
        }

        /**
         * [tag:ve_lean_rescue] Where one cell of a bank's trims sits in the ECU and the bytes that set it to exactly 0
         * ({@link LtftTrims#zeroCell}); null when this ECU's trims cannot be written.
         * @param bank counted from 1
         */
        @Nullable
        default LtftTrims.ZeroCell zeroCell(int bank, int row, int col) {
            return null;
        }

        /**
         * [tag:ve_lean_rescue] Writes the bytes of {@code cell} at its offset on its page of the ECU's RAM, in one
         * request on the link, sent once; false when the ECU did not acknowledge it. Whether the ECU holds it, a read
         * decides.
         * @param stillWanted asked on the link's thread right before the request goes out: when false by then, nothing
         *                    is sent and the answer is null
         */
        default void zeroTrimCell(LtftTrims.ZeroCell cell, java.util.function.BooleanSupplier stillWanted,
                                  Consumer<Boolean> result) {
            result.accept(false);
        }

        /**
         * [tag:ve_keep_armed] Writes {@code bytes} at {@code offset} of the main page of the ECU's RAM in one request
         * on the link, sent once, and only when the console's copy of the ECU's RAM holds exactly these bytes there
         * as the request gets the link: no value changes, and the ECU's tuning detector starts its 20 s anew. Nothing
         * goes through Tuning: no edit, no undo step, no upload, and the console's copy of the RAM stays as it is.
         * @param stillWanted asked on the link's thread right before the request goes out
         * @param result what the ECU said to it; null when nothing was sent
         */
        default void keepArmed(int offset, byte[] bytes, java.util.function.BooleanSupplier stillWanted,
                               Consumer<KeepArmed.Answer> result) {
            result.accept(null);
        }
        /**
         * [tag:ve_burn] Requests a burn. The caller reports completion separately.
         * @param failed gets the reason when it could not be sent or failed
         */
        default void burn(Consumer<String> failed) {
            failed.accept("This connection has no burn.");
        }

        /** [tag:ve_burn] False while {@link #working} is still the tune of another ECU than the connected one. */
        default boolean tuneTakenIn() {
            return true;
        }

        /** [tag:ve_burn] A Burn, Tuning's own included, is not through yet: {@link #burn} would be refused. */
        default boolean burnRunning() {
            return false;
        }
    }

    enum Phase {
        /** Waiting until the ECU's RAM holds the working tune's VE. */
        SENDING,
        /** Reading the learned trims. */
        READING,
        /** The reset command is out. */
        CLEARING,
        /** Done: the plan's VE runs, and moved trims are cleared. */
        APPLIED,
        /** Stopped; the message says what the ECU runs and what to do. */
        FAILED
    }

    /** An ECU answer that takes longer counts as none (outside a move, which has one deadline). */
    static final double ANSWER_SECONDS = 10;
    static final String MOVED_FOR_LIVE = "Trims moved. Start the engine.";
    /** A move that applied no collected data is done. */
    static final String MOVED_ONLY = "Trims moved into the VE and cleared.";
    static final String UNDO_OLD_VE = "Undo in Tuning brings the old VE back, but not the cleared trims.";
    static final String BURNED = "Burned. The new VE is kept.";
    static final String UNDONE = "Most cells Apply changes hold their value from before it again, after an Undo in "
        + "Tuning, so the ECU runs about as before this Apply. Redo in Tuning, or apply again, to bring the changes back.";
    static final String MANUAL = "Moving the learned trims needs automatic writes. Switch Tuning to automatic write "
        + "mode (the write mode button in Tuning's toolbar)";

    @Nullable
    private final ApplyPlan plain;
    @Nullable
    private final TrimMove.Plan move;
    private final Ecu ecu;
    private final boolean forLive;
    private final int cells;
    /** The operator chose to write over VE tables changed outside the move. */
    private final boolean overwrite;
    @Nullable
    private final Object connection;
    /** The undo step the writes share. */
    private final Object group = new Object();
    private Phase phase = Phase.SENDING;
    private String message = "";
    /** Bumped whenever an answer of an earlier request must be ignored. */
    private int request;
    /** Writes and clears of a move; 1 while the flash holds a plain Apply's VE. */
    private int steps;
    private boolean requireReviewedTrims;

    ApplySequence requireReviewedTrims() {
        requireReviewedTrims = true;
        return this;
    }
    /** The end of a move; for a plain Apply, when its upload counts as slow. */
    private double deadline = Double.POSITIVE_INFINITY;
    private double lastTick;
    /** The trims as last read; UNKNOWN after a reset went out. */
    private TrimMove.Trims known = TrimMove.Trims.UNKNOWN;
    /** The VE tables of the working tune after this sequence's last write; null before. */
    @Nullable
    private byte[][] lastWrite;

    /** An Apply that moves no trims. */
    ApplySequence(ApplyPlan plain, Ecu ecu) {
        this.plain = plain;
        move = null;
        this.ecu = ecu;
        forLive = false;
        cells = plain.learnedCells();
        overwrite = false;
        connection = ecu.connection();
    }

    /** Said after a move that applied no data, before the Undo sentence; null for none. */
    @Nullable
    private String doneNote;
    /** The tuner started this move with the Move trims button: its texts name that button too. */
    private boolean fromMoveButton;

    /** {@link #doneNote}; set before {@link #start}. */
    ApplySequence note(@Nullable String note) {
        doneNote = note;
        return this;
    }

    /** {@link #fromMoveButton}; set before {@link #start}. */
    ApplySequence fromMoveButton() {
        fromMoveButton = true;
        return this;
    }

    /**
     * A move of learned trims.
     * @param cells the cells the ride data changes; 0 for live tuning's Start and for finishing a recorded move
     */
    ApplySequence(TrimMove.Plan move, int cells, boolean forLive, boolean overwrite, Ecu ecu) {
        plain = null;
        this.move = move;
        this.ecu = ecu;
        this.forLive = forLive;
        this.cells = cells;
        this.overwrite = overwrite;
        connection = ecu.connection();
    }

    /** Why a move does not run with the engine running, in the order of the steps. */
    static String stopEngine(boolean live) {
        return stopEngine(live ? "Start live tuning" : "Apply to ECU");
    }

    /** @param button the button to press again, such as "Move trims or Apply to ECU" */
    static String stopEngine(String button) {
        return "Stop the engine, leave the ignition on and press " + button + " again: the learned trims are then "
            + "moved into the VE, which takes a few seconds. Then start the engine.";
    }

    /** The buttons that finish a move started with Move trims. */
    static final String MOVE_OR_APPLY = "Move trims or Apply to ECU";

    void start(double now) {
        lastTick = now;
        if (move == null) {
            if (!ecu.edit(plain::write)) {
                fail("Tuning did not take the new VE, so nothing changed. It takes no edits while a tune is reviewed or "
                    + "firmware is updated; try again when that is done.");
                return;
            }
            lastWrite = plain.veBytes(ecu.working());
            deadline = now + ANSWER_SECONDS;
            tick(now);
            return;
        }
        deadline = now + TrimMove.SECONDS;
        read(false);
    }

    Phase phase() {
        return phase;
    }

    public String message() {
        return message;
    }

    /** Still needs ticks. */
    public boolean busy() {
        return phase == Phase.SENDING || phase == Phase.READING || phase == Phase.CLEARING;
    }

    boolean movesTrims() {
        return move != null;
    }

    /** The plan of an Apply without trims; null for a move. */
    @Nullable
    ApplyPlan plain() {
        return plain;
    }

    /** A move that sent no write and no clear: the ECU runs what it ran before. */
    boolean changedNothing() {
        return move != null && steps == 0;
    }

    /** The working tune changed: an Apply without trims says an Undo and a Redo. True when the message changed. */
    public boolean tuneChanged(@Nullable ConfigurationImage working) {
        String was = message;
        if (move == null && phase == Phase.APPLIED) {
            message = plain.mostlyOld(working) ? UNDONE : message.equals(UNDONE) && wrote(working)
                ? steps > 0 ? BURNED : applied() : message;
        }
        return !message.equals(was);
    }

    /** Tuning burned this image: the VE of an Apply without trims is kept. Moves leave the Burn to the record. */
    public void burned(@Nullable ConfigurationImage image) {
        if (move == null && phase == Phase.APPLIED) {
            steps = wrote(image) ? 1 : 0;
            message = steps > 0 ? BURNED : message;
        }
    }

    /** This sequence's last write turned the VE tables into those of {@code after}. */
    public boolean wrote(@Nullable ConfigurationImage after) {
        return lastWrite != null && Arrays.deepEquals(veBytes(after), lastWrite);
    }

    @Nullable
    private byte[][] veBytes(@Nullable ConfigurationImage image) {
        return move != null ? move.ve(image) : plain.veBytes(image);
    }

    public void tick(double now) {
        lastTick = now;
        if (move == null) {
            if (phase == Phase.SENDING) {
                plainSent();
            }
            return;
        }
        if (!busy()) {
            return;
        }
        // Also while an answer is out: the engine, the link, the write mode and the deadline.
        TrimMove.Action action = TrimMove.next(facts(TrimMove.Ve.SENDING, TrimMove.Trims.UNKNOWN, false));
        if (action.stops()) {
            stop(action, action == TrimMove.Action.STOP_TIME && phase != Phase.SENDING
                ? "The ECU did not answer in time" : null);
        } else if (phase == Phase.SENDING) {
            if (move.classify(ecu.ram(), ecu.working()) == TrimMove.Ve.SENDING) {
                act(action, null);
            } else {
                read(false);
            }
        }
    }

    public boolean appliedToRam() {
        return phase == Phase.APPLIED;
    }

    private void plainSent() {
        if (connection == null || connection != ecu.connection()) {
            fail("Connection changed. Verify the VE tables in Tuning.");
            return;
        }
        ConfigurationImage ram = ecu.ram();
        byte[][] working = plain.veBytes(ecu.working());
        if (ram == null || working == null || !Arrays.deepEquals(plain.veBytes(ram), working)) {
            message = ram != null && !ecu.manualWrite() && lastTick < deadline ? "Sending the new VE to the ECU."
                : (ram == null ? "Waiting for the ECU connection to send the new VE." : ecu.manualWrite() ? "Manual "
                + "write mode: press Write to ECU in Tuning to send the new VE to the ECU." : "The new VE has not "
                + "reached the ECU yet. Check the connection and Tuning's upload status.") + " Undo in Tuning cancels "
                + "the Apply.";
            return;
        }
        if (!plain.holdsNew(ram)) {
            fail("The VE tables were changed in Tuning before the new VE reached the ECU, so Apply stopped. The ECU "
                + "runs the VE tables as Tuning shows them.");
            return;
        }
        phase = Phase.APPLIED;
        message = applied();
    }

    private String applied() {
        return String.format(Locale.ROOT, "Applied %d %s to the ECU. Not burned yet: ride to check, then press %s. "
            + "Undo in Tuning brings the old VE back.", cells, cells == 1 ? "cell" : "cells",
            "Burn to ECU");
    }

    private TrimMove.Facts facts(TrimMove.Ve ve, TrimMove.Trims trims, boolean afterClear) {
        Object current = ecu.connection();
        return new TrimMove.Facts(current != null && current == connection, ecu.engineStopped(), !ecu.manualWrite(),
            steps < TrimMove.MAX_STEPS && lastTick <= deadline, ve, trims, overwrite, afterClear);
    }

    /** @param afterClear the read follows this move's clear */
    private void read(boolean afterClear) {
        phase = Phase.READING;
        message = "Moving the learned trims into the VE: reading them.";
        int id = ++request;
        ecu.readTrims(trims -> onRead(id, trims, afterClear));
    }

    private void onRead(int id, @Nullable double[][][] trims, boolean afterClear) {
        if (id != request || phase != Phase.READING) {
            return;
        }
        if (requireReviewedTrims) {
            requireReviewedTrims = false;
            if (!Arrays.deepEquals(move.trims, trims) || !Arrays.deepEquals(move.old, move.ve(ecu.ram()))
                    || !Arrays.deepEquals(move.old, move.ve(ecu.working()))) {
                fail("VE or LTFT changed after review. No edits made. Review again.");
                return;
            }
        }
        LtftTrims.Load load = trims == null ? null : ecu.trimLoad(trims);
        known = TrimMove.trims(move.trims, trims, load == LtftTrims.Load.LOADED);
        String unknown = trims == null ? "The ECU's learned trims could not be read"
            : load == LtftTrims.Load.PENDING ? "The ECU is still loading its stored learned trims; wait a few seconds"
            : "The console cannot tell whether the ECU still loads its stored learned trims later (it has not seen the "
            + "engine run since the ECU last started)";
        act(TrimMove.next(facts(move.classify(ecu.ram(), ecu.working()), known, afterClear)), unknown);
    }

    /** @param unknown why the trims are unknown, for {@link TrimMove.Action#STOP_UNKNOWN} */
    private void act(TrimMove.Action action, @Nullable String unknown) {
        switch (action) {
            case WAIT:
                if (phase != Phase.SENDING) {
                    phase = Phase.SENDING;
                    message = "Moving the learned trims into the VE: waiting for the ECU to take the VE.";
                }
                return;
            case WRITE_BETWEEN:
            case WRITE_TARGET:
                byte[][] tables = action == TrimMove.Action.WRITE_BETWEEN ? move.between : move.target;
                if (!ecu.edit(image -> move.write(image, tables), group)) {
                    stop(action, "Tuning takes no edits now (a tune review or a firmware update)");
                    return;
                }
                steps++;
                lastWrite = move.ve(ecu.working());
                phase = Phase.SENDING;
                message = "Moving the learned trims into the VE: sending the " + (action == TrimMove.Action.WRITE_BETWEEN
                    && move.bridges() ? "in-between" : "new") + " VE.";
                if (move.classify(ecu.ram(), ecu.working()) != TrimMove.Ve.SENDING) {
                    // Already landed, as when Tuning sends at once.
                    read(false);
                }
                return;
            case CLEAR_TRIMS:
                steps++;
                phase = Phase.CLEARING;
                known = TrimMove.Trims.UNKNOWN;
                message = "Moving the learned trims into the VE: clearing them.";
                int id = ++request;
                ecu.resetTrims(ok -> {
                    if (id != request || phase != Phase.CLEARING) {
                        return;
                    }
                    if (ok) {
                        read(true);
                    } else {
                        stop(TrimMove.Action.STOP_LINK, "The ECU did not answer the command that clears the trims");
                    }
                });
                return;
            case DONE:
                phase = Phase.APPLIED;
                request++;
                // A move alone: the not-burned line beside it already asks for the Burn.
                message = forLive ? MOVED_FOR_LIVE : cells == 0 ? MOVED_ONLY + (doneNote == null ? "" : " " + doneNote)
                    + " " + UNDO_OLD_VE : String.format(Locale.ROOT, "Applied %d %s to the ECU, with the learned trims "
                    + "moved into the VE and cleared.", cells, cells == 1 ? "cell" : "cells") + " Not burned yet: ride "
                    + "to check, then press " + "Burn to ECU" + " before switching off. "
                    + UNDO_OLD_VE;
                return;
            default:
                stop(action, action == TrimMove.Action.STOP_UNKNOWN ? unknown : null);
        }
    }

    private void stop(TrimMove.Action action, @Nullable String detail) {
        // The reset went out: trims read cleared since, or unknown after a step ([tag:ve_trim_move]).
        boolean cleared = known == TrimMove.Trims.CLEAR || known == TrimMove.Trims.UNKNOWN && steps > 0;
        if (action == TrimMove.Action.STOP_LINK
                || action == TrimMove.Action.STOP_RUNNING && known == TrimMove.Trims.CLEAR) {
            // Another connection, or stale live data, may be another power cycle: the clear is in RAM only.
            known = TrimMove.Trims.UNKNOWN;
        }
        String cause;
        switch (action) {
            case STOP_LINK:
                cause = detail != null ? detail : "The connection to the ECU was lost or changed";
                break;
            case STOP_RUNNING:
                cause = "The engine is running, or there is no fresh live data (the ignition may be off)";
                break;
            case STOP_MANUAL:
                cause = "Tuning is in manual write mode";
                break;
            case STOP_TIME:
                cause = detail != null ? detail : "The ECU did not finish in time";
                break;
            case STOP_UNFIT:
                cause = "The VE tables or the learned trims were changed outside VE Autotune";
                break;
            case STOP_NOT_CLEARED:
                cause = "The ECU still showed the learned trims after the command that clears them";
                break;
            default:
                cause = detail;
        }
        fail(cause + ", so moving the learned trims stopped. " + state() + " " + todo(action, cleared));
    }

    /** Which VE the ECU runs, whether the trims count on top, and whether that is rich, right or lean. */
    private String state() {
        byte[][] ve = move.ve(ecu.ram());
        if (ve == null) {
            return "It is not known which VE the ECU runs now.";
        }
        TrimMove.Ve kind = move.kind(ve);
        String what = forLive ? "Start" : "Apply";
        String runs;
        switch (kind) {
            case OLD:
                runs = "The ECU runs the VE from before " + what;
                break;
            case BETWEEN:
                runs = "The ECU runs the in-between VE (in every cell the larger of the old and the new value)";
                break;
            case TARGET:
                runs = "The ECU runs the new VE";
                break;
            case MIXED:
                runs = "The ECU runs a mix of the old, in-between and new VE";
                break;
            default:
                return "The ECU runs VE tables changed outside VE Autotune; it cannot tell how its fuel compares.";
        }
        boolean bridges = move.bridges();
        switch (known) {
            case MOVED:
                // Lean only where a cell holds a target below its in-between value, with its negative trim on top.
                return runs + ", and the learned trims still count on top: " + (kind == TrimMove.Ve.OLD
                    ? "fuel is as before " + what + "." : !move.someCell(ve, move.target, move.between)
                    ? "no cell gets less fuel than before " + what + ", some get more."
                    : "cells whose VE goes down and that have a negative trim get less fuel than planned.");
            case CLEAR:
                // Lean only where a cell still holds an old value below its in-between value.
                return runs + ", and the learned trims are cleared: " + (kind == TrimMove.Ve.TARGET
                    ? "fuel is as planned." : !move.someCell(ve, move.old, move.between) ? "no cell gets less fuel "
                    + "than planned, some get more." : "cells that still hold the VE from before " + what + " and had "
                    + "a positive trim get less fuel than planned.");
            case OTHER:
                return runs + ", with learned trims that are neither the moved ones nor cleared.";
            default:
                return runs + ", and it is not known whether the learned trims still count: " + (kind == TrimMove.Ve.BETWEEN
                    || kind == TrimMove.Ve.TARGET && !bridges ? "if they are the moved ones or cleared, no cell gets "
                    + "less fuel than before " + what + " or than planned." : "cells that had a trim may get less fuel "
                    + "than before " + what + ".");
        }
    }

    /**
     * What a key cycle does once the reset went out: the ECU runs its burned VE again, the trims stay cleared in RAM
     * and the ECU loads the ones its flash holds, which may be the cleared ones if it saved them meanwhile.
     */
    static final String KEY_CYCLE = " A key cycle instead brings back the burned VE, without what this move wrote, "
        + "and the learned trims the ECU's flash holds: the ones from before unless it saved the cleared ones "
        + "meanwhile.";

    /** @param cleared the reset went out: a key cycle brings back the burned VE and the trims the flash holds */
    private String todo(TrimMove.Action action, boolean cleared) {
        String again = forLive ? "press Start live tuning again" : "press " + (fromMoveButton ? MOVE_OR_APPLY
            : "Apply to ECU") + " again";
        if (action == TrimMove.Action.STOP_RUNNING) {
            return "Stop the engine, leave the ignition on and " + again + " to finish." + (cleared ? KEY_CYCLE : "");
        }
        if (action == TrimMove.Action.STOP_NOT_CLEARED) {
            return "Pressing again would only repeat that. Check the learned trims in Tuning (Long term fuel trim) and "
                + "clear them there; then keep the engine stopped and " + again + " to finish.";
        }
        if (action == TrimMove.Action.STOP_MANUAL) {
            return MANUAL + ", keep the engine stopped and " + again + " to finish.";
        }
        return "Keep the engine stopped and " + again + " to finish.";
    }

    private void fail(String text) {
        phase = Phase.FAILED;
        request++;
        message = text;
    }
}
