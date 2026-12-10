package com.rusefi.ui;

import com.rusefi.ui.widgets.SideStripHolder;
import com.rusefi.ui.widgets.tune.TuningStyle;

import javax.swing.*;
import javax.swing.plaf.LayerUI;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.util.Map;
import java.util.function.Supplier;

/**
 * [tag:strip_drag] Moves a tab's dockable strips by dragging. While the mouse is over a docked strip a grip
 * shows in the strip's top-right corner; dragging it lights up the window edges, and letting go over one
 * docks the strip there. Letting go anywhere else, in the middle or outside the window, detaches the strip
 * into a window of its own ({@link StripWindows}); dragging that window's title bar over the tab lights up
 * the edges here too.
 * <p>
 * The grip is a button on the layer's glass pane, so pressing it never reaches a chip under it.
 * <p>
 * The Tuning tab's settings menu moves the same way, but only between the left and right edges, and never
 * detaches: its grip shows in a slot of its header ({@link #setMenu}).
 */
public final class StripDragLayer extends LayerUI<JComponent> {
    static final int GRIP_SIZE = 18;
    static final String CANCEL_DRAG = "cancelStripDrag";
    static final String MENU_TITLE = "Settings menu";
    private static final String STRIP_TOOLTIP =
        "Drag to an edge of the window to dock it there, or anywhere else to detach it";
    private static final String MENU_TOOLTIP = "Drag to the left or right edge of the window to move the menu there";
    private static final int GRIP_MARGIN = 2;
    /** The most room an edge's drop zone takes; on a small window it takes a fifth of the size. */
    static final int SIDE_ZONE = 160;
    static final int END_ZONE = 90;

    private final ViewSettings view;
    /** Opens the window of a strip dropped away from the edges; null where strips cannot be detached. */
    private final StripWindows windows;
    /** The strips this tab shows, each the component the strip lays its content in. */
    private final Supplier<Map<ViewSettings.Strip, JComponent>> strips;
    private final JButton grip = new JButton(new GripIcon());
    private JLayer<JComponent> layer;
    /** The strip the grip belongs to, while it shows. */
    private ViewSettings.Strip hovered;
    private ViewSettings.Strip dragged;
    private Point dragPoint;
    private ViewSettings.Edge target;
    /** A floating strip window's title bar is being dragged over this tab. */
    private boolean previewFromOutside;
    /** The settings menu and the room in its header for the grip; null on a tab without one. */
    private JComponent menu;
    private JComponent menuSlot;
    private java.util.function.Consumer<ViewSettings.Edge> moveMenu;
    private boolean menuHovered;
    private boolean menuDragged;

    private StripDragLayer(ViewSettings view, StripWindows windows, Supplier<Map<ViewSettings.Strip, JComponent>> strips) {
        this.view = view;
        this.windows = windows;
        this.strips = strips;
    }

    /** Wraps a tab's content so its strips can be dragged to another edge, or away to a window of their own. */
    public static JLayer<JComponent> wrap(JComponent content, ViewSettings view, StripWindows windows,
                                          Supplier<Map<ViewSettings.Strip, JComponent>> strips) {
        StripDragLayer ui = new StripDragLayer(view, windows, strips);
        JLayer<JComponent> layer = new JLayer<>(content, ui);
        ui.layer = layer;
        ui.installGrip();
        ui.installCancelKey();
        return layer;
    }

