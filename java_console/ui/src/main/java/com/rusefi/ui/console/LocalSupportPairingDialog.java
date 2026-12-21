package com.rusefi.ui.console;

import com.rusefi.ui.basic.EcuFirmwareTab;
import com.opensr5.ConfigurationImage;
import com.rusefi.ConsoleUI;
import com.rusefi.Timeouts;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.core.RusEfiSignature;
import com.rusefi.core.SignatureHelper;
import com.rusefi.io.LinkManager;
import com.rusefi.io.UpdateOperationCallbacks.FirmwareProgress;
import com.rusefi.io.serial.SerialIoStream;
import com.rusefi.io.tcp.LocalReadOnlyEcuServer;
import com.rusefi.io.tcp.LocalSupportRelayOwner;
import com.rusefi.io.tcp.LocalSupportRelaySession;
import com.rusefi.io.tcp.LocalSupportRelayTunnel;
import com.rusefi.ui.startup.StartupCard;
import com.rusefi.ui.startup.SupportCredentialFont;

import javax.swing.*;
import java.io.IOException;
import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.lang.reflect.InvocationTargetException;
import java.net.Socket;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/** Shows the owner's pairing credentials, then hands ongoing session controls to the main window. */
final class LocalSupportPairingDialog {
    private static final String TUNER_DISCONNECTED = "The remote tuner disconnected.";

    private final JLabel status = new JLabel("Creating your support session…");
    private final JTextField code = pairingField();
    private final JTextField password = pairingField();
    private final JLabel expiry = new JLabel();
    private final JLabel bannerStatus = new JLabel();
    private final JButton end = new JButton("End Session");
    private final JButton review = new JButton("Review ECU Tune");
    private final JPanel banner = new JPanel(new BorderLayout(12, 0));
    private final JPanel pairingPanel = new JPanel(new GridBagLayout());
    private final Timer deadline = new Timer(0, e -> endSession("Remote support session expired."));
    private final Timer tuneCheck = new Timer(Timeouts.READ_IMAGE_TIMEOUT + 15_000,
        e -> endSession("The remote tuner couldn’t finish loading the ECU tune. Start a new session to try again."));
    private final Timer reconnectCheck = new Timer(500, e -> checkReconnect());
    private final Frame parent;
    private final LocalReadOnlyEcuServer server;
    private final LinkManager link;
    private final ConsoleUI console;
    private final Consumer<JComponent> onBanner;
    private final Runnable onClose;
    private final BiPredicate<BinaryProtocol, Consumer<FirmwareProgress>> startFirmwareUpdate;
    private LocalSupportRelaySession session;
    private volatile LocalSupportRelayOwner owner;
    private Socket tuneReadSocket;
    private boolean operatorAttached;
    private boolean tuningRequested;
    private boolean tuningActive;
    private boolean tuningWasGranted;
    private boolean recovering;
    private boolean recovered;
    private String recoveryBlockReason;
    private BinaryProtocol sharedEcu;
    private String sharedPort;
    private boolean tunerDisconnected;
    private BinaryProtocol firmwareUpdateEcu;
    private boolean firmwareMaintenance;
    private boolean firmwareProgressFinished;
    private volatile boolean ending;
    private boolean finished;
    private boolean dismissed;
    private Runnable closePairingPanel;

