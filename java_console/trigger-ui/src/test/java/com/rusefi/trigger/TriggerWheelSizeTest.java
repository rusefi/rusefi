package com.rusefi.trigger;

import org.junit.jupiter.api.Test;

import java.awt.*;
import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.*;

/** The trigger wheel and its "TDC" label inside the panel that shows them. */
class TriggerWheelSizeTest {
    /** A wheel on top of the Primary Trigger panel: wide and 180 px tall, TDC at the top. */
    @Test
    void tdcLabelAtTheTopOfAWideShortWheel() {
        Graphics2D g = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB).createGraphics();
        FontMetrics metrics = g.getFontMetrics();
        int width = 600;
        int height = 180;
        int radius = TriggerImage.wheelDiameter(width, height, metrics, true) / 2;
        // "TDC" is written with its baseline on the wheel's edge, so it rises above the wheel
        int labelTop = height / 2 - radius - metrics.getAscent();
        assertTrue(labelTop >= 0, "the whole label is inside the panel: " + labelTop);
        assertTrue(radius > height / 3, "the wheel still takes most of the height: " + radius);
        g.dispose();
    }

    /** A narrow, tall wheel with TDC at its right: the label runs right of the wheel. */
    @Test
    void tdcLabelAtTheRightOfANarrowWheel() {
        Graphics2D g = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB).createGraphics();
        FontMetrics metrics = g.getFontMetrics();
        int width = 200;
        int height = 400;
        int radius = TriggerImage.wheelDiameter(width, height, metrics, true) / 2;
        int labelRight = width / 2 + radius + width / 60 * 2 + metrics.stringWidth("TDC");
        assertTrue(labelRight <= width, "the whole label is inside the panel: " + labelRight);
        g.dispose();
    }

    @Test
    void withoutTdcTheWheelKeepsItsSize() {
        Graphics2D g = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB).createGraphics();
        assertEquals(200 - 2 * 8, TriggerImage.wheelDiameter(400, 200, g.getFontMetrics(), false));
        g.dispose();
    }
}
