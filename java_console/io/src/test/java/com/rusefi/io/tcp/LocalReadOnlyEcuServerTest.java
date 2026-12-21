package com.rusefi.io.tcp;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.IniFileModelMocks;
import com.rusefi.Listener;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.IniFileProvider;
import com.rusefi.binaryprotocol.IoHelper;
import com.rusefi.binaryprotocol.RemoteSupportOutputBatch;
import com.rusefi.config.generated.Integration;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.LinkManager;
import com.rusefi.io.commands.ByteRange;
import com.rusefi.io.commands.HelloCommand;
import com.rusefi.proxy.MockIniFileProvider;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static com.rusefi.config.generated.VariableRegistryValues.TS_SIGNATURE;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

class LocalReadOnlyEcuServerTest {
    @Test
    void privateOutputBatchUsesOrdinaryBoundedEcuReadsAndRejectsInvalidRanges() throws Exception {
        byte[] outputs = new byte[1100];
        for (int i = 0; i < outputs.length; i++) {
            outputs[i] = (byte) i;
        }
        List<Integer> ecuChunkSizes = new ArrayList<>();
        EcuSimulator simulated = new EcuSimulator(new byte[100], outputs) {
            @Override
            public synchronized Response handleCrcCommand(byte[] packet) {
                if (packet[0] == Integration.TS_OUTPUT_COMMAND) {
                    ecuChunkSizes.add((packet[3] & 0xff) | (packet[4] & 0xff) << 8);
                } else {
                    assertArrayEquals(new byte[]{Integration.TS_GET_TEXT}, packet);
                }
                return super.handleCrcCommand(packet);
            }
        };
        try (LinkManager owner = new LinkManager().setNeedPullData(false);
             ServerSocketReference simulator = new BinaryProtocolServer().start(simulated, 0, Listener.empty(),
                 new BinaryProtocolServer.Context());
             TcpIoStream ecu = new TcpIoStream("batch test ECU", new Socket("127.0.0.1", simulator.getLocalPort()));
             LocalReadOnlyEcuServer support = new LocalReadOnlyEcuServer(owner, 0)) {
            BinaryProtocol protocol = new BinaryProtocol(owner, ecu);
            IniFileModel ini = IniFileModelMocks.empty();
            IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
            doReturn(1024).when(ini).getBlockingFactor();
            doReturn(true).when(ini).isLittleEndian();
            doReturn(meta).when(ini).getMetaInfo();
            doReturn(outputs.length).when(meta).getOchBlockSize();
            protocol.setIniFileForUnitTest(ini);
            protocol.setConfigurationImage(new ConfigurationImage(new byte[100], ByteOrder.LITTLE_ENDIAN));
            owner.setBinaryProtocolForTests(protocol);

            byte opcode = (byte) RemoteSupportOutputBatch.COMMAND;
            byte[] request = {opcode, 0, 1, 0, 2, 0, 16, 4, 6};
            try (TcpIoStream peer = new TcpIoStream("private batch", support.openOwnerTunnelSocket())) {
                peer.sendPacket(new byte[]{opcode, 0, 16, 0, 2, 0, 17, 0, 1});
                assertArrayEquals(new byte[]{(byte) Integration.TS_RESPONSE_OUT_OF_RANGE}, peer.readPacket().getPacket());
                assertTrue(ecuChunkSizes.isEmpty());

                peer.sendPacket(request);
                byte[] expected = new byte[1033];
                System.arraycopy(outputs, 1, expected, 1, 2);
                System.arraycopy(outputs, 16, expected, 3, 1030);
                assertArrayEquals(expected, peer.readPacket().getPacket());
                assertEquals(List.of(2, 1024, 6), ecuChunkSizes);

                int[][] nearbyRanges = {{0, 100}, {132, 100}, {264, 100}};
                ecuChunkSizes.clear();
                peer.sendPacket(outputBatchRequest(opcode, nearbyRanges));
                assertArrayEquals(packOutputRanges(outputs, nearbyRanges), peer.readPacket().getPacket());
                assertEquals(List.of(364), ecuChunkSizes,
                    "two 32-byte gaps coalesce within the local 96-byte budget");
                assertTrue(ecuChunkSizes.stream().allMatch(size -> size <= 1024));

                int[][] overBudgetRanges = {{0, 100}, {148, 100}, {297, 100}};
                ecuChunkSizes.clear();
                peer.sendPacket(outputBatchRequest(opcode, overBudgetRanges));
                assertArrayEquals(packOutputRanges(outputs, overBudgetRanges), peer.readPacket().getPacket());
                assertEquals(List.of(248, 100), ecuChunkSizes,
                    "a group stops before its cumulative 97-byte gap exceeds the local budget");

                byte[] combined = {(byte) RemoteSupportOutputBatch.TEXT_COMMAND, 0, 1, 0, 2};
                simulated.appendText("rpm");
                peer.sendPacket(new byte[]{combined[0], 0, 0, 0, 0});
                assertArrayEquals(new byte[]{(byte) Integration.TS_RESPONSE_OUT_OF_RANGE}, peer.readPacket().getPacket());
                peer.sendPacket(combined);
                assertArrayEquals(new byte[]{0, 1, 2, 0, 'r', 'p', 'm'}, peer.readPacket().getPacket());
                peer.sendPacket(combined);
                assertArrayEquals(new byte[]{0, 1, 2, 0}, peer.readPacket().getPacket());
            }
            for (char privateOpcode : new char[]{RemoteSupportOutputBatch.COMMAND, RemoteSupportOutputBatch.TEXT_COMMAND}) {
                try (Socket loopback = new Socket("127.0.0.1", support.getLocalPort())) {
                    loopback.setSoTimeout(2000);
                    request[0] = (byte) privateOpcode;
                    loopback.getOutputStream().write(IoHelper.makeCrc32Packet(request));
                    assertClosed(loopback, "the private batch command is not exposed on the loopback listener");
                }
            }
        }
    }

