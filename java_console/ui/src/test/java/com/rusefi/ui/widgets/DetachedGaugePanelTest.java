package com.rusefi.ui.widgets;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.awt.geom.Area;
import java.awt.image.BufferedImage;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class DetachedGaugePanelTest {
    @Test
    void repaintClearsTheBufferBehindTransparentEdges() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanelWithListener wrapper = new JPanelWithListener(new BorderLayout());
            CircularGauge gauge = new CircularGauge(0, 100, CircularGaugeTest.model(0, 100, 80, 0));
            wrapper.add(gauge);
            DetachedGaugePanel panel = new DetachedGaugePanel(wrapper, () -> { }, shape -> { });
            panel.setSize(320, 320);
            panel.doLayout();
            wrapper.doLayout();
            BufferedImage reused = new BufferedImage(320, 320, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = reused.createGraphics();
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, 320, 320);
            g.dispose();
            try {
                for (int value : new int[] {44, 80, 0, 44}) {
                    gauge.setValue(value);
                    g = reused.createGraphics();
                    panel.paint(g);
                    g.dispose();
                    BufferedImage fresh = CircularGaugeTest.render(gauge, 320, 320);
                    assertArrayEquals(fresh.getRGB(0, 0, 320, 320, null, 0, 320),
                        reused.getRGB(0, 0, 320, 320, null, 0, 320),
                        "Repainting must preserve the alpha of a fresh render, including every edge pixel");
                }
            } finally {
                panel.dispose();
            }
        });
    }

    @Test
    void nativeMaskPreservesAntialiasedEdgePixels() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanelWithListener wrapper = new JPanelWithListener(new BorderLayout());
            CircularGauge gauge = new CircularGauge(0, 100, CircularGaugeTest.model(0, 100, 80, 0));
            gauge.setValue(44);
            wrapper.add(gauge);
            DetachedGaugePanel panel = new DetachedGaugePanel(wrapper, () -> { }, shape -> { });
            try {
                for (int size : new int[] {320, 333, 600, 1200}) {
                    panel.setSize(size, size);
                    panel.doLayout();
                    wrapper.doLayout();
                    for (double scale : new double[] {1, 1.25, 2}) {
                        int pixels = (int) Math.ceil(size * scale);
                        BufferedImage face = new BufferedImage(pixels, pixels, BufferedImage.TYPE_INT_ARGB);
                        Graphics2D g = face.createGraphics();
                        g.scale(scale, scale);
                        gauge.paint(g);
                        g.dispose();

                        // Native window shaping is a binary clip, without alpha coverage.
                        BufferedImage mask = new BufferedImage(pixels, pixels, BufferedImage.TYPE_BYTE_BINARY);
                        g = mask.createGraphics();
                        g.scale(scale, scale);
                        g.setColor(Color.WHITE);
                        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
                        g.fill(panel.windowShape());
                        g.dispose();
                        int clipped = 0;
                        for (int y = 0; y < pixels; y++) {
                            for (int x = 0; x < pixels; x++) {
                                if ((face.getRGB(x, y) >>> 24) != 0 && (mask.getRGB(x, y) & 0xFFFFFF) == 0) {
                                    clipped++;
                                }
                            }
                        }
                        assertEquals(0, clipped, "The native mask must preserve every painted rim pixel at "
                            + size + "px, scale " + scale);
                    }
                }
            } finally {
                panel.dispose();
            }
        });
    }

    @Test
    void windowShapeIncludesOnlyTheDialAndVisibleCloseButton() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicLong now = new AtomicLong();
            DetachedGaugeHover hover = new DetachedGaugeHover(now::get);
            JPanelWithListener wrapper = new JPanelWithListener(new BorderLayout());
            JLabel gauge = new JLabel("Gauge");
            wrapper.add(gauge);
            AtomicInteger closed = new AtomicInteger();
            DetachedGaugePanel panel = new DetachedGaugePanel(wrapper, closed::incrementAndGet, shape -> { }, hover);
            JButton close = (JButton) panel.getComponent(0);
            try {
                for (int size : new int[] {320, 600, 1200}) {
                    panel.setSize(size, size);
                    panel.doLayout();
                    Shape circle = panel.windowShape();
                    assertTrue(circle.contains(size / 2.0, size / 2.0));
                    assertFalse(circle.contains(0, 0));
                    Area overlap = new Area(circle);
                    overlap.intersect(new Area(close.getBounds()));
                    assertTrue(overlap.isEmpty(), "Close control must be outside the circle");
                    enter(gauge);
                    assertTrue(close.isVisible());
                    assertTrue(panel.windowShape().contains(close.getBounds()));
                    assertFalse(panel.windowShape().contains(0, 0));
                    now.addAndGet(1_000_000_000L);
                    hover.expire();
                    assertFalse(close.isVisible());
                    assertFalse(panel.windowShape().intersects(close.getBounds()));
                }
                enter(gauge);
                close.doClick();
                assertEquals(1, closed.get());
            } finally {
                panel.dispose();
            }
        });
    }

    @Test
    void resizeGripAppearsOnHoverOutsideTheDial() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicLong now = new AtomicLong();
            DetachedGaugeHover hover = new DetachedGaugeHover(now::get);
            JPanelWithListener wrapper = new JPanelWithListener(new BorderLayout());
            JLabel gauge = new JLabel("Gauge");
            wrapper.add(gauge);
            DetachedGaugePanel panel = new DetachedGaugePanel(wrapper, () -> { }, shape -> { }, hover);
            JLabel grip = panel.getResizeGripForTests();
            try {
                for (int size : new int[] {DetachedGaugePanel.MIN_SIZE, 200, 240, 320, 1200}) {
                    panel.setSize(size, size);
                    panel.doLayout();
                    assertFalse(grip.isVisible());
                    assertTrue(grip.getWidth() >= 16, "Grip stays clickable at " + size + "px");
                    Area closeOverlap = new Area(panel.windowShape());
                    closeOverlap.intersect(new Area(panel.getComponent(0).getBounds()));
                    assertTrue(closeOverlap.isEmpty(), "Close control must be outside the circle at " + size + "px");
                    Area overlap = new Area(panel.windowShape());
                    overlap.intersect(new Area(grip.getBounds()));
                    assertTrue(overlap.isEmpty(), "Resize grip must be outside the circle");
                    Rectangle bounds = grip.getBounds();
                    assertTrue(bounds.getMaxX() <= size && bounds.getMaxY() <= size);
                    assertTrue(bounds.x > size / 2 && bounds.y > size / 2, "Grip sits in the bottom-right corner");
                    enter(gauge);
                    assertTrue(grip.isVisible());
                    assertTrue(panel.windowShape().contains(grip.getBounds()));
                    now.addAndGet(1_000_000_000L);
                    hover.expire();
                    assertFalse(grip.isVisible());
                }
            } finally {
                panel.dispose();
            }
            // Only Swing's own tooltip listener may remain.
            for (java.awt.event.MouseListener listener : grip.getMouseListeners()) {
                assertTrue(listener instanceof ToolTipManager, "Disposal must remove the panel's listener");
            }
            assertEquals(0, grip.getMouseWheelListeners().length);
        });
    }

    @Test
    void cardGaugeFillsFreeAspectWindowWithControlsOnTheCard() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicLong now = new AtomicLong();
            DetachedGaugeHover hover = new DetachedGaugeHover(now::get);
            JPanelWithListener wrapper = new JPanelWithListener(new BorderLayout());
            JLabel gauge = new JLabel("Text gauge");
            wrapper.add(gauge);
            DetachedGaugePanel panel = new DetachedGaugePanel(wrapper, () -> { }, shape -> { }, hover, false);
            JButton close = (JButton) panel.getComponent(0);
            JLabel grip = panel.getResizeGripForTests();
            try {
                for (Dimension size : new Dimension[] {
                    new Dimension(DetachedGaugePanel.CARD_MIN_WIDTH, DetachedGaugePanel.CARD_MIN_HEIGHT),
                    new Dimension(220, 120), new Dimension(120, 240), new Dimension(900, 300)}) {
                    panel.setSize(size);
                    panel.doLayout();
                    assertEquals(new Rectangle(0, 0, size.width, size.height), wrapper.getBounds(),
                        "A card gauge keeps the window's aspect ratio");
                    Shape shape = panel.windowShape();
                    assertTrue(shape.contains(size.width / 2.0, size.height / 2.0));
                    assertFalse(shape.contains(0, 0), "Card corners are rounded");
                    enter(gauge);
                    assertTrue(close.isVisible() && grip.isVisible());
                    assertTrue(shape.contains(close.getBounds()) && shape.contains(grip.getBounds()));
                    assertFalse(close.getBounds().intersects(grip.getBounds()));
                    assertTrue(close.getY() < grip.getY() && close.getX() > size.width / 2);
                    now.addAndGet(1_000_000_000L);
                    hover.expire();
                }
            } finally {
                panel.dispose();
            }
        });
    }

    @Test
    void cardSizeIsFreeAspectAndRoundSizeIsSquare() {
        assertEquals(new Dimension(300, 90), DetachedGaugePanel.clampSize(false, 300, 90, null));
        assertEquals(new Dimension(DetachedGaugePanel.CARD_MIN_WIDTH, DetachedGaugePanel.CARD_MIN_HEIGHT),
            DetachedGaugePanel.clampSize(false, 10, 10, null));
        assertEquals(new Dimension(200, 200), DetachedGaugePanel.clampSize(true, 300, 200, null));
    }

    @Test
    void clampSizeKeepsGaugeAboveMinimum() {
        assertEquals(DetachedGaugePanel.MIN_SIZE, DetachedGaugePanel.clampSize(10, null));
        assertEquals(500, DetachedGaugePanel.clampSize(500, null));
    }

    @Test
    void hoverSurvivesGaugeReplacementAndDisposalRemovesListeners() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicLong now = new AtomicLong();
            DetachedGaugeHover hover = new DetachedGaugeHover(now::get);
            JPanelWithListener wrapper = new JPanelWithListener(new BorderLayout());
            JLabel oldGauge = new JLabel("Old gauge");
            wrapper.add(oldGauge);
            DetachedGaugePanel panel = new DetachedGaugePanel(wrapper, () -> { }, shape -> { }, hover);
            panel.setSize(320, 320);
            panel.doLayout();
            JButton close = (JButton) panel.getComponent(0);
            JLabel newGauge = new JLabel("New gauge");
            try {
                wrapper.removeAllChildrenAndListeners();
                assertEquals(0, oldGauge.getMouseListeners().length);
                assertEquals(0, oldGauge.getMouseMotionListeners().length);
                wrapper.add(newGauge);
                enter(newGauge);
                assertTrue(close.isVisible());
                now.set(900_000_000);
                enter(close);
                now.set(1_000_000_000);
                hover.expire();
                assertTrue(close.isVisible(), "Moving from the gauge to its close button renews visibility");
            } finally {
                panel.dispose();
            }
            assertFalse(close.isVisible());
            assertEquals(0, newGauge.getMouseListeners().length);
            assertEquals(0, newGauge.getMouseMotionListeners().length);
            enter(newGauge);
            assertFalse(close.isVisible());
        });
    }

    private static void enter(Component component) {
        component.dispatchEvent(new MouseEvent(component, MouseEvent.MOUSE_ENTERED, 0, 0, 10, 10, 0, false));
    }
}
