package com.rusefi.ui.widgets.tune;

import com.rusefi.autotune.AutotuneSession;
import com.rusefi.autotune.CellProposal;
import com.rusefi.autotune.Enrichment;
import com.rusefi.autotune.RejectReason;

import javax.swing.*;
import java.awt.*;
import java.util.Locale;

/**
 * Presents one bank's VE values, cell evidence and cursor. The cursor tracks the current operating point while
 * wideband feedback describes an earlier one.
 */
final class VeTableView {
    final int[] counts = new int[3];
    int empty;
    VeStatus.Line line;
    VeStatusStrip.Reading reading;
    VeCellTarget.Target target;
    AutotuneSession.Cell current;
    private double blockedSince = Double.NaN;
    final JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
    final JLabel results = new JLabel();
    private final VeSteadyAim steady = new VeSteadyAim();
    private final VeCellAim.Axis rpm;
    private final VeCellAim.Axis load;
    AutotuneSession.Table stopped;
    boolean monitor;
    boolean live;
    Enrichment enrichment = Enrichment.NONE;
    private boolean unavailable;
    private final boolean[][] listed;
    VeCellMemory memory;
    private final String field;
    VeTableCells.View mode = VeTableCells.View.VE;

    VeTableView(AutotuneSession.Table table, Runnable redraw) {
        field = table.name;
        listed = new boolean[table.rows][table.columns];
        Double[] x = new Double[table.columns];
        Double[] y = new Double[table.rows];
        for (AutotuneSession.Cell cell : table.cells) {
            x[cell.column] = cell.x;
            y[cell.row] = cell.y;
        }
        rpm = VeCellAim.Axis.rpm(x, x.length);
        load = VeCellAim.Axis.load(y, y.length, table.loadUnit, table.loadRatio);
        ButtonGroup group = new ButtonGroup();
        buttons.setOpaque(false);
        for (VeTableCells.View view : VeTableCells.View.values()) {
            JToggleButton button = new JToggleButton(view.label, view == mode);
            if (view == VeTableCells.View.DATA) {
                button.setToolTipText("Steady time since the last change. Blank cells have no readings. Cleared cells start at 0.0 s.");
            } else if (view == VeTableCells.View.ERROR) {
                button.setToolTipText("Measured error. After a write, this stays blank until enough fresh readings arrive.");
            }
            group.add(button);
            buttons.add(button);
            button.addActionListener(e -> {
                mode = view;
                redraw.run();
            });
        }
        results.setBorder(BorderFactory.createEmptyBorder(4, 12, 8, 12));
    }

    /** As if the user pressed the button for {@code view}. */
    void show(VeTableCells.View view) {
        ((JToggleButton) buttons.getComponent(view.ordinal())).setSelected(true);
        mode = view;
    }

    void sample(double time, double speed, double currentLoad) {
        if (VeCellAim.notRunning(speed) != null) {
            steady.clear();
        } else {
            steady.add(time, rpm, load, speed, currentLoad);
        }
    }

    void clearAim() {
        steady.clear();
    }

    // Stopped readings are display-only. The new preview owns locks and starts without evidence.
    AutotuneSession.Cell displayed(AutotuneSession.Cell cell) {
        if (stopped == null || cell.locked) {
            return cell;
        }
        AutotuneSession.Cell previous = stopped.cell(cell.row, cell.column);
        return previous.locked ? cell : previous;
    }

    void update(AutotuneSession.Table table, boolean fresh, double shown) {
        unavailable = table.stopMessage != null;
        java.util.Arrays.fill(counts, 0);
        empty = 0;
        for (AutotuneSession.Cell cell : table.cells) {
            AutotuneSession.Cell shownCell = displayed(cell);
            listed[cell.row][cell.column] = VeCellNeed.enough(shownCell)
                || (shownCell.hits > 0 && listed[cell.row][cell.column]);
            switch (look(shownCell)) {
                case DONE: counts[0]++; break;
                case STILL_OFF: counts[1]++; break;
                case RIDE_MORE: counts[2]++; break;
                case NO_DATA: empty++; break;
                default: break;
            }
        }
        double rejected = table.rejectedSeconds.values().stream().mapToDouble(Double::doubleValue).sum();
        results.setText(String.format(Locale.ROOT, "%.2f s rejected", rejected));
        boolean aligned = fresh && Double.isFinite(table.judgedTime);
        line = !fresh ? new VeStatus.Line(VeStatus.Level.IDLE, "Waiting for live data")
            : table.stopMessage != null ? new VeStatus.Line(VeStatus.Level.DANGER, table.stopMessage)
            : monitor ? new VeStatus.Line(VeStatus.Level.IDLE, "Monitor only")
            : !aligned ? new VeStatus.Line(VeStatus.Level.WAITING, "Waiting for readings")
            : table.rejection != null ? new VeStatus.Line(VeStatus.Level.WAITING, table.rejection.text)
            : new VeStatus.Line(VeStatus.Level.WORKING, live ? "learning" : "preview");
        reading = aligned ? reading(shown, table.target, enrichment) : VeStatusStrip.Reading.NONE;
        if (!fresh) {
            clearAim();
        }
        VeCellAim idle = fresh ? VeCellAim.notRunning(table.rpm) : null;
        VeCellAim aim = idle == null ? steady.aim() : idle;
        String name = cylinderName(table.title);
        if (!aim.hasPoint()) {
            current = null;
            target = new VeCellTarget.Target(name, aim, "", null, "", null);
            return;
        }
        current = displayed(table.cell(aim.row(), aim.column()));
        target = new VeCellTarget.Target(name, aim, String.format(Locale.ROOT, "%.1f", current.displayedVe()),
            null, label(current), null, monitor || unavailable ? "" : VeCellExplanation.detail(current, live))
            .withDrawn(steady.drawn());
    }

