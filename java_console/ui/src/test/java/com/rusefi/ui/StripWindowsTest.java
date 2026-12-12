package com.rusefi.ui;

import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.widgets.TextGaugeStrip;
import com.rusefi.ui.widgets.tune.IndicatorStripSettings;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** [tag:strip_window] A detached strip gets a window of its own, and goes back to its tab when docked. */
class StripWindowsTest {
    private ViewSettings view;
    private IndicatorStripSettings indicators;
    private StripWindows windows;

    @BeforeEach
    void setUp() {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        view = new ViewSettings(new Node());
        indicators = new IndicatorStripSettings(new Node());
        windows = new StripWindows(view, indicators);
    }

    @Test
    void detachingMovesTheStripIntoAWindowAndDockingBringsItBack() throws Exception {
        onEdt(() -> {
            FakeHost host = new FakeHost();
            JPanel tab = new JPanel();
            tab.add(host.content);
            windows.register(ViewSettings.Strip.INDICATORS, host);
            assertNull(windows.getWindowForTests(ViewSettings.Strip.INDICATORS));
            view.setEdge(ViewSettings.Strip.INDICATORS, ViewSettings.Edge.LEFT);

            view.setEdge(ViewSettings.Strip.INDICATORS, ViewSettings.Edge.FLOATING);
            FloatingStripWindow window = windows.getWindowForTests(ViewSettings.Strip.INDICATORS);
            assertNotNull(window);
            assertTrue(window.getDialogForTests().isVisible());
            assertSame(window.getDialogForTests(), SwingUtilities.getWindowAncestor(host.content));
            assertTrue(windows.isHosting(host));
            assertEquals(1, host.changes.get(), "the tab is told, so it keeps polling");

            // the window's own title bar: double-click docks it where it was
            window.dockBack();
            assertEquals(ViewSettings.Edge.LEFT, view.getEdge(ViewSettings.Strip.INDICATORS));
            assertNull(windows.getWindowForTests(ViewSettings.Strip.INDICATORS));
            assertFalse(window.getDialogForTests().isDisplayable(), "the window is gone");
            assertFalse(windows.isHosting(host));
            assertEquals(2, host.changes.get());
            windows.unregister(ViewSettings.Strip.INDICATORS, host);
        });
    }

    @Test
    void closingTheWindowHidesTheStripDockedWhereItWas() throws Exception {
        onEdt(() -> {
            FakeHost host = new FakeHost();
            windows.register(ViewSettings.Strip.TUNING_GAUGES, host);
            view.setEdge(ViewSettings.Strip.TUNING_GAUGES, ViewSettings.Edge.BOTTOM);
            view.setEdge(ViewSettings.Strip.TUNING_GAUGES, ViewSettings.Edge.FLOATING);
            assertEquals(ViewSettings.Edge.BOTTOM, view.getDockedEdge(ViewSettings.Strip.TUNING_GAUGES));

            windows.getWindowForTests(ViewSettings.Strip.TUNING_GAUGES).closeByUser();
            assertFalse(view.isShown(ViewSettings.Part.TUNING_GAUGES));
            assertEquals(ViewSettings.Edge.BOTTOM, view.getEdge(ViewSettings.Strip.TUNING_GAUGES),
                "View > Tuning Gauges brings it back at the bottom");
            assertNull(windows.getWindowForTests(ViewSettings.Strip.TUNING_GAUGES));
            windows.unregister(ViewSettings.Strip.TUNING_GAUGES, host);
        });
    }

    @Test
    void hidingADetachedStripClosesItsWindowUntilShownAgain() throws Exception {
        onEdt(() -> {
            FakeHost host = new FakeHost();
            windows.register(ViewSettings.Strip.INDICATORS, host);
            view.setEdge(ViewSettings.Strip.INDICATORS, ViewSettings.Edge.FLOATING);
            indicators.setStripVisible(false);
            assertNull(windows.getWindowForTests(ViewSettings.Strip.INDICATORS));
            assertEquals(ViewSettings.Edge.FLOATING, view.getEdge(ViewSettings.Strip.INDICATORS));

            indicators.setStripVisible(true);
            assertNotNull(windows.getWindowForTests(ViewSettings.Strip.INDICATORS));
            assertTrue(windows.isHosting(host));
            windows.unregister(ViewSettings.Strip.INDICATORS, host);
            assertNull(windows.getWindowForTests(ViewSettings.Strip.INDICATORS), "no copy left to show");
        });
    }

