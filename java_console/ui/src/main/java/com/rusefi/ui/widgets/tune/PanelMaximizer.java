package com.rusefi.ui.widgets.tune;

import com.formdev.flatlaf.FlatClientProperties;

import javax.swing.*;
import java.awt.*;
import java.awt.event.AWTEventListener;
import java.awt.event.ActionEvent;
import java.awt.event.HierarchyEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * [tag:panel_maximize] Lets one table or curve take the whole Tuning page for a while. Hovering a
 * table or curve that has a divider beside it shows a button in its top-right corner; it hides
 * the panel's neighbours at every level up to the page, except the headers marked {@link #KEEP}, and
 * shows them again on a second click or Esc.
 * Nothing is closed and no edit is lost: the other panels are only hidden.
 * <p>
 * [tag:panel_move] Panels the {@link PanelMover} can move get a grip left of that button: dragging
 * it moves the panel, and its right-click menu resets the page's layout.
 */
final class PanelMaximizer {
    static final int BUTTON_SIZE = 28;
    /** Client property of a header row, such as "About this page", that stays when a panel is maximized. */
    static final String KEEP = "rusefi.keepWhenMaximized";
    private static final int BUTTON_MARGIN = 6;
    private static final int BUTTON_GAP = 4;

    private final JComponent page;
    private final Container root;
    private final JButton button = new JButton();
    private final JButton moveHandle = new JButton(new GripIcon());
    private final PanelMover mover;
    private Runnable onResetPage = () -> { };
    private final Icon maximizeIcon = new CornersIcon(true);
    private final Icon restoreIcon = new CornersIcon(false);
    private final List<Component> hidden = new ArrayList<>();
    private List<JComponent> panels = Collections.emptyList();
    private JComponent hovered;
    private JComponent maximized;
    private Runnable afterRestore = () -> { };
    private final AWTEventListener mouseListener = event -> {
        if (event instanceof MouseEvent && ((MouseEvent) event).getComponent() != null) {
            MouseEvent mouse = (MouseEvent) event;
            Component source = mouse.getComponent();
            onMouse(source, mouse.getPoint());
        }
    };
    private boolean listening;

