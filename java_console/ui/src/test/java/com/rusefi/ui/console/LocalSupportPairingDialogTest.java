package com.rusefi.ui.console;

import com.rusefi.io.tcp.LocalSupportRelayOwner;
import com.rusefi.io.tcp.LocalSupportRelaySession;
import com.rusefi.ui.RemoteSupportOperatorSession;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.GraphicsEnvironment;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class LocalSupportPairingDialogTest {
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
                     if (status.startsWith("ECU owner connected;")) {
                         ownerSeen.countDown();
                     }
                     if (status.contains("tuning active")) {
                         granted.set(true);
                         allowed.countDown();
                     } else if (granted.get() && status.contains("read-only")) {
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
    void createsCodesAndConfirmsRevokeWithoutAnEcu() throws Exception {
        String url = System.getenv("RUSEFI_LOCAL_RELAY_URL");
        assumeTrue(url != null && !GraphicsEnvironment.isHeadless());
        try (ServerSocket local = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            Thread accept = new Thread(() -> {
                try (Socket ignored = local.accept()) {
                    while (ignored.getInputStream().read() != -1) {
                        // No ECU bytes are sent.
                    }
                } catch (Exception ignored) {
                }
            }, "support dialog test TCP");
            accept.setDaemon(true);
            accept.start();
            CountDownLatch ready = new CountDownLatch(1);
            CountDownLatch closed = new CountDownLatch(1);
            LocalSupportPairingDialog[] dialog = new LocalSupportPairingDialog[1];
            SwingUtilities.invokeAndWait(() -> {
                dialog[0] = new LocalSupportPairingDialog(null, URI.create(url), local.getLocalPort(),
                    closed::countDown);
                JButton stop = (JButton) dialog[0].getContentPane().getComponent(2);
                stop.addPropertyChangeListener("enabled", e -> {
                    if (stop.isEnabled()) {
                        ready.countDown();
                    }
                });
                dialog[0].setVisible(true);
            });
            try {
                assertTrue(ready.await(15, TimeUnit.SECONDS), "pairing dialog did not become ready");
                SwingUtilities.invokeAndWait(() -> {
                    JTextField code = (JTextField) dialog[0].getContentPane().getComponent(2);
                    JTextField password = (JTextField) dialog[0].getContentPane().getComponent(3);
                    assertTrue(code.getText().matches("Code: \\d{3}-\\d{3}-\\d{3}"));
                    assertTrue(password.getText().matches("Password: [A-Z0-9]{3}-[A-Z0-9]{3}"));
                    ((JButton) dialog[0].getContentPane().getComponent(5)).doClick();
                });
                assertTrue(closed.await(10, TimeUnit.SECONDS), "revocation did not close the dialog");
            } finally {
                SwingUtilities.invokeAndWait(() -> {
                    if (dialog[0].isDisplayable()) {
                        dialog[0].close();
                    }
                });
            }
        }
    }
}
