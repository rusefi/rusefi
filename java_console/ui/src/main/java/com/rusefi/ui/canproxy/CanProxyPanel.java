package com.rusefi.ui.canproxy;

import javax.swing.*;
import java.awt.*;

/**
 * [tag:can_tcp_proxy] Shown in place of the tabs while the Console relays TunerStudio traffic to a
 * CAN ECU: where to connect, how much has been relayed, and the way back to tuning.
 */
public final class CanProxyPanel extends JPanel {
    static final String STOP_TEXT = "Stop proxy and return to tuning";
    static final String BACK_TEXT = "Return to tuning";

    private final JLabel title = new JLabel("Starting CAN proxy");
    private final JLabel status = new JLabel(" ");
    private final JLabel toEcu = new JLabel(" ");
    private final JLabel fromEcu = new JLabel(" ");
    private final JLabel requests = new JLabel(" ");
    private final JButton stop = new JButton(STOP_TEXT);

    public CanProxyPanel(String canPort, Runnable onStop) {
        super(new GridBagLayout());
        JPanel column = new JPanel();
        column.setLayout(new BoxLayout(column, BoxLayout.Y_AXIS));
        title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D() * 1.6f));
        JLabel adapter = new JLabel("ECU on " + canPort);
        for (JComponent line : new JComponent[]{title, status, adapter, toEcu, fromEcu, requests, stop}) {
            line.setAlignmentX(Component.CENTER_ALIGNMENT);
            column.add(line);
            column.add(Box.createVerticalStrut(line == title || line == adapter || line == requests ? 16 : 6));
        }
        stop.addActionListener(e -> {
            stop.setEnabled(false);
            onStop.run();
        });
        add(column);
    }

    /** A step on the way to a running proxy, or after it. */
    public void showProgress(String message) {
        status.setText(message);
    }

    public void showRunning(int tcpPort) {
        title.setText("Running proxy");
        status.setText("Connect TunerStudio to localhost:" + tcpPort);
        showTraffic(0, 0, 0, 0, 0);
    }

    /** The proxy is not relaying: nothing to stop, only the way back. */
    public void showStopped(String reason) {
        title.setText("CAN proxy is not running");
        status.setText(reason);
        stop.setText(BACK_TEXT);
    }

    public void showTraffic(long toEcuTotal, long toEcuRate, long fromEcuTotal, long fromEcuRate, long requestCount) {
        toEcu.setText("To ECU: " + toEcuRate + " bytes/s, " + toEcuTotal + " bytes total");
        fromEcu.setText("From ECU: " + fromEcuRate + " bytes/s, " + fromEcuTotal + " bytes total");
        requests.setText(requestCount + " requests relayed");
    }
}