    /**
     * @param page the scrolled page, where the button is drawn over the panels
     * @param root the page's content, the last level whose children are hidden
     * @param mover moves the page's panels, dragged by their grip
     */
    PanelMaximizer(JComponent page, Container root, PanelMover mover) {
        this.page = page;
        this.root = root;
        this.mover = mover;
        for (JButton tile : new JButton[]{button, moveHandle}) {
            tile.setMargin(new Insets(0, 0, 0, 0));
            // the same small rounded tile as the page's detach button
            tile.putClientProperty(FlatClientProperties.STYLE, "arc: 8; focusWidth: 0; innerFocusWidth: 0");
            tile.setFocusable(false);
            tile.setVisible(false);
            page.add(tile, 0);
        }
        button.addActionListener(e -> {
            if (hovered != null) {
                toggle(hovered);
            }
        });
        moveHandle.setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
        moveHandle.setToolTipText("Drag to move this panel: beside another one, onto it to swap them, "
            + "or to an edge of the page. Right-click to reset the layout");
        moveHandle.getAccessibleContext().setAccessibleName("Move panel");
        MouseAdapter drag = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    showMenu(e);
                } else if (SwingUtilities.isLeftMouseButton(e) && hovered != null) {
                    mover.begin(hovered);
                }
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (mover.isDragging()) {
                    mover.dragTo(SwingUtilities.convertPoint(moveHandle, e.getPoint(), page));
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    showMenu(e);
                } else if (mover.isDragging()) {
                    dropAt(SwingUtilities.convertPoint(moveHandle, e.getPoint(), page));
                }
            }
        };
        moveHandle.addMouseListener(drag);
        moveHandle.addMouseMotionListener(drag);
        page.addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.DISPLAYABILITY_CHANGED) != 0) {
                listen(page.isDisplayable());
            }
        });
        String restoreKey = "restorePanels";
        page.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
            .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), restoreKey);
        page.getActionMap().put(restoreKey, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (mover.isDragging()) {
                    mover.cancel();
                } else {
                    restore();
                }
            }

            @Override
            public boolean isEnabled() {
                // Esc keeps its usual meaning, such as cancelling a cell edit, unless a panel is maximized
                return maximized != null || mover.isDragging();
            }
        });
        updateButton();
    }

    private void listen(boolean listen) {
        if (listen == listening) {
            return;
        }
        listening = listen;
        long mask = AWTEvent.MOUSE_EVENT_MASK | AWTEvent.MOUSE_MOTION_EVENT_MASK;
        if (listen) {
            Toolkit.getDefaultToolkit().addAWTEventListener(mouseListener, mask);
        } else {
            Toolkit.getDefaultToolkit().removeAWTEventListener(mouseListener);
        }
    }

    /** Drops the dragged panel; the grip follows the panel to its new place. */
    void dropAt(Point point) {
        JComponent moved = hovered;
        if (mover.drop(point)) {
            hovered = null;
            updateButton();
            SwingUtilities.invokeLater(() -> {
                hovered = moved;
                updateButton();
            });
        }
    }

    private void showMenu(MouseEvent e) {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem reset = new JMenuItem("Reset layout");
        reset.addActionListener(event -> onResetPage.run());
        menu.add(reset);
        menu.show(e.getComponent(), e.getX(), e.getY());
    }

    /** What "Reset layout" in the grip's menu does: the same as in a divider's menu. */
    void setOnResetPage(Runnable onResetPage) {
        this.onResetPage = onResetPage;
    }

    private void onMouse(Component source, Point point) {
        if (mover.isDragging()) {
            // the grip stays on the panel being moved
            return;
        }
        hover(SwingUtilities.isDescendingFrom(source, page) ? SwingUtilities.convertPoint(source, point, page) : null);
    }

    /** Called after showing the panels again, so settings hidden by their expressions stay hidden. */
    void setAfterRestore(Runnable afterRestore) {
        this.afterRestore = afterRestore;
    }

    /** The tables and curves of the page that can be maximized; set again after panels moved. */
    void setPanels(List<JComponent> panels) {
        this.panels = new ArrayList<>(panels);
        if (hovered != null && !this.panels.contains(hovered) && !mover.isMovable(hovered)) {
            hovered = null;
        }
        updateButton();
    }

    /** Forgets the page, which is being replaced. */
    void clear() {
        hidden.clear();
        panels = Collections.emptyList();
        hovered = null;
        maximized = null;
        mover.clear();
        updateButton();
    }

    JComponent getMaximized() {
        return maximized;
    }

    JButton getButton() {
        return button;
    }

    JButton getMoveHandle() {
        return moveHandle;
    }

    void toggle(JComponent panel) {
        if (maximized == panel) {
            restore();
        } else {
            maximize(panel);
        }
    }

    void maximize(JComponent panel) {
        if (maximized != null) {
            restore();
        }
        mover.cancel();
        maximized = panel;
        hideOthers();
        relayout();
    }

    /** Hides the neighbours again after something, such as a setting's expression, showed one. */
    void reapply() {
        if (maximized != null) {
            hideOthers();
        }
    }

    private void hideOthers() {
        for (Component child = maximized; child != root && child.getParent() != null; child = child.getParent()) {
            for (Component sibling : child.getParent().getComponents()) {
                boolean keep = sibling instanceof JComponent && ((JComponent) sibling).getClientProperty(KEEP) != null;
                if (sibling != child && !keep && sibling.isVisible()) {
                    sibling.setVisible(false);
                    hidden.add(sibling);
                }
            }
        }
    }

    void restore() {
        if (maximized == null) {
            return;
        }
        for (Component component : hidden) {
            component.setVisible(true);
        }
        hidden.clear();
        maximized = null;
        afterRestore.run();
        relayout();
    }

    private void relayout() {
        root.revalidate();
        root.repaint();
        page.revalidate();
        page.repaint();
        updateButton();
    }

    /** Shows the buttons on the panel under {@code point} (page coordinates), or hides them. */
    void hover(Point point) {
        JComponent under = null;
        if (point != null) {
            List<JComponent> candidates = new ArrayList<>(panels);
            candidates.addAll(mover.getPanels());
            for (JComponent panel : candidates) {
                boolean has = panels.contains(panel) || mover.isMovable(panel);
                if (has && (maximized == null || maximized == panel) && shown(panel)
                    && bounds(panel).contains(point)) {
                    under = panel;
                    break;
                }
            }
        }
        if (under != hovered) {
            hovered = under;
            updateButton();
        }
    }

    /** Visible all the way up to the page, which is what matters here even off screen. */
    private boolean shown(Component panel) {
        for (Component c = panel; c != page; c = c.getParent()) {
            if (c == null || !c.isVisible()) {
                return false;
            }
        }
        return true;
    }

    private Rectangle bounds(JComponent panel) {
        return SwingUtilities.convertRectangle(panel.getParent(), panel.getBounds(), page);
    }

    private void updateButton() {
        boolean visible = hovered != null && shown(hovered);
        boolean canMaximize = visible && panels.contains(hovered);
        boolean canMove = visible && maximized == null && mover.isMovable(hovered);
        if (visible) {
            Rectangle panel = bounds(hovered);
            int count = (canMaximize ? 1 : 0) + (canMove ? 1 : 0);
            int width = count * BUTTON_SIZE + Math.max(0, count - 1) * BUTTON_GAP;
            int x = panel.x + panel.width - width - BUTTON_MARGIN;
            int y = panel.y + BUTTON_MARGIN;
            // [tag:detach_button_corner] the page's own corner belongs to its detach button
            Container frame = root.getParent();
            if (frame != null) {
                Rectangle card = SwingUtilities.convertRectangle(frame.getParent(), frame.getBounds(), page);
                Rectangle corner = new Rectangle(card.x + card.width - DetachPanelLayer.CORNER_WIDTH, card.y,
                    DetachPanelLayer.CORNER_WIDTH, DetachPanelLayer.CORNER_WIDTH);
                if (corner.intersects(new Rectangle(x, y, width, BUTTON_SIZE))) {
                    x -= DetachPanelLayer.CORNER_WIDTH;
                }
            }
            if (canMove) {
                moveHandle.setBounds(x, y, BUTTON_SIZE, BUTTON_SIZE);
                x += BUTTON_SIZE + BUTTON_GAP;
            }
            button.setBounds(x, y, BUTTON_SIZE, BUTTON_SIZE);
            boolean isMaximized = maximized == hovered;
            button.setIcon(isMaximized ? restoreIcon : maximizeIcon);
            String text = isMaximized ? "Show the other panels again (Esc)" : "Maximize: give this panel the whole page";
            button.setToolTipText(text);
            button.getAccessibleContext().setAccessibleName(isMaximized ? "Restore panels" : "Maximize panel");
        }
        if (button.isVisible() != canMaximize) {
            button.setVisible(canMaximize);
        }
        if (moveHandle.isVisible() != canMove) {
            moveHandle.setVisible(canMove);
        }
        page.repaint();
    }

    /** Six dots, the usual grip of something that can be dragged. */
    private static final class GripIcon implements Icon {
        @Override
        public int getIconWidth() {
            return 16;
        }

        @Override
        public int getIconHeight() {
            return 16;
        }

        @Override
        public void paintIcon(Component component, Graphics graphics, int x, int y) {
            Graphics2D g2 = (Graphics2D) graphics.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(component.getForeground());
                for (int column = 0; column < 2; column++) {
                    for (int row = 0; row < 3; row++) {
                        g2.fill(new Ellipse2D.Float(x + 4.5f + column * 5, y + 2.5f + row * 4.5f, 2.5f, 2.5f));
                    }
                }
            } finally {
                g2.dispose();
            }
        }
    }

    /** Four corner brackets, pointing out to maximize and in to restore. */
    private static final class CornersIcon implements Icon {
        private final boolean outward;

        CornersIcon(boolean outward) {
            this.outward = outward;
        }

        @Override
        public int getIconWidth() {
            return 16;
        }

        @Override
        public int getIconHeight() {
            return 16;
        }

        @Override
        public void paintIcon(Component component, Graphics graphics, int x, int y) {
            Graphics2D g2 = (Graphics2D) graphics.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                g2.setColor(component.getForeground());
                g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g2.translate(x, y);
                float near = 2.75f;
                float far = 13.25f;
                float arm = 4f;
                Path2D corners = new Path2D.Float();
                for (int corner = 0; corner < 4; corner++) {
                    float cx = (corner & 1) == 0 ? near : far;
                    float cy = (corner & 2) == 0 ? near : far;
                    // outward: the bracket sits at the icon's corner; inward: at the centre's side of it
                    float px = outward ? cx : (cx == near ? near + arm : far - arm);
                    float py = outward ? cy : (cy == near ? near + arm : far - arm);
                    float dx = (cx == near) == outward ? arm : -arm;
                    float dy = (cy == near) == outward ? arm : -arm;
                    corners.moveTo(px + dx, py);
                    corners.lineTo(px, py);
                    corners.lineTo(px, py + dy);
                }
                g2.draw(corners);
            } finally {
                g2.dispose();
            }
        }
    }
}
