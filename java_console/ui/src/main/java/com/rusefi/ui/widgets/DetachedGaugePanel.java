package com.rusefi.ui.widgets;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ContainerAdapter;
import java.awt.event.ContainerEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.util.function.Consumer;

/**
 * Transparent detached-window content with a close button and resize grip. A round gauge is a
 * square window shaped to its dial, with the controls in the corners outside the dial; a card
 * gauge (text or bar) fills a free-aspect window shaped to its rounded card, with the controls
 * over the card's corners. The window is undecorated and shaped, so it has no native resize
 * border: the grip (drag) and the mouse wheel resize it instead.
 */
final class DetachedGaugePanel extends JPanel {
    // On small dials the close button and grip shrink to stay outside the circle; see controlSize().
    static final int MIN_SIZE = 160;
    static final int CARD_MIN_WIDTH = 100;
    static final int CARD_MIN_HEIGHT = 60;
    private static final int CARD_CONTROL_MARGIN = 6;
    private static final double WHEEL_STEP = 0.1;
    private static final int CLOSE_SIZE = 28;
    private static final int CLOSE_MARGIN = 4;
    private static final int ANTIALIAS_MARGIN = 2;
    private final JPanelWithListener gaugeWrapper;
    private final boolean round;
    private final JButton closeButton = new JButton(new CloseIcon());
    private final JLabel resizeGrip = new JLabel(new GripIcon());
    private final DetachedGaugeHover hover;
    private final Consumer<Boolean> hoverTarget = this::setCloseVisible;
    private final Consumer<Shape> shapeChanged;
    private boolean disposed;
    private Point pressLocation;
    private Point windowLocation;
    private Window dragWindow;
    private Window resizeWindow;
    private Dimension resizeStartSize;

    private final MouseAdapter mouse = new MouseAdapter() {
        @Override
        public void mouseEntered(MouseEvent event) {
            hovered();
        }

        @Override
        public void mouseMoved(MouseEvent event) {
            hovered();
        }

        @Override
        public void mousePressed(MouseEvent event) {
            if (SwingUtilities.isLeftMouseButton(event) && event.getComponent() == resizeGrip) {
                resizeWindow = SwingUtilities.getWindowAncestor(DetachedGaugePanel.this);
                if (resizeWindow != null) {
                    pressLocation = event.getLocationOnScreen();
                    resizeStartSize = resizeWindow.getSize();
                }
            } else if (SwingUtilities.isLeftMouseButton(event) && event.getComponent() != closeButton) {
                dragWindow = SwingUtilities.getWindowAncestor(DetachedGaugePanel.this);
                if (dragWindow != null) {
                    pressLocation = event.getLocationOnScreen();
                    windowLocation = dragWindow.getLocation();
                }
            }
        }

        @Override
        public void mouseDragged(MouseEvent event) {
            hovered();
            if (resizeWindow != null) {
                Point current = event.getLocationOnScreen();
                int dx = current.x - pressLocation.x;
                int dy = current.y - pressLocation.y;
                // Keep the top-left corner in place; the grip follows the cursor.
                if (round) {
                    int size = Math.min(resizeStartSize.width, resizeStartSize.height) + Math.max(dx, dy);
                    resizeWindow(resizeWindow, size, size, false);
                } else {
                    resizeWindow(resizeWindow, resizeStartSize.width + dx, resizeStartSize.height + dy, false);
                }
            } else if (dragWindow != null) {
                Point current = event.getLocationOnScreen();
                dragWindow.setLocation(windowLocation.x + current.x - pressLocation.x,
                    windowLocation.y + current.y - pressLocation.y);
            }
        }

        @Override
        public void mouseReleased(MouseEvent event) {
            dragWindow = null;
            resizeWindow = null;
        }

        @Override
        public void mouseWheelMoved(MouseWheelEvent event) {
            hovered();
            Window window = SwingUtilities.getWindowAncestor(DetachedGaugePanel.this);
            if (window == null || event.getPreciseWheelRotation() == 0) {
                return;
            }
            // Wheel up grows the gauge, wheel down shrinks it, around its centre.
            double factor = Math.pow(1 + WHEEL_STEP, -event.getPreciseWheelRotation());
            if (round) {
                int size = (int) Math.round(Math.min(window.getWidth(), window.getHeight()) * factor);
                resizeWindow(window, size, size, true);
            } else {
                resizeWindow(window, (int) Math.round(window.getWidth() * factor),
                    (int) Math.round(window.getHeight() * factor), true);
            }
        }
    };

    private final ContainerAdapter gaugeChanges = new ContainerAdapter() {
        @Override
        public void componentAdded(ContainerEvent event) {
            track(event.getChild());
        }

        @Override
        public void componentRemoved(ContainerEvent event) {
            untrack(event.getChild());
        }
    };

    DetachedGaugePanel(JPanelWithListener gaugeWrapper, Runnable closeAction, Consumer<Shape> shapeChanged) {
        this(gaugeWrapper, closeAction, shapeChanged, DetachedGaugeHover.SHARED);
    }

