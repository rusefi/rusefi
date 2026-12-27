package com.rusefi.maintenance;

import com.devexperts.logging.Logging;
import com.opensr5.*;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.*;
import com.rusefi.ConnectivityContext;
import com.rusefi.PortResult;
import com.rusefi.SerialPortType;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.BinaryProtocolLocalCache;
import com.rusefi.binaryprotocol.IniNotFoundException;
import com.rusefi.config.generated.Integration;
import com.rusefi.core.RusEfiSignature;
import com.rusefi.core.SignatureHelper;
import com.rusefi.core.ui.AutoupdateUtil;
import com.rusefi.core.ui.CalibrationBackupFailureAction;
import com.rusefi.core.ui.CalibrationBackupFailureDialog;
import com.rusefi.io.LinkManager;
import com.rusefi.io.UpdateOperationCallbacks;
import org.jetbrains.annotations.Nullable;
import com.rusefi.maintenance.migration.migrators.ComposedTuneMigrator;
import com.rusefi.maintenance.migration.TuneMigrationContext;
import com.rusefi.maintenance.jobs.OpenBltManualJob.RestoreResult;
import com.rusefi.tune.ConfigurationImageGetterSetter2;
import com.rusefi.tune.xml.Constant;
import com.rusefi.tune.xml.Msq;
import com.rusefi.tune.xml.SavedTuneValues;
import com.rusefi.ui.basic.MigrateSettingsCheckboxState;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import com.rusefi.util.RestorePointStore;

import javax.swing.JComponent;
import javax.swing.SwingUtilities;

import static com.devexperts.logging.Logging.getLogging;
import static com.rusefi.maintenance.CallbacksWaitingUtil.waitForPredicate;
import static com.rusefi.util.TuneBackupUtil.saveConfigurationImageToFiles;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.util.Collections.emptySet;

public class CalibrationsHelper {
    private static final Logging log = getLogging(CalibrationsHelper.class);

    /** One line per restored setting; the MCP server recognises these lines to leave them out of its reply. */
    public static final String RESTORED_FIELD_PREFIX = "Restoring setting ";

    static final SimpleDateFormat DATE_FORMAT = new SimpleDateFormat("yyyy-MM-dd-HH.mm.ss");
    private static final String RUSEFI_FORCE_CALIBRATIONS_RESTORE = System.getenv("RUSEFI_FORCE_CALIBRATIONS_RESTORE");
    private static final int MAX_CALIBRATION_RETRIES = 3;

    /** Most recent tune successfully read+backed up off a live ECU this session. Used to restore the
     *  tune after a manual OpenBLT flash, where the board is already in the bootloader before flashing
     *  (no live ECU to read pre-flash like the auto path does). [tag:better_ux_for_flashing] */
    private static volatile Optional<CalibrationsInfo> lastEcuCalibrations = Optional.empty();

    /**
     * [tag:restore_points] The tune read before a firmware update, every page, kept as a restore point alongside the
     * update's own backup. A failure is logged and the update goes on.
     */
    static void saveRestorePoint(CalibrationsInfo calibrations, UpdateOperationCallbacks callbacks) {
        try {
            RestorePointStore.shared()
                .saveQuietly(calibrations.generateMsq(), RestorePointStore.Reason.BEFORE_FIRMWARE_UPDATE, null)
                .ifPresent(point -> callbacks.logLine("Restore point saved: " + point.file.getFileName()));
        } catch (RuntimeException e) {
            log.error("Failed to make a restore point before the update: " + e, e);
        }
    }

    public static void discardLastEcuCalibrations() {
        lastEcuCalibrations = Optional.empty();
    }

    static void setLastEcuCalibrationsForUnitTest(Optional<CalibrationsInfo> calibrations) {
        lastEcuCalibrations = calibrations;
    }

    static boolean hasLastEcuCalibrationsForUnitTest() {
        return lastEcuCalibrations.isPresent();
    }

    public enum FirmwareUpdatePolicy {
        FORWARD_MIGRATION,
        ROLLBACK_RESTORE_OR_RESET
    }

    public static class MergeResult {
        public final Optional<CalibrationsInfo> mergedCalibrations;
        public final List<String> failedFields;

        public MergeResult(Optional<CalibrationsInfo> mergedCalibrations, List<String> failedFields) {
            this.mergedCalibrations = mergedCalibrations;
            this.failedFields = failedFields;
        }
    }

    enum PostMergeDecision {
        /** merged calibration is usable - write it to the ECU */
        WRITE_MERGED,
        /** leave the freshly-flashed ECU on its firmware defaults */
        RESET_TO_DEFAULTS,
        /** user aborted the firmware update */
        CANCEL,
        /** re-read the calibration from the ECU and merge again */
        RETRY
    }

    /**
     *
     * <ul>
     *     <li>no failed fields -> strict-equivalent success, write the merged tune (action ignored)</li>
     *     <li>CANCEL -> abort; RESET_ALL -> defaults; RETRY -> re-read and merge again</li>
     *     <li>SKIP_FAILED_FIELDS -> write the partial merge if usable, else fall back to defaults</li>
     * </ul>
     */
    static PostMergeDecision decidePostMerge(final MergeResult mergeResult, final CalibrationBackupFailureAction action) {
        if (mergeResult.failedFields.isEmpty()) {
            return PostMergeDecision.WRITE_MERGED;
        }
        if (action == CalibrationBackupFailureAction.CANCEL) {
            return PostMergeDecision.CANCEL;
        }
        if (action == CalibrationBackupFailureAction.RESET_ALL) {
            return PostMergeDecision.RESET_TO_DEFAULTS;
        }
        if (action == CalibrationBackupFailureAction.RETRY) {
            return PostMergeDecision.RETRY;
        }
        // SKIP_FAILED_FIELDS: accept the partial merge if usable, otherwise reset to defaults
        return mergeResult.mergedCalibrations.isPresent()
            ? PostMergeDecision.WRITE_MERGED
            : PostMergeDecision.RESET_TO_DEFAULTS;
    }

    static boolean startCalibrationRestoreIfSelected(
        final MergeResult mergeResult,
        final UpdateOperationCallbacks callbacks
    ) {
        if (!mergeResult.mergedCalibrations.isPresent()
            || (callbacks.isInteractive() && !MigrateSettingsCheckboxState.isMigrationNeeded)) {
            return false;
        }

        callbacks.updateFirmwareProgress(UpdateOperationCallbacks.FirmwareUpdateStage.CALIBRATION_RESTORE, 0);
        return true;
    }

    public static void main(String[] args) {
//        args = new String[] {"destinationFileName.xml", "COM34"};
        if (args.length != 2) {
            System.err.println("File name and port are expected as command line arguments!");
        } else {
            final String destinationFileName = args[0];
            final String port = args[1];
            Optional<CalibrationsInfo> calibrationsInfo = readAndBackupCurrentCalibrations(port, UpdateOperationCallbacks.CONSOLE, destinationFileName);
            if (!calibrationsInfo.isPresent()) {
                System.err.printf("Failed to read current calibrations from %s port%n", port);
            } else {
                backUpCalibrationsInfo(calibrationsInfo.get(), destinationFileName + "_", UpdateOperationCallbacks.CONSOLE);
            }
        }
    }

