package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.CurveModel;
import com.opensr5.ini.DialogModel;
import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.GaugeModel;
import com.opensr5.ini.IndicatorModel;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.TsStringFunction;
import com.opensr5.ini.ReadoutModel;
import com.opensr5.ini.PanelModel;
import com.opensr5.ini.TableModel;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.ini.field.EnumIniField;
import com.opensr5.ini.field.IniField;
import com.opensr5.ini.field.OrdinalOutOfRangeException;
import com.opensr5.ini.field.ScalarIniField;
import com.rusefi.core.ISensorHolder;
import com.rusefi.core.SensorCentral;
import com.rusefi.core.SensorSubscription;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.widgets.CircularGauge;
import com.rusefi.ui.widgets.GaugeScale;
import com.rusefi.ui.widgets.GaugeValidity;
import com.rusefi.ui.laf.GradientTitleBorder;
import com.rusefi.ui.util.ConstrainedBorderLayout;
import com.rusefi.ui.util.TransparentPanels;
import com.rusefi.ui.util.ScrollablePanel;
import com.rusefi.ui.util.SquareGridLayout;
import com.rusefi.ui.util.SwingUtil;
import com.rusefi.ui.util.UiUtils;
import com.rusefi.ui.util.WrapLayout;
import com.rusefi.trigger.TriggerImage;
import com.rusefi.trigger.TriggerWheelInfo;
import com.opensr5.ConfigurationImageGetterSetter;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;

import com.devexperts.logging.Logging;

import javax.swing.*;
import javax.swing.border.LineBorder;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.awt.print.PrinterGraphics;
import java.util.*;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.devexperts.logging.Logging.getLogging;

/**
 * Orchestrates layout of calibration dialogs by composing UI widgets
 * created by {@link CalibrationFieldFactory}.
 *
 * @see TuningTableView
 */
public class CalibrationDialogWidget {
    private static final Logging log = getLogging(CalibrationDialogWidget.class);

    private final JPanel contentPane = new ScrollablePanel();
    private final DialogViewport viewportPane = new DialogViewport(contentPane);
    /** [tag:panel_move] */
    private final PanelMover mover = new PanelMover(viewportPane);
    /** [tag:panel_maximize] */
    private final PanelMaximizer maximizer = new PanelMaximizer(viewportPane, contentPane, mover);
    private final UIContext uiContext;
    private final Node tableOrientationConfig;
    /** The current page's Help row, or null when it has none; see {@link #withVeGenerator}. */
    private JPanel pageToolbar;
    /** The page's header line, or null when the page has none. */
    private JPanel pageHeader;
    /** [tag:page_detach_button] Set when the page can be detached into a window of its own. */
    private JButton detachButton;
    /** [tag:settings_summary_line] Opens the page where a summarized setting is edited. */
    private SettingsSummaryLine.SettingOpener settingOpener = SettingsSummaryLine.SettingOpener.NONE;
    private final List<Runnable> triggerImageUpdaters = new ArrayList<>();
    private ConfigurationImage workingImage;
    private IniFileModel currentIniFileModel;
    private int fieldRowVerticalMargin = 3;
    private final List<ExpressionRow> expressionRows = new ArrayList<>();
    private final Set<String> unitSelectors = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private final Map<String, JTextField> pcStringEditors = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    /** Output channels that the shown rows' conditions depend on. */
    private final Set<String> liveExpressionChannels = new LinkedHashSet<>();
    /** [tag:maintained_ecu_constant] Output channels that maintained settings are computed from. */
    private final Set<String> maintainedConstantChannels = new LinkedHashSet<>();
    /** Values of {@link #maintainedConstantChannels} that were last applied, null to apply again. */
    private double[] maintainedConstantInputs;
    private final List<IndicatorPanel> indicatorPanels = new ArrayList<>();
    private final List<ReadoutLabelEntry> readoutEntries = new ArrayList<>();
    private final List<GaugeReadoutEntry> gaugeReadoutEntries = new ArrayList<>();
    private final List<GaugeValidity> gaugeValidities = new ArrayList<>();
    private final SensorCentral.ResponseListenerToken readoutListenerToken;
    private boolean active;
    private boolean hasReadoutDemand;
    private static final int READOUT_GAUGE_SIZE = 90;
    private static final int MIN_GAUGE_SIZE = 60;
    /** Gauges wrap into more rows, e.g. four into 2x2, rather than sit in a row smaller than this. */
    private static final int LARGEST_GAUGE_SIZE = 180;
    /** Counts gauge groups so renderPanelEntry can mark panels that contain gauges as growing. */
    private int gaugeGroupsRendered;
    /** Called after each user edit with the current working image, so listeners can re-evaluate their own expressions. */
    private Consumer<ConfigurationImage> onConfigChange;
    /** Called by the "Show on connector" button beside a pin-enum field; arg is the current enum value. */
    private PinoutLink onShowInPinout;
    /** Restores the last navigated view; set on every update() call so the VE generator panel can return to it. */
    private Runnable currentViewRestorer;
    private String currentKey;
    private Runnable onViewChanged = () -> { };
    private Runnable onTableOrientationChange = () -> { };
    /** Client property holding a setting row's field key, for {@link #highlightField}. */
    private static final String FIELD_KEY = "rusefi.fieldKey";
    private final FieldHighlight fieldHighlight = new FieldHighlight();
    /** [tag:unburned_marks] The last burned tune; null (no marks) unless the Tuning tab supplies it. */
    private Supplier<ConfigurationImage> burnedImage = () -> null;
    /** [tag:ram_write_mode] What ECU RAM holds in Manual write mode; null (no outlines) otherwise. */
    private Supplier<ConfigurationImage> ramImage = () -> null;
    private final List<UnburnedRowMark> unburnedMarks = new ArrayList<>();
    /** Tables and curves on the page shown, re-marked with the rows. */
    private final List<Runnable> unburnedViewRefreshers = new ArrayList<>();
    /** [tag:rebin_shared_axes] Editable tables on the page shown, reloaded when another one's re-bin rewrites them. */
    private final List<TuningTableView> tableViews = new ArrayList<>();
    /** [tag:page_fills_window] Tables and curves on the page shown, which take a tall window's spare height. */
    private final List<JComponent> heightGrowers = new ArrayList<>();
    private Runnable onUndoBoundary = () -> { };

    /** Also reports replacements from navigation, undo, discard, and loading another tune. */
    public void setOnViewChanged(Runnable listener) {
        onViewChanged = listener;
    }

    public void setOnTableOrientationChange(Runnable listener) {
        onTableOrientationChange = listener;
    }

    public String getCurrentKey() {
        return currentKey;
    }

    public IniFileModel getCurrentIniFileModel() {
        return currentIniFileModel;
    }

    public void setOnConfigChange(Consumer<ConfigurationImage> onConfigChange) {
        this.onConfigChange = onConfigChange;
    }

    /**
     * [tag:undo_boundary] Ends the tune's current undo step. A table runs it before and after a one-shot
     * operation (Δ, interpolate, smooth, paste), so each is its own step however fast they follow.
     */
    public void setOnUndoBoundary(Runnable onUndoBoundary) {
        this.onUndoBoundary = onUndoBoundary == null ? () -> { } : onUndoBoundary;
    }

    public void setOnShowInPinout(PinoutLink onShowInPinout) {
        this.onShowInPinout = onShowInPinout;
    }

    /** [tag:settings_summary_line] Used when the next page is built. */
    void setSettingOpener(SettingsSummaryLine.SettingOpener settingOpener) {
        this.settingOpener = settingOpener == null ? SettingsSummaryLine.SettingOpener.NONE : settingOpener;
    }

    /**
     * [tag:unburned_marks] Supplies the last burned tune, so settings that differ from it are marked.
     * Call {@link #refreshUnburnedMarks()} when it changes (burn, load).
     */
    public void setBurnedImage(Supplier<ConfigurationImage> burnedImage) {
        this.burnedImage = burnedImage == null ? () -> null : burnedImage;
        refreshUnburnedMarks();
    }

    /**
     * [tag:ram_write_mode] Supplies what ECU RAM holds in Manual write mode, so settings, cells and points
     * ECU RAM does not have are outlined. Call {@link #refreshUnburnedMarks()} when it changes (Write).
     */
    public void setRamImage(Supplier<ConfigurationImage> ramImage) {
        this.ramImage = ramImage == null ? () -> null : ramImage;
        refreshUnburnedMarks();
    }

    /** Re-evaluates the unburned marks of the page shown against the working image and the burned tune. */
    public void refreshUnburnedMarks() {
        ConfigurationImage burned = burnedImage.get();
        UnburnedChanges changes = UnburnedChanges.of(workingImage, burned);
        UnburnedChanges unwritten = UnburnedChanges.of(workingImage, ramImage.get());
        UnburnedWording wording = unburnedWording();
        for (UnburnedRowMark mark : unburnedMarks) {
            mark.refresh(changes, burned, wording, unwritten);
        }
        for (Runnable view : unburnedViewRefreshers) {
            view.run();
        }
    }

    /** Offline the reference tune is the one loaded from a file, see {@link UnburnedWording}. */
    private UnburnedWording unburnedWording() {
        return UnburnedWording.of(uiContext != null && uiContext.isOfflineMode());
    }

    /** The setting rows of the page shown that are marked as not burned, by field key. */
    public List<String> getUnburnedFieldKeysForTests() {
        List<String> keys = new ArrayList<>();
        for (Component component : UiUtils.getAllComponents(contentPane)) {
            if (component instanceof JComponent && ((JComponent) component).getClientProperty(FIELD_KEY) != null) {
                if (UnburnedRowMark.isMarked((JComponent) component)) {
                    keys.add((String) ((JComponent) component).getClientProperty(FIELD_KEY));
                }
            }
        }
        return keys;
    }

    public void setFieldRowVerticalMargin(int margin) {
        fieldRowVerticalMargin = margin;
    }

    /**
     * Tracks a field row that has visibility or enabled expressions to re-evaluate on config changes.
     */
    private static class ExpressionRow {
        final JPanel row;
        final String enableExpression;
        final String visibleExpression;

        ExpressionRow(JPanel row, String enableExpression, String visibleExpression) {
            this.row = row;
            this.enableExpression = enableExpression;
            this.visibleExpression = visibleExpression;
        }
    }

    /** Tracks a readout value label for live update from SensorCentral. */
    private static class ReadoutLabelEntry {
        final JLabel titleLabel;
        final LiveValueBar valueLabel;
        final String channel;
        final String units;
        final String title;
        final int valDigits;
        final boolean compact;

        ReadoutLabelEntry(LiveValueBar valueLabel, String channel, String units, int valDigits, boolean compact) {
            this(null, valueLabel, channel, null, units, valDigits, compact);
        }

        ReadoutLabelEntry(JLabel titleLabel, LiveValueBar valueLabel, String channel, String title,
                          String units, int valDigits, boolean compact) {
            this.titleLabel = titleLabel;
            this.valueLabel = valueLabel;
            this.channel = channel;
            this.title = title;
            this.units = units;
            this.valDigits = valDigits;
            this.compact = compact;
        }
    }

    /** Tracks a gauge-ref readout rendered as a small circular gauge for live update. */
    private static class GaugeReadoutEntry {
        final CircularGauge radial;
        final String channel;
        final String gaugeName;
        final boolean hasExpressionLabels;

        GaugeReadoutEntry(CircularGauge radial, String channel, String gaugeName, boolean hasExpressionLabels) {
            this.radial = radial;
            this.channel = channel;
            this.gaugeName = gaugeName;
            this.hasExpressionLabels = hasExpressionLabels;
        }
    }

    /** Reads a field's bytes from a TS page other than the main settings page; delivers null on failure. */
    interface PageReader {
        void read(int pageIndex, int offset, int size, Consumer<byte[]> onResult);
    }

    private PageReader pageReader = this::readFromEcuPage;

    /** [tag:image_byte_order] a secondary page read from the controller has the byte order of its main page */
    private static java.nio.ByteOrder pageByteOrder(ConfigurationImage mainPage, IniFileModel ini) {
        return mainPage != null ? mainPage.getByteOrder() : ini.getByteOrder();
    }

    void setPageReaderForUnitTest(PageReader pageReader) {
        this.pageReader = pageReader;
    }

    private void readFromEcuPage(int pageIndex, int offset, int size, Consumer<byte[]> onResult) {
        if (uiContext.isOfflineMode()) {
            onResult.accept(null);
            return;
        }
        BinaryProtocol bp = uiContext.getBinaryProtocol();
        if (bp == null || uiContext.isOfflineMode()) {
            onResult.accept(null);
            return;
        }
        uiContext.getLinkManager().submit(() -> {
            byte[] data = bp.readFromPage(pageIndex, offset, size);
            SwingUtilities.invokeLater(() -> onResult.accept(data));
        });
    }

    /**
     * The working image holds only the main settings page. Tables whose values live on another
     * TS page (LTFT trims on 0x0200) are read from the ECU and shown read-only: drawing them from
     * the working image would show, and on edit overwrite, main-page settings at the same offsets.
     */
    private JComponent createTableView(IniFileModel iniFileModel, TableModel table, Runnable notifyEdit, boolean show3D) {
        return createTableView(iniFileModel, table, notifyEdit, show3D, false);
    }

