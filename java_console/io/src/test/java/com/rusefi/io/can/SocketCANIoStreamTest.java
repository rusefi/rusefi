package com.rusefi.io.can;

import org.junit.jupiter.api.Test;
import org.mockito.stubbing.OngoingStubbing;
import tel.schich.javacan.CanFrame;
import tel.schich.javacan.RawCanChannel;

import java.io.IOException;
import java.util.ArrayList;
import java.util.IllegalFormatConversionException;
import java.util.List;
import java.util.concurrent.ExecutorService;

import static com.rusefi.config.generated.VariableRegistryValues.CAN_ECU_SERIAL_TX_ID;
import static org.junit.jupiter.api.Assertions.*;
import static tel.schich.javacan.CanId.EFF_FLAG;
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
    void wrongSequenceCurrentlyLeavesAbandonedPrefixInNextResponse() throws IOException {
        assertMixedResponse(new byte[]{0x22, 7, 8}, new byte[]{2, 9, 10});
    }

    @Test
    void singleFrameCurrentlyAppendsToAbandonedResponse() throws IOException {
        assertMixedResponse(new byte[]{2, 9, 10});
    }

    @Test
    void replacementFirstFrameCurrentlyAppendsToAbandonedResponse() throws IOException {
        try (ReaderFixture reader = new ReaderFixture()) {
            reader.script(new byte[]{0x10, 8, 1, 2, 3, 4, 5, 6},
                new byte[]{0x10, 8, 9, 10, 11, 12, 13, 14}, new byte[]{0x21, 15, 16});
            reader.tasks.get(0).run();
            assertArrayEquals(new byte[]{1, 2, 3, 4, 5, 6, 9, 10, 11, 12, 13, 14, 15, 16},
                reader.bufferedBytes());
        }
    }

    private static void assertMixedResponse(byte[]... subsequentFrames) throws IOException {
        try (ReaderFixture reader = new ReaderFixture()) {
            byte[][] frames = new byte[subsequentFrames.length + 1][];
            frames[0] = new byte[]{0x10, 8, 1, 2, 3, 4, 5, 6};
            System.arraycopy(subsequentFrames, 0, frames, 1, subsequentFrames.length);
            reader.script(frames);
            reader.tasks.get(0).run();
            assertArrayEquals(new byte[]{1, 2, 3, 4, 5, 6, 9, 10}, reader.bufferedBytes());
        }
    }

    @Test
    void unknownFrameCurrentlyTerminatesReaderWithOpenSocket() throws IOException {
        try (ReaderFixture reader = new ReaderFixture()) {
            reader.script(new byte[]{0x40});
            assertEquals("Unknown frame type", assertThrows(IllegalStateException.class,
                reader.tasks.get(0)::run).getMessage());
            assertFalse(reader.stream.isClosed());
            verify(reader.socket, never()).close();
        }
    }

    @Test
    void flowControlWriteFailureCurrentlyTerminatesReaderWithOpenSocket() throws IOException {
        try (ReaderFixture reader = new ReaderFixture()) {
            reader.script(new byte[]{0x10, 8, 1, 2, 3, 4, 5, 6});
            IOException error = new IOException("flow control write failed");
            when(reader.socket.write(any(CanFrame.class))).thenThrow(error);
            assertSame(error, assertThrows(IllegalStateException.class, reader.tasks.get(0)::run).getCause());
            assertFalse(reader.stream.isClosed());
            verify(reader.socket, never()).close();
        }
    }

    @Test
    void debugLoggingCurrentlyTerminatesReaderOnValidFrame() throws IOException {
        boolean previous = SocketCANIoStream.log.debugEnabled();
        try (ReaderFixture reader = new ReaderFixture()) {
            reader.script(new byte[]{1, 42});
            SocketCANIoStream.log.configureDebugEnabled(true);
            assertThrows(IllegalFormatConversionException.class, reader.tasks.get(0)::run);
            assertFalse(reader.stream.isClosed());
            assertArrayEquals(new byte[0], reader.bufferedBytes());
        } finally {
            SocketCANIoStream.log.configureDebugEnabled(previous);
        }
    }

    @Test
    void closeListenerFailureCurrentlyLeaksSocketAndExecutor() throws IOException {
        try (ReaderFixture reader = new ReaderFixture()) {
            reader.stream.addCloseListener(() -> { throw new IllegalStateException("listener"); });
            assertThrows(IllegalStateException.class, reader.stream::close);
            assertTrue(reader.stream.isClosed());
            verify(reader.socket, never()).close();
            verify(reader.executor, never()).shutdownNow();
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
    void extendedDataFrameCurrentlyEntersStandardTuningBuffer() throws IOException {
        try (ReaderFixture reader = new ReaderFixture()) {
            when(reader.socket.read()).thenReturn(CanFrame.create(EFF_FLAG | CAN_ECU_SERIAL_TX_ID,
                CanFrame.FD_NO_FLAGS, new byte[]{1, 42})).thenThrow(new IOException("end of test input"));
            reader.tasks.get(0).run();
            assertArrayEquals(new byte[]{42}, reader.bufferedBytes());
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
        assertClearToSendReleasesSender(CAN_ECU_SERIAL_TX_ID);
    }

    @Test
    void extendedClearToSendCurrentlyReleasesStandardIdWriter() throws IOException {
        assertClearToSendReleasesSender(EFF_FLAG | CAN_ECU_SERIAL_TX_ID);
    }

    private static void assertClearToSendReleasesSender(int rawId) throws IOException {
        RawCanChannel socket = mock(RawCanChannel.class);
        SocketCANIoStream stream = new SocketCANIoStream(socket, mock(ExecutorService.class));
        try {
            when(socket.read()).thenReturn(CanFrame.create(rawId,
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
}
