package com.rusefi.maintenance;

import com.devexperts.logging.Logging;
import com.fazecast.jSerialComm.SerialPort;
import com.rusefi.*;
import com.rusefi.autodetect.PortDetector;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.config.generated.Integration;
import com.rusefi.core.FindFileHelper;
import com.rusefi.core.RusEfiSignature;
import com.rusefi.core.SignatureHelper;
import com.rusefi.io.IoStream;
import com.rusefi.io.LinkManager;
import com.rusefi.io.UpdateOperationCallbacks;
import com.rusefi.io.can.NativeCanPorts;
import com.rusefi.io.serial.BufferedSerialIoStream;
import com.rusefi.maintenance.jobs.OpenbltRebooter;
import com.rusefi.updater.OpenbltDetectorStrategy;
import com.rusefi.updater.OpenbltDetectorStrategy.OpenbltInfo;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static com.devexperts.logging.Logging.getLogging;
import static com.rusefi.SerialPortType.OpenBlt;
import static com.rusefi.maintenance.CalibrationsHelper.*;
import static com.rusefi.maintenance.CallbacksWaitingUtil.TOTAL_WAIT_SECONDS;
import static com.rusefi.maintenance.CallbacksWaitingUtil.waitForPredicate;

/** Firmware operations shared by the console and MCP, independent of the firmware selector widget. */
public final class FirmwareOperations {
    private static final Logging log = getLogging(FirmwareOperations.class);

    private FirmwareOperations() {
    }

    interface CanFlashAction {
        void flash(String fileName, OpenbltJni.OpenbltCallbacks callbacks) throws IOException;
    }

    public static void rebootToDfu(JComponent parent, String selectedPort, UpdateOperationCallbacks callbacks) {
        String port = selectedPort == null ? PortDetector.AUTO : selectedPort;
        DfuFlasher.rebootToDfu(parent, port, callbacks, Integration.CMD_REBOOT_DFU);
    }

    public static void rebootToOpenblt(JComponent parent, String selectedPort, UpdateOperationCallbacks callbacks) {
        String port = selectedPort == null ? PortDetector.AUTO : selectedPort;
        DfuFlasher.rebootToDfu(parent, port, callbacks, Integration.CMD_REBOOT_OPENBLT);
    }

    private static void rebootToOpenbltSelected(JComponent parent, String selectedPort,
                                                UpdateOperationCallbacks callbacks, FirmwareSelection selection) {
        String port = selectedPort == null ? PortDetector.AUTO : selectedPort;
        DfuFlasher.rebootToDfu(parent, port, callbacks, Integration.CMD_REBOOT_OPENBLT, selection);
    }

    public static void flashOpenBltCan(
        JComponent parent,
        UpdateOperationCallbacks callbacks,
        PortScanner scanner
    ) {
        if (FileLog.is32bitJava()) {
            showError32bitJava(parent);
            return;
        }

        if (flashCanWithSuspendedScanner(
            LinkManager.PCAN,
            FindFileHelper.findSrecFile(),
            callbacks,
            scanner,
            (firmware, openbltCallbacks) -> {
                try {
                    OpenbltJni.flashCan(firmware, openbltCallbacks);
                } finally {
                    OpenbltJni.stop(openbltCallbacks);
                }
            })) {
            callbacks.done();
        } else {
            callbacks.error();
        }
    }

