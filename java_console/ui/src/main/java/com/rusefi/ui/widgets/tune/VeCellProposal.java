package com.rusefi.ui.widgets.tune;

/**
 * What VE Autotune offers for one cell, and why. Changes are relative to the fuel the cell gets now: its VE times
 * the ECU's learned trim ({@link #effectiveVe}). The trim is moved into the VE whatever the data says, because
 * Apply clears it.
 */
final class VeCellProposal {
    enum Status {
        /** No point reached this cell. */
        NO_DATA,
        /** Too little clean data to change it. */
        LOW_DATA,
        /** The measured change is smaller than the deadband. */
        WITHIN_DEADBAND,
        UPDATED,
        /** Updated by less than measured: a step limit or the table's minimum or maximum. */
        LIMITED,
        /**
         * Too much of its data is a false lean reading from exhaust reversion, so it is left alone; where lean readings
         * are warned of only taking fuel out is held ([tag:ve_reversion_adds_fuel]).
         */
        REVERSION_HELD,
        /** The user locked the cell. */
        LOCKED,
        /** Live tuning: the cell's fuel reached the limit of one session, so it stops changing. */
        SESSION_LIMIT
    }

    /** Live tuning: how the ECU's learned trim holds a leaner write back ([tag:ve_trim_floor]). */
    enum TrimHold {
        NONE,
        /** The write takes out less than measured: the ECU's trim already takes the rest out. */
        CUT,
        /** No fuel is taken out: the ECU's trim already takes it out. */
        HELD,
        /** The ECU's trims are not read: no fuel is taken out until a fresh read counts them. */
        UNREAD,
        /**
         * The ECU's trims cannot be matched to this table's cells (another load than the VE, or another shape or
         * bank): no read counts, so no fuel is taken out.
         */
        MISMATCH
    }

    final Status status;
    /** Measured correction factor, NaN without clean data. */
    final double factor;
    /** Weighted standard deviation of the clean factors. */
    final double spread;
    /** Clean weight in 25 Hz samples. */
    final double weight;
    /** Running time learned. */
    final double seconds;
    final double reversionShare;
    /** Change the data asks for after blending by weight, before limits; NaN without clean data. */
    final double wantedPercent;
    /** Change of {@link #newVe} over {@link #effectiveVe}: how much the cell's fuel changes. */
    final double offeredPercent;
    final double oldVe;
    /** The ECU's learned trim of the cell as a fraction (0.05 = 5 % more fuel), 0 when none is counted. */
    final double trim;
    /** The VE that gives the fuel the cell gets now: {@link #oldVe} x (1 + {@link #trim}). */
    final double effectiveVe;
    /** {@link #effectiveVe} on the field's grid and within its bounds: the value without any data change. */
    final double trimOnlyVe;
    /** Moving the trim alone would pass the INI minimum or maximum, so the cell's fuel changes. */
    final boolean trimBounded;
    final double newVe;
    /** How the ECU's trim holds this leaner write back; {@link TrimHold#NONE} for all other proposals. */
    final TrimHold trimHold;
    /** The ECU's trim of the cell that holds it back, as a fraction; NaN when not held by a trim. */
    final double holdingTrim;
    /**
     * The ECU gives a holding trim back by itself: it learns its trims, and the cell is not where the firmware does not
     * learn ({@link VeLiveSession#ecuRelearns}).
     */
    final boolean trimLearns;
    /**
     * [tag:ve_keep_armed_learns_no_trims] The ECU gives the holding trim back, but only after Stop: the session keeps
     * its suspend armed ({@link VeLiveSession#relearnsAfterStop}).
     */
    final boolean trimBackAfterStop;
    /**
     * [tag:ve_trim_other_load] The holding trim is the one the ECU applied to the cell's readings, on another load than
     * the VE (a VE override): Move trims cannot move it into the cell.
     */
    final boolean trimOnOtherLoad;
    /**
     * The preview of Apply: the cell's large negative high-load trim is cleared, not moved in, so the cell keeps its VE
     * and gets {@link #offeredPercent} more fuel ([tag:ve_trim_left_out]).
     */
    final boolean leftOut;
    /**
     * [tag:ve_done_hold] Done only because it was done before: its need is past the tolerance but within
     * {@link VeAutotune#DONE_HOLD} times it, toward less fuel. Such a cell takes no fuel out; a cell that needs more
     * fuel is never held.
     */
    final boolean doneHeld;
    /**
     * [tag:ve_flagged_fuel_excess] How much richer than its fuel explains the cell's data may read only because fuel
     * was added next to it on flagged readings ({@link VeAutotune#flaggedExcess}), as a fraction; 0 when none.
     * A proposal that takes fuel out was computed from the factor times 1 plus this.
     */
    final double flaggedExcess;
    /**
     * The cell's full measured need in percent of its fuel now, before the weight blend ({@link VeAutotune#fullWeight});
     * NaN without clean data.
     */
    final double needPercent;
    /**
     * [tag:ve_done_measured] The cell reads within the tolerance, but only with data from before its last write: it is
     * not done until readings taken since then show it within the tolerance ({@link Status#LOW_DATA}).
     */
    final boolean checking;

