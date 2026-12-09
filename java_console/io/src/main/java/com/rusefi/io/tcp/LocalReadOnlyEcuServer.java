package com.rusefi.io.tcp;

import com.opensr5.ConfigurationImage;
import com.rusefi.Timeouts;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.IoHelper;
import com.rusefi.binaryprotocol.RemoteSupportOutputBatch;
import com.rusefi.config.generated.Integration;
import com.rusefi.io.IoStream;
import com.rusefi.io.LinkManager;
import com.rusefi.io.OwnerMutationGate;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static com.rusefi.config.generated.VariableRegistryValues.TS_PROTOCOL;

/**
 * Local ECU access. The loopback listener always stays read-only; only a socket pair
 * created in-process for the owner relay can be granted tuning access.
 */
public final class LocalReadOnlyEcuServer implements Closeable {
    private static final int MAX_REQUEST_BYTES = 4096;
    private static final long TELEMETRY_PERIOD_MS = 50;
    private static final long MAX_GRANT_MS = LocalSupportRelaySession.MAX_SESSION_MILLIS;
    private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();
    private static final ScheduledExecutorService TELEMETRY_TIMER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "owner telemetry timer");
        thread.setDaemon(true);
        return thread;
    });
    private final LinkManager owner;
    private final ServerSocketReference listener;
    private final AtomicReference<Socket> client = new AtomicReference<>();
    private EcuDisconnectWatch ecuDisconnectWatch;
    private Socket tunnelSocket;
    private Socket tunnelPeer;
    private BinaryProtocol tunnelEcu;
    private AutoCloseable telemetrySubscription;
    private ScheduledFuture<?> telemetryTimer;
    private long telemetryGeneration;
    private boolean telemetryPollOutstanding;
    private boolean operatorAttached;
    private Integer operatorRamCrc;
    private boolean closed;
    private Grant grant;

    private static final class EcuDisconnectWatch {
        final IoStream stream;
        volatile Runnable onDisconnect;

        EcuDisconnectWatch(IoStream stream) {
            this.stream = stream;
            stream.addCloseListener(() -> {
                Runnable callback = onDisconnect;
                if (callback != null) {
                    callback.run();
                }
            });
        }
    }

    public interface TuningListener {
        void tuningStarted();

        void tuneChanged(BinaryProtocol ecu, ConfigurationImage image, boolean burned);

        boolean adoptTune();

        void tuningEnded();
    }

    private static final class Grant {
        final BinaryProtocol ecu;
        final TuningListener listener;
        final long requestedDeadline;
        final String requestId = UUID.randomUUID().toString();
        long deadline;
        OwnerMutationGate.Lease lease;
        boolean handoffFailed;

        Grant(BinaryProtocol ecu, TuningListener listener, long durationMs) {
            this.ecu = ecu;
            this.listener = listener;
            this.requestedDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(durationMs);
        }
    }

    public LocalReadOnlyEcuServer(LinkManager owner, int port) throws IOException {
        this.owner = owner;
        listener = BinaryProtocolServer.tcpServerSocket(socket -> () -> serve(socket, null), port,
            "local support", ignored -> {}, p -> new ServerSocket(p, 1, InetAddress.getByName("127.0.0.1")));
    }

    /** The listening socket exists only while we connect and accept this exact pair. */
    public synchronized Socket openOwnerTunnelSocket() throws IOException {
        return openOwnerTunnelSocket(socket -> {});
    }

    public synchronized Socket openOwnerTunnelSocket(Consumer<Socket> onTuneRead) throws IOException {
        return openOwnerTunnelSocket(owner.getBinaryProtocol(), onTuneRead, socket -> {});
    }

    public synchronized Socket openOwnerTunnelSocket(BinaryProtocol expectedEcu, Consumer<Socket> onTuneRead,
                                                      Consumer<Socket> onEcuLost) throws IOException {
        if (closed || tunnelSocket != null) {
            throw new IOException("The owner support connection is not available.");
        }
        try (ServerSocket pair = new ServerSocket(0, 1, LOOPBACK)) {
            Socket end = new Socket(LOOPBACK, pair.getLocalPort());
            try {
                Socket peer = pair.accept();
                if (!end.getLocalSocketAddress().equals(peer.getRemoteSocketAddress())) {
                    peer.close();
                    throw new IOException("Could not open a private support connection.");
                }
                tunnelSocket = end;
                tunnelPeer = peer;
                tunnelEcu = expectedEcu;
                Thread handler = new Thread(() -> serve(peer, end, expectedEcu, onTuneRead, onEcuLost), "owner support connection");
                handler.setDaemon(true);
                handler.start();
                return end;
            } catch (IOException | RuntimeException e) {
                closeSocket(end);
                throw e;
            }
        }
    }

    public LocalSupportRelayTunnel.OwnerListener relayListener() {
        return new LocalSupportRelayTunnel.OwnerListener() {
            @Override
            public void onPeerAttached(Socket socket) {
                operatorAttached(socket, true);
            }

            @Override
            public void onPeerDetached(Socket socket) {
                operatorAttached(socket, false);
            }

            @Override
            public void onAuthorizationInvalidated(Socket socket) {
                ownerTunnelClosed(socket);
            }

            @Override
            public boolean supportsOutputBatch() {
                return true;
            }

            @Override
            public boolean supportsOutputTextBatch() {
                return true;
            }

            @Override
            public boolean supportsTelemetryStream() {
                return true;
            }

            @Override
            public void onTelemetrySubscription(Socket socket, byte[] ranges, BiConsumer<Long, byte[]> sink) {
                updateTelemetrySubscription(socket, ranges, sink);
            }

            @Override
            public void onLeaseStatus(Socket socket, LocalSupportRelayTunnel.LeaseStatus lease) {
                try {
                    Instant expiry = lease.isActive() && lease.getExpiresAt() != null
                        ? Instant.parse(lease.getExpiresAt()) : null;
                    updateTuningLease(socket, lease.getRequestId(), expiry);
                } catch (DateTimeParseException invalid) {
                    updateTuningLease(socket, null, null);
                }
            }
        };
    }

    synchronized void operatorAttached(Socket socket, boolean attached) {
        if (socket == tunnelSocket) {
            operatorAttached = attached;
            if (!attached) {
                operatorRamCrc = null;
                stopTelemetrySubscription();
                stopTuning();
            }
        }
    }

    private synchronized void ownerTunnelClosed(Socket socket) {
        if (socket == tunnelSocket) {
            operatorAttached = false;
            operatorRamCrc = null;
            stopTelemetrySubscription();
            stopTuning();
            closeSocket(tunnelPeer);
            tunnelPeer = null;
            tunnelSocket = null;
            tunnelEcu = null;
        }
    }

    private synchronized void updateTelemetrySubscription(Socket socket, byte[] ranges, BiConsumer<Long, byte[]> sink) {
        if (ranges == null || sink == null) {
            if (socket == tunnelSocket) {
                stopTelemetrySubscription();
            }
            return;
        }
        BinaryProtocol ecu = tunnelEcu;
        if (socket == null || socket != tunnelSocket || socket.isClosed() || !operatorAttached || closed
                || ecu == null || owner.getBinaryProtocol() != ecu || ecu.isClosed()) {
            return;
        }
        stopTelemetrySubscription();
        AutoCloseable subscription = ecu.subscribeRemoteOutputs(ranges.clone(), sink);
        if (subscription == null || socket != tunnelSocket || !operatorAttached || closed
                || owner.getBinaryProtocol() != ecu || ecu.isClosed()) {
            closeSubscription(subscription);
            return;
        }
        telemetrySubscription = subscription;
        long generation = ++telemetryGeneration;
        telemetryTimer = TELEMETRY_TIMER.scheduleAtFixedRate(
            () -> queueTelemetryPoll(socket, ecu, generation),
            TELEMETRY_PERIOD_MS, TELEMETRY_PERIOD_MS, TimeUnit.MILLISECONDS);
    }

    private void queueTelemetryPoll(Socket socket, BinaryProtocol ecu, long generation) {
        synchronized (this) {
            if (generation != telemetryGeneration || telemetrySubscription == null) {
                return;
            }
            if (owner.getBinaryProtocol() != ecu || ecu.isClosed() || socket != tunnelSocket
                    || socket.isClosed() || !operatorAttached || closed) {
                stopTelemetrySubscription();
                return;
            }
            if (telemetryPollOutstanding || !owner.COMMUNICATION_QUEUE.isEmpty()
                    || ((ThreadPoolExecutor) owner.COMMUNICATION_EXECUTOR).getActiveCount() != 0) {
                return;
            }
            telemetryPollOutstanding = true;
        }
        try {
            owner.COMMUNICATION_EXECUTOR.execute(() -> {
                try {
                    synchronized (LocalReadOnlyEcuServer.this) {
                        if (generation != telemetryGeneration || telemetrySubscription == null
                                || owner.getBinaryProtocol() != ecu || ecu.isClosed()
                                || socket != tunnelSocket || socket.isClosed() || !operatorAttached || closed) {
                            return;
                        }
                    }
                    ecu.pollRemoteStreamIfDue();
                } finally {
                    synchronized (LocalReadOnlyEcuServer.this) {
                        telemetryPollOutstanding = false;
                    }
                }
            });
        } catch (RuntimeException rejected) {
            synchronized (this) {
                telemetryPollOutstanding = false;
            }
        }
    }

    private synchronized void stopTelemetrySubscription() {
        ++telemetryGeneration;
        if (telemetryTimer != null) {
            telemetryTimer.cancel(false);
            telemetryTimer = null;
        }
        AutoCloseable subscription = telemetrySubscription;
        telemetrySubscription = null;
        closeSubscription(subscription);
    }

    private static void closeSubscription(AutoCloseable subscription) {
        if (subscription != null) {
            try {
                subscription.close();
            } catch (Exception ignored) {
            }
        }
    }

    /** Reserve local write access before asking the relay to announce a grant. Runs off the EDT. */
    public String prepareTuning(BinaryProtocol ecu, long durationMs, TuningListener status)
            throws InterruptedException {
        Socket socket;
        synchronized (this) {
            socket = tunnelSocket;
        }
        return prepareTuning(socket, ecu, durationMs, status);
    }

    public String prepareTuning(Socket socket, BinaryProtocol ecu, long durationMs, TuningListener status)
            throws InterruptedException {
        Grant pending;
        synchronized (this) {
            if (socket == null || socket != tunnelSocket || !operatorAttached || operatorRamCrc == null
                    || grant != null || ecu == null || owner.getBinaryProtocol() != ecu || ecu.isClosed()
                    || durationMs < 1 || durationMs > MAX_GRANT_MS) {
                return null;
            }
            pending = new Grant(ecu, status, durationMs);
            grant = pending;
        }
        boolean ready = false;
        try {
            OwnerMutationGate.Lease lease = owner.acquireOwnerMutationLease(
                pending.ecu.getConnectionGeneration(), Timeouts.COMMAND_TIMEOUT_SEC, TimeUnit.SECONDS);
            synchronized (this) {
                if (grant != pending) {
                    lease.revoke();
                    return null;
                }
                pending.lease = lease;
            }
            Future<Integer> verified = owner.COMMUNICATION_EXECUTOR.submit(() -> {
                ConfigurationImage image = pending.ecu.getControllerConfiguration();
                return owner.getBinaryProtocol() == pending.ecu && image != null && pending.ecu.matchesEcuRam(image)
                    ? IoHelper.getCrc32(image.getContent()) : null;
            });
            Integer crc = verified.get(Timeouts.COMMAND_TIMEOUT_SEC, TimeUnit.SECONDS);
            synchronized (this) {
                ready = crc != null && crc.equals(operatorRamCrc) && grant == pending && owner.getBinaryProtocol() == ecu
                    && !ecu.isClosed() && pending.requestedDeadline - System.nanoTime() > 0;
                if (ready) {
                    CompletableFuture.delayedExecutor(5, TimeUnit.SECONDS).execute(() -> {
                        synchronized (this) {
                            if (grant == pending && pending.deadline == 0) {
                                stopTuning();
                            }
                        }
                    });
                }
                return ready ? pending.requestId : null;
            }
        } catch (ExecutionException | TimeoutException | IllegalStateException e) {
            return null;
        } finally {
            if (!ready) {
                synchronized (this) {
                    if (grant == pending) {
                        stopTuning();
                    }
                }
            }
        }
    }

    synchronized void updateTuningLease(Socket socket, String requestId, Instant expiresAt) {
        if (socket != tunnelSocket || grant == null) {
            return;
        }
        if (expiresAt == null) {
            // An initial inactive status is normal before this owner asks to grant access.
            if (grant.deadline != 0) {
                stopTuning();
            }
            return;
        }
        Grant active = grant;
        if (!operatorAttached || active.lease == null || !active.requestId.equals(requestId) || active.deadline != 0) {
            return;
        }
        Duration remaining = Duration.between(Instant.now(), expiresAt);
        if (remaining.isZero() || remaining.isNegative() || remaining.compareTo(Duration.ofMillis(MAX_GRANT_MS)) > 0) {
            stopTuning();
            return;
        }
        active.deadline = Math.min(active.requestedDeadline, System.nanoTime() + remaining.toNanos());
        CompletableFuture.delayedExecutor(Math.max(0, active.deadline - System.nanoTime()), TimeUnit.NANOSECONDS)
            .execute(() -> {
                synchronized (this) {
                    if (grant == active) {
                        stopTuning();
                    }
                }
            });
        active.listener.tuningStarted();
    }

    /** Revoke locally first. Already-dispatched operations can still report their outcome. */
    public synchronized void stopTuning() {
        Grant previous = grant;
        grant = null;
        if (previous != null) {
            if (previous.lease != null) {
                previous.lease.revokeForWorkspaceHandoff();
            }
            owner.execute(() -> {
                try {
                    if (previous.lease != null) {
                        boolean adopted = !previous.handoffFailed && !owner.needsRemoteTuneReview()
                            && previous.listener.adoptTune();
                        previous.lease.finishWorkspaceHandoff(adopted);
                    }
                } catch (RuntimeException e) {
                    previous.lease.finishWorkspaceHandoff(false);
                } finally {
                    previous.listener.tuningEnded();
                }
            });
        }
    }

    public synchronized void cancelPendingTuning(Socket socket, String requestId) {
        if (socket == tunnelSocket && grant != null && grant.deadline == 0 && grant.requestId.equals(requestId)) {
            stopTuning();
        }
    }

    private void serve(Socket socket, Socket ownerTunnel) {
        serve(socket, ownerTunnel, null, ignored -> {}, ignored -> {});
    }

    private void serve(Socket socket, Socket ownerTunnel, BinaryProtocol expectedEcu, Consumer<Socket> onTuneRead,
                       Consumer<Socket> onEcuLost) {
        try {
            synchronized (client) {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
                while (client.get() != null) {
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0) {
                        closeSocket(socket);
                        return;
                    }
                    try {
                        TimeUnit.NANOSECONDS.timedWait(client, remaining);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        closeSocket(socket);
                        return;
                    }
                }
                if (socket.isClosed()) {
                    return;
                }
                client.set(socket);
            }
            try (Socket accepted = socket; TcpIoStream peer = new TcpIoStream("[local support] ", accepted)) {
                Thread handler = Thread.currentThread();
                // A disconnect must be observable by the idle loop below, not only via the interrupt that
                // waitForBytes swallows: close the socket first so !accepted.isClosed() trips deterministically
                // and the single serving slot is released promptly for the next connection.
                peer.addCloseListener(() -> {
                    closeSocket(accepted);
                    handler.interrupt();
                });
                BinaryProtocol ecu = owner.getBinaryProtocol();
                if (ecu == null || ecu.isClosed() || ecu.getControllerConfiguration() == null
                        || expectedEcu != null && ecu != expectedEcu) {
                    if (ownerTunnel != null) {
                        onEcuLost.accept(ownerTunnel);
                    }
                    return;
                }
                EcuDisconnectWatch watch = watchEcuDisconnect(ecu.getStream(), () -> {
                    if (client.get() == socket) {
                        if (ownerTunnel != null) {
                            onEcuLost.accept(ownerTunnel);
                        }
                        // A late close from the old ECU must not touch the replacement's lease or socket.
                        synchronized (LocalReadOnlyEcuServer.this) {
                            if (client.get() == socket) {
                                stopTuning();
                                closeSocket(socket);
                            }
                        }
                    }
                });
                try {
                    serveConnected(accepted, peer, ecu, ownerTunnel, onTuneRead);
                } finally {
                    watch.onDisconnect = null;
                    if (ownerTunnel != null && (ecu.isClosed() || owner.getBinaryProtocol() != ecu)) {
                        onEcuLost.accept(ownerTunnel);
                    }
                }
            } catch (IOException | InterruptedException | ExecutionException | TimeoutException e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
            }
        } finally {
            closeSocket(socket);
            if (ownerTunnel != null) {
                ownerTunnelClosed(ownerTunnel);
            }
            synchronized (client) {
                client.compareAndSet(socket, null);
                client.notifyAll();
            }
        }
    }

    private synchronized EcuDisconnectWatch watchEcuDisconnect(IoStream stream, Runnable callback) {
        if (ecuDisconnectWatch == null || ecuDisconnectWatch.stream != stream) {
            ecuDisconnectWatch = new EcuDisconnectWatch(stream);
        }
        ecuDisconnectWatch.onDisconnect = callback;
        return ecuDisconnectWatch;
    }

    private void serveConnected(Socket accepted, TcpIoStream peer, BinaryProtocol ecu, Socket ownerTunnel,
                                Consumer<Socket> onTuneRead)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        while (!accepted.isClosed() && owner.getBinaryProtocol() == ecu && !ecu.isClosed()) {
            // No operator request yet: an idle owner tunnel must not expire after the normal packet timeout.
            if (peer.getDataBuffer().waitForBytes(Timeouts.BINARY_IO_TIMEOUT,
                "local support idle", System.currentTimeMillis(), 1)) {
                continue;
            }
            int size = BinaryProtocolServer.getPacketLength(peer.getDataBuffer(), () -> {
                peer.write(TS_PROTOCOL.getBytes());
                peer.flush();
            });
            if (size == 0) {
                continue; // the unframed protocol-version query was answered locally
            }
            if (size < 0 || size > MAX_REQUEST_BYTES) {
                return;
            }
            byte[] request = BinaryProtocolServer.getPacketContent(peer.getDataBuffer(), size);
            char opcode = (char) (request[0] & 0xff);
            boolean includeText = opcode == RemoteSupportOutputBatch.TEXT_COMMAND;
            boolean outputBatch = ownerTunnel != null && (opcode == RemoteSupportOutputBatch.COMMAND || includeText);
            boolean readOnly = BinaryProtocol.isReadOnlyOpcode(opcode);
            Grant current = readOnly || outputBatch ? null : grantFor(ownerTunnel, ecu);
            if (!readOnly && !outputBatch && (current == null
                    || (opcode != Integration.TS_CHUNK_WRITE_COMMAND && opcode != Integration.TS_BURN_COMMAND))) {
                return;
            }
            byte[] arguments = Arrays.copyOfRange(request, 1, request.length);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeouts.COMMAND_TIMEOUT_SEC);
            Future<byte[]> response = owner.COMMUNICATION_EXECUTOR.submit(() -> {
                if (owner.getBinaryProtocol() != ecu || ecu.isClosed()) {
                    return null;
                }
                if (outputBatch) {
                    return ecu.readRemoteOutputBatch(arguments, includeText,
                        () -> !accepted.isClosed() && deadline - System.nanoTime() > 0);
                }
                if (readOnly) {
                    byte[] reply = ecu.executeCommand(opcode, arguments, "local support read");
                    if (opcode == Integration.TS_CRC_CHECK_COMMAND && ownerTunnel != null) {
                        rememberOperatorTune(ownerTunnel, ecu, arguments, reply);
                    }
                    return reply;
                }
                return executeTuneCommand(ownerTunnel, current, opcode, arguments);
            });
            byte[] reply = outputBatch
                ? response.get(RemoteSupportOutputBatch.OWNER_REPLY_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                : response.get(Timeouts.COMMAND_TIMEOUT_SEC, TimeUnit.SECONDS);
            if (reply == null) {
                return;
            }
            peer.sendPacket(reply);
            if (opcode == Integration.TS_CRC_CHECK_COMMAND && ownerTunnel != null
                    && isOperatorTuneCrc(ownerTunnel, ecu, arguments, reply)) {
                onTuneRead.accept(ownerTunnel);
            }
        }
    }

    private synchronized void rememberOperatorTune(Socket socket, BinaryProtocol ecu, byte[] arguments, byte[] reply) {
        if (isOperatorTuneCrc(socket, ecu, arguments, reply)) {
            operatorRamCrc = ByteBuffer.wrap(reply, 1, 4).getInt();
        }
    }

    private synchronized boolean isOperatorTuneCrc(Socket socket, BinaryProtocol ecu, byte[] arguments, byte[] reply) {
        ConfigurationImage image = ecu.getControllerConfiguration();
        return socket == tunnelSocket && operatorAttached && image != null
            && reply != null && reply.length == 5 && reply[0] == Integration.TS_RESPONSE_OK
            && Arrays.equals(arguments, ecu.smartPacketPrefix(0, image.getSize()));
    }

    private synchronized Grant grantFor(Socket socket, BinaryProtocol ecu) {
        return socket != null && socket == tunnelSocket && !socket.isClosed() && operatorAttached
            && grant != null && grant.ecu == ecu && grant.deadline != 0 && grant.deadline - System.nanoTime() > 0
            ? grant : null;
    }

    public boolean isTuningActive(Socket socket, BinaryProtocol ecu) {
        return ecu != null && !ecu.isClosed() && grantFor(socket, ecu) != null;
    }

    private byte[] executeTuneCommand(Socket socket, Grant expected, char opcode, byte[] arguments) {
        OwnerMutationGate.OperationAuthorization permission;
        synchronized (this) {
            if (grantFor(socket, expected.ecu) != expected) {
                return null;
            }
            permission = expected.lease.authorizeOperation(expected.deadline);
        }
        byte[] response = expected.ecu.executeRemoteTuneCommand(opcode, arguments, expected.lease, permission);
        boolean burned = opcode == Integration.TS_BURN_COMMAND;
        if (response != null && response.length == 1
                && response[0] == (burned ? Integration.TS_RESPONSE_BURN_OK : Integration.TS_RESPONSE_OK)) {
            ConfigurationImage image = expected.ecu.getControllerConfiguration();
            synchronized (this) {
                if (socket == tunnelSocket) {
                    operatorRamCrc = IoHelper.getCrc32(image.getContent());
                }
            }
            try {
                expected.listener.tuneChanged(expected.ecu, image, burned);
            } catch (RuntimeException e) {
                expected.handoffFailed = true;
                throw e;
            }
        }
        return response;
    }

    public int getLocalPort() {
        return listener.getLocalPort();
    }

    @Override
    public synchronized void close() {
        closed = true;
        stopTelemetrySubscription();
        stopTuning();
        closeSocket(tunnelSocket);
        closeSocket(tunnelPeer);
        listener.close();
        closeSocket(client.getAndSet(null));
    }

    private static void closeSocket(Socket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }
}
