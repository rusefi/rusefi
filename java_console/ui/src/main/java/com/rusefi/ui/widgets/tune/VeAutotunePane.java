package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.VeAnalyzeFilter;
import com.rusefi.autotune.AutotuneSession;
import com.rusefi.autotune.CellProposal;
import com.rusefi.autotune.RejectReason;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.core.OutputChannelSnapshot;
import com.rusefi.core.SensorCentral;
import com.rusefi.core.SensorSubscription;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.widgets.CommandIcon;
import com.rusefi.ui.widgets.JoinedButtons;
import com.rusefi.ui.widgets.StatusChip;
import com.rusefi.ui.widgets.ToolbarStrip;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.util.*;
import java.util.List;

/** Read-only VE preview. Every sensor poll goes to the session, and Swing renders one snapshot per batch. */
public final class VeAutotunePane extends JPanel {
    private final UIContext context;
    final StatusChip status = new StatusChip();
    final JLabel summary = new JLabel();
    final JToggleButton collect = new JToggleButton("Start", CommandIcon.PLAY);
    final VeLimitsPanel limits = new VeLimitsPanel(this::drainAnalysis, this::displaySnapshot);
    private final JPanel filters = new JPanel(new GridBagLayout());
    private int filterRow;
    final JTabbedPane tables = new JTabbedPane();
    private final List<Filter> checks = new ArrayList<>();
    private final Map<String, Double> filterLimits = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final List<Preview> previews = new ArrayList<>();
    private boolean configured;
    private boolean synced;
    private boolean fresh;
    private final javax.swing.Timer timer = new javax.swing.Timer(100, e -> refresh());
    private SensorCentral.ResponseListenerToken listener;
    AutotuneSession session;
    VeSampleQueue pending;
    private VeSampleQueue.FrameClock clock;
    private long lastFrame;
    private ConfigurationImage baseline;
    private BinaryProtocol protocol;
    private IniFileModel ini;

