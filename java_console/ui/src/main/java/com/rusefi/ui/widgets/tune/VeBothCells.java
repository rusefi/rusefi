package com.rusefi.ui.widgets.tune;

import com.rusefi.autotune.AutotuneSession.Cell;
import com.rusefi.autotune.CellProposal;
import com.rusefi.autotune.RejectReason;

/** Text supplied to the cell target when two cylinders share a display. */
final class VeBothCells {
    /** The band and the other cylinder's line. */
    static final class Words {
        final String band;
        /** The band where the box is too narrow for {@link #band} in either of its two sizes. */
        final String shortBand;
        final VeStatus.Level level;
        /** The other cylinder's line without its name; empty for none. */
        final String line;

        Words(String band, String shortBand, VeStatus.Level level, String line) {
            this.band = band;
            this.shortBand = shortBand;
            this.level = level;
            this.line = line;
        }
    }

    static final String BOTH_DONE = "Both done - move on";
    static final String BOTH_DONE_SHORT = "Both done";
    static final String HOLD = "%s done - hold for %s";
    static final String HOLD_SHORT = "Hold for %s";
    static final String MOVE_ON = "%s done - move on";
    static final String MOVE_ON_SHORT = "Move on";
    static final String NOT_DONE = "%s done, %s not done";
    static final String NOT_DONE_SHORT = "%s not done";

    private VeBothCells() {
    }

    static boolean holdCures(RejectReason reason) {
        switch (reason) {
            case DATA_GAP:
            case FUEL_CUT:
            case IGNITION_CUT:
            case GEAR_SHIFT:
            case ACCEL_ENRICHMENT:
            case TRANSIENT:
            case VE_CHANGED:
            case REVERSION:
                return true;
            case BANK_MISMATCH:
            case CHANNELS_UNMATCHED:
            case UNITS_MISMATCH:
            case NO_RPM:
            case RPM_RANGE:
            case FILTERED:
            case SLOW_DATA:
            case STARTING:
            case AFTER_START:
            case WARM_UP:
            case EXTRA_FUEL:
            case NO_POSITION:
            case NO_LAMBDA:
            case WIDEBAND_NOT_READY:
            case NO_TARGET:
            case NO_EGO:
            case OFF_TABLE:
            case ECU_VE_MISMATCH:
            case FACTOR_RANGE:
            case LUGGING:
            default:
                return false;
        }
    }

    static VeCellTarget.Target paired(VeTableView own, VeTableView other, boolean writing) {
        VeCellTarget.Target target = own.target;
        if (own.current == null || own.look(own.current) != VeCellNeed.Look.DONE) {
            return target;
        }
        String name = other.target.name;
        Cell cell = other.current;
        Words words;
        if (cell != null && other.look(cell) == VeCellNeed.Look.DONE) {
            words = new Words(BOTH_DONE, BOTH_DONE_SHORT, VeStatus.Level.WORKING, "");
        } else if (writing && cell != null && other.lastingBlock()) {
            words = new Words(String.format(MOVE_ON, target.name), MOVE_ON_SHORT, VeStatus.Level.WORKING, "");
        } else if (writing && cell != null && !own.current.guarded && !cell.guarded && holdHelps(cell)) {
            words = new Words(String.format(HOLD, target.name, name), String.format(HOLD_SHORT, name),
                VeStatus.Level.WAITING, "");
        } else {
            words = new Words(String.format(NOT_DONE, target.name, name), String.format(NOT_DONE_SHORT, name),
                VeStatus.Level.IDLE, "");
        }
        return target.forBoth(words, name);
    }

    private static boolean holdHelps(Cell cell) {
        CellProposal p = cell.proposal;
        if (Double.isFinite(cell.pendingVe) || VeCellExplanation.blocked(cell) || cell.locked || cell.checking || p.waitsForTrims()
                || p.trimHold == CellProposal.TrimHold.HELD || VeCellNeed.atLimit(p)) {
            return false;
        }
        switch (p.status) {
            case NO_DATA:
            case LOW_DATA:
            case UPDATED:
            case LIMITED:
            case SESSION_LIMIT:
                return p.newVe != p.oldVe || cell.confidence < 1;
            default:
                return false;
        }
    }
}
