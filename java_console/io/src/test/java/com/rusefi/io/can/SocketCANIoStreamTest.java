package com.rusefi.io.can;

import org.junit.jupiter.api.Test;
import org.mockito.stubbing.OngoingStubbing;
import tel.schich.javacan.CanFrame;
import tel.schich.javacan.CanId;
import tel.schich.javacan.RawCanChannel;

import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static com.rusefi.config.generated.VariableRegistryValues.CAN_ECU_SERIAL_TX_ID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SocketCANIoStreamTest {
    // Run the same long-lived task that the constructor submits, with a finite script.
    private static class ReaderFixture implements AutoCloseable {
        final RawCanChannel socket = mock(RawCanChannel.class);
        final ExecutorService executor = mock(ExecutorService.class);
        final List<Runnable> tasks = new ArrayList<>();
        final SocketCANIoStream stream;

        ReaderFixture() {
            doAnswer(call -> tasks.add(call.getArgument(0))).when(executor).execute(any());
            stream = new SocketCANIoStream(socket, executor);
        }

        void script(byte[]... payloads) throws IOException {
            OngoingStubbing<CanFrame> reads = when(socket.read());
            for (byte[] payload : payloads) {
                reads = reads.thenReturn(CanFrame.create(CAN_ECU_SERIAL_TX_ID, CanFrame.FD_NO_FLAGS, payload));
            }
            reads.thenThrow(new IOException("end of test input"));
        }

        byte[] bufferedBytes() {
            byte[] result = new byte[stream.getDataBuffer().getPendingCount()];
            stream.getDataBuffer().getData(result);
            return result;
        }

        @Override
        public void close() {
            stream.close();
        }
    }

    @Test
    void wrongSequenceClosesStreamBeforeNextResponse() throws IOException {
        assertInterruptedResponse(new byte[]{0x22, 7, 8});
    }

    @Test
    void singleFrameDuringSegmentedResponseClosesStream() throws IOException {
        assertInterruptedResponse(new byte[]{2, 9, 10});
    }

    @Test
    void replacementFirstFrameDuringSegmentedResponseClosesStream() throws IOException {
        assertInterruptedResponse(new byte[]{0x10, 8, 9, 10, 11, 12, 13, 14});
    }

    private static void assertInterruptedResponse(byte[] interruption) throws IOException {
        try (ReaderFixture reader = new ReaderFixture()) {
            reader.script(new byte[]{0x10, 8, 1, 2, 3, 4, 5, 6}, interruption, new byte[]{2, 42, 43});
            reader.tasks.get(0).run();
            assertTrue(reader.stream.isClosed());
            verify(reader.socket, times(2)).read();
            verify(reader.socket).close();
            assertArrayEquals(new byte[]{1, 2, 3, 4, 5, 6}, reader.bufferedBytes());
        }
    }

    @Test
    void unknownFrameClosesReaderAndFailsPendingFlowControlWait() throws IOException {
        try (ReaderFixture reader = new ReaderFixture()) {
            reader.script(new byte[]{0x40});
            // The write has armed its flow-control wait when the first frame reaches the socket.
            when(reader.socket.write(any(CanFrame.class))).thenAnswer(call -> {
                reader.tasks.get(0).run();
                return reader.socket;
            });
            IOException failure = assertThrows(IOException.class, () -> reader.stream.write(new byte[8]));
            assertTrue(failure.getMessage().contains("closed during Flow Control wait"));
            assertTrue(reader.stream.isClosed());
            verify(reader.socket).read();
            verify(reader.socket).close();
            verify(reader.executor).shutdownNow();
        }
    }

    @Test
    void flowControlWriteFailureClosesReaderAndWakesBinaryRead() throws IOException {
        try (ReaderFixture reader = new ReaderFixture()) {
            reader.script(new byte[]{0x10, 8, 1, 2, 3, 4, 5, 6});
            IOException error = new IOException("flow control write failed");
            when(reader.socket.write(any(CanFrame.class))).thenThrow(error);
            FutureTask<Byte> read = new FutureTask<>(
                () -> reader.stream.getDataBuffer().readByte(30_000));
            Thread waiter = new Thread(read);
            waiter.start();
            try {
                reader.tasks.get(0).run();
                assertTrue(reader.stream.isClosed());
                assertTrue(assertThrows(ExecutionException.class,
                    () -> read.get(2, TimeUnit.SECONDS)).getCause() instanceof EOFException);
                verify(reader.socket).read();
                verify(reader.socket).close();
                verify(reader.executor).shutdownNow();
            } finally {
                read.cancel(true);
            }
        }
    }

    @Test
    void debugLoggingAllowsConsecutiveValidReads() throws IOException {
        boolean previous = SocketCANIoStream.log.debugEnabled();
        try (ReaderFixture reader = new ReaderFixture()) {
            reader.script(new byte[]{1, 42}, new byte[]{1, 43});
            SocketCANIoStream.log.configureDebugEnabled(true);
            reader.tasks.get(0).run();
            assertArrayEquals(new byte[]{42, 43}, reader.bufferedBytes());
        } finally {
            SocketCANIoStream.log.configureDebugEnabled(previous);
        }
    }

    @Test
    void throwingCloseListenerStillReleasesSocketAndExecutor() throws IOException {
        try (ReaderFixture reader = new ReaderFixture()) {
            reader.stream.addCloseListener(() -> { throw new IllegalStateException("listener"); });
            assertThrows(IllegalStateException.class, reader.stream::close);
            assertTrue(reader.stream.isClosed());
            verify(reader.socket).close();
            verify(reader.executor).shutdownNow();
        }
    }

    @Test
    void listenerRegisteredAfterConstructionCurrentlyMissesBufferedInput() throws IOException {
        try (ReaderFixture reader = new ReaderFixture()) {
            List<byte[]> delivered = new ArrayList<>();
            reader.stream.setInputListener(delivered::add);
            reader.script(new byte[]{1, 42});
            for (Runnable task : reader.tasks) {
                task.run(); // single-thread executor runs tasks in submission order
            }
            assertArrayEquals(new byte[]{42}, reader.bufferedBytes());
            assertTrue(delivered.isEmpty());
        }
    }

    @Test
    void onlyStandardClassicDataFramesEnterTuningBuffer() throws IOException {
        try (ReaderFixture reader = new ReaderFixture()) {
            byte[] other = {1, 42};
            CanFrame announcement = CanFrame.createExtended(CanTuningAnnouncement.ADDRESS.getId(),
                CanFrame.FD_NO_FLAGS, new byte[]{0x20, 7, 0, 0, 0x10, 7, 0, 0});
            when(reader.socket.read()).thenReturn(
                CanFrame.createExtended(CAN_ECU_SERIAL_TX_ID, CanFrame.FD_NO_FLAGS, other),
                CanFrame.createRaw(CanId.RTR_FLAG | CAN_ECU_SERIAL_TX_ID, CanFrame.FD_NO_FLAGS, other, 0, other.length),
                CanFrame.createRaw(CanId.ERR_FLAG | CAN_ECU_SERIAL_TX_ID, CanFrame.FD_NO_FLAGS, other, 0, other.length),
                CanFrame.create(CAN_ECU_SERIAL_TX_ID, CanFrame.FD_NO_FLAGS, Arrays.copyOf(other, 12)),
                announcement,
                CanFrame.create(CAN_ECU_SERIAL_TX_ID, CanFrame.FD_NO_FLAGS, new byte[]{1, 43}))
                .thenThrow(new IOException("end of test input"));
            reader.tasks.get(0).run();
            assertArrayEquals(new byte[]{43}, reader.bufferedBytes());
        }
    }

    @Test
    void segmentedRequestStopsAtFirstFrameWithoutFlowControl() throws IOException {
        RawCanChannel socket = mock(RawCanChannel.class);
        SocketCANIoStream stream = new SocketCANIoStream(socket, mock(ExecutorService.class));
        try {
            assertThrows(IOException.class, () -> stream.write(new byte[11]));
            verify(socket, times(1)).write(any(CanFrame.class));
        } finally {
            stream.close();
        }
    }

    @Test
    void clearToSendArrivingDuringFirstFrameWriteReleasesSender() throws IOException {
        RawCanChannel socket = mock(RawCanChannel.class);
        SocketCANIoStream stream = new SocketCANIoStream(socket, mock(ExecutorService.class));
        try {
            when(socket.read()).thenReturn(CanFrame.create(CAN_ECU_SERIAL_TX_ID,
                CanFrame.FD_NO_FLAGS, new byte[]{0x30, 0, 0}));
            when(socket.write(any(CanFrame.class))).thenAnswer(call -> {
                stream.readOnePacket(bytes -> { throw new AssertionError("CTS reached the input buffer"); });
                return socket;
            }).thenReturn(socket);
            stream.write(new byte[11]);
            verify(socket, times(2)).write(any(CanFrame.class));
        } finally {
            stream.close();
        }
    }

    @Test
    void extendedClearToSendCannotReleaseStandardIdWriter() throws IOException {
        try (ReaderFixture reader = new ReaderFixture()) {
            when(reader.socket.read()).thenReturn(
                CanFrame.createExtended(CAN_ECU_SERIAL_TX_ID, CanFrame.FD_NO_FLAGS, new byte[]{0x30, 0, 0}),
                CanFrame.create(CAN_ECU_SERIAL_TX_ID, CanFrame.FD_NO_FLAGS, new byte[]{0x32, 0, 0}));
            when(reader.socket.write(any(CanFrame.class))).thenAnswer(call -> {
                reader.stream.readOnePacket(reader.stream.getDataBuffer()::addData);
                reader.stream.readOnePacket(reader.stream.getDataBuffer()::addData);
                return reader.socket;
            }).thenReturn(reader.socket);
            // The standard abort should determine the result even though an extended CTS arrived first.
            IOException failure = assertThrows(IOException.class, () -> reader.stream.write(new byte[11]));
            assertEquals("ECU aborted ISO-TP transfer", failure.getMessage());
            verify(reader.socket).write(any(CanFrame.class));
            assertArrayEquals(new byte[0], reader.bufferedBytes());
        }
    }
}