    public VeAutotunePane(UIContext context) {
        super(new BorderLayout());
        this.context = context;
        JButton reset = new JButton("Reset", CommandIcon.RESET);
        reset.setToolTipText("Discard the collected samples");
        add(createToolbar(reset), BorderLayout.NORTH);
        JPanel page = new JPanel(new BorderLayout(12, 12));
        page.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        JPanel tableCard = new JPanel(new BorderLayout());
        tableCard.setBackground(themed("Console.Card.background", Color.WHITE));
        tableCard.setBorder(BorderFactory.createLineBorder(themed("Console.Card.borderColor", Color.LIGHT_GRAY)));
        tables.setBackground(tableCard.getBackground());
        tables.addChangeListener(e -> updateStatus());
        tableCard.add(tables);
        JTabbedPane settings = new JTabbedPane();
        settings.addTab("Sample filters", createFiltersCard());
        settings.addTab("Preview limits", new JScrollPane(limits));
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, tableCard, settings);
        split.setBorder(BorderFactory.createEmptyBorder());
        split.setResizeWeight(0.7);
        split.setDividerLocation(360);
        page.add(split);
        JLabel footer = new JLabel("Read-only preview. Hover over a cell for its original VE, proposed VE and evidence.");
        footer.setForeground(themed("Console.Tuning.mutedForeground", Color.GRAY));
        page.add(footer, BorderLayout.SOUTH);
        add(page);
        collect.addItemListener(e -> {
            if (pending != null) {
                pending.setCollecting(collect.isSelected());
            }
            updateStatus();
            collect.setText(collect.isSelected() ? "Pause" : "Start");
            collect.setIcon(collect.isSelected() ? CommandIcon.PAUSE : CommandIcon.PLAY);
        });
        reset.addActionListener(e -> resetSession());
        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) {
                if (isShowing()) {
                    refresh();
                    timer.start();
                } else {
                    timer.stop();
                    pauseFeed();
                }
            }
        });
    }

    /** Start/Pause and Reset on the left, status chip and sample counts on the right, like Knock Analyzer's toolbar. */
    private JComponent createToolbar(JButton reset) {
        // light accent tint while collecting, instead of the toolbar's grey selected fill
        collect.putClientProperty(com.formdev.flatlaf.FlatClientProperties.STYLE,
            "toolbar.selectedBackground: $Console.Status.accent.background");
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, JoinedButtons.ROW_GAP, 0));
        left.setOpaque(false);
        left.add(new JoinedButtons(collect));
        left.add(new JoinedButtons(reset));

        // a row that centres the chips vertically on the taller buttons, where FlowLayout would top-align them
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, JoinedButtons.ROW_GAP, 0) {
            @Override
            public void layoutContainer(Container target) {
                super.layoutContainer(target);
                for (Component child : target.getComponents()) {
                    child.setLocation(child.getX(), (target.getHeight() - child.getHeight()) / 2);
                }
            }
        });
        right.setOpaque(false);
        summary.setForeground(UIManager.getColor("Console.Tuning.mutedForeground"));
        right.add(status);
        right.add(summary);

        JPanel toolbar = new ToolbarStrip(new BorderLayout());
        toolbar.setBorder(BorderFactory.createEmptyBorder(8, 0, 9, JoinedButtons.ROW_END_INSET - JoinedButtons.ROW_GAP));
        toolbar.add(left, BorderLayout.CENTER);
        toolbar.add(right, BorderLayout.EAST);
        return toolbar;
    }

    void resetSession() {
        baseline = null;
        refresh();
    }

    /** Hiding pauses the same tune. A later subscription starts a new timing segment. */
    void pauseFeed() {
        VeSampleQueue previous = pending;
        unsubscribe();
        if (previous != null && session != null) {
            previous.drainTo(clock, session::add);
        }
    }

    private void unsubscribe() {
        collect.setSelected(false);
        if (listener != null) {
            listener.remove();
            listener = null;
        }
        pending = null;
        fresh = false;
        lastFrame = 0;
    }

    private boolean matches(ConfigurationImage image) {
        return baseline == image || (baseline != null && image != null
            && Arrays.equals(baseline.getContent(), image.getContent()));
    }

    void refresh() {
        BinaryProtocol bp = context.getBinaryProtocol();
        IniFileModel model = context.iniFileState.getIniFileModel();
        ConfigurationImage image = context.getCurrentConfigurationImage();
        ConfigurationImage ram = context.isOfflineMode() || bp == null || bp.isClosed()
            ? null : bp.getControllerConfiguration();
        boolean ready = image != null && ram != null && Arrays.equals(image.getContent(), ram.getContent());
        if (!configured || bp != protocol || ini != model || !matches(image) || synced != ready) {
            configured = true;
            unsubscribe();
            protocol = bp;
            if (ini != model) {
                filterLimits.clear();
            }
            ini = model;
            synced = ready;
            baseline = image == null ? null : image.clone();
            configure();
        }
        if (session == null) {
            return;
        }
        if (listener == null) {
            subscribe();
        }
        if (!drainAnalysis() && (fresh || collect.isEnabled())
                && System.currentTimeMillis() - lastFrame > LiveChannelFeed.STALE_MILLIS) {
            fresh = false;
            collect.setSelected(false);
            collect.setEnabled(false);
            for (Filter check : checks) {
                check.update(Collections.emptyMap());
            }
            displaySnapshot();
            status.show("Waiting for live data", StatusChip.Tone.NEUTRAL);
        }
    }

    private boolean drainAnalysis() {
        if (session == null || pending == null) {
            return false;
        }
        Map<String, Double> frame = pending.drainTo(clock, session::add);
        if (frame == null) {
            return false;
        }
        fresh = true;
        lastFrame = System.currentTimeMillis();
        collect.setEnabled(true);
        for (Filter check : checks) {
            check.update(frame);
        }
        displaySnapshot();
        return true;
    }

    private void subscribe() {
        String[] names = session.channels().toArray(new String[0]);
        // Capture the queue, so an in-flight callback cannot reach a replacement tune or link.
        VeSampleQueue queue = new VeSampleQueue(names);
        pending = queue;
        SensorCentral sensors = SensorCentral.getInstance();
        listener = sensors.addListener(() -> {
            OutputChannelSnapshot snapshot = sensors.getCurrentSnapshot();
            queue.offer(snapshot == null ? 0 : snapshot.getSampledAtMillis(), System.nanoTime(),
                sensors.getOutputChannelMap());
        }, new SensorSubscription(names));
    }

    private void configure() {
        filters.removeAll();
        filterRow = 0;
        tables.removeAll();
        checks.clear();
        previews.clear();
        session = null;
        limits.bind(null);
        collect.setEnabled(false);
        status.show("Waiting for a tune", StatusChip.Tone.NEUTRAL);
        summary.setText("");
        if (ini == null || baseline == null) {
            return;
        }
        try {
            AutotuneSession analysis = new AutotuneSession(ini, baseline);
            if (synced) {
                session = analysis;
                clock = new VeSampleQueue.FrameClock();
                limits.bind(session);
            }
            for (AutotuneSession.Table table : analysis.snapshot().tables) {
                previews.add(new Preview(table));
            }
            addFilterHeader();
            Set<String> seen = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for (VeAnalyzeFilter filter : ini.getVeAnalyzeFilters()) {
                if (seen.add(filter.getName())) {
                    checks.add(new Filter(filter));
                }
            }
            if (!ini.getVeAnalyzeOptions().isEmpty()) {
                addFilterRow(bold("INI options"), new JLabel(String.join(", ", ini.getVeAnalyzeOptions())),
                    new JLabel(), new JLabel(), new JLabel());
            }
            status.show(synced ? "Waiting for live data" : "Connect and sync the working tune with ECU RAM",
                synced ? StatusChip.Tone.NEUTRAL : StatusChip.Tone.WARNING);
        } catch (RuntimeException ex) {
            session = null;
            limits.bind(null);
            previews.clear();
            tables.removeAll();
            status.show("VE analysis unavailable: " + ex.getMessage(), StatusChip.Tone.BAD);
        }
        revalidate();
        repaint();
    }

    private void displaySnapshot() {
        if (session == null) {
            return;
        }
        AutotuneSession.Result result = session.snapshot();
        int sampled = 0;
        int changed = 0;
        for (int i = 0; i < previews.size(); i++) {
            AutotuneSession.Table table = result.tables.get(i);
            previews.get(i).update(table);
            for (AutotuneSession.Cell cell : table.cells) {
                if (cell.proposal.seconds > 0) {
                    sampled++;
                }
                if (cell.proposal.newVe != cell.proposal.oldVe) {
                    changed++;
                }
            }
        }
        summary.setText(sampled + (sampled == 1 ? " cell" : " cells") + " with data · "
            + changed + (changed == 1 ? " proposed change" : " proposed changes"));
        updateStatus();
    }

    private void updateStatus() {
        int index = tables.getSelectedIndex();
        if (!fresh || index < 0 || index >= previews.size()) {
            return;
        }
        AutotuneSession.Table table = previews.get(index).tune;
        if (table.stopMessage != null) {
            status.show(table.stopMessage, StatusChip.Tone.BAD);
        } else if (!Double.isFinite(table.judgedTime)) {
            status.show("Waiting for delayed readings", StatusChip.Tone.NEUTRAL);
        } else if (table.rejection != null) {
            status.show(table.rejection.text, StatusChip.Tone.WARNING);
        } else if (collect.isSelected()) {
            status.show("Collecting", StatusChip.Tone.GOOD);
        } else {
            status.show("Ready", StatusChip.Tone.NEUTRAL);
        }
    }

    private JComponent createFiltersCard() {
        Color card = themed("Console.Card.background", Color.WHITE);
        filters.setBackground(card);
        JPanel holder = new JPanel(new BorderLayout());
        holder.setBackground(card);
        // rows stay at the top; the card's spare height stays empty below them
        holder.add(filters, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(holder);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setBackground(card);
        JLabel hint = new JLabel("A sample counts only when every filter passes");
        hint.setForeground(themed("Console.Tuning.mutedForeground", Color.GRAY));
        JPanel filterCard = new JPanel(new BorderLayout());
        filterCard.setBackground(card);
        filterCard.setBorder(BorderFactory.createLineBorder(themed("Console.Card.borderColor", Color.LIGHT_GRAY)));
        filterCard.add(ToolbarStrip.header("Sample filters", hint, null), BorderLayout.NORTH);
        filterCard.add(scroll);
        return filterCard;
    }

    private static final String[] FILTER_COLUMNS = {"Filter", "Reject when", "Limit", "Live value", "Status"};
    /** Share of spare width per column; the limit box keeps its own width. */
    private static final double[] FILTER_WEIGHTS = {0.24, 0.24, 0, 0.14, 0.38};

    private void addFilterHeader() {
        Color section = themed("Console.Card.sectionBackground", new Color(0xf7f8fa));
        JComponent[] cells = new JComponent[FILTER_COLUMNS.length];
        for (int i = 0; i < cells.length; i++) {
            JLabel label = new JLabel(FILTER_COLUMNS[i], i == 3 ? SwingConstants.RIGHT : SwingConstants.LEFT);
            label.setForeground(themed("Console.Tuning.mutedForeground", Color.GRAY));
            label.setFont(label.getFont().deriveFont(Font.BOLD));
            label.setOpaque(true);
            label.setBackground(section);
            cells[i] = label;
        }
        addFilterRow(cells);
    }

    /** One row of the filter table: padded cells with a line under the row. */
    private void addFilterRow(JComponent... cells) {
        Color line = themed("Console.Card.borderColor", Color.LIGHT_GRAY);
        for (int column = 0; column < cells.length; column++) {
            JComponent cell = cells[column];
            JPanel box = new JPanel(new BorderLayout());
            box.setOpaque(cell.isOpaque());
            box.setBackground(cell.getBackground());
            box.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, line),
                BorderFactory.createEmptyBorder(filterRow == 0 ? 6 : 8, 12, filterRow == 0 ? 6 : 8, 12)));
            box.add(cell, column == 2 || column == 4 ? BorderLayout.WEST : BorderLayout.CENTER);
            GridBagConstraints c = new GridBagConstraints();
            c.gridx = column;
            c.gridy = filterRow;
            c.weightx = FILTER_WEIGHTS[column];
            c.fill = GridBagConstraints.BOTH;
            filters.add(box, c);
        }
        filterRow++;
    }

    private static JLabel bold(String text) {
        JLabel label = new JLabel(text);
        label.setFont(label.getFont().deriveFont(Font.BOLD));
        return label;
    }

    private static JLabel muted(String text) {
        JLabel label = new JLabel(text);
        label.setForeground(themed("Console.Tuning.mutedForeground", Color.GRAY));
        return label;
    }

    private final class Filter {
        final VeAnalyzeFilter rule;
        final JLabel value = new JLabel("—", SwingConstants.RIGHT);
        final StatusChip state = new StatusChip();
        final JSpinner limit;

        Filter(VeAnalyzeFilter rule) {
            this.rule = rule;
            if (rule.isStandard()) {
                boolean custom = rule.getName().equalsIgnoreCase("std_Custom");
                state.show(custom ? "Unconfigured" : "Unsupported, blocked", custom ? StatusChip.Tone.NEUTRAL : StatusChip.Tone.WARNING);
                value.setForeground(themed("Console.Tuning.mutedForeground", Color.GRAY));
                addFilterRow(bold(rule.getName()), muted("—"), muted("—"), value, state);
                limit = null;
                return;
            }
            JLabel condition = new JLabel(rule.getOutputChannel() + " " + rule.getOperator());
            condition.setFont(new Font(Font.MONOSPACED, Font.PLAIN, condition.getFont().getSize()));
            condition.setForeground(themed("Console.Calibration.axisForeground", Color.DARK_GRAY));
            double threshold = filterLimits.getOrDefault(rule.getName(), rule.getDefaultValue());
            limit = new JSpinner(new SpinnerNumberModel(threshold, -Double.MAX_VALUE, Double.MAX_VALUE, 1.0));
            limit.setEnabled(session != null && rule.isUserAdjustable());
            sync();
            limit.getAccessibleContext().setAccessibleName(rule.getDisplayName());
            limit.addChangeListener(e -> {
                drainAnalysis();
                sync();
            });
            limit.setPreferredSize(new Dimension(110, limit.getPreferredSize().height));
            state.show("No data", StatusChip.Tone.NEUTRAL);
            addFilterRow(bold(rule.getDisplayName()), condition, limit, value, state);
        }

        void sync() {
            if (session != null && limit != null && rule.isUserAdjustable()) {
                double threshold = ((Number) limit.getValue()).doubleValue();
                if (!Double.isFinite(threshold)) {
                    limit.setValue(filterLimits.getOrDefault(rule.getName(), rule.getDefaultValue()));
                    return;
                }
                session.setFilterLimit(rule.getName(), threshold);
                filterLimits.put(rule.getName(), threshold);
            }
        }

        void update(Map<String, Double> frame) {
            if (limit == null) {
                return;
            }
            double reading = frame.getOrDefault(rule.getOutputChannel(), Double.NaN);
            boolean pass = AutotuneSession.passes(rule, reading, ((Number) limit.getValue()).doubleValue());
            if (Double.isFinite(reading)) {
                value.setText(String.format(Locale.ROOT, "%.2f", reading));
                state.show(pass ? "Pass" : "Blocked", pass ? StatusChip.Tone.GOOD : StatusChip.Tone.WARNING);
            } else {
                value.setText("—");
                state.show("No data", StatusChip.Tone.NEUTRAL);
            }
        }
    }

    /**
     * One VE table as Tuning-style tiles [tag:console_theme]: axis values on the axis colours, cells with enough
     * samples on the increase or decrease colour of their change, cells still collecting on the section colour,
     * each with its sample count, and the cell the engine is in outlined in the selection colour.
     */
    private final class Preview extends AbstractTableModel {
        AutotuneSession.Table tune;
        final JLabel readings = new JLabel();
        final JTable grid;

        Preview(AutotuneSession.Table tune) {
            this.tune = tune;
            // created after tune is set: JTable asks the model for its columns straight away
            grid = new JTable(this);
            Color card = themed("Console.Card.background", Color.WHITE);
            JPanel panel = new JPanel(new BorderLayout());
            panel.setBackground(card);

            JPanel top = new JPanel(new BorderLayout(16, 0));
            top.setOpaque(false);
            top.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
            top.add(readings, BorderLayout.WEST);
            top.add(legend(), BorderLayout.EAST);
            panel.add(top, BorderLayout.NORTH);

            grid.setCellSelectionEnabled(false);
            grid.setRowSelectionAllowed(false);
            grid.setFocusable(false);
            grid.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
            grid.setRowHeight(24);
            grid.setShowGrid(false);
            grid.setIntercellSpacing(new Dimension(CELL_GAP, CELL_GAP));
            grid.setBackground(card);
            grid.getTableHeader().setReorderingAllowed(false);
            // the header's empty width right of the last column stays the card colour
            grid.getTableHeader().setBackground(card);
            grid.getTableHeader().setDefaultRenderer(new AxisRenderer());
            grid.setDefaultRenderer(Object.class, new CellRenderer());
            for (int column = 0; column < grid.getColumnCount(); column++) {
                grid.getColumnModel().getColumn(column).setPreferredWidth(column == 0 ? 84 : 68);
            }
            JScrollPane scroll = new JScrollPane(grid);
            scroll.setBorder(BorderFactory.createEmptyBorder(0, 12, 12, 12));
            scroll.getViewport().setBackground(card);
            panel.add(scroll);
            tables.addTab(tune.title, panel);
            update(tune);
        }

        void update(AutotuneSession.Table next) {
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
            readings.setToolTipText(tune.rejectedSeconds.isEmpty() ? null : reasons.append("</html>").toString());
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

            @Override
            public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                           boolean focus, int row, int column) {
                super.getTableCellRendererComponent(table, value, false, false, row, column);
                int y = getRowCount() - 1 - row;
                int x = table.convertColumnIndexToModel(column) - 1;
                if (x < 0) {
                    count = 0;
                    setToolTipText(null);
                    styleAxis(this, table, SwingConstants.LEFT);
                    setBorder(BorderFactory.createEmptyBorder(0, CELL_TEXT_PADDING, 0, CELL_TEXT_PADDING));
                    return this;
                }
                AutotuneSession.Cell cell = tune.cell(y, x);
                count = cell.hits;
                CellProposal proposal = cell.proposal;
                double original = proposal.oldVe;
                double proposed = proposal.newVe;
                setToolTipText(String.format(Locale.ROOT,
                    "<html>VE %.2f → %.2f (%+.2f%%)<br>%s<br>%d hits · %.2f s · weight %.2f<br>Spread %s</html>",
                    original, proposed, proposal.offeredPercent, proposal.status.name().replace('_', ' '),
                    count, proposal.seconds, proposal.weight, reading(proposal.spread)));
                setHorizontalAlignment(SwingConstants.LEFT);
                Color background;
                if (proposed != original) {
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
                setBorder(live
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
            return String.format(Locale.ROOT, "%.1f", tune.cell(y, x).proposal.newVe);
        }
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

    /** Richer / Leaner / Data, unchanged / Engine is here. */
    private static JComponent legend() {
        JPanel legend = new JPanel(new FlowLayout(FlowLayout.RIGHT, 14, 0));
        legend.setOpaque(false);
        Color card = themed("Console.Card.background", Color.WHITE);
        legend.add(swatch("Richer VE", CalibrationColorPalette.change(1, 0), null));
        legend.add(swatch("Leaner VE", CalibrationColorPalette.change(-1, 0), null));
        legend.add(swatch("Data, unchanged", themed("Console.Card.sectionBackground", card),
            themed("Console.Card.borderColor", Color.LIGHT_GRAY)));
        legend.add(swatch("Engine is here", card, CalibrationColorPalette.selection()));
        return legend;
    }

    private static JLabel swatch(String text, Color fill, Color edge) {
        JLabel label = new JLabel(text, new Icon() {
            @Override
            public void paintIcon(Component c, Graphics g, int x, int y) {
                Graphics2D g2 = (Graphics2D) g.create();
                try {
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g2.setColor(fill);
                    g2.fillRoundRect(x, y, 12, 12, 4, 4);
                    if (edge != null) {
                        g2.setColor(edge);
                        g2.setStroke(new BasicStroke(edge.equals(CalibrationColorPalette.selection()) ? 2f : 1f));
                        g2.drawRoundRect(x + 1, y + 1, 10, 10, 4, 4);
                    }
                } finally {
                    g2.dispose();
                }
            }

            @Override
            public int getIconWidth() {
                return 12;
            }

            @Override
            public int getIconHeight() {
                return 12;
            }
        }, SwingConstants.LEFT);
        label.setIconTextGap(6);
        label.setForeground(themed("Console.Tuning.mutedForeground", Color.GRAY));
        return label;
    }

    private static Color themed(String key, Color fallback) {
        Color color = UIManager.getColor(key);
        return color != null ? color : fallback;
    }
}
