package com.rusefi.ui.widgets;

import javax.swing.*;
import javax.swing.plaf.basic.BasicHTML;
import java.awt.*;
import java.awt.image.BufferedImage;

/**
 * Widths that keep a button's whole label readable, never shortened to "...".
 * <p>
 * Swing measures a button's preferred width without the display scale, but on a scaled Windows
 * display (125%, 150%, ...) the label is painted in device pixels, where the glyphs can come out a
 * few pixels wider. A button sized to its preferred width then paints "Open Quick Ass...". These
 * widths add the difference measured at the display scale.
 */
public final class FullTextWidth {
    private static final Object[] TEXT_ANTIALIAS = {
        RenderingHints.VALUE_TEXT_ANTIALIAS_ON,
        RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB,
    };

    private FullTextWidth() {
    }

    /** The preferred width, widened so the label also fits when painted at the component's display scale. */
    public static int preferredWidth(Component c) {
        return preferredWidth(c, displayScale(c));
    }

    static int preferredWidth(Component c, double scale) {
        int width = c.getPreferredSize().width;
        if (!(c instanceof AbstractButton)) {
            return width;
        }
        AbstractButton button = (AbstractButton) c;
        String text = button.getText();
        if (text == null || text.isEmpty() || BasicHTML.isHTMLString(text)) {
            return width;
        }
        Font font = button.getFont();
        int measured = button.getFontMetrics(font).stringWidth(text);
        int painted = Math.max(paintedWidth(font, text, 1), paintedWidth(font, text, scale));
        return width + Math.max(0, painted - measured);
    }

    /** Width of {@code text} as painted at {@code scale}, in unscaled pixels; the widest of the text antialiasing modes. */
    static int paintedWidth(Font font, String text, double scale) {
        BufferedImage image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        int widest = 0;
        for (Object antialias : TEXT_ANTIALIAS) {
            Graphics2D g = image.createGraphics();
            try {
                g.scale(scale, scale);
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, antialias);
                widest = Math.max(widest, g.getFontMetrics(font).stringWidth(text));
            } finally {
                g.dispose();
            }
        }
        return widest;
    }

    private static double displayScale(Component c) {
        GraphicsConfiguration gc = c.getGraphicsConfiguration();
        return gc == null ? 1 : gc.getDefaultTransform().getScaleX();
    }
}
