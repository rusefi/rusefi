package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.VeAnalyzeFilter;
import com.opensr5.ini.VeAnalyzeMap;
import com.rusefi.autotune.AutotuneSession;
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

/**
 * Displays live filter results and a correction preview for each active VE table.
 * While the tab is visible, it reads fresh ECU samples and updates all tables together.
 * Hiding the tab pauses collection. Changing the tune discards the previous samples.
 * Confirmed corrections go through Tuning as one undoable edit.
 * <p>
 * The toolbar [tag:console_theme] holds Start/Pause, Reset and Apply all tables; on the right a status chip and
 * how many cells have samples and how many have enough to change.
 */
public final class VeAutotunePane extends JPanel {
    private final UIContext context;
    final StatusChip status = new StatusChip();
    final JLabel summary = new JLabel();
    final JToggleButton collect = new JToggleButton("Start", CommandIcon.PLAY);
    final JButton apply = new JButton("Apply all tables");
    final VeLimitsPanel limits = new VeLimitsPanel(this::drainAnalysis, this::updateSummary);
    private final JPanel filters = new JPanel(new GridBagLayout());
    private int filterRow;
    final JTabbedPane tables = new JTabbedPane();
    private final List<Filter> checks = new ArrayList<>();
    private final List<Preview> previews = new ArrayList<>();
    private final Set<String> channels = new LinkedHashSet<>();
    private final javax.swing.Timer timer = new javax.swing.Timer(100, e -> refresh());
    private SensorCentral.ResponseListenerToken listener;
    // The delayed engine collects in parallel. Only the original preview supplies Apply.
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
        tableCard.add(tables);
        JTabbedPane settings = new JTabbedPane();
        settings.addTab("Sample filters", createFiltersCard());
        settings.addTab("Preview limits", new JScrollPane(limits));
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, tableCard, settings);
        split.setBorder(BorderFactory.createEmptyBorder());
        split.setResizeWeight(0.7);
        split.setDividerLocation(360);
        page.add(split);
        JLabel footer = new JLabel("At least " + VeAutotune.MIN_SAMPLES + " samples per cell, at most ±5% change per pass. "
            + "Apply all tables writes through Tuning using its RAM write setting, as one edit that Undo in Tuning takes back.");
        footer.setForeground(themed("Console.Tuning.mutedForeground", Color.GRAY));
        page.add(footer, BorderLayout.SOUTH);
        add(page);
        collect.addItemListener(e -> {
            if (pending != null) {
                pending.setCollecting(collect.isSelected());
            }
            collect.setText(collect.isSelected() ? "Pause" : "Start");
            collect.setIcon(collect.isSelected() ? CommandIcon.PAUSE : CommandIcon.PLAY);
            updateApply();
        });
        reset.addActionListener(e -> resetSession());
        apply.addActionListener(e -> applyChanges());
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

    /** Start/Pause, Reset and Apply on the left, status chip and sample counts on the right, like Knock Analyzer's toolbar. */
    private JComponent createToolbar(JButton reset) {
        // light accent tint while collecting, instead of the toolbar's grey selected fill
        collect.putClientProperty(com.formdev.flatlaf.FlatClientProperties.STYLE,
            "toolbar.selectedBackground: $Console.Status.accent.background");
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, JoinedButtons.ROW_GAP, 0));
        left.setOpaque(false);
        left.add(new JoinedButtons(collect));
        left.add(new JoinedButtons(reset));
        left.add(Box.createHorizontalStrut(JoinedButtons.ROW_GAP));
        left.add(new JoinedButtons(apply));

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
        lastFrame = 0;
    }

    private boolean matches(ConfigurationImage image) {
        return baseline != null && image != null && Arrays.equals(baseline.getContent(), image.getContent());
    }

    void refresh() {
        BinaryProtocol bp = context.getBinaryProtocol();
        IniFileModel model = context.iniFileState.getIniFileModel();
        ConfigurationImage image = context.getCurrentConfigurationImage();
        if (bp != protocol || ini != model || !matches(image)) {
            unsubscribe();
            session = null;
            limits.bind(null);
            protocol = bp;
            ini = model;
            baseline = image == null ? null : image.clone();
            configure();
        }
        if (previews.isEmpty()) {
            return;
        }
        if (context.isOfflineMode() || bp == null || bp.isClosed() || !matches(bp.getControllerConfiguration())) {
            unsubscribe();
            session = null;
            limits.bind(null);
            showFrame(Collections.emptyMap());
            status.show("Connect and sync the working tune with ECU RAM", StatusChip.Tone.WARNING);
            return;
        }
        if (listener == null) {
            subscribe();
        }
        Map<String, Double> frame = pending.drainTo(clock, (time, values, collecting) -> {
            if (session != null) {
                session.add(time, values, collecting);
            }
        });
        if (frame != null) {
            lastFrame = System.currentTimeMillis();
            showFrame(frame);
        } else if (System.currentTimeMillis() - lastFrame > LiveChannelFeed.STALE_MILLIS) {
            showFrame(Collections.emptyMap());
        }
    }

    private void drainAnalysis() {
        if (session != null && pending != null) {
            pending.drainTo(clock, session::add);
        }
    }

    private void subscribe() {
        if (session == null) {
            clock = new VeSampleQueue.FrameClock();
            try {
                session = new AutotuneSession(ini, baseline);
                limits.bind(session);
                for (Filter check : checks) {
                    check.sync();
                }
            } catch (IllegalArgumentException unsupported) {
                // Older firmware may still support the existing preview.
                com.devexperts.logging.Logging.getLogging(VeAutotunePane.class)
                    .warn("Delayed VE analysis unavailable", unsupported);
            }
        }
        Set<String> requested = new LinkedHashSet<>(channels);
        if (session != null) {
            requested.addAll(session.channels());
        }
        String[] names = requested.toArray(new String[0]);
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
        channels.clear();
        collect.setEnabled(false);
        apply.setEnabled(false);
        status.show("Waiting for a tune", StatusChip.Tone.NEUTRAL);
        summary.setText("");
        if (ini == null || baseline == null) {
            return;
        }
        try {
            Set<String> seen = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for (VeAnalyzeMap map : ini.getVeAnalyzeMaps()) {
                if (Boolean.TRUE.equals(ExpressionEvaluator.evaluateBooleanExpression(map.getActiveCondition(), ini, baseline))
                        && seen.add(map.getTableName())) {
                    VeAutotune tune = new VeAutotune(ini, baseline, map);
                    tune.channels(channels);
                    previews.add(new Preview(tune));
                }
            }
            if (previews.isEmpty()) {
                status.show("No active VE analysis maps in this tune", StatusChip.Tone.WARNING);
                return;
            }
            addFilterHeader();
            seen.clear();
            for (VeAnalyzeFilter filter : ini.getVeAnalyzeFilters()) {
                if (seen.add(filter.getName())) {
                    checks.add(new Filter(filter));
                }
            }
            if (!ini.getVeAnalyzeOptions().isEmpty()) {
                addFilterRow(bold("INI options"), new JLabel(String.join(", ", ini.getVeAnalyzeOptions())),
                    new JLabel(), new JLabel(), new JLabel());
            }
        } catch (RuntimeException ex) {
            previews.clear();
            tables.removeAll();
            status.show("VE analysis unavailable: " + ex.getMessage(), StatusChip.Tone.BAD);
        }
        revalidate();
        repaint();
    }

    void showFrame(Map<String, Double> frame) {
        boolean pass = !frame.isEmpty();
        for (Filter check : checks) {
            pass &= check.update(frame);
        }
        boolean valid = false;
        for (Preview preview : previews) {
            valid |= preview.update(frame, pass && collect.isSelected());
        }
        if (frame.isEmpty()) {
            collect.setSelected(false);
        }
        collect.setEnabled(!frame.isEmpty());
        if (frame.isEmpty()) {
            status.show("Waiting for live data", StatusChip.Tone.NEUTRAL);
        } else if (!pass) {
            status.show("Filtered", StatusChip.Tone.WARNING);
        } else if (!valid) {
            status.show("Invalid readings", StatusChip.Tone.BAD);
        } else if (collect.isSelected()) {
            status.show("Collecting", StatusChip.Tone.GOOD);
        } else {
            status.show("Ready", StatusChip.Tone.NEUTRAL);
        }
        updateSummary();
        updateApply();
    }

    /** "13 cells with samples · 8 ready" across all listed tables; "ready" cells have enough samples to change. */
    private void updateSummary() {
        int sampled = 0;
        int ready = 0;
        for (Preview preview : previews) {
            for (int[] row : preview.tune.hits) {
                for (int count : row) {
                    sampled += count > 0 ? 1 : 0;
                    ready += count >= VeAutotune.MIN_SAMPLES ? 1 : 0;
                }
            }
        }
        summary.setText(String.format(Locale.ROOT, "%d %s with samples · %d ready", sampled, sampled == 1 ? "cell" : "cells", ready));
    }

    private void updateApply() {
        apply.setEnabled(collect.isEnabled() && !collect.isSelected() && previews.stream().anyMatch(p -> p.tune.ready));
    }

    private void applyChanges() {
        ConfigurationImage reviewed = baseline;
        if (JOptionPane.showConfirmDialog(this, "Apply proposed VE changes to all listed tables?\n"
                + "Automatic RAM writes may update the running ECU.", "VE Autotune", JOptionPane.OK_CANCEL_OPTION)
                != JOptionPane.OK_OPTION) {
            return;
        }
        if (baseline != reviewed || !apply.isEnabled() || protocol != context.getBinaryProtocol() || !matches(protocol.getControllerConfiguration())
                || !matches(context.getCurrentConfigurationImage())) {
            return;
        }
        if (context.applyTuneEdit(image -> previews.forEach(p -> p.tune.apply(image)))) {
            resetSession();
        } else {
            JOptionPane.showMessageDialog(this, "Tuning is unavailable for edits.");
        }
    }

    /** "Sample filters" header over the filter rows, on a card like the VE tables. */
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
            channels.add(rule.getOutputChannel());
            JLabel condition = new JLabel(rule.getOutputChannel() + " " + rule.getOperator());
            condition.setFont(new Font(Font.MONOSPACED, Font.PLAIN, condition.getFont().getSize()));
            condition.setForeground(themed("Console.Calibration.axisForeground", Color.DARK_GRAY));
            limit = new JSpinner(new SpinnerNumberModel(rule.getDefaultValue(), null, null, 1.0));
            limit.setEnabled(rule.isUserAdjustable());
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
                session.setFilterLimit(rule.getName(), ((Number) limit.getValue()).doubleValue());
            }
        }

        boolean update(Map<String, Double> frame) {
            if (limit == null) {
                return rule.getName().equalsIgnoreCase("std_Custom");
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
            return pass;
        }
    }

    /**
     * One VE table as Tuning-style tiles [tag:console_theme]: axis values on the axis colours, cells with enough
     * samples on the increase or decrease colour of their change, cells still collecting on the section colour,
     * each with its sample count, and the cell the engine is in outlined in the selection colour.
     */
    private final class Preview extends AbstractTableModel {
        final VeAutotune tune;
        final JLabel readings = new JLabel();
        final JTable grid;

        Preview(VeAutotune tune) {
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
            tables.addTab(tune.ve.title, panel);
        }

        boolean update(Map<String, Double> frame, boolean collect) {
            int liveRow = tune.liveRow;
            int liveCol = tune.liveCol;
            boolean valid = tune.sample(frame, collect);
            readings.setText(frame.isEmpty()
                ? "Waiting for " + tune.map.getLambdaChannel() + " and " + tune.map.getEgoCorrectionChannel()
                : readingsHtml(valid));
            if (valid && collect) {
                fireTableDataChanged();
            } else if (liveRow != tune.liveRow || liveCol != tune.liveCol) {
                grid.repaint();
            }
            return valid;
        }

        /** "afr1 0.962   Target (lambdaTbl) 0.950   EGO 100.0%": muted names, bold values. */
        private String readingsHtml(boolean valid) {
            String muted = hex(themed("Console.Tuning.mutedForeground", Color.GRAY));
            String name = "<font color='" + muted + "'>%s</font>&nbsp;<b>%s</b>";
            String text = String.format(Locale.ROOT, name, tune.map.getLambdaChannel(), String.format(Locale.ROOT, "%.3f", tune.measured))
                + "&nbsp;&nbsp;&nbsp;&nbsp;" + String.format(Locale.ROOT, name, "Target (" + tune.map.getLambdaTargetTableName() + ")", String.format(Locale.ROOT, "%.3f", tune.desired))
                + "&nbsp;&nbsp;&nbsp;&nbsp;" + String.format(Locale.ROOT, name, "EGO", String.format(Locale.ROOT, "%.1f%%", tune.ego));
            if (!valid) {
                text += "&nbsp;&nbsp;&nbsp;&nbsp;<font color='" + hex(themed("Console.Status.pending.foreground", Color.ORANGE)) + "'>No valid sample</font>";
            }
            return "<html>" + text + "</html>";
        }

        /** Header row: the RPM axis on the axis colours, like Tuning tables. */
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
                count = tune.hits[y][x];
                double original = tune.ve.values[y][x];
                double proposed = tune.proposal(y, x);
                setToolTipText(String.format(Locale.ROOT, "Original %.2f → Proposed %.2f, %d %s", original, proposed,
                    count, count == 1 ? "sample" : "samples"));
                setHorizontalAlignment(SwingConstants.LEFT);
                Color background;
                if (count >= VeAutotune.MIN_SAMPLES) {
                    background = CalibrationColorPalette.change(proposed - original, 0);
                    setForeground(CalibrationColorPalette.foreground(background));
                    setFont(table.getFont().deriveFont(Font.BOLD));
                } else {
                    background = count > 0 ? themed("Console.Card.sectionBackground", new Color(0xf7f8fa)) : table.getBackground();
                    setForeground(table.getForeground());
                    setFont(table.getFont());
                }
                setBackground(background);
                boolean live = y == tune.liveRow && x == tune.liveCol;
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
            return tune.ve.y.length;
        }

        public int getColumnCount() {
            return tune.ve.x.length + 1;
        }

        public String getColumnName(int column) {
            return column == 0 ? "Load / RPM" : String.format(Locale.ROOT, "%.0f", tune.ve.x[column - 1]);
        }

        public Object getValueAt(int row, int column) {
            int y = getRowCount() - 1 - row;
            if (column == 0) {
                return String.format(Locale.ROOT, "%.1f", tune.ve.y[y]);
            }
            int x = column - 1;
            return String.format(Locale.ROOT, "%.1f", tune.proposal(y, x));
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

    /** Richer / Leaner / Under 10 samples / Engine is here. */
    private static JComponent legend() {
        JPanel legend = new JPanel(new FlowLayout(FlowLayout.RIGHT, 14, 0));
        legend.setOpaque(false);
        Color card = themed("Console.Card.background", Color.WHITE);
        legend.add(swatch("Richer VE", CalibrationColorPalette.change(1, 0), null));
        legend.add(swatch("Leaner VE", CalibrationColorPalette.change(-1, 0), null));
        legend.add(swatch("Under " + VeAutotune.MIN_SAMPLES + " samples", themed("Console.Card.sectionBackground", card),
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

    private static String hex(Color color) {
        return String.format("#%02x%02x%02x", color.getRed(), color.getGreen(), color.getBlue());
    }
}
