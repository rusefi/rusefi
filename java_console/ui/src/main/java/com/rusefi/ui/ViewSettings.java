package com.rusefi.ui;

import com.rusefi.core.preferences.storage.Node;

import java.awt.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Which parts of the main window the user shows, from the View menu or a strip's right-click menu, and
 * at which window edge each dockable strip sits.
 * Every part is shown by default and every strip starts at the top; only what the user changed is stored.
 * The indicator strip keeps its shown flag in {@link com.rusefi.ui.widgets.tune.IndicatorStripSettings}
 * next to its other settings, but its edge here, beside the gauge strip's.
 */
public class ViewSettings {
    public static final String NODE = "view";
    /** Which side of the Tuning tab the settings menu is on; left unless the user chose right. */
    static final String MENU_SIDE_KEY = "settings_menu_side";
    /** Strips from the outside in, where they share an edge; missing while it is the default order. */
    static final String STRIP_ORDER_KEY = "strip_order";
    /** The Gauges tab's gauges are in a window of their own. */
    static final String GAUGES_WINDOW_KEY = "gauges_in_window";
    static final String GAUGES_WINDOW_BOUNDS_KEY = "gauges_window";
    private static final String GAUGE_VALIDITY_KEY = "show_invalid_gauge_overlays";

    /** The settings menus, each on its own side. */
    public enum Menu {
        /** The Tuning tab's page menu. */
        TUNING(MENU_SIDE_KEY, null),
        /** The Gauges tab's copy of it, hidden at the edge until pinned. */
        GAUGES("gauges_menu_side", "gauges_menu_pinned");

        private final String sideKey;
        /** Null for a menu that is always shown. */
        private final String pinnedKey;

        Menu(String sideKey, String pinnedKey) {
            this.sideKey = sideKey;
            this.pinnedKey = pinnedKey;
        }
    }

    public enum Part {
        /** The row of text gauges at the top of the Tuning tab. */
        TUNING_GAUGES("tuning_gauges");

        private final String key;

        Part(String key) {
            this.key = key;
        }
    }

    /** A strip the user can move to another window edge. */
    public enum Strip {
        /** The indicator chips; one position for both the Gauges and the Tuning tab. */
        INDICATORS("indicators", 250, "Indicators"),
        /** The row of text gauges on the Tuning tab. */
        TUNING_GAUGES("tuning_gauges", 180, "Tuning Gauges");

        public static final int MIN_WIDTH = 120;
        public static final int MAX_WIDTH = 600;

        private final String key;
        private final String widthKey;
        private final String lastEdgeKey;
        private final String windowKey;
        private final int defaultWidth;
        private final String title;

        Strip(String prefix, int defaultWidth, String title) {
            this.key = prefix + "_edge";
            this.widthKey = prefix + "_width";
            this.lastEdgeKey = prefix + "_last_edge";
            this.windowKey = prefix + "_window";
            this.defaultWidth = defaultWidth;
            this.title = title;
        }

        /** What the strip's window and menus call it. */
        public String getTitle() {
            return title;
        }

        String[] keys() {
            return new String[]{key, widthKey, lastEdgeKey, windowKey};
        }
    }

    /**
     * Where a strip sits. [tag:strip_edge_order] Strips sharing an edge follow {@link #getStripOrder()},
     * from the outside in: at the top and left the first comes first, at the bottom and right it comes last.
     */
    public enum Edge {
        TOP("Top"),
        BOTTOM("Bottom"),
        LEFT("Left"),
        RIGHT("Right"),
        /** Not docked: in a window of its own. */
        FLOATING("Detached");

        private final String label;

        Edge(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }

        /** Left and right edges hold strips as columns; top and bottom as rows. */
        public boolean isSide() {
            return this == LEFT || this == RIGHT;
        }
    }

    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private Node config;
    /** While set, changes wait for one event at the end. */
    private boolean batching;
    private boolean changedWhileBatching;

    public ViewSettings(Node config) {
        this.config = config;
    }

    /** Switches to the console's saved preferences; called once at startup. */
    public void bind(Node config) {
        this.config = config;
        fireChanged();
    }

    public boolean isShown(Part part) {
        return config.getBoolProperty(part.key, true);
    }

    public boolean isGaugeValidityShown() {
        return config.getBoolProperty(GAUGE_VALIDITY_KEY, true);
    }

