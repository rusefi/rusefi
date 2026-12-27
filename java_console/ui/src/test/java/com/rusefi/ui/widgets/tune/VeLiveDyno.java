package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.ArrayIniField;
import com.rusefi.ini.reader.IniParsingException;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.LOAD_BINS_KPA;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.RPM_BINS;

/**
 * A small closed-loop dyno for live tuning tests: two cylinders whose true VE differs from the ECU's, the ECU's
 * bilinear VE lookup from what its RAM holds, optional short-term closed loop and fixed learned trims, a wideband
 * with transport delay, first-order lag and noise, polling with jitter, and an ECU that takes a write only after an
 * upload delay. Everything is deterministic for a given seed. The plant's delay and lag deliberately differ from
 * what {@link VeAutotuneEngine#delay} assumes; each cylinder has its own ({@link #transport},
 * {@link #transportCycles}, {@link #sensorLag}).
 */
final class VeLiveDyno {
    static final boolean METRIC = true;
    static final double PLANT_STEP = 0.002;
    static final double TRANSPORT = 0.06;
    static final double TRANSPORT_CYCLES = 1.2;
    static final double SENSOR_LAG = 0.04;
    /** The plant's lambda history: longer than the longest true delay a test gives a cylinder. */
    static final double LAMBDA_HISTORY_SECONDS = 4;
    static final double TICK = 0.1;
    /** Integral gain of the short-term closed loop per second, and its limit. */
    static final double STFT_GAIN = 2.0;
    static final double STFT_LIMIT = 0.25;
    /**
     * The firmware's closed loop ({@link #closedLoop}), as closed_loop_fuel.cpp and long_term_fuel_trim.cpp have it:
     * regions idle, power, cruise by these bounds, each with its own held integrator, limit and time constant.
     */
    static final double IDLE_BELOW_RPM = 1350;
    static final double POWER_ABOVE_KPA = 80;
    /** Below this load (kPa), outside idle, the overrun region. */
    static final double OVERRUN_BELOW_KPA = 30;
    /** Per region idle, power, cruise, overrun: STFT limit, STFT time constant s, LTFT time constant s. */
    static final double[][] REGIONS = {{0.15, 2.0, 15}, {0.25, 0.5, 1}, {0.25, 0.6, 5}, {0.25, 0.5, 1500}};
    /** The firmware's fast callback, which updates the wideband noise of {@link #ecuNoise} (200 Hz). */
    static final double FAST_STEP = 0.005;
    /** The STFT's error deadband (lambda) and the fixed error it integrates (stftIgnoreErrorMagnitude). */
    static final double STFT_DEADBAND = 0.002;
    static final double STFT_ERROR = 0.1;
    /** LTFT learns only while |STFT - 1| is at least this, and stays within its limit. */
    static final double LTFT_DEADBAND = 0.005;
    static final double LTFT_LIMIT = 0.25;

    /** Where the engine runs at a time. */
    interface Scenario {
        /** rpm, load kPa, TPS %, fuel cut flag (1 while the throttle is shut on overrun). */
        double[] at(double time);
    }

    /** The true VE of a cylinder over the ECU's VE at the same point. */
    interface Truth {
        double ratio(int cylinder, double rpm, double load);
    }

    /**
     * What exhaust reversion makes a wideband read: air pulled back past the sensor reads lean. The ECU's closed loop
     * and the frames see the same reading.
     */
    interface Reversion {
        /** The reading of cylinder c at this point, from what the sensor would read without reversion. */
        double read(int cylinder, double time, double rpm, double load, double reading);
    }

