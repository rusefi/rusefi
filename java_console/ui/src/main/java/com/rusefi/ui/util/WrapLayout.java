package com.rusefi.ui.util;

import java.awt.*;

/**
 * A FlowLayout that wraps components to the next line when they exceed the container width,
 * and correctly reports preferred size based on the wrapped layout.
 */
public class WrapLayout extends FlowLayout {
    public WrapLayout(int align, int hgap, int vgap) {
        super(align, hgap, vgap);
    }

    /** Gaps only between components, not around the rows as FlowLayout puts them. */
    private boolean gapsBetweenOnly;

    /** Keeps the gaps between components and drops the ones around the rows; returns this layout. */
    public WrapLayout gapsBetweenOnly() {
        gapsBetweenOnly = true;
        return this;
    }

    /** Minimum width of the widest component instead of the row the components fill now. */
    private boolean shrinksToWidestComponent;

    /**
     * Reports the widest component as the minimum width, so a panel divider can narrow the container until its
     * rows wrap; returns this layout. Off by default: a parent that sizes children between minimum and preferred
     * width while measuring the wrapped height at another width would cut the extra rows off.
     */
    public WrapLayout shrinksToWidestComponent() {
        shrinksToWidestComponent = true;
        return this;
    }

    /** The height last reported to each container's parent, which sized the container from it. */
    private final java.util.Map<Container, Integer> reportedHeights = new java.util.WeakHashMap<>();

    @Override
    public Dimension preferredLayoutSize(Container target) {
        Dimension size = computeSize(target, true);
        reportedHeights.put(target, size.height);
        return size;
    }

    @Override
    public void layoutContainer(Container target) {
        if (gapsBetweenOnly) {
            layoutBetweenOnly(target);
        } else {
            super.layoutContainer(target);
        }
        // The parent asks for the preferred size before it gives the container a new width, so
        // a change in the number of lines is only seen here; the parent must ask again.
        Integer reported = reportedHeights.get(target);
        int height = computeSize(target, true).height;
        if (reported != null && reported != height) {
            reportedHeights.put(target, height);
            javax.swing.SwingUtilities.invokeLater(target::revalidate);
        }
    }

    /** Rows from the left edge, components at the top of their row, gaps only between them. */
    private void layoutBetweenOnly(Container target) {
        synchronized (target.getTreeLock()) {
            Insets insets = target.getInsets();
            int maxWidth = target.getWidth() - insets.left - insets.right;
            int x = 0;
            int y = insets.top;
            int rowHeight = 0;
            for (Component c : target.getComponents()) {
                if (!c.isVisible()) {
                    continue;
                }
                Dimension d = c.getPreferredSize();
                if (x > 0 && x + getHgap() + d.width > maxWidth) {
                    y += rowHeight + getVgap();
                    x = 0;
                    rowHeight = 0;
                }
                if (x > 0) {
                    x += getHgap();
                }
                c.setBounds(insets.left + x, y, d.width, d.height);
                x += d.width;
                rowHeight = Math.max(rowHeight, d.height);
            }
        }
    }

    @Override
    public Dimension minimumLayoutSize(Container target) {
        Dimension size = computeSize(target, false);
        if (!shrinksToWidestComponent) {
            return size;
        }
        // Rows wrap only once the container is narrower, so a minimum of the row it fills now
        // would stop a panel divider from ever narrowing it.
        synchronized (target.getTreeLock()) {
            int widest = 0;
            for (Component c : target.getComponents()) {
                if (c.isVisible()) {
                    widest = Math.max(widest, c.getMinimumSize().width);
                }
            }
            Insets insets = target.getInsets();
            size.width = widest + insets.left + insets.right + (gapsBetweenOnly ? 0 : getHgap() * 2);
        }
        return size;
    }

    private Dimension computeSize(Container target, boolean preferred) {
        synchronized (target.getTreeLock()) {
            int targetWidth = target.getWidth();
            if (targetWidth == 0) {
                targetWidth = Integer.MAX_VALUE;
            }

            Insets insets = target.getInsets();
            int hgap = getHgap();
            int vgap = getVgap();
            // the room FlowLayout fills before it wraps
            int maxWidth = targetWidth - insets.left - insets.right - (gapsBetweenOnly ? 0 : hgap * 2);

            int rowWidth = 0;
            int rowHeight = 0;
            int totalHeight = 0;
            int totalWidth = 0;

            for (int i = 0; i < target.getComponentCount(); i++) {
                Component c = target.getComponent(i);
                if (!c.isVisible()) continue;

                Dimension d = preferred ? c.getPreferredSize() : c.getMinimumSize();

                if (rowWidth > 0 && rowWidth + hgap + d.width > maxWidth) {
                    totalHeight += rowHeight + vgap;
                    totalWidth = Math.max(totalWidth, rowWidth);
                    rowWidth = 0;
                    rowHeight = 0;
                }

                if (rowWidth > 0) {
                    rowWidth += hgap;
                }
                rowWidth += d.width;
                rowHeight = Math.max(rowHeight, d.height);
            }

            totalHeight += rowHeight;
            totalWidth = Math.max(totalWidth, rowWidth);

            // FlowLayout lays the rows out with hgap / vgap on every side, not only between components
            int outer = gapsBetweenOnly ? 0 : 1;
            return new Dimension(
                totalWidth + insets.left + insets.right + hgap * 2 * outer,
                totalHeight + insets.top + insets.bottom + vgap * 2 * outer
            );
        }
    }
}
