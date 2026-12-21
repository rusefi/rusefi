package com.rusefi.io;

import com.opensr5.ConfigurationImage;
import com.rusefi.TestHelper;
import com.rusefi.proxy.*;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.BinaryProtocolLocalCache;
import com.rusefi.io.tcp.BinaryProtocolProxy;
import com.rusefi.io.tcp.BinaryProtocolServer;
import com.rusefi.io.tcp.ServerSocketReference;
import com.rusefi.io.tcp.TcpConnector;
import com.rusefi.ui.StatusConsumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static com.rusefi.TestHelper.assertLatch;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class TcpCommunicationIntegrationTest {
    @BeforeEach
    public void setup() {
        MockIniFileProvider.install();
        BinaryProtocolLocalCache.DISABLE_LOCAL_CONFIGURATION_CACHE = true;
    }


    // todo: implement & test TCP connector restart!
    @Test
    public void testConnectionFailed() throws InterruptedException {
        int port = 6101;

        CountDownLatch failedCountDownLatch = new CountDownLatch(1);

        LinkManager clientManager = new LinkManager();
        clientManager.startAndConnect(Integer.toString(port), new ConnectionStatusLogic.Listener() {
            @Override
            public void onConnectionStatus(boolean isConnected) {}

            @Override
            public void onConnectionEstablished() {
                System.out.println("Established");
            }

            @Override
            public void onConnectionFailed(String s) {
                System.out.println("onConnectionFailed");
                failedCountDownLatch.countDown();
            }
        });

        assertLatch(failedCountDownLatch);
    }

    @Test
    public void testConnectAndTransmitImageOverTcpIp() throws InterruptedException {
        ConfigurationImage serverImage = TestHelper.prepareImage(239);
        serverImage.getContent()[200] = (byte) 239;

        TestHelper.VirtualController controller = TestHelper.createVirtualController(0, serverImage, new BinaryProtocolServer.Context());

        CountDownLatch connectionEstablishedCountDownLatch = new CountDownLatch(1);

        LinkManager clientManager = new LinkManager();
        clientManager.startAndConnect(TcpConnector.LOCALHOST + ":" + controller.getPort(), new ConnectionStatusLogic.Listener() {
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
        assertLatch("Connection established", connectionEstablishedCountDownLatch);

        assertEquals(0, controller.getSimulator().getUnknownCommandsCount());

        BinaryProtocol clientStreamState = clientManager.getBinaryProtocol();
        Objects.requireNonNull(clientStreamState, "clientStreamState");
        ConfigurationImage clientImage = clientStreamState.getControllerConfiguration();
        assertArrayEquals(serverImage.getContent(), clientImage.getContent());

        clientManager.close();
        controller.close();
    }

    @Test
    public void testProxy() throws InterruptedException, IOException {
        ConfigurationImage serverImage = TestHelper.prepareImage(239);
        serverImage.getContent()[200] = (byte) 239;

        // create virtual controller
        TestHelper.VirtualController controller = TestHelper.createVirtualController(0, serverImage, new BinaryProtocolServer.Context());

        // connect proxy to virtual controller
        IoStream targetEcuSocket = TestHelper.connectToLocalhost(controller.getPort());
        final AtomicInteger relayCommandCounter = new AtomicInteger();
        ServerSocketReference proxy = BinaryProtocolProxy.createProxy(targetEcuSocket, 0, (BinaryProtocolServer.Packet clientRequest) -> relayCommandCounter.incrementAndGet(),
            StatusConsumer.ANONYMOUS);

        CountDownLatch connectionEstablishedCountDownLatch = new CountDownLatch(1);

        // connect to proxy and read virtual controller through it
        LinkManager clientManager = new LinkManager();
        clientManager.startAndConnect(TcpConnector.LOCALHOST + ":" + proxy.getLocalPort(), new ConnectionStatusLogic.Listener() {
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
        assertLatch("Connection established", connectionEstablishedCountDownLatch);

        assertArrayEquals(serverImage.getContent(), clientManager.getBinaryProtocol().getControllerConfiguration().getContent());
        assertTrue(relayCommandCounter.get() > 0);

        clientManager.close();
        proxy.close();
        controller.close();
    }
}