    final IniFileModel ini;
    /** The tables' breakpoints: RPM, and load in kPa. */
    final double[] rpmBins;
    final double[] loadBins;
    final ConfigurationImage start;
    final Ecu ecu;
    final List<VeAutotune> tunes = new ArrayList<>();
    final VeAutotuneEngine engine;
    VeLiveGuard guard;
    /**
     * The limits the tables, the guard and every session use: the OLD six limits ({@link VeOldLimits}) unless a test
     * hands in others, because the recorded references depend on them. A test about the default limits must hand in
     * {@link VeLimits#DEFAULTS} itself ({@link #limit}).
     */
    VeLimits limits = VeOldLimits.LIMITS;
    VeLiveSession session;
    VeLiveWriter writer;
    final Random random;
    final Truth truth;
    final ArrayIniField[] fields = new ArrayIniField[2];
    /** The true VE per cylinder: the ECU's VE at Start times {@link Truth#ratio}, fixed. */
    private final ConfigurationImage startVe;
    boolean stft;
    /** Added to the plant's wideband delay of both cylinders: how wrong the engine's delay model is. */
    double delayError;
    /**
     * Per cylinder, the true delay to its wideband: fixed seconds plus engine cycles (plus {@link #delayError}), and the
     * sensor's first-order response time in seconds.
     */
    final double[] transport = {TRANSPORT, TRANSPORT};
    final double[] transportCycles = {TRANSPORT_CYCLES, TRANSPORT_CYCLES};
    final double[] sensorLag = {SENSOR_LAG, SENSOR_LAG};
    double pollHz = 20;
    /**
     * Frames a second the console gets of the {@link #pollHz} polled, the rest dropped as a slow link drops them; NaN
     * for every frame. Each frame kept carries its own time, so it stands for the time since the one kept before it.
     */
    double keptHz = Double.NaN;
    /** Polls so far, for {@link #keptHz}. */
    private long polls;
    /** No frames arrive while set: a pause in the live data; the engine and the ECU run on. */
    boolean framesPaused;
    double noise = 0.004;
    /** What the widebands read while fuel is cut: free air, at the controller's upper clamp. */
    double cutLambda = 1.9;
    /** The widebands report not valid while fuel is cut, as the rusEFI controller does in free air. */
    boolean cutInvalid;
    /**
     * Share of the injected fuel that lands on the port walls first, and the engine cycles the wall film takes to
     * evaporate: after a fuel cut the dry walls take fuel and the cylinder runs lean, and load steps wet or dry them.
     * 0 for no wall film.
     */
    double film;
    double filmCycles = 8;
    /** Per cylinder, a lambda the sensor is stuck at (still reporting valid); NaN for a working sensor. */
    final double[] stuck = {Double.NaN, Double.NaN};
    /**
     * [tag:ve_trim_other_load] The session's tables run on another load than the ECU's trims (a VE override): the
     * session is told so at Start and reads no trims; the frames still report the trim the ECU applies, which the plant
     * looks up at the operating point as before.
     */
    boolean trimsOnOtherLoad;
    /** Learned trims the ECU adds (and the console counts), per cylinder [row][col]; null for none. */
    @Nullable
    double[][][] trims;
    /**
     * The firmware's closed loop instead of {@link #stft}: one STFT integrator per region regulating to the plain
     * target, and with {@link #learning} the LTFT of the nearest cell learning toward STFT - 1 ({@link #trims}, which
     * must be set). Fuel is VE x (1 + LTFT) x STFT x {@link #enrichment} x {@link #cltEnrichment}.
     */
    boolean closedLoop;
    /** LTFT learning on ({@link #closedLoop} only). */
    boolean learning = true;
    /** The tune's IAT x CLT enrichment C, on top of the VE; the frames report it as the IAT coefficient. */
    double enrichment = 1;
    /**
     * [tag:ve_wait_for_warm] The tune's CLT (warm-up) fuel coefficient, on top of the VE and {@link #enrichment}; the
     * frames report it through the channel the product reads ({@link VeMapChannels#CLT_COEFFICIENT}).
     */
    double cltEnrichment = 1;
    /** An INI sample filter (such as the coolant filter) blocks every frame while set. */
    boolean filtered;
    /**
     * As the simulator's model.py has the bike's widebands: per cylinder the noise's standard deviation (relative) and
     * its time constant in s (0 for white noise at {@link #FAST_STEP}), on the reading that both the ECU's closed loop
     * and the frames see. Null: the closed loop sees the noiseless lagged sensor and only the frames get
     * {@link #noise}.
     */
    @Nullable
    double[][] ecuNoise;
    /** Closed loop wakes this long after the dyno starts, as the firmware does after each start. */
    double closedLoopDelay;
    /** Per cylinder and region idle, power, cruise, overrun: the held STFT integrators (fractions). */
    private final double[][] integrators = new double[2][4];
    private final double[] noiseState = new double[2];
    private double nextNoise;
    double time;
    private double nextPoll;
    private double nextTick;
    private final double[] stftValue = {1, 1};
    private final double[] sensor = {1, 1};
    /** Fuel on the port walls per cylinder, in the same units as the fuel flow. */
    private final double[] filmMass = {0, 0};
    private final double[][] cylinderLambda;
    private int historyIndex;
    @Nullable
    String hold;
    /** Collected and learned seconds of judged points, for the share learned. */
    final List<double[]> veError = new ArrayList<>();
    /** Largest lean excursion of the true lambda over target while running steady. */
    double worstLean;
    double newestFrame = Double.NaN;
    /** [tag:ve_lean_rescue] The frames carry the closed-loop state and launch. */
    final boolean rescueChannels;
    /** The rich-only trim clear runs during sessions, as the pane runs it (needs {@link #rescueChannels}). */
    boolean rescue;
    @Nullable
    VeLeanRescue rescueFrames;
    @Nullable
    VeTrimClear clear;
    /** The trims the ECU's flash holds: what a key cycle loads; set at the first Start, changed by a save only. */
    @Nullable
    double[][][] flash;
    /** Per table, whether the next session writes it. */
    final boolean[] writable = {true, true};
    /** Every trim cell write: {bank, row, col, value, trim before}. */
    final List<double[]> trimWrites = new ArrayList<>();
    /** The tab's setting "Clear old ECU trims that starve a lean cylinder" (with {@link #rescue}). */
    boolean rescueSetting = true;
    /** The rescue's trigger begins clears by itself; false leaves only {@link #beginClear}. */
    boolean autoTrigger = true;
    /** Per cylinder, seconds the true lambda ran more than 2 % lean while the engine ran without a cut. */
    final double[] leanSeconds = new double[2];
    private double rpmNow;
    /** Exhaust reversion on the widebands; null for none. */
    @Nullable
    Reversion reversion;
    /** Told of every cell an edit changes, before the edit lands: {time, cylinder, row, col, VE before, VE after}. */
    @Nullable
    Consumer<double[]> onWrite;
    /** The bike's cruise readings on the frames ({@link CruiseNoise}); null for {@link #noise} alone. */
    @Nullable
    CruiseNoise cruise;
    /**
     * [tag:ve_keep_armed] The simulated tune's "Detect Tuning And Suspend" (isTuningDetectorEnabled): as
     * the stock tunerstudio.cpp has it, a write that reaches the rear table (table 0, veTable) starts the ECU's 20 s anew, and
     * while they run the ECU has no closed loop, no trim learning and no overrun fuel cut. A write to the front table
     * alone does not here; a board's firmware may count it too.
     */
    boolean detector;
    /** The firmware's suspend after a VE write (isTuningVeNow). */
    static final double SUSPEND_SECONDS = 20;
    /** When the ECU's suspend runs out: {@link #SUSPEND_SECONDS} after the newest write that reached table 0. */
    double suspendedUntil = Double.NEGATIVE_INFINITY;
    /**
     * Test seam: a session keeps the suspend armed as the pane's does ([tag:ve_keep_armed]); false leaves it out, as
     * the tool was before.
     */
    boolean keepArmed = true;
    /** Seconds one keep-armed write takes on the link: an upload asked for meanwhile goes out after it. */
    double keepArmedLink = 0.02;
    /** The ECU answers every keep-armed write as not taken (and takes none). */
    boolean keepArmedFails;
    /**
     * The ECU takes no keep-armed write and never answers one: the link waits the product's whole answer time
     * ({@link VeKeepArmed#ANSWER_MILLIS}) for it and one round trip to put the link back in step, then counts it as not
     * taken.
     */
    boolean keepArmedNoAnswer;
    /**
     * [tag:ve_keep_armed_backs_off] This share of keep-armed writes, drawn per try, is as with {@link #keepArmedNoAnswer}:
     * not taken and not answered. Drawn from its own seeded numbers, so the plant's noise stays as it is.
     */
    double keepArmedNoAnswerShare;
    /** The numbers {@link #keepArmedNoAnswerShare} draws from; a test may seed its own. */
    Random keepArmedDraws = new Random(4242);

