package com.rusefi.io.tcp;

import com.rusefi.binaryprotocol.RemoteSupportOutputBatch;
import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.ByteBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;

import static org.junit.jupiter.api.Assertions.*;

class LocalSupportRelayTunnelTest {
    @Test
    void ownerTelemetryDropsAtWindowLimitAndResumesAfterCumulativeAck() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch capability = new CountDownLatch(1);
        CountDownLatch subscribed = new CountDownLatch(1);
        CountDownLatch twelveSamples = new CountDownLatch(12);
        CountDownLatch thirteenthSample = new CountDownLatch(1);
        CountDownLatch afterAck = new CountDownLatch(1);
        AtomicReference<WebSocket> peer = new AtomicReference<>();
        AtomicReference<String> id = new AtomicReference<>();
        AtomicReference<BiConsumer<Long, byte[]>> sampleSink = new AtomicReference<>();
        AtomicInteger sampleCount = new AtomicInteger();
        WebSocketServer relay = new WebSocketServer(new InetSocketAddress("127.0.0.1", 0)) {
            @Override
            public void onStart() {
                started.countDown();
            }

            @Override
            public void onOpen(WebSocket connection, ClientHandshake handshake) {
                peer.set(connection);
            }

            @Override
            public void onClose(WebSocket connection, int code, String reason, boolean remote) { }

            @Override
            public void onMessage(WebSocket connection, String text) {
                if ("{\"type\":\"status\"}".equals(text)) {
                    connection.send("{\"type\":\"status\",\"peerConnected\":true,\"telemetryStream\":1}");
                } else if (text.equals("{\"type\":\"control\",\"telemetryStream\":1}")) {
                    capability.countDown();
                    id.set("11111111-1111-1111-1111-111111111111");
                    connection.send("{\"type\":\"telemetry\",\"action\":\"subscribe\",\"id\":\"" + id.get()
                        + "\",\"ranges\":\"AAEAAg==\"}");
                } else if (text.contains("\"action\":\"sample\"")) {
                    if (sampleCount.incrementAndGet() <= 12) {
                        twelveSamples.countDown();
                    } else {
                        thirteenthSample.countDown();
                    }
                }
            }

            @Override
            public void onMessage(WebSocket connection, ByteBuffer bytes) { }

            @Override
            public void onError(WebSocket connection, Exception error) { }
        };
        relay.start();
        try (ServerSocket localListener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            Socket local = new Socket("127.0.0.1", localListener.getLocalPort());
            try (LocalSupportRelayTunnel tunnel = LocalSupportRelayTunnel.connectOwner(
                    URI.create("ws://localhost:" + relay.getPort() + "/sessions/test/owner"),
                    "owner-secret", local, message -> {
                        if ("{\"type\":\"status\",\"afterAck\":true}".equals(message)) {
                            afterAck.countDown();
                        }
                    }, new LocalSupportRelayTunnel.OwnerListener() {
                        @Override
                        public boolean supportsTelemetryStream() {
                            return true;
                        }

                        @Override
                        public void onTelemetrySubscription(
                            Socket socket, byte[] ranges, BiConsumer<Long, byte[]> sink
                        ) {
                            if (ranges == null) {
                                sampleSink.set(null);
                            } else {
                                assertArrayEquals(new byte[]{0, 1, 0, 2}, ranges);
                                sampleSink.set(sink);
                                subscribed.countDown();
                            }
                        }
                    });
                 Socket accepted = localListener.accept()) {
                assertTrue(capability.await(5, TimeUnit.SECONDS));
                assertTrue(subscribed.await(5, TimeUnit.SECONDS));
                BiConsumer<Long, byte[]> sink = sampleSink.get();
                for (int i = 0; i < 13; i++) {
                    sink.accept(100L + i, new byte[]{1, 2});
                }
                assertTrue(twelveSamples.await(5, TimeUnit.SECONDS));
                assertFalse(thirteenthSample.await(100, TimeUnit.MILLISECONDS));
                peer.get().send("{\"type\":\"telemetry\",\"action\":\"ack\",\"id\":\"" + id.get()
                    + "\",\"seq\":12}");
                peer.get().send("{\"type\":\"status\",\"afterAck\":true}");
                assertTrue(afterAck.await(5, TimeUnit.SECONDS));
                sink.accept(200L, new byte[]{2, 3});
                assertTrue(thirteenthSample.await(5, TimeUnit.SECONDS));
                assertEquals(13, sampleCount.get());
            }
        } finally {
            relay.stop(5000);
        }
    }

    @Test
    void operatorTelemetryRequiresBothCapabilitiesAndAcksValidSamplesWithoutStatusLeakage() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch subscribed = new CountDownLatch(1);
        CountDownLatch acknowledged = new CountDownLatch(1);
        CountDownLatch received = new CountDownLatch(1);
        AtomicReference<String> subscription = new AtomicReference<>();
        AtomicReference<String> acknowledgement = new AtomicReference<>();
        AtomicReference<String> statusMessage = new AtomicReference<>();
        AtomicReference<byte[]> sample = new AtomicReference<>();
        AtomicReference<Long> sampleTime = new AtomicReference<>();
        WebSocketServer relay = new WebSocketServer(new InetSocketAddress("127.0.0.1", 0)) {
            @Override
            public void onStart() {
                started.countDown();
            }

            @Override
            public void onOpen(WebSocket connection, ClientHandshake handshake) { }

            @Override
            public void onClose(WebSocket connection, int code, String reason, boolean remote) { }

            @Override
            public void onMessage(WebSocket connection, String text) {
                if ("{\"type\":\"status\"}".equals(text)) {
                    connection.send("{\"type\":\"status\",\"peerConnected\":true,\"telemetryStream\":1}");
                    connection.send("{\"type\":\"control\",\"telemetryStream\":1}");
                } else if (text.contains("\"action\":\"subscribe\"")) {
                    int idStart = text.indexOf("\"id\":\"") + 6;
                    subscription.set(text.substring(idStart, text.indexOf('"', idStart)));
                    subscribed.countDown();
                    connection.send("{\"type\":\"telemetry\",\"action\":\"sample\",\"id\":\""
                        + subscription.get() + "\",\"seq\":3,\"time\":1234,\"data\":\"AQI=\"}");
                } else if (text.contains("\"action\":\"ack\"")) {
                    acknowledgement.set(text);
                    acknowledged.countDown();
                }
            }

            @Override
            public void onMessage(WebSocket connection, ByteBuffer bytes) { }

            @Override
            public void onError(WebSocket connection, Exception error) { }
        };
        relay.start();
        try (ServerSocket localListener = LocalSupportRelayTunnel.listenForOperator(0)) {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            Socket localConsole = new Socket("127.0.0.1", localListener.getLocalPort());
            try (LocalSupportRelayTunnel tunnel = LocalSupportRelayTunnel.connectOperator(
                    URI.create("ws://localhost:" + relay.getPort() + "/sessions/test/operator"),
                    "abc-def", localConsole, statusMessage::set);
                 Socket accepted = localListener.accept()) {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!tunnel.supportsTelemetryStream() && System.nanoTime() < deadline) {
                    Thread.sleep(5);
                }
                assertTrue(tunnel.supportsTelemetryStream());
                assertTrue(tunnel.subscribeTelemetry(new byte[]{0, 1, 0, 2}, (time, data) -> {
                    sampleTime.set(time);
                    sample.set(data);
                    received.countDown();
                }));
                assertTrue(subscribed.await(5, TimeUnit.SECONDS));
                assertTrue(received.await(5, TimeUnit.SECONDS));
                assertTrue(acknowledged.await(5, TimeUnit.SECONDS));
                assertTrue(acknowledgement.get().contains("\"seq\":3"));
                assertEquals(1234L, sampleTime.get());
                assertArrayEquals(new byte[]{1, 2}, sample.get());
                assertFalse(tunnel.subscribeTelemetry(new byte[]{0, 1}, (time, data) -> { }),
                    "range request length must be a nonzero multiple of four");
                assertTrue(tunnel.subscribeTelemetry(null, null));
                assertFalse(statusMessage.get() != null && statusMessage.get().contains("\"type\":\"telemetry\""));
            }
        } finally {
            relay.stop(5000);
        }
    }

    @Test
    void ownerAdvertisesTextBatchOnlyWhenItsListenerSupportsIt() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch capabilities = new CountDownLatch(2);
        CopyOnWriteArrayList<String> received = new CopyOnWriteArrayList<>();
        WebSocketServer relay = new WebSocketServer(new InetSocketAddress("127.0.0.1", 0)) {
            @Override
            public void onStart() {
                started.countDown();
            }

            @Override
            public void onOpen(WebSocket connection, ClientHandshake handshake) { }

            @Override
            public void onClose(WebSocket connection, int code, String reason, boolean remote) { }

            @Override
            public void onMessage(WebSocket connection, String text) {
                if ("{\"type\":\"status\"}".equals(text)) {
                    connection.send("{\"type\":\"status\",\"role\":\"owner\",\"peerConnected\":true}");
                } else if (RemoteSupportOutputBatch.CAPABILITY.equals(text)
                        || RemoteSupportOutputBatch.TEXT_CAPABILITY.equals(text)) {
                    received.add(text);
                    capabilities.countDown();
                }
            }

            @Override
            public void onMessage(WebSocket connection, ByteBuffer bytes) { }

            @Override
            public void onError(WebSocket connection, Exception error) { }
        };
        relay.start();
        try (ServerSocket localListener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            URI uri = URI.create("ws://localhost:" + relay.getPort() + "/sessions/test/owner");
            Socket local = new Socket("127.0.0.1", localListener.getLocalPort());
            try (LocalSupportRelayTunnel tunnel = LocalSupportRelayTunnel.connectOwner(
                    uri, "owner-secret", local, ignored -> {}, new LocalSupportRelayTunnel.OwnerListener() {
                        @Override
                        public boolean supportsOutputBatch() {
                            return true;
                        }

                        @Override
                        public boolean supportsOutputTextBatch() {
                            return true;
                        }
                    });
                 Socket accepted = localListener.accept()) {
                assertTrue(capabilities.await(5, TimeUnit.SECONDS));
                assertTrue(received.contains(RemoteSupportOutputBatch.CAPABILITY));
                assertTrue(received.contains(RemoteSupportOutputBatch.TEXT_CAPABILITY));
            }
        } finally {
            relay.stop(5000);
        }
    }

    @Test
    void ownerSocketReceivesTypedLeaseAndInvalidatesBeforeDetachStatus() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch attached = new CountDownLatch(1);
        CountDownLatch leaseStatus = new CountDownLatch(1);
        CountDownLatch leaseCommands = new CountDownLatch(2);
        CountDownLatch invalidated = new CountDownLatch(1);
        AtomicReference<WebSocket> relayPeer = new AtomicReference<>();
        AtomicReference<Socket> ownerSocket = new AtomicReference<>();
        AtomicReference<LocalSupportRelayTunnel.LeaseStatus> receivedLease = new AtomicReference<>();
        CopyOnWriteArrayList<String> events = new CopyOnWriteArrayList<>();
        WebSocketServer relay = new WebSocketServer(new InetSocketAddress("127.0.0.1", 0)) {
            @Override
            public void onStart() {
                started.countDown();
            }

            @Override
            public void onOpen(WebSocket connection, ClientHandshake handshake) {
                relayPeer.set(connection);
            }

            @Override
            public void onClose(WebSocket connection, int code, String reason, boolean remote) { }

            @Override
            public void onMessage(WebSocket connection, String text) {
                if ("{\"type\":\"status\"}".equals(text)) {
                    connection.send("{\"type\":\"status\",\"role\":\"owner\",\"peerConnected\":true}");
                    connection.send("{\"type\":\"lease\",\"active\":true,\"expiresAt\":\"2026-11-30T12:00:00Z\"}");
                } else if ((text.contains("\"type\":\"lease\"") && text.contains("\"action\":\"grant\"")
                        && text.contains("\"requestId\":\"sample-request\"") && text.contains("\"durationMs\":300000"))
                        || text.equals("{\"type\":\"lease\",\"action\":\"revoke\"}")) {
                    events.add(text);
                    leaseCommands.countDown();
                }
            }

            @Override
            public void onMessage(WebSocket connection, ByteBuffer bytes) { }

            @Override
            public void onError(WebSocket connection, Exception error) { }
        };
        relay.start();
        try (ServerSocket localListener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            URI uri = URI.create("ws://localhost:" + relay.getPort() + "/sessions/test/owner");
            Socket local = new Socket("127.0.0.1", localListener.getLocalPort());
            ownerSocket.set(local);
            String detachedStatus = "{\"type\":\"status\",\"role\":\"owner\",\"peerConnected\":false}";
            CountDownLatch genericDetachReceived = new CountDownLatch(1);
            try (LocalSupportRelayTunnel tunnel = LocalSupportRelayTunnel.connectOwner(
                uri, "owner-secret", local, message -> {
                    events.add("generic:" + message);
                    if (detachedStatus.equals(message)) {
                        genericDetachReceived.countDown();
                    }
                },
                new LocalSupportRelayTunnel.OwnerListener() {
                    @Override
                    public void onPeerAttached(Socket socket) {
                        assertSame(ownerSocket.get(), socket);
                        events.add("attached");
                        attached.countDown();
                    }

                    @Override
                    public void onLeaseStatus(Socket socket, LocalSupportRelayTunnel.LeaseStatus status) {
                        assertSame(ownerSocket.get(), socket);
                        receivedLease.set(status);
                        events.add("lease-status");
                        leaseStatus.countDown();
                    }

                    @Override
                    public void onPeerDetached(Socket socket) {
                        assertSame(ownerSocket.get(), socket);
                        events.add("detached");
                    }

                    @Override
                    public void onAuthorizationInvalidated(Socket socket) {
                        assertSame(ownerSocket.get(), socket);
                        events.add("invalidated");
                        invalidated.countDown();
                    }
                });
                 Socket acceptedLocal = localListener.accept()) {
                assertTrue(attached.await(5, TimeUnit.SECONDS));
                assertTrue(leaseStatus.await(5, TimeUnit.SECONDS));
                assertTrue(receivedLease.get().isActive());
                assertEquals("2026-11-30T12:00:00Z", receivedLease.get().getExpiresAt());
                assertTrue(tunnel.grantLease("sample-request"));
                assertTrue(tunnel.revokeLease());
                assertTrue(leaseCommands.await(5, TimeUnit.SECONDS));
                relayPeer.get().send(detachedStatus);
                assertTrue(invalidated.await(5, TimeUnit.SECONDS));
                assertTrue(genericDetachReceived.await(5, TimeUnit.SECONDS));
                int detached = events.indexOf("detached");
                int invalidation = events.indexOf("invalidated");
                int genericDetach = events.indexOf("generic:" + detachedStatus);
                assertTrue(detached >= 0 && detached < invalidation);
                assertTrue(invalidation < genericDetach);
            }
        } finally {
            relay.stop(5000);
        }
    }

    @Test
    void relaysOpaqueBytesToLoopbackWithoutOpeningAnotherEcuPort() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch received = new CountDownLatch(1);
        CountDownLatch receivedSecond = new CountDownLatch(1);
        CountDownLatch acknowledged = new CountDownLatch(1);
        AtomicReference<byte[]> fromTcp = new AtomicReference<>();
        AtomicReference<byte[]> secondFromTcp = new AtomicReference<>();
        AtomicInteger binaryCount = new AtomicInteger();
        AtomicReference<String> authorization = new AtomicReference<>();
        AtomicReference<WebSocket> peer = new AtomicReference<>();
        WebSocketServer relay = new WebSocketServer(new InetSocketAddress("127.0.0.1", 0)) {
            @Override
            public void onStart() {
                started.countDown();
            }

            @Override
            public void onOpen(WebSocket connection, ClientHandshake handshake) {
                peer.set(connection);
                authorization.set(handshake.getFieldValue("Authorization"));
                connection.send(new byte[]{9, 8, 7});
            }

            @Override
            public void onClose(WebSocket connection, int code, String reason, boolean remote) { }

            @Override
            public void onMessage(WebSocket connection, String text) {
                if ("{\"type\":\"ack\"}".equals(text)) {
                    acknowledged.countDown();
                }
            }

            @Override
            public void onMessage(WebSocket connection, ByteBuffer bytes) {
                byte[] data = new byte[bytes.remaining()];
                bytes.get(data);
                if (binaryCount.incrementAndGet() == 1) {
                    fromTcp.set(data);
                    received.countDown();
                } else {
                    secondFromTcp.set(data);
                    receivedSecond.countDown();
                }
            }

            @Override
            public void onError(WebSocket connection, Exception error) {
                received.countDown();
            }
        };
        relay.start();
        try (ServerSocket localServer = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            URI uri = URI.create("ws://localhost:" + relay.getPort() + "/sessions/test/owner");
            try (LocalSupportRelayTunnel tunnel = LocalSupportRelayTunnel.connectOwner(
                    uri, "private-owner-secret", localServer.getLocalPort(), ignored -> {});
                 Socket local = localServer.accept()) {
                local.setSoTimeout(5000);
                byte[] incoming = new byte[3];
                assertEquals(3, local.getInputStream().read(incoming));
                assertArrayEquals(new byte[]{9, 8, 7}, incoming);
                local.getOutputStream().write(new byte[]{0, 1, 2, 3});
                assertTrue(received.await(5, TimeUnit.SECONDS));
                assertArrayEquals(new byte[]{0, 1, 2, 3}, fromTcp.get());
                assertEquals("Bearer private-owner-secret", authorization.get());
                assertTrue(acknowledged.await(5, TimeUnit.SECONDS));
                local.getOutputStream().write(new byte[]{4, 5});
                assertFalse(receivedSecond.await(200, TimeUnit.MILLISECONDS));
                peer.get().send("{\"type\":\"credit\"}");
                assertTrue(receivedSecond.await(5, TimeUnit.SECONDS));
                assertArrayEquals(new byte[]{4, 5}, secondFromTcp.get());
                peer.get().send(new byte[65537]);
                assertEquals(-1, local.getInputStream().read(),
                    "oversized relay frames must release the local support socket");
            }
        } finally {
            relay.stop(5000);
        }
    }

    @Test
    void rejectsUnencryptedNonLocalRelay() throws Exception {
        try (ServerSocket localServer = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            assertThrows(java.io.IOException.class, () -> LocalSupportRelayTunnel.connectOwner(
                URI.create("ws://example.com/sessions/test/owner"), "secret",
                localServer.getLocalPort(), ignored -> {}));
        }
    }

    @Test
    void operatorListenerIsLoopbackOnly() throws Exception {
        try (ServerSocket listener = LocalSupportRelayTunnel.listenForOperator(0)) {
            assertTrue(listener.getInetAddress().isLoopbackAddress());
        }
    }
}