    /** Esc while dragging puts the strip back; at any other time Esc goes on to whoever else wants it. */
    private void installCancelKey() {
        Action cancel = new AbstractAction() {
            @Override
            public boolean isEnabled() {
                return isDragging() && !previewFromOutside;
            }

            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                cancelDrag();
            }
        };
        layer.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
            .put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0), CANCEL_DRAG);
        layer.getActionMap().put(CANCEL_DRAG, cancel);
    }

    /** Ends a drag without moving the strip; the mouse button let go afterwards does nothing. */
    void cancelDrag() {
        if (!isDragging() || previewFromOutside) {
            return;
        }
        dragged = null;
        menuDragged = false;
        dragPoint = null;
        target = null;
        layer.repaint();
    }

    private void installGrip() {
        grip.setBorder(BorderFactory.createEmptyBorder());
        grip.setContentAreaFilled(false);
        grip.setFocusable(false);
        grip.setRolloverEnabled(true);
        grip.setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
        grip.setToolTipText(STRIP_TOOLTIP);
        grip.getAccessibleContext().setAccessibleName("Move strip");
        grip.setVisible(false);
        MouseAdapter drag = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e)) {
                    return;
                }
                if (hovered != null) {
                    startDrag(hovered, toLayer(e));
                } else if (menuHovered) {
                    startMenuDrag(toLayer(e));
                }
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                dragTo(toLayer(e));
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                drop(toLayer(e));
            }
        };
        grip.addMouseListener(drag);
        grip.addMouseMotionListener(drag);
        JPanel glass = layer.getGlassPane();
        // a JLayer glass pane starts hidden; empty, it still lets every click through to the strips
        glass.setVisible(true);
        glass.setLayout(null);
        glass.add(grip);
    }

    private Point toLayer(MouseEvent e) {
        return SwingUtilities.convertPoint(e.getComponent(), e.getPoint(), layer);
    }

    @Override
    public void installUI(JComponent c) {
        super.installUI(c);
        ((JLayer<?>) c).setLayerEventMask(AWTEvent.MOUSE_EVENT_MASK | AWTEvent.MOUSE_MOTION_EVENT_MASK);
    }

    @Override
    public void uninstallUI(JComponent c) {
        ((JLayer<?>) c).setLayerEventMask(0);
        super.uninstallUI(c);
    }

    @Override
    protected void processMouseEvent(MouseEvent e, JLayer<? extends JComponent> l) {
        track(e);
    }

    @Override
    protected void processMouseMotionEvent(MouseEvent e, JLayer<? extends JComponent> l) {
        track(e);
    }

    /** Shows the grip on the strip under the mouse; entering a chip fires too, so ask where the mouse is. */
    private void track(MouseEvent e) {
        if (isDragging() || e.getComponent() == null) {
            return;
        }
        Point point = SwingUtilities.convertPoint(e.getComponent(), e.getPoint(), layer);
        showGripAt(layer.contains(point) ? point : null);
    }

    void showGripAt(Point point) {
        ViewSettings.Strip found = null;
        Rectangle box = null;
        if (point != null) {
            for (Map.Entry<ViewSettings.Strip, JComponent> entry : strips.get().entrySet()) {
                Rectangle bounds = boxOf(entry.getValue());
                if (bounds != null && bounds.contains(point)) {
                    found = entry.getKey();
                    box = bounds;
                    break;
                }
            }
        }
        hovered = found;
        menuHovered = false;
        if (found == null) {
            Rectangle slot = point != null ? menuSlotAt(point) : null;
            if (slot == null) {
                grip.setVisible(false);
                return;
            }
            menuHovered = true;
            grip.setToolTipText(MENU_TOOLTIP);
            grip.getAccessibleContext().setAccessibleName("Move settings menu");
            grip.setBounds(slot.x + (slot.width - GRIP_SIZE) / 2, slot.y + (slot.height - GRIP_SIZE) / 2,
                GRIP_SIZE, GRIP_SIZE);
            if (!grip.isVisible()) {
                grip.setVisible(true);
            }
            grip.repaint();
            return;
        }
        grip.setToolTipText(STRIP_TOOLTIP);
        grip.getAccessibleContext().setAccessibleName("Move strip");
        int right = box.x + box.width - GRIP_MARGIN;
        if (view.getEdge(found) == ViewSettings.Edge.LEFT) {
            // keep clear of the width handle on the strip's right
            right -= 5;
        }
        grip.setBounds(right - GRIP_SIZE, box.y + GRIP_MARGIN, GRIP_SIZE, GRIP_SIZE);
        if (!grip.isVisible()) {
            grip.setVisible(true);
        }
        grip.repaint();
    }

    /** Where a strip is drawn, in layer coordinates; a side strip counts its whole column. */
    private Rectangle boxOf(JComponent content) {
        // a detached strip sits in its own window, not in this tab
        if (content == null || !content.isShowing() || !content.isVisible()
            || !SwingUtilities.isDescendingFrom(content, layer)) {
            return null;
        }
        Component box = SwingUtilities.getAncestorOfClass(SideStripHolder.class, content);
        if (box == null) {
            box = content;
        }
        if (box.getWidth() <= 0 || box.getHeight() <= 0) {
            return null;
        }
        return SwingUtilities.convertRectangle(box.getParent(), box.getBounds(), layer);
    }

    /**
     * Lets the settings menu be dragged to the other side; its grip shows in {@code slot} while over the
     * menu, and a drop on the left or right edge calls {@code moveTo} with that edge.
     */
    public void setMenu(JComponent menu, JComponent slot, java.util.function.Consumer<ViewSettings.Edge> moveTo) {
        this.menu = menu;
        this.menuSlot = slot;
        this.moveMenu = moveTo;
    }

    /** The grip's slot in layer coordinates when {@code point} is over the settings menu. */
    private Rectangle menuSlotAt(Point point) {
        Rectangle box = menu != null ? boxOf(menu) : null;
        if (box == null || !box.contains(point) || !menuSlot.isShowing()) {
            return null;
        }
        return SwingUtilities.convertRectangle(menuSlot.getParent(), menuSlot.getBounds(), layer);
    }

    /** The settings menu's grip is being dragged. */
    boolean isMenuDragged() {
        return menuDragged;
    }

    private boolean isDragging() {
        return dragged != null || menuDragged;
    }

    void startMenuDrag(Point point) {
        menuDragged = true;
        dragPoint = point;
        target = sideAt(point, layer.getWidth(), layer.getHeight());
        grip.setVisible(false);
        layer.repaint();
    }

    void startDrag(ViewSettings.Strip strip, Point point) {
        dragged = strip;
        dragPoint = point;
        target = edgeAt(point, layer.getWidth(), layer.getHeight());
        grip.setVisible(false);
        layer.repaint();
    }

    void dragTo(Point point) {
        if (!isDragging()) {
            return;
        }
        dragPoint = point;
        target = menuDragged ? sideAt(point, layer.getWidth(), layer.getHeight())
            : edgeAt(point, layer.getWidth(), layer.getHeight());
        layer.repaint();
    }

    /** Docks the dragged strip at the edge under {@code point}, or detaches it anywhere else. */
    void drop(Point point) {
        if (menuDragged) {
            ViewSettings.Edge side = sideAt(point, layer.getWidth(), layer.getHeight());
            menuDragged = false;
            dragPoint = null;
            target = null;
            layer.repaint();
            // anywhere but a side leaves the menu where it is
            if (side != null && moveMenu != null) {
                moveMenu.accept(side);
            }
            return;
        }
        if (dragged == null) {
            return;
        }
        ViewSettings.Strip strip = dragged;
        ViewSettings.Edge edge = edgeAt(point, layer.getWidth(), layer.getHeight());
        dragged = null;
        dragPoint = null;
        target = null;
        layer.repaint();
        if (edge != null) {
            view.setEdge(strip, edge);
        } else if (windows != null && layer.isShowing()) {
            Point screen = new Point(point);
            SwingUtilities.convertPointToScreen(screen, layer);
            windows.detachAt(strip, screen);
        }
    }

    public JLayer<JComponent> getLayer() {
        return layer;
    }

    /**
     * A floating window of {@code strip} is dragged with the pointer at {@code screenPoint}: lights up the
     * edge under it when this tab is showing there.
     *
     * @return that edge, or null when the pointer is not over an edge of this tab
     */
    ViewSettings.Edge previewFromOutside(ViewSettings.Strip strip, Point screenPoint) {
        if (!layer.isShowing() || !strips.get().containsKey(strip)) {
            endPreviewFromOutside();
            return null;
        }
        Point point = new Point(screenPoint);
        SwingUtilities.convertPointFromScreen(point, layer);
        ViewSettings.Edge edge = edgeAt(point, layer.getWidth(), layer.getHeight());
        if (edge == null && !layer.contains(point)) {
            endPreviewFromOutside();
            return null;
        }
        previewFromOutside = true;
        dragged = strip;
        dragPoint = null;
        target = edge;
        layer.repaint();
        return edge;
    }

    void endPreviewFromOutside() {
        if (previewFromOutside) {
            previewFromOutside = false;
            dragged = null;
            target = null;
            layer.repaint();
        }
    }

    /**
     * The edge whose drop zone holds {@code point}; the side zones run the full height. Null in the middle
     * and outside the window.
     */
    static ViewSettings.Edge edgeAt(Point point, int width, int height) {
        if (point == null || point.x < 0 || point.y < 0 || point.x >= width || point.y >= height) {
            return null;
        }
        int side = Math.min(SIDE_ZONE, width / 5);
        int end = Math.min(END_ZONE, height / 5);
        if (point.x < side) {
            return ViewSettings.Edge.LEFT;
        }
        if (point.x >= width - side) {
            return ViewSettings.Edge.RIGHT;
        }
        if (point.y < end) {
            return ViewSettings.Edge.TOP;
        }
        if (point.y >= height - end) {
            return ViewSettings.Edge.BOTTOM;
        }
        return null;
    }

    /** Like {@link #edgeAt}, but only the left and right zones count: where the settings menu can go. */
    static ViewSettings.Edge sideAt(Point point, int width, int height) {
        ViewSettings.Edge edge = edgeAt(point, width, height);
        return edge != null && edge.isSide() ? edge : null;
    }

    static Rectangle zoneOf(ViewSettings.Edge edge, int width, int height) {
        int side = Math.min(SIDE_ZONE, width / 5);
        int end = Math.min(END_ZONE, height / 5);
        switch (edge) {
            case LEFT:
                return new Rectangle(0, 0, side, height);
            case RIGHT:
                return new Rectangle(width - side, 0, side, height);
            case TOP:
                return new Rectangle(side, 0, width - 2 * side, end);
            default:
                return new Rectangle(side, height - end, width - 2 * side, end);
        }
    }

    @Override
    public void paint(Graphics g, JComponent c) {
        super.paint(g, c);
        if (!isDragging()) {
            return;
        }
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Color accent = TuningStyle.color("Component.accentColor", new Color(0x2457C5));
            int width = c.getWidth();
            int height = c.getHeight();
            for (ViewSettings.Edge edge : ViewSettings.Edge.values()) {
                if (edge == ViewSettings.Edge.FLOATING || menuDragged && !edge.isSide()) {
                    continue;
                }
                Rectangle zone = zoneOf(edge, width, height);
                zone.grow(-3, -3);
                boolean lit = edge == target;
                g2.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), lit ? 70 : 20));
                g2.fillRoundRect(zone.x, zone.y, zone.width, zone.height, 10, 10);
                g2.setColor(accent);
                g2.setStroke(lit ? new BasicStroke(2f)
                    : new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 1f, new float[]{5f, 4f}, 0f));
                g2.drawRoundRect(zone.x, zone.y, zone.width, zone.height, 10, 10);
                if (lit) {
                    paintLabel(g2, (menuDragged ? "Move " : "Dock ") + edge.getLabel().toLowerCase(), zone, accent);
                }
            }
            if (dragPoint != null) {
                paintGhost(g2, dragPoint, accent, width, height);
            }
        } finally {
            g2.dispose();
        }
    }

    private static void paintLabel(Graphics2D g2, String text, Rectangle zone, Color accent) {
        FontMetrics metrics = g2.getFontMetrics();
        int w = metrics.stringWidth(text) + 16;
        int h = metrics.getHeight() + 6;
        int x = zone.x + (zone.width - w) / 2;
        // near the zone's top, clear of the name that follows the pointer through the middle
        int y = zone.y + Math.min(12, Math.max(0, (zone.height - h) / 2));
        g2.setColor(accent);
        g2.fillRoundRect(x, y, w, h, 8, 8);
        // [tag:fixed_color] white on the accent in both themes
        g2.setColor(Color.WHITE);
        g2.drawString(text, x + 8, y + 3 + metrics.getAscent());
    }

    /** The name of the dragged strip, following the pointer; kept whole inside the tab. */
    private void paintGhost(Graphics2D g2, Point point, Color accent, int width, int height) {
        String text = menuDragged ? MENU_TITLE : dragged.getTitle();
        FontMetrics metrics = g2.getFontMetrics();
        int w = metrics.stringWidth(text) + 16;
        int h = metrics.getHeight() + 6;
        Rectangle ghost = ghostBounds(point, w, h, width, height);
        int x = ghost.x;
        int y = ghost.y;
        Color background = UIManager.getColor("Panel.background");
        g2.setColor(background != null ? background : Color.WHITE);
        g2.fillRoundRect(x, y, w, h, 8, 8);
        g2.setColor(accent);
        g2.drawRoundRect(x, y, w, h, 8, 8);
        Color text1 = UIManager.getColor("Label.foreground");
        g2.setColor(text1 != null ? text1 : Color.BLACK);
        g2.drawString(text, x + 8, y + 3 + metrics.getAscent());
    }

    /** Right of and below the pointer, or left of / above it where that would leave the tab. */
    static Rectangle ghostBounds(Point point, int w, int h, int width, int height) {
        int x = point.x + 12;
        if (x + w > width - 1) {
            x = point.x - 12 - w;
        }
        int y = point.y + 12;
        if (y + h > height - 1) {
            y = point.y - 12 - h;
        }
        return new Rectangle(Math.max(0, x), Math.max(0, y), w, h);
    }

    JButton getGripForTests() {
        return grip;
    }

    ViewSettings.Strip getHoveredForTests() {
        return hovered;
    }

    boolean isMenuHoveredForTests() {
        return menuHovered;
    }

    ViewSettings.Edge getTargetForTests() {
        return target;
    }

    /** Six dots on a soft tile, the usual grip of something that can be dragged. */
    private static final class GripIcon implements Icon {
        @Override
        public int getIconWidth() {
            return GRIP_SIZE;
        }

        @Override
        public int getIconHeight() {
            return GRIP_SIZE;
        }

        @Override
        public void paintIcon(Component component, Graphics graphics, int x, int y) {
            Graphics2D g2 = (Graphics2D) graphics.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                boolean rollover = component instanceof AbstractButton
                    && ((AbstractButton) component).getModel().isRollover();
                Color tile = UIManager.getColor(rollover ? "Button.hoverBackground" : "Button.background");
                g2.setColor(tile != null ? tile : new Color(0xE9EDF3));
                g2.fillRoundRect(x, y, GRIP_SIZE, GRIP_SIZE, 5, 5);
                Color border = UIManager.getColor("Component.borderColor");
                g2.setColor(border != null ? border : Color.LIGHT_GRAY);
                g2.drawRoundRect(x, y, GRIP_SIZE - 1, GRIP_SIZE - 1, 5, 5);
                Color dots = UIManager.getColor("Label.foreground");
                g2.setColor(dots != null ? dots : Color.DARK_GRAY);
                for (int column = 0; column < 2; column++) {
                    for (int row = 0; row < 3; row++) {
                        g2.fill(new Ellipse2D.Float(x + 5.5f + column * 5, y + 3.5f + row * 4.5f, 2.5f, 2.5f));
                    }
                }
            } finally {
                g2.dispose();
            }
        }
    }
}