    /**
     * [tag:ve_keep_armed] Until then the pane's own link work (a trim check, a trim move or clear) holds the link, so no
     * keep-armed write goes out.
     */
    double linkHeldUntil = Double.NEGATIVE_INFINITY;
    /**
     * [tag:ve_keep_armed] Until then other console work that the pane does not see (a Burn, a page read) holds the
     * link: a keep-armed write and an upload asked for meanwhile get the link only then, in the order they were asked.
     */
    double linkBusyUntil = Double.NEGATIVE_INFINITY;

    /**
     * Seconds one keep-armed write holds the dyno's link: without an answer the product's answer time and then one round
     * trip of the read that puts the link back in step ([tag:ve_keep_armed_in_step]).
     */
    private double keepArmedHolds(boolean noAnswer) {
        return noAnswer ? VeKeepArmed.ANSWER_MILLIS / 1000.0 + keepArmedLink : keepArmedLink;
    }
    /** When each keep-armed write was asked for, and how many were not sent when they got the link. */
    final List<Double> keepArmedTries = new ArrayList<>();
    /** Per keep-armed write asked for: whether the writer still wants it sent, asked when the test likes. */
    final List<java.util.function.BooleanSupplier> keepArmedWanted = new ArrayList<>();
    int keepArmedNotSent;
    /** When each keep-armed write reached the ECU. */
    final List<Double> keepArmedWrites = new ArrayList<>();
    /** Per keep-armed write that reached the ECU: whether its bytes were the ones the RAM held. */
    final List<Boolean> keepArmedSame = new ArrayList<>();
    /** Per upload that had to wait on the link behind a keep-armed write: how long it waited, in seconds. */
    final List<Double> keptWaiting = new ArrayList<>();
    /** When the suspend first held in the current session; NaN before. */
    double firstSuspended = Double.NaN;
    /** When the current session started. */
    double startedAt = Double.NaN;
    /** Seconds the suspend was off while the session was active, after it first held, and how often it ran out. */
    double lapsedSeconds;
    int lapses;
    private boolean wasSuspended;

    /** The bytes of table 0 (the rear table, veTable) in an image. */
    byte[] table0(ConfigurationImage image) {
        return image.getRange(fields[0].getOffset(), fields[0].getSize());
    }

    /** The ECU's tuning detector suspends its corrections now. */
    boolean suspended() {
        return detector && time < suspendedUntil;
    }

    /**
     * The noise of the bike's widebands at cruise, as measured on the owner's ride, on every frame's reading: white
     * noise plus a slow first-order wander per cylinder (rear 0.79 % white and 1.38 % with a time constant of 0.80 s,
     * front 0.75 % and 1.23 % with 0.95 s), so about one independent reading a second whatever the frame rate, and an
     * offset per visit of a cell: two holds of one cell in different gears read 3.5 to 5 % apart, so each visit is off
     * by a standard deviation of 3 %, 60 % of its variance shared by both cylinders. A visit begins whenever the
     * nearest cell of the operating point changes. Seeded, so deterministic.
     */
    static final class CruiseNoise {
        static final double[] WHITE = {0.0079, 0.0075};
        static final double[] SLOW = {0.0138, 0.0123};
        static final double[] TAU = {0.80, 0.95};
        static final double VISIT = 0.03;
        static final double COMMON = 0.6;
        /** The standard deviation of the offset per visit; tests set their own. */
        double visit = VISIT;
        private final Random random;
        private final double[] slow = new double[2];
        private final double[] last = {Double.NaN, Double.NaN};
        private final double[] offset = new double[2];
        private int cell = -1;

        CruiseNoise(long seed) {
            random = new Random(seed * 7919 + 17);
        }

        /** The reading of cylinder c at this time and nearest cell, from the reading without this noise. */
        double read(int c, double time, int nearestCell, double reading) {
            if (nearestCell != cell) {
                cell = nearestCell;
                double common = visit * Math.sqrt(COMMON) * random.nextGaussian();
                for (int k = 0; k < 2; k++) {
                    offset[k] = common + visit * Math.sqrt(1 - COMMON) * random.nextGaussian();
                }
            }
            double dt = Double.isNaN(last[c]) ? 1 : time - last[c];
            last[c] = time;
            double a = Math.exp(-dt / TAU[c]);
            slow[c] = a * slow[c] + Math.sqrt(1 - a * a) * SLOW[c] * random.nextGaussian();
            return reading * (1 + WHITE[c] * random.nextGaussian() + slow[c] + offset[c]);
        }
    }

    /**
     * A dyno whose tables, guard and sessions run the OLD six limits ({@link VeOldLimits}), as every constructor here
     * does: a test about the default limits must hand in {@link VeLimits#DEFAULTS} itself ({@link #limit}).
     */
    VeLiveDyno(long seed, Truth truth, double uploadDelay) throws IniParsingException {
        this(seed, truth, uploadDelay, false);
    }

    /**
     * The OLD six limits, as {@link #VeLiveDyno(long, Truth, double)} says.
     * @param rescueChannels the INI and the frames report the closed-loop state and launch, as the hd81 INIs do, so
     *                       the rich-only trim clear can run ({@link #rescue})
     */
    VeLiveDyno(long seed, Truth truth, double uploadDelay, boolean rescueChannels) throws IniParsingException {
        this(seed, truth, uploadDelay, rescueChannels, RPM_BINS, LOAD_BINS_KPA);
    }

    /**
     * The OLD six limits, as {@link #VeLiveDyno(long, Truth, double)} says.
     * @param rpmBins the tables' RPM breakpoints, as many as {@link VeAutotuneTestModel#RPM_BINS}
     * @param loadBins the tables' load breakpoints (kPa), as many as {@link VeAutotuneTestModel#LOAD_BINS_KPA}
     */
    VeLiveDyno(long seed, Truth truth, double uploadDelay, boolean rescueChannels, double[] rpmBins, double[] loadBins)
            throws IniParsingException {
        this(seed, truth, uploadDelay, rescueChannels, rpmBins, loadBins,
            rescueChannels ? VeAutotuneTestModel.rescueIni() : VeAutotuneTestModel.ini());
    }

    /**
     * A dyno whose tables and frames are read with this INI, such as {@link VeAutotuneTestModel#noAppliedTrimIni}; the
     * OLD six limits, as {@link #VeLiveDyno(long, Truth, double)} says.
     */
    VeLiveDyno(long seed, Truth truth, double uploadDelay, IniFileModel ini) {
        this(seed, truth, uploadDelay, false, RPM_BINS, LOAD_BINS_KPA, ini);
    }

