package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.VeAnalyzeFilter;
import com.opensr5.ini.VeAnalyzeMap;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * Entry point for VE analysis against one INI and working tune. Feed polls in acquisition order on one thread
 * and share immutable snapshots with the display. Preview and review leave the ECU unchanged. Explicit Apply
 * and live tuning use separate write sequences.
 */
public final class AutotuneSession {
    private final List<Autotune> tables = new ArrayList<>();
    private final List<VeAnalyzeFilter> filters = new ArrayList<>();
    private final Map<String, Double> thresholds = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final Set<String> channels;
    private final AutotuneEngine engine;
    private final IniFileModel ini;
    private final ConfigurationImage baseline;
    private final boolean trimsRequired;
    private LiveTrims liveTrims;
    private LiveTuning live;
    private Result finished;
    private Map<String, Double> latest = Collections.emptyMap();
    private Enrichment displayEnrichment = Enrichment.NONE;

    public Enrichment displayEnrichment() {
        return displayEnrichment;
    }

    public AutotuneSession(IniFileModel ini, ConfigurationImage image) {
        this.ini = ini;
        baseline = image.clone();
        trimsRequired = LtftTrims.correctionEnabled(ini, baseline);
        String unsupported = Autotune.unsupportedFirmware(ini);
        if (unsupported != null) {
            throw new IllegalArgumentException(unsupported);
        }
        Set<String> seen = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (VeAnalyzeMap map : ini.getVeAnalyzeMaps()) {
            if (Boolean.TRUE.equals(ExpressionEvaluator.evaluateBooleanExpression(map.getActiveCondition(), ini, image))
                    && seen.add(map.getTableName())) {
                Autotune table = new Autotune(ini, image, map);
                table.setLimits(Limits.DEFAULTS);
                table.setBandInForce(Limits.DEFAULTS.doneWithinPercent);
                tables.add(table);
            }
        }
        if (tables.isEmpty()) {
            throw new IllegalArgumentException("No active VE analysis map");
        }
        engine = new AutotuneEngine(ini, tables);
        Set<String> names = new LinkedHashSet<>();
        engine.channels(names);
        for (VeAnalyzeFilter filter : ini.getVeAnalyzeFilters()) {
            if (filter.isStandard()) {
                if ("std_Custom".equalsIgnoreCase(filter.getName())) {
                    continue;
                }
                throw new IllegalArgumentException("Unsupported filter " + filter.getName());
            }
            names.add(filter.getOutputChannel());
            filters.add(filter);
        }

        channels = names;
    }

    /** Keys for resolved output values, including expression channels and filter inputs. */
    public Set<String> channels() {
        return Collections.unmodifiableSet(channels);
    }

    /** The firmware updates this flag only while closed loop or coasting fuel cut is enabled. */
    public Boolean tuningNow() {
        Double closed = Autotune.setting(ini, baseline, "fuelClosedLoopCorrectionEnabled");
        Double cut = Autotune.setting(ini, baseline, "coastingFuelCutEnabled");
        double flag = AutotuneFrame.value(latest, "isTuningNow");
        if (!Double.isFinite(flag) || !(closed != null && closed >= .5 || cut != null && cut >= .5)) {
            return null;
        }
        return flag >= .5;
    }

