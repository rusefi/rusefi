package com.rusefi.ui.widgets.tune;

import javax.swing.*;
import java.awt.*;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What the user was looking at in the VE Autotune tables: the tab and, per table, the selected cell, the scroll
 * position and the shown values. Kept while the grids are rebuilt, also while no tune is available in between.
 */
final class VeViewState {
    private static final String BOTH = "";

    private String tab;
    private final Map<String, Grid> grids = new HashMap<>();

    private static final class Grid {
        final int row;
        final int column;
        final Point scroll;
        final VeTableCells.View mode;

        Grid(JTable table, VeTableCells.View mode) {
            row = table.getSelectedRow();
            column = table.getSelectedColumn();
            scroll = viewport(table).getViewPosition();
            this.mode = mode;
        }

        void restore(JTable table) {
            if (row >= 0 && column >= 0) {
                // not changeSelection, which scrolls and so would move the restored position
                table.setRowSelectionInterval(row, row);
                table.setColumnSelectionInterval(column, column);
            }
            viewport(table).setViewPosition(scroll);
        }
    }

    static VeViewState of(JTabbedPane tables, List<VeCellGrid> banks, VeJointGrid joint) {
        VeViewState state = new VeViewState();
        Component selected = tables.getSelectedComponent();
        for (VeCellGrid bank : banks) {
            state.grids.put(key(bank), new Grid(bank.grid, bank.view.mode));
            if (selected == bank.panel) {
                state.tab = key(bank);
            }
        }
        if (joint != null) {
            state.grids.put(BOTH, new Grid(joint.grid, null));
            if (selected == joint.panel) {
                state.tab = BOTH;
            }
        }
        return state;
    }

    /** Tables that are gone or have another size start fresh. */
    void restore(JTabbedPane tables, List<VeCellGrid> banks, VeJointGrid joint) {
        for (VeCellGrid bank : banks) {
            Grid grid = grids.get(key(bank));
            if (grid != null) {
                bank.view.show(grid.mode);
                grid.restore(bank.grid);
            }
            if (key(bank).equals(tab)) {
                tables.setSelectedComponent(bank.panel);
            }
        }
        if (joint != null) {
            Grid grid = grids.get(BOTH);
            if (grid != null && grid.row < joint.getRowCount() && grid.column < joint.getColumnCount()) {
                grid.restore(joint.grid);
            }
            if (BOTH.equals(tab)) {
                tables.setSelectedComponent(joint.panel);
            }
        }
    }

    private static String key(VeCellGrid bank) {
        return bank.tune.name + " " + bank.tune.rows + "x" + bank.tune.columns;
    }

    private static JViewport viewport(JTable table) {
        return (JViewport) table.getParent();
    }
}