    private static boolean waitForEcuPortDisappeared(
        final PortResult ecuPort,
        final UpdateOperationCallbacks callbacks
    ) {
        // Scanner is already suspended by the caller (bltUpdateFirmware).
        return waitForPredicate(
            String.format("Getting the ECU on %s ready for the update (up to %d seconds)...",
                ecuPort.port, TOTAL_WAIT_SECONDS),
            () -> {
                // Directly probe the port rather than relying on the scanner snapshot.
                // The scanner cache would keep reporting EcuWithOpenblt even after the
                // ECU has already entered OpenBLT mode (the OS port does not disappear).
                try (IoStream stream = BufferedSerialIoStream.openPortForProbe(ecuPort.port)) {
                    if (stream == null) {
                        log.info("Port " + ecuPort.port + " is unavailable — ECU is rebooting");
                        return true;
                    }
                    if (OpenbltDetectorStrategy.isPortOpenblt(stream)) {
                        log.info("Port " + ecuPort.port + " is now in OpenBLT mode");
                        return true;
                    }
                } catch (EOFException e) {
                    // readByte timed out — keep waiting until a write error or
                    // null stream indicates the ECU has actually reset.
                    log.info("Port " + ecuPort.port + " still responding as ECU firmware (XCP ignored)");
                } catch (Exception e) {
                    log.info("Port " + ecuPort.port + " probe error (ECU transitioning): " + e.getMessage());
                    return true;
                }
                log.info("Port " + ecuPort.port + " still responding as ECU firmware");
                return false;
            },
            callbacks
        );
    }

    private static List<PortResult> waitForNewOpenBltPortAppeared(
        final List<PortResult> openBltPortsBefore,
        final UpdateOperationCallbacks callbacks
    ) {
        // Scanner is suspended by the caller (bltUpdateFirmware). Scan all system
        // COM ports ourselves so we can find OpenBLT even when it enumerates on a
        // different port number than the original ECU port (common with USB-CDC where
        // the bootloader has a different USB PID and gets a new COM assignment).
        final List<PortResult> newPorts = new ArrayList<>();
        waitForPredicate(
            "Waiting for the ECU to restart in update mode...",
            () -> {
                List<String> portNames = new ArrayList<>();
                for (SerialPort serialPort : SerialPort.getCommPorts()) {
                    portNames.add(serialPort.getSystemPortName());
                }
                newPorts.clear();
                newPorts.addAll(detectNewOpenBltPorts(portNames, openBltPortsBefore, portName -> {
                    try (IoStream stream = BufferedSerialIoStream.openPortForProbe(portName)) {
                        return OpenbltDetectorStrategy.detectOpenbltWithSignature(stream);
                    } catch (Exception e) {
                        log.info("Probe of " + portName + " error: " + e.getMessage());
                        return new OpenbltInfo(false, null);
                    }
                }));
                return !newPorts.isEmpty();
            },
            callbacks
        );
        return newPorts;
    }

    interface OpenBltPortProbe {
        OpenbltInfo inspect(String port);
    }

    static List<PortResult> detectNewOpenBltPorts(List<String> portNames, List<PortResult> openBltPortsBefore,
                                                  OpenBltPortProbe probe) {
        List<PortResult> detected = new ArrayList<>();
        for (String portName : portNames) {
            if (openBltPortsBefore.stream().anyMatch(port -> port.port.equals(portName))) {
                continue;
            }
            OpenbltInfo info = probe.inspect(portName);
            if (info.isOpenblt) {
                detected.add(new PortResult(portName, OpenBlt, null, info));
            }
        }
        return detected;
    }

    static boolean isVerifiedNoIniHandoff(String sourcePort, PortResult candidate, String expectedSignature,
                                          com.rusefi.core.io.ConnectedEcuTarget jobTarget) {
        if (candidate == null || jobTarget == null) {
            return false;
        }
        RusEfiSignature expected = SignatureHelper.parse(expectedSignature);
        OpenbltInfo bootloader = candidate.bootloaderInfo;
        String expectedTarget = expected == null ? null : expected.getBundleTarget();
        String jobTargetName = jobTarget.effectiveTarget();
        return expectedTarget != null && jobTargetName != null
            && sourcePort.equals(candidate.port) && candidate.type == OpenBlt
            && bootloader != null && bootloader.isOpenblt && bootloader.board != null
            && expectedTarget.equalsIgnoreCase(jobTargetName)
            && expectedTarget.equalsIgnoreCase(bootloader.board);
    }

