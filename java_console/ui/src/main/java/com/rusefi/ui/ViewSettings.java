package com.rusefi.ui;

import com.rusefi.core.preferences.storage.Node;

import java.awt.*;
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
     * Where a strip sits. [tag:strip_edge_order] Strips sharing an edge keep the indicators on the outside:
     * at the top the indicators come first, at the bottom they come last.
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

    /** Where the strip's own window was last, on screen; null before it was first detached. */
    public Rectangle getWindowBounds(Strip strip) {
        String stored = config.getProperty(strip.windowKey, null);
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
     * Puts every strip back at the top with its default width (closing any strip window and forgetting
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
        for (Runnable listener : listeners) {
            listener.run();
        }
    }
}
