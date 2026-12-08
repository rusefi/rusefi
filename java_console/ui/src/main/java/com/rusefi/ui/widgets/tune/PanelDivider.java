package com.rusefi.ui.widgets.tune;

import javax.accessibility.AccessibleContext;
import javax.accessibility.AccessibleRole;
import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.KeyStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/**
 * [tag:panel_dividers] A bar between two Tuning panels that gives one of them room from the other:
 * drag it, or focus it and use the arrow keys. A double-click gives every panel in the row or
 * column its natural share again, and its right-click menu resets the whole page.
 * [tag:panel_sizes] Every change is reported, so the page remembers its sizes.
 */
final class PanelDivider extends JComponent {
    static final int THICKNESS = 8;
    /** A panel is never dragged smaller than this. */
    static final int MIN_PANEL = 60;
    /** How far one arrow key press moves the divider. */
    static final int KEY_STEP = 16;
    private static final int GRIP_LENGTH = 28;
    private static final int GRIP_WIDTH = 4;

    /** True between panels side by side, false between panels one above the other. */
    private final boolean betweenColumns;
    private boolean hover;
    private int pressAt;
    private int startBefore;
    private int startAfter;
    private Runnable onChange = () -> { };
    private Runnable onResetPage = () -> { };

    PanelDivider(boolean betweenColumns) {
        this.betweenColumns = betweenColumns;
        setAlignmentX(Component.LEFT_ALIGNMENT);
        setFocusable(true);
        setCursor(Cursor.getPredefinedCursor(betweenColumns ? Cursor.E_RESIZE_CURSOR : Cursor.N_RESIZE_CURSOR));
        setToolTipText("Drag to resize the panels; double-click to reset; right-click to reset the whole page");
        MouseAdapter mouse = new MouseAdapter() {
            private boolean moving;

            @Override
            public void mousePressed(MouseEvent e) {
                if (showMenu(e)) {
                    return;
                }
                requestFocusInWindow();
                pressAt = position(e);
                moving = false;
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (showMenu(e)) {
                    return;
                }
                if (moving) {
                    moving = false;
                    onChange.run();
                }
            }

            private boolean showMenu(MouseEvent e) {
                if (!e.isPopupTrigger()) {
                    return false;
                }
                menu().show(PanelDivider.this, e.getX(), e.getY());
                return true;
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (!moving) {
                    // a click alone keeps the natural sizes
                    moving = true;
                    begin();
                }
                resizeFromStart(position(e) - pressAt);
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    reset();
                }
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                hover = true;
                repaint();
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hover = false;
                repaint();
            }

            private int position(MouseEvent e) {
                // on screen, since the divider itself moves while it is dragged
                return betweenColumns ? e.getXOnScreen() : e.getYOnScreen();
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        addFocusListener(new FocusAdapter() {
            @Override
            public void focusGained(FocusEvent e) {
                repaint();
            }

            @Override
            public void focusLost(FocusEvent e) {
                repaint();
            }
        });
        bindKey(betweenColumns ? KeyEvent.VK_LEFT : KeyEvent.VK_UP, -KEY_STEP);
        bindKey(betweenColumns ? KeyEvent.VK_RIGHT : KeyEvent.VK_DOWN, KEY_STEP);
    }

    @Override
    public AccessibleContext getAccessibleContext() {
        // a plain JComponent has none
        if (accessibleContext == null) {
            accessibleContext = new AccessibleJComponent() {
                @Override
                public AccessibleRole getAccessibleRole() {
                    return AccessibleRole.SPLIT_PANE;
                }
            };
            accessibleContext.setAccessibleName("Resize panels");
        }
        return accessibleContext;
    }

    private void bindKey(int key, int step) {
        String name = "movePanelDivider" + step;
        getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key, 0), name);
        getActionMap().put(name, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                moveBy(step);
            }
        });
    }

    boolean isBetweenColumns() {
        return betweenColumns;
    }

    /** Called after each move or reset, once the new sizes are stored on the panels. */
    void setOnChange(Runnable onChange) {
        this.onChange = onChange;
    }

    void setOnResetPage(Runnable onResetPage) {
        this.onResetPage = onResetPage;
    }

    JPopupMenu menu() {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem reset = new JMenuItem("Reset layout");
        reset.setToolTipText("Every panel on this page back to its natural size");
        reset.addActionListener(e -> onResetPage.run());
        menu.add(reset);
        return menu;
    }

    /**
     * Only between two shown panels: a panel hidden by its setting leaves two dividers next to
     * each other, and only the first of them stays.
     */
    boolean isActive() {
        Container parent = getParent();
        if (parent == null || neighbour(1) == null) {
            return false;
        }
        Component[] children = parent.getComponents();
        for (int i = java.util.Arrays.asList(children).indexOf(this) - 1; i >= 0; i--) {
            if (children[i] instanceof PanelDivider) {
                return false;
            }
            if (children[i].isVisible()) {
                return true;
            }
        }
        return false;
    }

    /** The nearest shown panel on one side, past hidden panels and other dividers. */
    private Component neighbour(int direction) {
        Container parent = getParent();
        if (parent == null) {
            return null;
        }
        Component[] children = parent.getComponents();
        int index = java.util.Arrays.asList(children).indexOf(this);
        for (int i = index + direction; i >= 0 && i < children.length; i += direction) {
            if (children[i].isVisible() && !(children[i] instanceof PanelDivider)) {
                return children[i];
            }
        }
        return null;
    }

    /** Moves the divider as an arrow key does, by {@code delta} pixels from where it is. */
    void moveBy(int delta) {
        begin();
        resizeFromStart(delta);
        onChange.run();
    }

    /** Takes the panels' current sizes as the start of a move. */
    private void begin() {
        if (!isActive()) {
            return;
        }
        Component before = neighbour(-1);
        Component after = neighbour(1);
        if (before == null || after == null) {
            return;
        }
        startBefore = size(before);
        startAfter = size(after);
        // tables and curves keep their current shares while two of them trade room
        for (Component child : getParent().getComponents()) {
            if (child.isVisible() && FillHeight.grows(child)) {
                ((JComponent) child).putClientProperty(FillHeight.WEIGHT, (double) size(child));
            }
        }
    }

    private void resizeFromStart(int delta) {
        if (!isActive()) {
            return;
        }
        Component before = neighbour(-1);
        Component after = neighbour(1);
        if (before == null || after == null) {
            return;
        }
        int total = startBefore + startAfter;
        int minBefore = minimum(before);
        int minAfter = minimum(after);
        if (total < minBefore + minAfter) {
            return;
        }
        int newBefore = Math.max(minBefore, Math.min(total - minAfter, startBefore + delta));
        store(before, newBefore);
        store(after, total - newBefore);
        getParent().revalidate();
        getParent().repaint();
    }

    /** Back to the natural sizes of every panel beside this divider's. */
    void reset() {
        for (Component child : getParent().getComponents()) {
            if (child instanceof JComponent) {
                ((JComponent) child).putClientProperty(FillHeight.WEIGHT, null);
                ((JComponent) child).putClientProperty(FillHeight.SIZE, null);
            }
        }
        getParent().revalidate();
        getParent().repaint();
        onChange.run();
    }

    private static void store(Component panel, int size) {
        JComponent component = (JComponent) panel;
        if (FillHeight.grows(panel)) {
            component.putClientProperty(FillHeight.WEIGHT, (double) size);
        } else {
            component.putClientProperty(FillHeight.SIZE, size);
        }
    }

    private int size(Component panel) {
        return betweenColumns ? panel.getWidth() : panel.getHeight();
    }

    private int minimum(Component panel) {
        return Math.max(MIN_PANEL, FillHeight.along(panel.getMinimumSize(), betweenColumns));
    }

    @Override
    public Dimension getPreferredSize() {
        int thickness = isActive() ? THICKNESS : 0;
        return betweenColumns ? new Dimension(thickness, 0) : new Dimension(0, thickness);
    }

    @Override
    public Dimension getMinimumSize() {
        return getPreferredSize();
    }

    @Override
    public Dimension getMaximumSize() {
        int thickness = isActive() ? THICKNESS : 0;
        return betweenColumns ? new Dimension(thickness, Integer.MAX_VALUE) : new Dimension(Integer.MAX_VALUE, thickness);
    }

    @Override
    protected void paintComponent(Graphics g) {
        if (!isActive()) {
            return;
        }
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            boolean highlighted = hover || isFocusOwner();
            Color accent = TuningStyle.color("Component.accentColor", new Color(0x2457C5));
            if (highlighted) {
                g2.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 60));
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 6, 6);
            }
            g2.setColor(highlighted ? accent : TuningStyle.color("Component.borderColor", new Color(0xA7B1BF)));
            int length = Math.min(GRIP_LENGTH, betweenColumns ? getHeight() : getWidth());
            if (betweenColumns) {
                g2.fillRoundRect((getWidth() - GRIP_WIDTH) / 2, (getHeight() - length) / 2, GRIP_WIDTH, length, GRIP_WIDTH, GRIP_WIDTH);
            } else {
                g2.fillRoundRect((getWidth() - length) / 2, (getHeight() - GRIP_WIDTH) / 2, length, GRIP_WIDTH, GRIP_WIDTH, GRIP_WIDTH);
            }
        } finally {
            g2.dispose();
        }
    }
}
