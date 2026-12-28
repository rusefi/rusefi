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
    private final LeanRescue rescue;
    private LiveWriter writer;
    private final boolean detector;
    private final boolean learns;
    private final boolean sameLoad;
    private boolean running;
    private double latest = Double.NaN;

    LiveTuning(AutotuneEngine engine, List<Autotune> tables, boolean[] selected, IniFileModel ini,
               ConfigurationImage baseline) {
        if (selected.length != tables.size()) {
            throw new IllegalArgumentException("Select one entry per VE table");
        }
        this.engine = engine;
        sameLoad = LtftTrims.veUsesFuelingLoad(ini, baseline);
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
        rescue = new LeanRescue(ini, tables);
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
            session.waitsForRun(sameLoad && read == null);
            feedTrims(read, trims == null ? Double.NaN : trims.requestedAtSeconds());
        }
        writer.tick(now, () -> latest, engine.judgedTimes(), engineRunning ? null : "Waiting for running engine");
        if (trims != null && sameLoad && writer.active() && !writer.inFlight()) {
            for (int bank = 0; bank < session.tunes.size(); bank++) {
                if (session.writable(bank) && session.wantsTrims(bank)) {
                    trims.requestSoon((long) (now * 1000));
                    break;
                }
            }
        }
    }

    private void feedTrims(double[][][] read, double requestedAt) {
        boolean learning = KeepArmed.learnsTrims(learns, writer.keepArmed() != null);
        for (int i = 0; i < session.tunes.size(); i++) {
            Autotune tune = session.tunes.get(i);
            int bank = tune.trimBank - 1;
            if (!sameLoad) {
                session.trimsOnOtherLoad(i, learning);
            } else if (read == null) {
                session.trimsRead(i, null, requestedAt, learning);
            } else if (bank < 0 || bank >= read.length || read[bank].length != tune.ve.y.length
                    || Arrays.stream(read[bank]).anyMatch(row -> row.length != tune.ve.x.length)) {
                session.trimsDoNotFit(i, learning);
            } else {
                session.trimsRead(i, read[bank], requestedAt, learning);
            }
        }
    }

    public String trimStatus(int bank) {
        if (!session.trimsCounted()) {
            return "LTFT correction off";
        }
        if (!sameLoad) {
            return session.tunes.get(bank).reportsAppliedTrim() ? "VE override · using applied LTFT from samples"
                : "VE override · applied LTFT unavailable · no fuel removal";
        }
        if (session.trimsMismatch(bank)) {
            return "LTFT grid mismatch · no fuel removal";
        }
        return session.trimsFresh(bank) ? "Fresh LTFT" : "Waiting for fresh LTFT before removing fuel";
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
        rescue.add(frame, engine.liveWideband);
        guard.add(frame, engine.liveHeld, engine.liveAfterStart, engine.liveWideband);
    }

    void channels(java.util.Set<String> names) {
        rescue.channels(names);
    }

    public boolean rescueDetected(int bank) {
        return session.trimsCounted() && session.writable(bank) && rescue.unavailable == null
            && LeanRescue.triggers(rescue.samples(bank), Double.NEGATIVE_INFINITY);
    }

    public String rescueStatus() {
        if (!session.trimsCounted()) {
            return "";
        }
        if (rescue.unavailable != null) {
            return "LTFT monitoring unavailable · " + rescue.unavailable;
        }
        for (int bank = 0; bank < session.tunes.size(); bank++) {
            if (rescueDetected(bank)) {
                return "Negative LTFT offset by short-term correction · " + session.tunes.get(bank).ve.title;
            }
        }
        return "Monitoring negative trims";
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
