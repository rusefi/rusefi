package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;

import java.util.Arrays;
import java.util.List;

/** One run, with independent bank clocks and a fixed starting image for cumulative limits. */
public final class LiveTuning {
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
        detector = enabled != null && enabled >= 0.5;
        Double learning = Autotune.setting(ini, baseline, "ltft_enabled");
        learns = learning != null && learning >= 0.5;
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

    public boolean active() {
        return writer.active();
    }

    public boolean inFlight() {
        return writer.inFlight();
    }

    public void stop(String reason) {
        writer.stop(reason);
    }

    public String message() {
        return writer.message();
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
