package com.rusefi.ui.widgets;

import com.devexperts.logging.Logging;
import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.GaugeModel;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.TsStringFunction;
import com.rusefi.core.ISensorHolder;
import com.rusefi.core.SensorCentral;
import com.rusefi.core.SensorSubscription;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.GaugeScaleDialog;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.widgets.tune.LiveValueTrace;
import com.rusefi.ui.widgets.tune.TuningStyle;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import static com.devexperts.logging.Logging.getLogging;

/**
 * Compact text-only gauge showing channel title, value, and units.
 * Used in the Tuning view strip for always-visible live data. Behind the text the card fills by
 * where the value sits in the gauge's range and draws its last seconds as a faint line
 * ({@link LiveValueTrace}), so oscillation shows at a glance.
 * Handles expression-based labels via SensorCentral resolved labels,
 * matching the pattern used by SensorGauge.
 */
public class TextGauge {
    private static final Logging log = getLogging(TextGauge.class);
    private static final String NO_CONNECTION = "---";
    static final String SCALE = "Scale…";
    /** Undo labels of this card's menu edits, as in "Undid: gauge type changed". */
    static final String TYPE_CHANGED = "gauge type changed";
    static final String GAUGE_CHANGED = "gauge changed";
    static final String SCALE_CHANGED = "gauge scale changed";
    /** Slot preference holding the card's {@link TextGaugeDisplay}. */
    static final String DISPLAY = "display";