    @Test
    void privateTelemetrySubscriptionSamplesWhenOwnerPollingIsDisabled() throws Exception {
        byte[] outputs = new byte[16];
        for (int i = 0; i < outputs.length; i++) {
            outputs[i] = (byte) (i + 1);
        }
        CountDownLatch sampled = new CountDownLatch(1);
        AtomicReference<byte[]> sample = new AtomicReference<>();
        AtomicReference<Thread> sampleThread = new AtomicReference<>();
        EcuSimulator simulated = new EcuSimulator(new byte[100], outputs);
        try (LinkManager owner = new LinkManager().setNeedPullData(false);
             ServerSocketReference simulator = new BinaryProtocolServer().start(simulated, 0, Listener.empty(),
                 new BinaryProtocolServer.Context());
             TcpIoStream ecu = new TcpIoStream("telemetry test ECU", new Socket("127.0.0.1", simulator.getLocalPort()));
             LocalReadOnlyEcuServer support = new LocalReadOnlyEcuServer(owner, 0)) {
            BinaryProtocol protocol = new BinaryProtocol(owner, ecu);
            IniFileModel ini = IniFileModelMocks.empty();
            IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
            doReturn(1024).when(ini).getBlockingFactor();
            doReturn(true).when(ini).isLittleEndian();
            doReturn(meta).when(ini).getMetaInfo();
            doReturn(outputs.length).when(meta).getOchBlockSize();
            protocol.setIniFileForUnitTest(ini);
            protocol.setConfigurationImage(new ConfigurationImage(new byte[100], ByteOrder.LITTLE_ENDIAN));
            owner.setBinaryProtocolForTests(protocol);

            Socket privateSocket = support.openOwnerTunnelSocket(protocol, ignored -> {}, ignored -> {});
            LocalSupportRelayTunnel.OwnerListener listener = support.relayListener();
            listener.onPeerAttached(privateSocket);
            assertTrue(listener.supportsTelemetryStream());
            listener.onTelemetrySubscription(privateSocket, new byte[]{0, 0, 0, 4}, (timestamp, bytes) -> {
                sample.set(bytes);
                sampleThread.set(Thread.currentThread());
                sampled.countDown();
            });

            assertTrue(sampled.await(3, TimeUnit.SECONDS), "owner telemetry should sample independently of normal polling");
            assertArrayEquals(new byte[]{1, 2, 3, 4}, sample.get());
            assertTrue(sampleThread.get().getName().contains("Communication Executor"),
                "ECU sampling and publication must run on the communication executor");

            listener.onPeerDetached(privateSocket);
            privateSocket.close();
            protocol.close();
        }
    }

