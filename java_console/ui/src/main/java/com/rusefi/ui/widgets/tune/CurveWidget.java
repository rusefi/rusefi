package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.AxisModel;
import com.opensr5.ini.CurveModel;
import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.TsStringFunction;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.ini.field.IniField;
import com.opensr5.ini.field.PcVariableArrayIniField;
import com.rusefi.config.Field;
import com.rusefi.ui.util.WrapLayout;
import com.rusefi.ui.widgets.JoinedButtons;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.KeyEvent;
import java.awt.geom.AffineTransform;
import java.util.Arrays;
import java.util.Locale;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.EventObject;
import java.util.function.Supplier;

/**
 * curve panel consists of two parts
 *
 * on the left we have black canvas representing an X by Y table, with a grid of step steps per AxisModel
 * y axis is displayed in descending order
 * grid scale is displayed as red text labels showing from min to max according to AxisModel
 *
 * actual values are charged with green dots and a bright orange line connecting the value dots. User can drag and drop
 * by green dots, the line should render as per dot movement. it should not be possible to move dot too far left part neighboring line
 * or too far right, enforcing X-coordinate to stay in order
 *
 * on the right we need a vertical jtable showing axis values, with X-asix as first column and Y-asix as second column.
 * table cells should follow the gradient effect as in the TrimsTab
 */
public class CurveWidget {
    private final JPanel content = new JPanel(new BorderLayout());
    private final CurveCanvas canvas = new CurveCanvas();
    private final JTable table = new JTable() {
        /**
         * Typing still replaces a cell value (JTable autoStartsEdit), but not with a Δ key: its key
         * press would open the editor before the typed character applies Δ ([tag:delta_keys_no_cell_edit]).
         */
        @Override
        protected boolean processKeyBinding(KeyStroke stroke, KeyEvent event, int condition, boolean pressed) {
            if (condition == WHEN_ANCESTOR_OF_FOCUSED_COMPONENT && event != null
                && event.getID() == KeyEvent.KEY_PRESSED && !isEditing()
                && (DeltaControls.isDeltaKey(event.getKeyChar())
                    // [tag:tune_undo_keys] [tag:ram_write_mode] reaches the tune's Undo / Redo / Write, not an editor
                    || TuningToolbarWidget.isTuneToolbarKey(event))) {
                return false;
            }
            return super.processKeyBinding(stroke, event, condition, pressed);
        }
    };
    /** Live value of the X axis channel, from {@code xBins = bins, channel} (issue #10670). */
    private final LiveChannelFeed live = new LiveChannelFeed(canvas, () -> {
        canvas.repaint();
        table.repaint();
    });

    private CurveModel curveModel;
    private AxisModel xAxis;
    private AxisModel yAxis;
    private AxisModel configuredXAxis;
    private AxisModel configuredYAxis;
    private double xMin;
    private double xMax;
    private double yMin;
    private double yMax;
    private Double[] xValues;
    private Double[] yValues;
    private String xUnits;
    private String yUnits;
    private String xLabel;
    private String yLabel;
    private String curveTitle;
    private boolean titleShown = true;
    private final boolean readOnly;
    private int xDigits;
    private int yDigits;
    private ConfigurationImage imageTarget;
    private CurveBins xBins;
    private boolean xBinsFixed;
    private CurveBins yBins;
    private Runnable onEdit;
    /** [tag:unburned_marks] The last burned tune; null marks nothing. */
    private Supplier<ConfigurationImage> burnedImage = () -> null;
    /** [tag:ram_write_mode] What ECU RAM holds in Manual write mode; null marks nothing. */
    private Supplier<ConfigurationImage> ramImage = () -> null;
    private Supplier<UnburnedWording> unburnedWording = () -> UnburnedWording.BURNED;
    private final JLabel unburnedCountLabel = UnburnedCellMark.createCountLabel();
    /** Plots the whole range the values may take, from the field limits, instead of the INI's suggested range. */
    private final JToggleButton fitToLimitsButton = new JToggleButton("Fit to limits");
    /** The row above the plot: Δ and its operators, then the toggle; hidden for read-only curves. */
    private final JPanel toolbar = new JPanel() {
        @Override
        public Dimension getMinimumSize() {
            // A narrow curve lays out at minimum sizes: the toolbar still needs every wrapped line.
            Dimension preferred = getPreferredSize();
            return new Dimension(Math.min(super.getMinimumSize().width, preferred.width), preferred.height);
        }
    };
    private final JoinedButtons fitToLimitsGroup = new JoinedButtons(fitToLimitsButton);
    /** Δ with + − × ÷ =, as in tables; applies to the selected Y values. */
    private final DeltaControls delta = new DeltaControls(this::applyDeltaOperation);
    private Runnable onUndoBoundary = () -> { };

    public CurveWidget(CurveModel curveModel, IniFileModel iniFileModel, ConfigurationImage ci) {
        this(curveModel, iniFileModel, ci, ci, false);
    }

