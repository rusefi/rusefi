package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.IndicatorModel;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.TsStringFunction;
import com.opensr5.ini.field.IniField;
import com.rusefi.core.SensorCentral;
import com.rusefi.core.SensorSubscription;
import com.rusefi.ui.util.WrapLayout;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.util.*;
import java.util.List;
import java.util.function.IntPredicate;

/**
 * A self-contained panel that displays a group of {@link IndicatorModel} labels.
 * <p>
 * Labels are pre-sized to the widest text they can ever show (both on/off states and all
 * enum options for bitStringValue expressions), so the layout never shifts when the state changes;
 * a strip on {@link #useCellGrid()} sizes them by their current text instead.
 * <p>
 * The panel self-registers with {@link SensorCentral} to refresh whenever output-channel data
 * arrives. Call {@link #refresh(ConfigurationImage)} to push an updated config image when
 * the user edits a field (dialog indicators) or to drive the initial render.
 * <p>
 * Each chip's on/off state and text are kept, so a {@link ChipStateListener} hears when one changes.
 * The first live values only set the baseline: a chip that is already on when the data arrives
 * did not change. {@link #resetBaseline()} does the same after a reconnect.
 */
public class IndicatorPanel {
    static final int GRID_INDICATOR_WIDTH = 110;
    /** Gaps between strip chips, as the {@link WrapLayout} strip had them. */
    static final int CHIP_HGAP = 6;
    static final int CHIP_VGAP = 4;
    /** The widest a grid cell gets, in multiples of the font size: a longer label takes two cells. */
    static final int MAX_CELL_EMS = 11;
    private final JPanel panel;
    private final List<IndicatorModel> indicators;
    private final IniFileModel ini;
    private final SensorCentral.ResponseListenerToken listenerToken;
    private final boolean hasDemand;
    /** Extra tooltip text per chip, or null. */
    private final String[] notes;
    /** What the tooltip calls each chip, or null. */
    private final String[] titles;
    /** A second tooltip line on every chip, or null. */
    private String hint;
    /** Hide a chip while the label it would show is empty, instead of showing a blank pill. */
    private boolean hideBlankChips;
    private ConfigurationImage currentImage;
    /** Whether each chip's expression was true at the last evaluation. */
    private final boolean[] chipOn;
    /** Each chip's text at the last evaluation. */
    private final String[] chipText;
    /** Until the first live values, nothing counts as a change. */
    private boolean baselineTaken;
    private Runnable onBaselineTaken = () -> { };
    private boolean destroyed;
    private ChipStateListener chipStateListener;
    /** Which chips a filtered strip shows, by index; null shows every chip. */
    private IntPredicate chipFilter;

    /** Hears that chips turned on or off, or changed their text, after the baseline. */
    public interface ChipStateListener {
        /** @param indices the chips that changed, in panel order */
        void chipsChanged(int[] indices);
    }

    /**
     * @param indicators models to display
     * @param ini        INI file model used for field lookups and label resolution
     * @param columns    {@code > 0} → {@link GridLayout} with that many columns;
     *                   {@code <= 0} → {@link WrapLayout} (left-aligned rows that wrap, for toolbar-style strips)
     */
    public IndicatorPanel(List<IndicatorModel> indicators, IniFileModel ini, int columns) {
        this.indicators = new ArrayList<>(indicators);
        this.ini = ini;
        notes = new String[this.indicators.size()];
        titles = new String[this.indicators.size()];
        chipOn = new boolean[this.indicators.size()];
        chipText = new String[this.indicators.size()];

        if (columns > 0) {
            panel = new JPanel(new GridLayout(0, columns, 4, 4)) {
                @Override
                public Dimension getMaximumSize() {
                    // Chips keep their height instead of stretching over a tall dialog column.
                    return new Dimension(super.getMaximumSize().width, getPreferredSize().height);
                }
            };
            panel.setAlignmentX(Component.LEFT_ALIGNMENT);
        } else {
            // chips wrap onto further rows instead of running off the right edge of a narrow window
            panel = new JPanel(new WrapLayout(FlowLayout.LEFT, CHIP_HGAP, CHIP_VGAP));
            panel.addComponentListener(new ComponentAdapter() {
                @Override
                public void componentResized(ComponentEvent e) {
                    fitRowsToWidth();
                }
            });
        }

        for (IndicatorModel model : this.indicators) {
            JLabel label = makeLabel();
            fixPreferredSize(label, model, ini, columns > 0 ? GRID_INDICATOR_WIDTH : 0);
            panel.add(label);
        }

        Set<String> allSensors = new HashSet<>();
        for (IndicatorModel model : this.indicators) {
            allSensors.addAll(ExpressionEvaluator.extractVariables(model.getExpression()));
            addLabelVariables(allSensors, model.getOnLabel());
            addLabelVariables(allSensors, model.getOffLabel());
        }
        // known before the first render: chips that read no channel take their baseline there
        hasDemand = !allSensors.isEmpty();
        refresh(null);

        listenerToken = SensorCentral.getInstance().addListener(() -> {
            final ConfigurationImage snap = currentImage;
            SwingUtilities.invokeLater(() -> onLiveData(snap));
        }, new SensorSubscription(allSensors.toArray(new String[0])));
        listenerToken.setActive(false);
    }