    VeCellProposal(Status status, double factor, double spread, double weight, double seconds, double reversionShare,
                   double wantedPercent, double oldVe, double newVe) {
        this(status, factor, spread, weight, seconds, reversionShare, wantedPercent, oldVe, 0, oldVe, false, newVe);
    }

    VeCellProposal(Status status, double factor, double spread, double weight, double seconds, double reversionShare,
                   double wantedPercent, double oldVe, double trim, double trimOnlyVe, boolean trimBounded,
                   double newVe) {
        this(status, factor, spread, weight, seconds, reversionShare, wantedPercent, oldVe, trim, trimOnlyVe,
            trimBounded, newVe, blendedNeed(wantedPercent, weight), false);
    }

    /** @param needPercent {@link #needPercent}; NaN without clean data */
    VeCellProposal(Status status, double factor, double spread, double weight, double seconds, double reversionShare,
                   double wantedPercent, double oldVe, double trim, double trimOnlyVe, boolean trimBounded,
                   double newVe, double needPercent, boolean checking) {
        this(status, factor, spread, weight, seconds, reversionShare, wantedPercent, oldVe, trim, trimOnlyVe,
            trimBounded, newVe, TrimHold.NONE, Double.NaN, true, false, false, false, false, 0, needPercent, checking);
    }

    /** The need of a proposal blended at {@link VeAutotune#FULL_WEIGHT}, for proposals made without the need. */
    private static double blendedNeed(double wantedPercent, double weight) {
        double blend = Math.min(1, weight / VeAutotune.FULL_WEIGHT);
        return blend > 0 && Double.isFinite(wantedPercent) ? wantedPercent / blend : Double.NaN;
    }

    private VeCellProposal(Status status, double factor, double spread, double weight, double seconds,
                           double reversionShare, double wantedPercent, double oldVe, double trim, double trimOnlyVe,
                           boolean trimBounded, double newVe, TrimHold trimHold, double holdingTrim,
                           boolean trimLearns, boolean trimBackAfterStop, boolean trimOnOtherLoad, boolean leftOut,
                           boolean doneHeld, double flaggedExcess, double needPercent, boolean checking) {
        this.status = status;
        this.factor = factor;
        this.spread = spread;
        this.weight = weight;
        this.seconds = seconds;
        this.reversionShare = reversionShare;
        this.wantedPercent = wantedPercent;
        this.oldVe = oldVe;
        this.trim = trim;
        effectiveVe = oldVe * (1 + trim);
        this.trimOnlyVe = trimOnlyVe;
        this.trimBounded = trimBounded;
        this.newVe = newVe;
        this.trimHold = trimHold;
        this.holdingTrim = holdingTrim;
        this.trimLearns = trimLearns;
        this.trimBackAfterStop = trimBackAfterStop;
        this.trimOnOtherLoad = trimOnOtherLoad;
        this.leftOut = leftOut;
        this.doneHeld = doneHeld;
        this.flaggedExcess = flaggedExcess;
        this.needPercent = needPercent;
        this.checking = checking;
        offeredPercent = effectiveVe > 0 ? (newVe / effectiveVe - 1) * 100 : 0;
    }

    /**
     * This leaner proposal as the ECU's trim leaves it: {@link Status#LIMITED} with the value the floor allows.
     * @param trim the cell's trim that holds it back, as a fraction; NaN when the trims were not read
     */
    VeCellProposal heldByTrim(TrimHold hold, double value, double trim, boolean learns) {
        return heldByTrim(hold, value, trim, learns, false);
    }

    /** @param afterStop the ECU gives the trim back only after Stop ({@link #trimBackAfterStop}) */
    VeCellProposal heldByTrim(TrimHold hold, double value, double trim, boolean learns, boolean afterStop) {
        return heldByTrim(hold, value, trim, learns, afterStop, false);
    }

    /** @param otherLoad the trim is the one the ECU applied on another load than the VE ({@link #trimOnOtherLoad}) */
    VeCellProposal heldByTrim(TrimHold hold, double value, double trim, boolean learns, boolean afterStop,
                              boolean otherLoad) {
        return new VeCellProposal(Status.LIMITED, factor, spread, weight, seconds, reversionShare, wantedPercent, oldVe,
            this.trim, trimOnlyVe, trimBounded, value, hold, trim, learns, afterStop, otherLoad, false, false,
            flaggedExcess, needPercent, checking);
    }

