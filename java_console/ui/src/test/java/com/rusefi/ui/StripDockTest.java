package com.rusefi.ui;

import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.widgets.SideStripHolder;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** [tag:strip_edge_order] Strips sharing an edge, in the order the user chose, and swapping them. */
class StripDockTest {
    private static final ViewSettings.Strip INDICATORS = ViewSettings.Strip.INDICATORS;
    private static final ViewSettings.Strip GAUGES = ViewSettings.Strip.TUNING_GAUGES;

    @Test
    void swappingRemembersTheOrderAndSwappingBackForgetsIt() {
        Node preferences = new Node();
        ViewSettings view = new ViewSettings(preferences);
        AtomicInteger changes = new AtomicInteger();
        view.addListener(changes::incrementAndGet);
        assertEquals(Arrays.asList(INDICATORS, GAUGES), view.getStripOrder(), "indicators outside by default");

        view.swapStrips(GAUGES, INDICATORS);
        assertEquals(1, changes.get());
        assertEquals(Arrays.asList(GAUGES, INDICATORS), new ViewSettings(preferences).getStripOrder(), "remembered");

        view.swapStrips(INDICATORS, GAUGES);
        assertEquals(Arrays.asList(INDICATORS, GAUGES), view.getStripOrder());
        assertTrue(preferences.getConfig().isEmpty(), "the default order is not stored");

        view.swapStrips(GAUGES, INDICATORS);
        view.resetLayout();
        assertEquals(Arrays.asList(INDICATORS, GAUGES), view.getStripOrder(), "Reset layout restores the order");
    }

    @Test
    void aStoredOrderToleratesUnknownAndMissingStrips() {
        Node preferences = new Node();
        preferences.setProperty(ViewSettings.STRIP_ORDER_KEY, "future_strip, tuning_gauges");
        assertEquals(Arrays.asList(GAUGES, INDICATORS), new ViewSettings(preferences).getStripOrder());
    }

    @Test
    void everyEdgeFollowsTheOrderFromTheOutsideIn() {
        ViewSettings view = new ViewSettings(new Node());
        JLabel indicators = new JLabel("indicators");
        JLabel gauges = new JLabel("gauges");
        Map<ViewSettings.Strip, JComponent> strips = new LinkedHashMap<>();
        strips.put(INDICATORS, indicators);
        strips.put(GAUGES, gauges);

        for (ViewSettings.Edge edge : new ViewSettings.Edge[]{ViewSettings.Edge.TOP, ViewSettings.Edge.BOTTOM,
            ViewSettings.Edge.LEFT, ViewSettings.Edge.RIGHT}) {
            view.setEdge(INDICATORS, edge);
            view.setEdge(GAUGES, edge);
            boolean outsideFirst = edge == ViewSettings.Edge.TOP || edge == ViewSettings.Edge.LEFT;
            assertEquals(outsideFirst ? Arrays.asList("indicators", "gauges") : Arrays.asList("gauges", "indicators"),
                names(StripDock.componentsAt(edge, strips, view, () -> Color.WHITE)), edge + " by default");
            view.swapStrips(INDICATORS, GAUGES);
            assertEquals(outsideFirst ? Arrays.asList("gauges", "indicators") : Arrays.asList("indicators", "gauges"),
                names(StripDock.componentsAt(edge, strips, view, () -> Color.WHITE)), edge + " swapped");
            view.swapStrips(INDICATORS, GAUGES);
        }
    }

    @Test
    void onlyAShownStripAtTheSameDockedEdgeIsANeighbour() {
        ViewSettings view = new ViewSettings(new Node());
        JLabel gauges = new JLabel();
        Map<ViewSettings.Strip, JComponent> strips = new LinkedHashMap<>();
        strips.put(INDICATORS, new JLabel());
        strips.put(GAUGES, gauges);

        assertEquals(GAUGES, StripDock.neighbour(INDICATORS, strips, view), "both at the top");
        view.setEdge(GAUGES, ViewSettings.Edge.RIGHT);
        assertNull(StripDock.neighbour(INDICATORS, strips, view), "different edges");
        view.setEdge(INDICATORS, ViewSettings.Edge.RIGHT);
        assertEquals(INDICATORS, StripDock.neighbour(GAUGES, strips, view));
        gauges.setVisible(false);
        assertNull(StripDock.neighbour(INDICATORS, strips, view), "a hidden strip is not offered");
        gauges.setVisible(true);
        view.setEdge(GAUGES, ViewSettings.Edge.FLOATING);
        view.setEdge(INDICATORS, ViewSettings.Edge.FLOATING);
        assertNull(StripDock.neighbour(INDICATORS, strips, view), "detached strips have their own windows");
        Map<ViewSettings.Strip, JComponent> gaugesTab = new LinkedHashMap<>();
        gaugesTab.put(INDICATORS, new JLabel());
        assertNull(StripDock.neighbour(INDICATORS, gaugesTab, new ViewSettings(new Node())),
            "the Gauges tab shows only the indicators");
    }

    @Test
    void theRightClickMenuOffersTheSwapOnlyWithANeighbour() {
        ViewSettings view = new ViewSettings(new Node());
        JPopupMenu alone = new JPopupMenu();
        StripMenus.addStripItems(alone, view, INDICATORS, () -> null, "Hide", "tip", () -> { });
        assertNull(item(alone, StripMenus.swapText(GAUGES)));

        JPopupMenu shared = new JPopupMenu();
        StripMenus.addStripItems(shared, view, INDICATORS, () -> GAUGES, "Hide", "tip", () -> { });
        JMenuItem swap = item(shared, StripMenus.swapText(GAUGES));
        assertNotNull(swap);
        swap.doClick(0);
        assertEquals(Arrays.asList(GAUGES, INDICATORS), view.getStripOrder());
    }

