package com.rusefi.core.net;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JarFileUtilTest {
    @Test
    void prefixIsTheWhiteLabelOfTheConsoleJar() {
        assertEquals("rusefi", JarFileUtil.getJarFileNamePrefix("rusefi_console.jar"));
        assertEquals("rusefi", JarFileUtil.getJarFileNamePrefix("rusefi_autoupdate.jar"));
        assertThrows(IllegalStateException.class, () -> JarFileUtil.getJarFileNamePrefix("console.jar"));
    }

    /** After an update the console runs from Autoupdate.PENDING_CONSOLE_JAR until it is started again. */
    @Test
    void stagedConsoleJarKeepsThePrefix() {
        assertEquals("rusefi", JarFileUtil.getJarFileNamePrefix("rusefi_console_pending.jar"));
    }
}