    private static List<PortResult> waitForPortAppeared(
        final SerialPortType desiredPortType,
        final UpdateOperationCallbacks callbacks,
        final ConnectivityContext connectivityContext
    ) {
        return waitForPortAppeared(
            t -> t == desiredPortType,
            "Waiting for the ECU to come back...",
            callbacks,
            connectivityContext
        );
    }

    private static List<PortResult> waitForPortAppeared(
        final Predicate<SerialPortType> portTypeMatches,
        final String description,
        final UpdateOperationCallbacks callbacks,
        final ConnectivityContext connectivityContext
    ) {
        final List<PortResult> foundPorts = new ArrayList<>();
        waitForPredicate(
            description,
            () -> {
                final List<PortResult> knownPorts = connectivityContext.getCurrentHardware().getKnownPorts();
                final Set<String> osPorts = LinkManager.getCommPorts();
                // Invalidate any cached port that the OS no longer reports — forces the scanner
                // to re-probe on the next cycle and prevents returning stale results (e.g. a
                // port that vanished after an ECU reboot and re-enumeration).
                for (PortResult p : knownPorts) {
                    if (!isPortPresent(p, osPorts)) {
                        connectivityContext.getPortScanner().invalidatePort(p.port);
                    }
                }
                final List<PortResult> matching = knownPorts.stream()
                    .filter(p -> portTypeMatches.test(p.type))
                    .filter(p -> isPortPresent(p, osPorts))
                    .collect(Collectors.toList());
                foundPorts.addAll(matching);
                if (!foundPorts.isEmpty()) {
                    return true;
                }
                // Post-flash the scanner can probe the port while the ECU firmware is still
                // booting and classify it as Unknown (or stale EcuWithOpenblt from before the
                // reboot). The cache is otherwise sticky until the OS port disappears — force
                // a re-probe by invalidating non-matching classifications so the scanner's
                // next cycle re-inspects.
                for (PortResult p : knownPorts) {
                    if (!portTypeMatches.test(p.type)) {
                        connectivityContext.getPortScanner().invalidatePort(p.port);
                    }
                }
                return false;
            },
            callbacks
        );
        return foundPorts;
    }

    static boolean isPortPresent(final PortResult port, final Set<String> osPorts) {
        return LinkManager.isSpecialNotSerial(port.port) || osPorts.contains(port.port);
    }

    public static boolean updateFirmwareAndRestorePreviousCalibrations(
        final JComponent parent,
        final PortResult originalEcuPort,
        @Nullable final BinaryProtocol bp,
        @Nullable final LinkManager lm,
        final UpdateOperationCallbacks callbacks,
        final Supplier<Boolean> updateFirmware,
        final ConnectivityContext connectivityContext
    ) {
        return updateFirmwareAndRestorePreviousCalibrations(
            parent, originalEcuPort, bp, lm, callbacks, updateFirmware, connectivityContext,
            FirmwareUpdatePolicy.FORWARD_MIGRATION);
    }

    public static boolean updateFirmwareAndRestorePreviousCalibrations(
        final JComponent parent,
        final PortResult originalEcuPort,
        @Nullable final BinaryProtocol bp,
        @Nullable final LinkManager lm,
        final UpdateOperationCallbacks callbacks,
        final Supplier<Boolean> updateFirmware,
        final ConnectivityContext connectivityContext,
        final FirmwareUpdatePolicy policy
    ) {
        return updateFirmwareAndRestorePreviousCalibrations(
            parent, originalEcuPort, bp, lm, callbacks, () -> true, updateFirmware, connectivityContext, policy);
    }

