package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.regex.Pattern;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The calm crosshair of the cell target box: one averaged point that glides, a slide to a neighbouring cell, calm
 * words, the cell's colour behind the value only, and no glide timer when nothing needs it. Made-up points on a fake
 * clock, painted off screen; the cell the box shows is the steadied aim's, unchanged.
 */
public class VeCalmCrosshairTest {
    private static final boolean METRIC = true;
    /** Load rows 2 kPa apart in the middle, as on the owner's table between 34 and 50 kPa. */
    private static final VeCellAim.Axis RPM = VeCellAim.Axis.rpm(new Double[]{1000.0, 1500.0, 2000.0, 2500.0, 3000.0},
        5);
    private static final VeCellAim.Axis LOAD = VeCellAim.Axis.load(new Double[]{30.0, 36.0, 38.0, 40.0, 42.0, 44.0,
        50.0, 60.0}, 8, "kPa", 1);
    private static final double PAINTS = VeCellTarget.GLIDE_PER_SECOND;
    /** The pane hands over the frames in batches, about every 0.1 s. */
    private static final double BATCH = 0.1;

    interface Signal {
        /** {rpm, load} at this time. */
        double[] at(double time, Random noise);
    }

    /** What one paint showed. */
    private static final class Paint {
        double time;
        Point marker;
        Rectangle field;
        String caption;
        String words;
        String offsets;
        /** The box's accessible description and tooltip at this paint. */
        String description;
        String tip;
        /** The steadied aim at this paint: the cell logic as it was. */
        VeCellAim aim;
        /** The averaged point of the readings at this paint, computed here, as stored positions. */
        double[] averaged;
    }

    /** Frames at a rate through the steadied point, batches into the box, paints at 30 a second. */
    private static List<Paint> play(Signal signal, double rate, double seconds, Color fill) {
        List<Paint> paints = new ArrayList<>();
        VeSteadyAim steady = new VeSteadyAim();
        VeCellTarget box = new VeCellTarget();
        box.setSize(240, 300);
        double[] now = {0};
        box.clock = () -> now[0];
        Random noise = new Random(7);
        double nextFrame = 0;
        double nextBatch = 0;
        // The test's own average of the readings, each held until the next, carried to the paint's time.
        double[] average = null;
        double[] held = null;
        double heldAt = Double.NaN;
        for (int i = 0; i <= seconds * PAINTS; i++) {
            double t = i / PAINTS;
            if (t + 1e-9 >= nextBatch) {
                while (nextFrame <= t + 1e-9) {
                    double[] point = signal.at(nextFrame, noise);
                    steady.add(nextFrame, RPM, LOAD, point[0], point[1]);
                    if (average == null) {
                        average = point.clone();
                    } else {
                        double share = 1 - Math.exp(-(nextFrame - heldAt) / VeSteadyAim.CROSSHAIR_SECONDS);
                        average[0] += share * (held[0] - average[0]);
                        average[1] += share * (held[1] - average[1]);
                    }
                    held = point;
                    heldAt = nextFrame;
                    nextFrame += 1 / rate;
                }
                now[0] = t;
                VeCellAim aim = steady.aim();
                box.show(new VeCellTarget.Target("", aim, "84.2", fill, "Collecting", VeStatus.Level.WAITING)
                    .withDrawn(steady.drawn()));
                nextBatch += BATCH;
            }
            now[0] = t;
            paint(box);
            Paint paint = new Paint();
            paint.time = t;
            paint.marker = box.markersForUnitTest().get(0);
            paint.field = new Rectangle(box.boxesForUnitTest().get(0));
            paint.caption = box.captionsForUnitTest().isEmpty() ? "" : box.captionsForUnitTest().get(0);
            paint.words = box.stateWordsForUnitTest().isEmpty() ? "" : box.stateWordsForUnitTest().get(0);
            paint.offsets = box.offsetsForUnitTest().isEmpty() ? "" : box.offsetsForUnitTest().get(0);
            paint.description = box.getAccessibleContext().getAccessibleDescription();
            paint.tip = box.getToolTipText();
            paint.aim = steady.aim();
            double share = 1 - Math.exp(-(t - heldAt) / VeSteadyAim.CROSSHAIR_SECONDS);
            paint.averaged = new double[]{RPM.position(average[0] + share * (held[0] - average[0])),
                LOAD.position(average[1] + share * (held[1] - average[1]))};
            paints.add(paint);
        }
        return paints;
    }

