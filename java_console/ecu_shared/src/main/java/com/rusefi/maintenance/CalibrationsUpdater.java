package com.rusefi.maintenance;

import com.devexperts.logging.Logging;
import com.opensr5.ConfigurationImage;
import com.rusefi.ConnectivityContext;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.core.net.PropertiesHolder;
import com.rusefi.io.LinkManager;
import com.rusefi.io.UpdateOperationCallbacks;
import com.rusefi.maintenance.jobs.JobHelper;

import java.util.Arrays;
import java.util.concurrent.ExecutionException;

public enum CalibrationsUpdater {
    INSTANCE;

    private static final Logging log = Logging.getLogging(CalibrationsUpdater.class);
    static final String UPLOAD_TIMEOUT_PROPERTY = "calibration_upload_timeout_seconds";
    static final int DEFAULT_UPLOAD_TIMEOUT_SECONDS = 300;
    private static final int PROGRESS_CHUNK = 8 * 1024;

    /**
     * Covers every page of one upload: transfers, verification and flash writes. Slow CAN pacing or
     * slow flash can need more than a minute. Boards override the bundled value.
     */
    static int uploadTimeoutSeconds() {
        final String value = PropertiesHolder.getOverridableProperty(
            UPLOAD_TIMEOUT_PROPERTY, Integer.toString(DEFAULT_UPLOAD_TIMEOUT_SECONDS)).trim();
        try {
            final int seconds = Integer.parseInt(value);
            if (seconds > 0) {
                return seconds;
            }
        } catch (NumberFormatException ignored) {
            // Report the invalid value below.
        }
        // The ECU may have just been flashed and still need its tune: do not fail the upload over this.
        log.error(UPLOAD_TIMEOUT_PROPERTY + " must be a positive integer: " + value);
        return DEFAULT_UPLOAD_TIMEOUT_SECONDS;
    }

    public synchronized void updateCalibrations(
        final String port,
        final ConfigurationImage calibrationsImage,
        final UpdateOperationCallbacks callbacks,
        final Runnable onJobFinished, ConnectivityContext connectivityContext
    ) {
        JobHelper.doJob(() -> {
            if (updateCalibrations(port, calibrationsImage, callbacks, connectivityContext)) {
                callbacks.done();
            } else {
                callbacks.error();
            }
        }, onJobFinished);
    }

    public synchronized void updateCalibrations(
        final String port,
        final CalibrationsInfo calibrations,
        final UpdateOperationCallbacks callbacks,
        final Runnable onJobFinished,
        final ConnectivityContext connectivityContext
    ) {
        JobHelper.doJob(() -> {
            if (updateCalibrations(port, calibrations, callbacks, connectivityContext)) {
                callbacks.done();
            } else {
                callbacks.error();
            }
        }, onJobFinished);
    }

    public synchronized boolean updateCalibrations(
        final String port,
        final ConfigurationImage calibrationsImage,
        final UpdateOperationCallbacks callbacks, ConnectivityContext connectivityContext
    ) {
        boolean result = false;
        if (calibrationsImage != null) {
            final int calibrationsImageSize = calibrationsImage.getSize();
            callbacks.logLine(String.format(
                "Writing settings (%d bytes) to the ECU on %s...",
                calibrationsImageSize,
                port
            ));
            result = BinaryProtocolExecutor.executeWithSuspendedPortScanner(port, callbacks, binaryProtocol -> {
                try {
                    binaryProtocol.uploadChanges(calibrationsImage);
                    return true;
                } catch (IllegalStateException e) {
                    callbacks.logLine("ERROR: " + e.getMessage());
                    return false;
                }
            }, false, connectivityContext, "uploadChanges", true, uploadTimeoutSeconds());
            if (result) {
                callbacks.logLine(String.format(
                    "Settings (%d bytes) written to the ECU on %s",
                    calibrationsImageSize,
                    port
                ));
            } else {
                callbacks.logLine(String.format(
                    "Couldn't write settings (%d bytes) to the ECU on %s",
                    calibrationsImageSize,
                    port
                ));
            }
        } else {
            callbacks.logLine("ERROR: There are no settings to write.");
        }
        return result;
    }

    public synchronized boolean updateCalibrations(
        final String port,
        final CalibrationsInfo calibrations,
        final UpdateOperationCallbacks callbacks,
        final ConnectivityContext connectivityContext
    ) {
        if (calibrations == null) {
            callbacks.logLine("ERROR: There are no settings to write.");
            return false;
        }
        return BinaryProtocolExecutor.executeWithSuspendedPortScanner(
            port,
            callbacks,
            binaryProtocol -> {
                try {
                    return uploadPages(binaryProtocol, calibrations, callbacks);
                } catch (IllegalStateException e) {
                    log.error("uploadCalibrationPages failed", e);
                    callbacks.logLine("ERROR: " + e.getMessage());
                    return false;
                }
            },
            false,
            connectivityContext,
            "uploadCalibrationPages",
            true,
            uploadTimeoutSeconds()
        );
    }