    /** @param titleInHeader the panel's header shows the title, so the table's toolbar does not */
    private JComponent createTableView(IniFileModel iniFileModel, TableModel table, Runnable notifyEdit, boolean show3D,
                                       boolean titleInHeader) {
        Optional<IniField> valuesField = iniFileModel.findIniField(table.getZBinsConstant());
        valuesField.ifPresent(this::watchUnits);
        for (String name : Arrays.asList(table.getXBinsConstant(), table.getYBinsConstant())) {
            if (name != null) {
                iniFileModel.findIniField(name).ifPresent(this::watchUnits);
            }
        }
        if (!valuesField.isPresent() || valuesField.get().getPageIndex() == 0) {
            TuningTableView view = new TuningTableView(table.getTitle(), false, tableOrientationConfig);
            view.displayTable(iniFileModel, table.getTableId(), workingImage);
            // [tag:unburned_marks]
            view.setUnburnedWording(this::unburnedWording);
            view.setBurnedImage(() -> burnedImage.get());
            view.setRamImage(() -> ramImage.get());
            unburnedViewRefreshers.add(view::refreshUnburnedMarks);
            view.setOnEdit(() -> {
                notifyEdit.run();
                refreshUnburnedMarks();
            });
            view.setOnOrientationChange(onTableOrientationChange);
            tableViews.add(view);
            view.setOnSharedTablesEdit(() -> {
                for (TuningTableView other : new ArrayList<>(tableViews)) {
                    if (other != view) {
                        other.reloadFromImage();
                    }
                }
            });
            view.setOnUndoBoundary(() -> onUndoBoundary.run());
            view.show3D(show3D);
            view.setTitleShown(!titleInHeader);
            return view.getContent();
        }

        IniField field = valuesField.get();
        ConfigurationImage secondaryImage =
            uiContext.getWorkingSecondaryTunePages().get(field.getPageIndex());
        if (secondaryImage != null) {
            TuningTableView view = new TuningTableView(table.getTitle(), true, tableOrientationConfig);
            displaySecondaryTable(view, iniFileModel, table, field, secondaryImage, workingImage);
            view.setOnOrientationChange(onTableOrientationChange);
            view.show3D(show3D);
            view.setTitleShown(!titleInHeader);
            return view.getContent();
        }
        TuningTableView view = new TuningTableView(table.getTitle(), true, tableOrientationConfig);
        view.setOnOrientationChange(onTableOrientationChange);
        view.show3D(show3D);
        view.setTitleShown(!titleInHeader);
        JLabel status = new JLabel("Reading from ECU...");
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(status, BorderLayout.NORTH);
        panel.add(view.getContent(), BorderLayout.CENTER);
        ConfigurationImage axisImage = workingImage;
        int offset = field.getOffset();
        int end = offset + field.getSize();
        for (String axis : Arrays.asList(table.getXBinsConstant(), table.getYBinsConstant())) {
            IniField bin = iniFileModel.findIniField(axis).orElse(null);
            if (bin != null && bin.getPageIndex() == field.getPageIndex()) {
                offset = Math.min(offset, bin.getOffset());
                end = Math.max(end, bin.getOffset() + bin.getSize());
            }
        }
        int readOffset = offset;
        int readLength = end - offset;
        pageReader.read(field.getPageIndex(), readOffset, readLength, data -> {
            if (data == null || data.length != readLength) {
                status.setText("Connect to the ECU to view this table");
                return;
            }
            byte[] page = new byte[readOffset + data.length];
            System.arraycopy(data, 0, page, readOffset, data.length);
            displaySecondaryTable(view, iniFileModel, table, field,
                new ConfigurationImage(page, pageByteOrder(axisImage, iniFileModel)), axisImage);
            panel.remove(status);
            panel.revalidate();
            panel.repaint();
        });
        return panel;
    }

    private void displaySecondaryTable(TuningTableView view, IniFileModel ini, TableModel table, IniField values,
                                       ConfigurationImage tablePage, ConfigurationImage mainPage) {
        view.displayTable(ini, table.getTableId(), tablePage,
            tableAxisPage(ini, table.getXBinsConstant(), values.getPageIndex(), tablePage, mainPage),
            tableAxisPage(ini, table.getYBinsConstant(), values.getPageIndex(), tablePage, mainPage), mainPage);
    }

    private ConfigurationImage tableAxisPage(IniFileModel ini, String name, int tablePageId,
                                             ConfigurationImage tablePage, ConfigurationImage mainPage) {
        IniField field = ini.findIniField(name).orElse(null);
        if (field == null) {
            return null;
        }
        if (field.getPageIndex() == 0) {
            return mainPage;
        }
        return field.getPageIndex() == tablePageId ? tablePage : uiContext.getWorkingSecondaryTunePages().get(field.getPageIndex());
    }

    /** Curves on extra TS pages must use those page bytes, never same-offset main settings. */
    /** The resolved title of the curve {@link #createCurveView} made last, or null while it is being read. */
    private String curveTitle;

    private JComponent createCurveView(IniFileModel ini, CurveModel curve, Runnable notifyEdit) {
        return createCurveView(ini, curve, notifyEdit, false);
    }

    /** @param titleInHeader the panel's header shows the title, so the chart does not */
    private JComponent createCurveView(IniFileModel ini, CurveModel curve, Runnable notifyEdit, boolean titleInHeader) {
        IniField xField = ini.findIniField(curve.getxBins()).orElse(null);
        IniField yField = ini.findIniField(curve.getyBins()).orElse(null);
        if (xField == null || yField == null) {
            return new JLabel("Curve bins are missing from the INI");
        }
        if (xField.getPageIndex() != yField.getPageIndex()) {
            return new JLabel("Curve bins are on different ECU pages");
        }
        int pageIndex = xField.getPageIndex();
        ConfigurationImage values = pageIndex == 0 ? workingImage : uiContext.getWorkingSecondaryTunePages().get(pageIndex);
        if (values != null && (!TuningBins.fitsIn(xField, values) || !TuningBins.fitsIn(yField, values))) {
            return new JLabel("Curve data is outside the loaded tune. Check the INI and reconnect.");
        }
        watchUnits(xField);
        watchUnits(yField);
        if (pageIndex == 0) {
            CurveWidget widget = new CurveWidget(curve, ini, workingImage);
            // [tag:unburned_marks]
            widget.setUnburnedWording(this::unburnedWording);
            widget.setBurnedImage(() -> burnedImage.get());
            widget.setRamImage(() -> ramImage.get());
            unburnedViewRefreshers.add(widget::refreshUnburnedMarks);
            widget.setOnEdit(() -> {
                notifyEdit.run();
                refreshUnburnedMarks();
            });
            widget.setOnUndoBoundary(() -> onUndoBoundary.run());
            // Δ is remembered per curve, beside the tables' per-table options
            widget.setPreferences(tableOrientationConfig.getChild(curve.getCurveId()));
            widget.setTitleShown(!titleInHeader);
            curveTitle = widget.getTitle();
            return widget.getContentPane();
        }

        if (values != null) {
            CurveWidget widget = new CurveWidget(curve, ini, values, workingImage, true);
            widget.setTitleShown(!titleInHeader);
            curveTitle = widget.getTitle();
            return widget.getContentPane();
        }

        int offset = Math.min(xField.getOffset(), yField.getOffset());
        int end = Math.max(xField.getOffset() + xField.getSize(), yField.getOffset() + yField.getSize());
        for (String label : Arrays.asList(curve.getTitle(), curve.getXLabel(), curve.getYLabel(),
            xField.getUnits(), yField.getUnits())) {
            for (String variable : ExpressionEvaluator.extractVariables(label)) {
                IniField labelField = ini.findIniField(variable).orElse(null);
                if (labelField != null && labelField.getPageIndex() == pageIndex) {
                    offset = Math.min(offset, labelField.getOffset());
                    end = Math.max(end, labelField.getOffset() + Math.max(4, labelField.getSize()));
                }
            }
        }
        final int readOffset = offset;
        final int readEnd = end;
        JPanel panel = new JPanel(new BorderLayout());
        JLabel status = new JLabel("Reading from ECU...");
        panel.add(status, BorderLayout.NORTH);
        ConfigurationImage configImage = workingImage;
        pageReader.read(pageIndex, readOffset, readEnd - readOffset, data -> {
            if (data == null || data.length != readEnd - readOffset) {
                status.setText("Connect to the ECU to view this curve");
                return;
            }
            byte[] page = new byte[readEnd];
            System.arraycopy(data, 0, page, readOffset, data.length);
            CurveWidget widget = new CurveWidget(curve, ini,
                new ConfigurationImage(page, pageByteOrder(configImage, ini)), configImage, true);
            widget.setTitleShown(!titleInHeader);
            panel.remove(status);
            panel.add(widget.getContentPane(), BorderLayout.CENTER);
            panel.revalidate();
            panel.repaint();
        });
        return panel;
    }

    public CalibrationDialogWidget(UIContext uiContext) {
        this(uiContext, new Node());
    }

    public CalibrationDialogWidget(UIContext uiContext, Node tableOrientationConfig) {
        this.uiContext = uiContext;
        this.tableOrientationConfig = tableOrientationConfig;
        contentPane.setLayout(new FillHeight.Column(contentPane));
        contentPane.setAlignmentX(Component.LEFT_ALIGNMENT);
        // [tag:panel_maximize] panels shown again follow their settings' show/hide expressions
        maximizer.setAfterRestore(this::applyExpressions);
        maximizer.setOnResetPage(this::resetPageLayout);
        mover.setOnArranged(() -> {
            wirePanelSizes();
            Node sizes = panelSizesNode();
            if (sizes != null) {
                PanelSizes.save(contentPane, sizes);
            }
            updateMaximizable();
        });
        // Refresh readouts whenever the ECU sends new output-channel data.
        // Indicator panels register their own SensorCentral listeners independently.
        readoutListenerToken = SensorCentral.getInstance().addListener(
            () -> SwingUtilities.invokeLater(this::onLiveData), new SensorSubscription());
        readoutListenerToken.setActive(false);
    }

    private static void applyLayout(JPanel panel, String layoutHint) {
        if ("border".equalsIgnoreCase(layoutHint)) {
            // [tag:panel_gap] titled panels keep half the gap above and below their outlines themselves
            panel.setLayout(new ConstrainedBorderLayout(PanelGap.SIZE, PanelGap.SIZE / 2));
        } else if ("xAxis".equalsIgnoreCase(layoutHint)) {
            panel.setLayout(new BoxLayout(panel, BoxLayout.X_AXIS));
        } else {
            panel.setLayout(new FillHeight.Column(panel));
        }
    }

    /**
     * [tag:page_fills_window] Marks the way from each table and curve up to the page; the page
     * fills a tall window when at least one of them can take the spare height.
     */
    private void fitHeightToWindow() {
        boolean fills = false;
        for (JComponent grower : heightGrowers) {
            fills |= FillHeight.propagate(grower, contentPane);
        }
        viewportPane.fillHeight = fills;
        if (fills) {
            // [tag:panel_dividers]
            FillHeight.installDividers(contentPane);
            arrangePanels();
            Node sizes = panelSizesNode();
            if (sizes != null) {
                PanelSizes.restore(contentPane, sizes);
            }
            wirePanelSizes();
            updateMaximizable();
        }
    }

    /**
     * [tag:panel_move] The page's outer row or column of panels can be moved around; a saved
     * arrangement is applied before the divider positions, which belong to it.
     */
    private void arrangePanels() {
        Container outer = null;
        int outerDepth = Integer.MAX_VALUE;
        for (Container group : PanelSizes.groups(contentPane)) {
            int depth = 0;
            for (Container c = group; c != null && c != contentPane; c = c.getParent()) {
                depth++;
            }
            if (depth < outerDepth) {
                outerDepth = depth;
                outer = group;
            }
        }
        if (outer instanceof JComponent) {
            Node page = currentKey == null ? null : tableOrientationConfig.getChild(PanelMover.NODE).getChild(currentKey);
            mover.setRoot((JComponent) outer, page);
        }
    }

    /** [tag:panel_maximize] Tables and curves with a divider beside them, or that can be moved, can take the whole page. */
    private void updateMaximizable() {
        Set<JComponent> maximizable = new LinkedHashSet<>();
        for (Container group : PanelSizes.groups(contentPane)) {
            maximizable.addAll(PanelSizes.blocks(group));
        }
        if (mover.getPanels().size() > 1) {
            maximizable.addAll(mover.getPanels());
        }
        maximizable.removeIf(block -> !FillHeight.grows(block));
        maximizer.setPanels(new ArrayList<>(maximizable));
    }

    private Node panelSizesNode() {
        return currentKey == null ? null : tableOrientationConfig.getChild(PanelSizes.NODE).getChild(currentKey);
    }