    public CurveWidget(CurveModel curveModel, IniFileModel iniFileModel, ConfigurationImage valuesImage,
                       ConfigurationImage configImage, boolean readOnly) {
        this.readOnly = readOnly;
        table.getTableHeader().setReorderingAllowed(false);
        table.setDefaultRenderer(Object.class, new GradientRenderer());
        table.setDefaultEditor(Object.class, new DefaultCellEditor(new JTextField()) {
            private boolean keyboardEditing;

            @Override
            public boolean isCellEditable(EventObject event) {
                keyboardEditing = event instanceof KeyEvent;
                return super.isCellEditable(event);
            }

            @Override
            public Component getTableCellEditorComponent(JTable table, Object value, boolean isSelected, int row, int column) {
                JTextField editor = (JTextField) super.getTableCellEditorComponent(table, value, isSelected, row, column);
                if (keyboardEditing) {
                    editor.setText("");
                }
                return editor;
            }
        });
        // [tag:tune_undo_keys] Ctrl+Z first drops the typed value; the next one undoes the tune
        Runnable cancelEntry = () -> {
            if (table.isEditing()) {
                table.getCellEditor().cancelCellEditing();
            }
            table.requestFocusInWindow();
        };
        TuningToolbarWidget.bindUndoCancelsEntry(table, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT,
            table::isEditing, cancelEntry);
        TuningToolbarWidget.bindUndoCancelsEntry(
            (JComponent) ((DefaultCellEditor) table.getDefaultEditor(Object.class)).getComponent(),
            JComponent.WHEN_FOCUSED, table::isEditing, cancelEntry);
        table.setCellSelectionEnabled(true);
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.setToolTipText(readOnly ? "ECU page values are read-only" :
            "Type to replace a value; Enter to accept; Esc to cancel; Shift+arrows to select");
        table.getSelectionModel().addListSelectionListener(e -> canvas.repaint());
        table.getColumnModel().getSelectionModel().addListSelectionListener(e -> canvas.repaint());
        // JTable defaults to a 450x400 preferredScrollableViewportSize; left unchanged the table would
        // claim ~450px of fixed preferred width and starve the canvas (which only receives the GridBag
        // remainder) on narrow windows. Size the table to its actual content so the 0.8/0.2 weights hold.
        table.setPreferredScrollableViewportSize(new Dimension(180, 300));

        JPanel rightPanel = new JPanel(new BorderLayout());
        // The table header is reparented into the JScrollPane's column header by configureEnclosingScrollPane(),
        // so it does not need (and must not get) a separate NORTH slot here.
        rightPanel.add(new JScrollPane(table), BorderLayout.CENTER);
        unburnedCountLabel.setBorder(BorderFactory.createEmptyBorder(4, 0, 0, 0));
        // The count's line is reserved while it is hidden: the plot shares this row, and appearing on
        // the first edit made the window grow the row and stretch the curve.
        JPanel countLine = new JPanel(new BorderLayout()) {
            @Override
            public Dimension getPreferredSize() {
                Dimension size = super.getPreferredSize();
                Insets insets = unburnedCountLabel.getInsets();
                size.height = Math.max(size.height, unburnedCountLabel.getFontMetrics(unburnedCountLabel.getFont()).getHeight()
                    + insets.top + insets.bottom);
                return size;
            }
        };
        countLine.setOpaque(false);
        countLine.add(unburnedCountLabel, BorderLayout.CENTER);
        rightPanel.add(countLine, BorderLayout.SOUTH);

        content.setLayout(new GridBagLayout());
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.fill = GridBagConstraints.BOTH;
        gbc.weighty = 1.0;

        gbc.gridx = 0;
        gbc.gridy = 1;
        gbc.weightx = 0.8;
        content.add(canvas, gbc);

        gbc.gridx = 1;
        gbc.weightx = 0.2;
        gbc.insets = new Insets(0, 8, 0, 0);
        content.add(rightPanel, gbc);

        // Added last so the canvas stays the first component; laid out above the plot.
        fitToLimitsButton.setToolTipText("Plot the whole range the values may take, not only the usual range");
        fitToLimitsButton.addActionListener(e -> {
            fitScale();
            canvas.repaint();
            table.repaint();
        });
        // A narrow curve, such as beside a VE blend table, wraps its buttons onto more lines; a
        // FlowLayout stayed one line tall and cut off the buttons that wrapped.
        toolbar.setLayout(new WrapLayout(FlowLayout.LEFT, JoinedButtons.ROW_GAP, JoinedButtons.ROW_GAP).gapsBetweenOnly());
        toolbar.setOpaque(false);
        toolbar.setBorder(BorderFactory.createEmptyBorder(0, 0, JoinedButtons.ROW_GAP, 0));
        if (!readOnly) {
            for (JComponent part : delta.toolbarParts()) {
                toolbar.add(part);
            }
            delta.bindOperatorKeys(table, () -> !this.readOnly, this::applyDeltaOperation);
            delta.bindFocusKey(table, () -> !this.readOnly);
            toolbar.add(createInterpolateSmoothButtons());
        }
        toolbar.add(fitToLimitsGroup);
        gbc.gridx = 0;
        gbc.gridy = 0;
        gbc.gridwidth = 2;
        gbc.weightx = 1;
        gbc.weighty = 0;
        gbc.insets = new Insets(0, 0, 0, 0);
        content.add(toolbar, gbc);

        update(curveModel, iniFileModel, valuesImage, configImage);
    }

