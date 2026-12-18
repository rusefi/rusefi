package com.rusefi.ui.widgets.tune;

import com.rusefi.core.preferences.storage.Node;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** [tag:tune_autosave] */
class TuneAutosaveSettingsTest {
    @Test
    void offByDefaultAndRemembered() {
        Node config = new Node();
        TuneAutosaveSettings settings = new TuneAutosaveSettings(new Node());
        AtomicInteger changes = new AtomicInteger();
        settings.addListener(changes::incrementAndGet);
        assertFalse(settings.isOfflineFile(), "only Save writes the file unless the user opts in");

        settings.bind(config);
        assertEquals(1, changes.get(), "binding tells the menu to follow the saved value");
        settings.setOfflineFile(true);
        assertTrue(settings.isOfflineFile());
        assertTrue(config.getBoolProperty(TuneAutosaveSettings.OFFLINE_FILE_KEY, false), "kept in the preferences");
        settings.setOfflineFile(true);
        assertEquals(2, changes.get(), "no change, no event");
    }
}