    @Test
    void oneIndicatorWindowForBothTabs() throws Exception {
        onEdt(() -> {
            FakeHost gauges = new FakeHost();
            FakeHost tuning = new FakeHost();
            windows.register(ViewSettings.Strip.INDICATORS, gauges);
            windows.register(ViewSettings.Strip.INDICATORS, tuning);
            view.setEdge(ViewSettings.Strip.INDICATORS, ViewSettings.Edge.FLOATING);
            assertTrue(windows.isHosting(gauges));
            assertFalse(windows.isHosting(tuning));

            // the Gauges tab goes away: the Tuning tab's copy takes over the window
            windows.unregister(ViewSettings.Strip.INDICATORS, gauges);
            assertTrue(windows.isHosting(tuning));
            assertSame(windows.getWindowForTests(ViewSettings.Strip.INDICATORS).getDialogForTests(),
                SwingUtilities.getWindowAncestor(tuning.content));
            windows.unregister(ViewSettings.Strip.INDICATORS, tuning);
        });
    }

    @Test
    void windowOpensWhereItWasAndIsRemembered() throws Exception {
        onEdt(() -> {
            FakeHost host = new FakeHost();
            windows.register(ViewSettings.Strip.INDICATORS, host);
            Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
            windows.detachAt(ViewSettings.Strip.INDICATORS, new Point(screen.x + 220, screen.y + 110));
            JDialog dialog = windows.getWindowForTests(ViewSettings.Strip.INDICATORS).getDialogForTests();
            assertEquals(new Point(screen.x + 200, screen.y + 100), dialog.getLocation(), "near where it was dropped");
            assertEquals(StripWindows.INDICATORS_SIZE, dialog.getSize());

            view.setEdge(ViewSettings.Strip.INDICATORS, ViewSettings.Edge.TOP);
            view.setEdge(ViewSettings.Strip.INDICATORS, ViewSettings.Edge.FLOATING);
            dialog = windows.getWindowForTests(ViewSettings.Strip.INDICATORS).getDialogForTests();
            assertEquals(new Point(screen.x + 200, screen.y + 100), dialog.getLocation(), "the same place next time");
            windows.unregister(ViewSettings.Strip.INDICATORS, host);
        });
    }

    @Test
    void windowOffEveryScreenIsBroughtBack() {
        assertFalse(FloatingStripWindow.isOnAScreen(new Rectangle(-100000, -100000, 300, 200)));
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        assertTrue(FloatingStripWindow.isOnAScreen(new Rectangle(screen.x + 10, screen.y + 10, 300, 200)));
    }

    @Test
    void droppingAStripAwayFromTheEdgesDetachesIt() throws Exception {
        JFrame[] frame = new JFrame[1];
        try {
            onEdt(() -> {
                JPanel strip = new JPanel();
                strip.setPreferredSize(new Dimension(400, 30));
                JPanel content = new JPanel(new BorderLayout());
                content.add(strip, BorderLayout.NORTH);
                content.add(new JPanel(), BorderLayout.CENTER);
                JLayer<JComponent> layer = StripDragLayer.wrap(content, view, windows,
                    () -> Collections.singletonMap(ViewSettings.Strip.INDICATORS, strip));
                StripDragLayer ui = (StripDragLayer) layer.getUI();
                frame[0] = new JFrame();
                frame[0].add(layer);
                frame[0].setSize(900, 600);
                frame[0].setVisible(true);
                frame[0].validate();
                FakeHost host = new FakeHost(strip, ui);
                windows.register(ViewSettings.Strip.INDICATORS, host);

                ui.startDrag(ViewSettings.Strip.INDICATORS, new Point(800, 10));
                ui.drop(new Point(450, 300));
                assertEquals(ViewSettings.Edge.FLOATING, view.getEdge(ViewSettings.Strip.INDICATORS));
                assertEquals(ViewSettings.Edge.TOP, view.getDockedEdge(ViewSettings.Strip.INDICATORS));
                JDialog dialog = windows.getWindowForTests(ViewSettings.Strip.INDICATORS).getDialogForTests();
                assertSame(dialog, SwingUtilities.getWindowAncestor(strip));
                assertSame(frame[0], dialog.getOwner(), "stays with the console window");

                // the window's title bar dragged over the console's left edge lights it up, and docks there
                Point left = new Point(20, 300);
                SwingUtilities.convertPointToScreen(left, layer);
                assertEquals(ViewSettings.Edge.LEFT, windows.previewDock(ViewSettings.Strip.INDICATORS, left));
                assertEquals(ViewSettings.Edge.LEFT, ui.getTargetForTests());
                windows.endPreview(ViewSettings.Strip.INDICATORS);
                assertNull(ui.getTargetForTests());
                windows.unregister(ViewSettings.Strip.INDICATORS, host);
            });
        } finally {
            onEdt(() -> {
                if (frame[0] != null) {
                    frame[0].dispose();
                }
            });
        }
    }

