package com.rusefi.io.tcp;

import org.java_websocket.client.WebSocketClient;
import org.java_websocket.drafts.Draft_6455;
import org.java_websocket.extensions.DefaultExtension;
import org.java_websocket.handshake.ServerHandshake;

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
    private static final int CHUNK_BYTES = 4096;
    private static final int MAX_FRAME_BYTES = 65536;
    private final Socket local;
    private final WebSocketClient relay;
    private final Semaphore credits = new Semaphore(1);
    private final CountDownLatch relayClosed = new CountDownLatch(1);
    private final ExecutorService localWriter = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "support relay TCP writer");
        thread.setDaemon(true);
        return thread;
    });

    public static LocalSupportRelayTunnel connectOwner(
        URI relayUri, String ownerSecret, int localSupportPort, Consumer<String> status
    ) throws IOException {
        return connect(relayUri, ownerSecret,
            new Socket("127.0.0.1", localSupportPort), status);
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
        return connect(relayUri, password.toUpperCase(Locale.ROOT), localConsole, status);
    }

    private static LocalSupportRelayTunnel connect(
        URI uri, String credential, Socket socket, Consumer<String> status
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
        LocalSupportRelayTunnel tunnel = new LocalSupportRelayTunnel(uri, credential, socket, status);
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

    private LocalSupportRelayTunnel(URI uri, String credential, Socket socket, Consumer<String> status) {
        local = socket;
        relay = new WebSocketClient(uri,
            new Draft_6455(Collections.singletonList(new DefaultExtension()), MAX_FRAME_BYTES),
            Collections.singletonMap("Authorization", "Bearer " + credential), 5000) {
            @Override
            public void onOpen(ServerHandshake handshake) {
                status.accept("relay-connected");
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
                // The relay sends status/control as text, never ECU bytes.
                status.accept(message);
            }

            @Override
            public void onMessage(ByteBuffer bytes) {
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
                    LocalSupportRelayTunnel.this.close();
                }
            }

            @Override
            public void onClose(int code, String reason, boolean remote) {
                relayClosed.countDown();
                status.accept("relay-closed");
                LocalSupportRelayTunnel.this.close();
            }

            @Override
            public void onError(Exception error) {
                status.accept("relay-error");
                LocalSupportRelayTunnel.this.close();
            }
        };
    }

    private void readLocal() {
        byte[] buffer = new byte[CHUNK_BYTES];
        try {
            int count;
            while ((count = local.getInputStream().read(buffer)) != -1 && relay.isOpen()) {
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
                relay.send(ByteBuffer.wrap(buffer, 0, count));
            }
        } catch (IOException | InterruptedException | IllegalStateException ignored) {
            if (Thread.currentThread().isInterrupted()) {
                Thread.currentThread().interrupt();
            }
        } finally {
            close();
        }
    }

    /** The owner can revoke the session; closing a socket alone only detaches it. */
    public void revoke() {
        if (relay.isOpen()) {
            relay.send("{\"type\":\"revoke\"}");
        }
    }

    public boolean awaitRelayClose(long timeout, TimeUnit unit) throws InterruptedException {
        return relayClosed.await(timeout, unit);
    }

    @Override
    public void close() {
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