    private VeLiveDyno(long seed, Truth truth, double uploadDelay, boolean rescueChannels, double[] rpmBins,
                       double[] loadBins, IniFileModel ini) {
        this.rescueChannels = rescueChannels;
        this.rpmBins = rpmBins.clone();
        this.loadBins = loadBins.clone();
        this.ini = ini;
        start = VeAutotuneTestModel.withBins(VeAutotuneTestModel.shapedVe(VeAutotuneTestModel.image(METRIC)), rpmBins,
            loadBins);
        this.truth = truth;
        random = new Random(seed);
        ecu = new Ecu(start, uploadDelay);
        tunes.add(VeOldLimits.tune(new VeAutotune(ini, start, ini.getVeAnalyzeMaps().get(0))));
        tunes.add(VeOldLimits.tune(new VeAutotune(ini, start, ini.getVeAnalyzeMaps().get(1))));
        fields[0] = tunes.get(0).ve.field;
        fields[1] = tunes.get(1).ve.field;
        startVe = start.clone();
        engine = new VeAutotuneEngine(ini, tunes);
        guard = new VeLiveGuard(tunes, limits);
        cylinderLambda = new double[2][(int) Math.ceil(LAMBDA_HISTORY_SECONDS / PLANT_STEP)];
        for (double[] history : cylinderLambda) {
            Arrays.fill(history, 1);
        }
    }

    /** Other limits for the tables, the guard and the next session, as the pane hands them over. */
    void limit(VeLimits limits) {
        this.limits = limits;
        for (VeAutotune tune : tunes) {
            tune.setLimits(limits);
        }
        guard = new VeLiveGuard(tunes, limits);
    }

    /**
     * Starts a session writing every table; with {@link #trims} the ECU adds them and the session counts them, read
     * every {@link #trimReadSeconds} as the pane reads them.
     */
    void startLive() {
        session = new VeLiveSession(tunes, writable.clone(), ecu.working, limits, trims != null);
        // [tag:ve_keep_armed_learns_no_trims] As the pane: the ECU learns again after a kept session's Stop.
        session.learnsAfterStop = VeKeepArmed.learnsAfterStop(closedLoop && learning, keepArmed && detector);
        if (trimsOnOtherLoad) {
            // [tag:ve_trim_other_load] As the pane under a VE override: the session is told at Start, no read counts.
            for (int c = 0; c < tunes.size(); c++) {
                session.trimsOnOtherLoad(c, sessionLearns());
            }
        }
        writer = new VeLiveWriter(session, ecu);
        nextTrimRead = time;
        startedAt = time;
        firstSuspended = Double.NaN;
        lapsedSeconds = 0;
        lapses = 0;
        wasSuspended = false;
        if (keepArmed) {
            // [tag:ve_keep_armed] As the pane: the facts are read fresh on every tick.
            writer.keepArmed(VeKeepArmed.of(tunes, new VeKeepArmed.Facts() {
                @Override
                public boolean detectorOn() {
                    return detector;
                }

                @Override
                public boolean engineRunning() {
                    return rpmNow >= VeSampleGates.MIN_RPM;
                }

                @Override
                public boolean linkFree() {
                    return !(time < linkHeldUntil) && (clear == null || !clear.busy());
                }
            }));
        }
        writer.start(time);
        if (flash == null && trims != null) {
            flash = ramTrims();
        }
        if (rescue) {
            VeLiveWriter live = writer;
            rescueFrames = new VeLeanRescue(ini, tunes);
            clear = new VeTrimClear(ecu, tunes.size(), new VeTrimClear.Facts() {
                @Override
                public boolean on() {
                    return rescue && rescueSetting && writer == live && writer.active();
                }

                @Override
                public boolean running() {
                    return rpmNow >= VeLeanRescue.MIN_RPM;
                }

                @Override
                public boolean runningOnLink() {
                    return running();
                }

                @Override
                public boolean learns() {
                    return sessionLearns();
                }

                @Override
                public boolean uploadWaits() {
                    return VeLiveDyno.this.uploadWaits();
                }
            }, () -> time, () -> Math.round(time * 1000), (read, asked) -> {
                for (int c = 0; c < 2; c++) {
                    session.trimsRead(c, read[tunes.get(c).trimBank - 1], asked, sessionLearns());
                }
            }, record -> {
            });
        }
    }

    /**
     * As the pane counts it ([tag:ve_keep_armed_learns_no_trims]): the ECU learns trims in this session. A session that
     * keeps the suspend armed counts as one whose ECU learns none.
     */
    boolean sessionLearns() {
        if (learnsForUnitTest != null) {
            return learnsForUnitTest;
        }
        return VeKeepArmed.learnsTrims(closedLoop && learning, keepArmed && detector);
    }

    /** Test seam: what the session is told about the ECU's trim learning instead of {@link #sessionLearns}'s rule. */
    @Nullable
    Boolean learnsForUnitTest;

    /** Begins a clear of the table now, as if its trigger held (the facts are still asked before each step). */
    void beginClear(int table) {
        clear.begin(table, tunes.get(table), rescueFrames.newest(table));
    }

    /** As the pane has it ([tag:ve_trim_floor]): an upload on its way or a richer write due goes first. */
    boolean uploadWaits() {
        return writer != null && writer.active() && (writer.inFlight() || writer.richerDue(time, engine.judgedTimes()));
    }

    /**
     * Key off and on: the ECU loads the trims its flash holds, its short-term trims start at 0, and closed loop wakes
     * {@code closedLoopAfter} seconds later. A live session ends (the link is lost).
     */
    void keyCycle(double closedLoopAfter) {
        if (writer != null && writer.active()) {
            writer.stop("Key off.");
        }
        if (clear != null) {
            clear.stop();
        }
        if (flash != null) {
            trims = new double[flash.length][][];
            for (int c = 0; c < flash.length; c++) {
                trims[c] = new double[flash[c].length][];
                for (int row = 0; row < flash[c].length; row++) {
                    trims[c][row] = flash[c][row].clone();
                }
            }
        }
        for (double[] region : integrators) {
            Arrays.fill(region, 0);
        }
        Arrays.fill(stftValue, 1);
        closedLoopDelay = time + closedLoopAfter;
    }

