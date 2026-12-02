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

import static org.junit.jupiter.api.Assertions.*;

class LocalSupportRelayTunnelTest {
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
