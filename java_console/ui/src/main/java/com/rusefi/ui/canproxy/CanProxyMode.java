package com.rusefi.ui.canproxy;

import com.devexperts.logging.Logging;
import com.rusefi.NamedThreadFactory;
import com.rusefi.io.IoStream;
import com.rusefi.io.LinkManager;
import com.rusefi.io.tcp.CanTcpProxy;
import com.rusefi.io.tcp.TcpConnector;

import javax.swing.*;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;

import static com.devexperts.logging.Logging.getLogging;

/**
 * [tag:can_tcp_proxy] Tools menu mode for an ECU connected over CAN: the Console gives up its own ECU
 * connection, hands the CAN adapter to a {@link CanTcpProxy} for TunerStudio and shows
 * {@link CanProxyPanel} instead of the tabs. Stopping it reconnects the Console, which reads the tune
 * again: TunerStudio may have changed it.
 */
public final class CanProxyMode {
    private static final Logging log = getLogging(CanProxyMode.class);
    private static final int OPEN_ATTEMPTS = 6;
    private static final int OPEN_RETRY_MS = 500;
    private static final int STATS_PERIOD_MS = 1000;

    /** What the mode needs from the Console around it. */
    public interface Environment {
        /** Closes the Console's ECU connection and keeps it from coming back by itself. */
        void disconnectEcu();

        void reconnectEcu(String port);

        /**
         * Stops port scanning, which would probe the CAN adapter and offer the proxy's own TCP port
         * as a simulator.
         *
         * @return resumes it
         */
        Runnable suspendScanning();

        IoStream openCanStream(String port) throws IOException;
    }

    private final String port;
    private final int tcpPort;
    private final Environment environment;
    private final Runnable onFinished;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(new NamedThreadFactory("CAN proxy", true));
    private final CanProxyPanel panel;
    private final TrafficRate toEcuRate = new TrafficRate();
    private final TrafficRate fromEcuRate = new TrafficRate();
    private Timer statsTimer;
    private Runnable closePanel;
    private boolean stopping;
    // worker thread only
    private CanTcpProxy proxy;
    private Runnable resumeScanning;

    private CanProxyMode(String port, int tcpPort, Environment environment, Runnable onFinished) {
        this.port = port;
        this.tcpPort = tcpPort;
        this.environment = environment;
        this.onFinished = onFinished;
        panel = new CanProxyPanel(port, this::stop);
    }

    /** The proxy is for an ECU the Console is talking to through a CAN adapter. */
    public static boolean isAvailable(String port, boolean connected) {
        return connected && port != null && LinkManager.isCanPort(port);
    }

    /**
     * Call on the Swing thread.
     *
     * @param host shows a panel in place of the Console's tabs and returns what closes it, or null
     *             when something else already covers them
     * @param onFinished called on the Swing thread once the Console is back to tuning
     * @return null when the panel could not be shown; nothing was changed then
     */
    public static CanProxyMode start(String port, Function<JComponent, Runnable> host, Environment environment,
                                     Runnable onFinished) {
        return start(port, TcpConnector.DEFAULT_PORT, host, environment, onFinished);
    }

    static CanProxyMode start(String port, int tcpPort, Function<JComponent, Runnable> host, Environment environment,
                              Runnable onFinished) {
        CanProxyMode mode = new CanProxyMode(port, tcpPort, environment, onFinished);
        mode.closePanel = host.apply(mode.panel);
        if (mode.closePanel == null) {
            mode.worker.shutdown();
            return null;
        }
        mode.panel.showProgress("Disconnecting from the ECU");
        mode.worker.execute(mode::open);
        return mode;
    }

    CanProxyPanel getPanel() {
        return panel;
    }

    private void open() {
        try {
            environment.disconnectEcu();
            resumeScanning = environment.suspendScanning();
            progress("Opening " + port);
            IoStream stream = openWithRetries();
            proxy = CanTcpProxy.start(stream, tcpPort, log::info);
        } catch (IOException | RuntimeException e) {
            log.warn("CAN proxy on " + port + " not started: " + e);
            String reason = e.getMessage() == null ? e.toString() : e.getMessage();
            SwingUtilities.invokeLater(() -> panel.showStopped("Could not start: " + reason));
            return;
        }
        CanTcpProxy running = proxy;
        log.info("CAN proxy for " + port + " on TCP port " + running.getLocalPort());
        SwingUtilities.invokeLater(() -> {
            panel.showRunning(running.getLocalPort());
            statsTimer = new Timer(STATS_PERIOD_MS, e -> showTraffic(running));
            statsTimer.start();
        });
    }

    /** The adapter can take a moment to be released by the connection that was just closed. */
    private IoStream openWithRetries() throws IOException {
        IOException failure = null;
        for (int attempt = 0; attempt < OPEN_ATTEMPTS; attempt++) {
            try {
                return environment.openCanStream(port);
            } catch (IOException e) {
                failure = e;
            }
            try {
                Thread.sleep(OPEN_RETRY_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        throw failure;
    }

    private void progress(String message) {
        SwingUtilities.invokeLater(() -> panel.showProgress(message));
    }

    private void showTraffic(CanTcpProxy running) {
        long now = System.currentTimeMillis();
        long toEcu = running.getBytesToEcu();
        long fromEcu = running.getBytesFromEcu();
        panel.showTraffic(toEcu, toEcuRate.sample(toEcu, now), fromEcu, fromEcuRate.sample(fromEcu, now),
            running.getRequestCount());
        if (running.isEcuClosed()) {
            statsTimer.stop();
            panel.showStopped("The connection to the CAN adapter was lost");
        }
    }

    /** Ends the proxy and brings the Console back; call on the Swing thread. */
    public void stop() {
        if (stopping) {
            return;
        }
        stopping = true;
        if (statsTimer != null) {
            statsTimer.stop();
        }
        panel.showProgress("Reconnecting to the ECU");
        worker.execute(() -> {
            try {
                if (proxy != null) {
                    proxy.close();
                }
            } finally {
                if (resumeScanning != null) {
                    resumeScanning.run();
                }
                environment.reconnectEcu(port);
                SwingUtilities.invokeLater(() -> {
                    closePanel.run();
                    onFinished.run();
                });
            }
        });
        worker.shutdown();
    }
}
