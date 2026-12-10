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

    public final JPanel panel;

    public GaugesGrid(int rows, int cols) {
        panel = new JPanel(createLayout(rows, cols));
        panel.setBorder(BorderFactory.createEmptyBorder(MARGIN, MARGIN, MARGIN, MARGIN));
    }

    public void setLayout(int rows, int columns) {
        panel.setLayout(createLayout(rows, columns));
        panel.removeAll();
    }

    private static GridLayout createLayout(int rows, int columns) {
        return new GridLayout(rows, columns, GAP, GAP);
    }
}