    LocalSupportPairingDialog(Frame parent, LocalReadOnlyEcuServer server, LinkManager link, ConsoleUI console,
                              Consumer<JComponent> onBanner, Runnable onClose,
                              BiPredicate<BinaryProtocol, Consumer<FirmwareProgress>> startFirmwareUpdate) {
        this.parent = parent;
        this.server = server;
        this.link = link;
        sharedEcu = link.getBinaryProtocol();
        sharedPort = link.getLastTriedPort();
        this.console = console;
        this.onBanner = onBanner;
        this.onClose = onClose;
        this.startFirmwareUpdate = startFirmwareUpdate;
        deadline.setRepeats(false);
        tuneCheck.setRepeats(false);

        JPanel form = new JPanel(new GridLayout(0, 1, 8, 8));
        form.setOpaque(false);
        JLabel title = new JLabel("Share your ECU");
        title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D() * 1.6f));
        form.add(title);
        form.add(new JLabel("Give these details to someone you trust to view, change, and save your ECU tune."));
        if (startFirmwareUpdate != null) {
            form.add(new JLabel("The tuner can also start a firmware update on this Console."));
            form.add(new JLabel("For an update, keep the engine stopped and maintain stable power."));
        }
        form.add(new JLabel("The session ends automatically within five hours."));
        form.add(status);
        JLabel codeLabel = new JLabel("Support code");
        codeLabel.setLabelFor(code);
        form.add(codeLabel);
        form.add(code);
        JLabel passwordLabel = new JLabel("Password");
        passwordLabel.setLabelFor(password);
        form.add(passwordLabel);
        form.add(password);
        form.add(expiry);
        JButton cancel = new JButton("Cancel Session");
        cancel.addActionListener(e -> stopSupport());
        form.add(cancel);
        StartupCard card = new StartupCard();
        card.addRow(form, 0);
        pairingPanel.add(card);
        pairingPanel.registerKeyboardAction(e -> stopSupport(), KeyStroke.getKeyStroke("ESCAPE"),
            JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        pairingPanel.addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && !pairingPanel.isShowing()) {
                SwingUtilities.invokeLater(() -> {
                    if (closePairingPanel != null && !pairingPanel.isShowing()) {
                        stopSupport();
                    }
                });
            }
        });

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);
        review.addActionListener(e -> reviewTune());
        actions.add(review);
        end.addActionListener(e -> {
            if (finished) {
                close();
            } else {
                stopSupport();
            }
        });
        actions.add(end);
        banner.setOpaque(false);
        banner.setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 4));
        JLabel heading = new JLabel("Remote Support");
        heading.setFont(heading.getFont().deriveFont(Font.BOLD));
        banner.add(heading, BorderLayout.WEST);
        banner.add(bannerStatus, BorderLayout.CENTER);
        banner.add(actions, BorderLayout.EAST);
    }

    boolean show(URI backend, Function<JComponent, Runnable> host) {
        closePairingPanel = host.apply(pairingPanel);
        if (closePairingPanel == null) {
            return false;
        }
        BinaryProtocol initialEcu = sharedEcu;
        startWorker("support pairing", () -> {
            try {
                LocalSupportRelaySession created = LocalSupportRelaySession.create(backend);
                URI relay = LocalSupportRelaySession.socketUri(backend, created.getCode(), "owner");
                LocalSupportRelayOwner connected = new LocalSupportRelayOwner(relay, created.getOwnerSecret(),
                    () -> server.openOwnerTunnelSocket(initialEcu, this::onTuneRead, this::onEcuLost),
                    this::onStatus, server.relayListener());
                SwingUtilities.invokeLater(() -> pairingReady(created, connected));
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> {
                    if (!ending) {
                        finish("Couldn’t connect to the support relay. Check the relay and try again.");
                    }
                });
            }
        });
        return true;
    }

    private void hidePairingPanel() {
        Runnable close = closePairingPanel;
        closePairingPanel = null;
        if (close != null) {
            close.run();
        }
    }

    private static JTextField pairingField() {
        JTextField field = new JTextField();
        SupportCredentialFont.applyTo(field);
        field.setEditable(false);
        field.setVisible(false);
        return field;
    }

    private void pairingReady(LocalSupportRelaySession created, LocalSupportRelayOwner connected) {
        if (ending) {
            startWorker("cancel support pairing", () -> {
                try (LocalSupportRelayOwner cancelled = connected) {
                    cancelled.revokeAndAwait(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            return;
        }
        owner = connected;
        session = created;
        code.setText(created.getCode());
        password.setText(created.getPassword());
        code.setVisible(true);
        password.setVisible(true);
        code.requestFocusInWindow();
        code.selectAll();
        expiry.setText("Ends on " + LocalSupportRelaySession.formatEndTime(created.getExpiresAt()));
        long remaining = Duration.between(Instant.now(), created.getExpiresAt()).toMillis();
        deadline.setInitialDelay((int) Math.max(0, Math.min(remaining, LocalSupportRelaySession.MAX_SESSION_MILLIS)));
        deadline.start();
        if (operatorAttached) {
            operatorConnected();
            requestTuning();
        } else {
            status.setText("Waiting for your remote tuner to connect…");
        }
    }

    private void onStatus(String message) {
        SwingUtilities.invokeLater(() -> {
            if (ending) {
                return;
            }
            if (LocalSupportRelayTunnel.FIRMWARE_REVIEW_REQUEST.equals(message) && tuningActive) {
                BinaryProtocol ecu = link.getBinaryProtocol();
                boolean accepted = startFirmwareUpdate != null && Instant.now().isBefore(session.getExpiresAt())
                    && server.isTuningActive(tuneReadSocket, ecu);
                if (owner.answerFirmwareReview(tuneReadSocket, accepted) && accepted) {
                    firmwareUpdateEcu = ecu;
                    firmwareMaintenance = true;
                    firmwareProgressFinished = false;
                    pauseForReconnect("Firmware update in progress. See the " + EcuFirmwareTab.TITLE + " tab.");
                    startFirmwareUpdateAfterHandoff();
                }
            } else if (message.contains("\"peerConnected\":true") && !operatorAttached) {
                operatorAttached = true;
                if (session != null) {
                    operatorConnected();
                    requestTuning();
                }
            } else if (operatorAttached && (message.contains("\"peerConnected\":false")
                    || "owner-relay-reconnected".equals(message))) {
                endAfterTunerDisconnect();
            } else if (message.startsWith("owner-relay-ended") || "owner-relay-reconnect-failed".equals(message)) {
                finish("owner-relay-ended:4001".equals(message)
                    ? "Remote support session expired." : "Lost the connection to the support relay.");
            }
        });
    }

    private void operatorConnected() {
        status.setText("Remote tuner connected. Checking the ECU tune…");
        tuneCheck.start();
    }

    private void onTuneRead(Socket socket) {
        SwingUtilities.invokeLater(() -> {
            if (owner == null || !owner.ownsEcuSocket(socket)) {
                return;
            }
            tuneReadSocket = socket;
            requestTuning();
        });
    }

    private void onEcuLost(Socket socket) {
        LocalSupportRelayOwner relay = owner;
        if (relay != null && relay.pauseEcu(socket)) {
            SwingUtilities.invokeLater(() -> {
                if (!ending) {
                    pauseForReconnect("ECU disconnected. Waiting for it to reconnect…");
                }
            });
        }
    }

    private void pauseForReconnect(String message) {
        recovering = true;
        tuneReadSocket = null;
        tuningRequested = false;
        tuningActive = false;
        recoveryBlockReason = null;
        showConnectedBanner(message);
        reconnectCheck.start();
    }

    private void checkReconnect() {
        if (ending) {
            reconnectCheck.stop();
            return;
        }
        if (!recovering) {
            requestTuning();
            return;
        }
        if ((firmwareMaintenance && !firmwareProgressFinished) || !owner.canResumeEcu()) {
            return;
        }
        BinaryProtocol ecu = link.getBinaryProtocol();
        if (link.isDisconnectedByUser() || ecu == null || ecu.isClosed() || ecu.getControllerConfiguration() == null
                || link.isLocalTuneEditingPaused() && !link.needsRemoteTuneReview()) {
            return;
        }
        if (!matchesSharedEcu(ecu)) {
            endSession("The connected ECU changed. Start a new support session to share it.");
            return;
        }
        try {
            if (owner.resumeEcu(() -> server.openOwnerTunnelSocket(ecu, this::onTuneRead, this::onEcuLost))) {
                recovering = false;
                recovered = true;
                firmwareMaintenance = false;
                sharedEcu = ecu;
                sharedPort = link.getLastTriedPort();
                showConnectedBanner("ECU reconnected. Checking the tuner’s connection…");
                tuneCheck.restart();
            }
        } catch (IOException ignored) {
            // The retiring support socket can still be closing. Try again on the next check.
        }
    }

    private boolean matchesSharedEcu(BinaryProtocol ecu) {
        boolean samePort = Objects.equals(sharedPort, link.getLastTriedPort());
        if (sharedEcu.getStream() instanceof SerialIoStream && ecu.getStream() instanceof SerialIoStream) {
            SerialIoStream previous = (SerialIoStream) sharedEcu.getStream();
            SerialIoStream current = (SerialIoStream) ecu.getStream();
            String serial = previous.getUsbSerialNumber();
            String newSerial = current.getUsbSerialNumber();
            if (serial != null && newSerial != null && !serial.equals(newSerial)) {
                return false;
            }
            String location = previous.getUsbPortLocation();
            String newLocation = current.getUsbPortLocation();
            if (location != null && newLocation != null) {
                samePort = location.equals(newLocation);
            } else if (serial != null && newSerial != null) {
                samePort = true;
            }
        }
        if (!samePort) {
            return false;
        }
        if (!firmwareMaintenance || ecu == sharedEcu) {
            return Objects.equals(sharedEcu.signature, ecu.signature);
        }
        RusEfiSignature before = SignatureHelper.parse(sharedEcu.signature);
        RusEfiSignature after = SignatureHelper.parse(ecu.signature);
        return before != null && after != null
            ? before.getBundleTarget().equalsIgnoreCase(after.getBundleTarget())
            : Objects.equals(sharedEcu.signature, ecu.signature);
    }

    private void requestTuning() {
        if (ending || recovering || tuningRequested || !operatorAttached || owner == null || tuneReadSocket == null) {
            return;
        }
        if (recovered && !tuningWasGranted) {
            reconnectCheck.stop();
            showConnectedBanner("Tuner reconnected · View only");
            return;
        }
        String reason = console.remoteTuningBlockReason();
        if (reason != null) {
            if (recovered) {
                if (!reason.equals(recoveryBlockReason)) {
                    recoveryBlockReason = reason;
                    showConnectedBanner("Tuner reconnected · View only. " + reason);
                }
            } else {
                endSession("Session ended. " + reason);
            }
            return;
        }
        tuningRequested = true;
        BinaryProtocol expected = link.getBinaryProtocol();
        Socket socket = tuneReadSocket;
        LocalSupportRelayOwner relay = owner;
        startWorker("verify support tune", () -> {
            try {
                String requestId = ending ? null : server.prepareTuning(socket, expected,
                    LocalSupportRelaySession.MAX_SESSION_MILLIS, new TuneHandoff(socket));
                SwingUtilities.invokeLater(() -> finishTuneVerification(relay, socket, requestId));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    private void finishTuneVerification(LocalSupportRelayOwner relay, Socket socket, String requestId) {
        if (ending || !relay.ownsEcuSocket(socket)) {
            server.cancelPendingTuning(socket, requestId);
            return;
        }
        // The local gate is held now. Check for workspace edits made while it was being acquired.
        String reason = console.remoteTuningBlockReason();
        if (requestId != null && reason == null && relay.grantSessionTuning(socket, requestId, startFirmwareUpdate != null)) {
            return;
        }
        server.cancelPendingTuning(socket, requestId);
        if (!recovered) {
            endSession("Couldn’t verify that both Consoles have the current ECU tune. Start a new session to try again.");
        } else if (reason != null) {
            tuningRequested = false;
            requestTuning();
        } else {
            reconnectCheck.stop();
            showConnectedBanner("Tuner reconnected · View only. Couldn’t verify the current ECU tune.");
        }
    }

    private final class TuneHandoff implements LocalReadOnlyEcuServer.TuningListener {
        private final Socket socket;
        private final AtomicBoolean refreshQueued = new AtomicBoolean();
        private volatile VerifiedTune latest;
        private ConfigurationImage lastMirroredImage; // EDT only

        private TuneHandoff(Socket socket) {
            this.socket = socket;
        }

        @Override
        public void tuningStarted() {
            SwingUtilities.invokeLater(() -> {
                if (!ending) {
                    tuningWasGranted = true;
                    if (!recovering && owner.ownsEcuSocket(socket)) {
                        tuningActive = true;
                        reconnectCheck.stop();
                        showConnectedBanner("Tuner connected · Live changes in Tuning · Local editing paused");
                    }
                }
            });
        }

        @Override
        public void tuneChanged(BinaryProtocol ecu, ConfigurationImage configuration, boolean burned) {
            VerifiedTune previous = latest;
            latest = new VerifiedTune(ecu, configuration, burned ? configuration : previous == null ? null : previous.burned);
            // A burst of chunks only needs the newest verified image. Never hold up the ECU reply for Swing.
            if (refreshQueued.compareAndSet(false, true)) {
                SwingUtilities.invokeLater(() -> {
                    refreshQueued.set(false);
                    if (!ending && !link.needsRemoteTuneReview() && owner.ownsEcuSocket(socket)) {
                        mirror(latest);
                    }
                });
            }
        }

        private boolean mirror(VerifiedTune tune) {
            if (console.adoptRemoteTune(tune.ecu, tune.image, tune.burned, false, lastMirroredImage)) {
                lastMirroredImage = tune.image;
                return true;
            }
            return false;
        }

        @Override
        public boolean adoptTune() {
            VerifiedTune tune = latest;
            // USB recovery reads a fresh tune before granting again. An acknowledged write needs
            // no adoption into the dead connection; uncertain writes still require owner review.
            return tune == null || tune.ecu.isClosed() && owner.isEcuPaused() || onEdt(() -> mirror(tune));
        }

        @Override
        public void tuningEnded() {
            SwingUtilities.invokeLater(() -> {
                if (!ending && (recovering || owner.isEcuPaused() || recovered && !owner.ownsEcuSocket(socket))) {
                    startFirmwareUpdateAfterHandoff();
                } else if (!ending) {
                    if (!Instant.now().isBefore(session.getExpiresAt())) {
                        finish("Remote support session expired.");
                    } else if (tuningActive) {
                        // The relay can withdraw the grant before reporting the peer disconnect.
                        endAfterTunerDisconnect();
                    } else if (!recovered) {
                        endSession("Couldn’t enable remote tuning. Start a new session to try again.");
                    } else if (tuningRequested && reconnectCheck.isRunning()) {
                        reconnectCheck.stop();
                        showConnectedBanner("Tuner reconnected · View only. Couldn’t enable tuning access.");
                    }
                }
                refreshBannerActions();
                if (finished) {
                    onBanner.accept(banner);
                    startFirmwareUpdateAfterHandoff();
                }
            });
        }
    }

    private static final class VerifiedTune {
        final BinaryProtocol ecu;
        final ConfigurationImage image;
        final ConfigurationImage burned;

        private VerifiedTune(BinaryProtocol ecu, ConfigurationImage image, ConfigurationImage burned) {
            this.ecu = ecu;
            this.image = image;
            this.burned = burned;
        }
    }

    private void showConnectedBanner(String message) {
        tuneCheck.stop();
        bannerStatus.setText(message + "  ·  Ends on " + LocalSupportRelaySession.formatEndTime(session.getExpiresAt()));
        refreshBannerActions();
        hidePairingPanel();
        onBanner.accept(banner);
    }

    private void refreshBannerActions() {
        boolean needsReview = (finished || recovered || recovering) && link.needsRemoteTuneReview();
        boolean editingPaused = link.isLocalTuneEditingPaused();
        review.setVisible(needsReview);
        if (needsReview) {
            bannerStatus.setText("Review the ECU tune before editing. The last remote change couldn’t be confirmed.");
        } else if (finished && tunerDisconnected) {
            bannerStatus.setText(TUNER_DISCONNECTED + (editingPaused ? " Finishing tune handoff…"
                : " You can edit again."));
        }
        end.setText(finished ? "Dismiss" : "End Session");
        end.setEnabled(finished ? !editingPaused : !ending);
    }

    private void stopSupport() {
        if (owner == null && !operatorAttached) {
            close();
        } else {
            endSession("Remote support session ended.");
        }
    }

    private void endSession(String message) {
        endSession(message, false);
    }

    private void endAfterTunerDisconnect() {
        endSession(TUNER_DISCONNECTED, true);
    }

    private void endSession(String message, boolean tunerDisconnected) {
        if (ending) {
            return;
        }
        ending = true;
        this.tunerDisconnected = tunerDisconnected;
        deadline.stop();
        tuneCheck.stop();
        reconnectCheck.stop();
        server.stopTuning();
        status.setText("Ending the support session…");
        bannerStatus.setText(status.getText());
        refreshBannerActions();
        LocalSupportRelayOwner relay = owner;
        if (relay == null) {
            finish(message);
            return;
        }
        Instant expiresAt = session.getExpiresAt();
        startWorker("end support session", () -> {
            boolean confirmed = false;
            try {
                confirmed = relay.revokeAndAwait(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                relay.close();
            }
            String result = tunerDisconnected || confirmed || !Instant.now().isBefore(expiresAt) ? message
                : "ECU access closed. Couldn’t confirm the code was cancelled. Expires on "
                    + LocalSupportRelaySession.formatEndTime(expiresAt) + ".";
            SwingUtilities.invokeLater(() -> finish(result));
        });
    }

    private void finish(String message) {
        if (dismissed) {
            return;
        }
        ending = true;
        finished = true;
        deadline.stop();
        tuneCheck.stop();
        reconnectCheck.stop();
        server.stopTuning();
        if (owner != null) {
            owner.close();
        }
        bannerStatus.setText(message);
        refreshBannerActions();
        hidePairingPanel();
        onBanner.accept(banner);
        startFirmwareUpdateAfterHandoff();
    }

    private void startFirmwareUpdateAfterHandoff() {
        if (firmwareUpdateEcu == null || dismissed || link.isLocalTuneEditingPaused() && !link.needsRemoteTuneReview()) {
            return;
        }
        BinaryProtocol ecu = firmwareUpdateEcu;
        firmwareUpdateEcu = null;
        if (link.needsRemoteTuneReview()) {
            publishFirmwareProgress(new FirmwareProgress("FAILED", 0));
            endSession("The firmware update didn’t start. Review the ECU tune before editing.");
            return;
        }
        publishFirmwareProgress(new FirmwareProgress("PREPARING", 0));
        boolean started = link.getBinaryProtocol() == ecu && !ecu.isClosed()
            && startFirmwareUpdate.test(ecu, this::publishFirmwareProgress);
        if (!started) {
            publishFirmwareProgress(new FirmwareProgress("FAILED", 0));
        }
        bannerStatus.setText(started ? "Firmware update handed off to this Console. See the " + EcuFirmwareTab.TITLE + " tab for progress."
            : "The firmware update didn’t start. Check the connected ECU and the " + EcuFirmwareTab.TITLE + " tab.");
    }

    private void publishFirmwareProgress(FirmwareProgress progress) {
        LocalSupportRelayOwner relay = owner;
        relay.sendFirmwareProgress(progress);
        if (progress.isTerminal()) {
            SwingUtilities.invokeLater(() -> {
                if (ending || firmwareProgressFinished) {
                    return;
                }
                firmwareProgressFinished = true;
                if (relay.canResumeEcu()) {
                    showConnectedBanner("Firmware update ended. Waiting for the ECU connection…");
                    checkReconnect();
                } else {
                    endSession("Firmware update ended. See the " + EcuFirmwareTab.TITLE + " tab for the result.");
                }
            });
        }
    }

    private void reviewTune() {
        int choice = JOptionPane.showConfirmDialog(parent,
            "Load the current ECU tune into this Console?\n"
                + "Save any local changes you want to keep first. This won’t change the tune on the ECU.",
            "Review ECU Tune", JOptionPane.OK_CANCEL_OPTION);
        if (choice != JOptionPane.OK_OPTION) {
            return;
        }
        BinaryProtocol protocol = link.getBinaryProtocol();
        if (protocol == null || protocol.isClosed()) {
            JOptionPane.showMessageDialog(parent, "Connect to the ECU before reviewing its tune.");
            return;
        }
        JDialog waiting = new JDialog(parent, "Reading ECU Tune", Dialog.ModalityType.APPLICATION_MODAL);
        waiting.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        waiting.add(new JLabel("Reading and checking the ECU tune…"));
        waiting.pack();
        waiting.setLocationRelativeTo(parent);
        SwingUtilities.invokeLater(() -> link.execute(() -> {
            boolean reviewed = false;
            try {
                reviewed = link.reviewRemoteTune(protocol,
                    image -> onEdt(() -> console.adoptRemoteTune(protocol, image, null, true, null)));
            } finally {
                boolean success = reviewed;
                SwingUtilities.invokeLater(() -> {
                    refreshBannerActions();
                    bannerStatus.setText(success ? "ECU tune checked. You can edit locally again."
                        : "Couldn’t read or verify the ECU tune. Editing is still paused.");
                    onBanner.accept(banner);
                    waiting.dispose();
                });
            }
        }));
        waiting.setVisible(true);
    }

    private static boolean onEdt(BooleanSupplier action) {
        AtomicBoolean adopted = new AtomicBoolean();
        try {
            SwingUtilities.invokeAndWait(() -> adopted.set(action.getAsBoolean()));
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

    void close() {
        if (dismissed) {
            return;
        }
        dismissed = true;
        ending = true;
        deadline.stop();
        tuneCheck.stop();
        reconnectCheck.stop();
        server.stopTuning();
        if (owner != null) {
            owner.close();
        }
        hidePairingPanel();
        onBanner.accept(null);
        onClose.run();
    }
}
