package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Live tuning on the dyno, the decisions only (no Swing, no ECU): which cells to write now and to what value, from
 * the statistics of each {@link VeAutotune}. The ECU's learned trims stay where they are and are counted: the factor F
 * is the true VE over the VE in the table whatever the trims are, so new VE = VE x F, limited per step relative to the
 * VE now and per session relative to the VE at Start, as the operator's {@link VeLimits} say
 * ([tag:ve_autotune_step_limits]). Nothing here moves or clears a trim. A leaner write may not leave a cell's base fuel
 * more than one leaner step short of what was measured with the ECU's trim of that cell read fresh, and without such a
 * read no fuel is taken out ({@link VeTrimFloor}, [tag:ve_trim_floor]); adding fuel never waits for a trim read.
 * Where a VE override puts a table on another load than the trims, a trim cell belongs to another operating point and
 * no read counts: the trim that counts for a cell is the one the ECU applied to its readings
 * ({@link #trimsOnOtherLoad}, [tag:ve_trim_other_load]).
 * <p>
 * A cell is due when it has the full clean weight while the operating point holds still next to it
 * ({@link VeAutotune#holdingStill}), below the high-load rows also while the averaged point holds next to it, to add
 * fuel and to take it out, and in the warning rows to add fuel ({@link VeAutotune#averageHolds(double, int, int)},
 * [tag:ve_idle_average_hold]), or enough
 * weight and no new data near it for {@link #PASSED_SECONDS} (a pull went past it). During a sweep a cell is not
 * written halfway: its data would come from one side of it only, and the other side's data would then pull it back.
 * After the ECU's RAM holds a write, {@link #confirmed} hands the new VE to the tables: the changed cells keep half of
 * their data rescaled to the new fuel and are measured again for Done, the cells next to them keep their data rescaled
 * to the new fuel.
 * <p>
 * A cell that reads rich takes fuel out step by step, however its data scatters, by the same weight and pass rules
 * and the same holds by which a cell that reads lean gets fuel added, until it reads on target. Taking fuel out keeps
 * to its own limits, since a wrong step there runs the engine lean; adding fuel is never held back by them. In the
 * high-load rows a hold that only the average shows takes no fuel out. Fuel is taken out on the wideband's reading as
 * it is added, without waiting for the reading to show that it follows the changes: the limits, the trim floor and the
 * stops below bound a wrong reading. A table takes no more fuel out for the rest of the session once the ECU's trims
 * changed under it ({@link #stopTakingOut}).
 */
final class VeLiveSession {
    /**
     * Clean weight (25 Hz samples, about 1 s on the cell) at which a cell near its target is written while data keeps
     * coming; a cell far from it is written sooner ({@link #dueWeight}).
     */
    static final double DUE_WEIGHT = VeAutotune.FULL_WEIGHT;
    /** Clean weight a cell the engine went past needs before it is written with a blended share of its change. */
    static final double PASSED_WEIGHT = VeAutotune.MIN_WEIGHT;
    /** Seconds without new data on a cell after which the engine has gone past it. */
    static final double PASSED_SECONDS = 0.5;
    /**
     * [tag:ve_hold_average] A hold that only the averaged point shows adds fuel to a cell only while the spread of its
     * kept data is at most this; noisier data counts only the point's own hold.
     */
    static final double MAX_SPREAD_AVERAGE_HOLD = 0.02;
    /**
     * [tag:ve_trim_floor] The brief's age limit of the trim read a leaner write counts on (requested after the write
     * became due).
     */
    static final double TRIM_FRESH_SECONDS = 1.5;
    /**
     * A leaner write is decided at most this long after its trim read was requested. The rest of
     * {@link #TRIM_FRESH_SECONDS} is a budget for Tuning's 100 ms upload debounce; the time the upload then waits on
     * the link is not measured, so the age is enforced at the decision, not when the upload leaves.
     */
    static final double TRIM_DECIDE_SECONDS = TRIM_FRESH_SECONDS - 0.25;
    /** A trim read wanted for this long without a usable answer is said ({@link #trimsUnreadSeconds}). */
    static final double TRIM_UNREAD_SAY_SECONDS = 3;
    /** Rows below this load (kPa) are the ECU's overrun region, where its trims hardly learn (time constant 1500 s). */
    static final double OVERRUN_BELOW_KPA = 30;

    /** The tables; the same cells after a rebuild ({@link #retable}). */
    List<VeAutotune> tunes;
    /** The limits in force for the whole session, as they were at Start. */
    final VeLimits limits;
    private final boolean[] writable;
    /** Per table and cell, the VE at Start: what the session limits are relative to. */
    private final double[][][] startFuel;
    /** The ECU adds its learned trims to the fuel, so a leaner write needs a fresh read of them. */
    private final boolean trimsCounted;
    /** Per table, the newest good trim read [row][col] as fractions; null while none or after a failed read. */
    private final double[][][] trimRead;
    /** Per table, when the newest good trim read was requested, on the caller's clock; NaN while none. */
    private final double[] trimReadAt;
    /**
     * Per table, when the newest good trim read that came back fresh enough to use was requested; NaN while none. A
     * read that answers later than {@link #TRIM_DECIDE_SECONDS} after it was asked for never lets a leaner write go.
     */
    private final double[] trimUsableAt;
    /** Per table, the ECU learns its trims (from the tune, with each read). */
    private final boolean[] trimLearns;
    /**
     * Per table, its trims cannot be matched to its cells (another load than the VE, or another shape or bank): no read
     * ever counts, so no fuel is taken out of it.
     */
    private final boolean[] trimsMismatch;
    /** Per table, its VE runs on another load than the trims ({@link #trimsOnOtherLoad(int, boolean)}). */
    private final boolean[] trimsOtherLoad;
    /** Per table and cell, since when a leaner write of it is due, on the caller's clock; NaN while it is not. */
    private final double[][][] leanDueSince;
    /**
     * Per table and cell, since when a leaner write of it is due and waits only for its table to settle
     * ({@link VeLiveWriter#WRITE_INTERVAL} after a write that moved no pace), on the caller's clock; NaN otherwise.
     */
    private final double[][][] settledDueSince;
    /**
     * [tag:ve_high_load_addition_now] Per table and cell, when a write outside the decisions' pace last changed it, on
     * the caller's clock; negative infinity before any.
     */
    private final double[][][] outsideWrittenAt;
    /** Per table, since when a leaner write waits for a trim read; NaN while none waits. */
    private final double[] trimWantedSince;
    /** The caller's clock at the newest {@link #at}, and at Start. */
    private double now = Double.NaN;
    private double startedAt = Double.NaN;
    private final byte[][] startBytes;
    /** Per table and cell: the operator edited it by hand during the session, so it starts from their value. */
    private final boolean[][][] handEdited;
    private final int[] offsets;
    /** Per table, the fuel added on flagged readings its cells held at Start ([tag:ve_flagged_fuel_excess]). */
    private final double[][][] startFlaggedFuel;
    /** Per table, why no more fuel is taken out of it, or null. */
    private final String[] removalStop;
    /** The write sent and not confirmed yet, or null. */
    @Nullable
    private Write sent;
    /** Writes the ECU confirmed and the cells they changed. */
    int writes;
    int writtenCells;

    /**
     * @param selected per table, whether live tuning may write it
     * @param start the working tune at Start, which the tables were read from
     * @param limits the limits in force for this session
     */
    VeLiveSession(List<VeAutotune> tunes, boolean[] selected, ConfigurationImage start, VeLimits limits) {
        this(tunes, selected, start, limits, false);
    }

    /** @param trimsCounted the ECU adds its learned trims to the fuel (ltft_correctionEnabled) */
    VeLiveSession(List<VeAutotune> tunes, boolean[] selected, ConfigurationImage start, VeLimits limits,
                  boolean trimsCounted) {
        this.tunes = tunes;
        this.trimsCounted = trimsCounted;
        trimRead = new double[tunes.size()][][];
        trimReadAt = new double[tunes.size()];
        Arrays.fill(trimReadAt, Double.NaN);
        trimUsableAt = new double[tunes.size()];
        Arrays.fill(trimUsableAt, Double.NaN);
        trimLearns = new boolean[tunes.size()];
        trimsMismatch = new boolean[tunes.size()];
        trimsOtherLoad = new boolean[tunes.size()];
        leanDueSince = new double[tunes.size()][][];
        settledDueSince = new double[tunes.size()][][];
        outsideWrittenAt = new double[tunes.size()][][];
        trimWantedSince = new double[tunes.size()];
        Arrays.fill(trimWantedSince, Double.NaN);
        this.limits = limits;
        writable = new boolean[tunes.size()];
        startFuel = new double[tunes.size()][][];
        startBytes = new byte[tunes.size()][];
        handEdited = new boolean[tunes.size()][][];
        offsets = new int[tunes.size()];
        startFlaggedFuel = new double[tunes.size()][][];
        removalStop = new String[tunes.size()];
        for (int t = 0; t < tunes.size(); t++) {
            VeAutotune tune = tunes.get(t);
            startFlaggedFuel[t] = tune.flaggedFuel();
            writable[t] = t < selected.length && selected[t] && tune.stopMessage() == null;
            startFuel[t] = new double[tune.ve.y.length][tune.ve.x.length];
            handEdited[t] = new boolean[tune.ve.y.length][tune.ve.x.length];
            leanDueSince[t] = new double[tune.ve.y.length][tune.ve.x.length];
            settledDueSince[t] = new double[tune.ve.y.length][tune.ve.x.length];
            outsideWrittenAt[t] = new double[tune.ve.y.length][tune.ve.x.length];
            for (int row = 0; row < tune.ve.y.length; row++) {
                Arrays.fill(leanDueSince[t][row], Double.NaN);
                Arrays.fill(settledDueSince[t][row], Double.NaN);
                Arrays.fill(outsideWrittenAt[t][row], Double.NEGATIVE_INFINITY);
                for (int col = 0; col < tune.ve.x.length; col++) {
                    startFuel[t][row][col] = tune.ve.values[row][col];
                }
            }
            startBytes[t] = tune.veBytes(start);
            offsets[t] = tune.ve.field.getOffset();
        }
    }

    /** The caller's clock now; the trims' freshness counts from it. */
    void at(double now) {
        if (Double.isNaN(startedAt)) {
            startedAt = now;
        }
        this.now = now;
    }

    /** [tag:ve_trim_load] No read of the trims counts for a leaner write yet; adding fuel never waits for this. */
    private boolean waitsForRun;

    /** Set on every tick: whether a read of the trims now may be from before the ECU's stored ones landed. */
    void waitsForRun(boolean waits) {
        waitsForRun = waits;
        if (waits) {
            // The wait for a read counts from when one may be asked for.
            Arrays.fill(trimWantedSince, Double.NaN);
        }
    }

    /**
     * A read of the ECU's learned trims came back.
     * @param trims the table's trims [row][col] as fractions; null when the read failed or does not fit the table
     * @param requestedAt when the read was asked for, on the caller's clock
     * @param learns the tune lets the ECU learn its trims
     */
    void trimsRead(int table, @Nullable double[][] trims, double requestedAt, boolean learns) {
        trimLearns[table] = learns;
        trimRead[table] = trims;
        trimsMismatch[table] = false;
        if (trims != null) {
            trimReadAt[table] = requestedAt;
            // A late answer is counted for what the cells show, but a leaner write keeps waiting for a usable one.
            boolean usable = now - requestedAt <= TRIM_DECIDE_SECONDS;
            if (usable) {
                trimUsableAt[table] = requestedAt;
            }
            // Strictly later: a read sent in the tick a write became due may predate the frames that made it due.
            if (usable && requestedAt > trimWantedSince[table]) {
                trimWantedSince[table] = Double.NaN;
            }
        }
    }

    /**
     * A read came back whose trims cannot be matched to the table's cells: no fuel is taken out of it until a read
     * that fits comes.
     */
    void trimsDoNotFit(int table, boolean learns) {
        trimsRead(table, null, Double.NaN, learns);
        trimsMismatch[table] = true;
    }

    /** The newest read of the table's trims could not be matched to its cells ({@link #trimsDoNotFit}). */
    boolean trimsMismatch(int table) {
        return trimsCounted && trimsMismatch[table];
    }

    /**
     * [tag:ve_trim_other_load] The table's VE runs on another load than the ECU's trims (a VE override): a trim cell
     * belongs to another operating point, so no read ever counts for the table and none is waited for. A leaner write
     * counts instead on the trim the ECU applied to the readings in the cell's data ({@link VeAutotune#floorAppliedTrim})
     * and keeps to {@link VeTrimFloor} with it, as with a read; where that trim is unknown, no fuel is taken out
     * ({@link VeCellProposal.TrimHold#MISMATCH}). It holds for the rest of the session; reads that come later change
     * nothing of it.
     * @param learns the tune lets the ECU learn its trims during the session
     */
    void trimsOnOtherLoad(int table, boolean learns) {
        trimLearns[table] = learns;
        trimsOtherLoad[table] = true;
        trimsMismatch[table] = false;
        trimWantedSince[table] = Double.NaN;
    }

    /** {@link #trimsOnOtherLoad(int, boolean)} was said of the table, and the ECU adds its trims. */
    boolean trimsOnOtherLoad(int table) {
        return trimsCounted && trimsOtherLoad[table];
    }

    /**
     * [tag:ve_trim_other_load] The table is on another load and the INI does not report the trim the ECU applies:
     * nothing counts the trims, so no fuel is taken out of it.
     */
    boolean otherLoadUncounted(int table) {
        return trimsOnOtherLoad(table) && !tunes.get(table).reportsAppliedTrim();
    }

    /** Leaner writes of the table can count on its trims now: none are added, a good read is fresh, or none counts. */
    boolean trimsFresh(int table) {
        return !trimsCounted || trimsOtherLoad[table]
            || trimRead[table] != null && now - trimReadAt[table] <= TRIM_DECIDE_SECONDS;
    }

    /** Since when a leaner write of the table waits for a trim read, on the caller's clock; NaN while none does. */
    double trimWantedSinceForUnitTest(int table) {
        return trimWantedSince[table];
    }

    /** A leaner write of the table waits for a fresh read of its trims: the caller reads them. */
    boolean wantsTrims(int table) {
        return trimsCounted && !trimsOtherLoad[table] && !Double.isNaN(trimWantedSince[table]);
    }

    /**
     * Seconds since the newest usable trim read of the table was asked for (since Start while none came), once a
     * wanted read has not come usable for {@link #TRIM_UNREAD_SAY_SECONDS} or the newest read failed, and that is at
     * least as long ago; NaN otherwise, and while none may be asked for yet ({@link #waitsForRun(boolean)}). No fuel is
     * taken out of the table meanwhile; fuel is still added.
     */
    double trimsUnreadSeconds(int table) {
        if (waitsForRun || !trimsCounted || trimsMismatch[table] || trimsOtherLoad[table]
                || trimRead[table] != null && !(now - trimWantedSince[table] >= TRIM_UNREAD_SAY_SECONDS)) {
            return Double.NaN;
        }
        double since = Double.isNaN(trimUsableAt[table]) ? startedAt : trimUsableAt[table];
        return now - since >= TRIM_UNREAD_SAY_SECONDS ? now - since : Double.NaN;
    }

    /**
     * The ECU can give a trim of the cell back by itself: it learns its trims, and the cell is not in its overrun
     * region nor in the last load row or RPM column, whose upper half the firmware never learns.
     */
    boolean ecuRelearns(int table, int row, int col) {
        if (!trimsCounted || !trimLearns[table]) {
            return false;
        }
        return learnable(table, row, col);
    }

    /**
     * [tag:ve_keep_armed_learns_no_trims] The tune lets the ECU learn trims, but the session keeps its suspend armed, so
     * it learns none during the session and gives trims back only slowly after Stop; set by the caller at Start.
     */
    boolean learnsAfterStop;

    /** The ECU gives a trim of the cell back only after Stop ({@link #learnsAfterStop}). */
    boolean relearnsAfterStop(int table, int row, int col) {
        return trimsCounted && learnsAfterStop && learnable(table, row, col);
    }

    /** The firmware learns the cell: not in its overrun region, nor in the last load row or RPM column. */
    private boolean learnable(int table, int row, int col) {
        VeAutotune tune = tunes.get(table);
        boolean overrun = "kPa".equals(tune.loadUnit) && tune.ve.y[row] < OVERRUN_BELOW_KPA;
        return row < tune.ve.y.length - 1 && col < tune.ve.x.length - 1 && !overrun;
    }

    /** The leaner step the floor allows; tests set a stricter one than the row's limit ([tag:ve_trim_floor]). */
    double allowanceForUnitTest = Double.NaN;

    boolean writable(int table) {
        return writable[table];
    }

    /**
     * What the session offers for one cell now: the cell's live proposal within the session limits.
     * [tag:ve_lean_adds_or_clean_decides] A {@link VeAutotune#leanAddition} that the session limit leaves at the VE the
     * cell has adds nothing: the clean proposal decides instead, so it never hides a removal that is ready.
     */
    VeCellProposal proposal(int table, int row, int col) {
        VeAutotune tune = tunes.get(table);
        // The factor counts the trims the ECU applied: no trim divides the need ([tag:ve_trim_floor]).
        VeCellProposal cell = limited(table, row, col, tune.proposal(row, col, 0, tune.isLocked(row, col), false,
            limits));
        if (cell.status == VeCellProposal.Status.SESSION_LIMIT && !(cell.newVe > cell.oldVe)
                && tune.leanAddition(row, col, 0, tune.isLocked(row, col), false, limits) != null) {
            return cleanProposal(table, row, col);
        }
        return cell;
    }

    /**
     * [tag:ve_reversion_adds_fuel] {@link #proposal} from the clean data only, as it was before a flagged lean reading
     * counted at high load: what taking fuel out is decided on. It takes fuel out only as far as the cell reads rich
     * beyond what fuel added on flagged readings explains ([tag:ve_flagged_fuel_excess]).
     */
    private VeCellProposal cleanProposal(int table, int row, int col) {
        VeAutotune tune = tunes.get(table);
        return limited(table, row, col, tune.cleanProposal(row, col, 0, tune.isLocked(row, col), false, limits));
    }

    /**
     * [tag:ve_flagged_fuel_excess] What the clean proposal would write into a cell now if it adds fuel, as this session
     * limits it; NaN when it adds none.
     */
    private double cleanAddition(int table, int row, int col) {
        VeCellProposal clean = cleanProposal(table, row, col);
        return changes(clean) && clean.newVe > clean.oldVe ? clean.newVe : Double.NaN;
    }

    /**
     * The proposal comes from {@link VeAutotune#leanAddition} ([tag:ve_reversion_adds_fuel]) and, within the session
     * limits, raises the VE ([tag:ve_lean_adds_or_clean_decides]).
     */
    private boolean leanAddition(int table, int row, int col) {
        VeAutotune tune = tunes.get(table);
        VeCellProposal lean = tune.leanAddition(row, col, 0, tune.isLocked(row, col), false, limits);
        return lean != null && limited(table, row, col, lean).newVe > lean.oldVe;
    }

    /** A table's live proposal within the session limits and the trim floor. */
    private VeCellProposal limited(int table, int row, int col, VeCellProposal cell) {
        VeAutotune tune = tunes.get(table);
        if (!cell.learned()) {
            return cell;
        }
        double old = cell.oldVe;
        boolean high = highLoad(table, row);
        double low = startFuel[table][row][col] * (1 - limits.maxSessionDown(high));
        double top = startFuel[table][row][col] * (1 + limits.maxSessionUp(high));
        double grid = tune.grid();
        double value = cell.newVe;
        if (value > top) {
            value = grid > 0 ? Math.floor(top / grid + 1e-9) * grid : top;
        } else if (value < low) {
            value = grid > 0 ? Math.ceil(low / grid - 1e-9) * grid : low;
        } else {
            return floor(table, row, col, cell);
        }
        // Up to the limit in the direction the data asks for, never back from where the cell already is.
        value = cell.newVe > old ? Math.max(old, value) : Math.min(old, value);
        return floor(table, row, col, new VeCellProposal(VeCellProposal.Status.SESSION_LIMIT, cell.factor, cell.spread,
            cell.weight, cell.seconds, cell.reversionShare, cell.wantedPercent, old, 0, old, false, value,
            cell.needPercent, false).withFlaggedExcess(cell.flaggedExcess));
    }

    /**
     * [tag:ve_trim_floor] A leaner proposal as the ECU's trim of the cell leaves it: within {@link VeTrimFloor} with
     * the row's {@link #allowance}, counted on the newest good read of the trims. Without one, or while
     * {@link #trimsUnreadSeconds} says the reads do not come or no read counts yet ({@link #waitsForRun(boolean)}), it
     * keeps its value marked {@link VeCellProposal.TrimHold#UNREAD}. {@link #next} writes a leaner value only with a
     * read that is fresh and was asked for after the write became due. On another load ({@link #trimsOnOtherLoad(int, boolean)}) the trim is
     * the one the ECU applied to the cell's readings, and no read is needed. Every other proposal is as it was.
     */
    private VeCellProposal floor(int table, int row, int col, VeCellProposal cell) {
        if (!(cell.newVe < cell.oldVe)) {
            return cell;
        }
        if (trimsMismatch(table)) {
            return cell.unread(VeCellProposal.TrimHold.MISMATCH);
        }
        VeAutotune tune = tunes.get(table);
        boolean otherLoad = trimsOnOtherLoad(table);
        boolean learns;
        boolean afterStop;
        double trim;
        if (otherLoad) {
            // [tag:ve_trim_other_load] The trim cell of the VE cell's index is another operating point: the trim the
            // ECU applied to this cell's readings counts. Whether the ECU gives it back is the table's fact, as the
            // trim's own cell is not this one.
            trim = tune.floorAppliedTrim(row, col);
            if (Double.isNaN(trim)) {
                return cell.unread(VeCellProposal.TrimHold.MISMATCH);
            }
            learns = trimLearns[table];
            afterStop = !learns && learnsAfterStop;
        } else {
            if (trimsCounted && (waitsForRun || trimRead[table] == null
                    || !Double.isNaN(trimsUnreadSeconds(table)))) {
                return cell.unread(VeCellProposal.TrimHold.UNREAD);
            }
            learns = ecuRelearns(table, row, col);
            afterStop = !learns && relearnsAfterStop(table, row, col);
            trim = trimsCounted ? trimRead[table][row][col] : 0;
        }
        double allowance = allowance(table, row);
        // [tag:ve_flagged_fuel_excess] The floor counts the factor as the removal was computed from it.
        double factor = cell.removalFactor();
        VeTrimFloor.Result limited = VeTrimFloor.limit(cell.newVe, cell.oldVe, factor, trim,
            tune.floorEnrichment(row, col), allowance, tune.grid());
        switch (limited.outcome) {
            case CUT:
                return cell.heldByTrim(VeCellProposal.TrimHold.CUT, limited.value, trim, learns, afterStop, otherLoad);
            case BLOCKED:
                return cell.heldByTrim(VeCellProposal.TrimHold.HELD, cell.oldVe, trim, learns, afterStop, otherLoad);
            default:
                return cell;
        }
    }

    /** The row is high load with this session's limits. */
    boolean highLoad(int table, int row) {
        return tunes.get(table).highLoadRows(limits)[row];
    }

    /** The cell's fuel reached the session limit in the direction its data asks for. */
    boolean atSessionLimit(int table, int row, int col) {
        return proposal(table, row, col).status == VeCellProposal.Status.SESSION_LIMIT;
    }

    /**
     * Whether a cell is written now.
     * @param now the time of the newest judged point, on the frames' clock
     */
    boolean due(int table, int row, int col, double now) {
        return due(table, row, col, now, true);
    }

    /**
     * {@link #due(int, int, int, double)}; with {@code average} false a hold that only the averaged point shows
     * ([tag:ve_hold_average]) does not count.
     */
    private boolean due(int table, int row, int col, double now, boolean average) {
        if (dueAsOffered(table, row, col, now, average)) {
            return true;
        }
        // [tag:ve_kept_data_never_holds_fuel] A written high-load cell offers the larger of its two additions (all of
        // its data, its data since the write), and is due as soon as either is due by its own weight; by the clean
        // data's weight, so that flagged readings never make it due sooner ([tag:ve_reversion_adds_fuel]).
        VeAutotune tune = tunes.get(table);
        VeCellProposal other = tune.otherAddition(row, col, 0, tune.isLocked(row, col), false, limits);
        if (other == null) {
            return false;
        }
        VeCellProposal cell = proposal(table, row, col);
        return changes(cell) && cell.newVe > cell.oldVe
            && due(table, row, col, now, average, limited(table, row, col, other), false);
    }

    /**
     * [tag:ve_fill_mark] For the display: the cell's data against the weight at which it is due at a hold, by the
     * proposal that decides it as {@link #due} does: the clean proposal where it decides the timing of a lean
     * addition, and in a written warning-row cell the larger of its two additions' shares
     * ([tag:ve_kept_data_never_holds_fuel]). 1 or more: due by its weight. Display only; it decides nothing.
     */
    double dueShare(int table, int row, int col) {
        VeAutotune tune = tunes.get(table);
        VeCellProposal cell = proposal(table, row, col);
        double share = share(table, cell);
        if (leanAddition(table, row, col)) {
            VeCellProposal clean = cleanProposal(table, row, col);
            if (changes(clean) && clean.newVe > clean.oldVe) {
                share = share(table, clean);
            } else if (changes(clean)) {
                share = Math.max(share, share(table, clean));
            }
        }
        VeCellProposal other = tune.otherAddition(row, col, 0, tune.isLocked(row, col), false, limits);
        if (other != null && changes(cell) && cell.newVe > cell.oldVe) {
            share = Math.max(share, share(table, limited(table, row, col, other)));
        }
        return share;
    }

    /**
     * [tag:ve_removal_waits_for_since_write] {@link VeAutotune#waitsForReadingsSinceWrite} within the session limits.
     * A live proposal moves no trim in, so the fuel it is below is the cell's VE.
     */
    boolean waitsForReadingsSinceWrite(int table, int row, int col, VeCellProposal cell) {
        return tunes.get(table).waitsForReadingsSinceWrite(row, col, cell, limits);
    }

    /**
     * What the screen shows of a cell in this session: {@link #proposal}, but a removal that waits for the readings
     * since the cell's last write ([tag:ve_removal_waits_for_since_write]) as a cell being checked
     * ({@link VeCellProposal#checkingSinceWrite}), so the cell box, its mark and the tooltip say what those readings
     * measure and offer no removal. Display only; it decides nothing.
     */
    VeCellProposal shownProposal(int table, int row, int col) {
        VeCellProposal cell = proposal(table, row, col);
        if (changes(cell) && !cell.waitsForTrims() && removalStop[table] == null
                && waitsForReadingsSinceWrite(table, row, col, cell)) {
            return cell.checkingSinceWrite();
        }
        return cell;
    }

    /** The proposal's weight against {@link #dueWeight}. */
    private double share(int table, VeCellProposal cell) {
        double due = dueWeight(table, cell);
        return due > 0 && cell.weight > 0 ? cell.weight / due : 0;
    }

    private boolean dueAsOffered(int table, int row, int col, double now, boolean average) {
        dueByFlaggedOnly = false;
        if (leanAddition(table, row, col)) {
            // [tag:ve_reversion_adds_fuel] The clean proposal is decided first, as without the flagged readings. Where
            // it adds fuel itself the addition keeps its timing and goes
            // out with the larger value: the flagged weight never makes it due sooner with less. Only a cell the
            // clean data does not add to (held, too little data, or taking fuel out) is due by the flagged readings'
            // own data, and never later than the clean proposal would have been.
            VeCellProposal cell = proposal(table, row, col);
            VeCellProposal clean = cleanProposal(table, row, col);
            boolean cleanDue = due(table, row, col, now, average, clean, false);
            if (!changes(cell)) {
                return false;
            }
            if (changes(clean) && clean.newVe > clean.oldVe) {
                return cleanDue;
            }
            if (cleanDue) {
                return true;
            }
            dueByFlaggedOnly = due(table, row, col, now, average, cell, true);
            return dueByFlaggedOnly;
        }
        return due(table, row, col, now, average, proposal(table, row, col), false);
    }

    /**
     * [tag:ve_reversion_adds_fuel] The last {@link #due(int, int, int, double, boolean)} that answered true did so only
     * by the flagged readings' own data: the clean data alone would not have written the cell now.
     */
    private boolean dueByFlaggedOnly;

    /** @param lean the cell's data counts the flagged readings {@link VeAutotune#leanStats} learned */
    private boolean due(int table, int row, int col, double now, boolean average, VeCellProposal cell, boolean lean) {
        if (!changes(cell)) {
            return false;
        }
        VeAutotune tune = tunes.get(table);
        boolean leaner = cell.newVe < cell.oldVe;
        if (leaner && removalStop[table] != null) {
            return false;
        }
        if (leaner && waitsForReadingsSinceWrite(table, row, col, cell)) {
            return false;
        }
        // [tag:ve_hold_average] Where the averageHold seam is on (tests only), in a high-load row taking fuel out at a
        // hold needs the point itself to hold, and a hold that only the averaged point shows adds fuel only where the
        // cell's data spreads no more than MAX_SPREAD_AVERAGE_HOLD:
        // a corner written alone moves the data it shares with the other corners, which then get their fuel at other
        // moments than by the point's own hold.
        if (cell.weight >= dueWeight(table, cell) && (tune.holdingStill(now, row, col)
                || average && !leaner && cell.spread <= MAX_SPREAD_AVERAGE_HOLD && tune.holding(now, row, col))) {
            return true;
        }
        // [tag:ve_idle_average_hold] Below the high-load rows the averaged point's hold counts for adding fuel and for
        // taking it out, at the cell's full weight, with no spread limit and whatever averageHold says: an idle that
        // pulses or hunts never holds still, and with the 10 % load band its data never pauses for the passed rule,
        // so a cell there would otherwise wait for minutes, lean or rich. That includes a warning row below a raised
        // "High load starts at". In a high-load row (always a warning row) it counts for adding fuel only, also at the
        // cell's due weight and with no spread limit: MAP pulsation at high load keeps the point itself from holding
        // still, and a lean reading there always gets its fuel. Taking fuel out of a high-load row still waits for the
        // point itself or the passed rule.
        if ((!highLoad(table, row) || !leaner && tune.guardedRows(limits)[row])
                && cell.weight >= dueWeight(table, cell) && tune.averageHolds(now, row, col)) {
            return true;
        }
        return cell.weight >= PASSED_WEIGHT && passed(tune, row, col, now, lean);
    }

    /**
     * The clean weight at which this proposal is written while the operating point holds: the weight at which it gets
     * its whole change ({@link VeAutotune#fullWeight}), {@link #DUE_WEIGHT} near the target and
     * {@link VeAutotune#FAST_WEIGHT} far from it.
     */
    double dueWeight(int table, VeCellProposal cell) {
        return tunes.get(table).fullWeight(cell.needPercent / 100);
    }

    /** The cell's data asks for another VE that its status lets out. */
    private static boolean changes(VeCellProposal cell) {
        return cell.newVe != cell.oldVe && (cell.status == VeCellProposal.Status.UPDATED
            || cell.status == VeCellProposal.Status.LIMITED || cell.status == VeCellProposal.Status.SESSION_LIMIT);
    }

    /** For tests: the engine went past the cell ({@link #passed}), so a write now may be one the passed rule sent. */
    boolean passedForUnitTest(int table, int row, int col, double now) {
        return passed(tunes.get(table), row, col, now, false);
    }

    /**
     * For tests: the cell has the full weight at a hold that only the averaged point shows ([tag:ve_hold_average]), so
     * a write now may be one the averaged hold made due.
     */
    boolean averageOnlyHoldForUnitTest(int table, int row, int col, double now) {
        VeAutotune tune = tunes.get(table);
        VeCellProposal cell = proposal(table, row, col);
        return cell.weight >= dueWeight(table, cell) && tune.averageHolds(now, row, col)
            && !tune.holdingStill(now, row, col);
    }

    /** No more fuel is taken out of the table in this session; fuel is still added where it reads lean. */
    void stopTakingOut(int table, String why, String advice) {
        if (removalStop[table] == null) {
            removalStop[table] = tunes.get(table).ve.title + ": no more fuel is taken out, because " + why + ". Fuel "
                + "is still added where it reads lean. " + advice;
        }
    }

    /** Why no more fuel is taken out of the table, or null. */
    @Nullable
    String removalStop(int table) {
        return removalStop[table];
    }

    /**
     * No new data reached the cell or any cell next to it for {@link #PASSED_SECONDS}. A write rescales the data of
     * every square around the cell to the new fuel, and the written cell keeps only half of it; waiting for the
     * neighbours writes all cells of a sweep together once it ended, each with all of its data.
     */
    private static boolean passed(VeAutotune tune, int row, int col, double now, boolean lean) {
        for (int r = Math.max(0, row - 1); r <= Math.min(tune.ve.y.length - 1, row + 1); r++) {
            for (int c = Math.max(0, col - 1); c <= Math.min(tune.ve.x.length - 1, col + 1); c++) {
                if (now - (lean ? tune.leanLastData(r, c) : tune.lastData(r, c)) < PASSED_SECONDS) {
                    return false;
                }
            }
        }
        return true;
    }

    /** {@link #next(double[], boolean[], boolean[], boolean)} with one judged time for every table. */
    @Nullable
    Write next(double now, @Nullable boolean[] free, boolean[] settled, boolean average) {
        return next(everyTable(now), free, settled, average);
    }

    /** The same time for every table. */
    private double[] everyTable(double time) {
        double[] times = new double[tunes.size()];
        Arrays.fill(times, time);
        return times;
    }

    /**
     * The cells to write now in every writable table, or null when none is due.
     * @param judged per table, the time of the newest point that table judged, on the frames' clock: each table's
     *               cells are decided on its own clock ([tag:ve_delay_per_table])
     * @param free per table, whether fuel may be added to it now; null for every table
     * @param settled per table, whether fuel may be taken out of it now: {@link VeLiveWriter#WRITE_INTERVAL} after
     *                the last write of any kind to it, so the frames after it ran with its new fuel for that long. A
     *                leaner cell of a table that is not settled stays due and goes out once it is.
     * @param average whether a hold that only the averaged point shows counts ([tag:ve_hold_average])
     */
    @Nullable
    Write next(double[] judged, @Nullable boolean[] free, boolean[] settled, boolean average) {
        List<Change> changes = new ArrayList<>();
        for (int t = 0; t < tunes.size(); t++) {
            if (!writable(t)) {
                continue;
            }
            double now = judged[t];
            VeAutotune tune = tunes.get(t);
            for (int row = 0; row < tune.ve.y.length; row++) {
                for (int col = 0; col < tune.ve.x.length; col++) {
                    VeCellProposal cell = due(t, row, col, now, average) ? proposal(t, row, col) : null;
                    boolean flagged = dueByFlaggedOnly;
                    if (cell != null && cell.newVe > cell.oldVe && free != null && !free[t]) {
                        cell = null;
                    }
                    boolean leaner = cell != null && cell.newVe < cell.oldVe;
                    if (!leaner || !trimsCounted) {
                        leanDueSince[t][row][col] = Double.NaN;
                    } else if (Double.isNaN(leanDueSince[t][row][col])) {
                        leanDueSince[t][row][col] = this.now;
                    }
                    // [tag:ve_trim_floor] A leaner write waits for a good trim read asked for after it became due
                    // (strictly: a read of the same tick may predate the frames that made it due) and decided within
                    // TRIM_DECIDE_SECONDS of it; adding fuel never waits. [tag:ve_trim_other_load] On another load
                    // no read counts: only a cell whose applied trim is unknown waits, and asks for no read.
                    boolean otherLoad = trimsOnOtherLoad(t);
                    boolean waits = leaner && trimsCounted && (otherLoad
                        ? cell.trimHold == VeCellProposal.TrimHold.MISMATCH
                        : cell.trimHold == VeCellProposal.TrimHold.UNREAD
                        || cell.trimHold == VeCellProposal.TrimHold.MISMATCH
                        || !trimsFresh(t) || !(trimUsableAt[t] > leanDueSince[t][row][col])
                        || !(trimReadAt[t] == trimUsableAt[t]));
                    // [tag:ve_high_load_addition_now] A write outside the pace unsettles only the cells it changed.
                    boolean unsettled = cell != null && !waits && leaner && (!settled[t]
                        || this.now - outsideWrittenAt[t][row][col] < VeLiveWriter.WRITE_INTERVAL);
                    double deferred = settledDueSince[t][row][col];
                    settledDueSince[t][row][col] = unsettled ? (Double.isNaN(deferred) ? this.now : deferred)
                        : Double.NaN;
                    if (waits) {
                        if (!otherLoad && !waitsForRun && Double.isNaN(trimWantedSince[t])) {
                            trimWantedSince[t] = this.now;
                        }
                    } else if (cell != null && !unsettled) {
                        changes.add(change(t, row, col, cell, flagged).deferredSince(leaner ? deferred : Double.NaN));
                        leanDueSince[t][row][col] = Double.NaN;
                    }
                }
            }
        }
        changes.removeIf(change -> !writable(change.table));
        return changes.isEmpty() ? null : new Write(changes);
    }

    /**
     * The fuel additions {@link #next} would write now with these arguments; nothing is decided or moved here. Null
     * when none is due.
     */
    @Nullable
    Write adding(double now, @Nullable boolean[] free, boolean average) {
        return adding(everyTable(now), free, average);
    }

    /** {@link #adding(double, boolean[], boolean)} with each table's own judged time. */
    @Nullable
    Write adding(double[] judged, @Nullable boolean[] free, boolean average) {
        return additions(judged, free, average, false);
    }

    /**
     * [tag:ve_high_load_addition_now] The fuel additions {@link #adding} finds due now in the high-load rows on clean
     * data, which go out outside the decisions' pace; nothing is decided or moved here. An addition offered only on
     * flagged readings is left to the decisions ([tag:ve_reversion_adds_fuel]). Null when none is due.
     */
    @Nullable
    Write highLoadAdding(double[] judged) {
        Write all = additions(judged, null, false, false);
        if (all == null) {
            return null;
        }
        List<Change> changes = new ArrayList<>();
        for (Change change : all.changes) {
            if (!change.flagged && highLoad(change.table, change.row)) {
                changes.add(change);
            }
        }
        return changes.isEmpty() ? null : new Write(changes);
    }

    /**
     * The fuel additions due now only by a hold of the averaged point ([tag:ve_hold_average]), in the tables
     * {@code free} lets through. Null when none is due.
     */
    @Nullable
    Write averaged(double now, boolean[] free) {
        return averaged(everyTable(now), free);
    }

    /** {@link #averaged(double, boolean[])} with each table's own judged time. */
    @Nullable
    Write averaged(double[] judged, boolean[] free) {
        for (int t = 0; t < tunes.size(); t++) {
            if (tunes.get(t).holdingByAverageOnly(judged[t])) {
                return additions(judged, free, true, true);
            }
        }
        return null;
    }

    @Nullable
    private Write additions(double[] judged, @Nullable boolean[] free, boolean average, boolean onlyAverage) {
        List<Change> changes = new ArrayList<>();
        for (int t = 0; t < tunes.size(); t++) {
            if (free != null && !free[t] || !writable(t)) {
                continue;
            }
            double now = judged[t];
            VeAutotune tune = tunes.get(t);
            for (int row = 0; row < tune.ve.y.length; row++) {
                for (int col = 0; col < tune.ve.x.length; col++) {
                    VeCellProposal cell = proposal(t, row, col);
                    if (cell.newVe > cell.oldVe && due(t, row, col, now, average)) {
                        boolean flagged = dueByFlaggedOnly;
                        if (onlyAverage && due(t, row, col, now, false)) {
                            continue;
                        }
                        changes.add(change(t, row, col, cell, flagged));
                    }
                }
            }
        }
        return changes.isEmpty() ? null : new Write(changes);
    }

    /**
     * The cells of {@code write}, additions due earlier, that still add fuel: their table is written and free, the
     * cell is not locked and still holds the VE they were decided on, and its data, as it reads now (rescaled to a
     * write confirmed since), still asks for more fuel. Each goes out with the VE its data asks for now; only the hold
     * or pass that made it due is not asked again. Null when none does, or when {@code write} is null.
     * @param free per table, whether fuel may be added to it now; null for every table
     */
    @Nullable
    Write stillAdding(@Nullable Write write, @Nullable boolean[] free) {
        if (write == null) {
            return null;
        }
        List<Change> changes = new ArrayList<>();
        for (Change change : write.changes) {
            VeAutotune tune = tunes.get(change.table);
            if (!writable(change.table) || free != null && !free[change.table]
                    || tune.isLocked(change.row, change.col)
                    || tune.ve.values[change.row][change.col] != change.oldVe) {
                continue;
            }
            VeCellProposal cell = proposal(change.table, change.row, change.col);
            if (changes(cell) && cell.oldVe == change.oldVe && cell.newVe > cell.oldVe) {
                changes.add(change(change.table, change.row, change.col, cell, stillFlagged(change)));
            }
        }
        return changes.isEmpty() ? null : new Write(changes);
    }

    /**
     * [tag:ve_reversion_adds_fuel] Without the averaged hold additions wait only for a write of flagged readings alone,
     * one the clean data would not have sent, so each would have gone out with the VE it was due with: the cells of
     * {@code write} whose table is written, that are not locked and still hold the VE they were decided on. Each goes
     * out with that VE, or with more where its data, as they read now, ask for more. Null when none does, or when
     * {@code write} is null.
     */
    @Nullable
    Write queuedAdding(@Nullable Write write) {
        if (write == null) {
            return null;
        }
        List<Change> changes = new ArrayList<>();
        for (Change change : write.changes) {
            VeAutotune tune = tunes.get(change.table);
            if (!writable(change.table) || tune.isLocked(change.row, change.col)
                    || tune.ve.values[change.row][change.col] != change.oldVe) {
                continue;
            }
            VeCellProposal cell = proposal(change.table, change.row, change.col);
            boolean flagged = stillFlagged(change);
            if (changes(cell) && cell.oldVe == change.oldVe && cell.newVe > change.newVe) {
                changes.add(change(change.table, change.row, change.col, cell, flagged));
            } else {
                changes.add(new Change(change.table, change.row, change.col, change.oldVe, change.newVe,
                    change.factor, flagged, change.lean, change.cleanVe));
            }
        }
        return changes.isEmpty() ? null : new Write(changes);
    }

    /**
     * [tag:ve_reversion_adds_fuel] A waiting change offered on flagged readings alone counts as such only while the
     * clean data add no fuel to its cell: once they do, the write that sends it keeps the pace a clean write keeps.
     */
    private boolean stillFlagged(Change change) {
        return change.flagged && Double.isNaN(cleanAddition(change.table, change.row, change.col));
    }

    /** One cell's change as the session decides it now. */
    private Change change(int table, int row, int col, VeCellProposal cell, boolean flagged) {
        boolean lean = leanAddition(table, row, col);
        return new Change(table, row, col, cell.oldVe, cell.newVe, cell.factor, flagged, lean,
            lean ? cleanAddition(table, row, col) : Double.NaN);
    }

    /**
     * The changes of {@code first} and those of {@code second} for other cells; null when both are null. A cell in
     * both keeps {@code first}'s change, flagged only when both offered it only on flagged readings.
     */
    @Nullable
    Write join(@Nullable Write first, @Nullable Write second) {
        if (first == null || second == null) {
            return first == null ? second : first;
        }
        List<Change> changes = new ArrayList<>();
        for (Change change : first.changes) {
            Change other = second.changes.stream().filter(c -> c.table == change.table && c.row == change.row
                && c.col == change.col).findFirst().orElse(null);
            changes.add(other == null || !change.flagged || other.flagged ? change : change.clean());
        }
        for (Change change : second.changes) {
            if (first.changes.stream().noneMatch(c -> c.table == change.table && c.row == change.row
                    && c.col == change.col)) {
                changes.add(change);
            }
        }
        return new Write(changes);
    }

    /**
     * The write is on its way to the ECU. [tag:ve_flagged_fuel_excess] Its additions from flagged readings count in
     * their table's fuel added that way from now on, also when the ECU never confirms the write: that keeps fuel. Its
     * removals shrink their cells' fuel added that way by the same ratio.
     */
    /**
     * [tag:ve_high_load_addition_now] {@link #sent} of a write outside the decisions' pace: fuel comes out of its cells
     * only {@link VeLiveWriter#WRITE_INTERVAL} after it.
     */
    void sentOutsidePace(Write write) {
        sent(write);
        for (Change change : write.changes) {
            outsideWrittenAt[change.table][change.row][change.col] = now;
        }
    }

    void sent(Write write) {
        for (Change change : write.changes) {
            if (change.lean && change.newVe > change.oldVe) {
                tunes.get(change.table).flaggedFuelSent(change.row, change.col, change.oldVe, change.newVe,
                    change.cleanVe);
            } else if (change.newVe < change.oldVe) {
                tunes.get(change.table).flaggedFuelTakenOut(change.row, change.col, change.oldVe, change.newVe);
            }
        }
        sent = write;
        lastSentForUnitTest = write;
        sentTrimsForUnitTest = trimRead.clone();
    }

    /** The newest write sent, and per table the trim read its leaner cells counted on, for tests. */
    @Nullable
    Write lastSentForUnitTest;
    @Nullable
    double[][][] sentTrimsForUnitTest;

    /** The leaner step the floor allows in the row: its leaner step limit, at most 5 % or 2 % ([tag:ve_trim_floor]). */
    double allowance(int table, int row) {
        if (!Double.isNaN(allowanceForUnitTest)) {
            return allowanceForUnitTest;
        }
        boolean high = highLoad(table, row);
        return VeTrimFloor.allowance(limits.maxStepDown(high), high);
    }

    /**
     * The ECU's RAM holds a write: the tables take the VE it runs from now on.
     * @param since the frames' time from which on the ECU surely runs it
     */
    void confirmed(ConfigurationImage ram, double since) {
        writes++;
        for (VeAutotune tune : tunes) {
            writtenCells += tune.reloadVe(ram, since).size();
        }
        sent = null;
    }

    /**
     * The ECU's RAM holds the VE Restore wrote: the tables take it; it is not a live write. Their cells hold the fuel
     * added on flagged readings they held at Start ([tag:ve_flagged_fuel_excess]): Restore writes the VE of Start,
     * or that VE from before Start moved the trims into it, which holds the same such fuel. The restored cells keep no
     * data ([tag:ve_restore_drops_data]): Restore undoes corrections the operator does not trust, and their data would
     * write them back at the next Start; the cells next to them keep theirs rescaled to the restored fuel.
     */
    void restored(ConfigurationImage ram, double since) {
        restored(ram, since, null);
    }

    /**
     * {@link #restored(ConfigurationImage, double)} after Restore dropped a live write still on its way: the cells that
     * write was changing lose their data too, though the tables never took it.
     * @param dropped per table in {@link #veBytes} order, the VE the dropped write was to give the ECU; null for none
     */
    void restored(ConfigurationImage ram, double since, @Nullable byte[][] dropped) {
        ConfigurationImage abandoned = null;
        if (dropped != null && dropped.length == offsets.length) {
            abandoned = ram.clone();
            restore(abandoned, dropped);
        }
        for (int t = 0; t < tunes.size(); t++) {
            tunes.get(t).reloadVe(ram, since, false, abandoned);
            tunes.get(t).restoreFlaggedFuel(startFlaggedFuel[t]);
        }
        sent = null;
    }

    /** The ECU adds its learned trims to the fuel, as the tune said at Start. */
    boolean trimsCounted() {
        return trimsCounted;
    }

    /**
     * The tables were read again from the working tune with the same cells (a setting changed that cleared their
     * data): the session goes on with them, its VE at Start, limits and counts as they were.
     * @return false, and nothing changed, when the tables are not the same cells
     */
    boolean retable(List<VeAutotune> again) {
        if (again.size() != tunes.size()) {
            return false;
        }
        for (int t = 0; t < tunes.size(); t++) {
            VeAutotune before = tunes.get(t);
            VeAutotune after = again.get(t);
            if (!before.ve.field.getName().equals(after.ve.field.getName())
                    || before.ve.field.getOffset() != after.ve.field.getOffset()
                    || before.ve.y.length != after.ve.y.length || before.ve.x.length != after.ve.x.length) {
                return false;
            }
        }
        tunes = new ArrayList<>(again);
        return true;
    }

    /**
     * VE cells were edited outside live tuning: each cell whose stored bytes differ from {@code before} starts from
     * the edited value. Restore writes it back as edited, and its fuel change and session limit count from it.
     * @param before per table, the VE this session expected, in {@link #veBytes} order
     */
    void handEdited(byte[][] before, ConfigurationImage image) {
        for (int t = 0; t < tunes.size() && t < before.length; t++) {
            VeAutotune tune = tunes.get(t);
            byte[] now = tune.veBytes(image);
            int rows = tune.ve.y.length;
            int cols = tune.ve.x.length;
            if (before[t] == null || now.length != before[t].length || now.length % (rows * cols) != 0) {
                continue;
            }
            int size = now.length / (rows * cols);
            Double[][] values = null;
            for (int row = 0; row < rows; row++) {
                for (int col = 0; col < cols; col++) {
                    int at = (row * cols + col) * size;
                    if (Arrays.equals(Arrays.copyOfRange(now, at, at + size),
                            Arrays.copyOfRange(before[t], at, at + size))) {
                        continue;
                    }
                    if (values == null) {
                        values = ConfigurationImageGetterSetter.getArrayValues(tune.ve.field, image);
                    }
                    System.arraycopy(now, at, startBytes[t], at, size);
                    startFuel[t][row][col] = values[row][col];
                    if (row < handEdited[t].length && col < handEdited[t][row].length) {
                        handEdited[t][row][col] = true;
                    }
                }
            }
        }
    }

    /** The operator edited the cell by hand during the session ({@link #handEdited(byte[][], ConfigurationImage)}). */
    boolean handEdited(int table, int row, int col) {
        return table >= 0 && table < handEdited.length && row >= 0 && row < handEdited[table].length && col >= 0
            && col < handEdited[table][row].length && handEdited[table][row][col];
    }

    /** Some cell of some table was edited by hand during the session. */
    boolean anyHandEdited() {
        for (boolean[][] table : handEdited) {
            for (boolean[] row : table) {
                for (boolean cell : row) {
                    if (cell) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Writes the VE every table had at Start. */
    void restore(ConfigurationImage image) {
        restore(image, startBytes);
    }

    /** Writes these stored bytes into every table, in {@link #veBytes} order. */
    void restore(ConfigurationImage image, byte[][] bytes) {
        for (int t = 0; t < bytes.length; t++) {
            System.arraycopy(bytes[t], 0, image.getContent(), offsets[t], bytes[t].length);
        }
    }

    /**
     * [tag:ve_changed_count] Of the {@link #changedCells()}, those whose VE in this tune is the one the session gave
     * them. Display only.
     */
    int heldChanges(ConfigurationImage image) {
        int held = 0;
        for (int t = 0; t < tunes.size(); t++) {
            VeAutotune tune = tunes.get(t);
            if (image.getSize() < tune.ve.field.getOffset() + tune.ve.field.getSize()) {
                continue;
            }
            Double[][] values = ConfigurationImageGetterSetter.getArrayValues(tune.ve.field, image);
            for (int row = 0; row < tune.ve.y.length; row++) {
                for (int col = 0; col < tune.ve.x.length; col++) {
                    if (Math.abs(fuelChange(t, row, col)) > 1e-9 && values[row][col].equals(tune.ve.values[row][col])) {
                        held++;
                    }
                }
            }
        }
        return held;
    }

    boolean holdsStart(@Nullable ConfigurationImage image) {
        byte[][] bytes = veBytes(image);
        return bytes != null && Arrays.deepEquals(bytes, startBytes);
    }

    /** The stored bytes of every table in the image; null for a missing or short image. */
    @Nullable
    byte[][] veBytes(@Nullable ConfigurationImage image) {
        if (image == null) {
            return null;
        }
        byte[][] bytes = new byte[tunes.size()][];
        for (int t = 0; t < tunes.size(); t++) {
            VeAutotune tune = tunes.get(t);
            if (image.getSize() < tune.ve.field.getOffset() + tune.ve.field.getSize()) {
                return null;
            }
            bytes[t] = tune.veBytes(image);
        }
        return bytes;
    }

    /**
     * [tag:ve_changed_count] Cells of every table whose fuel differs from Start: what every text that says "changed"
     * counts, the live line's sum and each table's part of the session line. Display only.
     */
    int changedCells() {
        int changed = 0;
        for (int t = 0; t < tunes.size(); t++) {
            changed += changedCells(t);
        }
        return changed;
    }

    /** [tag:ve_changed_count] The table's cells whose fuel differs from Start. */
    int changedCells(int table) {
        VeAutotune tune = tunes.get(table);
        int changed = 0;
        for (int row = 0; row < tune.ve.y.length; row++) {
            for (int col = 0; col < tune.ve.x.length; col++) {
                if (Math.abs(fuelChange(table, row, col)) > 1e-9) {
                    changed++;
                }
            }
        }
        return changed;
    }

    /** [tag:ve_result_card] A cell at its session limit, with the proposal the summary judged it by. */
    static final class LimitCell {
        final int table;
        final int row;
        final int col;
        final VeCellProposal cell;

        LimitCell(int table, int row, int col, VeCellProposal cell) {
            this.table = table;
            this.row = row;
            this.col = col;
            this.cell = cell;
        }
    }

    /** See {@link #limitCells()}. */
    private List<LimitCell> limitCells = Collections.emptyList();

    /**
     * [tag:ve_result_card] The cells the newest {@link #summary()} counted at a session limit, for display; empty before
     * one. Kept from its own loop, because asking for a cell's proposal once more can move its done hold
     * ([tag:ve_done_hold]).
     */
    List<LimitCell> limitCells() {
        return limitCells;
    }

    /** Per table: cells whose fuel differs from Start, the largest change, and cells at a session limit. */
    List<String> summary() {
        List<String> lines = new ArrayList<>();
        List<LimitCell> atLimit = new ArrayList<>();
        for (int t = 0; t < tunes.size(); t++) {
            VeAutotune tune = tunes.get(t);
            int changed = 0;
            int limit = 0;
            double largest = 0;
            for (int row = 0; row < tune.ve.y.length; row++) {
                for (int col = 0; col < tune.ve.x.length; col++) {
                    double change = fuelChange(t, row, col);
                    if (Math.abs(change) > 1e-9) {
                        changed++;
                        if (Math.abs(change) > Math.abs(largest)) {
                            largest = change;
                        }
                    }
                    VeCellProposal cell = proposal(t, row, col);
                    if (cell.status == VeCellProposal.Status.SESSION_LIMIT) {
                        limit++;
                        atLimit.add(new LimitCell(t, row, col, cell));
                    }
                }
            }
            String name = VeTableView.cylinderName(tune.ve.title);
            String line = changed == 0 ? name + ": no cell changed"
                : String.format(Locale.ROOT, "%s: %d %s changed, largest %+.1f %%", name, changed,
                changed == 1 ? "cell" : "cells", largest * 100);
            if (limit > 0) {
                // words-6: no bracket inside a bracket.
                line += String.format(Locale.ROOT, ", %d at the session limit of %s", limit, limits.sessionText());
            }
            int heldByTrim = held(t, true);
            if (heldByTrim > 0) {
                line += String.format(Locale.ROOT, ", %d held by the ECU's trims", heldByTrim);
            }
            int heldByCorrection = held(t, false);
            if (heldByCorrection > 0) {
                line += String.format(Locale.ROOT, ", %d held by the temperature corrections", heldByCorrection);
            }
            lines.add(line);
        }
        limitCells = Collections.unmodifiableList(atLimit);
        return Collections.unmodifiableList(lines);
    }

    /**
     * Why a cell cannot get more fuel now, or null when it can: its table is not written, the cell is locked or held
     * for reversion (never where lean readings are warned of, [tag:ve_reversion_adds_fuel]), or its VE is at the INI
     * maximum or its fuel at the session limit.
     */
    @Nullable
    String noMoreFuel(int table, int row, int col) {
        VeAutotune tune = tunes.get(table);
        if (!writable(table)) {
            return "its table is not tuned in this session";
        }
        if (tune.isLocked(row, col)) {
            return "the cell is locked";
        }
        VeCellProposal cell = proposal(table, row, col);
        if (!tune.addsFuelThroughReversion(row, limits) && cell.status == VeCellProposal.Status.REVERSION_HELD
                && !cell.heldForFlaggedFuel()) {
            return "the cell is held for exhaust reversion";
        }
        double old = tune.ve.values[row][col];
        double grid = tune.grid();
        double next = old + (grid > 0 ? grid : old * 1e-3);
        if (next > tune.maxVe() + 1e-9) {
            return "the cell is at the highest VE the tune allows";
        }
        double top = startFuel[table][row][col] * (1 + limits.maxSessionUp(highLoad(table, row)));
        if (next > top + 1e-9) {
            return "the cell reached the limit for one session (+" + VeLimits.number(limits.percent(highLoad(table, row)
                ? VeLimits.Setting.SESSION_RICHER_HIGH_LOAD : VeLimits.Setting.SESSION)) + " %)";
        }
        return null;
    }

    /** How much live tuning changed the cell's fuel since Start (its VE; the trims are the ECU's), as a fraction. */
    double fuelChange(int table, int row, int col) {
        VeAutotune tune = tunes.get(table);
        double now = tune.ve.values[row][col];
        return startFuel[table][row][col] > 0 ? now / startFuel[table][row][col] - 1 : 0;
    }

    /** Cells of the table whose leaner write the ECU's trim holds back now ([tag:ve_trim_floor]). */
    int heldByTrim(int table) {
        return held(table, true);
    }

    /**
     * Cells of the table whose leaner write the floor holds back now: by a negative ECU trim, or else by the tune's
     * temperature corrections alone.
     */
    private int held(int table, boolean byTrim) {
        VeAutotune tune = tunes.get(table);
        int count = 0;
        for (int row = 0; row < tune.ve.y.length; row++) {
            for (int col = 0; col < tune.ve.x.length; col++) {
                VeCellProposal cell = proposal(table, row, col);
                if ((cell.trimHold == VeCellProposal.TrimHold.HELD || cell.trimHold == VeCellProposal.TrimHold.CUT)
                        && cell.heldByTrim() == byTrim) {
                    count++;
                }
            }
        }
        return count;
    }

    /** One cell of a write. */
    static final class Change {
        final int table;
        final int row;
        final int col;
        final double oldVe;
        final double newVe;
        /** The cell's correction factor that asked for the change. */
        final double factor;
        /**
         * [tag:ve_reversion_adds_fuel] An addition only the flagged readings at high load made due now: the clean data
         * alone would not have written the cell. A write of such changes alone keeps every other write's pace.
         */
        final boolean flagged;
        /** [tag:ve_reversion_adds_fuel] The addition is the larger one flagged readings asked for. */
        final boolean lean;
        /**
         * [tag:ve_flagged_fuel_excess] With {@link #lean}: what the clean proposal, as the session limits it, would have
         * written when the change was decided, if it adds fuel; NaN otherwise.
         */
        final double cleanVe;
        /**
         * A leaner change that was due earlier and waited only for its table to settle after a write that moved no
         * pace ([tag:ve_reversion_adds_fuel]): since when, on the caller's clock; NaN for any other change.
         */
        final double deferredSince;

        Change(int table, int row, int col, double oldVe, double newVe, double factor) {
            this(table, row, col, oldVe, newVe, factor, false, false, Double.NaN);
        }

        Change(int table, int row, int col, double oldVe, double newVe, double factor, boolean flagged,
               boolean lean, double cleanVe) {
            this(table, row, col, oldVe, newVe, factor, flagged, lean, cleanVe, Double.NaN);
        }

        private Change(int table, int row, int col, double oldVe, double newVe, double factor, boolean flagged,
                       boolean lean, double cleanVe, double deferredSince) {
            this.table = table;
            this.row = row;
            this.col = col;
            this.oldVe = oldVe;
            this.newVe = newVe;
            this.factor = factor;
            this.flagged = flagged;
            this.lean = lean;
            this.cleanVe = cleanVe;
            this.deferredSince = deferredSince;
        }

        /** This change, counted as offered on clean data. */
        Change clean() {
            return new Change(table, row, col, oldVe, newVe, factor, false, lean, cleanVe, deferredSince);
        }

        /** This change with {@link #deferredSince} set. */
        Change deferredSince(double since) {
            return new Change(table, row, col, oldVe, newVe, factor, flagged, lean, cleanVe, since);
        }
    }

    /** The cells of one live write, both tables in one edit. */
    final class Write {
        final List<Change> changes;

        Write(List<Change> changes) {
            this.changes = Collections.unmodifiableList(changes);
        }

        /**
         * [tag:ve_reversion_adds_fuel] Every change is an addition only the flagged readings made due: the clean data
         * would have sent no write now, so the write keeps the pace of the others as it was.
         */
        boolean flaggedOnly() {
            return changes.stream().allMatch(change -> change.flagged);
        }

        void apply(ConfigurationImage image) {
            for (Change change : changes) {
                tunes.get(change.table).writeVe(image, change.row, change.col, change.newVe);
            }
        }
    }
}