    @Test
    void stackingPutsTheSideStripsInOneColumnOutsideStripOnTop() {
        ViewSettings view = new ViewSettings(new Node());
        Map<ViewSettings.Strip, JComponent> strips = new LinkedHashMap<>();
        strips.put(INDICATORS, new JLabel("indicators"));
        strips.put(GAUGES, new JLabel("gauges"));
        view.setEdge(INDICATORS, ViewSettings.Edge.RIGHT);
        view.setEdge(GAUGES, ViewSettings.Edge.RIGHT);
        view.setStacked(ViewSettings.Edge.RIGHT, true);

        List<JComponent> column = StripDock.componentsAt(ViewSettings.Edge.RIGHT, strips, view, () -> Color.WHITE);
        assertEquals(1, column.size(), "one column");
        SideStripHolder holder = (SideStripHolder) column.get(0);
        assertTrue(holder.isStacked());
        assertEquals(Arrays.asList(strips.get(INDICATORS), strips.get(GAUGES)), holder.getStrips(),
            "the outside strip on top");
        view.swapStrips(INDICATORS, GAUGES);
        holder = (SideStripHolder) StripDock.componentsAt(ViewSettings.Edge.RIGHT, strips, view, () -> Color.WHITE).get(0);
        assertEquals(Arrays.asList(strips.get(GAUGES), strips.get(INDICATORS)), holder.getStrips(), "Swap flips the stack");

        view.setEdge(GAUGES, ViewSettings.Edge.LEFT);
        column = StripDock.componentsAt(ViewSettings.Edge.RIGHT, strips, view, () -> Color.WHITE);
        assertEquals(1, column.size());
        assertFalse(((SideStripHolder) column.get(0)).isStacked(), "a strip alone at its edge has nothing to stack with");
        assertFalse(view.isStacked(ViewSettings.Edge.LEFT), "each side has its own choice");
    }

    @Test
    void stackingAndTheDividerAreRememberedPerSideUntilReset() {
        Node preferences = new Node();
        ViewSettings view = new ViewSettings(preferences);
        AtomicInteger changes = new AtomicInteger();
        view.addListener(changes::incrementAndGet);
        assertFalse(view.isStacked(ViewSettings.Edge.RIGHT));
        assertEquals(0.5, view.getStackSplit(ViewSettings.Edge.RIGHT));

        view.setStacked(ViewSettings.Edge.RIGHT, true);
        view.setStackSplit(ViewSettings.Edge.RIGHT, 0.3);
        assertEquals(1, changes.get(), "the divider sends no event: the column already shows it");
        ViewSettings reloaded = new ViewSettings(preferences);
        assertTrue(reloaded.isStacked(ViewSettings.Edge.RIGHT));
        assertEquals(0.3, reloaded.getStackSplit(ViewSettings.Edge.RIGHT), 1e-9);
        assertFalse(reloaded.isStacked(ViewSettings.Edge.TOP), "top and bottom already stack as rows");
        assertThrows(IllegalArgumentException.class, () -> view.setStacked(ViewSettings.Edge.TOP, true));

        view.resetLayout();
        assertTrue(preferences.getConfig().isEmpty());
        assertFalse(view.isStacked(ViewSettings.Edge.RIGHT));
    }

    @Test
    void theRightClickMenuStacksAndUnstacksAtASide() {
        ViewSettings view = new ViewSettings(new Node());
        JPopupMenu top = new JPopupMenu();
        StripMenus.addStripItems(top, view, INDICATORS, () -> GAUGES, "Hide", "tip", () -> { });
        assertNull(item(top, StripMenus.stackText(GAUGES)), "top and bottom already stack");

        view.setEdge(INDICATORS, ViewSettings.Edge.LEFT);
        JPopupMenu side = new JPopupMenu();
        StripMenus.addStripItems(side, view, INDICATORS, () -> GAUGES, "Hide", "tip", () -> { });
        item(side, StripMenus.stackText(GAUGES)).doClick(0);
        assertTrue(view.isStacked(ViewSettings.Edge.LEFT));

        JPopupMenu stacked = new JPopupMenu();
        StripMenus.addStripItems(stacked, view, INDICATORS, () -> GAUGES, "Hide", "tip", () -> { });
        item(stacked, StripMenus.sideBySideText(GAUGES)).doClick(0);
        assertFalse(view.isStacked(ViewSettings.Edge.LEFT));
    }

    private static List<String> names(List<JComponent> components) {
        String[] names = new String[components.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = label(components.get(i)).getText();
        }
        return Arrays.asList(names);
    }

    /** The strip itself: at a side it comes inside a SideStripHolder. */
    private static JLabel label(Component component) {
        if (component instanceof JLabel) {
            return (JLabel) component;
        }
        for (Component child : ((Container) component).getComponents()) {
            JLabel found = child instanceof Container ? label(child) : null;
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static JMenuItem item(JPopupMenu menu, String text) {
        for (Component component : menu.getComponents()) {
            if (component instanceof JMenuItem && text.equals(((JMenuItem) component).getText())) {
                return (JMenuItem) component;
            }
        }
        return null;
    }
}