    public void setGaugeValidityShown(boolean shown) {
        if (shown == isGaugeValidityShown()) {
            return;
        }
        if (shown) {
            config.getConfig().remove(GAUGE_VALIDITY_KEY);
        } else {
            config.setBoolProperty(GAUGE_VALIDITY_KEY, false);
        }
        fireChanged();
    }

    public void setShown(Part part, boolean shown) {
        if (shown == isShown(part)) {
            return;
        }
        if (shown) {
            config.getConfig().remove(part.key);
        } else {
            config.setBoolProperty(part.key, false);
        }
        fireChanged();
    }

    public Edge getEdge(Strip strip) {
        return parseEdge(config.getProperty(strip.key, null));
    }

    private static Edge parseEdge(String stored) {
        if (stored != null) {
            for (Edge edge : Edge.values()) {
                if (edge.name().equalsIgnoreCase(stored.trim())) {
                    return edge;
                }
            }
        }
        // missing, or written by a newer console
        return Edge.TOP;
    }

    public void setEdge(Strip strip, Edge edge) {
        Edge current = getEdge(strip);
        if (edge == current) {
            return;
        }
        if (edge == Edge.FLOATING) {
            // where double-clicking the window's title bar, or closing it, puts the strip back
            if (current == Edge.TOP) {
                config.getConfig().remove(strip.lastEdgeKey);
            } else {
                config.setProperty(strip.lastEdgeKey, current.name().toLowerCase(Locale.ROOT));
            }
        }
        if (edge == Edge.TOP) {
            config.getConfig().remove(strip.key);
        } else {
            config.setProperty(strip.key, edge.name().toLowerCase(Locale.ROOT));
        }
        fireChanged();
    }

    /** The edge a strip is docked at, or for a detached strip the edge it was docked at before. */
    public Edge getDockedEdge(Strip strip) {
        Edge edge = getEdge(strip);
        if (edge != Edge.FLOATING) {
            return edge;
        }
        Edge last = parseEdge(config.getProperty(strip.lastEdgeKey, null));
        return last == Edge.FLOATING ? Edge.TOP : last;
    }

    /**
     * The strips from the outside of an edge in, for strips that share one: the indicators first unless the
     * user swapped them. One order for every edge, so moving both strips to another edge keeps it.
     */
    /**
     * Whether the strips sharing a side edge are stacked in one column (outside-in order from the top)
     * rather than standing side by side.
     */
    public boolean isStacked(Edge side) {
        return side.isSide() && config.getBoolProperty(stackedKey(side), false);
    }

    public void setStacked(Edge side, boolean stacked) {
        if (!side.isSide()) {
            throw new IllegalArgumentException("only the left and right edges stack strips, not " + side);
        }
        if (stacked == isStacked(side)) {
            return;
        }
        if (stacked) {
            config.setBoolProperty(stackedKey(side), true);
        } else {
            config.getConfig().remove(stackedKey(side));
        }
        fireChanged();
    }

    /** The top strip's share of a stacked side column's height; half unless the user moved the divider. */
    public double getStackSplit(Edge side) {
        double share = config.getDoubleProperty(splitKey(side), 0.5);
        return Double.isFinite(share)
            ? Math.max(com.rusefi.ui.widgets.SideStripHolder.MIN_SPLIT, Math.min(1 - com.rusefi.ui.widgets.SideStripHolder.MIN_SPLIT, share))
            : 0.5;
    }

    /** Remembers the divider of a stacked column; the column already shows it, so no event is sent. */
    public void setStackSplit(Edge side, double share) {
        config.setProperty(splitKey(side), share);
    }

    private static String stackedKey(Edge side) {
        return "strips_stacked_" + side.name().toLowerCase(Locale.ROOT);
    }

    private static String splitKey(Edge side) {
        return "strips_split_" + side.name().toLowerCase(Locale.ROOT);
    }

    public List<Strip> getStripOrder() {
        List<Strip> order = new ArrayList<>();
        String stored = config.getProperty(STRIP_ORDER_KEY, null);
        if (stored != null) {
            for (String name : stored.split(",")) {
                for (Strip strip : Strip.values()) {
                    if (strip.name().equalsIgnoreCase(name.trim()) && !order.contains(strip)) {
                        order.add(strip);
                    }
                }
            }
        }
        // missing ones, including strips added by a newer console, go inside in their enum order
        for (Strip strip : Strip.values()) {
            if (!order.contains(strip)) {
                order.add(strip);
            }
        }
        return order;
    }

