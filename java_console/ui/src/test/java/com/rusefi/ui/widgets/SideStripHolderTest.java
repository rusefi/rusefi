package com.rusefi.ui.widgets;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** A strip docked at a side: its width follows the handle, and a hidden strip takes no room. */
class SideStripHolderTest {
    @Test
    void handleDragChangesTheWidthWithinLimits() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel strip = new JPanel();
            AtomicInteger chosen = new AtomicInteger();
            SideStripHolder holder = new SideStripHolder(strip, true, 200, 120, 600, () -> Color.WHITE, chosen::set);
            assertEquals(200, holder.getPreferredSize().width);

            JComponent handle = holder.getHandleForTests();
            drag(handle, 100, 150);
            assertEquals(350, holder.getStripWidth(), "on the left edge, dragging right widens");
            assertEquals(350, chosen.get(), "saved when the mouse is let go");

            drag(handle, 100, -400);
            assertEquals(120, holder.getStripWidth(), "never narrower than the minimum");
        });
    }

    @Test
    void rightEdgeHandleIsMirrored() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SideStripHolder holder = new SideStripHolder(new JPanel(), false, 200, 120, 600, () -> null, w -> { });
            drag(holder.getHandleForTests(), 100, 60);
            assertEquals(140, holder.getStripWidth(), "on the right edge, dragging right narrows");
        });
    }

    @Test
    void hiddenStripTakesNoRoom() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel strip = new JPanel();
            SideStripHolder holder = new SideStripHolder(strip, true, 200, 120, 600, () -> null, w -> { });
            StripBar bar = new StripBar(BoxLayout.X_AXIS);
            bar.setStrips(holder);
            assertTrue(bar.hasShownStrip());

            strip.setVisible(false);
            assertEquals(new Dimension(0, 0), holder.getPreferredSize());
            assertFalse(bar.hasShownStrip());
            assertEquals(0, bar.getPreferredSize().width);
        });
    }

    private static void drag(JComponent handle, int fromX, int dx) {
        long now = System.currentTimeMillis();
        dispatch(handle, MouseEvent.MOUSE_PRESSED, fromX, now);
        dispatch(handle, MouseEvent.MOUSE_DRAGGED, fromX + dx, now + 1);
        dispatch(handle, MouseEvent.MOUSE_RELEASED, fromX + dx, now + 2);
    }

    private static void dispatch(JComponent target, int id, int xOnScreen, long when) {
        MouseEvent event = new MouseEvent(target, id, when, 0, 1, 1, xOnScreen, 1, 1, false, MouseEvent.BUTTON1);
        if (id == MouseEvent.MOUSE_DRAGGED) {
            for (java.awt.event.MouseMotionListener l : target.getMouseMotionListeners()) {
                l.mouseDragged(event);
            }
        } else {
            for (java.awt.event.MouseListener l : target.getMouseListeners()) {
                if (id == MouseEvent.MOUSE_PRESSED) {
                    l.mousePressed(event);
                } else {
                    l.mouseReleased(event);
                }
            }
        }
    }
}
