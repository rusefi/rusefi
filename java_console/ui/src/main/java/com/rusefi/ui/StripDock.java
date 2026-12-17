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
     * [tag:strip_edge_order] {@link ViewSettings#getStripOrder()} runs from the outside in: first at the top
     * and left, last at the bottom and right. At a side each strip comes in a {@link SideStripHolder} that
     * remembers its width.
     *
     * @param strips the strips this tab shows
     */
    static List<JComponent> componentsAt(ViewSettings.Edge edge, Map<ViewSettings.Strip, JComponent> strips,
                                         ViewSettings view, Supplier<Color> background) {
        if (edge.isSide() && view.isStacked(edge)) {
            List<ViewSettings.Strip> here = new ArrayList<>();
            for (ViewSettings.Strip strip : view.getStripOrder()) {
                if (strips.get(strip) != null && view.getEdge(strip) == edge) {
                    here.add(strip);
                }
            }
            if (here.size() > 1) {
                return Collections.singletonList(stackedColumn(edge, here, strips, view, background));
            }
        }
        List<JComponent> result = new ArrayList<>();
        for (ViewSettings.Strip strip : view.getStripOrder()) {
            JComponent content = strips.get(strip);
            if (content == null || view.getEdge(strip) != edge) {
                continue;
            }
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

    /** One column for the strips at a side, the outermost on top; dragging its width sets all of theirs. */
    private static JComponent stackedColumn(ViewSettings.Edge edge, List<ViewSettings.Strip> here,
                                            Map<ViewSettings.Strip, JComponent> strips, ViewSettings view,
                                            Supplier<Color> background) {
        List<JComponent> contents = new ArrayList<>();
        for (ViewSettings.Strip strip : here) {
            contents.add(strips.get(strip));
        }
        return new SideStripHolder(contents, view.getStackSplit(edge), share -> view.setStackSplit(edge, share),
            edge == ViewSettings.Edge.LEFT, view.getWidth(here.get(0)),
            ViewSettings.Strip.MIN_WIDTH, ViewSettings.Strip.MAX_WIDTH, background,
            width -> {
                for (ViewSettings.Strip strip : here) {
                    view.setWidth(strip, width);
                }
            });
    }

    /**
     * The other strip this tab shows at the same docked edge as {@code strip}, which the right-click menu
     * offers to swap places with; null when it is alone there, detached, or the other one is hidden.
     */
    static ViewSettings.Strip neighbour(ViewSettings.Strip strip, Map<ViewSettings.Strip, JComponent> strips,
                                        ViewSettings view) {
        ViewSettings.Edge edge = view.getEdge(strip);
        if (edge == ViewSettings.Edge.FLOATING) {
            return null;
        }
        for (Map.Entry<ViewSettings.Strip, JComponent> entry : strips.entrySet()) {
            if (entry.getKey() != strip && view.getEdge(entry.getKey()) == edge && entry.getValue().isVisible()) {
                return entry.getKey();
            }
        }
        return null;
    }
}
