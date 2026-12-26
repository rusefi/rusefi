package com.rusefi.io.can;

import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.IncomingDataBuffer;
import com.rusefi.binaryprotocol.IoHelper;
import com.rusefi.config.generated.VariableRegistryValues;
import com.rusefi.ui.StatusConsumer;
import org.junit.jupiter.api.Test;

import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PCanIoStreamTest {
    @Test
    void createOpensStandardEcuResponseFilterAndCloseReleasesPort() throws Exception {
        BlockingRawCanPort port = new BlockingRawCanPort();
        PCanIoStream stream = PCanIoStream.createStream(StatusConsumer.VOID, port);
        assertEquals(new CanAddress(VariableRegistryValues.CAN_ECU_SERIAL_TX_ID, false), port.openAddress);
        assertTrue(port.receiveStarted.await(1, TimeUnit.SECONDS));
        stream.close();
        stream.close();
        assertEquals(1, port.closeCalls);
    }

    @Test
    void createFailureReturnsNullWithoutStartingReader() {
        BlockingRawCanPort port = new BlockingRawCanPort();
        port.openFailure = new IOException("not available");
        List<String> messages = new ArrayList<>();
        assertNull(PCanIoStream.createStream(messages::add, port));
        assertEquals(1, messages.size());
        assertTrue(messages.get(0).contains("not available"));
        assertEquals(0, port.closeCalls);
    }

    @Test
    void createReportsTransportAndTuningIds() throws Exception {
        List<String> messages = new java.util.concurrent.CopyOnWriteArrayList<>();
        PCanIoStream stream = PCanIoStream.createStream(messages::add, new EmptyRawCanPort() {
            @Override public String describe() {
                return "test adapter";
            }
        });
        try {
            String expected = String.format(
                "CAN tuning stream opened on test adapter: tuner TX (to ECU) SID 0x%X, tuner RX (from ECU) SID 0x%X",
                VariableRegistryValues.CAN_ECU_SERIAL_RX_ID, VariableRegistryValues.CAN_ECU_SERIAL_TX_ID);
            assertEquals(expected, messages.get(0));
        } finally {
            stream.close();
        }
    }

    @Test
    void writeUsesStandardIsoTpRequestAndPropagatesFailure() throws Exception {
        BlockingRawCanPort port = new BlockingRawCanPort();
        PCanIoStream stream = PCanIoStream.createStream(StatusConsumer.VOID, port);
        assertTrue(port.receiveStarted.await(1, TimeUnit.SECONDS));
        stream.write(new byte[]{1, 2});
        assertEquals(1, port.sent.size());
        assertEquals(new CanAddress(VariableRegistryValues.CAN_ECU_SERIAL_RX_ID, false), port.sent.get(0).getAddress());
        assertArrayEquals(new byte[]{2, 1, 2}, port.sent.get(0).getPayload());
        port.sendFailure = new IOException("queue full");
        IOException failure = assertThrows(IOException.class, () -> stream.write(new byte[]{3}));
        assertEquals("queue full", failure.getMessage());
        stream.close();
    }

    @Test
    void outboundMultiFrameWriteTimesOutWithoutFlowControl() throws Exception {
        BlockingRawCanPort port = new BlockingRawCanPort();
        PCanIoStream stream = newStream(port);
        try {
            IOException failure = assertThrows(IOException.class,
                () -> stream.write(new byte[]{1, 2, 3, 4, 5, 6, 7, 8}));

            assertTrue(failure.getMessage().contains("Flow Control"));
            // Only the reader may consume CAN frames; a timed-out writer must not consume the queue.
            assertEquals(0, port.receiveCalls);
            assertEquals(1, port.sent.size());
            assertArrayEquals(new byte[]{0x10, 8, 1, 2, 3, 4, 5, 6}, port.sent.get(0).getPayload());
            assertEquals(new CanAddress(VariableRegistryValues.CAN_ECU_SERIAL_RX_ID, false),
                port.sent.get(0).getAddress());
            assertTrue(stream.isClosed());
        } finally {
            stream.close();
        }
    }

    @Test
    void outboundMultiFrameWriteWaitsThroughDelayedFlowControl() throws Exception {
        ConcurrentWrite write = startConcurrentWrite(Optional.empty(), Optional.of(flowControlFrame((byte) 0x30, 0, 0)));
        try {
            write.result.get(1, TimeUnit.SECONDS);

            assertTrue(write.port.reads >= 2);
            assertEquals(2, write.port.sent.size());
            assertArrayEquals(new byte[]{0x21, 7, 8}, write.port.sent.get(1).getPayload());
            assertFalse(write.stream.isClosed());
        } finally {
            write.close();
        }
    }

    @Test
    void outboundMultiFrameWriteHonorsWaitAndThenContinuesAfterCts() throws Exception {
        ConcurrentWrite write = startConcurrentWrite(Optional.of(flowControlFrame((byte) 0x31, 0, 0)),
            Optional.of(flowControlFrame((byte) 0x30, 0, 0)));
        try {
            write.result.get(1, TimeUnit.SECONDS);

            assertTrue(write.port.reads >= 2);
            assertEquals(2, write.port.sent.size());
        } finally {
            write.close();
        }
    }

    @Test
    void closingStreamWakesWriterWaitingForFlowControl() throws Exception {
        ConcurrentWrite write = startConcurrentWrite();
        try {
            write.stream.close();
            ExecutionException failure = assertThrows(ExecutionException.class,
                () -> write.result.get(1, TimeUnit.SECONDS));
            assertTrue(failure.getCause() instanceof IOException);
        } finally {
            write.stream.close();
            for (ExecutorService executor : write.executors) {
                assertTrue(executor.awaitTermination(1, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void outboundMultiFrameWriteRejectsAbortAndUnsupportedFlowControlParameters() {
        byte[][] unsupportedFlowControls = {
            {(byte) 0x32, 0, 0},
            {0x30, 1, 0},
            {0x30, 0, 1},
        };

        for (byte[] flowControl : unsupportedFlowControls) {
            ScriptedRawCanPort port = new ScriptedRawCanPort();
            port.frames.add(Optional.of(new ClassicCanFrame(
                new CanAddress(VariableRegistryValues.CAN_ECU_SERIAL_TX_ID, false), flowControl)));
            PCanIoStream stream = newStream(port);
            try {
                IOException failure = assertThrows(IOException.class,
                    () -> stream.write(new byte[]{1, 2, 3, 4, 5, 6, 7, 8}));
                assertTrue(failure.getMessage().contains("ISO-TP"));
                assertEquals(1, port.sent.size());
                assertTrue(stream.isClosed());
            } finally {
                stream.close();
            }
        }
    }

    @Test
    void closeReleasesPortBeforeNotifyingListenersAndIsIdempotent() {
        BlockingRawCanPort port = new BlockingRawCanPort();
        PCanIoStream stream = newStream(port);
        List<String> notifications = new ArrayList<>();
        stream.addCloseListener(() -> {
            assertTrue(port.closed, "Release the port before notifying reconnect listeners");
            notifications.add("closed");
        });
        stream.close();
        stream.close();
        assertTrue(stream.isClosed());
        assertEquals(List.of("closed"), notifications);
        assertEquals(1, port.closeCalls);
    }

    @Test
    void closeErrorStillMarksStreamClosedAndListenerCannotLeakPort() {
        BlockingRawCanPort port = new BlockingRawCanPort();
        port.closeFailure = new IOException("close failed");
        PCanIoStream stream = newStream(port);
        stream.addCloseListener(() -> {
            assertTrue(port.closed, "The port must be released even when close reports an error");
            throw new IllegalStateException("listener failed");
        });
        assertThrows(IllegalStateException.class, stream::close);
        assertTrue(stream.isClosed());
        assertEquals(1, port.closeCalls);
        stream.close();
        assertEquals(1, port.closeCalls);
    }

    @Test
    void isClosedDuringPortReleaseDoesNotBlock() throws Exception {
        BlockingRawCanPort port = new BlockingRawCanPort();
        port.closeStarted = new CountDownLatch(1);
        port.allowClose = new CountDownLatch(1);
        PCanIoStream stream = newStream(port);
        FutureTask<Void> closeResult = new FutureTask<>(() -> {
            stream.close();
            return null;
        });
        Thread closer = new Thread(closeResult);
        closer.start();
        try {
            assertTrue(port.closeStarted.await(5, TimeUnit.SECONDS));
            AtomicBoolean observedClosed = new AtomicBoolean(true);
            Thread observer = new Thread(() -> observedClosed.set(stream.isClosed()));
            observer.start();
            observer.join(5_000);
            assertFalse(observer.isAlive(), "isClosed must not acquire close()'s monitor");
            assertFalse(observedClosed.get(), "The closed flag is set after port release");
        } finally {
            port.allowClose.countDown();
            closer.join(5_000);
        }
        closeResult.get(5, TimeUnit.SECONDS);
        assertTrue(stream.isClosed());
    }

    @Test
    void emptyQueuePollingRequestsOneMillisecondBackoff() {
        ScriptedRawCanPort port = new ScriptedRawCanPort();
        List<Runnable> readers = new ArrayList<>();
        List<Long> waits = new ArrayList<>();
        PCanIoStream stream = new PCanIoStream(port, StatusConsumer.VOID, () -> readers::add, waits::add);
        port.onReceive = () -> {
            if (port.reads == 4) {
                stream.close();
            }
        };
        readers.get(0).run();
        assertEquals(4, port.reads);
        assertEquals(List.of(1L, 1L, 1L, 1L), waits);
    }

    @Test
    void interruptedEmptyQueuePollingClosesStream() {
        ScriptedRawCanPort port = new ScriptedRawCanPort();
        List<Runnable> readers = new ArrayList<>();
        PCanIoStream stream = new PCanIoStream(port, StatusConsumer.VOID, () -> readers::add,
            milliseconds -> { throw new InterruptedException(); });
        try {
            readers.get(0).run();
            assertTrue(Thread.currentThread().isInterrupted());
            assertTrue(stream.isClosed());
            assertEquals(1, port.reads);
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void successfulReadDeliversPayloadWithoutBackoff() {
        ScriptedRawCanPort port = new ScriptedRawCanPort();
        port.frames.add(Optional.of(new ClassicCanFrame(
            new CanAddress(VariableRegistryValues.CAN_ECU_SERIAL_TX_ID, false),
            new byte[]{2, 0x12, 0x34, 0, 0, 0, 0, 0})));
        List<Runnable> readers = new ArrayList<>();
        List<Long> waits = new ArrayList<>();
        PCanIoStream stream = new PCanIoStream(port, StatusConsumer.VOID, () -> readers::add, waits::add);
        List<byte[]> received = new ArrayList<>();
        stream.setInputListener(received::add);
        port.onReceive = stream::close;
        readers.get(0).run();
        assertEquals(1, port.reads);
        assertEquals(1, received.size());
        assertArrayEquals(new byte[]{0x12, 0x34}, received.get(0));
        assertTrue(waits.isEmpty());
    }

    @Test
    void splitIsoTpResponseDeliversOnlyTheCompleteMessage() {
        assertRecoveredReply(new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11},
            new byte[]{0x10, 0x0B, 1, 2, 3, 4, 5, 6},
            new byte[]{0x21, 7, 8, 9, 10, 11, 0, 0});
    }

    @Test
    void orphanConsecutiveFramesDoNotRequireReconnect() {
        assertRecoveredReply(new byte[]{42, 43},
            new byte[]{0x23, 11, 12}, new byte[]{0x24, 13, 14}, new byte[]{2, 42, 43});
    }

    @Test
    void signatureAfterLateCrcFooter() throws Exception {
        // A previous response timed out waiting for CTS. Its footer arrives after
        // getSignature cleared the buffer and must not become the new length.
        assertLateFrameDuringHello(new byte[]{4, 0x3e, 0x0d, (byte) 0xe7, (byte) 0x89}, "ECU");
    }

    @Test
    void signatureAfterLateUnderrun() throws Exception {
        // Closing during a multi-frame request can leave a complete error reply.
        assertLateFrameDuringHello(new byte[]{7, 0, 1, (byte) 0x80, 0x3f, (byte) 0xba, 0x6c, (byte) 0xad}, "ECU");
    }

    private static void assertLateFrameDuringHello(byte[] stale, String expected) throws Exception {
        ConcurrentRawCanPort port = new ConcurrentRawCanPort();
        CanAddress ecu = new CanAddress(VariableRegistryValues.CAN_ECU_SERIAL_TX_ID, false);
        byte[] reply = IoHelper.makeCrc32Packet(new byte[]{0, 'E', 'C', 'U'});
        port.afterFirstFrame = () -> {
            port.incoming.add(Optional.of(new ClassicCanFrame(ecu, stale)));
            port.incoming.add(Optional.of(new ClassicCanFrame(ecu,
                new byte[]{0x10, 10, reply[0], reply[1], reply[2], reply[3], reply[4], reply[5]})));
            port.incoming.add(Optional.of(new ClassicCanFrame(ecu,
                new byte[]{0x21, reply[6], reply[7], reply[8], reply[9]})));
        };
        try (PCanIoStream stream = new PCanIoStream(port, StatusConsumer.VOID,
                Executors::newSingleThreadExecutor, Thread::sleep)) {
            assertEquals(expected, BinaryProtocol.getSignature(stream));
        }
    }

    @Test
    void signatureAcceptsShortFinalChunkAndNextSingleFrame() throws Exception {
        ConcurrentRawCanPort port = new ConcurrentRawCanPort();
        CanAddress ecu = new CanAddress(VariableRegistryValues.CAN_ECU_SERIAL_TX_ID, false);
        byte[] reply = IoHelper.makeCrc32Packet(new byte[]{0, 'r', 'u', 's', 'E', 'F', 'I'});
        port.afterFirstFrame = () -> {
            port.incoming.add(Optional.of(new ClassicCanFrame(ecu,
                new byte[]{0x10, 9, reply[0], reply[1], reply[2], reply[3], reply[4], reply[5]})));
            port.incoming.add(Optional.of(new ClassicCanFrame(ecu,
                new byte[]{0x21, reply[6], reply[7], reply[8]})));
            port.incoming.add(Optional.of(new ClassicCanFrame(ecu,
                new byte[]{4, reply[9], reply[10], reply[11], reply[12]})));
        };
        try (PCanIoStream stream = new PCanIoStream(port, StatusConsumer.VOID,
                Executors::newSingleThreadExecutor, Thread::sleep)) {
            assertEquals("rusEFI", BinaryProtocol.getSignature(stream));
            byte[] ack = IoHelper.makeCrc32Packet(new byte[]{0});
            byte[] single = new byte[8];
            single[0] = 7;
            System.arraycopy(ack, 0, single, 1, ack.length);
            port.incoming.add(Optional.of(new ClassicCanFrame(ecu, single)));
            assertArrayEquals(new byte[]{0}, stream.getDataBuffer().getPacket(1000, "ack"));
        }
    }

    @Test
    void sequenceErrorDiscardsPrefixBeforeValidRetry() {
        assertRecoveredReply(new byte[]{9, 10, 11, 12, 13, 14, 15, 16},
            new byte[]{0x10, 8, 1, 2, 3, 4, 5, 6},
            new byte[]{0x22, 7, 8},
            new byte[]{0x10, 8, 9, 10, 11, 12, 13, 14},
            new byte[]{0x21, 15, 16});
    }

    @Test
    void laterChunkSequenceGapFailsTheWholePacket() throws Exception {
        // The first ISO-TP message has already delivered the TS header and part of the body.
        ConcurrentRawCanPort port = new ConcurrentRawCanPort();
        CanAddress ecu = new CanAddress(VariableRegistryValues.CAN_ECU_SERIAL_TX_ID, false);
        CountDownLatch failed = new CountDownLatch(1);
        try (PCanIoStream stream = new PCanIoStream(port, message -> failed.countDown(),
                Executors::newSingleThreadExecutor, Thread::sleep)) {
            IncomingDataBuffer buffer = stream.getDataBuffer();
            byte[] packet = IoHelper.makeCrc32Packet(new byte[222]);
            buffer.addData(Arrays.copyOf(packet, 76));
            FutureTask<byte[]> read = new FutureTask<>(() -> buffer.getPacket(30_000, "text"));
            new Thread(read).start();
            port.incoming.add(Optional.of(new ClassicCanFrame(ecu, new byte[]{0x10, 76, 1, 2, 3, 4, 5, 6})));
            port.incoming.add(Optional.of(new ClassicCanFrame(ecu, new byte[]{0x22, 7, 8})));
            assertTrue(failed.await(2, TimeUnit.SECONDS));
            buffer.addData(Arrays.copyOfRange(packet, 152, 228));
            assertNull(read.get(500, TimeUnit.MILLISECONDS));
            assertEquals(150, buffer.getPendingCount());
            assertFalse(stream.isClosed());
        }
    }

    @Test
    void gapSeparatesCompletedReplyFromLateBytesUntilRetry() throws Exception {
        try (PCanIoStream stream = newStream(new EmptyRawCanPort())) {
            IncomingDataBuffer buffer = stream.getDataBuffer();
            byte[] payload = {0, 42};
            byte[] packet = IoHelper.makeCrc32Packet(payload);
            buffer.addData(packet);
            buffer.failPendingResponse();
            buffer.addData(packet);
            assertArrayEquals(payload, buffer.getPacket(100, "complete"));
            assertNull(buffer.getPacket(100, "late"));
            buffer.dropPending();
            buffer.addData(packet);
            assertArrayEquals(payload, buffer.getPacket(100, "retry"));
        }
    }

    @Test
    void sequenceErrorWakesPendingRequestWithoutClosingStream() throws Exception {
        ScriptedRawCanPort port = new ScriptedRawCanPort();
        CanAddress ecu = new CanAddress(VariableRegistryValues.CAN_ECU_SERIAL_TX_ID, false);
        port.frames.add(Optional.of(new ClassicCanFrame(ecu, new byte[]{0x10, 76, 1, 2, 3, 4, 5, 6})));
        port.frames.add(Optional.of(new ClassicCanFrame(ecu, new byte[]{0x22, 7, 8})));
        CountDownLatch failed = new CountDownLatch(1);
        long start = System.nanoTime();
        try (PCanIoStream stream = new PCanIoStream(port, message -> failed.countDown(),
                Executors::newSingleThreadExecutor, Thread::sleep)) {
            FutureTask<byte[]> read = new FutureTask<>(() -> stream.getDataBuffer().getPacket(30_000, "CAN"));
            new Thread(read).start();
            assertTrue(failed.await(2, TimeUnit.SECONDS));
            assertNull(read.get(2, TimeUnit.SECONDS));
            assertFalse(stream.isClosed());
            // The ECU can still be waiting for block CTS when the next command is queued.
            stream.write(new byte[]{1});
            assertTrue(System.nanoTime() - start >= TimeUnit.SECONDS.toNanos(1));
        }
    }

    @Test
    void recoveryAccountsForPacedFramesAfterGap() throws Exception {
        // At STmin=100 ms, CF2 through CF8 can take another 700 ms before the CTS wait.
        String block = "isotp_flow_control_block_size";
        String pacing = "isotp_flow_control_separation_time_ms";
        String oldBlock = System.setProperty(block, "8");
        String oldPacing = System.setProperty(pacing, "100");
        try {
            ScriptedRawCanPort port = new ScriptedRawCanPort();
            CanAddress ecu = new CanAddress(VariableRegistryValues.CAN_ECU_SERIAL_TX_ID, false);
            port.frames.add(Optional.of(new ClassicCanFrame(ecu, new byte[]{0x10, 76, 1, 2, 3, 4, 5, 6})));
            port.frames.add(Optional.of(new ClassicCanFrame(ecu, new byte[]{0x22, 7, 8})));
            long start = System.nanoTime();
            try (PCanIoStream stream = new PCanIoStream(port, StatusConsumer.VOID,
                    Executors::newSingleThreadExecutor, Thread::sleep)) {
                assertNull(stream.getDataBuffer().getPacket(2000, "paced"));
                stream.write(new byte[]{1});
                assertTrue(System.nanoTime() - start >= TimeUnit.MILLISECONDS.toNanos(1700));
            }
        } finally {
            if (oldBlock == null) System.clearProperty(block); else System.setProperty(block, oldBlock);
            if (oldPacing == null) System.clearProperty(pacing); else System.setProperty(pacing, oldPacing);
        }
    }

    @Test
    void readerDoesNotTouchPortAfterStreamIsClosed() {
        ScriptedRawCanPort port = new ScriptedRawCanPort();
        List<Runnable> readers = new ArrayList<>();
        PCanIoStream stream = new PCanIoStream(port, StatusConsumer.VOID, () -> readers::add, milliseconds -> { });
        stream.close();
        readers.get(0).run();
        assertEquals(0, port.reads);
    }

    @Test
    void setInputListenerExecutorsTerminateAfterStreamCloses() throws Exception {
        List<ExecutorService> executors = new ArrayList<>();
        RawCanPort port = new EmptyRawCanPort();
        PCanIoStream stream = new PCanIoStream(port, StatusConsumer.VOID, () -> {
            ExecutorService executor = Executors.newSingleThreadExecutor();
            executors.add(executor);
            return executor;
        }, milliseconds -> { });
        try {
            stream.setInputListener(data -> { });
            stream.close();
            // Every setInputListener() obtains a one-shot ExecutorService. Once the
            // stream closes, each reader task must finish and terminate its worker.
            assertEquals(1, executors.size());
            for (ExecutorService executor : executors) {
                assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS),
                    "reader executor did not terminate after stream close");
                assertTrue(executor.isShutdown());
            }
        } finally {
            executors.forEach(ExecutorService::shutdownNow);
        }
    }

    @Test
    void readerExecutorsTerminateAcrossRepeatedCloseCycles() throws Exception {
        List<ExecutorService> executors = new ArrayList<>();
        try {
            for (int cycle = 0; cycle < 3; cycle++) {
                PCanIoStream stream = new PCanIoStream(new EmptyRawCanPort(), StatusConsumer.VOID, () -> {
                    ExecutorService executor = Executors.newSingleThreadExecutor();
                    executors.add(executor);
                    return executor;
                }, milliseconds -> { });
                stream.setInputListener(data -> { });
                stream.close();
            }

            assertEquals(3, executors.size(), "one reader per cycle owns the CAN receive queue");
            for (ExecutorService executor : executors) {
                assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS),
                    "reader executor did not terminate in repeated close cycle");
            }
        } finally {
            executors.forEach(ExecutorService::shutdownNow);
        }
    }

    @Test
    void listenerFailureReleasesPort() {
        ScriptedRawCanPort port = new ScriptedRawCanPort();
        port.frames.add(Optional.of(new ClassicCanFrame(
            new CanAddress(VariableRegistryValues.CAN_ECU_SERIAL_TX_ID, false),
            new byte[]{2, 0x12, 0x34})));
        List<Runnable> readers = new ArrayList<>();
        PCanIoStream stream = new PCanIoStream(port, StatusConsumer.VOID, () -> readers::add,
            milliseconds -> { });
        stream.setInputListener(data -> { throw new IllegalStateException("listener failed"); });
        try {
            assertThrows(IllegalStateException.class, () -> readers.get(0).run());
            // #10138: abnormal reader termination must release channel ownership.
            assertTrue(stream.isClosed());
            assertEquals(1, port.closeCalls);
        } finally {
            stream.close();
        }
    }

    @Test
    void rejectedReaderSubmissionReleasesPort() throws IOException {
        BlockingRawCanPort port = new BlockingRawCanPort();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        executor.shutdown();
        try {
            assertThrows(RejectedExecutionException.class, () ->
                new PCanIoStream(port, StatusConsumer.VOID, () -> executor, milliseconds -> { }));
            // #10138: construction fails without returning a stream, so release its port here.
            assertTrue(port.closed);
            assertEquals(1, port.closeCalls);
        } finally {
            executor.shutdownNow();
            port.close();
        }
    }

    @Test
    void singleFrameReplacesIncompleteResponse() {
        assertRecoveredReply(new byte[]{9, 10},
            new byte[]{0x10, 13, 1, 2, 3, 4, 5, 6}, new byte[]{2, 9, 10});
    }

    @Test
    void replacementFirstFrameStartsCleanResponseAndSuppressesDuplicates() {
        byte[] replacement = {0x10, 8, 9, 10, 11, 12, 13, 14};
        assertRecoveredReply(new byte[]{9, 10, 11, 12, 13, 14, 15, 16},
            new byte[]{0x10, 8, 1, 2, 3, 4, 5, 6}, replacement, replacement, new byte[]{0x21, 15, 16});
    }

    private static void assertRecoveredReply(byte[] expected, byte[]... frames) {
        ScriptedRawCanPort port = new ScriptedRawCanPort();
        port.failOnExtraRead = true;
        CanAddress ecu = new CanAddress(VariableRegistryValues.CAN_ECU_SERIAL_TX_ID, false);
        for (byte[] frame : frames) {
            port.frames.add(Optional.of(new ClassicCanFrame(ecu, frame)));
        }
        List<Runnable> readers = new ArrayList<>();
        List<byte[]> received = new ArrayList<>();
        try (PCanIoStream stream = new PCanIoStream(port, StatusConsumer.VOID, () -> readers::add, ms -> {})) {
            stream.setInputListener(data -> {
                assertFalse(stream.isClosed());
                received.add(data);
                stream.close();
            });
            readers.get(0).run();
            assertEquals(frames.length, port.reads);
            assertEquals(1, received.size());
            assertArrayEquals(expected, received.get(0));
            byte[] buffered = new byte[stream.getDataBuffer().getPendingCount()];
            stream.getDataBuffer().getData(buffered);
            assertArrayEquals(expected, buffered);
        }
    }

    @Test
    void closedStreamWakesBinaryReadWaitingForMissingByte() throws Exception {
        PCanIoStream stream = newStream(new EmptyRawCanPort());
        IncomingDataBuffer buffer = stream.getDataBuffer();
        CountDownLatch started = new CountDownLatch(1);
        FutureTask<Byte> read = new FutureTask<>(() -> {
            started.countDown();
            return buffer.readByte(30_000);
        });
        Thread worker = new Thread(read);
        worker.start();
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            stream.close();
            assertTrue(assertThrows(ExecutionException.class,
                () -> read.get(5, TimeUnit.SECONDS)).getCause() instanceof EOFException);
        } finally {
            buffer.markClosed();
            stream.close();
            worker.join(5000);
        }
    }

    private static PCanIoStream newStream(RawCanPort port) {
        return new PCanIoStream(port, StatusConsumer.VOID, () -> command -> { }, milliseconds -> { });
    }

    @SafeVarargs
    private static ConcurrentWrite startConcurrentWrite(Optional<ClassicCanFrame>... flowControls) throws Exception {
        ConcurrentRawCanPort port = new ConcurrentRawCanPort();
        port.afterFirstFrame = () -> {
            for (Optional<ClassicCanFrame> flowControl : flowControls) {
                port.incoming.add(flowControl);
            }
        };
        List<ExecutorService> executors = new ArrayList<>();
        PCanIoStream stream = new PCanIoStream(port, StatusConsumer.VOID, () -> {
            ExecutorService executor = Executors.newSingleThreadExecutor();
            executors.add(executor);
            return executor;
        }, milliseconds -> { });
        stream.setInputListener(data -> { });
        FutureTask<Void> result = new FutureTask<>(() -> {
            stream.write(new byte[]{1, 2, 3, 4, 5, 6, 7, 8});
            return null;
        });
        Thread writer = new Thread(result);
        writer.start();
        assertTrue(port.firstFrameSent.await(1, TimeUnit.SECONDS), "writer did not send First Frame");
        return new ConcurrentWrite(port, stream, result, executors);
    }

    private static ClassicCanFrame flowControlFrame(byte status, int blockSize, int separationTime) {
        return new ClassicCanFrame(new CanAddress(VariableRegistryValues.CAN_ECU_SERIAL_TX_ID, false),
            new byte[]{status, (byte) blockSize, (byte) separationTime});
    }

    private static final class ConcurrentWrite {
        final ConcurrentRawCanPort port;
        final PCanIoStream stream;
        final FutureTask<Void> result;
        final List<ExecutorService> executors;

        ConcurrentWrite(ConcurrentRawCanPort port, PCanIoStream stream, FutureTask<Void> result,
                        List<ExecutorService> executors) {
            this.port = port;
            this.stream = stream;
            this.result = result;
            this.executors = executors;
        }

        void close() throws Exception {
            stream.close();
            result.get(1, TimeUnit.SECONDS);
            for (ExecutorService executor : executors) {
                assertTrue(executor.awaitTermination(1, TimeUnit.SECONDS));
            }
        }
    }

    private static class EmptyRawCanPort implements RawCanPort {
        @Override public void open(CanAddress address) throws IOException { }
        @Override public void send(ClassicCanFrame frame) throws IOException { }
        @Override public Optional<ClassicCanFrame> receive(int timeoutMs) throws IOException { return Optional.empty(); }
        @Override public void close() throws IOException { }
    }

    private static class ScriptedRawCanPort extends EmptyRawCanPort {
        final List<Optional<ClassicCanFrame>> frames = new ArrayList<>();
        final List<ClassicCanFrame> sent = new ArrayList<>();
        Runnable onReceive = () -> { };
        int reads;
        int closeCalls;
        boolean failOnExtraRead;

        @Override public void close() {
            closeCalls++;
        }

        @Override public void send(ClassicCanFrame frame) {
            sent.add(frame);
        }

        @Override public Optional<ClassicCanFrame> receive(int timeoutMs) {
            reads++;
            onReceive.run();
            if (failOnExtraRead && frames.isEmpty() && !isClosedForTest()) {
                throw new AssertionError("scripted CAN port read past end of finite frame script");
            }
            return frames.isEmpty() ? Optional.empty() : frames.remove(0);
        }

        private boolean isClosedForTest() {
            return closeCalls > 0;
        }
    }

    private static class ConcurrentRawCanPort extends EmptyRawCanPort {
        final BlockingQueue<Optional<ClassicCanFrame>> incoming = new LinkedBlockingQueue<>();
        final List<ClassicCanFrame> sent = new ArrayList<>();
        final CountDownLatch firstFrameSent = new CountDownLatch(1);
        Runnable afterFirstFrame = () -> { };
        volatile boolean closed;
        int reads;

        @Override public synchronized void send(ClassicCanFrame frame) {
            sent.add(frame);
            if (sent.size() == 1) {
                firstFrameSent.countDown();
                afterFirstFrame.run();
            }
        }

        @Override public Optional<ClassicCanFrame> receive(int timeoutMs) throws IOException {
            reads++;
            if (closed) {
                return Optional.empty();
            }
            try {
                Optional<ClassicCanFrame> frame = incoming.poll(timeoutMs, TimeUnit.MILLISECONDS);
                return frame == null ? Optional.empty() : frame;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
        }

        @Override public void close() {
            closed = true;
        }
    }

    private static class BlockingRawCanPort extends EmptyRawCanPort {
        final CountDownLatch receiveStarted = new CountDownLatch(1);
        final List<ClassicCanFrame> sent = new ArrayList<>();
        CanAddress openAddress;
        IOException openFailure;
        IOException sendFailure;
        IOException closeFailure;
        CountDownLatch closeStarted;
        CountDownLatch allowClose;
        boolean closed;
        int closeCalls;
        int receiveCalls;

        @Override public void open(CanAddress address) throws IOException {
            if (openFailure != null) {
                throw openFailure;
            }
            openAddress = address;
        }

        @Override public void send(ClassicCanFrame frame) throws IOException {
            sent.add(frame);
            if (sendFailure != null) {
                throw sendFailure;
            }
        }

        @Override public Optional<ClassicCanFrame> receive(int timeoutMs) throws IOException {
            receiveCalls++;
            receiveStarted.countDown();
            return Optional.empty();
        }

        @Override public void close() throws IOException {
            closeCalls++;
            closed = true;
            if (closeStarted != null) {
                closeStarted.countDown();
            }
            if (allowClose != null) {
                try {
                    allowClose.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
                }
            }
            if (closeFailure != null) {
                throw closeFailure;
            }
        }
    }
}
