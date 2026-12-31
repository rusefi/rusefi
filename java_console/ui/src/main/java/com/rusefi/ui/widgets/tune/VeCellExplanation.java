package com.rusefi.ui.widgets.tune;

import com.rusefi.autotune.AutotuneSession.Cell;
import com.rusefi.autotune.CellProposal;

import java.util.Locale;

/**
 * Builds cell status and tooltip text from the displayed snapshot. Distinguishes evidence for a correction from
 * permission to write it.
 */
final class VeCellExplanation {
    private VeCellExplanation() {
    }

    static String reversionNote(double share, double fuelPercent) {
        if (fuelPercent > 0) {
            return String.format(Locale.ROOT, "+%.1f%% fuel from possible reversion limits nearby removals", fuelPercent);
        }
        return share > 0 ? String.format(Locale.ROOT,
            "%.0f%% of readings suggest exhaust reversion. Added fuel may be excessive.", share * 100) : "";
    }

    static String measurement(Cell cell) {
        String time = String.format(Locale.ROOT, "%.2f s steady", cell.steadySeconds)
            + (cell.dataCleared ? " since last change" : "");
        String note = reversionNote(cell.flaggedShare, cell.flaggedFuelPercent);
        if (!note.isEmpty()) {
            time += " · " + note;
        }
        if (cell.measuringAgain) {
            return time + " · measuring again";
        }
        if (cell.errorAtEdge) {
            return time + " · " + edgeText(cell);
        }
        return Double.isFinite(cell.errorPercent)
            ? time + String.format(Locale.ROOT, " · measured error %+.1f%%", cell.errorPercent) : time;
    }

    static String edgeText(Cell cell) {
        return String.format(Locale.ROOT, "more than %.1f%% %s", Math.abs(cell.errorPercent),
            cell.errorPercent < 0 ? "rich" : "lean");
    }

    static String errorText(Cell cell) {
        if (!Double.isFinite(cell.errorPercent)) {
            return "";
        }
        String bound = cell.errorAtEdge ? (cell.errorPercent < 0 ? "<" : ">") : "";
        return bound + String.format(Locale.ROOT, "%+.1f%%", cell.errorPercent);
    }

    static boolean blocked(Cell cell) {
        return cell.removalStop != null || noRemoval(cell);
    }

    private static boolean noRemoval(Cell cell) {
        return cell.highLoad && cell.stepLimitPercent == 0 && cell.proposal.needPercent < 0;
    }

    static double remaining(double error) {
        return Double.isFinite(error) && Math.abs(error) >= .05 ? error : Double.NaN;
    }

    static String limitLine(double error, boolean edge, boolean live) {
        String line = "Session limit";
        if (Double.isFinite(remaining(error))) {
            double magnitude = Math.abs(error);
            String amount = String.format(Locale.ROOT, magnitude >= 9.95 ? "%.0f" : "%.1f", magnitude);
            if (amount.endsWith(".0")) {
                amount = amount.substring(0, amount.length() - 2);
            }
            line += (edge ? ", more than " : ", still ") + amount + " % " + (error > 0 ? "lean" : "rich");
        }
        return line + (live ? " - Stop, then Start" : " at Stop");
    }

    static String limitAdvice(double error) {
        return remaining(error) > 0 ? VeSessionResult.CHECK_WHAT_ELSE_READS_LEAN
            : VeSessionResult.CHECK_ENGINE_AND_WIDEBAND;
    }

    static String reason(Cell cell) {
        return reason(cell, true);
    }

