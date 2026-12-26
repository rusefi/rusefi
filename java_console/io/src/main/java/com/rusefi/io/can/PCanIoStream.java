package com.rusefi.io.can;

import com.devexperts.logging.Logging;
import com.opensr5.io.DataListener;
import com.rusefi.binaryprotocol.IncomingDataBuffer;
import com.rusefi.config.generated.VariableRegistryValues;
import com.rusefi.io.can.isotp.DefaultFlowControl;
import com.rusefi.io.can.isotp.IsoTpCanDecoder;
import com.rusefi.io.can.isotp.FlowControlledIsoTpConnector;
import com.rusefi.io.commands.HelloCommand;
import com.rusefi.io.serial.AbstractIoStream;
import com.rusefi.io.serial.RateCounter;
import com.rusefi.io.tcp.BinaryProtocolServer;
import com.rusefi.ui.StatusConsumer;
import com.rusefi.util.HexBinary;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static com.devexperts.logging.Logging.getLogging;
import static com.rusefi.config.generated.VariableRegistryValues.CAN_ECU_SERIAL_TX_ID;

public class PCanIoStream extends AbstractIoStream {
    private static final int INFO_SKIP_RATE = 3 - 00;
    static Logging log = getLogging(PCanIoStream.class);

    private final IncomingDataBuffer dataBuffer;
    private boolean awaitingSignatureStart; // guarded by dataBuffer
    private final RawCanPort can;
    private final StatusConsumer statusListener;
    private final Supplier<Executor> readerExecutorFactory;
    private final Sleeper sleeper;
    private volatile DataListener inputListener;
    // The ECU waits up to 1 s for block CTS after pacing the rest of the block.
    private static final int CTS_RECOVERY_MS = 1100;
    private long retryAfterNanos;

    private final RateCounter totalCounter = new RateCounter();
    private final RateCounter isoTpCounter = new RateCounter();
    // Reader-thread only. A sequence error must never leave a prefix in the binary protocol.
    private final ByteArrayOutputStream response = new ByteArrayOutputStream();
    private final IsoTpCanDecoder canDecoder = new IsoTpCanDecoder() {
        private byte[] flowControl;

        @Override
        protected void onTpFirstFrame() {
            // Keep the decoder's block counter and every CTS in this reply in sync.
            flowControl = DefaultFlowControl.configuredFlowControl(can instanceof GsUsbRawPort || can instanceof SLCANConnector);
            sendCanPacket(flowControl);
        }

        @Override
        protected void onTpBlockBoundary() {
            sendCanPacket(flowControl);
        }

        @Override
        protected int flowControlBlockSize() {
            return Byte.toUnsignedInt(flowControl[1]);
        }

        @Override
        protected boolean discardIncompleteMessage() {
            response.reset();
            return true;
        }

        @Override
        protected void onTpDecodeError(String message) {
            // Orphan tails can arrive before a valid reply. Only fail an active transfer.
            if (response.size() != 0) {
                response.reset();
                int pacingMs = remainingBlockFrames() * Byte.toUnsignedInt(flowControl[2]);
                synchronized (PCanIoStream.this) {
                    retryAfterNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(CTS_RECOVERY_MS + pacingMs);
                }
                dataBuffer.failPendingResponse();
                statusListener.logLine(can.describe() + " discarded ISO-TP response: " + message);
            }
        }
    };

    private final FlowControlledIsoTpConnector isoTpConnector = new FlowControlledIsoTpConnector(VariableRegistryValues.CAN_ECU_SERIAL_RX_ID) {
        @Override
        public void sendCanData(byte[] total) {
            sendCanPacket(total);
        }
    };
    private final CanTuningAnnouncement tuningAnnouncement = new CanTuningAnnouncement();
    private int logSkipRate;

    interface Sleeper {
        void sleep(long milliseconds) throws InterruptedException;
    }

    @Nullable
    public static PCanIoStream createStream() {
        return createStream((message) -> log.info(message));
    }

