package com.rusefi.maintenance;

import com.rusefi.core.OsUtil;

import com.devexperts.logging.Logging;
import com.rusefi.*;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.core.FindFileHelper;
import com.rusefi.core.io.BundleInfo;
import com.rusefi.core.io.BundleUtil;
import com.rusefi.core.io.ConnectedEcuTarget;
import com.rusefi.core.SignatureHelper;
import com.rusefi.io.LinkManager;
import com.rusefi.io.UpdateOperationCallbacks.FirmwareProgress;
import com.rusefi.core.ui.AutoupdateUtil;
import com.rusefi.maintenance.jobs.*;
import com.rusefi.ui.basic.SingleAsyncJobExecutor;
import com.rusefi.ui.util.URLLabel;
import com.rusefi.ui.widgets.JSplitButton;
import com.rusefi.ui.widgets.JoinedButtons;
import com.rusefi.ui.wizard.EmergencyWipePanel;
import com.rusefi.ui.wizard.DfuRecoveryConfirmationPanel;
import com.rusefi.ui.wizard.FirmwareProgrammingPanel;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.event.ItemEvent;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static com.devexperts.logging.Logging.getLogging;
import static com.rusefi.SerialPortType.OpenBlt;
import static com.rusefi.maintenance.UpdateMode.*;

public class ProgramSelector {
    private static final Logging log = getLogging(ProgramSelector.class);
    private final JPanel content = new JPanel(new BorderLayout());
    /** [tag:tuner_vs_ecu_update_wording] Main button while the ECU sits in OpenBLT waiting for firmware. */
    public static final String INSTALL_FIRMWARE = "Install firmware";
    private final JLabel noHardware = new JLabel("Nothing detected");
    private final JPanel updateModeAndButton = new JPanel(new FlowLayout(FlowLayout.CENTER, 5, 5));
    private final JPanel primaryActionRow = new ResponsiveActionRow();
    private final JSplitButton splitButton = new JSplitButton("Update ECU firmware", AutoupdateUtil.loadIcon("upload48.png"));
    private boolean recoveryDefault;
    private String primaryActionBranch;
    private boolean directJobInProgress;
    private boolean prominentCardStyle;
    private boolean confirmedUpToDate;
    private boolean confirmedNewerBuild;
    private final List<JComponent> additionalFirmwareControls = new ArrayList<>();
    private final ConnectivityContext connectivityContext;
    private final JComboBox<PortResult> comboPorts;
    private final Consumer<JComponent> showFullScreenPanel;
    private final Runnable closeFullScreenPanel;
    @Nullable
    private SingleAsyncJobExecutor jobExecutor;
    @Nullable
    private LinkManager linkManager;
    private BiFunction<JComponent, PortResult, Boolean> firmwareUpdateInterceptor = (source, port) -> false;
    @FunctionalInterface
    public interface RemoteFirmwareUpdateInterceptor {
        boolean start(JComponent source, PortResult port, BinaryProtocol expectedProtocol,
                      Consumer<FirmwareProgress> progress);
    }

    private RemoteFirmwareUpdateInterceptor remoteFirmwareUpdateInterceptor = (source, port, protocol, progress) -> false;
    private BooleanSupplier externalBusy = () -> false;
    private BooleanSupplier externalPrimaryActionBusy = () -> false;
    @Nullable
    private Predicate<String> confirmDfuRecoveryForTests;
    private long modalGeneration;
    @Nullable
    private Predicate<String> confirmNormalUpdateForTests;
    private Consumer<JComponent> showNoIniUpdatePanel;
    private Runnable closeNoIniUpdatePanel;
    private Runnable missingIniStateChanged = () -> {};
    @Nullable
    private PortResult pendingNoIniTarget;
    @Nullable
    private String pendingNoIniSignature;
    // Rendering is only a hint: every invocation reads fresh capability inputs, including after modal confirmation.
    private Supplier<ProgrammingCapabilities> capabilityProvider;

    static final class ProgrammingCapabilities {
        final boolean supportsDfu;
        final boolean obfuscated;
        final String bundleTarget;
        final String effectiveTarget;
        final boolean windows;

        ProgrammingCapabilities(boolean supportsDfu, boolean obfuscated, String bundleTarget,
                                String effectiveTarget, boolean windows) {
            this.supportsDfu = supportsDfu;
            this.obfuscated = obfuscated;
            this.bundleTarget = bundleTarget;
            this.effectiveTarget = effectiveTarget;
            this.windows = windows;
        }

        boolean requiresBlt() {
            return obfuscated || isForeignBoardOnUniversalBundle(bundleTarget, effectiveTarget);
        }

        boolean canUseDfu() {
            return supportsDfu && !requiresBlt();
        }
    }
    public ProgramSelector(ConnectivityContext connectivityContext, JComboBox<PortResult> comboPorts,
                           Consumer<JComponent> showFullScreenPanel, Runnable closeFullScreenPanel) {
        this.connectivityContext = connectivityContext;
        capabilityProvider = () -> new ProgrammingCapabilities(
            DfuFlasher.isDfuProgrammingSupported(), FindFileHelper.isObfuscated(), BundleUtil.getBundleTarget(),
            connectivityContext.getConnectedEcuTarget().effectiveTarget(), OsUtil.isWindows());
        this.comboPorts = comboPorts;
        this.showFullScreenPanel = Objects.requireNonNull(showFullScreenPanel);
        this.closeFullScreenPanel = Objects.requireNonNull(closeFullScreenPanel);
        showNoIniUpdatePanel = showFullScreenPanel;
        closeNoIniUpdatePanel = closeFullScreenPanel;
        noHardware.setBorder(BorderFactory.createEmptyBorder(5, 8, 5, 8));
        noHardware.setFont(noHardware.getFont().deriveFont(noHardware.getFont().getSize2D() + 2));
        content.add(updateModeAndButton, BorderLayout.NORTH);
        content.add(noHardware, BorderLayout.SOUTH);

        updateModeAndButton.setVisible(false);
        updateModeAndButton.add(splitButton);
        splitButton.addActionListener(e -> triggerPrimaryAction());

        // Keep the main button label and enabled state in sync with whatever port is currently selected. The combo is
        // shared with the Connect tab and is repopulated/re-selected after apply() runs, so drive the
        // control off selection changes (same source the action reads) rather than off apply()'s snapshot.
        comboPorts.addItemListener(e -> {
            if (e.getStateChange() == ItemEvent.SELECTED) {
                apply(connectivityContext.getCurrentHardware());
                missingIniStateChanged.run();
            }
        });
        refreshMainButtonText();
    }

    /**
     * Pure decision logic behind the normal update button mode, extracted so it can be unit tested
     * without Swing/hardware-detection singletons. [tag:better_ux_for_flashing]
     */
    @Nullable
    static UpdateMode mainButtonModeFor(@Nullable PortResult selectedPort, boolean liveConnection,
                                        boolean canUseDfu) {
        if (selectedPort != null && selectedPort.type == OpenBlt) {
            return OPENBLT_MANUAL;
        }
        // A DFU device is a board already sitting in the STM32 built-in bootloader: it has no running
        // firmware to reboot and never auto-connects. The adaptive primary button offers confirmed
        // recovery, but the normal-only update shortcut must not recover. [tag:better_ux_for_flashing]
        if (selectedPort != null && selectedPort.type == SerialPortType.Dfu) {
            return null;
        }
        if (selectedPort != null && selectedPort.type == SerialPortType.EcuWithOpenblt) {
            return liveConnection ? OPENBLT_AUTO : null;
        }
        if (isCanEcu(selectedPort)) {
            return liveConnection ? OPENBLT_AUTO : null;
        }
        if (selectedPort != null && selectedPort.type == SerialPortType.Ecu) {
            if (!liveConnection) {
                return null;
            }
            return canUseDfu ? DFU_AUTO : null;
        }
        return null;
    }

