package com.rusefi.ui.widgets;

import javax.swing.*;
import java.awt.*;

/**
 * A bar along a window edge that holds dockable strips: one under the other at the top or bottom, side by
 * side (each in a {@link SideStripHolder}) at the left or right. While none of its strips is shown (all
 * hidden, or none docked here) it takes no room and draws neither background nor border, so an empty
 * bar leaves no stray line.
 */
public class StripBar extends JPanel {
    /** A bar for the top or bottom edge. */
    public StripBar() {
        this(BoxLayout.Y_AXIS);
    }

    /** @param axis {@link BoxLayout#Y_AXIS} for the top or bottom edge, {@link BoxLayout#X_AXIS} for a side */
    public StripBar(int axis) {
        setLayout(new BoxLayout(this, axis));
        setOpaque(false);
    }

    /** Replaces the strips, in order from the top, or from the left for a side bar. */
    public void setStrips(JComponent... strips) {
        removeAll();
        for (JComponent strip : strips) {
            add(strip);
        }
        revalidate();
        repaint();
    }

    public boolean hasShownStrip() {
        for (Component strip : getComponents()) {
            boolean shown = strip instanceof SideStripHolder ? ((SideStripHolder) strip).isStripShown() : strip.isVisible();
            if (shown) {
                return true;
            }
        }
        return false;
    }

    @Override
    public Dimension getPreferredSize() {
        return hasShownStrip() ? super.getPreferredSize() : new Dimension(0, 0);
    }

    @Override
    public Dimension getMinimumSize() {
        return hasShownStrip() ? super.getMinimumSize() : new Dimension(0, 0);
    }

    @Override
    protected void paintComponent(Graphics g) {
        if (hasShownStrip()) {
            super.paintComponent(g);
        }
    }

    @Override
    protected void paintBorder(Graphics g) {
        if (hasShownStrip()) {
            super.paintBorder(g);
        }
    }
}