    DetachedGaugePanel(JPanelWithListener gaugeWrapper, Runnable closeAction, Consumer<Shape> shapeChanged,
                       DetachedGaugeHover hover) {
        this(gaugeWrapper, closeAction, shapeChanged, hover, true);
    }

    /** @param round a round dial; otherwise a card gauge (text or bar) */
    DetachedGaugePanel(JPanelWithListener gaugeWrapper, Runnable closeAction, Consumer<Shape> shapeChanged,
                       DetachedGaugeHover hover, boolean round) {
        super(null);
        this.gaugeWrapper = gaugeWrapper;
        this.round = round;
        this.shapeChanged = shapeChanged;
        this.hover = hover;
        setOpaque(false);
        gaugeWrapper.setOpaque(false);
        closeButton.setBorder(BorderFactory.createEmptyBorder());
        closeButton.setContentAreaFilled(false);
        closeButton.setFocusPainted(false);
        closeButton.setToolTipText("Close gauge");
        closeButton.getAccessibleContext().setAccessibleName("Close gauge");
        closeButton.addActionListener(event -> closeAction.run());
        closeButton.setVisible(false);
        resizeGrip.setToolTipText("Drag to resize gauge (or use the mouse wheel)");
        resizeGrip.getAccessibleContext().setAccessibleName("Resize gauge");
        resizeGrip.setCursor(Cursor.getPredefinedCursor(Cursor.SE_RESIZE_CURSOR));
        resizeGrip.setVisible(false);
        add(closeButton);
        add(resizeGrip);
        add(gaugeWrapper);
        track(this);
        track(closeButton);
        track(resizeGrip);
        // Gauge replacement removes the wrapper's own mouse listeners. Follow
        // its children instead, so hover/drag survives a right-click selection.
        gaugeWrapper.addContainerListener(gaugeChanges);
        for (Component child : gaugeWrapper.getComponents()) {
            track(child);
        }
    }

    private void track(Component component) {
        component.addMouseListener(mouse);
        component.addMouseMotionListener(mouse);
        component.addMouseWheelListener(mouse);
    }

    private void untrack(Component component) {
        component.removeMouseListener(mouse);
        component.removeMouseMotionListener(mouse);
        component.removeMouseWheelListener(mouse);
    }

    static int clampSize(int size, Window window) {
        return clampSize(true, size, size, window).width;
    }

    /** Window size for a request: round gauges stay square; both kinds stay between their minimum and the screen. */
    static Dimension clampSize(boolean round, int width, int height, Window window) {
        int maxWidth = Integer.MAX_VALUE;
        int maxHeight = Integer.MAX_VALUE;
        GraphicsConfiguration configuration = window == null ? null : window.getGraphicsConfiguration();
        if (configuration != null) {
            Rectangle screen = configuration.getBounds();
            maxWidth = screen.width;
            maxHeight = screen.height;
        }
        if (round) {
            int max = Math.max(MIN_SIZE, Math.min(maxWidth, maxHeight));
            int size = Math.max(MIN_SIZE, Math.min(max, Math.min(width, height)));
            return new Dimension(size, size);
        }
        return new Dimension(Math.max(CARD_MIN_WIDTH, Math.min(Math.max(CARD_MIN_WIDTH, maxWidth), width)),
            Math.max(CARD_MIN_HEIGHT, Math.min(Math.max(CARD_MIN_HEIGHT, maxHeight), height)));
    }

    static Dimension minimumSize(boolean round) {
        return round ? new Dimension(MIN_SIZE, MIN_SIZE) : new Dimension(CARD_MIN_WIDTH, CARD_MIN_HEIGHT);
    }

    private void resizeWindow(Window window, int width, int height, boolean keepCentre) {
        Dimension size = clampSize(round, width, height, window);
        Dimension old = window.getSize();
        if (size.equals(old)) {
            return;
        }
        if (keepCentre) {
            Point location = window.getLocation();
            window.setBounds(location.x + (old.width - size.width) / 2, location.y + (old.height - size.height) / 2,
                size.width, size.height);
        } else {
            window.setSize(size);
        }
        window.validate();
    }

    private void hovered() {
        if (!disposed) {
            hover.hover(hoverTarget);
        }
    }

