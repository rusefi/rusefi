package com.rusefi.ui;

import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.widgets.GaugeDisplayKind;
import com.rusefi.ui.widgets.GaugeStyle;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Arc2D;
import java.awt.geom.Path2D;
import java.util.EnumMap;
import java.util.Map;

/**
 * The "Style" row at the top of the Add gauge menu: choose how the new gauge shows its channel
 * before choosing the channel. The choice is remembered in the gauges configuration, so adding
 * several bars in a row takes one style click.
 */
final class GaugeStylePicker extends JPanel {
    /** Configuration key of the style last chosen. */
    static final String LAST_STYLE = "add_gauge_display";
    private static final int ICON = 16;

    private final Node config;
    private final Map<GaugeDisplayKind, JToggleButton> buttons = new EnumMap<>(GaugeDisplayKind.class);
    private GaugeDisplayKind selected;

    GaugeStylePicker(Node config) {
        super(new FlowLayout(FlowLayout.LEFT, 4, 2));
        this.config = config;
        setOpaque(false);
        selected = lastStyle(config);
        add(new JLabel("Style:"));
        ButtonGroup group = new ButtonGroup();
        for (GaugeDisplayKind kind : GaugeDisplayKind.values()) {
            JToggleButton button = new JToggleButton(shortLabel(kind), new StyleIcon(kind), kind == selected);
            button.setToolTipText("New gauge as " + kind.getLabel().toLowerCase() + "; then choose its channel");
            button.setFocusable(false);
            button.addActionListener(e -> select(kind));
            group.add(button);
            buttons.put(kind, button);
            add(button);
        }
    }

    GaugeDisplayKind getSelected() {
        return selected;
    }

    JToggleButton getButton(GaugeDisplayKind kind) {
        return buttons.get(kind);
    }

    private void select(GaugeDisplayKind kind) {
        selected = kind;
        config.setProperty(LAST_STYLE, kind.getKey());
    }

    static GaugeDisplayKind lastStyle(Node config) {
        GaugeDisplayKind kind = GaugeDisplayKind.lookup(config.getProperty(LAST_STYLE, null));
        return kind == null ? GaugeDisplayKind.ROUND : kind;
    }

    static String shortLabel(GaugeDisplayKind kind) {
        switch (kind) {
            case TEXT:
                return "Text";
            case HORIZONTAL_BAR:
                return "Bar";
            case VERTICAL_BAR:
                return "Tall bar";
            case LIVE_GRAPH:
                return "Graph";
            default:
                return "Round";
        }
    }

    /** A small drawing of the style, in the button's text colour with the accent for the value. */
    private static final class StyleIcon implements Icon {
        private final GaugeDisplayKind kind;

        StyleIcon(GaugeDisplayKind kind) {
            this.kind = kind;
        }

        @Override
        public void paintIcon(Component c, Graphics graphics, int x, int y) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.translate(x, y);
                Color line = c.getForeground();
                Color value = GaugeStyle.editAccent();
                g.setStroke(new BasicStroke(1.5f));
                switch (kind) {
                    case TEXT:
                        g.setColor(line);
                        g.drawRoundRect(1, 3, ICON - 3, ICON - 7, 3, 3);
                        g.setColor(value);
                        g.fillRect(4, 7, 2, 3);
                        g.fillRect(7, 7, 2, 3);
                        g.fillRect(10, 7, 2, 3);
                        break;
                    case HORIZONTAL_BAR:
                        g.setColor(line);
                        g.drawRect(1, 5, ICON - 3, 5);
                        g.setColor(value);
                        g.fillRect(2, 6, 8, 4);
                        break;
                    case VERTICAL_BAR:
                        g.setColor(line);
                        g.drawRect(5, 1, 5, ICON - 3);
                        g.setColor(value);
                        g.fillRect(6, 6, 4, ICON - 8);
                        break;
                    case LIVE_GRAPH:
                        g.setColor(line);
                        g.drawLine(1, ICON - 2, ICON - 2, ICON - 2);
                        g.setColor(value);
                        Path2D.Double trace = new Path2D.Double();
                        trace.moveTo(1, 11);
                        trace.lineTo(5, 6);
                        trace.lineTo(8, 9);
                        trace.lineTo(11, 3);
                        trace.lineTo(ICON - 2, 7);
                        g.draw(trace);
                        break;
                    default:
                        g.setColor(line);
                        g.draw(new Arc2D.Double(1, 2, ICON - 3, ICON - 3, -45, 270, Arc2D.OPEN));
                        g.setColor(value);
                        g.drawLine(ICON / 2, ICON / 2 + 1, ICON - 4, 5);
                        break;
                }
            } finally {
                g.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return ICON;
        }

        @Override
        public int getIconHeight() {
            return ICON;
        }
    }
}
