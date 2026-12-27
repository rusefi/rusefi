package com.rusefi.ui.basic;

import com.rusefi.io.UpdateOperationCallbacks;
import com.rusefi.maintenance.jobs.AsyncJob;
import com.rusefi.maintenance.jobs.AsyncJobExecutor;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

public class SingleAsyncJobExecutor implements com.rusefi.DeviceSessionManager.JobExecutor {
    private final Function<AsyncJob, UpdateOperationCallbacks> callbacksProvider;
    private final Predicate<AsyncJob> recordResult;

    private final java.util.List<Runnable> onJobInProgressFinished = new ArrayList<>();
    private final java.util.List<Runnable> onJobReleased = new ArrayList<>();
    private final java.util.List<Runnable> onJobAboutToStart = new ArrayList<>();
    private final java.util.List<Runnable> onJobWorkerAboutToStart = new ArrayList<>();

    private volatile Optional<AsyncJob> jobInProgress = Optional.empty();
    private volatile boolean updating;

    /**
     * Terminal outcome of the last job, captured by wrapping the real callbacks — so the post-flash
     * reconnect can show a persistent success/failure indication that outlives the transient status
     * panel (issue #9832).
     */
    private volatile UpdateFirmwareResult lastResult = UpdateFirmwareResult.NONE;

    public SingleAsyncJobExecutor(
        final UpdateOperationCallbacks updateOperationCallbacks
    ) {
        this(job -> updateOperationCallbacks, job -> true);
    }

    public SingleAsyncJobExecutor(Function<AsyncJob, UpdateOperationCallbacks> callbacksProvider) {
        this(callbacksProvider, job -> true);
    }

    public SingleAsyncJobExecutor(Function<AsyncJob, UpdateOperationCallbacks> callbacksProvider,
                                  Predicate<AsyncJob> recordResult) {
        this.callbacksProvider = callbacksProvider;
        this.recordResult = recordResult;
    }

    /** Delegating callbacks that record the terminal outcome before forwarding to the selected UI. */
    private UpdateOperationCallbacks recordingCallbacks(UpdateOperationCallbacks delegate) {
        return new UpdateOperationCallbacks() {
            @Override
            public void log(final String message, final boolean breakLineOnTextArea, final boolean sendToLogger) {
                delegate.log(message, breakLineOnTextArea, sendToLogger);
            }

            @Override
            public void done() {
                // Finishing later steps must not turn defaults/partial settings into a clean success.
                if (lastResult == UpdateFirmwareResult.WARNING) {
                    delegate.warning();
                } else if (lastResult == UpdateFirmwareResult.FAILURE) {
                    delegate.error();
                } else {
                    lastResult = UpdateFirmwareResult.SUCCESS;
                    delegate.done();
                }
            }

            @Override
            public void error() {
                lastResult = UpdateFirmwareResult.FAILURE;
                delegate.error();
            }

            @Override
            public void firmwareUpdateBlocked(String reason) {
                delegate.firmwareUpdateBlocked(reason);
            }

            @Override
            public void firmwareHandoffStarted() {
                delegate.firmwareHandoffStarted();
            }

            @Override
            public void revealActivity() {
                delegate.revealActivity();
            }

            @Override
            public void warning() {
                if (lastResult == UpdateFirmwareResult.FAILURE) {
                    return;
                }
                lastResult = UpdateFirmwareResult.WARNING;
                delegate.warning();
            }

            @Override
            public void clear() {
                lastResult = UpdateFirmwareResult.NONE;
                delegate.clear();
            }

            @Override
            public void updateProgress(final int percent) {
                delegate.updateProgress(percent);
            }

            @Override
            public void updateStatus(String message) {
                delegate.updateStatus(message);
            }

            @Override
            public void updateFirmwarePhase(UpdateOperationCallbacks.FirmwareUpdateStage stage) {
                delegate.updateFirmwarePhase(stage);
            }

            @Override
            public void updateFirmwareProgress(UpdateOperationCallbacks.FirmwareUpdateStage stage, int percent) {
                delegate.updateFirmwareProgress(stage, percent);
            }
        };
    }

    /** Outcome of the most recent job (reset to {@link UpdateFirmwareResult#NONE} at each job start). */
    public UpdateFirmwareResult getLastResult() {
        return lastResult;
    }

    /**
     * Return the last outcome and reset it to {@link UpdateFirmwareResult#NONE}, so a one-shot consumer
     * (e.g. the post-flash reconnect handler) shows the success/failure exactly once and a later,
     * unrelated reconnect does not re-show a stale report (#9832).
     */
    public synchronized UpdateFirmwareResult consumeLastResult() {
        final UpdateFirmwareResult result = lastResult;
        lastResult = UpdateFirmwareResult.NONE;
        return result;
    }

    /** Ownership cleanup. New jobs remain rejected until every cleanup listener returns. */
    public void addOnJobInProgressFinishedListener(Runnable listener) {
        onJobInProgressFinished.add(listener);
    }

    /** UI/state notifications that must observe the executor released rather than still cleaning up. */
    @Override
    public void addOnJobReleasedListener(Runnable listener) {
        onJobReleased.add(listener);
    }

    /**
     * Runs before a new job is handed off to the executor. Use this for quick caller-thread state
     * updates; blocking preparation belongs in {@link #addOnJobWorkerAboutToStartListener(Runnable)}.
     */
    public void addOnJobAboutToStartListener(Runnable listener) {
        onJobAboutToStart.add(listener);
    }