    /** [tag:panel_sizes] Each divider move is kept, so the page opens with the sizes it was left with. */
    private void wirePanelSizes() {
        Node page = panelSizesNode();
        if (page == null) {
            return;
        }
        Runnable save = () -> PanelSizes.save(contentPane, page);
        for (Container group : PanelSizes.groups(contentPane)) {
            for (Component child : group.getComponents()) {
                if (child instanceof PanelDivider) {
                    ((PanelDivider) child).setOnChange(save);
                    ((PanelDivider) child).setOnResetPage(this::resetPageLayout);
                }
            }
        }
    }

    /** "Reset layout": the panels back where the INI puts them, at their natural sizes. */
    private void resetPageLayout() {
        maximizer.restore();
        PanelSizes.clear(contentPane);
        mover.reset();
        Node page = panelSizesNode();
        if (page != null) {
            PanelSizes.save(contentPane, page);
        }
    }

    private JComponent growsWithWindow(JComponent component) {
        FillHeight.mark(component);
        heightGrowers.add(component);
        return component;
    }

    /** Name of the left part of a header row, where page tools such as "Generate base VE..." go. */
    static final String HEADER_TOOLS = "topicHelpTools";
    /** Horizontal padding inside the page card (plus its 1 px border). */
    static final int FRAME_PADDING = 10;
    /** Name of the page's detach button, at the right end of its header line. */
    static final String DETACH_NAME = "detachPage";
    /** Name of the right part of a header row, holding "About this page". */
    static final String HEADER_LINK = "topicHelpLink";

    /**
     * Keeps help outside the INI layout, especially panels already using BorderLayout.NORTH: a header
     * row above the body with "About this section" at its right end and room for tool buttons at its
     * left.
     *
     * @param helpKey the panel's dialog name, for its help-file help
     */
    private static JPanel prepareTopicHelp(JPanel container, String reference, IniFileModel ini, String helpKey, String title) {
        JButton help = CalibrationFieldFactory.createTopicHelpButton(ini, reference,
            CalibrationFieldFactory.ABOUT_SECTION, helpKey, title);
        if (help == null) {
            return container;
        }
        return prepareHeader(container, help, false);
    }