    private static byte[] outputBatchRequest(byte opcode, int[][] ranges) {
        byte[] request = new byte[1 + ranges.length * 4];
        request[0] = opcode;
        int offset = 1;
        for (int[] range : ranges) {
            request[offset++] = (byte) (range[0] >>> 8);
            request[offset++] = (byte) range[0];
            request[offset++] = (byte) (range[1] >>> 8);
            request[offset++] = (byte) range[1];
        }
        return request;
    }

    private static byte[] packOutputRanges(byte[] outputs, int[][] ranges) {
        int dataSize = 0;
        for (int[] range : ranges) {
            dataSize += range[1];
        }
        byte[] packed = new byte[dataSize + 1];
        packed[0] = Integration.TS_RESPONSE_OK;
        int offset = 1;
        for (int[] range : ranges) {
            System.arraycopy(outputs, range[0], packed, offset, range[1]);
            offset += range[1];
        }
        return packed;
    }

    @Test
    void secondConsoleReadsSimulatedEcuWhileOwnerKeepsItsConnection() throws Throwable {
        IniFileProvider previous = BinaryProtocol.iniFileProvider;
        BinaryProtocol.iniFileProvider = MockIniFileProvider.create();
        byte[] image = new byte[15000];
        image[0] = 42;
        AtomicInteger ecuReads = new AtomicInteger();
        AtomicInteger ecuBurns = new AtomicInteger();
        AtomicInteger ecuWrites = new AtomicInteger();
        AtomicInteger ecuOutputs = new AtomicInteger();
        try (ServerSocket simulatedEcu = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
             Socket ownerSocket = new Socket("127.0.0.1", simulatedEcu.getLocalPort())) {
            Thread ecuThread = new Thread(() -> {
                try (Socket socket = simulatedEcu.accept();
                     TcpIoStream stream = new TcpIoStream("simulated ECU", socket)) {
                    while (!socket.isClosed()) {
                        byte[] request = stream.readPacket().getPacket();
                        byte command = request[0];
                        if (command == Integration.TS_HELLO_COMMAND) {
                            new HelloCommand(TS_SIGNATURE).handle(stream);
                        } else if (command == Integration.TS_READ_COMMAND) {
                            ByteRange range = ByteRange.valueOf2(request);
                            byte[] response = new byte[range.getCount() + 1];
                            System.arraycopy(image, range.getOffset(), response, 1, range.getCount());
                            ecuReads.incrementAndGet();
                            stream.sendPacket(response);
                        } else if (command == Integration.TS_CRC_CHECK_COMMAND) {
                            stream.sendPacket(BinaryProtocolServer.createCrcResponse(image));
                        } else if (command == Integration.TS_OUTPUT_COMMAND) {
                            ecuOutputs.incrementAndGet();
                            stream.sendPacket(new byte[]{0, 77});
                        } else if (command == Integration.TS_BURN_COMMAND) {
                            ecuBurns.incrementAndGet();
                            stream.sendPacket(new byte[]{(byte) Integration.TS_RESPONSE_BURN_OK});
                        } else if (command == Integration.TS_CHUNK_WRITE_COMMAND) {
                            ecuWrites.incrementAndGet();
                            stream.sendPacket(new byte[]{0});
                        } else {
                            throw new IllegalStateException("Unexpected ECU command: " + (char) command);
                        }
                    }
                } catch (Exception ignored) {
                    // The owner closing its socket ends the simulated ECU session.
                }
            }, "local-support-simulated-ecu");
            ecuThread.setDaemon(true);
            ecuThread.start();

            LinkManager owner = new LinkManager().setNeedPullData(false);
            BinaryProtocol ownerProtocol = new BinaryProtocol(owner, new TcpIoStream("owner", ownerSocket));
            ownerProtocol.signature = TS_SIGNATURE;
            ownerProtocol.setIniFileForUnitTest(BinaryProtocol.iniFileProvider.provide(TS_SIGNATURE));
            ownerProtocol.setConfigurationImage(new ConfigurationImage(image, ByteOrder.LITTLE_ENDIAN));
            owner.setBinaryProtocolForTests(ownerProtocol);

            try (LocalReadOnlyEcuServer support = new LocalReadOnlyEcuServer(owner, 0)) {
                assertTrue(support.getLocalPort() > 0);
                LinkManager operator = new LinkManager().setNeedPullData(false);
                CountDownLatch connected = new CountDownLatch(1);
                AtomicReference<String> error = new AtomicReference<>();
                operator.startAndConnect("127.0.0.1:" + support.getLocalPort(), new ConnectionStatusLogic.Listener() {
                    @Override
                    public void onConnectionStatus(boolean isConnected) { }

                    @Override
                    public void onConnectionEstablished() {
                        connected.countDown();
                    }

                    @Override
                    public void onConnectionFailed(String reason) {
                        error.set(reason);
                        connected.countDown();
                    }
                });
                assertTrue(connected.await(10, TimeUnit.SECONDS), "operator connection timed out");
                assertNull(error.get(), "operator connection failed");
                assertEquals(TS_SIGNATURE, operator.getBinaryProtocol().signature);
                assertEquals(42, operator.getBinaryProtocol().getControllerConfiguration().getContent()[0]);
                byte[] read = operator.COMMUNICATION_EXECUTOR.submit(() ->
                    operator.getBinaryProtocol().executeCommand(
                        Integration.TS_READ_COMMAND, operator.getBinaryProtocol().smartPacketPrefix(0, 1),
                        "remote configuration read")).get(5, TimeUnit.SECONDS);
                assertArrayEquals(new byte[]{0, 42}, read);
                assertTrue(ecuReads.get() > 0, "configuration must be read from the real owner stream");

                Future<byte[]> localOutput = owner.COMMUNICATION_EXECUTOR.submit(() ->
                    ownerProtocol.executeCommand(Integration.TS_OUTPUT_COMMAND,
                        new byte[]{0, 0, 1, 0}, "local output"));
                Future<byte[]> remoteOutput = operator.COMMUNICATION_EXECUTOR.submit(() ->
                    operator.getBinaryProtocol().executeCommand(
                        Integration.TS_OUTPUT_COMMAND, new byte[]{0, 0, 1, 0}, "remote output"));
                assertArrayEquals(new byte[]{0, 77}, localOutput.get(5, TimeUnit.SECONDS));
                assertArrayEquals(new byte[]{0, 77}, remoteOutput.get(5, TimeUnit.SECONDS));
                assertEquals(2, ecuOutputs.get(), "both readers use the owner's serialized ECU stream");
                try (Socket extraOperator = new Socket("127.0.0.1", support.getLocalPort())) {
                    extraOperator.setSoTimeout(2000);
                    assertClosed(extraOperator, "a second operator must not attach");
                }
                operator.close();
                assertFalse(ownerProtocol.isClosed(), "detaching must not close the owner's ECU connection");

                try (Socket rejected = new Socket("127.0.0.1", support.getLocalPort())) {
                    rejected.setSoTimeout(2000);
                    rejected.getOutputStream().write(IoHelper.makeCrc32Packet(
                        new byte[]{(byte) Integration.TS_BURN_COMMAND}));
                    assertClosed(rejected, "unsupported burn must close without success");
                }
                assertEquals(0, ecuBurns.get());
                try (Socket rejected = new Socket("127.0.0.1", support.getLocalPort())) {
                    rejected.setSoTimeout(2000);
                    rejected.getOutputStream().write(IoHelper.makeCrc32Packet(
                        new byte[]{(byte) Integration.TS_CHUNK_WRITE_COMMAND}));
                    assertClosed(rejected, "unsupported write must close without success");
                }
                assertEquals(0, ecuWrites.get(), "remote writes must not reach the owner's ECU");
                try (TcpIoStream again = new TcpIoStream("reattach",
                        new Socket("127.0.0.1", support.getLocalPort()))) {
                    again.sendPacket(new byte[]{(byte) Integration.TS_HELLO_COMMAND});
                    assertTrue(new String(again.readPacket().getPacket(), StandardCharsets.UTF_8).contains(TS_SIGNATURE));
                }
                assertFalse(ownerProtocol.isClosed());
                try (Socket attached = new Socket("127.0.0.1", support.getLocalPort())) {
                    attached.setSoTimeout(2000);
                    ownerProtocol.close();
                    assertClosed(attached, "owner disconnect must close the operator");
                }
            } finally {
                ownerProtocol.close();
                owner.close();
            }
        } finally {
            BinaryProtocol.iniFileProvider = previous;
        }
    }

