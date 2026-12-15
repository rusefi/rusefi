package com.rusefi.ui;

import com.rusefi.core.preferences.storage.Node;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowEvent;

import static org.junit.jupiter.api.Assertions.*;

/** [tag:gauges_window] The Gauges tab's gauges pop out into a window of their own and come back. */
class GaugesPanelWindowTest {
    @Test
    void theSettingIsRememberedAndResetLayoutBringsTheGaugesBack() {
        Node preferences = new Node();
        ViewSettings view = new ViewSettings(preferences);
        assertFalse(view.isGaugesInWindow());
        view.setGaugesInWindow(true);
        view.setGaugesWindowBounds(new Rectangle(10, 20, 800, 500));
        ViewSettings reloaded = new ViewSettings(preferences);
        assertTrue(reloaded.isGaugesInWindow());
        assertEquals(new Rectangle(10, 20, 800, 500), reloaded.getGaugesWindowBounds());

        view.resetLayout();
        assertFalse(view.isGaugesInWindow());
        assertNull(view.getGaugesWindowBounds());
        assertTrue(preferences.getConfig().isEmpty());
    }

    @Test
    void aWindowOffEveryScreenOpensOverTheConsole() {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Rectangle lost = new Rectangle(-100000, -100000, 700, 400);
        Rectangle bounds = GaugesWindow.startBounds(lost, null);
        assertEquals(new Dimension(700, 400), bounds.getSize(), "the size is kept");
        assertTrue(FloatingStripWindow.isOnAScreen(bounds));
        assertEquals(GaugesWindow.DEFAULT_SIZE, GaugesWindow.startBounds(null, null).getSize());
    }

