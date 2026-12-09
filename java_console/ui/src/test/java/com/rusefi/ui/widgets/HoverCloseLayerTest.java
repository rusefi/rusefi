package com.rusefi.ui.widgets;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** A hideable part shows a red close button in its top-right corner only while the mouse is over it. */
class HoverCloseLayerTest {
    @Test
    void closeButtonShowsOnHoverAndHidesThePart() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel part = new JPanel(new BorderLayout());
            JLabel child = new JLabel("chip");
            part.add(child);
            AtomicInteger closed = new AtomicInteger();
            JLayer<JComponent> layer = HoverCloseLayer.wrap(part, "Hide it (View > It shows it again)", () -> {
                closed.incrementAndGet();
                part.setVisible(false);
            });
            layer.setSize(300, 30);
            layer.doLayout();
            JButton close = HoverCloseLayer.getCloseButtonForTests(layer);
            assertEquals("Hide it (View > It shows it again)", close.getToolTipText());
            assertTrue(layer.getGlassPane().isVisible(), "the button sits on the glass pane, hidden by default in a JLayer");
            assertFalse(close.isVisible(), "no button until the mouse comes");
            Rectangle bounds = close.getBounds();
            assertEquals(300 - 2, bounds.x + bounds.width, "top-right corner");
            assertEquals(2, bounds.y);

            dispatch(layer, child, MouseEvent.MOUSE_MOVED, 10, 10);
            assertTrue(close.isVisible(), "hovering a child counts");
            // leaving a child for a sibling keeps it
            dispatch(layer, child, MouseEvent.MOUSE_EXITED, 100, 10);
            assertTrue(close.isVisible());
            dispatch(layer, child, MouseEvent.MOUSE_EXITED, 100, 40);
            assertFalse(close.isVisible(), "gone once the mouse leaves");

            dispatch(layer, child, MouseEvent.MOUSE_ENTERED, 10, 10);
            close.doClick();
            assertEquals(1, closed.get());
            assertFalse(close.isVisible());
        });
    }

    /** A LayerUI only sees AWT events of a showing window, so the test hands them over directly. */
    private static void dispatch(JLayer<JComponent> layer, Component source, int id, int x, int y) {
        MouseEvent event = new MouseEvent(source, id, System.currentTimeMillis(), 0, x, y, 0, false);
        layer.getUI().eventDispatched(event, layer);
    }
}