    static UpdateMode mainButtonModeFor(@Nullable PortResult selectedPort, boolean liveConnection,
                                        boolean canUseDfu, boolean matchingNoIniFailure) {
        if (matchingNoIniFailure && selectedPort != null
            && (selectedPort.type == SerialPortType.Ecu || selectedPort.type == SerialPortType.EcuWithOpenblt)) {
            return OPENBLT_NO_INI;
        }
        return mainButtonModeFor(selectedPort, liveConnection, canUseDfu);
    }

    /** Keep no-INI consent inside the firmware tab so console navigation stays available. */
    public void setNoIniUpdatePanelHost(Consumer<JComponent> showPanel, Runnable closePanel) {
        showNoIniUpdatePanel = Objects.requireNonNull(showPanel);
        closeNoIniUpdatePanel = Objects.requireNonNull(closePanel);
    }

    public void setMissingIniStateChangedListener(Runnable listener) {
        missingIniStateChanged = Objects.requireNonNull(listener);
    }

    public void cancelNoIniUpdateConfirmation() {
        cancelNoIniUpdate();
    }

    private void startMainButtonUpdate(JComponent parent, PortResult targetPort) {
        if (isJobRunning() || externalPrimaryActionBusy.getAsBoolean()) {
            return;
        }
        final ProgrammingCapabilities capabilities = capabilityProvider.get();
        final UpdateMode mode = mainButtonModeFor(targetPort, isLiveConnection(), capabilities.canUseDfu(),
            isMatchingNoIniFailure(targetPort));
        if (mode == OPENBLT_NO_INI) {
            showNoIniUpdateConfirmation(parent, targetPort);
            return;
        } else if (firmwareUpdateInterceptor.apply(parent, targetPort)) {
            return;
        }
        executeJob(parent, mode, targetPort);
    }

    private void showNoIniUpdateConfirmation(JComponent parent, PortResult targetPort) {
        final String signature = missingIniSignature(targetPort);
        if (signature == null || isJobRunning() || externalPrimaryActionBusy.getAsBoolean()
            || !isNoIniConfirmationTarget(targetPort, signature)) {
            return;
        }
        pendingNoIniTarget = targetPort;
        pendingNoIniSignature = signature;
        String warning = "No matching INI is available for this ECU, so the console cannot back up or "
            + "restore its settings. After the update, the ECU will use firmware defaults.\n\n"
            + "Detected signature: " + signature + "\nSelected device: " + targetPort.port
            + "\n\nKeep the engine stopped and maintain stable power throughout the update.";
        showNoIniUpdatePanel.accept(FirmwareProgrammingPanel.noIniUpdateConfirmation(
            warning, () -> confirmNoIniUpdate(targetPort, signature, parent), this::cancelNoIniUpdate));
    }

    private void confirmNoIniUpdate(PortResult targetPort, String signature, JComponent parent) {
        if (pendingNoIniTarget == null || !sameConfirmedPort(pendingNoIniTarget, targetPort)
            || !Objects.equals(pendingNoIniSignature, signature)
            || isJobRunning() || externalPrimaryActionBusy.getAsBoolean()
            || !isNoIniConfirmationTarget(targetPort, signature)) {
            cancelNoIniUpdate();
            return;
        }
        pendingNoIniTarget = null;
        pendingNoIniSignature = null;
        closeNoIniUpdatePanel.run();
        runNoIniUpdateJob(resolveFlashPort(), parent, signature);
    }

    private void runNoIniUpdateJob(@Nullable PortResult targetPort, JComponent parent, String signature) {
        if (targetPort == null || isJobRunning() || externalPrimaryActionBusy.getAsBoolean()
            || !isNoIniConfirmationTarget(targetPort, signature)) {
            return;
        }
        runJob(OpenBltManualJobFactory.createNoIniUpdate(
            targetPort, parent, connectivityContext, linkManager, signature), parent);
    }

    private boolean isNoIniConfirmationTarget(PortResult targetPort, String signature) {
        PortResult current = resolveFlashPort();
        return sameConfirmedPort(targetPort, current)
            && Objects.equals(signature, missingIniSignature(current))
            && isMatchingNoIniFailure(current);
    }

    private void cancelNoIniUpdate() {
        if (pendingNoIniTarget != null) {
            pendingNoIniTarget = null;
            pendingNoIniSignature = null;
            closeNoIniUpdatePanel.run();
        }
    }

    private void clearStaleNoIniUpdateConfirmation() {
        if (pendingNoIniTarget != null && (pendingNoIniSignature == null || isJobRunning()
            || externalPrimaryActionBusy.getAsBoolean()
            || !isNoIniConfirmationTarget(pendingNoIniTarget, pendingNoIniSignature))) {
            cancelNoIniUpdate();
        }
    }

    private void refreshMainButtonText() {
        refreshMainButtonText(isDfuRecoveryDefault(connectivityContext.getCurrentHardware()));
    }

    private void refreshMainButtonText(boolean recoveryDefault) {
        this.recoveryDefault = recoveryDefault;
        final UpdateMode mode = mainButtonModeFor(
            resolveFlashPort(), isLiveConnection(), capabilityProvider.get().canUseDfu(),
            isMatchingNoIniFailure(resolveFlashPort()));
        splitButton.setText(recoveryDefault ? "Recover ECU" : mode == OPENBLT_MANUAL ? INSTALL_FIRMWARE
            : mode == OPENBLT_NO_INI ? OPENBLT_NO_INI.displayText
            : confirmedUpToDate ? "Reflash anyway"
            : confirmedNewerBuild ? "Update firmware" : primaryActionBranch == null
                ? "Update ECU firmware" : "Update ECU · " + primaryActionBranch);
        matchFirmwareControlSizes();
    }

    public void setPrimaryActionBranch(@Nullable String branch) {
        primaryActionBranch = branch == null || branch.trim().isEmpty() ? null : branch.trim();
        refreshMainButtonText();
    }

    public void setPrimaryActionStatus(boolean upToDate, boolean newerBuild) {
        confirmedUpToDate = upToDate;
        confirmedNewerBuild = newerBuild;
        refreshMainButtonText();
    }

    private boolean isDfuRecoveryDefault(@Nullable AvailableHardware hardware) {
        if (hardware == null || !hardware.isDfuFound()) {
            return false;
        }
        final PortResult selected = (PortResult) comboPorts.getSelectedItem();
        final List<PortResult> knownPorts = hardware.getKnownPorts();
        if (selected != null) {
            final PortResult current = currentPort(knownPorts, selected);
            return current != null && current.type == SerialPortType.Dfu;
        }
        // With no selection, only one DFU-only detection can supply the default. Never replace a
        // stale/unknown selection or another ECU's update action with independently detected recovery.
        return knownPorts.size() == 1 && resolveDetectedDfuPort(hardware) != null;
    }

