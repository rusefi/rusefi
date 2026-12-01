package com.rusefi.ui.console;

import com.opensr5.ConfigurationImage;
import com.rusefi.ConsoleUI;
import com.rusefi.Listener;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.IniNotFoundException;
import com.rusefi.config.generated.Integration;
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
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dialog;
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
    private enum SessionEnd { OWNER, TUNER, FIRMWARE_UPDATE, FIRMWARE_HANDOFF_FAILED, FIRMWARE_STATUS_LOST }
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
    void tunerDisconnectHandsBackEditingWithoutAnError() throws Exception, IniNotFoundException {
        verifyTuneHandoff(SessionEnd.TUNER);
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
            when(console.adoptRemoteTune(eq(protocol), any(ConfigurationImage.class), isNull(), eq(false)))
                .thenReturn(sessionEnd != SessionEnd.FIRMWARE_HANDOFF_FAILED);
            CountDownLatch ready = new CountDownLatch(1);
            CountDownLatch connected = new CountDownLatch(1);
            CountDownLatch ended = new CountDownLatch(1);
            CountDownLatch closed = new CountDownLatch(1);
            CountDownLatch firmwareUpdateStarted = new CountDownLatch(1);
            AtomicReference<java.util.function.Consumer<FirmwareProgress>> localProgress = new AtomicReference<>();
            AtomicReference<LocalSupportPairingDialog> dialog = new AtomicReference<>();
            AtomicReference<JComponent> banner = new AtomicReference<>();
            AtomicReference<String> code = new AtomicReference<>();
            AtomicReference<String> password = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> {
                LocalSupportPairingDialog pairing = new LocalSupportPairingDialog(null, URI.create(url),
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
                List<JTextField> credentials = components(pairing, JTextField.class);
                credentials.get(1).addComponentListener(new ComponentAdapter() {
                    @Override
                    public void componentShown(ComponentEvent e) {
                        code.set(credentials.get(0).getText());
                        password.set(credentials.get(1).getText());
                        ready.countDown();
                    }
                });
                SwingUtilities.invokeLater(() -> pairing.setVisible(true));
            });
            try {
                assertTrue(ready.await(15, TimeUnit.SECONDS), "pairing dialog did not become ready");
                SwingUtilities.invokeAndWait(() -> {
                    assertEquals(Dialog.ModalityType.APPLICATION_MODAL, dialog.get().getModalityType());
                    assertEquals(dialog.get().getGraphicsConfiguration().getBounds(), dialog.get().getBounds());
                    assertTrue(dialog.get().isVisible());
                    for (JTextField field : components(dialog.get(), JTextField.class)) {
                        assertEquals("Noto Sans Mono", field.getFont().getFamily());
                    }
                });
                CountDownLatch operatorTuning = new CountDownLatch(1);
                CountDownLatch operatorDisconnected = new CountDownLatch(1);
                AtomicReference<String> disconnectReason = new AtomicReference<>();
                LinkedBlockingQueue<FirmwareProgress> remoteProgress = new LinkedBlockingQueue<>();
                try (RemoteSupportOperatorSession operator = new RemoteSupportOperatorSession(
                         URI.create(url), code.get(), password.get().toCharArray(), message -> {
                             if (message.startsWith("Connected. Tuning available")) {
                                 operatorTuning.countDown();
                             }
                         }, reason -> {
                             disconnectReason.set(reason);
                             operatorDisconnected.countDown();
                         });
                     TcpIoStream stream = new TcpIoStream("remote tuner",
                         new Socket("127.0.0.1", operator.getLocalPort()))) {
                    operator.setFirmwareProgressListener(remoteProgress::add);
                    byte[] crcRequest = BinaryProtocol.getFullRequest((byte) Integration.TS_CRC_CHECK_COMMAND,
                        protocol.smartPacketPrefix(0, pageSize));
                    stream.sendPacket(crcRequest);
                    assertEquals(5, stream.readPacket().getPacket().length);
                    assertTrue(connected.await(5, TimeUnit.SECONDS), "pairing did not become a dated banner");
                    assertTrue(operatorTuning.await(5, TimeUnit.SECONDS));
                    assertFalse(link.canEditRemoteTune());
                    stream.sendPacket(new byte[]{Integration.TS_CHUNK_WRITE_COMMAND, 0, 0, 4, 0, 1, 0, 42});
                    assertArrayEquals(new byte[]{Integration.TS_RESPONSE_OK}, stream.readPacket().getPacket());
                    SwingUtilities.invokeAndWait(() -> assertFalse(dialog.get().isVisible()));
                    if (sessionEnd != SessionEnd.OWNER && sessionEnd != SessionEnd.TUNER) {
                        assertTrue(operator.canRequestFirmwareReview());
                        operator.requestFirmwareReview();
                        assertEquals(new FirmwareProgress("PREPARING", 0), remoteProgress.poll(5, TimeUnit.SECONDS));
                        if (sessionEnd != SessionEnd.FIRMWARE_HANDOFF_FAILED) {
                            assertTrue(firmwareUpdateStarted.await(5, TimeUnit.SECONDS));
                            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                            while (!stream.isClosed() && System.nanoTime() < deadline) {
                                Thread.sleep(5);
                            }
                            assertTrue(stream.isClosed(), "the ECU data socket closes before the status stream");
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
                            localProgress.get().accept(new FirmwareProgress("FINISHED", 100));
                            assertEquals(new FirmwareProgress("FINISHED", 100), remoteProgress.poll(5, TimeUnit.SECONDS));
                        }
                        assertTrue(operatorDisconnected.await(5, TimeUnit.SECONDS));
                        assertTrue(disconnectReason.get().startsWith(sessionEnd == SessionEnd.FIRMWARE_UPDATE
                            ? "Update steps finished." : "Firmware update did not complete."));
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
                    verify(console).adoptRemoteTune(eq(protocol),
                        argThat(image -> image.getContent()[4] == 42), isNull(), eq(false));
                    if (sessionEnd == SessionEnd.FIRMWARE_HANDOFF_FAILED) {
                        SwingUtilities.invokeAndWait(() -> assertTrue(link.needsRemoteTuneReview()));
                        assertEquals(1, firmwareUpdateStarted.getCount());
                        return;
                    }
                    if (sessionEnd == SessionEnd.FIRMWARE_UPDATE) {
                        assertTrue(firmwareUpdateStarted.await(5, TimeUnit.SECONDS));
                    }
                    assertTrue(link.canEditRemoteTune());
                    SwingUtilities.invokeAndWait(() -> button(banner.get(), "Dismiss").doClick());
                }
                assertTrue(closed.await(5, TimeUnit.SECONDS));
            } finally {
                SwingUtilities.invokeAndWait(() -> dialog.get().close());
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