    @Test
    void stripDetachedAtStartUpOpensWithTheConsoleWindow() throws Exception {
        JFrame[] frame = new JFrame[1];
        JPanel strip = new JPanel();
        FakeHost[] host = new FakeHost[1];
        try {
            onEdt(() -> {
                view.setEdge(ViewSettings.Strip.INDICATORS, ViewSettings.Edge.FLOATING);
                JLayer<JComponent> layer = StripDragLayer.wrap(new JPanel(), view, windows,
                    () -> Collections.singletonMap(ViewSettings.Strip.INDICATORS, strip));
                host[0] = new FakeHost(strip, (StripDragLayer) layer.getUI());
                windows.register(ViewSettings.Strip.INDICATORS, host[0]);
                assertNull(windows.getWindowForTests(ViewSettings.Strip.INDICATORS), "no console window yet");
                frame[0] = new JFrame();
                frame[0].add(layer);
                assertNull(windows.getWindowForTests(ViewSettings.Strip.INDICATORS), "not on screen yet");
                frame[0].setSize(600, 400);
                frame[0].setVisible(true);
            });
            // the console window's opening arrives as an event
            onEdt(() -> { });
            onEdt(() -> {
                FloatingStripWindow window = windows.getWindowForTests(ViewSettings.Strip.INDICATORS);
                assertNotNull(window);
                assertSame(frame[0], window.getDialogForTests().getOwner());
                windows.unregister(ViewSettings.Strip.INDICATORS, host[0]);
            });
        } finally {
            onEdt(() -> {
                if (frame[0] != null) {
                    frame[0].dispose();
                }
            });
        }
    }

    /** Reconnecting rebuilds the Tuning tab: its window closes with the old tab and opens with the new one. */
    @Test
    void rebuiltTuningTabTakesOverTheDetachedGauges() throws Exception {
        JFrame[] frame = new JFrame[1];
        TuningPane[] tuning = new TuningPane[1];
        UIContext context = new UIContext();
        context.viewSettings.bind(new Node());
        try {
            onEdt(() -> {
                tuning[0] = new TuningPane(context, new Node());
                frame[0] = new JFrame();
                frame[0].add(tuning[0].getContent());
                frame[0].setSize(900, 600);
                frame[0].setVisible(true);
            });
            onEdt(() -> { });
            onEdt(() -> {
                context.viewSettings.setEdge(ViewSettings.Strip.TUNING_GAUGES, ViewSettings.Edge.FLOATING);
                FloatingStripWindow window = context.stripWindows.getWindowForTests(ViewSettings.Strip.TUNING_GAUGES);
                assertNotNull(window);
                JComponent oldGauges = tuning[0].getGaugeStripContentForTests();
                assertSame(window.getDialogForTests(), SwingUtilities.getWindowAncestor(oldGauges));

                frame[0].getContentPane().removeAll();
                tuning[0].destroy();
                assertNull(context.stripWindows.getWindowForTests(ViewSettings.Strip.TUNING_GAUGES),
                    "closed with the old tab");

                tuning[0] = new TuningPane(context, new Node());
                frame[0].add(tuning[0].getContent());
                frame[0].validate();
            });
            onEdt(() -> { });
            onEdt(() -> {
                FloatingStripWindow window = context.stripWindows.getWindowForTests(ViewSettings.Strip.TUNING_GAUGES);
                assertNotNull(window, "open again with the new tab");
                assertSame(window.getDialogForTests(),
                    SwingUtilities.getWindowAncestor(tuning[0].getGaugeStripContentForTests()));
                assertEquals(ViewSettings.Edge.FLOATING, context.viewSettings.getEdge(ViewSettings.Strip.TUNING_GAUGES));
            });
        } finally {
            onEdt(() -> {
                if (tuning[0] != null) {
                    tuning[0].destroy();
                }
                if (frame[0] != null) {
                    frame[0].dispose();
                }
            });
        }
    }

