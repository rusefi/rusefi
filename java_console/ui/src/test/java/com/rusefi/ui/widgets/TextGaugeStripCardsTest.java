package com.rusefi.ui.widgets;

import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import java.awt.Component;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** Cards are added to and removed from the Tuning gauge strip, and the strip remembers them. */
class TextGaugeStripCardsTest {
    private static UIContext context() {
        UIContext uiContext = new UIContext();
        uiContext.iniFileState.setIniFileModelForTest(mock(IniFileModel.class));
        return uiContext;
    }

    private static JMenuItem item(JPopupMenu menu, String text) {
        for (Component component : menu.getComponents()) {
            if (component instanceof JMenuItem && text.equals(((JMenuItem) component).getText())) {
                return (JMenuItem) component;
            }
        }
        return fail("no " + text + " item");
    }

    @Test
    void aStripWithoutSavedSlotsHasTheEightUsualCards() {
        Node config = new Node();
        TextGaugeStrip strip = new TextGaugeStrip(context(), config);
        try {
            assertEquals(TextGaugeStrip.DEFAULT_COUNT, strip.getGaugeCountForTests());
            assertEquals(List.of(0, 1, 2, 3, 4, 5, 6, 7), TextGaugeStrip.readSlots(config));
        } finally {
            strip.destroy();
        }
    }

    @Test
    void addedAndRemovedCardsAreRememberedWithTheirOwnSettings() {
        UIContext uiContext = context();
        Node config = new Node();
        TextGaugeStrip strip = new TextGaugeStrip(uiContext, config);
        try {
            strip.getGaugeForTests(2).setDisplay(TextGaugeDisplay.BAR);
            strip.getGaugeForTests(3).setDisplay(TextGaugeDisplay.CURVE);
            strip.add(1, "IATGauge");
            assertEquals(9, strip.getGaugeCountForTests());
            assertEquals("0,8,1,2,3,4,5,6,7", config.getProperty(TextGaugeStrip.SLOTS, null));

            // the card that was third is now fourth and keeps its display
            assertEquals(TextGaugeDisplay.BAR, strip.getGaugeForTests(3).getDisplay());
            strip.remove(3);
            assertEquals("0,8,1,3,4,5,6,7", config.getProperty(TextGaugeStrip.SLOTS, null));
            assertEquals(TextGaugeDisplay.CURVE, strip.getGaugeForTests(3).getDisplay());
        } finally {
            strip.destroy();
        }

        TextGaugeStrip restored = new TextGaugeStrip(uiContext, config);
        try {
            assertEquals(8, restored.getGaugeCountForTests());
            assertEquals("IATGauge", config.getChild("gauge_8").getProperty("channel", null));
            assertEquals(TextGaugeDisplay.CURVE, restored.getGaugeForTests(3).getDisplay());

            // the freed slot is reused without the removed card's settings
            restored.add(8, "OilPressGauge");
            assertEquals("0,8,1,3,4,5,6,7,2", config.getProperty(TextGaugeStrip.SLOTS, null));
            assertEquals(TextGaugeDisplay.COMBINED, restored.getGaugeForTests(8).getDisplay());
        } finally {
            restored.destroy();
        }
    }

    @Test
    void theStripKeepsOneToSixteenCards() {
        UIContext uiContext = context();
        Node config = new Node();
        TextGaugeStrip strip = new TextGaugeStrip(uiContext, config);
        try {
            for (int i = 0; i < 20; i++) {
                strip.add(0, "RPMGauge");
            }
            assertEquals(TextGaugeStrip.MAX_GAUGES, strip.getGaugeCountForTests());
            JPopupMenu full = strip.getGaugeForTests(0).createPopupMenu(uiContext, name -> { });
            assertFalse(item(full, TextGaugeStrip.ADD_AFTER).isEnabled());
            assertTrue(item(full, TextGaugeStrip.REMOVE).isEnabled());

            for (int i = 0; i < 20; i++) {
                strip.remove(0);
            }
            assertEquals(TextGaugeStrip.MIN_GAUGES, strip.getGaugeCountForTests());
            JPopupMenu last = strip.getGaugeForTests(0).createPopupMenu(uiContext, name -> { });
            assertTrue(item(last, TextGaugeStrip.ADD_AFTER).isEnabled());
            assertFalse(item(last, TextGaugeStrip.REMOVE).isEnabled());
        } finally {
            strip.destroy();
        }
    }

    @Test
    void removeFromTheCardMenuTakesThatCard() {
        UIContext uiContext = context();
        Node config = new Node();
        TextGaugeStrip strip = new TextGaugeStrip(uiContext, config);
        try {
            TextGauge third = strip.getGaugeForTests(2);
            item(third.createPopupMenu(uiContext, name -> { }), TextGaugeStrip.REMOVE).doClick();
            assertEquals(7, strip.getGaugeCountForTests());
            assertEquals("0,1,3,4,5,6,7", config.getProperty(TextGaugeStrip.SLOTS, null));
        } finally {
            strip.destroy();
        }
    }

    @Test
    void badSavedSlotsFallBackSafely() {
        Node config = new Node();
        config.setProperty(TextGaugeStrip.SLOTS, "3,x,3,-1,5");
        assertEquals(List.of(3, 5), TextGaugeStrip.readSlots(config));
        config.setProperty(TextGaugeStrip.SLOTS, "");
        assertEquals(TextGaugeStrip.DEFAULT_COUNT, TextGaugeStrip.readSlots(config).size());
    }

    @Test
    void theAddTileHasAnAccessibleName() {
        TextGaugeStrip strip = new TextGaugeStrip(context(), new Node());
        try {
            assertEquals("Add gauge", strip.getAddButtonForTests().getAccessibleContext().getAccessibleName());
            assertSame(strip.getContent(), strip.getAddButtonForTests().getParent());
        } finally {
            strip.destroy();
        }
    }
}