    /** How often the console reads the ECU's trims during a session. */
    double trimReadSeconds = 0.5;
    /** How long after it was asked for a trim read answers: a slow link. */
    double trimReadLag;
    /** The trim reads fail (null), per cylinder. */
    final boolean[] trimReadFails = new boolean[2];
    private double nextTrimRead;
    /** Trim reads answered, for tests that count them. */
    int trimReads;

    void run(Scenario scenario, double seconds) {
        double end = time + seconds;
        while (time < end) {
            step(scenario);
        }
    }

    private void step(Scenario scenario) {
        double[] point = scenario.at(time);
        double rpm = point[0];
        rpmNow = rpm;
        double load = point[1];
        ecu.update(time);
        // [tag:ve_keep_armed] The tuning detector keeps the overrun fuel cut off.
        boolean cut = point[3] >= 0.5 && !suspended();
        for (int c = 0; c < 2; c++) {
            double ecuVe = ecuVe(ecu.ram, c, rpm, load);
            double trim = trims == null ? 0 : TableRebin.lookup(tunes.get(c).ve.x, tunes.get(c).ve.y, boxed(trims[c]), rpm, load);
            double trueVe = trueVe(c, rpm, load);
            // Fuel and air flow per second, in VE x kPa x rpm.
            double injected = cut ? 0 : ecuVe * (1 + trim) * stftValue[c] * enrichment * cltEnrichment * load
                * rpm;
            double evaporated = filmMass[c] * PLANT_STEP * Math.max(rpm, 400) / (120 * filmCycles);
            filmMass[c] += film * injected * PLANT_STEP - evaporated;
            double delivered = (1 - film) * injected + evaporated / PLANT_STEP;
            double lambda = cut ? cutLambda : trueVe * load * rpm / delivered;
            cylinderLambda[c][historyIndex] = lambda;
            double delay = transport[c] + transportCycles[c] * 120 / Math.max(rpm, 400) + delayError;
            int back = (int) Math.round(delay / PLANT_STEP);
            if (back >= cylinderLambda[c].length) {
                throw new IllegalStateException("true delay " + delay + " s is longer than the plant's lambda history");
            }
            double seen = cylinderLambda[c][Math.floorMod(historyIndex - back, cylinderLambda[c].length)];
            sensor[c] += (seen - sensor[c]) * PLANT_STEP / sensorLag[c];
            if (ecuNoise != null && time >= nextNoise) {
                double sigma = ecuNoise[c][0];
                double tau = ecuNoise[c][1];
                double a = tau <= FAST_STEP ? 0 : Math.exp(-FAST_STEP / tau);
                noiseState[c] = a * noiseState[c] + Math.sqrt(1 - a * a) * sigma * random.nextGaussian();
            }
            if (closedLoop) {
                closedLoop(c, rpm, load, cut);
            } else if (stft && suspended()) {
                stftValue[c] = 1;
            } else if (stft && !cut && rpm > 600) {
                stftValue[c] = clamp(stftValue[c] + STFT_GAIN * (reversed(c, rpm, load, sensor[c]) - 1) * PLANT_STEP,
                    1 - STFT_LIMIT, 1 + STFT_LIMIT);
            }
            if (!cut && session != null) {
                worstLean = Math.max(worstLean, lambda - 1);
            }
            if (!cut && rpm > 600 && lambda - 1 > 0.02) {
                leanSeconds[c] += PLANT_STEP;
            }
        }
        if (ecuNoise != null && time >= nextNoise) {
            nextNoise = time + FAST_STEP;
        }
        historyIndex = (historyIndex + 1) % cylinderLambda[0].length;
        if (time >= nextPoll) {
            if (!framesPaused) {
                poll(rpm, load, point[2], cut);
            }
            nextPoll = time + (1 + 0.4 * (random.nextDouble() - 0.5)) / pollHz;
        }
        if (time >= nextTick && writer != null) {
            writer.tick(time, () -> newestFrame, engine.judgedTimes(), hold);
            // As the pane's readTrimsLive: after the writes of the tick, and none asked for while an upload waits
            // ([tag:ve_trim_floor]); a read put off goes out on the next tick the link is free.
            if (trims != null && !trimsOnOtherLoad && time >= nextTrimRead && !uploadWaits()) {
                for (int c = 0; c < 2; c++) {
                    session.trimsRead(c, trimReadFails[c] ? null : ramTrims()[c], time - trimReadLag,
                        sessionLearns());
                }
                trimReads++;
                nextTrimRead = time + trimReadSeconds;
            }
            if (clear != null) {
                // As the pane's tick: after the writes, never while an upload waits.
                clear.tick();
                if (autoTrigger) {
                    clear.maybeBegin(rescueFrames, tunes, t -> true);
                }
            }
            nextTick = time + TICK;
        }
        if (writer != null && writer.active()) {
            boolean suspended = suspended();
            if (suspended && Double.isNaN(firstSuspended)) {
                firstSuspended = time;
            } else if (!suspended && !Double.isNaN(firstSuspended)) {
                lapsedSeconds += PLANT_STEP;
                if (wasSuspended) {
                    lapses++;
                }
            }
            wasSuspended = suspended;
        }
        time += PLANT_STEP;
    }

