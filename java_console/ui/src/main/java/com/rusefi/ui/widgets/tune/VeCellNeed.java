package com.rusefi.ui.widgets.tune;

import com.rusefi.autotune.AutotuneSession.Cell;
import com.rusefi.autotune.CellProposal;

/**
 * Classifies a cell for the To do view and session summary. Several distinct blockers share a display category
 * but keep their individual reasons.
 */
enum VeCellNeed {
    DONE(Look.DONE), STILL_OFF(Look.STILL_OFF), RIDE_MORE(Look.RIDE_MORE), NONE(Look.NO_DATA),
    LOCKED(Look.CANNOT), UNAVAILABLE(Look.CANNOT), MONITOR(Look.CANNOT),
    SESSION_LIMIT(Look.CANNOT), LUGGING(Look.CANNOT);

    final Look look;
    static final Look[] COUNTED = {Look.DONE, Look.STILL_OFF, Look.RIDE_MORE, Look.NO_DATA};

    enum Look {
        /** The status is "within the band", as the done mark says it. */
        DONE("Done"),
        /** Has a number outside its band: the AFR error view's. */
        STILL_OFF("Still off"),
        /** Has data, and no number outside its band. */
        RIDE_MORE("Ride more"),
        NO_DATA("No data yet"),
        CANNOT("Cannot be tuned now");

        final String label;

        Look(String label) {
            this.label = label;
        }
    }

    VeCellNeed(Look look) {
        this.look = look;
    }

    static boolean atLimit(CellProposal p) {
        return p.status == CellProposal.Status.SESSION_LIMIT && (p.waitsForTrims()
            || Math.abs(p.newVe - p.oldVe) <= 1e-9);
    }

    // A temporary write hold does not change how much work remains in the cell.
    static VeCellNeed of(Cell cell, boolean unavailable, boolean monitor, boolean live) {
        return of(cell, unavailable, monitor, live, enough(cell));
    }

    static boolean enough(Cell cell) {
        return (Double.isFinite(cell.dueShare) ? cell.dueShare : cell.confidence) >= 0.25;
    }

    static VeCellNeed of(Cell cell, boolean unavailable, boolean monitor, boolean live, boolean listed) {
        CellProposal p = cell.proposal;
        if (p.status == CellProposal.Status.WITHIN_DEADBAND) {
            return DONE;
        }
        if (cell.locked) {
            return LOCKED;
        }
        if (unavailable) {
            return UNAVAILABLE;
        }
        if (monitor) {
            return MONITOR;
        }
        if (live && atLimit(p)) {
            return SESSION_LIMIT;
        }
        if (p.status == CellProposal.Status.NO_DATA) {
            return cell.lugOnly ? LUGGING : NONE;
        }
        if (Math.abs(cell.errorPercent) >= cell.bandPercent) {
            return STILL_OFF;
        }
        return listed || cell.guarded || Math.abs(cell.changePercent) > 0 ? RIDE_MORE : NONE;
    }
}
