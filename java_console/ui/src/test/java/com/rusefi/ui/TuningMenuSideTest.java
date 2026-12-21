package com.rusefi.ui;

import com.rusefi.core.preferences.storage.Node;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;

import static org.junit.jupiter.api.Assertions.*;

/** View > Settings menu puts the Tuning tab's menu on the left or the right, keeping its width. */
class TuningMenuSideTest {
    @Test
    void menuMovesToTheRightAndBackKeepingItsWidth() throws Exception {
        UIContext context = new UIContext();
        Node preferences = new Node();
        context.viewSettings.bind(preferences);
        TuningPane[] holder = new TuningPane[1];
        JComponent[] parts = new JComponent[2];
        SwingUtilities.invokeAndWait(() -> {
            TuningPane tuning = new TuningPane(context, new Node());
            holder[0] = tuning;
            tuning.getContent();
            JSplitPane split = tuning.getSplitPaneForTests();
            parts[0] = (JComponent) split.getLeftComponent();
            parts[1] = (JComponent) split.getRightComponent();
            split.setSize(1000, 600);
            split.doLayout();
            // as if the user dragged the divider
            split.setDividerLocation(300);
            assertEquals(300, tuning.getMenuWidthForTests());

            context.viewSettings.setMenuSide(ViewSettings.Edge.RIGHT);
            assertSame(parts[1], split.getLeftComponent(), "the work area on the left");
            assertSame(parts[0], split.getRightComponent(), "the menu on the right");
            assertEquals(1.0, split.getResizeWeight(), "a wider window grows the work area");
            assertEquals(1000 - split.getDividerSize() - 300, split.getDividerLocation(), "as wide as before");
            assertEquals(300, tuning.getMenuWidthForTests());
            assertEquals(ViewSettings.Edge.RIGHT, new ViewSettings(preferences).getMenuSide(), "remembered");

            context.viewSettings.resetLayout();
            assertSame(parts[0], split.getLeftComponent());
            assertSame(parts[1], split.getRightComponent());
            assertEquals(0.0, split.getResizeWeight());
            assertEquals(300, split.getDividerLocation());
            assertTrue(preferences.getConfig().isEmpty());
        });
        SwingUtilities.invokeAndWait(() -> holder[0].destroy());
    }

    @Test
    void menuOnTheRightBeforeTheWindowHasAWidth() throws Exception {
        UIContext context = new UIContext();
        Node preferences = new Node();
        context.viewSettings.bind(preferences);
        context.viewSettings.setMenuSide(ViewSettings.Edge.RIGHT);
        TuningPane[] holder = new TuningPane[1];
        SwingUtilities.invokeAndWait(() -> {
            holder[0] = new TuningPane(context, new Node());
            holder[0].getContent();
            holder[0].getSplitPaneForTests().setSize(1000, 600);
        });
        // the resize event arrives after the call that set the size
        SwingUtilities.invokeAndWait(() -> {
            JSplitPane split = holder[0].getSplitPaneForTests();
            assertEquals(1000 - split.getDividerSize() - 360, split.getDividerLocation(), "the default width, on the right");
            holder[0].destroy();
        });
    }

    @Test
    void draggingTheMenuMovesItOnlyToTheOtherSide() throws Exception {
        UIContext context = new UIContext();
        context.viewSettings.bind(new Node());
        TuningPane[] holder = new TuningPane[1];
        SwingUtilities.invokeAndWait(() -> {
            TuningPane tuning = new TuningPane(context, new Node());
            holder[0] = tuning;
            StripDragLayer ui = tuning.getDragLayerForTests();
            ui.getLayer().setSize(1200, 800);

            ui.startMenuDrag(new Point(100, 100));
            ui.dragTo(new Point(600, 20));
            assertNull(ui.getTargetForTests(), "the top zone is not offered to the menu");
            ui.drop(new Point(600, 795));
            assertEquals(ViewSettings.Edge.LEFT, context.viewSettings.getMenuSide(), "the bottom leaves it where it is");
            assertEquals(ViewSettings.Edge.TOP, context.viewSettings.getEdge(ViewSettings.Strip.INDICATORS),
                "no strip moved");

            ui.startMenuDrag(new Point(100, 100));
            ui.dragTo(new Point(1190, 400));
            assertEquals(ViewSettings.Edge.RIGHT, ui.getTargetForTests());
            ui.drop(new Point(1190, 400));
            assertEquals(ViewSettings.Edge.RIGHT, context.viewSettings.getMenuSide());
            assertNull(ui.getTargetForTests(), "the zones go away");

            ui.startMenuDrag(new Point(1100, 100));
            ui.cancelDrag();
            ui.drop(new Point(10, 400));
            assertEquals(ViewSettings.Edge.RIGHT, context.viewSettings.getMenuSide(), "Esc cancelled the drag");
        });
        SwingUtilities.invokeAndWait(() -> holder[0].destroy());
    }

    @Test
    void menuGripShowsInTheHeaderWhileOverTheMenu() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        UIContext context = new UIContext();
        context.viewSettings.bind(new Node());
        TuningPane[] holder = new TuningPane[1];
        JFrame[] frame = new JFrame[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                holder[0] = new TuningPane(context, new Node());
                frame[0] = new JFrame();
                frame[0].add(holder[0].getContent());
                frame[0].setSize(1200, 800);
                frame[0].setVisible(true);
                frame[0].validate();
            });
            SwingUtilities.invokeAndWait(() -> {
                StripDragLayer ui = holder[0].getDragLayerForTests();
                JLayer<JComponent> layer = ui.getLayer();
                JComponent menu = (JComponent) holder[0].getSplitPaneForTests().getLeftComponent();
                Point overMenu = SwingUtilities.convertPoint(menu, menu.getWidth() / 2, menu.getHeight() / 2, layer);
                ui.showGripAt(overMenu);
                assertTrue(ui.isMenuHoveredForTests());
                JButton grip = ui.getGripForTests();
                assertTrue(grip.isVisible());
                Rectangle menuBox = SwingUtilities.convertRectangle(menu.getParent(), menu.getBounds(), layer);
                assertTrue(menuBox.contains(grip.getBounds()), "inside the menu");
                assertTrue(grip.getY() < menuBox.y + 50, "in the header row");

                Point overWork = new Point(menuBox.x + menuBox.width + 200, menuBox.y + menuBox.height / 2);
                ui.showGripAt(overWork);
                assertFalse(ui.isMenuHoveredForTests());
                assertFalse(grip.isVisible());
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                holder[0].destroy();
                if (frame[0] != null) {
                    frame[0].dispose();
                }
            });
        }
    }

    @Test
    void settingsMenuGoesOnlyLeftOrRight() {
        ViewSettings view = new ViewSettings(new Node());
        assertEquals(ViewSettings.Edge.LEFT, view.getMenuSide());
        assertThrows(IllegalArgumentException.class, () -> view.setMenuSide(ViewSettings.Edge.TOP));
    }
}
