package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ui.hd81.HdConstants;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Exhaust reversion detection for one cylinder. Air pulled back past the sensor (valve overlap, low exhaust flow)
 * makes the wideband read falsely lean. A real VE error reads steady, answers the closed loop and agrees with the
 * other cylinder, which breathes from the same plenum; reversion reads lean, chatters, leaves the closed loop at
 * its limit and makes this cylinder's implied VE impossible next to the other's. Per point:
 * <pre>
 * persistent = (implied VE / other cylinder's &gt; 1.30  OR  (F &gt; 1.06 AND two of: prone zone, chatter, STFT rail))
 *              widened by {@link #DILATE} samples
 * pulse      = lean spike of the raw trace AND (prone zone OR chatter)
 * </pre>
 * Sample counts are 25 Hz values scaled to the frame rate, so they cover the same time at any rate. Windows are
 * centred: a point is decided once the frames after it exist. Only hd81 (Milwaukee-Eight) is known to need this.
 * <p>
 * One sample per engine frame, in the same order and trimmed together with the engine's history, so an index
 * means the same frame in both.
 */
final class VeReversionGate {
    static final double LEAN = 0.06;
    static final double RATIO_MAX = 1.30;
    static final double NOISE = 0.030;
    static final double SPIKE_K = 3.5;
    static final double SPIKE_FLOOR = 0.004;
    static final double RAIL_TOLERANCE = 0.004;
    /** A cell is held when this share of its weight is flagged. */
    static final double CELL_HOLD_SHARE = 0.40;
    /** Sample counts at 25 Hz. */
    static final int NOISE_WINDOW = 7;
    static final int SPIKE_WINDOW = 7;
    static final int RAIL_RUN = 3;
    static final int DILATE = 2;
    static final double REFERENCE_STEP = 0.04;
    private static final double RATE_TOLERANCE = 0.05;
    private static final int MIN_CENTRED = 3;
    private static final double DEFAULT_RAIL = 1.25;
    /** Prone zones in the table's stored load units (kPa for MAP-based load), inclusive. */
    static final double DECEL_MAX_LOAD = 28;
    static final double DECEL_MIN_RPM = 1400;
    static final double LUG_MIN_LOAD = 50;
    static final double LUG_MAX_RPM = 1300;

    private final Rails rails;
    private final List<Sample> samples = new ArrayList<>();
    private double rateFactor = 1;
    /** Evidence counts in points decided, for diagnostics. */
    final int[] evidence = new int[Evidence.values().length];

    enum Evidence {
        LEAN, IMPLAUSIBLE, NOISY, RAIL, SPIKE, PRONE, PERSISTENT, PULSE
    }

    VeReversionGate(Rails rails) {
        this.rails = rails;
    }

    /** Reversion is checked on hd81 only; other boards keep every other check. */
    static boolean appliesTo(IniFileModel ini) {
        String signature = ini.getSignature();
        return signature != null && signature.contains(HdConstants.HD_81);
    }

    static boolean prone(double rpm, double load) {
        return load <= DECEL_MAX_LOAD && rpm >= DECEL_MIN_RPM || load >= LUG_MIN_LOAD && rpm <= LUG_MAX_RPM;
    }

    /** @param lambda the raw wideband reading, NaN when it cannot be used */
    void add(double lambda, double stft, double rpm, double load) {
        Sample previous = samples.isEmpty() ? null : samples.get(samples.size() - 1);
        Sample sample = new Sample(lambda, stft, rpm, load, rails.rail(rpm, load));
        sample.difference = previous == null ? Double.NaN : Math.abs(lambda - previous.lambda);
        sample.railRunStart = sample.railHit ? previous != null && previous.railHit ? previous.railRunStart
            : samples.size() : -1;
        samples.add(sample);
    }

    void clear() {
        samples.clear();
    }

    void trim(int count) {
        samples.subList(0, count).clear();
        for (Sample sample : samples) {
            sample.railRunStart = sample.railRunStart < 0 ? -1 : Math.max(0, sample.railRunStart - count);
        }
    }

    int size() {
        return samples.size();
    }

    /**
     * Samples per 25 Hz step, from the typical frame step; exactly 1 within 5 % of 0.04 s, as the reference does
     * so 25 Hz logs keep their counts.
     */
    void setStep(double step) {
        if (!(step > 0) || Math.abs(step / REFERENCE_STEP - 1) <= RATE_TOLERANCE) {
            rateFactor = 1;
        } else {
            rateFactor = REFERENCE_STEP / step;
        }
    }

    double rateFactor() {
        return rateFactor;
    }

    /** A 25 Hz count at this rate: rounded half up, at least 1. */
    int count(int n) {
        if (rateFactor == 1) {
            return n;
        }
        return Math.max(1, (int) Math.floor(n * rateFactor + 0.5));
    }

    /** A centred 25 Hz window at this rate, kept odd and at least 3. */
    int window(int n) {
        int m = count(n);
        if (n % 2 == 1 && m % 2 == 0) {
            m++;
        }
        return Math.max(m, Math.min(MIN_CENTRED, n));
    }

    /** Later samples the decision of a point reading at {@code readAfter} needs. */
    int reach(int point, int readAfter) {
        int spike = window(SPIKE_WINDOW);
        return Math.max(readAfter + 2 * (spike / 2), point + count(RAIL_RUN));
    }

    /**
     * The evidence of one point; {@link #flagged} decides once its neighbours are decided too.
     * @param ratio this cylinder's implied VE over the other's, NaN when unknown
     * @param ok the wideband reading is usable
     * @param nearest the sample nearest to the reading time, {@code before} and {@code after} around it
     */
    void decide(int point, double factor, double ratio, boolean ok, int nearest, int before, int after) {
        Sample p = samples.get(point);
        decide(point, factor, ratio, ok, noise(nearest), spike(before) || spike(after),
            p.railHit && railRun(point) >= count(RAIL_RUN), prone(p.rpm, p.load));
    }

    /** The decision from evidence already known; the harness feeds the reference's own evidence through here. */
    void decide(int point, double factor, double ratio, boolean ok, double noise, boolean spike, boolean rail,
                boolean prone) {
        Sample p = samples.get(point);
        boolean lean = factor > 1 + LEAN;
        boolean implausible = Double.isFinite(ratio) && ratio > RATIO_MAX;
        boolean noisy = noise > NOISE;
        int support = (prone ? 1 : 0) + (noisy ? 1 : 0) + (rail ? 1 : 0);
        p.ok = ok;
        p.persistent = ok && (implausible || lean && support >= 2);
        p.pulse = ok && spike && (prone || noisy);
        p.decided = true;
        if (ok) {
            count(Evidence.LEAN, lean);
            count(Evidence.IMPLAUSIBLE, implausible);
            count(Evidence.NOISY, noisy);
            count(Evidence.RAIL, rail);
            count(Evidence.SPIKE, spike);
            count(Evidence.PRONE, prone);
            count(Evidence.PERSISTENT, p.persistent);
            count(Evidence.PULSE, p.pulse);
        }
    }

    private void count(Evidence kind, boolean present) {
        if (present) {
            evidence[kind.ordinal()]++;
        }
    }

    /** Samples after a point that must be decided before it can be flagged. */
    int dilation() {
        return count(DILATE);
    }

    /** The decision of a decided point whose neighbours within {@link #dilation} are decided as far as they exist. */
    boolean flagged(int point) {
        Sample p = samples.get(point);
        if (p.pulse) {
            return true;
        }
        if (!p.ok) {
            return false;
        }
        int k = dilation();
        for (int j = Math.max(0, point - k); j <= Math.min(samples.size() - 1, point + k); j++) {
            if (samples.get(j).persistent) {
                return true;
            }
        }
        return false;
    }

    int railRun(int point) {
        Sample p = samples.get(point);
        int end = point;
        while (end + 1 < samples.size() && samples.get(end + 1).railHit) {
            end++;
        }
        return end - p.railRunStart + 1;
    }

    /** Median |change| of the raw trace between neighbouring samples around {@code i}. */
    double noise(int i) {
        int w = window(NOISE_WINDOW);
        double[] values = new double[w];
        int n = 0;
        for (int j = i - w / 2; j <= i + (w - 1) / 2; j++) {
            if (j >= 0 && j < samples.size() && !Double.isNaN(samples.get(j).difference)) {
                values[n++] = samples.get(j).difference;
            }
        }
        return n >= w / 2 + 1 ? median(values, n) : Double.NaN;
    }

    /**
     * One-sided Hampel test: the sample sits far above its centred median. The MAD is the centred median of each
     * sample's deviation from its own centred median, as the reference computes it.
     */
    boolean spike(int i) {
        if (i < 0 || i >= samples.size()) {
            return false;
        }
        Sample s = samples.get(i);
        double med = centredMedian(i);
        int w = window(SPIKE_WINDOW);
        double[] deviations = new double[w];
        int n = 0;
        for (int j = i - w / 2; j <= i + (w - 1) / 2; j++) {
            if (j >= 0 && j < samples.size()) {
                double deviation = Math.abs(samples.get(j).lambda - centredMedian(j));
                if (!Double.isNaN(deviation)) {
                    deviations[n++] = deviation;
                }
            }
        }
        double mad = n >= MIN_CENTRED ? median(deviations, n) : Double.NaN;
        return s.lambda - med > SPIKE_K * VeCellStatistics.MAD_SCALE * Math.max(mad, SPIKE_FLOOR);
    }

    private double centredMedian(int i) {
        Sample s = samples.get(i);
        int w = window(SPIKE_WINDOW);
        if (s.medianWindow != w) {
            double[] values = new double[w];
            int n = 0;
            for (int j = i - w / 2; j <= i + (w - 1) / 2; j++) {
                if (j >= 0 && j < samples.size() && !Double.isNaN(samples.get(j).lambda)) {
                    values[n++] = samples.get(j).lambda;
                }
            }
            s.median = n >= MIN_CENTRED ? median(values, n) : Double.NaN;
            // A median near the end of the samples may still change when more arrive.
            s.medianWindow = i + (w - 1) / 2 < samples.size() ? w : 0;
        }
        return s.median;
    }

    static double median(double[] values, int n) {
        double[] sorted = Arrays.copyOf(values, n);
        Arrays.sort(sorted);
        return n % 2 == 1 ? sorted[n / 2] : (sorted[n / 2 - 1] + sorted[n / 2]) / 2;
    }

    private static final class Sample {
        final double lambda;
        final double rpm;
        final double load;
        final boolean railHit;
        double difference;
        /** First sample of the run of rail hits this one belongs to, -1 when not a hit. */
        int railRunStart;
        double median = Double.NaN;
        int medianWindow;
        boolean decided;
        boolean ok;
        boolean persistent;
        boolean pulse;

        Sample(double lambda, double stft, double rpm, double load, double rail) {
            this.lambda = lambda;
            this.rpm = rpm;
            this.load = load;
            railHit = Double.isFinite(rail) && Math.abs(stft - rail) <= RAIL_TOLERANCE;
        }
    }

    /**
     * The closed loop's add limit where the ECU runs, as a multiplier (rusEFI computeStftBin order: idle below
     * maxIdleRegionRpm, else overrun below maxOverrunLoad, else power above minPowerLoad, else normal). A region
     * that may not add fuel has none. Without the settings, 1.25 everywhere.
     */
    static final class Rails {
        private final double idleRpm;
        private final double overrunLoad;
        private final double powerLoad;
        /** idle, overrun, power, normal */
        private final double[] rails;

        Rails(double idleRpm, double overrunLoad, double powerLoad, double[] maxAddPercent) {
            this.idleRpm = idleRpm;
            this.overrunLoad = overrunLoad;
            this.powerLoad = powerLoad;
            rails = new double[maxAddPercent.length];
            for (int i = 0; i < rails.length; i++) {
                rails[i] = maxAddPercent[i] > 0 ? 1 + maxAddPercent[i] / 100 : Double.NaN;
            }
        }

        static Rails of(IniFileModel ini, ConfigurationImage image) {
            Double idle = VeAutotune.setting(ini, image, "stft_maxIdleRegionRpm");
            Double overrun = VeAutotune.setting(ini, image, "stft_maxOverrunLoad");
            Double power = VeAutotune.setting(ini, image, "stft_minPowerLoad");
            double[] adds = new double[4];
            boolean all = idle != null && overrun != null && power != null;
            for (int i = 0; i < adds.length && all; i++) {
                Double add = VeAutotune.setting(ini, image, "stft_cellCfgs" + (i + 1) + "_maxAdd");
                all = add != null;
                adds[i] = all ? add : 0;
            }
            if (!all) {
                return new Rails(Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY,
                    new double[]{0, 0, 0, (DEFAULT_RAIL - 1) * 100});
            }
            return new Rails(idle, overrun, power, adds);
        }

        double rail(double rpm, double load) {
            int region = rpm < idleRpm ? 0 : load < overrunLoad ? 1 : load > powerLoad ? 2 : 3;
            return rails[region];
        }
    }
}
