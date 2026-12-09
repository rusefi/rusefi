package com.rusefi.io;

import java.util.concurrent.TimeUnit;

/**
 * Per-link admission barrier for owner-controlled ECU mutations.
 *
 * <p>The gate is inactive by default. During a lease, mutations require an
 * explicit authorization from that lease and reads use a conservative allowlist.
 * Thread identity is never used as authorization. An authorization is bound
 * to the lease and ECU session generation. A future owner-tunnel caller must
 * additionally bind issuance and dispatch to the exact verified local socket.</p>
 */
public final class OwnerMutationGate {
    private enum State {
        INACTIVE,
        LEASED,
        REVOKING,
        FROZEN
    }

    private State state = State.INACTIVE;
    private long generation;
    private int inFlight;
    private int inFlightMutations;
    private boolean awaitingWorkspace;

    public static final class MutationBlockedException extends IllegalStateException {
        MutationBlockedException(String message) {
            super(message);
        }
    }

    public static final class OperationAuthorization {
        private final OwnerMutationGate owner;
        private final long generation;
        private final long sessionGeneration;
        private final long expiresAtNanos;

        private OperationAuthorization(OwnerMutationGate owner, long generation, long sessionGeneration,
                                       long expiresAtNanos) {
            this.owner = owner;
            this.generation = generation;
            this.sessionGeneration = sessionGeneration;
            this.expiresAtNanos = expiresAtNanos;
        }
    }

    /**
     * Separate, fresh capability for reconciliation after external owner
     * verification. It is intentionally not obtainable from a mutation lease.
     */
    public static final class ReconciliationAuthorization {
        private final OwnerMutationGate owner;
        private final long generation;
        private final long sessionGeneration;

        private ReconciliationAuthorization(OwnerMutationGate owner, long generation, long sessionGeneration) {
            this.owner = owner;
            this.generation = generation;
            this.sessionGeneration = sessionGeneration;
        }
    }

    public final class Lease implements AutoCloseable {
        private final long leaseGeneration;
        private final long sessionGeneration;
        private long frozenGeneration;
        private boolean closed;

        private Lease(long leaseGeneration, long sessionGeneration) {
            this.leaseGeneration = leaseGeneration;
            this.sessionGeneration = sessionGeneration;
        }

        /**
         * Explicit capability for a later owner-executor dispatch; never infer
         * from thread identity. Do not expose this to remote callers until the
         * owner tunnel also binds it to its verified local socket.
         */
        public OperationAuthorization authorizeOperation() {
            return authorizeOperation(System.nanoTime() + TimeUnit.MINUTES.toNanos(5));
        }

        public OperationAuthorization authorizeOperation(long expiresAtNanos) {
            synchronized (OwnerMutationGate.this) {
                if (closed || state != State.LEASED || generation != leaseGeneration) {
                    throw new IllegalStateException("Remote tuning permission has ended.");
                }
                return new OperationAuthorization(OwnerMutationGate.this, leaseGeneration, sessionGeneration,
                    expiresAtNanos);
            }
        }

        /** Stops new writes without waiting for the ECU thread or blocking a link-close callback. */
        public void revoke() {
            synchronized (OwnerMutationGate.this) {
                if (state == State.LEASED && generation == leaseGeneration) {
                    state = State.REVOKING;
                    finishRevocation();
                }
            }
        }

        /** Stop remote dispatch but keep local edits paused until the owner adopts the final image. */
        public void revokeForWorkspaceHandoff() {
            synchronized (OwnerMutationGate.this) {
                if (state == State.LEASED && generation == leaseGeneration) {
                    state = State.REVOKING;
                    awaitingWorkspace = true;
                }
            }
        }

        public void finishWorkspaceHandoff(boolean adopted) {
            synchronized (OwnerMutationGate.this) {
                if (state == State.REVOKING && generation == leaseGeneration && awaitingWorkspace) {
                    awaitingWorkspace = false;
                    if (adopted) {
                        finishRevocation();
                    } else {
                        state = State.FROZEN;
                        frozenGeneration = ++generation;
                    }
                }
            }
        }

        /** Called by the admitted operation before it releases its permit. */
        public void freezeAfterAmbiguousOutcome() {
            synchronized (OwnerMutationGate.this) {
                if (generation != leaseGeneration || inFlightMutations == 0
                        || (state != State.LEASED && state != State.REVOKING)) {
                    throw new IllegalStateException("There is no remote ECU change in progress to mark as unconfirmed.");
                }
                state = State.FROZEN;
                awaitingWorkspace = false;
                frozenGeneration = ++generation;
                OwnerMutationGate.this.notifyAll();
            }
        }

