package com.rusefi.io;

public class DoubleCallbacks implements UpdateOperationCallbacks {
    private final UpdateOperationCallbacks one;
    private final UpdateOperationCallbacks two;

    public DoubleCallbacks(UpdateOperationCallbacks one, UpdateOperationCallbacks two) {
        this.one = one;
        this.two = two;
    }

    @Override
    public void log(String message, boolean breakLineOnTextArea, boolean sendToLogger) {
        one.log(message, breakLineOnTextArea, sendToLogger);
        two.log(message, breakLineOnTextArea, sendToLogger);
    }

    @Override
    public void firmwareHandoffStarted() {
        one.firmwareHandoffStarted();
        two.firmwareHandoffStarted();
    }

    @Override
    public void revealActivity() {
        one.revealActivity();
        two.revealActivity();
    }

    @Override
    public void firmwareUpdateBlocked(String reason) {
        one.firmwareUpdateBlocked(reason);
        two.firmwareUpdateBlocked(reason);
    }

    @Override
    public void done() {
        one.done();
        two.done();
    }

    @Override
    public void error() {
        one.error();
        two.error();
    }


    @Override
    public void warning() {
        one.warning();
        two.warning();
    }

    @Override
    public void clear() {
        one.clear();
        two.clear();
    }

    @Override
    public void updateProgress(int percent) {
        one.updateProgress(percent);
        two.updateProgress(percent);
    }

    @Override
    public void updateStatus(String message) {
        one.updateStatus(message);
        two.updateStatus(message);
    }

    @Override
    public void updateFirmwarePhase(UpdateOperationCallbacks.FirmwareUpdateStage stage) {
        one.updateFirmwarePhase(stage);
        two.updateFirmwarePhase(stage);
    }

    @Override
    public String toString() {
        return "DoubleCallbacks{" +
            "one=" + one +
            ", two=" + two +
            '}';
    }
}
