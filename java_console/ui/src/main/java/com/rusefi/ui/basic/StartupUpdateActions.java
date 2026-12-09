package com.rusefi.ui.basic;

import com.devexperts.logging.Logging;
import com.rusefi.*;
import com.rusefi.io.LinkManager;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.ConnectionStatusValue;
import com.rusefi.io.UpdateOperationCallbacks;
import com.rusefi.maintenance.CalibrationsInfo;
import com.rusefi.maintenance.ProgramSelector;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static com.devexperts.logging.Logging.getLogging;

public class StartupUpdateActions implements BasicButtonCoordinator {
    private static final Logging log = getLogging(StartupUpdateActions.class);

    private final JCheckBox migrateSettings = createMigrateSettingsCheckBox();
    private final JCheckBox verboseMessages = new JCheckBox("Verbose Status");

    private final SoftwareUpdateCoordinator softwareUpdateCoordinator;
    private final Supplier<Component> updateDialogParent;
    private final Runnable restartApplication;
    private volatile BooleanSupplier restartPromptAllowed = () -> true;
    private Runnable tunerActionsChanged = () -> {};
    // todo: this control lives on a different parent TODO fix this mess!
    private final ImportTuneControl importTuneButton;

    private final ConnectivityContext connectivityContext;
    private final SingleAsyncJobExecutor singleAsyncJobExecutor;
    private final UpdateOperationCallbacks updateOperationCallbacks;
//    private final UpdateCalibrations updateCalibrations;
    private boolean softwareUpdateInProgress;
    private final AtomicReference<Optional<PortResult>> ecuPortToUse;
    private final FirmwareRollbackController rollbackController;
    private final FirmwareBranchSwitchController branchSwitchController;
    private FirmwareStatusSummaryPanel firmwareSummary;
    private volatile @Nullable LinkManager linkManager;

    private String latestReportedHash;

    public StartupUpdateActions(
        ConnectivityContext connectivityContext,
        final UpdateOperationCallbacks updateOperationCallbacks, SingleAsyncJobExecutor singleAsyncJobExecutor,
        AtomicReference<Optional<PortResult>> ecuPortToUse,
        SoftwareUpdateCoordinator softwareUpdateCoordinator,
        Consumer<JComponent> showRollbackPicker,
        Runnable closeRollbackPicker,
        Supplier<Component> updateDialogParent,
        Runnable restartApplication
    ) {
        this.connectivityContext = connectivityContext;
        this.ecuPortToUse = ecuPortToUse;
        this.singleAsyncJobExecutor = singleAsyncJobExecutor;
        this.updateOperationCallbacks = updateOperationCallbacks;
        this.softwareUpdateCoordinator = softwareUpdateCoordinator;
        this.updateDialogParent = updateDialogParent;
        this.restartApplication = restartApplication;
        rollbackController = new FirmwareRollbackController(
            connectivityContext, updateOperationCallbacks, singleAsyncJobExecutor, ecuPortToUse::get,
            () -> !softwareUpdateInProgress, this::refreshButtons,
            showRollbackPicker, closeRollbackPicker);
        // Release status is read-only; keep it available even when the rollback action is disabled.
        rollbackController.enableReleaseStatusDiscovery();
        branchSwitchController = new FirmwareBranchSwitchController(
            connectivityContext, updateOperationCallbacks, singleAsyncJobExecutor, ecuPortToUse::get,
            () -> !softwareUpdateInProgress && linkManager != null && linkManager.getBinaryProtocol() != null
                && ConnectionStatusLogic.INSTANCE.getValue() == ConnectionStatusValue.CONNECTED,
            showRollbackPicker, closeRollbackPicker);
        singleAsyncJobExecutor.addOnJobAboutToStartListener(() -> SwingUtilities.invokeLater(this::refreshButtons));
        singleAsyncJobExecutor.addOnJobReleasedListener(() -> SwingUtilities.invokeLater(this::refreshButtons));
        importTuneButton = new ImportTuneControl(singleAsyncJobExecutor, this, connectivityContext);
//        updateCalibrations = new UpdateCalibrations(singleAsyncJobExecutor);

        softwareUpdateCoordinator.addListener(this::applySoftwareUpdateState);

        importTuneButton.setEnabled(false);

        migrateSettings.setSelected(true);
        migrateSettings.setToolTipText("The console will try to restore your tune after the update, but this is not guaranteed. Check the settings before using the ECU.");
        migrateSettings.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        migrateSettings.addActionListener(e -> updateMigrateSettingState());

        verboseMessages.setSelected(false);
        verboseMessages.addActionListener(e -> updateMigrateSettingState());

        updateMigrateSettingState();

    }

