package com.rusefi.proxy.client;

import com.rusefi.BackendTestHelper;
import com.rusefi.TestHelper;
import com.rusefi.Timeouts;
import com.rusefi.config.generated.Integration;
import com.rusefi.config.generated.VariableRegistryValues;
import com.rusefi.io.IoStream;
import com.rusefi.io.commands.GetOutputsCommand;
import com.rusefi.io.commands.HelloCommand;
import com.rusefi.io.tcp.BinaryProtocolServer;
import com.rusefi.io.tcp.ServerSocketReference;
import com.rusefi.io.tcp.TcpIoStream;
import com.rusefi.server.ApplicationRequest;
import com.rusefi.server.SessionDetails;
import com.rusefi.tools.online.ProxyClient;
import com.rusefi.ui.StatusConsumer;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.MalformedURLException;
import java.net.Socket;
import java.nio.ByteOrder;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.rusefi.TestHelper.*;
import static com.rusefi.Timeouts.SECOND;
import static com.rusefi.binaryprotocol.BinaryProtocol.findCommand;
import static com.rusefi.binaryprotocol.BinaryProtocol.sleep;
import static com.rusefi.config.generated.Integration.TS_PROTOCOL;
import static com.rusefi.io.tcp.BinaryProtocolServer.getPacketLength;
import static com.rusefi.io.tcp.TcpConnector.LOCALHOST;
import static com.rusefi.core.FileUtil.close;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Authenticator: the process on the tuner's side, here with a mock instead of the backend
 */
public class LocalApplicationProxyTest {
    @BeforeEach
    public void setup() throws MalformedURLException {
        BackendTestHelper.commonServerTest();
    }

    private static ApplicationRequest createRequest() {
        SessionDetails sessionDetails = TestHelper.createTestSession(TEST_TOKEN_1, VariableRegistryValues.TS_SIGNATURE);
        return new ApplicationRequest(sessionDetails, BackendTestHelper.createTestUserResolver().apply(TEST_TOKEN_1));
    }

    @Test
    public void testDisconnectCallback() throws IOException, InterruptedException {
        CountDownLatch backendCreated = new CountDownLatch(1);
        ServerSocketReference mockBackend = BinaryProtocolServer.tcpServerSocket(0, "localAppTest", socket -> () -> {
            sleep(Timeouts.SECOND);
            close(socket);
        }, parameter -> backendCreated.countDown(), StatusConsumer.ANONYMOUS);
        assertLatch(backendCreated);
        LocalApplicationProxyContext context = createLocalApplicationProxy(mockBackend.getLocalPort());

        CountDownLatch disconnected = new CountDownLatch(1);
        ServerSocketReference authenticator = LocalApplicationProxy.startAndRun(context, createRequest(), -1, (String message) -> disconnected.countDown(), LocalApplicationProxy.ConnectionListener.VOID);

        assertLatch(disconnected);
        authenticator.close();
        mockBackend.close();
    }

    @Test
    public void testIncompatibleBackend() {
        LocalApplicationProxyContext context = new LocalApplicationProxyContextImpl() {
            @Override
            public String executeGet(String url) {
                return "0.0001";
            }

            @Override
            public int authenticatorPort() {
                return 0;
            }
        };
        assertEquals(LocalApplicationProxy.SERVER_PORT_FOR_APPLICATIONS, context.serverPortForRemoteApplications());
        assertThrows(IncompatibleBackendException.class, () -> LocalApplicationProxy.startAndRun(context, createRequest(), -1,
            TcpIoStream.DisconnectListener.VOID, LocalApplicationProxy.ConnectionListener.VOID));
    }

    @Test
    public void testCommandProtocol() throws IOException, InterruptedException {
        CountDownLatch gaugePokes = new CountDownLatch(3);

        try (ServerSocketReference mockBackend = createMockBackend(gaugePokes)) {
            LocalApplicationProxyContext context = createLocalApplicationProxy(mockBackend.getLocalPort());
            ApplicationRequest applicationRequest = createRequest();
            AtomicBoolean connected = new AtomicBoolean();

            try (ServerSocketReference authenticator = LocalApplicationProxy.startAndRun(context, applicationRequest, -1, TcpIoStream.DisconnectListener.VOID,
                (localApplicationProxy, authenticatorToProxyStream) -> connected.set(localApplicationProxy.getApplicationRequest() == applicationRequest))) {
                assertTrue(connected.get());
                TcpIoStream applicationConnection = new TcpIoStream("mock application ", new Socket(LOCALHOST, authenticator.getLocalPort()));

                byte[] protocolResponse = new byte[TS_PROTOCOL.length()];
                // request
                applicationConnection.write(new byte[] {Integration.TS_COMMAND_F});
                applicationConnection.flush();
                // response
                applicationConnection.getDataBuffer().read(protocolResponse);
                assertArrayEquals(protocolResponse, TS_PROTOCOL.getBytes());

                // request again
                applicationConnection.write(new byte[] {Integration.TS_COMMAND_F});
                applicationConnection.flush();
                // response again
                applicationConnection.getDataBuffer().read(protocolResponse);
                assertArrayEquals(protocolResponse, TS_PROTOCOL.getBytes());

                byte[] commandPacket = new byte[5];
                commandPacket[0] = Integration.TS_OUTPUT_COMMAND;
                System.arraycopy(GetOutputsCommand.createRequest(0, VariableRegistryValues.TS_TOTAL_OUTPUT_SIZE, ByteOrder.LITTLE_ENDIAN), 0, commandPacket, 1, 4);

                applicationConnection.sendPacket(commandPacket);
                BinaryProtocolServer.Packet response = applicationConnection.readPacket();
                assertEquals(VariableRegistryValues.TS_TOTAL_OUTPUT_SIZE + 1, response.getPacket().length);
                applicationConnection.close();
            }
        }
    }

