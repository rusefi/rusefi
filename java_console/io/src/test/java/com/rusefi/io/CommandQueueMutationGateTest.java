package com.rusefi.io;

import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class CommandQueueMutationGateTest {
    @Test
    void localQueueWritesDuringLeaseAreRejectedWithoutInvokingErrorHandler() throws Exception {
        LinkManager linkManager = new LinkManager();
        CommandQueue queue = linkManager.getCommandQueue();
        AtomicInteger errors = new AtomicInteger();
        com.rusefi.Listener<Throwable> oldHandler = CommandQueue.ERROR_HANDLER;
        CommandQueue.ERROR_HANDLER = ignored -> errors.incrementAndGet();
        try (OwnerMutationGate.Lease ignored = linkManager.acquireOwnerMutationLease(42, 1, TimeUnit.SECONDS)) {
            assertFalse(queue.write("set rpm 1000"), "write must report lease rejection");
            queue.addIfNotPresent(new CommandQueue.MethodInvocation(
                "writeconfig", 100, InvocationConfirmationListener.VOID, false));
            assertEquals(0, errors.get());
        } finally {
            CommandQueue.ERROR_HANDLER = oldHandler;
            linkManager.COMMUNICATION_EXECUTOR.shutdownNow();
        }
    }
}
