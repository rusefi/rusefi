package com.rusefi.ui.widgets.tune;

import com.rusefi.autotune.AutotuneSession;
import com.rusefi.autotune.CellProposal;

import javax.swing.*;
import java.awt.*;
import java.util.Collections;
import java.util.Locale;

/** Presentation for one bank. Live position and delayed measurements have different clocks. */
final class VeTableView {
    final VeCockpit cockpit = new VeCockpit(new VeStatusStrip());
    final JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
    final JLabel results = new JLabel();
    private final VeCellAim.Axis rpm;
    private final VeCellAim.Axis load;
    boolean monitor;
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
        cockpit.setWide(true);
        cockpit.setRoom(VeCockpit.WIDTH);
        cockpit.cylinders.setRows(Collections.singletonList(table.title));
        ButtonGroup group = new ButtonGroup();
        buttons.setOpaque(false);
        for (VeTableCells.View view : VeTableCells.View.values()) {
            JToggleButton button = new JToggleButton(view.label, view == mode);
            group.add(button);
            buttons.add(button);
            button.addActionListener(e -> {
                mode = view;
                redraw.run();
            });
        }
        results.setBorder(BorderFactory.createEmptyBorder(4, 12, 8, 12));
    }

    void update(AutotuneSession.Table table, boolean fresh, double shown) {
        unavailable = table.stopMessage != null;
        int[] counts = new int[3];
        int empty = 0;
        for (AutotuneSession.Cell cell : table.cells) {
            switch (look(cell)) {
                case DONE: counts[0]++; break;
                case STILL_OFF: counts[1]++; break;
                case RIDE_MORE: counts[2]++; break;
                case NO_DATA: empty++; break;
                default: break;
            }
        }
        cockpit.showCounts(counts, empty);
        double rejected = table.rejectedSeconds.values().stream().mapToDouble(Double::doubleValue).sum();
        results.setText(String.format(Locale.ROOT, "%d of %d within target · %d outside target · %.2f s rejected",
            counts[0], table.cells.size(), counts[1], rejected));
        cockpit.showLive(fresh ? table.rpm : Double.NaN, fresh ? table.load : Double.NaN, table.loadUnit, table.loadRatio);
        boolean aligned = fresh && Double.isFinite(table.judgedTime);
        VeStatus.Line line = !fresh ? new VeStatus.Line(VeStatus.Level.IDLE, "Waiting for live data")
            : table.stopMessage != null ? new VeStatus.Line(VeStatus.Level.DANGER, table.stopMessage)
            : !aligned ? new VeStatus.Line(VeStatus.Level.WAITING, "Waiting for readings")
            : table.rejection != null ? new VeStatus.Line(VeStatus.Level.WAITING, table.rejection.text)
            : new VeStatus.Line(VeStatus.Level.WORKING, "Readings aligned");
        cockpit.cylinders.show(0, line, aligned
            ? new VeStatusStrip.Reading("", number(shown), number(table.target)) : VeStatusStrip.Reading.NONE);
        if (!fresh || table.liveRow < 0 || table.liveColumn < 0) {
            cockpit.target.show(VeCellTarget.Target.empty(table.title));
            return;
        }
        AutotuneSession.Cell current = table.cell(table.liveRow, table.liveColumn);
        CellProposal p = current.proposal;
        cockpit.target.show(new VeCellTarget.Target(table.title, VeCellAim.of(rpm, load, table.rpm, table.load),
            String.format(Locale.ROOT, "%.1f", p.newVe), null, label(current), null));
    }

    private static String number(double value) {
        return Double.isFinite(value) ? String.format(Locale.ROOT, "%.3f", value) : "—";
    }

    static VeCellNeed.Look classify(AutotuneSession.Cell cell) {
        CellProposal p = cell.proposal;
        if (cell.locked || cell.lugOnly || p.status == CellProposal.Status.SESSION_LIMIT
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
        double value = mode == VeTableCells.View.DATA ? p.seconds
            : mode == VeTableCells.View.ERROR ? cell.errorPercent : p.offeredPercent;
        return VeCellPalette.colour(mode, value, 0, 0, look(cell) == VeCellNeed.Look.DONE);
    }

    String text(AutotuneSession.Cell cell) {
        CellProposal p = cell.proposal;
        switch (mode) {
            case CHANGE: return String.format(Locale.ROOT, "%+.1f%%", p.offeredPercent);
            case ERROR: return Double.isFinite(cell.errorPercent) ? String.format(Locale.ROOT, "%+.1f%%", cell.errorPercent) : "—";
            case DATA: return String.format(Locale.ROOT, "%.1f s", p.seconds);
            case TODO: return label(cell);
            default: return String.format(Locale.ROOT, "%.1f", p.newVe);
        }
    }
}