    private void triggerPrimaryAction() {
        final AvailableHardware hardware = connectivityContext.getCurrentHardware();
        if (recoveryDefault != isDfuRecoveryDefault(hardware)) {
            // A changed device must not turn a click on a stale Update label into recovery (or vice versa).
            apply(hardware);
            return;
        }
        if (recoveryDefault) {
            startDfuRecovery(null, true);
        } else if (mainButtonModeFor(resolveFlashPort(), isLiveConnection(),
            capabilityProvider.get().canUseDfu(), isMatchingNoIniFailure(resolveFlashPort())) == OPENBLT_NO_INI) {
            PortResult target = resolveNormalFlashPort();
            if (target != null) {
                startMainButtonUpdate(splitButton, target);
            }
        } else {
            triggerUpdateFirmware();
        }
    }

    private boolean isLiveConnection() {
        return linkManager != null && linkManager.getBinaryProtocol() != null;
    }

    /** Resolve only the currently selected, still-detected port for expert operations; never guess a fallback. */
    private PortResult resolveFlashPort() {
        final PortResult selected = (PortResult) comboPorts.getSelectedItem();
        final AvailableHardware hardware = connectivityContext.getCurrentHardware();
        return currentPort(hardware.getKnownPorts(), selected);
    }

    /** Current selection as reported by the latest scan; does not choose a fallback target. */
    @Nullable
    public PortResult getSelectedDetectedPort() {
        return resolveFlashPort();
    }

    /**
     * Resolve only a normal firmware-update target. DFU is intentionally excluded: it has its own
     * explicitly labelled and confirmed recovery action, never reached by the normal update shortcut.
     */
    private PortResult resolveNormalFlashPort() {
        final PortResult selected = (PortResult) comboPorts.getSelectedItem();
        final AvailableHardware hardware = connectivityContext.getCurrentHardware();
        final PortResult current = currentPort(hardware.getKnownPorts(), selected);
        if (isMatchingNoIniFailure(current)) {
            return current;
        }
        return resolveNormalFlashPort(
            selected,
            isLiveConnection(),
            linkManager == null ? null : linkManager.getLastTriedPort(),
            hardware.getKnownPorts(),
            UiProperties.isCanOpenBltEnabled()
        );
    }

    static PortResult resolveNormalFlashPort(
        @Nullable PortResult selected,
        boolean liveConnection,
        @Nullable String connectedPort,
        List<PortResult> knownPorts,
        boolean canOpenBltEnabled
    ) {
        selected = currentPort(knownPorts, selected);
        if (selected == null) {
            return null;
        }
        if (isCanEcu(selected)) {
            return canOpenBltEnabled && hasMatchingLiveConnection(selected, liveConnection, connectedPort)
                ? selected : null;
        }
        if (isCanOpenBlt(selected)) {
            // Already in the bootloader: no live connection is needed or possible.
            return selected;
        }
        if (isUnflashableEcu(selected)) {
            return null;
        }
        if (selected.type == SerialPortType.Dfu) {
            return null;
        }
        if (selected.type == OpenBlt) {
            return selected;
        }
        if (selected.type == SerialPortType.Ecu || selected.type == SerialPortType.EcuWithOpenblt) {
            return hasMatchingLiveConnection(selected, liveConnection, connectedPort) ? selected : null;
        }
        return null;
    }

    private PortResult resolveDetectedDfuPort(@Nullable AvailableHardware hardware) {
        if (hardware == null || !hardware.isDfuFound()) {
            return null;
        }
        final List<PortResult> detected = hardware.getKnownPorts(SerialPortType.Dfu);
        // The DFU backend is global, not bound to the selected physical device. A selection cannot disambiguate it.
        return detected.size() == 1 ? detected.get(0) : null;
    }

    private boolean canRecoverDfu(@Nullable AvailableHardware hardware, boolean customFirmware) {
        final ProgrammingCapabilities capabilities = capabilityProvider.get();
        return resolveDetectedDfuPort(hardware) != null
            && (customFirmware ? capabilities.canUseDfu() : canUseManualDfu(capabilities.supportsDfu,
                capabilities.obfuscated, capabilities.bundleTarget, capabilities.effectiveTarget))
            && !isJobRunning();
    }

    private boolean isJobRunning() {
        return directJobInProgress || (jobExecutor != null && !jobExecutor.isNotInProgress()) || externalBusy.getAsBoolean();
    }

    private void startDfuRecovery() {
        startDfuRecovery(null, false);
    }

    void startCustomDfuRecovery(File firmware) {
        if (!firmware.isFile() || !new FileNameExtensionFilter("Firmware binaries (.bin)", "bin").accept(firmware)) {
            showProgrammingError("Invalid firmware file", "Please select a .bin firmware file.");
            return;
        }
        startDfuRecovery(firmware.getAbsolutePath(), false);
    }

    private void startDfuRecovery(@Nullable String firmwareFile, boolean requireRecoveryDefault) {
        final AvailableHardware currentHardware = connectivityContext.getCurrentHardware();
        if (!canRecoverDfu(currentHardware, firmwareFile != null)
            || (requireRecoveryDefault && !isDfuRecoveryDefault(currentHardware))) {
            return;
        }
        final PortResult dfuPort = resolveDetectedDfuPort(currentHardware);
        if (dfuPort == null) {
            return;
        }
        final ProgrammingCapabilities confirmedCapabilities = capabilityProvider.get();
        final String warning = "Recovery may erase firmware and settings. Save a tune backup first, if possible.\n\n"
            + "Recovery cannot identify the board or choose between connected ECUs. Disconnect all other ECUs "
            + "and connect only the ECU you want to recover. Select its exact board and firmware.\n\n"
            + "Keep the engine stopped and maintain stable power throughout recovery.";
        showDfuRecoveryConfirmation(warning, () -> {
            final AvailableHardware latestHardware = connectivityContext.getCurrentHardware();
            final PortResult latestDfuPort = resolveDetectedDfuPort(latestHardware);
            if (!canRecoverDfu(latestHardware, firmwareFile != null) || latestDfuPort == null
                || !samePort(dfuPort, latestDfuPort)
                || (requireRecoveryDefault && !isDfuRecoveryDefault(latestHardware))
                || !sameFirmwareTarget(confirmedCapabilities, capabilityProvider.get())) {
                return;
            }
            if (firmwareFile == null) {
                executeJob(splitButton, DFU_MANUAL, latestDfuPort);
            } else {
                runJob(createDfuManualJob(firmwareFile), splitButton);
            }
        });
    }

    private void showDfuRecoveryConfirmation(String warning, Runnable confirmed) {
        if (confirmDfuRecoveryForTests != null) {
            // Existing deterministic capability tests can still supply immediate consent. Production never blocks EDT.
            if (confirmDfuRecoveryForTests.test(warning)) {
                confirmed.run();
            }
            return;
        }
        final long generation = ++modalGeneration;
        showFullScreenPanel.accept(new DfuRecoveryConfirmationPanel(warning,
            modalAction(generation, confirmed), modalAction(generation, () -> {})));
    }

    private void showNormalUpdateConfirmation(String message, Runnable confirmed) {
        if (confirmNormalUpdateForTests != null) {
            if (confirmNormalUpdateForTests.test(message)) {
                confirmed.run();
            }
            return;
        }
        final long generation = ++modalGeneration;
        showFullScreenPanel.accept(FirmwareProgrammingPanel.updateConfirmation(message,
            modalAction(generation, confirmed), modalAction(generation, () -> {})));
    }