    /**
     * Docks {@code strip} beside {@code other}, at the other's edge, in one change: a strip dropped onto
     * another strip.
     *
     * @param outside true to put it on the outer side of {@code other} in {@link #getStripOrder()}
     * @param stacked at a side: stack the two in one column, or stand them side by side; ignored elsewhere
     */
    public void placeBeside(Strip strip, Strip other, boolean outside, boolean stacked) {
        Edge edge = getEdge(other);
        if (strip == other || edge == Edge.FLOATING) {
            throw new IllegalArgumentException("cannot place " + strip + " beside " + other + " at " + edge);
        }
        batching = true;
        try {
            setEdge(strip, edge);
            List<Strip> order = getStripOrder();
            if (order.indexOf(strip) < order.indexOf(other) != outside) {
                swapStrips(strip, other);
            }
            if (edge.isSide()) {
                setStacked(edge, stacked);
            }
        } finally {
            batching = false;
        }
        if (changedWhileBatching) {
            changedWhileBatching = false;
            fireChanged();
        }
    }

    /** Swaps two strips in {@link #getStripOrder()}. */
    public void swapStrips(Strip first, Strip second) {
        if (first == second) {
            return;
        }
        List<Strip> order = getStripOrder();
        Collections.swap(order, order.indexOf(first), order.indexOf(second));
        if (order.equals(Arrays.asList(Strip.values()))) {
            config.getConfig().remove(STRIP_ORDER_KEY);
        } else {
            StringBuilder stored = new StringBuilder();
            for (Strip strip : order) {
                if (stored.length() > 0) {
                    stored.append(',');
                }
                stored.append(strip.name().toLowerCase(Locale.ROOT));
            }
            config.setProperty(STRIP_ORDER_KEY, stored.toString());
        }
        fireChanged();
    }

    /** Where the strip's own window was last, on screen; null before it was first detached. */
    public Rectangle getWindowBounds(Strip strip) {
        return parseBounds(config.getProperty(strip.windowKey, null));
    }

    /**
     * [tag:gauges_window] Whether the Gauges tab's gauges are popped out into a window of their own; the
     * tab then shows how to bring them back. View > Gauges in own window, the tab and the window's title
     * bar change it; closing the window brings them back.
     */
    public boolean isGaugesInWindow() {
        return config.getBoolProperty(GAUGES_WINDOW_KEY, false);
    }

    public void setGaugesInWindow(boolean inWindow) {
        if (inWindow == isGaugesInWindow()) {
            return;
        }
        if (inWindow) {
            config.setBoolProperty(GAUGES_WINDOW_KEY, true);
        } else {
            config.getConfig().remove(GAUGES_WINDOW_KEY);
        }
        fireChanged();
    }

    /** Where the gauges' window was last, on screen; null before it first opened. */
    public Rectangle getGaugesWindowBounds() {
        return parseBounds(config.getProperty(GAUGES_WINDOW_BOUNDS_KEY, null));
    }

    /** Remembers the gauges' window place; the window already shows it, so no event is sent. */
    public void setGaugesWindowBounds(Rectangle bounds) {
        config.setProperty(GAUGES_WINDOW_BOUNDS_KEY, bounds.x + "," + bounds.y + "," + bounds.width + "," + bounds.height);
    }

