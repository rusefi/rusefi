package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.VeAnalyzeFilter;
import com.opensr5.ini.VeAnalyzeMap;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.core.SensorCentral;
import com.rusefi.core.SensorSubscription;
import com.rusefi.ui.UIContext;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.util.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Displays live filter results and a correction preview for each active VE table.
 * While the tab is visible, it reads fresh ECU samples and updates all tables together.
 * Hiding the tab pauses collection. Changing the tune discards the previous samples.
 * Confirmed corrections go through Tuning as one undoable edit.
 */
public final class VeAutotunePane extends JPanel {
    private final UIContext context;
    final JLabel status = new JLabel();
    final JToggleButton collect = new JToggleButton("Start");
    final JButton apply = new JButton("Apply all tables");
    private final JPanel filters = new JPanel(new GridLayout(0, 4, 12, 3));
    final JTabbedPane tables = new JTabbedPane();
    private final List<Filter> checks = new ArrayList<>();
    private final List<Preview> previews = new ArrayList<>();
    private final Set<String> channels = new LinkedHashSet<>();
    private final javax.swing.Timer timer = new javax.swing.Timer(100, e -> refresh());
    private SensorCentral.ResponseListenerToken listener;
    private AtomicReference<Map<String, Double>> pending;
    private long lastFrame;
    private ConfigurationImage baseline;
    private BinaryProtocol protocol;
    private IniFileModel ini;