    private void showProgrammingError(String title, String message) {
        final long generation = ++modalGeneration;
        showFullScreenPanel.accept(FirmwareProgrammingPanel.error(title, message,
            modalAction(generation, () -> {})));
    }

    /** Every selector modal shares ownership, including wipe and errors; stale actions cannot affect a newer view. */
    private Runnable modalAction(long generation, Runnable action) {
        return () -> {
            if (generation != modalGeneration) {
                return;
            }
            final long closedGeneration = ++modalGeneration;
            closeFullScreenPanel.run(); // Close before an interceptor or accepted job may open its next screen.
            if (modalGeneration == closedGeneration) {
                action.run();
            }
        };
    }

    private boolean isMatchingNoIniFailure(@Nullable PortResult port) {
        if (port == null
            || (port.type != SerialPortType.Ecu && port.type != SerialPortType.EcuWithOpenblt)
            || LinkManager.isCanPort(port.port)) {
            return false;
        }
        if (missingIniSignature(port) == null) {
            return false;
        }
        return samePort(currentPort(connectivityContext.getCurrentHardware().getKnownPorts(), port), port);
    }

    @Nullable
    private String missingIniSignature(PortResult port) {
        MissingIniRecoveryState.Failure probedFailure = connectivityContext.getMissingIniRecoveryState().get();
        if (probedFailure != null && probedFailure.port.equals(port.port)
            && SignatureHelper.parse(probedFailure.signature) != null) {
            return probedFailure.signature;
        }
        return null;
    }

    private static boolean samePort(@Nullable PortResult left, @Nullable PortResult right) {
        return left != null && right != null && left.type == right.type && left.port.equals(right.port);
    }

    private String normalUpdateConfirmation(PortResult targetPort, ProgrammingCapabilities capabilities) {
        final ConnectedEcuTarget ecuTarget = connectivityContext.getConnectedEcuTarget();
        final String target = capabilities.effectiveTarget;
        final String targetDescription;
        if (targetPort.type == OpenBlt && isKnownTarget(bootloaderBoard(targetPort))) {
            targetDescription = bootloaderBoard(targetPort) + " (reported by selected bootloader)";
        } else if (targetPort.type == OpenBlt) {
            targetDescription = isKnownTarget(target)
                ? target + " (suggested only; selected bootloader did not identify the board)"
                : "Unknown (selected bootloader did not identify the board)";
        } else if (ecuTarget.isLiveTargetKnown()) {
            targetDescription = isKnownTarget(target)
                ? target + " (reported by connected ECU)"
                : "Unknown (connected ECU did not identify the board)";
        } else if (isKnownTarget(target)) {
            final String persisted = ConnectedEcuTarget.readPersisted();
            final String source = target.equalsIgnoreCase(persisted == null ? "" : persisted)
                ? "Saved board selection — not checked against the connected ECU"
                : "Board specified by this firmware package — not checked against the ECU";
            targetDescription = target + " (" + source + ")";
        } else {
            targetDescription = "Unknown — board not verified";
        }
        final BundleInfo bundle = BundleUtil.readBundleFullNameNotNull();
        final String channel = bundle.isMaster() ? "Snapshot (development build)" : bundle.getBranchName();
        return "ECU board: " + targetDescription + "\nFirmware channel: " + channel
            + "\n\nConnect only the ECU you want to update. Keep the engine stopped and maintain stable power."
            + "\n\nSelected device: " + targetPort.port;
    }

    private static boolean isKnownTarget(@Nullable String target) {
        return target != null && !target.trim().isEmpty() && !"unknown".equalsIgnoreCase(target.trim());
    }

    static boolean hasMatchingLiveConnection(
        @Nullable PortResult selected,
        boolean liveConnection,
        @Nullable String connectedPort
    ) {
        return selected != null && liveConnection && selected.port.equals(connectedPort);
    }

    private static PortResult currentPort(List<PortResult> ports, @Nullable PortResult selected) {
        return ports.stream().filter(port -> samePort(port, selected)).findFirst().orElse(null);
    }

    private boolean canUseDfuNow() {
        return capabilityProvider.get().canUseDfu();
    }

    private UpdateMode normalModeFor(PortResult targetPort, ProgrammingCapabilities capabilities) {
        return mainButtonModeFor(targetPort, isLiveConnection(), capabilities.canUseDfu());
    }

    private static String bootloaderBoard(PortResult port) {
        return port.bootloaderInfo == null ? null : port.bootloaderInfo.board;
    }

    private static boolean sameConfirmedPort(PortResult confirmed, @Nullable PortResult current) {
        return samePort(confirmed, current)
            && Objects.equals(confirmed.bootloaderInfo == null ? null : confirmed.bootloaderInfo.raw,
                current.bootloaderInfo == null ? null : current.bootloaderInfo.raw);
    }

    private static boolean sameFirmwareTarget(ProgrammingCapabilities confirmed, ProgrammingCapabilities current) {
        return Objects.equals(confirmed.bundleTarget, current.bundleTarget)
            && Objects.equals(confirmed.effectiveTarget, current.effectiveTarget);
    }

    private boolean isValidatedLiveEcuTarget(PortResult targetPort) {
        return isSerialEcu(targetPort)
            && hasMatchingLiveConnection(targetPort, isLiveConnection(),
                linkManager == null ? null : linkManager.getLastTriedPort());
    }

    void executeJob(JComponent parent, UpdateMode selectedMode, PortResult selectedPort) {
        log.info("ProgramSelector " + selectedMode + " " + selectedPort);
        Objects.requireNonNull(selectedMode);
        AsyncJob job;
        switch (selectedMode) {
            case DFU_AUTO:
                job = new DfuAutoJob(selectedPort, parent, connectivityContext, linkManager);
                break;
            case DFU_MANUAL:
                job = createDfuManualJob(null);
                break;
            case INSTALL_OPENBLT:
                job = new InstallOpenBltJob(connectivityContext.getConnectedEcuTarget());
                break;
            case ST_LINK:
                job = new StLinkJob(parent, connectivityContext.getConnectedEcuTarget());
                break;
            case DFU_SWITCH:
                job = new DfuSwitchJob(selectedPort, parent, linkManager);
                break;
            case OPENBLT_SWITCH:
                job = new OpenBltSwitchJob(selectedPort, parent, linkManager,
                    connectivityContext.getPortScanner(), OpenbltRebooter.PRODUCTION_REBOOTER);
                break;
            case OPENBLT_CAN:
                job = new OpenBltCanJob(parent, connectivityContext.getPortScanner());
                break;
            case OPENBLT_MANUAL:
                job = OpenBltManualJobFactory.createProduction(selectedPort, parent, connectivityContext);
                break;
            case OPENBLT_NO_INI:
                String noIniSignature = missingIniSignature(selectedPort);
                if (isMatchingNoIniFailure(selectedPort) && noIniSignature != null) {
                    showNoIniUpdateConfirmation(parent, selectedPort);
                }
                return;
            case OPENBLT_AUTO:
                job = new OpenBltAutoJob(selectedPort, parent, connectivityContext, linkManager);
                break;
            case OPENBLT_EMERGENCY_WIPE:
                showEmergencyWipeConfirmation(parent, selectedPort);
                return;
            case DFU_ERASE:
                job = new DfuEraseJob();
                break;
            default:
                throw new IllegalArgumentException("How did you " + selectedMode);
        }

        runJob(job, parent);
    }

