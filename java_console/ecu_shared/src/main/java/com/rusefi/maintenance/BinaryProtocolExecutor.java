package com.rusefi.maintenance;

import com.devexperts.logging.Logging;
import com.fazecast.jSerialComm.SerialPort;
import com.rusefi.ConnectivityContext;
import com.rusefi.Timeouts;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.LinkManager;
import com.rusefi.io.UpdateOperationCallbacks;

import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static com.fazecast.jSerialComm.SerialPort.getCommPorts;
import static com.rusefi.binaryprotocol.BinaryProtocol.sleep;

public class BinaryProtocolExecutor {
    private static final int DEFAULT_ACTION_TIMEOUT_SECONDS = 60;
    /** The ECU may still be finishing a request of the connection closed just before this one. */
    private static final int CONNECT_ATTEMPTS = 3;
    private static final long CONNECT_RETRY_DELAY_MS = 500;
    private static final long JUST_IN_CASE = Integer.getInteger("BinaryProtocolExecutor.serial_jic", 300);
    private static final Logging log = Logging.getLogging(BinaryProtocolExecutor.class);

    @FunctionalInterface
    public interface BinaryProtocolAction<T> {
        T doWithBinaryProtocol(BinaryProtocol binaryProtocol);
    }

    public static <T> T execute(
        final String port,
        final UpdateOperationCallbacks callbacks,
        final BinaryProtocolAction<T> bpAction,
        final T failureResult,
        boolean isScanningForEcu, String msg) {
        return execute(port, callbacks, bpAction, failureResult, isScanningForEcu, msg,
            LinkManager.EcuCompatibilityListener.VOID);
    }

    public static <T> T execute(
        final String port,
        final UpdateOperationCallbacks callbacks,
        final BinaryProtocolAction<T> bpAction,
        final T failureResult,
        boolean isScanningForEcu,
        String msg,
        LinkManager.EcuCompatibilityListener compatibilityListener) {
        return execute(port, callbacks, bpAction, failureResult, isScanningForEcu, msg,
            compatibilityListener, (signature, failedPort) -> {});
    }

    public static <T> T execute(
        final String port,
        final UpdateOperationCallbacks callbacks,
        final BinaryProtocolAction<T> bpAction,
        final T failureResult,
        boolean isScanningForEcu,
        String msg,
        LinkManager.EcuCompatibilityListener compatibilityListener,
        LinkManager.MissingIniListener missingIniListener) {
        return execute(port, callbacks, bpAction, failureResult, isScanningForEcu, true, msg,
            compatibilityListener, missingIniListener, DEFAULT_ACTION_TIMEOUT_SECONDS, 1);
    }

    private static <T> T execute(
        final String port,
        final UpdateOperationCallbacks callbacks,
        final BinaryProtocolAction<T> bpAction,
        final T failureResult,
        boolean isScanningForEcu,
        boolean needImage,
        String msg,
        LinkManager.EcuCompatibilityListener compatibilityListener,
        LinkManager.MissingIniListener missingIniListener,
        int actionTimeoutSeconds,
        int connectAttempts) {
        final AtomicReference<T> executionResult = new AtomicReference<>(failureResult);
        try (LinkManager linkManager = new LinkManager()
            .setEcuCompatibilityListener(compatibilityListener)
            .setMissingIniListener(missingIniListener)
            .setNeedPullText(false)
            .setNeedPullLiveData(true)
            .setNotifyGlobalStatusOnClose(false)
        ) {
            callbacks.logLine(String.format(msg + ": Connecting to port `%s`...", port));

            try {
                if (connectWithRetries(linkManager, port, callbacks, needImage, msg, connectAttempts)) {
                    callbacks.logLine(String.format(msg + ": Performing action on port %s...", port));
                    runAction(linkManager, port, callbacks, bpAction, executionResult, msg, actionTimeoutSeconds);
                } else {
                    callbacks.logLine(String.format("Failed to connect to port %s", port));
                }
            } catch (final InterruptedException e) {
                callbacks.logLine(String.format("Connection to port %s was interrupted", port));
            }
        }
        return executionResult.get();
    }

    /** Only the connection is retried: the action has not started yet, so nothing is sent twice. */
    static boolean connectWithRetries(final LinkManager linkManager, final String port,
                                      final UpdateOperationCallbacks callbacks, final boolean needImage,
                                      final String msg, final int attempts) throws InterruptedException {
        for (int attempt = 1; ; attempt++) {
            final CountDownLatch connectionLatch = new CountDownLatch(1);
            final AtomicBoolean connectionSuccess = new AtomicBoolean(false);
            connect(linkManager, port, new ConnectionStatusLogic.Listener() {
                @Override
                public void onConnectionStatus(boolean isConnected) {}

                @Override
                public void onConnectionFailed(String s) {
                    callbacks.logLine(String.format(msg + ": Connection failed: %s", s));
                    connectionLatch.countDown();
                }

                @Override
                public void onConnectionEstablished() {
                    connectionSuccess.set(true);
                    connectionLatch.countDown();
                }
            }, needImage);
            // No answer at all within a minute is not a transient failure.
            if (!connectionLatch.await(1, TimeUnit.MINUTES)) {
                return false;
            }
            if (connectionSuccess.get()) {
                return true;
            }
            if (attempt >= attempts) {
                return false;
            }
            callbacks.logLine(String.format("%s: Retrying connection (%d of %d)...", msg, attempt + 1, attempts));
            linkManager.close();
            Thread.sleep(CONNECT_RETRY_DELAY_MS);
        }
    }

