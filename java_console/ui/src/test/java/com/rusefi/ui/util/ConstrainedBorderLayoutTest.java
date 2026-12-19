package com.rusefi.ui.util;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Tuning pages declared {@code border} with only West and East panels (ETB, sensors, Outputs and many more)
 * fill the window width. TunerStudio sizes each dialog window to its content, so East sits beside West there.
 */
class ConstrainedBorderLayoutTest {
    private static final int GAP = 10;
    private static final int WIDTH = 1200;

    private static JPanel column(int preferredWidth) {
        JPanel panel = new JPanel();
        panel.setPreferredSize(new Dimension(preferredWidth, 300));
        return panel;
    }

    private static JPanel page(JPanel west, JPanel center, JPanel east) {
        JPanel page = new JPanel(new ConstrainedBorderLayout(GAP, GAP / 2));
        page.add(west, BorderLayout.WEST);
        if (center != null) {
            page.add(center, BorderLayout.CENTER);
        }
        page.add(east, BorderLayout.EAST);
        page.setSize(WIDTH, 400);
        page.doLayout();
        return page;
    }

    @Test
    void westAndEastWithoutCenter() {
        JPanel west = column(200);
        JPanel east = column(300);
        page(west, null, east);

        assertEquals(0, west.getX());
        assertEquals(200, west.getWidth());
        assertEquals(300, east.getWidth());
        assertEquals(200 + GAP, east.getX(), "East follows West; the spare width stays on the right");
    }

    @Test
    void loneEastPanel() {
        // Script Settings: "panel = scriptSetting, East" is the page's only panel
        JPanel page = new JPanel(new ConstrainedBorderLayout(GAP, GAP / 2));
        JPanel east = column(300);
        page.add(east, BorderLayout.EAST);
        page.setSize(WIDTH, 400);
        page.doLayout();

        assertEquals(300, east.getWidth());
        // current (bad) behavior: the only panel is pinned to the right edge
        assertEquals(WIDTH - 300, east.getX());
    }

    @Test
    void centerStillTakesTheSpaceBetween() {
        JPanel west = column(200);
        JPanel center = column(100);
        JPanel east = column(300);
        page(west, center, east);

        assertEquals(0, west.getX());
        assertEquals(200 + GAP, center.getX());
        assertEquals(WIDTH - 300 - 200 - 2 * GAP, center.getWidth());
        assertEquals(WIDTH - 300, east.getX());
    }
}
