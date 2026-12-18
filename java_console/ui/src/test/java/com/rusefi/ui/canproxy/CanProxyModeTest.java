package com.rusefi.ui.canproxy;

import com.opensr5.ConfigurationImage;
import com.rusefi.TestHelper;
import com.rusefi.binaryprotocol.BinaryProtocolLocalCache;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.IoStream;
import com.rusefi.io.LinkManager;
import com.rusefi.proxy.MockIniFileProvider;
import com.rusefi.io.tcp.BinaryProtocolServer;
import com.rusefi.io.tcp.CanTcpProxy;
import com.rusefi.io.tcp.TcpConnector;
import com.rusefi.ui.StatusConsumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static com.rusefi.TestHelper.assertLatch;
import static org.junit.jupiter.api.Assertions.*;

/** [tag:can_tcp_proxy] Tools > TunerStudio via CAN Proxy, against a virtual ECU in place of the CAN adapter. */
class CanProxyModeTest {
    private static final String CAN_PORT = LinkManager.PCAN;

    @BeforeEach
    void setup() {
        MockIniFileProvider.install();
        BinaryProtocolLocalCache.DISABLE_LOCAL_CONFIGURATION_CACHE = true;
    }

    /** Records what the mode asks of the Console; the "CAN adapter" is a TCP link to a virtual ECU. */
    private static final class FakeConsole implements CanProxyMode.Environment {
        final List<String> calls = Collections.synchronizedList(new ArrayList<>());
        final int ecuPort;
        JComponent shown;
        boolean panelClosed;

        FakeConsole(int ecuPort) {
            this.ecuPort = ecuPort;
        }

        @Override
        public void disconnectEcu() {
            calls.add("disconnect");
        }

        @Override
        public void reconnectEcu(String port) {
            calls.add("reconnect " + port);
        }

        @Override
        public Runnable suspendScanning() {
            calls.add("suspend scanning");
            return () -> calls.add("resume scanning");
        }

        @Override
        public IoStream openCanStream(String port) throws IOException {
            calls.add("open " + port);
            if (ecuPort < 0) {
                throw new IllegalStateException("adapter is busy");
            }
            return TestHelper.connectToLocalhost(ecuPort);
        }

        Runnable host(JComponent panel) {
            shown = panel;
            return () -> panelClosed = true;
        }
    }

    @Test
    void offeredForAConnectedCanEcuOnly() {
        assertTrue(CanProxyMode.isAvailable(LinkManager.PCAN, true));
        assertTrue(CanProxyMode.isAvailable(LinkManager.SOCKET_CAN, true));
        assertTrue(CanProxyMode.isAvailable(LinkManager.SLCAN_PREFIX + "COM7", true));
        assertTrue(CanProxyMode.isAvailable("candleLight:demo", true));
        assertFalse(CanProxyMode.isAvailable("candleLight:demo", false));
        assertFalse(CanProxyMode.isAvailable(LinkManager.PCAN, false), "not connected");
        assertFalse(CanProxyMode.isAvailable("COM7", true), "serial ECU: TunerStudio connects to it directly");
        assertFalse(CanProxyMode.isAvailable(TcpConnector.LOCALHOST + ":29001", true));
        assertFalse(CanProxyMode.isAvailable(null, true));
    }

    @Test
    void relaysTunerStudioTrafficAndReturnsToTuning() throws Exception {
        verifyProxyRoundTrip(CAN_PORT);
    }

    @Test
    void returnsToTheSameCandleLightDeviceAfterTuningThroughTheProxy() throws Exception {
        verifyProxyRoundTrip("candleLight:6&test&0&0000");
    }