    public VeAutotunePane(UIContext context) {
        super(new BorderLayout(8, 8));
        this.context = context;
        setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEADING));
        controls.add(collect);
        JButton reset = new JButton("Reset");
        controls.add(reset);
        controls.add(apply);
        controls.add(status);
        add(controls, BorderLayout.NORTH);
        filters.setBorder(BorderFactory.createTitledBorder("Sample filters"));
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, tables, new JScrollPane(filters));
        split.setResizeWeight(0.7);
        split.setDividerLocation(360);
        add(split);
        add(new JLabel("Cells show proposed VE (samples). Minimum 10 samples, ±5% per pass. Apply uses Tuning write settings."), BorderLayout.SOUTH);
        collect.addItemListener(e -> {
            collect.setText(collect.isSelected() ? "Pause" : "Start");
            updateApply();
        });
        reset.addActionListener(e -> {
            baseline = null;
            refresh();
        });
        apply.addActionListener(e -> applyChanges());
        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) {
                if (isShowing()) {
                    refresh();
                    timer.start();
                } else {
                    timer.stop();
                    unsubscribe();
                }
            }
        });
    }

    private void unsubscribe() {
        collect.setSelected(false);
        if (listener != null) {
            listener.remove();
            listener = null;
        }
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
            showFrame(Collections.emptyMap());
            status.setText("Connect and sync the working tune with ECU RAM");
            return;
        }
        if (listener == null) {
            // Copy only this poll's resolved values on the connection thread. Missing channels
            // must never fall back to cached readings from an earlier frame or connection.
            AtomicReference<Map<String, Double>> queue = new AtomicReference<>();
            pending = queue;
            String[] names = channels.toArray(new String[0]);
            SensorCentral sensors = SensorCentral.getInstance();
            listener = sensors.addListener(() -> {
                Map<String, Double> frame = new HashMap<>();
                for (String name : names) {
                    frame.put(name, sensors.getOutputChannelMap().getOrDefault(name, Double.NaN));
                }
                queue.set(frame);
            }, new SensorSubscription(names));
        }
        Map<String, Double> frame = pending.getAndSet(null);
        if (frame != null) {
            lastFrame = System.currentTimeMillis();
            showFrame(frame);
        } else if (System.currentTimeMillis() - lastFrame > LiveChannelFeed.STALE_MILLIS) {
            showFrame(Collections.emptyMap());
        }
    }

    private void configure() {
        filters.removeAll();
        tables.removeAll();
        checks.clear();
        previews.clear();
        channels.clear();
        collect.setEnabled(false);
        apply.setEnabled(false);
        status.setText("Waiting for a tune");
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
                status.setText("No active VE analysis maps in this tune");
                return;
            }
            for (String label : new String[]{"Filter", "Reject when", "Limit", "Live status"}) {
                filters.add(new JLabel(label));
            }
            seen.clear();
            for (VeAnalyzeFilter filter : ini.getVeAnalyzeFilters()) {
                if (seen.add(filter.getName())) {
                    checks.add(new Filter(filter));
                }
            }
            if (!ini.getVeAnalyzeOptions().isEmpty()) {
                filters.add(new JLabel("INI options"));
                filters.add(new JLabel(String.join(", ", ini.getVeAnalyzeOptions())));
            }
        } catch (RuntimeException ex) {
            previews.clear();
            tables.removeAll();
            status.setText("VE analysis unavailable — " + ex.getMessage());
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
        status.setText(frame.isEmpty() ? "Waiting for live data" : !pass ? "Filtered" : !valid ? "Invalid readings"
            : collect.isSelected() ? "Collecting" : "Ready");
        updateApply();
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
            baseline = null;
            refresh();
        } else {
            JOptionPane.showMessageDialog(this, "Tuning is unavailable for edits.");
        }
    }

    private final class Filter {
        final VeAnalyzeFilter rule;
        final JLabel state = new JLabel();
        final JSpinner limit;

        Filter(VeAnalyzeFilter rule) {
            this.rule = rule;
            if (rule.isStandard()) {
                filters.add(new JLabel(rule.getName()));
                filters.add(new JLabel());
                filters.add(new JLabel());
                filters.add(new JLabel(rule.getName().equalsIgnoreCase("std_Custom")
                    ? "Unconfigured" : "Unsupported — blocked"));
                limit = null;
                return;
            }
            channels.add(rule.getOutputChannel());
            filters.add(new JLabel(rule.getDisplayName()));
            filters.add(new JLabel(rule.getOutputChannel() + " " + rule.getOperator()));
            limit = new JSpinner(new SpinnerNumberModel(rule.getDefaultValue(), null, null, 1.0));
            limit.setEnabled(rule.isUserAdjustable());
            filters.add(limit);
            filters.add(state);
        }

        boolean update(Map<String, Double> frame) {
            if (limit == null) {
                return rule.getName().equalsIgnoreCase("std_Custom");
            }
            double value = frame.getOrDefault(rule.getOutputChannel(), Double.NaN);
            boolean pass = VeAutotune.passes(rule, value, ((Number) limit.getValue()).doubleValue());
            state.setText(Double.isFinite(value) ? String.format(Locale.ROOT, "%.2f   %s", value, pass ? "Pass" : "Blocked") : "No data");
            return pass;
        }
    }

    private final class Preview extends AbstractTableModel {
        final VeAutotune tune;
        final JLabel readings = new JLabel();

        Preview(VeAutotune tune) {
            this.tune = tune;
            JPanel panel = new JPanel(new BorderLayout(4, 4));
            panel.add(readings, BorderLayout.NORTH);
            JTable grid = new JTable(this);
            grid.setCellSelectionEnabled(false);
            grid.setRowSelectionAllowed(false);
            grid.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
            grid.setRowHeight(22);
            grid.setDefaultRenderer(Object.class, new javax.swing.table.DefaultTableCellRenderer() {
                @Override
                public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                               boolean focus, int row, int column) {
                    super.getTableCellRendererComponent(table, value, selected, focus, row, column);
                    int y = getRowCount() - 1 - row;
                    int x = table.convertColumnIndexToModel(column) - 1;
                    setToolTipText(x < 0 ? null : String.format(Locale.ROOT, "Original %.2f → Proposed %.2f",
                        tune.ve.values[y][x], tune.proposal(y, x)));
                    if (!selected) {
                        boolean enough = x >= 0 && tune.hits[y][x] >= VeAutotune.MIN_SAMPLES;
                        setBackground(enough ? table.getSelectionBackground() : table.getBackground());
                        setForeground(enough ? table.getSelectionForeground() : table.getForeground());
                    }
                    return this;
                }
            });
            panel.add(new JScrollPane(grid));
            tables.addTab(tune.ve.title, panel);
        }

        boolean update(Map<String, Double> frame, boolean collect) {
            boolean valid = tune.sample(frame, collect);
            readings.setText(frame.isEmpty() ? "Waiting for " + tune.map.getLambdaChannel() + " and " + tune.map.getEgoCorrectionChannel() : String.format(Locale.ROOT, "%s  %.3f     Target (%s)  %.3f     EGO  %.1f%%     %s",
                tune.map.getLambdaChannel(), tune.measured, tune.map.getLambdaTargetTableName(), tune.desired,
                tune.ego, valid ? "" : "No valid sample"));
            if (valid && collect) {
                fireTableDataChanged();
            }
            return valid;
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
            int count = tune.hits[y][x];
            return String.format(Locale.ROOT, "%.1f", tune.proposal(y, x)) + (count == 0 ? "" : " (" + count + ")");
        }
    }
}
