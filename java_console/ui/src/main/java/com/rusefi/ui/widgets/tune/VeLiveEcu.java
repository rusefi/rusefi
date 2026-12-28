package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.rusefi.autotune.ApplySequence;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.ui.UIContext;

import java.util.function.Consumer;

/** Bound to the reviewed connection. All edits use Tuning's undo and upload machinery. */
final class VeLiveEcu implements ApplySequence.Ecu {
    private final UIContext context;
    private final BinaryProtocol link;

    VeLiveEcu(UIContext context, BinaryProtocol link) {
        this.context = context;
        this.link = link;
    }

    @Override
    public BinaryProtocol connection() {
        return !context.isOfflineMode() && context.getBinaryProtocol() == link && !link.isClosed() ? link : null;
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
    public boolean engineStopped() {
        return false;
    }

    @Override
    public void readTrims(Consumer<double[][][]> result) {
        result.accept(null);
    }

    @Override
    public void resetTrims(Consumer<Boolean> result) {
        result.accept(false);
    }

    @Override
    public void saveTrims(Consumer<Boolean> result) {
        result.accept(false);
    }
}
