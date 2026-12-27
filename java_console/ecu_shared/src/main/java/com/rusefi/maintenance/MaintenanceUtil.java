package com.rusefi.maintenance;

import com.rusefi.core.OsUtil;

import com.devexperts.logging.Logging;
import com.rusefi.autoupdate.Autoupdate;
import com.rusefi.core.FindFileHelper;
import com.rusefi.core.io.BoardCompatibility;
import com.rusefi.core.io.BundleUtil;
import com.rusefi.core.io.ConnectedEcuTarget;
import com.rusefi.io.UpdateOperationCallbacks;

import javax.swing.*;
import java.io.File;

import static com.devexperts.logging.Logging.getLogging;

public class MaintenanceUtil {
    private static final Logging log = getLogging(MaintenanceUtil.class);

    private static final String WMIC_PCAN_QUERY_COMMAND = "powershell -NoProfile -Command \"Get-CimInstance Win32_PnPEntity -Filter \\\"Caption like '%PCAN-USB%'\\\" | Select-Object Caption, ConfigManagerErrorCode | Format-List\"";

    static boolean detectDevice(UpdateOperationCallbacks callbacks, String queryCommand, String pattern) throws ErrorExecutingCommand {
        if (!OsUtil.isWindows()) {
            return false;
        }
        long now = System.currentTimeMillis();
        StringBuffer output = new StringBuffer();
        StringBuffer error = new StringBuffer();
        ExecHelper.executeCommand(queryCommand, callbacks, output, error, null);
        callbacks.logLine(output.toString());
        callbacks.logLine(error.toString());
        long cost = System.currentTimeMillis() - now;
        String duration = "detectDevice lookup cost " + cost + "ms; ";
        String nicerOutput = output.length() == 0 ? "(empty)" : output.toString();
        log.info(duration + queryCommand + " says " + nicerOutput);
        return containsPattern(output.toString(), pattern);
    }

    static boolean containsPattern(String output, String pattern) {
        if (output.contains(pattern)) {
            return true;
        }

        String normalizedOutput = output.replace(":", "=").replace(" ", "");
        String normalizedPattern = pattern.replace(" ", "");
        return normalizedOutput.contains(normalizedPattern);
    }

    public static boolean detectPcan(UpdateOperationCallbacks wnd) {
        try {
            return detectDevice(wnd, WMIC_PCAN_QUERY_COMMAND, "PCAN");
        } catch (ErrorExecutingCommand e) {
            log.error("detectPcan error: " + e, e);
            return false;
        }
    }

    public static long getBinaryModificationTimestamp() {
        String fileName = FindFileHelper.isObfuscated() ? FindFileHelper.findSrecFile() : FindFileHelper.findFirmwareFile();
        return new File(fileName).lastModified();
    }

    /**
     * A board already sitting in a bootloader (OpenBLT or DFU) has no live signature, so — unlike the
     * reboot path in {@link com.rusefi.io.BootloaderHelper} — nothing has fetched the right firmware yet.
     * On a universal bundle the flashers would otherwise program whatever firmware is on disk (the bundle
     * default), not the board that was just connected. Resolve the target from the persisted
     * last-connected board (it survives the disconnect) and download it first; fail closed rather than
     * flash the wrong firmware onto a different board. [tag:better_ux_for_flashing] / #9714
     *
     * @return true if it is safe to proceed with flashing
     */
    public static boolean ensureFirmwareForConnectedTarget(final UpdateOperationCallbacks callbacks,
                                                           final ConnectedEcuTarget connectedEcuTarget) {
        return ensureFirmwareForConnectedTarget(callbacks, connectedEcuTarget,
            (message, title, messageType) -> callbacks.isInteractive() && confirmOnEdt(message, title, messageType));
    }

    // package-private overload with an injected confirm so the user-decision branches are unit-testable
    // without a blocking JOptionPane — reflection and real dialogs are both prohibited in unit tests.
    static boolean ensureFirmwareForConnectedTarget(final UpdateOperationCallbacks callbacks,
                                                    final ConnectedEcuTarget connectedEcuTarget,
                                                    final UserConfirm confirm) {
        final String bundleTarget = BundleUtil.getBundleTarget();
        final String ecuTarget = connectedEcuTarget.effectiveTarget();
        // A board in a bootloader cannot identify itself. If there is no live signature this session the
        // target is only a guess (persisted last board, or the bundle default) — confirm before flashing
        // so we never program a possibly-swapped board silently. Independent of foreign-vs-matching: even
        // flashing the bundle's own firmware onto an unverified board deserves a check. Live-verified
        // flashes skip this, as does unattended MassUpdater flashing. [tag:better_ux_for_flashing]
        if (!connectedEcuTarget.isLiveTargetKnown() && !connectedEcuTarget.isUnverifiedTargetTrusted()
            && !confirmUnverifiedTarget(ecuTarget, confirm)) {
            callbacks.logLine("Update cancelled: the board was not confirmed as \"" + ecuTarget + "\".");
            return false;
        }

        final boolean foreignBoard = bundleTarget != null && ecuTarget != null
            && !bundleTarget.equalsIgnoreCase(ecuTarget);
        if (!foreignBoard) {
            // Single-board bundle, or the target matches the bundle: the on-disk firmware is already right.
            return true;
        }
        if (!BoardCompatibility.matchesCompatibility(ecuTarget)) {
            callbacks.logLine(String.format(
                "Can't update a \"%s\" board: this rusEFI Tuner is for \"%s\". Download the one for your board.", ecuTarget, bundleTarget));
            return false;
        }
        callbacks.logLine("Downloading firmware for \"" + ecuTarget + "\"...");
        if (!Autoupdate.ensureFirmwareForTarget(ecuTarget,
            percent -> callbacks.updateFirmwareProgress(UpdateOperationCallbacks.FirmwareUpdateStage.DOWNLOAD, percent),
            callbacks::logLine)) {
            callbacks.logLine(String.format(
                "Couldn't download firmware for \"%s\". The update was stopped.",
                ecuTarget));
            return false;
        }
        callbacks.updateFirmwareProgress(UpdateOperationCallbacks.FirmwareUpdateStage.DOWNLOAD, 100);
        return true;
    }

