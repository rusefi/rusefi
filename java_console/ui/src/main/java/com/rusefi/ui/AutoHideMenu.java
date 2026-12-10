package com.rusefi.ui;

import com.formdev.flatlaf.FlatClientProperties;
import com.rusefi.ui.widgets.tune.TuningStyle;

import javax.swing.*;
import java.awt.*;
import java.awt.event.AWTEventListener;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;

/**
 * [tag:auto_hide_menu] A settings menu that can be pinned beside its tab's content, or wait at the edge.
 * Unpinned, a thin "Settings" rail stands at the menu's side; the mouse on the rail (or a click on it) slides
 * the menu out over the content, which does not move, and the menu hides again a moment after the mouse
 * leaves both. Pinned, the menu sits in its {@link SideMenuSplit} and the content makes room.
 * <p>
 * Which side and whether it is pinned come from {@link ViewSettings}; call {@link #apply} when they change.
 * <p>
 * The slid-out menu stays while the mouse is on it or its rail, while its search field has the keyboard,
 * while a popup menu is open, and while the caller says so (its grip being dragged). Esc, a click elsewhere,
 * or picking a page hides it. The mouse must rest on the rail a moment, with no button held, before the menu
 * slides out, so passing over the edge or dragging a gauge past it does not open it.
 */
final class AutoHideMenu {
    static final String RAIL_TEXT = "Settings";
    static final String PIN_TOOLTIP = "Pin the menu open";
    static final String UNPIN_TOOLTIP = "Unpin: hide the menu when the mouse leaves it";
    static final int RAIL_WIDTH = 26;
    /** How long the mouse may be away from the menu and its rail before the menu hides. */
    static final int HIDE_DELAY_MS = 400;
    /** How long the mouse rests on the rail before the menu slides out. */
    static final int HOVER_DELAY_MS = 200;
    static final String HIDE_ACTION = "hideSettingsMenu";
    private static final int WATCH_MS = 100;
    private static final int SHADOW = 8;
    private static final int SHADOW_ALPHA = 60;

    private final ViewSettings view;
    private final ViewSettings.Menu which;
    private final SideMenuSplit split;
    private final JComponent menu;
    private final JComponent work;
    private final Host host = new Host();
    /** The rail and the content while unpinned. */
    private final JPanel unpinnedBase = new JPanel(new BorderLayout());
    private final JButton rail = new RailButton();
    private final JPanel flyout = new JPanel(new BorderLayout());
    private final JButton pin = new JButton(new PinIcon());
    private final Timer watch = new Timer(WATCH_MS, e -> checkPointer());
    private final Timer hover = new Timer(HOVER_DELAY_MS, e -> open());
    /** A click outside the menu and its rail hides it. */
    private final AWTEventListener outsideClick = event -> {
        if (event.getID() == MouseEvent.MOUSE_PRESSED && event instanceof MouseEvent) {
            MouseEvent mouse = (MouseEvent) event;
            Component source = mouse.getComponent();
            if (source == null || !source.isShowing() || !host.isShowing()
                || SwingUtilities.getAncestorOfClass(JPopupMenu.class, source) != null) {
                return;
            }
            Point point = mouse.getLocationOnScreen();
            SwingUtilities.convertPointFromScreen(point, host);
            mousePressedAt(point);
        }
    };
    /** True while something else keeps the menu out, such as its grip being dragged. */
    private BooleanSupplier keepOpen = () -> false;
    private Supplier<Component> focusOwner =
        () -> KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
    private Boolean pinned;
    private ViewSettings.Edge side;
    private boolean open;
    private long lastInside;

