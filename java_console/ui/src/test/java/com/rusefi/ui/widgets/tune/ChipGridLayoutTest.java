package com.rusefi.ui.widgets.tune;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;

import static org.junit.jupiter.api.Assertions.*;

class ChipGridLayoutTest {
    private static final int CELL = 100;
    private static final int GAP = 6;

    private static JPanel strip(int width, int... chipWidths) {
        JPanel panel = new JPanel(new ChipGridLayout(CELL, GAP, 4));
        for (int w : chipWidths) {
            JLabel chip = new JLabel("x");
            chip.setPreferredSize(new Dimension(w, 20));
            panel.add(chip);
        }
        panel.setSize(width, 200);
        panel.doLayout();
        return panel;
    }

    private static Rectangle bounds(JPanel panel, int index) {
        return panel.getComponent(index).getBounds();
    }

    @Test
    void cellsLineUpFromRowToRowAndFillTheWidth() {
        // 3 cells of 100 + 2 gaps = 312 fit in 330; they stretch to fill it
        JPanel panel = strip(330, 60, 90, 40, 70, 100, 30);
        for (int i = 0; i < 3; i++) {
            assertEquals(bounds(panel, i).x, bounds(panel, i + 3).x, "column " + i + " lines up");
            assertEquals(bounds(panel, i).width, bounds(panel, i + 3).width, "same cell width");
        }
        assertEquals(0, bounds(panel, 0).x);
        Rectangle last = bounds(panel, 2);
        assertEquals(330, last.x + last.width, "the row reaches the right edge");
        assertEquals(bounds(panel, 0).y + 20 + 4, bounds(panel, 3).y, "second row below the first");
    }

    @Test
    void longChipTakesWholeExtraCells() {
        // 4 columns in 450: (450 + 6) / 106 = 4
        JPanel panel = strip(450, 60, 150, 60, 60);
        Rectangle wide = bounds(panel, 1);
        Rectangle after = bounds(panel, 2);
        assertEquals(2 * bounds(panel, 0).width + GAP, wide.width, 1, "two cells and the gap between");
        assertEquals(wide.x + wide.width + GAP, after.x, "the next chip starts on the following cell");
        assertNotEquals(bounds(panel, 0).y, bounds(panel, 3).y, "the fourth chip no longer fits the row");
        assertEquals(bounds(panel, 0).x, bounds(panel, 3).x, "and starts the next row in the first column");
    }

    @Test
    void narrowStripGivesEachChipAFullWidthRow() {
        JPanel panel = strip(180, 60, 90, 150);
        for (int i = 0; i < 3; i++) {
            assertEquals(0, bounds(panel, i).x);
            assertEquals(180, bounds(panel, i).width, "chip " + i + " fills the width");
        }
        assertTrue(bounds(panel, 1).y > bounds(panel, 0).y && bounds(panel, 2).y > bounds(panel, 1).y);
        assertEquals(3 * 20 + 2 * 4, panel.getPreferredSize().height);
    }

    @Test
    void hiddenChipTakesNoCell() {
        JPanel panel = strip(450, 60, 60, 60);
        panel.getComponent(1).setVisible(false);
        panel.doLayout();
        assertEquals(bounds(panel, 0).x + bounds(panel, 0).width + GAP, bounds(panel, 2).x);
    }

    @Test
    void unsizedStripIsMeasuredAsOneRow() {
        JPanel panel = strip(0, 60, 150, 60);
        // cells keep their own width: 1 + 2 + 1 cells and three gaps between them
        assertEquals(4 * CELL + 3 * GAP, panel.getPreferredSize().width);
        assertEquals(20, panel.getPreferredSize().height);
    }

    @Test
    void wrapBreaksAtSpacesAndSplitsAWordLongerThanTheLine() {
        FontMetrics metrics = new JLabel().getFontMetrics(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
        int width = metrics.stringWidth("Fuel cut: max");
        assertEquals(java.util.Arrays.asList("Fuel cut: max", "injector duty"),
            TuningStyle.Chip.wrap("Fuel cut: max injector duty", metrics, width));
        for (String line : TuningStyle.Chip.wrap("Supercalifragilistic", metrics, metrics.stringWidth("Super"))) {
            assertTrue(metrics.stringWidth(line) <= metrics.stringWidth("Super"), line);
        }
    }
}
