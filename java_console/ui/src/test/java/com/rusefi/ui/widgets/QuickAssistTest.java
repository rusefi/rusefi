package com.rusefi.ui.widgets;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;

class QuickAssistTest {
    @Test
    void prefersTheRegisteredUri() {
        assertEquals(QuickAssist.Launch.URI, QuickAssist.chooseLaunch(true, true));
        assertEquals(QuickAssist.Launch.URI, QuickAssist.chooseLaunch(true, false));
    }

    @Test
    void fallsBackToTheSystem32Exe() {
        assertEquals(QuickAssist.Launch.LEGACY_EXE, QuickAssist.chooseLaunch(false, true));
    }

    @Test
    void reportsNotInstalledWhenNeitherIsPresent() {
        assertEquals(QuickAssist.Launch.NOT_INSTALLED, QuickAssist.chooseLaunch(false, false));
    }

    @Test
    void startPassesAnEmptyWindowTitleBeforeTheUri() {
        assertEquals(Arrays.asList("cmd", "/c", "start", "", "ms-quick-assist:"),
            QuickAssist.startCommand(QuickAssist.URI));
    }
}
