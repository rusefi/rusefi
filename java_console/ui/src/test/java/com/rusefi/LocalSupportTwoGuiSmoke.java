package com.rusefi;

import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.ConnectionStatusValue;
import com.rusefi.io.tcp.BinaryProtocolServer;
import com.rusefi.io.tcp.LocalSupportRelaySession;
import com.rusefi.io.tcp.LocalSupportRelayOwner;
import com.rusefi.io.tcp.LocalSupportRelayTunnel;
import com.rusefi.proxy.MockIniFileProvider;
import com.rusefi.ui.basic.UiHelper;

import java.awt.Frame;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static com.rusefi.core.preferences.storage.PersistentConfiguration.getConfig;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Run via :ui:runLocalSupportTwoGuiSmoke with a local Worker and private X display. */
public final class LocalSupportTwoGuiSmoke {
    private LocalSupportTwoGuiSmoke() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && "--gui".equals(args[0])) {
            MockIniFileProvider.install();
            PortScanner scanner = mock(PortScanner.class);
            when(scanner.getCurrentHardware()).thenReturn(
                new AvailableHardware(java.util.Collections.emptyList(), false, false, false, false));
            ConnectionStatusLogic.INSTANCE.addListener(connected -> {
                if (connected && ConnectionStatusLogic.INSTANCE.getValue() == ConnectionStatusValue.CONNECTED) {
                    new Thread(() -> {
                        try {
                            for (int i = 0; i < 100; i++) {
                                if (java.util.Arrays.stream(Frame.getFrames()).anyMatch(Frame::isVisible)) {
                                    Files.write(Path.of(args[1]), new byte[]{1});
                                    return;
                                }
                                Thread.sleep(100);
                            }
                        } catch (Exception e) {
                            e.printStackTrace();
                        }
                    }, "support GUI readiness").start();
                }
            });
            getConfig().load();
            UiHelper.commonUiStartup();
            javax.swing.SwingUtilities.invokeAndWait(() ->
                new ConsoleUI(System.getProperty("support.smoke.port"), SerialPortType.Unknown,
                    new ConnectivityContext(scanner)));
            return;
        }
        try {
            run();
            System.exit(0);
        } catch (Throwable e) {
            e.printStackTrace();
            System.exit(1);
        }
    }

    private static void run() throws Exception {
        String localUrl = System.getenv("RUSEFI_LOCAL_RELAY_URL");
        if (localUrl == null || !localUrl.startsWith("http://localhost:") || System.getenv("DISPLAY") == null) {
            throw new IllegalArgumentException("Set DISPLAY to an isolated X server and RUSEFI_LOCAL_RELAY_URL=http://localhost:<port>");
        }
        Path root = Files.createTempDirectory(Path.of("/tmp/opencode"), "support-two-gui-");
        int supportPort = freePort();
        MockIniFileProvider.install();
        try (TestHelper.VirtualController ecu = TestHelper.createVirtualController(
                 TestHelper.prepareImage(0), 0, Listener.empty(), new BinaryProtocolServer.Context());
             ServerSocket operatorListener = LocalSupportRelayTunnel.listenForOperator(0)) {
            Path ownerReady = root.resolve("owner/ready");
            Path operatorReady = root.resolve("operator/ready");
            Process owner = launch(root.resolve("owner"), ownerReady, "127.0.0.1:" + ecu.getPort(), supportPort);
            try {
                awaitFile(owner, ownerReady, 40);
                awaitListener(owner, supportPort);
                LocalSupportRelaySession session = LocalSupportRelaySession.create(URI.create(localUrl));
                CountDownLatch detached = new CountDownLatch(1);
                java.util.concurrent.ConcurrentLinkedQueue<String> ownerEvents = new java.util.concurrent.ConcurrentLinkedQueue<>();
                URI ownerUri = LocalSupportRelaySession.socketUri(URI.create(localUrl), session.getCode(), "owner");
                CountDownLatch ownerReconnected = new CountDownLatch(1);
                try (LocalSupportRelayOwner ownerTunnel = new LocalSupportRelayOwner(
                        ownerUri, session.getOwnerSecret(), supportPort, status -> {
                            ownerEvents.add(status);
                            if (status.contains("\"peerConnected\":false")) {
                                detached.countDown();
                            }
                            if ("owner-relay-reconnected".equals(status)) {
                                ownerReconnected.countDown();
                            }
                        })) {
                    CompletableFuture<LocalSupportRelayTunnel> operatorTunnel = acceptOperator(operatorListener, localUrl, session);
                    Process operator = launch(root.resolve("operator"), operatorReady,
                        "127.0.0.1:" + operatorListener.getLocalPort(), 0);
                    try {
                        awaitFile(operator, operatorReady, 40);
                        LocalSupportRelayTunnel remote = operatorTunnel.get(10, TimeUnit.SECONDS);
                        if (!owner.isAlive() || !operator.isAlive()) {
                            throw new AssertionError("Both Console GUI processes must stay open");
                        }
                        operator.destroy();
                        if (!operator.waitFor(10, TimeUnit.SECONDS)) operator.destroyForcibly();
                        remote.close();
                        if (!remote.awaitRelayClose(5, TimeUnit.SECONDS)) {
                            throw new AssertionError("Operator relay did not close before reattach");
                        }
                        if (!ownerReconnected.await(5, TimeUnit.SECONDS)) {
                            throw new AssertionError("Owner relay did not recover after operator detach: " + ownerEvents);
                        }
                        Path reattachedReady = root.resolve("reattached/ready");
                        CompletableFuture<LocalSupportRelayTunnel> reattachedTunnel =
                            acceptOperator(operatorListener, localUrl, session);
                        Process reattached = launch(root.resolve("reattached"), reattachedReady,
                            "127.0.0.1:" + operatorListener.getLocalPort(), 0);
                        try {
                            try {
                                awaitFile(reattached, reattachedReady, 40);
                            } catch (AssertionError failure) {
                                throw new AssertionError(failure.getMessage() + "; owner events: " + ownerEvents, failure);
                            }
                            try (LocalSupportRelayTunnel reconnected = reattachedTunnel.get(10, TimeUnit.SECONDS)) {
                                if (!owner.isAlive() || !reattached.isAlive()) {
                                    throw new AssertionError("Owner and reattached operator GUIs must stay open");
                                }
                                boolean revoked = ownerTunnel.revokeAndAwait(5, TimeUnit.SECONDS);
                                boolean operatorClosed = reconnected.awaitRelayClose(5, TimeUnit.SECONDS);
                                if (!revoked || !operatorClosed || !owner.isAlive()) {
                                    throw new AssertionError("Revocation: confirmed=" + revoked
                                        + " operatorClosed=" + operatorClosed + " ownerAlive=" + owner.isAlive()
                                        + " ownerEvents=" + ownerEvents);
                                }
                            }
                        } finally {
                            reattached.destroyForcibly();
                        }
                        System.out.println("Two isolated GUI processes connected through the local Worker and one simulated ECU; operator reattached and revoke left owner running.");
                    } finally {
                        operator.destroyForcibly();
                    }
                }
            } finally {
                owner.destroyForcibly();
            }
        }
    }

    private static int freePort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static CompletableFuture<LocalSupportRelayTunnel> acceptOperator(
        ServerSocket listener, String localUrl, LocalSupportRelaySession session) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                Socket local = listener.accept();
                return LocalSupportRelayTunnel.connectOperator(
                    LocalSupportRelaySession.socketUri(URI.create(localUrl), session.getCode(), "operator"),
                    session.getPassword().toLowerCase(java.util.Locale.ROOT), local, ignored -> {});
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
    }

    private static void awaitListener(Process owner, int port) throws Exception {
        for (int i = 0; i < 100 && owner.isAlive(); i++) {
            try (Socket probe = new Socket("127.0.0.1", port)) {
                Thread.sleep(100);
                return;
            } catch (java.io.IOException ignored) {
                Thread.sleep(100);
            }
        }
        throw new AssertionError("Owner GUI did not open the read-only support listener");
    }

    private static Process launch(Path home, Path marker, String port, int supportPort) throws Exception {
        Files.createDirectories(home);
        ProcessBuilder builder = new ProcessBuilder(
            "bwrap", "--die-with-parent", "--ro-bind", "/", "/", "--dev", "/dev",
            "--proc", "/proc", "--bind", home.toString(), home.toString(), "--",
            Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-Duser.home=" + home,
            "-Dhttps.proxyHost=127.0.0.1", "-Dhttps.proxyPort=1",
            "-DSKIP_ONE_INSTANCE_CHECK=true",
            "-Dsupport.smoke.port=" + port,
            "-Drusefi.localSupportPort=" + supportPort,
            "-cp", System.getProperty("java.class.path"),
            LocalSupportTwoGuiSmoke.class.getName(), "--gui", marker.toString());
        builder.redirectErrorStream(true);
        builder.redirectOutput(home.resolve("console.out").toFile());
        builder.directory(home.toFile());
        return builder.start();
    }

    private static void awaitFile(Process process, Path file, int seconds) throws Exception {
        for (int i = 0; i < seconds * 10; i++) {
            if (Files.exists(file)) return;
            if (!process.isAlive()) {
                throw new AssertionError("Console GUI exited before connecting: " + process.exitValue()
                    + " (see " + file.getParent().resolve("console.out") + ")");
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Console GUI did not connect: " + file.getParent().resolve("console.out"));
    }
}
