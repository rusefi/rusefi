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
    private static final long MAX_GRANT_MILLIS = 300_000;

    private static final class TuneGrant {
        final String requestId;
        final Instant expiresAt;
        final long deadlineNanos;

        TuneGrant(String requestId, Instant expiresAt, long deadlineNanos) {
            this.requestId = requestId;
            this.expiresAt = expiresAt;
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
                end("Relay connection failed; detached.");
            }
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private void onRelayStatus(String message) {
        if ("relay-connected".equals(message)) {
            status.accept("Relay connected; waiting for ECU owner (ECU writes blocked; read-only).");
            return;
        }
        if ("relay-closed".equals(message) || "relay-error".equals(message)) {
            end("Relay disconnected; detached.");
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
                    ownerConnected = true;
                    status.accept(isTuningAllowed()
                        ? "ECU owner connected; tuning grant active until " + tuneGrant.expiresAt + "."
                        : "ECU owner connected; ECU writes blocked until tuning is granted (read-only).");
                } else if (ownerConnected) {
                    ownerConnected = false;
                    tuneGrant = null;
                    end("ECU owner disconnected; detached.");
                } else {
                    status.accept("Relay connected; waiting for ECU owner (ECU writes blocked; read-only).");
                }
            } else if ("lease".equals(event.get("type")) && event.get("active") instanceof Boolean) {
                if (!Boolean.TRUE.equals(event.get("active"))) {
                    tuneGrant = null;
                    status.accept(ownerConnected
                        ? "ECU owner connected; ECU writes blocked until tuning is granted (read-only)."
                        : "Waiting for ECU owner (ECU writes blocked; read-only).");
                    return;
                }
                Object requestIdValue = event.get("requestId");
                String requestId = requestIdValue instanceof String ? (String) requestIdValue : null;
                if (!isCanonicalUuid(requestId)) {
                    tuneGrant = null;
                    status.accept("Owner grant is invalid; ECU writes remain blocked.");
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
                if (!ownerConnected || expiry == null || remainingMs < 1 || remainingMs > MAX_GRANT_MILLIS) {
                    tuneGrant = null;
                    status.accept("Owner grant is unavailable, invalid, or expired; ECU writes remain blocked.");
                } else {
                    TuneGrant grant = new TuneGrant(requestId, expiry,
                        System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(remainingMs));
                    tuneGrant = grant;
                    status.accept("Owner-granted tuning active until " + grant.expiresAt + ".");
                    CompletableFuture.delayedExecutor(remainingMs, TimeUnit.MILLISECONDS).execute(() -> {
                        if (tuneGrant == grant && !isTuningAllowed()) {
                            tuneGrant = null;
                            status.accept("Owner grant expired; ECU writes blocked (read-only).");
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
