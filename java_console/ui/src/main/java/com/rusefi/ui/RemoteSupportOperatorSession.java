package com.rusefi.ui;

import com.rusefi.io.tcp.LocalSupportRelaySession;
import com.rusefi.io.tcp.LocalSupportRelayTunnel;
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
import java.util.function.Consumer;
import java.util.UUID;

/** Owns the loopback adapter and relay tunnel for one GUI operator session. */
public final class RemoteSupportOperatorSession implements Closeable {
    private static final String WAITING_FOR_OWNER = "Waiting for the ECU owner to connect…";
    private static final String CHECKING_TUNE = "Connected. Checking tuning access…";
    private static final String READ_ONLY = "Connected to the ECU. View only.";

    private static final class TuneGrant {
        final long deadlineNanos;

        TuneGrant(long deadlineNanos) {
            this.deadlineNanos = deadlineNanos;
        }
    }

    private final ServerSocket listener;
    private final URI relayUri;
    private final char[] password;
    private final Consumer<String> status;
    private final Consumer<String> onLost;
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile LocalSupportRelayTunnel tunnel;
    private volatile Socket localConsole;
    private volatile boolean ownerConnected;
    private volatile TuneGrant tuneGrant;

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

    /** True only while a valid, unexpired owner grant has been reported by the relay. */
    public boolean isTuningAllowed() {
        TuneGrant grant = tuneGrant;
        return !closed.get() && ownerConnected && grant != null
            && grant.deadlineNanos - System.nanoTime() > 0;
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
            tunnel = LocalSupportRelayTunnel.connectOperator(relayUri, credential, socket, this::onRelayStatus);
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
            if (code == 4001) {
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
        try {
            Object parsed = new JSONParser().parse(message);
            if (!(parsed instanceof JSONObject)) {
                return;
            }
            JSONObject event = (JSONObject) parsed;
            if ("status".equals(event.get("type")) && event.get("peerConnected") instanceof Boolean) {
                boolean connected = Boolean.TRUE.equals(event.get("peerConnected"));
                if (connected) {
                    if (!ownerConnected) {
                        ownerConnected = true;
                        status.accept(CHECKING_TUNE);
                    }
                } else if (ownerConnected) {
                    ownerConnected = false;
                    tuneGrant = null;
                    end("The ECU owner disconnected.");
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
                    TuneGrant grant = new TuneGrant(
                        System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(remainingMs));
                    tuneGrant = grant;
                    status.accept("Connected. Tuning available until " + LocalSupportRelaySession.formatEndTime(expiry) + ".");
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