    static boolean updateFirmwareAndRestorePreviousCalibrations(
        final JComponent parent,
        final PortResult originalEcuPort,
        @Nullable final BinaryProtocol bp,
        @Nullable final LinkManager lm,
        final UpdateOperationCallbacks callbacks,
        final Supplier<Boolean> beforeDisconnect,
        final Supplier<Boolean> updateFirmware,
        final ConnectivityContext connectivityContext,
        final FirmwareUpdatePolicy policy
    ) {
        AutoupdateUtil.assertNotAwtThread();

        callbacks.updateFirmwareProgress(UpdateOperationCallbacks.FirmwareUpdateStage.CALIBRATION_BACKUP, 0);

        final String timestampFileNameComponent = DATE_FORMAT.format(new Date());
        final String backupName = getFileNameWithoutExtension(timestampFileNameComponent, "backup_from_ecu");

        final Optional<CalibrationsInfo> prevCalibrations;
        boolean skipCalibrationRestore = false;

        int retryCount = 0;
        Optional<CalibrationsInfo> calibrations = Optional.empty();
        List<String> backupFailedFields = new ArrayList<>();

        while (retryCount <= MAX_CALIBRATION_RETRIES) {
            if (retryCount > 0) {
                callbacks.logLine("Trying to save your tune again (attempt " + retryCount + " of " + MAX_CALIBRATION_RETRIES + ")...");
                BinaryProtocol.sleep(5_000);
            }

            if (bp != null && lm != null) {
                final Optional<CalibrationsInfo>[] holder = new Optional[]{Optional.empty()};
                try {
                    lm.submit(() -> holder[0] = readAndBackupCurrentCalibrations(bp, callbacks, backupName)).get();
                } catch (ExecutionException | InterruptedException e) {
                    if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                    callbacks.logLine("Couldn't read your tune from the ECU: " + e.getMessage());
                    holder[0] = Optional.empty();
                }
                calibrations = holder[0];
            } else {
                calibrations = readAndBackupCurrentCalibrationsWithSuspendedPortScanner(
                    originalEcuPort.port, callbacks, backupName, connectivityContext);
            }

            if (calibrations.isPresent()) {
                saveRestorePoint(calibrations.get(), callbacks);
                break;
            }

            retryCount++;
            if (retryCount > MAX_CALIBRATION_RETRIES) {
                if (isUiContext(callbacks)) {
                    CalibrationBackupFailureAction action = showCalibrationFailureDialog(
                        parent,
                        "Couldn't save your tune from the ECU after " + MAX_CALIBRATION_RETRIES + " attempts.",
                        backupFailedFields,
                        false
                    );
                    if (action == CalibrationBackupFailureAction.RETRY) {
                        retryCount = 1;
                        continue;
                    } else if (action == CalibrationBackupFailureAction.CANCEL) {
                        callbacks.logLine("Update cancelled. Nothing was changed on the ECU.");
                        return false;
                    } else if (action == CalibrationBackupFailureAction.RESET_ALL) {
                        skipCalibrationRestore = true;
                    } else {
                        // SKIP_FAILED_FIELDS but no tune could be read at all -> nothing to merge, use defaults
                        skipCalibrationRestore = true;
                    }
                } else {
                    callbacks.logLine("Couldn't save your tune, so the update was stopped.");
                    return false;
                }
            }
        }

        prevCalibrations = calibrations;
        callbacks.updateFirmwareProgress(UpdateOperationCallbacks.FirmwareUpdateStage.CALIBRATION_BACKUP, 100);

        if (!prepareFirmwareHandoff(bp, lm, beforeDisconnect)) {
            return false;
        }

        if (!skipCalibrationRestore && !prevCalibrations.isPresent()) {
            callbacks.logLine("Couldn't save your tune, so the update was stopped.");
            return false;
        }

        if (!updateFirmware.get()) {
            return false;
        }

        final List<PortResult> ecuPortsAfterFirmwareUpdate = waitForPortAppeared(
            originalEcuPort.type,
            callbacks,
            connectivityContext
        );
        switch (ecuPortsAfterFirmwareUpdate.size()) {
            case 0: {
                callbacks.logLine("The ECU didn't come back after the update. Check its power and cable, then reconnect.");
                return false;
            }
            case 1: {
                final PortResult newEcuPort = ecuPortsAfterFirmwareUpdate.get(0);
                callbacks.updateFirmwareProgress(UpdateOperationCallbacks.FirmwareUpdateStage.CALIBRATION_FINALIZE, 0);
                callbacks.logLine(String.format(
                    "The ECU is back on %s.",
                    newEcuPort.port
                ));

                if (policy == FirmwareUpdatePolicy.FORWARD_MIGRATION
                    && !prepareCalibrationsForMigration(newEcuPort.port,
                        prevCalibrations.map(CalibrationsInfo::getIniFile).orElse(null),
                        callbacks, connectivityContext)) {
                    return false;
                }

                if (skipCalibrationRestore) {
                    callbacks.warning();
                    if (policy == FirmwareUpdatePolicy.ROLLBACK_RESTORE_OR_RESET) {
                        return resetRollbackDefaults(
                            newEcuPort,
                            timestampFileNameComponent,
                            callbacks,
                            connectivityContext);
                    }
                    callbacks.logLine("Your tune was not restored. The ECU will use default settings.");
                    final Optional<CalibrationsInfo> freshCalibrations = readAndBackupCurrentCalibrationsWithSuspendedPortScanner(
                        newEcuPort.port,
                        callbacks,
                        getFileNameWithoutExtension(timestampFileNameComponent, "fresh_from_ecu"),
                        connectivityContext
                    );
                    if (!freshCalibrations.isPresent()) {
                        callbacks.logLine("WARNING: Couldn't read the settings back from the ECU.");
                    } else {
                        callbacks.logLine("Read the new settings from the ECU.");
                    }
                    return true;
                }
                // The ECU's USB can briefly drop and re-enumerate right after the
                // scanner's probe. Retry a few times to ride out that transient window.
                Optional<CalibrationsInfo> updatedCalibrations = Optional.empty();
                for (int attempt = 1; attempt <= 3 && !updatedCalibrations.isPresent(); attempt++) {
                    if (attempt > 1) {
                        callbacks.logLine("Trying to read the ECU settings again (attempt " + attempt + ")...");
                        BinaryProtocol.sleep(5_000);
                    }
                    updatedCalibrations = readAndBackupCurrentCalibrationsWithSuspendedPortScanner(
                        newEcuPort.port,
                        callbacks,
                        getFileNameWithoutExtension(timestampFileNameComponent, "after_firmware_update"), connectivityContext
                    );
                }
                if (!updatedCalibrations.isPresent()) {
                    callbacks.logLine("Couldn't read the ECU settings after the update.");

                    if (policy == FirmwareUpdatePolicy.ROLLBACK_RESTORE_OR_RESET) {
                        callbacks.logLine("Couldn't check the settings after going back to the older firmware. Resetting them to defaults.");
                        return resetRollbackDefaults(
                            newEcuPort,
                            timestampFileNameComponent,
                            callbacks,
                            connectivityContext);
                    }

                    if (isUiContext(callbacks)) {
                        CalibrationBackupFailureAction action = showCalibrationFailureDialog(
                            parent,
                            "The new firmware is installed, but the ECU settings couldn't be read.",
                            new ArrayList<>(),
                            true
                        );
                        if (action == CalibrationBackupFailureAction.RESET_ALL) {
                            callbacks.logLine("Your tune was not restored. The ECU will use default settings.");
                            callbacks.warning();
                            return true;
                        } else if (action == CalibrationBackupFailureAction.CANCEL) {
                            callbacks.logLine("Stopped. The new firmware is installed, but your tune was not restored.");
                            return false;
                        } else if (action == CalibrationBackupFailureAction.RETRY) {
                            updatedCalibrations = readAndBackupCurrentCalibrationsWithSuspendedPortScanner(
                                newEcuPort.port,
                                callbacks,
                                getFileNameWithoutExtension(timestampFileNameComponent, "after_firmware_update_retry"),
                                connectivityContext
                            );
                            if (!updatedCalibrations.isPresent()) {
                                return false;
                            }
                        } else {
                            // SKIP_FAILED_FIELDS: a partial merge needs the calibration read back from
                            // the ECU, but here the whole read failed - there is nothing to merge. Leave
                            // the freshly flashed ECU on its default configuration instead of crashing on
                            // an empty Optional.
                            callbacks.logLine("Couldn't read the ECU settings, so your tune was not restored. The ECU will use default settings.");
                            callbacks.warning();
                            return true;
                        }
                    } else {
                        return false;
                    }
                }

                if (policy == FirmwareUpdatePolicy.ROLLBACK_RESTORE_OR_RESET) {
                    return restoreOrResetAfterRollback(
                        newEcuPort,
                        prevCalibrations.get(),
                        updatedCalibrations.get(),
                        timestampFileNameComponent,
                        callbacks,
                        connectivityContext);
                }

                // Try the strict-equivalent merge first: migrate every field, collecting any that fail.
                // mergeCalibrationsWithPartialFailure reports failures instead of throwing like the strict
                // mergeCalibrations, so an empty failedFields means a clean (strict) success - no prompt.
                MergeResult mergeResult = mergeCalibrationsWithPartialFailure(
                    prevCalibrations.get().getIniFile(),
                    prevCalibrations.get().generateMsq(),
                    updatedCalibrations.get(),
                    callbacks,
                    emptySet()
                );
                while (!mergeResult.failedFields.isEmpty()) {
                    callbacks.logLine("WARNING: " + mergeResult.failedFields.size()
                        + " setting(s) couldn't be carried over to the new firmware.");
                    // Strict restore would fail on these fields - let the user pick (full reset or partial
                    // merge). Headless has no dialog, so default to accepting the partial merge.
                    final CalibrationBackupFailureAction action = isUiContext(callbacks)
                        ? showCalibrationFailureDialog(
                            parent,
                            mergeResult.failedFields.size() + " setting(s) couldn't be carried over to the new firmware.",
                            mergeResult.failedFields,
                            true)
                        : CalibrationBackupFailureAction.SKIP_FAILED_FIELDS;
                    final PostMergeDecision decision = decidePostMerge(mergeResult, action);
                    if (decision == PostMergeDecision.CANCEL) {
                        callbacks.logLine("Stopped. The new firmware is installed, but your tune was not restored.");
                        return false;
                    } else if (decision == PostMergeDecision.RESET_TO_DEFAULTS) {
                        callbacks.logLine("Your tune was not restored. The ECU will use default settings.");
                        callbacks.warning();
                        return true;
                    } else if (decision == PostMergeDecision.RETRY) {
                        final Optional<CalibrationsInfo> reread = readAndBackupCurrentCalibrationsWithSuspendedPortScanner(
                            newEcuPort.port,
                            callbacks,
                            getFileNameWithoutExtension(timestampFileNameComponent, "after_firmware_update_retry"),
                            connectivityContext
                        );
                        if (!reread.isPresent()) {
                            // can't read the config image anymore -> reset to defaults
                            callbacks.logLine("Couldn't read the ECU settings, so your tune was not restored. The ECU will use default settings.");
                            callbacks.warning();
                            return true;
                        }
                        updatedCalibrations = reread;
                        mergeResult = mergeCalibrationsWithPartialFailure(
                            prevCalibrations.get().getIniFile(),
                            prevCalibrations.get().generateMsq(),
                            updatedCalibrations.get(),
                            callbacks,
                            emptySet()
                        );
                        continue;
                    }
                    // WRITE_MERGED: accept the partial merge (good fields applied, failed ones at defaults)
                    callbacks.logLine("Restoring the rest of your tune. " + mergeResult.failedFields.size()
                        + " setting(s) stay at the firmware defaults.");
                    callbacks.warning();
                    break;
                }

                // Headless callers have no checkbox to enable migration (its static default is false).
                if (startCalibrationRestoreIfSelected(mergeResult, callbacks)) {
                    if (!backUpCalibrationsInfo(
                        mergeResult.mergedCalibrations.get(),
                        getFileNameWithoutExtension(timestampFileNameComponent, "merged_to_write"),
                        callbacks
                    )) {
                        callbacks.logLine("Couldn't save a copy of the updated tune, so it was not written to the ECU.");
                        return false;
                    }
                    if (!CalibrationsUpdater.INSTANCE.updateCalibrations(
                        newEcuPort.port,
                        mergeResult.mergedCalibrations.get(),
                        callbacks,
                        connectivityContext
                    )) {
                        callbacks.logLine("Couldn't write your tune to the ECU.");
                        return false;
                    }
                    final Optional<CalibrationsInfo> mergedTuneFromEcu = readAndBackupCurrentCalibrationsWithSuspendedPortScanner(
                        newEcuPort.port,
                        callbacks,
                        getFileNameWithoutExtension(timestampFileNameComponent, "merged_from_ecu"),
                        connectivityContext
                    );
                    if (!mergedTuneFromEcu.isPresent()) {
                        callbacks.logLine("Couldn't read your tune back from the ECU to save a copy.");
                        return false;
                    }
                } else if (mergeResult.mergedCalibrations.isPresent()) {
                    callbacks.logLine("Your tune was not restored because that option is off. Check the settings before using the ECU.");
                    callbacks.warning();
                }
                return true;
            }
            default: {
                callbacks.logLine(String.format(
                    "Found more than one ECU after the update (%s). Your tune was not restored. Connect only one ECU.",
                    ecuPortsAfterFirmwareUpdate.stream()
                        .map(portResult -> portResult.port)
                        .collect(Collectors.joining(", "))
                ));
                return false;
            }
        }
    }