    static String reason(Cell cell, boolean live) {
        if (Double.isFinite(cell.pendingVe)) {
            return String.format(Locale.ROOT, "Sending VE %.1f · awaiting RAM confirmation", cell.pendingVe);
        }
        CellProposal p = cell.proposal;
        if (cell.locked) {
            if (cell.fitBeforeEdit) {
                return String.format(Locale.ROOT, "Locked · VE %.2f fit before edit", cell.lockedFitVe);
            }
            double error = cell.lockedErrorPercent;
            if (!Double.isFinite(error)) {
                return "Locked against automatic changes";
            }
            String reads = Math.abs(error) < 0.05 ? "on target" :
                String.format(Locale.ROOT, "%.1f %% %s", Math.abs(error), error < 0 ? "rich" : "lean");
            return "Locked · Reads " + reads + (Double.isFinite(cell.lockedFitVe)
                ? String.format(Locale.ROOT, " · VE %.2f fits", cell.lockedFitVe) : "");
        }
        if (cell.lugOnly) {
            return "Lugging filter excludes this area";
        }
        if (VeCellNeed.atLimit(p)) {
            return limitLine(cell.errorPercent, cell.errorAtEdge, live) + ". " + limitAdvice(cell.errorPercent);
        }
        if (cell.removalStop != null) {
            return cell.removalStop;
        }
        if (noRemoval(cell)) {
            return "High-load limit prevents fuel removal";
        }
        switch (p.trimHold) {
            case MISMATCH: return "Cannot match LTFT to this cell";
            case UNREAD: return "Waiting for verified LTFT before removing fuel";
            case HELD:
            case CUT:
                String source = p.heldByTrim() ? String.format(Locale.ROOT, "LTFT %+.1f%%", p.holdingTrim * 100)
                    : "Temperature correction";
                return source + (p.trimHold == CellProposal.TrimHold.HELD ? " blocks" : " limits") + " fuel removal"
                    + (live && p.trimBackAfterStop ? ". Trim learning can resume after Stop." : "");
            default: break;
        }
        if (cell.checking) {
            return "Waiting for readings since the last VE write";
        }
        switch (p.status) {
            case SESSION_LIMIT: return "Final step to the session limit proposed";
            case REVERSION_HELD: return p.heldForFlaggedFuel()
                ? "Fuel added nearby for possible reversion may explain this rich reading"
                : "Possible exhaust reversion prevents a reliable correction";
            case NO_DATA: return "No accepted samples";
            case LOW_DATA: return "More steady readings needed";
            case WITHIN_DEADBAND: return "Within the target band";
            case LIMITED: return cell.highLoad ? "High-load step limit or VE bound" : "Step limit or VE bound";
            default: return "Correction proposed";
        }
    }

    /** Cell evidence and the latest delayed sample can refer to different positions. */
    static String guidance(Cell cell, boolean live) {
        String why = reason(cell, live);
        if (Double.isFinite(cell.pendingVe)) {
            return why;
        }
        if (cell.locked || cell.lugOnly || VeCellNeed.atLimit(cell.proposal)) {
            return why;
        }
        if (cell.removalStop != null || noRemoval(cell)) {
            return why + ". More samples alone cannot remove this restriction.";
        }
        switch (cell.proposal.trimHold) {
            case MISMATCH:
                return why + ". Check the bank assignment and LTFT table axes.";
            case UNREAD:
                return why + ". Check the connection and trim page status in Details.";
            case NONE:
                break;
            default:
                return why;
        }
        if (cell.checking) {
            return why + ". Only fresh samples count toward the next correction.";
        }
        switch (cell.proposal.status) {
            case NO_DATA:
                return why + ". Check the sample filters and rejected time for this bank.";
            case LOW_DATA:
                return why + ". Only accepted readings near this RPM and load add weight.";
            default:
                return why;
        }
    }

    static int percent(double share) {
        return share >= 1 ? 100 : (int) Math.min(99, Math.floor(100 * share + 1e-9));
    }

    static boolean progresses(Cell cell) {
        return !Double.isFinite(cell.pendingVe) && Double.isFinite(cell.dueShare) && !blocked(cell) && !cell.locked && !cell.checking
            && (cell.proposal.status == CellProposal.Status.LOW_DATA || cell.proposal.newVe != cell.proposal.oldVe)
            && !(Math.abs(cell.errorPercent) < cell.bandPercent);
    }

    static String evidence(Cell cell) {
        if (progresses(cell)) {
            return "Hold weight " + percent(cell.dueShare) + "% · timing and write checks still apply";
        }
        return String.format(Locale.ROOT, "Evidence %d%% · %.1f more weight for full blending",
            percent(cell.confidence), Math.max(0, cell.fullWeight - cell.proposal.weight));
    }

    static String detail(Cell cell) {
        return detail(cell, true);
    }

    static String detail(Cell cell, boolean live) {
        if (Double.isFinite(cell.pendingVe)) {
            return reason(cell, live);
        }
        CellProposal p = cell.proposal;
        if (VeCellNeed.atLimit(p)) {
            return limitLine(cell.errorPercent, cell.errorAtEdge, live);
        }
        if (p.status == CellProposal.Status.WITHIN_DEADBAND || blocked(cell) || cell.checking
                || p.trimHold != CellProposal.TrimHold.NONE
                || cell.locked || cell.lugOnly || p.status == CellProposal.Status.REVERSION_HELD) {
            return reason(cell, live);
        }
        if (cell.errorAtEdge) {
            return edgeText(cell) + " · check wideband";
        }
        if (progresses(cell)) {
            return "Hold weight " + percent(cell.dueShare) + "%";
        }
        return Double.isFinite(p.wantedPercent)
            ? String.format(Locale.ROOT, "Wants %+.1f%% · data %d%%", p.wantedPercent, percent(cell.confidence)) : "";
    }
}
