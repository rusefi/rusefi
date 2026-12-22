package com.rusefi.ui.plugins;

import com.devexperts.logging.Logging;

import java.util.Iterator;
import java.util.ServiceLoader;

/**
 * Optional custom-board code which runs once per console start, before the UI opens.
 * Command line tools do not run it. Runs on the main thread, so keep it short.
 * Register public implementations with a public no-argument constructor in
 * {@code META-INF/services/com.rusefi.ui.plugins.ConsoleStartupHook}.
 */
public interface ConsoleStartupHook {
    void onConsoleStartup() throws Exception;

    /** A broken hook is logged and never prevents the console from starting. */
    static void runAll() {
        Logging log = Logging.getLogging(ConsoleStartupHook.class);
        ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
        if (classLoader == null) {
            classLoader = ConsoleStartupHook.class.getClassLoader();
        }
        try {
            Iterator<ConsoleStartupHook> hooks = ServiceLoader.load(ConsoleStartupHook.class, classLoader).iterator();
            while (hooks.hasNext()) {
                ConsoleStartupHook hook = hooks.next();
                log.info("Running " + hook.getClass().getName());
                try {
                    hook.onConsoleStartup();
                } catch (Throwable e) {
                    log.error("Startup hook failed: " + hook.getClass().getName(), e);
                }
            }
        } catch (Throwable e) {
            log.error("Failed to load startup hooks", e);
        }
    }
}
