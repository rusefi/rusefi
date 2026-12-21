package com.rusefi.ui.widgets.tune;

import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.LayoutManager;
import java.awt.LayoutManager2;
import java.util.ArrayList;
import java.util.List;

/**
 * [tag:page_fills_window] Tables and curves take the height a tall Tuning window offers, while
 * settings keep their natural height. A table or curve is marked, then so is every container
 * between it and the page that passes spare height on to it; a {@link Column} gives its spare
 * height to marked children only. A page fills the window only when such a chain reaches it.
 * <p>
 * [tag:panel_dividers] On such a page, {@link #installDividers} puts a {@link PanelDivider}
 * between panels side by side and between tables or curves stacked one above the other. Dragging
 * one stores sizes on the panels next to it: a {@link #WEIGHT} on a table or curve, its share of
 * the room they split, or a {@link #SIZE} in pixels on a settings panel, which otherwise keeps its
 * natural size.
 */
final class FillHeight {
    static final String PROPERTY = "rusefi.fillsHeight";
    /** A table or curve's share of the room its container gives them, once a divider was moved. */
    static final String WEIGHT = "rusefi.fillWeight";
    /** A settings panel's width in pixels, once a divider beside it was moved. */
    static final String SIZE = "rusefi.fixedSize";

    private FillHeight() {
    }

    static void mark(JComponent component) {
        component.putClientProperty(PROPERTY, Boolean.TRUE);
    }

    static boolean grows(Component component) {
        return component instanceof JComponent
            && Boolean.TRUE.equals(((JComponent) component).getClientProperty(PROPERTY));
    }

    /**
     * Marks the containers from {@code grower} up to {@code root} that hand it extra height.
     * Returns false where a layout keeps it at its preferred height, such as a row of panels
     * side by side or the top of a border layout; the containers above that stay unmarked.
     */
    static boolean propagate(Component grower, Container root) {
        Component child = grower;
        while (child != root) {
            Container parent = child.getParent();
            if (!(parent instanceof JComponent) || !passesHeight(parent, child)) {
                return false;
            }
            mark((JComponent) parent);
            child = parent;
        }
        return true;
    }

    private static boolean passesHeight(Container parent, Component child) {
        LayoutManager layout = parent.getLayout();
        if (layout instanceof Column || layout instanceof Row) {
            return true;
        }
        if (layout instanceof BoxLayout) {
            int axis = ((BoxLayout) layout).getAxis();
            // children of a row are as tall as the row
            return axis == BoxLayout.X_AXIS || axis == BoxLayout.LINE_AXIS;
        }
        if (layout instanceof BorderLayout) {
            Object constraint = ((BorderLayout) layout).getConstraints(child);
            return !BorderLayout.NORTH.equals(constraint) && !BorderLayout.SOUTH.equals(constraint)
                && !BorderLayout.PAGE_START.equals(constraint) && !BorderLayout.PAGE_END.equals(constraint);
        }
        return false;
    }

    /**
     * [tag:panel_dividers] Adds dividers along the marked containers under {@code root}: between
     * neighbours in a row of panels, and between tables or curves next to each other in a column.
     * A border layout's west, centre and east panels become one row.
     */
    static void installDividers(JComponent root) {
        LayoutManager layout = root.getLayout();
        if (layout instanceof Column) {
            addDividers(root);
        } else if (layout instanceof BoxLayout && isRow((BoxLayout) layout) && root.getComponentCount() > 1) {
            root.setLayout(new Row());
            // [tag:panel_gap] each gap becomes a divider
            for (Component child : root.getComponents()) {
                if (child instanceof PanelGap) {
                    root.remove(child);
                }
            }
            addBetweenAll(root);
        } else if (layout instanceof BorderLayout) {
            wrapSidesInRow(root, (BorderLayout) layout);
        }
        for (Component child : root.getComponents()) {
            if (grows(child) && child instanceof JComponent) {
                installDividers((JComponent) child);
            }
        }
    }

    /**
     * Dividers between the children of a {@link Row}, or between tables or curves next to each
     * other in a {@link Column}, where a [tag:panel_gap] gap between them becomes the divider;
     * for a container that has no dividers yet.
     */
    static void addDividers(Container container) {
        if (container.getLayout() instanceof Row) {
            addBetweenAll(container);
        } else if (container.getLayout() instanceof Column) {
            Component[] children = container.getComponents();
            for (int i = children.length - 1; i > 0; i--) {
                if (grows(children[i]) && grows(children[i - 1])) {
                    container.add(new PanelDivider(false), i);
                } else if (children[i] instanceof PanelGap && i + 1 < children.length
                    && grows(children[i + 1]) && grows(children[i - 1])) {
                    container.remove(i);
                    container.add(new PanelDivider(false), i);
                }
            }
        }
    }

