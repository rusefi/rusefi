package com.rusefi.ui.widgets.tune;

import com.rusefi.autotune.AutotuneSession;
import com.rusefi.autotune.CellProposal;
import com.rusefi.autotune.RejectReason;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.util.Locale;
import java.util.Map;

/**
 * Swing table model for one VE bank. Connects cell selection and locking to the bank view and maintains the
 * smoothed readout and on-target indicator separately from the samples used for learning.
 */
final class VeCellGrid extends AbstractTableModel {
    AutotuneSession.Table tune;
    final JLabel readings = new JLabel();
    final JTable grid;

    final JPanel panel = new JPanel(new BorderLayout());
    final VeTableView view;
    double lastReading = Double.NaN;
    final VeReadoutSmoother readout = new VeReadoutSmoother(VeReadoutSmoother.Mode.NORMAL);
    private final VeReadoutSmoother calm = new VeReadoutSmoother(VeReadoutSmoother.Mode.NORMAL);
    private VeStatus.OnTarget onTarget = new VeStatus.OnTarget();
    private double sampleTime;
    private boolean fresh;

    void resetReadings() {
        readout.reset();
        calm.reset();
        onTarget = new VeStatus.OnTarget();
    }

    void addReading(double time) {
        sampleTime = time;
        readout.add(time, lastReading);
        calm.add(time, lastReading);
    }

    private void updateTarget(AutotuneSession.Table table) {
        VeReadoutSmoother source = readout.mode() == VeReadoutSmoother.Mode.OFF ? calm : readout;
        double measured = source.calmed(table.measured);
        if ((measured > 3) != (table.measured > 3)) {
            measured = table.measured;
        }
        double off = VeTableView.reading(source.shown(lastReading), table.target, view.enrichment).off();
        double exact = measured / table.effectiveTarget - 1;
        double beyond = VeStatus.OnTarget.beyond(exact, off, need -> need > 0 ? table.leanBand : table.richBand);
        if (view.line.level == VeStatus.Level.WORKING && (!Double.isFinite(beyond) || !Double.isFinite(off))) {
            view.line = new VeStatus.Line(VeStatus.Level.WAITING, "Waiting for target and wideband");
        }
        view.line = onTarget.update(view.line, off, beyond, sampleTime);
    }

    private boolean locksEnabled;
    private final boolean[][] marked;
    private final double[][] changes;
    private static final Icon[] BADGES = java.util.Arrays.stream(VeTableCells.Mark.values())
        .map(VeCellMarks::icon).toArray(Icon[]::new);