    static boolean prepareCalibrationsForMigration(
        final BinaryProtocol binaryProtocol,
        @Nullable final IniFileModel previousIni,
        final UpdateOperationCallbacks callbacks
    ) {
        try {
            final String signature = BinaryProtocol.getSignature(binaryProtocol.getStream());
            if (signature == null) {
                callbacks.logLine("Couldn't check the ECU settings after the update.");
                return false;
            }
            final IniFileModel updatedIni = BinaryProtocol.iniFileProvider.provide(signature);
            if (previousIni != null && calibrationLayoutsMatch(previousIni.getSignature(), updatedIni.getSignature())) {
                return true;
            }
            // [tag:post_flash_layout_reset] #10590: equal sizes/versions can hide changed offsets;
            // reset via a metadata-only connection before reading the destination for migration.
            callbacks.logLine("Setting the ECU to the new firmware's default settings first...");
            if (!rewriteConfiguration(binaryProtocol)) {
                callbacks.logLine("Couldn't reset the ECU settings, so your tune was not restored.");
                return false;
            }
            return true;
        } catch (IOException | IniNotFoundException e) {
            callbacks.logLine("Couldn't get the ECU ready to restore your tune: " + e.getMessage());
            return false;
        }
    }

    private static boolean prepareCalibrationsForMigration(
        final String port,
        @Nullable final IniFileModel previousIni,
        final UpdateOperationCallbacks callbacks,
        final ConnectivityContext connectivityContext
    ) {
        return prepareCalibrationsForMigration(
            () -> BinaryProtocolExecutor.executeWithSuspendedPortScanner(
                port, callbacks,
                bp -> prepareCalibrationsForMigration(bp, previousIni, callbacks),
                false, connectivityContext, "prepareCalibrationsForMigration", false),
            () -> {
                callbacks.logLine("Trying again...");
                BinaryProtocol.sleep(5_000);
            });
    }

    static boolean prepareCalibrationsForMigration(final Supplier<Boolean> prepare, final Runnable beforeRetry) {
        for (int attempt = 1; attempt <= 3; attempt++) {
            if (attempt > 1) {
                beforeRetry.run();
            }
            if (prepare.get()) {
                return true;
            }
        }
        return false;
    }

    static boolean rollbackLayoutsMatch(final CalibrationsInfo before, final CalibrationsInfo after) {
        return calibrationLayoutsMatch(before.getIniFile().getSignature(), after.getIniFile().getSignature());
    }

    private static boolean calibrationLayoutsMatch(final String beforeSignature, final String afterSignature) {
        final RusEfiSignature beforeParsed = SignatureHelper.parse(beforeSignature);
        final RusEfiSignature afterParsed = SignatureHelper.parse(afterSignature);
        if (beforeParsed == null || afterParsed == null
            || beforeParsed.getHash() == null || afterParsed.getHash() == null) {
            return beforeSignature.equals(afterSignature);
        }
        return beforeParsed.getHash().equals(afterParsed.getHash());
    }

    private static boolean restoreOrResetAfterRollback(
        final PortResult ecuPort,
        final CalibrationsInfo before,
        final CalibrationsInfo after,
        final String timestampFileNameComponent,
        final UpdateOperationCallbacks callbacks,
        final ConnectivityContext connectivityContext
    ) {
        if (rollbackLayoutsMatch(before, after)) {
            callbacks.logLine("Restoring your tune...");
            callbacks.updateFirmwareProgress(UpdateOperationCallbacks.FirmwareUpdateStage.CALIBRATION_RESTORE, 0);
            if (!CalibrationsUpdater.INSTANCE.updateCalibrations(
                ecuPort.port,
                before.withAllPagesToWrite(),
                callbacks,
                connectivityContext)) {
                return false;
            }
            return readAndBackupCurrentCalibrationsWithSuspendedPortScanner(
                ecuPort.port,
                callbacks,
                getFileNameWithoutExtension(timestampFileNameComponent, "rollback_restored_from_ecu"),
                connectivityContext).isPresent();
        }

        callbacks.logLine("Your tune doesn't fit this older firmware. Resetting the ECU to default settings.");
        return resetRollbackDefaults(ecuPort, timestampFileNameComponent, callbacks, connectivityContext);
    }

