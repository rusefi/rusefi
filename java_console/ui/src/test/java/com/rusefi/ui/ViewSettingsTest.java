package com.rusefi.ui;

import com.rusefi.core.preferences.storage.Node;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Strip edges chosen from the View menu or a strip's right-click Position menu, and View > Reset layout. */
class ViewSettingsTest {
    @Test
    void stripsStartAtTheTopAndRememberTheirEdge() {
        Node preferences = new Node();
        ViewSettings view = new ViewSettings(preferences);
        AtomicInteger changes = new AtomicInteger();
        view.addListener(changes::incrementAndGet);

        for (ViewSettings.Strip strip : ViewSettings.Strip.values()) {
            assertEquals(ViewSettings.Edge.TOP, view.getEdge(strip));
        }

        view.setEdge(ViewSettings.Strip.INDICATORS, ViewSettings.Edge.BOTTOM);
        assertEquals(1, changes.get());
        assertEquals(ViewSettings.Edge.BOTTOM, new ViewSettings(preferences).getEdge(ViewSettings.Strip.INDICATORS),
            "remembered");
        assertEquals(ViewSettings.Edge.TOP, view.getEdge(ViewSettings.Strip.TUNING_GAUGES), "each strip has its own edge");

        view.setEdge(ViewSettings.Strip.INDICATORS, ViewSettings.Edge.BOTTOM);
        assertEquals(1, changes.get(), "no change, no event");

        view.setEdge(ViewSettings.Strip.INDICATORS, ViewSettings.Edge.TOP);
        assertTrue(preferences.getConfig().isEmpty(), "the default is not stored");
    }

    @Test
    void unknownStoredEdgeFallsBackToTheTop() {
        Node preferences = new Node();
        preferences.setProperty("indicators_edge", "somewhere");
        assertEquals(ViewSettings.Edge.TOP, new ViewSettings(preferences).getEdge(ViewSettings.Strip.INDICATORS));
    }

    @Test
    void resetLayoutShowsEverythingAtTheTop() {
        Node preferences = new Node();
        ViewSettings view = new ViewSettings(preferences);
        view.setEdge(ViewSettings.Strip.INDICATORS, ViewSettings.Edge.BOTTOM);
        view.setEdge(ViewSettings.Strip.TUNING_GAUGES, ViewSettings.Edge.BOTTOM);
        view.setShown(ViewSettings.Part.TUNING_GAUGES, false);
        AtomicInteger changes = new AtomicInteger();
        view.addListener(changes::incrementAndGet);

        view.resetLayout();
        assertEquals(1, changes.get());
        assertTrue(preferences.getConfig().isEmpty());
        assertTrue(view.isShown(ViewSettings.Part.TUNING_GAUGES));

        view.resetLayout();
        assertEquals(1, changes.get(), "nothing to reset, no event");
    }

    @Test
    void positionMenuTicksTheCurrentEdgeAndMovesTheStrip() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ViewSettings view = new ViewSettings(new Node());
            JMenu menu = StripMenus.createPositionMenu(StripMenus.POSITION, view, ViewSettings.Strip.TUNING_GAUGES);
            assertEquals(ViewSettings.Edge.values().length, menu.getItemCount());
            assertEquals("Detached", menu.getItem(4).getText());
            assertEquals("Top", menu.getItem(0).getText());
            assertEquals("Left", menu.getItem(2).getText());
            assertEquals("Right", menu.getItem(3).getText());
            assertTrue(menu.getItem(0).isSelected());

            menu.getItem(1).doClick();
            assertEquals(ViewSettings.Edge.BOTTOM, view.getEdge(ViewSettings.Strip.TUNING_GAUGES));

