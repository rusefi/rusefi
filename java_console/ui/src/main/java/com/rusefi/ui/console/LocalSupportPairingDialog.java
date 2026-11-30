package com.rusefi.ui.console;

import com.opensr5.ConfigurationImage;
import com.rusefi.ConsoleUI;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.io.LinkManager;
import com.rusefi.io.tcp.LocalReadOnlyEcuServer;
import com.rusefi.io.tcp.LocalSupportRelayOwner;
import com.rusefi.io.tcp.LocalSupportRelaySession;

import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.lang.reflect.InvocationTargetException;
import java.net.URI;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Owner-visible pairing with optional, time-limited remote tuning. */
final class LocalSupportPairingDialog extends JDialog {
    private final JLabel status = new JLabel("Creating read-only support session…");
    private final JButton stop = new JButton("Stop Support");
    private final JButton allowTuning = new JButton("Allow Remote Tuning…");
    private final JButton reviewTune = new JButton("Review ECU Tune…");
    private final LocalReadOnlyEcuServer server;
    private final ConsoleUI console;
    private final Runnable onClose;
    private LocalSupportRelaySession session;
    private LocalSupportRelayOwner owner;
    private boolean operatorAttached;
    private volatile boolean closed;

    LocalSupportPairingDialog(Frame parent, URI backend, int supportPort, Runnable onClose) {
        this(parent, backend, supportPort, null, null, onClose);
    }

    LocalSupportPairingDialog(Frame parent, URI backend, LocalReadOnlyEcuServer server, ConsoleUI console,
                              Runnable onClose) {
        this(parent, backend, 0, server, console, onClose);
    }

