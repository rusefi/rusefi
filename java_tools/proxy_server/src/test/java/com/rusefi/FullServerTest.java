package com.rusefi;

import com.devexperts.logging.Logging;
import com.opensr5.ConfigurationImage;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.config.generated.VariableRegistryValues;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.LinkManager;
import com.rusefi.io.tcp.BinaryProtocolServer;
import com.rusefi.io.tcp.ServerSocketReference;
import com.rusefi.io.tcp.TcpConnector;
import com.rusefi.io.tcp.TcpIoStream;
import com.rusefi.proxy.NetworkConnector;
import com.rusefi.proxy.NetworkConnectorContext;
import com.rusefi.proxy.client.LocalApplicationProxy;
import com.rusefi.proxy.client.LocalApplicationProxyContext;
import com.rusefi.proxy.client.UpdateType;
import com.rusefi.server.*;
import com.rusefi.tools.online.HttpUtil;
import com.rusefi.tools.online.ProxyClient;
import com.rusefi.tools.online.PublicSession;
import org.apache.hc.client5.http.impl.classic.CloseableHttpResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.MalformedURLException;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static com.devexperts.logging.Logging.getLogging;
import static com.rusefi.TestHelper.*;
import static com.rusefi.Timeouts.SECOND;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The whole remote tuning chain inside one JVM:
 * console client - authenticator - backend - network connector - Java ECU
 */
public class FullServerTest {
    private static final Logging log = getLogging(FullServerTest.class);

    @BeforeEach
    public void setup() throws MalformedURLException {
        BackendTestHelper.commonServerTest();
    }

