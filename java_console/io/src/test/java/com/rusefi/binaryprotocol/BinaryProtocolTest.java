package com.rusefi.binaryprotocol;

import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModelMocks;
import com.opensr5.ConfigurationImageMeta;
import com.opensr5.ini.field.IniField;
import com.opensr5.ini.field.EnumIniField;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.io.DataListener;
import com.rusefi.Timeouts;
import com.rusefi.config.generated.Integration;
import com.rusefi.config.FieldType;
import com.rusefi.core.OutputChannelDemand;
import com.rusefi.core.OutputChannelSnapshot;
import com.rusefi.core.SensorCentral;
import com.rusefi.io.IoStream;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.LinkManager;
import com.rusefi.io.OwnerMutationGate;
import com.rusefi.io.serial.AbstractIoStream;
import com.rusefi.io.tcp.TcpIoStream;
import com.rusefi.io.can.PCanIoStream;
import com.rusefi.core.SignatureHelper;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyChar;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

public class BinaryProtocolTest {
    private static final int LUA_PAGE = 0x0400;
    private static final int LUA_PAGE_SIZE = 48000;
    private static final int TARGET_BLOCKING_FACTOR = 1024;
    private static final int OVERRIDDEN_BLOCKING_FACTOR = 4080;

    private static class TestStream extends AbstractIoStream {
        private final IncomingDataBuffer dataBuffer = new IncomingDataBuffer("test", getStreamStats());
        private final String helloSignature;
        private boolean helloReplied;

        TestStream() {
            this(null);
        }

        TestStream(String helloSignature) {
            this.helloSignature = helloSignature;
        }

        @Override
        public void setInputListener(DataListener listener) {
        }

        @Override
        public IncomingDataBuffer getDataBuffer() {
            return dataBuffer;
        }

        @Override
        public void write(byte[] bytes) throws java.io.IOException {
            super.write(bytes);
            if (helloSignature != null && !helloReplied) {
                helloReplied = true;
                byte[] signature = helloSignature.getBytes(StandardCharsets.US_ASCII);
                byte[] response = new byte[signature.length + 1];
                response[0] = Integration.TS_RESPONSE_OK;
                System.arraycopy(signature, 0, response, 1, signature.length);
                dataBuffer.addData(IoHelper.makeCrc32Packet(response));
            }
        }
    }

    @Test
    public void invalidPageReadIsNotRetried() {
        try (TestStream stream = new TestStream()) {
            BinaryProtocol protocol = createProtocol(stream);
            doReturn(new byte[]{(byte) Integration.TS_RESPONSE_OUT_OF_RANGE})
                .when(protocol).executeCommand(eq(Integration.TS_READ_COMMAND), any(byte[].class), anyString());
            assertNull(protocol.readFromPage(LUA_PAGE, 0, 1));
            verify(protocol).executeCommand(eq(Integration.TS_READ_COMMAND), any(byte[].class), anyString());
        }
    }

    @Test
    public void persistentBusyStopsAtIoTimeout() {
        try (TestStream stream = new TestStream()) {
            java.util.concurrent.atomic.AtomicLong clock = new java.util.concurrent.atomic.AtomicLong();
            BinaryProtocol protocol = spy(new BinaryProtocol(new LinkManager(), stream, null, clock::get));
            doReturn(TARGET_BLOCKING_FACTOR).when(protocol).getBlockingFactor();
            doReturn(false).when(protocol).isSinglePageController();
            doAnswer(invocation -> {
                clock.addAndGet(Timeouts.BINARY_IO_TIMEOUT);
                return new byte[]{(byte) Integration.TS_RESPONSE_OVERRUN};
            }).when(protocol).executeCommand(eq(Integration.TS_READ_COMMAND), any(byte[].class), anyString());
            assertNull(protocol.readFromPage(LUA_PAGE, 0, 1));
            verify(protocol).executeCommand(eq(Integration.TS_READ_COMMAND), any(byte[].class), anyString());
        }
    }

    @Test
    public void busyDuringLuaReadRetriesOnlyTheRejectedChunk() {
        try (TestStream stream = new TestStream()) {
            BinaryProtocol protocol = createProtocol(stream);
            List<Integer> offsets = new ArrayList<>();
            doAnswer(invocation -> {
                byte[] request = invocation.getArgument(1);
                int offset = unsignedShort(request, 2);
                offsets.add(offset);
                if (offsets.size() == 2) {
                    return new byte[]{(byte) Integration.TS_RESPONSE_OVERRUN};
                }
                byte[] reply = new byte[unsignedShort(request, 4) + 1];
                reply[1] = (byte) offsets.size();
                return reply;
            }).when(protocol).executeCommand(eq(Integration.TS_READ_COMMAND), any(byte[].class), anyString());

            byte[] page = protocol.readFromPage(LUA_PAGE, 0, TARGET_BLOCKING_FACTOR + 1);
            assertEquals(List.of(0, TARGET_BLOCKING_FACTOR, TARGET_BLOCKING_FACTOR), offsets);
            assertEquals(1, page[0]);
            assertEquals(3, page[TARGET_BLOCKING_FACTOR]);
        }
    }

    @Test
    public void luaResetRetriesBusyButDoesNotReplayAnUnacknowledgedCommand() {
        try (TestStream stream = new TestStream()) {
            BinaryProtocol protocol = createProtocol(stream);
            byte[] reset = Integration.CMD_LUA_RESET.getBytes(StandardCharsets.US_ASCII);
            doReturn(new byte[]{(byte) Integration.TS_RESPONSE_OVERRUN}, new byte[]{0}, null)
                .when(protocol).executeCommand(eq(Integration.TS_EXECUTE), eq(reset), anyString());

            assertTrue(protocol.executeTextCommandOnLinkThread(Integration.CMD_LUA_RESET));
            assertFalse(protocol.executeTextCommandOnLinkThread(Integration.CMD_LUA_RESET));
            verify(protocol, times(3)).executeCommand(eq(Integration.TS_EXECUTE), eq(reset), anyString());
        }
    }

    @Test
    public void luaResetPersistentBusyStopsAtIoTimeout() {
        try (TestStream stream = new TestStream()) {
            java.util.concurrent.atomic.AtomicLong clock = new java.util.concurrent.atomic.AtomicLong();
            BinaryProtocol protocol = spy(new BinaryProtocol(new LinkManager(), stream, null, clock::get));
            doAnswer(invocation -> {
                clock.addAndGet(Timeouts.BINARY_IO_TIMEOUT);
                return new byte[]{(byte) Integration.TS_RESPONSE_OVERRUN};
            }).when(protocol).executeCommand(eq(Integration.TS_EXECUTE), any(byte[].class), anyString());
            assertFalse(protocol.executeTextCommandOnLinkThread(Integration.CMD_LUA_RESET));
            verify(protocol).executeCommand(eq(Integration.TS_EXECUTE), any(byte[].class), anyString());
        }
    }

    @Test
    public void luaResetInvalidReplyIsNotRetried() {
        try (TestStream stream = new TestStream()) {
            BinaryProtocol protocol = createProtocol(stream);
            doReturn(new byte[]{(byte) Integration.TS_RESPONSE_OUT_OF_RANGE})
                    .when(protocol).executeCommand(eq(Integration.TS_EXECUTE), any(byte[].class), anyString());
            assertFalse(protocol.executeTextCommandOnLinkThread(Integration.CMD_LUA_RESET));
            verify(protocol).executeCommand(eq(Integration.TS_EXECUTE), any(byte[].class), anyString());
        }
    }

    @Test
    public void test() {
        byte[] packet = BinaryProtocol.smartPacketPrefix2(0, 2000, 1000, false, java.nio.ByteOrder.LITTLE_ENDIAN);
        byte[] fullRequest = BinaryProtocol.getFullRequest((byte) Integration.TS_READ_COMMAND, packet);
        assertArrayEquals(new byte[]{
                'R',
                0, 0, // page
                (byte) 0xD0, 0x07, // offset 2000
                (byte) 0xE8, 0x03 // size 1000
        }, fullRequest);
    }

    @Test
    public void testSinglePage() {
        byte[] packet = BinaryProtocol.smartPacketPrefix2(0, 2000, 1000, true, java.nio.ByteOrder.LITTLE_ENDIAN);
        byte[] fullRequest = BinaryProtocol.getFullRequest((byte) Integration.TS_READ_COMMAND, packet);
        assertArrayEquals(new byte[]{
                'R',
                (byte) 0xD0, 0x07, // offset 2000
                (byte) 0xE8, 0x03 // size 1000
        }, fullRequest);
    }

    @Test
    public void testCrcCheck() {
        byte[] packet = BinaryProtocol.smartPacketPrefix2(0, 0, 21000, false, java.nio.ByteOrder.LITTLE_ENDIAN);
        byte[] fullRequest = BinaryProtocol.getFullRequest((byte) Integration.TS_CRC_CHECK_COMMAND, packet);
        assertArrayEquals(new byte[]{
                'k',
                0, 0, // page
                0, 0, // offset
                (byte) 0x08, 0x52 // size 21000
        }, fullRequest);
    }

    @Test
    public void testBurnCommand() {
        byte[] fullRequest = BinaryProtocol.getFullRequest((byte) Integration.TS_BURN_COMMAND, new byte[]{0, 0});
        assertArrayEquals(new byte[]{
                'B',
                0, 0,
        }, fullRequest);
    }

