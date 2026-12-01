package com.rusefi.io.tcp;

import com.rusefi.io.UpdateOperationCallbacks.FirmwareProgress;
import org.java_websocket.client.WebSocketClient;
import org.java_websocket.drafts.Draft_6455;
import org.java_websocket.extensions.DefaultExtension;
import org.java_websocket.handshake.ServerHandshake;
import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.json.simple.parser.ParseException;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * Opaque byte bridge between a local TCP endpoint and a paired WebSocket.
 * Never opens an ECU port; the owner connects to LocalReadOnlyEcuServer instead.
 */
public final class LocalSupportRelayTunnel implements Closeable {
    public static final String FIRMWARE_REVIEW_REQUEST = "{\"type\":\"maintenance\",\"action\":\"request-firmware-review\"}";
    public static final String FIRMWARE_REVIEW_APPROVED = "{\"type\":\"maintenance\",\"action\":\"review-approved\"}";
    public static final String FIRMWARE_REVIEW_DECLINED = "{\"type\":\"maintenance\",\"action\":\"review-declined\"}";

    public interface OwnerListener {
        default void onPeerAttached(Socket socket) { }
        default void onPeerDetached(Socket socket) { }
        default void onLeaseStatus(Socket socket, LeaseStatus status) { }
        default void onAuthorizationInvalidated(Socket socket) { }
    }

    public static final class LeaseStatus {
        private final boolean active;
        private final String expiresAt;
        private final String requestId;

        private LeaseStatus(boolean active, String expiresAt, String requestId) {
            this.active = active;
            this.expiresAt = expiresAt;
            this.requestId = requestId;
        }

        public boolean isActive() {
            return active;
        }

        public String getExpiresAt() {
            return expiresAt;
        }

        public String getRequestId() {
            return requestId;
        }
    }