    public static PCanIoStream createStream(StatusConsumer statusListener) {
        return createStream(statusListener, new PCanRawPort());
    }

    static PCanIoStream createStream(StatusConsumer statusListener, RawCanPort can) {
        try {
            can.acceptAlso(CanTuningAnnouncement.ADDRESS);
            can.open(new CanAddress(CAN_ECU_SERIAL_TX_ID, false));
        } catch (IOException e) {
            statusListener.logLine("Error initializing " + can.describe() + ": " + e.getMessage());
            return null;
        }
        statusListener.logLine(CanTuningIds.openedMessage(can.describe()));
        return new PCanIoStream(can, statusListener);
    }

    private void sendCanPacket(byte[] payLoad) {
        if (log.debugEnabled()) {
            log.debug("-------sendIsoTp " + payLoad.length + " byte(s):");
            log.debug("Sending " + HexBinary.printHexBinary(payLoad));
        }

        try {
            can.send(new ClassicCanFrame(new CanAddress(isoTpConnector.canId(), false), payLoad));
        } catch (IOException e) {
            statusListener.logLine("Unable to write the CAN message: " + e.getMessage());
            throw new UncheckedIOException(e);
        }
    }

    private PCanIoStream(RawCanPort can, StatusConsumer statusListener) {
        this(can, statusListener,
            () -> Executors.newSingleThreadExecutor(BinaryProtocolServer.getThreadFactory("PCAN reader")),
            milliseconds -> {
                if (milliseconds > 0) {
                    Thread.sleep(milliseconds);
                }
            });
    }

    // Hardware-free test seams: use the real reader loop with a scripted port/executor.
    PCanIoStream(RawCanPort can, StatusConsumer statusListener,
                 Supplier<Executor> readerExecutorFactory, Sleeper sleeper) {
        this.can = can;
        this.statusListener = statusListener;
        this.readerExecutorFactory = readerExecutorFactory;
        this.sleeper = sleeper;
        // One reader feeds both the buffer and the optional listener.
        dataBuffer = new IncomingDataBuffer(getClass().getSimpleName(), getStreamStats());
        addCloseListener(dataBuffer::markClosed);
        startReader();
    }

    @Override
    public void write(byte[] bytes) throws IOException {
        try {
            awaitRecovery();
            isoTpConnector.write(bytes);
        } catch (IOException | RuntimeException e) {
            close();
            throw e;
        }
    }