    /**
     * Uploads calibrations via a live {@link BinaryProtocol} without opening a fresh connection.
     * All IO is submitted through {@link LinkManager#submit} so it is serialized with the pull thread.
     * The caller must NOT be on the Swing EDT.
     */
    public synchronized boolean updateCalibrations(
        final BinaryProtocol bp,
        final LinkManager lm,
        final ConfigurationImage calibrationsImage,
        final UpdateOperationCallbacks callbacks
    ) {
        if (calibrationsImage == null) {
            callbacks.logLine("ERROR: There are no settings to write.");
            return false;
        }
        final int size = calibrationsImage.getSize();
        callbacks.logLine(String.format("Writing settings (%d bytes) to the ECU...", size));
        final boolean[] result = {false};
        try {
            lm.submit(() -> {
                try {
                    bp.uploadChanges(calibrationsImage);
                    result[0] = true;
                } catch (IllegalStateException e) {
                    callbacks.logLine("ERROR: " + e.getMessage());
                }
            }).get();
        } catch (ExecutionException | InterruptedException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            callbacks.logLine("Couldn't write the settings to the ECU: " + e.getMessage());
            return false;
        }
        if (result[0]) {
            callbacks.logLine(String.format("Settings (%d bytes) written to the ECU", size));
        } else {
            callbacks.logLine(String.format("Couldn't write settings (%d bytes) to the ECU", size));
        }
        return result[0];
    }

    public synchronized boolean updateCalibrations(
        final BinaryProtocol bp,
        final LinkManager lm,
        final CalibrationsInfo calibrations,
        final UpdateOperationCallbacks callbacks
    ) {
        if (calibrations == null) {
            callbacks.logLine("ERROR: There are no settings to write.");
            return false;
        }
        final boolean[] result = {false};
        try {
            lm.submit(() -> result[0] = uploadPages(bp, calibrations, callbacks)).get();
        } catch (ExecutionException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            callbacks.logLine("Couldn't write the settings to the ECU: " + e.getMessage());
            return false;
        }
        return result[0];
    }

    static boolean uploadPages(
        final BinaryProtocol binaryProtocol,
        final CalibrationsInfo calibrations,
        final UpdateOperationCallbacks callbacks
    ) {
        try {
            int part = 0;
            for (int pageIdentifier : calibrations.getPagesToWrite()) {
                final ConfigurationImage image = calibrations.getPage(pageIdentifier).getConfigurationImage();
                final String page = String.format("part %d of %d", ++part, calibrations.getPagesToWrite().size());
                log.info(String.format("Writing %s: page 0x%04X (%d bytes)", page, pageIdentifier, image.getSize()));
                callbacks.updateStatus("Writing settings, " + page + "...");
                // Reports the flash write, which can take many seconds per page.
                binaryProtocol.setSaveProgressListener(
                    message -> callbacks.updateStatus("Settings, " + page + ": " + message));
                if (pageIdentifier == 0) {
                    binaryProtocol.uploadChanges(image);
                    continue;
                }
                if (!uploadSecondaryPage(binaryProtocol, pageIdentifier, page, image, callbacks)) {
                    return false;
                }
            }
            return true;
        } finally {
            binaryProtocol.setSaveProgressListener(null);
        }
    }

    private static boolean uploadSecondaryPage(
        final BinaryProtocol binaryProtocol,
        final int pageIdentifier,
        final String page,
        final ConfigurationImage image,
        final UpdateOperationCallbacks callbacks
    ) {
        final int size = image.getSize();
        for (int offset = 0; offset < size; offset += PROGRESS_CHUNK) {
            final int count = Math.min(PROGRESS_CHUNK, size - offset);
            binaryProtocol.writeInBlocks(image.getContent(), offset, offset, count, pageIdentifier);
            if (size > PROGRESS_CHUNK) {
                callbacks.updateStatus(String.format("Settings, %s: sent %d of %d bytes", page, offset + count, size));
            }
        }
        callbacks.updateStatus("Settings, " + page + ": checking...");
        final byte[] uploaded = binaryProtocol.readFromPage(pageIdentifier, 0, size);
        if (!Arrays.equals(image.getContent(), uploaded)) {
            callbacks.logLine("The settings on the ECU don't match what was sent (" + page + ").");
            return false;
        }
        if (!binaryProtocol.burnPage(pageIdentifier, uploaded)) {
            callbacks.logLine("The ECU couldn't save the settings (" + page + ").");
            return false;
        }
        return true;
    }
}