    private LocalSupportPairingDialog(Frame parent, URI backend, int supportPort, LocalReadOnlyEcuServer server,
                                     ConsoleUI console, Runnable onClose) {
        super(parent, server == null ? "Read-only ECU Support" : "ECU Support", false);
        this.onClose = onClose;
        this.server = server;
        this.console = console;
        JPanel content = new JPanel(new GridLayout(0, 1, 8, 8));
        content.setBorder(BorderFactory.createEmptyBorder(16, 20, 16, 20));
        content.add(new JLabel(server == null ? "The operator has read-only access."
            : "The operator can view the ECU until you allow tuning."));
        content.add(status);
        stop.setEnabled(false);
        stop.addActionListener(e -> stopSupport());
        content.add(stop);
        if (server != null) {
            allowTuning.setEnabled(false);
            allowTuning.addActionListener(e -> startTuning());
            reviewTune.setEnabled(false);
            reviewTune.addActionListener(e -> reviewTune());
            content.add(allowTuning);
            content.add(reviewTune);
        }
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
                URI relay = LocalSupportRelaySession.socketUri(backend, created.getCode(), "owner");
                LocalSupportRelayOwner connected = server == null
                    ? new LocalSupportRelayOwner(relay, created.getOwnerSecret(), supportPort, this::onStatus)
                    : new LocalSupportRelayOwner(relay, created.getOwnerSecret(), server::openOwnerTunnelSocket,
                        this::onStatus, server.relayListener());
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
                    if (!operatorAttached) {
                        status.setText("Ready; waiting for an operator.");
                    }
                    refreshTuningActions();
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
                operatorAttached = true;
                status.setText("Operator connected (read-only).");
            } else if (message.contains("\"peerConnected\":false")) {
                operatorAttached = false;
                status.setText("Operator detached; waiting for reattach.");
            } else if ("owner-relay-reconnected".equals(message) && !operatorAttached) {
                status.setText("Owner relay reconnected; waiting for operator.");
            } else if ("relay-closed".equals(message) || "relay-error".equals(message)) {
                operatorAttached = false;
            } else if (message.startsWith("owner-relay-ended")
                || "owner-relay-reconnect-failed".equals(message)) {
                operatorAttached = false;
                status.setText("Owner relay offline; support is unavailable.");
            }
            refreshTuningActions();
        });
    }

    private void refreshTuningActions() {
        if (console != null) {
            boolean needsReview = console.uiContext.getLinkManager().needsRemoteTuneReview();
            allowTuning.setEnabled(owner != null && operatorAttached && !needsReview);
            reviewTune.setEnabled(needsReview);
        }
    }

    private void startTuning() {
        String reason = console.remoteTuningBlockReason();
        if (reason != null) {
            JOptionPane.showMessageDialog(this, reason);
            return;
        }
        TuningDialog tuning = new TuningDialog();
        // Start only after the modal dialog has blocked other local editing windows.
        SwingUtilities.invokeLater(tuning::requestGrant);
        tuning.setVisible(true);
    }

    private final class TuningDialog extends JDialog implements LocalReadOnlyEcuServer.TuningListener {
        private final JLabel progress = new JLabel("Checking the ECU before allowing remote tuning…");
        private final AtomicBoolean cancelled = new AtomicBoolean();
        private BinaryProtocol protocol;
        private ConfigurationImage image;
        private ConfigurationImage burnedBaseline;
        private boolean started;

        TuningDialog() {
            super(LocalSupportPairingDialog.this, "Remote Tuning", Dialog.ModalityType.APPLICATION_MODAL);
            JButton end = new JButton("End Remote Tuning");
            end.addActionListener(e -> {
                cancelled.set(true);
                progress.setText("Ending remote tuning…");
                end.setEnabled(false);
                server.stopTuning();
                owner.revokeLease();
            });
            JPanel content = new JPanel(new GridLayout(0, 1, 8, 8));
            content.setBorder(BorderFactory.createEmptyBorder(16, 20, 16, 20));
            content.add(progress);
            content.add(end);
            setContentPane(content);
            setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
            pack();
            setLocationRelativeTo(LocalSupportPairingDialog.this);
        }

        void requestGrant() {
            BinaryProtocol expected = console.uiContext.getBinaryProtocol();
            String reason = console.remoteTuningBlockReason();
            if (reason != null) {
                dispose();
                JOptionPane.showMessageDialog(LocalSupportPairingDialog.this, reason);
                return;
            }
            startWorker("support tuning grant", () -> {
                try {
                    String requestId = cancelled.get() ? null : server.prepareTuning(expected, 300_000, this);
                    if (requestId != null && !cancelled.get() && owner.grantLease(requestId)) {
                        return;
                    }
                    server.stopTuning();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                console.uiContext.getLinkManager().execute(this::tuningEnded);
            });
        }

        @Override
        public void tuningStarted() {
            SwingUtilities.invokeLater(() -> {
                if (!cancelled.get()) {
                    started = true;
                    progress.setText("Operator can tune now. Local editing is paused.");
                    pack();
                }
            });
        }

        @Override
        public void tuneChanged(BinaryProtocol ecu, ConfigurationImage configuration, boolean burned) {
            protocol = ecu;
            image = configuration;
            if (burned) {
                burnedBaseline = configuration;
            }
        }

        @Override
        public boolean adoptTune() {
            return image == null || adoptOnEdt(protocol, image, burnedBaseline, false);
        }

        @Override
        public void tuningEnded() {
            SwingUtilities.invokeLater(() -> {
                if (!isDisplayable()) {
                    return;
                }
                boolean needsReview = console.uiContext.getLinkManager().needsRemoteTuneReview();
                if (needsReview) {
                    status.setText("Review the ECU tune before editing. The last remote changes need your attention.");
                } else if (!started && !cancelled.get()) {
                    status.setText("Could not allow remote tuning. Ask the operator to reconnect, then try again.");
                } else {
                    status.setText("Remote tuning ended. Support access is read-only.");
                }
                refreshTuningActions();
                dispose();
            });
        }
    }

    private void reviewTune() {
        int choice = JOptionPane.showConfirmDialog(this,
            "Replace the tune in this Console with the current tune from the ECU?\n"
                + "Save any local changes you want to keep before continuing. This does not send a burn command.",
            "Review ECU Tune", JOptionPane.OK_CANCEL_OPTION);
        if (choice != JOptionPane.OK_OPTION) {
            return;
        }
        LinkManager link = console.uiContext.getLinkManager();
        BinaryProtocol protocol = link.getBinaryProtocol();
        if (protocol == null || protocol.isClosed()) {
            JOptionPane.showMessageDialog(this, "Connect to the ECU before reviewing the tune.");
            return;
        }
        JDialog waiting = new JDialog(this, "Reading ECU Tune", Dialog.ModalityType.APPLICATION_MODAL);
        waiting.setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        waiting.add(new JLabel("Reading and checking the tune in the ECU…"));
        waiting.pack();
        waiting.setLocationRelativeTo(this);
        SwingUtilities.invokeLater(() -> link.execute(() -> {
            boolean reviewed = false;
            try {
                reviewed = link.reviewRemoteTune(protocol, image -> adoptOnEdt(protocol, image, null, true));
            } finally {
                boolean success = reviewed;
                SwingUtilities.invokeLater(() -> {
                    status.setText(success ? "ECU tune checked. You can edit locally again."
                        : "Could not check or apply the ECU tune. Editing is still paused.");
                    refreshTuningActions();
                    waiting.dispose();
                });
            }
        }));
        waiting.setVisible(true);
    }

    private boolean adoptOnEdt(BinaryProtocol protocol, ConfigurationImage image, ConfigurationImage burnedBaseline,
                               boolean replaceLocalTune) {
        AtomicBoolean adopted = new AtomicBoolean();
        try {
            SwingUtilities.invokeAndWait(() ->
                adopted.set(console.adoptRemoteTune(protocol, image, burnedBaseline, replaceLocalTune)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (InvocationTargetException ignored) {
            return false;
        }
        return adopted.get();
    }

    private static void startWorker(String name, Runnable work) {
        Thread thread = new Thread(work, name);
        thread.setDaemon(true);
        thread.start();
    }

    private void stopSupport() {
        if (owner == null) {
            if (stop.isEnabled()) {
                close();
            }
            return;
        }
        stop.setEnabled(false);
        if (server != null) {
            server.stopTuning();
        }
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
