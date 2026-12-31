package com.rusefi.ui.widgets.tune;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Area;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Checks that legend symbols stay distinct and cell outlines leave status marks visible. */
class VeCellMarksTest {
    private static String pixels(Icon icon) {
        int w = icon.getIconWidth();
        int h = icon.getIconHeight();
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try {
            icon.paintIcon(new JLabel(), g, 0, 0);
        } finally {
            g.dispose();
        }
        int[] data = image.getRGB(0, 0, w, h, null, 0, w);
        assertTrue(Arrays.stream(data).anyMatch(pixel -> pixel != 0));
        return Arrays.toString(data);
    }

    @Test
    void legendSymbolsAreVisibleAndDistinctWithinEachView() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Set<String> images = new HashSet<>();
            images.add(pixels(VeCellMarks.changedIcon()));
            for (VeTableCells.Mark mark : VeTableCells.Mark.values()) {
                assertTrue(images.add(pixels(VeCellMarks.icon(mark))), mark.label);
            }
            images.clear();
            for (VeCellNeed.Look look : VeCellNeed.Look.values()) {
                assertTrue(images.add(pixels(VeCellMarks.icon(look))), look.label);
            }
        });
    }

    @Test
    void outlinesLeaveTheBadgeAndStatusShapeClear() {
        Area area = new Area(new Rectangle(80, 40));
        int marks = (1 << VeTableCells.Mark.TOUCHED.ordinal()) | (1 << VeTableCells.Mark.LOCKED.ordinal());
        VeCellMarks.cutOut(area, marks, false, 80, 40, new VeCellMarks.Ink(24, 16, 56), 1);
        assertFalse(area.contains(1, 1));
        assertFalse(area.contains(79, 1));
        assertTrue(area.contains(40, 20));
    }
}