    /** Filter changes apply to subsequent samples. Already queued engine points keep their verdict. */
    public void setFilterLimit(String name, double value) {
        requireOpen();
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("Expected a finite filter threshold");
        }
        for (VeAnalyzeFilter filter : filters) {
            if (filter.getName().equalsIgnoreCase(name) && filter.isUserAdjustable()) {
                thresholds.put(name, value);
                return;
            }
        }
        throw new IllegalArgumentException("Unknown or fixed filter " + name);
    }

    public static boolean passes(VeAnalyzeFilter rule, double reading, double threshold) {
        return Autotune.passes(rule, reading, threshold);
    }

    public boolean mapBased() {
        return tables.get(0).mapBased;
    }

    public String loadUnit() {
        return tables.get(0).loadUnit;
    }

    public double highLoadStart(Limits limits) {
        Autotune table = tables.get(0);
        return limits.start(table.ve.y, table.mapBased, table.loadUnit) * (table.mapBased ? table.ve.yRatio : 1);
    }

    /** Convert the operator's display units exactly once, keeping non-MAP thresholds separate. */
    public Limits withHighLoadStart(Limits limits, double shown) {
        Autotune table = tables.get(0);
        if (!Double.isFinite(shown)) {
            throw new IllegalArgumentException("Enter a high-load threshold in " + loadUnit());
        }
        if (!table.mapBased) {
            return limits.withHighLoadOther(shown, table.loadUnit);
        }
        double kpa = Limits.enteredKpa(shown, table.ve.yRatio);
        Limits.check(Limits.HIGH_LOAD_LABEL, Limits.highLoadKpaProblem(kpa, table.ve.yRatio, table.loadUnit));
        return limits.withHighLoadKpa(kpa);
    }

    /** Recalculate offers from existing evidence. Future samples use the new gates. */
    public void setLimits(Limits limits, boolean waitForWarm) {
        requireOpen();
        for (Autotune table : tables) {
            table.setLimits(limits);
            table.setBandInForce(limits.doneWithinPercent);
        }
        engine.waitForWarm = waitForWarm;
        displayEnrichment = displayEnrichment.withWaitSetting(waitForWarm);
    }

    public String describeLimits(Limits limits) {
        return limits.stepText() + ", " + limits.sessionText() + ", high load from "
            + Limits.number(highLoadStart(limits)) + " " + loadUnit() + ", " + limits.bandText();
    }

    public String highLoadRows() {
        Autotune table = tables.get(0);
        return table.highLoadRowsText(table.limits());
    }

    /** Keep only the reversion fuel ledger across a rebuild on the same ECU and firmware. */
    public void inheritFlaggedFuel(AutotuneSession previous, boolean requireSameVe) {
        if (previous == null || !java.util.Objects.equals(ini.getSignature(), previous.ini.getSignature())) {
            return;
        }
        for (Autotune source : previous.tables) {
            Autotune target = matchingTable(source);
            if (target != null && (!requireSameVe || java.util.Arrays.deepEquals(source.ve.values, target.ve.values))) {
                target.restoreFlaggedFuel(source.flaggedFuel());
            }
        }
    }

    private Autotune matchingTable(Autotune source) {
        for (Autotune target : tables) {
            if (target.ve.field.getName().equals(source.ve.field.getName())
                    && java.util.Arrays.equals(target.ve.x, source.ve.x)
                    && java.util.Arrays.equals(target.ve.y, source.ve.y)) {
                return target;
            }
        }
        return null;
    }

    /** Called once after RAM confirmation for both plain Apply and trim moves. */
    public void recordAppliedFuel(ApplyReview review) {
        for (ApplyPlan.Table table : review.plan.tables) {
            Autotune target = matchingTable(table.tune);
            if (target != null) {
                table.recordFlaggedFuel(target);
            }
        }
    }

    /** Both images are from the same INI and connection. Only accept edits already confirmed in RAM. */
    public boolean acceptEdit(ConfigurationImage before, ConfigurationImage image) {
        requireOpen();
        List<String> names = new ArrayList<>();
        List<String> targets = new ArrayList<>();
        List<String> axes = new ArrayList<>();
        for (Autotune tune : tables) {
            names.add(tune.ve.field.getName());
            targets.add(tune.targetField());
            com.opensr5.ini.TableModel table = ini.getTable(tune.map.getTableName());
            if (table != null) {
                axes.add(table.getXBinsConstant());
                axes.add(table.getYBinsConstant());
            }
        }
        TuneChange change = TuneChange.of(ini, names, targets, axes, before, image);
        if (change.clearedBy != null || change.structuralBy != null || live != null && !live.acceptEdit(image)) {
            return false;
        }
        double since = engine.beforeEdit();
        for (Autotune tune : tables) {
            if (change.keptGroups.contains(TuneChange.TARGET_TABLE)) {
                tune.targetEdited(ini, image);
            }
            if (change.veChanged) {
                tune.rememberLockedFits(trimsRequired);
                tune.handEdited(image);
                tune.editReached(since);
            }
        }
        System.arraycopy(image.getContent(), 0, baseline.getContent(), 0, image.getSize());
        return true;
    }

    /** Keep collected preview readings across a temporary loss of RAM synchronization. */
    public boolean resumePreview(ConfigurationImage image, boolean requireSameTune) {
        if (live != null || finished != null || image.getSize() != baseline.getSize()
                || snapshot().tables.stream().noneMatch(table -> table.cells.stream().anyMatch(cell -> cell.hits > 0))) {
            return false;
        }
        if (matches(image)) {
            engine.beforeEdit();
        } else if (requireSameTune || !acceptEdit(baseline, image)) {
            return false;
        }
        if (liveTrims != null) {
            liveTrims.disconnect();
        }
        latest = Collections.emptyMap();
        return true;
    }

    /** Undelayed positions in the bank's display units, without evaluating proposals. */
    public double rpm(int bank) {
        return tables.get(bank).ve.xValue(latest);
    }

    public double load(int bank) {
        return tables.get(bank).ve.yValue(latest);
    }

    /** Current sensor reading for the dashboard only, independent of delayed sample alignment. */
    public double readout(int bank) {
        return engine.liveWideband[bank] == null ? tables.get(bank).shownReading(latest) : Double.NaN;
    }

    /** A detached copy for the pre-start review, refreshed after target edits. */
    public static final class Target {
        public final String title;
        public final String field;
        public final Double[][] values;

        private Target(Autotune table) {
            title = table.ve.title;
            field = table.targetField();
            values = java.util.Arrays.stream(table.targetValues()).map(Double[]::clone).toArray(Double[][]::new);
        }
    }

    public List<Target> targets() {
        List<Target> targets = new ArrayList<>();
        for (Autotune table : tables) {
            if (table.stopMessage() == null) {
                targets.add(new Target(table));
            }
        }
        return targets;
    }

    public boolean keepsDetector() {
        return LiveTuning.keepsDetector(ini, baseline, tables);
    }

    public String rescueBlocker() {
        if (liveTrims == null || !liveTrims.supportsClear()) {
            return "Rescue requires LTFT correction and a matching trim page and load axis.";
        }
        if (keepsDetector()) {
            return "Rescue is disabled while the tuning detector suspends corrections.";
        }
        return new LeanRescue(ini, tables).unavailable;
    }

    public void setLocked(int bank, int row, int column, boolean locked) {
        requireOpen();
        tables.get(bank).setLocked(row, column, locked);
    }

    public LiveTuning beginLive(boolean[] selected) {
        requireOpen();
        if (live != null) {
            throw new IllegalStateException("Live tuning already started");
        }
        live = new LiveTuning(engine, tables, selected, ini, baseline);
        engine.requireWidebandValidity = true;
        live.channels(channels);
        if (MapChannels.declared(ini, "isTuningNow") != null) {
            channels.add("isTuningNow");
        }
        return live;
    }

    /** Call once per live connection before subscribing. Returns null with correction disabled. */
    public LiveTrims enableLiveTrims() {
        requireOpen();
        if (liveTrims == null && LtftTrims.correctionEnabled(ini, baseline)) {
            liveTrims = new LiveTrims(ini, baseline, tables);
        }
        return liveTrims;
    }

    public ApplyReview review(Map<Integer, ConfigurationImage> workingPages) {
        if (liveTrims != null) {
            return liveTrims.review();
        }
        return ApplyReview.create(ini, baseline, tables, workingPages);
    }

    public ApplyReview selectedReview(boolean[] selected) {
        requireOpen();
        ApplyReview all = review(Collections.emptyMap());
        return all.refusal == null ? ApplyReview.plan(baseline, tables, all.trims, selected) : all;
    }

    public String applyProblem(ApplyReview review) {
        if (engine.collectingPending()) {
            return "Wait for the last collected readings to be judged.";
        }
        if (review.refusal != null) {
            return review.refusal;
        }
        if (review.learnedCells() == 0 || !review.plan.changesVe()) {
            return "No supported changes from ride data in the selected banks.";
        }
        for (ApplyPlan.Table bank : review.plan.tables) {
            if (bank.selected && bank.tune.stopMessage() != null) {
                return bank.tune.stopMessage();
            }
        }
        return null;
    }

    public TrimRecovery recovery(java.nio.file.Path directory, String id) {
        return new TrimRecovery(directory, id, ini.getSignature(), tables);
    }

    public ApplySequence apply(ApplyReview shown, boolean[] selected, ApplySequence.Ecu link, double now,
                               TrimRecovery recovery) throws java.io.IOException {
        requireOpen();
        ApplyReview current = selectedReview(selected);
        String problem = applyProblem(current);
        if (problem != null || !shown.sameProposal(current)
                || link.connection() == null || !matches(link.working()) || !matches(link.ram())) {
            throw new IllegalStateException(problem == null ? "Review the current tune again." : problem);
        }
        if (current.usesTrimPage) {
            if (recovery == null || liveTrims == null) {
                throw new IllegalStateException("No recovery file for this connection.");
            }
            return recovery.start(current, link, now);
        }
        ApplySequence sequence = new ApplySequence(current.plan, link);
        sequence.start(now);
        return sequence;
    }

    private boolean matches(ConfigurationImage image) {
        return image != null && java.util.Arrays.equals(baseline.getContent(), image.getContent());
    }

    private void requireOpen() {
        if (finished != null) {
            throw new IllegalStateException("Autotune session is finished");
        }
    }

    /** Called synchronously once per judged point per table, possibly several frames after ingestion. */
    public void setListener(Consumer<Decision> listener) {
        Objects.requireNonNull(listener);
        engine.setListener(point -> {
            for (int i = 0; i < tables.size(); i++) {
                listener.accept(new Decision(tables.get(i).ve.field.getName(), point, i));
            }
        });
    }

    /**
     * Time is in seconds. The caller may reuse the map immediately. Missing values stay missing.
     * Feed uncollected frames during a pause to maintain sensor timing without learning from them.
     */
    public void add(double time, Map<String, Double> values, boolean collecting) {
        requireOpen();
        if (!Double.isFinite(time)) {
            throw new IllegalArgumentException("Expected a finite timestamp");
        }
        Map<String, Double> frame = new HashMap<>();
        for (String channel : channels) {
            Double value = values.get(channel);
            if (value != null && Double.isFinite(value)) {
                frame.put(channel, value);
            }
        }
        boolean pass = true;
        for (VeAnalyzeFilter filter : filters) {
            double value = AutotuneFrame.value(frame, filter.getOutputChannel());
            if (!passes(filter, value, filter.isUserAdjustable()
                    ? thresholds.getOrDefault(filter.getName(), filter.getDefaultValue()) : filter.getDefaultValue())) {
                pass = false;
                break;
            }
        }
        int ignored = engine.ignoredFrames;
        AutotuneFrame sample = new AutotuneFrame(time, frame, collecting, pass);
        engine.add(sample);
        if (engine.ignoredFrames == ignored) {
            latest = frame;
            displayEnrichment = displayEnrichment.next(tables.get(0).enrichment(frame).withWaitSetting(engine.waitForWarm));
            if (live != null) {
                live.sample(sample);
            }
            if (liveTrims != null) {
                liveTrims.frame(new AutotuneFrame(time, new HashMap<>(values), collecting, pass));
            }
        }
    }

    /** Read current evidence without prematurely judging points awaiting wideband readings. */
    public Result snapshot() {
        return finished == null ? new Result(engine, tables, latest, live, trimsRequired) : finished;
    }

    /** Flush the delay buffer once and close the session to further input. */
    public Result finish() {
        if (finished == null) {
            engine.finish();
            finished = new Result(engine, tables, latest, live, trimsRequired);
        }
        return finished;
    }

    public static final class Decision {
        public final String table;
        public final double time;
        public final double seconds;
        public final double alignedLambda;
        public final boolean collecting;
        public final boolean reversion;
        /** Null when the sample passed the table checks. */
        @Nullable public final RejectReason rejection;

        private Decision(String table, AutotuneEngine.Judged point, int index) {
            this.table = table;
            time = point.time;
            seconds = point.seconds;
            alignedLambda = point.lambda[index];
            collecting = point.collecting;
            reversion = point.reversion[index];
            rejection = point.verdict[index];
        }
    }

    public static final class Result {
        public final List<Table> tables;
        public final int ignoredFrames;
        public final boolean sharedAxes;
        public final int pendingFrames;

        private Result(AutotuneEngine engine, List<Autotune> sources, Map<String, Double> latest, LiveTuning live, boolean trimsRequired) {
            List<Table> copies = new ArrayList<>();
            for (int i = 0; i < sources.size(); i++) {
                copies.add(new Table(sources.get(i), latest, engine.judgedTime(i), live, i, trimsRequired));
            }
            tables = Collections.unmodifiableList(copies);
            ignoredFrames = engine.ignoredFrames;
            sharedAxes = sources.size() == 2 && sources.get(0).ve.sameCells(sources.get(1).ve)
                && java.util.Objects.equals(copies.get(0).loadUnit, copies.get(1).loadUnit);
            pendingFrames = engine.pending();
        }
    }

    public static final class Table {
        public final double rpm, load, loadRatio;
        public final String loadUnit;
        public final String name;
        public final String title;
        public final int rows;
        public final int columns;
        /** Live position follows the newest poll independently of delayed analysis. */
        public final int liveRow;
        public final int liveColumn;
        /** Readings and verdict of the most recently judged point in the INI display units. */
        public final double judgedTime;
        public final double effectiveTarget, leanBand, richBand;
        public final double measured;
        public final double target;
        public final double ego;
        @Nullable public final RejectReason rejection;
        @Nullable public final String stopMessage;
        public final Map<RejectReason, Double> rejectedSeconds;
        /** Row-major order in the tune's storage coordinates. */
        public final List<Cell> cells;

        public Cell cell(int row, int column) {
            if (row < 0 || row >= rows || column < 0 || column >= columns) {
                throw new IndexOutOfBoundsException();
            }
            return cells.get(row * columns + column);
        }

        private static int nearest(Double[] bins, double value) {
            if (!Double.isFinite(value) || Autotune.offTable(bins, value)) {
                return -1;
            }
            TableRebin.Bin bin = TableRebin.bin(value, bins);
            return bin.index + (bin.fraction >= 0.5 ? 1 : 0);
        }

        Table(Autotune source, Map<String, Double> latest, double time, LiveTuning live, int bank) {
            this(source, latest, time, live, bank, false);
        }

        private Table(Autotune source, Map<String, Double> latest, double time, LiveTuning live, int bank, boolean trimsRequired) {
            title = source.ve.title;
            rpm = source.ve.xValue(latest);
            load = source.ve.yValue(latest);
            loadRatio = source.ve.yRatio;
            loadUnit = source.loadUnit;
            rows = source.ve.y.length;
            columns = source.ve.x.length;
            liveRow = nearest(source.ve.y, load);
            effectiveTarget = source.enrichment.effective(source.desired);
            leanBand = liveRow < 0 ? Double.NaN : source.doneWithin(liveRow, 1, source.limits());
            richBand = liveRow < 0 ? Double.NaN : source.doneWithin(liveRow, -1, source.limits());
            liveColumn = nearest(source.ve.x, rpm);
            judgedTime = time;
            measured = Double.isFinite(time) ? source.measured : Double.NaN;
            target = Double.isFinite(time) ? source.desired : Double.NaN;
            ego = Double.isFinite(time) ? source.ego : Double.NaN;
            rejection = source.reason;
            name = source.ve.field.getName();
            stopMessage = source.stopMessage();
            Map<RejectReason, Double> rejected = new EnumMap<>(RejectReason.class);
            for (RejectReason reason : RejectReason.values()) {
                double seconds = source.rejectSeconds[reason.ordinal()];
                if (seconds > 0) {
                    rejected.put(reason, seconds);
                }
            }
            rejectedSeconds = Collections.unmodifiableMap(rejected);
            List<Cell> copies = new ArrayList<>();
            String removalStop = live == null ? null : live.removalStop(bank);
            for (int row = 0; row < source.ve.y.length; row++) {
                for (int col = 0; col < source.ve.x.length; col++) {
                    CellProposal proposal = live == null ? source.shownProposal(row, col) : live.proposal(bank, row, col);
                    copies.add(new Cell(source, row, col, removalStop, proposal,
                        live == null ? 0 : live.changePercent(bank, row, col),
                        live == null ? Double.NaN : live.dueShare(bank, row, col, proposal),
                        live == null ? Double.NaN : live.pendingVe(bank, row, col), trimsRequired));
                }
            }
            cells = Collections.unmodifiableList(copies);
        }
    }

    public static final class Cell {
        public final int row;
        public final int column;
        public final double x;
        public final double y;
        public final int hits;
        public final boolean locked;
        public final boolean lugOnly;
        public final double errorPercent;
        public final boolean errorAtEdge;
        /** Share of accepted reversion-like readings worth calling out in the display. */
        public final double flaggedShare;
        public final double flaggedFuelPercent;
        public final double steadySeconds;
        public final boolean dataCleared;
        public final boolean measuringAgain;
        public final double bandPercent;
        /** Full blend weight is independent of the writer's scheduling rules. */
        public final double fullWeight;
        public final boolean highLoad;
        public final boolean guarded;
        public final double stepLimitPercent;
        public final boolean checking;
        @Nullable public final String removalStop;
        /** Confirmed fuel difference from Start. Pending writes are excluded. */
        public final double changePercent;
        /** Fraction of the full evidence weight used for this correction. */
        public final double confidence;
        /** Live evidence relative to the hold threshold. This does not imply an upload. */
        public final double dueShare;
        /** VE sent to Tuning and awaiting RAM confirmation, or NaN. */
        public final double pendingVe;

        public double displayedVe() {
            return Double.isFinite(pendingVe) ? pendingVe : proposal.newVe;
        }

        public double displayedChangePercent() {
            return Double.isFinite(pendingVe) && proposal.effectiveVe > 0
                ? (pendingVe / proposal.effectiveVe - 1) * 100 : proposal.offeredPercent;
        }

        public final double lockedFitVe;
        public final boolean fitBeforeEdit;
        public final double lockedErrorPercent;
        public final CellProposal proposal;

        Cell(Autotune source, int row, int column, String removalStop, CellProposal proposal,
             double changePercent, double dueShare) {
            this(source, row, column, removalStop, proposal, changePercent, dueShare, Double.NaN, false);
        }

        private Cell(Autotune source, int row, int column, String removalStop, CellProposal proposal,
                     double changePercent, double dueShare, double pendingVe, boolean trimsRequired) {
            this.pendingVe = pendingVe;
            this.dueShare = dueShare;
            this.row = row;
            this.column = column;
            x = source.ve.x[column];
            y = source.ve.y[row];
            hits = source.hits(row, column);
            locked = source.isLocked(row, column);
            boolean knownTrim = locked && (!trimsRequired || source.hasTrims());
            Autotune.LockedFit fit = knownTrim
                ? source.lockedFit(row, column, source.trim(row, column), source.limits()) : null;
            lockedFitVe = fit != null ? fit.ve : knownTrim ? source.priorFit(row, column) : Double.NaN;
            fitBeforeEdit = fit == null && Double.isFinite(lockedFitVe);
            lockedErrorPercent = fit == null || fit.edge != 0 ? Double.NaN : fit.reads;
            lugOnly = proposal.status == CellProposal.Status.NO_DATA && source.lugOnly(row, column);
            double since = source.measuredSinceWritePercent(row, column, proposal.trim);
            double flagged = source.flaggedShare(row, column);
            flaggedShare = flagged >= Autotune.FLAGGED_NOTE_SHARE ? flagged : 0;
            double ratio = source.flaggedFuel(row, column);
            flaggedFuelPercent = ratio > 1 && proposal.oldVe * (1 - 1 / ratio) > source.grid() + 1e-9
                ? 100 * (ratio - 1) : 0;
            steadySeconds = source.secondsSinceChange(row, column);
            dataCleared = source.dataCleared(row, column);
            measuringAgain = source.measuredAgain(row, column);
            errorPercent = measuringAgain ? Double.NaN
                : Double.isFinite(since) ? since : proposal.weight >= Autotune.MIN_WEIGHT ? proposal.needPercent : Double.NaN;
            errorAtEdge = Double.isFinite(errorPercent) && (Double.isFinite(since)
                ? source.stats.freshSummary(row, column).edge() : source.dataEdge(row, column, proposal)) != 0;
            bandPercent = 100 * source.doneWithin(row, Double.isFinite(errorPercent) ? errorPercent / 100 : 0, source.limits());
            this.changePercent = changePercent;
            this.proposal = proposal;
            fullWeight = source.fullWeight(proposal.needPercent / 100);
            confidence = Math.min(1, proposal.weight / fullWeight);
            highLoad = source.highLoad[row];
            guarded = source.guardedRows(source.limits())[row];
            boolean leaner = proposal.needPercent < 0;
            Limits limits = source.limits();
            stepLimitPercent = 100 * (leaner ? limits.maxStepDown(highLoad) : limits.maxStepUp(highLoad));
            checking = proposal.checking || source.waitsForReadingsSinceWrite(row, column, proposal, limits);
            this.removalStop = leaner ? removalStop : null;
        }
    }
}