    private void poll(double rpm, double load, double tps, boolean cut) {
        double rear = ecuNoise != null ? reading(0) : (Double.isNaN(stuck[0]) ? sensor[0] : stuck[0])
            * (1 + noise * random.nextGaussian());
        double front = ecuNoise != null ? reading(1) : (Double.isNaN(stuck[1]) ? sensor[1] : stuck[1])
            * (1 + noise * random.nextGaussian());
        rear = reversed(0, rpm, load, rear);
        front = reversed(1, rpm, load, front);
        if (cruise != null && !cut) {
            int nearest = nearest(load, loadBins) * rpmBins.length + nearest(rpm, rpmBins);
            rear = cruise.read(0, time, nearest, rear);
            front = cruise.read(1, time, nearest, front);
        }
        polls++;
        if (!Double.isNaN(keptHz) && Math.floor(polls * keptHz / pollHz) == Math.floor((polls - 1) * keptHz / pollHz)) {
            // Dropped after the readings, so the numbers drawn are the same as with every frame kept.
            return;
        }
        Map<String, Double> frame = VeAutotuneTestModel.frame(METRIC, rpm, load, rear, front);
        frame.put("TPSValue", tps);
        frame.put("currentVe", ecuVe(ecu.ram, 0, rpm, load));
        frame.put("ve2value", ecuVe(ecu.ram, 1, rpm, load));
        frame.put("Gego", 100 * stftValue[0]);
        frame.put("egoCorrectionForVeAnalyze", 100 * stftValue[0]);
        frame.put("stftCorrection1", 100 * (stftValue[0] - 1));
        frame.put("stftCorrection2", 100 * (stftValue[1] - 1));
        frame.put("egoCorrectionForVeAnalyze2", 100 * stftValue[1]);
        frame.put("dfcoActive", cut ? 1.0 : 0.0);
        if (cut && cutInvalid) {
            frame.put("wb1isValid", 0.0);
            frame.put("wb2isValid", 0.0);
        }
        frame.put("fuelCutReason", cut ? 1.0 : 0.0);
        frame.put("running_intakeTemperatureCoefficient", enrichment);
        frame.put(VeMapChannels.CLT_COEFFICIENT, cltEnrichment);
        frame.put("totalFuelCorrection", enrichment * cltEnrichment);
        if (detector) {
            frame.put("isTuningNow", suspended() ? 1.0 : 0.0);
        }
        if (rescueChannels) {
            boolean correcting = !suspended() && (closedLoop ? !cut && rpm > 600 && time >= closedLoopDelay
                : stft && !cut && rpm > 600);
            frame.put("stftCorrectionState", correcting ? 0.0 : suspended() ? 2.0 : cut ? 7.0 : 1.0);
            frame.put("isLaunchCondition", 0.0);
        }
        if (trims != null) {
            frame.put("ltftCorrecting", 1.0);
            frame.put("ltftCorrection1", 100 * TableRebin.lookup(tunes.get(0).ve.x, tunes.get(0).ve.y, boxed(trims[0]), rpm, load));
            frame.put("ltftCorrection2", 100 * TableRebin.lookup(tunes.get(1).ve.x, tunes.get(1).ve.y, boxed(trims[1]), rpm, load));
        }
        VeAutotuneFrame sample = new VeAutotuneFrame(time, frame, true, !filtered);
        engine.add(sample);
        guard.add(sample, engine.liveHeld, engine.liveAfterStart, engine.liveWideband);
        if (rescueFrames != null) {
            rescueFrames.add(sample, engine.liveWideband);
        }
        newestFrame = time;
    }

    /**
     * One step of the firmware's closed loop for a cylinder: the active region's STFT integrates the fixed error toward
     * the plain target (held outside it), then the LTFT of the nearest cell learns toward STFT - 1 with the firmware's
     * weight and quirk of the last bins (getClosestBin).
     */
    private void closedLoop(int c, double rpm, double load, boolean cut) {
        // [tag:ve_keep_armed] While the tuning detector suspends: no correction and no learning (stftDisabledTuning).
        if (cut || rpm <= 600 || time < closedLoopDelay || suspended()) {
            stftValue[c] = 1;
            return;
        }
        int region = rpm < IDLE_BELOW_RPM ? 0 : load < OVERRUN_BELOW_KPA ? 3 : load > POWER_ABOVE_KPA ? 1 : 2;
        double error = reversed(c, rpm, load, ecuNoise != null ? reading(c) : sensor[c]) - 1;
        if (Math.abs(error) >= STFT_DEADBAND) {
            double step = (error > 0 ? STFT_ERROR : -STFT_ERROR) * PLANT_STEP / REGIONS[region][1];
            integrators[c][region] = clamp(integrators[c][region] + step, -REGIONS[region][0], REGIONS[region][0]);
        }
        stftValue[c] = 1 + integrators[c][region];
        if (!learning || trims == null || Math.abs(stftValue[c] - 1) < LTFT_DEADBAND) {
            return;
        }
        double[] y = closest(load, loadBins);
        double[] x = closest(rpm, rpmBins);
        if (Math.abs(x[1]) > 0.5 || Math.abs(y[1]) > 0.5) {
            return;
        }
        double weight = 1 - Math.hypot(x[1], y[1]) / Math.hypot(0.5, 0.5);
        double k = PLANT_STEP / clamp(REGIONS[region][2], 1, 3000) * weight;
        int row = (int) y[0];
        int col = (int) x[0];
        double trim = trims[c][row][col];
        trims[c][row][col] = clamp(trim + k * (stftValue[c] - 1 - trim), -LTFT_LIMIT, LTFT_LIMIT);
    }

    /** A reading as {@link #reversion} makes it look. */
    private double reversed(int c, double rpm, double load, double value) {
        return reversion == null ? value : reversion.read(c, time, rpm, load, value);
    }

    /** What cylinder c's wideband reads now: the lagged sensor or its stuck value, with {@link #ecuNoise}. */
    private double reading(int c) {
        return (Double.isNaN(stuck[c]) ? sensor[c] : stuck[c]) * (1 + noiseState[c]);
    }

    /** The bike's widebands as model.py has them: rear 4.7 % white, front 1.4 % with a 0.18 s time constant. */
    void modelWidebands() {
        ecuNoise = new double[][]{{0.047, 0}, {0.014, 0.18}};
        closedLoopDelay = 30;
    }

    /** priv::getClosestBin: index and fraction, the search between the last two bins stopping one short. */
    static double[] closest(double value, double[] bins) {
        int last = bins.length - 1;
        if (value <= bins[0]) {
            return new double[]{0, (value - bins[0]) / (bins[1] - bins[0])};
        }
        if (value >= bins[last]) {
            return new double[]{last, (value - bins[last]) / (bins[last] - bins[last - 1])};
        }
        int index = 0;
        while (index < last - 1 && bins[index] + bins[index + 1] < 2 * value) {
            index++;
        }
        return new double[]{index, (value - bins[index]) / (bins[index + 1] - bins[index])};
    }

    /** The index of the breakpoint nearest to the value. */
    static int nearest(double value, double[] bins) {
        int best = 0;
        for (int i = 1; i < bins.length; i++) {
            if (Math.abs(bins[i] - value) < Math.abs(bins[best] - value)) {
                best = i;
            }
        }
        return best;
    }

    /** The learned trims the ECU's RAM holds now, a copy per cylinder [row][col]; null for none. */
    @Nullable
    double[][][] ramTrims() {
        if (trims == null) {
            return null;
        }
        double[][][] copy = new double[trims.length][][];
        for (int c = 0; c < trims.length; c++) {
            copy[c] = new double[trims[c].length][];
            for (int row = 0; row < trims[c].length; row++) {
                copy[c][row] = trims[c][row].clone();
            }
        }
        return copy;
    }

