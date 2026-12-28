package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import org.jetbrains.annotations.Nullable;

import java.util.function.Function;

/**
 * On every connection while no move runs, carries out what the record ({@link TrimDebt#check}) says: reads the ECU's
 * learned trims and, when its old trims came back on a burned VE that already contains them, clears them at any RPM
 * (that ends a double count), confirms that, and asks the ECU to save the cleared trims (that VE is in flash). Trims
 * that belong to the VE in the ECU are never cleared. Driven by {@link #tick} on one thread.
 */
final class TrimDebtCheck {
    enum Phase {
        READING,
        RESETTING,
        CONFIRMING,
        SAVING,
        /** Settled or left alone; the message says which. */
        DONE,
        FAILED
    }

    private final TrimDebt debt;
    private final ApplySequence.Ecu ecu;
    /** The VE tables of an image in {@link TrimDebt#trimFreeVe} order; null when they cannot be read. */
    private final Function<ConfigurationImage, byte[][]> veBytes;
    private Phase phase;
    private String message;
    @Nullable
    private TrimDebt.Check result;
    /** The ECU's RAM trims are about zero and it runs a VE the record knows: the reset is still in its RAM. */
    private boolean resetStillInRam;
    private TrimDebt.Check confirmed;

    private byte[][] confirmedVe;
    private double[][][] confirmedTrims;

    void requireConfirmation(byte[][] ve, double[][][] trims) {
        confirmed = debt.check(ve, trims);
        confirmedVe = ve;
        confirmedTrims = trims;
    }
    @Nullable
    private double[][][] expected;
    @Nullable
    private Object connection;
    private int request;
    private double lastTick;
    private double deadline = Double.POSITIVE_INFINITY;

    /** The trims were asked for before the engine had run ([tag:ve_trim_load]). */
    private boolean askedBeforeRun;
    /** The check could not tell for that reason alone: it is worth repeating once the engine has run. */
    private boolean waitsForRun;
    /** The check failed only because the ECU was still loading its stored trims. */
    private boolean waitsForLoad;

    /** Said when the trims do not show the ones an earlier Apply moved ({@link TrimMove#stored}). */
    static final String NOT_BACK = "Checked the ECU's learned trims: they cannot be recognised as the ones an earlier "
        + "Apply moved into the VE, so they were left as they are.";
    /** Added to {@link #NOT_BACK} when too few of the moved trims tell them apart and the ECU holds trims now. */
    static final String CHECK_TRIMS = " Few of the moved trims can be told apart (most are zero or at a limit): if "
        + "these are the old ones, they count twice on a VE that contains them, which is lean where they are negative. "
        + "Check the VE and the trims in Tuning before running the engine under load.";
    /** Said while a move that moved learned trims into the VE did not finish. */
    static final String UNFINISHED = "Moving the learned trims into the VE did not finish, so some cells may run lean. "
        + "Keep the engine stopped, leave the ignition on and press Move trims, Start live tuning or Apply to ECU "
        + "again to finish.";
    /** Said when the VE the trims were moved out of runs without them, as after an Undo. */
    static final String LOST = "The ECU runs the VE from before the learned trims were moved into it, but the trims "
        + "are cleared: cells that had a trim get less or more fuel than before. Redo in Tuning, or press Start live "
        + "tuning again with the engine stopped.";

    /** The reset clears every cell of both banks. */
    static final String CLEARED_ALL = "All learned trims were cleared, also those learned since in other cells; the "
        + "ECU learns those again.";

    TrimDebtCheck(TrimDebt debt, ApplySequence.Ecu ecu, Function<ConfigurationImage, byte[][]> veBytes) {
        this.debt = debt;
        this.ecu = ecu;
        this.veBytes = veBytes;
    }

    /** A move just finished on the present connection: the trims in the ECU's RAM are cleared. */
    static TrimDebtCheck moved(TrimDebt debt, ApplySequence.Ecu ecu, Function<ConfigurationImage, byte[][]> veBytes) {
        TrimDebtCheck check = new TrimDebtCheck(debt, ecu, veBytes);
        check.result = TrimDebt.Check.NOT_BACK;
        check.resetStillInRam = true;
        check.done(ApplySequence.MOVED_FOR_LIVE);
        return check;
    }

