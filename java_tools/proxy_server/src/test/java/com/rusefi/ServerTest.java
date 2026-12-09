package com.rusefi;

import com.rusefi.config.generated.Integration;
import com.rusefi.config.generated.VariableRegistryValues;
import com.rusefi.io.IoStream;
import com.rusefi.io.commands.HelloCommand;
import com.rusefi.io.tcp.BinaryProtocolServer;
import com.rusefi.io.tcp.TcpConnector;
import com.rusefi.io.tcp.TcpIoStream;
import com.rusefi.proxy.BaseBroadcastingThread;
import com.rusefi.proxy.NetworkConnectorContext;
import com.rusefi.proxy.client.LocalApplicationProxy;
import com.rusefi.proxy.client.UpdateType;
import com.rusefi.server.*;
import com.rusefi.tools.online.HttpUtil;
import com.rusefi.tools.online.ProxyClient;
import com.rusefi.tools.online.PublicSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.MalformedURLException;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import static com.rusefi.TestHelper.assertLatch;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * integration test of the rusEFI online backend process
 * <p>
 * https://github.com/rusefi/web_backend/blob/master/documentation/rusEFI%20remote.png
 *
 * @see FullServerTest
 */
public class ServerTest {
    private static final String TEST_TOKEN_2 = "12345678-1234-1234-1234-123456789012";

    @BeforeEach
    public void setup() throws MalformedURLException {
        BackendTestHelper.commonServerTest();
    }