    private static boolean resetRollbackDefaults(
        final PortResult ecuPort,
        final String timestampFileNameComponent,
        final UpdateOperationCallbacks callbacks,
        final ConnectivityContext connectivityContext
    ) {
        callbacks.warning();
        final boolean reset = BinaryProtocolExecutor.executeWithSuspendedPortScanner(
            ecuPort.port,
            callbacks,
            CalibrationsHelper::rewriteConfiguration,
            false,
            connectivityContext,
            "rewriteconfig",
            false);
        if (!reset) {
            callbacks.logLine("Couldn't reset the ECU settings after going back to the older firmware.");
            return false;
        }

        return readAndBackupCurrentCalibrationsWithSuspendedPortScanner(
            ecuPort.port,
            callbacks,
            getFileNameWithoutExtension(timestampFileNameComponent, "rollback_defaults_from_ecu"),
            connectivityContext).isPresent();
    }

    private static boolean rewriteConfiguration(final BinaryProtocol binaryProtocol) {
        final byte[] response = binaryProtocol.executeCommand(
            Integration.TS_EXECUTE,
            BinaryProtocol.getTextCommandBytesOnlyText("rewriteconfig"),
            "rewriteconfig");
        return response != null && response.length == 1
            && response[0] == (byte) Integration.TS_RESPONSE_OK;
    }

    /**
     * Restore the tune after a <b>manual</b> OpenBLT flash.
     * <p>
     * The auto path reads the live ECU and restores it post-flash. The manual path starts with the
     * board already in the bootloader (no live ECU to read), so it restores {@link #lastEcuCalibrations}
     * - the last tune backed up off an ECU this session - onto the freshly flashed firmware.
     * <p>
     * Must NOT be called on the Swing EDT. [tag:better_ux_for_flashing]
     */
    public static void restorePreviousCalibrationsAfterManualFlash(
        final UpdateOperationCallbacks callbacks,
        final ConnectivityContext connectivityContext
    ) {
        // Keep the existing public API for shared callers; job owners use the explicit result below.
        final RestoreResult result = restorePreviousCalibrationsAfterManualFlashWithResult(callbacks, connectivityContext);
        if (result == RestoreResult.FAILED) {
            callbacks.error();
        } else if (result == RestoreResult.WARNING) {
            callbacks.warning();
        }
    }

    /** Reports the settings outcome without emitting a terminal job callback. */
    public static RestoreResult restorePreviousCalibrationsAfterManualFlashWithResult(
        final UpdateOperationCallbacks callbacks,
        final ConnectivityContext connectivityContext
    ) {
        AutoupdateUtil.assertNotAwtThread();
        callbacks.updateFirmwareProgress(UpdateOperationCallbacks.FirmwareUpdateStage.CALIBRATION_FINALIZE, 0);

        final Optional<CalibrationsInfo> prev = lastEcuCalibrations;
        if (!prev.isPresent()) {
            callbacks.logLine("There is no saved tune to restore. The ECU keeps the settings it has now.");
            return RestoreResult.WARNING;
        }

        // A freshly flashed board comes up as either Ecu or EcuWithOpenblt depending on the port
        // probe timing; accept both.
        final List<PortResult> ecuPorts = waitForPortAppeared(
            t -> t == SerialPortType.Ecu || t == SerialPortType.EcuWithOpenblt,
            "Waiting for the ECU to come back so your tune can be restored...",
            callbacks,
            connectivityContext
        );
        if (ecuPorts.size() != 1) {
            callbacks.logLine(String.format(
                "Your tune was not restored: exactly one ECU must be connected, but %d were found.", ecuPorts.size()));
            return RestoreResult.FAILED;
        }
        final String newEcuPort = ecuPorts.get(0).port;

        if (!prepareCalibrationsForMigration(newEcuPort, prev.get().getIniFile(), callbacks, connectivityContext)) {
            return RestoreResult.FAILED;
        }

        final String timestamp = DATE_FORMAT.format(new Date());
        Optional<CalibrationsInfo> freshCalibrations = Optional.empty();
        for (int attempt = 1; attempt <= 3 && !freshCalibrations.isPresent(); attempt++) {
            if (attempt > 1) {
                callbacks.logLine("Trying to read the ECU settings again (attempt " + attempt + ")...");
                BinaryProtocol.sleep(5_000);
            }
            freshCalibrations = readAndBackupCurrentCalibrationsWithSuspendedPortScanner(
                newEcuPort, callbacks,
                getFileNameWithoutExtension(timestamp, "after_manual_flash"), connectivityContext);
        }
        if (!freshCalibrations.isPresent()) {
            callbacks.logLine("Couldn't read the ECU settings, so your tune was not restored.");
            return RestoreResult.FAILED;
        }

        final MergeResult mergeResult = mergeCalibrationsWithPartialFailure(
            prev.get().getIniFile(),
            prev.get().generateMsq(),
            freshCalibrations.get(),
            callbacks,
            emptySet()
        );
        if (!mergeResult.failedFields.isEmpty()) {
            callbacks.logLine("WARNING: " + mergeResult.failedFields.size()
                + " setting(s) couldn't be carried over. They stay at the firmware defaults.");
        }
        if (!mergeResult.mergedCalibrations.isPresent()) {
            callbacks.logLine("There are no settings to write to the ECU.");
            return mergeResult.failedFields.isEmpty() ? RestoreResult.COMPLETE : RestoreResult.WARNING;
        }
        callbacks.updateFirmwareProgress(UpdateOperationCallbacks.FirmwareUpdateStage.CALIBRATION_RESTORE, 0);
        if (!CalibrationsUpdater.INSTANCE.updateCalibrations(
            newEcuPort,
            mergeResult.mergedCalibrations.get(),
            callbacks,
            connectivityContext
        )) {
            callbacks.logLine("Couldn't write your tune to the ECU.");
            return RestoreResult.FAILED;
        }
        callbacks.logLine("Your tune was written to the ECU. Check the settings before using it.");
        return mergeResult.failedFields.isEmpty() ? RestoreResult.COMPLETE : RestoreResult.WARNING;
    }