    void start(double now) {
        start(now, false);
    }

    /** @param beforeRun a read taken now may be from before the stored trims landed ([tag:ve_trim_load]) */
    void start(double now, boolean beforeRun) {
        askedBeforeRun = beforeRun;
        lastTick = now;
        connection = ecu.connection();
        phase = Phase.READING;
        message = "Checking the ECU's learned trims: an earlier Apply moved them into the VE, and the ECU may have "
            + "loaded the old ones again.";
        int id = ++request;
        deadline = now + ApplySequence.ANSWER_SECONDS;
        ecu.readTrims(trims -> onRead(id, trims));
    }

    Phase phase() {
        return phase;
    }

    String message() {
        return message;
    }

    @Nullable
    TrimDebt.Check result() {
        return result;
    }

    /** The check ended without a result, as its trims were asked for before the engine had run. */
    boolean waitsForRun() {
        return waitsForRun;
    }

    /** The check failed only because the ECU was still loading its stored trims ([tag:ve_trim_load]). */
    boolean waitsForLoad() {
        return waitsForLoad;
    }

    boolean busy() {
        return phase == Phase.READING || phase == Phase.RESETTING || phase == Phase.CONFIRMING
            || phase == Phase.SAVING;
    }

    /**
     * The ECU's RAM holds cleared trims on a VE the record knows, while its flash may still hold the old ones, so a
     * Burn saves the trims. Trims learned since are saved by the firmware itself after a few seconds of learning.
     */
    boolean mayStillOwe() {
        return phase == Phase.DONE && (result == TrimDebt.Check.CLEAR
            || result == TrimDebt.Check.NOT_BACK && resetStillInRam);
    }

    boolean canResume(TrimDebt record, ApplySequence.Ecu link) {
        return phase == Phase.DONE && TrimDebt.resumes(result) && debt == record && ecu == link
            && connection != null && connection == link.connection();
    }

    void tick(double now) {
        lastTick = now;
        if (!busy()) {
            return;
        }
        if (sameConnection() && now > deadline) {
            fail("The ECU did not answer while its learned trims were checked. Check the connection; they are checked "
                + "again.");
        }
    }

    // A link can change between ticks, even while an earlier command's answer is queued.
    private boolean sameConnection() {
        Object current = ecu.connection();
        if (current == null || current != connection) {
            fail("The connection to the ECU was lost while its learned trims were checked. They are checked again "
                + "once it is back.");
            return false;
        }
        return true;
    }