    public ImportTuneControl getImportTuneButton() {
        return importTuneButton;
    }

    /** Registers the live splash connection for tune import and rollback actions. */
    public void setSplashLinkManager(@Nullable LinkManager lm) {
        linkManager = lm;
        rollbackController.setLinkManager(lm);
        branchSwitchController.setLinkManager(lm);
        importTuneButton.setLinkManager(lm);
        rollbackController.refresh(ecuPortToUse.get().orElse(null));
        refreshFirmwareSummary();
    }

    public JCheckBox getMigrateSettings() {
        return migrateSettings;
    }

    public static JCheckBox createMigrateSettingsCheckBox() {
        return new JCheckBox("Keep my current tune");
    }

    public JButton getRollbackFirmwareButton() {
        return rollbackController.getRollbackButton();
    }

    public JButton getBranchSwitchButton() {
        return branchSwitchController.getButton();
    }

    public void configureFirmwareSelector(ProgramSelector selector) {
        // [tag:ecu_firmware_card] next to the main button, as in the main console's ECU Firmware tab
        selector.addFirmwareControl(rollbackController.getRollbackButton());
        firmwareSummary = new FirmwareStatusSummaryPanel(
            rollbackController, selector, branchSwitchController.getButton(), migrateSettings,
            connectivityContext, selector::getSelectedDetectedPort,
            () -> softwareUpdateInProgress || !singleAsyncJobExecutor.isNotInProgress()
                || rollbackController.isDownloadInProgress());
        selector.setMissingIniStateChangedListener(this::refreshFirmwareStatusAfterMissingIniChange);
        selector.setTargetedFirmwareUpdateInterceptor(rollbackController::startLatestUpdate);
        selector.setExternalBusySupplier(() -> rollbackController.isDownloadInProgress() || softwareUpdateInProgress);
        selector.setExternalPrimaryActionBusySupplier(rollbackController::isPrimaryUpdateBlockedByCatalogDiscovery);
        rollbackController.addStateChangedListener(() -> {
            selector.apply(connectivityContext.getCurrentHardware());
            refreshFirmwareSummary();
        });
        singleAsyncJobExecutor.addOnJobReleasedListener(() -> SwingUtilities.invokeLater(() -> {
            branchSwitchController.refreshButton();
            selector.apply(connectivityContext.getCurrentHardware());
        }));
    }

    public JComponent getFirmwareSummary() {
        return firmwareSummary;
    }

    /** Cross-package test seam for deterministic Dev status on the startup firmware tab. */
    public void setDevMetadataProviderForTests(BiFunction<String, String, Long> provider) {
        rollbackController.setDevMetadataProviderForTests(provider);
    }

    /**
     * Whether the rusEFI Tuner may download or restart now: not while an ECU job or a firmware download runs.
     * {@link TunerUpdateWindow} reads it; {@link #setTunerActionsChangedListener} says when it may have changed.
     */
    public boolean isTunerUpdateAllowed() {
        return singleAsyncJobExecutor.isNotInProgress() && !rollbackController.isDownloadInProgress();
    }

    public void setTunerActionsChangedListener(Runnable listener) {
        tunerActionsChanged = listener;
    }

    private void updateMigrateSettingState() {
        MigrateSettingsCheckboxState.isMigrationNeeded = migrateSettings.isSelected();
        MigrateSettingsCheckboxState.isVerboseMessages = verboseMessages.isSelected();
    }

    /**
     * The tuner's own update is shown by {@link TunerUpdateButton} and {@link TunerUpdateWindow}; here it only blocks
     * ECU actions while the tuner downloads, and asks once when an update is found or installed.
     */
    private void applySoftwareUpdateState(SoftwareUpdateCoordinator.State state) {
        if (state == SoftwareUpdateCoordinator.State.CHECKING) {
            return;
        }
        softwareUpdateInProgress = state == SoftwareUpdateCoordinator.State.INSTALLING;
        if (state == SoftwareUpdateCoordinator.State.AVAILABLE) {
            scheduleApplicationUpdateDialog();
        } else if (state == SoftwareUpdateCoordinator.State.RESTART_REQUIRED) {
            scheduleRestartPrompt();
        }
        refreshButtons();
    }

    private void scheduleApplicationUpdateDialog() {
        SwingUtilities.invokeLater(() ->
            ApplicationUpdatePrompt.show(updateDialogParent.get(), softwareUpdateCoordinator));
    }

