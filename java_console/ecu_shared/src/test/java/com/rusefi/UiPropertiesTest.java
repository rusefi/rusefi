package com.rusefi;

import com.rusefi.core.net.PropertiesHolder;
import org.junit.jupiter.api.Test;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UiPropertiesTest {
    @Test
    void remoteConnectionVisibilityFollowsSharedProperties() {
        Properties properties = PropertiesHolder.INSTANCE.getProperties();
        String previous = properties.getProperty("show_remote_connection");
        try {
            properties.setProperty("show_remote_connection", "false");
            assertFalse(UiProperties.isRemoteConnectionEnabled());
            properties.setProperty("show_remote_connection", "true");
            assertTrue(UiProperties.isRemoteConnectionEnabled());
        } finally {
            if (previous == null) {
                properties.remove("show_remote_connection");
            } else {
                properties.setProperty("show_remote_connection", previous);
            }
        }
    }

    @Test
    void remoteRelayUrlUsesSharedConfigurationUnlessOverridden() {
        String key = "support_relay_url";
        String override = "rusefi.supportRelayUrl";
        Properties properties = PropertiesHolder.INSTANCE.getProperties();
        String previousUrl = properties.getProperty(key);
        String previousOverride = System.getProperty(override);
        try {
            System.clearProperty(override);
            properties.remove(key);
            assertNull(UiProperties.getRemoteRelayUrl());
            properties.setProperty(key, "  http://localhost:8798  ");
            assertEquals("http://localhost:8798", UiProperties.getRemoteRelayUrl());
            System.setProperty(override, "https://relay.example.test");
            assertEquals("https://relay.example.test", UiProperties.getRemoteRelayUrl());
            System.setProperty(override, "  ");
            assertNull(UiProperties.getRemoteRelayUrl());
        } finally {
            if (previousUrl == null) {
                properties.remove(key);
            } else {
                properties.setProperty(key, previousUrl);
            }
            if (previousOverride == null) {
                System.clearProperty(override);
            } else {
                System.setProperty(override, previousOverride);
            }
        }
    }

    @Test
    void canOpenBltSystemPropertyOverridesTheResource() {
        String previous = System.getProperty(UiProperties.SHOW_CAN_OPENBLT);
        try {
            System.setProperty(UiProperties.SHOW_CAN_OPENBLT, "false");
            assertFalse(UiProperties.isCanOpenBltEnabled());

            System.setProperty(UiProperties.SHOW_CAN_OPENBLT, "true");
            assertTrue(UiProperties.isCanOpenBltEnabled());
        } finally {
            if (previous == null) {
                System.clearProperty(UiProperties.SHOW_CAN_OPENBLT);
            } else {
                System.setProperty(UiProperties.SHOW_CAN_OPENBLT, previous);
            }
        }
    }

    @Test
    void defaultBrandUsesProductCasing() {
        assertEquals("rusEFI tuner", UiProperties.displayName("rusefi"));
    }

    @Test
    void whiteLabelBrandKeepsConfiguredCasing() {
        assertEquals("uaEFI tuner", UiProperties.displayName("uaEFI"));
    }
}