        @Override
        public void close() {
            synchronized (OwnerMutationGate.this) {
                if (!closed) {
                    closed = true;
                    if (((state == State.LEASED || state == State.REVOKING) && generation == leaseGeneration)
                            || (state == State.FROZEN && generation == frozenGeneration)) {
                        if (state == State.LEASED) {
                            // Reject new dispatch while the admitted mutation can still report its outcome.
                            state = State.REVOKING;
                        } else if (state == State.FROZEN) {
                            generation++;
                        }
                        boolean interrupted = false;
                        while (inFlightMutations != 0) {
                            try {
                                OwnerMutationGate.this.wait();
                            } catch (InterruptedException e) {
                                interrupted = true;
                            }
                        }
                        finishRevocation();
                        OwnerMutationGate.this.notifyAll();
                        if (interrupted) {
                            Thread.currentThread().interrupt();
                        }
                    }
                }
            }
        }
    }

    public static final class Permit implements AutoCloseable {
        private final OwnerMutationGate owner;
        private final boolean mutation;
        private boolean closed;

        private Permit(OwnerMutationGate owner, boolean mutation) {
            this.owner = owner;
            this.mutation = mutation;
        }

        @Override
        public void close() {
            synchronized (owner) {
                if (!closed) {
                    closed = true;
                    owner.inFlight--;
                    if (mutation) {
                        owner.inFlightMutations--;
                    }
                    owner.finishRevocation();
                    owner.notifyAll();
                }
            }
        }
    }

    private void finishRevocation() {
        if (state == State.REVOKING && inFlightMutations == 0 && !awaitingWorkspace) {
            state = State.INACTIVE;
            generation++;
        }
    }

    /**
     * Closes local admission and waits for already-admitted commands to leave
     * dispatch. The caller clears unsent text queues before exposing the lease.
     */
    public synchronized Lease acquire(long sessionGeneration, long timeout, TimeUnit unit) throws InterruptedException {
        if (state != State.INACTIVE) {
            throw new IllegalStateException(state == State.FROZEN
                ? localChangeBlockReason() : "Remote tuning is already in progress.");
        }
        state = State.LEASED;
        awaitingWorkspace = false;
        this.sessionGeneration = sessionGeneration;
        long leaseGeneration = ++generation;
        long deadline = System.nanoTime() + unit.toNanos(timeout);
        try {
            while (inFlight != 0) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    throw new IllegalStateException("The ECU is still busy. Try starting remote tuning again.");
                }
                TimeUnit.NANOSECONDS.timedWait(this, remaining);
            }
        } catch (InterruptedException | RuntimeException e) {
            state = State.INACTIVE;
            generation++;
            notifyAll();
            throw e;
        }
        return new Lease(leaseGeneration, sessionGeneration);
    }

    /** Returns a dispatch permit, or throws if a leased link has no valid capability. */
    public synchronized Permit enter(OperationAuthorization authorization, long currentSessionGeneration,
                                     boolean localReadOnlyAllowed) {
        boolean mutation = !localReadOnlyAllowed;
        boolean allowed = authorization == null
            ? (!mutation || state == State.INACTIVE)
            : state == State.LEASED && authorization.owner == this
                && authorization.generation == generation
                && authorization.sessionGeneration == currentSessionGeneration
                && authorization.sessionGeneration == sessionGeneration
                && authorization.expiresAtNanos - System.nanoTime() > 0;
        if (!allowed) {
            String message = authorization == null || state == State.FROZEN
                ? localChangeBlockReason() : "Remote tuning permission has ended.";
            throw new MutationBlockedException(message);
        }
        inFlight++;
        if (mutation) {
            inFlightMutations++;
        }
        return new Permit(this, mutation);
    }

    public synchronized boolean isMutationAdmissionBlocked() {
        return state != State.INACTIVE;
    }

    synchronized boolean needsReconciliation() {
        return state == State.FROZEN;
    }

    synchronized String localChangeBlockReason() {
        if (state == State.INACTIVE) {
            return null;
        }
        if (state == State.FROZEN) {
            return "ECU changes are paused because the last remote change could not be confirmed.";
        }
        return "Local ECU changes are paused until remote tuning ends.";
    }

    synchronized ReconciliationAuthorization authorizeVerifiedOwnerReconciliation(long currentSessionGeneration) {
        if (state != State.FROZEN || currentSessionGeneration <= 0) {
            throw new IllegalStateException("There is no unconfirmed remote change to review on this ECU connection.");
        }
        return new ReconciliationAuthorization(this, generation, currentSessionGeneration);
    }

    public synchronized void reconcileFrozen(ReconciliationAuthorization authorization,
                                             long currentSessionGeneration) {
        if (state != State.FROZEN || inFlightMutations != 0 || authorization == null || authorization.owner != this
                || authorization.generation != generation
                || authorization.sessionGeneration != currentSessionGeneration) {
            throw new IllegalStateException("Could not resume ECU changes. Verify the ECU state again.");
        }
        state = State.INACTIVE;
        generation++;
        notifyAll();
    }

    private long sessionGeneration;
}
