package com.rusefi.ui;

import com.rusefi.core.preferences.storage.Node;
import org.junit.jupiter.api.Test;

import javax.swing.*;

import static org.junit.jupiter.api.Assertions.*;

/** View > Tuning Gauges (off by default) shows or hides the Tuning tab's row of text gauges, and is remembered. */
class TuningGaugeStripViewTest {
    @Test
    void viewMenuSettingHidesTheGaugeRow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            Node preferences = new Node();
            context.viewSettings.bind(preferences);
            TuningPane tuning = new TuningPane(context, new Node());
            try {
                tuning.getContent();
                JComponent row = tuning.getGaugeStripContentForTests();
                assertNotNull(row);
                assertFalse(context.viewSettings.isShown(ViewSettings.Part.TUNING_GAUGES), "hidden by default");
                assertFalse(row.isVisible());

                context.viewSettings.setShown(ViewSettings.Part.TUNING_GAUGES, true);
                assertTrue(row.isVisible());
                assertTrue(new ViewSettings(preferences).isShown(ViewSettings.Part.TUNING_GAUGES), "remembered");

                context.viewSettings.setShown(ViewSettings.Part.TUNING_GAUGES, false);
                assertFalse(row.isVisible());
                assertTrue(preferences.getConfig().isEmpty(), "the default is not stored");
            } finally {
                tuning.destroy();
            }
        });
    }
}
