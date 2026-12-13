package com.rusefi.io.can;

import com.devexperts.logging.Logging;
import com.opensr5.io.DataListener;
import com.rusefi.binaryprotocol.IncomingDataBuffer;
import com.rusefi.util.HexBinary;
import com.rusefi.io.IoStream;
import com.rusefi.io.can.isotp.IsoTpCanDecoder;
import com.rusefi.io.can.isotp.FlowControlledIsoTpConnector;
import com.rusefi.io.can.isotp.DefaultFlowControl;
import com.rusefi.io.serial.AbstractIoStream;
import com.rusefi.io.tcp.BinaryProtocolServer;
import org.jetbrains.annotations.Nullable;
import tel.schich.javacan.CanFrame;
import tel.schich.javacan.RawCanChannel;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.devexperts.logging.Logging.getLogging;
import static com.rusefi.config.generated.VariableRegistryValues.*;

public class SocketCANIoStream extends AbstractIoStream {
    static Logging log = getLogging(SocketCANIoStream.class);
    private final IncomingDataBuffer dataBuffer;
    private final RawCanChannel socket;
    private final AtomicBoolean closeStarted = new AtomicBoolean();
    private final ExecutorService readerExecutor;

    private final IsoTpCanDecoder canDecoder = new IsoTpCanDecoder() {
        @Override
        protected void onTpFirstFrame() {
            sendCanPacket(DefaultFlowControl.configuredFlowControl());
        }

        @Override
        protected int flowControlBlockSize() {
            return DefaultFlowControl.configuredBlockSize();
        }

        @Override
        protected void onTpDecodeError(String message) {
            throw new UncheckedIOException(new IOException(message));
        }
    };

    private final CanTuningAnnouncement tuningAnnouncement = new CanTuningAnnouncement();

    private final FlowControlledIsoTpConnector isoTpConnector = new FlowControlledIsoTpConnector(CAN_ECU_SERIAL_RX_ID) {
        @Override
        public void sendCanData(byte[] total) {
            sendCanPacket(total);
        }
    };

    private void sendCanPacket(byte[] total) {
        if (log.debugEnabled()){
            log.debug("-------sendIsoTp " + total.length + " byte(s):");
        }

        if (log.debugEnabled()){
            log.debug("Sending " + HexBinary.printHexBinary(total));
        }

        SocketCANHelper.send(isoTpConnector.canId(), total, socket);
    }

    public SocketCANIoStream() {
        this(SocketCANHelper.deviceName());
    }

    private SocketCANIoStream(String device) {
        this(SocketCANHelper.createSocket(device), Executors.newSingleThreadExecutor(BinaryProtocolServer.getThreadFactory("SocketCAN reader")));
    }

    SocketCANIoStream(RawCanChannel socket, ExecutorService readerExecutor) {
        this.socket = socket;
        this.readerExecutor = readerExecutor;
        // buffer could only be created once socket variable is not null due to callback
        dataBuffer = createDataBuffer();
    }

    @Nullable
    public static SocketCANIoStream create() {
        return create(SocketCANHelper.deviceName());
    }

    static SocketCANIoStream create(String device) {
        SocketCANIoStream stream = new SocketCANIoStream(device);
        log.info(CanTuningIds.openedMessage("SocketCAN " + device));
        return stream;
    }

    @Override
    public void write(byte[] bytes) throws IOException {
        try {
            isoTpConnector.write(bytes);
        } catch (IOException | RuntimeException e) {
            close();
            throw e;
        }
    }

    @Override
    public void setInputListener(DataListener listener) {
        readerExecutor.execute(() -> {
            try {
                while (!closeStarted.get()) {
                    readOnePacket(listener);
                }
            } catch (IOException | RuntimeException e) {
                if (!closeStarted.get()) {
                    log.warn("SocketCAN reader failed, closing stream", e);
                }
            } finally {
                close();
            }
        });
    }

    void readOnePacket(DataListener listener) throws IOException {
        CanFrame rx = SocketCANHelper.readFrame(socket);
        if (rx.isRemoteTransmissionRequest() || rx.isError() || rx.isFDFrame()) {
            return;
        }
        if (CanTuningAnnouncement.isAnnouncement(rx.getId(), rx.isExtended())) {
            tuningAnnouncement.onFrame(SocketCANHelper.payloadOf(rx));
            return;
        }
        if (rx.isExtended() || rx.getId() != CAN_ECU_SERIAL_TX_ID) {
            if (log.debugEnabled()) {
                log.debug(String.format("Skipping raw CAN ID 0x%X, expected standard ID 0x%X", rx.getRawId(), CAN_ECU_SERIAL_TX_ID));
            }
            return;
        }
        byte[] payload = SocketCANHelper.payloadOf(rx);
        if (isoTpConnector.acceptFlowControl(payload)) {
            return;
        }
        byte[] decode = canDecoder.decodePacket(payload, payload.length);
        listener.onDataArrived(decode);
    }

    @Override
    public void close() {
        if (!closeStarted.compareAndSet(false, true)) {
            return;
        }
        isoTpConnector.close();
        try {
            socket.close();
        } catch (IOException e) {
            log.warn("Error closing SocketCAN channel", e);
        } finally {
            try {
                super.close();
            } finally {
                readerExecutor.shutdownNow();
            }
        }
    }

    @Override
    public IncomingDataBuffer getDataBuffer() {
        return dataBuffer;
    }

    public static IoStream createStream() {
        return new SocketCANIoStream();
    }
}
