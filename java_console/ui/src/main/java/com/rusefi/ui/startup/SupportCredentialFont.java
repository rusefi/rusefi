package com.rusefi.ui.startup;

import javax.swing.JTextField;
import java.awt.Font;
import java.awt.FontFormatException;
import java.io.IOException;
import java.io.InputStream;

/** Uses the same slashed zero on both sides of a support session. */
public final class SupportCredentialFont {
    private static final Font FONT = loadFont();

    private SupportCredentialFont() {
    }

    public static void applyTo(JTextField field) {
        field.setFont(FONT.deriveFont(field.getFont().getSize2D() + 2f));
    }

    private static Font loadFont() {
        try (InputStream font = SupportCredentialFont.class.getResourceAsStream("/fonts/NotoSansMono-Regular.ttf")) {
            if (font != null) {
                return Font.createFont(Font.TRUETYPE_FONT, font);
            }
        } catch (FontFormatException | IOException ignored) {
            // Pairing still works if the font resource is unavailable.
        }
        return new Font(Font.MONOSPACED, Font.PLAIN, 12);
    }
}
