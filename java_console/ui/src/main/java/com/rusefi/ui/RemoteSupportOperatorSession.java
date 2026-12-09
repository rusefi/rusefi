package com.rusefi.ui;

import com.rusefi.io.tcp.LocalSupportRelaySession;
import com.rusefi.io.tcp.LocalSupportRelayTunnel;
import com.rusefi.io.UpdateOperationCallbacks.FirmwareProgress;
import com.rusefi.io.UpdateOperationCallbacks.FirmwareUpdateStage;
import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.json.simple.parser.ParseException;

import java.io.Closeable;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.Socket;
import java.time.Instant;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.UUID;

/** Owns the loopback adapter and relay tunnel for one GUI operator session. */
public final class RemoteSupportOperatorSession implements Closeable {
    private static final String WAITING_FOR_OWNER = "Waiting for the ECU owner to connect…";
    private static final String CHECKING_TUNE = "Connected. Checking tuning access…";
    private static final String READ_ONLY = "Connected to the ECU. View only.";

    private static final class TuneGrant {
        final Instant expiry;
        final long deadlineNanos;
        final boolean firmwareReview;

        TuneGrant(Instant expiry, long deadlineNanos, boolean firmwareReview) {
            this.expiry = expiry;
            this.deadlineNanos = deadlineNanos;
            this.firmwareReview = firmwareReview;
        }
    }

    private final ServerSocket listener;
    private final URI relayUri;
    private final char[] password;
    private final Consumer<String> status;
    private final Consumer<String> onLost;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean firmwareReviewRequested = new AtomicBoolean();
    private volatile LocalSupportRelayTunnel tunnel;
    private volatile Socket localConsole;
    private volatile boolean ownerConnected;
    private volatile TuneGrant tuneGrant;
    private volatile boolean firmwareReviewApproved;
    private volatile FirmwareProgress firmwareProgress;
    private volatile String completedFirmwareStatus;
    private volatile Consumer<FirmwareProgress> firmwareProgressListener = progress -> {};
    private volatile Consumer<Boolean> ecuTransportListener = connected -> {};

    public RemoteSupportOperatorSession(URI backend, String code, char[] password,
                                        Consumer<String> status, Consumer<String> onLost) throws IOException {
        this.relayUri = LocalSupportRelaySession.socketUri(backend, code, "operator");
        if (password == null || password.length == 0) {
            throw new IllegalArgumentException("Session password is required.");
        }
        this.password = password.clone();
        this.status = status;
        this.onLost = onLost;
        listener = LocalSupportRelayTunnel.listenForOperator(0);
        Thread accept = new Thread(this::acceptConsole, "remote support operator");
        accept.setDaemon(true);
        accept.start();
    }

    public int getLocalPort() {
        return listener.getLocalPort();
    }

    public boolean supportsOutputBatch() {
        LocalSupportRelayTunnel connection = tunnel;
        return connection != null && connection.peerSupportsOutputBatch();
    }

    public boolean canBatchRemoteOutputText() {
        LocalSupportRelayTunnel connection = tunnel;
        return connection != null && connection.peerSupportsOutputTextBatch();
    }

    public boolean supportsTelemetryStream() {
        LocalSupportRelayTunnel connection = tunnel;
        return connection != null && connection.supportsTelemetryStream();
    }

    public boolean subscribeTelemetry(byte[] ranges, BiConsumer<Long, byte[]> receiver) {
        LocalSupportRelayTunnel connection = tunnel;
        return connection != null && connection.subscribeTelemetry(ranges, receiver);
    }

    public void setFirmwareProgressListener(Consumer<FirmwareProgress> listener) {
        firmwareProgressListener = listener;
    }

    public void setEcuTransportListener(Consumer<Boolean> listener) {
        ecuTransportListener = listener;
    }

    /** True only while a valid, unexpired owner grant has been reported by the relay. */
    public boolean isTuningAllowed() {
        TuneGrant grant = tuneGrant;
        return !closed.get() && ownerConnected && grant != null
            && grant.deadlineNanos - System.nanoTime() > 0;
    }

    public boolean canRequestFirmwareReview() {
        TuneGrant grant = tuneGrant;
        return grant != null && grant.firmwareReview && tunnel != null && isTuningAllowed() && !firmwareReviewRequested.get();
    }

    public void requestFirmwareReview() {
        LocalSupportRelayTunnel connection = tunnel;
        if (connection == null || !canRequestFirmwareReview() || !firmwareReviewRequested.compareAndSet(false, true)) {
            return;
        }
        status.accept("Firmware update requested. Waiting for the owner’s Console.");
        if (!connection.requestFirmwareReview()) {
            firmwareReviewRequested.set(false);
            if (!closed.get()) {
                status.accept("Couldn’t send the firmware request.");
            }
        }
    }

