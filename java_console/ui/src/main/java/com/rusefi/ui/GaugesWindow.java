package com.rusefi.ui;

import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.icons.FlatWindowAbstractIcon;
import com.formdev.flatlaf.ui.FlatNativeWindowBorder;
import com.formdev.flatlaf.ui.FlatRootPaneUI;
import com.formdev.flatlaf.ui.FlatTitlePane;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.function.Consumer;

/**
 * [tag:gauges_window] The Gauges tab's gauges in a window of their own, for example on a second screen.
 * It is an ordinary window (taskbar entry, snapping, maximize on double-click); a button in its title bar
 * and its close button put the gauges back on the tab. The layout controls travel with the gauges.
 */
final class GaugesWindow {
    static final String TITLE = "Gauges";
    static final String BRING_BACK = "Bring back";
    static final String BRING_BACK_TOOLTIP = "Put the gauges back on the Gauges tab";
    static final Dimension DEFAULT_SIZE = new Dimension(1000, 640);
    static final String SHRINK = "Shrink";
    static final String SHRINK_TOOLTIP = "Fit the window to the gauges, without the empty space around them";
    static final String SHRINK_GRID_TOOLTIP = "Free layout only: in a grid the gauges always fill the window";
    private static final Dimension MIN_SIZE = new Dimension(320, 240);

    private final JFrame frame = new JFrame(TITLE);
    private final JPanel header = new JPanel(new BorderLayout());
    private final JPanel body = new JPanel(new BorderLayout());
    private final Consumer<Rectangle> remember;
    private final JButton shrinkButton = new JButton(SHRINK);
    /** The menu bar's Bring back where the title bar cannot hold buttons (no FlatLaf). */
    private JButton fallbackBringBack;