            // changed elsewhere, e.g. from the View menu: ticked again when the menu opens
            view.setEdge(ViewSettings.Strip.TUNING_GAUGES, ViewSettings.Edge.TOP);
            menu.setSelected(true);
            assertTrue(menu.getItem(0).isSelected());
        });
    }

    @Test
    void stripItemsAddPositionAndHide() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ViewSettings view = new ViewSettings(new Node());
            JPopupMenu menu = new JPopupMenu();
            menu.add(new JMenuItem("Scale…"));
            boolean[] hidden = {false};
            StripMenus.addStripItems(menu, view, ViewSettings.Strip.INDICATORS, "Hide indicators", "tip",
                () -> hidden[0] = true);
            assertTrue(menu.getComponent(1) instanceof JPopupMenu.Separator);
            assertEquals(StripMenus.POSITION, ((JMenu) menu.getComponent(2)).getText());
            JMenuItem hide = (JMenuItem) menu.getComponent(3);
            assertEquals("Hide indicators", hide.getText());
            hide.doClick();
            assertTrue(hidden[0]);
        });
    }

    @Test
    void sideWidthsAreRememberedWithinLimits() {
        Node preferences = new Node();
        ViewSettings view = new ViewSettings(preferences);
        AtomicInteger changes = new AtomicInteger();
        view.addListener(changes::incrementAndGet);
        assertEquals(250, view.getWidth(ViewSettings.Strip.INDICATORS));
        assertEquals(180, view.getWidth(ViewSettings.Strip.TUNING_GAUGES));

        view.setWidth(ViewSettings.Strip.INDICATORS, 320);
        assertEquals(320, new ViewSettings(preferences).getWidth(ViewSettings.Strip.INDICATORS), "remembered");
        assertEquals(0, changes.get(), "the strip already shows the width it was dragged to");

        view.setWidth(ViewSettings.Strip.INDICATORS, 5);
        assertEquals(ViewSettings.Strip.MIN_WIDTH, view.getWidth(ViewSettings.Strip.INDICATORS));
        view.setWidth(ViewSettings.Strip.INDICATORS, 5000);
        assertEquals(ViewSettings.Strip.MAX_WIDTH, view.getWidth(ViewSettings.Strip.INDICATORS));

        view.resetLayout();
        assertEquals(250, view.getWidth(ViewSettings.Strip.INDICATORS));
        assertTrue(preferences.getConfig().isEmpty());
    }

    @Test
    void sideEdgesAreColumns() {
        assertFalse(ViewSettings.Edge.TOP.isSide());
        assertFalse(ViewSettings.Edge.BOTTOM.isSide());
        assertTrue(ViewSettings.Edge.LEFT.isSide());
        assertTrue(ViewSettings.Edge.RIGHT.isSide());
    }

    @Test
    void detachedStripRemembersWhereItWasDocked() {
        Node preferences = new Node();
        ViewSettings view = new ViewSettings(preferences);
        assertFalse(ViewSettings.Edge.FLOATING.isSide());
        view.setEdge(ViewSettings.Strip.INDICATORS, ViewSettings.Edge.RIGHT);
        view.setEdge(ViewSettings.Strip.INDICATORS, ViewSettings.Edge.FLOATING);
        assertEquals(ViewSettings.Edge.FLOATING, new ViewSettings(preferences).getEdge(ViewSettings.Strip.INDICATORS));
        assertEquals(ViewSettings.Edge.RIGHT, view.getDockedEdge(ViewSettings.Strip.INDICATORS));

        view.setEdge(ViewSettings.Strip.TUNING_GAUGES, ViewSettings.Edge.FLOATING);
        assertEquals(ViewSettings.Edge.TOP, view.getDockedEdge(ViewSettings.Strip.TUNING_GAUGES), "from the top");
        assertEquals(ViewSettings.Edge.TOP, view.getDockedEdge(ViewSettings.Strip.TUNING_GAUGES));
    }

    @Test
    void windowBoundsAreRememberedAndBadOnesIgnored() {
        Node preferences = new Node();
        ViewSettings view = new ViewSettings(preferences);
        assertNull(view.getWindowBounds(ViewSettings.Strip.INDICATORS));
        view.setWindowBounds(ViewSettings.Strip.INDICATORS, new java.awt.Rectangle(-1500, 40, 500, 200));
        assertEquals(new java.awt.Rectangle(-1500, 40, 500, 200),
            new ViewSettings(preferences).getWindowBounds(ViewSettings.Strip.INDICATORS), "a screen left of the main one");
        preferences.setProperty("indicators_window", "1,2,three,4");
        assertNull(view.getWindowBounds(ViewSettings.Strip.INDICATORS));
        preferences.setProperty("indicators_window", "1,2,0,4");
        assertNull(view.getWindowBounds(ViewSettings.Strip.INDICATORS));

        view.setEdge(ViewSettings.Strip.INDICATORS, ViewSettings.Edge.LEFT);
        view.setEdge(ViewSettings.Strip.INDICATORS, ViewSettings.Edge.FLOATING);
        view.resetLayout();
        assertTrue(preferences.getConfig().isEmpty(), "reset forgets the window and the last edge too");
    }
}
