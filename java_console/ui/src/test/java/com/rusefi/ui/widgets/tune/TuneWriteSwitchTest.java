package com.rusefi.ui.widgets.tune;

import com.rusefi.core.preferences.storage.Node;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;

import static org.junit.jupiter.api.Assertions.*;

/** [tag:ram_write_mode] The tune toolbar's ECU RAM write switch and its saved setting. */
class TuneWriteSwitchTest {

    @Test
    void autoUntilTheUserPicksManualAndTheChoiceIsKept() {
        Node saved = new Node();
        TuneWriteSettings settings = new TuneWriteSettings(new Node());
        settings.bind(saved);
        assertFalse(settings.isManual());
        settings.setManual(true);
        assertTrue(new TuneWriteSettings(saved).isManual());
    }

    @Test
    void listenersHearOnlyRealChanges() {
        TuneWriteSettings settings = new TuneWriteSettings(new Node());
        int[] calls = {0};
        settings.addListener(() -> calls[0]++);
        settings.setManual(false);
        assertEquals(0, calls[0]);
        settings.setManual(true);
        assertEquals(1, calls[0]);
    }

    @Test
    void switchFollowsAndSetsTheSetting() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TuneWriteSettings settings = new TuneWriteSettings(new Node());
            JComponent control = TuneWriteSwitch.create(settings);
            JToggleButton auto = segment(control, TuneWriteSwitch.AUTO);
            JToggleButton manual = segment(control, TuneWriteSwitch.MANUAL);
            assertTrue(auto.isSelected());

            manual.doClick();
            assertTrue(settings.isManual());

            settings.setManual(false);
            assertTrue(auto.isSelected());
            assertFalse(manual.isSelected());

            // the saved choice arrives after the toolbar is built
            Node saved = new Node();
            saved.setBoolProperty(TuneWriteSettings.MANUAL_KEY, true);
            settings.bind(saved);
            assertTrue(manual.isSelected());
        });
    }

    private static JToggleButton segment(Container container, String text) {
        for (Component component : container.getComponents()) {
            if (component instanceof JToggleButton && text.equals(((JToggleButton) component).getText())) {
                return (JToggleButton) component;
            }
            if (component instanceof Container) {
                JToggleButton found = segment((Container) component, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