    private void showEmergencyWipeConfirmation(JComponent parent, PortResult selectedPort) {
        final OpenBltWipeArtifact artifact;
        try {
            artifact = OpenBltWipeArtifact.loadAndValidate(selectedPort);
        } catch (IOException e) {
            log.error("Emergency wipe validation failed", e);
            showProgrammingError("Emergency wipe unavailable", e.getMessage() == null
                ? "The emergency wipe artifact could not be validated." : e.getMessage());
            return;
        }

        final long generation = ++modalGeneration;
        showFullScreenPanel.accept(new EmergencyWipePanel(artifact.confirmationMessage(), modalAction(generation, () -> {
            final PortResult latestSelected = resolveFlashPort();
            if (!isJobRunning() && latestSelected != null
                && sameConfirmedPort(selectedPort, latestSelected) && isEmergencyWipeAvailable(latestSelected)) {
                runJob(OpenBltManualJobFactory.createEmergencyWipe(
                    latestSelected, parent, connectivityContext, artifact), parent);
            }
        }), modalAction(generation, () -> {})));
    }

    private void runJob(AsyncJob job, JComponent parent) {
        if (jobExecutor != null) {
            jobExecutor.startJob(job, parent);
        } else {
            if (directJobInProgress) {
                return;
            }
            directJobInProgress = true;
            apply(connectivityContext.getCurrentHardware());
            AsyncJobExecutor.INSTANCE.executeJobWithStatusWindow(job, com.rusefi.io.UpdateOperationCallbacks.DUMMY,
                () -> SwingUtilities.invokeLater(() -> {
                    directJobInProgress = false;
                    apply(connectivityContext.getCurrentHardware());
                }));
        }
    }

    private DfuManualJob createDfuManualJob(@Nullable String firmwareFile) {
        final PortResult intendedDfu = resolveDetectedDfuPort(connectivityContext.getCurrentHardware());
        final PortResult intendedSelection = (PortResult) comboPorts.getSelectedItem();
        final ProgrammingCapabilities intendedCapabilities = capabilityProvider.get();
        return new DfuManualJob(connectivityContext.getConnectedEcuTarget(), firmwareFile,
            suggested -> DfuBoardPicker.pick(suggested, showFullScreenPanel, closeFullScreenPanel),
            () -> validateRecoveryOnEdt(() -> {
                final AvailableHardware hardware = connectivityContext.getCurrentHardware();
                final ProgrammingCapabilities current = capabilityProvider.get();
                final PortResult selected = (PortResult) comboPorts.getSelectedItem();
                final boolean selectionUnchanged = intendedSelection == null
                    ? selected == null || samePort(intendedDfu, currentPort(hardware.getKnownPorts(), selected))
                    : sameConfirmedPort(intendedSelection, currentPort(hardware.getKnownPorts(), selected));
                // The job owns the busy slot now. Recheck other busy sources, not its own reservation.
                return !externalBusy.getAsBoolean() && selectionUnchanged
                    && samePort(intendedDfu, resolveDetectedDfuPort(hardware))
                    && sameFirmwareTarget(intendedCapabilities, current)
                    && (firmwareFile == null ? canUseManualDfu(current.supportsDfu, current.obfuscated,
                        current.bundleTarget, current.effectiveTarget) : current.canUseDfu());
            }));
    }

