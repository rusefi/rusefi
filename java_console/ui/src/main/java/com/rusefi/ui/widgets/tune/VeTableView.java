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

    void update(AutotuneSession.Table table, boolean fresh) {
        int[] counts = new int[3];
        int empty = 0;
        for (AutotuneSession.Cell cell : table.cells) {
            CellProposal p = cell.proposal;
            if (p.status == CellProposal.Status.WITHIN_DEADBAND) {
                counts[0]++;
            } else if (p.newVe != p.oldVe) {
                counts[1]++;
            } else if (p.seconds > 0) {
                counts[2]++;
            } else {
                empty++;
            }
        }
        cockpit.showCounts(counts, empty);
        double rejected = table.rejectedSeconds.values().stream().mapToDouble(Double::doubleValue).sum();
        results.setText(String.format(Locale.ROOT, "%d of %d within target · %d proposed changes · %.2f s rejected",
            counts[0], table.cells.size(), counts[1], rejected));
        cockpit.showLive(fresh ? table.rpm : Double.NaN, fresh ? table.load : Double.NaN, table.loadUnit, table.loadRatio);
        boolean aligned = fresh && Double.isFinite(table.judgedTime);
        VeStatus.Line line = !fresh ? new VeStatus.Line(VeStatus.Level.IDLE, "Waiting for live data")
            : table.stopMessage != null ? new VeStatus.Line(VeStatus.Level.DANGER, table.stopMessage)
            : !aligned ? new VeStatus.Line(VeStatus.Level.WAITING, "Waiting for readings")
            : table.rejection != null ? new VeStatus.Line(VeStatus.Level.WAITING, table.rejection.text)
            : new VeStatus.Line(VeStatus.Level.WORKING, "Readings aligned");
        cockpit.cylinders.show(0, line, aligned
            ? new VeStatusStrip.Reading("", number(table.measured), number(table.target)) : VeStatusStrip.Reading.NONE);
        if (!fresh || table.liveRow < 0 || table.liveColumn < 0) {
            cockpit.target.show(VeCellTarget.Target.empty(table.title));
            return;
        }
        CellProposal p = table.cell(table.liveRow, table.liveColumn).proposal;
        cockpit.target.show(new VeCellTarget.Target(table.title, VeCellAim.of(rpm, load, table.rpm, table.load),
            String.format(Locale.ROOT, "%.1f", p.newVe), null, look(p).label, null));
    }

    private static String number(double value) {
        return Double.isFinite(value) ? String.format(Locale.ROOT, "%.3f", value) : "—";
    }

    private static VeCellNeed.Look look(CellProposal p) {
        switch (p.status) {
            case WITHIN_DEADBAND: return VeCellNeed.Look.DONE;
            case NO_DATA: return VeCellNeed.Look.NO_DATA;
            case LOW_DATA: return VeCellNeed.Look.RIDE_MORE;
            case UPDATED:
            case LIMITED: return VeCellNeed.Look.STILL_OFF;
            default: return VeCellNeed.Look.CANNOT;
        }
    }

    Color fill(CellProposal p) {
        if (mode == VeTableCells.View.TODO) {
            return VeCellPalette.toDoColour(look(p), p.needPercent);
        }
        double value = mode == VeTableCells.View.DATA ? p.seconds
            : mode == VeTableCells.View.ERROR ? p.needPercent : p.offeredPercent;
        return VeCellPalette.colour(mode, value, 0, 0, look(p) == VeCellNeed.Look.DONE);
    }

    String text(CellProposal p) {
        switch (mode) {
            case CHANGE: return String.format(Locale.ROOT, "%+.1f%%", p.offeredPercent);
            case ERROR: return Double.isFinite(p.needPercent) ? String.format(Locale.ROOT, "%+.1f%%", p.needPercent) : "—";
            case DATA: return String.format(Locale.ROOT, "%.1f s", p.seconds);
            case TODO: return look(p) == VeCellNeed.Look.CANNOT ? "Held" : look(p).label;
            default: return String.format(Locale.ROOT, "%.1f", p.newVe);
        }
    }
}
