package com.rusefi.ui.widgets.tune;

import com.rusefi.ui.laf.GradientTitleBorder;

import javax.swing.JComponent;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.util.Arrays;

/**
 * [tag:panel_gap] The even space between two Tuning panels, side by side or one above the other.
 * Titled panels already keep a few pixels above and below their outline, so a gap between stacked
 * ones is that much smaller: the outlines end up {@link #SIZE} apart either way. A gap next to a
 * hidden panel takes no room, so a panel hidden by its setting leaves no double gap behind.
 * A {@link PanelDivider} is a gap the user can drag.
 */
class PanelGap extends JComponent {
    /** Between the outlines of two panels. */
    static final int SIZE = 12;

    /** True between panels side by side, false between panels one above the other. */
    final boolean betweenColumns;

    PanelGap(boolean betweenColumns) {
        this.betweenColumns = betweenColumns;
        setAlignmentX(Component.LEFT_ALIGNMENT);
    }

    boolean isBetweenColumns() {
        return betweenColumns;
    }

    /** A shown panel on both sides, with no other gap or divider closer before it. */
    boolean isActive() {
        Container parent = getParent();
        if (parent == null || neighbour(1) == null) {
            return false;
        }
        Component[] children = parent.getComponents();
        for (int i = Arrays.asList(children).indexOf(this) - 1; i >= 0; i--) {
            if (children[i] instanceof PanelGap) {
                return false;
            }
            if (children[i].isVisible()) {
                return true;
            }
        }
        return false;
    }

    /** The nearest shown panel on one side, past hidden panels and other gaps. */
    Component neighbour(int direction) {
        Container parent = getParent();
        if (parent == null) {
            return null;
        }
        Component[] children = parent.getComponents();
        int index = Arrays.asList(children).indexOf(this);
        for (int i = index + direction; i >= 0 && i < children.length; i += direction) {
            if (children[i].isVisible() && !(children[i] instanceof PanelGap)) {
                return children[i];
            }
        }
        return null;
    }

    /** Room along the row or column while active. */
    int thickness() {
        if (betweenColumns) {
            return SIZE;
        }
        return Math.max(0, SIZE - outlineMargin(neighbour(-1)) - outlineMargin(neighbour(1)));
    }

    /** Space a titled panel keeps above and below its outline. */
    static int outlineMargin(Component panel) {
        return panel instanceof JComponent && ((JComponent) panel).getBorder() instanceof GradientTitleBorder
            ? GradientTitleBorder.VERTICAL_MARGIN : 0;
    }

    @Override
    public Dimension getPreferredSize() {
        int thickness = isActive() ? thickness() : 0;
        return betweenColumns ? new Dimension(thickness, 0) : new Dimension(0, thickness);
    }

    @Override
    public Dimension getMinimumSize() {
        return getPreferredSize();
    }

    @Override
    public Dimension getMaximumSize() {
        int thickness = isActive() ? thickness() : 0;
        return betweenColumns ? new Dimension(thickness, Integer.MAX_VALUE) : new Dimension(Integer.MAX_VALUE, thickness);
    }
}