    /**
     * For a container whose children are all panels, such as one {@link PanelMover} built: dividers
     * as {@link #addDividers} puts them, and a [tag:panel_gap] gap between the other panels.
     */
    static void addDividersAndGaps(Container container) {
        addDividers(container);
        if (container.getLayout() instanceof Column) {
            Component[] children = container.getComponents();
            for (int i = children.length - 1; i > 0; i--) {
                if (!(children[i] instanceof PanelGap) && !(children[i - 1] instanceof PanelGap)) {
                    container.add(new PanelGap(false), i);
                }
            }
        }
    }

    private static boolean isRow(BoxLayout layout) {
        return layout.getAxis() == BoxLayout.X_AXIS || layout.getAxis() == BoxLayout.LINE_AXIS;
    }

    private static void addBetweenAll(Container row) {
        for (int i = row.getComponentCount() - 1; i > 0; i--) {
            row.add(new PanelDivider(true), i);
        }
    }

    private static void wrapSidesInRow(JComponent container, BorderLayout layout) {
        List<Component> sides = new ArrayList<>();
        boolean anyGrows = false;
        for (String side : new String[]{BorderLayout.WEST, BorderLayout.CENTER, BorderLayout.EAST}) {
            Component component = layout.getLayoutComponent(side);
            if (component != null) {
                sides.add(component);
                anyGrows |= grows(component);
            }
        }
        if (sides.size() < 2 || !anyGrows) {
            return;
        }
        JPanel row = new JPanel(new Row());
        for (Component side : sides) {
            container.remove(side);
            row.add(side);
        }
        addBetweenAll(row);
        mark(row);
        container.add(row, BorderLayout.CENTER);
    }

    private static boolean isWeighted(Component component) {
        return component instanceof JComponent && ((JComponent) component).getClientProperty(WEIGHT) instanceof Double;
    }

    private static double weight(Component component) {
        return (Double) ((JComponent) component).getClientProperty(WEIGHT);
    }

    /** Sizes along one axis: fixed ones as they are, growing ones share what is left. */
    private static int[] share(List<Component> children, int available, boolean horizontal) {
        int count = children.size();
        int[] sizes = new int[count];
        int fixed = 0;
        int growers = 0;
        int growerPreferred = 0;
        boolean weighted = false;
        double weightTotal = 0;
        for (int i = 0; i < count; i++) {
            Component child = children.get(i);
            int preferred = along(child.getPreferredSize(), horizontal);
            if (grows(child)) {
                growers++;
                growerPreferred += preferred;
                sizes[i] = preferred;
                if (isWeighted(child)) {
                    weighted = true;
                    weightTotal += weight(child);
                }
            } else {
                Object size = child instanceof JComponent ? ((JComponent) child).getClientProperty(SIZE) : null;
                sizes[i] = size instanceof Integer ? (Integer) size : preferred;
                fixed += sizes[i];
            }
        }
        if (growers == 0) {
            return sizes;
        }
        if (horizontal && !weighted && available - fixed < growerPreferred) {
            return shareShortWidth(children, available, sizes);
        }
        int room = Math.max(0, available - fixed);
        if (weighted && weightTotal > 0) {
            // a table or curve without a weight yet counts with its preferred size
            for (int i = 0; i < count; i++) {
                Component child = children.get(i);
                if (grows(child) && !isWeighted(child)) {
                    weightTotal += sizes[i];
                }
            }
            int given = 0;
            int left = growers;
            for (int i = 0; i < count; i++) {
                Component child = children.get(i);
                if (grows(child)) {
                    double w = isWeighted(child) ? weight(child) : sizes[i];
                    sizes[i] = --left == 0 ? room - given : (int) Math.round(room * w / weightTotal);
                    given += sizes[i];
                }
            }
            return sizes;
        }
        int spare = room - growerPreferred;
        int left = growers;
        for (int i = 0; i < count; i++) {
            if (grows(children.get(i))) {
                int part = spare / left;
                spare -= part;
                left--;
                sizes[i] = Math.max(0, sizes[i] + part);
            }
        }
        return sizes;
    }

