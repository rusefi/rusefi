package com.rusefi;

import com.rusefi.ui.plugins.ConsoleStartupHook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class ConsoleStartupHookTest {
    private static int calls;

    @TempDir
    Path pluginDirectory;

    @BeforeEach
    void setUp() {
        calls = 0;
    }

    @Test
    void noHooks() throws Exception {
        run("");
        assertEquals(0, calls);
    }

    @Test
    void failingHookDoesNotPreventLaterHook() throws Exception {
        run(FailingHook.class.getName() + "\n" + CountingHook.class.getName());
        assertEquals(1, calls);
    }

    @Test
    void missingHookClassDoesNotPreventStartup() throws Exception {
        run("com.example.MissingHook");
        assertEquals(0, calls);
    }

    private void run(String hooks) throws Exception {
        Path service = pluginDirectory.resolve("META-INF/services/" + ConsoleStartupHook.class.getName());
        Files.createDirectories(service.getParent());
        Files.write(service, hooks.getBytes(StandardCharsets.UTF_8));
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        try (URLClassLoader loader = new URLClassLoader(new URL[]{pluginDirectory.toUri().toURL()},
            ConsoleStartupHookTest.class.getClassLoader())) {
            Thread.currentThread().setContextClassLoader(loader);
            ConsoleStartupHook.runAll();
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
        }
    }

    public static class CountingHook implements ConsoleStartupHook {
        @Override
        public void onConsoleStartup() {
            calls++;
        }
    }

    public static class FailingHook implements ConsoleStartupHook {
        @Override
        public void onConsoleStartup() throws Exception {
            throw new Exception("test");
        }
    }
}
