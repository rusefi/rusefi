package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;

import java.util.Arrays;
import java.util.List;

/** One run, with independent bank clocks and a fixed starting image for cumulative limits. */
public final class LiveTuning {
    public static final long CONFIRM_MILLIS = (long) (LiveWriter.CONFIRM_SECONDS * 1000);
    private final AutotuneEngine engine;
    private final LiveSession session;
    private final LiveGuard guard;
    private LiveWriter writer;
    private final boolean detector;
    private final boolean learns;
    private boolean running;
    private double latest = Double.NaN;

    LiveTuning(AutotuneEngine engine, List<Autotune> tables, boolean[] selected, IniFileModel ini,
               ConfigurationImage baseline) {
        if (selected.length != tables.size()) {
            throw new IllegalArgumentException("Select one entry per VE table");
        }
        this.engine = engine;
        Double enabled = Autotune.setting(ini, baseline, "isTuningDetectorEnabled");
        Double mode = Autotune.setting(ini, baseline, "accelEnrichmentMode");
        Double closed = Autotune.setting(ini, baseline, "fuelClosedLoopCorrectionEnabled");
        Double coasting = Autotune.setting(ini, baseline, "coastingFuelCutEnabled");
        Double learning = Autotune.setting(ini, baseline, "ltft_enabled");
        learns = learning != null && learning >= 0.5;
        // MAP prediction (mode 2) stays active while the detector is armed.
        detector = enabled != null && enabled >= 0.5 && (learns || closed != null && closed >= 0.5
            || coasting != null && coasting >= 0.5 || mode != null && Math.abs(mode - 2) > 0.5);
        Limits limits = tables.get(0).limits();
        guard = new LiveGuard(tables, limits);
        session = new LiveSession(tables, selected, baseline, limits, LtftTrims.correctionEnabled(ini, baseline));
        boolean any = false;
        for (int i = 0; i < selected.length; i++) {
            if (selected[i] && !session.writable(i)) {
                throw new IllegalArgumentException(tables.get(i).stopMessage());
            }
            any |= selected[i];
        }
        if (!any) {
            throw new IllegalArgumentException("Select at least one VE table");
        }
    }

    public void start(ApplySequence.Ecu ecu, double now) {
        if (writer != null) {
            throw new IllegalStateException("Run already started");
        }
        writer = new LiveWriter(session, ecu);
        if (detector) {
            writer.keepArmed(KeepArmed.of(session.tunes, new KeepArmed.Facts() {
                @Override
                public boolean detectorOn() {
                    return detector;
                }

                @Override
                public boolean engineRunning() {
                    return running;
                }
            }));
        }
        session.learnsAfterStop = KeepArmed.learnsAfterStop(learns, writer.keepArmed() != null);
        writer.start(now);
    }

    public void tick(double now, boolean engineRunning, LiveTrims trims) {
        running = engineRunning;
        session.at(now);
        if (session.trimsCounted()) {
            double[][][] read = trims == null ? null : trims.verified();
            session.waitsForRun(read == null);
            for (int i = 0; i < session.tunes.size(); i++) {
                int bank = session.tunes.get(i).trimBank - 1;
                boolean learning = KeepArmed.learnsTrims(learns, writer.keepArmed() != null);
                if (read == null || bank < 0 || bank >= read.length) {
                    session.trimsRead(i, null, Double.NaN, learning);
                } else {
                    session.trimsRead(i, read[bank], trims.requestedAtSeconds(), learning);
                }
            }
        }
        writer.tick(now, () -> latest, engine.judgedTimes(), engineRunning ? null : "Waiting for running engine");
    }

    boolean acceptEdit(ConfigurationImage image) {
        return writer != null && !writer.inFlight() && writer.tookEdit(image) != null;
    }

    public boolean canRestore(ConfigurationImage image) {
        return !writer.active() && !writer.inFlight() && writer.holdsLastWrite(image) && !session.holdsStart(image);
    }

    public boolean restore(double now) {
        return writer.restore(now);
    }

    public boolean active() {
        return writer.active();
    }

    public boolean inFlight() {
        return writer.inFlight();
    }

    public void stop(String reason) {
        writer.stop(reason);
    }

    public boolean selected(int bank) {
        return session.writable(bank);
    }

    double changePercent(int bank, int row, int column) {
        return session.fuelChange(bank, row, column) * 100;
    }

    public int changed(int bank) {
        return session.changedCells(bank);
    }

    public String message(double now) {
        String status = writer.message();
        if (writer.inFlight()) {
            status += " Waiting for ECU RAM confirmation.";
        }
        KeepArmed keep = writer.keepArmed();
        if (keep != null) {
            status += now - keep.tookAt() < KeepArmed.SUSPEND_SECONDS
                ? " Detector write confirmed." : " Detector suspension unconfirmed.";
        }
        return status;
    }

    void sample(AutotuneFrame frame) {
        latest = frame.time;
        guard.add(frame, engine.liveHeld, engine.liveAfterStart, engine.liveWideband);
    }

    public boolean lean(int bank) {
        return guard.lean(bank, latest);
    }

    public CellProposal proposal(int bank, int row, int column) {
        return session.shownProposal(bank, row, column);
    }

    /** For replay, evaluate one decision against the current evidence without sending or confirming it. */
    public ConfigurationImage simulate(double now, ConfigurationImage image) {
        boolean[] settled = new boolean[engine.judgedTimes().length];
        Arrays.fill(settled, true);
        session.at(now);
        LiveSession.Write due = session.next(engine.judgedTimes(), null, settled, false);
        ConfigurationImage copy = image.clone();
        if (due != null) {
            due.apply(copy);
        }
        return copy;
    }
}