    private static boolean validateRecoveryOnEdt(BooleanSupplier validation) {
        if (SwingUtilities.isEventDispatchThread()) {
            return validation.getAsBoolean();
        }
        AtomicBoolean valid = new AtomicBoolean();
        try {
            SwingUtilities.invokeAndWait(() -> valid.set(validation.getAsBoolean()));
            return valid.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (java.lang.reflect.InvocationTargetException e) {
            log.error("Recovery eligibility could not be rechecked", e.getCause());
            return false;
        }
    }

    public void setJobExecutor(@Nullable SingleAsyncJobExecutor jobExecutor) {
        this.jobExecutor = jobExecutor;
        if (jobExecutor != null) {
            jobExecutor.addOnJobAboutToStartListener(() -> SwingUtilities.invokeLater(() -> apply(connectivityContext.getCurrentHardware())));
            jobExecutor.addOnJobReleasedListener(() -> SwingUtilities.invokeLater(() -> apply(connectivityContext.getCurrentHardware())));
        }
    }

    public void setLinkManager(@Nullable LinkManager linkManager) {
        this.linkManager = linkManager;
        if (linkManager != null) {
            linkManager.setMissingIniListener(new LinkManager.MissingIniListener() {
                @Override
                public void onMissingIni(String signature, String port) {
                    connectivityContext.getMissingIniRecoveryState().record(port, signature);
                    refreshForMissingIniChange();
                }

                @Override
                public void onMissingIniCleared(String port) {
                    connectivityContext.getMissingIniRecoveryState().clearForPort(port);
                    refreshForMissingIniChange();
                }

                @Override
                public void onConnectionAttempt(String port) {
                    connectivityContext.getMissingIniRecoveryState().clearForPort(port);
                    refreshForMissingIniChange();
                }
            });
            LinkManager.MissingIniFailure failure = linkManager.getMissingIniFailure();
            if (failure != null && SignatureHelper.parse(failure.signature) != null) {
                connectivityContext.getMissingIniRecoveryState().record(failure.port, failure.signature);
            }
        }
    }

    private void refreshForMissingIniChange() {
        Runnable refresh = () -> {
            clearStaleNoIniUpdateConfirmation();
            apply(connectivityContext.getCurrentHardware());
            missingIniStateChanged.run();
        };
        if (SwingUtilities.isEventDispatchThread()) {
            refresh.run();
        } else {
            SwingUtilities.invokeLater(refresh);
        }
    }

    public void setFirmwareUpdateInterceptor(Function<JComponent, Boolean> firmwareUpdateInterceptor) {
        Objects.requireNonNull(firmwareUpdateInterceptor);
        this.firmwareUpdateInterceptor = (source, port) -> firmwareUpdateInterceptor.apply(source);
    }

    public void setTargetedFirmwareUpdateInterceptor(BiFunction<JComponent, PortResult, Boolean> interceptor) {
        this.firmwareUpdateInterceptor = Objects.requireNonNull(interceptor);
    }

    public void setRemoteFirmwareUpdateInterceptor(RemoteFirmwareUpdateInterceptor interceptor) {
        remoteFirmwareUpdateInterceptor = Objects.requireNonNull(interceptor);
    }

    void setCapabilityProviderForTests(Supplier<ProgrammingCapabilities> provider) {
        capabilityProvider = Objects.requireNonNull(provider);
    }

    public void setExternalBusySupplier(BooleanSupplier externalBusy) {
        this.externalBusy = Objects.requireNonNull(externalBusy);
    }

    public void setExternalPrimaryActionBusySupplier(BooleanSupplier busy) {
        externalPrimaryActionBusy = Objects.requireNonNull(busy);
    }

    void setDfuRecoveryConfirmationForTests(Predicate<String> confirmation) {
        confirmDfuRecoveryForTests = Objects.requireNonNull(confirmation);
    }

    void setNormalUpdateConfirmationForTests(@Nullable Predicate<String> confirmation) {
        confirmNormalUpdateForTests = confirmation;
    }

    /**
     * Programmatically trigger the main "Update ECU firmware" action for the currently selected port —
     * normal update only, even when the adaptive split button offers recovery. Used by the console's
     * "Update ECU" menu shortcut [tag:better_ux_for_flashing].
     */
    public void triggerUpdateFirmware() {
        if (isJobRunning() || externalPrimaryActionBusy.getAsBoolean()) {
            return;
        }
        final PortResult targetPort = resolveNormalFlashPort();
        if (targetPort == null) {
            log.info("triggerUpdateFirmware: no normal update target, ignoring");
            return;
        }
        final ProgrammingCapabilities capabilities = capabilityProvider.get();
        final UpdateMode mode = normalModeFor(targetPort, capabilities);
        if (mode == null) {
            return;
        }
        final String confirmation = normalUpdateConfirmation(targetPort, capabilities);
        showNormalUpdateConfirmation(confirmation, () -> {
            final PortResult currentPort = resolveNormalFlashPort();
            final ProgrammingCapabilities currentCapabilities = capabilityProvider.get();
            if (isJobRunning() || !sameConfirmedPort(targetPort, currentPort)
                || !sameFirmwareTarget(capabilities, currentCapabilities)
                || normalModeFor(currentPort, currentCapabilities) != mode) {
                return;
            }
            if (isValidatedLiveEcuTarget(currentPort) && firmwareUpdateInterceptor.apply(splitButton, currentPort)) {
                return;
            }
            executeJob(splitButton, mode, currentPort);
        });
    }

    /** Starts only an application update on the exact live serial ECU handed back by remote tuning. */
    public boolean startRemoteFirmwareUpdate(BinaryProtocol expectedProtocol, Consumer<FirmwareProgress> progress) {
        if (linkManager == null || expectedProtocol == null || linkManager.getBinaryProtocol() != expectedProtocol
                || expectedProtocol.isClosed() || linkManager.isLocalTuneEditingPaused()
                || jobExecutor == null || isJobRunning() || externalPrimaryActionBusy.getAsBoolean()) {
            return false;
        }
        PortResult target = resolveNormalFlashPort();
        if (!isValidatedLiveEcuTarget(target) || target.type != SerialPortType.EcuWithOpenblt
                || normalModeFor(target, capabilityProvider.get()) != OPENBLT_AUTO) {
            return false;
        }
        return remoteFirmwareUpdateInterceptor.start(splitButton, target, expectedProtocol, progress)
            || jobExecutor.startFirmwareJob(new OpenBltAutoJob(target, splitButton, connectivityContext, linkManager, null,
                CalibrationsHelper.FirmwareUpdatePolicy.FORWARD_MIGRATION, null, expectedProtocol), splitButton,
                () -> {}, true, progress);
    }

    @NotNull
    public static JComponent createHelpButton() {
        URLLabel help = new URLLabel("How it works ↗", UiProperties.getUpdateHelpUrl());
        help.setToolTipText("How ECU firmware updates work");
        return help;
    }

    public JPanel getControl() {
        return content;
    }

    /**
     * One line per firmware action control, each with its label and whether it is shown and enabled:
     * the main button, its menu of programming options, then the buttons beside and below it.
     */
    public List<String> describeControls() {
        List<String> lines = new ArrayList<>();
        boolean shown = updateModeAndButton.isVisible();
        lines.add("Main action: " + splitButton.getText() + " — "
            + availability(shown, splitButton.isMainButtonEnabled()));
        lines.add("Programming options menu: " + availability(shown, splitButton.isArrowButtonEnabled()));
        List<Component> others = new ArrayList<>(Arrays.asList(primaryActionRow.getComponents()));
        others.addAll(additionalFirmwareControls);
        for (Component control : others) {
            if (control instanceof AbstractButton) {
                lines.add(((AbstractButton) control).getText() + ": "
                    + availability(shown && control.isVisible(), control.isEnabled()));
            }
        }
        return lines;
    }

    private static String availability(boolean shown, boolean enabled) {
        return !shown ? "hidden" : enabled ? "enabled" : "disabled";
    }

    /**
     * Fits the control into a toolbar row [tag:console_theme]: left-aligned without the outer gaps,
     * as tall as the other toolbar controls, with a small icon instead of the 48 px arrow.
     */
    public void useToolbarStyle(Icon icon) {
        updateModeAndButton.setLayout(new FlowLayout(FlowLayout.LEFT, JoinedButtons.ROW_GAP, 0));
        updateModeAndButton.setOpaque(false);
        content.setOpaque(false);
        splitButton.setIcon(icon);
        // height only: the label changes with the update mode, so the width must follow it
        splitButton.setFixedHeight(JoinedButtons.HEIGHT);
        matchFirmwareControlSizes();
    }

    /** Primary-action presentation used inside the live firmware summary card. */
    public void useProminentCardStyle(Icon icon) {
        prominentCardStyle = true;
        updateModeAndButton.setLayout(new BoxLayout(updateModeAndButton, BoxLayout.Y_AXIS));
        updateModeAndButton.setOpaque(false);
        primaryActionRow.setOpaque(false);
        content.setOpaque(false);
        splitButton.setIcon(icon);
        splitButton.useProminentStyle();
        for (JComponent control : additionalFirmwareControls) {
            control.setPreferredSize(null);
        }
        updateModeAndButton.remove(splitButton);
        primaryActionRow.add(splitButton, 0);
        rebuildFirmwareControls();
    }

    public void addFirmwareControl(JComponent control) {
        additionalFirmwareControls.add(control);
        if (prominentCardStyle) {
            rebuildFirmwareControls();
        } else {
            updateModeAndButton.add(control, 0);
        }
        matchFirmwareControlSizes();
    }

    public void addPrimaryFirmwareControl(JComponent control) {
        primaryActionRow.add(control);
        primaryActionRow.revalidate();
    }

    private void rebuildFirmwareControls() {
        updateModeAndButton.setLayout(new BoxLayout(updateModeAndButton, BoxLayout.Y_AXIS));
        updateModeAndButton.removeAll();
        updateModeAndButton.add(primaryActionRow);
        if (!additionalFirmwareControls.isEmpty()) {
            updateModeAndButton.add(Box.createVerticalStrut(8));
            for (JComponent control : additionalFirmwareControls) {
                JPanel controlRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));
                controlRow.setOpaque(false);
                controlRow.add(control);
                updateModeAndButton.add(controlRow);
                updateModeAndButton.add(Box.createVerticalStrut(6));
            }
            updateModeAndButton.remove(updateModeAndButton.getComponentCount() - 1);
        }
        updateModeAndButton.revalidate();
        updateModeAndButton.repaint();
        content.invalidate();
        content.revalidate();
    }

    private void matchFirmwareControlSizes() {
        if (prominentCardStyle) {
            return;
        }
        Dimension size = splitButton.getPreferredSize();
        for (JComponent control : additionalFirmwareControls) {
            control.setPreferredSize(size);
        }
    }

    private static final class ResponsiveActionRow extends JPanel {
        private static final int GAP = 10;
        private boolean stacked;

        private ResponsiveActionRow() {
            setLayout(null);
            setOpaque(false);
        }

        @Override
        public Dimension getPreferredSize() {
            boolean stacked = getWidth() > 0 && getWidth() < horizontalWidth();
            int width = 0;
            int count = 0;
            for (Component component : getComponents()) {
                if (!component.isVisible()) {
                    continue;
                }
                Dimension size = component.getPreferredSize();
                width = Math.max(width, size.width);
                count++;
            }
            if (count == 0) {
                return new Dimension();
            }
            return stacked
                ? new Dimension(width, maxVisibleHeight() * count + GAP * (count - 1))
                : new Dimension(horizontalWidth(), maxVisibleHeight());
        }

        @Override
        public void doLayout() {
            boolean nextStacked = getWidth() < horizontalWidth();
            if (stacked != nextStacked) {
                stacked = nextStacked;
                if (getParent() != null) {
                    getParent().revalidate();
                }
            }
            int count = 0;
            int rowHeight = maxVisibleHeight();
            for (Component component : getComponents()) {
                if (component.isVisible()) {
                    count++;
                }
            }
            if (count == 0) {
                return;
            }
            if (stacked) {
                int y = (getHeight() - rowHeight * count - GAP * (count - 1)) / 2;
                for (Component component : getComponents()) {
                    if (component.isVisible()) {
                        Dimension size = component.getPreferredSize();
                        component.setBounds((getWidth() - size.width) / 2, y, size.width, rowHeight);
                        y += rowHeight + GAP;
                    }
                }
            } else {
                int x = (getWidth() - horizontalWidth()) / 2;
                for (Component component : getComponents()) {
                    if (component.isVisible()) {
                        Dimension size = component.getPreferredSize();
                        component.setBounds(x, (getHeight() - rowHeight) / 2, size.width, rowHeight);
                        x += size.width + GAP;
                    }
                }
            }
        }

        private int horizontalWidth() {
            int width = 0;
            int count = 0;
            for (Component component : getComponents()) {
                if (component.isVisible()) {
                    width += component.getPreferredSize().width;
                    count++;
                }
            }
            return count == 0 ? 0 : width + GAP * (count - 1);
        }

        private int maxVisibleHeight() {
            int height = 0;
            for (Component component : getComponents()) {
                if (component.isVisible()) {
                    height = Math.max(height, component.getPreferredSize().height);
                }
            }
            return height;
        }
    }

    public void apply(AvailableHardware currentHardware) {
        final ProgrammingCapabilities capabilities = capabilityProvider.get();
        apply(currentHardware, capabilities.supportsDfu, capabilities.obfuscated,
            capabilities.bundleTarget, capabilities.effectiveTarget);
    }

    /** Snapshot inputs permit hardware-free testing of the actual buttons and menu. */
    JPopupMenu apply(AvailableHardware currentHardware, boolean supportsDfu, boolean obfuscated,
                     String bundleTarget, String effectiveTarget) {
        clearStaleNoIniUpdateConfirmation();
        boolean isJobRunning = isJobRunning();
        boolean additionalControlVisible = additionalFirmwareControls.stream().anyMatch(Component::isVisible);
        noHardware.setVisible(currentHardware.isEmpty());
        updateModeAndButton.setVisible(shouldShowFirmwareControls(
            currentHardware.isEmpty(), isJobRunning, additionalControlVisible));

        final List<PortResult> knownPorts = currentHardware.getKnownPorts();
        boolean hasSerialPorts = hasRealSerialPort(knownPorts);
        boolean hasDfuDevice = currentHardware.isDfuFound();

        JPopupMenu popupMenu = new JPopupMenu();

        boolean requireBlt = obfuscated || isForeignBoardOnUniversalBundle(bundleTarget, effectiveTarget);
        boolean canUseDfu = supportsDfu && !requireBlt;
        boolean canUseManualDfu = canUseManualDfu(supportsDfu, obfuscated, bundleTarget, effectiveTarget);

        final PortResult selectedPort = currentPort(knownPorts, (PortResult) comboPorts.getSelectedItem());
        if (canUseDfu && isAdvancedActionAvailable(DFU_AUTO, currentHardware, selectedPort)) {
            addMenuItem(popupMenu, DFU_AUTO);
            addMenuItem(popupMenu, DFU_SWITCH);
        }
        if (hasDfuDevice && canUseManualDfu && resolveDetectedDfuPort(currentHardware) != null) {
            addMenuItem(popupMenu, DFU_MANUAL);
        }
        if (canUseDfu && hasDfuDevice && resolveDetectedDfuPort(currentHardware) != null) {
            addCustomFirmwareMenuItem(popupMenu);
            addMenuItem(popupMenu, DFU_ERASE);
            if (DfuFlasher.haveBootloaderBinFile()) {
                addMenuItem(popupMenu, INSTALL_OPENBLT);
            }
        }

        if (capabilityProvider.get().windows) {
            if (!requireBlt && currentHardware.isStLinkConnected()) {
                addMenuItem(popupMenu, ST_LINK);
            }
            if (canUseManualPcan(currentHardware, selectedPort)) {
                addMenuItem(popupMenu, OPENBLT_CAN);
            }
        }

        // A live CAN ECU (PCAN/SocketCAN) can be commanded into OpenBLT just like a serial one;
        // the flash itself then goes through the CAN flasher (OPENBLT_CAN), not the serial manual job.
        if (hasSerialPorts || isCanEcu(selectedPort)) {
            addMenuItem(popupMenu, OPENBLT_SWITCH);
        }
        if (hasSerialPorts) {
            addMenuItem(popupMenu, OPENBLT_MANUAL);
            PortResult selected = resolveFlashPort();
            if (isEmergencyWipeAvailable(selected)) {
                addMenuItem(popupMenu, OPENBLT_EMERGENCY_WIPE);
            }
        }

        PortResult flashPort = resolveNormalFlashPort();
        boolean hasFirmwareTarget = hasFirmwareTarget(hasSerialPorts, flashPort) && flashPort != null;
        boolean recoveryAvailable = hasDfuDevice && canUseManualDfu(supportsDfu, obfuscated, bundleTarget, effectiveTarget)
            && resolveDetectedDfuPort(currentHardware) != null;

        splitButton.setPopupMenu(popupMenu.getComponentCount() > 0 ? popupMenu : null);
        final boolean recoveryDefault = isDfuRecoveryDefault(currentHardware);
        final UpdateMode normalMode = flashPort == null ? null
            : mainButtonModeFor(flashPort, isLiveConnection(), canUseDfu,
                isMatchingNoIniFailure(flashPort));
        splitButton.setMainButtonEnabled(recoveryDefault ? recoveryAvailable && !isJobRunning
            : shouldEnableMainButton(hasFirmwareTarget, isJobRunning || externalPrimaryActionBusy.getAsBoolean(), normalMode));
        splitButton.setArrowButtonEnabled(popupMenu.getComponentCount() > 0 && !isJobRunning);

        // Keep the main-button mode/label in sync with the connection state too (not just combo changes):
        // once the board is a live ECU again the button must go back to AUTO. [tag:better_ux_for_flashing]
        refreshMainButtonText(recoveryDefault);

        AutoupdateUtil.trueLayoutAndRepaint(splitButton);
        AutoupdateUtil.trueLayoutAndRepaint(content);
        return popupMenu;
    }

    static boolean hasRealSerialPort(List<PortResult> ports) {
        return ports.stream().anyMatch(port -> port.type != SerialPortType.Dfu && !isUnflashableEcu(port));
    }

    static boolean canUseManualDfu(boolean platformSupported, boolean obfuscated,
                                   String bundleTarget, String effectiveTarget) {
        if (ManualDfuRecovery.isUniversalBundle(bundleTarget)) {
            return platformSupported;
        }
        boolean foreignBoard = bundleTarget != null && effectiveTarget != null
            && !bundleTarget.equalsIgnoreCase(effectiveTarget);
        return platformSupported && !obfuscated && !foreignBoard;
    }

    static boolean hasFirmwareTarget(boolean hasSerialPorts, @Nullable PortResult flashPort) {
        return hasSerialPorts || isCanEcu(flashPort) || isCanOpenBlt(flashPort);
    }

    static boolean isEmergencyWipeAvailable(@Nullable PortResult port) {
        return OpenBltWipeArtifact.isAvailableFor(port);
    }

    static boolean shouldEnableMainButton(boolean hasFirmwareTarget, boolean jobRunning, @Nullable UpdateMode mode) {
        return mode != null && mode != DFU_MANUAL && hasFirmwareTarget && !jobRunning;
    }

    static boolean shouldShowFirmwareControls(
        boolean hardwareEmpty,
        boolean jobRunning,
        boolean additionalControlVisible
    ) {
        return !hardwareEmpty || jobRunning || additionalControlVisible;
    }

    /**
     * #9714: is the connected ECU a different board than this bundle? If so, a universal bundle will
     * download that board's firmware on demand and we cannot yet tell whether it is obfuscated, so the
     * caller forces OpenBLT (works for every board here; DFU would fail for obfuscated firmware).
     * With no live ECU, {@code effectiveTarget()} falls back to the persisted last-connected board (or the
     * bundle target if none) — so a board sitting in a bootloader after a restart is still treated as its
     * real (foreign) board here; the flash guard confirms that unverified target before programming.
     */
    private static boolean isForeignBoardOnUniversalBundle(String bundleTarget, String connected) {
        return bundleTarget != null && connected != null && !bundleTarget.equalsIgnoreCase(connected);
    }

    private void addMenuItem(JPopupMenu menu, UpdateMode mode) {
        JMenuItem item = new JMenuItem(mode.displayText);
        item.addActionListener(e -> {
            if (mode == DFU_MANUAL) {
                startDfuRecovery();
                return;
            }
            final AvailableHardware hardware = connectivityContext.getCurrentHardware();
            // PortResult equality omits board metadata; validate and dispatch the current scan object.
            final PortResult selected = currentPort(hardware.getKnownPorts(), (PortResult) comboPorts.getSelectedItem());
            if (!isAdvancedActionAvailable(mode, hardware, selected)) {
                return;
            }
            executeJob(splitButton, mode, selected);
        });
        menu.add(item);
    }

    private boolean isAdvancedActionAvailable(UpdateMode mode, AvailableHardware hardware, @Nullable PortResult selected) {
        if (isJobRunning()) {
            return false;
        }
        switch (mode) {
            case DFU_AUTO:
                return canUseDfuNow() && isSerialEcu(selected)
                    && hardware.isPortAvailable(selected)
                    && hasMatchingLiveConnection(selected, isLiveConnection(),
                        linkManager == null ? null : linkManager.getLastTriedPort());
            case DFU_SWITCH:
                return canUseDfuNow() && isSerialEcu(selected)
                    && hardware.isPortAvailable(selected)
                    && hasMatchingLiveConnection(selected, isLiveConnection(),
                        linkManager == null ? null : linkManager.getLastTriedPort());
            case DFU_ERASE:
            case INSTALL_OPENBLT:
                return canUseDfuNow() && resolveDetectedDfuPort(hardware) != null
                    && (mode != INSTALL_OPENBLT || DfuFlasher.haveBootloaderBinFile());
            case ST_LINK:
                final ProgrammingCapabilities capabilities = capabilityProvider.get();
                return capabilities.windows && !capabilities.requiresBlt() && hardware.isStLinkConnected();
            case OPENBLT_CAN:
                return capabilityProvider.get().windows && canUseManualPcan(hardware, selected);
            case OPENBLT_SWITCH:
                // Over CAN the reboot command can only travel on the existing live connection —
                // there is no way to open a second session on the single-client CAN channel.
                return selected != null && hardware.isPortAvailable(selected)
                    && (hasRealSerialPort(java.util.Collections.singletonList(selected))
                        || (isCanEcu(selected) && hasMatchingLiveConnection(selected, isLiveConnection(),
                            linkManager == null ? null : linkManager.getLastTriedPort())));
            case OPENBLT_MANUAL:
                return selected != null && hardware.isPortAvailable(selected)
                    && hasRealSerialPort(java.util.Collections.singletonList(selected));
            case OPENBLT_EMERGENCY_WIPE:
                return selected != null && hardware.isPortAvailable(selected)
                    && isEmergencyWipeAvailable(selected);
            default:
                return false;
        }
    }

    private void addCustomFirmwareMenuItem(JPopupMenu menu) {
        JMenuItem item = new JMenuItem("Pick Custom File [DFU]");
        item.addActionListener(e -> {
            if (!canUseDfuNow() || isJobRunning()
                || resolveDetectedDfuPort(connectivityContext.getCurrentHardware()) == null) {
                return;
            }
            JFileChooser chooser = new JFileChooser();
            chooser.setDialogTitle("Pick DFU firmware");
            chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
            chooser.setAcceptAllFileFilterUsed(false);
            chooser.setFileFilter(new FileNameExtensionFilter("Firmware binaries (.bin)", "bin"));
            if (chooser.showOpenDialog(splitButton) != JFileChooser.APPROVE_OPTION) {
                return;
            }

            File firmware = chooser.getSelectedFile();
            startCustomDfuRecovery(firmware);
        });
        menu.add(item);
    }

    private static boolean canUseManualPcan(AvailableHardware hardware, @Nullable PortResult selected) {
        // A second adapter must not offer to program the ECU selected on candleLight.
        return hardware.isPCANConnected() && (selected == null || !LinkManager.isCandleLightPort(selected.port));
    }

    private static boolean isUnflashableEcu(@Nullable PortResult port) {
        return port != null && (port.isUnsupportedEcu()
            || port.type == SerialPortType.EcuUnknown
            || LinkManager.isCanPort(port.port));
    }

    private static boolean isSerialEcu(@Nullable PortResult port) {
        return port != null && !LinkManager.isCanPort(port.port)
            && (port.type == SerialPortType.Ecu || port.type == SerialPortType.EcuWithOpenblt);
    }

    private static boolean isCanEcu(@Nullable PortResult port) {
        return port != null && isAutomaticCanPort(port.port) && port.isEcu();
    }

    /** An ECU waiting in OpenBLT on a native CAN adapter. [tag:openblt_can_discovery] */
    static boolean isCanOpenBlt(@Nullable PortResult port) {
        return port != null && port.type == OpenBlt && LinkManager.isNativeCanPort(port.port);
    }

    /** CAN transports supported by the OpenBLT flasher. */
    private static boolean isAutomaticCanPort(String port) {
        return LinkManager.isAutomaticOpenBltCanPort(port);
    }

}