    /**
     * Imports a tune into the ECU using a live {@link BinaryProtocol} connection.
     * Reads, merges, and writes calibrations through the {@link LinkManager}'s executor queue so
     * the operation is safely interleaved with the pull thread without closing the connection.
     * Must NOT be called on the Swing EDT.
     */
    public static boolean importTune(
        final BinaryProtocol bp,
        final LinkManager lm,
        final Msq msqToImport,
        final UpdateOperationCallbacks callbacks,
        final ConnectivityContext connectivityContext
    ) {
        AutoupdateUtil.assertNotAwtThread();
        log.info("importTune via live BinaryProtocol connection");

        final String signature = msqToImport.versionInfo.getSignature();
        final IniFileModel iniFileToImport;
        try {
            iniFileToImport = BinaryProtocol.iniFileProvider.provide(signature);
        } catch (IniNotFoundException e) {
            callbacks.logLine(String.format("Couldn't find the settings file (INI) for this tune's firmware: %s", signature));
            return false;
        }

        final String timestampFileNameComponent = DATE_FORMAT.format(new Date());

        if (!backupTune(iniFileToImport, msqToImport,
                getFileNameWithoutExtension(timestampFileNameComponent, "tune_to_import"), callbacks)) {
            callbacks.logLine("Couldn't save a copy of the tune being loaded.");
            return false;
        }

        final String backupName = getFileNameWithoutExtension(timestampFileNameComponent, "backup_from_ecu");
        final Optional<CalibrationsInfo>[] prevTuneHolder = new Optional[]{Optional.empty()};
        try {
            lm.submit(() -> prevTuneHolder[0] = readAndBackupCurrentCalibrations(bp, callbacks, backupName)).get();
        } catch (ExecutionException | InterruptedException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            callbacks.logLine("Couldn't read your tune from the ECU: " + e.getMessage());
            return false;
        }
        if (!prevTuneHolder[0].isPresent()) {
            callbacks.logLine("Couldn't save the tune that is on the ECU now.");
            return false;
        }

        final MergeResult mergeResult = mergeCalibrationsWithPartialFailure(
            iniFileToImport, msqToImport, prevTuneHolder[0].get(), callbacks,
            new HashSet<>(Collections.singletonList("vinNumber"))
        );
        if (!mergeResult.failedFields.isEmpty()) {
            callbacks.logLine("WARNING: These settings don't fit this firmware and were not loaded: "
                + String.join(", ", mergeResult.failedFields));
        }
        final Optional<CalibrationsInfo> mergedTune = mergeResult.mergedCalibrations;

        if (mergedTune.isPresent()) {
            if (!backUpCalibrationsInfo(mergedTune.get(),
                    getFileNameWithoutExtension(timestampFileNameComponent, "merged_to_write"), callbacks)) {
                callbacks.logLine("Couldn't save a copy of the updated tune, so it was not written to the ECU.");
                return false;
            }
            if (!CalibrationsUpdater.INSTANCE.updateCalibrations(
                    bp, lm, mergedTune.get(), callbacks)) {
                callbacks.logLine("Couldn't write your tune to the ECU.");
                return false;
            }
            final String mergedBackupName = getFileNameWithoutExtension(timestampFileNameComponent, "merged_from_ecu");
            final Optional<CalibrationsInfo>[] mergedFromEcuHolder = new Optional[]{Optional.empty()};
            try {
                lm.submit(() -> mergedFromEcuHolder[0] =
                    readAndBackupCurrentCalibrations(bp, callbacks, mergedBackupName)).get();
            } catch (ExecutionException | InterruptedException e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                callbacks.logLine("Couldn't read your tune back from the ECU: " + e.getMessage());
                return false;
            }
            if (!mergedFromEcuHolder[0].isPresent()) {
                callbacks.logLine("Couldn't read your tune back from the ECU to save a copy.");
                return false;
            }
        }
        return true;
    }

    static boolean prepareFirmwareHandoff(
        @Nullable BinaryProtocol bp,
        @Nullable LinkManager lm,
        Supplier<Boolean> beforeDisconnect
    ) {
        if (!beforeDisconnect.get()) {
            return false;
        }

        // Always disconnect before flashing - the port must be free for ECU reboot to OpenBLT.
        if (bp != null && lm != null) {
            lm.disconnect();
        }
        return true;
    }

    static String getFileNameWithoutExtension(
        final String timestampNameComponent,
        final String fileNameComponent
    ) {
        return String.format("%s%s_%s",
            BinaryProtocolLocalCache.STATE_FOLDER,
            timestampNameComponent,
            fileNameComponent
        );
    }

    public static Optional<CalibrationsInfo> readCurrentCalibrations(
        final BinaryProtocol binaryProtocol,
        final UpdateOperationCallbacks callbacks
    ) {
        return readCalibrationsInfo(binaryProtocol, callbacks);
    }

    private static Optional<CalibrationsInfo> readCalibrationsInfo(
        final BinaryProtocol binaryProtocol,
        final UpdateOperationCallbacks callbacks) {
        try {
            final String signature = BinaryProtocol.getSignature(binaryProtocol.getStream());
            if (signature == null) {
                log.info("No response from " + binaryProtocol.getStream());
                callbacks.logLine("The ECU didn't answer.");
                return Optional.empty();
            }
            callbacks.logLine(String.format("ECU firmware: %s", signature));
            final IniFileModel iniFile;
            try {
                iniFile = BinaryProtocol.iniFileProvider.provide(signature);
            } catch (IniNotFoundException e) {
                throw new RuntimeException(e);
            }
            Objects.requireNonNull(iniFile);
            final int pageSize = iniFile.getMetaInfo().getPageSize(0);
            log.info("Page size is " + pageSize);
            // A cached INI can describe this layout while carrying an older firmware date.
            // Preserve the live identity, also used by port compatibility/bootloader tracking.
            final ConfigurationImageMetaVersion0_0 meta = new ConfigurationImageMetaVersion0_0(pageSize, signature);
            callbacks.logLine("Reading the settings from the ECU...");
            final ConfigurationImageWithMeta image = binaryProtocol.readFullImageFromController(meta);
            if (image.isEmpty()) {
                callbacks.logLine("The settings on the ECU are missing or damaged.");
                return Optional.empty();
            }
            final Map<Integer, ConfigurationImageWithMeta> pages = new TreeMap<>();
            pages.put(0, image);
            for (int pageIndex = 1; pageIndex < iniFile.getMetaInfo().getnPages(); pageIndex++) {
                final int pageIdentifier = iniFile.getMetaInfo().getPageIdentifier(pageIndex);
                final int secondaryPageSize = iniFile.getMetaInfo().getPageSize(pageIndex);
                log.info(String.format(
                    "Reading calibration page 0x%04X (%d bytes)...",
                    pageIdentifier,
                    secondaryPageSize
                ));
                final byte[] content = binaryProtocol.readFromPage(pageIdentifier, 0, secondaryPageSize);
                if (content == null) {
                    callbacks.logLine(String.format("Couldn't read all the settings from the ECU (page 0x%04X).", pageIdentifier));
                    return Optional.empty();
                }
                pages.put(
                    pageIdentifier,
                    new ConfigurationImageWithMeta(
                        new ConfigurationImageMetaVersion0_0(secondaryPageSize, signature),
                        content,
                        // [tag:image_byte_order] same order as the main page
                        image.getConfigurationImage().getByteOrder()
                    )
                );
            }
            return Optional.of(new CalibrationsInfo(iniFile, pages, emptySet()));
        } catch (final IOException e) {
            log.error("Failed to read meta:", e);
            callbacks.logLine("Couldn't read the settings from the ECU.");
            return Optional.empty();
        }
    }

    private static boolean backupTune(
        final IniFileModel ini,
        final Msq msq,
        final String fileName,
        final UpdateOperationCallbacks callbacks
    )  {
        try {
            final String iniFileName = String.format("%s.ini", fileName);
            final Path iniFilePath = Paths.get(ini.getIniFilePath());
            log.info(String.format("Backing up ini-file `%s`...", iniFilePath));
            Files.copy(
                iniFilePath,
                Paths.get(iniFileName),
                REPLACE_EXISTING
            );
            log.info(String.format(
                "`%s` ini-file is backed up as `%s`",
                iniFilePath.getFileName(),
                iniFileName
            ));

            final String msqFileName = String.format("%s.msq", fileName);
            log.info(String.format("Backing up msq-file to %s...", msqFileName));
            msq.writeXmlFile(msqFileName);
            callbacks.logLine(String.format("Tune saved to `%s`", msqFileName));

            return true;
        } catch (final Exception e) {
            log.error("Backing up tune failed:", e);
            callbacks.logLine("Couldn't save the tune: " + e);
            return false;
        }
    }

