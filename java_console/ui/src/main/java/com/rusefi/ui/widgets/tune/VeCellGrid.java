package com.rusefi.ui.widgets.tune;

import com.rusefi.autotune.AutotuneSession;
import com.rusefi.autotune.CellProposal;
import com.rusefi.autotune.RejectReason;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.util.Locale;
import java.util.Map;

final class VeCellGrid extends AbstractTableModel {
    AutotuneSession.Table tune;
    final JLabel readings = new JLabel();
    final JTable grid;

    final JPanel panel = new JPanel(new BorderLayout());
    final VeTableView view;
    double lastReading = Double.NaN;
    final VeReadoutSmoother readout = new VeReadoutSmoother(VeReadoutSmoother.Mode.NORMAL);
    VeCellMemory memory;
    private boolean fresh;
    private final boolean[][] marked;
    private final double[][] changes;
    private static final Icon[] BADGES = java.util.Arrays.stream(VeTableCells.Mark.values())
        .map(VeCellMarks::icon).toArray(Icon[]::new);

    void enableLocks(java.util.function.Consumer<AutotuneSession.Cell> toggle) {
        grid.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mousePressed(java.awt.event.MouseEvent event) {
                popup(event);
            }

            @Override
            public void mouseReleased(java.awt.event.MouseEvent event) {
                popup(event);
            }

            private void popup(java.awt.event.MouseEvent event) {
                int row = grid.rowAtPoint(event.getPoint());
                int column = grid.columnAtPoint(event.getPoint());
                if (!event.isPopupTrigger() || row < 0 || column <= 0) {
                    return;
                }
                AutotuneSession.Cell cell = tune.cell(tune.rows - 1 - row, grid.convertColumnIndexToModel(column) - 1);
                JPopupMenu menu = new JPopupMenu();
                JMenuItem action = menu.add(cell.locked ? "Unlock cell" : "Lock against automatic corrections");
                action.addActionListener(e -> toggle.accept(cell));
                menu.show(grid, event.getX(), event.getY());
            }
        });
    }

    void mark(java.util.List<int[]> cells) {
        for (boolean[] row : marked) {
            java.util.Arrays.fill(row, false);
        }
        for (int[] cell : cells) {
            marked[cell[0]][cell[1]] = true;
        }
        if (!cells.isEmpty()) {
            int[] first = cells.get(0);
            grid.scrollRectToVisible(grid.getCellRect(tune.rows - first[0] - 1, first[1] + 1, true));
        }
        grid.repaint();
    }

    void clearChanges() {
        for (double[] row : changes) {
            java.util.Arrays.fill(row, 0);
        }
        grid.repaint();
    }

    void showChanges(AutotuneSession.Table table) {
        for (AutotuneSession.Cell cell : table.cells) {
            changes[cell.row][cell.column] = cell.changePercent;
        }
        grid.repaint();
    }

    VeCellGrid(AutotuneSession.Table tune) {
        this.tune = tune;
        marked = new boolean[tune.rows][tune.columns];
        changes = new double[tune.rows][tune.columns];
        // created after tune is set: JTable asks the model for its columns straight away
        grid = new JTable(this);
        Color card = themed("Console.Card.background", Color.WHITE);
        view = new VeTableView(tune, this::fireTableDataChanged);
        panel.setBackground(card);

        JPanel top = new JPanel(new BorderLayout(16, 0));
        top.setOpaque(false);
        top.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        top.add(readings, BorderLayout.SOUTH);
        top.add(view.buttons, BorderLayout.CENTER);
        JPanel body = new JPanel(new BorderLayout()) {
            @Override
            public void doLayout() {
                boolean wide = VeCockpit.wideFor(getWidth());
                view.cockpit.setWide(wide);
                view.cockpit.setStripRoom(getWidth());
                BorderLayout layout = (BorderLayout) getLayout();
                String edge = wide ? BorderLayout.EAST : BorderLayout.NORTH;
                if (!edge.equals(layout.getConstraints(view.cockpit))) {
                    remove(view.cockpit);
                    add(view.cockpit, edge);
                }
                super.doLayout();
            }
        };
        body.setOpaque(false);
        body.add(view.cockpit, BorderLayout.EAST);
        panel.add(body);
        panel.add(view.results, BorderLayout.SOUTH);
        panel.add(top, BorderLayout.NORTH);

        grid.setCellSelectionEnabled(false);
        grid.setRowSelectionAllowed(false);
        grid.setFocusable(false);
        grid.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        grid.setRowHeight(26);
        grid.setShowGrid(false);
        grid.setIntercellSpacing(new Dimension(CELL_GAP, CELL_GAP));
        grid.setBackground(card);
        grid.getTableHeader().setReorderingAllowed(false);
        // the header's empty width right of the last column stays the card colour
        grid.getTableHeader().setBackground(card);
        grid.getTableHeader().setDefaultRenderer(new AxisRenderer());
        grid.setDefaultRenderer(Object.class, new CellRenderer());
        for (int column = 0; column < grid.getColumnCount(); column++) {
            grid.getColumnModel().getColumn(column).setPreferredWidth(column == 0 ? 84 : 116);
        }
        JScrollPane scroll = new JScrollPane(grid);
        scroll.setBorder(BorderFactory.createEmptyBorder(0, 12, 12, 12));
        scroll.getViewport().setBackground(card);
        body.add(scroll);
        update(tune, false);
    }

    void update(AutotuneSession.Table next, boolean fresh) {
        this.fresh = fresh;
        view.update(next, fresh, readout.shown(lastReading));
        tune = next;
        if (!fresh || !Double.isFinite(tune.judgedTime)) {
            readings.setText("Waiting for delayed readings");
        } else {
            readings.setText("Aligned " + reading(tune.measured) + "    Target " + reading(tune.target)
                + "    EGO " + reading(tune.ego) + "%");
        }
        StringBuilder reasons = new StringBuilder("<html>Rejected time");
        for (Map.Entry<RejectReason, Double> entry : tune.rejectedSeconds.entrySet()) {
            reasons.append("<br>").append(entry.getKey().text)
                .append(String.format(Locale.ROOT, " %.2f s", entry.getValue()));
        }
        view.results.setToolTipText(tune.rejectedSeconds.isEmpty() ? null : reasons.append("</html>").toString());
        fireTableDataChanged();
    }

    private String reading(double value) {
        return Double.isFinite(value) ? String.format(Locale.ROOT, "%.3f", value) : "—";
    }

    private final class AxisRenderer extends javax.swing.table.DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                       boolean focus, int row, int column) {
            super.getTableCellRendererComponent(table, value, false, false, row, column);
            styleAxis(this, table, column == 0 ? SwingConstants.LEFT : SwingConstants.RIGHT);
            setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, CELL_GAP, column == table.getColumnCount() - 1 ? 0 : CELL_GAP, table.getBackground()),
                BorderFactory.createEmptyBorder(0, CELL_TEXT_PADDING, 0, CELL_TEXT_PADDING)));
            setPreferredSize(new Dimension(0, table.getRowHeight() + CELL_GAP));
            return this;
        }
    }

    private final class CellRenderer extends javax.swing.table.DefaultTableCellRenderer {
        private int count;
        private boolean hatch;

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                       boolean focus, int row, int column) {
            super.getTableCellRendererComponent(table, value, false, false, row, column);
            int y = getRowCount() - 1 - row;
            int x = table.convertColumnIndexToModel(column) - 1;
            setIcon(null);
            hatch = false;
            if (x < 0) {
                count = 0;
                setToolTipText(null);
                styleAxis(this, table, SwingConstants.LEFT);
                setBorder(BorderFactory.createEmptyBorder(0, CELL_TEXT_PADDING, 0, CELL_TEXT_PADDING));
                return this;
            }
            AutotuneSession.Cell cell = tune.cell(y, x);
            double change = changes[y][x];
            VeCellMemory.Mark touched = memory == null ? null : memory.at(tune.name, y, x, cell.proposal.oldVe);
            VeTableCells.Mark badge = view.badge(cell, touched != null);
            setIcon(badge == null ? null : BADGES[badge.ordinal()]);
            hatch = view.mode == VeTableCells.View.TODO && view.look(cell) == VeCellNeed.Look.CANNOT;
            count = view.mode == VeTableCells.View.VE ? cell.hits : 0;
            CellProposal proposal = cell.proposal;
            double original = proposal.oldVe;
            double proposed = proposal.newVe;
            String trim;
            switch (proposal.trimHold) {
                case MISMATCH: trim = "Cannot match LTFT to this cell"; break;
                case UNREAD: trim = "Waiting for a verified LTFT reading"; break;
                case HELD:
                case CUT:
                    trim = !proposal.heldByTrim() ? "Temperature correction limits fuel removal"
                        : String.format(Locale.ROOT, "LTFT %+.1f%% %s fuel removal", proposal.holdingTrim * 100,
                        proposal.trimHold == CellProposal.TrimHold.HELD ? "blocks" : "limits");
                    break;
                default: trim = "";
            }
            setToolTipText(String.format(Locale.ROOT,
                "<html>VE %.2f → %.2f (%+.2f%%)<br>%s<br>%d hits · %.2f s · weight %.2f<br>Confidence %.0f%% · spread %s%s<br>Confirmed since Start %+.2f%%%s<br>Right-click to %s</html>",
                original, proposed, proposal.offeredPercent, proposal.status.name().replace('_', ' '),
                cell.hits, proposal.seconds, proposal.weight, cell.confidence * 100, reading(proposal.spread), trim.isEmpty() ? "" : "<br>" + trim,
                change, touched == null ? "" : "<br>Touched " + VeCellMemory.when(touched.writtenAt), cell.locked ? "unlock" : "lock"));
            setHorizontalAlignment(SwingConstants.LEFT);
            Color background;
            if (view.mode != VeTableCells.View.VE) {
                background = view.fill(cell);
                setForeground(CalibrationColorPalette.foreground(background));
                setFont(table.getFont());
            } else if (proposed != original) {
                background = CalibrationColorPalette.change(proposed - original, 0);
                setForeground(CalibrationColorPalette.foreground(background));
                setFont(table.getFont().deriveFont(Font.BOLD));
            } else {
                background = proposal.seconds > 0 ? themed("Console.Card.sectionBackground", new Color(0xf7f8fa)) : table.getBackground();
                setForeground(table.getForeground());
                setFont(table.getFont());
            }
            setBackground(background);
            boolean live = fresh && y == tune.liveRow && x == tune.liveColumn;
            setBorder(live || marked[y][x]
                ? BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(CalibrationColorPalette.selection(), CalibrationColorPalette.SELECTION_EDGE),
                    BorderFactory.createEmptyBorder(0, CELL_TEXT_PADDING - CalibrationColorPalette.SELECTION_EDGE, 0, CELL_TEXT_PADDING - CalibrationColorPalette.SELECTION_EDGE))
                : BorderFactory.createEmptyBorder(0, CELL_TEXT_PADDING, 0, CELL_TEXT_PADDING));
            return this;
        }

        /** The value on the left and, in small muted type, its sample count on the right. */
        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (hatch) {
                Graphics2D lines = (Graphics2D) g.create();
                try {
                    VeCellMarks.hatch(lines, getWidth(), getHeight(), getForeground(), 1f);
                } finally {
                    lines.dispose();
                }
            }
            if (count == 0) {
                return;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                Font small = getFont().deriveFont(Font.PLAIN, getFont().getSize2D() - 2);
                g2.setFont(small);
                Color foreground = getForeground();
                g2.setColor(new Color(foreground.getRed(), foreground.getGreen(), foreground.getBlue(), 160)); // [tag:fixed_color] faded cell text
                FontMetrics metrics = g2.getFontMetrics();
                String text = String.valueOf(count);
                int baseline = (getHeight() + metrics.getAscent() - metrics.getDescent()) / 2;
                g2.drawString(text, getWidth() - getInsets().right - metrics.stringWidth(text), baseline);
            } finally {
                g2.dispose();
            }
        }
    }

    public int getRowCount() {
        return tune.rows;
    }

    public int getColumnCount() {
        return tune.columns + 1;
    }

    public String getColumnName(int column) {
        return column == 0 ? "Load / RPM" : String.format(Locale.ROOT, "%.0f", tune.cell(0, column - 1).x);
    }

    public Object getValueAt(int row, int column) {
        int y = getRowCount() - 1 - row;
        if (column == 0) {
            return String.format(Locale.ROOT, "%.1f", tune.cell(y, 0).y);
        }
        int x = column - 1;
        return view.text(tune.cell(y, x));
    }

    /** Space between tiles, as in Tuning tables. */
    private static final int CELL_GAP = 2;
    private static final int CELL_TEXT_PADDING = 8;

    private static void styleAxis(JLabel label, JTable table, int alignment) {
        label.setBackground(CalibrationColorPalette.axisBackground());
        label.setForeground(CalibrationColorPalette.axisForeground());
        label.setFont(table.getFont().deriveFont(Font.BOLD));
        label.setHorizontalAlignment(alignment);
        label.setOpaque(true);
    }

    private static Color themed(String key, Color fallback) {
        Color color = UIManager.getColor(key);
        return color != null ? color : fallback;
    }
}