    public static boolean flashOpenbltSerialAutomatic(
        JComponent parent,
        PortResult ecuPort,
        BinaryProtocol bp,
        LinkManager lm,
        UpdateOperationCallbacks callbacks,
        ConnectivityContext connectivityContext
    ) {
        return flashOpenbltSerialAutomatic(parent, ecuPort, bp, lm, callbacks, connectivityContext, null);
    }

    public static boolean flashOpenbltSerialAutomatic(
        JComponent parent,
        PortResult ecuPort,
        BinaryProtocol bp,
        LinkManager lm,
        UpdateOperationCallbacks callbacks,
        ConnectivityContext connectivityContext,
        @Nullable String firmwareSrecFile
    ) {
        return flashOpenbltSerialAutomatic(parent, ecuPort, bp, lm, callbacks, connectivityContext,
            firmwareSrecFile, CalibrationsHelper.FirmwareUpdatePolicy.FORWARD_MIGRATION);
    }

    public static boolean flashOpenbltSerialAutomatic(
        JComponent parent,
        PortResult ecuPort,
        BinaryProtocol bp,
        LinkManager lm,
        UpdateOperationCallbacks callbacks,
        ConnectivityContext connectivityContext,
        @Nullable String firmwareSrecFile,
        CalibrationsHelper.FirmwareUpdatePolicy policy
    ) {
        return flashOpenbltSerialAutomatic(parent, ecuPort, bp, lm, callbacks, connectivityContext,
            firmwareSrecFile, policy, null);
    }

    public static boolean flashOpenbltSerialAutomatic(
        JComponent parent, PortResult ecuPort, BinaryProtocol bp, LinkManager lm,
        UpdateOperationCallbacks callbacks, ConnectivityContext connectivityContext,
        @Nullable String firmwareSrecFile, CalibrationsHelper.FirmwareUpdatePolicy policy,
        @Nullable FirmwareSelection suppliedSelection
    ) {
        return flashOpenbltSerialAutomatic(parent, ecuPort, bp, lm, callbacks, connectivityContext,
            firmwareSrecFile, policy, suppliedSelection, false);
    }

    public static boolean flashOpenbltSerialAutomatic(
        JComponent parent, PortResult ecuPort, BinaryProtocol bp, LinkManager lm,
        UpdateOperationCallbacks callbacks, ConnectivityContext connectivityContext,
        @Nullable String firmwareSrecFile, CalibrationsHelper.FirmwareUpdatePolicy policy,
        @Nullable FirmwareSelection suppliedSelection, boolean requireSameEcu
    ) {
        FirmwareSelection selection = suppliedSelection;
        if (selection == null) {
            selection = firmwareSrecFile == null
                ? FirmwareSelection.latest(bp == null ? null : bp.signature, null, false, callbacks)
                : FirmwareSelection.fromSrec(bp == null ? null : bp.signature, firmwareSrecFile, callbacks);
            if (selection == null) {
                return false;
            }
        }
        // Also protect callers that invoke this API without an OpenBltAutoJob.
        if (!selection.revalidateForSrec(bp == null ? null : bp.signature, callbacks)) {
            return false;
        }
        if (!selection.matchesSrecPath(firmwareSrecFile)) {
            callbacks.firmwareUpdateBlocked("This is not the firmware file chosen for this update. Please start the update again.");
            return false;
        }
        final String selectedSrec = selection.getSrecPath();
        if (selectedSrec == null) {
            callbacks.firmwareUpdateBlocked("The downloaded firmware is incomplete: the SREC file is missing. Please try again or choose another version.");
            return false;
        }
        try {
            OpenBltFlasher.prepareFirmware(selectedSrec, makeOpenbltCallbacks(callbacks));
        } catch (IOException e) {
            callbacks.firmwareUpdateBlocked("Couldn't check the firmware file: " + e.getMessage());
            return false;
        }
        final FirmwareSelection chosen = selection;
        final String expectedSignature = requireSameEcu ? bp.signature : null;
        final com.rusefi.core.io.ConnectedEcuTarget expectedTarget = requireSameEcu
            ? com.rusefi.core.io.ConnectedEcuTarget.forManualRecovery(chosen.getDestination().getTarget())
            : null;
        return updateFirmwareAndRestorePreviousCalibrations(
            parent, ecuPort, bp, lm, callbacks,
            () -> {
                if (!requireSameEcu || (lm.getBinaryProtocol() == bp && !bp.isClosed() && !lm.isLocalTuneEditingPaused())) {
                    return true;
                }
                callbacks.firmwareUpdateBlocked("The ECU was disconnected or changed while your tune was being saved. The update was cancelled.");
                return false;
            },
            () -> bltUpdateFirmware(parent, ecuPort, callbacks, connectivityContext, selectedSrec, bp, chosen,
                expectedSignature, expectedTarget),
            connectivityContext, policy);
    }

