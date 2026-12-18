package com.rusefi.ui.widgets.tune;

import com.rusefi.core.preferences.storage.Node;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * [tag:tune_autosave] Whether an autosave also writes an offline tune back to the .msq file it was opened from. Off by
 * default: then only Save writes the file, and the autosave goes to Restore Points alone. One console preference,
 * switched in the File menu.
 */
public class TuneAutosaveSettings {
    public static final String NODE = "tune_autosave";
    static final String OFFLINE_FILE_KEY = "offline_file";

    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private Node config;

    public TuneAutosaveSettings(Node config) {
        this.config = config;
    }

    /** Switches to the console's saved preferences; called once at startup. */
    public void bind(Node config) {
        this.config = config;
        fireChanged();
    }

    public boolean isOfflineFile() {
        return config.getBoolProperty(OFFLINE_FILE_KEY, false);
    }

    public void setOfflineFile(boolean offlineFile) {
        if (offlineFile == isOfflineFile()) {
            return;
        }
        config.setBoolProperty(OFFLINE_FILE_KEY, offlineFile);
        fireChanged();
    }

    /** Called on the thread that changed the setting, the EDT for the menu and start-up. */
    public void addListener(Runnable listener) {
        listeners.add(listener);
    }

    private void fireChanged() {
        listeners.forEach(Runnable::run);
    }
}
