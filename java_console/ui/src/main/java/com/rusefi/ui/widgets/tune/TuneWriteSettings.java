package com.rusefi.ui.widgets.tune;

import com.rusefi.core.preferences.storage.Node;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * [tag:ram_write_mode] Whether tune edits reach ECU RAM on their own (Auto, the default) or wait in the
 * console until Write to ECU / Ctrl+W (Manual). One console preference, switched next to Write on the tune
 * toolbar ({@link TuneWriteSwitch}) and followed by the Tuning toolbar ({@link TuningToolbarWidget}).
 */
public class TuneWriteSettings {
    public static final String NODE = "tune_write";
    static final String MANUAL_KEY = "manual";

    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private Node config;

    public TuneWriteSettings(Node config) {
        this.config = config;
    }

    /** Switches to the console's saved preferences; called once at startup. */
    public void bind(Node config) {
        this.config = config;
        fireChanged();
    }

    public boolean isManual() {
        return config.getBoolProperty(MANUAL_KEY, false);
    }

    public void setManual(boolean manual) {
        if (manual == isManual()) {
            return;
        }
        config.setBoolProperty(MANUAL_KEY, manual);
        fireChanged();
    }

    /** Called on the thread that changed the setting, the EDT for the switch and start-up. */
    public void addListener(Runnable listener) {
        listeners.add(listener);
    }

    private void fireChanged() {
        listeners.forEach(Runnable::run);
    }
}
