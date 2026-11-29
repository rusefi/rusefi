package com.rusefi.io.tcp;

import com.rusefi.Timeouts;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.config.generated.Integration;
import com.rusefi.io.IoStream;
import com.rusefi.io.LinkManager;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import static com.rusefi.config.generated.VariableRegistryValues.TS_PROTOCOL;

/**
 * Local, read-only ECU access for a second Console. The owning LinkManager's communication
 * executor remains the only reader/writer of the ECU stream. This is not a flash transport.
 */
public final class LocalReadOnlyEcuServer implements Closeable {
    private static final int MAX_REQUEST_BYTES = 4096;
    private final ServerSocketReference listener;
    private final AtomicReference<Socket> client = new AtomicReference<>();
    private final AtomicReference<IoStream> observedEcuStream = new AtomicReference<>();

    public LocalReadOnlyEcuServer(LinkManager owner, int port) throws IOException {
        listener = BinaryProtocolServer.tcpServerSocket(socket -> () -> {
            if (!client.compareAndSet(null, socket)) {
                closeSocket(socket);
                return;
            }
            try (Socket accepted = socket; TcpIoStream peer = new TcpIoStream("[local support] ", accepted)) {
                Thread handler = Thread.currentThread();
                peer.addCloseListener(handler::interrupt);
                BinaryProtocol ecu = owner.getBinaryProtocol();
                if (ecu == null || ecu.isClosed() || ecu.getControllerConfiguration() == null) {
                    return;
                }
                IoStream ecuStream = ecu.getStream();
                if (observedEcuStream.getAndSet(ecuStream) != ecuStream) {
                    ecuStream.addCloseListener(() -> {
                        if (observedEcuStream.get() == ecuStream) {
                            closeSocket(client.get());
                        }
                    });
                }
                while (!accepted.isClosed() && owner.getBinaryProtocol() == ecu && !ecu.isClosed()) {
                    int size = BinaryProtocolServer.getPacketLength(peer.getDataBuffer(), () -> {
                        peer.write(TS_PROTOCOL.getBytes());
                        peer.flush();
                    });
                    if (size == 0) {
                        continue; // the unframed protocol-version query was answered locally
                    }
                    if (size < 0 || size > MAX_REQUEST_BYTES) {
                        return;
                    }
                    byte[] request = BinaryProtocolServer.getPacketContent(peer.getDataBuffer(), size);
                    byte opcode = request[0];
                    if (!isReadOnly(opcode)) {
                        return; // never acknowledge a write, burn, execute, or unknown command
                    }
                    byte[] arguments = new byte[request.length - 1];
                    System.arraycopy(request, 1, arguments, 0, arguments.length);
                    Future<byte[]> response = owner.COMMUNICATION_EXECUTOR.submit(() -> {
                        if (owner.getBinaryProtocol() != ecu || ecu.isClosed()) {
                            return null;
                        }
                        return ecu.executeCommand((char) (opcode & 0xff), arguments, "local support read");
                    });
                    byte[] reply = response.get(Timeouts.COMMAND_TIMEOUT_SEC, TimeUnit.SECONDS);
                    if (reply == null) {
                        return;
                    }
                    peer.sendPacket(reply);
                }
            } catch (IOException | InterruptedException | ExecutionException | TimeoutException e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
            } finally {
                client.compareAndSet(socket, null);
            }
        }, port, "local support", ignored -> {},
            p -> new ServerSocket(p, 1, InetAddress.getByName("127.0.0.1")));
    }

    private static boolean isReadOnly(byte opcode) {
        return opcode == Integration.TS_HELLO_COMMAND
            || opcode == Integration.TS_GET_FIRMWARE_VERSION
            || opcode == Integration.TS_CRC_CHECK_COMMAND
            || opcode == Integration.TS_CRC32_CHECK_COMMAND
            || opcode == Integration.TS_READ_COMMAND
            || opcode == Integration.TS_READ32_COMMAND
            || opcode == Integration.TS_OUTPUT_COMMAND
            || opcode == Integration.TS_GET_TEXT
            || opcode == Integration.TS_GET_CONFIG_ERROR;
    }

    public int getLocalPort() {
        return listener.getLocalPort();
    }

    @Override
    public void close() {
        listener.close();
        closeSocket(client.getAndSet(null));
    }

    private static void closeSocket(Socket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }
}