    @Test
    public void testRelayWorkflow() throws InterruptedException, IOException {
        int value = 241;
        int userId = 7;

        CountDownLatch controllerRegistered = new CountDownLatch(1);
        CountDownLatch applicationClosed = new CountDownLatch(1);

        UserDetailsResolver userDetailsResolver = authToken -> new UserDetails(authToken.substring(0, 5), userId);
        int applicationTimeout = 3 * SECOND;
        try (Backend backend = new Backend(userDetailsResolver, 0, applicationTimeout) {
            @Override
            public void register(ControllerConnectionState controllerConnectionState) {
                super.register(controllerConnectionState);
                controllerRegistered.countDown();
            }

            @Override
            protected void close(ApplicationConnectionState applicationConnectionState) {
                super.close(applicationConnectionState);
                applicationClosed.countDown();
            }
        }; LinkManager clientManager = new LinkManager().setNeedPullData(false);
             NetworkConnector networkConnector = new NetworkConnector()) {
            int httpPort = backend.getHttpPort();

            log.info("first start backend server");
            BackendTestHelper.runControllerConnectorBlocking(backend, 0);
            BackendTestHelper.runApplicationConnectorBlocking(backend, 0);

            AtomicInteger authenticatorPort = new AtomicInteger();
            LocalApplicationProxyContext localApplicationProxyContext = new LocalApplicationProxyContext() {
                @Override
                public String executeGet(String url) throws IOException {
                    return HttpUtil.executeGet(url);
                }

                @Override
                public int serverPortForRemoteApplications() {
                    return backend.serverPortForApplications;
                }

                @Override
                public int authenticatorPort() {
                    return authenticatorPort.get();
                }

                @Override
                public int gaugePokingPeriod() {
                    // this test wants the backend to notice an idle application
                    return Timeouts.MINUTE;
                }
            };

            log.info("create virtual controller to which \"rusEFI network connector\" connects to");
            ConfigurationImage controllerImage = prepareImage(value);
            controllerImage.getContent()[100] = (byte) value;
            TestHelper.VirtualController controller = TestHelper.createVirtualController(0, controllerImage, new BinaryProtocolServer.Context());

            CountDownLatch softwareUpdateRequest = new CountDownLatch(1);

            NetworkConnectorContext networkConnectorContext = new NetworkConnectorContext() {
                @Override
                public int serverPortForControllers() {
                    return backend.serverPortForControllers;
                }

                @Override
                public void onConnectorSoftwareUpdateToLatestRequest() {
                    softwareUpdateRequest.countDown();
                }
            };

            // start "rusEFI network connector" to connect controller with backend since in real life controller has only local serial port it does not have network
            NetworkConnector.NetworkConnectorResult networkConnectorResult = networkConnector.start(NetworkConnector.Implementation.Unknown,
                TestHelper.TEST_TOKEN_1, TcpConnector.LOCALHOST + ":" + controller.getPort(), networkConnectorContext, NetworkConnector.ReconnectListener.VOID);
            ControllerInfo controllerInfo = networkConnectorResult.getControllerInfo();
            assertEquals(VariableRegistryValues.TS_SIGNATURE, controllerInfo.getSignature());

            TestHelper.assertLatch("controllerRegistered", controllerRegistered);

            // JSON API as the remote tab of the plugin sees it
            List<PublicSession> controllers = ProxyClient.getOnlineApplications(httpPort);
            assertEquals(1, controllers.size());
            assertEquals(controllerInfo, controllers.get(0).getControllerInfo());
            assertFalse(controllers.get(0).isUsed());
            assertEquals(userId, controllers.get(0).getVehicleOwner().getUserId());
            assertTrue(HttpUtil.executeGet(ProxyClient.getHttpAddress(httpPort) + Monitoring.STATUS).contains("\"controllersCount\":1"));
            assertEquals("[]", HttpUtil.executeGet(ProxyClient.getHttpAddress(httpPort) + ProxyClient.LIST_APPLICATIONS_PATH));
            assertTrue(HttpUtil.executeGet(ProxyClient.getHttpAddress(httpPort) + "/").contains("rusEFI Online"));

            SessionDetails authenticatorSessionDetails = new SessionDetails(NetworkConnector.Implementation.Unknown, controllerInfo, TEST_TOKEN_3, networkConnectorResult.getOneTimeToken(), UiVersion.CONSOLE_VERSION);
            ApplicationRequest applicationRequest = new ApplicationRequest(authenticatorSessionDetails, userDetailsResolver.apply(TestHelper.TEST_TOKEN_1));

            CloseableHttpResponse response = LocalApplicationProxy.requestSoftwareUpdate(httpPort, applicationRequest, UpdateType.CONTROLLER);
            log.info("requestSoftwareUpdate response: " + response.toString());
            assertLatch("update requested", softwareUpdateRequest);
            // update request holds the controller only while it is being sent
            ControllerConnectionState controllerState = backend.getControllers().get(0);
            for (int i = 0; i < 100 && controllerState.getTwoKindSemaphore().isUsed(); i++) {
                BinaryProtocol.sleep(50);
            }
            assertFalse(controllerState.getTwoKindSemaphore().isUsed());

            // start authenticator
            ServerSocketReference authenticator = LocalApplicationProxy.startAndRun(localApplicationProxyContext, applicationRequest, httpPort,
                TcpIoStream.DisconnectListener.VOID,
                LocalApplicationProxy.ConnectionListener.VOID);
            authenticatorPort.set(authenticator.getLocalPort());

            CountDownLatch connectionEstablishedCountDownLatch = new CountDownLatch(1);

            // connect to proxy and read virtual controller through it
            clientManager.startAndConnect(TcpConnector.LOCALHOST + ":" + authenticatorPort.get(), new ConnectionStatusLogic.Listener() {
                @Override
                public void onConnectionStatus(boolean isConnected) {}

                @Override
                public void onConnectionEstablished() {
                    connectionEstablishedCountDownLatch.countDown();
                }

                @Override
                public void onConnectionFailed(String s) {
                    System.out.println("Failed");
                }
            });
            assertLatch("Proxied ECU Connection established", connectionEstablishedCountDownLatch);

            BinaryProtocol clientStreamState = clientManager.getBinaryProtocol();
            Objects.requireNonNull(clientStreamState, "clientStreamState");
            ConfigurationImage clientImage = clientStreamState.getControllerConfiguration();
            assertArrayEquals(controllerImage.getContent(), clientImage.getContent());
            assertEquals(0, controller.getSimulator().getUnknownCommandsCount());

            assertEquals(1, backend.getApplications().size());
            assertEquals(1, applicationClosed.getCount());
            assertTrue(ProxyClient.getOnlineApplications(httpPort).get(0).isUsed());
            assertTrue(HttpUtil.executeGet(ProxyClient.getHttpAddress(httpPort) + ProxyClient.LIST_APPLICATIONS_PATH).contains("\"" + UserDetails.USER_ID + "\":" + userId));

            // now let's test that application connector would be terminated by server due to inactivity
            log.info("**************************************");
            log.info("Sleeping twice the application timeout");
            log.info("**************************************");
            assertLatch("applicationClosed", applicationClosed, 5 * applicationTimeout);

            assertEquals(0, backend.getApplications().size(), "applications size");
            // and the controller is available for the next tuner
            assertFalse(controllerState.getTwoKindSemaphore().isUsed());
            authenticator.close();
            controller.close();
        }
    }
}