    double trueVe(int cylinder, double rpm, double load) {
        return ecuVe(startVe, cylinder, rpm, load) * truth.ratio(cylinder, rpm, load);
    }

    double ecuVe(ConfigurationImage image, int cylinder, double rpm, double load) {
        Double[][] values = ConfigurationImageGetterSetter.getArrayValues(fields[cylinder], image);
        return TableRebin.lookup(tunes.get(cylinder).ve.x, tunes.get(cylinder).ve.y, values, rpm, load);
    }

    /** VE in the ECU's RAM over the true VE at a cell's breakpoints, minus 1. */
    double cellError(int cylinder, int row, int col) {
        return ecuVe(ecu.ram, cylinder, rpmBins[col], loadBins[row]) / trueVe(cylinder, rpmBins[col],
            loadBins[row]) - 1;
    }

    /** What the ECU's RAM delivers over what the engine needs at a point, minus 1. */
    double pointError(int cylinder, double rpm, double load) {
        double trim = trims == null ? 0 : TableRebin.lookup(tunes.get(cylinder).ve.x, tunes.get(cylinder).ve.y,
            boxed(trims[cylinder]), rpm, load);
        return ecuVe(ecu.ram, cylinder, rpm, load) * (1 + trim) / trueVe(cylinder, rpm, load) - 1;
    }

    static Double[][] boxed(double[][] values) {
        Double[][] boxed = new Double[values.length][];
        for (int i = 0; i < values.length; i++) {
            boxed[i] = Arrays.stream(values[i]).boxed().toArray(Double[]::new);
        }
        return boxed;
    }

    private static double clamp(double value, double low, double high) {
        return Math.max(low, Math.min(high, value));
    }

    /** Holds the cell at (row, col) on its breakpoints, those of {@link VeAutotuneTestModel#RPM_BINS} and its load. */
    static Scenario hold(int row, int col) {
        return t -> new double[]{RPM_BINS[col], LOAD_BINS_KPA[row], 30, 0};
    }

    /** Holds the cell at (row, col) on this dyno's own breakpoints. */
    Scenario holdOwn(int row, int col) {
        double rpm = rpmBins[col];
        double load = loadBins[row];
        return t -> new double[]{rpm, load, 30, 0};
    }

    /**
     * Constant-throttle pulls at {@code rate} rpm/s from {@code fromRpm} to {@code toRpm}, load rising from
     * {@code fromLoad} to {@code toLoad} with RPM, each followed by an overrun fuel cut back down and a short idle.
     */
    static Scenario pulls(double rate, double fromRpm, double toRpm, double fromLoad, double toLoad) {
        double pull = (toRpm - fromRpm) / rate;
        double overrun = 3;
        double settle = 1.5;
        double cycle = pull + overrun + settle;
        return t -> {
            double inCycle = t % cycle;
            if (inCycle < settle) {
                return new double[]{fromRpm, fromLoad, 30, 0};
            }
            if (inCycle < settle + pull) {
                double share = (inCycle - settle) / pull;
                return new double[]{fromRpm + (toRpm - fromRpm) * share, fromLoad + (toLoad - fromLoad) * share, 30, 0};
            }
            double share = (inCycle - settle - pull) / overrun;
            return new double[]{toRpm + (fromRpm - toRpm) * share, 30, 0, 1};
        };
    }

    /** Per cylinder and cell, the VE values the ECU's RAM held, in order. */
    List<Double>[][][] history() {
        return ecu.history;
    }

    /** Direction changes of a cell's writes: hunting. */
    int reversals(int cylinder, int row, int col) {
        List<Double> values = ecu.history[cylinder][row][col];
        int count = 0;
        double last = 0;
        for (int i = 1; i < values.size(); i++) {
            double step = Math.signum(values.get(i) - values.get(i - 1));
            if (step != 0 && last != 0 && step != last) {
                count++;
            }
            if (step != 0) {
                last = step;
            }
        }
        return count;
    }

    /** [tag:ve_keep_armed] A keep-armed write on the dyno's link. */
    private static final class KeepJob {
        double start;
        boolean started;
        int offset;
        byte[] bytes;
        java.util.function.BooleanSupplier wanted;
        Consumer<VeKeepArmed.Answer> result;
        /** The ECU neither takes nor answers it. */
        boolean noAnswer;
    }

    /** The ECU: Tuning's working tune and the ECU's RAM, which takes each edit after the upload delay. */
    final class Ecu implements VeApplySequence.Ecu {
        @SuppressWarnings("unchecked")
        final List<Double>[][][] history = new List[2][loadBins.length][rpmBins.length];
        ConfigurationImage working;
        ConfigurationImage ram;
        double uploadDelay;
        /** Uploads that never arrive. */
        boolean lose;
        boolean manual;
        boolean editsAllowed = true;
        /**
         * [tag:ve_keep_armed_rear_bytes] Tuning's edit leaves the rear table's bytes as they were, as a change of a rear
         * cell does that rounds back to the bytes the cell had: nothing of it reaches the ECU's rear table.
         */
        boolean rearRoundsBack;
        Object connection = new Object();
        private ConfigurationImage pending;
        private double arrives = Double.POSITIVE_INFINITY;
        private double now;
        int edits;
        /** Undo steps the edits made: a new one whenever the group changes. */
        int undoSteps;
        @Nullable
        private Object lastGroup;
        /** [tag:ve_keep_armed] The keep-armed write waiting for or on the link; null when none is. */
        @Nullable
        private KeepJob keepJob;

        Ecu(ConfigurationImage image, double uploadDelay) {
            working = image.clone();
            ram = image.clone();
            this.uploadDelay = uploadDelay;
        }

        void update(double now) {
            this.now = now;
            if (history[0][0][0] == null) {
                record();
            }
            keepArmedLink(now);
            if (pending != null && now >= arrives) {
                // [tag:ve_keep_armed] Tuning sends only what differs: the upload touches table 0 when it changes it.
                if (!Arrays.equals(table0(ram), table0(pending))) {
                    suspendedUntil = arrives + SUSPEND_SECONDS;
                }
                ram = pending;
                pending = null;
                record();
            }
        }