    public static boolean flashOpenbltCanAutomatic(
        JComponent parent,
        PortResult ecuPort,
        BinaryProtocol bp,
        LinkManager lm,
        UpdateOperationCallbacks callbacks,
        ConnectivityContext connectivityContext,
        @Nullable String firmwareSrecFile,
        CalibrationsHelper.FirmwareUpdatePolicy policy
    ) {
        return flashOpenbltCanAutomatic(parent, ecuPort, bp, lm, callbacks, connectivityContext, firmwareSrecFile, policy, null);
    }

    public static boolean flashOpenbltCanAutomatic(
        JComponent parent, PortResult ecuPort, BinaryProtocol bp, LinkManager lm,
        UpdateOperationCallbacks callbacks, ConnectivityContext connectivityContext,
        @Nullable String firmwareSrecFile, CalibrationsHelper.FirmwareUpdatePolicy policy,
        @Nullable FirmwareSelection suppliedSelection
    ) {
        if (!isAutomaticCanPort(ecuPort.port)
            || lm == null
            || bp == null
            || !ecuPort.port.equals(lm.getLastTriedPort())) {
            callbacks.logLine("To update over CAN, connect to the ECU over CAN first.");
            return false;
        }

        FirmwareSelection selection = suppliedSelection;
        if (selection == null) {
            selection = firmwareSrecFile == null
                ? FirmwareSelection.latest(bp.signature, null, false, callbacks)
                : FirmwareSelection.fromSrec(bp.signature, firmwareSrecFile, callbacks);
            if (selection == null) {
                return false;
            }
        }
        if (!selection.revalidateForSrec(bp.signature, callbacks)) {
            return false;
        }
        if (!selection.matchesSrecPath(firmwareSrecFile)) {
            callbacks.firmwareUpdateBlocked("This is not the firmware file chosen for this update. Please start the update again.");
            return false;
        }

        final String fileName = selection.getSrecPath();
        if (fileName == null) {
            callbacks.logLine("Firmware file not found.");
            return false;
        }
        if (!MaintenanceUtil.confirmFirmwareMatchesBoard(
            fileName, callbacks, connectivityContext.getConnectedEcuTarget())) {
            callbacks.logLine("Update cancelled: this firmware is for a different board.");
            return false;
        }
        final FirmwareSelection chosen = selection;

        final OpenBltFlasher.PreparedFirmware preparedFirmware;
        try {
            preparedFirmware = OpenBltFlasher.prepareFirmware(fileName, makeOpenbltCallbacks(callbacks));
        } catch (IOException e) {
            callbacks.logLine("Couldn't open the firmware file: " + e.getMessage());
            return false;
        }

        return updateFirmwareAndRestorePreviousCalibrations(
            parent, ecuPort, bp, lm, callbacks,
            () -> prepareCanHandoff(ecuPort.port, lm, callbacks,
                () -> chosen.revalidateForSrec(bp.signature, callbacks)
                    && OpenbltRebooter.rebootToOpenblt(parent, bp, callbacks, chosen)),
            () -> chosen.revalidateForSrec(bp.signature, callbacks)
                && canUpdateFirmware(callbacks, connectivityContext, ecuPort.port, fileName, preparedFirmware),
            connectivityContext, policy);
    }

