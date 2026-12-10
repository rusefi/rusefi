package com.rusefi.ui;

import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;

import javax.swing.SwingUtilities;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Runs each test method on the event dispatch thread, as Swing requires of the code under test.
 * <p>
 * A test that drives components from the JUnit thread races the EDT even when nothing is displayed: resizing a
 * component posts a component event, and the listeners handling it (a scroll pane syncing its scroll bar with the
 * viewport, for one) then run concurrently with the test and can overwrite what it has just set.
 * <p>
 * Tests using it must not block on the EDT themselves ({@code invokeAndWait}, latches released from the EDT).
 */
public class RunOnEdtExtension implements InvocationInterceptor {
    @Override
    public void interceptTestMethod(Invocation<Void> invocation, ReflectiveInvocationContext<Method> invocationContext,
                                    ExtensionContext extensionContext) throws Throwable {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    invocation.proceed();
                } catch (Throwable e) {
                    failure.set(e);
                }
            });
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
        if (failure.get() != null) {
            throw failure.get();
        }
    }
}
