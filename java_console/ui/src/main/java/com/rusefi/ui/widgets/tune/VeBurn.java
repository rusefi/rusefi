package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.rusefi.autotune.ApplySequence;
import com.rusefi.autotune.TrimRecovery;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.ui.UIContext;

import javax.swing.*;
import java.io.IOException;
import java.util.Arrays;
import java.util.function.Consumer;

/** Live Stop and explicit Burn share the same checks. Only the toolbar's acknowledged main page can settle a move. */
final class VeBurn {
    final JButton button = new JButton("Burn to ECU");
    private final UIContext context;
    private final Consumer<String> message;
    private BinaryProtocol link;
    private ApplySequence applied;
    private ConfigurationImage liveImage;

    void trackLive(ConfigurationImage image) {
        liveImage = image == null ? null : image.clone();
        button.setEnabled(false);
    }

    boolean liveDue() {
        return liveImage != null;
    }

    private boolean matchesLive(ConfigurationImage image) {
        return liveImage != null && image != null && Arrays.equals(image.getContent(), liveImage.getContent());
    }
    private TrimRecovery recovery;
    private int generation;
    private boolean saving;

    VeBurn(UIContext context, Consumer<String> message) {
        this.context = context;
        this.message = message;
        button.setEnabled(false);
        context.addTuneBurnTakenListener(this::burned);
        button.addActionListener(e -> {
            BinaryProtocol before = link;
            int reviewedGeneration = generation;
            ConfigurationImage image = context.getCurrentConfigurationImage();
            if (image == null) {
                return;
            }
            ConfigurationImage reviewed = image.clone();
            if (JOptionPane.showConfirmDialog(button,
                    "Burn the current working tune to ECU flash, including other pending Tuning changes?",
                    "Keep changes after power off", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE)
                    == JOptionPane.OK_OPTION && reviewedGeneration == generation) {
                confirm(before, reviewed);
            }
        });
    }

    void bind(BinaryProtocol protocol, ApplySequence sequence, TrimRecovery record) {
        if (protocol != link) {
            generation++;
            saving = false;
            trackLive(null);
            link = protocol;
        }
        applied = sequence;
        recovery = record;
    }

    boolean busy() {
        return saving || context.isTuneBurnRunning();
    }

    private boolean connected() {
        return link != null && context.getBinaryProtocol() == link && !link.isClosed() && !context.isOfflineMode();
    }

    private boolean ready() {
        if (!connected() || busy()) {
            return false;
        }
        ConfigurationImage working = context.getCurrentConfigurationImage();
        ConfigurationImage ram = link.getControllerConfiguration();
        boolean liveReady = matchesLive(working) && matchesLive(ram);
        return (liveReady || applied != null && applied.appliedToRam() && applied.wrote(working) && applied.wrote(ram))
            && context.isTuneTakenIn() && !context.isTuneReviewInProgress()
            && context.isRemoteTuningAllowed() && context.getLinkManager().canEditRemoteTune();
    }

    void update(boolean allowed) {
        button.setEnabled(allowed && ready());
    }

    void confirm(BinaryProtocol before, ConfigurationImage reviewed) {
        if (!button.isEnabled()) {
            message.accept("The tune or connection changed. Review it before burning.");
            return;
        }
        submit(before, reviewed);
    }

    void burnOnStop(BinaryProtocol before, ConfigurationImage reviewed) {
        if (matchesLive(reviewed)) {
            submit(before, reviewed);
        }
    }

    private void submit(BinaryProtocol before, ConfigurationImage reviewed) {
        ConfigurationImage working = context.getCurrentConfigurationImage();
        ConfigurationImage ram = connected() ? link.getControllerConfiguration() : null;
        if (before != link || reviewed == null || working == null || ram == null || !ready()
                || !Arrays.equals(reviewed.getContent(), working.getContent())
                || !Arrays.equals(reviewed.getContent(), ram.getContent())) {
            message.accept("The tune or connection changed. Review it before burning.");
            return;
        }
        button.setEnabled(false);
        message.accept("Waiting for the ECU to acknowledge Burn.");
        context.burnTune(message);
    }

    private void burned(ConfigurationImage image) {
        if (!connected() || image == null || applied != null && applied.busy()) {
            return;
        }
        if (matchesLive(image)) {
            trackLive(null);
            message.accept("The ECU acknowledged the live VE burn.");
        }
        if (applied != null && applied.wrote(image)) {
            applied.burned(image);
            message.accept("The ECU acknowledged the VE burn.");
        }
        if (recovery == null || saving) {
            return;
        }
        try {
            if (!recovery.burned(image, link)) {
                return;
            }
        } catch (IOException failure) {
            message.accept("VE burned. Failed to record trim state. " + failure.getMessage());
            return;
        }
        int id = ++generation;
        saving = true;
        TrimRecovery owner = recovery;
        message.accept("VE burned. Waiting for trim save confirmation.");
        Timer timeout = new Timer(10000, e -> saved(id, owner, false));
        timeout.setRepeats(false);
        timeout.start();
        VeLiveEcu.save(context, link, ok -> {
            timeout.stop();
            saved(id, owner, ok);
        });
    }

    private void saved(int id, TrimRecovery owner, boolean ok) {
        if (id != generation || !saving) {
            return;
        }
        saving = false;
        if (!ok || owner != recovery || !connected()) {
            message.accept("VE burned. Trim save unconfirmed. Verify LTFT before switching off.");
            return;
        }
        try {
            owner.saved(link);
            message.accept("VE burned. The ECU accepted the trim save command.");
        } catch (IOException failure) {
            message.accept("Could not update the recovery record. " + failure.getMessage());
        }
    }
}
