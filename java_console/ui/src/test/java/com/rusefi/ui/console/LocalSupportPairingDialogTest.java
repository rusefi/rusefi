package com.rusefi.ui.console;

import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.GraphicsEnvironment;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class LocalSupportPairingDialogTest {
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