    public JPanel getPanel() {
        return panel;
    }

    /**
     * A parent such as a BoxLayout asks for the preferred height before it gives the strip its new
     * width, so the row count it reserved belongs to the old width; lay out again once the width is known.
     */
    void fitRowsToWidth() {
        if (panel.getPreferredSize().height != panel.getHeight()) {
            panel.revalidate();
        }
    }

    /** Adds {@code note} to the tooltip of chip {@code index}, e.g. why it cannot show its state. */
    public void setNote(int index, String note) {
        notes[index] = note;
        applyAll(currentImage);
    }

    /** Starts the tooltip of chip {@code index} with {@code title}, e.g. the name the user gave it. */
    public void setTitle(int index, String title) {
        titles[index] = title;
        applyAll(currentImage);
    }

    /** Adds {@code hint} as a small second tooltip line on every chip, e.g. how to rearrange them. */
    public void setHint(String hint) {
        this.hint = hint;
        applyAll(currentImage);
    }

    /**
     * Lines the chips up on a grid of equal cells that fill the width (see {@link ChipGridLayout}),
     * for strips; a dialog keeps its own layout. Chips are sized by their current text, not the
     * longest they can show: the grid keeps the columns aligned when one grows. The cell fits the plain labels, the everyday
     * "OK"/"off" texts, up to {@link #MAX_CELL_EMS}; a chip that needs more takes whole extra cells.
     */
    public void useCellGrid() {
        if (panel.getLayout() instanceof ChipGridLayout) {
            return;
        }
        panel.setLayout(new ChipGridLayout(cellWidth(), CHIP_HGAP, CHIP_VGAP));
        // each chip is as wide as what it says now, in whole cells, instead of keeping room for its
        // longest text: "Injection OK" takes one cell and grows when it shows a fuel cut reason
        for (Component chip : panel.getComponents()) {
            chip.setPreferredSize(null);
            chip.setMinimumSize(null);
            chip.setMaximumSize(null);
        }
        panel.revalidate();
    }

    int cellWidth() {
        JLabel probe = makeLabel();
        // measure in bold, as fixPreferredSize does: a solid chip shows its text in bold
        Font font = probe.getFont();
        if (font != null) {
            probe.setFont(font.deriveFont(Font.BOLD));
        }
        int widest = 0;
        for (IndicatorModel model : indicators) {
            for (String raw : new String[]{model.getOnLabel(), model.getOffLabel()}) {
                if (raw == null || TsStringFunction.containsStringFunction(raw)) {
                    // a computed label such as "Fuel cut: <reason>" is the long exception, not the norm
                    continue;
                }
                String text = resolveLabel(raw, ini, Collections.emptyMap());
                probe.setText(text.isEmpty() ? " " : text);
                widest = Math.max(widest, probe.getPreferredSize().width);
            }
        }
        Insets insets = probe.getInsets();
        int fontSize = font == null ? 12 : font.getSize();
        int max = fontSize * MAX_CELL_EMS + insets.left + insets.right;
        if (widest == 0) {
            widest = max;
        }
        return Math.min(widest, max);
    }

    /**
     * Hides each chip while its current label is empty (e.g. an INI off label of {@code ""}),
     * so the strip shows nothing there rather than a blank pill; it comes back once it has text.
     */
    public void setHideBlankChips(boolean hide) {
        hideBlankChips = hide;
        applyAll(currentImage);
    }

    /** Runs when values arrive and set the baseline: the chips show the ECU's state from now on. */
    public void setOnBaselineTaken(Runnable onBaselineTaken) {
        this.onBaselineTaken = onBaselineTaken == null ? () -> { } : onBaselineTaken;
    }

    public void setChipStateListener(ChipStateListener listener) {
        chipStateListener = listener;
    }

    /**
     * Shows only the chips {@code filter} accepts (by index), on top of {@link #setHideBlankChips};
     * null shows every chip. Call {@link #updateVisibility()} when the answer changes without new data.
     */
    public void setChipFilter(IntPredicate filter) {
        chipFilter = filter;
        updateVisibility();
    }