    void countBlock(AutotuneSession.Table table, double now, boolean uploading) {
        if (!live || current == null || table.rejection == null || VeBothCells.holdCures(table.rejection)
                || uploading && table.rejection == RejectReason.ECU_VE_MISMATCH) {
            blockedSince = Double.NaN;
        } else if (!(blockedSince <= now)) {
            blockedSince = now;
        }
        lasting = now - blockedSince >= 3;
    }

    private boolean lasting;

    boolean lastingBlock() {
        return monitor || unavailable || lasting || current.lugOnly;
    }

    static String cylinderName(String title) {
        String lower = title.toLowerCase(Locale.ROOT);
        if (lower.contains("rear")) {
            return "Rear";
        }
        if (lower.contains("front")) {
            return "Front";
        }
        return title;
    }

    static VeStatusStrip.Reading reading(double shown, double target, Enrichment enrichment) {
        if (!Double.isFinite(shown) || shown <= 0) {
            return VeStatusStrip.Reading.NONE;
        }
        boolean afr = shown > 3;
        String format = afr ? "%.1f" : "%.2f";
        String unit = afr ? "AFR" : "λ";
        String measured = String.format(Locale.ROOT, format, shown);
        String original = Double.isFinite(target) && target > 0 ? String.format(Locale.ROOT, format, target) : "";
        if (original.isEmpty() || !enrichment.shown()) {
            return new VeStatusStrip.Reading(unit, measured, original);
        }
        double effective = enrichment.effective(Double.parseDouble(original));
        return new VeStatusStrip.Reading(unit, measured, String.format(Locale.ROOT, format, effective),
            enrichment.origin(original), enrichment.originShort(original));
    }

    VeCellMemory.Mark touched(AutotuneSession.Cell cell) {
        return memory == null ? null : memory.at(field, cell.row, cell.column, cell.proposal.oldVe);
    }

    private VeCellNeed need(AutotuneSession.Cell cell) {
        return VeCellNeed.of(cell, unavailable, monitor, live,
            listed[cell.row][cell.column] || touched(cell) != null);
    }

    VeCellNeed.Look look(AutotuneSession.Cell cell) {
        return need(cell).look;
    }

    String label(AutotuneSession.Cell cell) {
        VeCellNeed need = need(cell);
        switch (need) {
            case MONITOR: return "Monitor";
            case UNAVAILABLE: return "Unavailable";
            case LOCKED: return "Locked";
            case LUGGING: return "Lugging";
            case SESSION_LIMIT: return "Session limit";
            default: return need.look.label;
        }
    }

    VeTableCells.Mark badge(AutotuneSession.Cell cell, boolean touched) {
        if (cell.locked) {
            return VeTableCells.Mark.LOCKED;
        }
        if (look(cell) == VeCellNeed.Look.DONE) {
            return VeTableCells.Mark.DONE;
        }
        if (live && VeCellNeed.atLimit(cell.proposal)) {
            return VeTableCells.Mark.SESSION_LIMIT;
        }
        if (look(cell) == VeCellNeed.Look.CANNOT) {
            return VeTableCells.Mark.HELD;
        }
        if (cell.proposal.status == CellProposal.Status.LIMITED) {
            return VeTableCells.Mark.LIMITED;
        }
        return touched ? VeTableCells.Mark.TOUCHED : null;
    }

    Color fill(AutotuneSession.Cell cell) {
        if (mode == VeTableCells.View.TODO) {
            return VeCellPalette.toDoColour(look(cell), cell.errorPercent);
        }
        double value = mode == VeTableCells.View.DATA ? cell.steadySeconds
            : mode == VeTableCells.View.ERROR ? cell.errorPercent : cell.displayedChangePercent();
        return VeCellPalette.colour(mode, value, 0, 0, look(cell) == VeCellNeed.Look.DONE);
    }

    String text(AutotuneSession.Cell cell) {
        switch (mode) {
            case CHANGE: return String.format(Locale.ROOT, "%+.1f%%", cell.displayedChangePercent());
            case ERROR: return VeCellExplanation.errorText(cell);
            case DATA:
                if (cell.steadySeconds < .05 && !cell.dataCleared) {
                    return "";
                }
                return String.format(Locale.ROOT, cell.steadySeconds >= 999.95 ? "%.0f s" : "%.1f s", cell.steadySeconds);
            case TODO: return label(cell);
            default: return String.format(Locale.ROOT, "%.1f", cell.displayedVe());
        }
    }
}
