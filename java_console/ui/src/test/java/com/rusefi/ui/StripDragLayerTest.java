package com.rusefi.ui;

import com.rusefi.core.preferences.storage.Node;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

/** [tag:strip_drag] Dragging a strip's grip onto a window edge docks it there. */
class StripDragLayerTest {
    @Test
    void edgeZonesRunAlongTheWindowAndTheMiddleIsNone() {
        int w = 1200;
        int h = 800;
        assertEquals(ViewSettings.Edge.LEFT, StripDragLayer.edgeAt(new Point(10, 400), w, h));
        assertEquals(ViewSettings.Edge.LEFT, StripDragLayer.edgeAt(new Point(10, 5), w, h), "the side zones run the full height");
        assertEquals(ViewSettings.Edge.RIGHT, StripDragLayer.edgeAt(new Point(1190, 400), w, h));
        assertEquals(ViewSettings.Edge.TOP, StripDragLayer.edgeAt(new Point(600, 20), w, h));
        assertEquals(ViewSettings.Edge.BOTTOM, StripDragLayer.edgeAt(new Point(600, 790), w, h));
        assertNull(StripDragLayer.edgeAt(new Point(600, 400), w, h));
        assertNull(StripDragLayer.edgeAt(new Point(-5, 400), w, h), "outside the window is no edge");
        assertNull(StripDragLayer.edgeAt(new Point(600, 805), w, h));
        // a small window gives each zone a fifth
        assertEquals(ViewSettings.Edge.LEFT, StripDragLayer.edgeAt(new Point(79, 200), 400, 400));
        assertNull(StripDragLayer.edgeAt(new Point(81, 200), 400, 400));
    }

    @Test
    void droppingOnAnEdgeDocksTheStripAndTheMiddleLeavesIt() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ViewSettings view = new ViewSettings(new Node());
            JPanel strip = new JPanel();
            JPanel content = new JPanel(new BorderLayout());
            content.add(strip, BorderLayout.NORTH);
            JLayer<JComponent> layer = StripDragLayer.wrap(content, view, null,
                () -> Collections.singletonMap(ViewSettings.Strip.INDICATORS, strip));
            layer.setSize(1200, 800);
            StripDragLayer ui = (StripDragLayer) layer.getUI();

            ui.startDrag(ViewSettings.Strip.INDICATORS, new Point(1100, 10));
            ui.dragTo(new Point(10, 400));
            assertEquals(ViewSettings.Edge.LEFT, ui.getTargetForTests(), "the left zone lights up");
            ui.dragTo(new Point(600, 400));
            assertNull(ui.getTargetForTests());
            ui.drop(new Point(600, 400));
            assertEquals(ViewSettings.Edge.TOP, view.getEdge(ViewSettings.Strip.INDICATORS), "dropped in the middle: not moved");

            ui.startDrag(ViewSettings.Strip.INDICATORS, new Point(1100, 10));
            ui.drop(new Point(600, 795));
            assertEquals(ViewSettings.Edge.BOTTOM, view.getEdge(ViewSettings.Strip.INDICATORS));
            assertNull(ui.getTargetForTests(), "the zones go away");
        });
    }

    @Test
    void gripShowsOnTheStripUnderTheMouse() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        JFrame[] frame = new JFrame[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                ViewSettings view = new ViewSettings(new Node());
                JPanel strip = new JPanel();
                strip.setPreferredSize(new Dimension(400, 30));
                JPanel content = new JPanel(new BorderLayout());
                content.add(strip, BorderLayout.NORTH);
                content.add(new JPanel(), BorderLayout.CENTER);
                JLayer<JComponent> layer = StripDragLayer.wrap(content, view, null,
                    () -> Collections.singletonMap(ViewSettings.Strip.INDICATORS, strip));
                frame[0] = new JFrame();
                frame[0].add(layer);
                frame[0].setSize(600, 400);
                frame[0].setVisible(true);
                frame[0].validate();
                StripDragLayer ui = (StripDragLayer) layer.getUI();

                ui.showGripAt(new Point(100, 10));
                assertEquals(ViewSettings.Strip.INDICATORS, ui.getHoveredForTests());
                JButton grip = ui.getGripForTests();
                assertTrue(grip.isVisible());
                Rectangle bounds = grip.getBounds();
                assertTrue(bounds.x + bounds.width > layer.getWidth() - 10, "in the strip's top-right corner");
                assertTrue(bounds.y < 10);

                ui.showGripAt(new Point(100, 200));
                assertNull(ui.getHoveredForTests());
                assertFalse(grip.isVisible(), "gone over the work area");

                strip.setVisible(false);
                ui.showGripAt(new Point(100, 10));
                assertFalse(grip.isVisible(), "no grip on a hidden strip");
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (frame[0] != null) {
                    frame[0].dispose();
                }
            });
        }
    }

    @Test
    void escapeCancelsADragAndIsOtherwiseLeftAlone() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ViewSettings view = new ViewSettings(new Node());
            JPanel strip = new JPanel();
            JLayer<JComponent> layer = StripDragLayer.wrap(new JPanel(), view, null,
                () -> Collections.singletonMap(ViewSettings.Strip.INDICATORS, strip));
            layer.setSize(1200, 800);
            StripDragLayer ui = (StripDragLayer) layer.getUI();
            Action escape = layer.getActionMap().get(StripDragLayer.CANCEL_DRAG);
            assertSame(StripDragLayer.CANCEL_DRAG, layer.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .get(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0)));
            assertFalse(escape.isEnabled(), "no drag: Esc goes to the rest of the window");

            ui.startDrag(ViewSettings.Strip.INDICATORS, new Point(1100, 10));
            ui.dragTo(new Point(10, 400));
            assertTrue(escape.isEnabled());
            escape.actionPerformed(null);
            assertNull(ui.getTargetForTests());
            ui.drop(new Point(10, 400));
            assertEquals(ViewSettings.Edge.TOP, view.getEdge(ViewSettings.Strip.INDICATORS), "letting go after Esc moves nothing");
        });
    }

    @Test
    void pointerLabelStaysInsideTheTab() {
        assertEquals(new Rectangle(112, 112, 80, 20), StripDragLayer.ghostBounds(new Point(100, 100), 80, 20, 1200, 800));
        Rectangle nearCorner = StripDragLayer.ghostBounds(new Point(1190, 795), 80, 20, 1200, 800);
        assertTrue(nearCorner.x + nearCorner.width < 1200, "left of the pointer near the right edge");
        assertTrue(nearCorner.y + nearCorner.height < 800, "above it near the bottom");
    }
}