    static boolean prepareCanHandoff(
        String canPort,
        LinkManager lm,
        UpdateOperationCallbacks callbacks,
        BooleanSupplier rebootToOpenBlt
    ) {
        final boolean[] commandSent = {false};
        try {
            lm.submit(() -> commandSent[0] = rebootToOpenBlt.getAsBoolean()).get();
            if (!commandSent[0]) {
                callbacks.logLine("Couldn't restart the ECU in update mode over " + canPort + ".");
            }
            return commandSent[0];
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            callbacks.logLine("Stopped while restarting the ECU in update mode over " + canPort + ".");
        } catch (ExecutionException e) {
            callbacks.logLine("Couldn't restart the ECU in update mode over " + canPort + ": " + e.getCause());
        }
        return false;
    }

    private static boolean canUpdateFirmware(
        UpdateOperationCallbacks callbacks,
        ConnectivityContext connectivityContext,
        String canPort,
        String fileName,
        OpenBltFlasher.PreparedFirmware preparedFirmware
    ) {
        return flashCanWithSuspendedScanner(
            canPort,
            fileName,
            callbacks,
            connectivityContext.getPortScanner(),
            (firmware, openbltCallbacks) -> OpenBltFlasher.flashCan(
                preparedFirmware,
                NativeCanPorts.rawPort(canPort),
                openbltCallbacks));
    }