    /** Whether chip {@code index}'s expression was true at the last evaluation. */
    public boolean isChipOn(int index) {
        return chipOn[index];
    }

    /** What chip {@code index} showed at the last evaluation. */
    public String getChipText(int index) {
        return chipText[index];
    }

    /** Whether changes are reported: the baseline has been taken. */
    public boolean hasBaseline() {
        return baselineTaken;
    }

    /**
     * Counts from the values just evaluated, for a panel that replaces one already past its baseline
     * (a rebuilt strip): its chips were evaluated from the current live values when it was made.
     */
    public void takeBaselineNow() {
        baselineTaken = true;
    }

    /** Takes the next live values as the new baseline, e.g. after the ECU reconnects. */
    public void resetBaseline() {
        baselineTaken = !hasDemand;
    }

    public void setActive(boolean active) {
        listenerToken.setActive(active && hasDemand);
    }

    public void destroy() {
        destroyed = true;
        listenerToken.remove();
    }

    /**
     * Applies all indicator states using {@code image} for config-field lookups plus live sensor values.
     * Pass {@code null} if there is no config image (e.g. front-page indicators).
     */
    public void refresh(ConfigurationImage image) {
        currentImage = image;
        applyAll(image);
    }

    /**
     * Evaluates every chip again from the values there are now, e.g. after a disconnect purged the
     * live values; not live data, so it neither takes the baseline nor reports changes before it.
     */
    public void reevaluate() {
        applyAll(currentImage);
    }

    /** Live output channels arrived: evaluate, and take the baseline if there is none yet. */
    void onLiveData(ConfigurationImage image) {
        if (destroyed) {
            // queued before destroy(): a rebuilt strip numbers its chips differently
            return;
        }
        applyAll(image, true);
    }

    private void applyAll(ConfigurationImage image) {
        applyAll(image, false);
    }

    private void applyAll(ConfigurationImage image, boolean liveData) {
        Component[] children = panel.getComponents();
        int[] changed = new int[indicators.size()];
        int changedCount = 0;
        for (int i = 0; i < indicators.size() && i < children.length; i++) {
            if (children[i] instanceof JLabel) {
                JLabel label = (JLabel) children[i];
                boolean on = applyState(label, indicators.get(i), ini, image);
                String text = label.getText();
                if (baselineTaken && (on != chipOn[i] || !text.equals(chipText[i]))) {
                    changed[changedCount++] = i;
                }
                chipOn[i] = on;
                chipText[i] = text;
                String tooltip = label.getText().trim();
                if (titles[i] != null) {
                    tooltip = titles[i] + ": " + tooltip;
                }
                if (notes[i] != null) {
                    tooltip += ": " + notes[i];
                }
                if (hint != null) {
                    tooltip = "<html>" + escape(tooltip) + "<br><small>" + escape(hint) + "</small></html>";
                }
                label.setToolTipText(tooltip);
            }
        }
        if (!baselineTaken) {
            baselineTaken = liveData || !hasDemand;
            if (baselineTaken) {
                onBaselineTaken.run();
            }
        } else if (changedCount > 0 && chipStateListener != null) {
            // before the visibility pass, so a filter already knows a chip that just turned off changed
            chipStateListener.chipsChanged(Arrays.copyOf(changed, changedCount));
        }
        updateVisibility();
    }

    /** Shows each chip that has text (when blank chips hide) and that the chip filter accepts. */
    public void updateVisibility() {
        Component[] children = panel.getComponents();
        for (int i = 0; i < indicators.size() && i < children.length; i++) {
            Component chip = children[i];
            boolean visible = (!hideBlankChips || chipText[i] == null || !chipText[i].trim().isEmpty())
                && (chipFilter == null || chipFilter.test(i));
            if (chip.isVisible() != visible) {
                // JComponent.setVisible revalidates, so the wrapped rows close the gap
                chip.setVisible(visible);
            }
        }
    }

    /** Chip {@code index}, for a strip that marks it. */
    TuningStyle.Chip chipAt(int index) {
        return (TuningStyle.Chip) panel.getComponent(index);
    }


    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    static JLabel makeLabel() {
        return new TuningStyle.Chip();
    }

