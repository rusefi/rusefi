package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.autotune.ApplySequence;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.ui.UIContext;

import com.rusefi.autotune.LiveTrims;
import com.rusefi.autotune.LtftTrims;
import java.util.function.BooleanSupplier;
import com.rusefi.autotune.KeepArmed;
import com.rusefi.binaryprotocol.IoHelper;
import com.rusefi.io.serial.SerialIoStream;

import javax.swing.SwingUtilities;
import java.util.Arrays;
import java.util.function.Consumer;

/**
 * Adapts the reviewed ECU connection to the Autotune write sequences. Routes VE edits through Tuning so uploads
 * and undo history stay consistent with the working tune.
 */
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

    private boolean automatic;
    private volatile boolean allowClear;

    static int readSize(IniFileModel ini, int size) {
        try {
            int piece = ini.getBlockingFactor();
            return piece > 0 ? piece : size;
        } catch (IllegalStateException missing) {
            // Older INIs omit blockingFactor. BinaryProtocol still chunks the request.
            return size;
        }
    }

    void enableClear() {
        allowClear = automatic && trims != null && trims.supportsClear();
    }

    private boolean clearAllowed() {
        return allowClear && active && connection() != null && !manualWrite() && !context.isRemoteOperator()
            && !context.getLinkManager().isRemoteSupportOperator() && context.getLinkManager().canEditRemoteTune()
            && context.isTuneTakenIn() && !context.isTuneReviewInProgress() && !context.isTuneBurnRunning();
    }

    @Override
    public LtftTrims.Load trimLoad(double[][][] read) {
        return automatic ? clearAllowed() ? trims.load(read) : LtftTrims.Load.PENDING : ApplySequence.Ecu.super.trimLoad(read);
    }

    @Override
    public LtftTrims.ZeroCell zeroCell(int bank, int row, int col) {
        return clearAllowed() ? trims.zeroCell(bank, row, col) : null;
    }

    @Override
    public void zeroTrimCell(LtftTrims.ZeroCell cell, BooleanSupplier wanted, Consumer<Boolean> result) {
        ConfigurationImage image = working();
        if (!clearAllowed() || cell == null || image == null) {
            result.accept(false);
            return;
        }
        byte[] reviewed = image.getContent().clone();
        context.getLinkManager().submit(() -> {
            Boolean answer;
            try {
                ConfigurationImage current = working();
                ConfigurationImage ram = link.getControllerConfiguration();
                if (!clearAllowed() || !wanted.getAsBoolean() || current == null || ram == null
                        || !Arrays.equals(reviewed, current.getContent()) || !Arrays.equals(reviewed, ram.getContent())) {
                    answer = null;
                } else {
                    byte[] bytes = cell.bytes();
                    byte[] packet = com.rusefi.io.commands.WriteCommand.getWritePacket(link, bytes, 0,
                        cell.offset(), bytes.length, cell.page());
                    byte[] response = link.executeCommand(com.rusefi.config.generated.Integration.TS_CHUNK_WRITE_COMMAND,
                        packet, "clear trim");
                    answer = response != null && response.length == 1 && IoHelper.checkResponseCode(response);
                }
            } catch (RuntimeException failure) {
                answer = false;
            }
            Boolean sent = answer;
            SwingUtilities.invokeLater(() -> result.accept(sent));
        });
    }

    @Override
    public void readTrims(Consumer<double[][][]> result, BooleanSupplier giveWay) {
        if (!clearAllowed()) {
            result.accept(null);
            return;
        }
        LiveTrims.Request request = trims.page();
        int piece = readSize(ini, request.size);
        context.getLinkManager().submit(() -> {
            double[][][] data;
            try {
                byte[] bytes = LtftTrims.readGivingWay((offset, size) -> link.readFromPage(request.page, offset, size),
                    request.offset, request.size, piece, () -> !clearAllowed() || giveWay.getAsBoolean());
                data = bytes == LtftTrims.GAVE_WAY_BYTES ? GAVE_WAY : trims.parse(bytes);
            } catch (RuntimeException failure) {
                data = null;
            }
            double[][][] answer = data;
            SwingUtilities.invokeLater(() -> result.accept(clearAllowed() ? answer : null));
        });
    }

    void enableAutomaticVe() {
        automatic = true;
    }

    private static KeepArmed.Answer answer(byte[] packet) {
        return IoHelper.checkResponseCode(packet) ? KeepArmed.Answer.TAKEN : KeepArmed.Answer.REFUSED;
    }

    @Override
    public void keepArmed(int offset, byte[] bytes, java.util.function.BooleanSupplier stillWanted,
                          Consumer<KeepArmed.Answer> result) {
        BinaryProtocol bp = connection();
        if (!automatic || !active || bp == null || context.getLinkManager().isRemoteSupportOperator()) {
            result.accept(null);
            return;
        }
        byte[] sent = bytes.clone();
        context.getLinkManager().submit(() -> {
            // On the link's thread, which alone changes the console's copy of the RAM: the bytes sent are the ones
            // it holds now.
            ConfigurationImage ram = bp.getControllerConfiguration();
            if (!active || connection() != bp || manualWrite() || !stillWanted.getAsBoolean()
                    || context.getLinkManager().isRemoteSupportOperator() || !context.getLinkManager().canEditRemoteTune()
                    || !context.isRemoteTuningAllowed() || context.isTuneBurnRunning() || context.isTuneReviewInProgress()
                    || ram == null || ram.getSize() < offset + sent.length
                    || !Arrays.equals(ram.getRange(offset, sent.length), sent)) {
                SwingUtilities.invokeLater(() -> result.accept(null));
                return;
            }
            KeepArmed.Answer answer;
            try {
                byte[] packet = com.rusefi.io.commands.WriteCommand.getWritePacket(bp, sent, 0, offset,
                    sent.length, 0);
                byte[] response = bp.executeCommand(com.rusefi.config.generated.Integration.TS_CHUNK_WRITE_COMMAND,
                    packet, "keep tuning detector armed", KeepArmed.ANSWER_MILLIS);
                // An answer of other than one byte is a stale one to something else: the write's own is still due.
                answer = response == null || response.length != 1
                    ? inStep(bp, offset, sent.length, System.currentTimeMillis()) : answer(response);
            } catch (RuntimeException e) {
                answer = KeepArmed.Answer.UNANSWERED;
            }
            KeepArmed.Answer said = answer;
            SwingUtilities.invokeLater(() -> result.accept(said));
        });
    }

    /**
     * [tag:ve_keep_armed_in_step] After a keep-armed write got no answer in {@link KeepArmed#ANSWER_MILLIS}, on
     * the link's thread before anything else may use the link: a request that sends nothing else would read the
     * write's late answer as its own (the link drops pending bytes only before it sends). This sends one page
     * read of the keep-armed cell itself, whose answer is longer than any chunk write's, and reads answers until
     * its own came or {@link KeepArmed#IN_STEP_MILLIS} are up. The ECU answers in order: a one-byte answer before
     * it is the write's late one, and once the read's own answer is in nothing older is still on its way. The page
     * read is read-only and changes nothing in the ECU (the CRC check would run the firmware's configuration
     * wizard). Time up without the read's answer: the link is stalled, as for any request of the console after its
     * time; a one-byte answer read meanwhile stands, else the try counts as not taken. A closed stream ends the wait
     * at once, and a send or read that fails closes the stream, as the console does for its own requests
     * ({@code BinaryProtocol.doExecute}): a link whose send failed is not in step, and a closed one reconnects.
     * @param from when the answer time ran out, or a stale answer came: the time to put the link in step counts
     *             from then
     * @return what the ECU said to the keep-armed write
     */
    private KeepArmed.Answer inStep(BinaryProtocol bp, int offset, int size, long from) {
        char read = com.rusefi.config.generated.Integration.TS_READ_COMMAND;
        com.rusefi.io.IoStream stream = bp.getStream();
        byte[] request = BinaryProtocol.getFullRequest((byte) read, bp.smartPacketPrefix(0, offset, size));
        KeepArmed.Answer late = KeepArmed.Answer.UNANSWERED;
        try (com.rusefi.io.OwnerMutationGate.Permit ignored =
                 context.getLinkManager().enterBinaryCommandForDispatch(null, read)) {
            if (stream.isClosed()) {
                return late;
            }
            stream.sendPacket(request);
            while (System.currentTimeMillis() - from < KeepArmed.IN_STEP_MILLIS) {
                byte[] packet;
                synchronized (stream.getIoLock()) {
                    packet = stream.getDataBuffer().getPacket(KeepArmed.IN_STEP_MILLIS,
                        "keep tuning detector armed: in step", from);
                }
                if (packet == null) {
                    if (stream.isClosed()) {
                        return late;
                    }
                    continue;
                }
                if (packet.length == size + 1) {
                    // The read's own answer: the link is in step.
                    return late;
                }
                if (packet.length == 1 && late == KeepArmed.Answer.UNANSWERED) {
                    // The ECU answers in order: the first one-byte answer is the write's, a later one the read's.
                    late = answer(packet);
                }
            }
        } catch (java.io.IOException e) {
            stream.close();
            return KeepArmed.Answer.UNANSWERED;
        } catch (RuntimeException e) {
            return KeepArmed.Answer.UNANSWERED;
        }
        // A one-byte answer read meanwhile was the ECU's word to the write.
        return late;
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
        if (automatic) {
            return active && connection() != null && !manualWrite() && context.isTuneTakenIn()
                && !context.isTuneBurnRunning() && !context.isTuneReviewInProgress()
                && context.isRemoteTuningAllowed() && context.getLinkManager().canEditRemoteTune()
                && context.applyTuneEdit(edit, group);
        }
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
        return !automatic && active && connection() != null && context.isTuneTakenIn() && !context.isTuneBurnRunning() && engineStopped() && !manualWrite()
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
        if (automatic ? !clearAllowed() : !permitted()) {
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