    /**
     * [tag:row_short_of_room] A row narrower than its panels want: tables, curves and trigger
     * wheels first give up width down to their minimum, then the settings panels down to theirs,
     * each in proportion to what it can spare. Still short, they all narrow further in proportion
     * to their widths, so nothing is pushed past the right edge. {@code sizes} holds the
     * settings' widths and the growers' preferred widths.
     */
    private static int[] shareShortWidth(List<Component> children, int available, int[] sizes) {
        int count = children.size();
        int[] minimum = new int[count];
        int total = 0;
        for (int i = 0; i < count; i++) {
            minimum[i] = Math.min(sizes[i], children.get(i).getMinimumSize().width);
            total += sizes[i];
        }
        int lacking = total - available;
        // growers first, then the settings panels
        for (boolean growers : new boolean[]{true, false}) {
            int slack = 0;
            for (int i = 0; i < count; i++) {
                if (grows(children.get(i)) == growers) {
                    slack += sizes[i] - minimum[i];
                }
            }
            if (lacking <= 0 || slack <= 0) {
                continue;
            }
            int take = Math.min(lacking, slack);
            int taken = 0;
            int spareSeen = 0;
            for (int i = 0; i < count; i++) {
                if (grows(children.get(i)) == growers) {
                    int spare = sizes[i] - minimum[i];
                    spareSeen += spare;
                    // cumulative rounding so the parts add up to exactly take
                    int until = (int) ((long) take * spareSeen / slack);
                    sizes[i] -= until - taken;
                    taken = until;
                }
            }
            lacking -= take;
        }
        if (lacking > 0) {
            int width = 0;
            for (int size : sizes) {
                width += size;
            }
            int taken = 0;
            int seen = 0;
            for (int i = 0; i < count && width > 0; i++) {
                seen += sizes[i];
                int until = (int) ((long) lacking * seen / width);
                sizes[i] = Math.max(0, sizes[i] - (until - taken));
                taken = until;
            }
        }
        return sizes;
    }

    static int along(Dimension size, boolean horizontal) {
        return horizontal ? size.width : size.height;
    }

    private static List<Component> visible(Container target) {
        List<Component> children = new ArrayList<>();
        for (Component child : target.getComponents()) {
            if (child.isVisible()) {
                children.add(child);
            }
        }
        return children;
    }

    /**
     * A top-to-bottom {@link BoxLayout} whose spare height goes only to marked children; the others
     * keep their preferred heights. Without a marked child it is a plain BoxLayout.
     */
    static final class Column extends BoxLayout {
        Column(Container target) {
            super(target, BoxLayout.Y_AXIS);
        }

        @Override
        public void layoutContainer(Container target) {
            super.layoutContainer(target);
            synchronized (target.getTreeLock()) {
                Insets insets = target.getInsets();
                int available = target.getHeight() - insets.top - insets.bottom;
                List<Component> children = visible(target);
                int preferred = 0;
                boolean anyGrows = false;
                for (Component child : children) {
                    preferred += child.getPreferredSize().height;
                    anyGrows |= grows(child);
                }
                if (!anyGrows || available <= preferred) {
                    return;
                }
                int[] heights = share(children, available, false);
                int y = insets.top;
                for (int i = 0; i < children.size(); i++) {
                    Component child = children.get(i);
                    // BoxLayout already placed it across: alignment and maximum width
                    child.setBounds(child.getX(), y, child.getWidth(), heights[i]);
                    y += heights[i];
                }
            }
        }
    }

    /**
     * [tag:panel_dividers] Panels side by side, each as tall as the row: settings at their natural
     * (or dragged) width, tables and curves sharing the rest.
     */
    static final class Row implements LayoutManager2 {
        @Override
        public void layoutContainer(Container target) {
            synchronized (target.getTreeLock()) {
                Insets insets = target.getInsets();
                int available = target.getWidth() - insets.left - insets.right;
                int height = target.getHeight() - insets.top - insets.bottom;
                List<Component> children = visible(target);
                int[] widths = share(children, available, true);
                int x = insets.left;
                for (int i = 0; i < children.size(); i++) {
                    children.get(i).setBounds(x, insets.top, widths[i], height);
                    x += widths[i];
                }
            }
        }

        @Override
        public Dimension preferredLayoutSize(Container target) {
            return sum(target, false);
        }

        @Override
        public Dimension minimumLayoutSize(Container target) {
            return sum(target, true);
        }

        private static Dimension sum(Container target, boolean minimum) {
            int width = 0;
            int height = 0;
            for (Component child : visible(target)) {
                Dimension size = minimum ? child.getMinimumSize() : child.getPreferredSize();
                width += size.width;
                height = Math.max(height, size.height);
            }
            Insets insets = target.getInsets();
            return new Dimension(width + insets.left + insets.right, height + insets.top + insets.bottom);
        }

        @Override
        public Dimension maximumLayoutSize(Container target) {
            return new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE);
        }

        @Override
        public void addLayoutComponent(Component comp, Object constraints) {
        }

        @Override
        public void addLayoutComponent(String name, Component comp) {
        }

        @Override
        public void removeLayoutComponent(Component comp) {
        }

        @Override
        public float getLayoutAlignmentX(Container target) {
            return 0;
        }

        @Override
        public float getLayoutAlignmentY(Container target) {
            return 0;
        }

        @Override
        public void invalidateLayout(Container target) {
        }
    }
}
