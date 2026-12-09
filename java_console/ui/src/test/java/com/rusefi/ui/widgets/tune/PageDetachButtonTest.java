package com.rusefi.ui.widgets.tune;

import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static com.rusefi.ui.widgets.tune.PanelDividerTest.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:page_detach_button] The page's detach button sits in the page's header line, so the grip
 * and maximize buttons of the panels below can never end up under it.
 */
class PageDetachButtonTest {
    private static final int WIDTH = 1200;
    private static final int HEIGHT = 800;

    @Test
    void aPageWithoutAboutThisPageGetsAHeaderLineForTheButton() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicInteger detached = new AtomicInteger();
            CalibrationDialogWidget widget = detachablePage(detached);
            JScrollPane scroll = new JScrollPane(widget.getViewportPane());
            layout(scroll, WIDTH, HEIGHT);
            JButton detach = widget.getDetachButtonForTests();
            assertTrue(shown(widget, detach));
            assertClear(widget, detach);
            detach.doClick();
            assertEquals(1, detached.get());
        });
    }

    /** [tag:header_buttons_column] The page's button and the right-hand panel's buttons end on one line. */
    @Test
    void theDetachButtonLinesUpWithThePanelButtonsBelowIt() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = detachablePage(new AtomicInteger());
            JScrollPane scroll = new JScrollPane(widget.getViewportPane());
            layout(scroll, WIDTH, HEIGHT);
            List<JButton> others = new ArrayList<>();
            collect(widget.getContentPane(), others);
            int rightmost = 0;
            for (JButton other : others) {
                Rectangle r = onPage(widget, other);
                rightmost = Math.max(rightmost, r.x + r.width);
            }
            Rectangle detach = onPage(widget, widget.getDetachButtonForTests());
            assertEquals(rightmost, detach.x + detach.width, "the same right edge");
        });
    }

    @Test
    void aMaximizedPanelStaysBelowTheButton() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = detachablePage(new AtomicInteger());
            JScrollPane scroll = new JScrollPane(widget.getViewportPane());
            layout(scroll, WIDTH, HEIGHT);
            JComponent table = (JComponent) find(widget.getContentPane(), PanelDivider.class).getParent().getComponent(0);
            widget.getMaximizerForTests().maximize(table);
            layout(scroll, WIDTH, HEIGHT);
            JButton detach = widget.getDetachButtonForTests();
            assertTrue(shown(widget, detach), "the page's header line stays when a panel is maximized");
            assertClear(widget, detach);
        });
    }

    @Test
    void noHeaderLineWhileThePageCannotBeDetached() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = detachablePage(new AtomicInteger());
            widget.setDetachAvailable(false);
            JScrollPane scroll = new JScrollPane(widget.getViewportPane());
            layout(scroll, WIDTH, HEIGHT);
            JButton detach = widget.getDetachButtonForTests();
            assertFalse(shown(widget, detach));
            assertFalse(detach.getParent().getParent().isVisible(), "an empty header line takes no room");
        });
    }

    private static CalibrationDialogWidget detachablePage(AtomicInteger detached) {
        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext(), new Node());
        widget.setDetachAction(detached::incrementAndGet);
        // no topic help: the page has no "About this page" link
        widget.update(dialog("xAxis", "table1", null, "settings", null), ini(), image());
        widget.setDetachAvailable(true);
        return widget;
    }

    /** No panel's grip or maximize button overlaps the detach button. */
    private static void assertClear(CalibrationDialogWidget widget, JButton detach) {
        Rectangle button = onPage(widget, detach);
        List<JButton> others = new ArrayList<>();
        collect(widget.getContentPane(), others);
        assertFalse(others.isEmpty(), "the panels have header buttons");
        for (JButton other : others) {
            assertFalse(button.intersects(onPage(widget, other)), other.getName() + " is not under the detach button");
        }
    }

    private static void collect(Container container, List<JButton> into) {
        for (Component c : container.getComponents()) {
            if (c instanceof JButton && shown(null, c)
                && (PanelMaximizer.MAXIMIZE_NAME.equals(c.getName()) || PanelMaximizer.MOVE_NAME.equals(c.getName()))) {
                into.add((JButton) c);
            }
            if (c instanceof Container) {
                collect((Container) c, into);
            }
        }
    }

    /** Visible up to the page (or the top), as isShowing() would be on screen. */
    private static boolean shown(CalibrationDialogWidget widget, Component c) {
        for (Component at = c; at != null; at = at.getParent()) {
            if (!at.isVisible()) {
                return false;
            }
            if (widget != null && at == widget.getViewportPane()) {
                return true;
            }
        }
        return true;
    }

    private static Rectangle onPage(CalibrationDialogWidget widget, Component c) {
        return SwingUtilities.convertRectangle(c.getParent(), c.getBounds(), widget.getViewportPane());
    }
}
