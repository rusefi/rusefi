package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.autotune.ApplySequence;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.ui.UIContext;

import com.rusefi.autotune.LiveTrims;
import com.rusefi.binaryprotocol.IoHelper;
import com.rusefi.io.serial.SerialIoStream;

import javax.swing.SwingUtilities;
import java.util.Arrays;
import java.util.function.Consumer;

/** Bound to the reviewed connection. All edits use Tuning's undo and upload machinery. */
final class VeLiveEcu implements ApplySequence.Ecu {
    private final UIContext context;
    private final BinaryProtocol link;
    private final IniFileModel ini;

    private final LiveTrims trims;
    private final VeEngineWatch watch;
    private volatile boolean active = true;

    VeLiveEcu(UIContext context, BinaryProtocol link, LiveTrims trims, VeEngineWatch watch) {
        this.trims = trims;
        this.watch = watch;
        this.context = context;
        this.link = link;
        ini = context.iniFileState.getIniFileModel();
    }

    @Override
    public BinaryProtocol connection() {
        return !context.isOfflineMode() && context.getBinaryProtocol() == link && !link.isClosed()
            && context.iniFileState.getIniFileModel() == ini ? link : null;
    }

    @Override
    public ConfigurationImage working() {
        return context.getCurrentConfigurationImage();
    }

    @Override
    public ConfigurationImage ram() {
        return connection() == null ? null : link.getControllerConfiguration();
    }

    @Override
    public boolean manualWrite() {
        return context.tuneWriteSettings.isManual();
    }

    @Override
    public boolean edit(Consumer<ConfigurationImage> edit) {
        return connection() != null && context.applyTuneEdit(edit);
    }

    @Override
    public boolean edit(Consumer<ConfigurationImage> edit, Object group) {
        return permitted() && context.applyTuneEdit(edit, group);
    }

    static String identity(BinaryProtocol link) {
        return link.getStream() instanceof SerialIoStream ? ((SerialIoStream) link.getStream()).getUsbSerialNumber() : null;
    }

    private byte[] resetCommand() {
        String text = ini.getControllerCommands().get("cmd_ltft_reset");
        return text == null ? new byte[0] : CalibrationDialogWidget.decodeIniCommandBytes(text);
    }

    String moveProblem() {
        if (context.isRemoteOperator() || context.getLinkManager().isRemoteSupportOperator()
                || identity(link) == null || identity(link).trim().isEmpty()) {
            return "Moving trims requires a local ECU with a USB serial number for recovery.";
        }
        if (manualWrite() || !engineStopped()) {
            return "Stop the engine and enable automatic RAM uploads before moving trims.";
        }
        try {
            if (resetCommand().length > 0) {
                return null;
            }
        } catch (IllegalArgumentException malformed) {
            return "Invalid LTFT reset command in the INI.";
        }
        return "The INI has no LTFT reset command.";
    }

    private boolean permitted() {
        return active && connection() != null && context.isTuneTakenIn() && !context.isTuneBurnRunning() && engineStopped() && !manualWrite()
            && !context.isTuneReviewInProgress() && !context.isRemoteOperator()
            && context.getLinkManager().canEditRemoteTune();
    }

    void watchEngine() {
        watch.start();
    }

    void close() {
        active = false;
        watch.stop();
    }

    @Override
    public boolean engineStopped() {
        return watch.stopped();
    }

    @Override
    public void readTrims(Consumer<double[][][]> result) {
        if (!permitted() || trims == null) {
            result.accept(null);
            return;
        }
        LiveTrims.Request request = trims.page();
        context.getLinkManager().submit(() -> {
            double[][][] data = null;
            try {
                if (permitted()) {
                    data = trims.parse(link.readFromPage(request.page, request.offset, request.size));
                }
            } catch (RuntimeException ignored) {
                // A failed read stops the sequence.
            }
            double[][][] answer = data;
            SwingUtilities.invokeLater(() -> result.accept(permitted() ? answer : null));
        });
    }

    @Override
    public void resetTrims(Consumer<Boolean> result) {
        byte[] command = resetCommand();
        ConfigurationImage target = working();
        ConfigurationImage expected = target == null ? null : target.clone();
        if (!permitted() || expected == null || command.length == 0) {
            result.accept(false);
            return;
        }
        context.getLinkManager().submit(() -> {
            boolean ok;
            try {
                ConfigurationImage current = ram();
                ok = permitted() && current != null && Arrays.equals(expected.getContent(), current.getContent())
                    && IoHelper.checkResponseCode(link.executeCommand((char) (command[0] & 0xff),
                    Arrays.copyOfRange(command, 1, command.length), "cmd_ltft_reset"));
            } catch (RuntimeException failed) {
                ok = false;
            }
            boolean answer = ok;
            SwingUtilities.invokeLater(() -> result.accept(answer && permitted()));
        });
    }

    @Override
    public void saveTrims(Consumer<Boolean> result) {
        if (!permitted()) {
            result.accept(false);
            return;
        }
        save(context, link, result);
    }

    static void save(UIContext context, BinaryProtocol link, Consumer<Boolean> result) {
        if (context.getBinaryProtocol() != link || link.isClosed() || context.isOfflineMode()
                || context.isRemoteOperator() || !context.getLinkManager().canEditRemoteTune()
                || !context.getCommandQueue().write("ltftwrite", 3000, () -> SwingUtilities.invokeLater(
                    () -> result.accept(context.getBinaryProtocol() == link && !link.isClosed())))) {
            result.accept(false);
        }
    }
}
