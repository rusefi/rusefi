package com.rusefi.core.ui;

import org.junit.jupiter.api.Test;

import javax.swing.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoadingOverlayTest {
    @Test
    void connectionProgressKeepsHandoffCoverVisibleUntilLookupCompletes() throws Exception {
        JRootPane rootPane = new JRootPane();

        SwingUtilities.invokeAndWait(() -> {
            LoadingOverlay.show(rootPane, "Loading console…", null);
            LoadingOverlay.updateProgress(rootPane, "Downloading ECU filesystem image… 75% (75 / 100 bytes)",
                75, 100, true);

            LoadingOverlay.LoadingPanel panel = (LoadingOverlay.LoadingPanel) rootPane.getGlassPane();
            assertTrue(panel.isVisible());
            assertEquals("Downloading ECU filesystem image… 75% (75 / 100 bytes)",
                panel.getLabelForTests().getText());
            assertFalse(panel.getProgressBarForTests().isIndeterminate());
            assertEquals(75, panel.getProgressBarForTests().getValue());

            LoadingOverlay.hide(rootPane);
            assertTrue(panel.isVisible(),
                "console content becoming ready must not hide an in-progress INI lookup");

            LoadingOverlay.completeProgress(rootPane);
            assertFalse(panel.isVisible(),
                "the handoff cover is removed once both the console and INI lookup are ready");
        });
    }
}
