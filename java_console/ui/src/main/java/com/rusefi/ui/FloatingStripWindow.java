package com.rusefi.ui;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/**
 * [tag:strip_window] A detached strip's own window. Its title bar moves it; dragging the title bar onto a
 * window edge of the console docks the strip there, and double-clicking it docks the strip back where it
 * was. The × hides the strip; the View menu shows it again, docked. Its edges resize it, and the gauges
 * stand in a column while the window is taller than wide.
 */
final class FloatingStripWindow {
    static final String DOCK_HINT = "double-click to dock";
    private static final int RESIZE_MARGIN = 5;
    private static final Dimension MIN_SIZE = new Dimension(160, 90);

    private final StripWindows windows;
    private final ViewSettings view;
    private final ViewSettings.Strip strip;
    private final JDialog dialog;
    private final StripArea stripArea = new StripArea();
    private final JComponent titleBar;
    private JLabel hint;
    private JComponent closeButton;
    private JLabel titleLabel;
    private StripWindows.Host host;
    private boolean placed;

    FloatingStripWindow(StripWindows windows, ViewSettings view, ViewSettings.Strip strip, Window owner) {
        this.windows = windows;
        this.view = view;
        this.strip = strip;
        dialog = new JDialog(owner, strip.getTitle(), Dialog.ModalityType.MODELESS);
        dialog.setUndecorated(true);
        dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        dialog.setFocusableWindowState(false);

        JPanel root = new JPanel(new BorderLayout());
        Color line = UIManager.getColor("Component.borderColor");
        root.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(line != null ? line : Color.GRAY),
            BorderFactory.createEmptyBorder(RESIZE_MARGIN - 1, RESIZE_MARGIN - 1, RESIZE_MARGIN - 1, RESIZE_MARGIN - 1)));
        titleBar = createTitleBar();
        root.add(titleBar, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(stripArea);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        root.add(scroll, BorderLayout.CENTER);
        new Resizer(root);
        dialog.setContentPane(root);
        dialog.setMinimumSize(MIN_SIZE);

        dialog.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                fitLayout();
                remember();
            }

            @Override
            public void componentMoved(ComponentEvent e) {
                remember();
            }
        });
    }

    private JComponent createTitleBar() {
        JPanel bar = new JPanel(new BorderLayout(8, 0)) {
            @Override
            public void doLayout() {
                showHintIfItFits(getWidth());
                super.doLayout();
            }
        };
        Color background = UIManager.getColor("Console.Toolbar.background");
        if (background != null) {
            bar.setBackground(background);
        }
        bar.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 2));
        JLabel title = new JLabel(strip.getTitle());
        title.setFont(title.getFont().deriveFont(Font.BOLD));
        titleLabel = title;
        hint = new JLabel(DOCK_HINT);
        hint.setForeground(UIManager.getColor("Label.disabledForeground"));
        hint.setFont(hint.getFont().deriveFont(hint.getFont().getSize2D() - 1f));
        JPanel labels = new JPanel();
        labels.setLayout(new BoxLayout(labels, BoxLayout.X_AXIS));
        labels.setOpaque(false);
        labels.add(title);
        labels.add(Box.createHorizontalStrut(8));
        labels.add(hint);
        labels.add(Box.createHorizontalGlue());
        bar.add(labels, BorderLayout.CENTER);
        bar.setToolTipText("Drag to move; onto an edge of the console to dock. Double-click to dock where it was");

        JButton close = new JButton("✕");
        close.setFocusable(false);
        close.setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 8));
        close.setContentAreaFilled(false);
        close.setToolTipText("Hide (View > " + strip.getTitle() + " shows it again, docked)");
        close.getAccessibleContext().setAccessibleName("Hide " + strip.getTitle());
        close.addActionListener(e -> closeByUser());
        closeButton = close;
        bar.add(close, BorderLayout.EAST);

        MouseAdapter move = new MouseAdapter() {
            private Point grab;

            @Override
            public void mousePressed(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e)) {
                    grab = e.getPoint();
                    SwingUtilities.convertPointToScreen(grab, e.getComponent());
                    Point location = dialog.getLocation();
                    grab.translate(-location.x, -location.y);
                }
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (grab == null) {
                    return;
                }
                Point screen = e.getLocationOnScreen();
                dialog.setLocation(screen.x - grab.x, screen.y - grab.y);
                windows.previewDock(strip, screen);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (grab == null) {
                    return;
                }
                grab = null;
                ViewSettings.Edge edge = windows.previewDock(strip, e.getLocationOnScreen());
                windows.endPreview(strip);
                if (edge != null) {
                    view.setEdge(strip, edge);
                }
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && e.getClickCount() == 2) {
                    dockBack();
                }
            }
        };
        bar.addMouseListener(move);
        bar.addMouseMotionListener(move);
        labels.addMouseListener(move);
        labels.addMouseMotionListener(move);
        title.addMouseListener(move);
        title.addMouseMotionListener(move);
        hint.addMouseListener(move);
        hint.addMouseMotionListener(move);
        return bar;
    }

    /** Puts {@code host}'s copy of the strip in the window and shows it, where it was last. */
    void show(StripWindows.Host host) {
        if (this.host != host || host.getStripContent().getParent() != stripArea) {
            this.host = host;
            stripArea.removeAll();
            stripArea.setFillsHeight(host.fillsWindowHeight());
            stripArea.add(host.getStripContent(), host.fillsWindowHeight() ? BorderLayout.CENTER : BorderLayout.NORTH);
            stripArea.revalidate();
            stripArea.repaint();
            fitLayout();
        }
        if (!placed) {
            placed = true;
            dialog.setBounds(startBounds());
            fitLayout();
        }
        if (!dialog.isVisible()) {
            dialog.setVisible(true);
        }
    }

    /** The remembered bounds, or a default size over the console; moved over the console if off every screen. */
    private Rectangle startBounds() {
        Rectangle stored = view.getWindowBounds(strip);
        if (stored != null && isOnAScreen(stored)) {
            return stored;
        }
        Dimension size = stored != null ? stored.getSize() : StripWindows.defaultSize(strip);
        Window owner = dialog.getOwner();
        Rectangle area = owner != null && owner.isShowing() ? owner.getBounds()
            : GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        return new Rectangle(area.x + (area.width - size.width) / 2, area.y + (area.height - size.height) / 2,
            size.width, size.height);
    }

    /** Whether enough of the title bar is on some screen to grab it. */
    static boolean isOnAScreen(Rectangle bounds) {
        Rectangle titleBar = new Rectangle(bounds.x, bounds.y, bounds.width, 24);
        for (GraphicsDevice device : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()) {
            Rectangle visible = device.getDefaultConfiguration().getBounds().intersection(titleBar);
            if (!visible.isEmpty() && visible.width >= 40 && visible.height >= 10) {
                return true;
            }
        }
        return false;
    }

    private void fitLayout() {
        if (host != null) {
            Insets insets = ((JComponent) dialog.getContentPane()).getInsets();
            host.fitWindow(Math.max(0, dialog.getWidth() - insets.left - insets.right - 8));
        }
    }

    /** The hint shows whole or not at all; its words stay in the title bar's tooltip. */
    private void showHintIfItFits(int barWidth) {
        Insets insets = titleBar == null ? new Insets(3, 8, 3, 2) : titleBar.getInsets();
        int needed = insets.left + titleLabel.getPreferredSize().width + 8 + hint.getPreferredSize().width
            + 8 + closeButton.getPreferredSize().width + insets.right;
        hint.setVisible(needed <= barWidth);
    }

    JLabel getHintForTests() {
        return hint;
    }

    private void remember() {
        if (placed && dialog.isVisible()) {
            view.setWindowBounds(strip, dialog.getBounds());
        }
    }

    void dockBack() {
        view.setEdge(strip, view.getDockedEdge(strip));
    }

    /** The ×: hidden, and docked where it was, so the View menu brings it back there. */
    void closeByUser() {
        windows.hide(strip);
        dockBack();
    }

    void close() {
        dialog.setVisible(false);
        dialog.dispose();
        stripArea.removeAll();
        host = null;
    }

    JDialog getDialogForTests() {
        return dialog;
    }

    JComponent getTitleBarForTests() {
        return titleBar;
    }

    /** The strip, as wide as the window, so the indicator chips wrap to its width. */
    private static final class StripArea extends JPanel implements Scrollable {
        private boolean fillsHeight;

        StripArea() {
            super(new BorderLayout());
            setBorder(BorderFactory.createEmptyBorder(6, 4, 6, 4));
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
            return 16;
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
            return Math.max(16, visibleRect.height - 16);
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        void setFillsHeight(boolean fillsHeight) {
            this.fillsHeight = fillsHeight;
        }

        /** A strip that fills the window takes the whole height while it fits, and scrolls once it no longer does. */
        @Override
        public boolean getScrollableTracksViewportHeight() {
            return fillsHeight && getParent() instanceof JViewport
                && getParent().getHeight() > getPreferredSize().height;
        }
    }

    /** Resizes the undecorated window from its edges and corners. */
    private final class Resizer extends MouseAdapter {
        private final JComponent root;
        private int cursor = Cursor.DEFAULT_CURSOR;
        private Point pressed;
        private Rectangle startBounds;

        Resizer(JComponent root) {
            this.root = root;
            root.addMouseListener(this);
            root.addMouseMotionListener(this);
        }

        @Override
        public void mouseMoved(MouseEvent e) {
            cursor = cursorAt(e.getPoint());
            root.setCursor(Cursor.getPredefinedCursor(cursor));
        }

        @Override
        public void mouseExited(MouseEvent e) {
            if (pressed == null) {
                root.setCursor(Cursor.getDefaultCursor());
            }
        }

        @Override
        public void mousePressed(MouseEvent e) {
            if (cursor != Cursor.DEFAULT_CURSOR) {
                pressed = e.getLocationOnScreen();
                startBounds = dialog.getBounds();
            }
        }

        @Override
        public void mouseDragged(MouseEvent e) {
            if (pressed == null) {
                return;
            }
            int dx = e.getXOnScreen() - pressed.x;
            int dy = e.getYOnScreen() - pressed.y;
            Rectangle r = new Rectangle(startBounds);
            boolean west = cursor == Cursor.W_RESIZE_CURSOR || cursor == Cursor.NW_RESIZE_CURSOR || cursor == Cursor.SW_RESIZE_CURSOR;
            boolean east = cursor == Cursor.E_RESIZE_CURSOR || cursor == Cursor.NE_RESIZE_CURSOR || cursor == Cursor.SE_RESIZE_CURSOR;
            boolean north = cursor == Cursor.N_RESIZE_CURSOR || cursor == Cursor.NW_RESIZE_CURSOR || cursor == Cursor.NE_RESIZE_CURSOR;
            boolean south = cursor == Cursor.S_RESIZE_CURSOR || cursor == Cursor.SW_RESIZE_CURSOR || cursor == Cursor.SE_RESIZE_CURSOR;
            if (east) {
                r.width = Math.max(MIN_SIZE.width, startBounds.width + dx);
            }
            if (south) {
                r.height = Math.max(MIN_SIZE.height, startBounds.height + dy);
            }
            if (west) {
                r.width = Math.max(MIN_SIZE.width, startBounds.width - dx);
                r.x = startBounds.x + startBounds.width - r.width;
            }
            if (north) {
                r.height = Math.max(MIN_SIZE.height, startBounds.height - dy);
                r.y = startBounds.y + startBounds.height - r.height;
            }
            dialog.setBounds(r);
            dialog.validate();
        }

        @Override
        public void mouseReleased(MouseEvent e) {
            pressed = null;
        }

        private int cursorAt(Point p) {
            int w = root.getWidth();
            int h = root.getHeight();
            boolean west = p.x < RESIZE_MARGIN;
            boolean east = p.x >= w - RESIZE_MARGIN;
            boolean north = p.y < RESIZE_MARGIN;
            boolean south = p.y >= h - RESIZE_MARGIN;
            if (north && west) {
                return Cursor.NW_RESIZE_CURSOR;
            }
            if (north && east) {
                return Cursor.NE_RESIZE_CURSOR;
            }
            if (south && west) {
                return Cursor.SW_RESIZE_CURSOR;
            }
            if (south && east) {
                return Cursor.SE_RESIZE_CURSOR;
            }
            if (west) {
                return Cursor.W_RESIZE_CURSOR;
            }
            if (east) {
                return Cursor.E_RESIZE_CURSOR;
            }
            if (north) {
                return Cursor.N_RESIZE_CURSOR;
            }
            if (south) {
                return Cursor.S_RESIZE_CURSOR;
            }
            return Cursor.DEFAULT_CURSOR;
        }
    }
}
