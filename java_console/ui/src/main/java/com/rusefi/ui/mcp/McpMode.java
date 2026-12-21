package com.rusefi.ui.mcp;

import com.devexperts.logging.Logging;
import com.rusefi.NamedThreadFactory;

import javax.swing.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;

import static com.devexperts.logging.Logging.getLogging;

/**
 * [tag:mcp_mode] Tools menu mode which hands the ECU to an MCP client: the MCP server is a stdio
 * process started by that client and needs the port for itself, so the Console gives up its own ECU
 * connection and shows {@link McpModePanel} with the client configuration instead of the tabs.
 * Leaving the mode reconnects the Console, which reads the tune again: the client may have changed it.
 */
public final class McpMode {
    private static final Logging log = getLogging(McpMode.class);

    /** What the mode needs from the Console around it. */
    public interface Environment {
        /** Closes the Console's ECU connection and keeps it from coming back by itself. */
        void disconnectEcu();

        void reconnectEcu(String port);

        /**
         * Stops port scanning, which would probe the port the MCP server is using.
         *
         * @return resumes it
         */
        Runnable suspendScanning();

        /** What the MCP client needs in order to start the server for this port. */
        String clientConfig(String port);
    }

    private final String port;
    private final Environment environment;
    private final Runnable onFinished;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(new NamedThreadFactory("MCP mode", true));
    private final McpModePanel panel;
    private Runnable closePanel;
    private boolean stopping;
    // worker thread only
    private Runnable resumeScanning;

    private McpMode(String port, Environment environment, Runnable onFinished) {
        this.port = port;
        this.environment = environment;
        this.onFinished = onFinished;
        panel = new McpModePanel(port, this::stop);
    }

    /** There has to be an ECU connection to hand over. */
    public static boolean isAvailable(String port, boolean connected) {
        return connected && port != null;
    }

    /**
     * Call on the Swing thread.
     *
     * @param host shows a panel in place of the Console's tabs and returns what closes it, or null
     *             when something else already covers them
     * @param onFinished called on the Swing thread once the Console is back to tuning
     * @return null when the panel could not be shown; nothing was changed then
     */
    public static McpMode start(String port, Function<JComponent, Runnable> host, Environment environment,
                                Runnable onFinished) {
        McpMode mode = new McpMode(port, environment, onFinished);
        mode.closePanel = host.apply(mode.panel);
        if (mode.closePanel == null) {
            mode.worker.shutdown();
            return null;
        }
        mode.panel.showProgress("Disconnecting from the ECU");
        mode.worker.execute(mode::release);
        return mode;
    }

    McpModePanel getPanel() {
        return panel;
    }

    private void release() {
        environment.disconnectEcu();
        resumeScanning = environment.suspendScanning();
        String config = environment.clientConfig(port);
        log.info("MCP mode: " + port + " released");
        SwingUtilities.invokeLater(() -> panel.showReady(config));
    }

    /** Brings the Console back; call on the Swing thread. */
    public void stop() {
        if (stopping) {
            return;
        }
        stopping = true;
        panel.showProgress("Reconnecting to the ECU");
        worker.execute(() -> {
            try {
                if (resumeScanning != null) {
                    resumeScanning.run();
                }
            } finally {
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
