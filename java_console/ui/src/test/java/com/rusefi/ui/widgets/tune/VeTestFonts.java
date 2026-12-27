package com.rusefi.ui.widgets.tune;

import javax.swing.*;
import java.awt.*;
import java.util.Arrays;

/**
 * Which font a test runs in, by how wide the product measures it and not by its name. In the two fonts the tests meet
 * on Windows a check asks for exactly what the layout was made for; it may ask for less only in a font that needs it.
 */
final class VeTestFonts {
    /**
     * The longest problem in bold, as a multiple of the size ({@link VeStatusStrip#problemWidth}): Segoe UI, the
     * console's font, 26.154; Arial, Java's own font on Windows, 26.505. Georgia, 28.526, is the next that needs more.
     */
    private static final double WIDEST_ON_WINDOWS = 26.55;
    private static final double CONSOLE = 26.1;

    private VeTestFonts() {
    }

    static boolean installed(String family) {
        return Arrays.asList(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames())
            .contains(family);
    }

    /** No wider than the fonts of Windows: nothing may ask for less room, more lines or scrolling. */
    static boolean noWiderThanOnWindows(Font font) {
        return VeStatusStrip.problemWidth(font) <= WIDEST_ON_WINDOWS;
    }

    /** Narrower than the console's font on Windows: there may be room to spare where that font has none. */
    static boolean narrowerThanOnWindows(Font font) {
        return VeStatusStrip.problemWidth(font) < CONSOLE;
    }

    /** Runs the check in the console's light look and its own font, whatever look or font an earlier test left. */
    static void inTheConsole(Runnable check) throws Exception {
        VeCellGridLookTest.withTheme(false, () -> {
            for (String font : new String[]{"Label.font", "Table.font", "TableHeader.font"}) {
                UIManager.put(font, null);
            }
            check.run();
        });
    }
}