    @Test
    public void testGaugePoking() throws IOException, InterruptedException {
        CountDownLatch gaugePokes = new CountDownLatch(3);

        try (ServerSocketReference mockBackend = createMockBackend(gaugePokes)) {
            LocalApplicationProxyContext context = createLocalApplicationProxy(mockBackend.getLocalPort());

            CountDownLatch disconnected = new CountDownLatch(1);

            try (ServerSocketReference ignored = LocalApplicationProxy.startAndRun(context, createRequest(), -1, (String message) -> disconnected.countDown(), LocalApplicationProxy.ConnectionListener.VOID)) {

                // wait for three output requests to take place
                assertLatch("gaugePokes", gaugePokes);

                // but there must be a disconnect after some time
                assertLatch("disconnected", disconnected);
            }
        }
    }

    /**
     * User disconnect travels as a packet of its own, see BinaryProtocolProxy
     */
    @Test
    public void testClose() throws IOException, InterruptedException {
        CountDownLatch disconnectPacket = new CountDownLatch(1);
        CountDownLatch backendCreated = new CountDownLatch(1);
        ServerSocketReference mockBackend = BinaryProtocolServer.tcpServerSocket(0, "localAppTest", socket -> () -> {
            try {
                IoStream stream = new TcpIoStream("close", socket);
                HelloCommand.getHelloResponse(stream.getDataBuffer());
                byte[] packet = stream.readPacket().getPacket();
                if (packet[0] == Integration.TS_ONLINE_PROTOCOL && packet[1] == com.rusefi.proxy.NetworkConnector.DISCONNECT)
                    disconnectPacket.countDown();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }, parameter -> backendCreated.countDown(), StatusConsumer.ANONYMOUS);
        assertLatch(backendCreated);

        LocalApplicationProxy[] proxy = new LocalApplicationProxy[1];
        ServerSocketReference authenticator = LocalApplicationProxy.startAndRun(createLocalApplicationProxy(mockBackend.getLocalPort()), createRequest(), -1,
            TcpIoStream.DisconnectListener.VOID, (localApplicationProxy, authenticatorToProxyStream) -> proxy[0] = localApplicationProxy);
        proxy[0].close();

        assertLatch("disconnectPacket", disconnectPacket);
        assertTrue(authenticator.isClosed());
        mockBackend.close();
    }

    /**
     * @return TCP server which accepts the authenticator hello and then answers output channel requests with zeros
     */
    @NotNull
    private static ServerSocketReference createMockBackend(CountDownLatch gaugePokes) throws IOException, InterruptedException {
        CountDownLatch backendCreated = new CountDownLatch(1);
        ServerSocketReference mockBackend = BinaryProtocolServer.tcpServerSocket(0, "localAppTest", socket -> () -> {
            try {
                IoStream applicationClientStream = new TcpIoStream("gauge", socket);

                HelloCommand.getHelloResponse(applicationClientStream.getDataBuffer());

                while (!socket.isClosed()) {
                    AtomicBoolean handled = new AtomicBoolean();

                    int length = getPacketLength(applicationClientStream.getDataBuffer(), new BinaryProtocolServer.Handler() {
                        @Override
                        public void handle() throws IOException {
                            applicationClientStream.write(TS_PROTOCOL.getBytes());
                            handled.set(true);
                        }
                    });
                    if (handled.get())
                        continue;

                    BinaryProtocolServer.Packet packet = BinaryProtocolServer.readPromisedBytes(applicationClientStream.getDataBuffer(), length);
                    System.out.println("Got packet " + findCommand(packet.getPacket()[0]));

                    if (packet.getPacket()[0] != Integration.TS_OUTPUT_COMMAND)
                        throw new IllegalStateException("Unexpected command " + packet.getPacket()[0]);

                    applicationClientStream.sendPacket(new byte[1 + VariableRegistryValues.TS_TOTAL_OUTPUT_SIZE]);
                    gaugePokes.countDown();
                }
            } catch (IOException e) {
                // the other side is gone: this is how each of those tests ends
                close(socket);
            }

        }, parameter -> backendCreated.countDown(), StatusConsumer.ANONYMOUS);

        assertLatch(backendCreated);
        return mockBackend;
    }

    @NotNull
    private LocalApplicationProxyContext createLocalApplicationProxy(int remotePort) {
        return new LocalApplicationProxyContext() {
            @Override
            public String executeGet(String url) {
                if (url.endsWith(ProxyClient.VERSION_PATH))
                    return ProxyClient.BACKEND_VERSION;
                throw new UnsupportedOperationException(url);
            }

            @Override
            public int serverPortForRemoteApplications() {
                return remotePort;
            }

            @Override
            public int authenticatorPort() {
                // ephemeral
                return 0;
            }

            @Override
            public int startUpIdle() {
                // far more than three poking periods: testGaugePoking counts three pokes before this one fires
                return 4 * Timeouts.SECOND;
            }

            @Override
            public int gaugePokingPeriod() {
                return SECOND / 5;
            }

            @Override
            public int gaugePokingIdle() {
                return SECOND / 5;
            }
        };
    }
}