    /**
     * [tag:update_restart_prompt] The badge in the title is easy to miss while the window shows "Scanning for ECU…" or another
     * view, so ask over the window while it is the one in use.
     */
    private void scheduleRestartPrompt() {
        SwingUtilities.invokeLater(() -> {
            if (restartPromptAllowed.getAsBoolean()) {
                ApplicationUpdatePrompt.showRestart(updateDialogParent.get(), softwareUpdateCoordinator,
                    restartApplication);
            }
        });
    }

    /**
     * Whether this window may ask to restart: false once it has handed over to the main console, which then asks
     * and restarts the way it closes.
     */
    public void setRestartPromptAllowed(BooleanSupplier allowed) {
        restartPromptAllowed = allowed;
    }

    public void onHardwareUpdated() {
        updateEcuPortToUse();
    }

    private void updateEcuPortToUse() {
        final AvailableHardware currentHardware = connectivityContext.getCurrentHardware();
        final List<PortResult> ecuPortsToUse = currentHardware.getKnownPorts(CompatibilitySet.of(
            SerialPortType.Ecu,
            SerialPortType.EcuWithOpenblt
        ));

        switch (ecuPortsToUse.size()) {
            case 0: {
                resetEcuPortToUse();
                log.info("No ECU ports to use found");
                break;
            }
            case 1: {
                setEcuPortToUse(ecuPortsToUse.get(0));
                break;
            }
            default: {
                resetEcuPortToUse();
                log.info(String.format(
                    "Multiple ECU ports to use found on: %s",
                    ecuPortsToUse.stream()
                        .map(portResult -> portResult.port)
                        .collect(Collectors.joining(", "))
                ));
                break;
            }
        }
    }

    private void setEcuPortToUse(final PortResult port) {
        ecuPortToUse.set(Optional.of(port));
        rollbackController.refresh(port);
        branchSwitchController.refreshButton();
        refreshFirmwareSummary();

        SwingUtilities.invokeLater(() -> {
            refreshButtons();
            if (port.getFirmwareHash().isPresent()) {
                String hash = port.getFirmwareHash().get();
                if (hash.equals(latestReportedHash)) {
                    // we do not want to print same every second
                    return;
                }
                latestReportedHash = hash;
                updateOperationCallbacks.logLine("Detected " + hash);
                CalibrationsInfo calibrations = port.getCalibrations();
                if (calibrations != null) {
                    updateOperationCallbacks.logLine(calibrations.getIniFile().getSignature());
                    Usability.INSTANCE.onCalibrations(updateOperationCallbacks, calibrations);
                }
            }
        });
    }

    private void resetEcuPortToUse() {
        ecuPortToUse.set(Optional.empty());
        rollbackController.reset();
        branchSwitchController.refreshButton();
        refreshFirmwareSummary();
        SwingUtilities.invokeLater(() -> {
            importTuneButton.setEnabled(false);
        });
    }

    /** Outcome of the most recent firmware-update job, for the persistent post-reconnect banner (#9832). */
    public UpdateFirmwareResult getLastUpdateResult() {
        return singleAsyncJobExecutor.getLastResult();
    }

    public void refreshButtons() {
        final Optional<PortResult> ecuPort = ecuPortToUse.get();
        final boolean noUpdateInProgress = singleAsyncJobExecutor.isNotInProgress()
            && !softwareUpdateInProgress
            && !rollbackController.isDownloadInProgress();
        final boolean isEcuPortJobPossible = ecuPort.isPresent() && noUpdateInProgress;
        importTuneButton.setEnabled(isEcuPortJobPossible);
        rollbackController.refreshButton();
        branchSwitchController.refreshButton();
        tunerActionsChanged.run();
    }

    private void refreshFirmwareSummary() {
        Runnable update = () -> {
            if (firmwareSummary != null) {
                firmwareSummary.refresh();
            }
        };
        if (SwingUtilities.isEventDispatchThread()) {
            update.run();
        } else {
            SwingUtilities.invokeLater(update);
        }
    }

    private void refreshFirmwareStatusAfterMissingIniChange() {
        rollbackController.refresh(ecuPortToUse.get().orElse(null));
        refreshFirmwareSummary();
    }

    @Override
    public void disableButtons() {
        rollbackController.getRollbackButton().setEnabled(false);
        branchSwitchController.getButton().setEnabled(false);
        importTuneButton.setEnabled(false);
    }
}