    /** A header row above a new body, which is returned; {@code help} at its right end when given. */
    private static JPanel prepareHeader(JPanel container, JButton help, boolean isPage) {
        JPanel tools = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 4));
        tools.setName(HEADER_TOOLS);
        JPanel header = new JPanel(new BorderLayout());
        header.putClientProperty(PanelMaximizer.KEEP, Boolean.TRUE);
        header.add(tools, BorderLayout.CENTER);
        JPanel linkCell = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 4));
        linkCell.setName(HEADER_LINK);
        if (help != null) {
            linkCell.add(help);
        }
        header.add(linkCell, BorderLayout.EAST);
        JPanel body = new JPanel();
        body.setAlignmentX(Component.LEFT_ALIGNMENT);
        container.setLayout(new BorderLayout());
        container.add(header, BorderLayout.NORTH);
        container.add(body, BorderLayout.CENTER);
        return body;
    }

    /** Like {@link #prepareTopicHelp}, for the page itself: "About this page", and tool buttons join its header. */
    private JPanel preparePageHelp(JPanel container, String reference, IniFileModel ini, String pageKey) {
        JButton help = CalibrationFieldFactory.createTopicHelpButton(ini, reference, CalibrationFieldFactory.ABOUT_PAGE,
            pageKey, pageTitle(ini, pageKey));
        pageToolbar = null;
        pageHeader = null;
        String title = pageTitle(ini, pageKey);
        pageTitleShown = title != null;
        if (help == null && detachButton == null && title == null) {
            return container;
        }
        JPanel body = prepareHeader(container, help, true);
        pageHeader = (JPanel) ((BorderLayout) container.getLayout()).getLayoutComponent(BorderLayout.NORTH);
        pageToolbar = (JPanel) ((BorderLayout) pageHeader.getLayout()).getLayoutComponent(BorderLayout.CENTER);
        if (title != null) {
            // [tag:page_title_bar] the page's name on the left of its header line
            JLabel label = new JLabel(title);
            label.setName(PAGE_TITLE);
            label.setFont(label.getFont().deriveFont(Font.BOLD, label.getFont().getSize2D() + 2f));
            label.setForeground(TuningStyle.text());
            label.setBorder(BorderFactory.createEmptyBorder(0, 2, 0, 8));
            pageToolbar.add(label);
        }
        JPanel links = (JPanel) ((BorderLayout) pageHeader.getLayout()).getLayoutComponent(BorderLayout.EAST);
        // [tag:header_buttons_column] indented like a panel's own header buttons (its border's padding
        // and the actions cell's end gap), so the page's buttons line up above the panels' buttons
        links.setBorder(BorderFactory.createEmptyBorder(0, 0, 0,
            GradientTitleBorder.PADDING + PanelMaximizer.ActionsCell.GAP));
        if (detachButton != null) {
            // [tag:page_detach_button] in the header line, so no panel's buttons can end up under it
            links.add(detachButton);
        }
        return body;
    }

    /** Name of the page's title in its header line. */
    static final String PAGE_TITLE = "pageTitle";
    /** [tag:page_title_bar] Names a page from its key; null when pages show no title line. */
    private java.util.function.BiFunction<IniFileModel, String, String> pageTitles;
    /** The current page shows its name in its header line, so its table or curve need not. */
    private boolean pageTitleShown;

    /**
     * [tag:page_title_bar] Gives each page a header line with its name on the left, where
     * "About this page" and the detach button are on the right.
     */
    void setPageTitles(java.util.function.BiFunction<IniFileModel, String, String> pageTitles) {
        this.pageTitles = pageTitles;
    }

    private String pageTitle(IniFileModel ini, String pageKey) {
        if (pageTitles == null || ini == null || pageKey == null) {
            return null;
        }
        try {
            String title = pageTitles.apply(ini, pageKey);
            return title == null || title.trim().isEmpty() ? null : title;
        } catch (RuntimeException e) {
            // a page the INI cannot name keeps no title
            return null;
        }
    }

    /**
     * [tag:page_detach_button] Gives each page a detach button at the right end of its header line,
     * next to "About this page"; a page without that link gets a header line for the button alone.
     */
    void setDetachAction(Runnable detach) {
        detachButton = PanelMaximizer.headerButton(DETACH_NAME, new DetachIcon());
        detachButton.setToolTipText("Detach this page into a separate window");
        detachButton.getAccessibleContext().setAccessibleName("Detach panel");
        detachButton.addActionListener(event -> detach.run());
        detachButton.setVisible(false);
    }

    /** Shows the detach button while the page can be detached. */
    void setDetachAvailable(boolean available) {
        if (detachButton != null) {
            detachButton.setVisible(available);
            updatePageHeader();
        }
    }

    JButton getDetachButtonForTests() {
        return detachButton;
    }

    /** The page's header line shows while it holds anything: a header with only a hidden detach button does not. */
    private void updatePageHeader() {
        if (pageHeader == null) {
            return;
        }
        boolean shown = pageToolbar != null && pageToolbar.getComponentCount() > 0;
        JPanel links = (JPanel) ((BorderLayout) pageHeader.getLayout()).getLayoutComponent(BorderLayout.EAST);
        for (Component c : links.getComponents()) {
            shown |= c.isVisible();
        }
        if (pageHeader.isVisible() != shown) {
            pageHeader.setVisible(shown);
            pageHeader.revalidate();
        }
    }

    /**
     * Adds "Generate base VE..." for the VE table: in the page's Help row when it has one, saving a
     * row above the table, otherwise in a row of its own.
     */
    private JComponent withVeGenerator(JComponent tableContent, TableModel table, IniFileModel ini) {
        //TODO: nicer injection of this button? maybe a comment on the .ini and then hook this?
        if (!"veTableTbl".equals(table.getTableId())) {
            return tableContent;
        }
        JButton button = new JButton("Generate base VE...");
        button.addActionListener(e -> showVeGeneratorPanel(ini));
        if (pageToolbar != null) {
            pageToolbar.add(button);
            return tableContent;
        }
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 4));
        row.add(button);
        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.setAlignmentX(Component.LEFT_ALIGNMENT);
        wrapper.add(row, BorderLayout.NORTH);
        wrapper.add(tableContent, BorderLayout.CENTER);
        return wrapper;
    }

    /** Where a panel's settings, table or curve are: below its header row when it has one. */
    public static JPanel panelBody(JPanel panel) {
        if (panel.getLayout() instanceof BorderLayout) {
            BorderLayout layout = (BorderLayout) panel.getLayout();
            Component header = layout.getLayoutComponent(BorderLayout.NORTH);
            Component body = layout.getLayoutComponent(BorderLayout.CENTER);
            if (header instanceof JComponent && ((JComponent) header).getClientProperty(PanelMaximizer.KEEP) != null
                && body instanceof JPanel) {
                return (JPanel) body;
            }
        }
        return panel;
    }

    /** A titled panel's parts its fields are rendered into: the body, and its title line. */
    private static final class Card {
        final JPanel body;
        final GradientTitleBorder border;
        final JPanel linkCell;

        Card(JPanel body, GradientTitleBorder border, JPanel linkCell) {
            this.body = body;
            this.border = border;
            this.linkCell = linkCell;
        }
    }

    private static String displayName(DialogModel dialog) {
        String uiName = dialog.getUiName();
        return uiName == null || uiName.isEmpty() ? dialog.getKey() : uiName;
    }

    /**
     * [tag:panel_header] A titled panel with one header line: the title, then links and "About this
     * section", then the [tag:panel_maximize] [tag:panel_move] buttons the page gives it once laid out.
     */
    private Card prepareTitledCard(JPanel card, String title, String reference, IniFileModel ini, String helpKey) {
        JButton help = CalibrationFieldFactory.createTopicHelpButton(ini, reference, CalibrationFieldFactory.ABOUT_SECTION,
            helpKey, title);
        JPanel body = prepareHeader(card, help, false);
        GradientTitleBorder border = GradientTitleBorder.installBorder(title, card);
        JPanel linkCell = moveHeaderIntoTitleLine(card, border);
        PanelMaximizer.ActionsCell actions = maximizer.createActionsCell();
        linkCell.add(actions);
        card.putClientProperty(PanelMaximizer.ACTIONS, actions);
        return new Card(body, border, linkCell);
    }

    /** A table or curve in a titled panel like the settings around it. */
    private JComponent titledCard(JComponent view, String title, String reference, IniFileModel ini, String helpKey) {
        JPanel card = new JPanel();
        String shown = title == null ? "" : title;
        card.setName(shown);
        Card parts = prepareTitledCard(card, shown, reference, ini, helpKey);
        parts.body.setLayout(new BorderLayout());
        parts.body.add(view, BorderLayout.CENTER);
        return card;
    }

    /**
     * [tag:panel_header] One header line per titled panel: its "About this section" row moves up
     * beside the title instead of taking a line of its own under it. Returns the row's link cell.
     */
    private static JPanel moveHeaderIntoTitleLine(JPanel panel, GradientTitleBorder border) {
        JPanel header = (JPanel) ((BorderLayout) panel.getLayout()).getLayoutComponent(BorderLayout.NORTH);
        JPanel tools = (JPanel) ((BorderLayout) header.getLayout()).getLayoutComponent(BorderLayout.CENTER);
        JPanel linkCell = (JPanel) ((BorderLayout) header.getLayout()).getLayoutComponent(BorderLayout.EAST);
        // the title is painted where the row's left part would start
        tools.setBorder(BorderFactory.createEmptyBorder(0,
            border.titleWidth(panel) - GradientTitleBorder.PADDING + 8, 0, 0));
        ((FlowLayout) tools.getLayout()).setVgap(0);
        ((FlowLayout) linkCell.getLayout()).setVgap(0);
        header.add(Box.createVerticalStrut(GradientTitleBorder.TITLE_HEIGHT), BorderLayout.WEST);
        border.setTitleLine(header);
        return linkCell;
    }

    public ConfigurationImage getWorkingImage() {
        return workingImage;
    }

    /**
     * Drops any in-progress edits. Called when the ECU disconnects so stale calibrations
     * from the previous board are not carried over to the next connection.
     */
    public void reset() {
        viewportPane.fillWidth = false;
        viewportPane.fillHeight = false;
        workingImage = null;
        currentKey = null;
        currentIniFileModel = null;
        unburnedMarks.clear();
        unburnedViewRefreshers.clear();
        tableViews.clear();
        heightGrowers.clear();
        maximizer.clear();
        CalibrationFieldFactory.closeHelpPopup();
        clearLiveComponents();
        contentPane.removeAll();
        contentPane.revalidate();
        contentPane.repaint();
        onViewChanged.run();
    }

    public void update(DialogModel dialogModel, IniFileModel iniFileModel, ConfigurationImage ci) {
        fieldHighlight.clear();
        currentKey = dialogModel == null ? null : dialogModel.getKey();
        viewportPane.fillWidth = false;
        viewportPane.fillHeight = false;
        CalibrationFieldFactory.closeHelpPopup();
        final DialogModel capturedDm = dialogModel;
        final IniFileModel capturedIni = iniFileModel;
        currentViewRestorer = () -> update(capturedDm, capturedIni, workingImage);
        workingImage = ci != null ? ci.clone() : null;
        currentIniFileModel = iniFileModel;
        clearLiveComponents();
        expressionRows.clear();
        unburnedMarks.clear();
        unburnedViewRefreshers.clear();
        tableViews.clear();
        heightGrowers.clear();
        maximizer.clear();
        triggerImageUpdaters.clear();
        contentPane.removeAll();
        pageToolbar = null;
        if (dialogModel != null) {
            String uiName = dialogModel.getUiName();
            if (uiName == null || uiName.isEmpty()) {
                uiName = dialogModel.getKey();
            }
            contentPane.setName(uiName);

            JPanel body = preparePageHelp(contentPane, dialogModel.getTopicHelp(), iniFileModel, dialogModel.getKey());
            applyLayout(body, dialogModel.getLayoutHint());
            contentPane.setAlignmentX(Component.LEFT_ALIGNMENT);
            fillPanel(body, dialogModel, iniFileModel, ci,
                getFieldLabelWidth(dialogModel, iniFileModel, new HashSet<>()),
                getFieldEditorWidth(dialogModel, iniFileModel, ci, new HashSet<>()));

            if (TriggerImageHelper.isTriggerPanel(dialogModel.getKey(), uiName)) {
                addTriggerImage(body, dialogModel.getKey(), uiName);
            }
        }
        fitHeightToWindow();
        refreshUnburnedMarks();
        updateLiveDemand();
        updatePageHeader();
        contentPane.revalidate();
        contentPane.repaint();
        // After the initial layout gives children their actual widths,
        // WrapLayout can compute correct wrapped heights on the second pass.
        // invalidateTree is needed because revalidate() only invalidates the
        // component and its ancestors, not children — so children return
        // stale cached preferred sizes computed before wrapping.
        SwingUtilities.invokeLater(() -> {
            SwingUtil.invalidateTree(contentPane);
            contentPane.revalidate();
            contentPane.repaint();
        });
        onViewChanged.run();
    }

    public void update(String key) {
        IniFileModel iniFileModel = uiContext.iniFileState.getIniFileModel();
        ConfigurationImage ci = uiContext.getBinaryProtocol().getControllerConfiguration();
        update(key, iniFileModel, ci);
    }

    public void update(String key, IniFileModel iniFileModel, ConfigurationImage ci) {
        fieldHighlight.clear();
        currentKey = key;
        currentIniFileModel = iniFileModel;
        viewportPane.fillWidth = false;
        viewportPane.fillHeight = false;
        CalibrationFieldFactory.closeHelpPopup();
        final String capturedKey = key;
        final IniFileModel capturedIniForRestore = iniFileModel;
        currentViewRestorer = () -> update(capturedKey, capturedIniForRestore, workingImage);
        clearLiveComponents();
        expressionRows.clear();
        unburnedMarks.clear();
        unburnedViewRefreshers.clear();
        tableViews.clear();
        heightGrowers.clear();
        maximizer.clear();
        triggerImageUpdaters.clear();
        contentPane.removeAll();
        pageToolbar = null;
        workingImage = ci != null ? ci.clone() : null;
        if (key != null) {
            DialogModel dialog = iniFileModel.getDialogs().get(key);
            if (dialog != null) {
                update(dialog, iniFileModel, ci);
                return;
            }
            Runnable notifyEdit = () -> { if (onConfigChange != null) onConfigChange.accept(workingImage); };

            // [tag:table_map3d_pages] a 3D map id opens its table with the 3D view showing
            TableModel table = TablePages.find(iniFileModel, key);
            if (table != null) {
                viewportPane.fillWidth = true;
                JPanel body = preparePageHelp(contentPane, table.getTopicHelp(), iniFileModel, key);
                body.setLayout(new FillHeight.Column(body));
                body.add(growsWithWindow(withVeGenerator(
                    createTableView(iniFileModel, table, notifyEdit, TablePages.isMap3d(iniFileModel, key),
                        pageTitleShown),
                    table, iniFileModel)));
            } else {
                CurveModel curve = iniFileModel.getCurves().get(key);
                if (curve != null) {
                    viewportPane.fillWidth = true;
                    JPanel body = preparePageHelp(contentPane, curve.getTopicHelp(), iniFileModel, key);
                    body.setLayout(new FillHeight.Column(body));
                    body.add(growsWithWindow(createCurveView(iniFileModel, curve, notifyEdit,
                        pageTitleShown)));
                }
            }
        }
        fitHeightToWindow();
        updateLiveDemand();
        updatePageHeader();
        contentPane.revalidate();
        contentPane.repaint();
        onViewChanged.run();
    }

    private void fillPanel(JPanel container, DialogModel dialogModel, IniFileModel iniFileModel,
                           ConfigurationImage ci, int fieldLabelWidth, int fieldEditorWidth) {
        Runnable notifyEdit = () -> { if (onConfigChange != null) onConfigChange.accept(workingImage); };

        List<DialogModel.DialogEntry> entries = dialogModel.getOrderedEntries();
        if (entries.isEmpty()) {
            entries = synthesizeOrderedEntries(dialogModel);
        }
        if (entries.isEmpty()) {
            // readoutPanel dialogs: only have readouts (no fields/commands/panels/etc.)
            renderReadouts(container, dialogModel, iniFileModel);
            return;
        }

        boolean isBorderLayout = container.getLayout() instanceof BorderLayout;
        boolean summaryShown = false;
        JPanel[] horizontalPanelRef = {null};
        List<IndicatorModel> pendingIndicators = new ArrayList<>();
        List<String> pendingGauges = new ArrayList<>();

        for (DialogModel.DialogEntry entry : entries) {
            // Flush accumulated groups when the run of same-type entries ends
            if (entry.kind != DialogModel.DialogEntry.Kind.INDICATOR && !pendingIndicators.isEmpty()) {
                renderIndicatorGroup(container, pendingIndicators, iniFileModel, ci, dialogModel.getReadoutColumns());
                pendingIndicators.clear();
            }
            if (entry.kind != DialogModel.DialogEntry.Kind.GAUGE && !pendingGauges.isEmpty()) {
                renderGaugeGroup(container, pendingGauges, iniFileModel);
                pendingGauges.clear();
            }
            // Non-panel entries break any ongoing horizontal panel group (for non-border layouts)
            if (entry.kind != DialogModel.DialogEntry.Kind.PANEL && !isBorderLayout) {
                horizontalPanelRef[0] = null;
            }

            switch (entry.kind) {
                case FIELD:
                    renderField(container, entry.getAs(DialogModel.Field.class), iniFileModel, ci,
                        fieldLabelWidth, fieldEditorWidth);
                    break;
                case RUNTIME_VALUE:
                    renderRuntimeValue(container, entry.getAs(DialogModel.Field.class), iniFileModel, ci);
                    break;
                case COMMAND:
                    DialogModel.Command command = entry.getAs(DialogModel.Command.class);
                    JPanel commandRow = CalibrationFieldFactory.createCommandRow(command,
                        buildCommandExecutor(command.getCommand()));
                    if (command.getEnableExpression() != null) {
                        ExpressionRow exprRow = new ExpressionRow(commandRow, command.getEnableExpression(), null);
                        expressionRows.add(exprRow);
                        ConfigurationImage evalImage = workingImage != null ? workingImage : ci;
                        if (evalImage != null) {
                            applyExpressionState(exprRow, iniFileModel, evalImage);
                        }
                    }
                    container.add(commandRow);
                    break;
                case INDICATOR:
                    pendingIndicators.add(entry.getAs(IndicatorModel.class));
                    break;
                case GAUGE:
                    pendingGauges.add(entry.getAs(String.class));
                    break;
                case PANEL:
                    // [tag:settings_summary_line] panels repeated from other pages become one line
                    if (SettingsSummaryLine.isSummarized(dialogModel.getKey(), entry.getAs(PanelModel.class))) {
                        if (!summaryShown && ci != null) {
                            summaryShown = true;
                            List<SettingsSummaryLine.Item> items =
                                SettingsSummaryLine.items(dialogModel.getKey(), iniFileModel, ci);
                            if (!items.isEmpty()) {
                                JComponent line = SettingsSummaryLine.create(dialogModel.getKey(), items, settingOpener);
                                if (isBorderLayout) {
                                    container.add(line, BorderLayout.NORTH);
                                } else {
                                    container.add(line);
                                }
                            }
                        }
                        break;
                    }
                    renderPanelEntry(container, entry.getAs(PanelModel.class), iniFileModel, ci,
                            isBorderLayout, horizontalPanelRef, notifyEdit, fieldLabelWidth, fieldEditorWidth);
                    break;
            }
        }

        // Flush any remaining accumulated groups
        if (!pendingIndicators.isEmpty()) {
            renderIndicatorGroup(container, pendingIndicators, iniFileModel, ci, dialogModel.getReadoutColumns());
        }
        if (!pendingGauges.isEmpty()) {
            renderGaugeGroup(container, pendingGauges, iniFileModel);
        }
        spacePanels(container);
        CalibrationFieldFactory.muteCommandNotes(container);
    }

    /** A panel, table or curve, or a row of panels side by side, as opposed to a setting's row. */
    private static final String PANEL_BLOCK = "rusefi.panelBlock";

    private static <T extends JComponent> T markPanelBlock(T component) {
        component.putClientProperty(PANEL_BLOCK, Boolean.TRUE);
        return component;
    }

    private static boolean isPanelBlock(Component component) {
        return component instanceof JComponent && ((JComponent) component).getClientProperty(PANEL_BLOCK) != null;
    }

    /**
     * [tag:panel_gap] The same gap between panels everywhere: between all panels of an xAxis
     * dialog, and between panels one above the other in a column.
     */
    private static void spacePanels(JPanel container) {
        LayoutManager layout = container.getLayout();
        boolean row = layout instanceof BoxLayout
            && (((BoxLayout) layout).getAxis() == BoxLayout.X_AXIS || ((BoxLayout) layout).getAxis() == BoxLayout.LINE_AXIS);
        boolean column = layout instanceof FillHeight.Column;
        if (!row && !column) {
            return;
        }
        Component[] children = container.getComponents();
        for (int i = children.length - 1; i > 0; i--) {
            if (row || (isPanelBlock(children[i]) && isPanelBlock(children[i - 1]))) {
                container.add(new PanelGap(row), i);
            }
        }
    }

    private static boolean isTitled(DialogModel dialog) {
        return dialog.getUiName() != null && !dialog.getUiName().trim().isEmpty();
    }

    private static int titledPanelInset() {
        JPanel probe = new JPanel();
        GradientTitleBorder.installBorder("x", probe);
        return probe.getInsets().left;
    }

    private static int getFieldLabelWidth(DialogModel dialog, IniFileModel iniFileModel, Set<String> visited) {
        if (dialog == null || !visited.add(dialog.getKey())) {
            return 0;
        }
        int width = 0;
        for (DialogModel.Field field : dialog.getFields()) {
            if (!iniFileModel.findIniField(field.getKey()).isPresent()) {
                continue;
            }
            JLabel label = new JLabel(field.getUiName());
            CalibrationFieldFactory.applyStyle(label);
            width = Math.max(width, label.getPreferredSize().width + CalibrationFieldFactory.LABEL_TEXT_SLACK);
        }
        for (PanelModel panel : dialog.getPanels()) {
            DialogModel subDialog = panel.resolveDialog(iniFileModel);
            int nested = getFieldLabelWidth(subDialog, iniFileModel, visited);
            if (nested > 0 && isTitled(subDialog)) {
                // A titled panel's labels get this width less its border inset (see the panel
                // rendering), so its widest label needs the inset added back to stay whole.
                nested += titledPanelInset();
            }
            width = Math.max(width, nested);
        }
        return Math.min(width, CalibrationFieldFactory.MAX_LABEL_WIDTH);
    }

    private static int getFieldEditorWidth(DialogModel dialog, IniFileModel iniFileModel,
                                           ConfigurationImage ci, Set<String> visited) {
        if (dialog == null || !visited.add(dialog.getKey())) {
            return 0;
        }
        int width = 0;
        for (DialogModel.Field field : dialog.getFields()) {
            Optional<IniField> iniField = iniFileModel.findIniField(field.getKey());
            if (iniField.isPresent()) {
                try {
                    String currentValue = ci == null ? "" :
                        ConfigurationImageGetterSetter.getStringValue(
                            CalibrationFieldFactory.displayField(iniField.get(), iniFileModel, ci), ci);
                    width = Math.max(width,
                        CalibrationFieldFactory.getFieldEditorPreferredWidth(field, iniField.get(), currentValue));
                } catch (OrdinalOutOfRangeException e) {
                    // The corresponding field row will render as a label instead of an editor.
                }
            }
        }
        for (PanelModel panel : dialog.getPanels()) {
            width = Math.max(width,
                getFieldEditorWidth(panel.resolveDialog(iniFileModel), iniFileModel, ci, visited));
        }
        return width;
    }

    /**
     * The titled group whose fields are being rendered and that has no header link yet: its first
     * text line that is only a link becomes "Fuel guide ↗" in its title line instead of a row.
     */
    private GradientTitleBorder headerLinkBorder;
    private JPanel headerLinkGroup;
    /** [tag:panel_header] The links at the right of that group's title line, when it has "About this section". */
    private JPanel headerLinkCell;

    private void renderField(JPanel container, DialogModel.Field field, IniFileModel iniFileModel,
                              ConfigurationImage ci, int fieldLabelWidth, int fieldEditorWidth) {
        Integer pcStringLength = iniFileModel.getPcStringVariables().get(field.getKey());
        if (pcStringLength != null) {
            JTextField editor = new JTextField(Math.min(pcStringLength, 32));
            JTextField previous = pcStringEditors.putIfAbsent(field.getKey(), editor);
            if (previous != null) {
                editor.setDocument(previous.getDocument());
            }
            JPanel row = CalibrationFieldFactory.createPcStringRow(field, editor, pcStringLength);
            registerFieldExpressions(row, field, iniFileModel, ci);
            row.putClientProperty(FIELD_KEY, field.getKey());
            container.add(row);
            return;
        }

        String uiName = field.getUiName();
        if (headerLinkBorder != null && CalibrationFieldFactory.isLinkOnly(uiName)
            && !iniFileModel.findIniField(field.getKey()).isPresent()) {
            if (headerLinkCell != null) {
                // [tag:panel_header] beside "About this section", which already has the title line's right end
                headerLinkCell.add(Box.createHorizontalStrut(8), 0);
                headerLinkCell.add(CalibrationFieldFactory.createLinkLabel(uiName, headerLinkBorder.getTitle()), 0);
            } else {
                String url = CalibrationFieldFactory.linkUrl(uiName);
                headerLinkBorder.setLink(headerLinkGroup,
                    CalibrationFieldFactory.linkName(uiName, headerLinkBorder.getTitle()), url,
                    () -> CalibrationFieldFactory.openUrl(url));
            }
            headerLinkBorder = null;
            headerLinkCell = null;
            return;
        }
        Runnable fieldChange = () -> {
            // A load override can change the units of an axis on this very page.
            if (unitSelectors.contains(field.getKey())) {
                currentViewRestorer.run();
            }
            refreshUnburnedMarks();
            refreshExpressions();
            if ("trigger_type".equalsIgnoreCase(field.getKey()) ||
                "vvtMode1".equalsIgnoreCase(field.getKey()) ||
                "vvtMode2".equalsIgnoreCase(field.getKey())) {
                updateTriggerImage();
            }
        };
        Optional<IniField> iniField = iniFileModel.findIniField(field.getKey());
        iniField.ifPresent(this::watchUnits);
        // [tag:setting_entry_accept] a value accepted in a text field is its own undo step
        boolean textEntry = iniField.isPresent() && !(iniField.get() instanceof EnumIniField);
        Runnable onChange = !textEntry ? fieldChange : () -> {
            onUndoBoundary.run();
            fieldChange.run();
            onUndoBoundary.run();
        };
        Map<String, String> tooltips = iniFileModel.getTooltips();
        String helpText = tooltips == null ? null : tooltips.get(field.getKey());
        JPanel row = iniField.map(value -> {
            try {
                return CalibrationFieldFactory.createFieldRow(
                    field, value, ci, workingImage, onChange, onShowInPinout,
                    fieldLabelWidth, fieldEditorWidth, helpText, iniFileModel);
            } catch (OrdinalOutOfRangeException e) {
                log.warn("Skipping field " + field.getKey() + " with out-of-range ordinal: " + e.getMessage());
                return CalibrationFieldFactory.createLabelRow(field);
            }
        }).orElseGet(() -> CalibrationFieldFactory.createLabelRow(field));
        if (fieldRowVerticalMargin > 0 && iniField.isPresent()) {
            row.setBorder(BorderFactory.createEmptyBorder(
                fieldRowVerticalMargin, 0, fieldRowVerticalMargin, 0));
            CalibrationFieldFactory.fixRowHeight(row);
        }

        if (iniField.isPresent()) {
            UnburnedRowMark mark = UnburnedRowMark.install(row, iniField.get(), iniFileModel,
                SettingValueFormat.forField(field, iniField.get()), () -> workingImage, () -> burnedImage.get(), onChange);
            if (mark != null) {
                unburnedMarks.add(mark);
            }
        }
        registerFieldExpressions(row, field, iniFileModel, ci);
        row.putClientProperty(FIELD_KEY, field.getKey());
        container.add(row);
    }

    /**
     * Marks the row of setting {@code fieldKey} on the page shown and scrolls it into view, until
     * the next mouse press; false when the page has no such row. A page can have several rows for one
     * setting, with labels for different tunes: the first one shown is marked.
     */
    public boolean highlightField(String fieldKey) {
        JComponent row = null;
        for (Component component : UiUtils.getAllComponents(contentPane)) {
            if (component instanceof JComponent && fieldKey != null
                && fieldKey.equals(((JComponent) component).getClientProperty(FIELD_KEY))
                && (row == null || !row.isVisible() && component.isVisible())) {
                row = (JComponent) component;
            }
        }
        if (row == null) {
            return false;
        }
        fieldHighlight.show(row);
        return true;
    }

    /** The marked setting row, or null. */
    public JComponent getHighlightedFieldForTests() {
        return fieldHighlight.marked();
    }

    private void renderRuntimeValue(JPanel container, DialogModel.Field field, IniFileModel ini,
                                    ConfigurationImage ci) {
        JPanel row = CalibrationFieldFactory.createLabelRow(field);
        row.add(Box.createHorizontalStrut(10));
        LiveValueBar value = new LiveValueBar("---");
        value.setFont(value.getFont().deriveFont(Font.BOLD));
        // runtimeValue has no range of its own; the bar uses a gauge on the same channel
        GaugeModel gauge = ini.findGaugeByChannel(field.getKey());
        if (gauge != null) {
            GaugeScale scale = GaugeScale.fromIni(gauge, ini, ci);
            value.setRange(scale.getMin(), scale.getMax());
            value.setZones(CircularGauge.Zones.of(scale));
        }
        row.add(value);
        CalibrationFieldFactory.fixRowHeight(row);
        // runtimeValue has no precision/units arguments; show up to three decimal places.
        readoutEntries.add(new ReadoutLabelEntry(value, field.getKey(), "", 3, true));
        registerFieldExpressions(row, field, ini, ci);
        container.add(row);
    }

    private void registerFieldExpressions(JPanel row, DialogModel.Field field, IniFileModel iniFileModel,
                                         ConfigurationImage ci) {
        boolean hasExpressions = field.getEnableExpression() != null || field.getVisibleExpression() != null;
        if (hasExpressions) {
            ExpressionRow exprRow = new ExpressionRow(row, field.getEnableExpression(), field.getVisibleExpression());
            expressionRows.add(exprRow);
            ConfigurationImage evalImage = workingImage != null ? workingImage : ci;
            if (evalImage != null) {
                applyExpressionState(exprRow, iniFileModel, evalImage);
            }
        }
    }

    private void renderIndicatorGroup(JPanel container, List<IndicatorModel> indicators, IniFileModel iniFileModel, ConfigurationImage ci, int cols) {
        IndicatorPanel ip = new IndicatorPanel(indicators, iniFileModel, Math.max(1, cols));
        ip.refresh(workingImage != null ? workingImage : ci);
        ip.setActive(active);
        indicatorPanels.add(ip);
        container.add(ip.getPanel());
    }

    /**
     * Gauges scale with the width the dialog offers: the dialog fills the viewport width, panels
     * holding gauges are marked {@link ConstrainedBorderLayout#GROWS} so they take the spare
     * width, and the square grid uses the fewest columns that keep gauges within
     * {@link #LARGEST_GAUGE_SIZE} (four gauges in a medium panel form a 2x2 grid) and shares the
     * width between them, so the gauges always fill the width they are given.
     */
    private void renderGaugeGroup(JPanel container, List<String> gaugeNames, IniFileModel iniFileModel) {
        JPanel gaugePanel = new JPanel(new SquareGridLayout(2, 4, MIN_GAUGE_SIZE, READOUT_GAUGE_SIZE,
            LARGEST_GAUGE_SIZE));
        SquareGridLayout.revalidateOnWidthChange(gaugePanel);
        gaugePanel.putClientProperty(ConstrainedBorderLayout.GROWS, Boolean.TRUE);
        gaugePanel.setAlignmentX(Component.LEFT_ALIGNMENT);
        viewportPane.fillWidth = true;
        gaugeGroupsRendered++;
        for (String gaugeName : gaugeNames) {
            GaugeModel gaugeModel = iniFileModel.getGauge(gaugeName);
            if (gaugeModel != null) {
                gaugePanel.add(buildGaugeCell(gaugeModel));
            }
        }
        container.add(gaugePanel);
    }

    /** Output channels, not settings, that an expression depends on, through named expressions as well. */
    private void collectLiveChannels(String expression, Set<String> channels) {
        if (expression != null) {
            collectLiveChannels(expression, channels, new HashSet<>());
        }
    }

    private void collectLiveChannels(String expression, Set<String> channels, Set<String> visited) {
        IniFileModel ini = currentIniFileModel;
        for (String name : ExpressionEvaluator.extractVariables(expression)) {
            if (!visited.add(name.toLowerCase(Locale.ROOT)) || ini.getPcVariableNames().contains(name)
                || ini.findIniField(name).isPresent()) {
                continue;
            }
            String nested = ini.getExpressionOutputChannel(name);
            if (nested != null) {
                collectLiveChannels(nested, channels, visited);
            } else {
                channels.add(name);
            }
        }
    }

    /** @return the output channel value last received from the ECU, null for settings and unknown names */
    private static Double liveValue(IniFileModel ini, String name) {
        if (ini.findIniField(name).isPresent()) {
            return null;
        }
        double value = SensorCentral.getInstance().getValue(name);
        return Double.isNaN(value) ? null : value;
    }

    private void onLiveData() {
        if (!active) {
            return;
        }
        if (!readoutEntries.isEmpty() || !gaugeReadoutEntries.isEmpty()) {
            refreshReadouts();
        }
        if (!liveExpressionChannels.isEmpty()) {
            applyExpressions();
        }
        applyMaintainedConstants();
    }

    /**
     * [tag:maintained_ecu_constant] Copies what the ECU reports into the settings the .ini maintains
     * from output channels, such as a grabbed pedal voltage. Runs when those channels change.
     */
    private void applyMaintainedConstants() {
        IniFileModel ini = currentIniFileModel;
        if (workingImage == null || ini == null || maintainedConstantChannels.isEmpty()) {
            return;
        }
        double[] inputs = new double[maintainedConstantChannels.size()];
        int index = 0;
        for (String channel : maintainedConstantChannels) {
            inputs[index++] = SensorCentral.getInstance().getValue(channel);
        }
        if (Arrays.equals(inputs, maintainedConstantInputs)) {
            return;
        }
        maintainedConstantInputs = inputs;
        boolean changed = false;
        for (Map.Entry<String, String> entry : ini.getMaintainedConstantExpressions().entrySet()) {
            IniField field = ini.findIniField(entry.getKey()).orElse(null);
            if (field == null || !ExpressionEvaluator.containsMainPageField(workingImage, field)) {
                continue;
            }
            Double value = ExpressionEvaluator.tryEvaluateWithContext(entry.getValue(),
                ExpressionEvaluator.resolveLiveVariables(entry.getValue(), ini, workingImage, name -> liveValue(ini, name)));
            // an expression that selects the setting itself changes nothing
            if (value == null || value.isNaN() || value.isInfinite()
                || value.equals(workingImage.readNumericValue(field))) {
                continue;
            }
            byte[] content = workingImage.getContent();
            byte[] before = Arrays.copyOfRange(content, field.getOffset(), field.getOffset() + field.getSize());
            try {
                ConfigurationImageGetterSetter.setValue2(field, workingImage, field.getName(), Double.toString(value));
            } catch (RuntimeException e) {
                log.warn("Maintained value " + value + " not stored in " + field.getName() + ": " + e);
                System.arraycopy(before, 0, content, field.getOffset(), before.length);
                continue;
            }
            changed |= !Arrays.equals(before,
                Arrays.copyOfRange(content, field.getOffset(), field.getOffset() + field.getSize()));
        }
        if (!changed) {
            return;
        }
        double[] applied = maintainedConstantInputs;
        if (currentViewRestorer != null) {
            // show the new values; the same ECU report must not be applied again after the redraw
            currentViewRestorer.run();
            maintainedConstantInputs = applied;
        }
        if (onConfigChange != null) {
            onConfigChange.accept(workingImage);
        }
    }

    private void watchUnits(IniField field) {
        if (field instanceof ArrayIniField) {
            ArrayIniField array = (ArrayIniField) field;
            unitSelectors.addAll(ExpressionEvaluator.extractVariables(array.getScaleExpression()));
            unitSelectors.addAll(ExpressionEvaluator.extractVariables(array.getTranslateExpression()));
            unitSelectors.addAll(ExpressionEvaluator.extractVariables(array.getMin()));
            unitSelectors.addAll(ExpressionEvaluator.extractVariables(array.getMax()));
        } else if (field instanceof ScalarIniField) {
            ScalarIniField scalar = (ScalarIniField) field;
            unitSelectors.addAll(ExpressionEvaluator.extractVariables(scalar.getScaleExpression()));
            unitSelectors.addAll(ExpressionEvaluator.extractVariables(scalar.getTranslateExpression()));
        } else {
            return;
        }
        unitSelectors.addAll(ExpressionEvaluator.extractVariables(field.getDigits()));
        if (TsStringFunction.containsStringFunction(field.getUnits())) {
            unitSelectors.addAll(ExpressionEvaluator.extractVariables(field.getUnits()));
        }
    }

    private void clearLiveComponents() {
        unitSelectors.clear();
        pcStringEditors.clear();
        for (IndicatorPanel indicatorPanel : indicatorPanels) {
            indicatorPanel.destroy();
        }
        indicatorPanels.clear();
        readoutEntries.clear();
        gaugeReadoutEntries.clear();
        gaugeValidities.forEach(GaugeValidity::remove);
        gaugeValidities.clear();
        hasReadoutDemand = false;
        readoutListenerToken.setActive(false);
    }

    private void updateLiveDemand() {
        Set<String> channels = new LinkedHashSet<>();
        for (ReadoutLabelEntry entry : readoutEntries) {
            channels.add(entry.channel);
            if (entry.title != null && TsStringFunction.containsStringFunction(entry.title)) {
                channels.addAll(ExpressionEvaluator.extractVariables(entry.title));
            }
            if (entry.units != null && TsStringFunction.containsStringFunction(entry.units)) {
                channels.addAll(ExpressionEvaluator.extractVariables(entry.units));
            }
        }
        for (GaugeReadoutEntry entry : gaugeReadoutEntries) {
            channels.add(entry.channel);
            if (entry.hasExpressionLabels && currentIniFileModel != null) {
                GaugeModel gauge = currentIniFileModel.getGauge(entry.gaugeName);
                if (gauge != null) {
                    if (gauge.getTitleValue().isExpression()) {
                        channels.addAll(ExpressionEvaluator.extractVariables(gauge.getTitle()));
                    }
                    if (gauge.getUnitsValue().isExpression()) {
                        channels.addAll(ExpressionEvaluator.extractVariables(gauge.getUnits()));
                    }
                }
            }
        }
        // conditions and maintained settings follow output channels too
        liveExpressionChannels.clear();
        maintainedConstantChannels.clear();
        maintainedConstantInputs = null;
        if (currentIniFileModel != null) {
            for (ExpressionRow exprRow : expressionRows) {
                collectLiveChannels(exprRow.enableExpression, liveExpressionChannels);
                collectLiveChannels(exprRow.visibleExpression, liveExpressionChannels);
            }
            if (workingImage != null) {
                for (String expression : currentIniFileModel.getMaintainedConstantExpressions().values()) {
                    collectLiveChannels(expression, maintainedConstantChannels);
                }
            }
        }
        channels.addAll(liveExpressionChannels);
        channels.addAll(maintainedConstantChannels);
        hasReadoutDemand = !channels.isEmpty();
        readoutListenerToken.setSubscription(new SensorSubscription(channels.toArray(new String[0])));
        readoutListenerToken.setActive(active && hasReadoutDemand);
    }

    public void setActive(boolean active) {
        this.active = active;
        readoutListenerToken.setActive(active && hasReadoutDemand);
        for (IndicatorPanel indicatorPanel : indicatorPanels) {
            indicatorPanel.setActive(active);
        }
        gaugeValidities.forEach(validity -> validity.setActive(active));
    }

    public void destroy() {
        active = false;
        CalibrationFieldFactory.closeHelpPopup();
        clearLiveComponents();
        readoutListenerToken.remove();
    }

    private static String toBorderConstraint(String placement) {
        if (placement == null) return BorderLayout.CENTER;
        switch (placement.toLowerCase()) {
            case "north": return BorderLayout.NORTH;
            case "south": return BorderLayout.SOUTH;
            case "west":  return BorderLayout.WEST;
            case "east":  return BorderLayout.EAST;
            default:      return BorderLayout.CENTER;
        }
    }

    private void showVeGeneratorPanel(IniFileModel ini) {
        if (workingImage == null) return;
        Runnable restorer = currentViewRestorer;
        maximizer.clear();
        contentPane.removeAll();
        contentPane.setLayout(new BorderLayout());
        VeTableGeneratorPanel panel = new VeTableGeneratorPanel(
            ini, workingImage,
            patched -> { workingImage = patched; if (onConfigChange != null) onConfigChange.accept(workingImage); },
            () -> { if (restorer != null) restorer.run(); }
        );
        contentPane.add(panel, BorderLayout.CENTER);
        contentPane.revalidate();
        contentPane.repaint();
    }

    private void renderPanelEntry(JPanel container, PanelModel panel, IniFileModel iniFileModel, ConfigurationImage ci,
                                   boolean isBorderLayout, JPanel[] horizontalPanelRef, Runnable notifyEdit,
                                   int fieldLabelWidth, int fieldEditorWidth) {
        String placement = panel.getPlacement();

        JPanel targetContainer;
        String constraint = null;
        if (isBorderLayout) {
            targetContainer = container;
            constraint = toBorderConstraint(placement);
        } else {
            boolean isHorizontal = "west".equalsIgnoreCase(placement) || "center".equalsIgnoreCase(placement) || "east".equalsIgnoreCase(placement);
            if (isHorizontal) {
                if (horizontalPanelRef[0] == null) {
                    // [tag:panel_gap]
                    horizontalPanelRef[0] = new JPanel(
                        new WrapLayout(FlowLayout.LEFT, PanelGap.SIZE, PanelGap.SIZE / 2).gapsBetweenOnly());
                    markPanelBlock(horizontalPanelRef[0]);
                    horizontalPanelRef[0].setAlignmentX(Component.LEFT_ALIGNMENT);
                    container.add(horizontalPanelRef[0]);
                }
                targetContainer = horizontalPanelRef[0];
            } else {
                horizontalPanelRef[0] = null;
                targetContainer = container;
            }
        }

        CurveModel curve = iniFileModel.getCurves().get(panel.getPanelName());
        if (curve != null) {
            viewportPane.fillWidth = true;
            curveTitle = null;
            JComponent view = createCurveView(iniFileModel, curve, notifyEdit, true);
            String title = curveTitle != null ? curveTitle : curve.getTitle();
            JComponent content = growsWithWindow(titledCard(view, title, curve.getTopicHelp(), iniFileModel, panel.getPanelName()));
            CalibrationFieldFactory.applyStyle(content);
            content.setAlignmentX(Component.LEFT_ALIGNMENT);
            markPanelBlock(content);
            if (constraint != null) targetContainer.add(content, constraint); else targetContainer.add(content);
            return;
        }

        TableModel table = TablePages.find(iniFileModel, panel.getPanelName());
        if (table != null) {
            viewportPane.fillWidth = true;
            JComponent content = withVeGenerator(createTableView(iniFileModel, table, notifyEdit,
                TablePages.isMap3d(iniFileModel, panel.getPanelName()), true), table, iniFileModel);
            content = growsWithWindow(titledCard(content, table.getTitle(), table.getTopicHelp(), iniFileModel, panel.getPanelName()));
            CalibrationFieldFactory.applyStyle(content);
            content.setAlignmentX(Component.LEFT_ALIGNMENT);
            markPanelBlock(content);
            if (constraint != null) targetContainer.add(content, constraint); else targetContainer.add(content);
            return;
        }

        JPanel panelWidget = new GrowAwarePanel();
        panelWidget.setAlignmentX(Component.LEFT_ALIGNMENT);
        boolean wheelInside = false;
        int gaugeGroupsBefore = gaugeGroupsRendered;
        DialogModel subDialog = panel.resolveDialog(iniFileModel);
        String subLayoutHint = subDialog != null ? subDialog.getLayoutHint() : null;
        // [tag:panel_header] a titled panel's header line holds its links, About and panel buttons
        Card card = subDialog != null && isTitled(subDialog)
            ? prepareTitledCard(panelWidget, displayName(subDialog), subDialog.getTopicHelp(), iniFileModel, subDialog.getKey()) : null;
        JPanel body = card != null ? card.body
            : prepareTopicHelp(panelWidget, subDialog == null ? null : subDialog.getTopicHelp(), iniFileModel,
                subDialog == null ? null : subDialog.getKey(), subDialog == null ? null : displayName(subDialog));
        applyLayout(body, subLayoutHint);

        if (subDialog != null) {
            String uiName = subDialog.getUiName();
            panelWidget.setName(uiName == null || uiName.isEmpty() ? subDialog.getKey() : uiName);
            // Empty INI titles intentionally group controls without a visible heading/frame.
            // Indicator and readout panels use this too; their keys are only internal IDs.
            GradientTitleBorder outerLinkBorder = headerLinkBorder;
            JPanel outerLinkGroup = headerLinkGroup;
            JPanel outerLinkCell = headerLinkCell;
            headerLinkCell = null;
            if (card != null) {
                headerLinkBorder = card.border;
                headerLinkGroup = panelWidget;
                headerLinkCell = card.linkCell;
            }
            // an untitled panel's link line goes to the titled group around it, if any
            try {
                fillPanel(body, subDialog, iniFileModel, ci,
                    Math.max(0, fieldLabelWidth - panelWidget.getInsets().left), fieldEditorWidth);
            } finally {
                headerLinkBorder = outerLinkBorder;
                headerLinkGroup = outerLinkGroup;
                headerLinkCell = outerLinkCell;
            }

            if (TriggerImageHelper.isTriggerPanel(subDialog.getKey(), uiName) || "Sub Panel".equals(uiName)) {
                if (!isBorderLayout && body.getLayout() instanceof FillHeight.Column) {
                    // [tag:trigger_wheel_panel] the wheel on top of the panel's own settings
                    body.add(triggerWheelStrip(subDialog.getKey(), uiName), 0);
                    wheelInside = true;
                } else {
                    addTriggerImage(body, subDialog.getKey(), uiName);
                }
            }
        } else {
            panelWidget.setName(panel.getPanelName());
            GradientTitleBorder.installBorder(panel.getPanelName(), panelWidget);
        }
        if (gaugeGroupsRendered > gaugeGroupsBefore) {
            panelWidget.putClientProperty(ConstrainedBorderLayout.GROWS, Boolean.TRUE);
        }
        if (wheelInside) {
            // [tag:row_short_of_room] trigger panels share the window's width between them
            growsWithWindow(panelWidget);
            viewportPane.fillWidth = true;
        }
        markPanelBlock(panelWidget);
        if (constraint != null) targetContainer.add(panelWidget, constraint); else targetContainer.add(panelWidget);
    }

    /**
     * In a horizontal BoxLayout, Swing shares spare width among children up to their maximum
     * widths. Once a sibling holds gauges ({@link ConstrainedBorderLayout#GROWS}), the other
     * panels stay at their preferred width so the spare width reaches the gauges.
     */
    private static final class GrowAwarePanel extends JPanel {
        @Override
        public Dimension getMaximumSize() {
            Dimension maximum = super.getMaximumSize();
            Container parent = getParent();
            if (ConstrainedBorderLayout.grows(this) || parent == null || !isHorizontalBox(parent.getLayout())) {
                return maximum;
            }
            for (Component sibling : parent.getComponents()) {
                if (sibling.isVisible() && ConstrainedBorderLayout.grows(sibling)) {
                    return new Dimension(getPreferredSize().width, maximum.height);
                }
            }
            return maximum;
        }

        private static boolean isHorizontalBox(LayoutManager layout) {
            return layout instanceof BoxLayout
                && (((BoxLayout) layout).getAxis() == BoxLayout.X_AXIS || ((BoxLayout) layout).getAxis() == BoxLayout.LINE_AXIS);
        }
    }

    private static List<DialogModel.DialogEntry> synthesizeOrderedEntries(DialogModel dialog) {
        List<DialogModel.DialogEntry> list = new ArrayList<>();
        for (DialogModel.Field f : dialog.getFields())
            list.add(new DialogModel.DialogEntry(DialogModel.DialogEntry.Kind.FIELD, f));
        for (DialogModel.Command c : dialog.getCommandsOfCurrentDialog())
            list.add(new DialogModel.DialogEntry(DialogModel.DialogEntry.Kind.COMMAND, c));
        for (IndicatorModel i : dialog.getIndicators())
            list.add(new DialogModel.DialogEntry(DialogModel.DialogEntry.Kind.INDICATOR, i));
        for (String g : dialog.getGaugeNames())
            list.add(new DialogModel.DialogEntry(DialogModel.DialogEntry.Kind.GAUGE, g));
        for (PanelModel p : dialog.getPanels())
            list.add(new DialogModel.DialogEntry(DialogModel.DialogEntry.Kind.PANEL, p));
        return list;
    }

    private void renderReadouts(JPanel container, DialogModel dialogModel, IniFileModel iniFileModel) {
        List<ReadoutModel> readouts = dialogModel.getReadouts();
        if (!readouts.isEmpty()) {
            int cols = Math.max(1, dialogModel.getReadoutColumns());
            JPanel grid = new JPanel(new GridLayout(0, cols, 4, 4));
            grid.setAlignmentX(Component.LEFT_ALIGNMENT);
            for (ReadoutModel readout : readouts) {
                JPanel cell = buildReadoutCell(readout, iniFileModel);
                grid.add(cell);
            }
            container.add(grid);
        }
    }

    /**
     * Re-evaluates all expression-controlled rows against the current workingImage.
     * Called whenever any field value changes.
     */
    /** Shows and enables the rows their expressions allow, without reporting an edit. */
    private void applyExpressions() {
        if (workingImage == null || currentIniFileModel == null) {
            return;
        }
        for (ExpressionRow exprRow : expressionRows) {
            applyExpressionState(exprRow, currentIniFileModel, workingImage);
        }
    }

    private void refreshExpressions() {
        if (workingImage == null || currentIniFileModel == null) return;
        for (ExpressionRow exprRow : expressionRows) {
            applyExpressionState(exprRow, currentIniFileModel, workingImage);
        }
        // [tag:panel_maximize] a setting shown by its expression stays hidden behind the maximized panel
        maximizer.reapply();
        refreshIndicators();
        if (onConfigChange != null) {
            onConfigChange.accept(workingImage);
        }
    }

    private void updateTriggerImage() {
        for (Runnable updater : triggerImageUpdaters) {
            updater.run();
        }
    }

    /** A trigger page's own wheel preview: a strip on the right of the page. */
    private void addTriggerImage(JPanel panel, String key, String uiName) {
        TriggerImageHelper helper = new TriggerImageHelper();
        // the panel's name: a panel with a header row passes its unnamed body
        helper.addTriggerPanelExtras(panel, uiName == null || uiName.isEmpty() ? key : uiName);
        showTriggerImage(helper, key, uiName);
    }

    /** Height of the wheel picture on top of a trigger panel. */
    static final int WHEEL_HEIGHT = 180;
    /** Name of the wheel picture on top of a trigger panel. */
    static final String TRIGGER_WHEEL = "triggerWheel";

    /**
     * [tag:trigger_wheel_panel] A trigger panel shows its wheel on top of its settings, inside the
     * same panel: the page keeps one panel per INI panel, and the settings keep their full width.
     * Cam wheels sit side by side there.
     */
    private JComponent triggerWheelStrip(String key, String uiName) {
        TriggerImageHelper helper = new TriggerImageHelper();
        helper.setPreviewsSideBySide(true);
        JComponent wheel = helper.getPanel();
        JPanel strip = new JPanel(new BorderLayout()) {
            @Override
            public Dimension getPreferredSize() {
                // as wide as anything: the settings decide the panel's width
                return new Dimension(0, WHEEL_HEIGHT + getInsets().top + getInsets().bottom);
            }

            @Override
            public Dimension getMinimumSize() {
                return getPreferredSize();
            }

            @Override
            public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
        strip.setName(TRIGGER_WHEEL);
        strip.setOpaque(false);
        strip.setBorder(BorderFactory.createEmptyBorder(0, CalibrationFieldFactory.ROW_INDENT, PanelGap.SIZE / 2,
            CalibrationFieldFactory.ROW_INDENT));
        strip.setAlignmentX(Component.LEFT_ALIGNMENT);
        strip.add(wheel, BorderLayout.CENTER);
        showTriggerImage(helper, key, uiName);
        return strip;
    }

    private void showTriggerImage(TriggerImageHelper helper, String key, String uiName) {
        TriggerImageHelper.Channel channel = TriggerImageHelper.getChannel(key, uiName);
        Runnable updater = channel == TriggerImageHelper.Channel.SECONDARY
            ? () -> helper.updateVvtTriggerImage(currentIniFileModel, workingImage)
            : () -> helper.updateTriggerImage(currentIniFileModel, workingImage, channel);
        triggerImageUpdaters.add(updater);
        updater.run();
    }

    /** Pushes the current working image to all indicator panels (called when config fields change). */
    private void refreshIndicators() {
        for (IndicatorPanel ip : indicatorPanels) {
            ip.refresh(workingImage);
        }
    }

    private void refreshReadouts() {
        for (ReadoutLabelEntry entry : readoutEntries) {
            if (entry.titleLabel != null) {
                entry.titleLabel.setText(resolveReadoutLabel(entry.title));
            }
            double val = SensorCentral.getInstance().getValue(entry.channel);
            String units = resolveReadoutLabel(entry.units);
            String text = Double.isNaN(val) ? "---" :
                    (entry.compact ? new DecimalFormat("0.###").format(val) :
                        String.format("%." + entry.valDigits + "f", val)) +
                    (!units.isEmpty() ? " " + units : "");
            entry.valueLabel.setText(text);
            entry.valueLabel.setValue(val);
        }
        for (GaugeReadoutEntry entry : gaugeReadoutEntries) {
            double val = SensorCentral.getInstance().getValue(entry.channel);
            entry.radial.setValue(val);
            if (entry.hasExpressionLabels) {
                ISensorHolder.ResolvedGaugeLabels labels = SensorCentral.getInstance().getResolvedLabels(entry.gaugeName);
                if (labels != null) {
                    entry.radial.setTitle(labels.getTitle());
                    entry.radial.setUnitString(labels.getUnits());
                }
            }
        }
    }

    private String resolveReadoutLabel(String raw) {
        if (raw == null || currentIniFileModel == null) {
            return "";
        }
        if (!raw.contains("bitStringValue") && !raw.contains("stringValue")) {
            return raw;
        }
        Map<String, Double> values = new HashMap<>();
        for (String variable : ExpressionEvaluator.extractVariables(raw)) {
            double value = SensorCentral.getInstance().getValue(variable);
            if (Double.isFinite(value)) {
                values.put(variable, value);
            }
        }
        return TsStringFunction.resolveDisplayLabel(raw, currentIniFileModel, workingImage, values);
    }

    private JPanel buildReadoutCell(ReadoutModel readout, IniFileModel ini) {
        String channel = readout.getChannelOrGaugeName();
        String title   = readout.getTitle();
        String units   = readout.getUnits();
        int    valDig  = readout.getValDigits();

        GaugeModel gauge = ini.getGauge(channel);
        if (gauge != null && title == null) {
            // Single-name ref matched a gauge — use gauge metadata
            channel = gauge.getChannel();
            title   = gauge.getTitle();
            units   = gauge.getUnits();
            valDig  = gauge.getValueDecimalPlaces();
        }
        if (title == null || title.isEmpty()) title = channel;
        if (units == null) units = "";

        JPanel cell = new JPanel();
        cell.setLayout(new BoxLayout(cell, BoxLayout.Y_AXIS));
        TuningStyle.styleSection(cell, 4, 8);

        JLabel titleLabel = new JLabel(resolveReadoutLabel(title));
        titleLabel.setFont(titleLabel.getFont().deriveFont(Font.PLAIN, 10f));
        titleLabel.setForeground(TuningStyle.muted());
        titleLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

        LiveValueBar valueLabel = new LiveValueBar("---");
        valueLabel.setFont(valueLabel.getFont().deriveFont(Font.BOLD, 13f));
        valueLabel.setAlignmentX(Component.CENTER_ALIGNMENT);
        applyReadoutScale(valueLabel, readout, gauge != null ? gauge : ini.findGaugeByChannel(channel), ini);

        cell.add(titleLabel);
        cell.add(valueLabel);

        readoutEntries.add(new ReadoutLabelEntry(titleLabel, valueLabel, channel, title, units, valDig, false));
        return cell;
    }

    /** The readout's own min/max and limits, else its gauge's; a plain label when neither gives a range. */
    private void applyReadoutScale(LiveValueBar valueLabel, ReadoutModel readout, GaugeModel gauge, IniFileModel ini) {
        if (readout.getMin() != null && readout.getMax() != null) {
            valueLabel.setRange(readout.getMin(), readout.getMax());
            valueLabel.setZones(CircularGauge.Zones.of(readout.getMin(), readout.getMax(),
                orNaN(readout.getLowDanger()), orNaN(readout.getLowWarn()),
                orNaN(readout.getHighWarn()), orNaN(readout.getHighDang())));
        } else if (gauge != null) {
            GaugeScale scale = GaugeScale.fromIni(gauge, ini, workingImage);
            valueLabel.setRange(scale.getMin(), scale.getMax());
            valueLabel.setZones(CircularGauge.Zones.of(scale));
        }
    }

    private static double orNaN(Double value) {
        return value == null ? Double.NaN : value;
    }

    private JComponent buildGaugeCell(GaugeModel gaugeModel) {
        // SquareGridLayout sizes the cell; the gauge draws a square of whatever it is given.
        CircularGauge radial = new CircularGauge(gaugeModel, currentIniFileModel, workingImage);
        GaugeValidity validity = new GaugeValidity(uiContext.viewSettings, currentIniFileModel, gaugeModel.getChannel(), radial);
        validity.setActive(active);
        gaugeValidities.add(validity);
        boolean exprTitle = gaugeModel.getTitleValue().isExpression() && TsStringFunction.containsStringFunction(gaugeModel.getTitle());
        boolean exprUnits = gaugeModel.getUnitsValue().isExpression() && TsStringFunction.containsStringFunction(gaugeModel.getUnits());
        if (exprTitle) {
            radial.setTitle("");
        }
        if (exprUnits) {
            radial.setUnitString("");
        }
        double initialVal = SensorCentral.getInstance().getValue(gaugeModel.getChannel());
        radial.setValue(initialVal);
        gaugeReadoutEntries.add(new GaugeReadoutEntry(radial, gaugeModel.getChannel(), gaugeModel.getName(), exprTitle || exprUnits));
        return radial;
    }

    private void applyExpressionState(ExpressionRow exprRow, IniFileModel iniFileModel, ConfigurationImage ci) {
        // Visibility
        if (exprRow.visibleExpression != null) {
            Boolean visible = evaluateFieldExpression(exprRow.visibleExpression, iniFileModel, ci);
            exprRow.row.setVisible(visible == null || visible);
        }
        // Enabled
        if (exprRow.enableExpression != null) {
            Boolean enabled = evaluateFieldExpression(exprRow.enableExpression, iniFileModel, ci);
            setComponentsEnabled(exprRow.row, enabled == null || enabled);
        }
    }

    /** A condition may mix settings with output channels, such as "has ignition voltage". */
    private Boolean evaluateFieldExpression(String expression, IniFileModel iniFileModel, ConfigurationImage ci) {
        return ExpressionEvaluator.evaluateBooleanExpression(expression,
            ExpressionEvaluator.resolveLiveVariables(expression, iniFileModel, ci, name -> liveValue(iniFileModel, name)));
    }

    private static void setComponentsEnabled(Container container, boolean enabled) {
        for (Component comp : container.getComponents()) {
            comp.setEnabled(enabled);
            if (comp instanceof Container) {
                setComponentsEnabled((Container) comp, enabled);
            }
        }
    }

    private static final Pattern COMMAND_VARIABLE = Pattern.compile(Pattern.quote("\\$") + "([A-Za-z_][A-Za-z0-9_]*)");

    /**
     * Returns a Runnable that, when invoked on the EDT, looks up the command's binary payload in
     * {@code [ControllerCommands]}, resolves PC strings, decodes binary escapes in the template,
     * and submits it to the ECU on the IO thread.
     */
    private Runnable buildCommandExecutor(String commandName) {
        return () -> {
            BinaryProtocol bp = uiContext.getBinaryProtocol();
            if (bp == null) {
                return;
            }
            IniFileModel ini = uiContext.iniFileState.getIniFileModel();
            String payloadStr = ini != null ? ini.getControllerCommands().get(commandName) : null;
            if (payloadStr != null) {
                byte[] raw = resolveCommandBytes(payloadStr, ini);
                if (raw == null) {
                    return;
                }
                if (raw.length < 1) {
                    log.warn("Empty payload for command: " + commandName);
                    return;
                }
                char opcode = (char) (raw[0] & 0xFF);
                byte[] payload = new byte[raw.length - 1];
                System.arraycopy(raw, 1, payload, 0, payload.length);
                uiContext.getLinkManager().submit(() ->
                    bp.executeCommand(opcode, payload, commandName)
                );
            } else {
                log.warn("Command not found in [ControllerCommands]: " + commandName);
            }
        };
    }

    private byte[] resolveCommandBytes(String template, IniFileModel ini) {
        Matcher matcher = COMMAND_VARIABLE.matcher(template);
        ByteArrayOutputStream command = new ByteArrayOutputStream(template.length());
        int start = 0;
        while (matcher.find()) {
            String name = matcher.group(1);
            if (!ini.getPcStringVariables().containsKey(name)) {
                continue;
            }
            JTextField editor = pcStringEditors.get(name);
            if (editor == null) {
                log.warn("PC string editor is unavailable for controller command: " + name);
                return null;
            }
            // spaces copied along with a code are not part of it
            String value = editor.getText().strip();
            if (value.isEmpty() || !value.chars().allMatch(character -> character >= 32 && character <= 126)) {
                editor.putClientProperty("JComponent.outline", "error");
                editor.requestFocusInWindow();
                return null;
            }
            editor.putClientProperty("JComponent.outline", null);
            command.writeBytes(decodeIniCommandBytes(template.substring(start, matcher.start())));
            command.writeBytes(value.getBytes(StandardCharsets.US_ASCII));
            start = matcher.end();
        }
        command.writeBytes(decodeIniCommandBytes(template.substring(start)));
        return command.toByteArray();
    }

    /**
     * Decodes an INI binary string such as {@code Z\x00\x13\x00\x01} into bytes.
     * Each {@code \xNN} sequence becomes one byte; other characters are taken as-is.
     */
    static byte[] decodeIniCommandBytes(String s) {
        byte[] buf = new byte[s.length()];
        int out = 0;
        int i = 0;
        while (i < s.length()) {
            if (i + 3 < s.length() && s.charAt(i) == '\\' && s.charAt(i + 1) == 'x') {
                buf[out++] = (byte) Integer.parseInt(s.substring(i + 2, i + 4), 16);
                i += 4;
            } else {
                buf[out++] = (byte) s.charAt(i);
                i++;
            }
        }
        return Arrays.copyOf(buf, out);
    }

    public JPanel getContentPane() {
        return contentPane;
    }

    /** Viewport presentation shared by the tuning tab and its visual sandbox. */
    public JPanel getViewportPane() {
        return viewportPane;
    }

    /** The framed form excludes the unused tiled viewport background. */
    PanelMover getMoverForTests() {
        return mover;
    }

    PanelMaximizer getMaximizerForTests() {
        return maximizer;
    }

    JComponent getPanelFrame() {
        return viewportPane.frame;
    }

    int getViewportBackgroundRenderCountForTests() {
        return viewportPane.backgroundRenderCount;
    }

    long getViewportBackgroundCachePixelsForTests() {
        return viewportPane.mosaicCache == null ? 0L
            : (long) viewportPane.mosaicCache.getWidth() * viewportPane.mosaicCache.getHeight();
    }

    long getViewportBackgroundCellRenderCountForTests() {
        return viewportPane.backgroundCellRenderCount;
    }

    private static class DialogViewport extends ScrollablePanel {
        private static final int MARGIN = 8;
        private final JPanel frame = new JPanel(new BorderLayout());
        private int preferredWidth = -1;
        private boolean fillWidth;
        /** [tag:page_fills_window] The card is at least as tall as the viewport; its tables and curves take the rest. */
        private boolean fillHeight;
        private int backgroundRenderCount;
        private long backgroundCellRenderCount;
        private BufferedImage mosaicCache;
        private int cachedWidth = -1;
        private int cachedHeight = -1;
        private Color cachedBackground;
        private Rectangle cachedFrameBounds;
        private Rectangle cachedVisibleBounds;
        private double cachedScaleX;
        private double cachedScaleY;
        private double cachedPhaseX;
        private double cachedPhaseY;

        DialogViewport(JPanel content) {
            setLayout(null);
            // The dialog sits on one white rounded card; its plain panels let the card show through.
            TuningStyle.styleCard(frame, 10, FRAME_PADDING);
            frame.add(content, BorderLayout.CENTER);
            TransparentPanels.install(frame);
            add(frame);
            content.addContainerListener(new java.awt.event.ContainerAdapter() {
                @Override
                public void componentAdded(java.awt.event.ContainerEvent e) {
                    preferredWidth = -1;
                }

                @Override
                public void componentRemoved(java.awt.event.ContainerEvent e) {
                    preferredWidth = -1;
                }
            });
        }

        @Override
        public Dimension getPreferredSize() {
            Dimension size = frame.getPreferredSize();
            return new Dimension(size.width + 2 * MARGIN, size.height + 2 * MARGIN);
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            // Paint the unused area below short forms as well as their side margins.
            return getParent() instanceof JViewport && getParent().getHeight() >= getPreferredSize().height;
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Color background = getBackground();
            Rectangle frameBounds = frame.getBounds();
            Rectangle visibleBounds = getVisibleRect();
            AffineTransform transform = ((Graphics2D) g).getTransform();
            double scaleX = transform.getScaleX();
            double scaleY = transform.getScaleY();
            Point2D deviceOrigin = transform.transform(new Point2D.Double(visibleBounds.x, visibleBounds.y), null);
            double phaseX = deviceOrigin.getX() - Math.floor(deviceOrigin.getX());
            double phaseY = deviceOrigin.getY() - Math.floor(deviceOrigin.getY());
            int deviceX = (int) Math.floor(deviceOrigin.getX());
            int deviceY = (int) Math.floor(deviceOrigin.getY());
            double physicalWidth = visibleBounds.width * scaleX + phaseX;
            double physicalHeight = visibleBounds.height * scaleY + phaseY;
            int rasterWidth = physicalWidth > 0 && physicalWidth <= Integer.MAX_VALUE
                ? (int) Math.ceil(physicalWidth) : 0;
            int rasterHeight = physicalHeight > 0 && physicalHeight <= Integer.MAX_VALUE
                ? (int) Math.ceil(physicalHeight) : 0;
            long pixels = (long) rasterWidth * rasterHeight;
            // Cache only decoration: per-hexagon XRender masks are costly on every repaint.
            // The frame and its live editors continue through normal child painting.
            boolean cacheable = background != null && background.getAlpha() == 255
                && isOpaque() && isNormalSrcOver(((Graphics2D) g).getComposite())
                && !(g instanceof PrinterGraphics) && Double.isFinite(scaleX) && Double.isFinite(scaleY)
                && Double.isFinite(deviceOrigin.getX()) && Double.isFinite(deviceOrigin.getY())
                && deviceOrigin.getX() >= Integer.MIN_VALUE && deviceOrigin.getX() <= Integer.MAX_VALUE
                && deviceOrigin.getY() >= Integer.MIN_VALUE && deviceOrigin.getY() <= Integer.MAX_VALUE
                && scaleX > 0 && scaleY > 0 && transform.getShearX() == 0 && transform.getShearY() == 0
                && visibleBounds.width > 0 && visibleBounds.height > 0
                && rasterWidth > 0 && rasterHeight > 0 && pixels <= 16_777_216L;
            if (cacheable) {
                boolean cacheMiss = mosaicCache == null || cachedWidth != rasterWidth || cachedHeight != rasterHeight
                    || !background.equals(cachedBackground) || !frameBounds.equals(cachedFrameBounds)
                    || !visibleBounds.equals(cachedVisibleBounds) || Double.compare(scaleX, cachedScaleX) != 0
                    || Double.compare(scaleY, cachedScaleY) != 0 || Double.compare(phaseX, cachedPhaseX) != 0
                    || Double.compare(phaseY, cachedPhaseY) != 0;
                long visiblePixels = (long) visibleBounds.width * visibleBounds.height;
                if (cacheMiss && isSmallPaintClip(g, visibleBounds, visiblePixels)) {
                    Graphics2D direct = (Graphics2D) g.create();
                    try {
                        paintMosaic(direct, background, frameBounds);
                    } finally {
                        direct.dispose();
                    }
                    return;
                }
                if (cacheMiss) {
                    mosaicCache = new BufferedImage(rasterWidth, rasterHeight, BufferedImage.TYPE_INT_RGB);
                    Graphics2D cacheGraphics = mosaicCache.createGraphics();
                    try {
                        cacheGraphics.setColor(background);
                        cacheGraphics.fillRect(0, 0, rasterWidth, rasterHeight);
                        cacheGraphics.setTransform(new AffineTransform(scaleX, 0, 0, scaleY,
                            transform.getTranslateX() - deviceX, transform.getTranslateY() - deviceY));
                        // getClipBounds() sees the user clip, not the image's implicit device bounds.
                        // Keep polygon generation bounded as well as the allocated raster.
                        cacheGraphics.clip(visibleBounds);
                        paintMosaic(cacheGraphics, background, frameBounds);
                    } finally {
                        cacheGraphics.dispose();
                    }
                    cachedWidth = rasterWidth;
                    cachedHeight = rasterHeight;
                    cachedBackground = background;
                    cachedFrameBounds = new Rectangle(frameBounds);
                    cachedVisibleBounds = new Rectangle(visibleBounds);
                    cachedScaleX = scaleX;
                    cachedScaleY = scaleY;
                    cachedPhaseX = phaseX;
                    cachedPhaseY = phaseY;
                }
                Graphics2D cached = (Graphics2D) g.create();
                try {
                    Area unused = new Area(new Rectangle(0, 0, getWidth(), getHeight()));
                    unused.subtract(new Area(frameBounds));
                    cached.clip(unused);
                    AffineTransform alignToDevicePixels = transform.createInverse();
                    alignToDevicePixels.translate(deviceX, deviceY);
                    cached.transform(alignToDevicePixels);
                    cached.drawImage(mosaicCache, 0, 0, null);
                } catch (java.awt.geom.NoninvertibleTransformException impossibleForPositiveScale) {
                    Graphics2D direct = (Graphics2D) g.create();
                    try {
                        paintMosaic(direct, background, frameBounds);
                    } finally {
                        direct.dispose();
                    }
                } finally {
                    cached.dispose();
                }
                return;
            }
            Graphics2D mosaic = (Graphics2D) g.create();
            try {
                paintMosaic(mosaic, background, frameBounds);
            } finally {
                mosaic.dispose();
            }
        }

        private boolean isNormalSrcOver(Composite composite) {
            return composite instanceof AlphaComposite
                && ((AlphaComposite) composite).getRule() == AlphaComposite.SRC_OVER
                && ((AlphaComposite) composite).getAlpha() == 1.0f;
        }

        private boolean isSmallPaintClip(Graphics g, Rectangle visibleBounds, long viewportPixels) {
            Rectangle clip = g.getClipBounds();
            if (clip == null) {
                return false;
            }
            Rectangle dirty = clip.intersection(visibleBounds);
            return (long) dirty.width * dirty.height < viewportPixels / 4;
        }

        private void paintMosaic(Graphics2D mosaic, Color background, Rectangle frameBounds) {
            backgroundRenderCount++;
            Area unused = new Area(new Rectangle(0, 0, getWidth(), getHeight()));
            unused.subtract(new Area(frameBounds));
            mosaic.clip(unused);
            mosaic.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            boolean dark = background.getRed() + background.getGreen() + background.getBlue() < 384;
            mosaic.setColor(dark ? Color.WHITE : new Color(45, 58, 68)); // [tag:fixed_color] picked for the background above
            final double radius = 22;
            final double rowHeight = Math.sqrt(3) * radius;
            Rectangle clip = mosaic.getClipBounds();
            int firstColumn = (int) Math.floor(clip.x / (1.5 * radius)) - 1;
            int lastColumn = (int) Math.ceil((clip.x + clip.width) / (1.5 * radius)) + 1;
            int firstRow = (int) Math.floor(clip.y / rowHeight) - 1;
            int lastRow = (int) Math.ceil((clip.y + clip.height) / rowHeight) + 1;
            for (int column = firstColumn; column <= lastColumn; column++) {
                for (int row = firstRow; row <= lastRow; row++) {
                    backgroundCellRenderCount++;
                    double centerX = column * 1.5 * radius;
                    double centerY = (row + ((column & 1) == 0 ? 0 : 0.5)) * rowHeight;
                    Path2D hexagon = new Path2D.Double();
                    for (int corner = 0; corner < 6; corner++) {
                        double angle = corner * Math.PI / 3;
                        double x = centerX + radius * Math.cos(angle);
                        double y = centerY + radius * Math.sin(angle);
                        if (corner == 0) {
                            hexagon.moveTo(x, y);
                        } else {
                            hexagon.lineTo(x, y);
                        }
                    }
                    hexagon.closePath();
                    int shade = Math.floorMod(column * 31 + row * 17, 7);
                    mosaic.setComposite(AlphaComposite.SrcOver.derive(0.018f + shade * 0.006f));
                    mosaic.fill(hexagon);
                    mosaic.setComposite(AlphaComposite.SrcOver.derive(0.07f));
                    mosaic.draw(hexagon);
                }
            }
        }

        @Override
        public void doLayout() {
            if (preferredWidth < 0) {
                preferredWidth = frame.getPreferredSize().width;
            }
            int availableWidth = Math.max(0, getWidth() - 2 * MARGIN);
            int width = fillWidth ? availableWidth : Math.min(preferredWidth, availableWidth);
            int preferredHeight = frame.getPreferredSize().height;
            int height = fillHeight ? Math.max(preferredHeight, getHeight() - 2 * MARGIN) : preferredHeight;
            frame.setBounds((getWidth() - width) / 2, MARGIN, width, height);
            frame.doLayout();
        }
    }
}
