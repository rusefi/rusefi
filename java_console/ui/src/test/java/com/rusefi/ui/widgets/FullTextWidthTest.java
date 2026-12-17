package com.rusefi.ui.widgets;

import com.rusefi.ui.basic.UiHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FullTextWidthTest {
    private static final double[] DISPLAY_SCALES = {1, 1.25, 1.5, 1.75, 2, 2.25, 2.5};

    private LookAndFeel previous;
    private boolean previousFrameDecorated;
    private boolean previousDialogDecorated;

    @BeforeEach
    void rememberTheme() {
        previous = UIManager.getLookAndFeel();
        previousFrameDecorated = JFrame.isDefaultLookAndFeelDecorated();
        previousDialogDecorated = JDialog.isDefaultLookAndFeelDecorated();
    }

    /** Puts back the look this test found, or later tests in the JVM run with the console theme. */
    @AfterEach
    void restoreTheme() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            UiHelper.unregisterThemeForUnitTest();
            JFrame.setDefaultLookAndFeelDecorated(previousFrameDecorated);
            JDialog.setDefaultLookAndFeelDecorated(previousDialogDecorated);
            try {
                UIManager.setLookAndFeel(previous);
            } catch (UnsupportedLookAndFeelException e) {
                throw new AssertionError(e);
            }
        });
    }

    @Test
    void labelsAreNeverShortenedAtAnyDisplayScale() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (boolean dark : new boolean[]{false, true}) {
                UiHelper.configureLaf(dark);
                for (String text : new String[]{"Open Quick Assist", "Open Device Manager", "Install Drivers"}) {
                    JButton button = new JButton(text);
                    button.setMargin(new Insets(2, 14, 2, 14));
                    for (double scale : DISPLAY_SCALES) {
                        button.setSize(FullTextWidth.preferredWidth(button, scale), button.getPreferredSize().height);
                        for (Object antialias : new Object[]{RenderingHints.VALUE_TEXT_ANTIALIAS_ON,
                            RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB}) {
                            assertEquals(text, paintedLabel(button, scale, antialias),
                                "dark=" + dark + " scale=" + scale + " antialias=" + antialias);
                        }
                    }
                }
            }
        });
    }

    /** The label a button of its current size paints at {@code scale}, with "..." when it does not fit. */
    private static String paintedLabel(AbstractButton b, double scale, Object antialias) {
        Graphics2D g = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics();
        try {
            g.scale(scale, scale);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, antialias);
            Insets i = b.getInsets();
            Rectangle view = new Rectangle(i.left, i.top, b.getWidth() - i.left - i.right, b.getHeight() - i.top - i.bottom);
            return SwingUtilities.layoutCompoundLabel(b, g.getFontMetrics(b.getFont()), b.getText(), null,
                b.getVerticalAlignment(), b.getHorizontalAlignment(), b.getVerticalTextPosition(),
                b.getHorizontalTextPosition(), view, new Rectangle(), new Rectangle(), 0);
        } finally {
            g.dispose();
        }
    }
}
