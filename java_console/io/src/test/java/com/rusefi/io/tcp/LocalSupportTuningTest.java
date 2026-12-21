package com.rusefi.io.tcp;

import com.opensr5.ConfigurationImage;
import com.rusefi.Listener;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.IniNotFoundException;
import com.rusefi.config.generated.Integration;
import com.rusefi.io.LinkManager;
import com.rusefi.io.OwnerMutationGate;
import com.rusefi.proxy.MockIniFileProvider;
import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.ByteOrder;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class LocalSupportTuningTest {
    private static final byte[] WRITE = {Integration.TS_CHUNK_WRITE_COMMAND, 0, 0, 4, 0, 1, 0, 42};
    private static final byte[] BURN = {Integration.TS_BURN_COMMAND, 0, 0};

    @Test
    void matchingGrantEnablesVerifiedWriteAndBurnOnlyOnOwnerTunnel() throws Exception {
        try (Fixture fixture = new Fixture();
             Socket socket = fixture.server.openOwnerTunnelSocket();
             TcpIoStream peer = new TcpIoStream("tuning operator", socket)) {
            fixture.server.operatorAttached(socket, true);
            String requestId = fixture.prepare(peer);
            fixture.server.updateTuningLease(socket, requestId, Instant.now().plusSeconds(60));

            ExecutionException blocked = assertThrows(ExecutionException.class, () ->
                fixture.owner.COMMUNICATION_EXECUTOR.submit(() ->
                    fixture.protocol.executeCommand(Integration.TS_BURN_COMMAND, new byte[2], "local burn"))
                    .get(2, TimeUnit.SECONDS));
            assertInstanceOf(OwnerMutationGate.MutationBlockedException.class, blocked.getCause());

            assertArrayEquals(new byte[]{Integration.TS_RESPONSE_OK}, exchange(peer, WRITE));
            assertEquals(42, fixture.protocol.getControllerConfiguration().getContent()[4]);
            assertEquals(42, fixture.ecu.getPage(EcuSimulator.PAGE_SETTINGS)[4]);
            assertNull(fixture.ecu.getBurnedPage(EcuSimulator.PAGE_SETTINGS));
            assertArrayEquals(new byte[]{Integration.TS_RESPONSE_BURN_OK}, exchange(peer, BURN));
            assertEquals(42, fixture.ecu.getBurnedPage(EcuSimulator.PAGE_SETTINGS)[4]);
            assertEquals(1, fixture.ecu.getBurnCount());

            fixture.server.stopTuning();
            peer.sendPacket(BURN);
            assertClosed(socket);
            assertEquals(1, fixture.ecu.getBurnCount());
        }
    }

    @Test
    void unrelatedGrantStatusDoesNotEnableWrites() throws Exception {
        try (Fixture fixture = new Fixture();
             Socket socket = fixture.server.openOwnerTunnelSocket();
             TcpIoStream peer = new TcpIoStream("tuning operator", socket)) {
            fixture.server.operatorAttached(socket, true);
            fixture.prepare(peer);
            fixture.server.updateTuningLease(socket, "old grant", Instant.now().plusSeconds(60));
            peer.sendPacket(WRITE);
            assertClosed(socket);
            assertEquals(0, fixture.ecu.getPage(EcuSimulator.PAGE_SETTINGS)[4]);
        }
    }

    @Test
    void grantRequiresOperatorTuneToMatchTheCurrentEcu() throws Exception {
        try (Fixture fixture = new Fixture();
             Socket socket = fixture.server.openOwnerTunnelSocket();
             TcpIoStream peer = new TcpIoStream("tuning operator", socket)) {
            fixture.server.operatorAttached(socket, true);
            fixture.readTuneCrc(peer);

            ConfigurationImage ownerTune = fixture.protocol.getControllerConfiguration();
            ownerTune.getContent()[4] = 7;
            fixture.owner.submit(() -> fixture.protocol.uploadChanges(ownerTune)).get(2, TimeUnit.SECONDS);

            assertNull(fixture.server.prepareTuning(fixture.protocol, 60_000, listener(new CountDownLatch(0))));
            assertEquals(7, fixture.ecu.getBurnedPage(EcuSimulator.PAGE_SETTINGS)[4]);
        }
    }

    @Test
    void legacyProxyClosesWhenTheOwnerLeaseBlocksAWriteOrBurn() throws Exception {
        try (Fixture fixture = new Fixture();
             OwnerMutationGate.Lease lease = fixture.owner.acquireOwnerMutationLease(
                 fixture.protocol.getConnectionGeneration(), 2, TimeUnit.SECONDS);
             ServerSocketReference proxy = new BinaryProtocolServer().start(
                 fixture.owner, 0, Listener.empty(), new BinaryProtocolServer.Context())) {
            for (byte[] request : new byte[][]{WRITE, BURN}) {
                try (Socket socket = new Socket("127.0.0.1", proxy.getLocalPort());
                     TcpIoStream peer = new TcpIoStream("legacy proxy", socket)) {
                    peer.sendPacket(request);
                    assertClosed(socket);
                }
            }
            assertEquals(0, fixture.protocol.getControllerConfiguration().getContent()[4]);
            assertEquals(0, fixture.ecu.getBurnCount());
        }
    }

    @Test
    void badRamCrcClosesOperatorAndPausesLocalWritesUntilReview() throws Exception {
        try (Fixture fixture = new Fixture();
             Socket socket = fixture.server.openOwnerTunnelSocket();
             TcpIoStream peer = new TcpIoStream("tuning operator", socket)) {
            fixture.server.operatorAttached(socket, true);
            String requestId = fixture.prepare(peer);
            fixture.server.updateTuningLease(socket, requestId, Instant.now().plusSeconds(60));
            fixture.badCrc.set(true);

            peer.sendPacket(WRITE);
            assertClosed(socket);
            assertTrue(fixture.owner.needsRemoteTuneReview());
            assertEquals(0, fixture.protocol.getControllerConfiguration().getContent()[4]);
            assertEquals(42, fixture.ecu.getPage(EcuSimulator.PAGE_SETTINGS)[4]);
            assertEquals(0, fixture.ecu.getBurnCount());

            fixture.badCrc.set(false);
            assertTrue(fixture.owner.COMMUNICATION_EXECUTOR.submit(() ->
                fixture.owner.reviewRemoteTune(fixture.protocol, verified -> verified.getContent()[4] == 42))
                .get(2, TimeUnit.SECONDS));
            assertFalse(fixture.owner.needsRemoteTuneReview());
            assertEquals(42, fixture.protocol.getControllerConfiguration().getContent()[4]);
            fixture.owner.submit(fixture.protocol::burn).get(2, TimeUnit.SECONDS);
            assertEquals(1, fixture.ecu.getBurnCount(), "review must leave an explicit burn available");
            assertEquals(42, fixture.ecu.getBurnedPage(EcuSimulator.PAGE_SETTINGS)[4]);
        }
    }

    @Test
    void workspaceRefusalKeepsLocalWritesPaused() throws Exception {
        try (Fixture fixture = new Fixture();
             Socket socket = fixture.server.openOwnerTunnelSocket();
             TcpIoStream peer = new TcpIoStream("tuning operator", socket)) {
            fixture.server.operatorAttached(socket, true);
            CountDownLatch ended = new CountDownLatch(1);
            fixture.readTuneCrc(peer);
            String requestId = fixture.server.prepareTuning(fixture.protocol, 60_000,
                new LocalReadOnlyEcuServer.TuningListener() {
                    @Override public void tuningStarted() { }
                    @Override public void tuneChanged(BinaryProtocol ecu, ConfigurationImage image, boolean burned) { }
                    @Override public boolean adoptTune() { return false; }
                    @Override public void tuningEnded() { ended.countDown(); }
                });
            assertNotNull(requestId);
            fixture.server.updateTuningLease(socket, requestId, Instant.now().plusSeconds(60));
            assertArrayEquals(new byte[]{Integration.TS_RESPONSE_OK}, exchange(peer, WRITE));
            fixture.server.stopTuning();
            assertTrue(ended.await(2, TimeUnit.SECONDS));
            assertTrue(fixture.owner.needsRemoteTuneReview());
            ExecutionException blocked = assertThrows(ExecutionException.class,
                () -> fixture.owner.submit(fixture.protocol::burn).get(2, TimeUnit.SECONDS));
            assertInstanceOf(OwnerMutationGate.MutationBlockedException.class, blocked.getCause());
            assertEquals(0, fixture.ecu.getBurnCount());
        }
    }

    @Test
    void unexpectedBurnReplyPausesEditingWithoutSendingAnotherBurn() throws Exception {
        try (Fixture fixture = new Fixture();
             Socket socket = fixture.server.openOwnerTunnelSocket();
             TcpIoStream peer = new TcpIoStream("tuning operator", socket)) {
            fixture.server.operatorAttached(socket, true);
            String requestId = fixture.prepare(peer);
            fixture.server.updateTuningLease(socket, requestId, Instant.now().plusSeconds(60));
            fixture.badBurnReply.set(true);

            peer.sendPacket(BURN);
            assertClosed(socket);
            assertEquals(1, fixture.ecu.getBurnCount());
            assertTrue(fixture.owner.needsRemoteTuneReview());
        }
    }

    @Test
    void detachInvalidatesAWriteQueuedBehindOwnerWork() throws Exception {
        try (Fixture fixture = new Fixture();
             Socket socket = fixture.server.openOwnerTunnelSocket();
             TcpIoStream peer = new TcpIoStream("tuning operator", socket)) {
            fixture.server.operatorAttached(socket, true);
            String requestId = fixture.prepare(peer);
            fixture.server.updateTuningLease(socket, requestId, Instant.now().plusSeconds(60));
            CountDownLatch finishedOwnerWork = new CountDownLatch(1);
            fixture.owner.COMMUNICATION_EXECUTOR.submit(() -> finishedOwnerWork.await(3, TimeUnit.SECONDS));
            try {
                peer.sendPacket(WRITE);
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                while (fixture.owner.COMMUNICATION_QUEUE.isEmpty() && System.nanoTime() < deadline) {
                    Thread.sleep(1);
                }
                assertFalse(fixture.owner.COMMUNICATION_QUEUE.isEmpty(), "remote write was not queued");
                fixture.server.operatorAttached(socket, false);
            } finally {
                finishedOwnerWork.countDown();
            }
            assertClosed(socket);
            assertEquals(0, fixture.ecu.getPage(EcuSimulator.PAGE_SETTINGS)[4]);
            assertFalse(fixture.owner.needsRemoteTuneReview());
        }
    }

    @Test
    void expiredGrantDoesNotReachTheEcu() throws Exception {
        try (Fixture fixture = new Fixture();
             Socket socket = fixture.server.openOwnerTunnelSocket();
             TcpIoStream peer = new TcpIoStream("tuning operator", socket)) {
            fixture.server.operatorAttached(socket, true);
            fixture.readTuneCrc(peer);
            CountDownLatch ended = new CountDownLatch(1);
            String requestId = fixture.server.prepareTuning(fixture.protocol, 60_000,
                new LocalReadOnlyEcuServer.TuningListener() {
                    @Override public void tuningStarted() { }
                    @Override public void tuneChanged(BinaryProtocol ecu, ConfigurationImage image, boolean burned) { }
                    @Override public boolean adoptTune() { return true; }
                    @Override public void tuningEnded() { ended.countDown(); }
                });
            assertNotNull(requestId);
            fixture.server.updateTuningLease(socket, requestId, Instant.now().plusMillis(200));
            assertTrue(ended.await(2, TimeUnit.SECONDS));
            peer.sendPacket(WRITE);
            assertClosed(socket);
            assertEquals(0, fixture.ecu.getPage(EcuSimulator.PAGE_SETTINGS)[4]);
        }
    }

    @Test
    void localWorkerEnablesReadAndWriteFromTheTuneCheckThroughSessionEnd() throws Exception {
        String origin = System.getenv("RUSEFI_LOCAL_RELAY_URL");
        assumeTrue(origin != null && origin.startsWith("http://localhost:"));
        URI backend = URI.create(origin);
        LocalSupportRelaySession session = LocalSupportRelaySession.create(backend);
        CountDownLatch attached = new CountDownLatch(1);
        CountDownLatch granted = new CountDownLatch(1);
        CompletableFuture<Socket> tuneRead = new CompletableFuture<>();
        CompletableFuture<String> operatorGrant = new CompletableFuture<>();
        try (Fixture fixture = new Fixture();
             LocalSupportRelayOwner owner = new LocalSupportRelayOwner(
                 LocalSupportRelaySession.socketUri(backend, session.getCode(), "owner"),
                  session.getOwnerSecret(), () -> fixture.server.openOwnerTunnelSocket(tuneRead::complete),
                 status -> {
                     if (status.contains("\"peerConnected\":true")) {
                         attached.countDown();
                     }
                 }, fixture.server.relayListener());
             ServerSocket local = LocalSupportRelayTunnel.listenForOperator(0);
             Socket socket = new Socket("127.0.0.1", local.getLocalPort());
             LocalSupportRelayTunnel operator = LocalSupportRelayTunnel.connectOperator(
                 LocalSupportRelaySession.socketUri(backend, session.getCode(), "operator"),
                  session.getPassword(), local.accept(), message -> {
                      if (message.contains("\"active\":true")) {
                          operatorGrant.complete(message);
                      }
                  });
             TcpIoStream peer = new TcpIoStream("relay tuning operator", socket)) {
            assertTrue(attached.await(5, TimeUnit.SECONDS));
            assertFalse(tuneRead.isDone(), "an attachment alone cannot enable tuning");
            fixture.readTuneCrc(peer);
            Socket verifiedTunnel = tuneRead.get(5, TimeUnit.SECONDS);
            String requestId = fixture.server.prepareTuning(verifiedTunnel, fixture.protocol,
                LocalSupportRelaySession.MAX_SESSION_MILLIS, listener(granted));
            assertNotNull(requestId);
            assertFalse(owner.grantSessionTuning(socket, requestId), "another socket cannot use the grant");
            assertTrue(owner.grantSessionTuning(verifiedTunnel, requestId));
            assertTrue(granted.await(5, TimeUnit.SECONDS));
            JSONObject lease = (JSONObject) new JSONParser().parse(operatorGrant.get(5, TimeUnit.SECONDS));
            assertEquals(session.getExpiresAt(), Instant.parse((String) lease.get("expiresAt")));
            assertFalse(fixture.owner.canEditRemoteTune(), "the owner also has to pause local workspace edits");
            assertArrayEquals(new byte[]{Integration.TS_RESPONSE_OK}, exchange(peer, WRITE));
            fixture.readTuneCrc(peer);
            assertArrayEquals(new byte[]{Integration.TS_RESPONSE_BURN_OK}, exchange(peer, BURN));
            assertEquals(42, fixture.ecu.getBurnedPage(EcuSimulator.PAGE_SETTINGS)[4]);

            fixture.server.stopTuning();
            assertTrue(owner.revokeAndAwait(5, TimeUnit.SECONDS));
            assertClosed(socket);
            assertEquals(1, fixture.ecu.getBurnCount());
        }
    }

    private static byte[] exchange(TcpIoStream peer, byte[] request) throws IOException {
        peer.sendPacket(request);
        return peer.readPacket().getPacket();
    }

    private static LocalReadOnlyEcuServer.TuningListener listener(CountDownLatch granted) {
        return new LocalReadOnlyEcuServer.TuningListener() {
            @Override public void tuningStarted() { granted.countDown(); }
            @Override public void tuneChanged(BinaryProtocol ecu, ConfigurationImage image, boolean burned) { }
            @Override public boolean adoptTune() { return true; }
            @Override public void tuningEnded() { }
        };
    }

    private static void assertClosed(Socket socket) throws InterruptedException {
        // TcpIoStream owns the socket reader, so EOF is observed through its close flag.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (!socket.isClosed() && System.nanoTime() < deadline) {
            Thread.sleep(1);
        }
        assertTrue(socket.isClosed(), "support socket did not close");
    }

    private static final class Fixture implements AutoCloseable {
        final LinkManager owner = new LinkManager().setNeedPullData(false);
        final AtomicBoolean badCrc = new AtomicBoolean();
        final AtomicBoolean badBurnReply = new AtomicBoolean();
        final EcuSimulator ecu = new EcuSimulator(new byte[100], new byte[0]) {
            @Override
            public synchronized Response handleCrcCommand(byte[] packet) {
                Response response = super.handleCrcCommand(packet);
                if (badCrc.get() && packet[0] == Integration.TS_CRC_CHECK_COMMAND && response.getBytes().length == 5) {
                    response.getBytes()[4] ^= 1;
                } else if (badBurnReply.get() && packet[0] == Integration.TS_BURN_COMMAND) {
                    response.getBytes()[0] = Integration.TS_RESPONSE_OK;
                }
                return response;
            }
        };
        final ServerSocketReference ecuServer = new BinaryProtocolServer().start(
            ecu, 0, Listener.empty(), new BinaryProtocolServer.Context());
        final BinaryProtocol protocol = new BinaryProtocol(owner,
            new TcpIoStream("sandbox ECU", new Socket("127.0.0.1", ecuServer.getLocalPort())));
        final LocalReadOnlyEcuServer server;

        Fixture() throws Exception {
            try {
                protocol.setIniFileForUnitTest(MockIniFileProvider.create().provide("test"));
            } catch (IniNotFoundException e) {
                throw new AssertionError(e);
            }
            protocol.setConfigurationImage(new ConfigurationImage(new byte[100], ByteOrder.LITTLE_ENDIAN));
            owner.setBinaryProtocolForTests(protocol);
            server = new LocalReadOnlyEcuServer(owner, 0);
        }

        void readTuneCrc(TcpIoStream peer) throws IOException {
            byte[] args = protocol.smartPacketPrefix(0, 100);
            byte[] response = exchange(peer, BinaryProtocol.getFullRequest((byte) Integration.TS_CRC_CHECK_COMMAND, args));
            assertEquals(5, response.length);
        }

        String prepare(TcpIoStream peer) throws IOException, InterruptedException {
            readTuneCrc(peer);
            String requestId = server.prepareTuning(protocol, 60_000, listener(new CountDownLatch(0)));
            assertNotNull(requestId);
            return requestId;
        }

        @Override
        public void close() {
            server.close();
            protocol.close();
            owner.close();
            ecuServer.close();
        }
    }
}
