package com.rusefi.io;

import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OwnerMutationGateTest {
    @Test
    void leaseBlocksLocalMutationsButAllowsExplicitAuthorizationFromAnyThread() throws Exception {
        OwnerMutationGate gate = new OwnerMutationGate();
        assertDoesNotThrow(() -> gate.enter(null, -1, false).close());

        try (OwnerMutationGate.Lease lease = gate.acquire(42, 1, TimeUnit.SECONDS)) {
            assertThrows(OwnerMutationGate.MutationBlockedException.class, () -> gate.enter(null, 42, false));
            assertDoesNotThrow(() -> gate.enter(null, 42, true).close());

            OwnerMutationGate.OperationAuthorization authorization = lease.authorizeOperation();
            AtomicReference<Throwable> failure = new AtomicReference<>();
            Thread unrelatedThread = new Thread(() -> {
                try (OwnerMutationGate.Permit ignored = gate.enter(authorization, 42, false)) {
                    // Capability, not thread provenance, admits the operation.
                } catch (Throwable e) {
                    failure.set(e);
                }
            });
            unrelatedThread.start();
            unrelatedThread.join(1000);
            assertTrue(!unrelatedThread.isAlive());
            assertTrue(failure.get() == null, String.valueOf(failure.get()));
        }

        assertDoesNotThrow(() -> gate.enter(null, -1, false).close());
    }

    @Test
    void authorizationCannotCrossSessionGeneration() throws Exception {
        OwnerMutationGate gate = new OwnerMutationGate();
        try (OwnerMutationGate.Lease lease = gate.acquire(42, 1, TimeUnit.SECONDS)) {
            OwnerMutationGate.OperationAuthorization authorization = lease.authorizeOperation();
            assertThrows(OwnerMutationGate.MutationBlockedException.class,
                () -> gate.enter(authorization, 43, false));
        }
    }

    @Test
    void releasedGateRejectsStaleRemoteAuthorization() throws Exception {
        OwnerMutationGate gate = new OwnerMutationGate();
        OwnerMutationGate.OperationAuthorization stale;
        try (OwnerMutationGate.Lease lease = gate.acquire(42, 1, TimeUnit.SECONDS)) {
            stale = lease.authorizeOperation();
        }
        assertThrows(OwnerMutationGate.MutationBlockedException.class, () -> gate.enter(stale, 42, false));
    }

    @Test
    void leaseWaitsForAlreadyAdmittedDispatch() throws Exception {
        OwnerMutationGate gate = new OwnerMutationGate();
        OwnerMutationGate.Permit inFlight = gate.enter(null, -1, false);
        AtomicReference<OwnerMutationGate.Lease> lease = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread acquirer = new Thread(() -> {
            try {
                lease.set(gate.acquire(42, 2, TimeUnit.SECONDS));
            } catch (Throwable e) {
                failure.set(e);
            }
        });
        acquirer.start();
        awaitBlockedAdmission(gate);
        assertThrows(OwnerMutationGate.MutationBlockedException.class, () -> gate.enter(null, -1, false));
        inFlight.close();
        acquirer.join(1000);
        assertTrue(!acquirer.isAlive());
        assertTrue(failure.get() == null, String.valueOf(failure.get()));
        lease.get().close();
    }

    @Test
    void interruptedAcquireRollsBackAndInvalidatesPendingLease() throws Exception {
        OwnerMutationGate gate = new OwnerMutationGate();
        OwnerMutationGate.Permit readInFlight = gate.enter(null, 42, true);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread acquirer = new Thread(() -> {
            try {
                gate.acquire(42, 30, TimeUnit.SECONDS);
            } catch (Throwable e) {
                failure.set(e);
            }
        });
        acquirer.start();
        awaitBlockedAdmission(gate);

        acquirer.interrupt();
        acquirer.join(1000);
        assertFalse(acquirer.isAlive());
        assertTrue(failure.get() instanceof InterruptedException, String.valueOf(failure.get()));
        assertFalse(gate.isMutationAdmissionBlocked(), "interrupted acquire left a permanent lease");
        assertDoesNotThrow(() -> gate.enter(null, 42, false).close());
        readInFlight.close();
    }

    @Test
    void releaseDoesNotWaitForReadPollsAndFrozenStateNeedsFreshReconciliation() throws Exception {
        OwnerMutationGate gate = new OwnerMutationGate();
        OwnerMutationGate.Lease lease = gate.acquire(42, 1, TimeUnit.SECONDS);
        OwnerMutationGate.OperationAuthorization staleOperation = lease.authorizeOperation();
        OwnerMutationGate.Permit readInFlight = gate.enter(null, 42, true);
        try (OwnerMutationGate.Permit mutation = gate.enter(staleOperation, 42, false)) {
            lease.freezeAfterAmbiguousOutcome();
        }
        OwnerMutationGate.ReconciliationAuthorization staleReconciliation =
            gate.authorizeVerifiedOwnerReconciliation(42);
        lease.close();

        assertTrue(gate.isMutationAdmissionBlocked(), "lease close cleared frozen mutation state");
        assertThrows(OwnerMutationGate.MutationBlockedException.class,
            () -> gate.enter(staleOperation, 42, false));
        assertThrows(IllegalStateException.class, lease::authorizeOperation);
        assertThrows(IllegalStateException.class, lease::freezeAfterAmbiguousOutcome);
        assertThrows(IllegalStateException.class, () -> gate.reconcileFrozen(staleReconciliation, 42),
            "released lease reconciliation capability must be invalid");

        OwnerMutationGate.ReconciliationAuthorization freshReconciliation =
            gate.authorizeVerifiedOwnerReconciliation(43);
        assertThrows(IllegalStateException.class, () -> gate.reconcileFrozen(freshReconciliation, 42),
            "reconciliation must be bound to the current session generation");
        gate.reconcileFrozen(freshReconciliation, 43);
        assertFalse(gate.isMutationAdmissionBlocked());
        assertDoesNotThrow(() -> gate.enter(null, 42, false).close());
        readInFlight.close();
    }

    @Test
    void oldLeaseCloseDoesNotInvalidateNewReconciliation() throws Exception {
        OwnerMutationGate gate = new OwnerMutationGate();
        try (OwnerMutationGate.Lease oldLease = gate.acquire(42, 1, TimeUnit.SECONDS)) {
            try (OwnerMutationGate.Permit ignored = gate.enter(oldLease.authorizeOperation(), 42, false)) {
                oldLease.freezeAfterAmbiguousOutcome();
            }
            gate.reconcileFrozen(gate.authorizeVerifiedOwnerReconciliation(42), 42);

            try (OwnerMutationGate.Lease newLease = gate.acquire(43, 1, TimeUnit.SECONDS)) {
                try (OwnerMutationGate.Permit ignored = gate.enter(newLease.authorizeOperation(), 43, false)) {
                    newLease.freezeAfterAmbiguousOutcome();
                }
                OwnerMutationGate.ReconciliationAuthorization reconciliation =
                    gate.authorizeVerifiedOwnerReconciliation(43);
                oldLease.close();
                assertDoesNotThrow(() -> gate.reconcileFrozen(reconciliation, 43));
                assertFalse(gate.isMutationAdmissionBlocked());
            }
        }
    }

    @Test
    void leaseReleaseRevokesNewMutationsThenDrainsAdmittedMutation() throws Exception {
        OwnerMutationGate gate = new OwnerMutationGate();
        OwnerMutationGate.Lease lease = gate.acquire(42, 1, TimeUnit.SECONDS);
        OwnerMutationGate.OperationAuthorization authorization = lease.authorizeOperation();
        OwnerMutationGate.Permit mutationInFlight = gate.enter(authorization, 42, false);
        Thread releaser = new Thread(lease::close);
        releaser.start();

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
        boolean rejected = false;
        while (!rejected && System.nanoTime() < deadline) {
            try {
                gate.enter(authorization, 42, false).close();
                Thread.yield();
            } catch (OwnerMutationGate.MutationBlockedException expected) {
                rejected = true;
            }
        }
        assertTrue(rejected, "release did not revoke mutation authorization");
        assertTrue(releaser.isAlive(), "release did not wait for the admitted mutation");
        mutationInFlight.close();
        releaser.join(1000);
        assertFalse(releaser.isAlive());
        assertFalse(gate.isMutationAdmissionBlocked());
    }

    @Test
    void revokingLeaseRetainsAnInFlightMutationsFreeze() throws Exception {
        OwnerMutationGate gate = new OwnerMutationGate();
        OwnerMutationGate.Lease lease = gate.acquire(42, 1, TimeUnit.SECONDS);
        OwnerMutationGate.OperationAuthorization authorization = lease.authorizeOperation();
        Thread releaser = new Thread(lease::close);
        try (OwnerMutationGate.Permit mutation = gate.enter(authorization, 42, false)) {
            releaser.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
            while (true) {
                try {
                    lease.authorizeOperation();
                } catch (IllegalStateException revoked) {
                    break;
                }
                assertTrue(System.nanoTime() < deadline, "revoke did not invalidate the lease");
                Thread.yield();
            }
            assertDoesNotThrow(lease::freezeAfterAmbiguousOutcome);
        } finally {
            releaser.join(1000);
        }
        assertFalse(releaser.isAlive());
        assertTrue(gate.isMutationAdmissionBlocked());
    }

    private static void awaitBlockedAdmission(OwnerMutationGate gate) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
        while (!gate.isMutationAdmissionBlocked() && System.nanoTime() < deadline) {
            Thread.yield();
        }
        assertTrue(gate.isMutationAdmissionBlocked(), "acquire did not close admission");
    }
}