    private final LiveValueTrace trace = new LiveValueTrace();
    private final JPanel content = new JPanel(new BorderLayout(0, 0)) {
        @Override
        protected void paintChildren(Graphics g) {
            super.paintChildren(g);
            GaugeValidity.paint(this, g);
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            // below the title row, so title and units stay on the plain card; inside the 1 px card
            // outline, which the border paints on top
            int top = header.getY() + header.getHeight();
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.clip(new RoundRectangle2D.Double(1, 1, getWidth() - 2, getHeight() - 2,
                    TuningStyle.ARC - 1, TuningStyle.ARC - 1));
                trace.paint(g2, new Rectangle(1, top, getWidth() - 2, getHeight() - 1 - top), null,
                    valueLabel.getForeground(), display.showsFill(), display.showsCurve(), !display.showsBigValue());
            } finally {
                g2.dispose();
            }
        }
    };
    private final JLabel titleLabel = new JLabel();
    private final JLabel valueLabel = new JLabel();
    private final JLabel unitsLabel = new JLabel();
    /** The number in the title row, before the units, while the curve fills the body ({@link TextGaugeDisplay#CURVE}). */
    private final JLabel headerValueLabel = new JLabel();
    private final JPanel header = new JPanel(new BorderLayout());

    private SensorCentral.ResponseListenerToken valueToken;
    private SensorCentral.ResponseListenerToken responseToken;
    private GaugeValidity validity;
    private final ConnectionStatusLogic.Listener connectionStatusListener;
    private boolean active;
    private GaugeModel gaugeModel;
    private String gaugeName;
    /** The .ini scale with the user's "Scale…" settings; null for a name the .ini does not know. */
    private GaugeScale scale;
    /** This strip slot's preferences: holds the "Scale…" settings, like a Gauges tab slot. */
    private final Node slot;
    private final LongSupplier nowMs;
    private TextGaugeDisplay display;
    /** The large number's font at the card's usual height; {@link #fitHeight} scales it. */
    private Font valueFont;
    /** Adds the strip's Position and Hide items under the gauge's own items. */
    private Consumer<JPopupMenu> stripMenu = menu -> { };
    private Supplier<List<JMenuItem>> cardItems = List::of;
    /** Runs a menu edit of this card under a label, so the strip can record it for undo. */
    private BiConsumer<String, Runnable> editRecorder = (label, change) -> change.run();

    /**
     * @param slot this strip slot's preferences, where the "Scale…" settings are kept
     */
    public TextGauge(UIContext uiContext, String channelName, Node slot, Consumer<String> onChannelChange) {
        this(uiContext, channelName, slot, onChannelChange, System::currentTimeMillis);
    }

    TextGauge(UIContext uiContext, String channelName, Node slot, Consumer<String> onChannelChange,
              LongSupplier nowMs) {
        this.slot = slot;
        this.nowMs = nowMs;
        display = TextGaugeDisplay.lookup(slot.getProperty(DISPLAY, TextGaugeDisplay.COMBINED.getKey()));
        TuningStyle.styleLiveValue(content, 3, 8);
        content.addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override
            public void componentResized(java.awt.event.ComponentEvent e) {
                fitValueFont();
            }
        });

        Font baseFont = UIManager.getFont("Label.font");
        if (baseFont != null) {
            titleLabel.setFont(baseFont.deriveFont(Font.PLAIN, baseFont.getSize() - 1f));
            valueLabel.setFont(baseFont.deriveFont(Font.BOLD, baseFont.getSize() + 9f));
            valueFont = valueLabel.getFont();
            unitsLabel.setFont(baseFont.deriveFont(Font.PLAIN, baseFont.getSize() - 1f));
            headerValueLabel.setFont(baseFont.deriveFont(Font.BOLD, baseFont.getSize() - 1f));
        }
        titleLabel.setForeground(TuningStyle.muted());
        unitsLabel.setForeground(TuningStyle.muted());

        // Title and units share the top row (units in the right corner), the value fills the rest.
        // A long title is cut with an ellipsis before the units.
        titleLabel.setHorizontalAlignment(SwingConstants.LEFT);
        valueLabel.setHorizontalAlignment(SwingConstants.CENTER);
        unitsLabel.setHorizontalAlignment(SwingConstants.RIGHT);
        unitsLabel.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 0));

        headerValueLabel.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 0));
        JPanel headerRight = new JPanel(new BorderLayout());
        headerRight.setOpaque(false);
        headerRight.add(headerValueLabel, BorderLayout.WEST);
        headerRight.add(unitsLabel, BorderLayout.EAST);

        header.setOpaque(false);
        header.add(titleLabel, BorderLayout.CENTER);
        header.add(headerRight, BorderLayout.EAST);

        content.add(header, BorderLayout.NORTH);
        content.add(valueLabel, BorderLayout.CENTER);

        setValueText(NO_CONNECTION, TuningStyle.muted());

        content.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (SwingUtilities.isRightMouseButton(e)) {
                    showPopupMenu(uiContext, e, onChannelChange);
                }
            }
        });

        setChannel(uiContext, channelName);

        connectionStatusListener = isConnected -> {
            if (!isConnected) {
                SwingUtilities.invokeLater(() -> {
                    setValueText(NO_CONNECTION, TuningStyle.muted());
                    trace.clear();
                    content.repaint();
                });
            }
        };
        // Not addAndFireListener: the card already starts as NO_CONNECTION with an empty trace, and
        // the initial disconnect callback would queue a trace reset on the Swing thread that can
        // wipe a reading fed right after construction (TextGaugeTraceTest).
        ConnectionStatusLogic.INSTANCE.addListener(connectionStatusListener);
    }

    private void setChannel(UIContext uiContext, String gaugeName) {
        cleanup();

        IniFileModel ini = uiContext.iniFileState.getIniFileModel();
        GaugeModel gaugeModel = (ini != null) ? ini.getGauge(gaugeName) : null;

        final String channel = (gaugeModel != null) ? gaugeModel.getChannel() : gaugeName;
        this.gaugeModel = gaugeModel;
        this.gaugeName = gaugeName;
        scale = gaugeModel == null ? null
            : SensorGauge.iniScale(uiContext, gaugeModel).with(GaugeScaleOverrides.read(slot));
        if (scale != null) {
            trace.setRange(scale.getMin(), scale.getMax());
            trace.setZones(CircularGauge.Zones.of(scale));
        } else {
            trace.setRange(Double.NaN, Double.NaN);
            trace.setZones(null);
        }
        content.repaint();

        // Handle dynamic string labels the same way SensorGauge does.
        boolean dynamicTitle = gaugeModel != null && gaugeModel.getTitleValue().isExpression()
            && TsStringFunction.containsStringFunction(gaugeModel.getTitle());
        boolean dynamicUnits = gaugeModel != null && gaugeModel.getUnitsValue().isExpression()
            && TsStringFunction.containsStringFunction(gaugeModel.getUnits());
        if (dynamicTitle || dynamicUnits) {
            if (dynamicTitle) {
                titleLabel.setText("");
            } else {
                titleLabel.setText(gaugeModel.getTitle());
            }
            if (dynamicUnits) {
                unitsLabel.setText("");
            } else {
                unitsLabel.setText(gaugeModel.getUnits());
            }

            final String[] lastLabels = {null, null};
            Set<String> labelsSensors = new HashSet<>();
            if (dynamicTitle) {
                labelsSensors.addAll(ExpressionEvaluator.extractVariables(gaugeModel.getTitle()));
            }
            if (dynamicUnits) {
                labelsSensors.addAll(ExpressionEvaluator.extractVariables(gaugeModel.getUnits()));
            }

            SensorCentral.ResponseListener responseListener = () ->
                SwingUtilities.invokeLater(() -> {
                    ISensorHolder.ResolvedGaugeLabels labels = SensorCentral.getInstance().getResolvedLabels(gaugeName);
                    if (labels != null) {
                        boolean changed = false;
                        if (!labels.getTitle().equals(lastLabels[0])) {
                            lastLabels[0] = labels.getTitle();
                            titleLabel.setText(labels.getTitle());
                            changed = true;
                        }
                        if (!labels.getUnits().equals(lastLabels[1])) {
                            lastLabels[1] = labels.getUnits();
                            unitsLabel.setText(labels.getUnits());
                            changed = true;
                        }
                        if (changed) {
                            content.repaint();
                        }
                    }
                });
            responseToken = SensorCentral.getInstance().addListener(
                responseListener, new SensorSubscription(labelsSensors.toArray(new String[0])));
        } else {
            final String title = (gaugeModel != null) ? gaugeModel.getTitle() : gaugeName;
            final String units = (gaugeModel != null) ? gaugeModel.getUnits() : "";
            titleLabel.setText(title);
            unitsLabel.setText(units);
            responseToken = null;
        }

        // Every output frame with this channel, not only changes: a steady reading still feeds the
        // history line (a per-channel listener is told only when the value changes).
        valueToken = SensorCentral.getInstance().addListener(() ->
            SwingUtilities.invokeLater(() -> {
                if (ConnectionStatusLogic.INSTANCE.isConnected()) {
                    showValue(SensorCentral.getInstance().getValue(channel), gaugeModel);
                }
            }), new SensorSubscription(channel));
        validity = new GaugeValidity(uiContext.viewSettings, ini, channel, content);
        setActive(active);

        Double currentValue = SensorCentral.getInstance().getValue(channel);
        if (currentValue != null && ConnectionStatusLogic.INSTANCE.isConnected()) {
            showValue(currentValue, gaugeModel);
        }
    }

    private void showValue(double value, GaugeModel gaugeModel) {
        showValue(value, gaugeModel, nowMs.getAsLong());
    }

    private void showValue(double value, GaugeModel gaugeModel, long nowMs) {
        this.gaugeModel = gaugeModel;
        trace.add(value, nowMs);
        setValueText(formatValue(value, scale), trace.textColor(TuningStyle.text()));
        content.repaint();
    }

    /**
     * Shows the number large in the body, or in the title row for a Curve card. A Curve card's body
     * keeps a blank line of the large number's height, so the strip keeps its height whatever the
     * cards show.
     */
    private void setValueText(String text, Color color) {
        boolean big = display.showsBigValue();
        String shown = big ? text : " ";
        boolean longer = shown.length() != valueLabel.getText().length();
        valueLabel.setText(shown);
        valueLabel.setForeground(color);
        if (longer) {
            fitValueFont();
        }
        headerValueLabel.setText(text);
        headerValueLabel.setForeground(color);
        headerValueLabel.setVisible(!big);
    }

    /** Most the large number grows in a tall strip, so a tall card does not shout. */
    static final float MAX_VALUE_SCALE = 2.5f;
    /** Least the large number shrinks to fit a narrow card; below this it is cut after all. */
    static final float MIN_VALUE_SCALE = 0.5f;
    /** The card height the number is sized for; 0 or less means the usual size. */
    private int fitHeight;

    /** The card's height with the large number at its usual size. */
    int getNaturalHeight() {
        int height = content.getPreferredSize().height;
        if (valueFont == null) {
            return height;
        }
        return height - valueLabel.getPreferredSize().height + valueLabel.getFontMetrics(valueFont).getHeight();
    }

    /**
     * Grows the large number to suit a card {@code height} px tall (the strip's height); the usual height or
     * less keeps the usual size. The title row keeps its size.
     */
    void fitHeight(int height) {
        fitHeight = height;
        fitValueFont();
    }

    /**
     * Sizes the large number for the card's height ({@link #fitHeight}) and width: it grows with a tall card,
     * but never wider than the card, so a narrow card shrinks it rather than cutting it to "1…". The width
     * check uses the widest of the shown value and the scale's ends, so the size does not jump as digits change.
     */
    private void fitValueFont() {
        if (valueFont == null) {
            return;
        }
        int natural = getNaturalHeight();
        int usual = valueLabel.getFontMetrics(valueFont).getHeight();
        float scale = Math.max(1f, Math.min(MAX_VALUE_SCALE, 0.85f * (usual + fitHeight - natural) / usual));
        Insets insets = content.getInsets();
        int room = content.getWidth() - insets.left - insets.right - 4;
        if (room > 0) {
            FontMetrics metrics = valueLabel.getFontMetrics(valueFont);
            int widest = 0;
            for (String sample : widthSamples()) {
                widest = Math.max(widest, metrics.stringWidth(sample));
            }
            if (widest > 0) {
                scale = Math.max(MIN_VALUE_SCALE, Math.min(scale, (float) room / widest));
            }
        }
        float size = Math.max(1, (float) Math.floor(valueFont.getSize2D() * scale));
        if (valueLabel.getFont().getSize2D() != size) {
            valueLabel.setFont(valueFont.deriveFont(size));
        }
    }

    private List<String> widthSamples() {
        List<String> samples = new ArrayList<>();
        samples.add(valueLabel.getText());
        if (scale != null) {
            samples.add(formatValue(scale.getMin(), scale));
            samples.add(formatValue(scale.getMax(), scale));
        }
        return samples;
    }

    float getValueFontSizeForTests() {
        return valueLabel.getFont().getSize2D();
    }

    TextGaugeDisplay getDisplay() {
        return display;
    }

    /** Switches what the card draws and keeps the choice in its slot. */
    void setDisplay(TextGaugeDisplay display) {
        this.display = display;
        slot.setProperty(DISPLAY, display.getKey());
        setValueText(headerValueLabel.getText(), headerValueLabel.getForeground());
        content.revalidate();
        content.repaint();
    }

    /** The number as shown: in the body, or in the title row for a Curve card. */
    String getShownValueForTests() {
        return display.showsBigValue() ? valueLabel.getText() : headerValueLabel.getText();
    }

    /** Shows a reading taken at {@code nowMs}, as a live update would. */
    void showValueForTests(double value, long nowMs) {
        showValue(value, gaugeModel, nowMs);
    }

    /** Package-private so tests check what the card draws behind its text. */
    LiveValueTrace getTraceForTests() {
        return trace;
    }

    private static String formatValue(double value, GaugeScale scale) {
        int decimals = (scale != null) ? scale.getValueDecimals() : 1;
        // rounds, also with no decimals, so the card reads like the same gauge on the Gauges tab (CardGauge)
        return String.format("%." + decimals + "f", value == 0 ? 0 : value);
    }

    private void showPopupMenu(UIContext uiContext, MouseEvent e, Consumer<String> onChannelChange) {
        JPopupMenu pm = createPopupMenu(uiContext, onChannelChange);
        stripMenu.accept(pm);
        if (pm.getComponentCount() > 0) {
            pm.show(e.getComponent(), e.getX(), e.getY());
        }
    }

    void setStripMenu(Consumer<JPopupMenu> stripMenu) {
        this.stripMenu = stripMenu;
    }

    /** Items for this card's place in the strip (add, remove), shown after the display choices. */
    void setCardItems(Supplier<List<JMenuItem>> cardItems) {
        this.cardItems = cardItems;
    }

    /** Routes this card's menu edits (display, gauge, scale) through {@code editRecorder}, with a label. */
    void setEditRecorder(BiConsumer<String, Runnable> editRecorder) {
        this.editRecorder = editRecorder;
    }

    /** Display choices, "Scale…" for the current gauge, then the gauge catalog to switch to another. */
    // Package-private so tests drive the same menu users see.
    JPopupMenu createPopupMenu(UIContext uiContext, Consumer<String> onChannelChange) {
        JPopupMenu pm = new JPopupMenu();
        // indexes the gauge catalog only, so the other items go in afterwards
        addCatalog(pm, uiContext, gauge -> editRecorder.accept(GAUGE_CHANGED, () -> {
            // scale settings were chosen for the previous gauge, as on the Gauges tab
            GaugeScaleOverrides.clear(slot);
            setChannel(uiContext, gauge.getName());
            onChannelChange.accept(gauge.getName());
        }));
        int index = 0;
        for (JMenuItem item : createDisplayItems()) {
            pm.insert(item, index++);
        }
        pm.insert(new JPopupMenu.Separator(), index++);
        List<JMenuItem> cardItems = this.cardItems.get();
        if (!cardItems.isEmpty()) {
            for (JMenuItem item : cardItems) {
                pm.insert(item, index++);
            }
            pm.insert(new JPopupMenu.Separator(), index++);
        }
        if (gaugeModel != null) {
            pm.insert(createScaleMenuItem(uiContext), index++);
            if (pm.getComponentCount() > index) {
                pm.insert(new JPopupMenu.Separator(), index);
            }
        } else if (pm.getComponentCount() == index) {
            // nothing follows the display choices
            pm.remove(index - 1);
        }
        return pm;
    }

    /**
     * Adds the .ini gauge catalog, one submenu per category, and its search field to {@code pm}; picking a
     * gauge calls {@code onPick}. Adds nothing without an .ini.
     */
    static void addCatalog(JPopupMenu pm, UIContext uiContext, Consumer<GaugeModel> onPick) {
        IniFileModel ini = uiContext.iniFileState.getIniFileModel();
        if (ini == null) {
            return;
        }
        SensorGauge.addIniGaugeCatalog(uiContext, ini, pm, onPick);
        if (pm.getSubElements().length > 0) {
            GaugeMenuSearch.addTo(pm);
        }
    }

    /** One radio item per {@link TextGaugeDisplay}, the current one selected. */
    private List<JMenuItem> createDisplayItems() {
        List<JMenuItem> items = new ArrayList<>();
        ButtonGroup group = new ButtonGroup();
        for (TextGaugeDisplay choice : TextGaugeDisplay.values()) {
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(choice.getLabel(), choice == display);
            item.setToolTipText(displayTooltip(choice));
            item.addActionListener(e -> editRecorder.accept(TYPE_CHANGED, () -> setDisplay(choice)));
            group.add(item);
            items.add(item);
        }
        return items;
    }

    private static String displayTooltip(TextGaugeDisplay choice) {
        switch (choice) {
            case TEXT:
                return "Only the number";
            case BAR:
                return "The number over a bar filled by where the value sits in its range";
            case CURVE:
                return "The last seconds as a line; the number moves to the title row";
            default:
                return "The number over the bar, with the last seconds as a faint line";
        }
    }

    /** "Scale…": the Gauges tab's dialog, replacing the .ini min, max, danger value and decimals of this card. */
    private JMenuItem createScaleMenuItem(UIContext uiContext) {
        JMenuItem item = new JMenuItem(SCALE);
        item.setToolTipText("Set this card's min, max, danger value and decimals");
        item.addActionListener(e -> {
            GaugeScaleOverrides overrides = createScaleDialog(uiContext).show(content);
            if (overrides != null) {
                editRecorder.accept(SCALE_CHANGED, () -> setScaleOverrides(uiContext, overrides));
            }
        });
        return item;
    }

    // Package-private so tests check the dialog the menu opens.
    GaugeScaleDialog createScaleDialog(UIContext uiContext) {
        String units = gaugeModel.getUnitsValue().isExpression() ? null : gaugeModel.getUnits();
        return new GaugeScaleDialog(GaugeMenuLabel.getTitle(uiContext, gaugeModel), units,
            SensorGauge.iniScale(uiContext, gaugeModel), GaugeScaleOverrides.read(slot));
    }

    void setScaleOverrides(UIContext uiContext, GaugeScaleOverrides overrides) {
        overrides.writeTo(slot);
        setChannel(uiContext, gaugeName);
    }

    private void cleanup() {
        if (validity != null) {
            validity.remove();
            validity = null;
        }
        if (valueToken != null) {
            valueToken.remove();
            valueToken = null;
        }
        if (responseToken != null) {
            responseToken.remove();
            responseToken = null;
        }
    }

    public void setActive(boolean active) {
        this.active = active;
        if (validity != null) {
            validity.setActive(active);
        }
        if (valueToken != null) {
            valueToken.setActive(active);
        }
        if (responseToken != null) {
            responseToken.setActive(active);
        }
    }

    public void destroy() {
        cleanup();
        ConnectionStatusLogic.INSTANCE.removeListener(connectionStatusListener);
    }

    public JPanel getContent() {
        return content;
    }
}
