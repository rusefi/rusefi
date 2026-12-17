package com.rusefi.ui;

import com.formdev.flatlaf.FlatClientProperties;
import com.rusefi.ui.widgets.tune.TuneControlIcons;

import javax.swing.*;
import java.awt.*;
import java.awt.event.AWTEventListener;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;

/**
 * [tag:gauges_full_screen] The Gauges tab's gauges alone on a whole screen, e.g. on a Windows tablet during
 * runs: no tabs, toolbar, status strip, title bar or taskbar. A borderless window the size of the monitor,
 * not exclusive full-screen mode, so dialogs, Alt+Tab and the touch keyboard keep working.
 * <p>
 * A tablet may have no keyboard, so a large Exit full screen button shows in the top right corner on entry
 * and whenever the pointer moves or the screen is touched, and hides again after {@link #EXIT_SHOWN_MS}.
 * Esc and F11 leave too.
 */
final class GaugesFullScreen {
    static final String EXIT = "Exit full screen";
    static final String EXIT_TOOLTIP = "Back to the console (Esc or F11)";
    static final int EXIT_SHOWN_MS = 3000;
    /** The exit button's height: comfortably above the 44 px touch target. */
    static final int EXIT_HEIGHT = 56;
    private static final int MARGIN = 16;
    private static final String LEAVE_ACTION = "gaugesFullScreen.leave";

    /** The gauges with the exit button floating over them; in the window, or alone in headless tests. */
    private final JLayeredPane stage = new JLayeredPane() {
        @Override
        public void doLayout() {
            for (Component child : getComponents()) {
                if (child == exitButton) {
                    Dimension size = exitButton.getPreferredSize();
                    exitButton.setBounds(getWidth() - size.width - MARGIN, MARGIN, size.width, size.height);
                } else {
                    child.setBounds(0, 0, getWidth(), getHeight());
                }
            }
        }
    };
    private final JButton exitButton = new JButton(EXIT, TuneControlIcons.exitFullScreen(24));
    private final Timer hideExit = new Timer(EXIT_SHOWN_MS, e -> exitButton.setVisible(false));
    private final AWTEventListener pointerWatcher = this::pointerEvent;
    private final Runnable leave;
    private JFrame frame;
    private JComponent gauges;

    /** @param leave the user asked to leave full screen: the caller takes the gauges back and calls {@link #close} */
    GaugesFullScreen(Runnable leave) {
        this.leave = leave;
        stage.setOpaque(true);
        stage.setBackground(UIManager.getColor("Panel.background"));
        hideExit.setRepeats(false);
        exitButton.setToolTipText(EXIT_TOOLTIP);
        exitButton.putClientProperty(FlatClientProperties.STYLE, "arc: 14; font: +2");
        exitButton.setIconTextGap(10);
        exitButton.addActionListener(e -> leave.run());
        exitButton.setPreferredSize(new Dimension(exitButton.getPreferredSize().width + 24, EXIT_HEIGHT));
        stage.add(exitButton, JLayeredPane.PALETTE_LAYER);

        Action leaveAction = new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                leave.run();
            }
        };
        InputMap keys = stage.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), LEAVE_ACTION);
        keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_F11, 0), LEAVE_ACTION);
        stage.getActionMap().put(LEAVE_ACTION, leaveAction);
    }

    /**
     * Moves {@code gauges} in and covers the monitor that {@code screenOf} is on (the console, or the gauges'
     * own window). Headless, the gauges only move onto the stage.
     */
    void show(JComponent gauges, Window screenOf) {
        this.gauges = gauges;
        stage.add(gauges, JLayeredPane.DEFAULT_LAYER);
        showExit();
        if (GraphicsEnvironment.isHeadless()) {
            return;
        }
        GraphicsConfiguration screen = screenOf != null ? screenOf.getGraphicsConfiguration() : null;
        frame = new JFrame(GaugesWindow.TITLE, screen);
        frame.setUndecorated(true);
        // the console has FlatLaf draw window decorations: none at all here, not even its title bar
        frame.getRootPane().setWindowDecorationStyle(JRootPane.NONE);
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                // Alt+F4
                leave.run();
            }
        });
        if (screenOf != null) {
            frame.setIconImages(screenOf.getIconImages());
        }
        frame.setContentPane(stage);
        // the monitor's whole area, taskbar included
        frame.setBounds(frame.getGraphicsConfiguration().getBounds());
        Toolkit.getDefaultToolkit().addAWTEventListener(pointerWatcher,
            AWTEvent.MOUSE_EVENT_MASK | AWTEvent.MOUSE_MOTION_EVENT_MASK);
        frame.setVisible(true);
        frame.toFront();
        frame.requestFocus();
    }

    /** Closes the window; the caller has taken the gauges back already. */
    void close() {
        hideExit.stop();
        Toolkit.getDefaultToolkit().removeAWTEventListener(pointerWatcher);
        if (gauges != null && gauges.getParent() == stage) {
            stage.remove(gauges);
        }
        gauges = null;
        if (frame != null) {
            frame.setVisible(false);
            frame.dispose();
            frame = null;
        }
    }

    /** Shows the exit button and restarts its time on screen. */
    void showExit() {
        if (!exitButton.isVisible()) {
            exitButton.setVisible(true);
        }
        hideExit.restart();
    }

    private void pointerEvent(AWTEvent event) {
        if (!(event instanceof MouseEvent) || frame == null) {
            return;
        }
        int id = event.getID();
        if (id != MouseEvent.MOUSE_MOVED && id != MouseEvent.MOUSE_PRESSED && id != MouseEvent.MOUSE_DRAGGED) {
            return;
        }
        Object source = event.getSource();
        // over a part without mouse listeners the event goes to the window itself
        if (source == frame
            || source instanceof Component && SwingUtilities.getWindowAncestor((Component) source) == frame) {
            showExit();
        }
    }

    /** Where the gauges' dialogs open while they fill the screen. */
    Component dialogParent() {
        return stage;
    }

    JComponent getStageForTests() {
        return stage;
    }

    JButton getExitButtonForTests() {
        return exitButton;
    }

    Timer getHideTimerForTests() {
        return hideExit;
    }

    Action getLeaveActionForTests() {
        return stage.getActionMap().get(LEAVE_ACTION);
    }

    InputMap getKeysForTests() {
        return stage.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
    }
}
