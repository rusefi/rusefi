package com.rusefi.ui.widgets.tune;

import org.jetbrains.annotations.Nullable;

/** [tag:ve_both_done] What a done cell's band says for both cylinders of a two-table tune. Display only. */
final class VeBothCells {
    /** What the pane knows of a whole cylinder. */
    interface Cylinders {
        /** Live tuning collects and writes now: live, not paused. */
        boolean writing();

        /**
         * Why this table learns nothing, whatever is held, in the card's words without the name; else null. A reason
         * that comes from the frames of the moment only once it stood for {@link VeAutotunePane#LASTING_SECONDS}.
         */
        @Nullable
        String lasting(int table);
    }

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

    /** Ends a status that lets the tuner go on; not said of the other cylinder. */
    private static final String ON = " - move on";

    private VeBothCells() {
    }

    /**
     * Holding the point makes this reason pass; false for one that keeps the cylinder from learning whatever is held,
     * which counts once it lasts ({@link Cylinders#lasting}). Every reason is named here, and one that is not counts as
     * lasting: it never says "hold".
     */
    static boolean holdCures(VeRejectReason reason) {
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

    /**
     * The words of a done cell of {@code table} in {@code row}, first match wins: the other cylinder's cell is done
     * too; live tuning does not write; a lasting reason keeps the other cylinder from learning; its cell needs data a
     * hold brings; anything else.
     * @param otherAim   the other cylinder's own steadied point: its cell is the one judged
     * @param otherShown the other cylinder has a box of its own on screen
     */
    static Words words(VeTableCells.Source source, String name, int table, int row, String otherName, int other,
                       VeCellAim otherAim, boolean otherShown, Cylinders cylinders) {
        if (!otherAim.hasPoint()) {
            return notDone(name, otherName, "");
        }
        int otherRow = otherAim.row();
        int otherCol = otherAim.column();
        String status = VeCockpit.cellStatus(source, other, otherRow, otherCol).text;
        if (status.equals(VeCockpit.DONE)) {
            return new Words(BOTH_DONE, BOTH_DONE_SHORT, VeStatus.Level.WORKING, "");
        }
        String line = otherShown ? "" : ownWords(source, other, otherRow, otherCol, status);
        if (!cylinders.writing()) {
            return notDone(name, otherName, line);
        }
        String lasting = cylinders.lasting(other);
        if (lasting == null && source.tune(other).lugCellLine(otherRow, otherCol) != null) {
            // [tag:ve_lug_filter] No reading ever reaches the cell, wherever the engine runs just now.
            lasting = VeAutotunePane.lowerFirst(VeRejectReason.LUGGING.text);
        }
        if (lasting != null) {
            return new Words(String.format(MOVE_ON, name), MOVE_ON_SHORT, VeStatus.Level.WORKING,
                otherShown ? "" : lasting);
        }
        VeLimits limits = source.limits();
        // [tag:ve_autotune_guarded_rows] Nobody is asked to hold a high load, by the cells' rows, not by the live load.
        if (!source.tune(table).guardedRows(limits)[row] && !source.tune(other).guardedRows(limits)[otherRow]
                && holdHelps(source, other, otherRow, otherCol, status)) {
            return new Words(String.format(HOLD, name, otherName), String.format(HOLD_SHORT, otherName),
                VeStatus.Level.WAITING, line);
        }
        return notDone(name, otherName, line);
    }

    private static Words notDone(String name, String otherName, String line) {
        return new Words(String.format(NOT_DONE, name, otherName), String.format(NOT_DONE_SHORT, otherName),
            VeStatus.Level.IDLE, line);
    }

    /**
     * The bold line of the cell's own box in the VE view, whatever view shows: in the AFR error view a cell with
     * nothing to say has its AFR difference there. Else its status without its "move on", which is for the cell shown.
     * A touched cell's sentence only fills an empty line, so it counts as none and never hides the status.
     */
    private static String ownWords(VeTableCells.Source source, int table, int row, int col, String status) {
        String detail = VeCockpit.detail(source, table, row, col, VeTableCells.View.VE);
        if (!detail.isEmpty() && !detail.equals(VeTableCells.changedText(source, table, row, col))) {
            return detail;
        }
        return status.endsWith(ON) ? status.substring(0, status.length() - ON.length()) : status;
    }

    /** Holding the point brings the cell on: an allow-list, so a status or state it does not name never says "hold". */
    private static boolean holdHelps(VeTableCells.Source source, int table, int row, int col, String status) {
        switch (status) {
            case VeCockpit.COLLECTING:
            case VeCockpit.MORE_NEXT:
            case VeCockpit.LESS_SOON:
            case VeCockpit.LESS_DUE:
            case VeCockpit.LESS_NEXT:
                break;
            default:
                return false;
        }
        VeCellProposal cell = source.proposal(table, row, col);
        VeTableCells.BuildUp state = VeTableCells.buildUp(source, table, row, col, cell);
        if (state == VeTableCells.BuildUp.NO_FUEL_OUT) {
            // With little data the status says "Collecting" also where no fuel is taken out.
            return false;
        }
        // All of its data is there and no change comes of it: more data changes nothing.
        return !((state == VeTableCells.BuildUp.COLLECTING || state == VeTableCells.BuildUp.BUILDING)
            && cell.newVe == cell.oldVe && VeTableCells.dataPercent(source, table, row, col, cell) == 100);
    }
}