    /** On timeout the caller closes the connection, which interrupts the action still running. */
    static <T> void runAction(final LinkManager linkManager, final String port, final UpdateOperationCallbacks callbacks,
                              final BinaryProtocolAction<T> bpAction, final AtomicReference<T> executionResult,
                              final String msg, final int timeoutSeconds) {
        final CountDownLatch actionLatch = new CountDownLatch(1);
        linkManager.execute(() -> {
            try {
                executionResult.set(bpAction.doWithBinaryProtocol(linkManager.getBinaryProtocol()));
            } finally {
                actionLatch.countDown();
            }
        });
        try {
            if (!actionLatch.await(timeoutSeconds, TimeUnit.SECONDS)) {
                callbacks.logLine(String.format("%s: not finished on port %s after %d seconds, closing the connection",
                    msg, port, timeoutSeconds));
            }
        } catch (final InterruptedException e) {
            callbacks.logLine(String.format("Action on port %s was interrupted", port));
        }
    }

    static void connect(final LinkManager linkManager, final String port,
                        final ConnectionStatusLogic.Listener listener, final boolean needImage) {
        if (needImage) {
            linkManager.startAndConnect(port, listener);
        } else {
            // [tag:post_flash_layout_reset] Recovery must connect before reading a possibly locked image.
            linkManager.start(port, listener);
            linkManager.getConnector().connectAndReadConfiguration(
                new BinaryProtocol.Arguments(false, false), listener);
        }
    }

    public static <T> T executeWithSuspendedPortScanner(
        final String port,
        final UpdateOperationCallbacks callbacks,
        final BinaryProtocolAction<T> bpAction,
        final T failureResult, ConnectivityContext connectivityContext,
        String msg) {
        return executeWithSuspendedPortScanner(port, callbacks, bpAction, failureResult,
            connectivityContext, msg, true);
    }

    static <T> T executeWithSuspendedPortScanner(
        final String port,
        final UpdateOperationCallbacks callbacks,
        final BinaryProtocolAction<T> bpAction,
        final T failureResult,
        final ConnectivityContext connectivityContext,
        final String msg,
        final boolean needImage
    ) {
        return executeWithSuspendedPortScanner(port, callbacks, bpAction, failureResult,
            connectivityContext, msg, needImage, DEFAULT_ACTION_TIMEOUT_SECONDS);
    }

    static <T> T executeWithSuspendedPortScanner(
        final String port,
        final UpdateOperationCallbacks callbacks,
        final BinaryProtocolAction<T> bpAction,
        final T failureResult,
        final ConnectivityContext connectivityContext,
        final String msg,
        final boolean needImage,
        final int actionTimeoutSeconds
    ) {
        try {
            callbacks.logLine(msg + ": Suspending port scanning...");
            try {
                long start = System.currentTimeMillis();
                connectivityContext.getPortScanner().suspend().await(1, TimeUnit.MINUTES);
                callbacks.logLine(String.format("Port scanning is suspended in %dms.", System.currentTimeMillis() - start));
            } catch (final InterruptedException e) {
                callbacks.logLine("Failed to suspend port scanning in a minute.");
                return failureResult;
            }
            log.info(msg + ": Executing " + callbacks);
            if (LinkManager.isSpecialNotSerial(port)) {
                log.info("Special " + port);
            } else {
                waitForPort(port);
            }
            return execute(port, callbacks, bpAction, failureResult, true, needImage, msg,
                LinkManager.EcuCompatibilityListener.VOID, (signature, failedPort) -> {}, actionTimeoutSeconds,
                CONNECT_ATTEMPTS);
        } finally {
            callbacks.logLine(msg + ": Resuming port scanning...");
            connectivityContext.getPortScanner().resume();
            callbacks.logLine("Port scanning is resumed.");
        }
    }

    private static void waitForPort(String port) {
        boolean portAvailable;
        {
            SerialPort[] commPorts = getCommPorts();
            portAvailable = contains(commPorts, port);
            log.info(port + ": Available right away? " + Arrays.toString(commPorts) + "; " + portAvailable);
            if (portAvailable) {
                log.info("Giving it " + JUST_IN_CASE + "ms just in case...");
                sleep(JUST_IN_CASE);
                return; // bail without extra logging
            }
        }
        // sometimes we need to wait for the port to re-appear
        long start = System.currentTimeMillis();
        while (!portAvailable && (System.currentTimeMillis() - start) < Timeouts.MINUTE) {
            sleep(200);
            portAvailable = contains(getCommPorts(), port);
        }
        log.info(port + ": Appeared: " + portAvailable + " in " + (System.currentTimeMillis() - start) + "ms");
        log.info("Giving it " + JUST_IN_CASE + "ms just in case...");
        sleep(JUST_IN_CASE);
    }

    private static boolean contains(SerialPort[] commPorts, String port) {
        Objects.requireNonNull(port, "port");
        for (SerialPort p : commPorts) {
            if (port.equals(p.getSystemPortName())) {
                return true;
            }
        }
        return false;
    }
}