    AutoHideMenu(ViewSettings view, ViewSettings.Menu which, SideMenuSplit split, JComponent menu, JComponent work) {
        this.view = view;
        this.which = which;
        this.split = split;
        this.menu = menu;
        this.work = work;
        rail.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                railEntered(e.getModifiersEx());
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hover.stop();
            }
        });
        hover.setRepeats(false);
        installHideKey();
        // only ever opens: a click just after the hover opened it must not hide it again
        rail.addActionListener(e -> open());
        flyout.setVisible(false);
        pin.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
        pin.setPreferredSize(new Dimension(30, 30));
        pin.setFocusable(false);
        pin.addActionListener(e -> view.setMenuPinned(which, !view.isMenuPinned(which)));
        host.add(flyout, JLayeredPane.PALETTE_LAYER);
        watch.setRepeats(true);
    }

    private void installHideKey() {
        Action hide = new AbstractAction() {
            @Override
            public boolean isEnabled() {
                return open && !keepOpen.getAsBoolean();
            }

            @Override
            public void actionPerformed(ActionEvent e) {
                close();
            }
        };
        host.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
            .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), HIDE_ACTION);
        host.getActionMap().put(HIDE_ACTION, hide);
    }

    /** Something besides the mouse that keeps the slid-out menu out, such as dragging its grip. */
    void setKeepOpen(BooleanSupplier keepOpen) {
        this.keepOpen = keepOpen;
    }

    void setFocusOwnerForTests(Supplier<Component> focusOwner) {
        this.focusOwner = focusOwner;
    }

    /** The mouse came onto the rail; with no button held, the menu slides out after a short rest. */
    void railEntered(int modifiersEx) {
        int buttons = InputEvent.BUTTON1_DOWN_MASK | InputEvent.BUTTON2_DOWN_MASK | InputEvent.BUTTON3_DOWN_MASK;
        if ((modifiersEx & buttons) != 0 || open) {
            return;
        }
        hover.restart();
    }

    boolean isHoverPendingForTests() {
        return hover.isRunning();
    }

    /** What the tab shows where the menu and its content go. */
    JComponent getComponent() {
        return host;
    }

    /** The pin, for the menu's header. */
    JButton getPinButton() {
        return pin;
    }

    /** Places the menu as {@link ViewSettings} says: its side, and pinned or waiting at the edge. */
    void apply() {
        ViewSettings.Edge newSide = view.getMenuSide(which);
        boolean newPinned = view.isMenuPinned(which);
        if (Boolean.valueOf(newPinned).equals(pinned) && newSide == side) {
            return;
        }
        close();
        pinned = newPinned;
        side = newSide;
        // the split takes both back when the side changes; unpinned, they move out again below
        split.setSide(newSide);
        host.removeBase();
        if (newPinned) {
            split.refill();
            host.setBase(split.getSplitPane());
        } else {
            unpinnedBase.removeAll();
            unpinnedBase.add(rail, newSide == ViewSettings.Edge.LEFT ? BorderLayout.WEST : BorderLayout.EAST);
            unpinnedBase.add(work, BorderLayout.CENTER);
            flyout.removeAll();
            flyout.add(menu, BorderLayout.CENTER);
            flyout.setBorder(BorderFactory.createMatteBorder(0, newSide == ViewSettings.Edge.LEFT ? 0 : 1, 0,
                newSide == ViewSettings.Edge.LEFT ? 1 : 0, TuningStyle.separator()));
            host.setBase(unpinnedBase);
        }
        pin.setToolTipText(newPinned ? UNPIN_TOOLTIP : PIN_TOOLTIP);
        pin.getAccessibleContext().setAccessibleName(newPinned ? UNPIN_TOOLTIP : PIN_TOOLTIP);
        pin.repaint();
        rail.repaint();
        host.revalidate();
        host.repaint();
    }

    /** Slides the menu out over the content; does nothing while it is pinned. */
    void open() {
        if (open || !Boolean.FALSE.equals(pinned)) {
            return;
        }
        open = true;
        hover.stop();
        lastInside = System.currentTimeMillis();
        flyout.setVisible(true);
        host.revalidate();
        host.repaint();
        rail.repaint();
        if (!GraphicsEnvironment.isHeadless()) {
            watch.start();
            Toolkit.getDefaultToolkit().addAWTEventListener(outsideClick, AWTEvent.MOUSE_EVENT_MASK);
        }
    }

    void close() {
        watch.stop();
        hover.stop();
        if (!open) {
            return;
        }
        if (!GraphicsEnvironment.isHeadless()) {
            Toolkit.getDefaultToolkit().removeAWTEventListener(outsideClick);
        }
        open = false;
        flyout.setVisible(false);
        host.repaint();
        rail.repaint();
    }

    boolean isOpen() {
        return open;
    }

    private void checkPointer() {
        if (!host.isShowing()) {
            close();
            return;
        }
        PointerInfo info = MouseInfo.getPointerInfo();
        Point point = info != null ? info.getLocation() : null;
        if (point != null) {
            SwingUtilities.convertPointFromScreen(point, host);
        }
        pointerAt(point, System.currentTimeMillis());
    }

    /** The pointer is at {@code point} (in this component's coordinates, null when unknown) at time {@code now}. */
    void pointerAt(Point point, long now) {
        if (!open) {
            return;
        }
        if (isInside(point) || isHeld()) {
            lastInside = now;
        } else if (now - lastInside >= HIDE_DELAY_MS) {
            close();
        }
    }

    /** A mouse press at {@code point} (this component's coordinates): outside the menu and its rail, it hides. */
    void mousePressedAt(Point point) {
        if (open && !isInside(point) && !keepOpen.getAsBoolean()) {
            close();
        }
    }

    private boolean isInside(Point point) {
        return point != null && (flyout.getBounds().contains(point)
            || SwingUtilities.convertRectangle(rail.getParent(), rail.getBounds(), host).contains(point));
    }

    /** Kept out whatever the mouse does: typing in its search field, a popup menu open, or the caller's reason. */
    private boolean isHeld() {
        if (keepOpen.getAsBoolean()) {
            return true;
        }
        Component focused = focusOwner.get();
        if (focused instanceof javax.swing.text.JTextComponent && SwingUtilities.isDescendingFrom(focused, flyout)) {
            return true;
        }
        return MenuSelectionManager.defaultManager().getSelectedPath().length > 0;
    }

    JButton getRailForTests() {
        return rail;
    }

    JComponent getFlyoutForTests() {
        return flyout;
    }

    /** The content at the bottom, the slid-out menu above it at its side, full height. */
    private final class Host extends JLayeredPane {
        private Component base;

        void setBase(Component component) {
            base = component;
            add(component, JLayeredPane.DEFAULT_LAYER);
        }

        void removeBase() {
            if (base != null) {
                remove(base);
                base = null;
            }
        }

        @Override
        public void doLayout() {
            if (base != null) {
                base.setBounds(0, 0, getWidth(), getHeight());
            }
            if (flyout.isVisible()) {
                int width = Math.min(split.getMenuWidth(), Math.max(0, getWidth() - RAIL_WIDTH));
                int x = side == ViewSettings.Edge.RIGHT ? getWidth() - RAIL_WIDTH - width : RAIL_WIDTH;
                flyout.setBounds(x, 0, width, getHeight());
                flyout.validate();
            }
        }

        @Override
        public Dimension getPreferredSize() {
            return base != null ? base.getPreferredSize() : super.getPreferredSize();
        }

        /** A soft shadow beside the slid-out menu, on the gauges it covers, so it reads as lying on top. */
        @Override
        protected void paintChildren(Graphics g) {
            super.paintChildren(g);
            if (!flyout.isVisible()) {
                return;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                Rectangle box = flyout.getBounds();
                boolean right = side == ViewSettings.Edge.RIGHT;
                int start = right ? box.x : box.x + box.width;
                int end = right ? start - SHADOW : start + SHADOW;
                // [tag:fixed_color] black at low opacity reads as a shadow in both themes
                g2.setPaint(new GradientPaint(start, 0, new Color(0, 0, 0, SHADOW_ALPHA), end, 0, new Color(0, 0, 0, 0)));
                g2.fillRect(Math.min(start, end), box.y, SHADOW, box.height);
            } finally {
                g2.dispose();
            }
        }

        @Override
        public Dimension getMinimumSize() {
            return new Dimension(0, 0);
        }
    }

    /** The thin strip at the menu's side: a menu glyph and "Settings", reading downwards. */
    private final class RailButton extends JButton {
        RailButton() {
            setFocusable(false);
            setBorder(BorderFactory.createEmptyBorder());
            setContentAreaFilled(false);
            setRolloverEnabled(true);
            setToolTipText("Settings menu: pin it in its header to keep it open");
            getAccessibleContext().setAccessibleName("Settings menu");
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(RAIL_WIDTH, 0);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                boolean lit = open || getModel().isRollover();
                g2.setColor(lit ? TuningStyle.color("Button.hoverBackground", new Color(0xE3E8EF))
                    : TuningStyle.sidebarBackground());
                g2.fillRect(0, 0, getWidth(), getHeight());
                g2.setColor(TuningStyle.separator());
                int lineX = side == ViewSettings.Edge.RIGHT ? 0 : getWidth() - 1;
                g2.drawLine(lineX, 0, lineX, getHeight());
                Color text = TuningStyle.color("Label.foreground", Color.DARK_GRAY);
                g2.setColor(text);
                int cx = getWidth() / 2;
                // three short lines: a menu
                g2.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                for (int i = 0; i < 3; i++) {
                    int y = 12 + i * 4;
                    g2.drawLine(cx - 5, y, cx + 5, y);
                }
                Font font = getFont().deriveFont(Font.PLAIN, getFont().getSize2D());
                g2.setFont(font);
                FontMetrics metrics = g2.getFontMetrics();
                AffineTransform saved = g2.getTransform();
                g2.translate(cx - (metrics.getAscent() - metrics.getDescent()) / 2.0, 30);
                g2.rotate(Math.PI / 2);
                g2.drawString(RAIL_TEXT, 0, 0);
                g2.setTransform(saved);
            } finally {
                g2.dispose();
            }
        }
    }

    /** A push pin: upright and filled in the accent while pinned, tilted and outlined while not. */
    private final class PinIcon implements Icon {
        @Override
        public int getIconWidth() {
            return 16;
        }

        @Override
        public int getIconHeight() {
            return 16;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                boolean isPinned = Boolean.TRUE.equals(pinned);
                Color color = isPinned ? TuningStyle.color("Component.accentColor", new Color(0x2457C5))
                    : TuningStyle.color("Label.foreground", Color.DARK_GRAY);
                g2.translate(x + 8, y + 8);
                if (!isPinned) {
                    g2.rotate(Math.toRadians(40));
                }
                Path2D head = new Path2D.Float();
                head.moveTo(-3, -7);
                head.lineTo(3, -7);
                head.lineTo(2.2, -2);
                head.lineTo(5, 1);
                head.lineTo(5, 2.5);
                head.lineTo(-5, 2.5);
                head.lineTo(-5, 1);
                head.lineTo(-2.2, -2);
                head.closePath();
                g2.setColor(color);
                g2.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                if (isPinned) {
                    g2.fill(head);
                }
                g2.draw(head);
                g2.drawLine(0, 3, 0, 8);
            } finally {
                g2.dispose();
            }
        }
    }
}
