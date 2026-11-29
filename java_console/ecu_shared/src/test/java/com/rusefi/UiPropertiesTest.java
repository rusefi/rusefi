package com.rusefi;

import org.junit.jupiter.api.Test;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UiPropertiesTest {
    @Test
    void remoteConnectionIsHiddenByDefaultAndCanBeEnabledInSharedProperties() {
        Properties properties = com.rusefi.core.net.PropertiesHolder.INSTANCE.getProperties();
        assertFalse(UiProperties.isRemoteConnectionEnabled());
        String previous = properties.getProperty("show_remote_connection");
        try {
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
