package com.rusefi.ui;

import com.rusefi.core.io.ConnectedEcuTarget;
import com.rusefi.core.net.PropertiesHolder;
import org.junit.jupiter.api.Test;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertFalse;

class UIContextSupportRelayTest {
    @Test
    void sharedSupportRelayUrlDisablesCompositePolling() {
        Properties shared = PropertiesHolder.INSTANCE.getProperties();
        String previousUrl = shared.getProperty("support_relay_url");
        String previousOverride = System.getProperty("rusefi.supportRelayUrl");
        try {
            System.clearProperty("rusefi.supportRelayUrl");
            shared.setProperty("support_relay_url", "http://localhost:8798");
            UIContext context = new UIContext(new ConnectedEcuTarget());
            assertFalse(context.getLinkManager().getCompositeLogicEnabled());
            assertFalse(context.getLinkManager().canBatchRemoteOutputText(),
                "text batching must fail closed without an attached, negotiated operator session");
        } finally {
            if (previousUrl == null) {
                shared.remove("support_relay_url");
            } else {
                shared.setProperty("support_relay_url", previousUrl);
            }
            if (previousOverride == null) {
                System.clearProperty("rusefi.supportRelayUrl");
            } else {
                System.setProperty("rusefi.supportRelayUrl", previousOverride);
            }
        }
    }
}
