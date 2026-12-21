package com.rusefi.ui.console;

import com.opensr5.ConfigurationImage;
import com.rusefi.ConsoleUI;
import com.rusefi.Listener;
import com.rusefi.TestHelper;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.IniFileProvider;
import com.rusefi.binaryprotocol.IniNotFoundException;
import com.rusefi.config.generated.Integration;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.ConnectionStatusValue;
import com.rusefi.io.LinkManager;
import com.rusefi.io.UpdateOperationCallbacks.FirmwareProgress;
import com.rusefi.io.tcp.BinaryProtocolServer;
import com.rusefi.io.tcp.EcuSimulator;
import com.rusefi.io.tcp.LocalReadOnlyEcuServer;
import com.rusefi.io.tcp.LocalSupportRelayOwner;
import com.rusefi.io.tcp.LocalSupportRelaySession;
import com.rusefi.io.tcp.LocalSupportRelayTunnel;
import com.rusefi.io.tcp.ServerSocketReference;
import com.rusefi.io.tcp.TcpIoStream;
import com.rusefi.proxy.MockIniFileProvider;
import com.rusefi.ui.RemoteSupportOperatorSession;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LocalSupportPairingDialogTest {
    private enum SessionEnd { CANCEL_PAIRING, OWNER, TUNER, USB_LOST, USB_LOST_WITH_PENDING_EDITS, FIRMWARE_UPDATE,
        FIRMWARE_HANDOFF_FAILED, FIRMWARE_STATUS_LOST }
    @Test
    void operatorAdapterReportsGrantRevokeAndOwnerLoss() throws Exception {
        String url = System.getenv("RUSEFI_LOCAL_RELAY_URL");
        assumeTrue(url != null && url.startsWith("http://localhost:"));
        URI backend = URI.create(url);
        LocalSupportRelaySession pairing = LocalSupportRelaySession.create(backend);
        CountDownLatch attached = new CountDownLatch(1);
        CountDownLatch ownerSeen = new CountDownLatch(1);
        CountDownLatch allowed = new CountDownLatch(1);
        CountDownLatch readOnlyAgain = new CountDownLatch(1);
        CountDownLatch disconnected = new CountDownLatch(1);
        AtomicBoolean granted = new AtomicBoolean();
        try (ServerSocket localOwner = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
             LocalSupportRelayOwner owner = new LocalSupportRelayOwner(
                 LocalSupportRelaySession.socketUri(backend, pairing.getCode(), "owner"),
                 pairing.getOwnerSecret(), localOwner.getLocalPort(), status -> {
                     if (status.contains("\"peerConnected\":true")) {
                         attached.countDown();
                     }
                 });
             Socket ownerPeer = localOwner.accept();
             RemoteSupportOperatorSession operator = new RemoteSupportOperatorSession(
                 backend, pairing.getCode(), pairing.getPassword().toCharArray(), status -> {
                     if (status.contains("Checking tuning access")) {
                         ownerSeen.countDown();
                     }
                     if (status.startsWith("Connected. Tuning available until ")) {
                         granted.set(true);
                         allowed.countDown();
                     } else if (granted.get() && status.contains("View only")) {
                         readOnlyAgain.countDown();
                     }
                 }, reason -> disconnected.countDown());
             Socket local = new Socket("127.0.0.1", operator.getLocalPort())) {
            assertTrue(attached.await(5, TimeUnit.SECONDS));
            assertTrue(ownerSeen.await(5, TimeUnit.SECONDS), "operator did not see the owner connect");
            assertFalse(operator.canBatchRemoteOutputText(), "a plain TCP owner does not advertise text batching");
            assertFalse(operator.supportsTelemetryStream(), "streaming requires an owner sampler");
            assertFalse(operator.isTuningAllowed());
            assertTrue(owner.grantLease(UUID.randomUUID().toString()));
            assertTrue(allowed.await(5, TimeUnit.SECONDS));
            assertTrue(operator.isTuningAllowed());
            assertTrue(owner.revokeLease());
            assertTrue(readOnlyAgain.await(5, TimeUnit.SECONDS));
            assertFalse(operator.isTuningAllowed());
            assertTrue(owner.revokeAndAwait(5, TimeUnit.SECONDS));
            assertTrue(disconnected.await(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void fullScreenPairingAutomaticallyEnablesTuningThenHandsBackToOwner() throws Exception, IniNotFoundException {
        verifyTuneHandoff(SessionEnd.OWNER);
    }

    @Test
    void cancellingPairingReturnsToTheConsoleAndRevokesTheCode() throws Exception, IniNotFoundException {
        verifyTuneHandoff(SessionEnd.CANCEL_PAIRING);
    }

    @Test
    void tunerDisconnectHandsBackEditingWithoutAnError() throws Exception, IniNotFoundException {
        verifyTuneHandoff(SessionEnd.TUNER);
    }

    @Test
    void usbDisconnectDuringSupport() throws Exception, IniNotFoundException {
        verifyTuneHandoff(SessionEnd.USB_LOST);
    }

    @Test
    void operatorLinkManagerReloadsTuneThroughTheExistingSession() throws Exception, IniNotFoundException {
        String url = System.getenv("RUSEFI_LOCAL_RELAY_URL");
        assumeTrue(url != null && url.startsWith("http://localhost:"));
        URI backend = URI.create(url);
        LocalSupportRelaySession pairing = LocalSupportRelaySession.create(backend);
        IniFileProvider previousProvider = BinaryProtocol.iniFileProvider;
        MockIniFileProvider.install();
        ConfigurationImage tune = new ConfigurationImage(new byte[15000], ByteOrder.LITTLE_ENDIAN);
        tune.getContent()[13] = 42;
        UIContext tuner = new UIContext();
        AtomicReference<Socket> ownerSocket = new AtomicReference<>();
        CountDownLatch ownerReadTune = new CountDownLatch(2);
        CountDownLatch tunerReloaded = new CountDownLatch(2);
        ConnectionStatusLogic.Listener connectionListener = connected -> {
            if (ConnectionStatusLogic.INSTANCE.getValue() == ConnectionStatusValue.CONNECTED) {
                tunerReloaded.countDown();
            }
        };
        ConnectionStatusLogic.INSTANCE.addListener(connectionListener);
        try (LinkManager host = new LinkManager().setNeedPullData(false);
             LinkManager operatorLink = tuner.getLinkManager().setNeedPullData(false);
             TestHelper.VirtualController simulator = TestHelper.createVirtualController(0, tune, new BinaryProtocolServer.Context());
             TcpIoStream firstEcu = new TcpIoStream("first ECU stream", new Socket("127.0.0.1", simulator.getPort()));
             TcpIoStream nextEcu = new TcpIoStream("next ECU stream", new Socket("127.0.0.1", simulator.getPort()));
             LocalReadOnlyEcuServer server = new LocalReadOnlyEcuServer(host, 0)) {
            BinaryProtocol original = new BinaryProtocol(host, firstEcu);
            original.setIniFileForUnitTest(MockIniFileProvider.create().provide("test"));
            original.setConfigurationImage(tune);
            host.setBinaryProtocolForTests(original);
            LocalSupportRelayOwner.SocketSupplier openSocket = () -> {
                Socket socket = server.openOwnerTunnelSocket(ignored -> ownerReadTune.countDown());
                ownerSocket.set(socket);
                return socket;
            };
            CountDownLatch reconnectNegotiated = new CountDownLatch(1);
            try (LocalSupportRelayOwner owner = new LocalSupportRelayOwner(
                     LocalSupportRelaySession.socketUri(backend, pairing.getCode(), "owner"), pairing.getOwnerSecret(),
                     openSocket, message -> {
                         if (message.contains("\"action\":\"supports-reconnect\"")) {
                             reconnectNegotiated.countDown();
                         }
                     }, server.relayListener());
                 RemoteSupportOperatorSession operator = new RemoteSupportOperatorSession(backend, pairing.getCode(),
                     pairing.getPassword().toCharArray(), tuner::setRemoteSupportStatus, tuner::remoteSupportEnded)) {
                tuner.attachRemoteOperator(operator);
                String port = "127.0.0.1:" + operator.getLocalPort();
                assertTrue(operatorLink.connect(port, true).await(10, TimeUnit.SECONDS));
                BinaryProtocol first = operatorLink.getBinaryProtocol();
                assertTrue(reconnectNegotiated.await(5, TimeUnit.SECONDS));
                assertTrue(owner.pauseEcu(ownerSocket.get()));
                BinaryProtocol replacement = new BinaryProtocol(host, nextEcu);
                replacement.setIniFileForUnitTest(MockIniFileProvider.create().provide("test"));
                replacement.setConfigurationImage(tune);
                host.setBinaryProtocolForTests(replacement);
                assertTrue(owner.resumeEcu(openSocket));
                assertTrue(tunerReloaded.await(10, TimeUnit.SECONDS), tuner.getRemoteSupportStatus());
                assertTrue(ownerReadTune.await(5, TimeUnit.SECONDS));
                assertTrue(tuner.hasRemoteSupportSession());
                assertFalse(operatorLink.getBinaryProtocol() == first);
                assertArrayEquals(tune.getContent(), operatorLink.getBinaryProtocol().getControllerConfiguration().getContent());
                assertTrue(operatorLink.canBatchRemoteOutputs(), "batch capability survives an ECU reconnect");
                assertTrue(operatorLink.canBatchRemoteOutputText(), "combined text capability survives an ECU reconnect");
                assertTrue(operatorLink.supportsRemoteStream(), "a paired Console can resubscribe after ECU reconnect");
            }
        } finally {
            ConnectionStatusLogic.INSTANCE.removeListener(connectionListener);
            BinaryProtocol.iniFileProvider = previousProvider;
        }
    }

    @Test
    void restoresReadsButWaitsForOwnerToResolveEditsBeforeGrantingWrites() throws Exception, IniNotFoundException {
        verifyTuneHandoff(SessionEnd.USB_LOST_WITH_PENDING_EDITS);
    }

    @Test
    void firmwareRequestStartsLocallyAfterTuneHandoffWithoutOwnerInteraction() throws Exception, IniNotFoundException {
        verifyTuneHandoff(SessionEnd.FIRMWARE_UPDATE);
    }

    @Test
    void failedTuneHandoffDoesNotStartFirmwareUpdate() throws Exception, IniNotFoundException {
        verifyTuneHandoff(SessionEnd.FIRMWARE_HANDOFF_FAILED);
    }

    @Test
    void losingFirmwareStatusDoesNotReportAnUpdateResult() throws Exception, IniNotFoundException {
        verifyTuneHandoff(SessionEnd.FIRMWARE_STATUS_LOST);
    }

    private void verifyTuneHandoff(SessionEnd sessionEnd)
            throws Exception, IniNotFoundException {
        String url = System.getenv("RUSEFI_LOCAL_RELAY_URL");
        assumeTrue(url != null && url.startsWith("http://localhost:") && !GraphicsEnvironment.isHeadless());
        int pageSize = 100;
        EcuSimulator ecu = new EcuSimulator(new byte[pageSize], new byte[0]);
        try (LinkManager link = new LinkManager().setNeedPullData(false);
             ServerSocketReference simulator = new BinaryProtocolServer().start(
                 ecu, 0, Listener.empty(), new BinaryProtocolServer.Context());
             TcpIoStream simulatedEcu = new TcpIoStream("simulated ECU",
                 new Socket("127.0.0.1", simulator.getLocalPort()));
             LocalReadOnlyEcuServer server = new LocalReadOnlyEcuServer(link, 0)) {
            BinaryProtocol protocol = new BinaryProtocol(link, simulatedEcu);
            protocol.setIniFileForUnitTest(MockIniFileProvider.create().provide("test"));
            protocol.setConfigurationImage(new ConfigurationImage(new byte[pageSize], ByteOrder.LITTLE_ENDIAN));
            link.setBinaryProtocolForTests(protocol);
            ConsoleUI console = mock(ConsoleUI.class);
            AtomicReference<String> blockTuning = new AtomicReference<>();
            when(console.remoteTuningBlockReason()).thenAnswer(invocation -> blockTuning.get());
            when(console.adoptRemoteTune(eq(protocol), any(ConfigurationImage.class), nullable(ConfigurationImage.class),
                eq(false), nullable(ConfigurationImage.class)))
                .thenReturn(sessionEnd != SessionEnd.FIRMWARE_HANDOFF_FAILED);
            CountDownLatch ready = new CountDownLatch(1);
            CountDownLatch connected = new CountDownLatch(1);
            CountDownLatch ended = new CountDownLatch(1);
            CountDownLatch closed = new CountDownLatch(1);
            CountDownLatch firmwareUpdateStarted = new CountDownLatch(1);
            AtomicReference<java.util.function.Consumer<FirmwareProgress>> localProgress = new AtomicReference<>();
            AtomicReference<LocalSupportPairingDialog> dialog = new AtomicReference<>();
            AtomicReference<JFrame> window = new AtomicReference<>();
            AtomicReference<JComponent> pairingCard = new AtomicReference<>();
            JPanel consoleCard = new JPanel();
            AtomicReference<JComponent> banner = new AtomicReference<>();
            AtomicReference<String> code = new AtomicReference<>();
            AtomicReference<String> password = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> {
                JFrame frame = new JFrame();
                window.set(frame);
                CardLayout layout = new CardLayout();
                JPanel cards = new JPanel(layout);
                cards.add(consoleCard, "console");
                frame.setContentPane(cards);
                frame.setSize(1100, 700);
                frame.setVisible(true);

                LocalSupportPairingDialog pairing = new LocalSupportPairingDialog(frame,
                    server, link, console, current -> {
                        banner.set(current);
                        if (current != null && labelContains(current, "Ends on")) {
                            connected.countDown();
                        } else if (current != null && (button(current, "Dismiss").isEnabled()
                                || button(current, "Review ECU Tune").isVisible())) {
                            ended.countDown();
                        }
                    }, closed::countDown, (expected, progress) -> {
                        assertEquals(protocol, expected, "update must keep the same live ECU connection");
                        assertTrue(link.canEditRemoteTune(), "hand back the tune before starting the firmware job");
                        localProgress.set(progress);
                        firmwareUpdateStarted.countDown();
                        return true;
                    });
                dialog.set(pairing);
                assertTrue(pairing.show(URI.create(url), panel -> {
                    pairingCard.set(panel);
                    List<JTextField> credentials = components(panel, JTextField.class);
                    credentials.get(1).addComponentListener(new ComponentAdapter() {
                        @Override
                        public void componentShown(ComponentEvent e) {
                            code.set(credentials.get(0).getText());
                            password.set(credentials.get(1).getText());
                            ready.countDown();
                        }
                    });
                    cards.add(panel, "pairing");
                    layout.show(cards, "pairing");
                    return () -> {
                        layout.show(cards, "console");
                        cards.remove(panel);
                    };
                }));
            });
            try {
                assertTrue(ready.await(15, TimeUnit.SECONDS), "pairing card did not become ready");
                SwingUtilities.invokeAndWait(() -> {
                    JComponent panel = pairingCard.get();
                    assertEquals(window.get(), SwingUtilities.getWindowAncestor(panel));
                    assertEquals(window.get().getContentPane().getSize(), panel.getSize());
                    assertTrue(panel.isShowing());
                    assertFalse(consoleCard.isShowing());
                    for (JTextField field : components(panel, JTextField.class)) {
                        assertEquals("Noto Sans Mono", field.getFont().getFamily());
                    }
                });
                if (sessionEnd == SessionEnd.CANCEL_PAIRING) {
                    SwingUtilities.invokeAndWait(() -> button(pairingCard.get(), "Cancel Session").doClick());
                    assertTrue(ended.await(5, TimeUnit.SECONDS));
                    SwingUtilities.invokeAndWait(() -> {
                        assertFalse(pairingCard.get().isShowing());
                        assertTrue(consoleCard.isShowing());
                        assertTrue(labelContains(banner.get(), "Remote support session ended."));
                        button(banner.get(), "Dismiss").doClick();
                    });
                    assertTrue(closed.await(5, TimeUnit.SECONDS));
                    return;
                }
                CountDownLatch operatorTuning = new CountDownLatch(1);
                CountDownLatch restoredTuning = new CountDownLatch(1);
                CountDownLatch ecuResumed = new CountDownLatch(1);
                CountDownLatch operatorDisconnected = new CountDownLatch(1);
                AtomicReference<String> disconnectReason = new AtomicReference<>();
                LinkedBlockingQueue<FirmwareProgress> remoteProgress = new LinkedBlockingQueue<>();
                try (RemoteSupportOperatorSession operator = new RemoteSupportOperatorSession(
                         URI.create(url), code.get(), password.get().toCharArray(), message -> {
                             if (message.startsWith("Connected. Tuning available")) {
                                 operatorTuning.countDown();
                                 if (ecuResumed.getCount() == 0) {
                                     restoredTuning.countDown();
                                 }
                             } else if (message.startsWith("Reconnecting to the ECU.")) {
                                 ecuResumed.countDown();
                             }
                         }, reason -> {
                             disconnectReason.set(reason);
                             operatorDisconnected.countDown();
                         });
                     TcpIoStream stream = new TcpIoStream("remote tuner",
                         new Socket("127.0.0.1", operator.getLocalPort()))) {
                    operator.setFirmwareProgressListener(progress -> {
                        if (progress != null) {
                            remoteProgress.add(progress);
                        }
                    });
                    byte[] crcRequest = BinaryProtocol.getFullRequest((byte) Integration.TS_CRC_CHECK_COMMAND,
                        protocol.smartPacketPrefix(0, pageSize));
                    stream.sendPacket(crcRequest);
                    assertEquals(5, stream.readPacket().getPacket().length);
                    assertTrue(connected.await(5, TimeUnit.SECONDS), "pairing did not become a dated banner");
                    assertTrue(operatorTuning.await(5, TimeUnit.SECONDS));
                    assertFalse(link.canEditRemoteTune());
                    stream.sendPacket(new byte[]{Integration.TS_CHUNK_WRITE_COMMAND, 0, 0, 4, 0, 1, 0, 42});
                    assertArrayEquals(new byte[]{Integration.TS_RESPONSE_OK}, stream.readPacket().getPacket());
                    SwingUtilities.invokeAndWait(() -> {
                        assertFalse(pairingCard.get().isShowing());
                        assertTrue(consoleCard.isShowing());
                        verify(console).adoptRemoteTune(eq(protocol), argThat(image -> image.getContent()[4] == 42),
                            isNull(), eq(false), isNull());
                        assertFalse(link.canEditRemoteTune(), "mirroring must keep local editing paused");
                    });
                    if (sessionEnd == SessionEnd.OWNER) {
                        stream.sendPacket(new byte[]{Integration.TS_CHUNK_WRITE_COMMAND, 0, 0, 5, 0, 1, 0, 17});
                        assertArrayEquals(new byte[]{Integration.TS_RESPONSE_OK}, stream.readPacket().getPacket());
                        stream.sendPacket(new byte[]{Integration.TS_BURN_COMMAND, 0, 0});
                        assertArrayEquals(new byte[]{Integration.TS_RESPONSE_BURN_OK}, stream.readPacket().getPacket());
                        SwingUtilities.invokeAndWait(() -> verify(console, atLeastOnce()).adoptRemoteTune(eq(protocol),
                            argThat(image -> image.getContent()[4] == 42 && image.getContent()[5] == 17),
                            argThat(image -> image != null && image.getContent()[5] == 17),
                            eq(false), argThat(image -> image != null && image.getContent()[4] == 42)));
                    }
                    if (sessionEnd == SessionEnd.USB_LOST || sessionEnd == SessionEnd.USB_LOST_WITH_PENDING_EDITS) {
                        if (sessionEnd == SessionEnd.USB_LOST_WITH_PENDING_EDITS) {
                            blockTuning.set("Resolve pending local edits.");
                        }
                        simulatedEcu.close();
                        awaitClosed(stream);
                        verifyReconnect(link, simulator, operator, ecuResumed, restoredTuning, operatorDisconnected,
                            crcRequest, blockTuning);
                        return;
                    } else if (sessionEnd != SessionEnd.OWNER && sessionEnd != SessionEnd.TUNER) {
                        assertTrue(operator.canRequestFirmwareReview());
                        operator.requestFirmwareReview();
                        assertEquals(new FirmwareProgress("PREPARING", 0), remoteProgress.poll(5, TimeUnit.SECONDS));
                        if (sessionEnd != SessionEnd.FIRMWARE_HANDOFF_FAILED) {
                            assertTrue(firmwareUpdateStarted.await(5, TimeUnit.SECONDS));
                            awaitClosed(stream);
                            assertFalse(operator.isTuningAllowed());
                            FirmwareProgress programming = new FirmwareProgress("PROGRAM", 70);
                            localProgress.get().accept(programming);
                            FirmwareProgress received;
                            do {
                                received = remoteProgress.poll(5, TimeUnit.SECONDS);
                            } while (received != null && "PREPARING".equals(received.stage()));
                            assertEquals(programming, received);
                            if (sessionEnd == SessionEnd.FIRMWARE_STATUS_LOST) {
                                SwingUtilities.invokeAndWait(() -> dialog.get().close());
                                assertTrue(operatorDisconnected.await(5, TimeUnit.SECONDS));
                                assertTrue(disconnectReason.get().startsWith("Firmware progress connection lost."));
                                localProgress.get().accept(new FirmwareProgress("FINISHED", 100));
                                assertTrue(remoteProgress.isEmpty());
                                return;
                            }
                            simulatedEcu.close();
                            localProgress.get().accept(new FirmwareProgress("FINISHED", 100));
                            assertEquals(new FirmwareProgress("FINISHED", 100), remoteProgress.poll(5, TimeUnit.SECONDS));
                            verifyReconnect(link, simulator, operator, ecuResumed, restoredTuning, operatorDisconnected,
                                crcRequest, blockTuning);
                            verify(console).adoptRemoteTune(eq(protocol),
                                argThat(image -> image.getContent()[4] == 42), isNull(), eq(false), notNull());
                            return;
                        }
                        assertTrue(operatorDisconnected.await(5, TimeUnit.SECONDS));
                        assertTrue(disconnectReason.get().startsWith("Firmware update did not complete."));
                    } else if (sessionEnd == SessionEnd.TUNER) {
                        operator.close();
                    } else {
                        SwingUtilities.invokeAndWait(() -> button(banner.get(), "End Session").doClick());
                    }
                    assertTrue(ended.await(5, TimeUnit.SECONDS));
                    if (sessionEnd == SessionEnd.TUNER) {
                        SwingUtilities.invokeAndWait(() -> assertTrue(labelContains(banner.get(),
                            "The remote tuner disconnected. You can edit again.")));
                    } else if (sessionEnd == SessionEnd.OWNER) {
                        assertTrue(operatorDisconnected.await(5, TimeUnit.SECONDS));
                        assertEquals("The ECU owner ended the session.", disconnectReason.get());
                        SwingUtilities.invokeAndWait(() -> assertTrue(labelContains(banner.get(), "session ended")));
                    }
                    if (sessionEnd != SessionEnd.FIRMWARE_HANDOFF_FAILED) {
                        verify(console, atLeastOnce()).adoptRemoteTune(eq(protocol),
                            argThat(image -> image.getContent()[4] == 42), any(), eq(false), notNull());
                    }
                    if (sessionEnd == SessionEnd.FIRMWARE_HANDOFF_FAILED) {
                        SwingUtilities.invokeAndWait(() -> assertTrue(link.needsRemoteTuneReview()));
                        assertEquals(1, firmwareUpdateStarted.getCount());
                        return;
                    }
                    assertTrue(link.canEditRemoteTune());
                    SwingUtilities.invokeAndWait(() -> button(banner.get(), "Dismiss").doClick());
                }
                assertTrue(closed.await(5, TimeUnit.SECONDS));
            } finally {
                SwingUtilities.invokeAndWait(() -> {
                    dialog.get().close();
                    window.get().dispose();
                });
            }
        }
    }

    private static void awaitClosed(TcpIoStream stream) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!stream.isClosed() && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertTrue(stream.isClosed(), "the old ECU data socket closes before the status stream");
    }

    private static void verifyReconnect(LinkManager link, ServerSocketReference simulator, RemoteSupportOperatorSession operator,
                                        CountDownLatch ecuResumed, CountDownLatch restoredTuning,
                                        CountDownLatch operatorDisconnected, byte[] crcRequest,
                                        AtomicReference<String> blockTuning)
            throws Exception, IniNotFoundException {
        try (TcpIoStream replacement = new TcpIoStream("reconnected ECU", new Socket("127.0.0.1", simulator.getLocalPort()))) {
            BinaryProtocol current = new BinaryProtocol(link, replacement);
            current.setIniFileForUnitTest(MockIniFileProvider.create().provide("test"));
            byte[] image = new byte[100];
            image[4] = 42;
            current.setConfigurationImage(new ConfigurationImage(image, ByteOrder.LITTLE_ENDIAN));
            link.setBinaryProtocolForTests(current);
            assertTrue(ecuResumed.await(5, TimeUnit.SECONDS), "support session should resume ECU forwarding");
            assertFalse(operator.isTuningAllowed(), "the old grant cannot carry over");
            try (TcpIoStream stream = new TcpIoStream("reconnected tuner",
                    new Socket("127.0.0.1", operator.getLocalPort()))) {
                stream.sendPacket(crcRequest);
                assertEquals(5, stream.readPacket().getPacket().length);
                if (blockTuning.get() != null) {
                    assertFalse(restoredTuning.await(750, TimeUnit.MILLISECONDS), "owner edits must keep the session view only");
                    assertFalse(operator.isTuningAllowed());
                    blockTuning.set(null);
                }
                assertTrue(restoredTuning.await(5, TimeUnit.SECONDS), "fresh CRC verification should restore the grant");
                assertTrue(operator.isTuningAllowed());
                stream.sendPacket(new byte[]{Integration.TS_CHUNK_WRITE_COMMAND, 0, 0, 5, 0, 1, 0, 44});
                assertArrayEquals(new byte[]{Integration.TS_RESPONSE_OK}, stream.readPacket().getPacket());
                assertEquals(1, operatorDisconnected.getCount(), "the support session must stay connected through resume");
            }
        }
    }

    private static boolean labelContains(Container parent, String message) {
        return components(parent, JLabel.class).stream().anyMatch(label -> label.getText().contains(message));
    }

    private static JButton button(Container parent, String text) {
        return components(parent, JButton.class).stream().filter(button -> text.equals(button.getText()))
            .findFirst().orElseThrow();
    }

    private static <T extends Component> List<T> components(Container parent, Class<T> type) {
        List<T> matching = new ArrayList<>();
        for (Component child : parent.getComponents()) {
            if (type.isInstance(child)) {
                matching.add(type.cast(child));
            }
            if (child instanceof Container) {
                matching.addAll(components((Container) child, type));
            }
        }
        return matching;
    }
}
