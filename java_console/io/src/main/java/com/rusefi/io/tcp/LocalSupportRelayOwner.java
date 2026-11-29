package com.rusefi.io.tcp;

import java.io.Closeable;
import java.io.IOException;
import java.net.URI;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Keeps a session's owner tunnel available after an in-flight operator detach. */
public final class LocalSupportRelayOwner implements Closeable {
    private final URI uri;
    private final String secret;
    private final int port;
    private final Consumer<String> status;
    private final Thread watcher;
    private LocalSupportRelayTunnel tunnel;
    private boolean closed;
    private long operatorAttachments;
    private long lastRecoveryAttachment;

    public LocalSupportRelayOwner(URI uri, String secret, int port, Consumer<String> status) throws IOException {
        this.uri = uri;
        this.secret = secret;
        this.port = port;
        this.status = status;
        tunnel = LocalSupportRelayTunnel.connectOwner(uri, secret, port, this::onStatus);
        watcher = new Thread(this::watch, "support owner relay");
        watcher.setDaemon(true);
        watcher.start();
    }

    private void watch() {
        try {
            while (true) {
                LocalSupportRelayTunnel previous;
                synchronized (this) {
                    if (closed) {
                        return;
                    }
                    previous = tunnel;
                }
                previous.awaitRelayClose(Long.MAX_VALUE, TimeUnit.DAYS);
                synchronized (this) {
                    if (closed) {
                        return;
                    }
                    if (!previous.needsOwnerReconnect() || operatorAttachments == lastRecoveryAttachment) {
                        status.accept("owner-relay-ended:" + previous.getCloseCode());
                        return;
                    }
                    lastRecoveryAttachment = operatorAttachments;
                }
                previous.close();
                // The old TCP stream may contain an in-flight response: open a fresh one.
                LocalSupportRelayTunnel replacement = LocalSupportRelayTunnel.connectOwner(uri, secret, port, this::onStatus);
                synchronized (this) {
                    if (closed) {
                        replacement.close();
                        return;
                    }
                    tunnel = replacement;
                }
                status.accept("owner-relay-reconnected");
            }
        } catch (IOException e) {
            status.accept("owner-relay-reconnect-failed");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void onStatus(String message) {
        if ("{\"type\":\"status\",\"peerConnected\":true}".equals(message)
            || "{\"type\":\"status\",\"role\":\"owner\",\"peerConnected\":true}".equals(message)) {
            synchronized (this) {
                operatorAttachments++;
            }
        }
        status.accept(message);
    }

    public synchronized boolean revoke() {
        return !closed && tunnel.revoke();
    }

    public boolean revokeAndAwait(long timeout, TimeUnit unit) throws InterruptedException {
        LocalSupportRelayTunnel current;
        synchronized (this) {
            if (closed || !tunnel.revoke()) {
                return false;
            }
            current = tunnel;
        }
        return current.awaitRelayClose(timeout, unit) && current.getCloseCode() == 4000;
    }

    @Override
    public synchronized void close() {
        closed = true;
        tunnel.close();
        watcher.interrupt();
    }
}