    private synchronized void awaitRecovery() throws IOException {
        if (retryAfterNanos == 0) {
            return;
        }
        try {
            long remaining;
            while (!isClosed() && (remaining = retryAfterNanos - System.nanoTime()) > 0) {
                TimeUnit.NANOSECONDS.timedWait(this, remaining);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted during ISO-TP recovery", e);
        }
        // The reader can still receive the tail of a multi-message reply during the wait.
        dataBuffer.dropPending();
        retryAfterNanos = 0;
    }

    private void startReader() {
        Executor threadExecutor = readerExecutorFactory.get();
        try {
            threadExecutor.execute(() -> {
                try {
                    while (!isClosed()) {
                        try {
                            readOnePacket();
                        } catch (IOException e) {
                            if (!isClosed()) {
                                statusListener.logLine("Unable to read the CAN message: " + e.getMessage());
                                log.error(can.describe() + " read failed", e);
                                close();
                            }
                        }
                    }
                } finally {
                    closeStreamAndReaderExecutor(threadExecutor);
                }
            });
        } catch (RuntimeException | Error e) {
            closeStreamAndReaderExecutor(threadExecutor);
            throw e;
        }
    }

    @Override
    public void setInputListener(DataListener listener) {
        inputListener = listener;
    }

    private void closeStreamAndReaderExecutor(Executor executor) {
        try {
            // A failed decoder/listener or rejected task must not retain the native channel.
            close();
        } finally {
            if (executor instanceof ExecutorService) {
                ((ExecutorService) executor).shutdown();
            }
        }
    }

    @Nullable
    public String readSignature() throws IOException {
        synchronized (dataBuffer) {
            dataBuffer.dropPending();
            awaitingSignatureStart = true;
        }
        try {
            HelloCommand.send(this);
            return HelloCommand.getHelloResponse(dataBuffer);
        } finally {
            synchronized (dataBuffer) {
                awaitingSignatureStart = false;
            }
        }
    }

    private void readOnePacket() throws IOException {
        Optional<ClassicCanFrame> received = can.receive(100);
        if (received.isPresent()) {
            ClassicCanFrame frame = received.get();
            totalCounter.add();
            if (CanTuningAnnouncement.isAnnouncement(frame.getAddress().getId(), frame.getAddress().isExtended())) {
                tuningAnnouncement.onFrame(frame.getPayload());
                return;
            }
            if (frame.getAddress().isExtended() || frame.getAddress().getId() != CAN_ECU_SERIAL_TX_ID) {
                logSkipRate++;
                if (logSkipRate % INFO_SKIP_RATE == 0) {
                    log.info("Skipping non " + String.format("%X", CAN_ECU_SERIAL_TX_ID)
                        + " packet: " + frame.getAddress());
                    log.info("Total rate " + totalCounter.getCurrentRate() + ", isotp rate " + isoTpCounter.getCurrentRate());
                }
                return;
            }
            isoTpCounter.add();
            byte[] payload = frame.getPayload();
            if (isoTpConnector.acceptFlowControl(payload)) {
                return;
            }
            final byte[] chunk;
            try {
                chunk = canDecoder.decodePacket(payload, payload.length);
            } catch (UncheckedIOException e) {
                throw e.getCause();
            } catch (RuntimeException e) {
                // Report and drop the connection; rethrowing from the reader thread
                // would only surface as an "Exception Occurred" dialog.
                statusListener.logLine(can.describe() + " connection lost, decode failed: " + e.getMessage());
                log.warn(can.describe() + " ISO-TP decode failed, closing stream: " + e.getMessage());
                close();
                return;
            }
            if (chunk.length == 0) {
                return;
            }
            response.write(chunk, 0, chunk.length);
            if (!canDecoder.isComplete()) {
                return;
            }
            byte[] decode = response.toByteArray();
            response.reset();
            synchronized (dataBuffer) {
                // A nonempty TS signature plus framing cannot fit in a single CAN frame.
                // A late CRC footer or underrun can arrive even after the initial drain.
                if (awaitingSignatureStart && decode.length <= 7) {
                    return;
                }
                awaitingSignatureStart = false; // subsequent chunks may be short
                dataBuffer.addData(decode);
            }
            DataListener listener = inputListener;
            if (listener != null) {
                listener.onDataArrived(decode);
            }
        } else {
            try {
                // An empty receive queue returns immediately; avoid busy-spinning.
                sleeper.sleep(1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                close();
            }
        }
    }

    @Override
    public IncomingDataBuffer getDataBuffer() {
        return dataBuffer;
    }

    // Use AbstractIoStream's thread-safe isClosed() without taking this lock.
    // Otherwise, reading a response and closing the stream can each hold a lock
    // the other needs, leaving both threads stuck.
    @Override
    public synchronized void close() {
        if (isClosed()) {
            return;
        }
        isoTpConnector.close();
        try {
            // RawCanPort releases the native channel before close() returns. Do this
            // before super.close(), since close listeners may immediately reconnect.
            can.close();
        } catch (IOException e) {
            statusListener.logLine("Unable to close " + can.describe() + ": " + e.getMessage());
            log.error(can.describe() + " close failed", e);
        } finally {
            // This also makes close idempotent if a close listener throws.
            super.close();
            notifyAll();
        }
    }

    @Override
    public String toString() {
        return "PCanIoStream{" +
            "totalCounter=" + totalCounter +
            '}';
    }
}
