package com.rusefi.ui;

import com.rusefi.core.preferences.storage.Node;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Which parts of the main window the user shows, from the View menu or a part's hover close button.
 * Every part is shown by default; only parts the user hid are stored. The indicator strip keeps its own flag in
 * {@link com.rusefi.ui.widgets.tune.IndicatorStripSettings} next to its other settings.
 */
public class ViewSettings {
    public static final String NODE = "view";

    public enum Part {
        /** The row of text gauges at the top of the Tuning tab. */
        TUNING_GAUGES("tuning_gauges");

        private final String key;

        Part(String key) {
            this.key = key;
        }
    }

    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private Node config;

    public ViewSettings(Node config) {
        this.config = config;
    }

    /** Switches to the console's saved preferences; called once at startup. */
    public void bind(Node config) {
        this.config = config;
        fireChanged();
    }

    public boolean isShown(Part part) {
        return config.getBoolProperty(part.key, true);
    }

    public void setShown(Part part, boolean shown) {
        if (shown == isShown(part)) {
            return;
        }
        if (shown) {
            config.getConfig().remove(part.key);
        } else {
            config.setBoolProperty(part.key, false);
        }
        fireChanged();
    }

    public void addListener(Runnable listener) {
        listeners.add(listener);
    }

    public void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    private void fireChanged() {
        for (Runnable listener : listeners) {
            listener.run();
        }
    }
}