    @Test
    public void testControllerSessionStartupTimeTimeout() throws InterruptedException, IOException {
        CountDownLatch serverCreated = new CountDownLatch(1);
        CountDownLatch allClientsDisconnected = new CountDownLatch(1);
        CountDownLatch onConnected = new CountDownLatch(2);

        CountDownLatch allConnected = new CountDownLatch(1);

        try (Backend backend = new Backend(BackendTestHelper.createTestUserResolver(), 0) {
            @Override
            public void register(ControllerConnectionState clientConnectionState) {
                super.register(clientConnectionState);
                onConnected.countDown();
                try {
                    allConnected.await();
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                throw new IllegalStateException();
            }

            @Override
            public void close(ControllerConnectionState inactiveClient) {
                super.close(inactiveClient);
                if (getControllersCount() == 0)
                    allClientsDisconnected.countDown();
            }
        }) {

            backend.runControllerConnector(0, parameter -> serverCreated.countDown());
            assertLatch(serverCreated);
            assertEquals(0, backend.getControllersCount());

            new MockNetworkConnector(TestHelper.TEST_TOKEN_1, TestHelper.TEST_SIGNATURE_1).connect(backend.serverPortForControllers);
            new MockNetworkConnector(TEST_TOKEN_2, TestHelper.TEST_SIGNATURE_2).connect(backend.serverPortForControllers);

            assertLatch("onConnected", onConnected);

            List<ControllerConnectionState> clients = backend.getControllers();
            assertEquals(2, clients.size());

            List<PublicSession> onlineUsers = ProxyClient.getOnlineApplications(HttpUtil.RUSEFI_PROXY_JSON_PROTOCOL + TcpConnector.LOCALHOST + ":" + backend.getHttpPort() + ProxyClient.LIST_CONTROLLERS_PATH);
            assertEquals(2, onlineUsers.size());

            allConnected.countDown();

            assertLatch("allClientsDisconnected", allClientsDisconnected);
        }
    }

    /**
     * Idle controllers are poked by the backend, this is how a dead one is noticed
     */
    @Test
    public void testIdleControllerIsPokedAndDeadOneIsDropped() throws InterruptedException, IOException {
        CountDownLatch registered = new CountDownLatch(1);
        CountDownLatch dropped = new CountDownLatch(1);
        CountDownLatch pokes = new CountDownLatch(3);

        try (Backend backend = new Backend(BackendTestHelper.createTestUserResolver(), 0) {
            @Override
            public void register(ControllerConnectionState controllerConnectionState) {
                super.register(controllerConnectionState);
                registered.countDown();
            }

            @Override
            public void close(ControllerConnectionState inactiveClient) {
                super.close(inactiveClient);
                dropped.countDown();
            }

            @Override
            protected int controllerPokingPeriod() {
                return 0;
            }
        }) {
            BackendTestHelper.runControllerConnectorBlocking(backend, 0);

            MockNetworkConnector connector = new MockNetworkConnector(TestHelper.TEST_TOKEN_1, TestHelper.TEST_SIGNATURE_1) {
                @Override
                void onOutputsRequest() {
                    pokes.countDown();
                }
            };
            connector.connect(backend.serverPortForControllers);
            assertLatch("registered", registered);
            // one request while registering, the rest are from the poking thread
            assertLatch("pokes", pokes);
            assertEquals(1, backend.getControllersCount());

            connector.socket.close();
            assertLatch("dropped", dropped);
            assertEquals(0, backend.getControllersCount());
        }
    }

    @Test
    public void testControllerWithInvalidToken() throws InterruptedException, IOException {
        CountDownLatch closed = new CountDownLatch(1);
        try (Backend backend = new Backend(BackendTestHelper.createTestUserResolver(), 0) {
            @Override
            public void close(ControllerConnectionState inactiveClient) {
                super.close(inactiveClient);
                closed.countDown();
            }
        }) {
            BackendTestHelper.runControllerConnectorBlocking(backend, 0);
            new MockNetworkConnector("not a token", TestHelper.TEST_SIGNATURE_1).connect(backend.serverPortForControllers);
            assertLatch("closed", closed);
            assertEquals(0, backend.getControllersCount());
        }
    }

    @Test
    public void testInvalidApplicationRequest() throws InterruptedException, IOException {
        CountDownLatch disconnectedCountDownLatch = new CountDownLatch(1);
        try (Backend backend = new Backend(BackendTestHelper.createTestUserResolver(), 0) {
            @Override
            protected void onDisconnectApplication(ApplicationConnectionState applicationConnectionState) {
                super.onDisconnectApplication(applicationConnectionState);
                disconnectedCountDownLatch.countDown();
            }
        }) {

            BackendTestHelper.runApplicationConnectorBlocking(backend, 0);

            // start authenticator
            IoStream authenticatorToProxyStream = TestHelper.secureConnectToLocalhost(backend.serverPortForApplications);
            new HelloCommand("hello").handle(authenticatorToProxyStream);

            assertLatch(disconnectedCountDownLatch);
        }
    }

    @Test
    public void testAuthenticatorRequestUnknownSession() throws InterruptedException, IOException {
        CountDownLatch disconnectedCountDownLatch = new CountDownLatch(1);

        try (Backend backend = new Backend(BackendTestHelper.createTestUserResolver(), 0) {
            @Override
            protected void onDisconnectApplication(ApplicationConnectionState applicationConnectionState) {
                super.onDisconnectApplication(applicationConnectionState);
                disconnectedCountDownLatch.countDown();
            }
        }) {

            BackendTestHelper.runApplicationConnectorBlocking(backend, 0);

            SessionDetails sessionDetails = TestHelper.createTestSession(TestHelper.TEST_TOKEN_1, VariableRegistryValues.TS_SIGNATURE);
            ApplicationRequest applicationRequest = new ApplicationRequest(sessionDetails, BackendTestHelper.createTestUserResolver().apply(TestHelper.TEST_TOKEN_1));

            // start authenticator
            IoStream authenticatorToProxyStream = TestHelper.secureConnectToLocalhost(backend.serverPortForApplications);
            LocalApplicationProxy.sendHello(authenticatorToProxyStream, applicationRequest);

            assertLatch(disconnectedCountDownLatch);
        }
    }

    @Test
    public void testUpdateRequestForUnknownController() throws IOException {
        try (Backend backend = new Backend(BackendTestHelper.createTestUserResolver(), 0)) {
            SessionDetails sessionDetails = TestHelper.createTestSession(TestHelper.TEST_TOKEN_1, VariableRegistryValues.TS_SIGNATURE);
            ApplicationRequest applicationRequest = new ApplicationRequest(sessionDetails, BackendTestHelper.createTestUserResolver().apply(TestHelper.TEST_TOKEN_1));

            String response = HttpUtil.getResponse(LocalApplicationProxy.requestSoftwareUpdate(backend.getHttpPort(), applicationRequest, UpdateType.FIRMWARE));
            assertTrue(response.contains("error"), response);
            assertEquals(ProxyClient.BACKEND_VERSION, HttpUtil.executeGet(ProxyClient.getHttpAddress(backend.getHttpPort()) + ProxyClient.VERSION_PATH));
        }
    }

    /**
     * Controller side of the backend protocol without a controller: session details, then zeros for outputs
     */
    private static class MockNetworkConnector {
        private final SessionDetails sessionDetails;
        Socket socket;

        private MockNetworkConnector(String authToken, String signature) {
            sessionDetails = TestHelper.createTestSession(authToken, signature);
        }

        void onOutputsRequest() {
        }

        public void connect(int serverPort) throws IOException {
            socket = rusEFISSLContext.getSSLSocket(TcpConnector.LOCALHOST, serverPort);
            BaseBroadcastingThread baseBroadcastingThread = new BaseBroadcastingThread(socket,
                    sessionDetails,
                    TcpIoStream.DisconnectListener.VOID, new NetworkConnectorContext()) {
                @Override
                protected void handleCommand(BinaryProtocolServer.Packet packet, TcpIoStream stream) throws IOException {
                    super.handleCommand(packet, stream);

                    if (packet.getPacket()[0] == Integration.TS_OUTPUT_COMMAND) {
                        stream.sendPacket(new byte[1 + VariableRegistryValues.TS_TOTAL_OUTPUT_SIZE]);
                        onOutputsRequest();
                    }
                }
            };
            baseBroadcastingThread.start();
        }
    }
}