    /** Runs on the worker after accepted preflight, immediately before active update/transport ownership. */
    @Override
    public void addOnJobWorkerAboutToStartListener(Runnable listener) {
        onJobWorkerAboutToStart.add(listener);
    }

    public boolean startJob(final AsyncJob job, final Component parent) {
        return startJob(job, parent, message -> JOptionPane.showMessageDialog(
            parent,
            message,
            "Error",
            JOptionPane.ERROR_MESSAGE
        ), () -> {});
    }

    public boolean startJob(final AsyncJob job, final Component parent, Consumer<String> errorHandler) {
        return startJob(job, parent, errorHandler, () -> {});
    }

    public boolean startJob(final AsyncJob job, final Component parent, final Runnable onAccepted) {
        return startJob(job, parent, message -> JOptionPane.showMessageDialog(
            parent,
            message,
            "Error",
            JOptionPane.ERROR_MESSAGE
        ), onAccepted);
    }

    /** Starts a job that continues firmware progress already shown during its pre-job artifact download. */
    public boolean startJobContinuingProgress(final AsyncJob job, final Component parent, final Runnable onAccepted) {
        return startJob(job, parent, message -> JOptionPane.showMessageDialog(
            parent, message, "Error", JOptionPane.ERROR_MESSAGE), onAccepted, false);
    }

    public boolean startFirmwareJob(AsyncJob job, Component parent, Runnable onAccepted, boolean clearCallbacks,
                                    Consumer<UpdateOperationCallbacks.FirmwareProgress> progress) {
        return startJob(job, parent, message -> {}, onAccepted, clearCallbacks, progress);
    }

    private boolean startJob(final AsyncJob job, final Component parent, Consumer<String> errorHandler,
                             final Runnable onAccepted) {
        return startJob(job, parent, errorHandler, onAccepted, true);
    }

    private boolean startJob(final AsyncJob job, final Component parent, Consumer<String> errorHandler,
                             final Runnable onAccepted, boolean clearCallbacks) {
        return startJob(job, parent, errorHandler, onAccepted, clearCallbacks, null);
    }

    private boolean startJob(final AsyncJob job, final Component parent, Consumer<String> errorHandler,
                             final Runnable onAccepted, boolean clearCallbacks,
                             Consumer<UpdateOperationCallbacks.FirmwareProgress> progress) {
        final Optional<AsyncJob> prevJobInProgress = setJobInProgressIfEmpty(job);
        if (!prevJobInProgress.isPresent()) {
            onAccepted.run();
            for (Runnable listener : onJobAboutToStart) {
                listener.run();
            }
            UpdateOperationCallbacks delegate = callbacksProvider.apply(job);
            FirmwareProgressCallbacks observer = progress == null ? null : new FirmwareProgressCallbacks(delegate, progress);
            UpdateOperationCallbacks display = observer == null ? delegate : observer;
            UpdateOperationCallbacks callbacks = recordResult.test(job) ? recordingCallbacks(display) : display;
            if (clearCallbacks) {
                callbacks.clear(); // clears the selected status panel; recorded jobs also reset lastResult
            } else {
                lastResult = UpdateFirmwareResult.NONE;
            }
            callbacks.revealActivity();
            AsyncJobExecutor.INSTANCE.executeJob(job, callbacks, () -> {
                updating = true;
                for (Runnable listener : onJobWorkerAboutToStart) {
                    listener.run();
                }
            }, () -> {
                try {
                    if (observer != null) {
                        observer.finished();
                    }
                } finally {
                    handleJobInProgressFinished();
                }
            });
            return true;
        } else {
            errorHandler.accept(String.format("Job `%s` is already in progress!", prevJobInProgress.get().getName()));
            return false;
        }
    }

    public synchronized boolean isNotInProgress() {
        return !jobInProgress.isPresent();
    }

    @Override
    public boolean isUpdating() {
        return updating;
    }

    public synchronized Optional<AsyncJob> getJobInProgress() {
        return jobInProgress;
    }

    private synchronized Optional<AsyncJob> setJobInProgressIfEmpty(final AsyncJob job) {
        final Optional<AsyncJob> prevJobInProgress = jobInProgress;
        if (!prevJobInProgress.isPresent()) {
            jobInProgress = Optional.of(job);
        }
        return prevJobInProgress;
    }

    private synchronized void resetJobInProgress() {
        updating = false;
        jobInProgress = Optional.empty();
    }

    private void handleJobInProgressFinished() {
        // Retain the ownership token, but stop claiming an active update while resources are restored.
        updating = false;
        RuntimeException failure;
        try {
            failure = notifyListeners(onJobInProgressFinished, null);
        } finally {
            resetJobInProgress();
        }
        failure = notifyListeners(onJobReleased, failure);
        if (failure != null) {
            throw failure;
        }
    }

    private static RuntimeException notifyListeners(java.util.List<Runnable> listeners, RuntimeException failure) {
        for (Runnable listener : listeners) {
            try {
                listener.run();
            } catch (RuntimeException e) {
                if (failure == null) {
                    failure = e;
                } else if (failure != e) {
                    failure.addSuppressed(e);
                }
            }
        }
        return failure;
    }
}