    private void onRead(int id, @Nullable double[][][] trims) {
        if (id != request || phase != Phase.READING || !sameConnection()) {
            return;
        }
        byte[][] ve = veBytes.apply(ecu.ram());
        if (trims == null || ve == null) {
            fail("The ECU's learned trims could not be read. An earlier Apply moved them into the VE and the ECU may "
                + "have loaded them again; check them in Tuning before running the engine under load.");
            return;
        }
        // [tag:ve_trim_load] Trims the ECU may still load its stored ones over say nothing about what it keeps.
        LtftTrims.Load load = ecu.trimLoad(trims);
        if (load == LtftTrims.Load.PENDING) {
            waitsForLoad = true;
            fail("The ECU is still loading its stored learned trims. They are checked once it has them.");
            return;
        }
        if (load == LtftTrims.Load.UNPROVEN || askedBeforeRun && TrimMove.nearZero(trims)) {
            waitsForRun = askedBeforeRun;
            done("An earlier Apply moved learned trims into the VE. The ECU's learned trims are checked once the engine "
                + "has run for a few seconds with this tab open.");
            return;
        }
        result = debt.check(ve, trims);
        if (confirmed != null && (confirmed != result || !java.util.Arrays.deepEquals(confirmedVe, ve)
                || !java.util.Arrays.deepEquals(confirmedTrims, trims))) {
            fail("The VE or learned trims changed. Review recovery again.");
            return;
        }
        resetStillInRam = debt.knows(ve) && TrimMove.nearZero(trims);
        switch (result) {
            case NOT_BACK:
                done(NOT_BACK + (TrimMove.tellingCells(debt.flashTrims) < TrimMove.TELLING_CELLS
                    && !TrimMove.nearZero(trims) ? CHECK_TRIMS : "")
                    + (debt.saved || !resetStillInRam || !debt.savesAfterBurn(ve) ? ""
                    : " The cleared trims are saved after the next Burn to ECU on this tab."));
                return;
            case UNFINISHED:
            case LOST:
                done(result == TrimDebt.Check.LOST ? LOST : UNFINISHED);
                return;
            case BELONG:
                done("The ECU runs the VE its learned trims belong to, from before an earlier Apply moved them: fuel is "
                    + "as before that Apply. Nothing was changed.");
                return;
            case NEVER_BURNED:
                done("The ECU has the learned trims an earlier Apply moved into the VE again, but no VE with those trims "
                    + "in it was burned, so they do not add fuel twice. Nothing was changed.");
                return;
            case UNKNOWN:
                done("The ECU has the learned trims an earlier Apply moved into the VE, but runs a VE that the record "
                    + "of the last move does not know as a burned one with those trims in it (changed outside VE "
                    + "Autotune, changed far by live tuning, not burned, or from a move before it), so it cannot tell "
                    + "whether they add fuel twice. Nothing was changed. Check the VE and the trims in Tuning before "
                    + "running the engine under load.");
                return;
            default:
                expected = trims;
                phase = Phase.RESETTING;
                message = "The ECU loaded its old learned trims again on a burned VE that already contains them. "
                    + "Clearing them.";
                int next = ++request;
                deadline = lastTick + ApplySequence.ANSWER_SECONDS;
                ecu.resetTrims(ok -> onReset(next, ok));
        }
    }

    private void onReset(int id, boolean ok) {
        if (id != request || phase != Phase.RESETTING || !sameConnection()) {
            return;
        }
        if (!ok) {
            fail("The ECU loaded its old learned trims again on a VE that already contains them, and did not answer "
                + "the command that clears them: both count now. Clear the trims in Tuning before running the engine "
                + "under load.");
            return;
        }
        phase = Phase.CONFIRMING;
        message = "Checking that the learned trims are cleared.";
        int next = ++request;
        deadline = lastTick + ApplySequence.ANSWER_SECONDS;
        ecu.readTrims(trims -> onConfirmed(next, trims));
    }

    private void onConfirmed(int id, @Nullable double[][][] trims) {
        if (id != request || phase != Phase.CONFIRMING || !sameConnection()) {
            return;
        }
        if (trims == null || !TrimMove.cleared(expected, trims)) {
            fail("The ECU loaded its old learned trims again on a VE that already contains them, and they could not "
                + "be confirmed cleared: both may count now. Check the trims in Tuning before running the engine "
                + "under load.");
            return;
        }
        phase = Phase.SAVING;
        message = "The old learned trims are cleared. Asking the ECU to save the cleared trims.";
        int next = ++request;
        deadline = lastTick + ApplySequence.ANSWER_SECONDS;
        ecu.saveTrims(ok -> onSaved(next, ok));
    }

    private void onSaved(int id, boolean ok) {
        if (id != request || phase != Phase.SAVING || !sameConnection()) {
            return;
        }
        debt.saved = ok;
        done("The ECU had loaded its old learned trims again on a burned VE that already contains them. " + CLEARED_ALL
            + (ok ? " The ECU was asked to save the cleared trims." : " The ECU did not take the command to save "
            + "them: press Burn to ECU on this tab to try again."));
    }

    private void done(String text) {
        phase = Phase.DONE;
        request++;
        deadline = Double.POSITIVE_INFINITY;
        message = text;
    }

    private void fail(String text) {
        phase = Phase.FAILED;
        request++;
        deadline = Double.POSITIVE_INFINITY;
        message = text;
    }
}
