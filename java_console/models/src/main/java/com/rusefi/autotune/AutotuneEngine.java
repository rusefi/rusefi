package com.rusefi.autotune;

import com.opensr5.ini.IniFileModel;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Judges operating points from frames in time order, whatever their source and rate. An operating point at
 * time t is judged once frames up to t plus the wideband delay and the steadiness look-ahead exist: everything
 * but lambda is taken at t, lambda at t + d interpolated between the two frames around it. Each judged point
 * stands for the time since the previous frame. A pause longer than {@link #MAX_GAP} ends the history, and the
 * engine must prove steady running again after it. Where exhaust reversion is checked ({@link ReversionGate}),
 * a point also waits for the raw trace around its reading and for its neighbours' evidence.
 * <p>
 * [tag:ve_delay_per_table] Each table has its own delay model ({@link DelayModel}, the standard unless
 * {@link #setDelayModel} gives another) and its own progress: a table aligns and judges a point as soon as its own
 * reading and its own look-ahead are in, and never waits for another table's. The steps shared by all tables (the
 * rates, the history) do not depend on any delay. Engine-wide counts take each point once, from the first table that
 * judges it; with equal models every table judges every point at the same frame, as one shared pass did. Each table
 * has its own judged time ({@link #judgedTime(int)}), the newest point it judged, so that what is decided from a
 * table's data runs on that table's own clock. A point keeps the look-ahead and the hold of the model it was paired
 * with, also when the model changes before the point is judged.
 */
final class AutotuneEngine {
    static final double MAX_GAP = 0.25;
    static final double HISTORY_SECONDS = 2;
    /**
     * The wideband reports valid before its heater reaches temperature: the logs show its first readings stuck
     * near 0.69 and the sensor at its 780 C working point about 0.8 s after isValid turns on.
     */
    static final double WIDEBAND_READY_SECONDS = 1.0;
    /** After a pause or the first frame, nothing is known about what happened; this covers holds and readiness. */
    static final double SETTLE_SECONDS = Math.max(1.0, WIDEBAND_READY_SECONDS);
    /** Lean exhaust from cut or skipped cycles and enrichment tails clear within this after the condition ends. */
    static final double HOLD_SECONDS = 0.6;
    /** A condition starting this soon after the point already blurs its reading. */
    static final double LEAD_SECONDS = DelayModel.MIN_LOOK_AHEAD;
    static final double RATE_WINDOW = 0.12;
    static final double LOAD_RATE = 45;
    static final double TPS_RATE = 30;
    /**
     * Above the reference's 800 rpm/s so that ordinary dyno pulls of up to 1000 rpm/s are learned: the delayed lambda
     * reading follows the operating point, and in simulation such pulls land within 1 % also with the wideband 50 ms
     * off the delay in use (VeLiveSessionTest); at 1500 rpm/s that margin shrinks to about 30 ms, so faster pulls stay
     * out. Shifts, clutch flares and throttle blips stay out through the RPM, load and TPS rates and the wall-film
     * wait, and through the torque-reduction flags while the ECU cuts torque.
     */
    static final double RPM_RATE = 1200;
    static final double STEADY_AFTER = 0.30;
    /**
     * Fuel film on the port walls settles over engine cycles: after a fuel cut the dry walls take fuel and the exhaust
     * reads lean, and a load or throttle step wets or dries them. Points this many cycles after either are not
     * learned in cells outside {@link Autotune#filmFreeRows}, whatever they read, so a lean reading is held off no
     * longer than a rich one.
     */
    static final double SETTLE_CYCLES = 12;
    /**
     * The load must also have stayed within this share over the settle window: the film follows the load with a lag
     * of a few cycles, so its error grows with how far the load moved within the window, at any RPM. A slow ramp
     * below {@link #LOAD_RATE}, such as the manifold filling after the throttle opened, counts too. 10 %, not less: a
     * V-twin's MAP pulses by about 1 kPa from frame to frame at 40 to 50 kPa on a steady engine, and a 5 % band set
     * aside about a third of such running time; a sharp load step stays an event through {@link #LOAD_RATE}.
     */
    static final double LOAD_SETTLE = 0.10;
    /** The settle window in seconds at most: at idle the cycles are long, and history covers only a few seconds. */
    static final double SETTLE_MAX_SECONDS = 1.5;
    static final double STEADY_BEFORE = 0.10;
    /** Slower polling than this cannot see short cuts and shifts, and its lambda brackets get too wide. */
    static final double MAX_STEP = 0.15;
    static final double FILM_WINDOW = 0.25;
    static final double FILM_HOLD = 0.10;
    static final double FILM_SHARE = 0.03;
    static final double FILM_MG = 1.0;
    static final double MIN_FUEL_MG = 1.0;
    private static final int STEP_SAMPLES = 9;
    private static final int TRIM_BATCH = 64;
    private static final int CUT = Arrays.asList(SampleGates.HELD).indexOf(RejectReason.FUEL_CUT);

    final SampleGates gates;
    final List<Autotune> tunes;
    /** Harness seam: the RPM rate above which a point counts as transient. */
    double rpmRateForHarness = RPM_RATE;
    private final Wideband[] widebands;
    /** Per cylinder, null where reversion is not checked. */
    @Nullable
    final ReversionGate[] reversion;
    private final String rpmChannel;
    private final List<Point> history = new ArrayList<>();
    /** Harness seam: how far the history reaches back before the oldest point a table has not judged yet. */
    double historySecondsForUnitTest = HISTORY_SECONDS;
    /** First point whose rates are not known yet. */
    private int rateNext;
    /**
     * Per table (one lane when there is none): the delay model, the first point whose wideband reading is not
     * aligned yet, and the first point not judged yet.
     */
    private final DelayModel[] models;
    private final int[] alignNext;
    private final int[] judgeNext;
    /** Per table, whether its progress stopped in the current pass. */
    private final boolean[] stopped;
    /** Per cylinder, the reversion check's correction and implied VE at the reading time of the table it checks. */
    private final double[] factors;
    private final double[] implied;
    private double segmentStart = Double.NaN;
    private double lastTime = Double.NEGATIVE_INFINITY;
    private final double[] lastActive = new double[SampleGates.HELD.length];
    private final double[] steps = new double[STEP_SAMPLES];
    private int stepCount;
    /** Collected seconds per engine-wide reason; points that pass are in {@link #passedSeconds}. */
    final double[] rejectSeconds = new double[RejectReason.values().length];
    double collectedSeconds;
    double passedSeconds;
    /**
     * [tag:ve_lug_filter] Of {@link #passedSeconds}, the points a table refused as lugging readings
     * ({@link RejectReason#LUGGING}, a reason of the tables): counted once per point, for the summary only.
     */
    double luggingSeconds;
    /** Time of the newest point any table judged; NaN before the first. */
    double judgedTime = Double.NaN;
    /** Per table, the time of the newest point that table judged; NaN before its first. */
    private final double[] judgedTimes;
    int ignoredFrames;
    /** What the latest frame looks like now, before it can be judged. */
    @Nullable
    RejectReason liveReason = RejectReason.DATA_GAP;
    final RejectReason[] liveWideband;
    /** Conditions of the latest frame over {@link SampleGates#HELD}, active or held off. */
    int liveHeld;
    boolean liveAfterStart;
    /**
     * [tag:ve_wait_for_warm] The operator's setting "Wait for warm-up enrichment to end" (on by default): a frame whose
     * tune adds warm-up enrichment ({@link SampleGates#warmUp}) is learned for no table, {@link RejectReason#WARM_UP}.
     * A plain test of each frame as it comes, with the value the setting has then; nothing is held off after it ends.
     */
    boolean waitForWarm = true;
    boolean requireWidebandValidity;
    @Nullable
    private Consumer<Judged> listener;

    AutotuneEngine(IniFileModel ini, List<Autotune> tunes) {
        this.tunes = tunes;
        gates = new SampleGates(ini);
        widebands = new Wideband[tunes.size()];
        for (int i = 0; i < widebands.length; i++) {
            widebands[i] = new Wideband(ini, tunes.get(i));
        }
        liveWideband = new RejectReason[tunes.size()];
        int lanes = Math.max(1, tunes.size());
        models = new DelayModel[lanes];
        Arrays.fill(models, DelayModel.DEFAULT);
        alignNext = new int[lanes];
        judgeNext = new int[lanes];
        stopped = new boolean[lanes];
        judgedTimes = new double[lanes];
        Arrays.fill(judgedTimes, Double.NaN);
        factors = new double[tunes.size()];
        implied = new double[tunes.size()];
        if (ReversionGate.appliesTo(ini) && !tunes.isEmpty()) {
            reversion = new ReversionGate[tunes.size()];
            for (int c = 0; c < reversion.length; c++) {
                reversion[c] = new ReversionGate(tunes.get(c).rails);
            }
        } else {
            reversion = null;
        }
        rpmChannel = gates.rpm != null ? gates.rpm : tunes.isEmpty() ? null : tunes.get(0).ve.xChannel;
    }

    void channels(Set<String> names) {
        gates.channels(names);
        for (Autotune tune : tunes) {
            tune.channels(names);
        }
        for (Wideband wideband : widebands) {
            wideband.channels(names);
        }
    }

    /** Short names of the checks this firmware or tune cannot supply, for "not available". */
    List<String> unavailable() {
        List<String> missing = gates.unavailable();
        for (Wideband wideband : widebands) {
            if (wideband.valid == null) {
                missing.add("wideband ready flag");
                break;
            }
        }
        return missing;
    }

    void setListener(@Nullable Consumer<Judged> listener) {
        this.listener = listener;
    }

    /** The standard delay {@link DelayModel#DEFAULT}: d = transport plus response, in engine cycles. */
    static double delay(double rpm) {
        return DelayModel.DEFAULT.delay(rpm);
    }

    /** The delay a table pairs its points with. */
    double delay(int table, double rpm) {
        return models[table].delay(rpm);
    }

    DelayModel delayModel(int table) {
        return models[table];
    }

    /**
     * Gives a table its delay model. Points the table has aligned keep their reading, look-ahead and hold; the next ones
     * pair with this model. Data already learned is kept.
     * @throws IllegalArgumentException for a model outside {@link DelayModel#allowed}
     */
    void setDelayModel(int table, DelayModel model) {
        String why = DelayModel.allowed(Objects.requireNonNull(model));
        if (why != null) {
            throw new IllegalArgumentException(model + ": " + why);
        }
        models[table] = model;
    }

    /** For tests: the time of the newest point the table paired with its reading; NaN when the history holds none. */
    double alignedTimeForUnitTest(int table) {
        return alignNext[table] > 0 ? history.get(alignNext[table] - 1).time : Double.NaN;
    }

    /** The time of the newest point the table judged; NaN before its first. */
    double judgedTime(int table) {
        return judgedTimes[table];
    }

    /**
     * Per table, {@link #judgedTime(int)}: a copy, so that frames handed over later do not move what a caller already
     * took.
     */
    double[] judgedTimes() {
        return Arrays.copyOf(judgedTimes, tunes.size());
    }

    void add(AutotuneFrame frame) {
        if (!(frame.time > lastTime)) {
            ignoredFrames++;
            return;
        }
        if (!history.isEmpty() && frame.time - lastTime > MAX_GAP) {
            endSegment(true);
        }
        if (history.isEmpty()) {
            segmentStart = frame.time;
            Arrays.fill(lastActive, Double.NEGATIVE_INFINITY);
            stepCount = 0;
            for (Wideband wideband : widebands) {
                wideband.validSince = Double.NaN;
            }
        }
        double step = history.isEmpty() ? 0 : frame.time - lastTime;
        if (step > 0) {
            steps[stepCount % STEP_SAMPLES] = step;
            stepCount++;
        }
        int active = gates.activeMask(frame);
        int held = 0;
        for (int i = 0; i < lastActive.length; i++) {
            if ((active & (1 << i)) != 0) {
                lastActive[i] = frame.time;
            }
            if (frame.time - lastActive[i] < HOLD_SECONDS) {
                held |= 1 << i;
            }
        }
        Point point = new Point(frame, rpmChannel, gates, step, medianStep(), segmentStart, active, held, widebands.length,
            models.length, lastActive.clone());
        point.warmUp = waitForWarm && gates.warmUp(frame);
        point.lastCut = lastActive[CUT];
        for (int c = 0; c < widebands.length; c++) {
            widebands[c].read(frame, point, c, requireWidebandValidity);
        }
        if (reversion != null) {
            for (int c = 0; c < reversion.length; c++) {
                Autotune tune = tunes.get(c);
                reversion[c].setStep(point.stepMedian);
                reversion[c].add(point.sensorRaw[c], tune.stft(frame.values),
                    point.rpm, tune.storedLoad(frame.values));
            }
        }
        for (Autotune tune : tunes) {
            tune.newestFrame(frame.values);
        }
        history.add(point);
        lastTime = frame.time;
        updateLive(point);
        process(false, false);
    }

    /** Judges what the frames so far allow, as at the end of a log. */
    void finish() {
        if (!history.isEmpty()) {
            endSegment(false);
        }
    }

    /** Points still waiting for later frames, in the table that is furthest behind. */
    int pending() {
        return history.size() - min(judgeNext);
    }

    /** A collected point still waits for later frames, so the tables may still change. */
    boolean collectingPending() {
        for (int i = min(judgeNext); i < history.size(); i++) {
            if (history.get(i).frame.collecting) {
                return true;
            }
        }
        return false;
    }

    int historySize() {
        return history.size();
    }

    /**
     * The frames of the history, oldest first, for an engine built again over the same live data to go on from
     * instead of starting as after a pause.
     */
    List<AutotuneFrame> historyFrames() {
        List<AutotuneFrame> frames = new ArrayList<>(history.size());
        for (Point point : history) {
            frames.add(point.frame);
        }
        return frames;
    }

    double beforeEdit() {
        if (!history.isEmpty()) {
            endSegment(true);
        }
        return lastTime;
    }

    private void endSegment(boolean gap) {
        process(true, gap);
        history.clear();
        if (reversion != null) {
            for (ReversionGate gate : reversion) {
                gate.clear();
            }
        }
        rateNext = 0;
        Arrays.fill(alignNext, 0);
        Arrays.fill(judgeNext, 0);
    }

    private static int min(int[] values) {
        int min = values[0];
        for (int value : values) {
            min = Math.min(min, value);
        }
        return min;
    }

    private double medianStep() {
        int n = Math.min(stepCount, STEP_SAMPLES);
        if (n == 0) {
            return 0;
        }
        double[] sorted = Arrays.copyOf(steps, n);
        Arrays.sort(sorted);
        return sorted[n / 2];
    }

    private void updateLive(Point point) {
        RejectReason reason = baseReason(point);
        if (reason == null) {
            reason = heldReason(point.held, point.afterStart, point.warmUp);
        }
        if (reason == null && rateNext > 0) {
            Point last = history.get(rateNext - 1);
            if (last.time - last.lastEvent < STEADY_AFTER) {
                reason = RejectReason.TRANSIENT;
            }
        }
        liveReason = reason;
        liveHeld = point.held;
        liveAfterStart = point.afterStart;
        System.arraycopy(point.lambdaReason, 0, liveWideband, 0, liveWideband.length);
    }

    private void process(boolean flush, boolean gapAfter) {
        int size = history.size();
        while (rateNext < size) {
            Point p = history.get(rateNext);
            if (!flush && lastTime < p.time + reach(p)) {
                break;
            }
            computeRates(rateNext, gapAfter && rateNext == size - 1);
            rateNext++;
        }
        // Point by point, every table that can goes on; a table that has to wait stops only itself.
        Arrays.fill(stopped, false);
        for (int k = min(alignNext); ; k++) {
            boolean going = false;
            for (int c = 0; c < alignNext.length; c++) {
                if (stopped[c] || alignNext[c] != k) {
                    going |= !stopped[c];
                    continue;
                }
                if (k < rateNext && (flush || alignable(c, k))) {
                    align(c, k);
                    alignNext[c]++;
                    going = true;
                } else {
                    stopped[c] = true;
                }
            }
            if (!going) {
                break;
            }
        }
        Arrays.fill(stopped, false);
        for (int k = min(judgeNext); ; k++) {
            boolean going = false;
            for (int c = 0; c < judgeNext.length; c++) {
                if (stopped[c] || judgeNext[c] != k) {
                    going |= !stopped[c];
                    continue;
                }
                if (k < alignNext[c] && (flush || judgeable(c, k, size))) {
                    judge(c, k);
                    judgeNext[c]++;
                    going = true;
                } else {
                    stopped[c] = true;
                }
            }
            if (!going) {
                break;
            }
        }
        trim();
    }

    /** The table's steadiness look-ahead past the point is known, and where checked its neighbours' evidence. */
    private boolean judgeable(int c, int k, int size) {
        Point p = history.get(k);
        double before = steadyBefore(p, c);
        boolean steadyKnown = rateNext < size ? history.get(rateNext).time > p.time + before
            : lastTime > p.time + before;
        boolean neighbours = reversion == null || alignNext[c] > judgeNext[c] + reversion[c].dilation();
        return steadyKnown && neighbours;
    }

    /**
     * How far past a point no event may come: {@link #STEADY_BEFORE}, longer with the look-ahead of the model the table
     * paired the point with.
     */
    private static double steadyBefore(Point p, int c) {
        return Math.max(STEADY_BEFORE, p.lead[c]);
    }

    /**
     * The frames up to the point's wideband reading of the table exist, and the raw trace around it where reversion is
     * checked.
     */
    private boolean alignable(int c, int k) {
        Point p = history.get(k);
        double read = p.time + models[c].delay(p.rpm);
        if (lastTime < read) {
            return false;
        }
        if (reversion == null) {
            return true;
        }
        int j = readBefore(k, read);
        int after = j + 1 < history.size() ? j + 1 : j;
        return history.size() - 1 >= reversion[c].reach(k, after);
    }

    /** The last frame at or before the reading time. */
    private int readBefore(int k, double read) {
        int j = k;
        while (j + 1 < history.size() && history.get(j + 1).time <= read) {
            j++;
        }
        return j;
    }

    /**
     * Pairs the point with the table's wideband reading at its own delay and, where checked, weighs the table's
     * reversion evidence. The reversion check compares with the other cylinders read at this table's reading time, so
     * it waits for no other table.
     */
    private void align(int c, int k) {
        Point p = history.get(k);
        // How far past and before the point a condition still blurs the reading, with the model it is paired with
        // (hazard of a long delay with a slow response): the standard's 0.1 s ahead and nothing more behind.
        p.lead[c] = models[c].lookAhead();
        p.back[c] = models[c].backHold();
        if (c >= tunes.size()) {
            return;
        }
        double read = p.time + models[c].delay(p.rpm);
        int j = readBefore(k, read);
        boolean bracketed = history.get(j).time == read || j + 1 < history.size();
        Point before = history.get(j);
        int afterIndex = j + 1 < history.size() ? j + 1 : j;
        Point after = history.get(afterIndex);
        double fraction = after.time > before.time ? (read - before.time) / (after.time - before.time) : 0;
        p.alignedReason[c] = lambdaReason(before, after, bracketed, c);
        p.alignedShown[c] = interpolate(before.shown[c], after.shown[c], fraction);
        p.alignedRaw[c] = interpolate(before.raw[c], after.raw[c], fraction);
        if (reversion == null) {
            return;
        }
        int cylinders = tunes.size();
        for (int i = 0; i < cylinders; i++) {
            Autotune tune = tunes.get(i);
            factors[i] = lambdaReason(before, after, bracketed, i) == null
                ? tune.correction(p.frame.values, interpolate(before.shown[i], after.shown[i], fraction),
                interpolate(before.raw[i], after.raw[i], fraction)) : Double.NaN;
            implied[i] = tune.impliedVe(p.frame.values, factors[i]);
        }
        int nearest = fraction < 0.5 ? j : afterIndex;
        reversion[c].decide(k, factors[c], implied[c] / others(implied, c), p.alignedReason[c] == null, nearest, j,
            afterIndex);
    }

    /** Why cylinder c's reading between these two frames cannot be used, or null. */
    @Nullable
    private static RejectReason lambdaReason(Point before, Point after, boolean bracketed, int c) {
        if (before.lambdaReason[c] == RejectReason.NO_LAMBDA || after.lambdaReason[c] == RejectReason.NO_LAMBDA) {
            return RejectReason.NO_LAMBDA;
        }
        if (!bracketed || after.time - before.time > MAX_GAP) {
            return RejectReason.DATA_GAP;
        }
        if (before.lambdaReason[c] != null || after.lambdaReason[c] != null) {
            return RejectReason.WIDEBAND_NOT_READY;
        }
        return null;
    }

    /** The other cylinders' implied VE: the one other, or the median of several; NaN when none is known. */
    private static double others(double[] implied, int c) {
        double[] values = new double[implied.length];
        int n = 0;
        for (int i = 0; i < implied.length; i++) {
            if (i != c && Double.isFinite(implied[i])) {
                values[n++] = implied[i];
            }
        }
        return n == 0 ? Double.NaN : ReversionGate.median(values, n);
    }

    private static double window(Point p) {
        return Math.max(RATE_WINDOW, 3 * p.stepMedian);
    }

    /** Look-ahead the rate windows and the fuel-film mean need. */
    private static double reach(Point p) {
        return Math.max(window(p) * 5 / 6, FILM_WINDOW / 2);
    }

    /**
     * Drops what lies more than the history's reach before the oldest point a table has not judged yet. Measured from
     * that point, the history covers every table's look-back whatever its delay: the points a long delay keeps waiting
     * stay, and the reach stays the same.
     */
    private void trim() {
        int judged = min(judgeNext);
        double now = judged < history.size() ? history.get(judged).time : lastTime;
        int k = 0;
        while (k < judged - 1 && history.get(k).time < now - historySecondsForUnitTest) {
            k++;
        }
        if (k >= TRIM_BATCH) {
            history.subList(0, k).clear();
            if (reversion != null) {
                for (ReversionGate gate : reversion) {
                    gate.trim(k);
                }
            }
            rateNext -= k;
            for (int c = 0; c < judgeNext.length; c++) {
                alignNext[c] -= k;
                judgeNext[c] -= k;
            }
        }
    }

    private void computeRates(int k, boolean gapAfter) {
        Point p = history.get(k);
        double w = window(p);
        double h = w / 3;
        boolean first = p.step == 0;
        p.event = first || gapAfter
            || Math.abs(rate(k, w, h, 0)) > LOAD_RATE
            || Math.abs(rate(k, w, h, 1)) > TPS_RATE
            || Math.abs(rate(k, w, h, 2)) > rpmRateForHarness
            || jump(k - 1, k) || jump(k, k + 1);
        Point previous = first ? null : history.get(k - 1);
        p.lastEvent = p.event ? p.time : previous.lastEvent;
        p.film = film(k);
        p.lastFilm = p.film ? p.time : previous == null ? Double.NEGATIVE_INFINITY : previous.lastFilm;
    }

    /**
     * A change between two neighbouring frames that a {@link #RATE_WINDOW} wide window would read above its
     * limit. Slow polling stretches the rate windows, which would dilute a sharp step such as a throttle chop;
     * either frame may be the first that burns the new mixture.
     */
    private boolean jump(int a, int b) {
        if (a < 0 || b >= history.size()) {
            return false;
        }
        Point p = history.get(a);
        Point q = history.get(b);
        double span = Math.max(RATE_WINDOW, q.time - p.time);
        return Math.abs(q.load - p.load) > LOAD_RATE * span
            || Math.abs(q.tps - p.tps) > TPS_RATE * span
            || Math.abs(q.rpm - p.rpm) > rpmRateForHarness * span;
    }

    /**
     * (mean over (t+h-w/2, t+h+w/2] - mean over (t-h-w/2, t-h+w/2]) / (difference of the windows' mean times),
     * so the same change reads the same at any sample rate. A window without readings gives 0.
     */
    private double rate(int k, double w, double h, int signal) {
        double t = history.get(k).time;
        double loFrom = t - h - w / 2;
        double loTo = t - h + w / 2;
        double hiFrom = t + h - w / 2;
        double hiTo = t + h + w / 2;
        double loSum = 0;
        double loTime = 0;
        int loCount = 0;
        double hiSum = 0;
        double hiTime = 0;
        int hiCount = 0;
        int from = k;
        while (from > 0 && history.get(from - 1).time > loFrom) {
            from--;
        }
        for (int j = from; j < history.size(); j++) {
            Point q = history.get(j);
            if (q.time > hiTo) {
                break;
            }
            double value = q.signal(signal);
            if (!Double.isFinite(value)) {
                continue;
            }
            if (q.time > loFrom && q.time <= loTo) {
                loSum += value;
                loTime += q.time;
                loCount++;
            }
            if (q.time > hiFrom && q.time <= hiTo) {
                hiSum += value;
                hiTime += q.time;
                hiCount++;
            }
        }
        if (loCount == 0 || hiCount == 0) {
            return 0;
        }
        double span = hiTime / hiCount - loTime / loCount;
        double rate = span > 0 ? (hiSum / hiCount - loSum / loCount) / span : 0;
        return Double.isFinite(rate) ? rate : 0;
    }

    /** Wall-wetting correction as a share of the fuel, mean over a centred window; mg when no fuel mass. */
    private boolean film(int k) {
        double t = history.get(k).time;
        double share = 0;
        int shares = 0;
        double mg = 0;
        int mgs = 0;
        int from = k;
        while (from > 0 && history.get(from - 1).time > t - FILM_WINDOW / 2) {
            from--;
        }
        for (int j = from; j < history.size() && history.get(j).time <= t + FILM_WINDOW / 2; j++) {
            Point q = history.get(j);
            if (Double.isFinite(q.wallMg)) {
                mg += q.wallMg;
                mgs++;
                if (q.fuelMg > MIN_FUEL_MG) {
                    share += q.wallMg / q.fuelMg;
                    shares++;
                }
            }
        }
        if (shares > 0) {
            return Math.abs(share / shares) > FILM_SHARE;
        }
        return mgs > 0 && Math.abs(mg / mgs) > FILM_MG;
    }

    @Nullable
    private RejectReason baseReason(Point p) {
        if (gates.rpm != null) {
            if (!Double.isFinite(p.rpm)) {
                return RejectReason.NO_RPM;
            }
            if (p.rpm < SampleGates.MIN_RPM || p.rpm > SampleGates.MAX_RPM) {
                return RejectReason.RPM_RANGE;
            }
        }
        if (!p.frame.filtersPass) {
            return RejectReason.FILTERED;
        }
        if (p.stepMedian > MAX_STEP) {
            return RejectReason.SLOW_DATA;
        }
        if (p.time - p.segmentStart < SETTLE_SECONDS) {
            return RejectReason.DATA_GAP;
        }
        return null;
    }

    /** @param warmUp [tag:ve_wait_for_warm] the point's warm-up enrichment counts against it */
    @Nullable
    private static RejectReason heldReason(int mask, boolean afterStart, boolean warmUp) {
        int starting = SampleGates.bit(RejectReason.STARTING);
        if ((mask & starting) != 0) {
            return RejectReason.STARTING;
        }
        if (afterStart) {
            return RejectReason.AFTER_START;
        }
        if (warmUp) {
            return RejectReason.WARM_UP;
        }
        return SampleGates.first(mask);
    }

    /** Why the table does not learn the point whatever its reading, or null; the look-aheads are the table's. */
    @Nullable
    private RejectReason engineReason(int i, int c) {
        Point p = history.get(i);
        RejectReason reason = baseReason(p);
        if (reason != null) {
            return reason;
        }
        int mask = p.held;
        double back = p.back[c];
        if (back > 0) {
            // A slow response still shows mixture from before a hold ended: the hold lasts longer for this table.
            for (int s = 0; s < p.lastActive.length; s++) {
                if (p.time - p.lastActive[s] < HOLD_SECONDS + back) {
                    mask |= 1 << s;
                }
            }
        }
        double lead = p.lead[c];
        for (int j = i + 1; j < history.size() && history.get(j).time <= p.time + lead; j++) {
            mask |= history.get(j).active;
        }
        if (back > 0 ? p.lastFilm >= p.time - (FILM_HOLD + back) : p.lastFilm >= p.time - FILM_HOLD) {
            mask |= SampleGates.bit(RejectReason.ACCEL_ENRICHMENT);
        }
        reason = heldReason(mask, p.afterStart, p.warmUp);
        if (reason != null) {
            return reason;
        }
        return steady(i, STEADY_AFTER, c) ? null : RejectReason.TRANSIENT;
    }

    /**
     * Why a point the engine-wide checks pass is not learned in cells outside {@link Autotune#filmFreeRows}: the wall
     * film has not settled since the last fuel cut or event. Cells in those rows learn without this wait, so a lean cylinder there gets fuel as
     * soon as the point is steady, also in the first cells of a pull.
     */
    @Nullable
    private RejectReason filmReason(int i, int c) {
        Point p = history.get(i);
        double settle = settleSeconds(p.rpm);
        double back = p.back[c];
        if (back > 0 ? p.time - p.lastCut < settle + back : p.time - p.lastCut < settle) {
            return RejectReason.FUEL_CUT;
        }
        return steady(i, settle, c) && loadSettled(i, settle) ? null : RejectReason.TRANSIENT;
    }

    /** {@link #SETTLE_CYCLES} engine cycles in seconds, at most {@link #SETTLE_MAX_SECONDS}. */
    static double settleSeconds(double rpm) {
        return Math.min(SETTLE_MAX_SECONDS, SETTLE_CYCLES * 120 / Math.max(Double.isFinite(rpm) ? rpm : 0, 400));
    }

    /** The load stayed within {@link #LOAD_SETTLE} of itself over the settle window up to the point. */
    private boolean loadSettled(int i, double settle) {
        Point p = history.get(i);
        double low = p.load;
        double high = p.load;
        for (int j = i - 1; j >= 0 && history.get(j).time >= p.time - settle; j--) {
            double load = history.get(j).load;
            if (load > 0) {
                low = Math.min(low, load);
                high = Math.max(high, load);
            }
        }
        return !(low > 0) || high / low <= 1 + LOAD_SETTLE;
    }

    /**
     * At least {@code settle} (and {@link #STEADY_AFTER}) since the last event, longer by the hold of the model the
     * table paired the point with, and the table's {@link #steadyBefore} before the next.
     */
    private boolean steady(int i, double settle, int c) {
        Point p = history.get(i);
        double after = Math.max(STEADY_AFTER, settle);
        double back = p.back[c];
        if (back > 0) {
            after += back;
        }
        if (p.time - p.lastEvent < after) {
            return false;
        }
        double before = steadyBefore(p, c);
        for (int j = i + 1; j < rateNext && history.get(j).time - p.time < before; j++) {
            if (history.get(j).event) {
                return false;
            }
        }
        return true;
    }

    /**
     * The table learns the point. The first table to judge a point counts it engine-wide (seconds, reasons, the newest
     * judged time); the last one tells the listener.
     */
    private void judge(int c, int i) {
        Point p = history.get(i);
        RejectReason engine = engineReason(i, c);
        RejectReason lowLoad = engine == null ? filmReason(i, c) : null;
        if (lowLoad != null && !reachesFilmFreeRow(p)) {
            engine = lowLoad;
            lowLoad = null;
        }
        double seconds = Math.min(p.step, MAX_GAP);
        boolean collecting = p.frame.collecting;
        if (p.judgedBy == 0) {
            if (!(judgedTime >= p.time)) {
                judgedTime = p.time;
            }
            p.countedReason = engine;
            if (collecting) {
                collectedSeconds += seconds;
                if (engine == null) {
                    passedSeconds += seconds;
                } else {
                    rejectSeconds[engine.ordinal()] += seconds;
                }
            }
        }
        p.judgedBy++;
        judgedTimes[c] = p.time;
        p.reason[c] = engine;
        if (c < tunes.size()) {
            boolean flagged = reversion != null && reversion[c].flagged(i);
            p.flagged[c] = flagged;
            Autotune tune = tunes.get(c);
            tune.learn(p.frame.values, p.alignedShown[c], p.alignedRaw[c], engine, p.alignedReason[c], flagged,
                collecting, seconds, p.time, lowLoad);
            p.verdict[c] = tune.reason;
            if (collecting && engine == null && !p.lugging && tune.reason == RejectReason.LUGGING) {
                p.lugging = true;
                luggingSeconds += seconds;
            }
        }
        if (listener != null && p.judgedBy == judgeNext.length) {
            Judged judged = new Judged(p.time, seconds, p.countedReason, collecting, tunes.size());
            for (int t = 0; t < tunes.size(); t++) {
                judged.tableReason[t] = p.reason[t];
                judged.verdict[t] = p.verdict[t];
                judged.lambda[t] = p.alignedRaw[t];
                judged.lambdaReason[t] = p.alignedReason[t];
                judged.reversion[t] = p.flagged[t];
            }
            listener.accept(judged);
        }
    }

    private boolean reachesFilmFreeRow(Point p) {
        for (Autotune tune : tunes) {
            if (tune.reachesFilmFreeRow(p.frame.values)) {
                return true;
            }
        }
        return false;
    }

    private static double interpolate(double a, double b, double fraction) {
        return fraction == 0 ? a : a + (b - a) * fraction;
    }

    /** One judged operating point, for tests and diagnostics. */
    static final class Judged {
        final double time;
        final double seconds;
        @Nullable
        final RejectReason engineReason;
        final boolean collecting;
        /** Aligned raw lambda per cylinder (the shown channel when no raw one exists). */
        final double[] lambda;
        final RejectReason[] lambdaReason;
        /** Flagged as exhaust reversion. */
        final boolean[] reversion;
        /**
         * Per table, why it did not learn the point whatever its reading, with its own look-ahead and hold, or null;
         * {@link #engineReason} is the first table's.
         */
        final RejectReason[] tableReason;
        /** Final decision including the table checks, captured when this table judged the point. */
        final RejectReason[] verdict;

        Judged(double time, double seconds, @Nullable RejectReason engineReason, boolean collecting, int cylinders) {
            this.time = time;
            this.seconds = seconds;
            this.engineReason = engineReason;
            this.collecting = collecting;
            tableReason = new RejectReason[cylinders];
            verdict = new RejectReason[cylinders];
            lambda = new double[cylinders];
            lambdaReason = new RejectReason[cylinders];
            reversion = new boolean[cylinders];
        }
    }

    private static final class Point {
        final AutotuneFrame frame;
        final double time;
        final double rpm;
        final double load;
        final double tps;
        final double wallMg;
        final double fuelMg;
        /** Time since the previous frame, 0 for the first of a segment. */
        final double step;
        final double stepMedian;
        final double segmentStart;
        final int active;
        final int held;
        final boolean afterStart;
        /** [tag:ve_wait_for_warm] Warm-up enrichment is on and the setting waits for it to end, as of this frame. */
        boolean warmUp;
        final double[] shown;
        final double[] raw;
        /**
         * Per cylinder, the raw reading whenever the sensor itself reads plausibly, NaN otherwise. Unlike
         * {@link #lambdaReason} it ignores the readiness timer, which restarts after every gap: the reversion
         * windows must see the sensor as it is, or the first points after a gap lose their chatter evidence.
         */
        final double[] sensorRaw;
        /** Per cylinder: null when the wideband reading of this frame can be used. */
        final RejectReason[] lambdaReason;
        /** Per cylinder, the reading of this point's mixture at t + d, d that cylinder's table's delay. */
        final double[] alignedShown;
        final double[] alignedRaw;
        final RejectReason[] alignedReason;
        boolean event;
        double lastEvent;
        boolean film;
        double lastFilm;
        /** When fuel was last cut, as of this frame. */
        double lastCut = Double.NEGATIVE_INFINITY;
        /** Per {@link SampleGates#HELD} condition, when it was last active, as of this frame. */
        final double[] lastActive;
        /** Tables that judged the point, the reason the first one counted, and per cylinder the reversion flag. */
        int judgedBy;
        @Nullable
        RejectReason countedReason;
        /** [tag:ve_lug_filter] A table refused the point as a lugging reading; counted in {@link #luggingSeconds}. */
        boolean lugging;
        final boolean[] flagged;
        /** Per table, its engine-wide reason for the point. */
        final RejectReason[] reason;
        /** Final decision including the table checks, captured when this table judged the point. */
        final RejectReason[] verdict;
        /**
         * Per table, the look-ahead ({@link DelayModel#lookAhead}) and the extra hold ({@link DelayModel#backHold})
         * of the model it paired the point with, set when it aligned the point.
         */
        final double[] lead;
        final double[] back;

        Point(AutotuneFrame frame, String rpmChannel, SampleGates gates, double step, double stepMedian,
              double segmentStart, int active, int held, int cylinders, int lanes, double[] lastActive) {
            this.frame = frame;
            time = frame.time;
            rpm = frame.get(rpmChannel);
            load = frame.get(gates.load);
            tps = frame.get(gates.tps);
            wallMg = frame.get(gates.wallFuel) * gates.wallFuelToMg;
            fuelMg = frame.get(gates.fuelMass);
            this.step = step;
            this.stepMedian = stepMedian;
            this.segmentStart = segmentStart;
            this.active = active;
            this.held = held;
            afterStart = gates.afterStart(frame);
            shown = new double[cylinders];
            raw = new double[cylinders];
            sensorRaw = new double[cylinders];
            lambdaReason = new RejectReason[cylinders];
            alignedShown = new double[cylinders];
            alignedRaw = new double[cylinders];
            alignedReason = new RejectReason[cylinders];
            flagged = new boolean[cylinders];
            this.lastActive = lastActive;
            reason = new RejectReason[lanes];
            verdict = new RejectReason[lanes];
            lead = new double[lanes];
            back = new double[lanes];
        }

        double signal(int signal) {
            return signal == 0 ? load : signal == 1 ? tps : rpm;
        }
    }

    /** Readiness of one cylinder's wideband, frame by frame. */
    private static final class Wideband {
        static final double MIN_LAMBDA = 0.50;
        static final double MAX_LAMBDA = 1.95;
        final String shown;
        @Nullable
        final String raw;
        @Nullable
        final String valid;
        @Nullable
        final String freeAir;
        double validSince = Double.NaN;

        Wideband(IniFileModel ini, Autotune tune) {
            MapChannels inputs = tune.inputs;
            shown = inputs.shownLambda;
            raw = inputs.rawLambda;
            valid = tune.canWideband ? MapChannels.declared(ini, "wb" + inputs.bank + "isValid") : null;
            freeAir = tune.canWideband ? MapChannels.declared(ini, "wb" + inputs.bank + "faeDetected") : null;
        }

        void channels(Set<String> names) {
            for (String name : Arrays.asList(shown, raw, valid, freeAir)) {
                if (name != null) {
                    names.add(name);
                }
            }
        }

        void read(AutotuneFrame frame, Point point, int c, boolean requireValidity) {
            point.shown[c] = frame.get(shown);
            point.raw[c] = raw == null ? point.shown[c] : frame.get(raw);
            // Logs can omit readiness. Live CAN widebands need an explicit valid bit on each poll.
            double flag = frame.get(valid);
            boolean validNow = valid == null || (requireValidity ? flag == 1 : Double.isNaN(flag) || flag >= 0.5);
            if (!validNow) {
                validSince = Double.NaN;
            } else if (Double.isNaN(validSince)) {
                validSince = frame.time;
            }
            double lambda = point.raw[c];
            point.sensorRaw[c] = Double.NaN;
            if (Double.isNaN(lambda) || Double.isNaN(point.shown[c])) {
                point.lambdaReason[c] = RejectReason.NO_LAMBDA;
            } else if (!validNow || frame.get(freeAir) >= 0.5
                    || raw != null && !(lambda > MIN_LAMBDA && lambda < MAX_LAMBDA) || !(point.shown[c] > 0)) {
                point.lambdaReason[c] = RejectReason.WIDEBAND_NOT_READY;
            } else {
                point.sensorRaw[c] = lambda;
                if (frame.time - validSince < WIDEBAND_READY_SECONDS) {
                    point.lambdaReason[c] = RejectReason.WIDEBAND_NOT_READY;
                }
            }
        }
    }
}
