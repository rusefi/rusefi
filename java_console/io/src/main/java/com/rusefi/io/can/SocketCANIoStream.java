package com.rusefi.io.can;

import com.devexperts.logging.Logging;
import com.opensr5.io.DataListener;
import com.rusefi.binaryprotocol.IncomingDataBuffer;
import com.rusefi.uds.CanConnector;
import com.rusefi.util.HexBinary;
import com.rusefi.io.IoStream;
import com.rusefi.io.can.isotp.IsoTpCanDecoder;
import com.rusefi.io.can.isotp.FlowControlledIsoTpConnector;
import com.rusefi.io.can.isotp.DefaultFlowControl;
import com.rusefi.io.serial.AbstractIoStream;
import com.rusefi.io.tcp.BinaryProtocolServer;
import org.jetbrains.annotations.Nullable;
import tel.schich.javacan.RawCanChannel;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.devexperts.logging.Logging.getLogging;
import static com.rusefi.config.generated.VariableRegistryValues.*;

public class SocketCANIoStream extends AbstractIoStream {
    static Logging log = getLogging(SocketCANIoStream.class);
    private final IncomingDataBuffer dataBuffer;
    private final RawCanChannel socket;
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
        this(SocketCANHelper.createSocket(), Executors.newSingleThreadExecutor(BinaryProtocolServer.getThreadFactory("SocketCAN reader")));
    }

    SocketCANIoStream(RawCanChannel socket, ExecutorService readerExecutor) {
        this.socket = socket;
        this.readerExecutor = readerExecutor;
        // buffer could only be created once socket variable is not null due to callback
        dataBuffer = createDataBuffer();
    }

    @Nullable
    public static SocketCANIoStream create() {
        SocketCANIoStream stream = new SocketCANIoStream();
        log.info(CanTuningIds.openedMessage("SocketCAN " + SocketCANHelper.deviceName()));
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
            while (!isClosed()) {
                readOnePacket(listener);
            }
        });
    }

    void readOnePacket(DataListener listener) {
        try {
            CanConnector.CanPacket rx = SocketCANHelper.read(socket);
            // A 29-bit value: only an extended frame can carry this ID.
            if (rx.id() == CanTuningAnnouncement.ADDRESS.getId()) {
                tuningAnnouncement.onFrame(rx.payload());
                return;
            }
            if (rx.id() != CAN_ECU_SERIAL_TX_ID) {
                if (log.debugEnabled())
                    log.debug("Skipping non " + String.format("%X", CAN_ECU_SERIAL_TX_ID) + " packet: " + String.format("%X", rx.id()));
                return;
            }
            if (isoTpConnector.acceptFlowControl(rx.payload())) {
                return;
            }
            byte[] decode = canDecoder.decodePacket(rx.payload());
            listener.onDataArrived(decode);
        } catch (IOException | UncheckedIOException e) {
            if (isClosed())
                return;
            log.warn("SocketCAN read failed, closing stream: " + e.getMessage());
            close();
        }
    }

    @Override
    public void close() {
        if (isClosed())
            return;

        isoTpConnector.close();
        super.close();
        try {
            socket.close();
        } catch (IOException e) {
            log.warn("Error closing SocketCAN channel", e);
        }
        readerExecutor.shutdownNow();
    }

    @Override
    public IncomingDataBuffer getDataBuffer() {
        return dataBuffer;
    }

    public static IoStream createStream() {
        return new SocketCANIoStream();
    }
}
