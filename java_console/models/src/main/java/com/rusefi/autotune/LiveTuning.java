package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;

import java.util.Arrays;
import java.util.List;

/**
 * Coordinates bank selection, safety checks and write confirmation for one live run. Each bank advances
 * independently, while cumulative limits use the fixed starting tune.
 */
public final class LiveTuning {
    public static final long CONFIRM_MILLIS = (long) (LiveWriter.CONFIRM_SECONDS * 1000);
    private final AutotuneEngine engine;
    private final LiveSession session;
    private final LiveGuard guard;
    private final LeanRescue rescue;
    private LiveWriter writer;
    private TrimClear clear;
    private volatile boolean uploadWaits;
    private String clearResult = "";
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
        Double learning = Autotune.setting(ini, baseline, "ltft_enabled");
        learns = learning != null && learning >= 0.5;
        detector = keepsDetector(ini, baseline, tables);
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

    static boolean keepsDetector(IniFileModel ini, ConfigurationImage baseline, List<Autotune> tables) {
        Double enabled = Autotune.setting(ini, baseline, "isTuningDetectorEnabled");
        Double mode = Autotune.setting(ini, baseline, "accelEnrichmentMode");
        Double closed = Autotune.setting(ini, baseline, "fuelClosedLoopCorrectionEnabled");
        Double coasting = Autotune.setting(ini, baseline, "coastingFuelCutEnabled");
        Double learning = Autotune.setting(ini, baseline, "ltft_enabled");
        boolean learns = learning != null && learning >= 0.5;
        // MAP prediction (mode 2) stays active while the detector is armed.
        return KeepArmed.of(tables, null) != null && enabled != null && enabled >= 0.5 && (learns || closed != null && closed >= 0.5
            || coasting != null && coasting >= 0.5 || mode != null && Math.abs(mode - 2) > 0.5);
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

    /** Optional for this run only. Both clocks must use the same monotonic seconds as tick. */
    public boolean enableRescue(ApplySequence.Ecu ecu, LiveTrims trims, java.util.function.DoubleSupplier clock,
                                java.util.function.BooleanSupplier runningOnLink) {
        if (clear != null || !writer.active() || writer.keepArmed() != null || !sameLoad || !session.trimsCounted()
                || trims == null || !trims.supportsClear() || rescue.unavailable != null) {
            return false;
        }
        clear = new TrimClear(ecu, session.tunes.size(), new TrimClear.Facts() {
            @Override
            public boolean on() {
                return writer.active() && !ecu.manualWrite() && ecu.connection() != null;
            }

            @Override
            public boolean running() {
                return running && runningOnLink.getAsBoolean();
            }

            @Override
            public boolean runningOnLink() {
                return !uploadWaits && runningOnLink.getAsBoolean();
            }

            @Override
            public boolean learns() {
                return learns;
            }

            @Override
            public boolean uploadWaits() {
                return uploadWaits;
            }
        }, clock, System::currentTimeMillis, trims::readBack, record -> {
            clearResult = record.refused ? clear.off() : record.cleared > 0 ? TrimClear.line(record)
                : "Trim clear unconfirmed. Check LTFT. " + (record.ended == null ? "" : record.ended);
        });
        return true;
    }

    public boolean clearing() {
        return clear != null && clear.busy();
    }

    public boolean giveWay() {
        return uploadWaits;
    }

    public String clearResult() {
        return clearResult;
    }

    public void interruptClear() {
        if (clear != null) {
            clear.stop();
        }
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
        uploadWaits = writer.inFlight() || writer.active() && writer.richerDue(now, engine.judgedTimes());
        if (clear != null && writer.active() && trims != null) {
            clear.tick();
            if (!uploadWaits && !clear.busy() && trims.readyToClear((long) (now * 1000))
                    && clear.maybeBegin(rescue, session.tunes, session::writable) && clear.busy()) {
                trims.clearing();
            }
        }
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

    private TrimDebt startMove;
    private double[][][] initialTrims;
    private byte[][] movedVe;
    private byte[][] startingFuel;

    /** Keep the first verified page for this run. A new session owns each subsequent Apply. */
    public void captureStartTrims(LiveTrims.AtStart trims) {
        if (writer == null && sameLoad && trims != null) {
            initialTrims = trims.page;
        }
    }

    /** Follow one confirmed move only. Arbitrary edits and ambiguous trim histories invalidate Restore. */
    public boolean followMove(ConfigurationImage before, ConfigurationImage ram, ApplyReview review,
                              ApplySequence sequence) {
        if (initialTrims == null || startMove != null || movedVe != null || clear != null
                || !review.usesTrimPage || !sequence.movesTrims() || !sequence.appliedToRam()
                || !sequence.wrote(ram) || !canRestore(before)
                || !Arrays.deepEquals(session.veBytes(before), review.plan.oldBytes())) {
            return false;
        }
        ConfigurationImage expected = before.clone();
        review.plan.write(expected);
        if (!Arrays.equals(expected.getContent(), ram.getContent())) {
            return false;
        }
        ConfigurationImage start = before.clone();
        session.restore(start);
        ConfigurationImage target = StartFuel.cleared(start, session.tunes, initialTrims, review);
        if (target == null) {
            return false;
        }
        byte[][] bytes = session.veBytes(target);
        if (Arrays.deepEquals(bytes, review.plan.oldBytes()) || Arrays.deepEquals(bytes, review.plan.newBytes())) {
            return false;
        }
        startingFuel = bytes;
        movedVe = session.veBytes(ram);
        return true;
    }

    public void rememberMove(TrimRecovery recovery, ConfigurationImage start) {
        if (writer != null) {
            throw new IllegalStateException("Capture the trim move before starting");
        }
        startMove = recovery.moveAtStart(start);
    }

    public enum RestoreMode { START, WITHOUT_TRIMS, START_FUEL, BLOCKED }

    public RestoreMode restoreMode(LiveTrims trims, long nowMillis) {
        if (movedVe != null) {
            return trims != null && trims.readyToClear(nowMillis) && TrimMove.within(trims.verified(), 0)
                ? RestoreMode.START_FUEL : RestoreMode.BLOCKED;
        }
        if (startMove == null) {
            return RestoreMode.START;
        }
        if (trims == null || !trims.readyToClear(nowMillis)) {
            return RestoreMode.BLOCKED;
        }
        for (Autotune tune : session.tunes) {
            int bank = tune.trimBank - 1;
            if (bank < 0 || bank >= startMove.flashTrims.length || startMove.flashTrims[bank].length != tune.ve.y.length
                    || Arrays.stream(startMove.flashTrims[bank]).anyMatch(row -> row.length != tune.ve.x.length)) {
                return RestoreMode.BLOCKED;
            }
        }
        switch (TrimMove.trims(startMove.flashTrims, trims.verified(), true)) {
            case CLEAR: return RestoreMode.START;
            case MOVED: return RestoreMode.WITHOUT_TRIMS;
            default: return RestoreMode.BLOCKED;
        }
    }

    private byte[][] withoutTrims(ConfigurationImage now) {
        ConfigurationImage free = now.clone();
        session.restore(free, startMove.trimFreeVe);
        ConfigurationImage edited = now.clone();
        session.restore(edited);
        for (int t = 0; t < session.tunes.size(); t++) {
            Autotune tune = session.tunes.get(t);
            double[][] trims = startMove.flashTrims[tune.trimBank - 1];
            for (int row = 0; row < tune.ve.y.length; row++) {
                for (int col = 0; col < tune.ve.x.length; col++) {
                    if (session.handEdited(t, row, col)) {
                        double value = tune.readVe(edited, row, col);
                        tune.writeVe(free, row, col, tune.withoutTrim(value, trims[row][col]));
                    }
                }
            }
        }
        return session.veBytes(free);
    }

    public boolean canRestore(ConfigurationImage image) {
        return !writer.active() && !writer.inFlight() && (movedVe == null
            ? writer.holdsLastWrite(image) && !session.holdsStart(image)
            : Arrays.deepEquals(movedVe, session.veBytes(image)));
    }

    public static final class RestoreCut {
        public final int cells;
        public final double largestFraction;

        private RestoreCut(int cells, double largestFraction) {
            this.cells = cells;
            this.largestFraction = largestFraction;
        }
    }

    /** Compare with the actual restore bytes, including any accepted hand edits. */
    public RestoreCut restoreCut(ConfigurationImage now) {
        return restoreCut(now, movedVe == null ? RestoreMode.START : RestoreMode.START_FUEL);
    }

    public RestoreCut restoreCut(ConfigurationImage now, RestoreMode mode) {
        ConfigurationImage restored = now.clone();
        if (mode == RestoreMode.START_FUEL) {
            session.restore(restored, startingFuel);
        } else if (mode == RestoreMode.WITHOUT_TRIMS) {
            session.restore(restored, withoutTrims(now));
        } else if (mode == RestoreMode.START) {
            session.restore(restored);
        } else {
            throw new IllegalStateException("Unverified LTFT");
        }
        int cells = 0;
        double largest = 0;
        for (Autotune tune : session.tunes) {
            Double[][] before = com.opensr5.ConfigurationImageGetterSetter.getArrayValues(tune.ve.field, now);
            Double[][] after = com.opensr5.ConfigurationImageGetterSetter.getArrayValues(tune.ve.field, restored);
            for (int row = 0; row < before.length; row++) {
                for (int col = 0; col < before[row].length; col++) {
                    if (before[row][col] > 0 && after[row][col] < before[row][col] - 1e-9) {
                        cells++;
                        largest = Math.max(largest, 1 - after[row][col] / before[row][col]);
                    }
                }
            }
        }
        return new RestoreCut(cells, largest);
    }

    public boolean restore(long nowMillis, ConfigurationImage current, LiveTrims trims, RestoreMode reviewed) {
        if (reviewed == RestoreMode.BLOCKED || reviewed != restoreMode(trims, nowMillis) || !canRestore(current)) {
            return false;
        }
        if (reviewed == RestoreMode.START_FUEL) {
            return writer.restore(nowMillis / 1000.0, startingFuel, "Restored starting fuel with cleared LTFT.");
        }
        return reviewed == RestoreMode.START ? writer.restore(nowMillis / 1000.0)
            : writer.restore(nowMillis / 1000.0, withoutTrims(current), "Restored VE without the returned trims.");
    }

    public boolean restore(double now) {
        return movedVe == null && startMove == null && writer != null && !writer.active() && !writer.inFlight() && writer.restore(now);
    }

    public boolean active() {
        return writer.active();
    }

    public boolean writing() {
        return active() && writer.state() != LiveWriter.State.PAUSED;
    }

    public boolean inFlight() {
        return writer.inFlight();
    }

    public void stop(String reason) {
        interruptClear();
        writer.stop(reason);
    }

    public boolean selected(int bank) {
        return session.writable(bank);
    }

    double pendingVe(int bank, int row, int column) {
        return writer == null ? Double.NaN : writer.pendingVe(bank, row, column);
    }

    double changePercent(int bank, int row, int column) {
        return session.fuelChange(bank, row, column) * 100;
    }

    String removalStop(int bank) {
        return session.removalStop(bank);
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

    public String diagnostics(LiveTrims trims) {
        StringBuilder lines = new StringBuilder();
        for (int i = 0; i < session.tunes.size(); i++) {
            lines.append(session.tunes.get(i).ve.title).append(selected(i) ? " · Live · " : " · Monitor · ")
                .append(trimStatus(i)).append(" · ").append(session.heldByTrim(i)).append(" held by LTFT\n");
        }
        if (clear == null) {
            lines.append("Automatic trim clearing off. ");
        }
        lines.append(rescueStatus());
        if (clear != null) {
            double[][][] read = trims == null ? null : trims.verified();
            for (TrimClear.Record record : clear.records()) {
                double[][] grid = read == null || record.bank > read.length ? null : read[record.bank - 1];
                lines.append("\n").append(TrimClear.detail(record, grid));
            }
        }
        return lines.toString();
    }

    public String rescueStatus() {
        if (clearing()) {
            return "Trim rescue · " + clear.step();
        }
        if (!clearResult.isEmpty()) {
            return clearResult;
        }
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
        return clear == null ? "Monitoring negative trims" : "Trim rescue enabled";
    }

    public boolean lean(int bank) {
        return guard.lean(bank, latest) && engine.liveWideband[bank] == null;
    }

    /** Use the lean reading's interpolation weights, independent of the cockpit crosshair. */
    public String leanBlock(int bank) {
        if (!lean(bank)) {
            return null;
        }
        if (!writing()) {
            return active() ? "writing is paused" : "live tuning stopped";
        }
        if (engine.liveReason == RejectReason.WARM_UP || engine.liveReason == RejectReason.FILTERED) {
            return engine.liveReason.text;
        }
        int[] point = guard.leanCell(bank);
        String reason = session.noMoreFuel(bank, point[0], point[1]);
        if (reason == null && guard.leanHeldByLocks(bank)) {
            return "the reading sits on locked cells";
        }
        return reason;
    }

    double dueShare(int bank, int row, int column, CellProposal cell) {
        if (writer == null || !active() || !selected(bank) || cell.weight <= 0 || cell.checking
                || cell.waitsForTrims() || cell.status != CellProposal.Status.LOW_DATA && cell.newVe == cell.oldVe) {
            return Double.NaN;
        }
        return session.dueShare(bank, row, column, cell);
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
