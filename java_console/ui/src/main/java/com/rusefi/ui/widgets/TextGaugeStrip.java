package com.rusefi.ui.widgets;

import com.opensr5.ini.FrontPageModel;
import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.UIContext;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Horizontal strip of 8 text-only gauges for the Tuning view.
 * Gives live data while tuning; View > Tuning Gauges can hide it, and it can sit at the top or bottom (see TuningPane).
 * Defaults are taken from the INI frontpage gauge section.
 */
public class TextGaugeStrip {
    private static final String GAUGE_CHANNEL = "channel";
    private static final int GAUGE_COUNT = 8;

    private final JPanel content = new JPanel();
    private final List<TextGauge> gauges = new ArrayList<>();

    public TextGaugeStrip(UIContext uiContext, Node config) {

        content.setOpaque(false);

        List<String> defaults = getFrontPageDefaults(uiContext);

        for (int i = 0; i < GAUGE_COUNT; i++) {
            final int index = i;
            String channel = config.getChild("gauge_" + index).getProperty(GAUGE_CHANNEL, defaults.get(index));
            TextGauge gauge = new TextGauge(uiContext, channel, config.getChild("gauge_" + index), newName -> {
                config.getChild("gauge_" + index).setProperty(GAUGE_CHANNEL, newName);
            });
            gauges.add(gauge);
        }
        setVertical(false);
    }

    /**
     * Lays the gauges out in a row (top or bottom edge) or a column (left or right edge). In a column each
     * gauge keeps the height it has in the row.
     */
    public void setVertical(boolean vertical) {
        content.removeAll();
        content.setLayout(new BoxLayout(content, vertical ? BoxLayout.Y_AXIS : BoxLayout.X_AXIS));
        content.setBorder(vertical ? BorderFactory.createEmptyBorder() : BorderFactory.createEmptyBorder(4, 6, 0, 6));
        for (int i = 0; i < gauges.size(); i++) {
            JComponent gauge = gauges.get(i).getContent();
            gauge.setMaximumSize(null);
            if (vertical) {
                gauge.setMaximumSize(new Dimension(Integer.MAX_VALUE, gauge.getPreferredSize().height));
            }
            content.add(gauge);
            if (i < gauges.size() - 1) {
                content.add(vertical ? Box.createVerticalStrut(6) : Box.createHorizontalStrut(6));
            }
        }
        content.revalidate();
        content.repaint();
    }

    private static List<String> getFrontPageDefaults(UIContext uiContext) {
        IniFileModel ini = uiContext.iniFileState.getIniFileModel();
        if (ini != null) {
            FrontPageModel frontPage = ini.getFrontPage();
            if (frontPage != null && !frontPage.getGaugeNames().isEmpty()) {
                List<String> result = new ArrayList<>(frontPage.getGaugeNames());
                while (result.size() < GAUGE_COUNT) {
                    result.add(result.get(result.size() - 1));
                }
                return result.subList(0, GAUGE_COUNT);
            }
        }
        return FALLBACK_GAUGES;
    }

    private static final List<String> FALLBACK_GAUGES = List.of(
        "RPMGauge", "CLTGauge", "TPSGauge", "MAPGauge",
        "afr1Gauge", "VBattGauge", "dwellGauge", "correctedIgnAdvGauge"
    );

    /** The width a gauge needs in a grid so its title and value read well. */
    static final int GRID_GAUGE_WIDTH = 150;

    /** How many gauges fit side by side in {@code width}: one to all of them. */
    public static int columnsFor(int width) {
        return Math.max(1, Math.min(GAUGE_COUNT, (width + 6) / (GRID_GAUGE_WIDTH + 6)));
    }

    /**
     * Lays the gauges out in a grid of {@code columns}, for a detached strip's window: one column stacks
     * them as at a side edge, more fill a wide window row by row.
     */
    public void setColumns(int columns) {
        if (columns <= 1) {
            setVertical(true);
            return;
        }
        content.removeAll();
        content.setLayout(new GridLayout(0, columns, 6, 6));
        content.setBorder(BorderFactory.createEmptyBorder());
        for (TextGauge gauge : gauges) {
            gauge.getContent().setMaximumSize(null);
            content.add(gauge.getContent());
        }
        content.revalidate();
        content.repaint();
    }

    public JPanel getContent() {
        return content;
    }

    /** Adds the strip's Position and Hide items to every gauge's right-click menu. */
    public void setStripMenu(Consumer<JPopupMenu> stripMenu) {
        for (TextGauge gauge : gauges) {
            gauge.setStripMenu(stripMenu);
        }
    }

    public void setActive(boolean active) {
        for (TextGauge gauge : gauges) {
            gauge.setActive(active);
        }
    }

    public void destroy() {
        for (TextGauge gauge : gauges) {
            gauge.destroy();
        }
        gauges.clear();
    }
}
