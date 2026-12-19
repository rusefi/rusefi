package com.rusefi.ui.widgets;

import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.ConnectionStatusValue;
import com.rusefi.io.LinkManager;

import javax.swing.*;
import java.awt.*;

/**
 * Connection badge in the tab row: a coloured dot and state name on a rounded background.
 * Clicking it connects or disconnects. Colours come from the Console.Status.* keys in the theme
 * files [tag:console_theme], with built-in light defaults when no theme is installed.
 */
public class ConnectionStatusIcon extends JButton {
    private static final int DOT = 8;

    enum State {
        CONNECTED("connected", "#16a34a", "#e7f6ec", "#15803d"),
        DISCONNECTED("disconnected", "#dc2626", "#fdecec", "#b91c1c"),
        // connecting, or an offline tune without an ECU
        PENDING("pending", "#d97706", "#fdf3e3", "#b45309"),
        // Board sitting in a DFU/OpenBLT bootloader [tag:better_ux_for_flashing] — distinct from connected/disconnected.
        BOOTLOADER("bootloader", "#9628d2", "#f3e8fb", "#7e22ce");

        private final String key;
        private final Color dot;
        private final Color background;
        private final Color foreground;

        State(String key, String dot, String background, String foreground) {
            this.key = key;
            this.dot = Color.decode(dot);
            this.background = Color.decode(background);
            this.foreground = Color.decode(foreground);
        }

        Color dot() {
            return themed("dot", dot);
        }

        Color background() {
            return themed("background", background);
        }

        Color foreground() {
            return themed("foreground", foreground);
        }

        private Color themed(String part, Color fallback) {
            Color c = UIManager.getColor("Console.Status." + key + "." + part);
            return c != null ? c : fallback;
        }
    }

    private final JTabbedPane tabbedPane;
    private final LinkManager linkManager;
    private State state = State.DISCONNECTED;
    /** [tag:ram_write_mode] Runs the disconnect a click asks for, after asking about unwritten tune values. */
    private java.util.function.Consumer<Runnable> beforeDisconnect = Runnable::run;

    public ConnectionStatusIcon(LinkManager linkManager, JTabbedPane tabbedPane) {
        this.tabbedPane = tabbedPane;
        this.linkManager = linkManager;
        setIcon(new Icon() {
            @Override
            public void paintIcon(Component c, Graphics g, int x, int y) {
                Graphics2D g2 = (Graphics2D) g.create();
                try {
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g2.setColor(currentState().dot());
                    g2.fillOval(x, y, DOT, DOT);
                } finally {
                    g2.dispose();
                }
            }

            @Override
            public int getIconWidth() {
                return DOT;
            }

            @Override
            public int getIconHeight() {
                return DOT;
            }
        });
        setIconTextGap(8);
        setBorderPainted(false);
        setContentAreaFilled(false);
        setFocusPainted(false);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setBorder(BorderFactory.createEmptyBorder(5, 12, 5, 12));

        Runnable updateButton = () -> {
            // Firmware updating intentionally drops the ECU connection. Hide the badge so
            // "Disconnected" does not contradict the "Updating" status (#10867).
            setVisible(tabbedPane == null || !Boolean.TRUE.equals(tabbedPane.getClientProperty("isUpdating")));
            state = currentState();
            final Object bootloaderMode = tabbedPane == null ? null : tabbedPane.getClientProperty("bootloaderMode");
            final Object offlineMode = tabbedPane == null ? null : tabbedPane.getClientProperty("offlineMode");
            if (bootloaderMode != null) {
                setText(bootloaderMode + " bootloader");
                setToolTipText("ECU waiting for firmware (" + bootloaderMode + " bootloader). Use the "
                    + com.rusefi.ui.basic.EcuFirmwareTab.TITLE + " tab to update firmware.");
            } else if (offlineMode != null && !ConnectionStatusLogic.INSTANCE.isConnected()) {
                setText("Offline");
                setToolTipText("Offline tune loaded. Connect ECU to burn or compare.");
            } else {
                // isConnected() is also true while LOADING (link open, ECU data still arriving)
                boolean isConnected = ConnectionStatusLogic.INSTANCE.isConnected();
                if (ConnectionStatusLogic.INSTANCE.getValue() == ConnectionStatusValue.LOADING) {
                    setText("Connecting…");
                    setToolTipText("Connecting. Click or Ctrl+D to disconnect.");
                } else if (isConnected) {
                    setText("Connected");
                    setToolTipText("Connected. Click or Ctrl+D to disconnect.");
                } else if (isWaitingToReconnect()) {
                    setText("Connecting…");
                    setToolTipText("Waiting for the ECU to come back. It reconnects by itself; click or Ctrl+R to try now.");
                } else {
                    setText("Disconnected");
                    setToolTipText("Disconnected. Click or Ctrl+R to connect.");
                }
            }
            setForeground(state.foreground());
            repaint();
        };

        ConnectionStatusLogic.INSTANCE.addListener(isConnected -> SwingUtilities.invokeLater(updateButton));
        if (tabbedPane != null) {
            tabbedPane.addPropertyChangeListener("isUpdating", e -> SwingUtilities.invokeLater(updateButton));
            tabbedPane.addPropertyChangeListener("bootloaderMode", e -> SwingUtilities.invokeLater(updateButton));
            tabbedPane.addPropertyChangeListener("offlineMode", e -> SwingUtilities.invokeLater(updateButton));
        }
        updateButton.run();

        addActionListener(e -> {
            if (ConnectionStatusLogic.INSTANCE.isConnected()) {
                // [tag:ram_write_mode] asks about unwritten tune values first
                beforeDisconnect.accept(() -> {
                    linkManager.disconnect();
                    updateButton.run();
                });
            } else {
                linkManager.reconnect();
            }
            // reconnect() clears "disconnected by user" without a status change to announce it
            updateButton.run();
        });
    }

    /** [tag:ram_write_mode] Set by ConsoleUI to {@code UIContext.confirmUnwrittenChanges}. */
    public void setBeforeDisconnect(java.util.function.Consumer<Runnable> beforeDisconnect) {
        this.beforeDisconnect = beforeDisconnect == null ? Runnable::run : beforeDisconnect;
    }

    /** After an unplug the watchdog keeps retrying, so the link is on its way back, not just down. */
    private boolean isWaitingToReconnect() {
        return linkManager != null && linkManager.isAutoReconnectPending();
    }

    private State currentState() {
        if (tabbedPane != null && tabbedPane.getClientProperty("bootloaderMode") != null) {
            return State.BOOTLOADER;
        }
        if (ConnectionStatusLogic.INSTANCE.getValue() == ConnectionStatusValue.LOADING) {
            return State.PENDING;
        }
        if (ConnectionStatusLogic.INSTANCE.isConnected()) {
            return State.CONNECTED;
        }
        if (tabbedPane != null && tabbedPane.getClientProperty("offlineMode") != null) {
            return State.PENDING;
        }
        if (isWaitingToReconnect()) {
            return State.PENDING;
        }
        return State.DISCONNECTED;
    }

    @Override
    public void updateUI() {
        super.updateUI();
        Font base = UIManager.getFont("Button.font");
        if (base != null) {
            setFont(base.deriveFont(Font.BOLD));
        }
        if (state != null) {
            setForeground(state.foreground());
        }
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(currentState().background());
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), getHeight(), getHeight());
        } finally {
            g2.dispose();
        }
        super.paintComponent(g);
    }
}
