package com.rusefi.ui;

import javax.swing.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.util.function.Consumer;

/**
 * [tag:menu_side_width] A settings menu beside a work area in a split pane, on the left or the right. The
 * menu keeps the width the user dragged it to when it changes sides, and a wider window grows the work
 * area, never the menu. Used by the Tuning and Gauges tabs.
 */
final class SideMenuSplit {
    private final JSplitPane splitPane;
    private final JComponent menu;
    private final JComponent work;
    /** Told whether the menu is now left of the work area, e.g. to move its separator line. */
    private final Consumer<Boolean> onSideChanged;
    private ViewSettings.Edge side = ViewSettings.Edge.LEFT;
    private int menuWidth;
    /** Set while the divider is moved by code rather than by the user. */
    private boolean placing;
    /** The menu changed sides before the split pane had a width; place the divider once it has one. */
    private boolean widthPending;

    SideMenuSplit(JComponent menu, JComponent work, int menuWidth, Consumer<Boolean> onSideChanged) {
        this.menu = menu;
        this.work = work;
        this.menuWidth = menuWidth;
        this.onSideChanged = onSideChanged;
        splitPane = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, menu, work);
        splitPane.setDividerLocation(menuWidth);
        splitPane.setResizeWeight(0);
        splitPane.addPropertyChangeListener(JSplitPane.DIVIDER_LOCATION_PROPERTY, e -> rememberWidth());
        splitPane.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                if (widthPending) {
                    applyWidth();
                }
            }
        });
    }

    JSplitPane getSplitPane() {
        return splitPane;
    }

    ViewSettings.Edge getSide() {
        return side;
    }

    /** Puts the menu on {@code side} ({@link ViewSettings.Edge#LEFT} or RIGHT), as wide as it was. */
    void setSide(ViewSettings.Edge newSide) {
        if (newSide == side) {
            return;
        }
        side = newSide;
        boolean onLeft = side == ViewSettings.Edge.LEFT;
        placing = true;
        try {
            splitPane.setLeftComponent(null);
            splitPane.setRightComponent(null);
            splitPane.setLeftComponent(onLeft ? menu : work);
            splitPane.setRightComponent(onLeft ? work : menu);
            splitPane.setResizeWeight(onLeft ? 0 : 1);
        } finally {
            placing = false;
        }
        onSideChanged.accept(onLeft);
        applyWidth();
        splitPane.revalidate();
        splitPane.repaint();
    }

    /** Puts the menu and the work area back in the split pane after something else held them. */
    void refill() {
        boolean onLeft = side == ViewSettings.Edge.LEFT;
        placing = true;
        try {
            splitPane.setLeftComponent(onLeft ? menu : work);
            splitPane.setRightComponent(onLeft ? work : menu);
        } finally {
            placing = false;
        }
        applyWidth();
        splitPane.revalidate();
    }

    int getMenuWidth() {
        return menuWidth;
    }

    private void applyWidth() {
        if (side == ViewSettings.Edge.LEFT) {
            widthPending = false;
            setDividerByCode(menuWidth);
            return;
        }
        int width = splitPane.getWidth();
        widthPending = width <= 0;
        if (!widthPending) {
            setDividerByCode(Math.max(0, width - splitPane.getDividerSize() - menuWidth));
        }
    }

    private void setDividerByCode(int location) {
        placing = true;
        try {
            splitPane.setDividerLocation(location);
        } finally {
            placing = false;
        }
    }

    /** Notes the menu width after the user drags the divider. */
    private void rememberWidth() {
        if (placing || widthPending) {
            return;
        }
        int location = splitPane.getDividerLocation();
        if (side == ViewSettings.Edge.LEFT) {
            menuWidth = location;
        } else if (splitPane.getWidth() > 0) {
            menuWidth = splitPane.getWidth() - splitPane.getDividerSize() - location;
        }
    }
}