    private void setCloseVisible(boolean visible) {
        if (closeButton.isVisible() != visible || resizeGrip.isVisible() != visible) {
            closeButton.setVisible(visible);
            // Keep the grip during a drag so the shaped window does not clip it away.
            resizeGrip.setVisible(visible || resizeWindow != null);
            shapeChanged.accept(windowShape());
            repaint();
        }
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        // Swing may reuse a buffer that still contains an opaque background or
        // the previous antialiased edge. Replace those pixels before painting.
        Window window = SwingUtilities.getWindowAncestor(this);
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setComposite(AlphaComposite.Src);
            g.setColor(window == null ? new Color(0, true) : window.getBackground()); // [tag:fixed_color] transparent
            g.fillRect(0, 0, getWidth(), getHeight());
        } finally {
            g.dispose();
        }
        super.paintComponent(graphics);
    }

    @Override
    public void doLayout() {
        if (!round) {
            gaugeWrapper.setBounds(0, 0, getWidth(), getHeight());
            // Both controls share the right edge, so they must fit one above the other.
            int control = Math.max(1, Math.min(CLOSE_SIZE, (getHeight() - 3 * CARD_CONTROL_MARGIN) / 2));
            int x = getWidth() - control - CARD_CONTROL_MARGIN;
            closeButton.setBounds(x, CARD_CONTROL_MARGIN, control, control);
            resizeGrip.setBounds(x, getHeight() - control - CARD_CONTROL_MARGIN, control, control);
            shapeChanged.accept(windowShape());
            return;
        }
        int size = Math.min(getWidth(), getHeight());
        int x = (getWidth() - size) / 2;
        int y = (getHeight() - size) / 2;
        gaugeWrapper.setBounds(x, y, size, size);
        int control = controlSize(size);
        closeButton.setBounds(x + size - control - CLOSE_MARGIN, y + CLOSE_MARGIN, control, control);
        resizeGrip.setBounds(x + size - control - CLOSE_MARGIN, y + size - control - CLOSE_MARGIN,
            control, control);
        shapeChanged.accept(windowShape());
    }

    /**
     * Largest corner control (up to CLOSE_SIZE) that stays outside the shaped circle: the control's
     * inner corner, (size/2 - control - margin) * sqrt(2) from the centre, must clear the radius.
     */
    static int controlSize(int size) {
        double radius = size / 2.0 + ANTIALIAS_MARGIN;
        int fit = (int) Math.floor(size / 2.0 - radius / Math.sqrt(2) - CLOSE_MARGIN) - 1;
        return Math.max(1, Math.min(CLOSE_SIZE, fit));
    }

    Shape windowShape() {
        if (!round) {
            // The card, its faint shadow included, with the corners rounded like the card's.
            Rectangle card = gaugeWrapper.getBounds();
            double arc = 2 * Math.min(18, 0.14 * Math.min(card.width, card.height));
            return new RoundRectangle2D.Double(card.x, card.y, card.width, card.height, arc, arc);
        }
        Rectangle dial = gaugeWrapper.getBounds();
        // Native shaping is a binary clip. Keep it outside the painted fringe
        // so the gauge's per-pixel alpha controls the smooth visible edge.
        Area shape = new Area(new Ellipse2D.Double(dial.x - ANTIALIAS_MARGIN, dial.y - ANTIALIAS_MARGIN,
            dial.width + 2 * ANTIALIAS_MARGIN, dial.height + 2 * ANTIALIAS_MARGIN));
        if (closeButton.isVisible()) {
            shape.add(new Area(closeButton.getBounds()));
        }
        if (resizeGrip.isVisible()) {
            shape.add(new Area(resizeGrip.getBounds()));
        }
        return shape;
    }

    void dispose() {
        disposed = true;
        dragWindow = null;
        resizeWindow = null;
        hover.remove(hoverTarget);
        gaugeWrapper.removeContainerListener(gaugeChanges);
        for (Component child : gaugeWrapper.getComponents()) {
            untrack(child);
        }
        untrack(this);
        untrack(closeButton);
        untrack(resizeGrip);
    }

    JLabel getResizeGripForTests() {
        return resizeGrip;
    }

    // The control shrinks on small dials; draw the CLOSE_SIZE design scaled to fill it.
    private static void scaleToComponent(Graphics2D g, Component component) {
        double scale = Math.min(component.getWidth(), component.getHeight()) / (double) CLOSE_SIZE;
        if (scale > 0) {
            g.scale(scale, scale);
        }
    }

    private static final class GripIcon implements Icon {
        @Override
        public int getIconWidth() {
            return CLOSE_SIZE;
        }

        @Override
        public int getIconHeight() {
            return CLOSE_SIZE;
        }

        @Override
        public void paintIcon(Component component, Graphics graphics, int x, int y) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                scaleToComponent(g, component);
                g.setColor(GaugeStyle.detachedBackground());
                g.fillRect(0, 0, CLOSE_SIZE, CLOSE_SIZE);
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setStroke(new BasicStroke(2, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.setColor(GaugeStyle.label());
                int end = CLOSE_SIZE - 5;
                for (int offset : new int[] {6, 12, 18}) {
                    g.drawLine(end - offset, end, end, end - offset);
                }
            } finally {
                g.dispose();
            }
        }
    }

    private static final class CloseIcon implements Icon {
        @Override
        public int getIconWidth() {
            return CLOSE_SIZE;
        }

        @Override
        public int getIconHeight() {
            return CLOSE_SIZE;
        }

        @Override
        public void paintIcon(Component component, Graphics graphics, int x, int y) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                scaleToComponent(g, component);
                g.setColor(GaugeStyle.detachedBackground());
                g.fillRect(0, 0, CLOSE_SIZE, CLOSE_SIZE);
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setStroke(new BasicStroke(2));
                g.setColor(GaugeStyle.detachedClose());
                g.drawRect(1, 1, CLOSE_SIZE - 3, CLOSE_SIZE - 3);
                g.drawLine(8, 8, 20, 20);
                g.drawLine(20, 8, 8, 20);
            } finally {
                g.dispose();
            }
        }
    }
}