    @Test
    public void ecuIniFallbackSuccessKeepsConnectionIdentityAndNeverRequestsPicker() throws Exception {
        String signature = "unparseable-test-signature";
        String port = "COM_INI_SUCCESS";
        byte[] fsImage = readResource("test_uaefi_fs.bin");
        List<String> events = new ArrayList<>();
        RecordingIniProvider provider = new RecordingIniProvider(events, false);
        IniFileProvider previousProvider = BinaryProtocol.iniFileProvider;
        BinaryProtocol.iniFileProvider = provider;
        LinkManager linkManager = new LinkManager().setNeedPullData(false);
        TestStream stream = new TestStream(signature);
        linkManager.start(port, ConnectionStatusLogic.Listener.VOID);
        try {
            BinaryProtocol protocol = spy(new BinaryProtocol(linkManager, stream));
            linkManager.setBinaryProtocolForTests(protocol);
            stubFsImageResponses(protocol, fsImage, events, false);
            IniFileModel ini = mock(IniFileModel.class);
            IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
            doReturn(meta).when(ini).getMetaInfo();
            doReturn(16).when(meta).getPageSize(0);
            doReturn("READ").when(meta).getPageReadCommand(0);
            provider.ini = ini;
            doReturn(true).when(protocol).readImage(
                any(BinaryProtocol.Arguments.class), any(ConfigurationImageMeta.class));

            assertNull(protocol.connectAndReadConfiguration(new BinaryProtocol.Arguments(false), null));

            assertEquals(2, provider.lookups.size(), "the ECU INI is resolved through the same provider");
            assertSame(provider.lookups.get(0).connectionCurrent, provider.lookups.get(1).connectionCurrent);
            assertEquals(signature, provider.lookups.get(0).signature);
            assertEquals(port, provider.lookups.get(0).port);
            assertEquals(protocol.getConnectionGeneration(), provider.lookups.get(0).generation);
            assertEquals(provider.lookups.get(0).signature, provider.lookups.get(1).signature);
            assertEquals(provider.lookups.get(0).port, provider.lookups.get(1).port);
            assertEquals(provider.lookups.get(0).generation, provider.lookups.get(1).generation);
            assertFalse(provider.pickerRequested);
            assertTrue(events.indexOf("ECU_IMAGE_SIZE") < events.indexOf("ECU_IMAGE_DOWNLOAD"));
            assertTrue(events.indexOf("ECU_IMAGE_DOWNLOAD") < events.indexOf("ECU_IMAGE_VERIFY"));
            assertTrue(events.indexOf("ECU_IMAGE_VERIFY") < events.indexOf("ECU_INI_EXTRACTION"));
            assertTrue(events.indexOf("ECU_INI_EXTRACTION") < events.indexOf("ECU_INI_LOADING"));
            assertEquals(1, Collections.frequency(events, "COMPLETE"),
                "the ECU fallback must not emit an early terminal event");
            assertEquals("COMPLETE", events.get(events.size() - 1),
                "the terminal progress event follows extraction and provider validation");
        } finally {
            BinaryProtocol.iniFileProvider = previousProvider;
            linkManager.COMMUNICATION_EXECUTOR.shutdownNow();
            stream.close();
        }
    }

    @Test
    public void failedEcuIniPullRequestsPickerOnlyAfterFilesystemQueryFails() throws Exception {
        String signature = "unparseable-test-signature";
        String port = "COM_INI_FAILURE";
        List<String> events = new ArrayList<>();
        RecordingIniProvider provider = new RecordingIniProvider(events, false);
        IniFileProvider previousProvider = BinaryProtocol.iniFileProvider;
        BinaryProtocol.iniFileProvider = provider;
        LinkManager linkManager = new LinkManager().setNeedPullData(false);
        TestStream stream = new TestStream(signature);
        linkManager.start(port, ConnectionStatusLogic.Listener.VOID);
        try {
            BinaryProtocol protocol = spy(new BinaryProtocol(linkManager, stream));
            linkManager.setBinaryProtocolForTests(protocol);
            stubFsImageResponses(protocol, new byte[0], events, true);

            assertEquals("Failed to located .ini",
                protocol.connectAndReadConfiguration(new BinaryProtocol.Arguments(false), null));

            assertTrue(events.indexOf("ECU_IMAGE_SIZE_COMMAND") >= 0,
                "the ECU filesystem query must be attempted");
            assertTrue(events.indexOf("ECU_IMAGE_SIZE_COMMAND") < events.indexOf("COMPLETE"));
            assertTrue(events.indexOf("COMPLETE") < events.indexOf("manual-picker"));
            assertTrue(provider.pickerRequested);
            assertEquals(signature, provider.pickerSignature);
            assertEquals(port, provider.pickerPort);
            assertEquals(protocol.getConnectionGeneration(), provider.pickerGeneration);
            assertEquals(1, provider.lookups.size());
        } finally {
            BinaryProtocol.iniFileProvider = previousProvider;
            linkManager.COMMUNICATION_EXECUTOR.shutdownNow();
            stream.close();
        }
    }

    @Test
    public void staleConnectionDoesNotAttemptEcuIniPullOrRequestPicker() throws Exception {
        String signature = "unparseable-test-signature";
        String port = "COM_INI_STALE";
        List<String> events = new ArrayList<>();
        RecordingIniProvider provider = new RecordingIniProvider(events, true);
        IniFileProvider previousProvider = BinaryProtocol.iniFileProvider;
        BinaryProtocol.iniFileProvider = provider;
        LinkManager linkManager = new LinkManager().setNeedPullData(false);
        TestStream stream = new TestStream(signature);
        provider.cancelConnection = stream::close;
        linkManager.start(port, ConnectionStatusLogic.Listener.VOID);
        try {
            BinaryProtocol protocol = spy(new BinaryProtocol(linkManager, stream));
            linkManager.setBinaryProtocolForTests(protocol);
            stubFsImageResponses(protocol, new byte[0], events, true);

            assertTrue(protocol.connectAndReadConfiguration(new BinaryProtocol.Arguments(false), null)
                .contains("cancelled"));

            assertFalse(events.contains("ECU_IMAGE_SIZE_COMMAND"));
            assertFalse(events.contains("manual-picker"));
            assertFalse(provider.pickerRequested);
            assertEquals(1, provider.lookups.size());
        } finally {
            BinaryProtocol.iniFileProvider = previousProvider;
            linkManager.COMMUNICATION_EXECUTOR.shutdownNow();
            stream.close();
        }
    }

    @Test
    public void testChunkWrite() {
        int offset = 123;
        byte[] content = new byte[]{0x11, 0x22};
        byte[] header = BinaryProtocol.smartPacketPrefix2(0, offset, content.length, false, java.nio.ByteOrder.LITTLE_ENDIAN);
        byte[] packet = new byte[header.length + content.length];
        System.arraycopy(header, 0, packet, 0, header.length);
        System.arraycopy(content, 0, packet, header.length, content.length);

        byte[] fullRequest = BinaryProtocol.getFullRequest((byte) Integration.TS_CHUNK_WRITE_COMMAND, packet);
        assertArrayEquals(new byte[]{
                'C',
                0, 0, // page
                0x7B, 0, // offset 123
                0x02, 0, // size 2
                0x11, 0x22 // content
        }, fullRequest);
    }

    @Test
    public void leasedBinaryDispatchAllowsOnlyExplicitReadOnlyOpcodeSet() throws Exception {
        LinkManager linkManager = new LinkManager();
        TestStream stream = new TestStream();
        BinaryProtocol protocol = new BinaryProtocol(linkManager, stream);
        linkManager.setBinaryProtocolForTests(protocol);
        try (OwnerMutationGate.Lease ignored =
                 linkManager.acquireOwnerMutationLease(protocol.getConnectionGeneration(), 1, TimeUnit.SECONDS)) {
            assertTrue(BinaryProtocol.isReadOnlyOpcode(Integration.TS_READ_COMMAND));
            assertFalse(BinaryProtocol.isReadOnlyOpcode(Integration.TS_IO_TEST_COMMAND));
            try {
                linkManager.submit(() -> protocol.executeCommand(
                    Integration.TS_IO_TEST_COMMAND, new byte[0], "io test")).get(1, TimeUnit.SECONDS);
                throw new AssertionError("side-effecting opcode unexpectedly passed the lease gate");
            } catch (ExecutionException e) {
                assertTrue(e.getCause() instanceof OwnerMutationGate.MutationBlockedException);
            }
            assertEquals(0, stream.getBytesOut());
        } finally {
            linkManager.COMMUNICATION_EXECUTOR.shutdownNow();
            stream.close();
        }
    }

    @Test
    public void blockedTextDispatchPreservesLeaseRejection() throws Exception {
        LinkManager linkManager = new LinkManager();
        try (TestStream stream = new TestStream()) {
            BinaryProtocol protocol = new BinaryProtocol(linkManager, stream);
            linkManager.setBinaryProtocolForTests(protocol);
            try (OwnerMutationGate.Lease ignored =
                     linkManager.acquireOwnerMutationLease(protocol.getConnectionGeneration(), 1, TimeUnit.SECONDS)) {
                assertThrows(OwnerMutationGate.MutationBlockedException.class,
                    () -> protocol.doSend("set example 1", false));
                assertEquals(0, stream.getBytesOut());
            }
        } finally {
            linkManager.COMMUNICATION_EXECUTOR.shutdownNow();
        }
    }

    @Test
    public void operatorLinkDeniesTuneWritesBeforeGrantAndAlwaysDeniesTextCommands() throws Exception {
        LinkManager linkManager = new LinkManager();
        java.util.concurrent.atomic.AtomicBoolean allowed = new java.util.concurrent.atomic.AtomicBoolean();
        linkManager.setRemoteSupportOperator(23456, allowed::get);
        try (TestStream stream = new TestStream()) {
            BinaryProtocol protocol = new BinaryProtocol(linkManager, stream);
            linkManager.setBinaryProtocolForTests(protocol);
            ExecutionException writeFailure = assertThrows(ExecutionException.class,
                () -> linkManager.submit(() -> protocol.executeCommand(
                    Integration.TS_CHUNK_WRITE_COMMAND, new byte[0], "remote write")).get(1, TimeUnit.SECONDS));
            assertTrue(writeFailure.getCause() instanceof OwnerMutationGate.MutationBlockedException);
            allowed.set(true);
            assertFalse(linkManager.getCommandQueue().write("reboot"));
            assertThrows(OwnerMutationGate.MutationBlockedException.class, () -> protocol.doSend("reboot", false));
            assertEquals(0, stream.getBytesOut());
        } finally {
            linkManager.COMMUNICATION_EXECUTOR.shutdownNow();
        }
    }

