package com.rusefi.ui.widgets;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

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

    @Test
    void stackedStripsShareTheHeightAndKeepTheirShareAsTheColumnResizes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel top = new JPanel();
            JPanel bottom = new JPanel();
            AtomicReference<Double> chosen = new AtomicReference<>();
            SideStripHolder holder = new SideStripHolder(Arrays.asList(top, bottom), 0.25, chosen::set,
                true, 200, 120, 600, () -> null, w -> { });
            assertTrue(holder.isStacked());
            assertEquals(top, holder.getStrip(), "the first strip is on top");

            layout(holder, 400);
            JSplitPane split = holder.getSplitForTests();
            int room = split.getHeight() - split.getDividerSize();
            assertEquals(Math.round(0.25 * room), split.getDividerLocation(), "the top strip gets its share");
            assertNull(chosen.get(), "laying out is not a choice");

            layout(holder, 800);
            room = split.getHeight() - split.getDividerSize();
            assertEquals(Math.round(0.25 * room), split.getDividerLocation(), "the share stays as the column grows");

            split.setDividerLocation(room / 2);
            assertEquals(0.5, chosen.get(), 0.01, "moving the divider reports the new share");
            assertEquals(0.5, holder.getSplitShare(), 0.01);
            split.setDividerLocation(0);
            assertEquals(SideStripHolder.MIN_SPLIT, holder.getSplitShare(), 1e-9, "each strip keeps some room");

            assertEquals(SideStripHolder.HANDLE_WIDTH, split.getDividerSize(), "as thin as the width handle");
        });
    }

    @Test
    void aHiddenStackedStripGivesItsRoomToTheOther() throws Exception {
        JPanel top = new JPanel();
        JPanel bottom = new JPanel();
        SideStripHolder[] holder = new SideStripHolder[1];
        SwingUtilities.invokeAndWait(() -> {
            holder[0] = new SideStripHolder(Arrays.asList(top, bottom), 0.5, share -> { },
                false, 200, 120, 600, () -> null, w -> { });
            top.setVisible(false);
        });
        // shown / hidden events come through the event queue
        SwingUtilities.invokeAndWait(() -> {
            layout(holder[0], 400);
            JScrollPane bottomScroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, bottom);
            assertTrue(bottomScroll.getHeight() >= 400 - holder[0].getSplitForTests().getDividerSize(),
                "the shown strip takes the column");
            assertTrue(holder[0].isStripShown());
            bottom.setVisible(false);
        });
        SwingUtilities.invokeAndWait(() -> assertEquals(new Dimension(0, 0), holder[0].getPreferredSize(),
            "both hidden: no room"));
    }

    /** Lays the column out at {@code height}; a headless holder has no window to validate it. */
    private static void layout(Container container, int height) {
        container.setSize(200, height);
        layout(container);
    }

    private static void layout(Container container) {
        container.doLayout();
        for (Component child : container.getComponents()) {
            if (child instanceof Container) {
                layout((Container) child);
            }
        }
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