    @Test
    void gaugesMoveIntoTheirWindowAndBackWithTheirControls() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        UIContext context = new UIContext();
        Node config = new Node();
        config.setProperty("gauges_rows", 1);
        config.setProperty("gauges_cols", 2);
        GaugesPanel[] panel = new GaugesPanel[1];
        JFrame[] console = new JFrame[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                // popped out last time: nothing opens before the console is on screen
                context.viewSettings.setGaugesInWindow(true);
                panel[0] = new GaugesPanel(context, config);
                console[0] = new JFrame();
                console[0].add(panel[0].getContent());
                assertNull(panel[0].getGaugesWindowForTests(), "waits for the console window");
                console[0].setSize(900, 600);
                console[0].setVisible(true);
            });
            // the console's opened event comes through the event queue
            SwingUtilities.invokeAndWait(() -> { });
            SwingUtilities.invokeAndWait(() -> {
                GaugesPanel p = panel[0];
                GaugesWindow window = p.getGaugesWindowForTests();
                assertNotNull(window, "opens with the console");
                JFrame frame = window.getFrameForTests();
                assertTrue(frame.isShowing());
                assertTrue(hasGrid(frame.getContentPane()), "the gauges are in the window");
                assertFalse(hasGrid(p.getLayoutAreaForTests()), "and no longer on the tab");
                assertTrue(SwingUtilities.isDescendingFrom(p.getPopOutButtonForTests(), frame),
                    "the layout controls travel with the gauges");
                assertFalse(p.getPopOutButtonForTests().getParent().isVisible(), "no Pop out inside the window");
                assertTrue(SwingUtilities.isDescendingFrom(p.getPoppedOutNoticeForTests(), p.getLayoutAreaForTests()),
                    "the tab says where the gauges are");
                p.setActive(false);
                assertTrue(p.isPollingGaugesForTests(), "they keep polling while another tab is open");

                // closing the window brings them back
                frame.dispatchEvent(new WindowEvent(frame, WindowEvent.WINDOW_CLOSING));
                assertFalse(context.viewSettings.isGaugesInWindow());
                assertNull(p.getGaugesWindowForTests());
                assertFalse(frame.isDisplayable(), "the window is gone");
                assertFalse(p.getPoppedOutNoticeForTests().isShowing());
                assertTrue(SwingUtilities.isDescendingFrom(p.getPopOutButtonForTests(), console[0]));
                assertTrue(p.getPopOutButtonForTests().getParent().isVisible());
                assertTrue(hasGrid(p.getLayoutAreaForTests()), "the gauges are back on the tab");
                assertFalse(p.isPollingGaugesForTests(), "back on a hidden tab: no polling");

                // the toolbar button pops them out again, and the View setting brings them back
                p.getPopOutButtonForTests().doClick(0);
                assertTrue(context.viewSettings.isGaugesInWindow());
                assertNotNull(p.getGaugesWindowForTests());
                context.viewSettings.setGaugesInWindow(false);
                assertNull(p.getGaugesWindowForTests());

                // closing the console keeps the choice for next time
                p.getPopOutButtonForTests().doClick(0);
                JFrame second = p.getGaugesWindowForTests().getFrameForTests();
                p.destroy();
                assertFalse(second.isDisplayable());
                assertTrue(context.viewSettings.isGaugesInWindow(), "it opens popped out next time");
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (console[0] != null) {
                    console[0].dispose();
                }
            });
        }
    }

    @Test
    void shrinkFitsTheWindowToTheFreeGaugesKeepingTheirSize() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        UIContext context = new UIContext();
        Node config = new Node();
        config.setProperty("gauges_rows", 1);
        config.setProperty("gauges_cols", 1);
        config.setProperty(GaugeLayout.MODE, GaugeLayout.MODE_FREE);
        config.setProperty(GaugeLayout.FREE_COUNT, 2);
        freeGauge(config, 0, 0.1, 0.1, 0.3, 0.3);
        freeGauge(config, 1, 0.5, 0.2, 0.2, 0.3);
        GaugesPanel[] panel = new GaugesPanel[1];
        JFrame[] console = new JFrame[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                panel[0] = new GaugesPanel(context, config);
                console[0] = new JFrame();
                console[0].add(panel[0].getContent());
                console[0].setSize(900, 600);
                console[0].setVisible(true);
                context.viewSettings.setGaugesWindowBounds(new Rectangle(100, 100, 1200, 800));
                context.viewSettings.setGaugesInWindow(true);
            });
            SwingUtilities.invokeAndWait(() -> {
                GaugesPanel p = panel[0];
                GaugesWindow window = p.getGaugesWindowForTests();
                JFrame frame = window.getFrameForTests();
                frame.validate();
                assertTrue(window.getShrinkButtonForTests().isEnabled(), "free layout: Shrink works");
                FreeGaugeArea area = p.getFreeArea();
                Dimension firstBefore = area.getItem(0).element.getContent().getSize();
                Dimension secondBefore = area.getItem(1).element.getContent().getSize();
                Point firstOnScreen = area.getItem(0).element.getContent().getLocationOnScreen();
                Rectangle before = frame.getBounds();

                window.getShrinkButtonForTests().doClick(0);
                frame.validate();
                Rectangle after = frame.getBounds();
                assertTrue(after.width < before.width && after.height < before.height, "the window shrinks: " + after);
                assertClose(firstBefore, area.getItem(0).element.getContent().getSize(), "the gauges keep their size");
                assertClose(secondBefore, area.getItem(1).element.getContent().getSize(), "the gauges keep their size");
                Point firstNow = area.getItem(0).element.getContent().getLocationOnScreen();
                assertTrue(Math.abs(firstNow.x - firstOnScreen.x) <= 2 && Math.abs(firstNow.y - firstOnScreen.y) <= 2,
                    "and their place on screen: " + firstOnScreen + " -> " + firstNow);
                java.awt.geom.Rectangle2D.Double used = area.usedBounds();
                assertEquals(0, used.x, 0.01, "no empty space left of the gauges");
                assertEquals(0, used.y, 0.01, "nor above them");
                assertEquals(1, used.getMaxY(), 0.02, "nor below them");

                p.setFreeMode(false);
                assertFalse(window.getShrinkButtonForTests().isEnabled(), "a grid always fills the window");
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (panel[0] != null) {
                    panel[0].destroy();
                }
                if (console[0] != null) {
                    console[0].dispose();
                }
            });
        }
    }

    @Test
    void shrinkRemovesTheEmptySpaceAroundRoundDialsInTallColumns() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        UIContext context = new UIContext();
        // the gauges need their INI definition to draw as dials
        context.iniFileState.setIniFileModelForTest(com.opensr5.ini.IniFileModelMocks.withGauges(
            new com.opensr5.ini.GaugeModel("RPMGauge", "RPMValue",
                com.opensr5.ini.IniValue.ofString("RPM"), com.opensr5.ini.IniValue.ofString("RPM"),
                com.opensr5.ini.IniValue.ofNumeric(0), com.opensr5.ini.IniValue.ofNumeric(8000),
                com.opensr5.ini.IniValue.ofNumeric(0), com.opensr5.ini.IniValue.ofNumeric(0),
                com.opensr5.ini.IniValue.ofNumeric(7000), com.opensr5.ini.IniValue.ofNumeric(7500),
                com.opensr5.ini.IniValue.ofNumeric(0), com.opensr5.ini.IniValue.ofNumeric(0))));
        Node config = new Node();
        config.setProperty("gauges_rows", 1);
        config.setProperty("gauges_cols", 1);
        config.setProperty(GaugeLayout.MODE, GaugeLayout.MODE_FREE);
        config.setProperty(GaugeLayout.FREE_COUNT, 3);
        // a 1 x 3 grid switched to Free: three columns the height of the window, as round dials
        for (int i = 0; i < 3; i++) {
            freeGauge(config, i, i / 3.0, 0, 1 / 3.0, 1);
        }
        GaugesPanel[] panel = new GaugesPanel[1];
        JFrame[] console = new JFrame[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                panel[0] = new GaugesPanel(context, config);
                console[0] = new JFrame();
                console[0].add(panel[0].getContent());
                console[0].setSize(900, 600);
                console[0].setVisible(true);
                context.viewSettings.setGaugesWindowBounds(new Rectangle(100, 100, 900, 760));
                context.viewSettings.setGaugesInWindow(true);
            });
            SwingUtilities.invokeAndWait(() -> {
                GaugesPanel p = panel[0];
                JFrame frame = p.getGaugesWindowForTests().getFrameForTests();
                frame.validate();
                FreeGaugeArea area = p.getFreeArea();
                assertEquals(new java.awt.geom.Rectangle2D.Double(0, 0, 1, 1), area.usedBounds(),
                    "the rectangles fill the window although the dials do not");
                int dialBefore = dialSize(area.getItem(1).element.getContent());
                assertTrue(dialBefore > 0, "the gauges are dials");
                int heightBefore = frame.getHeight();

                p.shrinkGaugesWindow();
                frame.validate();
                assertTrue(frame.getHeight() < heightBefore - 100,
                    "the empty space above and below the dials goes: " + heightBefore + " -> " + frame.getHeight());
                assertTrue(Math.abs(dialSize(area.getItem(1).element.getContent()) - dialBefore) <= 2,
                    "the dials keep their size");
                Dimension gauge = area.getItem(1).element.getContent().getSize();
                assertTrue(Math.abs(gauge.width - gauge.height) <= 3, "a round gauge is now square: " + gauge);
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (panel[0] != null) {
                    panel[0].destroy();
                }
                if (console[0] != null) {
                    console[0].dispose();
                }
            });
        }
    }

    /** The side of the square a round gauge draws its dial in. */
    private static int dialSize(Component component) {
        if (component instanceof com.rusefi.ui.widgets.CircularGauge) {
            Insets insets = ((JComponent) component).getInsets();
            return Math.min(component.getWidth() - insets.left - insets.right,
                component.getHeight() - insets.top - insets.bottom);
        }
        if (component instanceof Container) {
            for (Component child : ((Container) component).getComponents()) {
                int size = dialSize(child);
                if (size >= 0) {
                    return size;
                }
            }
        }
        return -1;
    }

    private static void freeGauge(Node config, int index, double x, double y, double w, double h) {
        Node gauge = config.getChild(GaugeLayout.FREE_ELEMENT + index);
        gauge.setProperty("gauge", "RPMGauge");
        GaugeLayout.setBounds(gauge, new java.awt.geom.Rectangle2D.Double(x, y, w, h));
    }

    private static void assertClose(Dimension expected, Dimension actual, String message) {
        assertTrue(Math.abs(expected.width - actual.width) <= 2 && Math.abs(expected.height - actual.height) <= 2,
            message + ": " + expected + " -> " + actual);
    }

    private static boolean hasGrid(Container container) {
        for (Component child : container.getComponents()) {
            if (child instanceof JPanel && ((JPanel) child).getLayout() instanceof GridLayout) {
                return true;
            }
            if (child instanceof Container && hasGrid((Container) child)) {
                return true;
            }
        }
        return false;
    }
}
