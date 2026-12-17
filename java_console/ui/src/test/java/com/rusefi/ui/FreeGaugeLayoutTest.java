package com.rusefi.ui;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Rectangle2D;

import static org.junit.jupiter.api.Assertions.*;

class FreeGaugeLayoutTest {
    @Test
    void placesChildrenByFractionAndScalesWithTheContainer() {
        JPanel panel = new JPanel(new FreeGaugeLayout());
        JLabel left = new JLabel("left");
        JLabel right = new JLabel("right");
        panel.add(left, new Rectangle2D.Double(0, 0, 1.0 / 3, 1));
        panel.add(right, new Rectangle2D.Double(1.0 / 3, 0.5, 2.0 / 3, 0.5));

        panel.setSize(300, 200);
        panel.doLayout();
        assertEquals(new Rectangle(0, 0, 100, 200), left.getBounds());
        assertEquals(new Rectangle(100, 100, 200, 100), right.getBounds());

        panel.setSize(1000, 400);
        panel.doLayout();
        assertEquals(new Rectangle(0, 0, 333, 400), left.getBounds());
        assertEquals(new Rectangle(333, 200, 667, 200), right.getBounds(), "Touching gauges keep touching");
    }

    @Test
    void padsGaugesButNotFillChildren() {
        JPanel panel = new JPanel(new FreeGaugeLayout(8));
        JLabel left = new JLabel("left");
        JLabel right = new JLabel("right");
        JLabel overlay = new JLabel("overlay");
        panel.add(overlay, FreeGaugeLayout.FILL);
        panel.add(left, new Rectangle2D.Double(0, 0, 0.5, 1));
        panel.add(right, new Rectangle2D.Double(0.5, 0, 0.5, 1));

        panel.setSize(400, 200);
        panel.doLayout();
        assertEquals(new Rectangle(8, 8, 184, 184), left.getBounds());
        assertEquals(new Rectangle(208, 8, 184, 184), right.getBounds(), "Touching gauges are 16 px apart");
        assertEquals(new Rectangle(0, 0, 400, 200), overlay.getBounds());
    }

    @Test
    void aGridCopiedToFreeLayoutStaysOnTheSamePixels() {
        int rows = 3;
        int columns = 4;
        GaugesGrid grid = new GaugesGrid(rows, columns);
        JPanel free = new JPanel(new FreeGaugeLayout(GaugesGrid.GAP / 2));
        int border = GaugesGrid.BORDER;
        free.setBorder(BorderFactory.createEmptyBorder(border, border, border, border));
        for (int i = 0; i < rows * columns; i++) {
            grid.panel.add(new JLabel());
            free.add(new JLabel(), GaugeLayout.gridCell(i, rows, columns));
        }
        for (Dimension size : new Dimension[]{new Dimension(1003, 617), new Dimension(797, 451)}) {
            grid.panel.setSize(size);
            grid.panel.doLayout();
            free.setSize(size);
            free.doLayout();
            for (int i = 0; i < rows * columns; i++) {
                assertEquals(grid.panel.getComponent(i).getBounds(), free.getComponent(i).getBounds(),
                    "Gauge " + i + " at " + size);
            }
        }
    }

    @Test
    void rejectsChildrenWithoutFractionalBounds() {
        JPanel panel = new JPanel(new FreeGaugeLayout());
        assertThrows(IllegalArgumentException.class, () -> panel.add(new JLabel()));
    }
}
