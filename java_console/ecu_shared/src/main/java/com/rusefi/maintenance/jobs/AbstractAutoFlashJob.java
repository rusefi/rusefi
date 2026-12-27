package com.rusefi.maintenance.jobs;

import com.rusefi.AvailableHardware;
import com.rusefi.ConnectivityContext;
import com.rusefi.PortResult;
import com.rusefi.SerialPortType;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.io.LinkManager;
import com.rusefi.io.UpdateOperationCallbacks;
import com.rusefi.io.can.NativeCanPorts;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.util.concurrent.TimeUnit;

abstract class AbstractAutoFlashJob extends AsyncJobWithContext<SerialPortWithParentComponentJobContext> {
    /** Wall-clock + sleep seam so {@link #awaitEcuPort} is testable without real time. */
    interface Clock {
        long millis();
        void sleep(long ms) throws InterruptedException;
    }

    static final Clock SYSTEM_CLOCK = new Clock() {
        @Override
        public long millis() {
            return System.currentTimeMillis();
        }

        @Override
        public void sleep(final long ms) throws InterruptedException {
            Thread.sleep(ms);
        }
    };

    protected final ConnectivityContext connectivityContext;
    private final @Nullable LinkManager linkManager;

    protected AbstractAutoFlashJob(final String name, final PortResult port, final JComponent parent,
                                   final ConnectivityContext connectivityContext,
                                   final @Nullable LinkManager linkManager) {
        super(name, new SerialPortWithParentComponentJobContext(port, parent));
        this.connectivityContext = connectivityContext;
        this.linkManager = linkManager;
    }

    protected abstract boolean flash(LinkManager lm, BinaryProtocol bp, UpdateOperationCallbacks callbacks);

    protected boolean isFlashAllowed(BinaryProtocol bp, UpdateOperationCallbacks callbacks) {
        return true;
    }

    /** Keep step-level callbacks from publishing a full-job outcome before reconnect recovery. */
    private static final class FlashCallbacks implements UpdateOperationCallbacks {
        private final UpdateOperationCallbacks delegate;
        private boolean warned;
        private boolean failed;

        private FlashCallbacks(UpdateOperationCallbacks delegate) {
            this.delegate = delegate;
        }

        @Override
        public void log(String message, boolean breakLineOnTextArea, boolean sendToLogger) {
            delegate.log(message, breakLineOnTextArea, sendToLogger);
        }

        @Override
        public void logLine(String message) {
            delegate.logLine(message);
        }

        @Override
        public boolean isInteractive() {
            return delegate.isInteractive();
        }

        @Override
        public void updateProgress(int percent) {
            delegate.updateProgress(percent);
        }

        @Override
        public void updateStatus(String message) {
            delegate.updateStatus(message);
        }

        @Override
        public void updateFirmwarePhase(UpdateOperationCallbacks.FirmwareUpdateStage stage) {
            delegate.updateFirmwarePhase(stage);
        }

        @Override
        public void firmwareUpdateBlocked(String reason) {
            delegate.firmwareUpdateBlocked(reason);
        }

        @Override
        public void firmwareHandoffStarted() {
            delegate.firmwareHandoffStarted();
        }

        @Override
        public void done() {
            // A nested step finishing does not complete the enclosing update or erase its warnings.
        }

        @Override
        public void warning() {
            warned = true;
        }

        @Override
        public void error() {
            failed = true;
        }

        @Override
        public void clear() {
            // A nested step may clear presentation, but cannot erase the enclosing job's outcome.
            delegate.clear();
        }
    }