    public static boolean backUpCalibrationsInfo(
        final CalibrationsInfo calibrationsInfo,
        final String fileName,
        final UpdateOperationCallbacks callbacks
    ) {
        try {
            final String iniFileName = String.format("%s.ini", fileName);
            final IniFileModel ini = calibrationsInfo.getIniFile();
            final Path iniFilePath = Paths.get(ini.getIniFilePath());
            log.info(String.format("Backing up current ini-file `%s`...", iniFilePath));
            Files.copy(
                iniFilePath,
                Paths.get(iniFileName),
                REPLACE_EXISTING
            );
            log.info(String.format(
                "`%s` ini-file is backed up as `%s`",
                iniFilePath.getFileName(),
                iniFileName
            ));

            final String zipFileName = String.format("%s.zip", fileName);
            final String msqFileName = String.format("%s.msq", fileName);
            log.info(String.format(
                "Backing up calibrations to files `%s` and `%s`...",
                zipFileName,
                msqFileName
            ));
            saveConfigurationImageToFiles(calibrationsInfo, zipFileName, msqFileName);
            callbacks.logLine(String.format(
                "Tune saved to `%s` and `%s`",
                zipFileName,
                msqFileName
            ));
            return true;
        } catch (final Exception e) {
            log.error("Backing up calibrations failed:", e);
            callbacks.logLine("Couldn't save the tune: " + e);
            return false;
        }
    }

    public static Optional<CalibrationsInfo> readCurrentCalibrations(
        final String port,
        final UpdateOperationCallbacks callbacks, ConnectivityContext connectivityContext
    ) {
        return BinaryProtocolExecutor.executeWithSuspendedPortScanner(
            port,
            callbacks,
            (binaryProtocol) -> {
                try {
                    return readCalibrationsInfo(binaryProtocol, callbacks);
                } catch (final Exception e) {
                    log.error("Failed to read current calibrations:", e);
                    callbacks.logLine("Couldn't read the settings from the ECU.");
                    return Optional.empty();
                }
            },
            Optional.empty(), connectivityContext,
            "readCalibrationsInfo");
    }

    public static Optional<CalibrationsInfo> readCurrentCalibrationsWithoutSuspendingPortScanner(
        final String port,
        final UpdateOperationCallbacks callbacks
    ) {
        return readCurrentCalibrationsWithoutSuspendingPortScanner(
            port, callbacks, LinkManager.EcuCompatibilityListener.VOID);
    }

    public static Optional<CalibrationsInfo> readCurrentCalibrationsWithoutSuspendingPortScanner(
        final String port,
        final UpdateOperationCallbacks callbacks,
        final LinkManager.EcuCompatibilityListener compatibilityListener
    ) {
        return readCurrentCalibrationsWithoutSuspendingPortScanner(
            port, callbacks, compatibilityListener, (signature, failedPort) -> {});
    }

    public static Optional<CalibrationsInfo> readCurrentCalibrationsWithoutSuspendingPortScanner(
        final String port,
        final UpdateOperationCallbacks callbacks,
        final LinkManager.EcuCompatibilityListener compatibilityListener,
        final LinkManager.MissingIniListener missingIniListener
    ) {
        return BinaryProtocolExecutor.execute(
            port,
            callbacks,
            (binaryProtocol) -> {
                try {
                    return readCalibrationsInfo(binaryProtocol, callbacks);
                } catch (final Exception e) {
                    log.error("Failed to read current calibrations:", e);
                    callbacks.logLine("Couldn't read the settings from the ECU.");
                    return Optional.empty();
                }
            },
            Optional.empty(),
            true,
            "readCalibrationsInfo",
            compatibilityListener,
            missingIniListener);
    }

    public static Optional<CalibrationsInfo> readAndBackupCurrentCalibrationsWithSuspendedPortScanner(
        final String ecuPort,
        final UpdateOperationCallbacks callbacks,
        final String backupFileName,
        final ConnectivityContext connectivityContext
    ) {
        return BinaryProtocolExecutor.executeWithSuspendedPortScanner(
            ecuPort,
            callbacks,
            binaryProtocol -> readAndBackupCurrentCalibrations(binaryProtocol, callbacks, backupFileName),
            Optional.empty(),
            connectivityContext,
            "readAndBackupCurrentCalibrations");
    }

    private static Optional<CalibrationsInfo> readAndBackupCurrentCalibrations(
        final String ecuPort,
        final UpdateOperationCallbacks callbacks,
        final String backupFileName
    ) {
        return BinaryProtocolExecutor.execute(
            ecuPort,
            callbacks,
            binaryProtocol -> readAndBackupCurrentCalibrations(binaryProtocol, callbacks, backupFileName),
            Optional.empty(),
            false,
            "readAndBackupCurrentCalibrations");
    }

    private static Optional<CalibrationsInfo> readAndBackupCurrentCalibrations(
        final BinaryProtocol binaryProtocol,
        final UpdateOperationCallbacks callbacks,
        final String backupFileName
    ) {
        try {
            final Optional<CalibrationsInfo> calibrationsInfo = readCalibrationsInfo(binaryProtocol, callbacks);
            if (calibrationsInfo.isPresent()) {
                final CalibrationsInfo receivedCalibrations = calibrationsInfo.get();
                if (backUpCalibrationsInfo(
                    receivedCalibrations,
                    backupFileName,
                    callbacks
                )) {
                    // Remember the last good tune read off a live ECU so a later manual OpenBLT flash
                    // (board already in the bootloader) can still restore it. [tag:better_ux_for_flashing]
                    lastEcuCalibrations = calibrationsInfo;
                    return calibrationsInfo;
                }
            }
            return Optional.empty();
        } catch (final Exception e) {
            log.error("Back up current calibrations failed:", e);
            callbacks.logLine("Couldn't save the tune from the ECU.");
            return Optional.empty();
        }
    }

