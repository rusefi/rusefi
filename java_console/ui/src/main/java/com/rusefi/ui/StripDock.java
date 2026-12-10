package com.rusefi.ui;

import com.rusefi.ui.widgets.SideStripHolder;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** Which strips sit at a window edge, and in what order; shared by the Gauges and Tuning tabs. */
final class StripDock {
    private StripDock() {
    }

    /** Top and bottom hold strips as rows; a side holds columns, and a detached window lays itself out. */
    static boolean isRowEdge(ViewSettings.Edge edge) {
        return edge == ViewSettings.Edge.TOP || edge == ViewSettings.Edge.BOTTOM;
    }

    /**
     * The components to put at {@code edge}, in layout order (top to bottom, or left to right).
     * [tag:strip_edge_order] the indicators stay on the outside: first at the top and left, last at the
     * bottom and right. At a side each strip comes in a {@link SideStripHolder} that remembers its width.
     *
     * @param strips the strips this tab shows, in {@link ViewSettings.Strip} order
     */
    static List<JComponent> componentsAt(ViewSettings.Edge edge, Map<ViewSettings.Strip, JComponent> strips,
                                         ViewSettings view, Supplier<Color> background) {
        List<JComponent> result = new ArrayList<>();
        for (Map.Entry<ViewSettings.Strip, JComponent> entry : strips.entrySet()) {
            ViewSettings.Strip strip = entry.getKey();
            if (view.getEdge(strip) != edge) {
                continue;
            }
            JComponent content = entry.getValue();
            if (edge.isSide()) {
                result.add(new SideStripHolder(content, edge == ViewSettings.Edge.LEFT, view.getWidth(strip),
                    ViewSettings.Strip.MIN_WIDTH, ViewSettings.Strip.MAX_WIDTH, background,
                    width -> view.setWidth(strip, width)));
            } else {
                result.add(content);
            }
        }
        if (edge == ViewSettings.Edge.BOTTOM || edge == ViewSettings.Edge.RIGHT) {
            Collections.reverse(result);
        }
        return result;
    }
}