    private void verifyProxyRoundTrip(String port) throws Exception {
        ConfigurationImage ecuImage = TestHelper.prepareImage(239);
        ecuImage.getContent()[200] = (byte) 239;
        TestHelper.VirtualController ecu = TestHelper.createVirtualController(0, ecuImage, new BinaryProtocolServer.Context());
        FakeConsole console = new FakeConsole(ecu.getPort());
        CountDownLatch finished = new CountDownLatch(1);
        AtomicReference<CanProxyMode> mode = new AtomicReference<>();
        LinkManager tunerStudio = new LinkManager();
        try {
            SwingUtilities.invokeAndWait(() ->
                mode.set(CanProxyMode.start(port, 0, console::host, console, finished::countDown)));
            assertNotNull(mode.get());
            assertSame(mode.get().getPanel(), console.shown, "the panel replaces the tabs");

            String connectTo = "Connect TunerStudio to localhost:";
            waitFor(() -> text(console.shown).stream().anyMatch(line -> line.startsWith(connectTo)));
            assertEquals(java.util.Arrays.asList("disconnect", "suspend scanning", "open " + port), console.calls,
                "the Console lets go of the adapter before the proxy opens it");
            List<String> lines = text(console.shown);
            assertTrue(lines.contains("Running proxy"), lines.toString());
            assertTrue(lines.contains("ECU on " + port), lines.toString());
            assertTrue(lines.contains("To ECU: 0 bytes/s, 0 bytes total"), lines.toString());
            int tcpPort = Integer.parseInt(lines.stream().filter(line -> line.startsWith(connectTo)).findFirst().get()
                .substring(connectTo.length()));

            // "TunerStudio": reads the tune through the proxy
            CountDownLatch connected = new CountDownLatch(1);
            tunerStudio.startAndConnect(TcpConnector.LOCALHOST + ":" + tcpPort, new ConnectionStatusLogic.Listener() {
                @Override
                public void onConnectionStatus(boolean isConnected) {
                }

                @Override
                public void onConnectionEstablished() {
                    connected.countDown();
                }

                @Override
                public void onConnectionFailed(String message) {
                }
            });
            assertLatch("Connected through the proxy", connected);
            assertArrayEquals(ecuImage.getContent(),
                tunerStudio.getBinaryProtocol().getControllerConfiguration().getContent());

            // the statistics follow within one refresh period
            waitFor(() -> text(console.shown).stream().anyMatch(line ->
                line.startsWith("From ECU: ") && !line.endsWith(" 0 bytes total")));
            assertTrue(text(console.shown).stream().noneMatch(line -> line.equals("0 requests relayed")));
            assertFalse(console.panelClosed);

            SwingUtilities.invokeAndWait(() -> button(console.shown).doClick());
            assertLatch("Back to tuning", finished);
            assertTrue(console.panelClosed);
            assertEquals(java.util.Arrays.asList("disconnect", "suspend scanning", "open " + port,
                "resume scanning", "reconnect " + port), console.calls);
        } finally {
            tunerStudio.close();
            ecu.close();
        }
    }

    @Test
    void aBusyAdapterLeavesTheWayBackToTuning() throws Exception {
        FakeConsole console = new FakeConsole(-1);
        CountDownLatch finished = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() ->
            assertNotNull(CanProxyMode.start(CAN_PORT, 0, console::host, console, finished::countDown)));
        waitFor(() -> text(console.shown).contains("CAN proxy is not running"));
        assertTrue(text(console.shown).contains("Could not start: adapter is busy"), text(console.shown).toString());
        assertEquals(CanProxyPanel.BACK_TEXT, button(console.shown).getText());

        SwingUtilities.invokeAndWait(() -> button(console.shown).doClick());
        assertLatch("Back to tuning", finished);
        assertTrue(console.panelClosed);
        assertEquals(java.util.Arrays.asList("disconnect", "suspend scanning", "open " + CAN_PORT,
            "resume scanning", "reconnect " + CAN_PORT), console.calls);
    }

    @Test
    void nothingChangesWhenThePanelCannotBeShown() throws Exception {
        FakeConsole console = new FakeConsole(-1);
        SwingUtilities.invokeAndWait(() ->
            assertNull(CanProxyMode.start(CAN_PORT, 0, panel -> null, console, () -> fail("never started"))));
        Thread.sleep(200);
        assertTrue(console.calls.isEmpty(), console.calls.toString());
    }

    @Test
    void proxyCountsRelayedBytesAndRejectsOtherPorts() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> CanTcpProxy.openCanStream("COM7"));
        TestHelper.VirtualController ecu = TestHelper.createVirtualController(0, TestHelper.prepareImage(239),
            new BinaryProtocolServer.Context());
        IoStream toEcu = TestHelper.connectToLocalhost(ecu.getPort());
        CanTcpProxy proxy = CanTcpProxy.start(toEcu, 0, StatusConsumer.VOID);
        try {
            assertEquals(0, proxy.getBytesToEcu());
            assertEquals(0, proxy.getBytesFromEcu());
            assertFalse(proxy.isEcuClosed());
            assertTrue(proxy.getLocalPort() > 0);
        } finally {
            proxy.close();
            ecu.close();
        }
        assertTrue(proxy.isEcuClosed(), "closing the proxy releases the adapter");
    }

    @Test
    void rateIsBytesPerSecondBetweenSamples() {
        TrafficRate rate = new TrafficRate();
        assertEquals(0, rate.sample(500, 10_000), "nothing to compare the first sample with");
        assertEquals(300, rate.sample(800, 11_000));
        assertEquals(600, rate.sample(1100, 11_500));
        assertEquals(0, rate.sample(1100, 12_500));
        assertEquals(0, rate.sample(1200, 12_500), "no time passed");
    }

    private static void waitFor(BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        boolean[] met = {false};
        while (!met[0] && System.nanoTime() < deadline) {
            SwingUtilities.invokeAndWait(() -> met[0] = condition.getAsBoolean());
            if (!met[0]) {
                Thread.sleep(50);
            }
        }
        assertTrue(met[0], "condition not met in time");
    }

    private static List<String> text(Container container) {
        List<String> lines = new ArrayList<>();
        for (Component component : container.getComponents()) {
            if (component instanceof JLabel) {
                lines.add(((JLabel) component).getText());
            } else if (component instanceof Container) {
                lines.addAll(text((Container) component));
            }
        }
        return lines;
    }

    private static JButton button(Container container) {
        for (Component component : container.getComponents()) {
            if (component instanceof JButton) {
                return (JButton) component;
            }
            if (component instanceof Container) {
                JButton nested = button((Container) component);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }
}
