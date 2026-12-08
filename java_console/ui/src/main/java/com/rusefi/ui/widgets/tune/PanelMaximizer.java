package com.rusefi.ui.widgets.tune;

import com.formdev.flatlaf.FlatClientProperties;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * [tag:panel_maximize] Lets one table or curve take the whole Tuning page for a while: the
 * maximize button in its header hides the panel's neighbours at every level up to the page, except
 * the headers marked {@link #KEEP}, and shows them again on a second click or Esc. Nothing is
 * closed and no edit is lost: the other panels are only hidden.
 * <p>
 * [tag:panel_move] Panels the {@link PanelMover} can move get a grip in their header: dragging it
 * moves the panel, and its right-click menu resets the page's layout.
 * <p>
 * [tag:panel_header] Both buttons sit in the panel's {@link #ACTIONS} cell at the right end of its
 * title line, always shown: muted, in full colour under the mouse.
 */
final class PanelMaximizer {
    static final int BUTTON_SIZE = 22;
    /** Client property of a header row, such as "About this page", that stays when a panel is maximized. */
    static final String KEEP = "rusefi.keepWhenMaximized";
    /** Client property of a panel: the {@link ActionsCell} in its header that holds its grip and maximize button. */
    static final String ACTIONS = "rusefi.panelActions";
    private static final String MAXIMIZE_NAME = "maximizePanel";
    private static final String MOVE_NAME = "movePanel";

    private final JComponent page;
    private final Container root;
    private final PanelMover mover;
    private final Icon maximizeIcon = new CornersIcon(true);
    private final Icon restoreIcon = new CornersIcon(false);
    private final List<Component> hidden = new ArrayList<>();
    private final Set<ActionsCell> filled = new LinkedHashSet<>();
    private List<JComponent> panels = Collections.emptyList();
    private JComponent maximized;
    private Runnable afterRestore = () -> { };
    private Runnable onResetPage = () -> { };

    /**
     * @param page the scrolled page, where a moved panel's drop area is drawn
     * @param root the page's content, the last level whose children are hidden
     * @param mover moves the page's panels, dragged by their grip
     */
    PanelMaximizer(JComponent page, Container root, PanelMover mover) {
        this.page = page;
        this.root = root;
        this.mover = mover;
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
    }

    /** A header's cell for a panel's grip and maximize button, empty until the page is laid out. */
    ActionsCell createActionsCell() {
        return new ActionsCell(root);
    }

    /** Called after showing the panels again, so settings hidden by their expressions stay hidden. */
    void setAfterRestore(Runnable afterRestore) {
        this.afterRestore = afterRestore;
    }

    /** What "Reset layout" in the grip's menu does: the same as in a divider's menu. */
    void setOnResetPage(Runnable onResetPage) {
        this.onResetPage = onResetPage;
    }

    /**
     * The tables and curves of the page that can be maximized; set again after panels moved. Fills
     * the header cells of these and of the panels the {@link PanelMover} can move.
     */
    void setPanels(List<JComponent> panels) {
        this.panels = new ArrayList<>(panels);
        for (ActionsCell cell : filled) {
            cell.removeAll();
            cell.revalidate();
        }
        filled.clear();
        Set<JComponent> all = new LinkedHashSet<>(mover.getPanels());
        all.addAll(panels);
        for (JComponent panel : all) {
            Object cell = panel.getClientProperty(ACTIONS);
            if (!(cell instanceof ActionsCell)) {
                continue;
            }
            ActionsCell actions = (ActionsCell) cell;
            if (mover.isMovable(panel)) {
                actions.add(createMoveHandle(panel));
            }
            if (this.panels.contains(panel)) {
                actions.add(createMaximizeButton(panel));
            }
            if (actions.getComponentCount() > 0) {
                filled.add(actions);
                actions.revalidate();
                actions.repaint();
            }
        }
        updateButtons();
    }

    /** Forgets the page, which is being replaced. */
    void clear() {
        hidden.clear();
        panels = Collections.emptyList();
        filled.clear();
        maximized = null;
        mover.clear();
    }

    JComponent getMaximized() {
        return maximized;
    }

    /** The maximize button in {@code panel}'s header, or null. */
    static JButton getMaximizeButton(JComponent panel) {
        return find(panel, MAXIMIZE_NAME);
    }

    /** The grip in {@code panel}'s header, or null. */
    static JButton getMoveHandle(JComponent panel) {
        return find(panel, MOVE_NAME);
    }

    private static JButton find(JComponent panel, String name) {
        Object cell = panel.getClientProperty(ACTIONS);
        if (cell instanceof Container) {
            for (Component child : ((Container) cell).getComponents()) {
                if (name.equals(child.getName())) {
                    return (JButton) child;
                }
            }
        }
        return null;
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
        updateButtons();
    }

    /** Maximize or restore icons, and no grips while one panel has the page. */
    private void updateButtons() {
        for (ActionsCell cell : filled) {
            for (Component child : cell.getComponents()) {
                if (MOVE_NAME.equals(child.getName())) {
                    child.setVisible(maximized == null);
                } else if (MAXIMIZE_NAME.equals(child.getName())) {
                    JButton button = (JButton) child;
                    boolean isMaximized = maximized != null && SwingUtilities.isDescendingFrom(button, maximized);
                    button.setIcon(isMaximized ? restoreIcon : maximizeIcon);
                    button.setToolTipText(isMaximized ? "Show the other panels again (Esc)"
                        : "Maximize: give this panel the whole page");
                    button.getAccessibleContext().setAccessibleName(isMaximized ? "Restore panels" : "Maximize panel");
                }
            }
        }
    }

    private JButton createMaximizeButton(JComponent panel) {
        JButton button = headerButton(MAXIMIZE_NAME, maximizeIcon);
        button.addActionListener(e -> toggle(panel));
        return button;
    }

    private JButton createMoveHandle(JComponent panel) {
        JButton grip = headerButton(MOVE_NAME, new GripIcon());
        grip.setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
        grip.setToolTipText("Drag to move this panel: beside another one, onto it to swap them, "
            + "or to an edge of the page. Right-click to reset the layout");
        grip.getAccessibleContext().setAccessibleName("Move panel");
        MouseAdapter drag = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    showMenu(e);
                } else if (SwingUtilities.isLeftMouseButton(e)) {
                    mover.begin(panel);
                }
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (mover.isDragging()) {
                    mover.dragTo(SwingUtilities.convertPoint(grip, e.getPoint(), page));
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    showMenu(e);
                } else if (mover.isDragging()) {
                    mover.drop(SwingUtilities.convertPoint(grip, e.getPoint(), page));
                }
            }
        };
        grip.addMouseListener(drag);
        grip.addMouseMotionListener(drag);
        return grip;
    }

    /** A small borderless button, muted until the mouse is over it. */
    private static JButton headerButton(String name, Icon icon) {
        JButton button = new JButton(icon);
        button.setName(name);
        button.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
        button.setMargin(new Insets(0, 0, 0, 0));
        button.setFocusable(false);
        Dimension size = new Dimension(BUTTON_SIZE, BUTTON_SIZE);
        button.setPreferredSize(size);
        button.setMinimumSize(size);
        button.setMaximumSize(size);
        button.setForeground(TuningStyle.muted());
        button.getModel().addChangeListener(e ->
            button.setForeground(button.getModel().isRollover() || button.getModel().isPressed()
                ? TuningStyle.text() : TuningStyle.muted()));
        return button;
    }

    private void showMenu(MouseEvent e) {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem reset = new JMenuItem("Reset layout");
        reset.addActionListener(event -> onResetPage.run());
        menu.add(reset);
        menu.show(e.getComponent(), e.getX(), e.getY());
    }

    /**
     * The right end of a panel's title line. [tag:detach_button_corner] When it lands in the page's
     * top-right corner, where the detach button appears on hover, it keeps that corner free.
     */
    static final class ActionsCell extends JPanel {
        private final Container root;
        private int reserve;

        ActionsCell(Container root) {
            super(new FlowLayout(FlowLayout.RIGHT, 2, 0));
            this.root = root;
            setOpaque(false);
        }

        int getCornerReserve() {
            return reserve;
        }

        @Override
        public void doLayout() {
            super.doLayout();
            Container frame = root.getParent();
            int wanted = 0;
            if (frame != null && getComponentCount() > 0 && isShowingIn(frame)) {
                Rectangle cell = SwingUtilities.convertRectangle(getParent(), getBounds(), frame);
                int fromRight = frame.getWidth() - (cell.x + cell.width);
                if (cell.y < DetachPanelLayer.CORNER_WIDTH && fromRight < DetachPanelLayer.CORNER_WIDTH) {
                    wanted = DetachPanelLayer.CORNER_WIDTH - fromRight;
                }
            }
            if (wanted != reserve) {
                reserve = wanted;
                setBorder(BorderFactory.createEmptyBorder(0, 0, 0, reserve));
                revalidate();
            }
        }

        private boolean isShowingIn(Container frame) {
            for (Component c = this; c != null; c = c.getParent()) {
                if (c == frame) {
                    return true;
                }
                if (!c.isVisible()) {
                    return false;
                }
            }
            return false;
        }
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