    private static List<Paint> play(Signal signal, double rate, double seconds) {
        return play(signal, rate, seconds, CalibrationColorPalette.high());
    }

    /** A wobble of about 2 kPa across rows 2 kPa apart, at 2500 rpm. */
    private static final Signal WOBBLE = (t, r) -> new double[]{2500 + r.nextGaussian() * 15,
        40.6 + 1.6 * Math.sin(2 * Math.PI * 1.3 * t) + r.nextGaussian() * 0.4};
    /** A step of one cell in RPM, at 3 s. */
    private static final Signal STEP = (t, r) -> new double[]{t < 3 ? 2000 : 2500, 40};
    /** A slow ramp in load, 1 kPa a second from 37 kPa. */
    private static final Signal RAMP = (t, r) -> new double[]{2000, 37 + Math.max(0, t - 1)};
    /** A stab of several cells: 40 to 60 kPa at once, and back. */
    private static final Signal STAB = (t, r) -> new double[]{2000, t < 3 || t >= 5 ? 40 : 60};
    /** Steps at the table's first column and last row. */
    private static final Signal EDGES = (t, r) -> new double[]{t < 3 ? 1000 : 1500, t < 6 ? 50 : 60};

    /** Cells between the two paints' captions: 0 the same cell, 1 a neighbour, more a stab. */
    private static int cellsApart(Paint a, Paint b) {
        if (!a.aim.hasPoint() || !b.aim.hasPoint()) {
            return 99;
        }
        return Math.max(Math.abs(a.aim.column() - b.aim.column()), Math.abs(a.aim.row() - b.aim.row()));
    }

