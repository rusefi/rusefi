package com.rusefi.io.tcp;

import com.rusefi.io.UpdateOperationCallbacks.FirmwareProgress;
import java.io.Closeable;
import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Keeps a session's owner tunnel available after an in-flight operator detach. */
public final class LocalSupportRelayOwner implements Closeable {
    @FunctionalInterface
    public interface SocketSupplier {
        Socket open() throws IOException;
    }

    private final URI uri;
    private final String secret;
    private final SocketSupplier socketSupplier;
    private final Consumer<String> status;
    private final LocalSupportRelayTunnel.OwnerListener ownerListener;
    private final Thread watcher;
    private LocalSupportRelayTunnel tunnel;
    private boolean closed;
    private long operatorAttachments;
    private long lastRecoveryAttachment;
    private FirmwareProgress lastFirmwareProgress;

    public LocalSupportRelayOwner(URI uri, String secret, int port, Consumer<String> status) throws IOException {
        this(uri, secret, () -> new Socket("127.0.0.1", port), status, null);
    }

    public LocalSupportRelayOwner(
        URI uri, String secret, SocketSupplier socketSupplier, Consumer<String> status,
        LocalSupportRelayTunnel.OwnerListener ownerListener
    ) throws IOException {
        this.uri = uri;
        this.secret = secret;
        this.socketSupplier = socketSupplier;
        this.status = status;
        this.ownerListener = ownerListener == null ? new LocalSupportRelayTunnel.OwnerListener() { } : ownerListener;
        tunnel = openTunnel();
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
                LocalSupportRelayTunnel replacement = openTunnel();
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
        status.accept(message);
    }

    private LocalSupportRelayTunnel openTunnel() throws IOException {
        return LocalSupportRelayTunnel.connectOwner(uri, secret, socketSupplier.open(), this::onStatus,
            new LocalSupportRelayTunnel.OwnerListener() {
                @Override
                public void onPeerAttached(Socket socket) {
                    synchronized (LocalSupportRelayOwner.this) {
                        operatorAttachments++;
                    }
                    ownerListener.onPeerAttached(socket);
                }

                @Override
                public void onPeerDetached(Socket socket) {
                    ownerListener.onPeerDetached(socket);
                }

                @Override
                public void onLeaseStatus(Socket socket, LocalSupportRelayTunnel.LeaseStatus leaseStatus) {
                    ownerListener.onLeaseStatus(socket, leaseStatus);
                }

                @Override
                public void onAuthorizationInvalidated(Socket socket) {
                    ownerListener.onAuthorizationInvalidated(socket);
                }

                @Override
                public boolean supportsOutputBatch() {
                    return ownerListener.supportsOutputBatch();
                }

                @Override
                public boolean supportsOutputTextBatch() {
                    return ownerListener.supportsOutputTextBatch();
                }

                @Override
                public boolean supportsTelemetryStream() {
                    return ownerListener.supportsTelemetryStream();
                }

                @Override
                public void onTelemetrySubscription(
                    Socket socket, byte[] ranges, BiConsumer<Long, byte[]> sampleSink
                ) {
                    ownerListener.onTelemetrySubscription(socket, ranges, sampleSink);
                }
            });
    }

    public synchronized boolean grantLease(String requestId) {
        return !closed && tunnel.grantLease(requestId);
    }

    public synchronized boolean grantSessionTuning(Socket socket, String requestId) {
        return grantSessionTuning(socket, requestId, false);
    }

    public synchronized boolean grantSessionTuning(Socket socket, String requestId, boolean firmwareReview) {
        return !closed && tunnel.usesLocalSocket(socket)
            && tunnel.grantLease(requestId, LocalSupportRelaySession.MAX_SESSION_MILLIS, firmwareReview);
    }

    public synchronized boolean revokeLease() {
        return !closed && tunnel.revokeLease();
    }

    public synchronized boolean answerFirmwareReview(Socket socket, boolean approved) {
        return !closed && tunnel.usesLocalSocket(socket) && tunnel.answerFirmwareReview(approved);
    }

    public synchronized boolean pauseEcu(Socket socket) {
        return !closed && tunnel.pauseEcu(socket);
    }

    public synchronized boolean canResumeEcu() {
        return !closed && tunnel.canResumeEcu();
    }

    public synchronized boolean isEcuPaused() {
        return !closed && tunnel.isEcuPaused();
    }

    public synchronized boolean ownsEcuSocket(Socket socket) {
        return !closed && socket != null && tunnel.usesLocalSocket(socket);
    }

    public synchronized boolean resumeEcu(SocketSupplier replacement) throws IOException {
        if (!canResumeEcu()) {
            return false;
        }
        Socket socket = replacement.open();
        if (tunnel.resumeOwnerEcu(socket)) {
            lastFirmwareProgress = null;
            return true;
        }
        ownerListener.onAuthorizationInvalidated(socket);
        socket.close();
        return false;
    }

    public synchronized void sendFirmwareProgress(FirmwareProgress progress) {
        if (closed || lastFirmwareProgress != null && lastFirmwareProgress.isTerminal()) {
            return;
        }
        if (lastFirmwareProgress != null && progress.percent() < lastFirmwareProgress.percent()) {
            progress = new FirmwareProgress(progress.stage(), lastFirmwareProgress.percent());
        }
        if (!progress.equals(lastFirmwareProgress) && tunnel.sendFirmwareProgress(progress)) {
            lastFirmwareProgress = progress;
        }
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
