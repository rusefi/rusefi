package com.rusefi.ui.widgets.tune;

import com.rusefi.core.preferences.storage.Node;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** [tag:exit_confirm] */
class ExitConfirmSettingsTest {
    @Test
    void asksByDefaultAndRemembersDontAskAgain() {
        Node config = new Node();
        ExitConfirmSettings settings = new ExitConfirmSettings(new Node());
        AtomicInteger changes = new AtomicInteger();
        settings.addListener(changes::incrementAndGet);
        assertTrue(settings.isAsk(), "everyone sees the confirmation at first");

        settings.bind(config);
        assertEquals(1, changes.get(), "binding tells the menu to follow the saved value");
        settings.setAsk(false);
        assertFalse(settings.isAsk());
        assertFalse(config.getBoolProperty(ExitConfirmSettings.ASK_KEY, true), "kept in the preferences");
        settings.setAsk(false);
        assertEquals(2, changes.get(), "no change, no event");
    }
}