    private void acceptConsole() {
        try {
            Socket socket = listener.accept();
            if (closed.get()) {
                socket.close();
                return;
            }
            localConsole = socket;
            String credential = new String(password);
            Arrays.fill(password, '\0');
            LocalSupportRelayTunnel connection =
                LocalSupportRelayTunnel.connectOperator(relayUri, credential, socket, this::onRelayStatus, true);
            tunnel = connection;
            if (closed.get()) {
                connection.close();
                return;
            }
            if (isTuningAllowed()) {
                publishTuneStatus();
            }
            while (!closed.get()) {
                Socket resumed = listener.accept();
                if (closed.get() || !connection.resumeOperatorEcu(resumed)) {
                    resumed.close();
                } else {
                    localConsole = resumed;
                }
            }
        } catch (IOException | RuntimeException e) {
            if (!closed.get()) {
                end("Couldn’t connect. Check the support code, password, and relay connection.");
            }
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private void onRelayStatus(String message) {
        if ("relay-connected".equals(message)) {
            status.accept(WAITING_FOR_OWNER);
            return;
        }
        if ("relay-closed".equals(message) || "relay-error".equals(message)) {
            LocalSupportRelayTunnel connection = tunnel;
            int code = connection == null ? -1 : connection.getCloseCode();
            if (firmwareReviewApproved) {
                end(firmwareDisconnectStatus());
            } else if (code == 4001) {
                end("Remote support session expired.");
            } else if (code == 4000) {
                end("The ECU owner ended the session.");
            } else if (ownerConnected) {
                end("Lost the connection to the remote ECU.");
            } else {
                end("Couldn’t connect. Check the support code, password, and relay connection.");
            }
            return;
        }
        if (firmwareReviewRequested.get() && LocalSupportRelayTunnel.FIRMWARE_REVIEW_APPROVED.equals(message)) {
            firmwareReviewApproved = true;
            tuneGrant = null;
            ecuTransportListener.accept(false);
            publishFirmwareProgress(new FirmwareProgress("PREPARING", 0));
            return;
        }
        if (LocalSupportRelayTunnel.ECU_PAUSED.equals(message)) {
            tuneGrant = null;
            ecuTransportListener.accept(false);
            status.accept("The ECU disconnected. Waiting for the owner’s Console to reconnect…");
            return;
        }
        if (LocalSupportRelayTunnel.ECU_RESUMED.equals(message)) {
            if (firmwareReviewApproved) {
                completedFirmwareStatus = firmwareProgress != null && firmwareProgress.isTerminal()
                    ? firmwareStatus(firmwareProgress) : null;
                firmwareReviewApproved = false;
                firmwareProgress = null;
                firmwareProgressListener.accept(null);
            }
            ecuTransportListener.accept(true);
            publishConnectionStatus("Reconnecting to the ECU. View only until tuning access is verified.");
            return;
        }
        if (firmwareReviewRequested.get() && LocalSupportRelayTunnel.FIRMWARE_REVIEW_DECLINED.equals(message)) {
            status.accept("The owner’s Console couldn’t start the firmware update.");
            return;
        }
        try {
            Object parsed = new JSONParser().parse(message);
            if (!(parsed instanceof JSONObject)) {
                return;
            }
            JSONObject event = (JSONObject) parsed;
            if (firmwareReviewApproved && "maintenance".equals(event.get("type")) && "progress".equals(event.get("action"))
                    && event.get("stage") instanceof String && event.get("percent") instanceof Long) {
                long percent = (Long) event.get("percent");
                FirmwareProgress progress = new FirmwareProgress((String) event.get("stage"), (int) percent);
                if (percent >= 0 && percent <= 100 && (firmwareProgress == null || !firmwareProgress.isTerminal())) {
                    publishFirmwareProgress(progress);
                }
            } else if ("status".equals(event.get("type")) && event.get("peerConnected") instanceof Boolean) {
                boolean connected = Boolean.TRUE.equals(event.get("peerConnected"));
                if (connected) {
                    if (!ownerConnected) {
                        ownerConnected = true;
                        status.accept(CHECKING_TUNE);
                    }
                } else if (ownerConnected) {
                    ownerConnected = false;
                    tuneGrant = null;
                    end(firmwareReviewApproved ? firmwareDisconnectStatus() : "The ECU owner disconnected.");
                } else {
                    status.accept(WAITING_FOR_OWNER);
                }
            } else if ("lease".equals(event.get("type")) && event.get("active") instanceof Boolean) {
                if (!Boolean.TRUE.equals(event.get("active"))) {
                    TuneGrant previous = tuneGrant;
                    tuneGrant = null;
                    if (previous != null && ownerConnected) {
                        status.accept(READ_ONLY);
                    }
                    return;
                }
                Object requestIdValue = event.get("requestId");
                String requestId = requestIdValue instanceof String ? (String) requestIdValue : null;
                if (!isCanonicalUuid(requestId)) {
                    tuneGrant = null;
                    status.accept(READ_ONLY);
                    return;
                }
                Object expiresAt = event.get("expiresAt");
                Instant expiry;
                long remainingMs;
                try {
                    expiry = expiresAt instanceof String ? Instant.parse((String) expiresAt) : null;
                    remainingMs = expiry == null ? -1 : Duration.between(Instant.now(), expiry).toMillis();
                } catch (DateTimeParseException | ArithmeticException ignored) {
                    expiry = null;
                    remainingMs = -1;
                }
                if (!ownerConnected || expiry == null || remainingMs < 1
                        || remainingMs > LocalSupportRelaySession.MAX_SESSION_MILLIS) {
                    tuneGrant = null;
                    status.accept(READ_ONLY);
                } else {
                    TuneGrant grant = new TuneGrant(expiry, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(remainingMs),
                        Boolean.TRUE.equals(event.get("firmwareReview")));
                    tuneGrant = grant;
                    publishTuneStatus();
                    CompletableFuture.delayedExecutor(remainingMs, TimeUnit.MILLISECONDS).execute(() -> {
                        if (tuneGrant == grant && !isTuningAllowed()) {
                            tuneGrant = null;
                            status.accept(READ_ONLY);
                        }
                    });
                }
            }
        } catch (ParseException ignored) {
            // Non-control messages are not operator status.
        }
    }

    private void publishFirmwareProgress(FirmwareProgress progress) {
        if (firmwareProgress != null) {
            progress = new FirmwareProgress(progress.stage(), Math.max(progress.percent(), firmwareProgress.percent()));
        }
        String message = firmwareStatus(progress);
        if (message != null) {
            firmwareProgress = progress;
            firmwareProgressListener.accept(progress);
            status.accept(message);
        }
    }

    private static String firmwareStatus(FirmwareProgress progress) {
        switch (progress.stage()) {
            case "PREPARING":
                return "Preparing firmware update on the owner’s Console.";
            case "FINISHED":
                return "Update steps finished. Check the ECU version on the owner’s Console.";
            case "WARNING":
                return "Update finished with warnings. Check the owner’s Console.";
            case "FAILED":
                return "Firmware update did not complete. Check the owner’s Console.";
            default:
                try {
                    return "Firmware update: " + FirmwareUpdateStage.valueOf(progress.stage()).getDescription();
                } catch (IllegalArgumentException ignored) {
                    return null;
                }
        }
    }

    private String firmwareDisconnectStatus() {
        FirmwareProgress progress = firmwareProgress;
        return progress != null && progress.isTerminal() ? firmwareStatus(progress)
            : "Firmware progress connection lost. Check the update on the owner’s Console.";
    }

    private void publishTuneStatus() {
        TuneGrant grant = tuneGrant;
        if (grant != null) {
            publishConnectionStatus("Connected. Tuning available until " + LocalSupportRelaySession.formatEndTime(grant.expiry) + ".");
        }
    }

    private void publishConnectionStatus(String connection) {
        String result = completedFirmwareStatus;
        status.accept(result == null ? connection : connection + " " + result);
    }

    private void end(String reason) {
        if (closed.compareAndSet(false, true)) {
            tuneGrant = null;
            closeResources();
            status.accept(reason);
            onLost.accept(reason);
        }
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            tuneGrant = null;
            closeResources();
        }
    }

    private static boolean isCanonicalUuid(String value) {
        if (value == null) {
            return false;
        }
        try {
            return UUID.fromString(value).toString().equalsIgnoreCase(value);
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private void closeResources() {
        Arrays.fill(password, '\0');
        try {
            listener.close();
        } catch (IOException ignored) {
        }
        LocalSupportRelayTunnel currentTunnel = tunnel;
        if (currentTunnel != null) {
            currentTunnel.close();
        }
        Socket currentConsole = localConsole;
        if (currentConsole != null) {
            try {
                currentConsole.close();
            } catch (IOException ignored) {
            }
        }
    }
}