    static boolean flashCanWithSuspendedScanner(
        String canPort,
        String fileName,
        UpdateOperationCallbacks callbacks,
        PortScanner scanner,
        CanFlashAction flashAction
    ) {
        try {
            try {
                if (!scanner.suspend().await(30, TimeUnit.SECONDS)) {
                    callbacks.logLine(canPort + " is still busy. Please try again.");
                    return false;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                callbacks.logLine("Stopped while waiting for " + canPort + ".");
                return false;
            }

            final OpenbltJni.OpenbltCallbacks openbltCallbacks = makeOpenbltCallbacks(callbacks);
            callbacks.logLine("Installing over " + canPort + ": " + fileName);
            flashAction.flash(fileName, openbltCallbacks);
            callbacks.logLine("Firmware written to the ECU. Finishing the update...");
            return true;
        } catch (Throwable e) {
            callbacks.logLine("Couldn't write the firmware to the ECU: " + e);
            log.error("flashOpenBltCan " + e, e);
            return false;
        } finally {
            // Remove the pre-flash ECU result so calibration restore waits for a fresh firmware reply.
            try {
                scanner.invalidatePort(canPort);
            } finally {
                scanner.resume();
            }
        }
    }

    private static boolean bltUpdateFirmware(JComponent parent, PortResult ecuPort, UpdateOperationCallbacks callbacks,
                                             ConnectivityContext connectivityContext, @Nullable String firmwareSrecFile,
                                             @Nullable BinaryProtocol bp, @Nullable FirmwareSelection selection,
                                             @Nullable String expectedSignature,
                                             @Nullable com.rusefi.core.io.ConnectedEcuTarget expectedTarget) {
        if (selection != null && (bp == null || !selection.revalidateForSrec(bp.signature, callbacks))) {
            return false;
        }
        // Suspend the scanner for the entire reboot → detect → flash sequence so it
        // never races with our direct port probes for exclusive COM port access on Windows.
        try {
            connectivityContext.getPortScanner().suspend().await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        try {
            return bltUpdateFirmwareWithSuspendedScanner(parent, ecuPort, callbacks, connectivityContext,
                firmwareSrecFile, bp, selection, expectedSignature, expectedTarget);
        } finally {
            // Invalidate the cache so the scanner re-inspects the port (now running new
            // firmware) on its first post-resume scan cycle.
            connectivityContext.getPortScanner().invalidatePort(ecuPort.port);
            connectivityContext.getPortScanner().resume();
        }
    }

    /** The caller holds scanner ownership through this reboot-and-flash sequence. */
    public static boolean flashOpenbltWithoutSettings(
        JComponent parent,
        PortResult ecuPort,
        String expectedSignature,
        UpdateOperationCallbacks callbacks,
        ConnectivityContext connectivityContext
    ) {
        RusEfiSignature signature = SignatureHelper.parse(expectedSignature);
        if (signature == null || signature.getBundleTarget() == null) {
            callbacks.logLine("Couldn't identify the ECU. The update was stopped.");
            return false;
        }
        return flashOpenbltWithoutSettings(parent, ecuPort, expectedSignature, callbacks, connectivityContext,
            com.rusefi.core.io.ConnectedEcuTarget.forManualRecovery(signature.getBundleTarget()));
    }

    public static boolean flashOpenbltWithoutSettings(
        JComponent parent,
        PortResult ecuPort,
        String expectedSignature,
        UpdateOperationCallbacks callbacks,
        ConnectivityContext connectivityContext,
        com.rusefi.core.io.ConnectedEcuTarget jobTarget
    ) {
        FirmwareSelection selection = selectNoIniFirmware(expectedSignature, jobTarget, callbacks);
        return flashOpenbltWithoutSettings(parent, ecuPort, expectedSignature, callbacks,
            connectivityContext, jobTarget, selection);
    }

    public static @Nullable FirmwareSelection prepareNoIniFirmware(
        String expectedSignature, UpdateOperationCallbacks callbacks,
        com.rusefi.core.io.ConnectedEcuTarget jobTarget) {
        if (!MaintenanceUtil.ensureFirmwareForConnectedTarget(callbacks, jobTarget)) {
            return null;
        }
        return selectNoIniFirmware(expectedSignature, jobTarget, callbacks);
    }

    static @Nullable FirmwareSelection selectNoIniFirmware(
        String expectedSignature, com.rusefi.core.io.ConnectedEcuTarget jobTarget,
        UpdateOperationCallbacks callbacks) {
        RusEfiSignature source = SignatureHelper.parse(expectedSignature);
        if (source == null || source.getBundleTarget() == null || jobTarget == null
            || !source.getBundleTarget().equalsIgnoreCase(jobTarget.effectiveTarget())) {
            callbacks.firmwareUpdateBlocked("This firmware doesn't match your ECU. The update was stopped.");
            return null;
        }
        String srecPath = FindFileHelper.findSrecFileForConnectedBoard(jobTarget);
        if (srecPath == null) {
            callbacks.firmwareUpdateBlocked("No usable firmware file was found. Please download the firmware again.");
            return null;
        }
        return FirmwareSelection.fromSrec(expectedSignature, srecPath, callbacks);
    }

    public static boolean flashOpenbltWithoutSettings(
        JComponent parent,
        PortResult ecuPort,
        String expectedSignature,
        UpdateOperationCallbacks callbacks,
        ConnectivityContext connectivityContext,
        com.rusefi.core.io.ConnectedEcuTarget jobTarget,
        @Nullable FirmwareSelection selection
    ) {
        if (selection == null || !selection.revalidateForSrec(expectedSignature, callbacks)) {
            return false;
        }
        return bltUpdateFirmwareWithSuspendedScanner(
            parent, ecuPort, callbacks, connectivityContext, selection.getSrecPath(), null,
            selection, expectedSignature, jobTarget);
    }

    private static boolean bltUpdateFirmwareWithSuspendedScanner(JComponent parent, PortResult ecuPort,
                                                                 UpdateOperationCallbacks callbacks,
                                                                 ConnectivityContext connectivityContext,
                                                                 @Nullable String firmwareSrecFile,
                                                                 @Nullable BinaryProtocol bp,
                                                                 @Nullable FirmwareSelection selection,
                                                                 @Nullable String expectedSignature,
                                                                 @Nullable com.rusefi.core.io.ConnectedEcuTarget jobTarget) {
        // Snapshot pre-existing OpenBLT ports so we can ignore them when searching
        // for the newly-appeared bootloader port after the reboot.
        final List<PortResult> openBltPortsBefore = connectivityContext.getCurrentHardware().getKnownPorts(OpenBlt);

        if (expectedSignature != null && selection == null) {
            callbacks.firmwareUpdateBlocked("Couldn't confirm that this firmware is right for your ECU. The update was stopped.");
            return false;
        }
        String selectionSignature = bp == null ? expectedSignature : bp.signature;
        if (selection != null
            && (selectionSignature == null || !selection.revalidateForSrec(selectionSignature, callbacks))) {
            return false;
        }
        if (expectedSignature != null) {
            final java.util.concurrent.atomic.AtomicBoolean signatureValidated = DfuFlasher.rebootToDfu(
                parent, ecuPort.port, callbacks, Integration.CMD_REBOOT_OPENBLT, expectedSignature);
            if (signatureValidated == null || !signatureValidated.get()) {
                return false;
            }
        } else if (selection == null) {
            rebootToOpenblt(parent, ecuPort.port, callbacks);
        } else {
            rebootToOpenbltSelected(parent, ecuPort.port, callbacks, selection);
        }

        // invoking blocking method
        final boolean isEcuPortDisappeared = waitForEcuPortDisappeared(ecuPort, callbacks);

        if (!isEcuPortDisappeared) {
            callbacks.logLine("The ECU didn't restart in update mode. "
                + "Check the power and USB cable, then reconnect and try the update again.");
            return false;
        }

        final List<PortResult> newItems = waitForNewOpenBltPortAppeared(openBltPortsBefore, callbacks);

        // Check that exactly one thing appeared in the "after" list
        if (newItems.isEmpty()) {
            callbacks.logLine("Lost the ECU during the update. Reconnect it and try again.");
            return false;
        }

        if (newItems.size() > 1) {
            // More than one port appeared? whattt?
            callbacks.logLine("Found more than one ECU in update mode. Connect only the ECU you want to update, then try again.");
            return false;
        }

        if (expectedSignature != null
            && (jobTarget == null
                || !isVerifiedNoIniHandoff(ecuPort.port, newItems.get(0), expectedSignature, jobTarget))) {
            callbacks.logLine("Couldn't confirm that this is the same ECU. The update was cancelled.");
            return false;
        }

        final String openbltPort = newItems.get(0).port;

        callbacks.logLine("The ECU is ready on " + openbltPort + ". Installing firmware...");

        if (selection != null
            && (selectionSignature == null || !selection.revalidateForSrec(selectionSignature, callbacks))) {
            return false;
        }

        return flashOpenbltSerial(
            parent, openbltPort, callbacks,
            jobTarget == null ? connectivityContext.getConnectedEcuTarget() : jobTarget,
            expectedSignature == null ? firmwareSrecFile : selection.getSrecPath());
    }

    static OpenbltJni.OpenbltCallbacks makeOpenbltCallbacks(UpdateOperationCallbacks callbacks) {
        return new OpenbltJni.OpenbltCallbacks() {
            @Override
            public void log(String line) {
                callbacks.logLine(line);
            }

            @Override
            public void updateProgress(int percent) {
                callbacks.updateProgress(percent);
            }

            @Override
            public void error(String line) {
                throw new RuntimeException(line);
            }

            @Override
            public void setPhase(String title, boolean hasProgress) {
                if ("Erase".equals(title)) {
                    callbacks.updateFirmwarePhase(UpdateOperationCallbacks.FirmwareUpdateStage.ERASE);
                } else if ("Program".equals(title)) {
                    callbacks.updateFirmwarePhase(UpdateOperationCallbacks.FirmwareUpdateStage.PROGRAM);
                }
                callbacks.logLine(describePhase(title));
            }
        };
    }

    /** The flashers name their phases for developers; the user reads these instead. */
    static String describePhase(String title) {
        switch (title) {
            case "Load firmware file":
                return "Reading the firmware file...";
            case "Load emergency wipe image":
                return "Getting ready to erase the ECU...";
            case "Connect to target":
                return "Connecting to the ECU...";
            case "Wait for CAN bootloader":
                return "Waiting for the ECU to restart in update mode...";
            case "Erase":
                return "Erasing the ECU...";
            case "Program":
                return "Writing the new firmware. Don't disconnect the ECU...";
            case "Cleanup":
                return "Finishing up...";
            default:
                return title;
        }
    }

    private static void showError32bitJava(JComponent parent) {
        JOptionPane.showMessageDialog(parent, "Updating the ECU needs 64-bit Java, but this computer is using 32-bit Java.",
            "Error", JOptionPane.ERROR_MESSAGE);
    }

    public static boolean flashOpenbltSerial(JComponent parent, String port, UpdateOperationCallbacks callbacks,
                                              com.rusefi.core.io.ConnectedEcuTarget connectedEcuTarget) {
        return flashOpenbltSerial(parent, port, callbacks, connectedEcuTarget, null);
    }

    public static boolean flashOpenbltSerial(JComponent parent, String port, UpdateOperationCallbacks callbacks,
                                             com.rusefi.core.io.ConnectedEcuTarget connectedEcuTarget,
                                             @Nullable String firmwareSrecFile) {
        if (FileLog.is32bitJava()) {
            showError32bitJava(parent);
            return false;
        }

        OpenbltJni.OpenbltCallbacks cb = makeOpenbltCallbacks(callbacks);

        String fileName = firmwareSrecFile != null
            ? firmwareSrecFile
            : FindFileHelper.findSrecFileForConnectedBoard(connectedEcuTarget);
        if (fileName == null) {
            callbacks.logLine("Firmware file not found.");
            return false;
        }
        // refuse to silently flash firmware built for a different board (e.g. a dev-build fallback or a naming quirk). [tag:better_ux_for_flashing]
        if (!MaintenanceUtil.confirmFirmwareMatchesBoard(fileName, callbacks, connectedEcuTarget)) {
            callbacks.logLine("Update cancelled: this firmware is for a different board.");
            return false;
        }
        try {
            if (LinkManager.isCanPort(port)) {
                // A bootloader found on a CAN adapter is programmed over that same adapter. The
                // caller already holds the scanner suspended. [tag:openblt_can_discovery]
                callbacks.logLine("Installing over " + port + ": " + fileName);
                OpenBltFlasher.flashCan(fileName, NativeCanPorts.rawPort(port), cb);
            } else {
                callbacks.logLine("Installing over " + port + ": " + fileName);
                OpenBltFlasher.flashSerial(fileName, port, cb);
            }

            callbacks.logLine("Firmware written to the ECU. Finishing the update...");
            return true;
        } catch (Throwable e) {
            callbacks.logLine("Couldn't write the firmware to the ECU: " + e);
            log.error("flashOpenbltSerial " + e, e);
            return false;
        }
    }

    public static boolean wipeOpenbltSerial(String port, UpdateOperationCallbacks callbacks,
                                            OpenBltWipeArtifact artifact) {
        OpenbltJni.OpenbltCallbacks cb = makeOpenbltCallbacks(callbacks);

        // Once a wipe is confirmed, fail safe: never let a later manual flash restore the suspect tune,
        // even if this erase is interrupted after invalidating the application vector.
        CalibrationsHelper.discardLastEcuCalibrations();
        callbacks.logLine("Your earlier tune won't be restored. After you install firmware, the ECU will use default settings.");
        try {
            OpenBltFlasher.eraseSerial(artifact, port, cb);
            callbacks.logLine("The ECU was erased. Click Install firmware to get it running again.");
            return true;
        } catch (Throwable e) {
            callbacks.logLine("Couldn't erase the ECU: " + e);
            log.error("wipeOpenbltSerial " + e, e);
            return false;
        }
    }

    private static boolean isAutomaticCanPort(String port) {
        return LinkManager.isAutomaticOpenBltCanPort(port);
    }
}
