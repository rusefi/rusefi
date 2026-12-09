package com.rusefi.io.tcp;

import com.rusefi.io.IoStream;
import com.rusefi.io.LinkManager;
import com.rusefi.io.can.PCanIoStream;
import com.rusefi.io.can.SLCANConnector;
import com.rusefi.io.can.SocketCANIoStream;
import com.rusefi.ui.StatusConsumer;

import java.io.Closeable;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicLong;

/**
 * [tag:can_tcp_proxy] CAN bus ECU to TCP/IP bridge: TunerStudio has no CAN transport, so it connects
 * to a local TCP port and every request is relayed to the ECU through the CAN adapter. The bridge
 * owns the ECU stream; nothing else may talk to that adapter while it runs.
 */
public final class CanTcpProxy implements Closeable {
    private static final int SLCAN_BITRATE_500K = 6;
    /** SocketCANHelper reads the interface name from this property on every open */
    private static final String SOCKET_CAN_DEVICE_PROPERTY = "CAN_DEVICE_NAME";

    private final IoStream ecu;
    private final ServerSocketReference server;
    private final AtomicLong bytesToEcu = new AtomicLong();
    private final AtomicLong bytesFromEcu = new AtomicLong();
    private final AtomicLong requests = new AtomicLong();

    private CanTcpProxy(IoStream ecu, int tcpPort, StatusConsumer status) throws IOException {
        this.ecu = ecu;
        server = BinaryProtocolProxy.createProxy(ecu, tcpPort, new BinaryProtocolProxy.ClientApplicationActivityListener() {
            @Override
            public void onActivity(BinaryProtocolServer.Packet clientRequest) {
                requests.incrementAndGet();
                bytesToEcu.addAndGet(clientRequest.getPacket().length);
            }

            @Override
            public void onResponse(BinaryProtocolServer.Packet controllerResponse) {
                bytesFromEcu.addAndGet(controllerResponse.getPacket().length);
            }
        }, status);
    }

    /**
     * @param tcpPort local port to listen on, 0 for any free one
     */
    public static CanTcpProxy start(IoStream ecu, int tcpPort, StatusConsumer status) throws IOException {
        return new CanTcpProxy(ecu, tcpPort, status);
    }

    /**
     * @param port {@link LinkManager#PCAN}, {@link LinkManager#SOCKET_CAN} optionally followed by
     *             ":" and an interface name, or an {@link LinkManager#SLCAN_PREFIX} serial port
     */
    public static IoStream openCanStream(String port) throws IOException {
        IoStream stream;
        if (LinkManager.PCAN.equals(port)) {
            stream = PCanIoStream.createStream();
        } else if (LinkManager.isSlcanPort(port)) {
            stream = SLCANConnector.createStream(port.substring(LinkManager.SLCAN_PREFIX.length()), SLCAN_BITRATE_500K);
        } else if (port.startsWith(LinkManager.SOCKET_CAN + ":")) {
            System.setProperty(SOCKET_CAN_DEVICE_PROPERTY, port.substring(LinkManager.SOCKET_CAN.length() + 1));
            try {
                stream = SocketCANIoStream.createStream();
            } finally {
                System.clearProperty(SOCKET_CAN_DEVICE_PROPERTY);
            }
        } else if (LinkManager.SOCKET_CAN.equals(port)) {
            stream = SocketCANIoStream.createStream();
        } else {
            throw new IllegalArgumentException("Not a CAN port: " + port);
        }
        if (stream == null) {
            throw new IOException("Error opening " + port);
        }
        return stream;
    }

    public int getLocalPort() {
        return server.getLocalPort();
    }

    /** Request payload bytes relayed to the ECU since the bridge started. */
    public long getBytesToEcu() {
        return bytesToEcu.get();
    }

    /** Response payload bytes relayed from the ECU since the bridge started. */
    public long getBytesFromEcu() {
        return bytesFromEcu.get();
    }

    public long getRequestCount() {
        return requests.get();
    }

    /** True once the CAN adapter or the ECU is gone: the bridge cannot relay any more. */
    public boolean isEcuClosed() {
        return ecu.isClosed();
    }

    @Override
    public void close() {
        server.close();
        ecu.close();
    }
}
