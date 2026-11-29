package com.rusefi.ui;

import com.rusefi.core.io.ConnectedEcuTarget;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;

class UIContextSupportRelayTest {
    @Test
    void supportModeDoesNotEnableCompositePolling() {
        String previous = System.getProperty("rusefi.supportRelayUrl");
        try {
            System.setProperty("rusefi.supportRelayUrl", "http://localhost:8798");
            // Same startup as the passing bad-behavior characterization.
            assertFalse(new UIContext(new ConnectedEcuTarget())
                .getLinkManager().getCompositeLogicEnabled());
        } finally {
            if (previous == null) {
                System.clearProperty("rusefi.supportRelayUrl");
            } else {
                System.setProperty("rusefi.supportRelayUrl", previous);
            }
        }
    }
}