    private static final OwnerListener NO_OWNER_LISTENER = new OwnerListener() { };
    private static final int CHUNK_BYTES = 4096;
    private static final int MAX_FRAME_BYTES = 65536;
    private final Socket local;
    private final boolean owner;
    private final OwnerListener ownerListener;
    private final WebSocketClient relay;
    private final Semaphore credits = new Semaphore(1);
    private final CountDownLatch relayClosed = new CountDownLatch(1);
    private volatile boolean peerDisconnectedBeforeAck;
    private volatile int closeCode;
    private volatile boolean peerConnected;
    private volatile boolean closed;
    private volatile boolean rotateForDetach;
    private volatile boolean maintenance;
    private final ExecutorService localWriter = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "support relay TCP writer");
        thread.setDaemon(true);
        return thread;
    });

    public static LocalSupportRelayTunnel connectOwner(
        URI relayUri, String ownerSecret, int localSupportPort, Consumer<String> status
    ) throws IOException {
        return connect(relayUri, ownerSecret,
            new Socket("127.0.0.1", localSupportPort), status, true, NO_OWNER_LISTENER);
    }

    public static LocalSupportRelayTunnel connectOwner(
        URI relayUri, String ownerSecret, Socket localSupportSocket, Consumer<String> status,
        OwnerListener ownerListener
    ) throws IOException {
        return connect(relayUri, ownerSecret, localSupportSocket, status, true, ownerListener);
    }

    public static ServerSocket listenForOperator(int port) throws IOException {
        return new ServerSocket(port, 1, InetAddress.getByName("127.0.0.1"));
    }

    /** The operator's normal Console connects to the supplied loopback socket. */
    public static LocalSupportRelayTunnel connectOperator(
        URI relayUri, String password, Socket localConsole, Consumer<String> status
    ) throws IOException {
        if (!localConsole.getInetAddress().isLoopbackAddress()) {
            localConsole.close();
            throw new IOException("Support operator must connect from loopback");
        }
        if (password == null || !password.matches("(?i)[a-z0-9]{3}-[a-z0-9]{3}")) {
            localConsole.close();
            throw new IOException("Invalid support password format");
        }
        return connect(relayUri, password.toUpperCase(Locale.ROOT), localConsole, status, false, NO_OWNER_LISTENER);
    }

    private static LocalSupportRelayTunnel connect(
        URI uri, String credential, Socket socket, Consumer<String> status, boolean owner,
        OwnerListener ownerListener
    ) throws IOException {
        if (!"wss".equalsIgnoreCase(uri.getScheme())
            && !("ws".equalsIgnoreCase(uri.getScheme())
                && "localhost".equalsIgnoreCase(uri.getHost()))) {
            socket.close();
            throw new IOException("Support relay requires WSS (WS is allowed only for local tests)");
        }
        if (credential == null || credential.isEmpty()) {
            socket.close();
            throw new IOException("Missing support relay credential");
        }
        LocalSupportRelayTunnel tunnel = new LocalSupportRelayTunnel(
            uri, credential, socket, status, owner, ownerListener);
        try {
            if (!tunnel.relay.connectBlocking(10, TimeUnit.SECONDS)) {
                throw new IOException("Support relay rejected connection");
            }
            Thread thread = new Thread(tunnel::readLocal, "support relay TCP reader");
            thread.setDaemon(true);
            thread.start();
            return tunnel;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            tunnel.close();
            throw new IOException("Interrupted connecting to support relay", e);
        } catch (IOException | RuntimeException e) {
            tunnel.close();
            throw e;
        }
    }

    private LocalSupportRelayTunnel(
        URI uri, String credential, Socket socket, Consumer<String> status, boolean owner,
        OwnerListener ownerListener
    ) {
        local = socket;
        this.owner = owner;
        this.ownerListener = ownerListener == null ? NO_OWNER_LISTENER : ownerListener;
        relay = new WebSocketClient(uri,
            new Draft_6455(Collections.singletonList(new DefaultExtension()), MAX_FRAME_BYTES),
            Collections.singletonMap("Authorization", "Bearer " + credential), 5000) {
            @Override
            public void onOpen(ServerHandshake handshake) {
                status.accept("relay-connected");
                relay.send("{\"type\":\"status\"}");
            }

            @Override
            public void onMessage(String message) {
                if (message.length() > 4096) {
                    LocalSupportRelayTunnel.this.close();
                    return;
                }
                if ("{\"type\":\"credit\"}".equals(message)) {
                    credits.release();
                    return;
                }
                if (!owner && FIRMWARE_REVIEW_APPROVED.equals(message)) {
                    enterMaintenance();
                }
                dispatchRelayControl(message);
                // The relay sends status/control as text, never ECU bytes.
                status.accept(message);
                if (rotateForDetach) {
                    LocalSupportRelayTunnel.this.close();
                }
            }

            @Override
            public void onMessage(ByteBuffer bytes) {
                if (maintenance) {
                    return;
                }
                if (bytes.remaining() > MAX_FRAME_BYTES) {
                    LocalSupportRelayTunnel.this.close();
                    return;
                }
                try {
                    byte[] payload = new byte[bytes.remaining()];
                    bytes.get(payload);
                    Future<?> write = localWriter.submit(() -> {
                        try {
                            local.getOutputStream().write(payload);
                            local.getOutputStream().flush();
                        } catch (IOException e) {
                            throw new RuntimeException(e);
                        }
                    });
                    write.get(2, TimeUnit.SECONDS);
                    relay.send("{\"type\":\"ack\"}");
                } catch (InterruptedException | ExecutionException | TimeoutException | RuntimeException e) {
                    if (e instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }
                    if (!maintenance) {
                        LocalSupportRelayTunnel.this.close();
                    }
                }
            }

            @Override
            public void onClose(int code, String reason, boolean remote) {
                closeCode = code;
                peerDisconnectedBeforeAck = code == 1013 && "peer disconnected before ack".equals(reason);
                LocalSupportRelayTunnel.this.close();
                relayClosed.countDown();
                status.accept("relay-closed");
            }

            @Override
            public void onError(Exception error) {
                LocalSupportRelayTunnel.this.close();
                status.accept("relay-error");
            }
        };
    }

    private void dispatchRelayControl(String message) {
        try {
            Object parsed = new JSONParser().parse(message);
            if (!(parsed instanceof JSONObject)) {
                return;
            }
            JSONObject control = (JSONObject) parsed;
            if ("status".equals(control.get("type")) && control.get("peerConnected") instanceof Boolean) {
                boolean connected = (Boolean) control.get("peerConnected");
                if (connected) {
                    peerConnected = true;
                    if (owner) {
                        ownerListener.onPeerAttached(local);
                    }
                } else if (peerConnected || control.get("role") == null) {
                    peerConnected = false;
                    if (owner) {
                        rotateForDetach = true;
                        ownerListener.onPeerDetached(local);
                    }
                    if (!maintenance) {
                        close();
                    }
                }
            } else if (owner && "lease".equals(control.get("type")) && control.get("active") instanceof Boolean) {
                Object expiresAt = control.get("expiresAt");
                Object requestId = control.get("requestId");
                ownerListener.onLeaseStatus(local, new LeaseStatus(
                    (Boolean) control.get("active"), expiresAt instanceof String ? (String) expiresAt : null,
                    requestId instanceof String ? (String) requestId : null));
            }
        } catch (ParseException ignored) {
            // Unrecognized text remains available through the compatibility status callback.
        }
    }

    private void readLocal() {
        byte[] buffer = new byte[CHUNK_BYTES];
        try {
            int count;
            while ((count = local.getInputStream().read(buffer)) != -1 && relay.isOpen()) {
                if (maintenance) {
                    break;
                }
                if (!credits.tryAcquire(10, TimeUnit.SECONDS)) {
                    break;
                }
                // The client library queues writes; fail closed instead of buffering indefinitely.
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                while (relay.hasBufferedData() && System.nanoTime() < deadline) {
                    Thread.sleep(10);
                }
                if (relay.hasBufferedData()) {
                    break;
                }
                if (!maintenance) {
                    relay.send(ByteBuffer.wrap(buffer, 0, count));
                }
            }
        } catch (IOException | InterruptedException | IllegalStateException ignored) {
            if (Thread.currentThread().isInterrupted()) {
                Thread.currentThread().interrupt();
            }
        } finally {
            if (!maintenance) {
                close();
            }
        }
    }

    /** The owner can revoke the session; closing a socket alone only detaches it. */
    public boolean revoke() {
        return sendOwnerControl("{\"type\":\"revoke\"}");
    }

    public boolean revokeLease() {
        return sendOwnerControl("{\"type\":\"lease\",\"action\":\"revoke\"}");
    }

    public boolean grantLease(String requestId) {
        return grantLease(requestId, 300_000, false);
    }

    boolean grantLease(String requestId, long durationMs, boolean firmwareReview) {
        JSONObject grant = new JSONObject();
        grant.put("type", "lease");
        grant.put("action", "grant");
        grant.put("durationMs", durationMs);
        if (requestId != null) {
            grant.put("requestId", requestId);
        }
        if (firmwareReview) {
            grant.put("firmwareReview", true);
        }
        return sendOwnerControl(grant.toJSONString());
    }

    boolean usesLocalSocket(Socket socket) {
        return local == socket;
    }

    private boolean sendOwnerControl(String message) {
        return owner && sendControl(message);
    }

    public boolean requestFirmwareReview() {
        return !owner && peerConnected && sendControl(FIRMWARE_REVIEW_REQUEST);
    }

    boolean answerFirmwareReview(boolean approved) {
        if (!sendOwnerControl(approved ? FIRMWARE_REVIEW_APPROVED : FIRMWARE_REVIEW_DECLINED)) {
            return false;
        }
        if (approved) {
            enterMaintenance();
        }
        return true;
    }

    private void enterMaintenance() {
        maintenance = true;
        if (owner) {
            ownerListener.onAuthorizationInvalidated(local);
        }
        try {
            local.close();
        } catch (IOException ignored) {
        }
    }

    boolean sendFirmwareProgress(FirmwareProgress progress) {
        if (!maintenance) {
            return false;
        }
        JSONObject message = new JSONObject();
        message.put("type", "maintenance");
        message.put("action", "progress");
        message.put("stage", progress.stage());
        message.put("percent", progress.percent());
        return sendOwnerControl(message.toJSONString());
    }

    private boolean sendControl(String message) {
        if (closed || !relay.isOpen()) {
            return false;
        }
        try {
            relay.send(message);
            return true;
        } catch (RuntimeException closed) {
            return false;
        }
    }

    public boolean awaitRelayClose(long timeout, TimeUnit unit) throws InterruptedException {
        return relayClosed.await(timeout, unit);
    }

    /** Only this relay close permits reopening the owner's local TCP stream in the same session. */
    public boolean needsOwnerReconnect() {
        return !maintenance && relayClosed.getCount() == 0
            && (rotateForDetach || peerDisconnectedBeforeAck
                || (peerConnected && (closeCode == 1000 || closeCode == 1006)));
    }

    public int getCloseCode() {
        return closeCode;
    }

    @Override
    public void close() {
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
        }
        try {
            if (owner) {
                ownerListener.onAuthorizationInvalidated(local);
            }
        } finally {
            relay.close();
            localWriter.shutdownNow();
            Socket transport = relay.getSocket();
            if (transport != null && !relay.isOpen()) {
                try {
                    transport.close();
                } catch (IOException ignored) {
                }
            }
            try {
                local.close();
            } catch (IOException ignored) {
            }
        }
    }
}
