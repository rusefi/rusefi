package com.rusefi.ui.basic;

import com.rusefi.autoupdate.Autoupdate;

import javax.swing.SwingUtilities;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Owns one application-update state across the startup screen and main console. */
public final class SoftwareUpdateCoordinator {
    public enum State {
        CHECKING,
        IDLE,
        AVAILABLE,
        AVAILABLE_DEFERRED,
        INSTALLING,
        RESTART_REQUIRED,
        FAILED
    }

    private final List<Consumer<State>> listeners = new CopyOnWriteArrayList<>();
    private final Consumer<Consumer<Autoupdate.UpdateOutcome>> installer;
    private final Executor backgroundExecutor;
    private final Executor eventExecutor;
    private final BooleanSupplier promptForAvailableUpdate;
    private final Supplier<Autoupdate.UpdateOutcome> checker;
    private final AtomicBoolean availablePromptClaimed = new AtomicBoolean();
    private final AtomicBoolean restartPromptClaimed = new AtomicBoolean();
    private volatile State state = State.CHECKING;

    public SoftwareUpdateCoordinator(CompletableFuture<Autoupdate.UpdateOutcome> checkOutcome) {
        this(checkOutcome, Autoupdate::runManualUpdate, command -> {
            Thread thread = new Thread(command, "manual-update");
            thread.setDaemon(true);
            thread.start();
        }, SwingUtilities::invokeLater, Autoupdate::isAutoUpdateEnabled, Autoupdate::checkForUpdate);
    }

    SoftwareUpdateCoordinator(CompletableFuture<Autoupdate.UpdateOutcome> checkOutcome,
                              Consumer<Consumer<Autoupdate.UpdateOutcome>> installer,
                              Executor backgroundExecutor, Executor eventExecutor) {
        this(checkOutcome, installer, backgroundExecutor, eventExecutor, () -> true, Autoupdate::checkForUpdate);
    }

    SoftwareUpdateCoordinator(CompletableFuture<Autoupdate.UpdateOutcome> checkOutcome,
                              Consumer<Consumer<Autoupdate.UpdateOutcome>> installer,
                              Executor backgroundExecutor, Executor eventExecutor,
                              BooleanSupplier promptForAvailableUpdate) {
        this(checkOutcome, installer, backgroundExecutor, eventExecutor, promptForAvailableUpdate,
            Autoupdate::checkForUpdate);
    }

    /**
     * @param checker                  the same read-only check as at launch, for {@link #checkAgain}
     * @param promptForAvailableUpdate false when the user or bundle turned auto-update off: an
     *                                 available update is then offered without the session pop-up
     */
    SoftwareUpdateCoordinator(CompletableFuture<Autoupdate.UpdateOutcome> checkOutcome,
                              Consumer<Consumer<Autoupdate.UpdateOutcome>> installer,
                              Executor backgroundExecutor, Executor eventExecutor,
                              BooleanSupplier promptForAvailableUpdate,
                              Supplier<Autoupdate.UpdateOutcome> checker) {
        this.installer = installer;
        this.checker = checker;
        this.backgroundExecutor = backgroundExecutor;
        this.eventExecutor = eventExecutor;
        this.promptForAvailableUpdate = promptForAvailableUpdate;
        checkOutcome.thenAccept(outcome -> publish(map(outcome)));
    }

    public void addListener(Consumer<State> listener) {
        listeners.add(listener);
        // Read the state when the task runs, not now: a publish() racing this call could otherwise
        // be delivered first and then be overwritten by the older state captured here.
        eventExecutor.execute(() -> listener.accept(state));
    }

    public State getState() {
        return state;
    }

    /** Ensures that only the first active window shows the session's availability popup. */
    public boolean claimAvailablePrompt() {
        return availablePromptClaimed.compareAndSet(false, true);
    }

    /**
     * [tag:update_restart_prompt] Ensures that only one window asks to restart once the update is ready: the
     * window in use claims it, the others keep their banner.
     */
    public boolean claimRestartPrompt() {
        return restartPromptClaimed.compareAndSet(false, true);
    }

    public void install() {
        if (state == State.INSTALLING || state == State.RESTART_REQUIRED) {
            return;
        }
        publish(State.INSTALLING);
        backgroundExecutor.execute(() -> installer.accept(outcome -> publish(mapInstall(outcome))));
    }

    /**
     * Checks for a new rusEFI Tuner version again, as asked from the Help menu or the rusEFI Tuner window. Only when
     * there is nothing else to do: not while checking, offering, installing or waiting for a restart. A version found
     * this way is offered without the session pop-up, since the user is already looking at the window.
     */
    public void checkAgain() {
        if (state != State.IDLE && state != State.FAILED) {
            return;
        }
        publish(State.CHECKING);
        backgroundExecutor.execute(() -> {
            State found = map(checker.get());
            publish(found == State.AVAILABLE ? State.AVAILABLE_DEFERRED : found);
        });
    }

    public void later() {
        if (state == State.AVAILABLE) {
            publish(State.AVAILABLE_DEFERRED);
        } else if (state == State.FAILED) {
            publish(State.IDLE);
        }
    }

    private void publish(State newState) {
        state = newState;
        eventExecutor.execute(() -> listeners.forEach(listener -> listener.accept(newState)));
    }

    private State map(Autoupdate.UpdateOutcome outcome) {
        switch (outcome) {
            case AVAILABLE:
                return promptForAvailableUpdate.getAsBoolean() ? State.AVAILABLE : State.AVAILABLE_DEFERRED;
            case UPDATED:
                return State.RESTART_REQUIRED;
            case FAILED:
                return State.FAILED;
            default:
                return State.IDLE;
        }
    }

    private static State mapInstall(Autoupdate.UpdateOutcome outcome) {
        switch (outcome) {
            case UPDATED:
                return State.RESTART_REQUIRED;
            case FAILED:
                return State.FAILED;
            default:
                return State.IDLE;
        }
    }
}