    /**
     * Locks the label's preferred/minimum size to the widest text it can ever show,
     * considering both on/off states and all enum options for bitStringValue labels.
     */
    static void fixPreferredSize(JLabel label, IndicatorModel model, IniFileModel ini, int fixedWidth) {
        if (ini == null) return;
        List<String> candidates = new ArrayList<>();
        candidates.addAll(TsStringFunction.allPossibleResolutions(model.getOnLabel(), ini));
        candidates.addAll(TsStringFunction.allPossibleResolutions(model.getOffLabel(), ini));

        String saved = label.getText();
        // measure in bold: a solid chip shows its text in bold (TuningStyle.Chip#setSolid)
        Font savedFont = label.getFont();
        if (savedFont != null) {
            label.setFont(savedFont.deriveFont(Font.BOLD));
        }
        int maxW = 0, maxH = 0;
        for (String text : candidates) {
            label.setText(text == null || text.isEmpty() ? " " : text);
            Dimension d = label.getPreferredSize();
            if (d.width > maxW) maxW = d.width;
            if (d.height > maxH) maxH = d.height;
        }
        label.setText(saved);
        label.setFont(savedFont);
        if (maxW > 0) {
            Dimension fixed = new Dimension(fixedWidth > 0 ? fixedWidth : maxW, maxH);
            label.setPreferredSize(fixed);
            label.setMinimumSize(fixed);
            label.setMaximumSize(fixed);
        }
    }

    /** @return whether the indicator's expression is true, so the chip shows its on state */
    static boolean applyState(JLabel label, IndicatorModel indicator, IniFileModel ini, ConfigurationImage ci) {
        Set<String> vars = new HashSet<>();
        vars.addAll(ExpressionEvaluator.extractVariables(indicator.getExpression()));
        addLabelVariables(vars, indicator.getOnLabel());
        addLabelVariables(vars, indicator.getOffLabel());
        Map<String, Double> context = new HashMap<>();
        for (String var : vars) {
            // custom indicators can be shown before any INI is known
            Optional<IniField> field = ini == null ? Optional.empty() : ini.findIniField(var);
            if (field.isPresent() && ci != null) {
                Double val = ci.readNumericValue(field.get());
                if (val != null) { context.put(var, val); continue; }
            }
            double sensorVal = SensorCentral.getInstance().getValue(var);
            if (!Double.isNaN(sensorVal)) context.put(var, sensorVal);
        }
        Boolean active = ExpressionEvaluator.evaluateBooleanExpression(indicator.getExpression(), context);
        final String text;
        final String iniBg, iniFg;
        if (Boolean.TRUE.equals(active)) {
            text = resolveLabel(indicator.getOnLabel(), ini, context);
            iniBg = indicator.getOnBg();
            iniFg = indicator.getOnFg();
        } else {
            String off = resolveLabel(indicator.getOffLabel(), ini, context);
            text = off.isEmpty() ? " " : off;
            iniBg = indicator.getOffBg();
            iniFg = indicator.getOffFg();
        }
        Color[] colors = TuningStyle.indicatorColors(iniBg, iniFg);
        if (label instanceof TuningStyle.Chip) {
            ((TuningStyle.Chip) label).setSolid(TuningStyle.isSolidTone(TuningStyle.indicatorTone(iniBg, iniFg)));
        }
        label.setText(text);
        label.setToolTipText(text);
        label.setBackground(colors[0]);
        label.setForeground(colors[1]);
        return Boolean.TRUE.equals(active);
    }

    private static void addLabelVariables(Set<String> variables, String label) {
        if (TsStringFunction.containsStringFunction(label)) {
            variables.addAll(ExpressionEvaluator.extractVariables(label));
        }
    }

    static String resolveLabel(String raw, IniFileModel ini, Map<String, Double> context) {
        if (raw == null) return "";
        if (TsStringFunction.containsStringFunction(raw)) {
            String resolved = TsStringFunction.resolve(raw, ini, null, context);
            return resolved != null ? resolved : "";
        }
        String t = raw.trim();
        if (t.startsWith("{")) t = t.replaceAll("^\\{\\s*", "").replaceAll("\\s*}$", "").trim();
        return t;
    }

    /**
     * The colour an INI indicator names, used when the theme has no Console.Tuning.indicator.* chip for
     * it (TuningStyle.indicatorColors). These are the INI's own colours. [tag:fixed_color]
     */
    static Color parseColor(String name) {
        if (name == null) return Color.LIGHT_GRAY; // [tag:fixed_color] INI colour
        switch (name.toLowerCase().trim()) {
            case "white":  return Color.WHITE; // [tag:fixed_color] INI colour
            case "black":  return Color.BLACK; // [tag:fixed_color] INI colour
            case "red":    return Color.RED; // [tag:fixed_color] INI colour
            case "yellow": return Color.YELLOW; // [tag:fixed_color] INI colour
            case "green":  return Color.GREEN; // [tag:fixed_color] INI colour
            case "blue":   return Color.BLUE; // [tag:fixed_color] INI colour
            default:       return Color.LIGHT_GRAY; // [tag:fixed_color] INI colour
        }
    }
}
