package com.rusefi.ui.basic;

import com.rusefi.io.UpdateOperationCallbacks;

import java.util.function.Consumer;

/** Mirrors structured progress from one local job without forwarding its log or file paths. */
final class FirmwareProgressCallbacks implements UpdateOperationCallbacks {
    private final UpdateOperationCallbacks local;
    private final Consumer<FirmwareProgress> observer;
    private String stage = "PREPARING";
    private int percent;
    private String result = "FAILED";
    private FirmwareProgress last;

    FirmwareProgressCallbacks(UpdateOperationCallbacks local, Consumer<FirmwareProgress> observer) {
        this.local = local;
        this.observer = observer;
    }

    @Override
    public void updateProgress(int percent) {
        local.updateProgress(percent);
        this.percent = Math.max(this.percent, Math.min(99, percent));
        publish(stage, this.percent);
    }

    @Override
    public void updateFirmwarePhase(FirmwareUpdateStage phase) {
        local.updateFirmwarePhase(phase);
        stage = phase.name();
        publish(stage, percent);
    }

    @Override public void log(String message, boolean newline, boolean log) { local.log(message, newline, log); }
    @Override public void updateStatus(String message) { local.updateStatus(message); }
    @Override public boolean isInteractive() { return local.isInteractive(); }
    @Override public void clear() { local.clear(); }
    @Override public void firmwareUpdateBlocked(String reason) { local.firmwareUpdateBlocked(reason); }
    @Override public void firmwareHandoffStarted() { local.firmwareHandoffStarted(); }
    @Override public void revealActivity() { local.revealActivity(); }
    @Override public void done() { result = "FINISHED"; local.done(); }
    @Override public void warning() { result = "WARNING"; local.warning(); }
    @Override public void error() { result = "FAILED"; local.error(); }

    void finished() {
        publish(result, "FINISHED".equals(result) ? 100 : percent);
    }

    private void publish(String stage, int percent) {
        FirmwareProgress progress = new FirmwareProgress(stage, percent);
        if (!progress.equals(last)) {
            last = progress;
            observer.accept(progress);
        }
    }
}
