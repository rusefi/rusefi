package com.rusefi.ui.widgets.tune;

import com.rusefi.core.preferences.storage.Node;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * [tag:exit_confirm] Whether closing the console asks "Close rusEFI Tuner?" when nothing would be lost. On by default;
 * the confirmation's "Don't ask again" turns it off and File › Ask Before Closing switches it either way. The prompt
 * for changes not burned or saved always shows.
 */
public class ExitConfirmSettings {
    public static final String NODE = "exit_confirm";
    static final String ASK_KEY = "ask";

    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private Node config;

    public ExitConfirmSettings(Node config) {
        this.config = config;
    }

    /** Switches to the console's saved preferences; called once at startup. */
    public void bind(Node config) {
        this.config = config;
        fireChanged();
    }

    public boolean isAsk() {
        return config.getBoolProperty(ASK_KEY, true);
    }

    public void setAsk(boolean ask) {
        if (ask == isAsk()) {
            return;
        }
        config.setBoolProperty(ASK_KEY, ask);
        fireChanged();
    }

    /** Called on the thread that changed the setting, the EDT for the menu and the confirmation. */
    public void addListener(Runnable listener) {
        listeners.add(listener);
    }

    private void fireChanged() {
        listeners.forEach(Runnable::run);
    }
}