    /**
     * Ask the user to confirm flashing an unverified (persisted-guess) board target. Runs on the EDT and
     * blocks the calling job thread for the answer; fails closed (no flash) if interrupted. [tag:better_ux_for_flashing]
     */
    private static boolean confirmUnverifiedTarget(final String ecuTarget, final UserConfirm confirm) {
        return confirm.confirm(String.format(
            "The tuner can't check which board is connected.\n\n" +
            "It is about to install firmware for: \"%s\".\n" +
            "Continue only if your board is \"%s\". The wrong firmware can stop the ECU from working.\n\n" +
            "Install \"%s\" firmware?", ecuTarget, ecuTarget, ecuTarget),
            "Is this your board?", JOptionPane.WARNING_MESSAGE);
    }

    /**
     * Fail-safe guard against the #1 way to brick an ECU: flashing firmware built for a different,
     * incompatible board. The firmware artifact name encodes its target (e.g. "uaefi_pro"); if that does
     * not match — and is not compatible with — the connected board's target, make the user explicitly
     * confirm. This catches the case where the bundle dir still holds another board's downloaded firmware
     * and {@link FindFileHelper#findSrecFile()} blindly picks it. [tag:better_ux_for_flashing]
     *
     * @return true if it is safe to proceed with flashing {@code firmwareFile}
     */
    public static boolean confirmFirmwareMatchesBoard(final String firmwareFile, final UpdateOperationCallbacks callbacks,
                                                      final ConnectedEcuTarget connectedEcuTarget) {
        return confirmFirmwareMatchesBoard(firmwareFile, callbacks, connectedEcuTarget,
            (message, title, messageType) -> callbacks.isInteractive() && confirmOnEdt(message, title, messageType));
    }

    // package-private overload with an injected confirm, see ensureFirmwareForConnectedTarget above
    static boolean confirmFirmwareMatchesBoard(final String firmwareFile, final UpdateOperationCallbacks callbacks,
                                               final ConnectedEcuTarget connectedEcuTarget,
                                               final UserConfirm confirm) {
        final String fileTarget = FindFileHelper.extractTargetFromFirmwareName(firmwareFile);
        final String boardTarget = connectedEcuTarget.effectiveTarget();
        if (fileTarget == null || boardTarget == null || fileTarget.equalsIgnoreCase(boardTarget)) {
            return true;
        }
        // Boards that can share firmware (compatibility list / _QC_ hack) are fine.
        if (BoardCompatibility.isEcuCompatible(fileTarget, boardTarget)) {
            return true;
        }
        callbacks.logLine(String.format(
            "Wrong firmware: this file is for \"%s\", but the connected board is \"%s\".",
            fileTarget, boardTarget));
        return confirm.confirm(String.format(
            "DANGER: this firmware is for \"%s\", but your board is \"%s\".\n\n" +
            "This is almost certainly the WRONG firmware and will likely stop the ECU from working.\n\n" +
            "Install it anyway?", fileTarget, boardTarget),
            "Wrong firmware for this board", JOptionPane.ERROR_MESSAGE);
    }

    /**
     * The blocking user-confirmation seam behind the flash guards. Production is {@link #confirmOnEdt}
     * (a modal JOptionPane); tests inject a scripted answer.
     */
    interface UserConfirm {
        boolean confirm(String message, String title, int messageType);
    }

    private static boolean confirmOnEdt(final String message, final String title, final int messageType) {
        final boolean[] confirmed = {false};
        final Runnable ask = () -> confirmed[0] = JOptionPane.showConfirmDialog(
            null, message, title, JOptionPane.OK_CANCEL_OPTION, messageType) == JOptionPane.OK_OPTION;
        try {
            if (SwingUtilities.isEventDispatchThread()) {
                ask.run();
            } else {
                SwingUtilities.invokeAndWait(ask);
            }
        } catch (Exception e) {
            log.warn("confirmOnEdt interrupted, treating as cancel: " + e);
            return false;
        }
        return confirmed[0];
    }
}
