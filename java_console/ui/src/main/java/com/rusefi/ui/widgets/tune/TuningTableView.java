package com.rusefi.ui.widgets.tune;

import com.rusefi.autotune.TableRebin;
import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ini.CurveModel;
import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.TableModel;
import com.opensr5.ini.TsStringFunction;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.ini.field.IniField;
import com.opensr5.ini.field.PcVariableArrayIniField;
import com.rusefi.config.StringFormatter;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.maintenance.CalibrationsInfo;
import com.rusefi.ui.util.WrapLayout;
import com.rusefi.ui.widgets.JoinedButtons;
import com.rusefi.ui.widgets.SegmentedControl;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.JTableHeader;
import javax.swing.text.DefaultEditorKit;
import java.awt.*;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.event.ActionEvent;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.HierarchyBoundsAdapter;
import java.awt.event.HierarchyEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Point2D;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;

public class TuningTableView {
    /** How far one Smooth click pulls a value toward its neighbours' average; curves share it. */
    static final double SMOOTHING_FACTOR = 0.25;
    private static final int MIN_PREVIEW_HEIGHT = 240;
    private final boolean viewMode;
    private final Node orientationConfig;
    private final JTable table = new JTable() {
        @Override
        public boolean isCellEditable(int row, int column) {
            return getSelectedRowCount() <= 1 && getSelectedColumnCount() <= 1
                && super.isCellEditable(row, column);
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            paintLiveMarker(g);
        }

        @Override
        public void updateUI() {
            super.updateUI();
            // Cells as tiles: no grid lines, the table background shows in the gaps.
            setShowGrid(false);
            setIntercellSpacing(new Dimension(CELL_GAP, CELL_GAP));
            // [tag:page_fills_window] once rows are stretched the look and feel no longer sets the
            // row height, so the natural one comes from a table it still sizes
            naturalRowHeight = new JTable().getRowHeight();
            if (tableScrollPane != null) {
                SwingUtilities.invokeLater(TuningTableView.this::fitRowHeight);
            }
        }

        @Override
        public void changeSelection(int row, int column, boolean toggle, boolean extend) {
            // [tag:pending_selection_entry] a click or key that moves the selection accepts the typed number first
            commitPendingEntry();
            super.changeSelection(row, column, toggle, extend);
            // JTable scrolls to the cell without its gap, which leaves the first row 1 px under the top.
            if (getAutoscrolls() && row >= 0 && column >= 0) {
                scrollRectToVisible(getCellRect(row, column, true));
            }
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            // Columns stretch to fill a wide window, but never below their minimum widths
            // (fitColumnWidths): a narrower window scrolls the grid sideways instead of
            // squeezing every value to "...".
            return getAutoResizeMode() != AUTO_RESIZE_OFF
                && (!(getParent() instanceof JViewport) || getParent().getWidth() >= minimumGridWidth());
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            // [tag:table_window_fit] As tall as the rows: JTable asks for 400 px whatever its row
            // count, which left an empty band inside the grid's frame once windows fit their content.
            // [tag:page_fills_window] Natural rows: stretched ones would keep a shrinking window tall.
            return new Dimension(super.getPreferredScrollableViewportSize().width, getRowCount() * naturalRowHeight);
        }
    };
    /** Row height the look and feel gives; rows stretch from it in a tall window. */
    private int naturalRowHeight;
    /** [tag:page_fills_window] Stretched rows grow at most this many times their natural height. */
    static final int MAX_ROW_STRETCH = 3;
    /** Whether rows share a tall grid's height; one choice for every table, beside the preview's. */
    static final String STRETCH_ROWS_PROPERTY = "stretch_rows";
    private boolean stretchRows;
    /** Gap between cells, where the table background shows. */
    private static final int CELL_GAP = 2;
    /** Space around a cell's text, so values do not touch the grid lines. */
    private static final int CELL_TEXT_PADDING = 8;
    /** A column never needs more room than this to stay readable. */
    private static final int MAX_COLUMN_MIN_WIDTH = 90;
    /** The live dot is a ring about as tall as the digits, so it circles a centred value rather than hiding it. */
    static final int LIVE_DOT_RADIUS = 7;
    private static final int TRAIL_DOT_RADIUS = 3;
    /** How long earlier operating points stay on the trail, fading out. */
    static final long TRAIL_MILLIS = 2000;
    static final int TRAIL_MAX_POINTS = 40;
    /** Raw {x value, y value, time} of recent live points, oldest first. */
    private final java.util.ArrayDeque<double[]> trail = new java.util.ArrayDeque<>();
    /** Live values of the displayed X and Y axis channels, after the flip option. */
    private final LiveChannelFeed live = new LiveChannelFeed(table, this::onLiveChange);
    private final Surface3DView surface3DView = new Surface3DView();
    private final Surface3DView mini3DView = new Surface3DView();
    private final JPanel gridPanel = new JPanel(new BorderLayout());
    private final JScrollPane tableScrollPane = new JScrollPane(table);
    private boolean full3D;
    private boolean previewEligible;
    private final CardLayout cardLayout = new CardLayout();
    private final JPanel tableContainer = new JPanel(cardLayout) {
        @Override
        public Dimension getPreferredSize() {
            // [tag:table_window_fit] The size of the view shown: CardLayout asks for the largest
            // card, so the grid would get the full 3D view's height.
            if (isPreferredSizeSet()) {
                return super.getPreferredSize();
            }
            for (Component card : getComponents()) {
                if (card.isVisible()) {
                    Dimension size = card.getPreferredSize();
                    Insets insets = getInsets();
                    return new Dimension(size.width + insets.left + insets.right, size.height + insets.top + insets.bottom);
                }
            }
            return super.getPreferredSize();
        }
    };
    private final JPanel content = new JPanel();
    private final String title;
    private final JLabel titleLabel;
    private double minValue = Double.MAX_VALUE;
    private double maxValue = -Double.MAX_VALUE;
    private ConfigurationImage imageTarget;
    private ArrayIniField zBinsField;
    /** [tag:table_cell_range] Each value cell is clamped to this range before it is stored. */
    private double cellMin = Double.NEGATIVE_INFINITY;
    private double cellMax = Double.POSITIVE_INFINITY;
    // [tag:table_cell_range] the same limits for typed X and Y axis breakpoints
    private double xAxisMin = Double.NEGATIVE_INFINITY;
    private double xAxisMax = Double.POSITIVE_INFINITY;
    private double yAxisMin = Double.NEGATIVE_INFINITY;
    private double yAxisMax = Double.POSITIVE_INFINITY;
    private ConfigurationImage axisImageTarget;
    private ConfigurationImage yAxisImageTarget;
    private ArrayIniField xBinsField;
    private ArrayIniField yBinsField;
    private final JTextField xAxisEditor = new JTextField();
    private int xAxisEditingColumn = -1;
    private Runnable onEdit;
    private Runnable onOrientationChange = () -> { };
    /**
     * [tag:pending_selection_entry] The number typed into several selected cells. It is only shown
     * until accepted, like a single cell's editor: nothing reaches the tune (or the ECU, or Undo)
     * until Enter, Tab, an arrow, a click elsewhere or focus loss accepts it; Esc or Ctrl+Z drops it.
     */
    private String selectionInput = "";
    /** Whether the wheel edits the grid rather than scrolling the page; see {@link TableMouse}. */
    private boolean wheelEditing;
    private boolean applyingSelectionInput;
    private IniFileModel currentIni;
    private String currentTableName;
    private Runnable onSharedTablesEdit = () -> { };
    /** The shown axes' names, for the Rebin dialog. */
    private String shownXName = "";
    private String shownYName = "";
    private Node orientationNode;
    private boolean flipAxes;
    private boolean invertX;
    private boolean invertY;
    /** [tag:unburned_marks] The last burned tune; null marks nothing. */
    private Supplier<ConfigurationImage> burnedImage = () -> null;
    /** [tag:ram_write_mode] What ECU RAM holds in Manual write mode; null marks nothing. */
    private Supplier<ConfigurationImage> ramImage = () -> null;
    private Supplier<UnburnedWording> unburnedWording = () -> UnburnedWording.BURNED;
    private final JLabel unburnedCountLabel = UnburnedCellMark.createCountLabel();
    private final JToggleButton tableSegment = SegmentedControl.segment("Table");
    private final JToggleButton surfaceSegment = SegmentedControl.segment("3D");
    /**
     * The grid with a small 3D preview below it. Tables open on "Table": the preview made table
     * windows tall enough to hide the gauges. Choosing "Table" or "Both" is one choice for every
     * table, kept with the orientation settings; "3D" is a look and is not remembered.
     * [tag:table_window_fit] Detached windows fit their height to the content without the preview.
     */
    private final JToggleButton bothSegment = SegmentedControl.segment("Both");
    static final String PREVIEW_PROPERTY = "mini_3d_preview";
    private boolean previewOn;
    /** Grid editing buttons; disabled while the 3D view replaces the grid. */
    private final java.util.List<Component> editControls = new java.util.ArrayList<>();
    /** Δ and its + − × ÷ = buttons and keys, remembered per table beside the orientation options. */
    private final DeltaControls delta = new DeltaControls(this::applyDeltaOperation);
    private Runnable onUndoBoundary = () -> { };


    public TuningTableView(String title) {
        this(title, false);
    }

    public TuningTableView(String title, boolean viewMode) {
        this(title, viewMode, new Node());
    }

