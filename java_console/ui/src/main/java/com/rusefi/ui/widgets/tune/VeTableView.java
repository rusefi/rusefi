package com.rusefi.ui.widgets.tune;

import com.rusefi.autotune.AutotuneSession;
import com.rusefi.autotune.CellProposal;
import com.rusefi.autotune.Enrichment;

import javax.swing.*;
import java.awt.*;
import java.util.Locale;

/** Presentation for one bank. Live position and delayed measurements have different clocks. */
final class VeTableView {
    final int[] counts = new int[3];
    int empty;
    VeStatus.Line line;
    VeStatusStrip.Reading reading;
    VeCellTarget.Target target;
    final JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
    final JLabel results = new JLabel();
    private final VeSteadyAim steady = new VeSteadyAim();
    private final VeCellAim.Axis rpm;
    private final VeCellAim.Axis load;
    boolean monitor;
    Enrichment enrichment = Enrichment.NONE;
    private boolean unavailable;
    VeTableCells.View mode = VeTableCells.View.VE;

    VeTableView(AutotuneSession.Table table, Runnable redraw) {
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

    void update(AutotuneSession.Table table, boolean fresh, double shown) {
        unavailable = table.stopMessage != null;
        java.util.Arrays.fill(counts, 0);
        empty = 0;
        for (AutotuneSession.Cell cell : table.cells) {
            switch (look(cell)) {
                case DONE: counts[0]++; break;
                case STILL_OFF: counts[1]++; break;
                case RIDE_MORE: counts[2]++; break;
                case NO_DATA: empty++; break;
                default: break;
            }
        }
        double rejected = table.rejectedSeconds.values().stream().mapToDouble(Double::doubleValue).sum();
        results.setText(String.format(Locale.ROOT, "%d of %d within target · %d outside target · %.2f s rejected",
            counts[0], table.cells.size(), counts[1], rejected));
        boolean aligned = fresh && Double.isFinite(table.judgedTime);
        line = !fresh ? new VeStatus.Line(VeStatus.Level.IDLE, "Waiting for live data")
            : table.stopMessage != null ? new VeStatus.Line(VeStatus.Level.DANGER, table.stopMessage)
            : monitor ? new VeStatus.Line(VeStatus.Level.IDLE, "Monitor only")
            : !aligned ? new VeStatus.Line(VeStatus.Level.WAITING, "Waiting for readings")
            : table.rejection != null ? new VeStatus.Line(VeStatus.Level.WAITING, table.rejection.text)
            : new VeStatus.Line(VeStatus.Level.WORKING, "Readings aligned");
        reading = aligned ? reading(shown, table.target, enrichment) : VeStatusStrip.Reading.NONE;
        if (!fresh) {
            clearAim();
        }
        VeCellAim stopped = fresh ? VeCellAim.notRunning(table.rpm) : null;
        VeCellAim aim = stopped == null ? steady.aim() : stopped;
        String name = cylinderName(table.title);
        if (!aim.hasPoint()) {
            target = new VeCellTarget.Target(name, aim, "", null, "", null);
            return;
        }
        AutotuneSession.Cell current = table.cell(aim.row(), aim.column());
        target = new VeCellTarget.Target(name, aim, String.format(Locale.ROOT, "%.1f", current.proposal.newVe),
            null, label(current), null, monitor || unavailable ? "" : VeCellExplanation.detail(current))
            .withDrawn(steady.drawn());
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

    static VeCellNeed.Look classify(AutotuneSession.Cell cell) {
        CellProposal p = cell.proposal;
        if (cell.locked || cell.lugOnly || VeCellExplanation.blocked(cell) || p.status == CellProposal.Status.SESSION_LIMIT
                || p.status == CellProposal.Status.REVERSION_HELD || held(p)) {
            return VeCellNeed.Look.CANNOT;
        }
        if (p.status == CellProposal.Status.WITHIN_DEADBAND) {
            return VeCellNeed.Look.DONE;
        }
        if (p.status == CellProposal.Status.NO_DATA) {
            return VeCellNeed.Look.NO_DATA;
        }
        return Math.abs(cell.errorPercent) >= cell.bandPercent ? VeCellNeed.Look.STILL_OFF : VeCellNeed.Look.RIDE_MORE;
    }

    private static boolean held(CellProposal p) {
        return p.trimHold != CellProposal.TrimHold.NONE && p.trimHold != CellProposal.TrimHold.CUT;
    }

    VeCellNeed.Look look(AutotuneSession.Cell cell) {
        return monitor || unavailable ? VeCellNeed.Look.CANNOT : classify(cell);
    }

    String label(AutotuneSession.Cell cell) {
        if (monitor) {
            return "Monitor";
        }
        if (unavailable) {
            return "Unavailable";
        }
        if (cell.locked) {
            return "Locked";
        }
        if (cell.lugOnly) {
            return "Lugging";
        }
        if (cell.proposal.status == CellProposal.Status.SESSION_LIMIT) {
            return "Session limit";
        }
        return look(cell) == VeCellNeed.Look.CANNOT ? "Held" : look(cell).label;
    }

    VeTableCells.Mark badge(AutotuneSession.Cell cell, boolean touched) {
        if (cell.locked) {
            return VeTableCells.Mark.LOCKED;
        }
        if (look(cell) == VeCellNeed.Look.DONE) {
            return VeTableCells.Mark.DONE;
        }
        if (cell.proposal.status == CellProposal.Status.SESSION_LIMIT) {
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
        CellProposal p = cell.proposal;
        if (mode == VeTableCells.View.TODO) {
            return VeCellPalette.toDoColour(look(cell), cell.errorPercent);
        }
        double value = mode == VeTableCells.View.DATA ? cell.steadySeconds
            : mode == VeTableCells.View.ERROR ? cell.errorPercent : p.offeredPercent;
        return VeCellPalette.colour(mode, value, 0, 0, look(cell) == VeCellNeed.Look.DONE);
    }

    String text(AutotuneSession.Cell cell) {
        CellProposal p = cell.proposal;
        switch (mode) {
            case CHANGE: return String.format(Locale.ROOT, "%+.1f%%", p.offeredPercent);
            case ERROR: return Double.isFinite(cell.errorPercent) ? String.format(Locale.ROOT, "%+.1f%%", cell.errorPercent) : "";
            case DATA:
                if (cell.steadySeconds < .05 && !cell.dataCleared) {
                    return "";
                }
                return String.format(Locale.ROOT, cell.steadySeconds >= 999.95 ? "%.0f s" : "%.1f s", cell.steadySeconds);
            case TODO: return label(cell);
            default: return String.format(Locale.ROOT, "%.1f", p.newVe);
        }
    }
}
