package com.rusefi.ui;

import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.widgets.GaugeDisplayKind;
import com.rusefi.ui.widgets.GaugeScaleOverrides;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.Component;

import static com.rusefi.ui.GaugesPanelLayoutTest.createContext;
import static org.junit.jupiter.api.Assertions.*;

/** The Gauges tab's right-click changes go on the console's undo order, in the grid and in the free layout. */
class GaugeEditUndoTest {
    private interface PanelCheck {
        void run(GaugesPanel panel, UIContext context, Node config, UndoTimeline.Source edits);
    }

    private static void withPanel(PanelCheck check) throws Exception {
        Node config = new Node();
        config.setProperty(GaugeLayout.ROWS, 1);
        config.setProperty(GaugeLayout.COLUMNS, 2);
        config.getChild("element_0").setProperty("gauge", "CustomGauge");
        config.getChild("element_1").setProperty("gauge", "RPMGauge");
        UIContext context = createContext();
        SwingUtilities.invokeAndWait(() -> {
            GaugesPanel panel = new GaugesPanel(context, config);
            try {
                panel.setUndoAvailableForTests(true);
                check.run(panel, context, config, panel.getGaugeEditsForTests());
            } finally {
                panel.destroy();
            }
        });
    }

    private static Component body(GaugesGridElement element) {
        return element.getContent().getComponent(0);
    }

    @Test
    void displayAndScaleChangesAreUndoneAndRedoneInTheGrid() throws Exception {
        withPanel((panel, context, config, edits) -> {
            assertNull(context.undoTimeline.next(true), "nothing to undo yet");
            panel.getGridElementForTests(0).setDisplayKind(GaugeDisplayKind.TEXT);
            panel.getGridElementForTests(1).setScaleOverrides(new GaugeScaleOverrides(null, 6000.0, 5500.5, 1));
            assertNotNull(config.getChild("element_1").getProperty("max", null));

            assertSame(edits, context.undoTimeline.next(true));
            assertEquals(GaugeEditHistory.SCALE_CHANGED, edits.undo());
            assertFalse(!GaugeScaleOverrides.read(config.getChild("element_1")).isEmpty(),
                "the scale is the .ini's again");

            Component textBody = body(panel.getGridElementForTests(0));
            assertEquals(GaugeEditHistory.TYPE_CHANGED, edits.undo());
            assertEquals(GaugeDisplayKind.ROUND, panel.getGridElementForTests(0).getDisplayKind());
            assertNotSame(textBody, body(panel.getGridElementForTests(0)), "the gauge is built again as it was");
            assertEquals(UndoTimeline.NONE, edits.undoStamp());

            assertEquals(GaugeEditHistory.TYPE_CHANGED, edits.redo());
            assertEquals(GaugeDisplayKind.TEXT, panel.getGridElementForTests(0).getDisplayKind());
            assertEquals(GaugeEditHistory.SCALE_CHANGED, edits.redo());
            assertEquals(UndoTimeline.NONE, edits.redoStamp());
        });
    }

    @Test
    void choosingTheSameDisplayIsNoStep() throws Exception {
        withPanel((panel, context, config, edits) -> {
            panel.getGridElementForTests(0).setDisplayKind(GaugeDisplayKind.ROUND);
            assertEquals(UndoTimeline.NONE, edits.undoStamp());
        });
    }

    @Test
    void liveGraphOptionsAreUndone() throws Exception {
        withPanel((panel, context, config, edits) -> {
            panel.getGridElementForTests(1).setDisplayKind(GaugeDisplayKind.LIVE_GRAPH);
            SensorLiveGraph graph = (SensorLiveGraph) body(panel.getGridElementForTests(1));
            JMenu period = (JMenu) graph.createOptionsMenu().getComponent(0);
            JMenuItem oneSecond = null;
            for (Component item : period.getMenuComponents()) {
                if ("1 second".equals(((JMenuItem) item).getText())) {
                    oneSecond = (JMenuItem) item;
                }
            }
            assertNotNull(oneSecond);
            oneSecond.doClick();
            assertEquals("1000", config.getChild("element_1").getChild("top").getProperty("period", null));

            assertEquals(GaugeEditHistory.GRAPH_PERIOD_CHANGED, edits.undo());
            assertNull(config.getChild("element_1").getChild("top").getProperty("period", null));
            assertEquals(GaugeDisplayKind.LIVE_GRAPH, panel.getGridElementForTests(1).getDisplayKind());
            assertEquals(GaugeEditHistory.TYPE_CHANGED, edits.undo());
            assertEquals(GaugeDisplayKind.ROUND, panel.getGridElementForTests(1).getDisplayKind());
        });
    }

    @Test
    void freeLayoutGaugeChangesAreUndone() throws Exception {
        withPanel((panel, context, config, edits) -> {
            panel.setFreeMode(true);
            FreeGaugeArea area = panel.getFreeArea();
            area.getItem(0).element.setDisplayKind(GaugeDisplayKind.VERTICAL_BAR);
            assertEquals(GaugeEditHistory.TYPE_CHANGED, edits.undo());
            assertEquals(GaugeDisplayKind.ROUND, area.getItem(0).element.getDisplayKind());
            assertEquals(GaugeDisplayKind.ROUND, GaugeDisplayKind.lookup(
                config.getChild(GaugeLayout.FREE_ELEMENT + 0).getProperty(GaugesGridElement.DISPLAY, "round")));
        });
    }

    @Test
    void rebuildingTheLayoutOrArrangingClearsTheSteps() throws Exception {
        withPanel((panel, context, config, edits) -> {
            panel.getGridElementForTests(0).setDisplayKind(GaugeDisplayKind.TEXT);
            panel.resetLayout();
            assertEquals(UndoTimeline.NONE, edits.undoStamp(), "the default grid replaced the slots");

            panel.setFreeMode(true);
            panel.getFreeArea().getItem(0).element.setDisplayKind(GaugeDisplayKind.TEXT);
            assertNotEquals(UndoTimeline.NONE, edits.undoStamp());
            panel.getFreeArea().setEditing(true);
            assertEquals(UndoTimeline.NONE, edits.undoStamp(), "arranging renumbers the free gauges");
        });
    }

    @Test
    void theTabLeavesTheOrderWhenDestroyed() throws Exception {
        withPanel((panel, context, config, edits) -> {
            panel.getGridElementForTests(0).setDisplayKind(GaugeDisplayKind.TEXT);
            assertSame(edits, context.undoTimeline.next(true));
            panel.destroy();
            assertNull(context.undoTimeline.next(true));
        });
    }
}
