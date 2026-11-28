package com.rusefi.proxy;

import com.devexperts.logging.Logging;
import com.opensr5.ConfigurationImage;
import com.rusefi.BackendTestHelper;
import com.rusefi.TestHelper;
import com.rusefi.Timeouts;
import com.rusefi.io.tcp.BinaryProtocolServer;
import com.rusefi.io.tcp.TcpConnector;
import com.rusefi.proxy.client.UpdateType;
import com.rusefi.server.Backend;
import com.rusefi.server.ControllerConnectionState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.MalformedURLException;
import java.util.concurrent.CountDownLatch;

import static com.devexperts.logging.Logging.getLogging;
import static com.rusefi.TestHelper.assertLatch;
import static org.junit.jupiter.api.Assertions.assertEquals;

public class NetworkConnectorTest {
    private static final Logging log = getLogging(NetworkConnectorTest.class);

    @BeforeEach
    public void setup() throws MalformedURLException {
        BackendTestHelper.commonServerTest();
    }

    @Test
    public void testReconnect() throws InterruptedException, IOException {
        // both backend instances of this test have to listen on the same port
        int serverPortForControllers = BackendTestHelper.findFreePort();

        // create virtual controller to which "rusEFI network connector" connects to
        ConfigurationImage controllerImage = TestHelper.prepareImage(0);
        BinaryProtocolServer.Context patientController = new BinaryProtocolServer.Context() {
            @Override
            public int getTimeout() {
                // we need controller to not timeout while we are playing with all backend shutdowns
                return 5 * Timeouts.MINUTE;
            }
        };
        TestHelper.VirtualController controller = TestHelper.createVirtualController(0, controllerImage, patientController);

        NetworkConnectorContext connectorContext = new NetworkConnectorContext() {
            @Override
            public int reconnectDelay() {
                return 1;
            }

            @Override
            public int firstPacketTimeout() {
                return 3 * Timeouts.SECOND;
            }

            @Override
            public int consecutivePacketTimeout() {
                return 3 * Timeouts.SECOND;
            }

            @Override
            public int serverPortForControllers() {
                return serverPortForControllers;
            }
        };

        CountDownLatch reconnectCounter = new CountDownLatch(1);

        // start "rusEFI network connector" to connect controller with backend since in real life controller has only local serial port it does not have network
        NetworkConnector.ReconnectListener reconnectListener = reconnectCounter::countDown;
        NetworkConnector networkConnector = new NetworkConnector();
        networkConnector.start(NetworkConnector.Implementation.Unknown, TestHelper.TEST_TOKEN_1, TcpConnector.LOCALHOST + ":" + controller.getPort(), connectorContext, reconnectListener);

        // there is no backend yet
        assertLatch(reconnectCounter);

        // start backend, assert connection, stop backend
        log.info("First backend instance");
        assertWouldConnect(serverPortForControllers);

        // now let's do this again with a new backend instance
        log.info("Second backend instance");
        assertWouldConnect(serverPortForControllers);
        networkConnector.close();
        controller.close();
    }

    private void assertWouldConnect(int serverPortForControllers) throws InterruptedException {
        CountDownLatch onControllerRegistered = new CountDownLatch(1);
        Backend backend = new Backend(BackendTestHelper.createTestUserResolver(), 0) {
            @Override
            public void register(ControllerConnectionState controllerConnectionState) {
                super.register(controllerConnectionState);
                onControllerRegistered.countDown();
            }
        };
        BackendTestHelper.runControllerConnectorBlocking(backend, serverPortForControllers);

        // assert that reconnect actually happened
        assertLatch(onControllerRegistered);
        backend.close();
    }

    @Test
    public void testImplementationNames() {
        assertEquals(NetworkConnector.Implementation.SBC, NetworkConnector.Implementation.find("sbc"));
        assertEquals(NetworkConnector.Implementation.Unknown, NetworkConnector.Implementation.find("toaster"));
    }

    /**
     * Passing coverage of a defect: two different update requests share one code, which is why
     * "update firmware to release" reaches the connector as "update connector to release".
     */
    @Test
    public void testFirmwareReleaseUpdateCodeCollision() {
        assertEquals(UpdateType.CONTROLLER_RELEASE.getCode(), UpdateType.FIRMWARE_RELEASE.getCode());
        assertEquals(NetworkConnector.UPDATE_CONNECTOR_SOFTWARE_RELEASE, NetworkConnector.UPDATE_FIRMWARE_RELEASE);
    }
}