    public TuningTableView(String title, boolean viewMode, Node orientationConfig) {
        this.title = title;
        this.titleLabel = new JLabel(title);
        this.viewMode = viewMode;
        this.orientationConfig = orientationConfig;
        table.setTableHeader(new JTableHeader(table.getColumnModel()) {
            @Override
            public void doLayout() {
                super.doLayout();
                positionXAxisEditor();
            }
        });
        table.getTableHeader().setReorderingAllowed(false);
        table.setDefaultRenderer(Object.class, new GradientRenderer());
        table.setCellSelectionEnabled(true);
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.setToolTipText(viewMode
            ? "Arrows or Ctrl+mouse wheel to move; Shift+arrows to select; Ctrl+A to select all"
            : "Type digits to replace; F2 to edit text; Enter to accept; Esc to cancel; Tab to accept and move; "
                + "+/- to adjust by 1; wheel to adjust; Shift+wheel for 3 steps; Ctrl+wheel to move");
        installAxisHighlighting();
        installKeyboardEditing();
        installXAxisEditing();
        table.getTableHeader().setToolTipText(viewMode ? null : "Double-click an axis value to edit");
        table.getTableHeader().addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() != MouseEvent.BUTTON1 || e.getClickCount() != 2) {
                    return;
                }
                int column = table.getTableHeader().columnAtPoint(e.getPoint());
                startXAxisEdit(column);
            }
        });
        table.getTableHeader().addMouseListener(new MouseAdapter() {
            private void showOrientationMenu(MouseEvent event) {
                if (event.isPopupTrigger()) {
                    JPopupMenu menu = orientationMenuFor(table.getTableHeader().columnAtPoint(event.getPoint()));
                    if (menu != null) {
                        menu.show(table.getTableHeader(), event.getX(), event.getY());
                    }
                }
            }

            @Override
            public void mousePressed(MouseEvent event) {
                showOrientationMenu(event);
            }

            @Override
            public void mouseReleased(MouseEvent event) {
                showOrientationMenu(event);
            }
        });
        table.addMouseWheelListener(this::handleTableWheel);
        table.addFocusListener(new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
                // The cell editor is part of the table; focus anywhere else ends wheel editing.
                Component opposite = e.getOppositeComponent();
                if (!e.isTemporary() && (opposite == null || !SwingUtilities.isDescendingFrom(opposite, table))) {
                    wheelEditing = false;
                }
            }
        });

        table.addMouseListener(new TableMouse());

        stretchRows = orientationConfig.getBoolProperty(STRETCH_ROWS_PROPERTY, true);
        tableScrollPane.getViewport().addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                fitRowHeight();
            }
        });

        mini3DView.setPreferredSize(new Dimension(320, 160));
        mini3DView.setToolTipText("3D preview - drag to rotate; click 3D above for a larger view");
        mini3DView.setVisible(false);
        gridPanel.add(tableScrollPane, BorderLayout.CENTER);
        gridPanel.add(mini3DView, BorderLayout.SOUTH);
        tableContainer.add(gridPanel, "table");
        tableContainer.add(surface3DView, "3d");

        // One switch for the three views rather than a checkbox per view
        tableSegment.setToolTipText("Edit the values in a grid");
        bothSegment.setToolTipText("Edit the values in a grid, with a small 3D preview below it");
        surfaceSegment.setToolTipText("Show the table as a large 3D surface - drag to rotate");
        ButtonGroup viewGroup = new ButtonGroup();
        viewGroup.add(tableSegment);
        viewGroup.add(bothSegment);
        viewGroup.add(surfaceSegment);
        previewOn = orientationConfig.getBoolProperty(PREVIEW_PROPERTY);
        (previewOn ? bothSegment : tableSegment).setSelected(true);
        tableSegment.addActionListener(e -> showGrid(false));
        bothSegment.addActionListener(e -> showGrid(true));
        surfaceSegment.addActionListener(e -> show3D(true));
        SegmentedControl viewSwitch = new SegmentedControl(tableSegment, bothSegment, surfaceSegment);
        viewSwitch.setMaximumSize(viewSwitch.getPreferredSize());

        Action horizontalAction = new AbstractAction("H") {
            @Override
            public void actionPerformed(ActionEvent e) {
                interpolateHorizontal();
            }
        };
        Action verticalAction = new AbstractAction("V") {
            @Override
            public void actionPerformed(ActionEvent e) {
                interpolateVertical();
            }
        };
        Action interpolateAction = new AbstractAction("Interpolate") {
            @Override
            public void actionPerformed(ActionEvent e) {
                interpolateSelection();
            }
        };
        Action smoothAction = new AbstractAction("Smooth") {
            @Override
            public void actionPerformed(ActionEvent e) {
                smoothSelection();
            }
        };
        JButton rebinButton = new JButton("Rebin…");
        rebinButton.setToolTipText("Move the axis breakpoints and recalculate the values, "
            + "so the engine sees the same values at every operating point");
        rebinButton.addActionListener(e -> showRebin());
        JButton horizontalButton = new JButton(horizontalAction);
        JButton verticalButton = new JButton(verticalAction);
        JButton interpolateButton = new JButton(interpolateAction);
        JButton smoothButton = new JButton(smoothAction);

        horizontalButton.setToolTipText("Interpolate Horizontal - Key: H");
        verticalButton.setToolTipText("Interpolate Vertical - Key: V");
        interpolateButton.setToolTipText("Interpolate selected cells - Key: I");
        smoothButton.setToolTipText("Smooth selected cells - Key: S");

        editControls.addAll(delta.controls());
        editControls.add(horizontalButton);
        editControls.add(verticalButton);
        editControls.add(interpolateButton);
        editControls.add(smoothButton);
        editControls.add(rebinButton);

        // Wraps onto further lines in a narrow window rather than squeezing or cutting off controls,
        // and lets a panel divider narrow the table until it does.
        JPanel topPanel = new JPanel(new WrapLayout(FlowLayout.LEFT, JoinedButtons.ROW_GAP, 4).shrinksToWidestComponent()) {
            @Override
            public Dimension getMaximumSize() {
                // [tag:page_fills_window] a tall window's spare height goes to the grid, not between the buttons
                return new Dimension(super.getMaximumSize().width, getPreferredSize().height);
            }
        };
        topPanel.setAlignmentX(Component.LEFT_ALIGNMENT);
        topPanel.setBorder(BorderFactory.createEmptyBorder(0, 2, 0, 2));
        topPanel.add(titleLabel);
        topPanel.add(viewSwitch);
        topPanel.add(unburnedCountLabel);

        if (!viewMode) {
            // The label and its field wrap together, then the joined operators.
            for (JComponent part : delta.toolbarParts()) {
                topPanel.add(part);
            }
            topPanel.add(new JoinedButtons(horizontalButton, verticalButton));
            topPanel.add(new JoinedButtons(interpolateButton, smoothButton));
            topPanel.add(new JoinedButtons(rebinButton));

            // Only while the grid has focus, so typing in Δ or another field never interpolates.
            InputMap inputMap = table.getInputMap(JComponent.WHEN_FOCUSED);
            inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_H, 0), "interpolateHorizontal");
            inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_V, 0), "interpolateVertical");
            inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_I, 0), "interpolateSelection");
            inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_S, 0), "smoothSelection");
            table.getActionMap().put("interpolateHorizontal", tableShortcut(horizontalAction));
            table.getActionMap().put("interpolateVertical", tableShortcut(verticalAction));
            table.getActionMap().put("interpolateSelection", tableShortcut(interpolateAction));
            table.getActionMap().put("smoothSelection", tableShortcut(smoothAction));
            delta.bindFocusKey(table, () -> !full3D && xAxisEditingColumn < 0);
        }

        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.add(topPanel);
        content.add(tableContainer);
        tableContainer.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                updatePreviewVisibility();
            }
        });
        tableContainer.addHierarchyBoundsListener(new HierarchyBoundsAdapter() {
            @Override
            public void ancestorResized(HierarchyEvent e) {
                // Ancestor layout may not yet have updated the viewport's extent.
                SwingUtilities.invokeLater(() -> updatePreviewVisibility());
            }
        });
        tableContainer.addHierarchyListener(e -> {
            if ((e.getChangeFlags() & (HierarchyEvent.PARENT_CHANGED | HierarchyEvent.SHOWING_CHANGED)) != 0) {
                SwingUtilities.invokeLater(() -> updatePreviewVisibility());
            }
        });
    }

    LiveChannelFeed liveFeedForUnitTest() {
        return live;
    }

    /**
     * Records the live values for the trail: a point that moves adds one, a point that stays only
     * refreshes its time, and points older than {@link #TRAIL_MILLIS} drop off. Values are kept
     * raw, so the trail follows axis edits; no data, or a new orientation, clears it.
     */
    private void onLiveChange() {
        double x = live.value(0);
        double y = live.value(1);
        if (Double.isNaN(x) || Double.isNaN(y)) {
            trail.clear();
        } else {
            long now = live.nowMillis();
            double[] last = trail.peekLast();
            if (last != null && last[0] == x && last[1] == y) {
                last[2] = now;
            } else {
                trail.addLast(new double[]{x, y, now});
            }
            while (!trail.isEmpty() && (trail.size() > TRAIL_MAX_POINTS || now - trail.peekFirst()[2] > TRAIL_MILLIS)) {
                trail.pollFirst();
            }
        }
        table.repaint();
        updateSurfaceLive();
    }

    /**
     * The trail, oldest first and ending at the current point, as {x index, y index, opacity}:
     * fractional data-cell indexes into the displayed axes and an opacity fading with age.
     */
    java.util.List<double[]> liveTrail() {
        java.util.List<double[]> points = new java.util.ArrayList<>();
        if (!(table.getModel() instanceof TuningTableModel)) {
            return points;
        }
        TuningTableModel model = (TuningTableModel) table.getModel();
        if (model.data.length == 0 || model.data[0].length == 0) {
            return points;
        }
        long now = live.nowMillis();
        for (double[] entry : trail) {
            Double x = LiveOperatingPoint.axisPosition(model.xBins, model.data[0].length, entry[0]);
            Double y = LiveOperatingPoint.axisPosition(model.yBins, model.data.length, entry[1]);
            if (x != null && y != null) {
                points.add(new double[]{x, y, Math.max(0, 1 - (now - entry[2]) / (double) TRAIL_MILLIS)});
            }
        }
        return points;
    }

    private void updateSurfaceLive() {
        java.util.List<double[]> points = liveTrail();
        double[][] surfaceTrail = points.isEmpty() ? null : points.toArray(new double[0][]);
        surface3DView.setLiveTrail(surfaceTrail);
        mini3DView.setLiveTrail(surfaceTrail);
    }

    /** Pixel centre of fractional data-cell indexes; rows show the Y bins bottom-up. */
    private Point2D.Double cellPixel(double xIndex, double yIndex) {
        int rows = ((TuningTableModel) table.getModel()).data.length;
        return new Point2D.Double(
            interpolateCentre(xIndex, index -> table.getCellRect(0, index + 1, true).getCenterX()),
            interpolateCentre(yIndex, index -> table.getCellRect(rows - 1 - index, 1, true).getCenterY()));
    }

    /** Earlier live points as fading dots joined by lines, under the current marker. */
    private void paintTrail(Graphics2D g2) {
        java.util.List<double[]> points = liveTrail();
        Point2D.Double previous = null;
        for (int i = 0; i < points.size(); i++) {
            double[] point = points.get(i);
            Point2D.Double pixel = cellPixel(point[0], point[1]);
            int alpha = (int) Math.round(255 * point[2]);
            if (previous != null && alpha > 0) {
                g2.setStroke(new BasicStroke(3f));
                g2.setColor(new Color(0, 0, 0, alpha)); // [tag:fixed_color] trail edge over the value gradient
                g2.drawLine((int) previous.x, (int) previous.y, (int) pixel.x, (int) pixel.y);
                g2.setStroke(new BasicStroke(1f));
                g2.setColor(new Color(255, 255, 255, alpha)); // [tag:fixed_color] trail core over the value gradient
                g2.drawLine((int) previous.x, (int) previous.y, (int) pixel.x, (int) pixel.y);
            }
            if (i < points.size() - 1 && alpha > 0) {
                Ellipse2D dot = new Ellipse2D.Double(pixel.x - TRAIL_DOT_RADIUS, pixel.y - TRAIL_DOT_RADIUS,
                    2 * TRAIL_DOT_RADIUS, 2 * TRAIL_DOT_RADIUS);
                g2.setColor(new Color(255, 255, 255, alpha)); // [tag:fixed_color] trail dot over the value gradient
                g2.fill(dot);
                g2.setColor(new Color(0, 0, 0, alpha)); // [tag:fixed_color] trail dot edge over the value gradient
                g2.draw(dot);
            }
            previous = pixel;
        }
        g2.setStroke(new BasicStroke(1f));
    }

    /**
     * The live operating point as fractional data-cell indexes into the displayed axes
     * (x along xBins, y along yBins), or null when there is nothing to show.
     */
    private Point2D.Double livePosition() {
        if (!(table.getModel() instanceof TuningTableModel)) {
            return null;
        }
        TuningTableModel model = (TuningTableModel) table.getModel();
        if (model.data.length == 0 || model.data[0].length == 0) {
            return null;
        }
        Double x = LiveOperatingPoint.axisPosition(model.xBins, model.data[0].length, live.value(0));
        Double y = LiveOperatingPoint.axisPosition(model.yBins, model.data.length, live.value(1));
        return x == null || y == null ? null : new Point2D.Double(x, y);
    }

    /** The table cell (row, column) nearest the live operating point, or null when none is shown. */
    Point liveCell() {
        Point2D.Double position = livePosition();
        if (position == null) {
            return null;
        }
        int rows = ((TuningTableModel) table.getModel()).data.length;
        return new Point(rows - 1 - (int) Math.round(position.y), (int) Math.round(position.x) + 1);
    }

    /**
     * Outlines the cell nearest the live operating point and puts a dot where the firmware
     * interpolates between the surrounding cells. Rows show the Y bins bottom-up.
     */
    private void paintLiveMarker(Graphics g) {
        Point cell = liveCell();
        if (cell == null) {
            return;
        }
        Point2D.Double position = livePosition();
        Point2D.Double centre = cellPixel(position.x, position.y);
        double x = centre.x;
        double y = centre.y;
        Rectangle bounds = table.getCellRect(cell.x, cell.y, true);
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            Graphics2D trailGraphics = (Graphics2D) g2.create();
            trailGraphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            paintTrail(trailGraphics);
            trailGraphics.dispose();
            // The marker looks the same in every theme: black-white-black rings stay visible on the
            // light cells of the light theme and the dark cells of the dark theme alike.
            g2.setColor(Color.BLACK); // [tag:fixed_color] live cell outline over the value gradient
            g2.drawRect(bounds.x, bounds.y, bounds.width - 1, bounds.height - 1);
            g2.drawRect(bounds.x + 2, bounds.y + 2, bounds.width - 5, bounds.height - 5);
            Color middleRing = Color.WHITE; // [tag:fixed_color] middle ring and dot core of the live marker
            g2.setColor(middleRing);
            g2.drawRect(bounds.x + 1, bounds.y + 1, bounds.width - 3, bounds.height - 3);
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            // A hollow dot, with the value redrawn over it, so the number under the live point stays readable.
            Ellipse2D dot = new Ellipse2D.Double(x - LIVE_DOT_RADIUS, y - LIVE_DOT_RADIUS,
                2 * LIVE_DOT_RADIUS, 2 * LIVE_DOT_RADIUS);
            g2.setStroke(new BasicStroke(4f));
            g2.setColor(Color.BLACK); // [tag:fixed_color] live point dot outline over the value gradient
            g2.draw(dot);
            g2.setStroke(new BasicStroke(2f));
            g2.setColor(middleRing);
            g2.draw(dot);
            paintCellTextWithHalo(g2, cell.x, cell.y);
        } finally {
            g2.dispose();
        }
    }

    /**
     * Draws the cell's value again, where its renderer put it, with a one-pixel halo in the opposite
     * text colour, so the live dot and trail under it do not hide the number.
     */
    private void paintCellTextWithHalo(Graphics2D g2, int row, int column) {
        Component rendered = table.prepareRenderer(table.getCellRenderer(row, column), row, column);
        if (!(rendered instanceof JLabel)) {
            return;
        }
        JLabel label = (JLabel) rendered;
        String text = label.getText();
        if (text == null || text.isEmpty()) {
            return;
        }
        Rectangle cell = table.getCellRect(row, column, false);
        Insets insets = label.getInsets();
        Rectangle view = new Rectangle(cell.x + insets.left, cell.y + insets.top,
            cell.width - insets.left - insets.right, cell.height - insets.top - insets.bottom);
        FontMetrics metrics = label.getFontMetrics(label.getFont());
        Rectangle textBounds = new Rectangle();
        String shown = SwingUtilities.layoutCompoundLabel(label, metrics, text, null,
            label.getVerticalAlignment(), label.getHorizontalAlignment(),
            label.getVerticalTextPosition(), label.getHorizontalTextPosition(),
            view, new Rectangle(), textBounds, 0);
        Graphics2D textGraphics = (Graphics2D) g2.create();
        try {
            Object desktopHints = Toolkit.getDefaultToolkit().getDesktopProperty("awt.font.desktophints");
            if (desktopHints instanceof java.util.Map) {
                textGraphics.addRenderingHints((java.util.Map<?, ?>) desktopHints);
            }
            textGraphics.setFont(label.getFont());
            int baseline = textBounds.y + metrics.getAscent();
            textGraphics.setColor(CalibrationColorPalette.foreground(label.getForeground()));
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    if (dx != 0 || dy != 0) {
                        textGraphics.drawString(shown, textBounds.x + dx, baseline + dy);
                    }
                }
            }
            textGraphics.setColor(label.getForeground());
            textGraphics.drawString(shown, textBounds.x, baseline);
        } finally {
            textGraphics.dispose();
        }
    }

    private static double interpolateCentre(double position, java.util.function.IntToDoubleFunction centre) {
        int from = (int) Math.floor(position);
        double fraction = position - from;
        double start = centre.applyAsDouble(from);
        return fraction == 0 ? start : start + fraction * (centre.applyAsDouble(from + 1) - start);
    }

    JPopupMenu orientationMenuFor(int column) {
        if (column != 0 || orientationNode == null) {
            return null;
        }
        JPopupMenu menu = new JPopupMenu();
        addOrientationOption(menu, "Flip X/Y axes", "flip_xy", flipAxes);
        addOrientationOption(menu, "Invert X axis", "invert_x", invertX);
        addOrientationOption(menu, "Invert Y axis", "invert_y", invertY);
        menu.addSeparator();
        JCheckBoxMenuItem stretch = new JCheckBoxMenuItem("Stretch rows to fill the window", stretchRows);
        stretch.setToolTipText("Taller cells when the window has room; applies to every table");
        stretch.addActionListener(event -> setStretchRows(stretch.isSelected()));
        menu.add(stretch);
        return menu;
    }

    void setStretchRows(boolean stretch) {
        stretchRows = stretch;
        orientationConfig.setBoolProperty(STRETCH_ROWS_PROPERTY, stretch);
        fitRowHeight();
    }

    /**
     * [tag:page_fills_window] Rows share the grid's height when the window has more room than
     * they need, up to {@link #MAX_ROW_STRETCH} times their natural height. The 3D preview, when
     * shown, takes that room instead.
     */
    void fitRowHeight() {
        int rows = table.getRowCount();
        int height = naturalRowHeight;
        if (stretchRows && rows > 0 && !mini3DView.isVisible()) {
            int available = tableScrollPane.getViewport().getHeight();
            height = Math.max(naturalRowHeight, Math.min(MAX_ROW_STRETCH * naturalRowHeight, available / rows));
        }
        if (height > 0 && table.getRowHeight() != height) {
            table.setRowHeight(height);
        }
    }

    /**
     * Shows the table again from its images, after the orientation changes or another table's
     * re-bin rewrote it ([tag:rebin_shared_axes]). The selection is cleared.
     */
    public void reloadFromImage() {
        if (currentIni == null || currentTableName == null || imageTarget == null) {
            return;
        }
        // Convert the current displayed targets back to source X/Y before applying the orientation.
        ConfigurationImage sourceX = flipAxes ? yAxisImageTarget : axisImageTarget;
        ConfigurationImage sourceY = flipAxes ? axisImageTarget : yAxisImageTarget;
        displayTable(currentIni, currentTableName, imageTarget, sourceX, sourceY);
    }

    private void addOrientationOption(JPopupMenu menu, String label, String key, boolean selected) {
        JCheckBoxMenuItem option = new JCheckBoxMenuItem(label, selected);
        option.addActionListener(event -> {
            if (!finishXAxisEdit(true) || !finishCellEdit(false)) {
                option.setSelected(!option.isSelected());
                return;
            }
            orientationNode.setBoolProperty(key, option.isSelected());
            reloadFromImage();
            onOrientationChange.run();
        });
        menu.add(option);
    }

    private void updatePreviewVisibility() {
        // Keep the grid usable in small dialogs. Large tables can scroll above the preview.
        Insets border = tableScrollPane.getInsets();
        int gridHeight = Math.min(320, table.getRowCount() * naturalRowHeight)
            + table.getTableHeader().getPreferredSize().height + border.top + border.bottom
            + (table.getScrollableTracksViewportWidth() ? 0
                : tableScrollPane.getHorizontalScrollBar().getPreferredSize().height);
        int availableHeight = tableContainer.getHeight();
        JViewport viewport = (JViewport) SwingUtilities.getAncestorOfClass(JViewport.class, tableContainer);
        if (viewport != null) {
            // Scrollable dialogs retain preferred height instead of filling a tall viewport.
            // Measure from the table's top in the dialog, independent of scrolling position.
            Point top = SwingUtilities.convertPoint(tableContainer, 0, 0, viewport.getView());
            availableHeight = viewport.getExtentSize().height - Math.max(0, top.y);
        }
        // A scrollable dialog keeps a short preview and scrolls to it; elsewhere it hides when it
        // does not fit below the table.
        boolean fits = viewport != null || availableHeight >= gridHeight + MIN_PREVIEW_HEIGHT;
        boolean visible = previewOn && previewEligible && !full3D
            && tableContainer.getWidth() >= 320 && fits;
        boolean sizeChanged = false;
        if (visible) {
            int previewHeight = Math.max(MIN_PREVIEW_HEIGHT, availableHeight - gridHeight);
            if (mini3DView.getPreferredSize().height != previewHeight
                || tableScrollPane.getPreferredSize().height != gridHeight) {
                mini3DView.setPreferredSize(new Dimension(320, previewHeight));
                tableScrollPane.setPreferredSize(new Dimension(
                    tableScrollPane.getPreferredSize().width, gridHeight));
                sizeChanged = true;
            }
        } else if (tableScrollPane.isPreferredSizeSet()) {
            tableScrollPane.setPreferredSize(null);
            sizeChanged = true;
        }
        if (mini3DView.isVisible() != visible) {
            mini3DView.setVisible(visible);
            sizeChanged = true;
            fitRowHeight();
        }
        if (sizeChanged) {
            gridPanel.revalidate();
            gridPanel.repaint();
        }
    }

    private void updateSurfaces(Double[][] data, Double[] xBins, Double[] yBins) {
        surface3DView.setData(data, xBins, yBins, minValue, maxValue);
        mini3DView.setData(data, xBins, yBins, minValue, maxValue);
        updateSurfaceLive();
        previewEligible = data.length >= 2 && data[0].length >= 2
            && Surface3DView.hasUsableAxis(xBins, data[0].length)
            && Surface3DView.hasUsableAxis(yBins, data.length);
        updatePreviewVisibility();
    }

    private void installAxisHighlighting() {
        TableCellRenderer headerRenderer = table.getTableHeader().getDefaultRenderer();
        table.getTableHeader().setDefaultRenderer((source, value, selected, focused, row, column) -> {
            Component renderer = headerRenderer.getTableCellRendererComponent(source, value, selected, focused, row, column);
            Color background = CalibrationColorPalette.axisBackground();
            renderer.setBackground(isActiveValueCell() && column == activeColumn()
                ? axisHighlight(background) : background);
            renderer.setForeground(CalibrationColorPalette.axisForeground());
            renderer.setFont(axisFont(table.getTableHeader().getFont()));
            UnburnedCellMark.apply(renderer, String.valueOf(value), burnedXAxisText(column),
                xAxisText(column, ramImage.get()), unburnedWording.get());
            return renderer;
        });
        table.getSelectionModel().addListSelectionListener(e -> repaintAxes());
        table.getColumnModel().getSelectionModel().addListSelectionListener(e -> repaintAxes());
    }

    private void repaintAxes() {
        table.repaint();
        table.getTableHeader().repaint();
        updateSurfaceSelection();
    }

    /** Shows the grid's selected cells on both 3D views; table rows are shown top-down. */
    private void updateSurfaceSelection() {
        if (!(table.getModel() instanceof TuningTableModel)) {
            return;
        }
        Double[][] data = ((TuningTableModel) table.getModel()).data;
        boolean[][] selection = null;
        for (int row : table.getSelectedRows()) {
            for (int column : table.getSelectedColumns()) {
                if (column > 0 && row < data.length && column - 1 < data[0].length
                    && table.isCellSelected(row, column)) {
                    if (selection == null) {
                        selection = new boolean[data.length][data[0].length];
                    }
                    selection[data.length - 1 - row][column - 1] = true;
                }
            }
        }
        surface3DView.setSelection(selection);
        mini3DView.setSelection(selection);
    }

    /**
     * Turns an INI {@code xyLabels} entry into display text, or null. Labels can be expressions that
     * name the selected load source, e.g. {@code {bitStringValue(veAxisLabels, veLoadSrc)}}; their
     * settings are read from whichever of the table's images holds that settings page.
     */
    private static Function<String, String> axisLabelResolver(IniFileModel ini, TableModel iniTable,
                                                              ConfigurationImage zImage,
                                                              ConfigurationImage xAxisImage,
                                                              ConfigurationImage yAxisImage) {
        Map<Integer, ConfigurationImage> imageByPage = new HashMap<>();
        putPageImage(imageByPage, ini, iniTable.getXBinsConstant(), xAxisImage);
        putPageImage(imageByPage, ini, iniTable.getYBinsConstant(), yAxisImage);
        putPageImage(imageByPage, ini, iniTable.getZBinsConstant(), zImage);
        Function<IniField, Double> settingValue = field -> {
            ConfigurationImage image = imageByPage.get(field.getPageIndex());
            boolean inside = image != null && field.getOffset() >= 0
                && field.getOffset() + field.getSize() <= image.getSize();
            return inside ? image.readNumericValue(field) : null;
        };
        ConfigurationImage mainPage = imageByPage.getOrDefault(0, zImage);
        return label -> {
            if (label == null || !TsStringFunction.containsStringFunction(label)) {
                return plainLabel(label);
            }
            String resolved = TsStringFunction.resolveDisplayLabelWithVariables(label, ini, mainPage,
                expression -> ExpressionEvaluator.resolveVariables(expression, ini, settingValue));
            return plainLabel(resolved);
        };
    }

    private static void putPageImage(Map<Integer, ConfigurationImage> imageByPage, IniFileModel ini,
                                     String fieldName, ConfigurationImage image) {
        if (fieldName == null || image == null) {
            return;
        }
        ini.findIniField(fieldName).ifPresent(field -> imageByPage.putIfAbsent(field.getPageIndex(), image));
    }

    /**
     * Corner header names, "row axis \ column axis", so tuners can tell which axis is which: the
     * resolved INI label; without one, the axis output channel, then the bins constant.
     */
    private static String axisName(String text, String channel, String binsConstant) {
        if (text != null) {
            return text;
        }
        if (channel != null && !channel.trim().isEmpty()) {
            return channel.trim();
        }
        return binsConstant == null ? "" : binsConstant;
    }

    /** INI axis labels and units can be expressions; only plain text is shown. */
    private static String plainLabel(String label) {
        if (label == null) {
            return null;
        }
        String text = label.trim();
        if (text.length() >= 2 && text.startsWith("\"") && text.endsWith("\"")) {
            text = text.substring(1, text.length() - 1).trim();
        }
        return text.isEmpty() || text.contains("{") || text.contains("@") ? null : text;
    }

    private int activeRow() {
        return table.getSelectionModel().getLeadSelectionIndex();
    }

    private int activeColumn() {
        return table.getColumnModel().getSelectionModel().getLeadSelectionIndex();
    }

    private boolean isActiveValueCell() {
        return activeRow() >= 0 && activeRow() < table.getRowCount()
            && activeColumn() > 0 && activeColumn() < table.getColumnCount()
            && table.isCellSelected(activeRow(), activeColumn());
    }

    private Color axisHighlight(Color background) {
        return CalibrationColorPalette.mix(background, CalibrationColorPalette.selection(), 0.25);
    }

    private Font axisFontBase;
    private Font axisFont;

    /** Axis values are bold, so they read as headers rather than as table values. */
    private Font axisFont(Font base) {
        if (base != axisFontBase) {
            axisFontBase = base;
            axisFont = base == null ? null : base.deriveFont(Font.BOLD);
        }
        return axisFont;
    }

    private void installKeyboardEditing() {
        // Only numeric entry starts replacement editing; letter shortcuts keep their actions.
        table.putClientProperty("JTable.autoStartsEdit", false);
        table.setFocusTraversalKeysEnabled(false);
        JTextField field = new JTextField();
        field.setHorizontalAlignment(SwingConstants.CENTER);
        DefaultCellEditor editor = new DefaultCellEditor(field) {
            @Override
            public boolean stopCellEditing() {
                if (!validateNumericEditor(field)) {
                    return false;
                }
                return super.stopCellEditing();
            }

            @Override
            public Component getTableCellEditorComponent(JTable source, Object value, boolean selected, int row, int column) {
                Component component = super.getTableCellEditorComponent(source, value, selected, row, column);
                field.setBorder(UIManager.getBorder("TextField.border"));
                field.setToolTipText("Enter to accept; Esc to cancel; Tab/Shift+Tab to accept and move; "
                    + "F2 for text-cursor navigation");
                field.selectAll();
                return component;
            }
        };
        table.setDefaultEditor(Object.class, editor);
        Action accept = new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (finishCellEdit(false)) {
                    table.requestFocusInWindow();
                }
            }
        };
        for (String key : new String[]{"ENTER", "shift ENTER"}) {
            bindKey(table, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, key, "acceptValue", accept);
            bindKey(field, JComponent.WHEN_FOCUSED, key, "acceptValue", accept);
        }
        bindKey(table, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, "F2", "editValue", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                commitPendingEntry();
                startCellEdit(true);
            }
        });
        Action cancel = new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                dropPendingEntry();
                if (table.isEditing()) {
                    table.getCellEditor().cancelCellEditing();
                }
                table.requestFocusInWindow();
            }
        };
        bindKey(table, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, "ESCAPE", "cancelValue", cancel);
        bindKey(field, JComponent.WHEN_FOCUSED, "ESCAPE", "cancelValue", cancel);
        // [tag:tune_undo_keys] Ctrl+Z first drops the typed value; the next one undoes the tune
        TuningToolbarWidget.bindUndoCancelsEntry(table, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT,
            this::isEntryPending, () -> cancel.actionPerformed(null));
        TuningToolbarWidget.bindUndoCancelsEntry(field, JComponent.WHEN_FOCUSED,
            this::isEntryPending, () -> cancel.actionPerformed(null));
        // Replaces JTable's own copy, which also copied the axis column and pasted nothing.
        Action copyCells = new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                copySelectedCells();
            }
        };
        Action pasteCells = new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                pasteIntoSelection();
            }
        };
        for (String modifier : new String[]{"ctrl", "meta"}) {
            bindKey(table, JComponent.WHEN_FOCUSED, modifier + " C", "copyCells", copyCells);
            bindKey(table, JComponent.WHEN_FOCUSED, modifier + " V", "pasteCells", pasteCells);
        }
        bindKey(table, JComponent.WHEN_FOCUSED, "ctrl INSERT", "copyCells", copyCells);
        bindKey(table, JComponent.WHEN_FOCUSED, "shift INSERT", "pasteCells", pasteCells);
        for (char digit = '0'; digit <= '9'; digit++) {
            bindNumericEntry(digit);
        }
        bindNumericEntry('.');
        bindNumericEntry(',');
        delta.bindOperatorKeys(table, () -> !viewMode && xAxisEditingColumn < 0, this::applyDeltaOperation);
        for (boolean backwards : new boolean[]{false, true}) {
            String key = backwards ? "BACK_SPACE" : "DELETE";
            bindKey(table, JComponent.WHEN_FOCUSED, key, key, new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    deleteFromCell(backwards);
                }
            });
        }
        FocusAdapter finishOnFocusLost = new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
                // Replacement entry keeps focus on the grid; F2 transfers it into the editor.
                if (e.getOppositeComponent() != table.getEditorComponent()) {
                    finishCellEdit(true);
                }
            }
        };
        table.addFocusListener(finishOnFocusLost);
        field.addFocusListener(finishOnFocusLost);
        table.getSelectionModel().addListSelectionListener(e -> resetSelectionInput());
        table.getColumnModel().getSelectionModel().addListSelectionListener(e -> resetSelectionInput());
        field.setFocusTraversalKeysEnabled(false);
        for (boolean backwards : new boolean[]{false, true}) {
            String key = backwards ? "shift TAB" : "TAB";
            Action move = new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    moveValueCell(backwards);
                }
            };
            bindKey(table, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, key, key, move);
            bindKey(field, JComponent.WHEN_FOCUSED, key, key, move);
            String focusKey = backwards ? "ctrl shift TAB" : "ctrl TAB";
            Action leave = new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    finishCellEdit(true);
                    if (backwards) {
                        table.transferFocusBackward();
                    } else {
                        table.transferFocus();
                    }
                }
            };
            bindKey(table, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, focusKey, focusKey, leave);
            bindKey(field, JComponent.WHEN_FOCUSED, focusKey, focusKey, leave);
        }
        installCellNavigation(field);
    }

    /**
     * [tag:pending_selection_entry] A selection changed other than by {@link JTable#changeSelection}
     * (Ctrl+A, a reload, code) drops the typed number rather than write it into cells it wasn't typed for.
     */
    private void resetSelectionInput() {
        if (!applyingSelectionInput) {
            dropPendingEntry();
        }
    }

    private boolean isEntryPending() {
        return table.isEditing() || !selectionInput.isEmpty();
    }

    private void dropPendingEntry() {
        if (!selectionInput.isEmpty()) {
            selectionInput = "";
            table.repaint();
        }
    }

    /** Writes the number typed into the selected cells as one undo step; nothing when none is typed. */
    private void commitPendingEntry() {
        String text = selectionInput;
        if (text.isEmpty()) {
            return;
        }
        selectionInput = "";
        table.repaint();
        if (viewMode || !(table.getModel() instanceof TuningTableModel)) {
            return;
        }
        double value;
        try {
            value = DecimalInput.parse(text);
        } catch (NumberFormatException e) {
            return;
        }
        if (!Double.isFinite(value)) {
            return;
        }
        TuningTableModel model = (TuningTableModel) table.getModel();
        int[] rows = table.getSelectedRows();
        boolean changed = false;
        for (int selectedRow : rows) {
            int row = model.data.length - 1 - selectedRow;
            for (int selectedColumn : getSelectedDataColumns()) {
                Double old = model.data[row][selectedColumn - 1];
                if (old == null || Double.compare(old, value) != 0) {
                    model.data[row][selectedColumn - 1] = value;
                    changed = true;
                }
            }
        }
        if (!changed) {
            return;
        }
        applyingSelectionInput = true;
        try {
            commitDiscreteEdit(model, rows, table.getSelectedColumns());
        } finally {
            applyingSelectionInput = false;
        }
    }

    private boolean startCellEdit(boolean focusEditor) {
        if (viewMode || !finishXAxisEdit(true)) {
            return false;
        }
        if (table.getSelectedRow() < 0 && table.getRowCount() > 0 && table.getColumnCount() > 1) {
            table.changeSelection(0, 1, false, false);
        }
        if (!table.isEditing() && (activeRow() < 0 || activeColumn() < 0
            || !table.isCellSelected(activeRow(), activeColumn())
            || !table.editCellAt(activeRow(), activeColumn()))) {
            return false;
        }
        if (focusEditor) {
            table.getEditorComponent().requestFocusInWindow();
        }
        return true;
    }

    private boolean finishCellEdit(boolean cancelInvalid) {
        commitPendingEntry();
        if (table.isEditing() && !table.getCellEditor().stopCellEditing()) {
            if (!cancelInvalid) {
                return false;
            }
            table.getCellEditor().cancelCellEditing();
        }
        return true;
    }

    private void bindNumericEntry(char character) {
        String name = "typeValue" + character;
        table.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(character), name);
        table.getActionMap().put(name, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (viewMode || !(table.getModel() instanceof TuningTableModel)) {
                    return;
                }
                if (table.isEditing()) {
                    ((JTextField) table.getEditorComponent()).replaceSelection(Character.toString(character));
                } else if (DecimalInput.isSeparator(character) && selectionInput.isEmpty()) {
                    adjustSelectedValuesByPrecision(1);
                } else if (table.getSelectedRowCount() * table.getSelectedColumnCount() > 1) {
                    if (DecimalInput.isSeparator(character) && (selectionInput.contains(".")
                        || ((TuningTableModel) table.getModel()).precision == 0)) {
                        return;
                    }
                    // the typed digits are kept with "." whichever separator was typed
                    typeIntoSelection(selectionInput + (DecimalInput.isSeparator(character) ? '.' : character));
                } else if (startCellEdit(false)) {
                    ((JTextField) table.getEditorComponent()).setText(Character.toString(character));
                }
            }
        });
    }

    DeltaControls getDeltaControlsForTests() {
        return delta;
    }

    JTextField getDeltaFieldForTests() {
        return delta.field;
    }

    /**
     * Applies Δ to every selected value cell, skipping the axis column: one edit with one
     * {@code onEdit}. Nothing changes when Δ is not a number, or for ÷ 0.
     */
    void applyDeltaOperation(DeltaOperation operation) {
        if (viewMode || full3D || !(table.getModel() instanceof TuningTableModel)) {
            return;
        }
        double delta = this.delta.value();
        if (Double.isNaN(delta) || !finishXAxisEdit(true) || !finishCellEdit(false)) {
            return;
        }
        selectionInput = "";
        TuningTableModel model = (TuningTableModel) table.getModel();
        int[] selectedRows = table.getSelectedRows();
        boolean changed = false;
        for (int selectedRow : selectedRows) {
            int row = model.data.length - 1 - selectedRow;
            for (int selectedColumn : getSelectedDataColumns()) {
                int column = selectedColumn - 1;
                Double old = model.data[row][column];
                double value = operation.apply(old == null ? Double.NaN : old, delta);
                if (old != null && Double.isFinite(old) && Double.isFinite(value) && Double.compare(old, value) != 0) {
                    model.data[row][column] = value;
                    changed = true;
                }
            }
        }
        if (changed) {
            commitDiscreteEdit(model, selectedRows, table.getSelectedColumns());
        }
    }

    /** [tag:pending_selection_entry] Shows {@code text} in the selected cells; the tune is unchanged. */
    private void typeIntoSelection(String text) {
        if (viewMode || getSelectedDataColumns().length == 0) {
            return;
        }
        if (!text.isEmpty()) {
            try {
                if (!Double.isFinite(DecimalInput.parse(text))) {
                    return;
                }
            } catch (NumberFormatException e) {
                return;
            }
        }
        selectionInput = text;
        table.repaint();
    }

    private void deleteFromCell(boolean backwards) {
        if (viewMode) {
            return;
        }
        if (table.isEditing()) {
            JTextField field = (JTextField) table.getEditorComponent();
            String action = backwards ? DefaultEditorKit.deletePrevCharAction : DefaultEditorKit.deleteNextCharAction;
            field.getActionMap().get(action).actionPerformed(new ActionEvent(field, ActionEvent.ACTION_PERFORMED, action));
        } else if (backwards && !selectionInput.isEmpty()) {
            typeIntoSelection(selectionInput.substring(0, selectionInput.length() - 1));
        } else if (startCellEdit(false)) {
            ((JTextField) table.getEditorComponent()).setText("");
        }
    }

    private void installCellNavigation(JTextField field) {
        for (String key : new String[]{"LEFT", "RIGHT", "UP", "DOWN", "HOME", "END", "ctrl HOME", "ctrl END"}) {
            for (boolean extend : new boolean[]{false, true}) {
                String stroke = (extend ? "shift " : "") + key;
                Action move = new AbstractAction() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        navigateCell(key, extend);
                    }
                };
                bindKey(table, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, stroke, stroke, move);
                if (key.equals("UP") || key.equals("DOWN")) {
                    bindKey(field, JComponent.WHEN_FOCUSED, stroke, stroke, move);
                }
            }
        }
    }

    private void navigateCell(String key, boolean extend) {
        if (!finishCellEdit(false) || table.getRowCount() == 0 || table.getColumnCount() <= 1) {
            return;
        }
        int row = Math.max(0, activeRow());
        int column = activeColumn() < 0 ? 1 : activeColumn();
        int firstColumn = column == 0 ? 0 : 1;
        switch (key) {
            case "LEFT": column = Math.max(firstColumn, column - 1); break;
            case "RIGHT": column = Math.min(table.getColumnCount() - 1, column + 1); break;
            case "UP": row = Math.max(0, row - 1); break;
            case "DOWN": row = Math.min(table.getRowCount() - 1, row + 1); break;
            case "HOME": column = 1; break;
            case "END": column = table.getColumnCount() - 1; break;
            case "ctrl HOME": row = 0; break;
            case "ctrl END": row = table.getRowCount() - 1; break;
        }
        table.changeSelection(row, column, false, extend);
        table.requestFocusInWindow();
    }

    private boolean validateNumericEditor(JTextField field) {
        try {
            if (Double.isFinite(DecimalInput.parse(field.getText()))) {
                return true;
            }
        } catch (NumberFormatException ignored) {
        }
        field.setBorder(BorderFactory.createLineBorder(TuningStyle.color("Console.ErrorText.foreground", Color.RED)));
        field.setToolTipText("Enter a finite number, or press Esc to cancel");
        return false;
    }

    private void installXAxisEditing() {
        xAxisEditor.setHorizontalAlignment(SwingConstants.CENTER);
        xAxisEditor.setVisible(false);
        xAxisEditor.setFocusTraversalKeysEnabled(false);
        table.getTableHeader().add(xAxisEditor);
        xAxisEditor.addFocusListener(new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
                finishXAxisEdit(true);
            }
        });
        bindKey(xAxisEditor, JComponent.WHEN_FOCUSED, "ENTER", "acceptAxis", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (finishXAxisEdit(true)) {
                    table.requestFocusInWindow();
                }
            }
        });
        Action cancelAxis = new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                finishXAxisEdit(false);
                table.requestFocusInWindow();
            }
        };
        bindKey(xAxisEditor, JComponent.WHEN_FOCUSED, "ESCAPE", "cancelAxis", cancelAxis);
        // [tag:tune_undo_keys]
        TuningToolbarWidget.bindUndoCancelsEntry(xAxisEditor, JComponent.WHEN_FOCUSED,
            () -> xAxisEditingColumn >= 0, () -> cancelAxis.actionPerformed(null));
        for (boolean backwards : new boolean[]{false, true}) {
            String key = backwards ? "shift TAB" : "TAB";
            bindKey(xAxisEditor, JComponent.WHEN_FOCUSED, key, key, new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    int column = xAxisEditingColumn;
                    if (column > 0 && finishXAxisEdit(true, true)) {
                        int count = Math.min(table.getColumnCount() - 1, xBinsField.getRows() * xBinsField.getCols());
                        startXAxisEdit(1 + Math.floorMod(column - 1 + (backwards ? -1 : 1), count));
                    }
                }
            });
        }
    }

    private void positionXAxisEditor() {
        if (xAxisEditingColumn > 0 && xAxisEditingColumn < table.getColumnCount()) {
            xAxisEditor.setBounds(table.getTableHeader().getHeaderRect(xAxisEditingColumn));
        }
    }

    private void startXAxisEdit(int column) {
        if (viewMode || xBinsField == null || axisImageTarget == null || column <= 0
            || column >= table.getColumnCount() || !(table.getModel() instanceof TuningTableModel)) {
            return;
        }
        TuningTableModel model = (TuningTableModel) table.getModel();
        if (model.xBins == null || column - 1 >= model.xBins.length || !finishXAxisEdit(true, true)
            || !finishCellEdit(false)) {
            return;
        }
        xAxisEditingColumn = column;
        xAxisEditor.setText(table.getColumnName(column));
        xAxisEditor.setFont(table.getFont());
        xAxisEditor.setBorder(UIManager.getBorder("TextField.border"));
        xAxisEditor.setToolTipText("Enter to accept; Esc to cancel; Tab/Shift+Tab to edit the next axis value");
        positionXAxisEditor();
        xAxisEditor.setVisible(true);
        xAxisEditor.selectAll();
        xAxisEditor.requestFocusInWindow();
        table.getTableHeader().repaint();
    }

    private boolean finishXAxisEdit(boolean commit) {
        return finishXAxisEdit(commit, false);
    }

    private boolean finishXAxisEdit(boolean commit, boolean keepEditorVisible) {
        if (xAxisEditingColumn < 0) {
            return true;
        }
        if (commit && !validateNumericEditor(xAxisEditor)) {
            return false;
        }
        int column = xAxisEditingColumn;
        xAxisEditingColumn = -1;
        // Moving between headers must not generate focus-loss events for the reused editor.
        if (!keepEditorVisible) {
            xAxisEditor.setVisible(false);
        }
        if (commit) {
            setAxisValue(true, column - 1, xAxisEditor.getText());
        }
        table.getTableHeader().repaint();
        return true;
    }

    private void bindKey(JComponent component, int condition, String key, String name, Action action) {
        component.getInputMap(condition).put(KeyStroke.getKeyStroke(key), name);
        component.getActionMap().put(name, action);
    }

    /**
     * Shows the large 3D surface in place of the grid, or the grid again. The grid's editing
     * buttons and shortcuts are off while the grid is hidden.
     */
    public void show3D(boolean show) {
        full3D = show;
        (show ? surfaceSegment : previewOn ? bothSegment : tableSegment).setSelected(true);
        cardLayout.show(tableContainer, show ? "3d" : "table");
        for (Component control : editControls) {
            control.setEnabled(!show);
        }
        updatePreviewVisibility();
    }

    /** "Table" or "Both": the grid, without or with the preview; the choice is remembered. */
    private void showGrid(boolean preview) {
        boolean changed = preview != previewOn;
        previewOn = preview;
        show3D(false);
        if (changed) {
            orientationConfig.setBoolProperty(PREVIEW_PROPERTY, preview);
            // Other open tables follow, and the window fits the new height.
            onOrientationChange.run();
        }
    }

    boolean is3DShown() {
        return full3D;
    }

    private Action tableShortcut(Action action) {
        return new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (!full3D && !table.isEditing() && xAxisEditingColumn < 0) {
                    commitPendingEntry();
                    action.actionPerformed(e);
                }
            }
        };
    }

    private void moveValueCell(boolean backwards) {
        int row = activeRow();
        int column = activeColumn();
        if (!finishCellEdit(false)) {
            return;
        }
        int columns = table.getColumnCount() - 1;
        int cells = table.getRowCount() * columns;
        if (cells <= 0) {
            return;
        }
        int index = row >= 0 && column > 0 ? row * columns + column - 1 : (backwards ? 0 : -1);
        index = Math.floorMod(index + (backwards ? -1 : 1), cells);
        table.changeSelection(index / columns, index % columns + 1, false, false);
        table.requestFocusInWindow();
    }

    /**
     * Mouse handling on the grid. A click also turns on wheel editing, which lasts until the
     * pointer leaves the table or focus moves elsewhere, so scrolling the page across the table
     * doesn't change values.
     */
    class TableMouse extends MouseAdapter {
        @Override
        public void mouseExited(MouseEvent e) {
            // Moving onto the cell editor also exits the table, but stays inside its bounds.
            if (!table.contains(e.getPoint())) {
                wheelEditing = false;
            }
        }

        @Override
        public void mousePressed(MouseEvent e) {
            wheelEditing = true;
            commitPendingEntry();
            int row = table.rowAtPoint(e.getPoint());
            int col = table.columnAtPoint(e.getPoint());
            if (row != -1 && col != -1) {
                if (table.isCellSelected(row, col)) {
                    // If cell is already selected, we want to keep selection as is
                    // Standard JTable would clear other selections on click.
                    // However, we must be careful not to break standard selection (Shift/Ctrl)
                    if (!e.isControlDown() && !e.isShiftDown()) {
                        // If we click an already selected cell without modifiers,
                        // we usually expect it to become the ONLY selected cell in standard JTable.
                        // But the user said "keep selection selected until click on a cell outside of selection"
                        e.consume();
                    }
                }
            }
        }
    }

    private void handleTableWheel(MouseWheelEvent event) {
        if (!wheelEditing) {
            scrollEnclosingPane(event);
            return;
        }
        // Handle the wheel here so the scroll pane doesn't also scroll independently.
        event.consume();
        if (table.isEditing() || xAxisEditingColumn >= 0 || event.getWheelRotation() == 0) {
            return;
        }
        commitPendingEntry();
        if (!event.isControlDown()) {
            adjustValuesWithWheel(event);
            return;
        }
        if (!isActiveValueCell()) {
            return;
        }
        int row = Math.max(0, Math.min(table.getRowCount() - 1, activeRow() + event.getWheelRotation()));
        if (row != activeRow()) {
            // changeSelection also scrolls the selected cell into view.
            table.changeSelection(row, activeColumn(), false, false);
        }
    }

    /**
     * Hands the wheel to the nearest enclosing scroll pane that scrolls in the wheel's direction
     * (vertical, or horizontal with Shift): the table's own when the grid is clipped, otherwise the
     * page around it. AWT does not pass a wheel event on from a scroll pane that ignores it, and a
     * grid that only scrolls sideways would take a plain wheel turn meant for the page, so this
     * picks the pane itself.
     */
    private void scrollEnclosingPane(MouseWheelEvent event) {
        Component source = event.getComponent();
        for (Container parent = source.getParent(); parent != null; parent = parent.getParent()) {
            if (!(parent instanceof JScrollPane)) {
                continue;
            }
            JScrollPane pane = (JScrollPane) parent;
            JScrollBar bar = event.isShiftDown() ? pane.getHorizontalScrollBar() : pane.getVerticalScrollBar();
            if (pane.isWheelScrollingEnabled() && bar != null && bar.isVisible()) {
                MouseWheelEvent converted = (MouseWheelEvent) SwingUtilities.convertMouseEvent(source, event, parent);
                parent.dispatchEvent(converted);
                if (converted.isConsumed()) {
                    event.consume();
                    return;
                }
            }
        }
    }

    private void adjustValuesWithWheel(MouseWheelEvent event) {
        // One adjustment per event, regardless of rotation magnitude or pointer position.
        int direction = event.getWheelRotation() > 0 ? -1 : 1;
        adjustSelectedValuesByPrecision(direction * (event.isShiftDown() ? 3 : 1));
    }

    private void adjustSelectedValuesByPrecision(int steps) {
        if (table.getModel() instanceof TuningTableModel) {
            TuningTableModel model = (TuningTableModel) table.getModel();
            adjustSelectedValues(steps * Math.pow(10, -model.precision));
        }
    }

    private void adjustSelectedValues(double delta) {
        if (viewMode || !(table.getModel() instanceof TuningTableModel)) {
            return;
        }
        TuningTableModel model = (TuningTableModel) table.getModel();
        int[] selectedRows = table.getSelectedRows();
        int[] selectedColumns = getSelectedDataColumns();
        boolean changed = false;
        for (int selectedRow : selectedRows) {
            int row = model.data.length - 1 - selectedRow;
            for (int selectedColumn : selectedColumns) {
                int column = selectedColumn - 1;
                Double old = model.data[row][column];
                if (old == null || !Double.isFinite(old)) {
                    continue;
                }
                double value = old + delta;
                if (Double.isFinite(value) && Double.compare(old, value) != 0) {
                    model.data[row][column] = value;
                    changed = true;
                }
            }
        }
        if (changed) {
            commitEdit(model, selectedRows, table.getSelectedColumns());
        }
    }

    protected void setValue(double value, int[] selectedRows, int[] selectedCols) {
        TuningTableModel model = (TuningTableModel) table.getModel();

        for (int row : selectedRows) {
            for (int col : selectedCols) {
                if (col == 0) {
                    continue; // Skip axis column
                }
                int reversedRowIndex = model.data.length - 1 - row;
                model.data[reversedRowIndex][col - 1] = value;
            }
        }
        commitEdit(model, selectedRows, selectedCols);
    }

    /** The clipboard Ctrl+C and Ctrl+V use; tests swap in a private one. */
    Supplier<Clipboard> clipboard = () -> Toolkit.getDefaultToolkit().getSystemClipboard();

    /**
     * Ctrl+C: the selected value cells as tab-separated rows, top row first, as displayed;
     * spreadsheets and other tables paste it as a block. The axis column is left out.
     */
    void copySelectedCells() {
        String text = selectedCellsText();
        if (text == null) {
            return;
        }
        try {
            clipboard.get().setContents(new StringSelection(text), null);
        } catch (HeadlessException | IllegalStateException ignored) {
            // no clipboard, or another application holds it
        }
    }

    String selectedCellsText() {
        if (!(table.getModel() instanceof TuningTableModel) || !finishCellEdit(false)) {
            return null;
        }
        int[] rows = table.getSelectedRows();
        int[] columns = getSelectedDataColumns();
        if (rows.length == 0 || columns.length == 0) {
            return null;
        }
        StringBuilder text = new StringBuilder();
        for (int row : rows) {
            for (int i = 0; i < columns.length; i++) {
                if (i > 0) {
                    text.append('\t');
                }
                text.append(table.getModel().getValueAt(row, columns[i]));
            }
            text.append('\n');
        }
        return text.toString();
    }

    /** Ctrl+V: pastes the clipboard's text block with its top-left value in the selected cell. */
    void pasteIntoSelection() {
        if (viewMode) {
            return;
        }
        String text;
        try {
            Clipboard source = clipboard.get();
            if (!source.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
                return;
            }
            text = (String) source.getData(DataFlavor.stringFlavor);
        } catch (HeadlessException | IllegalStateException | UnsupportedFlavorException | java.io.IOException e) {
            return;
        }
        pasteCells(text);
    }

    /**
     * Writes a block of values (rows on lines, cells separated by tabs, or by spaces when a line
     * has no tab) starting at the top-left selected value cell; what falls outside the table is
     * dropped and empty cells keep their value. A single value fills the whole selection.
     * Nothing changes when any cell is not a number.
     *
     * @return whether any value changed
     */
    boolean pasteCells(String text) {
        if (viewMode || text == null || !(table.getModel() instanceof TuningTableModel)
            || !finishCellEdit(false)) {
            return false;
        }
        Double[][] block = parseCellBlock(text);
        if (block == null || block.length == 0) {
            return false;
        }
        TuningTableModel model = (TuningTableModel) table.getModel();
        int[] selectedRows = table.getSelectedRows();
        int[] selectedColumns = getSelectedDataColumns();
        if (selectedRows.length == 0 || table.getSelectedColumnCount() == 0) {
            return false;
        }
        int firstRow = selectedRows[0];
        // an axis-only selection pastes into the first value column beside it
        int firstColumn = selectedColumns.length == 0 ? 1 : selectedColumns[0];
        boolean fill = block.length == 1 && block[0].length == 1 && block[0][0] != null;
        int rowCount = fill ? selectedRows.length : Math.min(block.length, model.getRowCount() - firstRow);
        int columnCount = 0;
        if (fill) {
            columnCount = Math.max(1, selectedColumns.length);
        } else {
            for (Double[] line : block) {
                columnCount = Math.max(columnCount, line.length);
            }
            columnCount = Math.min(columnCount, model.getColumnCount() - firstColumn);
        }
        int[] rows = new int[rowCount];
        int[] columns = new int[columnCount];
        for (int i = 0; i < rowCount; i++) {
            rows[i] = fill ? selectedRows[i] : firstRow + i;
        }
        for (int i = 0; i < columnCount; i++) {
            columns[i] = fill && selectedColumns.length > 0 ? selectedColumns[i] : firstColumn + i;
        }
        boolean changed = false;
        for (int i = 0; i < rowCount; i++) {
            int row = model.data.length - 1 - rows[i];
            Double[] line = fill ? block[0] : block[i];
            for (int j = 0; j < columnCount; j++) {
                Double value = fill ? line[0] : j < line.length ? line[j] : null;
                if (value != null && !value.equals(model.data[row][columns[j] - 1])) {
                    model.data[row][columns[j] - 1] = value;
                    changed = true;
                }
            }
        }
        if (changed) {
            selectionInput = "";
            commitDiscreteEdit(model, rows, columns);
        }
        return changed;
    }

    /** Rows of cell values, null where a cell is empty; null when a cell is not a finite number. */
    static Double[][] parseCellBlock(String text) {
        String[] lines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        int count = lines.length;
        while (count > 0 && lines[count - 1].trim().isEmpty()) {
            count--;
        }
        Double[][] block = new Double[count][];
        for (int i = 0; i < count; i++) {
            String line = lines[i];
            String[] cells = line.indexOf('\t') >= 0 ? line.split("\t", -1) : line.trim().split("\\s+");
            block[i] = new Double[cells.length];
            for (int j = 0; j < cells.length; j++) {
                String cell = cells[j].trim();
                if (cell.isEmpty()) {
                    continue;
                }
                try {
                    double value = DecimalInput.parse(cell);
                    if (!Double.isFinite(value)) {
                        return null;
                    }
                    block[i][j] = value;
                } catch (NumberFormatException e) {
                    return null;
                }
            }
        }
        return block;
    }

    public void setOnEdit(Runnable onEdit) {
        this.onEdit = onEdit;
    }

    public void setOnOrientationChange(Runnable onOrientationChange) {
        this.onOrientationChange = onOrientationChange;
    }

    private ArrayIniField editableAxisField(IniFileModel ini, String name) {
        Optional<IniField> field = ini.findIniField(name);
        // PC variable bins are fixed by the INI and have no tune storage
        if (field.isPresent() && field.get() instanceof ArrayIniField
            && !(field.get() instanceof PcVariableArrayIniField)) {
            ArrayIniField array = (ArrayIniField) field.get();
            if (array.getRows() == 1 || array.getCols() == 1) {
                return array;
            }
        }
        return null;
    }

    private void setAxisValue(boolean xAxis, int index, Object value) {
        ArrayIniField field = xAxis ? xBinsField : yBinsField;
        ConfigurationImage target = xAxis ? axisImageTarget : yAxisImageTarget;
        if (viewMode || field == null || target == null || value == null
            || !(table.getModel() instanceof TuningTableModel)) {
            return;
        }
        TuningTableModel model = (TuningTableModel) table.getModel();
        Double[] bins = xAxis ? model.xBins : model.yBins;
        if (bins == null || index < 0 || index >= bins.length) {
            return;
        }
        double number;
        try {
            number = DecimalInput.parse(value.toString());
        } catch (NumberFormatException e) {
            return;
        }
        if (!Double.isFinite(number)) {
            return;
        }
        // [tag:table_cell_range] stop at the axis's INI min/max instead of wrapping in integer storage
        number = Math.max(xAxis ? xAxisMin : yAxisMin, Math.min(xAxis ? xAxisMax : yAxisMax, number));
        int storedIndex = (xAxis ? invertX : invertY) ? bins.length - 1 - index : index;
        int row = field.getRows() == 1 ? 0 : storedIndex;
        int column = field.getRows() == 1 ? storedIndex : 0;
        // Encode only the edited element, then display the actual stored precision.
        int offset = field.getOffset(row, column);
        ConfigurationImage candidate = target.clone();
        ConfigurationImage.setScalarValue(candidate.getByteBuffer(offset, field.getType().getStorageSize()),
            field.getType(), Double.toString(number), com.rusefi.config.Field.NO_BIT_OFFSET, field.getMultiplier(), 0);
        double encoded = ConfigurationImageGetterSetter.getArrayValues(field, candidate)[row][column];
        if (!Double.isFinite(encoded) || Double.compare(bins[index], encoded) == 0) {
            return;
        }
        System.arraycopy(candidate.getContent(), offset, target.getContent(), offset,
            field.getType().getStorageSize());
        bins[index] = encoded;
        if (xAxis) {
            table.getColumnModel().getColumn(index + 1).setHeaderValue(model.getColumnName(index + 1));
            fitColumnWidths();
            table.getTableHeader().repaint();
        } else {
            model.fireTableCellUpdated(model.data.length - 1 - index, 0);
        }
        updateSurfaces(model.data, model.xBins, model.yBins);
        if (onEdit != null) {
            onEdit.run();
        }
    }

    /**
     * Re-binning: new breakpoints for the shown axes, in displayed order (null keeps an axis), with
     * every value resampled from the current table by the firmware's lookup
     * ([tag:rebin_firmware_lookup]), so the engine sees the same values at every operating point.
     * Values are resampled at the breakpoints as stored, after rounding. Axes and values are written
     * together as one edit with one {@code onEdit}, or nothing is written.
     *
     * @return why nothing could be written, or null when the table was re-binned or left unchanged
     */
    String applyRebin(Double[] newX, Double[] newY) {
        String unavailable = rebinUnavailable();
        if (unavailable != null) {
            return unavailable;
        }
        if (!finishXAxisEdit(true) || !finishCellEdit(false)) {
            return "Finish or cancel the value being edited first";
        }
        TuningTableModel model = (TuningTableModel) table.getModel();
        RebinAxis x = prepareRebinX(model, newX);
        RebinAxis y = prepareRebinY(model, newY);
        if (x.error != null) {
            return x.error;
        }
        if (y.error != null) {
            return y.error;
        }
        if (!x.changed && !y.changed) {
            return null;
        }
        // Resample as stored: flip_xy swaps which shown axis is the stored X.
        RebinAxis storedX = flipAxes ? y : x;
        RebinAxis storedY = flipAxes ? x : y;
        Double[][] resampled = TableRebin.resample(storedX.oldStored, storedY.oldStored,
            toStoredData(model.data), storedX.newStored, storedY.newStored);
        Double[][] oriented = orientData(resampled);
        TableModel iniTable = currentIni.getTable(currentTableName);
        Map<String, Double[][]> changedAxes = new HashMap<>();
        if (storedX.changed) {
            changedAxes.put(iniTable.getXBinsConstant(), new Double[][]{storedX.oldStored, storedX.newStored});
        }
        if (storedY.changed) {
            changedAxes.put(iniTable.getYBinsConstant(), new Double[][]{storedY.oldStored, storedY.newStored});
        }
        Map<ArrayIniField, Double[][]> sharedValues = resampleSharedTables(changedAxes);

        x.write();
        y.write();
        for (Map.Entry<ArrayIniField, Double[][]> shared : sharedValues.entrySet()) {
            ConfigurationImageGetterSetter.setArrayValues(shared.getKey(), imageTarget, shared.getValue());
        }
        for (int row = 0; row < model.data.length; row++) {
            System.arraycopy(oriented[row], 0, model.data[row], 0, model.data[row].length);
        }
        if (x.changed) {
            System.arraycopy(orientAxis(x.newStored, invertX), 0, model.xBins, 0, model.xBins.length);
            for (int column = 1; column < table.getColumnCount(); column++) {
                table.getColumnModel().getColumn(column).setHeaderValue(model.getColumnName(column));
            }
            table.getTableHeader().repaint();
        }
        if (y.changed) {
            System.arraycopy(orientAxis(y.newStored, invertY), 0, model.yBins, 0, model.yBins.length);
        }
        commitDiscreteEdit(model, table.getSelectedRows(), table.getSelectedColumns());
        if (!sharedValues.isEmpty()) {
            onSharedTablesEdit.run();
        }
        return null;
    }

    /** Runs after a re-bin rewrote other tables, so views of them on the same page reload. */
    public void setOnSharedTablesEdit(Runnable onSharedTablesEdit) {
        this.onSharedTablesEdit = onSharedTablesEdit;
    }

    /** Other tables and curves that use one of this table's stored axes. */
    static final class SharedAxisUsers {
        /** Re-binned with this table: values in the same tune page, axes that fit. */
        final java.util.List<String> rebinned = new java.util.ArrayList<>();
        /** Not changed, and no longer lined up after a re-bin: learned or other-page values, curves. */
        final java.util.List<String> kept = new java.util.ArrayList<>();
    }

    /**
     * [tag:rebin_shared_axes] Every other table using the stored axis {@code constant}: tables whose
     * values sit in this table's image are re-binned with it, so the engine still sees the same values;
     * the others (LTFT trims learned on another page, curves) are listed, since they stop lining up.
     */
    SharedAxisUsers sharedAxisUsers(String constant) {
        SharedAxisUsers users = new SharedAxisUsers();
        if (currentIni == null || constant == null) {
            return users;
        }
        java.util.Set<String> seenValues = new java.util.HashSet<>();
        seenValues.add(zBinsField == null ? null : zBinsField.getName());
        for (TableModel other : currentIni.getTables().values()) {
            if (!constant.equals(other.getXBinsConstant()) && !constant.equals(other.getYBinsConstant())) {
                continue;
            }
            if (!seenValues.add(other.getZBinsConstant())) {
                continue;
            }
            String title = other.getTitle() == null ? other.getTableId() : other.getTitle();
            (sharedValuesField(other) != null ? users.rebinned : users.kept).add(title);
        }
        for (CurveModel curve : currentIni.getCurves().values()) {
            if (constant.equals(curve.getxBins())) {
                users.kept.add(curve.getTitle() == null ? curve.getCurveId() : curve.getTitle());
            }
        }
        // the INI model does not keep its order: "cyl 2" before "cyl 10"
        users.rebinned.sort(TuningTableView::compareTitles);
        users.kept.sort(TuningTableView::compareTitles);
        return users;
    }

    /** Compares runs of digits as numbers and the rest ignoring case. */
    static int compareTitles(String a, String b) {
        java.util.regex.Matcher left = TITLE_PART.matcher(a);
        java.util.regex.Matcher right = TITLE_PART.matcher(b);
        while (left.find() && right.find()) {
            String l = left.group();
            String r = right.group();
            int result = Character.isDigit(l.charAt(0)) && Character.isDigit(r.charAt(0))
                ? new java.math.BigInteger(l).compareTo(new java.math.BigInteger(r))
                : l.compareToIgnoreCase(r);
            if (result != 0) {
                return result;
            }
        }
        return Integer.compare(a.length(), b.length());
    }

    private static final java.util.regex.Pattern TITLE_PART = java.util.regex.Pattern.compile("\\d+|\\D+");

    /** The values of a table sharing an axis, when they can be re-binned in this table's image; else null. */
    private ArrayIniField sharedValuesField(TableModel other) {
        if (zBinsField == null || imageTarget == null) {
            return null;
        }
        Optional<IniField> field = currentIni.findIniField(other.getZBinsConstant());
        if (!field.isPresent() || !(field.get() instanceof ArrayIniField)
            || field.get() instanceof PcVariableArrayIniField
            || field.get().getPageIndex() != zBinsField.getPageIndex()
            || field.get().getOffset() < 0 || field.get().getOffset() + field.get().getSize() > imageTarget.getSize()) {
            return null;
        }
        ArrayIniField values = (ArrayIniField) field.get();
        Double[] xBins = sharedTableBins(other.getXBinsConstant());
        Double[] yBins = sharedTableBins(other.getYBinsConstant());
        if (xBins == null || yBins == null || xBins.length != values.getCols() || yBins.length != values.getRows()) {
            return null;
        }
        return values;
    }

    private Double[] sharedTableBins(String constant) {
        Optional<IniField> field = constant == null ? Optional.empty() : currentIni.findIniField(constant);
        if (!field.isPresent() || (!(field.get() instanceof PcVariableArrayIniField)
            && field.get().getPageIndex() != zBinsField.getPageIndex())) {
            return null;
        }
        return extractAxisBins(currentIni, constant, imageTarget);
    }

    /** The re-binned values of every other table sharing a changed stored axis, by values field. */
    private Map<ArrayIniField, Double[][]> resampleSharedTables(Map<String, Double[][]> changedAxes) {
        Map<ArrayIniField, Double[][]> result = new java.util.LinkedHashMap<>();
        java.util.Set<String> seenValues = new java.util.HashSet<>();
        seenValues.add(zBinsField.getName());
        for (TableModel other : currentIni.getTables().values()) {
            Double[][] xChange = changedAxes.get(other.getXBinsConstant());
            Double[][] yChange = changedAxes.get(other.getYBinsConstant());
            if (xChange == null && yChange == null) {
                continue;
            }
            ArrayIniField values = sharedValuesField(other);
            if (values == null || !seenValues.add(values.getName())) {
                continue;
            }
            Double[] oldX = xChange != null ? xChange[0] : sharedTableBins(other.getXBinsConstant());
            Double[] newX = xChange != null ? xChange[1] : oldX;
            Double[] oldY = yChange != null ? yChange[0] : sharedTableBins(other.getYBinsConstant());
            Double[] newY = yChange != null ? yChange[1] : oldY;
            result.put(values, TableRebin.resample(oldX, oldY,
                ConfigurationImageGetterSetter.getArrayValues(values, imageTarget), newX, newY));
        }
        return result;
    }

    /** What {@link #applyRebin} would refuse, without writing anything; null when it would apply. */
    String checkRebin(Double[] newX, Double[] newY) {
        String unavailable = rebinUnavailable();
        if (unavailable != null) {
            return unavailable;
        }
        TuningTableModel model = (TuningTableModel) table.getModel();
        String error = prepareRebinX(model, newX).error;
        return error != null ? error : prepareRebinY(model, newY).error;
    }

    private String rebinUnavailable() {
        if (viewMode || !(table.getModel() instanceof TuningTableModel) || imageTarget == null
            || zBinsField == null) {
            return "This table cannot be edited";
        }
        return null;
    }

    private RebinAxis prepareRebinX(TuningTableModel model, Double[] newX) {
        return RebinAxis.prepare("X", xBinsField, axisImageTarget, model.xBins, newX, invertX, model.data[0].length);
    }

    private RebinAxis prepareRebinY(TuningTableModel model, Double[] newY) {
        return RebinAxis.prepare("Y", yBinsField, yAxisImageTarget, model.yBins, newY, invertY, model.data.length);
    }

    /**
     * The Rebin dialog's content. It lists each axis low to high as stored, so its breakpoint
     * numbers match the error messages; inverted axes are turned back to shown order here.
     */
    RebinPanel createRebinPanel() {
        TuningTableModel model = (TuningTableModel) table.getModel();
        boolean xEditable = xBinsField != null && axisImageTarget != null && model.xBins != null
            && model.xBins.length == model.data[0].length;
        boolean yEditable = yBinsField != null && yAxisImageTarget != null && model.yBins != null
            && model.yBins.length == model.data.length;
        TableModel iniTable = currentIni.getTable(currentTableName);
        String storedXConstant = iniTable == null ? null : iniTable.getXBinsConstant();
        String storedYConstant = iniTable == null ? null : iniTable.getYBinsConstant();
        SharedAxisUsers xShared = sharedAxisUsers(flipAxes ? storedYConstant : storedXConstant);
        SharedAxisUsers yShared = sharedAxisUsers(flipAxes ? storedXConstant : storedYConstant);
        return new RebinPanel(
            new RebinPanel.Axis("X axis: " + shownXName, model.xBins == null ? null : orientAxis(model.xBins, invertX),
                model.xPrecision, xEditable, xShared.rebinned, xShared.kept),
            new RebinPanel.Axis("Y axis: " + shownYName, model.yBins == null ? null : orientAxis(model.yBins, invertY),
                model.yPrecision, yEditable, yShared.rebinned, yShared.kept),
            (x, y) -> checkRebin(shownRebinOrder(x, invertX), shownRebinOrder(y, invertY)));
    }

    private Double[] shownRebinOrder(Double[] stored, boolean inverted) {
        return stored == null ? null : orientAxis(stored, inverted);
    }

    /** Test seam: shows the dialog and returns whether the user accepted it. */
    protected boolean showRebinDialog(RebinPanel panel) {
        return panel.showDialog(table, "Rebin " + title);
    }

    private void showRebin() {
        if (rebinUnavailable() != null || !finishXAxisEdit(true) || !finishCellEdit(false)) {
            return;
        }
        RebinPanel panel = createRebinPanel();
        if (!showRebinDialog(panel)) {
            return;
        }
        String error = applyRebin(shownRebinOrder(panel.storedX(), invertX), shownRebinOrder(panel.storedY(), invertY));
        if (error != null) {
            JOptionPane.showMessageDialog(table, error, "Rebin", JOptionPane.WARNING_MESSAGE);
        }
    }

    /** One shown axis of a re-bin: its breakpoints as stored, before and after encoding. */
    private static final class RebinAxis {
        String error;
        boolean changed;
        /** Breakpoints in stored order; bin indexes when the table has no such axis. */
        Double[] oldStored;
        Double[] newStored;
        private ArrayIniField field;
        private ConfigurationImage target;
        private ConfigurationImage candidate;

        static RebinAxis prepare(String name, ArrayIniField field, ConfigurationImage target, Double[] shownBins,
                                 Double[] requested, boolean inverted, int count) {
            RebinAxis axis = new RebinAxis();
            if (shownBins != null && shownBins.length != count) {
                // an INI axis that does not match the table: resample by bin index, never edit it
                shownBins = null;
                field = null;
            }
            axis.oldStored = shownBins == null ? indexBins(count) : reverseIf(shownBins, inverted);
            axis.newStored = axis.oldStored;
            if (requested == null || java.util.Arrays.equals(requested, shownBins)) {
                return axis;
            }
            if (field == null || target == null || shownBins == null) {
                axis.error = "The " + name + " axis breakpoints are fixed and cannot be changed";
                return axis;
            }
            if (requested.length != shownBins.length) {
                axis.error = String.format(java.util.Locale.ROOT, "The %s axis needs %d breakpoints",
                    name, shownBins.length);
                return axis;
            }
            Double[] stored = reverseIf(requested, inverted);
            double min = limit(field.getMin(), Double.NEGATIVE_INFINITY);
            double max = limit(field.getMax(), Double.POSITIVE_INFINITY);
            String error = TableRebin.axisError(stored, min, max);
            if (error == null) {
                // Rounding to the stored precision can merge neighbours: check what will be stored.
                axis.candidate = target.clone();
                ConfigurationImageGetterSetter.setArrayValues(field, axis.candidate, stored);
                axis.newStored = flatten(ConfigurationImageGetterSetter.getArrayValues(field, axis.candidate));
                error = TableRebin.axisError(axis.newStored, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY);
                if (error != null) {
                    error += " once stored with the axis precision";
                }
            }
            if (error != null) {
                axis.error = name + " axis: " + error;
                return axis;
            }
            axis.field = field;
            axis.target = target;
            axis.changed = !java.util.Arrays.equals(axis.newStored, axis.oldStored);
            return axis;
        }

        void write() {
            if (changed) {
                int size = field.getSize();
                System.arraycopy(candidate.getContent(), field.getOffset(), target.getContent(), field.getOffset(), size);
            }
        }

        private static double limit(String text, double fallback) {
            try {
                return text == null ? fallback : Double.parseDouble(text.trim());
            } catch (NumberFormatException e) {
                // an expression limit: the dialog cannot check it
                return fallback;
            }
        }

        private static Double[] indexBins(int count) {
            Double[] bins = new Double[count];
            for (int i = 0; i < count; i++) {
                bins[i] = (double) i;
            }
            return bins;
        }

        private static Double[] reverseIf(Double[] bins, boolean reverse) {
            Double[] result = bins.clone();
            if (reverse) {
                for (int i = 0; i < bins.length; i++) {
                    result[i] = bins[bins.length - 1 - i];
                }
            }
            return result;
        }

        private static Double[] flatten(Double[][] values) {
            Double[] result = new Double[values.length * values[0].length];
            int index = 0;
            for (Double[] row : values) {
                for (Double value : row) {
                    result[index++] = value;
                }
            }
            return result;
        }
    }

    private boolean writeBackZBins(TuningTableModel model) {
        if (imageTarget == null || zBinsField == null) {
            return false;
        }
        clampToCellRange(model.data);
        ConfigurationImageGetterSetter.setArrayValues(zBinsField, imageTarget, toStoredData(model.data));
        Double[][] encodedValues = orientData(ConfigurationImageGetterSetter.getArrayValues(zBinsField, imageTarget));
        for (int row = 0; row < model.data.length; row++) {
            System.arraycopy(encodedValues[row], 0, model.data[row], 0, model.data[row].length);
        }
        return true;
    }

    /**
     * [tag:table_cell_range] Every edit (Δ, typing, paste, interpolate, smooth) is stored through
     * {@link #writeBackZBins}: a value outside the range would otherwise wrap around in its integer
     * storage, so −1 in an unsigned table would read back as 255.
     */
    private void clampToCellRange(Double[][] data) {
        for (Double[] row : data) {
            for (int column = 0; column < row.length; column++) {
                Double value = row[column];
                if (value != null && Double.isFinite(value)) {
                    row[column] = Math.max(cellMin, Math.min(cellMax, value));
                }
            }
        }
    }

    /** The lower or upper bound a breakpoint of this axis may take: its INI limit within its storage. */
    private static double axisLimit(ArrayIniField field, IniFileModel ini, ConfigurationImage image, boolean upper) {
        if (field == null) {
            return upper ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY;
        }
        if (upper) {
            return Math.min(resolveLimit(field.getMax(), ini, image, Double.POSITIVE_INFINITY), storageLimit(field, true));
        }
        return Math.max(resolveLimit(field.getMin(), ini, image, Double.NEGATIVE_INFINITY), storageLimit(field, false));
    }

    /** An INI limit, numeric or an expression; {@code fallback} when it cannot be evaluated. */
    private static double resolveLimit(String raw, IniFileModel ini, ConfigurationImage image, double fallback) {
        if (raw == null) {
            return fallback;
        }
        Double value = ExpressionEvaluator.evaluateNumericExpression(raw, ini, image);
        if (value == null) {
            value = ExpressionEvaluator.tryEvaluate(raw);
        }
        return value != null && Double.isFinite(value) ? value : fallback;
    }

    /** The lowest or highest value the field's integer storage holds, after its multiplier; floats have none. */
    static double storageLimit(ArrayIniField field, boolean upper) {
        double low;
        double high;
        switch (field.getType()) {
            case INT8:
                low = Byte.MIN_VALUE;
                high = Byte.MAX_VALUE;
                break;
            case UINT8:
                low = 0;
                high = 0xFF;
                break;
            case INT16:
                low = Short.MIN_VALUE;
                high = Short.MAX_VALUE;
                break;
            case UINT16:
                low = 0;
                high = 0xFFFF;
                break;
            case INT:
                low = Integer.MIN_VALUE;
                high = Integer.MAX_VALUE;
                break;
            default:
                return upper ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY;
        }
        double a = low * field.getMultiplier();
        double b = high * field.getMultiplier();
        return upper ? Math.max(a, b) : Math.min(a, b);
    }

    /**
     * [tag:undo_boundary] Ends the tune's current undo step; the Tuning tab flushes its undo grouping.
     */
    public void setOnUndoBoundary(Runnable onUndoBoundary) {
        this.onUndoBoundary = onUndoBoundary == null ? () -> { } : onUndoBoundary;
    }

    /**
     * A one-shot operation (Δ, interpolate, smooth, paste): its own undo step, however fast the
     * next one follows. Typed digits and wheel steps stay grouped by the toolbar's idle timer.
     */
    private void commitDiscreteEdit(TuningTableModel model, int[] selectedRows, int[] selectedCols) {
        onUndoBoundary.run();
        commitEdit(model, selectedRows, selectedCols);
        onUndoBoundary.run();
    }

    private void commitEdit(TuningTableModel model, int[] selectedRows, int[] selectedCols) {
        int leadRow = activeRow();
        int leadColumn = activeColumn();
        boolean wroteImage = writeBackZBins(model);
        calculateMinMax(model.data);
        model.fireTableDataChanged();

        table.clearSelection();
        for (int row : selectedRows) {
            table.addRowSelectionInterval(row, row);
        }
        for (int col : selectedCols) {
            table.addColumnSelectionInterval(col, col);
        }
        ((DefaultListSelectionModel) table.getSelectionModel()).moveLeadSelectionIndex(leadRow);
        ((DefaultListSelectionModel) table.getColumnModel().getSelectionModel()).moveLeadSelectionIndex(leadColumn);

        updateSurfaces(model.data, model.xBins, model.yBins);
        if (wroteImage && onEdit != null) {
            onEdit.run();
        }
    }

    private void interpolateHorizontal() {
        if (!(table.getModel() instanceof TuningTableModel)) {
            return;
        }
        TuningTableModel model = (TuningTableModel) table.getModel();
        int[] selectedRows = table.getSelectedRows();
        int[] selectedCols = getSelectedDataColumns();
        if (selectedRows.length == 0 || selectedCols.length < 2) {
            return;
        }

        int[] cols = dataColumns(selectedCols);
        int firstCol = cols[0];
        int lastCol = cols[cols.length - 1];
        double[] positions = axisPositions(model.xBins, cols);
        Double[][] source = copyData(model.data);
        boolean changed = false;

        for (int selectedRow : selectedRows) {
            int row = model.data.length - 1 - selectedRow;
            double firstValue = source[row][firstCol];
            double lastValue = source[row][lastCol];
            for (int i = 0; i < cols.length; i++) {
                int col = cols[i];
                double value = firstValue + positions[i] * (lastValue - firstValue);
                if (Double.compare(model.data[row][col], value) != 0) {
                    model.data[row][col] = value;
                    changed = true;
                }
            }
        }

        if (changed) {
            commitDiscreteEdit(model, selectedRows, table.getSelectedColumns());
        }
    }

    private void interpolateSelection() {
        int selectedRowCount = table.getSelectedRowCount();
        int selectedColumnCount = getSelectedDataColumns().length;
        if (selectedRowCount == 1 && selectedColumnCount > 1) {
            interpolateHorizontal();
        } else if (selectedRowCount > 1 && selectedColumnCount == 1) {
            interpolateVertical();
        } else if (selectedRowCount > 1 && selectedColumnCount > 1) {
            interpolateBilinear();
        }
    }

    private void interpolateVertical() {
        if (!(table.getModel() instanceof TuningTableModel)) {
            return;
        }
        TuningTableModel model = (TuningTableModel) table.getModel();
        int[] selectedRows = table.getSelectedRows();
        int[] selectedCols = getSelectedDataColumns();
        if (selectedRows.length < 2 || selectedCols.length == 0) {
            return;
        }

        int[] rows = dataRows(model, selectedRows);
        int firstRow = rows[0];
        int lastRow = rows[rows.length - 1];
        double[] positions = axisPositions(model.yBins, rows);
        Double[][] source = copyData(model.data);
        boolean changed = false;

        for (int selectedCol : selectedCols) {
            int col = selectedCol - 1;
            double firstValue = source[firstRow][col];
            double lastValue = source[lastRow][col];
            for (int i = 0; i < rows.length; i++) {
                int row = rows[i];
                double value = firstValue + positions[i] * (lastValue - firstValue);
                if (Double.compare(model.data[row][col], value) != 0) {
                    model.data[row][col] = value;
                    changed = true;
                }
            }
        }

        if (changed) {
            commitDiscreteEdit(model, selectedRows, table.getSelectedColumns());
        }
    }

    private void interpolateBilinear() {
        if (!(table.getModel() instanceof TuningTableModel)) {
            return;
        }
        TuningTableModel model = (TuningTableModel) table.getModel();
        int[] selectedRows = table.getSelectedRows();
        int[] selectedCols = getSelectedDataColumns();
        if (selectedRows.length < 2 || selectedCols.length < 2) {
            return;
        }

        int[] rows = dataRows(model, selectedRows);
        int[] cols = dataColumns(selectedCols);
        int firstRow = rows[0];
        int lastRow = rows[rows.length - 1];
        int firstCol = cols[0];
        int lastCol = cols[cols.length - 1];
        double[] verticalPositions = axisPositions(model.yBins, rows);
        double[] horizontalPositions = axisPositions(model.xBins, cols);
        Double[][] source = copyData(model.data);
        double topLeft = source[firstRow][firstCol];
        double topRight = source[firstRow][lastCol];
        double bottomLeft = source[lastRow][firstCol];
        double bottomRight = source[lastRow][lastCol];
        boolean changed = false;

        for (int r = 0; r < rows.length; r++) {
            int row = rows[r];
            double verticalPosition = verticalPositions[r];
            for (int c = 0; c < cols.length; c++) {
                int col = cols[c];
                double horizontalPosition = horizontalPositions[c];
                double value = (1 - horizontalPosition) * (1 - verticalPosition) * topLeft
                    + horizontalPosition * (1 - verticalPosition) * topRight
                    + (1 - horizontalPosition) * verticalPosition * bottomLeft
                    + horizontalPosition * verticalPosition * bottomRight;
                if (Double.compare(model.data[row][col], value) != 0) {
                    model.data[row][col] = value;
                    changed = true;
                }
            }
        }

        if (changed) {
            commitDiscreteEdit(model, selectedRows, table.getSelectedColumns());
        }
    }

    /** Data rows of the selected view rows, in selection order: the top row shows the last data row. */
    private static int[] dataRows(TuningTableModel model, int[] selectedRows) {
        int[] rows = new int[selectedRows.length];
        for (int i = 0; i < selectedRows.length; i++) {
            rows[i] = model.data.length - 1 - selectedRows[i];
        }
        return rows;
    }

    /** Data columns of the selected value columns; column 0 is the load axis. */
    private static int[] dataColumns(int[] selectedValueColumns) {
        int[] cols = new int[selectedValueColumns.length];
        for (int i = 0; i < selectedValueColumns.length; i++) {
            cols[i] = selectedValueColumns[i] - 1;
        }
        return cols;
    }

    /**
     * Where each of {@code indices} sits between the first and the last of them, from 0 to 1, by
     * its axis value: the firmware interpolates between breakpoints by axis value, so a ramp
     * placed this way is straight for the engine even on unevenly spaced bins. Where the
     * breakpoints between the two ends are missing or do not rise (or fall) strictly, such as an
     * axis being edited or a repeated breakpoint, the indices are placed evenly instead.
     */
    static double[] axisPositions(Double[] bins, int[] indices) {
        int first = indices[0];
        int last = indices[indices.length - 1];
        boolean byAxis = strictlyMonotonic(bins, Math.min(first, last), Math.max(first, last));
        double[] positions = new double[indices.length];
        for (int i = 0; i < indices.length; i++) {
            positions[i] = byAxis
                ? (bins[indices[i]] - bins[first]) / (bins[last] - bins[first])
                : (double) (indices[i] - first) / (last - first);
        }
        return positions;
    }

    private static boolean strictlyMonotonic(Double[] bins, int from, int to) {
        if (bins == null || from < 0 || to >= bins.length || from == to) {
            return false;
        }
        int direction = 0;
        for (int i = from; i <= to; i++) {
            if (bins[i] == null || !Double.isFinite(bins[i])) {
                return false;
            }
            if (i > from) {
                int step = Double.compare(bins[i], bins[i - 1]);
                if (step == 0 || direction != 0 && step != direction) {
                    return false;
                }
                direction = step;
            }
        }
        return true;
    }

    private void smoothSelection() {
        if (!(table.getModel() instanceof TuningTableModel)) {
            return;
        }
        TuningTableModel model = (TuningTableModel) table.getModel();
        int[] selectedRows = table.getSelectedRows();
        int[] selectedCols = getSelectedDataColumns();
        if (selectedRows.length == 0 || selectedCols.length == 0) {
            return;
        }

        Double[][] source = copyData(model.data);
        boolean changed = false;
        for (int selectedRow : selectedRows) {
            int row = model.data.length - 1 - selectedRow;
            for (int selectedCol : selectedCols) {
                int col = selectedCol - 1;
                double sum = 0;
                int count = 0;
                for (int rowOffset = -1; rowOffset <= 1; rowOffset++) {
                    for (int colOffset = -1; colOffset <= 1; colOffset++) {
                        if (rowOffset == 0 && colOffset == 0) {
                            continue;
                        }
                        int neighborRow = row + rowOffset;
                        int neighborCol = col + colOffset;
                        if (neighborRow >= 0 && neighborRow < source.length
                            && neighborCol >= 0 && neighborCol < source[neighborRow].length) {
                            sum += source[neighborRow][neighborCol];
                            count++;
                        }
                    }
                }
                if (count == 0) {
                    continue;
                }
                double value = (1 - SMOOTHING_FACTOR) * source[row][col]
                    + SMOOTHING_FACTOR * sum / count;
                if (Double.compare(model.data[row][col], value) != 0) {
                    model.data[row][col] = value;
                    changed = true;
                }
            }
        }

        if (changed) {
            commitDiscreteEdit(model, selectedRows, table.getSelectedColumns());
        }
    }

    private int[] getSelectedDataColumns() {
        int[] selectedCols = table.getSelectedColumns();
        int dataColumnCount = 0;
        for (int selectedCol : selectedCols) {
            if (selectedCol > 0) {
                dataColumnCount++;
            }
        }

        int[] result = new int[dataColumnCount];
        int index = 0;
        for (int selectedCol : selectedCols) {
            if (selectedCol > 0) {
                result[index++] = selectedCol;
            }
        }
        return result;
    }

    private Double[][] copyData(Double[][] data) {
        Double[][] copy = new Double[data.length][];
        for (int row = 0; row < data.length; row++) {
            copy[row] = data[row].clone();
        }
        return copy;
    }

    public void displayTable(IniFileModel iniFile, String tableName, ConfigurationImage zImage, ConfigurationImage axisImage) {
        displayTable(iniFile, tableName, zImage, axisImage, axisImage);
    }

    void displayTable(IniFileModel iniFile, String tableName, ConfigurationImage zImage,
                      ConfigurationImage xAxisImage, ConfigurationImage yAxisImage) {
        finishXAxisEdit(false);
        if (table.isEditing()) {
            table.getCellEditor().cancelCellEditing();
        }
        selectionInput = "";
        TableModel iniTable = iniFile.getTable(tableName);
        if (iniTable == null) {
            return;
        }

        Optional<IniField> zBinsField = iniFile.findIniField(iniTable.getZBinsConstant());
        if (!zBinsField.isPresent() || !(zBinsField.get() instanceof ArrayIniField)) {
            return;
        }

        ArrayIniField ltft = (ArrayIniField) zBinsField.get();
        int precision = IniField.parseDigits(ltft.getDigits());

        // Extract data from outputs buffer using the field's offset
        Double[][] storedValues = ConfigurationImageGetterSetter.getArrayValues(ltft, zImage);

        Double[] storedX = extractAxisBins(iniFile, iniTable.getXBinsConstant(), xAxisImage);
        Double[] storedY = extractAxisBins(iniFile, iniTable.getYBinsConstant(), yAxisImage);

        currentIni = iniFile;
        currentTableName = tableName;
        orientationNode = orientationConfig.getChild(tableName);
        delta.load(orientationNode);
        flipAxes = orientationNode.getBoolProperty("flip_xy");
        invertX = orientationNode.getBoolProperty("invert_x");
        invertY = orientationNode.getBoolProperty("invert_y");
        live.setChannels(flipAxes ? iniTable.getYBinsChannel() : iniTable.getXBinsChannel(),
            flipAxes ? iniTable.getXBinsChannel() : iniTable.getYBinsChannel());
        Double[][] dataValues = orientData(storedValues);
        Double[] xBins = orientAxis(flipAxes ? storedY : storedX, invertX);
        Double[] yBins = orientAxis(flipAxes ? storedX : storedY, invertY);

        calculateMinMax(dataValues);

        this.imageTarget = zImage;
        this.zBinsField = ltft;
        this.cellMin = Math.max(resolveLimit(ltft.getMin(), iniFile, zImage, Double.NEGATIVE_INFINITY),
            storageLimit(ltft, false));
        this.cellMax = Math.min(resolveLimit(ltft.getMax(), iniFile, zImage, Double.POSITIVE_INFINITY),
            storageLimit(ltft, true));
        // Axis targets follow displayed axes after flip_xy, not the source X/Y names.
        this.axisImageTarget = flipAxes ? yAxisImage : xAxisImage;
        this.yAxisImageTarget = flipAxes ? xAxisImage : yAxisImage;
        this.xBinsField = editableAxisField(iniFile,
            flipAxes ? iniTable.getYBinsConstant() : iniTable.getXBinsConstant());
        this.yBinsField = editableAxisField(iniFile,
            flipAxes ? iniTable.getXBinsConstant() : iniTable.getYBinsConstant());
        this.xAxisMin = axisLimit(xBinsField, iniFile, axisImageTarget, false);
        this.xAxisMax = axisLimit(xBinsField, iniFile, axisImageTarget, true);
        this.yAxisMin = axisLimit(yBinsField, iniFile, yAxisImageTarget, false);
        this.yAxisMax = axisLimit(yBinsField, iniFile, yAxisImageTarget, true);

        Function<String, String> labels = axisLabelResolver(iniFile, iniTable, zImage, xAxisImage, yAxisImage);
        String storedXLabel = labels.apply(iniTable.getXLabel());
        String storedYLabel = labels.apply(iniTable.getYLabel());
        String storedXName = axisName(storedXLabel, iniTable.getXBinsChannel(), iniTable.getXBinsConstant());
        String storedYName = axisName(storedYLabel, iniTable.getYBinsChannel(), iniTable.getYBinsConstant());
        shownXName = flipAxes ? storedYName : storedXName;
        shownYName = flipAxes ? storedXName : storedYName;
        TuningTableModel model = new TuningTableModel(dataValues, xBins, yBins, precision, !viewMode,
            edited -> commitEdit(edited, table.getSelectedRows(), table.getSelectedColumns()),
            flipAxes ? storedXName + " \\ " + storedYName : storedYName + " \\ " + storedXName);
        if (!viewMode && yAxisImageTarget != null && yBinsField != null) {
            model.onYAxisEdit = (index, value) -> setAxisValue(false, index, value);
        }
        model.xPrecision = xBinsField == null ? precision : IniField.parseDigits(xBinsField.getDigits());
        model.yPrecision = yBinsField == null ? precision : IniField.parseDigits(yBinsField.getDigits());
        String xLabel = flipAxes ? storedYLabel : storedXLabel;
        String yLabel = flipAxes ? storedXLabel : storedYLabel;
        String zLabel = plainLabel(ltft.getUnits());
        surface3DView.setAxisTitles(xLabel, yLabel, zLabel);
        mini3DView.setAxisTitles(xLabel, yLabel, zLabel);
        table.setModel(model);
        model.addTableModelListener(e -> fitColumnWidths());
        fitColumnWidths();
        fitRowHeight();
        table.clearSelection();
        updateSurfaceSelection();
        updateSurfaces(dataValues, xBins, yBins);
        refreshUnburnedMarks();
    }

    /** [tag:unburned_marks] Supplies the last burned tune, so changed cells and axis values are marked. */
    public void setBurnedImage(Supplier<ConfigurationImage> burnedImage) {
        this.burnedImage = burnedImage == null ? () -> null : burnedImage;
        refreshUnburnedMarks();
    }

    /** [tag:ram_write_mode] Supplies what ECU RAM holds in Manual write mode, so unwritten cells are outlined. */
    public void setRamImage(Supplier<ConfigurationImage> ramImage) {
        this.ramImage = ramImage == null ? () -> null : ramImage;
        refreshUnburnedMarks();
    }

    /** Names the reference tune in the cell tooltips: burned, or loaded while offline. */
    public void setUnburnedWording(Supplier<UnburnedWording> wording) {
        unburnedWording = wording == null ? () -> UnburnedWording.BURNED : wording;
    }

    /** Re-marks the cells and recounts them, after an edit or when the burned tune changes. */
    public void refreshUnburnedMarks() {
        UnburnedCellMark.updateCountLabel(unburnedCountLabel, unburnedCellCount(),
            changedCellCount(ramImage.get()));
        table.repaint();
        table.getTableHeader().repaint();
    }

    /** Changed values cells plus changed axis values. */
    int unburnedCellCount() {
        return changedCellCount(burnedImage.get());
    }

    /** Values cells plus axis values that differ from {@code burned}; 0 without it. */
    int changedCellCount(ConfigurationImage burned) {
        UnburnedChanges values = UnburnedChanges.of(imageTarget, burned);
        UnburnedChanges xAxis = UnburnedChanges.of(axisImageTarget, burned);
        UnburnedChanges yAxis = UnburnedChanges.of(yAxisImageTarget, burned);
        return values.countChangedCells(zBinsField) + xAxis.countChangedCells(xBinsField)
            + yAxis.countChangedCells(yBinsField);
    }

    /**
     * Gives every column the width of its widest value or axis label as a minimum. The grid
     * stretches beyond that in wide windows and scrolls sideways in narrow ones.
     */
    private void fitColumnWidths() {
        FontMetrics values = table.getFontMetrics(table.getFont());
        JTableHeader header = table.getTableHeader();
        FontMetrics labels = header.getFontMetrics(header.getFont());
        javax.swing.table.TableColumnModel columns = table.getColumnModel();
        for (int column = 0; column < columns.getColumnCount(); column++) {
            javax.swing.table.TableColumn tableColumn = columns.getColumn(column);
            int textWidth = labels.stringWidth(String.valueOf(tableColumn.getHeaderValue()));
            for (int row = 0; row < table.getRowCount(); row++) {
                textWidth = Math.max(textWidth, values.stringWidth(String.valueOf(table.getValueAt(row, column))));
            }
            int width = Math.min(MAX_COLUMN_MIN_WIDTH, textWidth + CELL_TEXT_PADDING);
            if (tableColumn.getMinWidth() != width || tableColumn.getPreferredWidth() != width) {
                tableColumn.setMinWidth(width);
                // Without stretching, the grid is exactly as wide as its minimum.
                tableColumn.setPreferredWidth(width);
            }
        }
        table.revalidate();
    }

    private int minimumGridWidth() {
        int width = 0;
        javax.swing.table.TableColumnModel columns = table.getColumnModel();
        for (int column = 0; column < columns.getColumnCount(); column++) {
            width += columns.getColumn(column).getMinWidth();
        }
        return width;
    }

    JTable getTableForTests() {
        return table;
    }

    JLabel getUnburnedCountLabelForTests() {
        return unburnedCountLabel;
    }

    /**
     * The stored [row, column] of {@link #zBinsField} shown in table cell ({@code row}, {@code column} >= 1):
     * rows are shown bottom-up, then {@link #orientData} applies the invert and flip options.
     */
    int[] storedValuesCell(int row, int column) {
        TuningTableModel model = (TuningTableModel) table.getModel();
        int rows = model.data.length;
        int columns = model.data[0].length;
        int dataRow = rows - 1 - row;
        int dataColumn = column - 1;
        int y = invertY ? rows - 1 - dataRow : dataRow;
        int x = invertX ? columns - 1 - dataColumn : dataColumn;
        return flipAxes ? new int[]{x, y} : new int[]{y, x};
    }

    /** The stored [row, column] of a one-dimensional axis field for shown bin {@code index}. */
    private static int[] storedAxisCell(ArrayIniField field, int binCount, boolean inverted, int index) {
        int storedIndex = inverted ? binCount - 1 - index : index;
        return field.getRows() == 1 ? new int[]{0, storedIndex} : new int[]{storedIndex, 0};
    }

    /** The burned value of table cell ({@code row}, {@code column}) when it differs, else null. */
    String burnedCellText(int row, int column) {
        return cellText(row, column, burnedImage.get());
    }

    /** [tag:ram_write_mode] The ECU RAM value of table cell ({@code row}, {@code column}) when it differs. */
    String ramCellText(int row, int column) {
        return cellText(row, column, ramImage.get());
    }

    /** The value of table cell ({@code row}, {@code column}) in {@code burned} when it differs, else null. */
    private String cellText(int row, int column, ConfigurationImage burned) {
        if (burned == null || !(table.getModel() instanceof TuningTableModel)) {
            return null;
        }
        TuningTableModel model = (TuningTableModel) table.getModel();
        if (column == 0) {
            int index = model.data.length - 1 - row;
            if (yBinsField == null || model.yBins == null || index < 0 || index >= model.yBins.length) {
                return null;
            }
            int[] cell = storedAxisCell(yBinsField, model.yBins.length, invertY, index);
            if (!UnburnedChanges.of(yAxisImageTarget, burned).isCellChanged(yBinsField, cell[0], cell[1])) {
                return null;
            }
            return model.formatNumber(UnburnedCellMark.burnedValue(yBinsField, cell[0], cell[1], burned), model.yPrecision);
        }
        if (zBinsField == null || row < 0 || row >= model.data.length || column > model.data[0].length) {
            return null;
        }
        int[] cell = storedValuesCell(row, column);
        if (!UnburnedChanges.of(imageTarget, burned).isCellChanged(zBinsField, cell[0], cell[1])) {
            return null;
        }
        return model.formatNumber(UnburnedCellMark.burnedValue(zBinsField, cell[0], cell[1], burned));
    }

    /** The burned value of X axis header {@code column} when it differs, else null. */
    String burnedXAxisText(int column) {
        return xAxisText(column, burnedImage.get());
    }

    /** The value of X axis header {@code column} in {@code burned} when it differs, else null. */
    private String xAxisText(int column, ConfigurationImage burned) {
        if (burned == null || column < 1 || xBinsField == null || !(table.getModel() instanceof TuningTableModel)) {
            return null;
        }
        TuningTableModel model = (TuningTableModel) table.getModel();
        int index = column - 1;
        if (model.xBins == null || index >= model.xBins.length) {
            return null;
        }
        int[] cell = storedAxisCell(xBinsField, model.xBins.length, invertX, index);
        if (!UnburnedChanges.of(axisImageTarget, burned).isCellChanged(xBinsField, cell[0], cell[1])) {
            return null;
        }
        return model.formatNumber(UnburnedCellMark.burnedValue(xBinsField, cell[0], cell[1], burned), model.xPrecision);
    }

    public void displayTable(IniFileModel iniFile, String tableName, ConfigurationImage image) {
        displayTable(iniFile, tableName, image, image);
    }

    private Double[] orientAxis(Double[] bins, boolean inverse) {
        if (bins == null) {
            return null;
        }
        Double[] oriented = bins.clone();
        if (inverse) {
            for (int i = 0; i < bins.length; i++) {
                oriented[i] = bins[bins.length - 1 - i];
            }
        }
        return oriented;
    }

    private Double[][] orientData(Double[][] stored) {
        int rows = flipAxes ? stored[0].length : stored.length;
        int columns = flipAxes ? stored.length : stored[0].length;
        Double[][] oriented = new Double[rows][columns];
        for (int row = 0; row < rows; row++) {
            for (int column = 0; column < columns; column++) {
                int y = invertY ? rows - 1 - row : row;
                int x = invertX ? columns - 1 - column : column;
                oriented[row][column] = flipAxes ? stored[x][y] : stored[y][x];
            }
        }
        return oriented;
    }

    private Double[][] toStoredData(Double[][] oriented) {
        int rows = flipAxes ? oriented[0].length : oriented.length;
        int columns = flipAxes ? oriented.length : oriented[0].length;
        Double[][] stored = new Double[rows][columns];
        for (int row = 0; row < oriented.length; row++) {
            for (int column = 0; column < oriented[row].length; column++) {
                int y = invertY ? oriented.length - 1 - row : row;
                int x = invertX ? oriented[row].length - 1 - column : column;
                stored[flipAxes ? x : y][flipAxes ? y : x] = oriented[row][column];
            }
        }
        return stored;
    }

    @Deprecated
    public void displayTable(CalibrationsInfo info, byte[] zBinsBuffer, ConfigurationImage image, String tableName) {
        displayTable(info.getIniFile(), tableName,
            new ConfigurationImage(zBinsBuffer, info.getIniFile().getByteOrder()), image);
    }

    private void calculateMinMax(Double[][] dataValues) {
        double min = Double.MAX_VALUE;
        double max = -Double.MAX_VALUE;
        for (Double[] row : dataValues) {
            for (Double v : row) {
                if (v != null) {
                    min = Math.min(min, v);
                    max = Math.max(max, v);
                }
            }
        }
        this.minValue = min;
        this.maxValue = max;
    }

    private Double[] extractAxisBins(IniFileModel iniFile,
                                     String binConstant,
                                     ConfigurationImage image) {
        if (image == null) {
            return null;
        }
        Optional<IniField> binsField = iniFile.findIniField(binConstant);
        if (!binsField.isPresent() || !(binsField.get() instanceof ArrayIniField)) {
            return null;
        }

        ArrayIniField field = (ArrayIniField) binsField.get();
        if (!(field instanceof com.opensr5.ini.field.PcVariableArrayIniField)
                && (image == null || field.getOffset() < 0 || field.getOffset() + field.getSize() > image.getSize())) {
            return null;
        }
        Double[][] values = ConfigurationImageGetterSetter.getArrayValues(field, image);

        if (values.length == 0 || values[0].length == 0) {
            return null;
        }

        return (values.length == 1) ? values[0] :
                (values[0].length == 1) ? extractColumn(values) :
                        values[0];
    }

    private Double[] extractColumn(Double[][] values) {
        Double[] column = new Double[values.length];
        for (int i = 0; i < values.length; i++) {
            column[i] = values[i][0];
        }
        return column;
    }

    /** [tag:panel_header] Hides the title in the toolbar when the panel's header shows it. */
    public void setTitleShown(boolean shown) {
        titleLabel.setVisible(shown);
    }

    public JPanel getContent() {
        return content;
    }

    static class TuningTableModel extends AbstractTableModel {
        final Double[][] data;
        final Double[] xBins;
        final Double[] yBins;
        private final int precision;
        private final boolean editable;
        private final Consumer<TuningTableModel> onCellEdit;
        private final String axisTitle;
        private BiConsumer<Integer, Object> onYAxisEdit;
        private int xPrecision;
        private int yPrecision;

        public TuningTableModel(Double[][] data, Double[] xBins, Double[] yBins, int precision) {
            this(data, xBins, yBins, precision, true, null, "Load \\ RPM");
        }

        private TuningTableModel(Double[][] data, Double[] xBins, Double[] yBins, int precision,
                                 boolean editable, Consumer<TuningTableModel> onCellEdit, String axisTitle) {
            this.data = data;
            this.xBins = xBins;
            this.yBins = yBins;
            this.precision = precision;
            this.xPrecision = precision;
            this.yPrecision = precision;
            this.editable = editable;
            this.onCellEdit = onCellEdit;
            this.axisTitle = axisTitle;
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return editable && (column > 0 || (onYAxisEdit != null && yBins != null
                && data.length - 1 - row < yBins.length));
        }

        @Override
        public void setValueAt(Object value, int row, int column) {
            if (!isCellEditable(row, column)) {
                return;
            }
            if (column == 0) {
                onYAxisEdit.accept(data.length - 1 - row, value);
                return;
            }
            double number;
            try {
                number = DecimalInput.parse(value.toString());
            } catch (NumberFormatException e) {
                return;
            }
            int dataRow = data.length - 1 - row;
            if (!Double.isFinite(number) || Double.compare(data[dataRow][column - 1], number) == 0) {
                return;
            }
            data[dataRow][column - 1] = number;
            if (onCellEdit != null) {
                onCellEdit.accept(this);
            } else {
                fireTableCellUpdated(row, column);
            }
        }

        @Override
        public int getRowCount() {
            return data.length;
        }

        @Override
        public int getColumnCount() {
            return data[0].length + 1;
        }

        @Override
        public String getColumnName(int column) {
            if (column == 0) return axisTitle;
            if (xBins != null && column - 1 < xBins.length) {
                return formatNumber(xBins[column - 1], xPrecision);
            }
            return "Col " + column;
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            // traditionally low values are displayed on the bottom and high line on top
            int reversedRowIndex = data.length - 1 - rowIndex;
            if (columnIndex == 0) {
                if (yBins != null && reversedRowIndex < yBins.length) {
                    return formatNumber(yBins[reversedRowIndex], yPrecision);
                }
                return "Row " + rowIndex;
            }
            return formatNumber(data[reversedRowIndex][columnIndex - 1]);
        }

        /** A value cell: always the INI's digits, so the decimals line up down a column. */
        private String formatNumber(Object value) {
            if (value instanceof Number) {
                return String.format(java.util.Locale.ROOT, "%." + precision + "f", ((Number) value).doubleValue());
            }
            return String.valueOf(value);
        }

        private String formatNumber(Object value, int digits) {
            if (value instanceof Number) {
                return String.format("%." + digits + "f", ((Number) value).doubleValue())
                    .replace(',', '.').replaceFirst("\\.0+$", "");
            }
            return String.valueOf(value);
        }
    }

    private class GradientRenderer extends DefaultTableCellRenderer {
        GradientRenderer() {
            setHorizontalAlignment(SwingConstants.CENTER);
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
            Component c = renderCell(table, value, isSelected, hasFocus, row, column);
            // [tag:unburned_marks] after the renderer set its own border for this cell
            UnburnedCellMark.apply(c, String.valueOf(value), burnedCellText(row, column), ramCellText(row, column),
                unburnedWording.get());
            if (isSelected && column > 0 && !selectionInput.isEmpty()) {
                // [tag:pending_selection_entry] the typed number, in italics until it is accepted
                setText(selectionInput);
                setFont(table.getFont().deriveFont(Font.ITALIC));
            }
            return c;
        }

        private Component renderCell(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
            Component c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            if (column == 0) {
                Color background = CalibrationColorPalette.axisBackground();
                c.setBackground(isActiveValueCell() && row == activeRow() ? axisHighlight(background) : background);
                c.setForeground(CalibrationColorPalette.axisForeground());
                c.setFont(axisFont(table.getFont()));
                return c;
            }

            Color valueColor = valueColor(value);
            Color background = valueColor != null ? valueColor : table.getBackground();
            if (isSelected) {
                // The value colour shows through the tint; the outline marks the block's edges.
                background = CalibrationColorPalette.selected(background);
                setBorder(BorderFactory.createCompoundBorder(CalibrationColorPalette.selectionEdges(table, row, column, 1), getBorder()));
            }
            c.setBackground(background);
            c.setForeground(valueColor != null || isSelected
                ? CalibrationColorPalette.foreground(background) : table.getForeground());
            return c;
        }

        /** The value's place on the colour scale, or null for a cell that is not a number. */
        private Color valueColor(Object value) {
            if (value instanceof String && !((String) value).isEmpty()) {
                try {
                    return CalibrationColorPalette.background(Double.parseDouble((String) value), minValue, maxValue);
                } catch (NumberFormatException ignored) {
                }
            }
            return null;
        }

    }
}