    void enableLocks(java.util.function.Consumer<AutotuneSession.Cell> toggle) {
        locksEnabled = true;
        grid.getAccessibleContext().setAccessibleDescription("Use arrow keys to inspect cells and Ctrl+L to lock or unlock.");
        grid.getInputMap().put(KeyStroke.getKeyStroke("ctrl L"), "toggleVeLock");
        grid.getActionMap().put("toggleVeLock", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent event) {
                int row = grid.getSelectedRow();
                int column = grid.getSelectedColumn();
                if (row >= 0 && column > 0) {
                    toggle.accept(tune.cell(tune.rows - 1 - row, grid.convertColumnIndexToModel(column) - 1));
                }
            }
        });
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
        mark(cells, true);
    }

    void mark(java.util.List<int[]> cells, boolean scroll) {
        for (boolean[] row : marked) {
            java.util.Arrays.fill(row, false);
        }
        for (int[] cell : cells) {
            marked[cell[0]][cell[1]] = true;
        }
        if (scroll && !cells.isEmpty()) {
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
        view = new VeTableView(tune, this::refreshRows);
        panel.setBackground(card);

        JPanel top = new JPanel(new BorderLayout(16, 0));
        top.setOpaque(false);
        top.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        top.add(readings, BorderLayout.SOUTH);
        top.add(view.buttons, BorderLayout.CENTER);
        panel.add(view.results, BorderLayout.SOUTH);
        panel.add(top, BorderLayout.NORTH);

        grid.setCellSelectionEnabled(true);
        grid.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        grid.getAccessibleContext().setAccessibleName(tune.title + " VE table");
        grid.setFocusTraversalKeys(KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS,
            java.util.Collections.singleton(KeyStroke.getKeyStroke("TAB")));
        grid.setFocusTraversalKeys(KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS,
            java.util.Collections.singleton(KeyStroke.getKeyStroke("shift TAB")));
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
        panel.add(scroll);
        update(tune, false);
    }

    void update(AutotuneSession.Table next, boolean fresh) {
        this.fresh = fresh;
        view.update(next, fresh, readout.shown(lastReading));
        if (fresh) {
            updateTarget(next);
        } else {
            onTarget = new VeStatus.OnTarget();
        }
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
        refreshRows();
    }

    private void refreshRows() {
        // The grid is rebuilt on dimension changes. Regular refreshes must preserve keyboard position.
        fireTableRowsUpdated(0, getRowCount() - 1);
        grid.getTableHeader().repaint();
    }

    private String reading(double value) {
        return Double.isFinite(value) ? String.format(Locale.ROOT, "%.3f", value) : "—";
    }

    private final class AxisRenderer extends javax.swing.table.DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                       boolean focus, int row, int column) {
            super.getTableCellRendererComponent(table, value, false, false, row, column);
            boolean running = fresh && column > 0 && column - 1 == tune.liveColumn;
            getAccessibleContext().setAccessibleName(value + (running ? " current RPM" : ""));
            styleAxis(this, table, column == 0 ? SwingConstants.LEFT : SwingConstants.RIGHT);
            highlightAxis(this, running);
            setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, CELL_GAP, column == table.getColumnCount() - 1 ? 0 : CELL_GAP, table.getBackground()),
                BorderFactory.createEmptyBorder(0, CELL_TEXT_PADDING, 0, CELL_TEXT_PADDING)));
            setPreferredSize(new Dimension(0, table.getRowHeight() + CELL_GAP));
            return this;
        }
    }

    private final class CellRenderer extends javax.swing.table.DefaultTableCellRenderer {
        private int count;
        private double progress;
        private boolean hatch;

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                       boolean focus, int row, int column) {
            super.getTableCellRendererComponent(table, value, false, false, row, column);
            int y = getRowCount() - 1 - row;
            int x = table.convertColumnIndexToModel(column) - 1;
            setIcon(null);
            hatch = false;
            progress = Double.NaN;
            if (x < 0) {
                count = 0;
                boolean running = fresh && y == tune.liveRow;
                getAccessibleContext().setAccessibleName("Load " + value + " " + tune.loadUnit + (running ? " current" : ""));
                setToolTipText(null);
                styleAxis(this, table, SwingConstants.LEFT);
                highlightAxis(this, running);
                setBorder(BorderFactory.createEmptyBorder(0, CELL_TEXT_PADDING, 0, CELL_TEXT_PADDING));
                return this;
            }
            AutotuneSession.Cell cell = view.displayed(tune.cell(y, x));
            double change = changes[y][x];
            VeCellMemory.Mark touched = view.touched(cell);
            VeTableCells.Mark badge = view.badge(cell, touched != null);
            setIcon(badge == null ? null : BADGES[badge.ordinal()]);
            hatch = view.mode == VeTableCells.View.TODO && view.look(cell) == VeCellNeed.Look.CANNOT;
            count = view.mode == VeTableCells.View.VE ? cell.hits : 0;
            if (badge == null && view.mode == VeTableCells.View.VE && VeCellExplanation.progresses(cell)) {
                progress = (VeCellExplanation.percent(cell.dueShare) / 25) * .25;
            }
            CellProposal proposal = cell.proposal;
            double original = proposal.oldVe;
            double proposed = cell.displayedVe();
            String reason = view.monitor ? "Monitoring only. This bank is excluded from live writes."
                : tune.stopMessage != null ? tune.stopMessage : VeCellExplanation.guidance(cell, view.live);
            getAccessibleContext().setAccessibleName(String.format(Locale.ROOT,
                "%.0f RPM, %.1f %s, %s %s, %s", cell.x, cell.y, tune.loadUnit, view.mode.label, value, reason));
            String lockHint = locksEnabled ? "<br>Right-click or Ctrl+L to " + (cell.locked ? "unlock" : "lock") : "";
            setToolTipText(String.format(Locale.ROOT,
                "<html>VE %.2f → %.2f (%+.2f%%)<br>%s<br>%d hits · %s<br>weight %.2f<br>%s"
                    + "<br>Target band ±%.1f%% · step limit %.1f%% · spread %s"
                    + "<br>Confirmed since Start %+.2f%%%s%s</html>",
                original, proposed, cell.displayedChangePercent(), reason, cell.hits, VeCellExplanation.measurement(cell), proposal.weight,
                VeCellExplanation.evidence(cell), cell.bandPercent, cell.stepLimitPercent, reading(proposal.spread),
                change, touched == null ? "" : "<br>Touched " + VeCellMemory.when(touched.writtenAt), lockHint));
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
                background = cell.steadySeconds > 0 ? themed("Console.Card.sectionBackground", new Color(0xf7f8fa)) : table.getBackground();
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
            if (focus) {
                setBorder(BorderFactory.createCompoundBorder(BorderFactory.createDashedBorder(getForeground()), getBorder()));
            }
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
            if (Double.isFinite(progress)) {
                Graphics2D mark = (Graphics2D) g.create();
                try {
                    int side = Math.min(getHeight() - 2, VeCellMarks.ICON);
                    VeCellMarks.paintFill(mark, progress, getWidth() - getInsets().right - side,
                        (getHeight() - side) / 2, side, getForeground(), 1f);
                } finally {
                    mark.dispose();
                }
                return;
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
        return view.text(view.displayed(tune.cell(y, x)));
    }

    /** Space between tiles, as in Tuning tables. */
    private static final int CELL_GAP = 2;
    private static final int CELL_TEXT_PADDING = 8;

    private static void highlightAxis(JLabel label, boolean running) {
        if (running) {
            label.setBackground(CalibrationColorPalette.selection());
            label.setForeground(CalibrationColorPalette.foreground(label.getBackground()));
        }
    }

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