    @Test
    public void remoteOperatorCannotFollowLocalPortsOrReconnectAfterDetach() throws Exception {
        LinkManager link = new LinkManager().setNotifyGlobalStatusOnClose(false);
        link.setRemoteSupportOperator(23456, () -> true);
        try {
            assertThrows(IllegalStateException.class,
                () -> link.start("/dev/local-ecu", ConnectionStatusLogic.Listener.VOID));
            link.reconnect("/dev/local-ecu");
            assertNull(link.getLastTriedPort());

            java.util.concurrent.CountDownLatch detached = new java.util.concurrent.CountDownLatch(1);
            link.submit(() -> {
                try {
                    detached.await(1, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            java.util.concurrent.Future<?> reconnect = link.submit(() -> link.reconnect("/dev/local-ecu"));
            link.disconnect();
            detached.countDown();
            reconnect.get(1, TimeUnit.SECONDS);
            assertNull(link.getLastTriedPort());
            assertTrue(link.isDisconnectedByUser());
            assertThrows(IllegalStateException.class,
                () -> link.start("127.0.0.1:23456", ConnectionStatusLogic.Listener.VOID));
        } finally {
            link.COMMUNICATION_EXECUTOR.shutdownNow();
        }
    }

    @Test
    public void issue10134PageReadHonorsTargetBlockingFactor() {
        TestStream stream = new TestStream();
        BinaryProtocol protocol = createProtocol(stream);
        List<byte[]> requests = new ArrayList<>();
        doAnswer(invocation -> {
            byte[] request = invocation.getArgument(1);
            requests.add(request.clone());
            return new byte[unsignedShort(request, 4) + 1];
        }).when(protocol).executeCommand(eq(Integration.TS_READ_COMMAND), any(byte[].class), anyString());

        try {
            assertNotNull(protocol.readFromPage(LUA_PAGE, 0, LUA_PAGE_SIZE));
            assertIssue10134TargetSafeChunks(requests);
        } finally {
            stream.close();
        }
    }

    @Test
    public void issue10134PageWriteHonorsTargetBlockingFactor() {
        TestStream stream = new TestStream();
        BinaryProtocol protocol = createProtocol(stream);
        List<byte[]> requests = new ArrayList<>();
        doAnswer(invocation -> {
            requests.add(((byte[]) invocation.getArgument(1)).clone());
            return new byte[]{Integration.TS_RESPONSE_OK};
        }).when(protocol).executeCommand(eq(Integration.TS_CHUNK_WRITE_COMMAND), any(byte[].class), anyString());

        try {
            protocol.writeInBlocks(new byte[LUA_PAGE_SIZE], 0, 0, LUA_PAGE_SIZE, LUA_PAGE);
            assertIssue10134TargetSafeChunks(requests);
        } finally {
            stream.close();
        }
    }

    @Test
    public void secondaryBurnMustNotConsumePendingMainPageBurn() {
        TestStream stream = new TestStream();
        BinaryProtocol protocol = createProtocol(stream);
        List<Integer> burnedPages = new ArrayList<>();
        doAnswer(invocation -> {
            char command = invocation.getArgument(0);
            if (command == Integration.TS_BURN_COMMAND) {
                byte[] packet = invocation.getArgument(1);
                burnedPages.add(packet == null ? 0 : unsignedShort(packet, 0));
                return new byte[]{Integration.TS_RESPONSE_BURN_OK};
            }
            return new byte[]{Integration.TS_RESPONSE_OK};
        }).when(protocol).executeCommand(anyChar(), any(), anyString());

        try {
            protocol.writeInBlocks(new byte[]{1}, 0, 0, 1, LUA_PAGE);
            protocol.burn();
            assertTrue(burnedPages.isEmpty(), "Secondary writes must not create a main-page burn request");

            protocol.writeInBlocks(new byte[]{1}, 0, 0, 1, 0);
            assertTrue(protocol.burnPage(LUA_PAGE));
            protocol.burn();

            assertEquals(java.util.Arrays.asList(LUA_PAGE, 0), burnedPages,
                "A secondary burn must leave the pending main-page burn intact");
        } finally {
            stream.close();
        }
    }

    @Test
    public void burnWaitsForPersistenceCompletion() {
        try (TestStream stream = new TestStream()) {
            BinaryProtocol protocol = createProtocol(stream);
            IniFileModel ini = mock(IniFileModel.class);
            IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
            doReturn(meta).when(ini).getMetaInfo();
            doReturn(1).when(meta).getnPages();
            doReturn(4).when(meta).getPageSize(0);
            protocol.setIniFileForUnitTest(ini);
            protocol.setConfigurationImage(new com.opensr5.ConfigurationImage(4, ByteOrder.LITTLE_ENDIAN));
            List<Character> commands = new ArrayList<>();
            long[] request = {0};
            int[] polls = {0};
            doAnswer(invocation -> {
                char command = invocation.getArgument(0);
                commands.add(command);
                ByteBuffer payload = ByteBuffer.wrap(invocation.getArgument(1)).order(ByteOrder.BIG_ENDIAN);
                if (command == TrackedSaveClient.BEGIN) {
                    request[0] = payload.getLong(8);
                } else if (request[0] != 0) {
                    polls[0]++;
                }
                return TrackedSaveClientTest.reply(123, request[0], request[0] == 0 ? 0 : 1, 0,
                    TrackedSaveClient.crc(new byte[4]), request[0] == 0 ? 0
                        : polls[0] < 2 ? TrackedSaveClient.QUEUED : TrackedSaveClient.SAVED, 0, false);
            }).when(protocol).executeCommand(anyChar(), any(), anyString());

            assertTrue(protocol.burnPage(0));
            assertEquals(java.util.Arrays.asList(TrackedSaveClient.STATUS, TrackedSaveClient.BEGIN,
                TrackedSaveClient.STATUS, TrackedSaveClient.STATUS), commands);
            assertEquals(2, polls[0], "An acceptance ACK must not be reported as persistence completion");
        }
    }

    @Test
    public void issue10170EmptyDemandStillReadsTheWholeBlock() throws ReflectiveOperationException {
        TestStream stream = new TestStream();
        BinaryProtocol protocol = createProtocol(stream);
        IniFileModel iniFile = IniFileModelMocks.empty();
        IniFileMetaInfo metaInfo = mock(IniFileMetaInfo.class);
        doReturn(TARGET_BLOCKING_FACTOR).when(iniFile).getBlockingFactor();
        doReturn(metaInfo).when(iniFile).getMetaInfo();
        doReturn(2500).when(metaInfo).getOchBlockSize();
        doReturn(iniFile).when(protocol).getIniFile();
        setIniFile(protocol, iniFile);

        List<byte[]> requests = new ArrayList<>();
        doAnswer(invocation -> {
            byte[] request = invocation.getArgument(1);
            requests.add(request.clone());
            return new byte[unsignedShort(request, 2) + 1];
        }).when(protocol).executeCommand(eq(Integration.TS_OUTPUT_COMMAND), any(byte[].class), anyString());

        try {
            // Empty demand is deliberately conservative because there is no explicitly
            // classified consumer proving that a partial frame is sufficient.
            assertTrue(protocol.requestOutputChannels());
            assertEquals(3, requests.size());
            assertOutputRequest(requests.get(0), 0, 1024);
            assertOutputRequest(requests.get(1), 1024, 1024);
            assertOutputRequest(requests.get(2), 2048, 452);
        } finally {
            stream.close();
        }
    }

    @Test
    public void issue10170OutputPollingReadsOnlyDemandedRanges() throws ReflectiveOperationException {
        TestStream stream = new TestStream();
        BinaryProtocol protocol = createProtocol(stream);
        IniFileModel iniFile = IniFileModelMocks.empty();
        IniFileMetaInfo metaInfo = mock(IniFileMetaInfo.class);
        IniField rpm = mock(IniField.class);
        doReturn(TARGET_BLOCKING_FACTOR).when(iniFile).getBlockingFactor();
        doReturn(metaInfo).when(iniFile).getMetaInfo();
        doReturn(3000).when(metaInfo).getOchBlockSize();
        doReturn("rpm").when(rpm).getName();
        doReturn(100).when(rpm).getOffset();
        doReturn(2500).when(rpm).getSize();
        doReturn(Collections.singletonMap("rpm", rpm)).when(iniFile).getAllOutputChannels();
        doReturn(iniFile).when(protocol).getIniFile();
        setIniFile(protocol, iniFile);

        List<byte[]> requests = new ArrayList<>();
        doAnswer(invocation -> {
            byte[] request = invocation.getArgument(1);
            requests.add(request.clone());
            return new byte[unsignedShort(request, 2) + 1];
        }).when(protocol).executeCommand(eq(Integration.TS_OUTPUT_COMMAND), any(byte[].class), anyString());

        try {
            assertTrue(protocol.requestOutputChannels(
                OutputChannelDemand.selective(Collections.singleton("RPM"), 17)));
            assertEquals(3, requests.size());
            assertOutputRequest(requests.get(0), 100, 1024);
            assertOutputRequest(requests.get(1), 1124, 1024);
            assertOutputRequest(requests.get(2), 2148, 452);

            OutputChannelSnapshot snapshot = SensorCentral.getInstance().getCurrentSnapshot();
            assertNotNull(snapshot);
            assertFalse(snapshot.isFull());
            assertEquals(17, snapshot.getGeneration());
            assertEquals(Collections.singleton("rpm"), snapshot.getRequestedChannels());
            assertTrue(snapshot.isRangeValid(100, 2500));
            assertFalse(snapshot.isRangeValid(0, 1));
            assertNull(protocol.getBinaryProtocolState().getCurrentOutputs());
        } finally {
            stream.close();
        }
    }

    @Test
    void remotePollingUsesFewerRoundTripsForScatteredChannels() {
        try (LinkManager link = new LinkManager(); TestStream stream = new TestStream()) {
            link.setRemoteSupportOperator(1, () -> false);
            IniFileModel ini = IniFileModelMocks.empty();
            IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
            doReturn(TARGET_BLOCKING_FACTOR).when(ini).getBlockingFactor();
            doReturn(meta).when(ini).getMetaInfo();
            doReturn(1800).when(meta).getOchBlockSize();
            doReturn(Map.of("a", outputField(4), "b", outputField(300), "c", outputField(1400)))
                .when(ini).getAllOutputChannels();
            BinaryProtocol protocol = spy(new BinaryProtocol(link, stream));
            protocol.setIniFileForUnitTest(ini);
            List<byte[]> requests = new ArrayList<>();
            doAnswer(invocation -> {
                byte[] request = invocation.getArgument(1);
                requests.add(request.clone());
                return new byte[unsignedShort(request, 2) + 1];
            }).when(protocol).executeCommand(eq(Integration.TS_OUTPUT_COMMAND), any(byte[].class), anyString());

            assertTrue(protocol.requestOutputChannels(OutputChannelDemand.selective(Set.of("a", "b", "c"), 19)));
            assertEquals(2, requests.size());
            assertOutputRequest(requests.get(0), 0, 1024);
            assertOutputRequest(requests.get(1), 1024, 776);
            OutputChannelSnapshot snapshot = SensorCentral.getInstance().getCurrentSnapshot();
            assertTrue(snapshot.isFull());
            assertEquals(19, snapshot.getGeneration());

            requests.clear();
            assertTrue(protocol.requestOutputChannels(OutputChannelDemand.selective(Set.of("a"), 20)));
            assertEquals(1, requests.size());
            assertOutputRequest(requests.get(0), 4, 2);
        }
    }

    private static IniField outputField(int offset) {
        IniField field = mock(IniField.class);
        doReturn(offset).when(field).getOffset();
        doReturn(2).when(field).getSize();
        return field;
    }

    @Test
    void remoteTextPollingGivesTelemetryPriorityUntilTheTextViewOpens() {
        try (LinkManager link = new LinkManager(); TestStream stream = new TestStream()) {
            BinaryProtocol protocol = spy(new BinaryProtocol(link, stream));
            DataListener listener = mock(DataListener.class);
            doReturn("message").when(protocol).requestPendingTextMessages();
            long activePeriod = TimeUnit.MILLISECONDS.toNanos(Timeouts.TEXT_PULL_PERIOD);
            long backgroundPeriod = TimeUnit.MILLISECONDS.toNanos(Timeouts.REMOTE_BACKGROUND_TEXT_PULL_PERIOD);
            long start = System.nanoTime();

            // Local Consoles keep their normal cadence regardless of which tab is active.
            protocol.pollPendingText(listener, start);
            protocol.pollPendingText(listener, start + activePeriod);
            verify(protocol, times(2)).requestPendingTextMessages();

            link.setRemoteSupportOperator(1, () -> false);
            long backgroundStart = start + activePeriod + backgroundPeriod;
            protocol.pollPendingText(listener, backgroundStart);
            protocol.pollPendingText(listener, backgroundStart + activePeriod - 1);
            verify(protocol, times(3)).requestPendingTextMessages();

            link.setRemoteTextViewActive(true);
            protocol.pollPendingText(listener, backgroundStart + activePeriod);
            verify(protocol, times(4)).requestPendingTextMessages();

            link.setRemoteTextViewActive(false);
            long last = backgroundStart + activePeriod;
            protocol.pollPendingText(listener, last + backgroundPeriod - 1);
            verify(protocol, times(4)).requestPendingTextMessages();
            protocol.pollPendingText(listener, last + backgroundPeriod);
            verify(protocol, times(5)).requestPendingTextMessages();
            verify(listener, times(5)).onDataArrived("message\r\n".getBytes());
        }
    }

    @Test
    void supportedRemotePollingPacksOnlyRequestedRangesIntoOneCommand() {
        try (LinkManager link = new LinkManager(); TestStream stream = new TestStream()) {
            link.setRemoteSupportOperator(1, () -> false, () -> true);
            IniFileModel ini = IniFileModelMocks.empty();
            IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
            doReturn(TARGET_BLOCKING_FACTOR).when(ini).getBlockingFactor();
            doReturn(meta).when(ini).getMetaInfo();
            doReturn(1800).when(meta).getOchBlockSize();
            doReturn(Map.of("a", outputField(4), "b", outputField(300), "c", outputField(1400)))
                .when(ini).getAllOutputChannels();
            BinaryProtocol protocol = spy(new BinaryProtocol(link, stream));
            protocol.setIniFileForUnitTest(ini);
            List<byte[]> requests = new ArrayList<>();
            doAnswer(invocation -> {
                assertEquals(RemoteSupportOutputBatch.COMMAND, invocation.<Character>getArgument(0).charValue());
                requests.add(invocation.getArgument(1));
                return new byte[]{0, 1, 2, 3, 4, 5, 6};
            }).when(protocol).executeCommand(eq(RemoteSupportOutputBatch.COMMAND), any(byte[].class),
                anyString(), anyInt());

            assertTrue(protocol.requestOutputChannels(OutputChannelDemand.selective(Set.of("a", "b", "c"), 21)));
            assertEquals(1, requests.size());
            assertArrayEquals(new byte[]{0, 4, 0, 2, 1, 44, 0, 2, 5, 120, 0, 2}, requests.get(0));
            OutputChannelSnapshot snapshot = SensorCentral.getInstance().getCurrentSnapshot();
            assertFalse(snapshot.isFull());
            assertEquals(21, snapshot.getGeneration());
            assertEquals(Set.of("a", "b", "c"), snapshot.getRequestedChannels());
            assertEquals(1, snapshot.getResponse()[5]);
            assertEquals(3, snapshot.getResponse()[301]);
            assertEquals(5, snapshot.getResponse()[1401]);
            assertFalse(snapshot.isRangeValid(6, 1));

            doReturn(new byte[]{(byte) Integration.TS_RESPONSE_UNDERRUN}).when(protocol).executeCommand(
                eq(RemoteSupportOutputBatch.COMMAND), any(byte[].class), anyString(), anyInt());
            assertFalse(protocol.requestOutputChannels(OutputChannelDemand.selective(Set.of("a"), 22)));
            assertSame(snapshot, SensorCentral.getInstance().getCurrentSnapshot());

            doReturn(new byte[]{0, 7, 8}).when(protocol).executeCommand(eq(Integration.TS_OUTPUT_COMMAND),
                any(byte[].class), anyString());
            assertTrue(protocol.requestOutputChannels(OutputChannelDemand.selective(Set.of("a"), 22)));
            assertEquals(7, SensorCentral.getInstance().getCurrentSnapshot().getResponse()[5]);
        }
    }

    @Test
    void scheduledTextUsesOneRemoteExchangeOnlyWhenNegotiated() {
        for (boolean combined : new boolean[]{false, true}) {
            try (LinkManager link = new LinkManager(); TestStream stream = new TestStream()) {
                link.setRemoteSupportOperator(1, () -> false, () -> true, () -> combined);
                BinaryProtocol protocol = twoByteOutputProtocol(link, stream);
                doReturn(new byte[]{0, 5, 6, 0, 'o', 'k'}).when(protocol).executeCommand(
                    eq(RemoteSupportOutputBatch.TEXT_COMMAND), any(byte[].class), anyString(), anyInt());
                doReturn(new byte[]{0, 5, 6}).when(protocol).executeCommand(
                    eq(RemoteSupportOutputBatch.COMMAND), any(byte[].class), anyString(), anyInt());
                doReturn("ok").when(protocol).requestPendingTextMessages();
                DataListener listener = mock(DataListener.class);
                protocol.pollOutputsAndText(listener);
                assertTrue(protocol.isGoodOutputChannels);
                assertArrayEquals(new byte[]{0, 5, 6}, SensorCentral.getInstance().getCurrentSnapshot().getResponse());
                verify(listener).onDataArrived("ok\r\n".getBytes());
                verify(protocol, times(combined ? 0 : 1)).requestPendingTextMessages();

                link.setNeedPullText(false);
                protocol.pollOutputsAndText(listener);
                verify(protocol, times(combined ? 1 : 0)).executeCommand(
                    eq(RemoteSupportOutputBatch.TEXT_COMMAND), any(byte[].class), anyString(), anyInt());
                verify(protocol, times(combined ? 1 : 2)).executeCommand(
                    eq(RemoteSupportOutputBatch.COMMAND), any(byte[].class), anyString(), anyInt());
            }
        }
    }

    @Test
    void badCombinedReplyDoesNotPublishPartialDataOrRepeatTheTextRead() {
        try (LinkManager link = new LinkManager(); TestStream stream = new TestStream()) {
            link.setRemoteSupportOperator(1, () -> false, () -> true, () -> true);
            BinaryProtocol protocol = twoByteOutputProtocol(link, stream);
            doReturn(new byte[]{0, 5, 6, (byte) 0xff, 'x'}).when(protocol).executeCommand(
                eq(RemoteSupportOutputBatch.TEXT_COMMAND), any(byte[].class), anyString(), anyInt());
            doReturn(new byte[]{0, 5, 6}).when(protocol).executeCommand(
                eq(RemoteSupportOutputBatch.COMMAND), any(byte[].class), anyString(), anyInt());
            DataListener listener = mock(DataListener.class);
            OutputChannelSnapshot previous = SensorCentral.getInstance().getCurrentSnapshot();
            protocol.pollOutputsAndText(listener);
            assertFalse(protocol.isGoodOutputChannels);
            assertSame(previous, SensorCentral.getInstance().getCurrentSnapshot());
            verify(protocol, times(0)).requestPendingTextMessages();
            verify(listener, times(0)).onDataArrived(any(byte[].class));
            link.setNeedPullText(false);
            protocol.pollOutputsAndText(listener);
            assertTrue(protocol.isGoodOutputChannels);
            verify(protocol).executeCommand(eq(RemoteSupportOutputBatch.COMMAND), any(byte[].class), anyString(), anyInt());
        }
    }

    @Test
    void oversizedDrainedTextIsDeliveredOnceAndOutputsAreFetchedSeparately() {
        try (LinkManager link = new LinkManager(); TestStream stream = new TestStream()) {
            link.setRemoteSupportOperator(1, () -> false, () -> true, () -> true);
            BinaryProtocol protocol = twoByteOutputProtocol(link, stream);
            byte[] text = new byte[RemoteSupportOutputBatch.MAX_REPLY_BYTES];
            java.util.Arrays.fill(text, 1, text.length, (byte) 'x');
            byte[] reply = RemoteSupportOutputBatch.appendText(new byte[]{0, 5, 6}, text);
            assertEquals(text.length, reply.length);
            assertEquals(RemoteSupportOutputBatch.TEXT_ONLY, reply[0]);
            doReturn(reply).when(protocol).executeCommand(
                eq(RemoteSupportOutputBatch.TEXT_COMMAND), any(byte[].class), anyString(), anyInt());
            doReturn(new byte[]{0, 5, 6}).when(protocol).executeCommand(
                eq(RemoteSupportOutputBatch.COMMAND), any(byte[].class), anyString(), anyInt());
            DataListener listener = mock(DataListener.class);
            protocol.pollOutputsAndText(listener);
            verify(listener).onDataArrived((new String(text, 1, text.length - 1) + "\r\n").getBytes());
            verify(protocol, times(0)).requestPendingTextMessages();
            assertTrue(protocol.isGoodOutputChannels);
        }
    }

    private static BinaryProtocol twoByteOutputProtocol(LinkManager link, TestStream stream) {
        IniFileModel ini = IniFileModelMocks.empty();
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        doReturn(meta).when(ini).getMetaInfo();
        doReturn(2).when(meta).getOchBlockSize();
        doReturn(TARGET_BLOCKING_FACTOR).when(ini).getBlockingFactor();
        BinaryProtocol protocol = spy(new BinaryProtocol(link, stream));
        protocol.setIniFileForUnitTest(ini);
        return protocol;
    }

    @Test
    void ownerSharesThreeBlockReadsWithItsLocalPollAndSendsOnlySubscribedBytes() throws Exception {
        try (LinkManager owner = new LinkManager(); TestStream stream = new TestStream()) {
            owner.setNeedPullText(false).setCompositeLogicEnabled(false);
            BinaryProtocol protocol = twoByteOutputProtocol(owner, stream);
            IniFileModel ini = protocol.getIniFile();
            IniFileMetaInfo meta = ini.getMetaInfo();
            doReturn(2248).when(meta).getOchBlockSize();
            doReturn(true).when(ini).isLittleEndian();
            List<byte[]> reads = new ArrayList<>();
            doAnswer(invocation -> {
                byte[] request = invocation.getArgument(1);
                reads.add(request);
                int start = unsignedShort(request, 0);
                int size = unsignedShort(request, 2);
                byte[] response = new byte[size + 1];
                for (int i = 0; i < size; i++) {
                    response[i + 1] = (byte) (start + i);
                }
                return response;
            }).when(protocol).executeCommand(eq(Integration.TS_OUTPUT_COMMAND), any(byte[].class), anyString());
            List<byte[]> sent = new ArrayList<>();
            // Deliberately sparse: a local full view and a remote three-range view share the physical reads.
            byte[] ranges = {0, 1, 0, 2, 4, 1, 0, 2, 8, 1, 0, 2};
            AutoCloseable previous = protocol.subscribeRemoteOutputs(ranges, (time, bytes) -> {});
            AutoCloseable current = protocol.subscribeRemoteOutputs(ranges, (time, bytes) -> sent.add(bytes));
            previous.close();
            assertTrue(protocol.pollRemoteStreamIfDue());
            assertEquals(3, reads.size());
            assertOutputRequest(reads.get(0), 0, 1024);
            assertOutputRequest(reads.get(1), 1024, 1024);
            assertOutputRequest(reads.get(2), 2048, 200);
            assertArrayEquals(new byte[]{1, 2, 1, 2, 1, 2}, sent.get(0));
            protocol.pollOutputsAndText(mock(DataListener.class));
            assertEquals(3, reads.size(), "regular owner polling must reuse the acquisition");
            assertTrue(SensorCentral.getInstance().getCurrentSnapshot().getSampledAtMillis() > 0);
            current.close();
            assertFalse(protocol.pollRemoteStreamIfDue());
            assertNull(protocol.subscribeRemoteOutputs(new byte[]{0, 1, 0, 0}, (time, bytes) -> {}));
        }
    }

    @Test
    void ownerReturnsAlreadyDrainedTextAndKeepsOutputsIfTextIsUnavailable() {
        try (LinkManager link = new LinkManager(); TestStream stream = new TestStream()) {
            BinaryProtocol protocol = twoByteOutputProtocol(link, stream);
            byte[] range = {0, 0, 0, 2};
            doReturn(new byte[]{0, 5, 6}).when(protocol).executeCommand(
                eq(Integration.TS_OUTPUT_COMMAND), any(byte[].class), anyString());
            AtomicBoolean active = new AtomicBoolean(true);
            doAnswer(invocation -> {
                active.set(false);
                return new byte[]{0, 'x'};
            }).when(protocol).executeCommand(eq(Integration.TS_GET_TEXT), anyString());
            assertArrayEquals(new byte[]{0, 5, 6, 0, 'x'}, protocol.readRemoteOutputBatch(range, true, active::get));

            doReturn(new byte[]{(byte) Integration.TS_RESPONSE_UNRECOGNIZED_COMMAND}).when(protocol).executeCommand(
                eq(Integration.TS_GET_TEXT), anyString());
            assertArrayEquals(new byte[]{0, 5, 6}, protocol.readRemoteOutputBatch(range, true, () -> true));
        }
    }

    @Test
    void ordinaryOutputPlanCacheUsesIniIdentityAndCompleteDemand() {
        try (LinkManager link = new LinkManager(); TestStream stream = new TestStream()) {
            BinaryProtocol protocol = new BinaryProtocol(link, stream);
            IniFileModel firstIni = IniFileModelMocks.empty();
            IniFileModel secondIni = IniFileModelMocks.empty();
            IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
            doReturn(meta).when(firstIni).getMetaInfo();
            doReturn(meta).when(secondIni).getMetaInfo();
            doReturn(2).when(meta).getOchBlockSize();
            protocol.setIniFileForUnitTest(firstIni);

            OutputChannelDemand a = OutputChannelDemand.selective(Set.of("a"), 7);
            OutputChannelDemand b = OutputChannelDemand.selective(Set.of("b"), 7);
            OutputChannelPollPlan first = protocol.getOutputChannelPollPlanForTests(a);
            assertSame(first, protocol.getOutputChannelPollPlanForTests(a));
            assertNotSame(first, protocol.getOutputChannelPollPlanForTests(b));
            assertNotSame(first, protocol.getOutputChannelPollPlanForTests(OutputChannelDemand.full(7)));
            assertNotSame(first, protocol.getOutputChannelPollPlanForTests(
                OutputChannelDemand.selective(Set.of("a"), 8)), "lease/demand generation changes invalidate the plan");

            protocol.setIniFileForUnitTest(secondIni);
            assertNotSame(first, protocol.getOutputChannelPollPlanForTests(a),
                "a new INI identity represents a new output layout");
        }
    }

    @Test
    void packedOverrunWaitsForCompletionThenStartsNextPollWithoutAnotherTick() throws Exception {
        try (LinkManager link = new LinkManager().setNeedPullData(true); TestStream stream = new TestStream()) {
            BinaryProtocol protocol = spy(new BinaryProtocol(link, stream));
            protocol.setOutputPollPeriodForUnitTest(150);
            CountDownLatch firstStarted = new CountDownLatch(1);
            CountDownLatch releaseFirst = new CountDownLatch(1);
            CountDownLatch secondStarted = new CountDownLatch(1);
            AtomicInteger polls = new AtomicInteger();
            doAnswer(invocation -> {
                if (polls.incrementAndGet() == 1) {
                    protocol.markOutputPollPacked();
                    firstStarted.countDown();
                    releaseFirst.await();
                } else {
                    secondStarted.countDown();
                }
                return null;
            }).when(protocol).pollOutputsAndText(any(DataListener.class));

            Thread scheduler = protocol.startPullThread(mock(DataListener.class));
            try {
                assertTrue(firstStarted.await(2, TimeUnit.SECONDS));
                assertFalse(releaseFirst.await(200, TimeUnit.MILLISECONDS), "the first packed poll stays in flight past its deadline");
                releaseFirst.countDown();
                assertTrue(secondStarted.await(100, TimeUnit.MILLISECONDS),
                    "an overrun is followed immediately after completion, with no extra timer tick");
            } finally {
                stream.close();
                releaseFirst.countDown();
                scheduler.join(2000);
            }
            assertFalse(scheduler.isAlive(), "stream close stops the scheduler");
        }
    }

    @Test
    void packedDeadlineStartsAtExecutorStartRatherThanSubmission() throws Exception {
        try (LinkManager link = new LinkManager().setNeedPullData(true); TestStream stream = new TestStream()) {
            CountDownLatch workerBlocked = new CountDownLatch(1);
            CountDownLatch releaseWorker = new CountDownLatch(1);
            link.submit(() -> {
                workerBlocked.countDown();
                try {
                    releaseWorker.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            assertTrue(workerBlocked.await(2, TimeUnit.SECONDS));

            BinaryProtocol protocol = spy(new BinaryProtocol(link, stream));
            protocol.setOutputPollPeriodForUnitTest(150);
            CountDownLatch firstStarted = new CountDownLatch(1);
            CountDownLatch secondStarted = new CountDownLatch(1);
            AtomicInteger polls = new AtomicInteger();
            doAnswer(invocation -> {
                if (polls.incrementAndGet() == 1) {
                    protocol.markOutputPollPacked();
                    firstStarted.countDown();
                } else {
                    secondStarted.countDown();
                }
                return null;
            }).when(protocol).pollOutputsAndText(any(DataListener.class));

            Thread scheduler = protocol.startPullThread(mock(DataListener.class));
            try {
                long queueDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                while (link.COMMUNICATION_QUEUE.isEmpty() && System.nanoTime() < queueDeadline) {
                    Thread.yield();
                }
                assertFalse(link.COMMUNICATION_QUEUE.isEmpty(), "the poll is queued behind the active worker");
                assertFalse(releaseWorker.await(200, TimeUnit.MILLISECONDS),
                    "the communication executor delays the submitted poll past its nominal interval");
                releaseWorker.countDown();
                assertTrue(firstStarted.await(2, TimeUnit.SECONDS));
                assertFalse(secondStarted.await(50, TimeUnit.MILLISECONDS),
                    "time spent queued does not count against the start-to-start interval");
                assertTrue(secondStarted.await(1, TimeUnit.SECONDS));
            } finally {
                releaseWorker.countDown();
                stream.close();
                scheduler.join(2000);
            }
            assertFalse(scheduler.isAlive());
        }
    }

    @Test
    void queuedEditRunsBeforeTheNextPollAndCloseCancelsPendingWork() throws Exception {
        try (LinkManager link = new LinkManager().setNeedPullData(true); TestStream stream = new TestStream()) {
            CountDownLatch workerBlocked = new CountDownLatch(1);
            CountDownLatch releaseWorker = new CountDownLatch(1);
            CountDownLatch editRan = new CountDownLatch(1);
            link.submit(() -> {
                workerBlocked.countDown();
                try {
                    releaseWorker.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            assertTrue(workerBlocked.await(2, TimeUnit.SECONDS));
            link.submit(editRan::countDown);

            BinaryProtocol protocol = spy(new BinaryProtocol(link, stream));
            protocol.setOutputPollPeriodForUnitTest(10);
            CountDownLatch pollStarted = new CountDownLatch(1);
            CountDownLatch releasePoll = new CountDownLatch(1);
            doAnswer(invocation -> {
                pollStarted.countDown();
                protocol.markOutputPollPacked();
                releasePoll.await();
                return null;
            }).when(protocol).pollOutputsAndText(any(DataListener.class));

            Thread scheduler = protocol.startPullThread(mock(DataListener.class));
            try {
                assertFalse(pollStarted.await(50, TimeUnit.MILLISECONDS),
                    "queued communication work delays output polling");
                releaseWorker.countDown();
                assertTrue(editRan.await(2, TimeUnit.SECONDS));
                assertTrue(pollStarted.await(2, TimeUnit.SECONDS));
            } finally {
                releaseWorker.countDown();
                stream.close();
                scheduler.join(2000);
                releasePoll.countDown();
            }
            assertFalse(scheduler.isAlive(), "closing the stream cancels the scheduler wait");
        }
    }

    @Test
    void remoteBatchLetsTheActiveReadFinishBeforeReportingDeadline() {
        try (LinkManager link = new LinkManager(); TestStream stream = new TestStream()) {
            IniFileModel ini = IniFileModelMocks.empty();
            IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
            doReturn(TARGET_BLOCKING_FACTOR).when(ini).getBlockingFactor();
            doReturn(meta).when(ini).getMetaInfo();
            doReturn(1800).when(meta).getOchBlockSize();
            BinaryProtocol protocol = spy(new BinaryProtocol(link, stream));
            protocol.setIniFileForUnitTest(ini);
            AtomicBoolean batchActive = new AtomicBoolean(true);
            AtomicInteger ecuReads = new AtomicInteger();
            doAnswer(invocation -> {
                ecuReads.incrementAndGet();
                batchActive.set(false);
                return new byte[]{0, 1, 2};
            }).when(protocol).executeCommand(eq(Integration.TS_OUTPUT_COMMAND), any(byte[].class), anyString());

            assertArrayEquals(new byte[]{(byte) Integration.TS_RESPONSE_UNDERRUN},
                protocol.readRemoteOutputBatch(new byte[]{0, 4, 0, 2, 1, 44, 0, 2}, true, batchActive::get));
            assertEquals(1, ecuReads.get());
            verify(protocol, times(0)).executeCommand(eq(Integration.TS_GET_TEXT), anyString());
        }
    }

    @Test
    void closingTcpStreamUnblocksPendingPacketRead() throws Exception {
        ExecutorService reader = Executors.newSingleThreadExecutor();
        InetAddress loopback = InetAddress.getLoopbackAddress();
        try (ServerSocket listener = new ServerSocket(0, 1, loopback);
             Socket peer = new Socket(loopback, listener.getLocalPort());
             TcpIoStream stream = new TcpIoStream("close during packet read", listener.accept())) {
            CountDownLatch reading = new CountDownLatch(1);
            Future<byte[]> response = reader.submit(() -> {
                reading.countDown();
                return stream.getDataBuffer().getPacket(10_000, "pending packet");
            });
            assertTrue(reading.await(2, TimeUnit.SECONDS));
            stream.close();
            assertNull(response.get(2, TimeUnit.SECONDS));
        } finally {
            reader.shutdownNow();
        }
    }

    @Test
    public void issue10170FailedRangeDoesNotPublishPartialSnapshot() throws ReflectiveOperationException {
        TestStream stream = new TestStream();
        BinaryProtocol protocol = createProtocol(stream);
        IniFileModel iniFile = IniFileModelMocks.empty();
        IniFileMetaInfo metaInfo = mock(IniFileMetaInfo.class);
        IniField rpm = mock(IniField.class);
        doReturn(TARGET_BLOCKING_FACTOR).when(iniFile).getBlockingFactor();
        doReturn(metaInfo).when(iniFile).getMetaInfo();
        doReturn(2000).when(metaInfo).getOchBlockSize();
        doReturn("rpm").when(rpm).getName();
        doReturn(100).when(rpm).getOffset();
        doReturn(1500).when(rpm).getSize();
        doReturn(Collections.singletonMap("rpm", rpm)).when(iniFile).getAllOutputChannels();
        doReturn(iniFile).when(protocol).getIniFile();
        setIniFile(protocol, iniFile);

        AtomicInteger commands = new AtomicInteger();
        doAnswer(invocation -> {
            byte[] request = invocation.getArgument(1);
            return commands.incrementAndGet() == 1
                ? new byte[unsignedShort(request, 2) + 1]
                : null;
        }).when(protocol).executeCommand(eq(Integration.TS_OUTPUT_COMMAND), any(byte[].class), anyString());

        OutputChannelSnapshot before = SensorCentral.getInstance().getCurrentSnapshot();
        try {
            assertFalse(protocol.requestOutputChannels(
                OutputChannelDemand.selective(Collections.singleton("rpm"), 18)));
            assertEquals(2, commands.get());
            assertSame(before, SensorCentral.getInstance().getCurrentSnapshot());
        } finally {
            stream.close();
        }
    }

    @Test
    public void scatterInstallsOncePerLayoutAndRecoversFromResetAndBusyReplies() {
        LinkManager link = new LinkManager();
        java.util.concurrent.atomic.AtomicLong clock = new java.util.concurrent.atomic.AtomicLong(1000);
        try (TestStream stream = new TestStream()) {
            BinaryProtocol protocol = spy(new BinaryProtocol(link, stream, null, clock::get));
            IniFileModel ini = IniFileModelMocks.empty();
            IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
            doReturn(meta).when(ini).getMetaInfo();
            doReturn(ByteOrder.BIG_ENDIAN).when(meta).getByteOrder();
            doReturn(100).when(meta).getOchBlockSize();
            doReturn(1024).when(ini).getBlockingFactor();
            IniField first = new com.opensr5.ini.field.ScalarIniField("first", 2, "", com.rusefi.config.FieldType.UINT16, 1, "0", 0);
            IniField last = new com.opensr5.ini.field.ScalarIniField("last", 80, "", com.rusefi.config.FieldType.UINT8, 1, "0", 0);
            EnumIniField freshScatter = new EnumIniField("supportsFreshScatter", 0, FieldType.INT,
                new EnumIniField.EnumKeyValueMap(Collections.emptyMap()), 31, 0);
            doReturn(java.util.Map.of("first", first, "last", last, "supportsFreshScatter", freshScatter))
                .when(ini).getAllOutputChannels();
            protocol.setIniFileForUnitTest(ini);
            doReturn(true).when(protocol).supportsScatter();
            doReturn(false).when(protocol).isSinglePageController();

            List<byte[]> tables = new ArrayList<>();
            List<String> scatterCommands = new ArrayList<>();
            doAnswer(call -> {
                tables.add(call.getArgument(1));
                scatterCommands.add("write-table");
                return new byte[]{0};
            }).when(protocol).executeCommand(eq(Integration.TS_CHUNK_WRITE_COMMAND), any(byte[].class), anyString());
            doReturn(new byte[]{0, 0x12, 0x34, 0x56}, new byte[]{0, 0x12, 0x34, 0x57},
                    new byte[]{0, 0x78}, new byte[]{0}, new byte[]{0, 0x79},
                    new byte[]{(byte) Integration.TS_RESPONSE_OVERRUN},
                    new byte[]{(byte) Integration.TS_RESPONSE_UNRECOGNIZED_COMMAND})
                    .when(protocol).executeCommand(eq(Integration.TS_GET_SCATTERED_GET_COMMAND), anyString());
            AtomicInteger rangeReads = new AtomicInteger();
            doAnswer(call -> {
                if (rangeReads.incrementAndGet() == 1) {
                    scatterCommands.add("read-capability");
                    return new byte[]{0, (byte) 0x80, 0, 0, 0};
                }
                return new byte[]{0, 42};
            }).when(protocol).executeCommand(eq(Integration.TS_OUTPUT_COMMAND), any(byte[].class), anyString());

            OutputChannelDemand both = OutputChannelDemand.selective(java.util.Set.of("first", "last"), 1);
            assertEquals(Timeouts.FULL_OUTPUT_CHANNEL_PULL_PERIOD, protocol.getOutputPollPeriodMillis());
            boolean firstPollSucceeded = protocol.requestOutputChannels(both);
            assertTrue(firstPollSucceeded, "range reads=" + rangeReads.get() + ", scatter tables=" + tables.size());
            assertEquals(Timeouts.SCATTER_OUTPUT_CHANNEL_PULL_PERIOD, protocol.getOutputPollPeriodMillis());
            assertTrue(scatterCommands.indexOf("read-capability") < scatterCommands.indexOf("write-table"));
            assertTrue(protocol.requestOutputChannels(both));
            assertEquals(1, tables.size());
            byte[] expected = new byte[262];
            byte[] prefix = {1, 0, 0, 0, 1, 0, 0x40, 2, 0x20, 80};
            System.arraycopy(prefix, 0, expected, 0, prefix.length);
            assertArrayEquals(expected, tables.get(0));
            OutputChannelSnapshot snapshot = SensorCentral.getInstance().getCurrentSnapshot();
            assertTrue(snapshot.isRangeValid(2, 2));
            assertTrue(snapshot.isRangeValid(80, 1));
            assertFalse(snapshot.isRangeValid(4, 1));
            assertArrayEquals(new byte[]{0x12, 0x34}, java.util.Arrays.copyOfRange(snapshot.getResponse(), 3, 5));
            assertEquals(0x57, snapshot.getResponse()[81]);

            OutputChannelDemand small = OutputChannelDemand.selective(Collections.singleton("last"), 2);
            assertTrue(protocol.requestOutputChannels(small));
            expected[6] = 0x20;
            expected[7] = 80;
            expected[8] = expected[9] = 0;
            assertArrayEquals(expected, tables.get(1));
            assertFalse(SensorCentral.getInstance().getCurrentSnapshot().isRangeValid(2, 1));
            assertTrue(protocol.requestOutputChannels(small)); // Empty table after ECU reset
            assertEquals(Timeouts.OUTPUT_CHANNEL_PULL_PERIOD, protocol.getOutputPollPeriodMillis());
            assertEquals(42, SensorCentral.getInstance().getCurrentSnapshot().getResponse()[81]);
            clock.addAndGet(1001);
            assertTrue(protocol.requestOutputChannels(small));
            assertEquals(0x79, SensorCentral.getInstance().getCurrentSnapshot().getResponse()[81]);
            assertEquals(Timeouts.SCATTER_OUTPUT_CHANNEL_PULL_PERIOD, protocol.getOutputPollPeriodMillis());
            assertArrayEquals(expected, tables.get(2));
            assertTrue(protocol.requestOutputChannels(small)); // Flash-busy
            assertTrue(protocol.requestOutputChannels(small)); // Backoff
            assertEquals(3, tables.size());
            clock.addAndGet(1001);
            assertTrue(protocol.requestOutputChannels(small)); // Unsupported
            clock.addAndGet(1001);
            assertTrue(protocol.requestOutputChannels(small)); // Range reads for the rest of the session
            assertEquals(Timeouts.OUTPUT_CHANNEL_PULL_PERIOD, protocol.getOutputPollPeriodMillis());
            assertEquals(4, tables.size());
            assertEquals(6, rangeReads.get());
        } finally {
            link.COMMUNICATION_EXECUTOR.shutdownNow();
        }
    }

    @Test
    public void lostScatterReplyDoesNotTriggerAnImmediateRangeRead() {
        // A missing reply leaves the ECU's scatter capability unchanged.
        try (ScatterHarness harness = new ScatterHarness(mock(PCanIoStream.class), "live", false)) {
            doReturn(null, new byte[]{0, 42}).when(harness.protocol)
                .executeCommand(eq(Integration.TS_GET_SCATTERED_GET_COMMAND), anyString());
            assertFalse(harness.poll());
            assertTrue(harness.poll());
            assertEquals(0, harness.rangeReads);
            assertEquals(1, harness.tableWrites);
        }
    }

    @Test
    public void lostScatterTableAckRetriesInstallationOnNextPoll() {
        try (ScatterHarness harness = new ScatterHarness(mock(PCanIoStream.class), "live", false)) {
            doReturn(null, new byte[]{0}).when(harness.protocol)
                .executeCommand(eq(Integration.TS_CHUNK_WRITE_COMMAND), any(byte[].class), anyString());
            assertFalse(harness.poll());
            assertTrue(harness.poll());
            assertEquals(0, harness.rangeReads);
            assertEquals(1, harness.scatterReads);
        }
    }

    @Test
    public void freshScatterBit31UsesIniByteOrder() {
        EnumIniField freshScatter = new EnumIniField("supportsFreshScatter", 0, FieldType.INT,
            new EnumIniField.EnumKeyValueMap(Collections.emptyMap()), 31, 0);

        for (ByteOrder order : new ByteOrder[]{ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN}) {
            byte[] outputs = ByteBuffer.allocate(Integer.BYTES).order(order).putInt(Integer.MIN_VALUE).array();
            assertTrue(BinaryProtocol.isFreshScatterEnabled(outputs, freshScatter, order));
            assertFalse(BinaryProtocol.isFreshScatterEnabled(new byte[Integer.BYTES], freshScatter, order));
        }
    }

    @Test
    public void byteSizedFreshScatterRequiresLiveBit() {
        // #10796: generated INIs address the capability by byte, with bit 0 or 7 depending on bit order.
        for (int bit : new int[]{0, 7}) {
            EnumIniField capability = new EnumIniField("supportsFreshScatter", 3, FieldType.UINT8,
                new EnumIniField.EnumKeyValueMap(Collections.emptyMap()), bit, 0);
            for (boolean enabled : new boolean[]{false, true}) {
                try (ScatterHarness harness = new ScatterHarness(mock(PCanIoStream.class), "live", false, capability)) {
                    int mask = 1 << bit;
                    harness.capabilityReplies.add(new byte[]{0, (byte) (enabled ? mask : ~mask)});

                    assertTrue(harness.poll());
                    assertTrue(harness.poll());
                    assertEquals(1, harness.capabilityReads());
                    assertEquals(enabled ? 1 : 0, harness.tableWrites);
                    assertEquals(enabled ? 2 : 0, harness.scatterReads);
                }
            }
        }
    }

    @Test
    public void freshScatterUsesDeclaredIntegerWidth() {
        // #10796: a change in flag storage width must not silently disable scatter.
        EnumIniField capability = new EnumIniField("supportsFreshScatter", ScatterHarness.OUTPUT_SIZE - 2,
            FieldType.UINT16, new EnumIniField.EnumKeyValueMap(Collections.emptyMap()), 15, 0);
        try (ScatterHarness harness = new ScatterHarness(mock(PCanIoStream.class), "live", false, capability)) {
            harness.capabilityReplies.add(new byte[]{0, (byte) 0x80, 0});
            assertTrue(harness.poll());
            assertEquals(1, harness.capabilityReads());
            assertEquals(1, harness.tableWrites);
            assertEquals(1, harness.scatterReads);
        }
    }

    @Test
    public void invalidScatterFlagsNeverProbeOrWrite() {
        EnumIniField.EnumKeyValueMap empty = new EnumIniField.EnumKeyValueMap(Collections.emptyMap());
        for (EnumIniField capability : new EnumIniField[]{
                new EnumIniField("supportsFreshScatter", 3, FieldType.UINT8, empty, 8, 0),
                new EnumIniField("supportsFreshScatter", 0, FieldType.FLOAT, empty, 0, 0),
                new EnumIniField("supportsFreshScatter", ScatterHarness.OUTPUT_SIZE - 1, FieldType.UINT16, empty, 0, 0)}) {
            try (ScatterHarness harness = new ScatterHarness(mock(PCanIoStream.class), "live", false, capability)) {
                assertTrue(harness.poll());
                assertEquals(0, harness.capabilityReads());
                assertEquals(0, harness.tableWrites);
            }
        }
    }

    @Test
    public void missingInvalidAndClearFreshScatterMetadataNeverWritesScatterTable() throws Exception {
        for (IniField capability : new IniField[]{
                null,
                new EnumIniField("supportsFreshScatter", 0, FieldType.INT,
                    new EnumIniField.EnumKeyValueMap(Collections.emptyMap()), 30, 1),
                new EnumIniField("supportsFreshScatter", 0, FieldType.INT,
                    new EnumIniField.EnumKeyValueMap(Collections.emptyMap()), 31, 0)}) {
            try (ScatterHarness harness = new ScatterHarness(new TestStream(), "live", true, capability)) {
                if (capability instanceof EnumIniField && ((EnumIniField) capability).getBitSize0() == 0) {
                    harness.capabilityReplies.add(new byte[]{0, 0, 0, 0, 0});
                }

                assertTrue(harness.poll());
                assertEquals(capability instanceof EnumIniField
                    && ((EnumIniField) capability).getBitSize0() == 0 ? 1 : 0, harness.capabilityReads());
                assertEquals(0, harness.tableWrites);
                assertEquals(0, harness.scatterReads);
            }
        }
    }

    @Test
    public void invalidCapabilityProbeRetriesAndRecoversOnNextPoll() throws Exception {
        try (ScatterHarness harness = new ScatterHarness(new TestStream(), "live", true)) {
            harness.capabilityReplies.add(new byte[]{0}); // Malformed output response.
            harness.capabilityReplies.add(new byte[]{0, (byte) 0x80, 0, 0, 0});

            assertTrue(harness.poll());
            assertEquals(0, harness.tableWrites);
            assertEquals(0, harness.scatterReads);

            assertTrue(harness.poll());
            assertEquals(2, harness.capabilityReads());
            assertEquals(1, harness.tableWrites);
            assertEquals(1, harness.scatterReads);
        }
    }

    @Test
    public void invalidCapabilityProbeStopsAfterThreeAttempts() throws Exception {
        try (ScatterHarness harness = new ScatterHarness(new TestStream(), "live", true)) {
            harness.capabilityReplies.add(new byte[]{0});
            harness.capabilityReplies.add(new byte[]{0});
            harness.capabilityReplies.add(new byte[]{0});

            for (int i = 0; i < 4; i++) {
                assertTrue(harness.poll());
            }

            assertEquals(3, harness.capabilityReads());
            assertEquals(0, harness.tableWrites);
            assertEquals(0, harness.scatterReads);
        }
    }

    @Test
    public void mismatchedIniSignatureAndNonCanStreamNeverProbeOrWrite() throws Exception {
        try (ScatterHarness mismatched = new ScatterHarness(mock(PCanIoStream.class), "stale", false);
             ScatterHarness nonCan = new ScatterHarness(new TestStream(), "live", false)) {
            assertTrue(mismatched.poll());
            assertTrue(nonCan.poll());

            assertEquals(0, mismatched.capabilityReads());
            assertEquals(0, mismatched.tableWrites);
            assertEquals(0, mismatched.scatterReads);
            assertEquals(0, nonCan.capabilityReads());
            assertEquals(0, nonCan.tableWrites);
            assertEquals(0, nonCan.scatterReads);
        }
    }

    private static final class ScatterHarness implements AutoCloseable {
        private static final int OUTPUT_SIZE = 128;
        private final LinkManager link = new LinkManager();
        private final IoStream stream;
        private final BinaryProtocol protocol;
        private final List<byte[]> capabilityReplies = new ArrayList<>();
        private int tableWrites;
        private int scatterReads;
        private int rangeReads;
        private int capabilityReadCount;

        private ScatterHarness(IoStream stream, String iniSignature, boolean forceScatterGuard) {
            this(stream, iniSignature, forceScatterGuard,
                new EnumIniField("supportsFreshScatter", 0, FieldType.INT,
                    new EnumIniField.EnumKeyValueMap(Collections.emptyMap()), 31, 0));
        }

        private ScatterHarness(IoStream stream, String iniSignature, boolean forceScatterGuard,
                               IniField capability) {
            this.stream = stream;
            protocol = spy(new BinaryProtocol(link, stream, null, () -> 1000));
            IniFileModel ini = IniFileModelMocks.empty();
            IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
            doReturn(meta).when(ini).getMetaInfo();
            doReturn(ByteOrder.BIG_ENDIAN).when(meta).getByteOrder();
            doReturn(OUTPUT_SIZE).when(meta).getOchBlockSize();
            doReturn("R").when(meta).getPageReadCommand(0);
            doReturn(1024).when(ini).getBlockingFactor();
            doReturn(iniSignature).when(ini).getSignature();

            IniField watched = new com.opensr5.ini.field.ScalarIniField(
                "watched", 10, "", FieldType.UINT8, 1, "0", 0);
            Map<String, IniField> outputChannels = capability == null
                ? java.util.Map.of("watched", watched)
                : java.util.Map.of("watched", watched, "supportsFreshScatter", capability);
            doReturn(outputChannels).when(ini).getAllOutputChannels();
            ArrayIniField scatterOffsets = new ArrayIniField("highSpeedOffsets", 0, FieldType.UINT16,
                1, Integration.TS_SCATTER_OFFSETS_COUNT, "", 1, "0", "65535", "0");
            scatterOffsets.setPageIndex(0x0100);
            doReturn(Optional.of(scatterOffsets)).when(ini).findIniField("highSpeedOffsets");
            protocol.signature = "live";
            protocol.setIniFileForUnitTest(ini);
            doReturn(false).when(protocol).isSinglePageController();
            if (forceScatterGuard) {
                doReturn(true).when(protocol).supportsScatter();
            }

            doAnswer(call -> {
                tableWrites++;
                return new byte[]{0};
            }).when(protocol).executeCommand(eq(Integration.TS_CHUNK_WRITE_COMMAND), any(byte[].class), anyString());
            doAnswer(call -> {
                scatterReads++;
                return new byte[]{0, 42};
            }).when(protocol).executeCommand(eq(Integration.TS_GET_SCATTERED_GET_COMMAND), anyString());
            doAnswer(call -> {
                byte[] request = call.getArgument(1);
                ByteBuffer range = ByteBuffer.wrap(request).order(ByteOrder.BIG_ENDIAN);
                int size = Short.toUnsignedInt(range.getShort(2));
                if (capability != null && Short.toUnsignedInt(range.getShort(0)) == capability.getOffset()) {
                    assertEquals(capability.getSize(), size);
                    capabilityReadCount++;
                    return capabilityReplies.isEmpty()
                        ? new byte[]{0, (byte) 0x80, 0, 0, 0}
                        : capabilityReplies.remove(0);
                }
                rangeReads++;
                byte[] response = new byte[size + 1];
                response[0] = 0;
                java.util.Arrays.fill(response, 1, response.length, (byte) 42);
                return response;
            }).when(protocol).executeCommand(eq(Integration.TS_OUTPUT_COMMAND), any(byte[].class), anyString());
        }

        private int capabilityReads() {
            return capabilityReadCount;
        }

        private boolean poll() {
            return protocol.requestOutputChannels(OutputChannelDemand.selective(Collections.singleton("watched"), 1));
        }

        @Override
        public void close() {
            try {
                stream.close();
            } catch (Exception ignored) {
                // Test stream cleanup only.
            }
            link.COMMUNICATION_EXECUTOR.shutdownNow();
        }
    }

    private static final class RecordingIniProvider implements IniFileProvider {
        final List<LookupCall> lookups = new ArrayList<>();
        final List<String> events;
        final boolean cancelFirstLookup;
        IniFileModel ini;
        Runnable cancelConnection = () -> {};
        boolean pickerRequested;
        String pickerSignature;
        String pickerPort;
        long pickerGeneration;

        RecordingIniProvider(List<String> events, boolean cancelFirstLookup) {
            this.events = events;
            this.cancelFirstLookup = cancelFirstLookup;
        }

        @Override
        public IniFileModel provide(String signature) throws IniNotFoundException {
            throw new IniNotFoundException("unexpected unscoped INI lookup");
        }

        @Override
        public IniFileModel provide(String signature, String port, long generation,
                                    java.util.function.BooleanSupplier connectionCurrent)
                throws IniNotFoundException {
            lookups.add(new LookupCall(signature, port, generation, connectionCurrent));
            events.add("lookup-" + lookups.size());
            if (lookups.size() == 1) {
                if (cancelFirstLookup) {
                    cancelConnection.run();
                    throw new IniNotFoundException("INI lookup cancelled because the connection is no longer current");
                }
                throw new IniNotFoundException("matching INI unavailable");
            }
            reportProgress(signature, port, generation, connectionCurrent,
                com.opensr5.ini.IniLocator.LookupStage.COMPLETE, 0, 0);
            return ini;
        }

        @Override
        public void reportProgress(String signature, String port, long generation,
                                   java.util.function.BooleanSupplier connectionCurrent,
                                   com.opensr5.ini.IniLocator.LookupStage stage, int completed, int total) {
            if (connectionCurrent.getAsBoolean()) {
                events.add(stage.name());
            }
        }

        @Override
        public void requestManualPicker(String signature, String port, long generation,
                                        java.util.function.BooleanSupplier connectionCurrent) {
            if (connectionCurrent.getAsBoolean()) {
                pickerRequested = true;
                pickerSignature = signature;
                pickerPort = port;
                pickerGeneration = generation;
                events.add("manual-picker");
            }
        }
    }

    private static final class LookupCall {
        final String signature;
        final String port;
        final long generation;
        final java.util.function.BooleanSupplier connectionCurrent;

        LookupCall(String signature, String port, long generation,
                   java.util.function.BooleanSupplier connectionCurrent) {
            this.signature = signature;
            this.port = port;
            this.generation = generation;
            this.connectionCurrent = connectionCurrent;
        }
    }

    private static void stubFsImageResponses(BinaryProtocol protocol, byte[] image,
                                             List<String> events, boolean failAtSize) {
        doAnswer(invocation -> {
            char command = invocation.getArgument(0);
            byte[] payload = invocation.getArgument(1);
            if (command == Integration.TS_READ32_COMMAND) {
                int page = readIntLe(payload, 0);
                if (page == FsImageReader.TS_PAGE_FS_IMAGE_SIZE) {
                    events.add("ECU_IMAGE_SIZE_COMMAND");
                    if (failAtSize) {
                        return new byte[]{Integration.TS_RESPONSE_OK, 0, 0, 0, 0};
                    }
                    return new byte[]{Integration.TS_RESPONSE_OK,
                        (byte) image.length, (byte) (image.length >>> 8),
                        (byte) (image.length >>> 16), (byte) (image.length >>> 24)};
                }
                int offset = readIntLe(payload, 4);
                int count = readIntLe(payload, 8);
                byte[] response = new byte[count + 1];
                response[0] = Integration.TS_RESPONSE_OK;
                System.arraycopy(image, offset, response, 1, count);
                return response;
            }
            if (command == Integration.TS_CRC32_CHECK_COMMAND) {
                int crc = IoHelper.getCrc32(image);
                return new byte[]{Integration.TS_RESPONSE_OK, (byte) (crc >>> 24),
                    (byte) (crc >>> 16), (byte) (crc >>> 8), (byte) crc};
            }
            throw new AssertionError("unexpected command " + command);
        }).when(protocol).executeCommand(anyChar(), any(byte[].class), anyString());
    }

    private static int readIntLe(byte[] bytes, int offset) {
        return (bytes[offset] & 0xff)
            | ((bytes[offset + 1] & 0xff) << 8)
            | ((bytes[offset + 2] & 0xff) << 16)
            | ((bytes[offset + 3] & 0xff) << 24);
    }

    private static byte[] readResource(String name) throws Exception {
        try (InputStream in = BinaryProtocolTest.class.getResourceAsStream(name)) {
            assertNotNull(in, "test resource not found on classpath: " + name);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    private static BinaryProtocol createProtocol(TestStream stream) {
        return createProtocol(stream, OVERRIDDEN_BLOCKING_FACTOR);
    }

    private static BinaryProtocol createProtocol(IoStream stream, int blockingFactorOverride) {
        IniFileModel iniFile = mock(IniFileModel.class);
        doReturn(TARGET_BLOCKING_FACTOR).when(iniFile).getBlockingFactor();

        BinaryProtocol protocol = spy(new BinaryProtocol(new LinkManager(), stream, blockingFactorOverride));
        doReturn(iniFile).when(protocol).getIniFile();
        doReturn(false).when(protocol).isSinglePageController();
        return protocol;
    }

    private static void assertIssue10134TargetSafeChunks(List<byte[]> requests) {
        assertEquals(47, requests.size());
        for (int i = 0; i < requests.size(); i++) {
            byte[] request = requests.get(i);
            int expectedSize = i < 46 ? TARGET_BLOCKING_FACTOR : 896;
            assertEquals(LUA_PAGE, unsignedShort(request, 0));
            assertEquals(i * TARGET_BLOCKING_FACTOR, unsignedShort(request, 2));
            assertEquals(expectedSize, unsignedShort(request, 4));
        }
    }

    @Test
    public void blockingFactorOverrideRemainsAvailableForTcp() {
        List<Runnable> closeListeners = new ArrayList<>();
        TcpIoStream stream = mock(TcpIoStream.class);
        doAnswer(invocation -> {
            closeListeners.add(invocation.getArgument(0));
            return null;
        }).when(stream).addCloseListener(any(Runnable.class));

        BinaryProtocol protocol = createProtocol(stream, 32000);
        List<byte[]> requests = new ArrayList<>();
        doAnswer(invocation -> {
            byte[] request = invocation.getArgument(1);
            requests.add(request.clone());
            return new byte[unsignedShort(request, 4) + 1];
        }).when(protocol).executeCommand(eq(Integration.TS_READ_COMMAND), any(byte[].class), anyString());

        try {
            assertNotNull(protocol.readFromPage(LUA_PAGE, 0, LUA_PAGE_SIZE));
            assertEquals(2, requests.size());
            assertEquals(32000, unsignedShort(requests.get(0), 4));
            assertEquals(32000, unsignedShort(requests.get(1), 2));
            assertEquals(16000, unsignedShort(requests.get(1), 4));
        } finally {
            closeListeners.forEach(Runnable::run);
        }
    }

    private static int unsignedShort(byte[] bytes, int offset) {
        return ByteBuffer.wrap(bytes, offset, Short.BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .getShort() & 0xffff;
    }

    private static void assertOutputRequest(byte[] request, int offset, int size) {
        assertEquals(offset, unsignedShort(request, 0));
        assertEquals(size, unsignedShort(request, 2));
    }

    private static void setIniFile(BinaryProtocol protocol, IniFileModel iniFile) throws ReflectiveOperationException {
        Field field = BinaryProtocol.class.getDeclaredField("iniFile");
        field.setAccessible(true);
        field.set(protocol, iniFile);
    }
}