    /** Point 1: the crosshair is drawn at one averaged point, also when the steadied aim swaps to its median. */
    @Test
    public void theCrosshairIsDrawnAtOneAveragedPoint() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            // Holds, then moves within the cell and back: the steadied aim counts moves and swaps median and average.
            Signal inCell = (t, r) -> new double[]{t < 2 || t >= 4 ? 1950 : 2150, 40 + r.nextGaussian() * 0.2};
            for (double rate : new double[]{9.2, 25}) {
                List<Paint> paints = play(inCell, rate, 6);
                for (int i = 0; i < paints.size(); i++) {
                    Paint paint = paints.get(i);
                    if (paint.time < 0.5) {
                        continue;
                    }
                    // The same cell throughout: the crosshair is the averaged point inside it, as it was at most a
                    // batch and a frame ago (a frame's age within its batch is not known to the box).
                    assertEquals("2000 rpm - 40 kPa", paint.caption, "at " + paint.time);
                    double low = Double.POSITIVE_INFINITY;
                    double high = Double.NEGATIVE_INFINITY;
                    for (int j = Math.max(0, i - 7); j <= i; j++) {
                        double x = paint.field.x + (0.5 + (paints.get(j).averaged[0] - 2)) * paint.field.width;
                        low = Math.min(low, x);
                        high = Math.max(high, x);
                    }
                    double slack = 0.02 * paint.field.width + 3;
                    assertTrue(paint.marker.x >= low - slack && paint.marker.x <= high + slack, rate + " a second at "
                        + paint.time + ": " + paint.marker.x + " not in " + low + ".." + high);
                }
                assertTrue(paints.get(paints.size() - 1).aim.hasPoint());
            }
            // 9 and 25 readings a second look alike: the average counts seconds, not readings.
            List<Paint> slow = play(STEP, 9.2, 5);
            List<Paint> fast = play(STEP, 25, 5);
            for (int i = (int) (3.5 * PAINTS); i < slow.size(); i++) {
                assertEquals(slow.get(i).marker.x, fast.get(i).marker.x, 0.08 * slow.get(i).field.width,
                    "at " + slow.get(i).time);
            }
        });
    }

    /**
     * Points 2 and 3: between two paints the crosshair moves no more than the averaged point moved plus the slide's own
     * step, also across a change of cell (the picture slides to the neighbour); a stab of several cells snaps. The cell
     * shown is the steadied aim's at every paint.
     */
    @Test
    public void theCrosshairGlidesAndSlidesToTheNextCell() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (double rate : new double[]{9.2, 25}) {
                for (Signal signal : new Signal[]{WOBBLE, STEP, RAMP, STAB, EDGES}) {
                    List<Paint> paints = play(signal, rate, 9);
                    int changes = 0;
                    for (int i = 1; i < paints.size(); i++) {
                        Paint before = paints.get(i - 1);
                        Paint paint = paints.get(i);
                        // The cell shown is the steadied aim's, frame for frame.
                        assertEquals(paint.aim.caption(), paint.caption, "at " + paint.time);
                        if (cellsApart(before, paint) != 0) {
                            changes++;
                        }
                        if (paint.time < 0.5 || stabNear(paints, i)) {
                            continue;
                        }
                        // The averaged point's largest step over the last paints (the box carries it a batch
                        // behind), and the slide's own step: a cell in SLIDE_SECONDS.
                        double averagedX = 0;
                        double averagedY = 0;
                        for (int j = Math.max(1, i - 8); j <= i; j++) {
                            averagedX = Math.max(averagedX, Math.abs(paints.get(j).averaged[0]
                                - paints.get(j - 1).averaged[0]));
                            averagedY = Math.max(averagedY, Math.abs(paints.get(j).averaged[1]
                                - paints.get(j - 1).averaged[1]));
                        }
                        double slide = 1 / (PAINTS * VeCalmAim.SLIDE_SECONDS);
                        double allowedX = (averagedX + slide) * paint.field.width + 3;
                        double allowedY = (averagedY + slide) * paint.field.height + 3;
                        assertTrue(Math.abs(paint.marker.x - before.marker.x) <= allowedX, rate + "/s at " + paint.time
                            + ": " + before.marker + " to " + paint.marker + " allowed " + allowedX + " "
                            + before.caption + " to " + paint.caption);
                        assertTrue(Math.abs(paint.marker.y - before.marker.y) <= allowedY, rate + "/s at " + paint.time
                            + ": " + before.marker + " to " + paint.marker + " allowed " + allowedY + " "
                            + before.caption + " to " + paint.caption);
                    }
                    assertTrue(changes > 0 || signal == WOBBLE, "the signal changes the cell");
                }
            }
        });
    }

    /** A change of more than one cell within the last few paints: the picture snaps there, as before. */
    private static boolean stabNear(List<Paint> paints, int i) {
        for (int j = Math.max(1, i - 2); j <= i; j++) {
            if (cellsApart(paints.get(j - 1), paints.get(j)) > 1) {
                return true;
            }
        }
        return false;
    }

    private static final Pattern ROUNDED = Pattern.compile("(0|[+-][1-9][0-9]*0) rpm, (0|[+-][0-9]+(\\.5)?) kPa from "
        + "the cell");

    /** The point is past the shown cell's edge, or outside the table. */
    private static boolean leaving(VeCellAim aim) {
        return aim.outside() || Math.abs(aim.dx()) > 0.5 || Math.abs(aim.dy()) > 0.5;
    }

    /**
     * Point 4: the words change only after they held 0.3 s and at most every 0.5 s, the offsets are rounded and at most
     * every 0.5 s; both at once on a new cell and when the point leaves the cell. No signed zero.
     */
    @Test
    public void theWordsChangeCalmly() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (double rate : new double[]{9.2, 25}) {
                for (Signal signal : new Signal[]{WOBBLE, STEP, RAMP, STAB}) {
                    List<Paint> paints = play(signal, rate, 9);
                    double wordsAt = Double.NEGATIVE_INFINITY;
                    double offsetsAt = Double.NEGATIVE_INFINITY;
                    int wordChanges = 0;
                    for (int i = 1; i < paints.size(); i++) {
                        Paint before = paints.get(i - 1);
                        Paint paint = paints.get(i);
                        String at = rate + "/s at " + paint.time;
                        assertTrue(ROUNDED.matcher(paint.offsets).matches(), at + ": " + paint.offsets);
                        boolean newCell = !paint.caption.equals(before.caption);
                        // The point left the cell and the words say so at once: the offsets come with them.
                        boolean left = leaving(paint.aim) && !paint.words.equals(before.words);
                        if (newCell || leaving(paint.aim)) {
                            // At once: the words of the cell now shown, and of a point that left it.
                            assertEquals(paint.aim.stateText(), paint.words, at);
                        }
                        if (newCell || left) {
                            wordsAt = paint.time;
                            offsetsAt = paint.time;
                            continue;
                        }
                        if (!paint.words.equals(before.words)) {
                            wordChanges++;
                            if (!leaving(paint.aim)) {
                                assertTrue(paint.time - wordsAt >= VeCalmAim.WORDS_GAP - 1e-9, at + ": "
                                    + before.words + " to " + paint.words + " after " + (paint.time - wordsAt));
                                // The new words held VeCalmAim.WORDS_HOLD before they show.
                                for (int j = i - 1; j >= 0 && paints.get(j).time > paint.time - VeCalmAim.WORDS_HOLD
                                    + 0.11; j--) {
                                    assertEquals(paint.words, paints.get(j).aim.stateText(), at + " held since "
                                        + paints.get(j).time);
                                }
                            }
                            wordsAt = paint.time;
                        }
                        if (!paint.offsets.equals(before.offsets)) {
                            assertTrue(paint.time - offsetsAt >= VeCalmAim.OFFSETS_GAP - 1e-9, at + ": "
                                + before.offsets + " to " + paint.offsets);
                            offsetsAt = paint.time;
                        }
                    }
                    if (signal == WOBBLE) {
                        assertTrue(wordChanges <= 2 * 9, "words changed " + wordChanges + " times in 9 s");
                    }
                }
            }
        });
    }

    /**
     * The accessible text carries the offsets line the box shows, rounded and calmed, not the newest reading's own
     * offsets; the tooltip is the box's fixed explanation and carries no offsets.
     */
    @Test
    public void theAccessibleTextSaysTheOffsetsTheBoxShows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (double rate : new double[]{9.2, 25}) {
                for (Signal signal : new Signal[]{WOBBLE, STEP, RAMP}) {
                    int differ = 0;
                    for (Paint paint : play(signal, rate, 9)) {
                        String at = rate + "/s at " + paint.time + ": " + paint.description;
                        assertEquals(VeLiveWindow.html(VeCellTarget.TIP), paint.tip, at);
                        if (paint.offsets.isEmpty()) {
                            continue;
                        }
                        assertTrue(paint.description.contains(". " + paint.offsets + "."), paint.offsets + " in " + at);
                        String raw = VeCellTarget.offsetsLine(paint.aim);
                        if (!raw.equals(paint.offsets)) {
                            differ++;
                            assertFalse(paint.description.contains(". " + raw + "."), raw + " in " + at);
                        }
                    }
                    assertTrue(differ > 0, rate + "/s: the newest reading's offsets differ from the box's");
                }
            }
        });
    }

    /** Point 4: a small offset never reads "+0" or "-0". */
    @Test
    public void theOffsetsHaveNoSignedZero() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Signal near = (t, r) -> new double[]{1996 + 2 * Math.sin(t * 5), 40.2 * (t < 2 ? 1 : 0.996)};
            for (Paint paint : play(near, 9.2, 4)) {
                assertFalse(paint.offsets.matches(".*[+-]0([ .].*)?"), paint.offsets);
                assertTrue(ROUNDED.matcher(paint.offsets).matches(), paint.offsets);
            }
        });
    }

    /** Point 2: the glide's timer runs only while something moves, and only while the pane lets it. */
    @Test
    public void theGlideTimerRunsOnlyWhileTheCrosshairMoves() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeSteadyAim steady = new VeSteadyAim();
            VeCellTarget box = new VeCellTarget();
            box.setSize(240, 300);
            double[] now = {0};
            box.clock = () -> now[0];
            try {
                box.setGliding(true);
                for (double t = 0; t < 2; t += 0.1) {
                    steady.add(t, RPM, LOAD, 2000, 40);
                }
                now[0] = 2;
                box.show(new VeCellTarget.Target("", steady.aim(), "1", null, "", null).withDrawn(steady.drawn()));
                assertFalse(box.glidesForUnitTest(), "a held point: nothing moves, no timer");
                steady.add(2.1, RPM, LOAD, 2200, 40);
                now[0] = 2.1;
                box.show(new VeCellTarget.Target("", steady.aim(), "1", null, "", null).withDrawn(steady.drawn()));
                assertTrue(box.glidesForUnitTest(), "the crosshair glides to the new point");
                box.setGliding(false);
                assertFalse(box.glidesForUnitTest(), "the pane stopped the glide");
                box.setGliding(true);
                assertTrue(box.glidesForUnitTest());
                // It reaches the point: the timer stops by itself.
                now[0] = 6;
                box.glideTickForUnitTest();
                assertFalse(box.glidesForUnitTest(), "the crosshair arrived");
            } finally {
                box.setGliding(false);
            }
        });
    }

    /** Point 2: a point that stays where it is repaints nothing, also as its frames keep coming. */
    @Test
    public void aPointHeldStillRepaintsNothing() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeSteadyAim steady = new VeSteadyAim();
            VeCellTarget box = new VeCellTarget();
            box.setSize(240, 300);
            double[] now = {0};
            box.clock = () -> now[0];
            try {
                box.setGliding(true);
                int settled = -1;
                for (int i = 0; i < 100; i++) {
                    now[0] = i * BATCH;
                    steady.add(now[0], RPM, LOAD, i < 20 ? 2100 : 2000, 40);
                    box.show(new VeCellTarget.Target("", steady.aim(), "1", null, "", null)
                        .withDrawn(steady.drawn()));
                    if (box.glidesForUnitTest()) {
                        box.glideTickForUnitTest();
                    }
                    if (i == 80) {
                        settled = box.repaintsForUnitTest();
                    }
                }
                assertFalse(box.glidesForUnitTest());
                assertEquals(settled, box.repaintsForUnitTest(), "frames of a point held still repaint nothing");
            } finally {
                box.setGliding(false);
            }
        });
    }

    /**
     * A point that only jitters, away from the cell's edges, where the ring is free to follow it (2 rpm, 0.05 kPa, 20 readings a second, batches every 0.1 s) for two minutes: the
     * timer rests when nothing visible moves, under a tenth of the time, and the box repaints no more often than
     * readings arrive. Every repaint the box asks for is painted, as Swing would. A real move then still glides.
     */
    @Test
    public void aJitteringPointLetsTheTimerRest() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeSteadyAim steady = new VeSteadyAim();
            VeCellTarget box = new VeCellTarget();
            box.setSize(240, 300);
            double[] now = {0};
            box.clock = () -> now[0];
            Random noise = new Random(11);
            double rate = 20;
            double[] rpm = {2600};
            try {
                box.setGliding(true);
                double nextFrame = 0;
                double nextBatch = 0;
                int painted = box.repaintsForUnitTest();
                int start = painted;
                int inJitter = -1;
                long running = 0;
                long ticks = 0;
                double seconds = 120;
                List<Point> markers = new ArrayList<>();
                for (long i = 0; i <= (long) ((seconds + 3) * PAINTS); i++) {
                    double t = i / PAINTS;
                    now[0] = t;
                    if (t >= seconds && rpm[0] == 2600) {
                        // A real move inside the cell, a fifth of it: no slide, the crosshair alone moves.
                        rpm[0] = 2500;
                        markers.clear();
                    }
                    if (t + 1e-9 >= nextBatch) {
                        while (nextFrame <= t + 1e-9) {
                            boolean jitter = nextFrame < seconds;
                            steady.add(nextFrame, RPM, LOAD, rpm[0] + (jitter ? noise.nextGaussian() * 2 : 0),
                                40.6 + (jitter ? noise.nextGaussian() * 0.05 : 0));
                            nextFrame += 1 / rate;
                        }
                        box.show(new VeCellTarget.Target("", steady.aim(), "84.2", null, "Collecting",
                            VeStatus.Level.WAITING).withDrawn(steady.drawn()));
                        nextBatch += BATCH;
                    }
                    if (box.repaintsForUnitTest() != painted) {
                        paint(box);
                        painted = box.repaintsForUnitTest();
                        markers.add(new Point(box.markersForUnitTest().get(0)));
                    }
                    if (t < seconds) {
                        ticks++;
                        if (box.glidesForUnitTest()) {
                            running++;
                        }
                    } else if (inJitter < 0) {
                        inJitter = box.repaintsForUnitTest() - start;
                    }
                    if (box.glidesForUnitTest()) {
                        box.glideTickForUnitTest();
                        if (box.repaintsForUnitTest() != painted) {
                            paint(box);
                            painted = box.repaintsForUnitTest();
                            markers.add(new Point(box.markersForUnitTest().get(0)));
                        }
                    }
                }
                double share = running / (double) ticks;
                double perSecond = inJitter / seconds;
                assertTrue(share < 0.1, "the timer ran " + share * 100 + " % of the time");
                assertTrue(perSecond <= rate, perSecond + " repaints a second");
                // The move glides: the marker passes through several places, none of them a jump.
                java.util.Set<Point> places = new java.util.LinkedHashSet<>(markers);
                assertTrue(places.size() >= 5, "the move glides through " + places);
                for (int k = 1; k < markers.size(); k++) {
                    assertTrue(markers.get(k).distance(markers.get(k - 1)) < 15, "no jump: " + markers);
                }
                assertFalse(box.glidesForUnitTest(), "the crosshair arrived");
            } finally {
                box.setGliding(false);
            }
        });
    }

    /**
     * No timer while the box cannot be seen: hidden by the layout (Settings open on a low screen) or its window
     * minimised; it starts again once the box shows and the point still moves.
     */
    @Test
    public void noGlideTimerRunsWhileTheBoxCannotBeSeen() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeSteadyAim steady = new VeSteadyAim();
            VeCellTarget box = new VeCellTarget();
            box.setSize(240, 300);
            double[] now = {0};
            box.clock = () -> now[0];
            boolean[] minimised = {false};
            box.minimised = () -> minimised[0];
            double[] t = {0};
            Runnable move = () -> {
                for (int i = 0; i < 3; i++) {
                    t[0] += BATCH;
                    now[0] = t[0];
                    steady.add(t[0], RPM, LOAD, i % 2 == 0 ? 2000 : 2400, 40);
                    box.show(new VeCellTarget.Target("", steady.aim(), "1", null, "", null)
                        .withDrawn(steady.drawn()));
                    paint(box);
                }
            };
            try {
                box.setGliding(true);
                move.run();
                assertTrue(box.glidesForUnitTest(), "shown, the point moves");
                box.setVisible(false);
                assertFalse(box.glidesForUnitTest(), "hidden by the layout");
                move.run();
                assertFalse(box.glidesForUnitTest(), "hidden, the frames go on");
                box.setVisible(true);
                assertTrue(box.glidesForUnitTest(), "shown again");
                minimised[0] = true;
                move.run();
                assertFalse(box.glidesForUnitTest(), "the window is minimised");
                minimised[0] = false;
                move.run();
                assertTrue(box.glidesForUnitTest(), "the window is back");
                JPanel parent = new JPanel();
                parent.add(box);
                box.setSize(240, 300);
                parent.setVisible(false);
                move.run();
                assertFalse(box.glidesForUnitTest(), "a parent is hidden");
                parent.setVisible(true);
                move.run();
                assertTrue(box.glidesForUnitTest(), "the parent shows again");
            } finally {
                box.setGliding(false);
            }
        });
    }

    /**
     * Point 2: in the pane no glide timer runs while the tab is hidden, without live data, after Stop, after a lost
     * link or once the console's window closed; it runs while the tab collects and the point moves.
     */
    @Test
    public void noGlideTimerRunsWhenThePaneIsIdle() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC),
                null);
            rig.pane.timer.setInitialDelay(Integer.MAX_VALUE);
            rig.pane.timer.setDelay(Integer.MAX_VALUE);
            VeCellTarget box = rig.pane.cockpit.target;
            try {
                moving(rig);
                assertFalse(box.glidesForUnitTest(), "the tab neither collects nor tunes live");
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive());
                moving(rig);
                assertTrue(box.glidesForUnitTest(), "live tuning, the point moves");

                rig.pane.showingChanged(false);
                assertFalse(box.glidesForUnitTest(), "the tab is hidden");
                moving(rig);
                assertFalse(box.glidesForUnitTest(), "hidden, live tuning goes on, the box does not glide");
                rig.pane.showingChanged(true);
                moving(rig);
                assertTrue(box.glidesForUnitTest(), "shown again");

                rig.pane.showFrame(java.util.Collections.emptyMap());
                assertFalse(box.glidesForUnitTest(), "no live data");
                moving(rig);
                assertTrue(box.glidesForUnitTest(), "the data came back");

                rig.pane.start.doClick();
                assertFalse(rig.pane.liveActive());
                moving(rig);
                assertFalse(box.glidesForUnitTest(), "after Stop");

                rig.pane.preview.doClick();
                moving(rig);
                assertTrue(box.glidesForUnitTest(), "collecting again");
                rig.disconnect();
                rig.pane.showFrame(java.util.Collections.emptyMap());
                assertFalse(box.glidesForUnitTest(), "the link was lost");
                rig.link();
                moving(rig);
                assertTrue(box.glidesForUnitTest(), "linked again, collecting");

                rig.pane.displayabilityLost(false);
                assertFalse(box.glidesForUnitTest(), "the console's window closed");
                moving(rig);
                assertFalse(box.glidesForUnitTest(), "closed, frames still come in a test");
            } finally {
                box.setGliding(false);
                rig.pane.timer.stop();
            }
        });
    }

    /** Frames that move the point by a cell and back, so the crosshair never settles. */
    private static void moving(VeAutotuneLivePaneTest.Rig rig) {
        for (int i = 0; i < 3; i++) {
            rig.frames(frame(METRIC, 2000, 50, 1.0, 1.0), 0.1);
            rig.frames(frame(METRIC, 2600, 50, 1.0, 1.0), 0.1);
        }
        rig.pane.showStatus();
    }

    /**
     * Point 5: the cell's colour fills the band behind the value, the field behind the crosshair keeps the neutral
     * colour, in the light and the dark look and for the colours of every view.
     */
    @Test
    public void theCellColourFillsOnlyTheValueBand() throws Exception {
        for (boolean dark : new boolean[]{false, true}) {
            VeCellGridLookTest.withTheme(dark, () -> {
                Color neutral = CalibrationColorPalette.middle();
                Color[] fills = {CalibrationColorPalette.high(), CalibrationColorPalette.change(5, 0.05),
                    CalibrationColorPalette.change(-5, 0.05), new Color(0x20, 0x30, 0x90), new Color(0xF0, 0xE0, 0x40)};
                for (Color fill : fills) {
                    VeSteadyAim steady = new VeSteadyAim();
                    for (double t = 0; t < 2; t += 0.1) {
                        steady.add(t, RPM, LOAD, 2000, 40);
                    }
                    VeCellTarget box = new VeCellTarget();
                    box.setSize(240, 300);
                    box.clock = () -> 2;
                    box.show(new VeCellTarget.Target("", steady.aim(), "84.2", fill, "Collecting",
                        VeStatus.Level.WAITING).withDrawn(steady.drawn()));
                    BufferedImage image = paint(box);
                    String at = (dark ? "dark " : "light ") + fill;
                    assertEquals(fill, box.bandColoursForUnitTest().get(0), at);
                    assertEquals(neutral, box.fieldColoursForUnitTest().get(0), at);
                    Rectangle band = box.bandsForUnitTest().get(0);
                    Rectangle field = box.boxesForUnitTest().get(0);
                    assertNotNull(band);
                    assertClose(fill, new Color(image.getRGB(band.x + 3, band.y + band.height / 2)), at + " band");
                    assertClose(neutral, new Color(image.getRGB(field.x + 3, field.y + 3)), at + " field");
                }
                // ONE constant brings the whole-box fill back.
                assertFalse(VeCellTarget.WHOLE_BOX_FILL);
            });
        }
    }

    private static void assertClose(Color expected, Color actual, String at) {
        assertTrue(Math.abs(expected.getRed() - actual.getRed()) <= 12
            && Math.abs(expected.getGreen() - actual.getGreen()) <= 12
            && Math.abs(expected.getBlue() - actual.getBlue()) <= 12, at + ": " + expected + " against " + actual);
    }

    private static BufferedImage paint(VeCellTarget box) {
        BufferedImage image = new BufferedImage(box.getWidth(), box.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setColor(Color.MAGENTA);
            g.fillRect(0, 0, box.getWidth(), box.getHeight());
            box.paint(g);
        } finally {
            g.dispose();
        }
        return image;
    }
}
