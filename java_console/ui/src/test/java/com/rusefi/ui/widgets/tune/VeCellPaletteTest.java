package com.rusefi.ui.widgets.tune;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.Color;
import java.io.InputStream;
import java.util.Properties;

import static com.rusefi.ui.widgets.tune.VeTableCells.View.*;
import static org.junit.jupiter.api.Assertions.*;

/** Checks the error and change colour scales, neutral band and disabled controls across themes. */
class VeCellPaletteTest {
    @Test
    void changesAndErrorsShareTheScaleButInBandErrorsStayNeutral() {
        Color middle = CalibrationColorPalette.middle();
        assertEquals(middle, VeCellPalette.colour(ERROR, 2, 0, 0, true));
        assertEquals(middle, VeCellPalette.colour(CHANGE, Double.NaN, 0, 0));
        assertEquals(VeCellPalette.richer(), VeCellPalette.colour(CHANGE, 20, 0, 0));
        assertEquals(VeCellPalette.leaner(), VeCellPalette.colour(ERROR, -10, 0, 0));
        assertEquals(VeCellPalette.dataColour(), VeCellPalette.colour(DATA, 5, 0, 0));
        assertEquals(VeCellPalette.colour(ERROR, 3, 0, 0), VeCellPalette.toDoColour(VeCellNeed.Look.STILL_OFF, 3));
        assertEquals(middle, VeCellPalette.toDoColour(VeCellNeed.Look.NO_DATA, 0));
        assertNotEquals(middle, VeCellPalette.toDoColour(VeCellNeed.Look.DONE, 0));
    }

    @Test
    void bothThemesSupplyTheCellColorsAndDisabledActionStyles() throws Exception {
        for (String theme : new String[]{"FlatLightLaf", "FlatDarkLaf"}) {
            Properties keys = new Properties();
            try (InputStream in = getClass().getResourceAsStream("/com/rusefi/ui/theme/" + theme + ".properties")) {
                assertNotNull(in);
                keys.load(in);
            }
            assertTrue(keys.getProperty("[style]Button.veAction").contains("disabledText"));
            assertTrue(keys.getProperty("[style]ToggleButton.veSegment").contains("disabledText"));
            String key = "Console.VeAutotune.richer";
            Color rich = Color.decode(keys.getProperty(key));
            assertNotEquals(rich, Color.decode(keys.getProperty("Console.VeAutotune.leaner")));
            assertNotEquals(Color.decode(keys.getProperty("Console.VeAutotune.done")),
                Color.decode(keys.getProperty("Console.VeAutotune.data")));
            Object old = UIManager.put(key, rich);
            try {
                assertEquals(rich, VeCellPalette.richer());
            } finally {
                UIManager.put(key, old);
            }
        }
    }
}