    @Override
    public void doJob(final UpdateOperationCallbacks callbacks, final Runnable onJobFinished) {
        final LinkManager lm = linkManager;
        boolean firmwareHandoffStarted = false;
        try {
            if (lm == null) {
                callbacks.logLine("ERROR: No live LinkManager available — auto-connect to an ECU first.");
                callbacks.error();
                return;
            }
            final BinaryProtocol bp = JobHelper.awaitBinaryProtocol(lm, callbacks);
            if (bp == null) {
                callbacks.logLine("Timed out waiting for connection.");
                callbacks.error();
                return;
            }
            if (!isFlashAllowed(bp, callbacks)) {
                callbacks.error();
                return;
            }
            try {
                callbacks.firmwareHandoffStarted();
            } catch (RuntimeException e) {
                callbacks.logLine("Unable to prepare firmware handoff: " + e.getMessage());
                callbacks.error();
                return;
            }
            firmwareHandoffStarted = true;
            final FlashCallbacks flashCallbacks = new FlashCallbacks(callbacks);
            final boolean updateStepsCompleted = flash(lm, bp, flashCallbacks);

            // Recover the live connection even when calibration restore failed: the firmware itself may
            // have flashed successfully. Keep the job busy until recovery finishes so no other action can
            // take the port between programming and reconnect.
            lm.getCommandQueue().clearPendingCommands();
            connectivityContext.getPortScanner().resume();
            callbacks.updateFirmwareProgress(UpdateOperationCallbacks.FirmwareUpdateStage.RECONNECT, 0);
            final String detectedPort = awaitEcuPort(TimeUnit.SECONDS.toMillis(60), SYSTEM_CLOCK);
            if (detectedPort != null) {
                PortResult portToCache = new PortResult(detectedPort, context.getPort().type);
                for (PortResult candidate : connectivityContext.getCurrentHardware().getKnownPorts()) {
                    if (detectedPort.equals(candidate.port)) {
                        portToCache = candidate;
                        break;
                    }
                }
                connectivityContext.getPortScanner().cachePort(portToCache);
                lm.reconnect(detectedPort);
            } else {
                callbacks.logLine("ECU did not re-appear after flashing — reconnect manually once it enumerates.");
            }
            // reconnect() starts a connection attempt, not a verified live session. In particular, a
            // successful programming/settings step must not hide a failed port-reappearance wait.
            if (updateStepsCompleted && detectedPort != null && !flashCallbacks.failed) {
                callbacks.logLine("Firmware update steps finished. Reconnect requested on " + detectedPort
                    + ". Verify the installed firmware version and settings before using the ECU.");
                if (flashCallbacks.warned) {
                    callbacks.logLine("Settings warnings remain; review the report before using the ECU.");
                    callbacks.warning();
                } else {
                    callbacks.done();
                }
            } else {
                callbacks.logLine("Firmware update did not finish all update/reconnect steps. "
                    + "Programming may have succeeded; review the report and verify the ECU before using it.");
                callbacks.error();
            }
        } finally {
            if (firmwareHandoffStarted && lm != null) {
                // CalibrationsHelper temporarily uses disconnect() to keep reconnect attempts away from
                // the port while flashing. Re-arm before completion listeners resume the watchdog.
                lm.allowAutomaticReconnect();
            }
            onJobFinished.run();
        }
    }

    /**
     * Poll the scanner's detected hardware for a connectable ECU port (the rebooted board, possibly on a
     * renumbered port), up to {@code timeoutMs}. Returns the port name, or null on timeout. Uses the
     * scanner's own detection (which caches the port, so the subsequent reconnect doesn't collide with a
     * probe) instead of a competing autodetect. [tag:better_ux_for_flashing]
     */
    // package-private + injected Clock so AbstractAutoFlashJobAwaitEcuPortTest can drive the
    // renumber-follow / bootloader-grace decisions without real time. Production passes SYSTEM_CLOCK.
    String awaitEcuPort(final long timeoutMs, final Clock clock) {
        final long start = clock.millis();
        final long deadline = start + timeoutMs;
        // A *successful* flash reboots the board through the bootloader back to firmware, so a brief
        // bootloader/Unknown flicker while it re-enumerates is normal — give the ECU time to come up
        // before concluding (only on a *persistent* bootloader) that the flash was interrupted and no ECU
        // is coming. This avoids bailing before the ECU is ready. [tag:better_ux_for_flashing]
        final long bootloaderGraceMs = 5_000;
        while (clock.millis() < deadline) {
            final AvailableHardware hw = connectivityContext.getCurrentHardware();
            String fallbackPort = null;
            for (final PortResult p : hw.getKnownPorts()) {
                if (p.isEcu()) {
                    // Discovery's SocketCAN alias and an explicit interface can name the same ECU.
                    // Return the discovered spelling so cachePort pins the scanner's actual entry.
                    if (NativeCanPorts.isSameEndpoint(p.port, context.getPort().port)) {
                        return p.port;
                    }
                    if (fallbackPort == null) {
                        fallbackPort = p.port;
                    }
                }
            }
            if (fallbackPort != null && !LinkManager.isCanPort(context.getPort().port)) {
                return fallbackPort;
            }
            final boolean inBootloader = !hw.getKnownPorts(SerialPortType.OpenBlt).isEmpty() || hw.isDfuFound();
            if (inBootloader && (clock.millis() - start) > bootloaderGraceMs) {
                // Persistently a bootloader (interrupted flash) — stop waiting so we don't hold the job
                // executor and block the user's next flash attempt.
                return null;
            }
            try {
                clock.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return null;
    }

}
