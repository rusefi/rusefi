package com.rusefi.ui.console;

import com.rusefi.io.tcp.LocalSupportRelayOwner;
import com.rusefi.io.tcp.LocalSupportRelaySession;

import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.net.URI;
import java.time.Instant;
import java.util.concurrent.TimeUnit;

/** Owner-visible pairing and revoke for the opt-in read-only relay. */
final class LocalSupportPairingDialog extends JDialog {
    private final JLabel status = new JLabel("Creating read-only support session…");
    private final JButton stop = new JButton("Stop Support");
    private final Runnable onClose;
    private LocalSupportRelaySession session;
    private LocalSupportRelayOwner owner;
    private volatile boolean closed;

    LocalSupportPairingDialog(Frame parent, URI backend, int supportPort, Runnable onClose) {
        super(parent, "Read-only ECU Support", false);
        this.onClose = onClose;
        JPanel content = new JPanel(new GridLayout(0, 1, 8, 8));
        content.setBorder(BorderFactory.createEmptyBorder(16, 20, 16, 20));
        content.add(new JLabel("Only read-only ECU requests are available to the operator."));
        content.add(status);
        stop.setEnabled(false);
        stop.addActionListener(e -> stopSupport());
        content.add(stop);
        setContentPane(content);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                stopSupport();
            }
        });
        pack();
        setLocationRelativeTo(parent);
        Thread pairing = new Thread(() -> {
            try {
                LocalSupportRelaySession created = LocalSupportRelaySession.create(backend);
                LocalSupportRelayOwner connected = new LocalSupportRelayOwner(
                    LocalSupportRelaySession.socketUri(backend, created.getCode(), "owner"),
                    created.getOwnerSecret(), supportPort, this::onStatus);
                SwingUtilities.invokeLater(() -> {
                    if (closed) {
                        connected.revoke();
                        connected.close();
                        return;
                    }
                    session = created;
                    owner = connected;
                    JTextField code = new JTextField("Code: " + created.getCode());
                    JTextField password = new JTextField("Password: " + created.getPassword());
                    code.setEditable(false);
                    password.setEditable(false);
                    content.add(code, 2);
                    content.add(password, 3);
                    content.add(new JLabel("Expires: " + created.getExpiresAt()), 4);
                    status.setText("Ready; waiting for an operator.");
                    stop.setEnabled(true);
                    pack();
                });
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> {
                    status.setText("Support unavailable: " + e.getMessage());
                    stop.setText("Close");
                    stop.setEnabled(true);
                });
            }
        }, "support pairing");
        pairing.setDaemon(true);
        pairing.start();
    }

    private void onStatus(String message) {
        SwingUtilities.invokeLater(() -> {
            if (message.contains("\"peerConnected\":true")) {
                status.setText("Operator connected (read-only).");
            } else if (message.contains("\"peerConnected\":false")) {
                status.setText("Operator detached; waiting for reattach.");
            } else if ("owner-relay-reconnected".equals(message)) {
                status.setText("Owner relay reconnected; waiting for operator.");
            } else if (message.startsWith("owner-relay-ended")
                || "owner-relay-reconnect-failed".equals(message)) {
                status.setText("Owner relay offline; support is unavailable.");
            }
        });
    }

    private void stopSupport() {
        if (owner == null) {
            if (stop.isEnabled()) {
                close();
            }
            return;
        }
        stop.setEnabled(false);
        status.setText("Revoking support…");
        Thread revoking = new Thread(() -> {
            boolean confirmed = false;
            try {
                confirmed = owner.revokeAndAwait(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            boolean revoked = confirmed;
            SwingUtilities.invokeLater(() -> {
                if (revoked || Instant.now().isAfter(session.getExpiresAt())) {
                    close();
                } else {
                    status.setText("Revocation unconfirmed; retry or wait for session expiry.");
                    stop.setEnabled(true);
                }
            });
        }, "support revoke");
        revoking.setDaemon(true);
        revoking.start();
    }

    void close() {
        closed = true;
        if (owner != null) {
            owner.close();
        }
        dispose();
        onClose.run();
    }
}
