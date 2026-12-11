package com.rusefi.ui;

import javax.swing.*;
import java.awt.*;

/**
 * Andrey Belomutskiy, (c) 2013-2020
 * 2/9/2016
 */
public class GaugesGrid {
    /**
     * Space between neighbouring gauges; dials scale to the smaller cell side, so without it
     * the rows touch each other on wide windows.
     */
    static final int GAP = 16;
    /**
     * Space between the outer gauges and the bars above and below (and the side rail).
     */
    static final int MARGIN = 12;
    /**
     * Border of the gauge area; each gauge adds {@code GAP / 2} of its own on every side.
     * The free layout uses the same border and padding.
     */
    static final int BORDER = MARGIN - GAP / 2;

    public final JPanel panel;

    public GaugesGrid(int rows, int cols) {
        panel = new JPanel(createLayout(rows, cols));
        panel.setBorder(BorderFactory.createEmptyBorder(BORDER, BORDER, BORDER, BORDER));
    }

    public void setLayout(int rows, int columns) {
        panel.setLayout(createLayout(rows, columns));
        panel.removeAll();
    }

    private static GridLayout createLayout(int rows, int columns) {
        return new GridLayout(rows, columns, GAP, GAP) {
            @Override
            public void layoutContainer(Container parent) {
                // [tag:gauge_area_placement] Same pixel maths as the free layout: GridLayout's own
                // rounding differs by a pixel or two, which shows when switching to Free.
                Insets insets = parent.getInsets();
                int width = parent.getWidth() - insets.left - insets.right;
                int height = parent.getHeight() - insets.top - insets.bottom;
                Component[] children = parent.getComponents();
                for (int i = 0; i < children.length && i < rows * columns; i++) {
                    FreeGaugeLayout.place(children[i], insets, width, height,
                        GaugeLayout.gridCell(i, rows, columns), GAP / 2);
                }
            }
        };
    }
}