    /**
     * @param bringBack the user asked for the gauges back, from the title bar or by closing the window
     * @param remember  gets the window's place whenever it moves or resizes
     */
    GaugesWindow(Window console, Runnable bringBack, Runnable shrink, Consumer<Rectangle> remember) {
        this.remember = remember;
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                bringBack.run();
            }
        });
        if (console != null) {
            frame.setIconImages(console.getIconImages());
        }
        installTitleBar(bringBack);

        // the toolbar's colour, with the divider on the side facing the gauges
        header.setOpaque(false);
        JPanel headerBar = new JPanel(new BorderLayout()) {
            @Override
            protected void paintComponent(Graphics g) {
                Color background = UIManager.getColor("Console.Toolbar.background");
                g.setColor(background != null ? background : getBackground());
                g.fillRect(0, 0, getWidth(), getHeight());
                Color line = UIManager.getColor("Separator.foreground");
                g.setColor(line != null ? line : Color.LIGHT_GRAY);
                g.drawLine(0, getHeight() - 1, getWidth(), getHeight() - 1);
            }
        };
        headerBar.setBorder(BorderFactory.createEmptyBorder(6, 8, 7, 8));
        headerBar.add(header, BorderLayout.EAST);
        shrinkButton.setToolTipText(SHRINK_TOOLTIP);
        shrinkButton.addActionListener(e -> shrink.run());
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        left.setOpaque(false);
        left.add(new com.rusefi.ui.widgets.JoinedButtons(shrinkButton));
        headerBar.add(left, BorderLayout.WEST);
        JPanel root = new JPanel(new BorderLayout());
        root.add(headerBar, BorderLayout.NORTH);
        root.add(body, BorderLayout.CENTER);
        frame.setContentPane(root);
        frame.setMinimumSize(MIN_SIZE);
        frame.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                rememberPlace();
            }

            @Override
            public void componentMoved(ComponentEvent e) {
                rememberPlace();
            }
        });
    }

    private void installTitleBar(Runnable bringBack) {
        if (UIManager.getLookAndFeel() instanceof FlatLaf) {
            // as for detached settings panels: FlatLaf decorates the window itself with a native border,
            // and needs its own decorations without one
            if (!FlatNativeWindowBorder.isSupported()) {
                frame.setUndecorated(true);
                frame.getRootPane().setWindowDecorationStyle(JRootPane.FRAME);
            }
            frame.getRootPane().setUI(new BringBackRootPaneUI(bringBack));
            return;
        }
        // native title bars cannot hold Swing controls
        JMenuBar menu = new JMenuBar();
        fallbackBringBack = new JButton(BRING_BACK);
        fallbackBringBack.setToolTipText(BRING_BACK_TOOLTIP);
        fallbackBringBack.addActionListener(e -> bringBack.run());
        menu.add(Box.createHorizontalGlue());
        menu.add(fallbackBringBack);
        frame.setJMenuBar(menu);
    }

    /** Moves the layout controls and the gauges in, and shows the window at {@code bounds}. */
    void show(JComponent controls, JComponent gauges, Rectangle bounds) {
        header.removeAll();
        header.add(controls, BorderLayout.CENTER);
        body.removeAll();
        body.add(gauges, BorderLayout.CENTER);
        frame.setBounds(bounds);
        frame.setVisible(true);
    }

    /** Shrink works for the free layout only. */
    void setShrinkEnabled(boolean enabled) {
        shrinkButton.setEnabled(enabled);
        shrinkButton.setToolTipText(enabled ? SHRINK_TOOLTIP : SHRINK_GRID_TOOLTIP);
    }

    /**
     * Resizes the window so the gauge area becomes {@code area} pixels, moving it by {@code shift} so what
     * stays keeps its place on screen. A maximized window is restored first; the window never goes below its
     * minimum size, nor narrower than its header.
     */
    void resizeArea(Dimension current, Dimension area, Point shift) {
        if ((frame.getExtendedState() & Frame.MAXIMIZED_BOTH) != 0) {
            frame.setExtendedState(Frame.NORMAL);
        }
        Rectangle bounds = frame.getBounds();
        int width = bounds.width - current.width + area.width;
        int height = bounds.height - current.height + area.height;
        Dimension minimum = frame.getMinimumSize();
        Insets insets = frame.getInsets();
        int headerWidth = frame.getContentPane().getComponent(0).getPreferredSize().width
            + insets.left + insets.right;
        width = Math.max(width, Math.max(minimum.width, headerWidth));
        height = Math.max(height, minimum.height);
        frame.setBounds(bounds.x + shift.x, bounds.y + shift.y, width, height);
        frame.validate();
    }

    JButton getShrinkButtonForTests() {
        return shrinkButton;
    }

    /** Raises the window, also from behind the console or out of the taskbar. */
    void toFront() {
        if ((frame.getExtendedState() & Frame.ICONIFIED) != 0) {
            frame.setExtendedState(frame.getExtendedState() & ~Frame.ICONIFIED);
        }
        frame.toFront();
        frame.requestFocus();
    }

    /** Closes the window; the caller has taken the controls and the gauges back already. */
    void close() {
        frame.setVisible(false);
        frame.dispose();
        header.removeAll();
        body.removeAll();
    }

    private void rememberPlace() {
        // a maximized window keeps the place it returns to
        if (frame.isShowing() && (frame.getExtendedState() & Frame.MAXIMIZED_BOTH) == 0) {
            remember.accept(frame.getBounds());
        }
    }

    /**
     * Where the window opens: its last place while enough of its top is on a screen, else the default size
     * centred over the console.
     */
    static Rectangle startBounds(Rectangle stored, Window console) {
        if (stored != null && FloatingStripWindow.isOnAScreen(stored)) {
            return stored;
        }
        Dimension size = stored != null ? stored.getSize() : DEFAULT_SIZE;
        Rectangle area = console != null && console.isShowing() ? console.getBounds()
            : GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        return new Rectangle(area.x + (area.width - size.width) / 2, area.y + (area.height - size.height) / 2,
            size.width, size.height);
    }

    /** Where dialogs about the gauges open while they are in this window. */
    Component dialogParent() {
        return frame.getContentPane();
    }

    JFrame getFrameForTests() {
        return frame;
    }

    private static final class BringBackRootPaneUI extends FlatRootPaneUI {
        private final Runnable bringBack;

        BringBackRootPaneUI(Runnable bringBack) {
            this.bringBack = bringBack;
        }

        @Override
        protected FlatTitlePane createTitlePane() {
            return new BringBackTitlePane(rootPane, bringBack);
        }
    }

    /** FlatLaf's title bar with Bring back before minimize, maximize and close. */
    private static final class BringBackTitlePane extends FlatTitlePane {
        private final JButton bringBackButton;

        BringBackTitlePane(JRootPane root, Runnable bringBack) {
            super(root);
            bringBackButton = createButton("TitlePane.closeIcon", BRING_BACK, event -> bringBack.run());
            bringBackButton.setIcon(new BringBackIcon(windowStyle));
            bringBackButton.setToolTipText(BRING_BACK_TOOLTIP);
            bringBackButton.setForeground(closeButton.getForeground());
            bringBackButton.setBackground(closeButton.getBackground());
            buttonPanel.add(bringBackButton, 0);
        }

        @Override
        protected void activeChanged(boolean active) {
            super.activeChanged(active);
            if (bringBackButton != null) {
                bringBackButton.setForeground(closeButton.getForeground());
                bringBackButton.setBackground(closeButton.getBackground());
            }
        }
    }

    /** A window with an arrow pointing into its lower-left corner: back into the console. */
    private static final class BringBackIcon extends FlatWindowAbstractIcon {
        BringBackIcon(String windowStyle) {
            super(windowStyle);
        }

        @Override
        protected void paintIconAt1x(Graphics2D graphics, int x, int y, int width, int height, double scale) {
            int size = Math.max(8, (int) (10 * scale));
            int left = x + (width - size) / 2;
            int top = y + (height - size) / 2;
            float stroke = (float) Math.max(1, scale);
            graphics.setStroke(new BasicStroke(stroke));
            graphics.drawRect(left, top, size, size);
            int inset = Math.max(2, (int) (3 * scale));
            int tipX = left + inset;
            int tipY = top + size - inset;
            graphics.drawLine(left + size - inset, top + inset, tipX, tipY);
            int head = Math.max(3, (int) (4 * scale));
            graphics.drawLine(tipX, tipY, tipX + head, tipY);
            graphics.drawLine(tipX, tipY, tipX, tipY - head);
        }
    }
}
