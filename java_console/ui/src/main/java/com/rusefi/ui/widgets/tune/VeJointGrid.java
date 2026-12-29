package com.rusefi.ui.widgets.tune;

import com.rusefi.autotune.AutotuneSession.Cell;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.*;
import java.util.Arrays;

/** A read-only To do view. Bank selection and locks remain on the individual tables. */
final class VeJointGrid extends AbstractTableModel {
    private final VeCellGrid first, second;
    private final String left, right;
    private final String[] letters;
    final int[] counts = new int[VeCellNeed.Look.values().length];
    final JPanel panel = new JPanel(new BorderLayout());
    final JTable grid;
    private boolean fresh;
    private int shown = -1;
    private int rowShown = -1;
    private int columnShown = -1;

    VeJointGrid(VeCellGrid first, VeCellGrid second) {
        this.first = first;
        this.second = second;
        left = VeTableView.cylinderName(first.tune.title);
        right = VeTableView.cylinderName(second.tune.title);
        letters = VeJointNeed.letters(left, right);
        grid = new JTable(this);
        grid.setRowHeight(first.grid.getRowHeight());
        grid.getTableHeader().setReorderingAllowed(false);
        grid.getTableHeader().setDefaultRenderer(first.grid.getTableHeader().getDefaultRenderer());
        grid.setDefaultRenderer(Object.class, new Renderer());
        panel.add(new JLabel("To do · " + letters[1] + " = " + left + " · " + letters[2] + " = " + right), BorderLayout.NORTH);
        panel.add(new JScrollPane(grid));
        update(false);
    }

    void update(boolean fresh) {
        this.fresh = fresh;
        Arrays.fill(counts, 0);
        for (int row = 0; row < getRowCount(); row++) {
            for (int col = 1; col < getColumnCount(); col++) {
                counts[need(row, col).look.ordinal()]++;
            }
        }
        grid.getTableHeader().repaint();
        fireTableRowsUpdated(0, getRowCount() - 1);
    }

    /** Keep a stable target until the other cylinder is the only one still needing work. */
    int targetBank() {
        Cell a = first.view.current;
        Cell b = second.view.current;
        if (a == null || b == null || a.row != b.row || a.column != b.column) {
            shown = -1;
            return 0;
        }
        if (a.row != rowShown || a.column != columnShown) {
            shown = -1;
            rowShown = a.row;
            columnShown = a.column;
        }
        int idle = (first.view.lastingBlock() ? 1 : 0) | (second.view.lastingBlock() ? 2 : 0);
        shown = need(getRowCount() - 1 - a.row, a.column + 1).box(shown, idle);
        return shown;
    }

    private Cell cell(VeCellGrid bank, int row, int col) {
        return bank.view.displayed(bank.tune.cell(getRowCount() - row - 1, col - 1));
    }

    private VeJointNeed need(int row, int col) {
        Cell a = cell(first, row, col);
        Cell b = cell(second, row, col);
        return VeJointNeed.of(first.view.look(a), a.errorPercent, second.view.look(b), b.errorPercent);
    }

    @Override
    public int getRowCount() {
        return first.getRowCount();
    }

    @Override
    public int getColumnCount() {
        return first.getColumnCount();
    }

    @Override
    public String getColumnName(int column) {
        return first.getColumnName(column);
    }

    @Override
    public Object getValueAt(int row, int column) {
        return column == 0 ? first.getValueAt(row, 0) : letters[need(row, column).work];
    }

    private final class Renderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                       boolean focus, int row, int col) {
            super.getTableCellRendererComponent(table, value, false, focus, row, col);
            setHorizontalAlignment(CENTER);
            if (col == 0) {
                boolean running = fresh && first.tune.liveRow == getRowCount() - 1 - row;
                setBackground(running ? CalibrationColorPalette.selection() : CalibrationColorPalette.axisBackground());
                setForeground(running ? CalibrationColorPalette.foreground(getBackground()) : CalibrationColorPalette.axisForeground());
                getAccessibleContext().setAccessibleName("Load " + value + (running ? " current" : ""));
                setToolTipText(null);
                return this;
            }
            VeJointNeed joint = need(row, col);
            Cell a = cell(first, row, col);
            Cell b = cell(second, row, col);
            Color color = VeCellPalette.toDoColour(joint.look, (joint.further == 0 ? a : b).errorPercent);
            setBackground(color);
            setForeground(CalibrationColorPalette.foreground(color));
            if (fresh && first.tune.liveRow == a.row && first.tune.liveColumn == a.column) {
                setBorder(BorderFactory.createLineBorder(CalibrationColorPalette.selection(), 2));
            }
            String text = getColumnName(col) + " RPM, " + getValueAt(row, 0) + " " + first.tune.loadUnit
                + " · " + joint.words(left, right) + " · " + left + " " + first.view.label(a)
                + " · " + right + " " + second.view.label(b);
            getAccessibleContext().setAccessibleName(text);
            setToolTipText(text);
            return this;
        }
    }
}
