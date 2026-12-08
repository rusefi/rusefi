package com.rusefi.ui.widgets.tune;

import javax.swing.BoxLayout;
import javax.swing.JComponent;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Insets;
import java.awt.LayoutManager;

/**
 * [tag:page_fills_window] Tables and curves take the height a tall Tuning window offers, while
 * settings keep their natural height. A table or curve is marked, then so is every container
 * between it and the page that passes spare height on to it; a {@link Column} gives its spare
 * height to marked children only. A page fills the window only when such a chain reaches it.
 */
final class FillHeight {
    static final String PROPERTY = "rusefi.fillsHeight";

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
        if (layout instanceof Column) {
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
                int preferred = 0;
                int growers = 0;
                for (Component child : target.getComponents()) {
                    if (child.isVisible()) {
                        preferred += child.getPreferredSize().height;
                        if (grows(child)) {
                            growers++;
                        }
                    }
                }
                if (growers == 0 || available <= preferred) {
                    return;
                }
                int spare = available - preferred;
                int y = insets.top;
                for (Component child : target.getComponents()) {
                    if (!child.isVisible()) {
                        continue;
                    }
                    int height = child.getPreferredSize().height;
                    if (grows(child)) {
                        int share = spare / growers;
                        spare -= share;
                        growers--;
                        height += share;
                    }
                    // BoxLayout already placed it across: alignment and maximum width
                    child.setBounds(child.getX(), y, child.getWidth(), height);
                    y += height;
                }
            }
        }
    }
}
