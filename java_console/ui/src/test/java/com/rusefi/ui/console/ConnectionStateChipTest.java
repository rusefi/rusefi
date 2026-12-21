package com.rusefi.ui.console;

import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

/** The connection state shows once: in the top-right chip, or in the title bar when that chip is hidden. */
class ConnectionStateChipTest {
    @Test
    void theTitleBarLeavesTheStateToTheConnectionChip() {
        assertEquals(Collections.emptyList(), MainFrame.connectionStateChip("OFFLINE", true));
        assertEquals(Collections.emptyList(), MainFrame.connectionStateChip("DISCONNECTED", true));
        assertEquals(Collections.emptyList(), MainFrame.connectionStateChip("DFU BOOTLOADER", true));
    }

    @Test
    void theTitleBarShowsTheStateWhileTheConnectionChipIsHidden() {
        // the wizard and rollback screens hide the tab row, and the connection chip with it
        assertEquals(Collections.singletonList("OFFLINE"), MainFrame.connectionStateChip("OFFLINE", false));
        assertEquals(Collections.singletonList("DISCONNECTED"), MainFrame.connectionStateChip("DISCONNECTED", false));
    }
}