    /**
     * A detaching loopback client must free the single read-only serving slot promptly so the next
     * connection is served. Regression coverage for a close-detection race: the server handler sat in
     * its idle {@code waitForBytes}, swallowed the disconnect interrupt as an ordinary idle timeout and
     * looped before the peer socket was observed closed, holding the slot for the full idle timeout and
     * starving every following reattach.
     */
    @Test
    void rapidReattachAfterDetachIsAlwaysServedPromptly() throws Throwable {
        IniFileProvider previous = BinaryProtocol.iniFileProvider;
        BinaryProtocol.iniFileProvider = MockIniFileProvider.create();
        byte[] image = new byte[15000];
        try (ServerSocket simulatedEcu = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
             Socket ownerSocket = new Socket("127.0.0.1", simulatedEcu.getLocalPort())) {
            Thread ecuThread = new Thread(() -> {
                try (Socket socket = simulatedEcu.accept();
                     TcpIoStream stream = new TcpIoStream("simulated ECU", socket)) {
                    while (!socket.isClosed()) {
                        byte[] request = stream.readPacket().getPacket();
                        if (request[0] == Integration.TS_HELLO_COMMAND) {
                            new HelloCommand(TS_SIGNATURE).handle(stream);
                        } else {
                            stream.sendPacket(new byte[]{0});
                        }
                    }
                } catch (Exception ignored) {
                    // The owner closing its socket ends the simulated ECU session.
                }
            }, "reattach-simulated-ecu");
            ecuThread.setDaemon(true);
            ecuThread.start();

            LinkManager owner = new LinkManager().setNeedPullData(false);
            BinaryProtocol ownerProtocol = new BinaryProtocol(owner, new TcpIoStream("owner", ownerSocket));
            ownerProtocol.signature = TS_SIGNATURE;
            ownerProtocol.setIniFileForUnitTest(BinaryProtocol.iniFileProvider.provide(TS_SIGNATURE));
            ownerProtocol.setConfigurationImage(new ConfigurationImage(image, ByteOrder.LITTLE_ENDIAN));
            owner.setBinaryProtocolForTests(ownerProtocol);

            ExecutorService reader = Executors.newSingleThreadExecutor();
            try (LocalReadOnlyEcuServer support = new LocalReadOnlyEcuServer(owner, 0)) {
                int port = support.getLocalPort();
                assertTrue(port > 0);
                // Each iteration leaves the server handler idle, then disconnects, then immediately reconnects.
                for (int attempt = 0; attempt < 25; attempt++) {
                    Socket probeSocket = new Socket("127.0.0.1", port);
                    TcpIoStream probe = new TcpIoStream("reattach", probeSocket);
                    Future<String> signature = reader.submit(() -> {
                        probe.sendPacket(new byte[]{(byte) Integration.TS_HELLO_COMMAND});
                        return new String(probe.readPacket().getPacket(), StandardCharsets.UTF_8);
                    });
                    try {
                        assertTrue(signature.get(3, TimeUnit.SECONDS).contains(TS_SIGNATURE),
                            "reattach #" + attempt + " must read the owner signature");
                    } catch (TimeoutException starved) {
                        fail("reattach #" + attempt + " was not served after a detach: the serving slot is starved");
                    } finally {
                        probe.close();
                    }
                }
            } finally {
                reader.shutdownNow();
                ownerProtocol.close();
                owner.close();
            }
        } finally {
            BinaryProtocol.iniFileProvider = previous;
        }
    }

    private static void assertClosed(Socket socket, String reason) throws Exception {
        try {
            assertEquals(-1, socket.getInputStream().read(), reason);
        } catch (SocketException reset) {
            // Closing a socket with unread bytes may reset it instead of returning EOF.
        }
    }
}