    private static Rectangle parseBounds(String stored) {
        if (stored == null) {
            return null;
        }
        String[] parts = stored.split(",");
        if (parts.length != 4) {
            return null;
        }
        try {
            Rectangle bounds = new Rectangle(Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim()),
                Integer.parseInt(parts[2].trim()), Integer.parseInt(parts[3].trim()));
            return bounds.width > 0 && bounds.height > 0 ? bounds : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Remembers the window's place; the window already shows it, so no event is sent. */
    public void setWindowBounds(Strip strip, Rectangle bounds) {
        config.setProperty(strip.windowKey, bounds.x + "," + bounds.y + "," + bounds.width + "," + bounds.height);
    }

    /** The Tuning tab's settings menu: {@link Edge#LEFT} or {@link Edge#RIGHT}. */
    public Edge getMenuSide() {
        return getMenuSide(Menu.TUNING);
    }

    public void setMenuSide(Edge side) {
        setMenuSide(Menu.TUNING, side);
    }

    /** Which side of its tab a settings menu is on: {@link Edge#LEFT} (the default) or {@link Edge#RIGHT}. */
    public Edge getMenuSide(Menu menu) {
        String stored = config.getProperty(menu.sideKey, null);
        return stored != null && Edge.RIGHT.name().equalsIgnoreCase(stored.trim()) ? Edge.RIGHT : Edge.LEFT;
    }

    public void setMenuSide(Menu menu, Edge side) {
        if (!side.isSide()) {
            throw new IllegalArgumentException("the settings menu goes left or right, not " + side);
        }
        if (side == getMenuSide(menu)) {
            return;
        }
        if (side == Edge.LEFT) {
            config.getConfig().remove(menu.sideKey);
        } else {
            config.setProperty(menu.sideKey, side.name().toLowerCase(Locale.ROOT));
        }
        fireChanged();
    }

    /**
     * Whether a settings menu stays open beside its tab's content. An unpinned menu waits at the edge and
     * slides out over the content while the mouse is on it. The Tuning tab's menu is always pinned.
     */
    public boolean isMenuPinned(Menu menu) {
        return menu.pinnedKey == null || config.getBoolProperty(menu.pinnedKey, false);
    }

    public void setMenuPinned(Menu menu, boolean pinned) {
        if (menu.pinnedKey == null) {
            throw new IllegalArgumentException(menu + " is always pinned");
        }
        if (pinned == isMenuPinned(menu)) {
            return;
        }
        if (pinned) {
            config.setBoolProperty(menu.pinnedKey, true);
        } else {
            config.getConfig().remove(menu.pinnedKey);
        }
        fireChanged();
    }

    /** How wide the strip is while docked at a side: the user's last drag of its divider, else a default. */
    public int getWidth(Strip strip) {
        int width = config.getIntProperty(strip.widthKey, strip.defaultWidth);
        return Math.max(Strip.MIN_WIDTH, Math.min(Strip.MAX_WIDTH, width));
    }

    /** Remembers a side strip's width; the strip already shows it, so no event is sent. */
    public void setWidth(Strip strip, int width) {
        int clamped = Math.max(Strip.MIN_WIDTH, Math.min(Strip.MAX_WIDTH, width));
        if (clamped == strip.defaultWidth) {
            config.getConfig().remove(strip.widthKey);
        } else {
            config.setProperty(strip.widthKey, clamped);
        }
    }

    /**
     * Brings the gauges back from their window, puts every strip back at the top in the default order, side
     * by side, with its default width (closing any strip window and forgetting
     * its place), the settings menus on the left, and shows every part; the indicator strip's own flag is
     * the caller's.
     */
    public void resetLayout() {
        boolean changed = false;
        for (Strip strip : Strip.values()) {
            for (String key : strip.keys()) {
                changed |= config.getConfig().remove(key) != null;
            }
        }
        for (Part part : Part.values()) {
            changed |= config.getConfig().remove(part.key) != null;
        }
        changed |= config.getConfig().remove(STRIP_ORDER_KEY) != null;
        changed |= config.getConfig().remove(GAUGES_WINDOW_KEY) != null;
        changed |= config.getConfig().remove(GAUGES_WINDOW_BOUNDS_KEY) != null;
        for (Edge side : new Edge[]{Edge.LEFT, Edge.RIGHT}) {
            changed |= config.getConfig().remove(stackedKey(side)) != null;
            changed |= config.getConfig().remove(splitKey(side)) != null;
        }
        for (Menu menu : Menu.values()) {
            changed |= config.getConfig().remove(menu.sideKey) != null;
            if (menu.pinnedKey != null) {
                changed |= config.getConfig().remove(menu.pinnedKey) != null;
            }
        }
        if (changed) {
            fireChanged();
        }
    }

    public void addListener(Runnable listener) {
        listeners.add(listener);
    }

    public void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    private void fireChanged() {
        if (batching) {
            changedWhileBatching = true;
            return;
        }
        for (Runnable listener : listeners) {
            listener.run();
        }
    }
}