    /** Interpolate and Smooth, as on tables, with the same I and S keys while the curve grid has focus. */
    private JoinedButtons createInterpolateSmoothButtons() {
        Action interpolate = new AbstractAction("Interpolate") {
            @Override
            public void actionPerformed(ActionEvent e) {
                interpolateSelection();
            }
        };
        Action smooth = new AbstractAction("Smooth") {
            @Override
            public void actionPerformed(ActionEvent e) {
                smoothSelection();
            }
        };
        JButton interpolateButton = new JButton(interpolate);
        interpolateButton.setToolTipText("Straight line between the first and last selected values - Key: I");
        JButton smoothButton = new JButton(smooth);
        smoothButton.setToolTipText("Smooth selected values - Key: S");
        // Only while the grid has focus, so typing in Δ never interpolates; never during a cell edit.
        InputMap inputMap = table.getInputMap(JComponent.WHEN_FOCUSED);
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_I, 0), "interpolateSelection");
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_S, 0), "smoothSelection");
        table.getActionMap().put("interpolateSelection", gridShortcut(interpolate));
        table.getActionMap().put("smoothSelection", gridShortcut(smooth));
        return new JoinedButtons(interpolateButton, smoothButton);
    }

    private Action gridShortcut(Action action) {
        return new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (!table.isEditing()) {
                    action.actionPerformed(e);
                }
            }
        };
    }

    JToggleButton getFitToLimitsButtonForTests() {
        return fitToLimitsButton;
    }

    /**
     * The scale when the curve opens or "Fit to limits" changes: the INI's suggested range, or the
     * field limits where they are finite, widened to show every value.
     */
    private void fitScale() {
        boolean limits = fitToLimitsButton.isSelected();
        xAxis = fitAxis(limits ? limitsAxis(configuredXAxis, xMin, xMax) : configuredXAxis, xValues);
        yAxis = fitAxis(limits ? limitsAxis(configuredYAxis, yMin, yMax) : configuredYAxis, yValues);
    }

    private static AxisModel limitsAxis(AxisModel configured, double min, double max) {
        if (!Double.isFinite(min) || !Double.isFinite(max) || min >= max) {
            return configured;
        }
        return new AxisModel(min, max, configured.getStep());
    }

    private void update(CurveModel curveModel, IniFileModel iniFile, ConfigurationImage valuesImage,
                        ConfigurationImage configImage) {
        this.curveModel = Objects.requireNonNull(curveModel);
        this.imageTarget = valuesImage;
        this.configuredXAxis = curveModel.getxAxis().resolve(iniFile, configImage);
        this.configuredYAxis = curveModel.getyAxis().resolve(iniFile, configImage);
        IniField xField = iniFile.findIniField(curveModel.getxBins()).get();
        this.curveTitle = resolveCurveLabel(curveModel.getTitle(), iniFile, valuesImage, configImage, xField.getPageIndex());
        this.xLabel = resolveCurveLabel(curveModel.getXLabel(), iniFile, valuesImage, configImage, xField.getPageIndex());
        this.yLabel = resolveCurveLabel(curveModel.getYLabel(), iniFile, valuesImage, configImage, xField.getPageIndex());
        this.xUnits = resolveUnits(xField.getUnits(), iniFile, configImage);
        this.xDigits = parseDigits(xField.getDigits());
        this.xBins = new CurveBins(xField, iniFile, configImage);
        // PC variable bins (gear numbers, #10626) are fixed by the INI and have no tune storage
        this.xBinsFixed = xField instanceof PcVariableArrayIniField;

        IniField yField = iniFile.findIniField(curveModel.getyBins()).get();
        this.yUnits = resolveUnits(yField.getUnits(), iniFile, configImage);
        this.yDigits = parseDigits(yField.getDigits());
        this.yBins = new CurveBins(yField, iniFile, configImage);

        // Field limits are engineering values, independent of the INI's suggested plot range (#9191).
        xMin = resolveNumber(xBins.field == null ? null : xBins.field.getMin(), iniFile, configImage, Double.NEGATIVE_INFINITY);
        xMax = resolveNumber(xBins.field == null ? null : xBins.field.getMax(), iniFile, configImage, Double.POSITIVE_INFINITY);
        yMin = resolveNumber(yBins.field == null ? null : yBins.field.getMin(), iniFile, configImage, Double.NEGATIVE_INFINITY);
        yMax = resolveNumber(yBins.field == null ? null : yBins.field.getMax(), iniFile, configImage, Double.POSITIVE_INFINITY);

        this.xValues = xBins.read(valuesImage);
        this.yValues = yBins.read(valuesImage);
        // Only where a field has both limits is there a whole range to show.
        toolbar.setVisible(!readOnly);
        fitToLimitsGroup.setVisible(Double.isFinite(yMin) && Double.isFinite(yMax) && yMin < yMax
            || !xBinsFixed && Double.isFinite(xMin) && Double.isFinite(xMax) && xMin < xMax);
        fitScale();

        canvas.setCurve(curveModel, xValues, yValues);
        table.setModel(new CurveTableModel());
        live.setChannels(curveModel.getXBinsChannel());
        refreshUnburnedMarks();
        content.revalidate();
        content.repaint();
    }

    /** [tag:unburned_marks] Supplies the last burned tune, so changed points are marked in the table. */
    public void setBurnedImage(Supplier<ConfigurationImage> burnedImage) {
        this.burnedImage = burnedImage == null ? () -> null : burnedImage;
        refreshUnburnedMarks();
    }

    /** [tag:ram_write_mode] Supplies what ECU RAM holds in Manual write mode, so unwritten points are outlined. */
    public void setRamImage(Supplier<ConfigurationImage> ramImage) {
        this.ramImage = ramImage == null ? () -> null : ramImage;
        refreshUnburnedMarks();
    }

    /** Names the reference tune in the cell tooltips: burned, or loaded while offline. */
    public void setUnburnedWording(Supplier<UnburnedWording> wording) {
        unburnedWording = wording == null ? () -> UnburnedWording.BURNED : wording;
    }

    /** Re-marks the table and recounts, after an edit or when the burned tune changes. */
    public void refreshUnburnedMarks() {
        UnburnedChanges changes = UnburnedChanges.of(imageTarget, burnedImage.get());
        UnburnedChanges unwritten = UnburnedChanges.of(imageTarget, ramImage.get());
        UnburnedCellMark.updateCountLabel(unburnedCountLabel,
            changes.countChangedCells(xBins.field) + changes.countChangedCells(yBins.field),
            unwritten.countChangedCells(xBins.field) + unwritten.countChangedCells(yBins.field));
        table.repaint();
    }

    JLabel getUnburnedCountLabelForTests() {
        return unburnedCountLabel;
    }

    /** The burned value shown in table cell ({@code row}, {@code column}) when it differs, else null. */
    String burnedCellText(int row, int column) {
        return cellText(row, column, burnedImage.get());
    }

    /** [tag:ram_write_mode] The ECU RAM value of table cell ({@code row}, {@code column}) when it differs. */
    String ramCellText(int row, int column) {
        return cellText(row, column, ramImage.get());
    }

    private String cellText(int row, int column, ConfigurationImage burned) {
        CurveBins bins = column == 0 ? xBins : yBins;
        ArrayIniField field = bins.field;
        if (burned == null || field == null || field.getCols() <= 0) {
            return null;
        }
        // curve points are the field's cells in row-major order, as CurveBins reads them
        int storedRow = row / field.getCols();
        int storedColumn = row % field.getCols();
        if (!UnburnedChanges.of(imageTarget, burned).isCellChanged(field, storedRow, storedColumn)) {
            return null;
        }
        return formatValue(bins.readCell(burned, storedRow, storedColumn),
            column == 0 ? xDigits : yDigits);
    }

    LiveChannelFeed liveFeedForUnitTest() {
        return live;
    }

    /** The live X value as a fractional index into the curve points, or null when there is none. */
    private Double livePosition() {
        if (xValues == null || yValues == null) {
            return null;
        }
        return LiveOperatingPoint.axisPosition(xValues, Math.min(xValues.length, yValues.length), live.value(0));
    }

    /** The table row nearest the live X value, or -1. */
    int liveRow() {
        Double position = livePosition();
        return position == null ? -1 : (int) Math.round(position);
    }

    private static String resolveCurveLabel(String raw, IniFileModel ini, ConfigurationImage valuesImage,
                                            ConfigurationImage configImage, int dataPage) {
        Map<String, Double> values = new HashMap<>();
        if (dataPage != 0 && valuesImage != null) {
            for (String variable : ExpressionEvaluator.extractVariables(raw)) {
                Optional<IniField> field = ini.findIniField(variable);
                if (field.isPresent() && field.get().getPageIndex() == dataPage
                    && field.get().getOffset() + Math.max(4, field.get().getSize()) <= valuesImage.getSize()) {
                    Double value = valuesImage.readNumericValue(field.get());
                    if (value != null) {
                        values.put(variable, value);
                    }
                }
            }
        }
        return TsStringFunction.resolveDisplayLabel(raw, ini, configImage, values);
    }

    public void setOnEdit(Runnable onEdit) {
        this.onEdit = onEdit;
    }

    /** [tag:undo_boundary] Ends the tune's current undo step, around each Δ operation. */
    public void setOnUndoBoundary(Runnable onUndoBoundary) {
        this.onUndoBoundary = onUndoBoundary == null ? () -> { } : onUndoBoundary;
    }

    /** The node where this curve's Δ is remembered; without one Δ starts at 1 each time. */
    public void setPreferences(com.rusefi.core.preferences.storage.Node preferences) {
        delta.load(preferences);
    }

    DeltaControls getDeltaControlsForTests() {
        return delta;
    }

    JTable getTableForTests() {
        return table;
    }

    /**
     * Applies Δ to the selected Y values, within the field limits; X breakpoints are left alone, as
     * a table's axis column is. One edit with one {@code onEdit}, its own undo step; the selection stays.
     */
    void applyDeltaOperation(DeltaOperation operation) {
        double value = delta.value();
        if (readOnly || Double.isNaN(value) || yValues == null
            || table.isEditing() && !table.getCellEditor().stopCellEditing()) {
            return;
        }
        boolean changed = false;
        for (int row : selectedYRows()) {
            double old = yValues[row];
            double result = operation.apply(old, value);
            if (Double.isFinite(result)) {
                setYValue(row, result);
                changed |= Double.compare(old, yValues[row]) != 0;
            }
        }
        if (changed) {
            commitYEdit();
        }
    }

    /**
     * Sets the selected Y values on the straight line between the first and the last selected one.
     * The line is straight on the plot: each point is placed by its X value, so unevenly spaced
     * breakpoints get no kink. Where the X values between the two ends do not rise strictly
     * (an axis being edited, repeated breakpoints), points are placed evenly by index instead.
     */
    void interpolateSelection() {
        if (!canEditYValues()) {
            return;
        }
        int[] rows = selectedYRows();
        if (rows.length < 3) {
            return;
        }
        int first = rows[0];
        int last = rows[rows.length - 1];
        double firstValue = yValues[first];
        double lastValue = yValues[last];
        boolean byX = xRisesStrictly(first, last);
        boolean changed = false;
        for (int row : rows) {
            double position = byX
                ? (xValues[row] - xValues[first]) / (xValues[last] - xValues[first])
                : (double) (row - first) / (last - first);
            double old = yValues[row];
            setYValue(row, firstValue + position * (lastValue - firstValue));
            changed |= Double.compare(old, yValues[row]) != 0;
        }
        if (changed) {
            commitYEdit();
        }
    }

    /**
     * Pulls each selected Y value toward the average of the points just before and after it, as
     * a table's Smooth does with its neighbouring cells; neighbours outside the selection count too.
     * Each point uses the values from before the click, and one click is one gentle pass.
     */
    void smoothSelection() {
        if (!canEditYValues()) {
            return;
        }
        Double[] source = yValues.clone();
        boolean changed = false;
        for (int row : selectedYRows()) {
            double sum = 0;
            int count = 0;
            for (int neighbour : new int[]{row - 1, row + 1}) {
                if (neighbour >= 0 && neighbour < source.length && source[neighbour] != null) {
                    sum += source[neighbour];
                    count++;
                }
            }
            if (count == 0) {
                continue;
            }
            double old = yValues[row];
            setYValue(row, (1 - TuningTableView.SMOOTHING_FACTOR) * source[row]
                + TuningTableView.SMOOTHING_FACTOR * sum / count);
            changed |= Double.compare(old, yValues[row]) != 0;
        }
        if (changed) {
            commitYEdit();
        }
    }

    private boolean canEditYValues() {
        return !readOnly && yValues != null
            && !(table.isEditing() && !table.getCellEditor().stopCellEditing());
    }

    /** The rows whose Y cell is selected and has a value, in order; a selected X cell alone counts for nothing. */
    private int[] selectedYRows() {
        return Arrays.stream(table.getSelectedRows())
            .filter(row -> row < yValues.length && table.isCellSelected(row, 1) && yValues[row] != null)
            .toArray();
    }

    private boolean xRisesStrictly(int first, int last) {
        if (xValues == null || last >= xValues.length) {
            return false;
        }
        for (int row = first; row <= last; row++) {
            if (xValues[row] == null || !Double.isFinite(xValues[row])
                || row > first && !(xValues[row] > xValues[row - 1])) {
                return false;
            }
        }
        return true;
    }

    /** One edit with one {@code onEdit}, its own undo step; the selection stays. */
    private void commitYEdit() {
        onUndoBoundary.run();
        updatePlotAxes();
        // rows updated, not the whole table: that would clear the selection
        ((AbstractTableModel) table.getModel()).fireTableRowsUpdated(0, yValues.length - 1);
        canvas.repaint();
        writeBackToImage();
        if (onEdit != null) {
            onEdit.run();
        }
        onUndoBoundary.run();
    }

    private static double resolveNumber(String raw, IniFileModel ini, ConfigurationImage image, double fallback) {
        if (raw == null) {
            return fallback;
        }
        Double value = ExpressionEvaluator.evaluateNumericExpression(raw, ini, image);
        if (value == null) {
            value = ExpressionEvaluator.tryEvaluate(raw);
        }
        return value != null && Double.isFinite(value) ? value : fallback;
    }

    /**
     * After an edit the plot only grows, when a value leaves it: a scale that shrank or moved with
     * every edit made the points that were not edited jump on screen. Opening the curve fits it tightly.
     */
    private void updatePlotAxes() {
        xAxis = growAxis(xAxis, configuredXAxis, xValues);
        yAxis = growAxis(yAxis, configuredYAxis, yValues);
    }

    private static AxisModel growAxis(AxisModel current, AxisModel configured, Double[] values) {
        for (Double value : values) {
            if (value != null && Double.isFinite(value) && (value < current.getMin() || value > current.getMax())) {
                // Refit around the values and everything shown now, with the INI's tick count.
                return fitAxis(new AxisModel(current.getMin(), current.getMax(), configured.getStep()), values);
            }
        }
        return current;
    }

    private static AxisModel fitAxis(AxisModel configured, Double[] values) {
        double min = configured.getMin();
        double max = configured.getMax();
        for (Double value : values) {
            if (value != null && Double.isFinite(value)) {
                min = Math.min(min, value);
                max = Math.max(max, value);
            }
        }
        if (min == configured.getMin() && max == configured.getMax() && min < max && configured.getStep() >= 2) {
            return configured;
        }
        if (min == max) {
            // Avoid a zero-sized transform, including unresolved or constant INI axes.
            min -= 1;
            max += 1;
        }
        // Expand to readable 1/2/5 * 10^n ticks, preserving at least the suggested INI range.
        double step = (max - min) / Math.max(1, configured.getStep() - 1);
        double magnitude = Math.pow(10, Math.floor(Math.log10(step)));
        double fraction = step / magnitude;
        double roundedStep = (fraction <= 1 ? 1 : fraction <= 2 ? 2 : fraction <= 5 ? 5 : 10) * magnitude;
        min = Math.floor(min / roundedStep) * roundedStep;
        max = Math.ceil(max / roundedStep) * roundedStep;
        return new AxisModel(min, max, (int) Math.round((max - min) / roundedStep) + 1);
    }

    private void setXValue(int index, double value) {
        if (xBinsFixed) {
            return;
        }
        double min = index == 0 ? xMin : Math.max(xMin, xValues[index - 1]);
        double max = index == xValues.length - 1 ? xMax : Math.min(xMax, xValues[index + 1]);
        if (min <= max) {
            xValues[index] = Math.max(min, Math.min(max, value));
        }
    }

    private void setYValue(int index, double value) {
        yValues[index] = Math.max(yMin, Math.min(yMax, value));
    }

    private void writeBackToImage() {
        if (imageTarget != null) {
            xBins.write(imageTarget, xValues);
            yBins.write(imageTarget, yValues);
        }
    }

    /**
     * The units token may be a TunerStudio expression such as {@code {bitStringValue(unitsLabels,
     * useMetricOnInterface)}}, which picks a °C/°F label depending on a config setting. Resolve it so the
     * canvas shows the actual unit instead of the raw expression (issue #9635). {@code useMetricOnInterface}
     * lives in the configuration image, so {@code ci} is passed as the config source (not output channels).
     */
    public static String resolveUnits(String raw, IniFileModel ini, ConfigurationImage ci) {
        if (raw == null) {
            return null;
        }
        if (TsStringFunction.containsStringFunction(raw)) {
            String resolved = TsStringFunction.resolve(raw, ini, ci, null);
            // On failure (e.g. no config image) show nothing rather than the raw expression text.
            return resolved != null ? resolved : "";
        }
        String t = raw.trim();
        if (t.startsWith("{")) {
            t = t.replaceAll("^\\{\\s*", "").replaceAll("\\s*}$", "").trim();
        }
        return t;
    }

    /** A curve value with the INI's digits every time, like table values, so a column's decimals line up. */
    static String formatValue(double value, int digits) {
        if (digits <= 0) {
            return Long.toString(Math.round(value));
        }
        return String.format(Locale.ROOT, "%." + digits + "f", value);
    }

    private int parseDigits(String digits) {
        if (digits == null || digits.isEmpty()) {
            return 1;
        }
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    /** Resolve once per curve, using the same settings as the axis labels and limits.
     * The values themselves can live on a different ECU page. */
    private static final class CurveBins {
        final ArrayIniField field;
        final double scale;
        final double translate;

        CurveBins(IniField bins, IniFileModel ini, ConfigurationImage config) {
            field = bins instanceof ArrayIniField ? (ArrayIniField) bins : null;
            scale = field == null ? 1 : resolveNumber(field.getScaleExpression(), ini, config, field.getMultiplier());
            translate = field == null ? 0 : resolveNumber(field.getTranslateExpression(), ini, config, field.getTranslate());
        }

        double readCell(ConfigurationImage image, int row, int col) {
            double raw = field.getType().readRawValue(image.getByteBuffer(field.getOffset(row, col),
                field.getType().getStorageSize()));
            return (raw + translate) * scale;
        }

        Double[] read(ConfigurationImage image) {
            if (field == null) {
                return new Double[0];
            }
            if (field instanceof PcVariableArrayIniField) {
                // INI defaults are already in display units.
                return Arrays.stream(((PcVariableArrayIniField) field).getValues())
                    .flatMap(Arrays::stream).toArray(Double[]::new);
            }
            Double[] values = new Double[field.getRows() * field.getCols()];
            for (int i = 0; i < values.length; i++) {
                values[i] = image == null ? 0.0 : readCell(image, i / field.getCols(), i % field.getCols());
            }
            return values;
        }

        void write(ConfigurationImage image, Double[] values) {
            if (field == null || field instanceof PcVariableArrayIniField || scale == 0) {
                return;
            }
            for (int i = 0; i < values.length; i++) {
                int row = i / field.getCols();
                int col = i % field.getCols();
                if (Double.compare(values[i], readCell(image, row, col)) == 0) {
                    continue;
                }
                // setScalarValue takes an offset in display units, after scaling.
                ConfigurationImage.setScalarValue(
                    image.getByteBuffer(field.getOffset(row, col), field.getType().getStorageSize()),
                    field.getType(), String.valueOf(values[i]), Field.NO_BIT_OFFSET, scale, translate * scale);
            }
        }
    }

    /** The curve's title with its INI expressions resolved. */
    public String getTitle() {
        return curveTitle;
    }

    /** [tag:panel_header] Leaves the title out of the chart when the panel's header shows it. */
    public void setTitleShown(boolean shown) {
        titleShown = shown;
        canvas.repaint();
    }

    public JPanel getContentPane() {
        return content;
    }

    static final Color LIVE_POINT_COLOR = Surface3DView.LIVE_POINT_COLOR;

    /** Grid lines of the curve plot. */
    public static Color gridColor() {
        return TuningStyle.color("Console.Tuning.curve.grid", new Color(0xdfe3e9));
    }

    public class CurveCanvas extends JPanel {
        private CurveModel curve;
        private Double[] x;
        private Double[] y;

        private Integer draggingIndex = null;
        private boolean dragged = false;
        /** Where the drag started, and from the mouse to the grabbed point's centre. */
        private Point pressPoint;
        private Point grabOffset;

        public CurveCanvas() {
            // An empty JPanel reports a near-zero preferred width, so GridBagLayout has no canvas baseline
            // to defend while shrinking and the plot collapses to a sliver on small windows (issue #9635).
            // A real preferred size lets the 0.8 weight keep the canvas usefully wide as the window resizes.
            // (No minimumSize on purpose: with the no-horizontal-scroll container a minimum could push the
            // table off the right edge on a very narrow window; the preferred size already carries the fix.)
            setPreferredSize(new Dimension(400, 300));
            MouseAdapter mouseAdapter = new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    draggingIndex = readOnly ? null : findIndex(e.getPoint());
                    dragged = false;
                    if (draggingIndex != null) {
                        // The point moves by as much as the mouse does: snapping its centre to the
                        // mouse changed its X on a straight vertical drag.
                        pressPoint = e.getPoint();
                        Point centre = worldToCanvas(x[draggingIndex], y[draggingIndex]);
                        grabOffset = new Point(centre.x - pressPoint.x, centre.y - pressPoint.y);
                    }
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    if (dragged) {
                        writeBackToImage();
                        // Keep the transform stable for the whole gesture; fit only after release.
                        updatePlotAxes();
                        repaint();
                        table.repaint();
                        if (onEdit != null) onEdit.run();
                    }
                    draggingIndex = null;
                    dragged = false;
                }

                @Override
                public void mouseDragged(MouseEvent e) {
                    if (draggingIndex != null) {
                        updatePoint(draggingIndex, e.getPoint(), pressPoint, grabOffset);
                        dragged = true;
                        repaint();
                        table.repaint();
                    }
                }
            };
            addMouseListener(mouseAdapter);
            addMouseMotionListener(mouseAdapter);
        }

        /** The plot follows the theme, on the same surface as the 3D table view [tag:console_theme]. */
        @Override
        public Color getBackground() {
            return TuningStyle.color("Console.Tuning.surface.background", Color.WHITE);
        }

        private Color labelColor() {
            return TuningStyle.color("Console.Tuning.curve.label", new Color(0x586273));
        }

        private Color lineColor() {
            return TuningStyle.color("Console.Tuning.curve.line", new Color(0xc2410c));
        }

        public void setCurve(CurveModel curve, Double[] x, Double[] y) {
            this.curve = curve;
            this.x = x;
            this.y = y;
            repaint();
        }

        private Integer findIndex(Point p) {
            if (x == null || y == null) return null;
            for (int i = 0; i < x.length; i++) {
                Point pt = worldToCanvas(x[i], y[i]);
                if (pt.distance(p) < 10) {
                    return i;
                }
            }
            return null;
        }

        /**
         * Moves a point by the drag; an axis the mouse has not moved along keeps its exact value. The point
         * stays inside the plot: past its edge it left the screen and the scale grew on release. Values
         * beyond the plot are typed in the table, or reached with "Fit to limits".
         */
        private void updatePoint(int index, Point mouse, Point press, Point offset) {
            Point2D world = canvasToWorld(new Point(mouse.x + offset.x, mouse.y + offset.y));
            if (mouse.x != press.x) {
                setXValue(index, Math.max(xAxis.getMin(), Math.min(xAxis.getMax(), world.x)));
            }
            if (mouse.y != press.y) {
                setYValue(index, Math.max(yAxis.getMin(), Math.min(yAxis.getMax(), world.y)));
            }
        }

        @Override
        public void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (curve == null) return;

            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            drawGrid(g2);
            Graphics2D plotGraphics = (Graphics2D) g2.create();
            try {
                Rectangle plot = getPlotBounds();
                plotGraphics.clipRect(plot.x, plot.y, plot.width + 1, plot.height + 1);
                drawCurve(plotGraphics);
            } finally {
                plotGraphics.dispose();
            }

            Font font = g2.getFont();
            g2.setFont(font.deriveFont(Font.BOLD));
            g2.setColor(TuningStyle.color("Console.Tuning.curve.title", Color.DARK_GRAY));
            String title = curveTitle;
            if (titleShown) {
                int titleWidth = g2.getFontMetrics().stringWidth(title);
                g2.drawString(title, (getWidth() - titleWidth) / 2, 15);
            }
            g2.setFont(font);

            g2.setColor(labelColor());
            if (xUnits != null && !xUnits.isEmpty()) {
                int unitsWidth = g2.getFontMetrics().stringWidth(xUnits);
                g2.drawString(xUnits, (getWidth() - unitsWidth) / 2, getHeight() - 5);
            }

            if (yUnits != null && !yUnits.isEmpty()) {
                int unitsWidth = g2.getFontMetrics().stringWidth(yUnits);
                AffineTransform transform = g2.getTransform();
                g2.rotate(-Math.PI / 2);
                g2.drawString(yUnits, -(getHeight() + unitsWidth) / 2, 12);
                g2.setTransform(transform);
            }
        }

        public void drawGrid(Graphics2D g2) {
            Color gridColor = gridColor();
            Color labelColor = labelColor();
            g2.setStroke(new BasicStroke(1f));

            FontMetrics fm = g2.getFontMetrics();

            // Draw vertical grid lines
            // Track the right edge of the last drawn x-axis label so that, on narrow canvases, we skip
            // labels that would overlap their neighbour (the grid lines themselves are always drawn).
            int lastXLabelRight = Integer.MIN_VALUE;
            for (int i = 0; i < xAxis.getStep(); i++) {
                double val = xAxis.getMin() + (xAxis.getMax() - xAxis.getMin()) * i / (xAxis.getStep() - 1);
                Point p1 = worldToCanvas(val, yAxis.getMin());
                Point p2 = worldToCanvas(val, yAxis.getMax());

                g2.setColor(gridColor);
                g2.drawLine(p1.x, p1.y, p2.x, p2.y);

                // Locale.ROOT so the decimal separator is always a dot (e.g. "0.00", not "0,00" on es_* systems).
                String label = String.format(Locale.ROOT, "%." + xDigits + "f", val);
                int labelWidth = fm.stringWidth(label);
                int labelLeft = p1.x - labelWidth / 2;
                if (labelLeft > lastXLabelRight) {
                    g2.setColor(labelColor);
                    g2.drawString(label, labelLeft, p1.y + fm.getAscent() + 2);
                    lastXLabelRight = labelLeft + labelWidth + 4; // 4px minimum gap between labels
                }
            }

            // Draw horizontal grid lines
            for (int i = 0; i < yAxis.getStep(); i++) {
                double val = yAxis.getMin() + (yAxis.getMax() - yAxis.getMin()) * i / (yAxis.getStep() - 1);
                Point p1 = worldToCanvas(xAxis.getMin(), val);
                Point p2 = worldToCanvas(xAxis.getMax(), val);

                g2.setColor(gridColor);
                g2.drawLine(p1.x, p1.y, p2.x, p2.y);

                g2.setColor(labelColor);
                String label = String.format(Locale.ROOT, "%." + yDigits + "f", val);
                int labelWidth = fm.stringWidth(label);
                g2.drawString(label, p1.x - labelWidth - 5, p1.y + fm.getAscent() / 2);
            }
            g2.setStroke(new BasicStroke(1.0f));
        }

        private void drawCurve(Graphics2D g2) {
            if (x == null || y == null || x.length == 0) return;

            Color line = lineColor();
            Color background = getBackground();
            Stroke stroke = g2.getStroke();
            g2.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.setColor(line);
            for (int i = 0; i < x.length - 1; i++) {
                Point p1 = worldToCanvas(x[i], y[i]);
                Point p2 = worldToCanvas(x[i + 1], y[i + 1]);
                g2.drawLine(p1.x, p1.y, p2.x, p2.y);
            }

            // Points are hollow rings on the line, the handles to drag.
            for (int i = 0; i < x.length; i++) {
                Point p = worldToCanvas(x[i], y[i]);
                g2.setColor(background);
                g2.fillOval(p.x - 4, p.y - 4, 8, 8);
                g2.setColor(line);
                g2.drawOval(p.x - 4, p.y - 4, 8, 8);
            }
            g2.setStroke(stroke);

            // Selected points in the selection colour, as in tables, ringed in the plot colour to stand off the line.
            Color selection = CalibrationColorPalette.selection();
            for (int row : table.getSelectedRows()) {
                Point p = worldToCanvas(x[row], y[row]);
                g2.setColor(background);
                g2.fillOval(p.x - 7, p.y - 7, 14, 14);
                g2.setColor(selection);
                g2.fillOval(p.x - 5, p.y - 5, 10, 10);
            }
            drawLivePoint(g2);
        }

        /** A vertical line at the live X value and a dot where the firmware interpolates the curve. */
        private void drawLivePoint(Graphics2D g2) {
            Double position = livePosition();
            if (position == null) {
                return;
            }
            int from = (int) Math.floor(position);
            int to = Math.min(from + 1, Math.min(x.length, y.length) - 1);
            double fraction = position - from;
            double liveX = x[from] + fraction * (x[to] - x[from]);
            double liveY = y[from] + fraction * (y[to] - y[from]);
            Point p = worldToCanvas(liveX, liveY);
            Rectangle plot = getPlotBounds();
            Stroke stroke = g2.getStroke();
            g2.setColor(labelColor());
            g2.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{4f, 4f}, 0f));
            g2.drawLine(p.x, plot.y, p.x, plot.y + plot.height);
            // The live point looks as in the 3D view: white ringed in black, visible in every theme.
            g2.setStroke(new BasicStroke(2f));
            g2.setColor(LIVE_POINT_COLOR);
            g2.fillOval(p.x - 6, p.y - 6, 12, 12);
            g2.setColor(Color.BLACK); // [tag:fixed_color] live point outline, as in the 3D view
            g2.drawOval(p.x - 6, p.y - 6, 12, 12);
            g2.setStroke(stroke);
        }

        private Rectangle getPlotBounds() {
            return new Rectangle(50, 20, Math.max(1, getWidth() - 70), Math.max(1, getHeight() - 60));
        }

        // Package-private for rendering and mouse-interaction tests.
        Point worldToCanvas(double wx, double wy) {
            double xMin = xAxis.getMin();
            double xMax = xAxis.getMax();
            double yMin = yAxis.getMin();
            double yMax = yAxis.getMax();

            Rectangle plot = getPlotBounds();
            int cx = plot.x + (int) ((wx - xMin) / (xMax - xMin) * plot.width);
            // y axis is displayed in descending order
            int cy = plot.y + plot.height - (int) ((wy - yMin) / (yMax - yMin) * plot.height);

            return new Point(cx, cy);
        }

        private Point2D canvasToWorld(Point p) {
            double xMin = xAxis.getMin();
            double xMax = xAxis.getMax();
            double yMin = yAxis.getMin();
            double yMax = yAxis.getMax();

            Rectangle plot = getPlotBounds();
            double wx = xMin + (double) (p.x - plot.x) / plot.width * (xMax - xMin);
            double wy = yMin + (double) (plot.y + plot.height - p.y) / plot.height * (yMax - yMin);

            return new Point2D(wx, wy);
        }

        private class Point2D {
            double x, y;
            Point2D(double x, double y) { this.x = x; this.y = y; }
        }
    }

    private class CurveTableModel extends AbstractTableModel {
        @Override
        public int getRowCount() {
            return xValues == null ? 0 : xValues.length;
        }

        @Override
        public int getColumnCount() {
            return 2;
        }

        @Override
        public String getColumnName(int column) {
            String label = column == 0 ? xLabel : yLabel;
            return label != null && !label.isEmpty() ? label : (column == 0 ? "X Axis" : "Y Axis");
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            double val = columnIndex == 0 ? xValues[rowIndex] : yValues[rowIndex];
            int digits = columnIndex == 0 ? xDigits : yDigits;
            return formatValue(val, digits);
        }

        @Override
        public boolean isCellEditable(int rowIndex, int columnIndex) {
            return !readOnly && !(columnIndex == 0 && xBinsFixed);
        }

        @Override
        public void setValueAt(Object aValue, int rowIndex, int columnIndex) {
            if (readOnly) {
                return;
            }
            try {
                double val = DecimalInput.parse(aValue.toString());
                if (!Double.isFinite(val)) {
                    return;
                }
                for (int row : table.getSelectedRows()) {
                    for (int column : table.getSelectedColumns()) {
                        setValue(row, column, val);
                    }
                }
                updatePlotAxes();
                fireTableDataChanged();
                canvas.repaint();
                writeBackToImage();
                if (onEdit != null) onEdit.run();
            } catch (NumberFormatException ignored) {}
        }

        private void setValue(int row, int column, double value) {
            if (column == 0) {
                setXValue(row, value);
            } else {
                setYValue(row, value);
            }
        }
    }

    private class GradientRenderer extends DefaultTableCellRenderer {
        GradientRenderer() {
            // centred, like table values
            setHorizontalAlignment(SwingConstants.CENTER);
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
            Component c = renderCell(table, value, isSelected, hasFocus, row, column);
            // [tag:unburned_marks] after the live-row outline, which replaces the border
            UnburnedCellMark.apply(c, String.valueOf(value), burnedCellText(row, column), ramCellText(row, column),
                unburnedWording.get());
            return c;
        }

        private Component renderCell(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
            Component c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            if (row == liveRow()) {
                // Black stays visible on the light and the dark value gradient alike.
                setBorder(BorderFactory.createLineBorder(Color.BLACK, 2)); // [tag:fixed_color] live row outline
            }
            double doubleValue;
            if (value instanceof Double) {
                doubleValue = (Double) value;
            } else {
                try {
                    doubleValue = Double.parseDouble(value.toString());
                } catch (NumberFormatException e) {
                    return c;
                }
            }

            double min, max;
            if (column == 0) {
                min = xAxis.getMin();
                max = xAxis.getMax();
            } else {
                min = yAxis.getMin();
                max = yAxis.getMax();
            }
            Color background = CalibrationColorPalette.background(doubleValue, min, max);
            if (isSelected) {
                // As in tables: the value colour under the selection tint, an outline around the block.
                background = CalibrationColorPalette.selected(background);
                setBorder(BorderFactory.createCompoundBorder(
                    CalibrationColorPalette.selectionEdges(table, row, column, 0), getBorder()));
            }
            c.setBackground(background);
            c.setForeground(CalibrationColorPalette.foreground(background));
            return c;
        }
    }
}