        private void record() {
            for (int c = 0; c < 2; c++) {
                Double[][] values = ConfigurationImageGetterSetter.getArrayValues(fields[c], ram);
                for (int row = 0; row < loadBins.length; row++) {
                    for (int col = 0; col < rpmBins.length; col++) {
                        if (history[c][row][col] == null) {
                            history[c][row][col] = new ArrayList<>();
                        }
                        List<Double> list = history[c][row][col];
                        if (list.isEmpty() || !list.get(list.size() - 1).equals(values[row][col])) {
                            list.add(values[row][col]);
                        }
                    }
                }
            }
        }

        /** The dyno moves no trims: the engine runs throughout. */
        @Override
        public boolean engineStopped() {
            return false;
        }

        @Override
        public boolean edit(Consumer<ConfigurationImage> edit) {
            return edit(edit, new Object());
        }

        @Override
        public boolean edit(Consumer<ConfigurationImage> edit, Object group) {
            if (!editsAllowed) {
                return false;
            }
            ConfigurationImage edited = working.clone();
            edit.accept(edited);
            if (rearRoundsBack) {
                int offset = fields[0].getOffset();
                System.arraycopy(working.getContent(), offset, edited.getContent(), offset, fields[0].getSize());
            }
            if (onWrite != null) {
                for (int c = 0; c < 2; c++) {
                    Double[][] before = ConfigurationImageGetterSetter.getArrayValues(fields[c], working);
                    Double[][] after = ConfigurationImageGetterSetter.getArrayValues(fields[c], edited);
                    for (int row = 0; row < before.length; row++) {
                        for (int col = 0; col < before[row].length; col++) {
                            if (!before[row][col].equals(after[row][col])) {
                                onWrite.accept(new double[]{now, c, row, col, before[row][col], after[row][col]});
                            }
                        }
                    }
                }
            }
            working = edited;
            edits++;
            if (group != lastGroup) {
                undoSteps++;
                lastGroup = group;
            }
            if (!lose && !manual) {
                pending = edited.clone();
                // [tag:ve_keep_armed] One link: an upload asked for while a keep-armed write is on it goes out after it.
                double free = Math.max(now, linkBusyUntil);
                double busy = free;
                if (keepJob != null && (keepJob.started || keepJob.wanted.getAsBoolean())) {
                    free = Math.max(free, keepJob.start + keepArmedHolds(keepJob.noAnswer));
                    keptWaiting.add(free - busy);
                }
                arrives = free + uploadDelay;
            }
            return true;
        }

        /**
         * [tag:ve_keep_armed] One request on the link: when it gets the link it is sent only if still wanted and the
         * RAM holds the bytes; it reaches the ECU {@link #keepArmedLink} later, which starts the suspend anew.
         */
        @Override
        public void keepArmed(int offset, byte[] bytes, java.util.function.BooleanSupplier stillWanted,
                              Consumer<VeKeepArmed.Answer> result) {
            keepArmedTries.add(now);
            keepArmedWanted.add(stillWanted);
            KeepJob job = new KeepJob();
            job.start = Math.max(pending != null ? Math.max(now, arrives) : now, linkBusyUntil);
            job.offset = offset;
            job.bytes = bytes.clone();
            job.wanted = stillWanted;
            job.result = result;
            job.noAnswer = keepArmedNoAnswer
                || keepArmedNoAnswerShare > 0 && keepArmedDraws.nextDouble() < keepArmedNoAnswerShare;
            keepJob = job;
        }

        private void keepArmedLink(double now) {
            KeepJob job = keepJob;
            if (job == null || now < job.start) {
                return;
            }
            if (!job.started) {
                if (!job.wanted.getAsBoolean() || connection == null
                        || !Arrays.equals(ram.getRange(job.offset, job.bytes.length), job.bytes)) {
                    keepJob = null;
                    keepArmedNotSent++;
                    job.result.accept(null);
                    return;
                }
                job.started = true;
            }
            double end = job.start + keepArmedHolds(job.noAnswer);
            if (now < end) {
                return;
            }
            keepJob = null;
            if (job.noAnswer) {
                job.result.accept(VeKeepArmed.Answer.UNANSWERED);
                return;
            }
            if (keepArmedFails) {
                job.result.accept(VeKeepArmed.Answer.REFUSED);
                return;
            }
            keepArmedSame.add(Arrays.equals(ram.getRange(job.offset, job.bytes.length), job.bytes));
            keepArmedWrites.add(end);
            suspendedUntil = Math.max(suspendedUntil, end + SUSPEND_SECONDS);
            job.result.accept(VeKeepArmed.Answer.TAKEN);
        }

        @Override
        public ConfigurationImage working() {
            return working;
        }

        @Override
        public ConfigurationImage ram() {
            return connection == null ? null : ram;
        }

        @Override
        public Object connection() {
            return connection;
        }

        @Override
        public boolean manualWrite() {
            return manual;
        }

        @Override
        public void readTrims(Consumer<double[][][]> result) {
            result.accept(rescue && connection != null ? ramTrims() : null);
        }

        @Override
        public void resetTrims(Consumer<Boolean> result) {
            result.accept(false);
        }

        @Override
        public VeLtftTrims.ZeroCell zeroCell(int bank, int row, int col) {
            return VeApplySequenceTest.FakeEcu.layout().zeroCell(bank, row, col, working.getByteOrder());
        }

        /**
         * The rich-only trim clear: the ECU takes into its RAM ({@link #trims}) what the bytes sent set, decoded as
         * the console reads the trims.
         */
        @Override
        public void zeroTrimCell(VeLtftTrims.ZeroCell cell, java.util.function.BooleanSupplier stillWanted,
                                 Consumer<Boolean> result) {
            if (!stillWanted.getAsBoolean()) {
                result.accept(null);
                return;
            }
            if (!rescue || trims == null || connection == null) {
                result.accept(false);
                return;
            }
            for (double[] write : VeApplySequenceTest.FakeEcu.landed(cell, working.getByteOrder())) {
                int bank = (int) write[0];
                int row = (int) write[1];
                int col = (int) write[2];
                trimWrites.add(new double[]{bank, row, col, write[3], trims[bank - 1][row][col]});
                trims[bank - 1][row][col] = write[3];
            }
            result.accept(true);
        }

        /** The save command: the flash takes the trims the RAM holds. */
        @Override
        public void saveTrims(Consumer<Boolean> result) {
            if (!rescue || trims == null) {
                result.accept(false);
                return;
            }
            flash = ramTrims();
            result.accept(true);
        }
    }
}