    /** A detached Tuning gauge strip in its window: the window's size is the cards' size. */
    @Test
    void detachedGaugeCardsGrowWithTheWindow() throws Exception {
        TextGaugeStrip[] strip = new TextGaugeStrip[1];
        StripWindows.Host[] host = new StripWindows.Host[1];
        JDialog[] dialog = new JDialog[1];
        int[] heights = new int[2];
        try {
            onEdt(() -> {
                strip[0] = new TextGaugeStrip(new UIContext(), new Node());
                host[0] = new FakeHost(strip[0].getContent(), null) {
                    @Override
                    public void fitWindow(int width) {
                        strip[0].fitWidth(width);
                    }

                    @Override
                    public boolean fillsWindowHeight() {
                        return true;
                    }
                };
                windows.register(ViewSettings.Strip.TUNING_GAUGES, host[0]);
                view.setEdge(ViewSettings.Strip.TUNING_GAUGES, ViewSettings.Edge.FLOATING);
                dialog[0] = windows.getWindowForTests(ViewSettings.Strip.TUNING_GAUGES).getDialogForTests();
                // two columns of four
                dialog[0].setSize(380, 300);
            });
            // the window's resize events arrive after the block that resized it
            onEdt(() -> dialog[0].validate());
            onEdt(() -> {
                heights[0] = strip[0].getContent().getComponent(0).getHeight();
                assertTrue(strip[0].getContent().getComponent(0).getWidth() < 200, "two columns");
                dialog[0].setSize(380, 700);
            });
            onEdt(() -> dialog[0].validate());
            onEdt(() -> {
                heights[1] = strip[0].getContent().getComponent(0).getHeight();
                assertTrue(heights[0] > 0);
                assertTrue(heights[1] > heights[0] + 50,
                    "the cards share the taller window: " + heights[0] + " -> " + heights[1]);
                // eight cards in two columns make four rows; the "+" takes no row of its own
                JComponent content = strip[0].getContent();
                int bottom = 0;
                for (Component part : content.getComponents()) {
                    if (part.isVisible() && part.getWidth() > 60) {
                        // a card, not the "+" column or a divider
                        bottom = Math.max(bottom, part.getY() + part.getHeight());
                    }
                }
                assertTrue(bottom >= content.getHeight() - 2, "the last row reaches the bottom of the window");
            });
        } finally {
            onEdt(() -> {
                if (host[0] != null) {
                    windows.unregister(ViewSettings.Strip.TUNING_GAUGES, host[0]);
                }
                if (strip[0] != null) {
                    strip[0].destroy();
                }
            });
        }
    }

    private static void onEdt(Runnable test) throws Exception {
        SwingUtilities.invokeAndWait(test);
    }

    private static class FakeHost implements StripWindows.Host {
        final JComponent content;
        final StripDragLayer target;
        final AtomicInteger changes = new AtomicInteger();

        FakeHost() {
            this(new JPanel(), null);
        }

        FakeHost(JComponent content, StripDragLayer target) {
            this.content = content;
            this.target = target;
        }

        @Override
        public JComponent getStripContent() {
            return content;
        }

        @Override
        public void hostingChanged() {
            changes.incrementAndGet();
        }

        @Override
        public StripDragLayer getDropTarget() {
            return target;
        }
    }
}
