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
import java.util.function.Consumer;

/**
 * A self-contained panel that displays a group of {@link IndicatorModel} labels.
 * <p>
 * Labels are pre-sized to the widest text they can ever show (both on/off states and all
 * enum options for bitStringValue expressions), so the layout never shifts when the state changes.
 * <p>
 * The panel self-registers with {@link SensorCentral} to refresh whenever output-channel data
 * arrives. Call {@link #refresh(ConfigurationImage)} to push an updated config image when
 * the user edits a field (dialog indicators) or to drive the initial render.
 */
public class IndicatorPanel {
    static final int GRID_INDICATOR_WIDTH = 110;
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
    private ConfigurationImage currentImage;
    /** Last on/off state applied to each chip; null until the chip has had a state. */
    private final Boolean[] lastActive;
    /** Called with the indices of the chips whose on/off state changed since the previous refresh. */
    private Consumer<int[]> stateChangeListener;
    /** Wrapping layout for the full strip; null for a grid panel. */
    private WrapLayout wrapLayout;
    /** One-row layout for the transient pop-in; null for a grid panel. */
    private SingleRowLayout singleRowLayout;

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
        lastActive = new Boolean[this.indicators.size()];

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
            wrapLayout = new WrapLayout(FlowLayout.LEFT, 6, 4);
            singleRowLayout = new SingleRowLayout(FlowLayout.LEFT, 6, 4);
            panel = new JPanel(wrapLayout);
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

        refresh(null);
        Set<String> allSensors = new HashSet<>();
        for (IndicatorModel model : this.indicators) {
            allSensors.addAll(ExpressionEvaluator.extractVariables(model.getExpression()));
            addLabelVariables(allSensors, model.getOnLabel());
            addLabelVariables(allSensors, model.getOffLabel());
        }
        hasDemand = !allSensors.isEmpty();

        listenerToken = SensorCentral.getInstance().addListener(() -> {
            final ConfigurationImage snap = currentImage;
            SwingUtilities.invokeLater(() -> applyAll(snap));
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

    public void setActive(boolean active) {
        listenerToken.setActive(active && hasDemand);
    }

    /**
     * Chooses the one-row layout used by the transient indicator pop-in, or the usual wrapping
     * layout that shows the full strip. Does nothing for a fixed-column grid panel.
     */
    public void setSingleRow(boolean singleRow) {
        if (wrapLayout == null || singleRowLayout == null) {
            return;
        }
        LayoutManager target = singleRow ? singleRowLayout : wrapLayout;
        if (panel.getLayout() != target) {
            panel.setLayout(target);
            panel.revalidate();
            panel.repaint();
        }
    }

    public void destroy() {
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

    private void applyAll(ConfigurationImage image) {
        Component[] children = panel.getComponents();
        List<Integer> changed = new ArrayList<>();
        for (int i = 0; i < indicators.size() && i < children.length; i++) {
            if (children[i] instanceof JLabel) {
                JLabel label = (JLabel) children[i];
                ChipState state = resolveState(indicators.get(i), ini, image);
                if (lastActive[i] != null && state.active != null && !lastActive[i].equals(state.active)) {
                    changed.add(i);
                }
                if (state.active != null) {
                    // a missing value is unknown, not a state change; keep the last known state
                    lastActive[i] = state.active;
                }
                applyState(label, indicators.get(i), ini, state);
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
        if (stateChangeListener != null && !changed.isEmpty()) {
            int[] indices = new int[changed.size()];
            for (int i = 0; i < changed.size(); i++) {
                indices[i] = changed.get(i);
            }
            stateChangeListener.accept(indices);
        }
    }

    /**
     * Reports which chips changed their on/off state, by index, after {@link #refresh} or sensor data
     * changes them. The first state a chip takes is a baseline, not a change.
     */
    public void setStateChangeListener(Consumer<int[]> listener) {
        this.stateChangeListener = listener;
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

    static void applyState(JLabel label, IndicatorModel indicator, IniFileModel ini, ConfigurationImage ci) {
        applyState(label, indicator, ini, resolveState(indicator, ini, ci));
    }

    private static void applyState(JLabel label, IndicatorModel indicator, IniFileModel ini, ChipState state) {
        final String text;
        final String iniBg, iniFg;
        if (Boolean.TRUE.equals(state.active)) {
            text = resolveLabel(indicator.getOnLabel(), ini, state.context);
            iniBg = indicator.getOnBg();
            iniFg = indicator.getOnFg();
        } else {
            String off = resolveLabel(indicator.getOffLabel(), ini, state.context);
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
    }

    /** The values one chip reads and whether its expression is true. */
    private static final class ChipState {
        final Map<String, Double> context;
        final Boolean active;

        ChipState(Map<String, Double> context, Boolean active) {
            this.context = context;
            this.active = active;
        }
    }

    private static ChipState resolveState(IndicatorModel indicator, IniFileModel ini, ConfigurationImage ci) {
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
        return new ChipState(context,
            ExpressionEvaluator.evaluateBooleanExpression(indicator.getExpression(), context));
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

    /**
     * Lays the visible chips out in one row and clips anything past the right edge. Used only while
     * the strip is peeking; the full view switches back to {@link WrapLayout}.
     */
    private static final class SingleRowLayout extends FlowLayout {
        SingleRowLayout(int align, int hgap, int vgap) {
            super(align, hgap, vgap);
        }

        @Override
        public void layoutContainer(Container target) {
            synchronized (target.getTreeLock()) {
                Insets insets = target.getInsets();
                int x = insets.left;
                int y = insets.top;
                for (Component component : target.getComponents()) {
                    if (!component.isVisible()) {
                        continue;
                    }
                    Dimension size = component.getPreferredSize();
                    component.setBounds(x, y, size.width, size.height);
                    x += size.width + getHgap();
                }
            }
        }

        @Override
        public Dimension preferredLayoutSize(Container target) {
            synchronized (target.getTreeLock()) {
                Insets insets = target.getInsets();
                int width = 0;
                int height = 0;
                boolean first = true;
                for (Component component : target.getComponents()) {
                    if (!component.isVisible()) {
                        continue;
                    }
                    Dimension size = component.getPreferredSize();
                    width += (first ? 0 : getHgap()) + size.width;
                    height = Math.max(height, size.height);
                    first = false;
                }
                return new Dimension(width + insets.left + insets.right,
                    height + insets.top + insets.bottom);
            }
        }

        @Override
        public Dimension minimumLayoutSize(Container target) {
            return preferredLayoutSize(target);
        }
    }
}
