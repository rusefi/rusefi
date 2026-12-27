package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static com.rusefi.ui.widgets.tune.VeLiveSessionTest.LOAD_FROM;
import static com.rusefi.ui.widgets.tune.VeLiveSessionTest.LOAD_TO;
import static com.rusefi.ui.widgets.tune.VeLiveSessionTest.PULL_FROM;
import static com.rusefi.ui.widgets.tune.VeLiveSessionTest.PULL_TO;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Below the high-load rows a reading counts as at most one sample of {@link VeCellStatistics#SAMPLE_SECONDS} (1/25 s),
 * whatever time it covers ({@link VeHighLoadRealTimeTest} pins the high-load rows). The data thresholds are in such
 * samples, so they mean their time on the cell at 25 frames a second or faster, and slower live data fills cells more
 * slowly in proportion: at 9.17 frames a second each threshold takes about 2.7 times its time on the cell.
 */
class VeRealTimeWeightTest {
    /** 2000 rpm and 50 kPa: a breakpoint of each axis, so the cell takes every reading there in full. */
    private static final int ROW = 1;
    private static final int COL = 1;
    /** Frames a second while the console records a full data log. */
    private static final double FULL_LOG_HZ = 9.17;

    @Test
    void aReadingCountsAsAtMostOneSampleWhateverTimeItCovers() {
        // A full data log's 0.109 s and the longest step of 0.25 s count as one sample each.
        assertEquals(1, VeCellStatistics.weight(1, 0.109), 1e-12);
        assertEquals(1, VeCellStatistics.weight(1, 0.25), 1e-12);
        assertEquals(1, VeCellStatistics.weight(1, 0.04), 1e-12);
        // A reading shorter than one sample counts its share of one.
        assertEquals(0.5, VeCellStatistics.weight(1, 0.02), 1e-12);
        assertEquals(0, VeCellStatistics.weight(1, 0), 0);
        assertEquals(0, VeCellStatistics.weight(1, -0.1), 0);
        // The corner share multiplies.
        assertEquals(0.5, VeCellStatistics.weight(0.5, 0.109), 1e-12);
        assertEquals(0.25 * 0.5, VeCellStatistics.weight(0.25, 0.02), 1e-12);
    }

    /** Per learned point of the steady cell: its seconds, its clean weight, and one sample a frame summed. */
    private static List<double[]> steadyCell(double hz) throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.image(true);
        VeAutotune rear = VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0)));
        VeAutotune front = VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(1)));
        VeAutotuneEngine engine = new VeAutotuneEngine(ini, Arrays.asList(rear, front));
        List<double[]> points = new ArrayList<>();
        double[] capped = {0};
        engine.setListener(point -> {
            if (rear.reason == null && point.collecting) {
                capped[0] += Math.min(1, point.seconds / VeCellStatistics.SAMPLE_SECONDS);
                points.add(new double[]{rear.seconds(ROW, COL), rear.proposal(ROW, COL).weight, capped[0]});
            }
        });
        int frames = (int) Math.round(8 * hz);
        for (int i = 0; i <= frames; i++) {
            engine.add(new VeAutotuneFrame(i / hz, VeAutotuneTestModel.frame(true, 2000, 50, 1.03, 1.03), true, true));
        }
        engine.finish();
        assertTrue(points.size() > 10, "learned points " + points.size());
        return points;
    }

    /** Seconds on the cell when its clean weight first reaches this; NaN when it never does. */
    private static double secondsAt(List<double[]> points, double weight) {
        for (double[] point : points) {
            if (point[1] >= weight - 1e-9) {
                return point[0];
            }
        }
        return Double.NaN;
    }

    @Test
    void aSteadyCellAtAFullLogsFrameRateIsDueAfterAbout2Point7SecondsOnTheCell() throws IniParsingException {
        List<double[]> points = steadyCell(FULL_LOG_HZ);
        double step = 1 / FULL_LOG_HZ;
        double due = secondsAt(points, VeLiveSession.DUE_WEIGHT);
        double passes = secondsAt(points, VeAutotune.MIN_WEIGHT);
        String what = String.format(Locale.ROOT, "due after %.3f s on the cell, past MIN_WEIGHT after %.3f s", due,
            passes);
        System.out.println(what);
        // One sample a frame: DUE_WEIGHT frames (about 2.73 s), up to one frame later; not the 1 s of 25 a second.
        assertTrue(due >= VeLiveSession.DUE_WEIGHT * step - 1e-9 && due < (VeLiveSession.DUE_WEIGHT + 1) * step
            + 1e-9, what);
        assertTrue(due > 2.6 && due < 2.9, what);
        // MIN_WEIGHT frames (about 0.55 s), up to one frame later; not the 0.2 s of 25 a second.
        assertTrue(passes >= VeAutotune.MIN_WEIGHT * step - 1e-9 && passes < (VeAutotune.MIN_WEIGHT + 1) * step
            + 1e-9, what);
        assertTrue(passes > 0.5 && passes < 0.7, what);
    }

    @Test
    void framesAt25AndAt50ASecondWeighOneSampleEach() throws IniParsingException {
        for (double hz : new double[]{25, 50}) {
            List<double[]> points = steadyCell(hz);
            for (double[] point : points) {
                assertEquals(point[2], point[1], 1e-9, hz + " frames a second, " + point[0] + " s on the cell");
            }
        }
    }

    /** One ride of the closed-loop dyno polled 25 times a second; the console gets {@code keptHz} of them a second. */
    private static final class Ride {
        final VeLiveDyno dyno;
        final List<double[]> writes = new ArrayList<>();
        final double start;

        Ride(double keptHz) throws IniParsingException {
            dyno = new VeLiveDyno(5, VeLiveSessionTest.SMOOTH, 0.3);
            dyno.pollHz = 25;
            dyno.keptHz = keptHz;
            dyno.onWrite = w -> writes.add(w.clone());
            dyno.run(VeLiveDyno.hold(1, 1), 2);
            dyno.startLive();
            start = dyno.time;
            VeLiveDyno.Scenario[] parts = {VeLiveDyno.hold(1, 1), VeLiveDyno.hold(2, 3), VeLiveDyno.hold(3, 2),
                VeLiveDyno.hold(0, 1), VeLiveDyno.pulls(1000, PULL_FROM, PULL_TO, LOAD_FROM, LOAD_TO)};
            double[] seconds = {8, 8, 8, 8, 6 * 7.8};
            for (int i = 0; i < parts.length; i++) {
                dyno.run(parts[i], seconds[i]);
            }
        }

        double firstWrite() {
            return writes.isEmpty() ? Double.NaN : writes.get(0)[0] - start;
        }

        double ve(int cylinder, int row, int col) {
            return dyno.ecuVe(dyno.ecu.ram, cylinder, dyno.rpmBins[col], dyno.loadBins[row]);
        }
    }

    /**
     * The same ride with every frame and thinned to 9.17 frames a second, each frame kept carrying the time since the
     * one before it: the thinned ride writes later and less, and its end tables differ from the full ride's.
     */
    @Test
    void aThinnedRideWritesLaterAndLessThanTheFullRide() throws IniParsingException {
        Ride full = new Ride(Double.NaN);
        Ride thinned = new Ride(FULL_LOG_HZ);
        assertFalse(full.writes.isEmpty(), "the full ride writes");
        double worst = 0;
        String where = "";
        for (int c = 0; c < 2; c++) {
            for (int row = 0; row < full.dyno.loadBins.length; row++) {
                for (int col = 0; col < full.dyno.rpmBins.length; col++) {
                    double difference = Math.abs(thinned.ve(c, row, col) / full.ve(c, row, col) - 1);
                    if (difference > worst) {
                        worst = difference;
                        where = c + " r" + row + "c" + col;
                    }
                }
            }
        }
        String what = String.format(Locale.ROOT,
            "first write %.2f s (every frame) and %.2f s (thinned) after Start; writes %d and %d; end tables differ "
                + "by at most %.2f %% (%s)", full.firstWrite(), thinned.firstWrite(), full.writes.size(),
            thinned.writes.size(), 100 * worst, where);
        System.out.println(what);
        // First write: 0.00 s with every frame, 0.82 s thinned (2.55 s before a written cell kept half of its data
        // and a cell 3 % or more off was due from 10 readings: the thinned ride's 9 frames a second reach 10 in 1.1 s).
        assertTrue(full.firstWrite() < 1.0, what);
        assertTrue(thinned.firstWrite() > 0.8 && thinned.firstWrite() < 0.9, what);
        assertTrue(thinned.firstWrite() > full.firstWrite(), what);
        // Writes: 42 with every frame, 23 thinned.
        assertTrue(full.writes.size() >= 33 && full.writes.size() <= 43, what);
        assertTrue(thinned.writes.size() <= full.writes.size() - 10, what);
        // End tables: up to 3.15 % apart (front r1c0).
        assertTrue(worst > 0.02 && worst < 0.05, what);
    }
}