    /** A held or cut leaner write is held by a negative ECU trim, not by the tune's temperature corrections alone. */
    boolean heldByTrim() {
        return holdingTrim <= -0.0005;
    }

    /**
     * This leaner proposal while the ECU's trims do not count: its value stays, live tuning does not write it.
     * @param hold {@link TrimHold#UNREAD} or {@link TrimHold#MISMATCH}
     */
    VeCellProposal unread(TrimHold hold) {
        return new VeCellProposal(status, factor, spread, weight, seconds, reversionShare, wantedPercent, oldVe, trim,
            trimOnlyVe, trimBounded, newVe, hold, Double.NaN, true, false, false, false, doneHeld, flaggedExcess, needPercent,
            checking);
    }

    /** A leaner write that waits because the ECU's trims do not count now (not read, or not matching the cells). */
    boolean waitsForTrims() {
        return trimHold == TrimHold.UNREAD || trimHold == TrimHold.MISMATCH;
    }

    /** This preview with the cell's VE kept: its large negative high-load trim is cleared, not moved in. */
    VeCellProposal keptForLeftOutTrim() {
        return new VeCellProposal(status, factor, spread, weight, seconds, reversionShare, wantedPercent, oldVe, trim,
            trimOnlyVe, trimBounded, oldVe, trimHold, holdingTrim, trimLearns, trimBackAfterStop, trimOnOtherLoad,
            true, doneHeld, flaggedExcess, needPercent, checking);
    }

    /** This done proposal, done only because it was done before ([tag:ve_done_hold]). */
    VeCellProposal heldDone() {
        return new VeCellProposal(status, factor, spread, weight, seconds, reversionShare, wantedPercent, oldVe, trim,
            trimOnlyVe, trimBounded, newVe, trimHold, holdingTrim, trimLearns, trimBackAfterStop, trimOnOtherLoad,
            leftOut, true, flaggedExcess, needPercent, checking);
    }

    /** This proposal, computed with this {@link #flaggedExcess} ([tag:ve_flagged_fuel_excess]). */
    VeCellProposal withFlaggedExcess(double excess) {
        return new VeCellProposal(status, factor, spread, weight, seconds, reversionShare, wantedPercent, oldVe, trim,
            trimOnlyVe, trimBounded, newVe, trimHold, holdingTrim, trimLearns, trimBackAfterStop, trimOnOtherLoad,
            leftOut, doneHeld, excess, needPercent, checking);
    }

    /**
     * [tag:ve_flagged_fuel_excess] This proposal held: it reads rich no more than the fuel added on flagged readings
     * next to it explains, so the cell keeps its fuel ({@link Status#REVERSION_HELD}).
     */
    VeCellProposal heldForFlaggedFuel(double excess) {
        return new VeCellProposal(Status.REVERSION_HELD, factor, spread, weight, seconds, reversionShare, wantedPercent,
            oldVe, trim, trimOnlyVe, trimBounded, trimOnlyVe, TrimHold.NONE, Double.NaN, true, false, false, false,
            false, excess, needPercent, false);
    }

    /**
     * [tag:ve_removal_waits_for_since_write] This removal as the screen shows it while it waits for the readings since
     * the cell's last write to read rich: still collecting ({@link Status#LOW_DATA}), {@link #checking}, and no
     * change; the need its data measure stays.
     */
    VeCellProposal checkingSinceWrite() {
        return new VeCellProposal(Status.LOW_DATA, factor, spread, weight, seconds, reversionShare, wantedPercent,
            oldVe, trim, trimOnlyVe, trimBounded, trimOnlyVe, TrimHold.NONE, Double.NaN, true, false, false, leftOut,
            false, flaggedExcess, needPercent, true);
    }

    /** The factor a removal is decided on: the measured one times 1 + {@link #flaggedExcess}. */
    double removalFactor() {
        return factor * (1 + flaggedExcess);
    }

    /** Held because fuel added on flagged readings explains its rich reading ([tag:ve_flagged_fuel_excess]). */
    boolean heldForFlaggedFuel() {
        return status == Status.REVERSION_HELD && flaggedExcess > 0;
    }

    /** The proposal takes fuel out of the cell: less than the fuel it gets now. */
    boolean takesOut() {
        return learned() && newVe < trimOnlyVe;
    }

    /** The stored value changes, by the data, by moving the trim, or both. */
    boolean changes() {
        return newVe != oldVe;
    }

    /** The ride data changes this cell's fuel. */
    boolean learned() {
        return (status == Status.UPDATED || status == Status.LIMITED) && newVe != trimOnlyVe;
    }
}