    public static Optional<CalibrationsInfo> mergeCalibrations(
        final IniFileModel prevIniFile,
        final Msq prevMsq,
        final CalibrationsInfo newCalibrations,
        final UpdateOperationCallbacks callbacks,
        final Set<String> additionalIniFieldsToIgnore
    ) {
        Optional<CalibrationsInfo> result = Optional.empty();
        final IniFileModel newIniFile = newCalibrations.getIniFile();
        final Msq newMsq = newCalibrations.generateMsq();

        final TuneMigrationContext context = new TuneMigrationContext(
            prevIniFile,
            SavedTuneValues.forMigration(prevMsq, prevIniFile, (name, error) -> {
                throw new IllegalArgumentException("Invalid source value for " + name, error);
            }),
            newIniFile,
            newMsq,
            callbacks,
            additionalIniFieldsToIgnore
        );
        ComposedTuneMigrator.INSTANCE.migrateTune(context);
        final Set<Map.Entry<String, Constant>> valuesToUpdate = context.getMigratedConstants().entrySet();
        if (!valuesToUpdate.isEmpty()) {
            final Map<Integer, ConfigurationImageWithMeta> mergedPages = clonePages(newCalibrations);
            final Set<Integer> pagesToWrite = new TreeSet<>();
            for (final Map.Entry<String, Constant> valueToUpdate : valuesToUpdate) {
                final String migratedFieldName = valueToUpdate.getKey();
                final Constant migratedValue = valueToUpdate.getValue();
                final Optional<IniField> fieldToUpdate = newIniFile.findIniField(migratedFieldName);
                if (fieldToUpdate.isPresent()) {
                    try {
                        final IniField field = fieldToUpdate.get();
                        final ConfigurationImageWithMeta page = Objects.requireNonNull(
                            mergedPages.get(field.getPageIndex()),
                            String.format("Calibration page 0x%04X", field.getPageIndex())
                        );
                        ConfigurationImageGetterSetter2.setValue(field, page.getConfigurationImage(), migratedValue);
                        pagesToWrite.add(field.getPageIndex());
                    } catch (Throwable e) {
                        log.error(
                            String.format("We failed to set value %s for ini-field %s", migratedValue, fieldToUpdate),
                            e
                        );
                        throw new IllegalStateException("Unexpected during " + migratedValue, e);
                    }
                    callbacks.logLine(String.format(
                        RESTORED_FIELD_PREFIX + "`%s` = `%s`",
                        migratedFieldName,
                        migratedValue.getValue()
                    ));
                } else if (null == migratedValue) {
                    log.info(String.format(
                        "Disappeared `%s` field has been already migrated by one of migrators",
                        migratedFieldName
                    ));
                } else {
                    callbacks.logLine(String.format(
                        "WARNING: setting `%s` (value `%s`) was not restored because the new firmware doesn't have it",
                        migratedFieldName,
                        migratedValue.getValue()
                    ));
                }
            }
            result = Optional.of(new CalibrationsInfo(
                newIniFile,
                mergedPages,
                pagesToWrite
            ));
        } else if ("true".equalsIgnoreCase(RUSEFI_FORCE_CALIBRATIONS_RESTORE)) {
            callbacks.logLine("No settings need changing, but they will be written again for debugging.");
            result = Optional.of(new CalibrationsInfo(newIniFile, newCalibrations.getPages(), Collections.singleton(0)));
        } else {
            callbacks.logLine("No settings need changing.");
        }
        return result;
    }

    public static MergeResult mergeCalibrationsWithPartialFailure(
        final IniFileModel prevIniFile,
        final Msq prevMsq,
        final CalibrationsInfo newCalibrations,
        final UpdateOperationCallbacks callbacks,
        final Set<String> additionalIniFieldsToIgnore
    ) {
        final List<String> failedFields = new ArrayList<>();
        final IniFileModel newIniFile = newCalibrations.getIniFile();
        final Msq newMsq = newCalibrations.generateMsq();

        final TuneMigrationContext context = new TuneMigrationContext(
            prevIniFile,
            SavedTuneValues.forMigration(prevMsq, prevIniFile, (name, error) -> {
                failedFields.add(name);
                callbacks.logLine("Skipped " + name + ": " + error.getMessage());
            }),
            newIniFile,
            newMsq,
            callbacks,
            additionalIniFieldsToIgnore
        );
        ComposedTuneMigrator.INSTANCE.migrateTune(context);
        final Set<Map.Entry<String, Constant>> valuesToUpdate = context.getMigratedConstants().entrySet();

        if (valuesToUpdate.isEmpty() && !"true".equalsIgnoreCase(RUSEFI_FORCE_CALIBRATIONS_RESTORE)) {
            callbacks.logLine("No settings need changing.");
            return new MergeResult(Optional.empty(), failedFields);
        }

        final Map<Integer, ConfigurationImageWithMeta> mergedPages = clonePages(newCalibrations);
        final Set<Integer> pagesToWrite = new TreeSet<>();
        for (final Map.Entry<String, Constant> valueToUpdate : valuesToUpdate) {
            final String migratedFieldName = valueToUpdate.getKey();
            final Constant migratedValue = valueToUpdate.getValue();
            final Optional<IniField> fieldToUpdate = newIniFile.findIniField(migratedFieldName);
            if (fieldToUpdate.isPresent()) {
                try {
                    final IniField field = fieldToUpdate.get();
                    final ConfigurationImageWithMeta page = Objects.requireNonNull(
                        mergedPages.get(field.getPageIndex()),
                        String.format("Calibration page 0x%04X", field.getPageIndex())
                    );
                    ConfigurationImageGetterSetter2.setValue(field, page.getConfigurationImage(), migratedValue);
                    pagesToWrite.add(field.getPageIndex());
                    callbacks.logLine(String.format(
                        RESTORED_FIELD_PREFIX + "`%s` = `%s`",
                        migratedFieldName,
                        migratedValue.getValue()
                    ));
                } catch (Throwable e) {
                    log.error(
                        String.format("Failed to set value %s for ini-field %s", migratedValue, fieldToUpdate),
                        e
                    );
                    callbacks.logLine(String.format(
                        "WARNING: setting `%s` was not restored: %s",
                        migratedFieldName,
                        e.getMessage()
                    ));
                    failedFields.add(migratedFieldName);
                }
            } else if (null == migratedValue) {
                log.info(String.format(
                    "Disappeared `%s` field has been already migrated by one of migrators",
                    migratedFieldName
                ));
            } else {
                callbacks.logLine(String.format(
                    "WARNING: setting `%s` (value `%s`) was not restored because the new firmware doesn't have it",
                    migratedFieldName,
                    migratedValue.getValue()
                ));
                failedFields.add(migratedFieldName);
            }
        }

        if (failedFields.isEmpty() && valuesToUpdate.isEmpty() && "true".equalsIgnoreCase(RUSEFI_FORCE_CALIBRATIONS_RESTORE)) {
            callbacks.logLine("No settings need changing, but they will be written again for debugging.");
            return new MergeResult(Optional.of(
                new CalibrationsInfo(newIniFile, newCalibrations.getPages(), Collections.singleton(0))
            ), failedFields);
        }

        if (failedFields.isEmpty() && valuesToUpdate.isEmpty()) {
            return new MergeResult(Optional.empty(), failedFields);
        }

        return new MergeResult(Optional.of(new CalibrationsInfo(
            newIniFile,
            mergedPages,
            pagesToWrite
        )), failedFields);
    }

    private static Map<Integer, ConfigurationImageWithMeta> clonePages(CalibrationsInfo calibrations) {
        final Map<Integer, ConfigurationImageWithMeta> result = new TreeMap<>();
        // [tag:image_byte_order] migrated values are written into these copies
        calibrations.getPages().forEach((page, imageWithMeta) -> {
            final ConfigurationImage copy = imageWithMeta.getConfigurationImage().clone();
            result.put(page, new ConfigurationImageWithMeta(
                imageWithMeta.getMeta(),
                copy.getContent(),
                copy.getByteOrder()
            ));
        });
        return result;
    }

    // package-private for CalibrationsHelperContextTest — reflection in unit tests is prohibited
    static boolean isUiContext(final UpdateOperationCallbacks callbacks) {
        return callbacks.isInteractive();
    }

    private static CalibrationBackupFailureAction showCalibrationFailureDialog(
        final JComponent parent,
        final String failureMessage,
        final List<String> failedFields,
        final boolean hasBackupData
    ) {
        final CalibrationBackupFailureAction[] result = new CalibrationBackupFailureAction[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                result[0] = CalibrationBackupFailureDialog.showDialog(
                    parent,
                    failureMessage,
                    failedFields,
                    hasBackupData
                );
            });
        } catch (Exception e) {
            log.error("Failed to show calibration failure dialog:", e);
            return CalibrationBackupFailureAction.RESET_ALL;
        }
        return result[0];
    }
}
