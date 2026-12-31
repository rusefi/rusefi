package com.rusefi.ui.widgets.tune;

import com.rusefi.ui.basic.UiHelper;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises single and paired target labels and checks layout stability as readings disappear. */
public class VeCellTargetTest {
    private static final VeCellAim.Axis RPM = VeCellAim.Axis.rpm(new Double[]{1000.0, 1500.0, 2000.0, 2500.0}, 4);
    private static final VeCellAim.Axis LOAD = VeCellAim.Axis.load(new Double[]{30.0, 40.0, 50.0}, 3, "kPa", 1);

    private static VeCellTarget.Target target(String name, double rpm, double load, String status,
                                              VeStatus.Level level) {
        return new VeCellTarget.Target(name, VeCellAim.of(RPM, LOAD, rpm, load), "84.2",
            CalibrationColorPalette.high(), status, level);
    }

    @Test
    public void saysEachStateInWords() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeCellTarget box = new VeCellTarget();
            box.show(target("", 1500, 40, "Done - move on", VeStatus.Level.WORKING));
            assertEquals("1500 rpm - 40 kPa\nvalue 84.2\nON CELL\n0 rpm, 0 kPa from the cell\nDone - move on",
                box.textForUnitTest());
            box.show(target("", 1650, 40, "", null));
            assertEquals("1500 rpm - 40 kPa\nvalue 84.2\nTOWARD 2000 rpm\n+150 rpm, 0 kPa from the cell",
                box.textForUnitTest());
            box.show(target("", 1700, 44, "", null));
            assertTrue(box.textForUnitTest().contains("\nBETWEEN CELLS\n"), box.textForUnitTest());
            box.show(target("", 800, 40, "", null));
            assertTrue(box.textForUnitTest().contains("\nBelow the table: under 1000 rpm\n"), box.textForUnitTest());
            String description = box.getAccessibleContext().getAccessibleDescription();
            assertTrue(description.contains("Below the table: under 1000 rpm"), description);
            assertEquals("Cell target", box.getAccessibleContext().getAccessibleName());
        });
    }

    @Test
    public void showsTwoTargetsSideBySide() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeCellTarget box = new VeCellTarget();
            Dimension one = box.getPreferredSize();
            box.show(target("Rear", 1500, 40, "", null), target("Front", 1650, 40, "Learning", VeStatus.Level.WORKING));
            String text = box.textForUnitTest();
            assertTrue(text.startsWith("Rear\n1500 rpm - 40 kPa\nvalue 84.2\nON CELL"), text);
            assertTrue(text.contains("\n\nFront\n1500 rpm - 40 kPa\nvalue 84.2\nTOWARD 2000 rpm"), text);
            assertTrue(text.endsWith("\nLearning"), text);
            Dimension two = box.getPreferredSize();
            assertEquals(one.height, two.height);
            assertTrue(two.width > 2 * one.width, two + " against " + one);
            box.setSize(two);
            paint(box, 1);
            List<Rectangle> boxes = box.boxesForUnitTest();
            assertEquals(2, boxes.size());
            assertTrue(boxes.get(0).getMaxX() < boxes.get(1).getMinX(), boxes.toString());
        });
    }

    @Test
    public void emptyStateKeepsTheSize() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeCellTarget box = new VeCellTarget();
            assertEquals(VeCellAim.NO_POINT, box.textForUnitTest());
            Dimension empty = box.getPreferredSize();
            box.show(target("", 1500, 40, "", null));
            assertEquals(empty, box.getPreferredSize());
            box.show(VeCellTarget.Target.empty("Rear"));
            assertEquals("Rear\n" + VeCellAim.NO_POINT, box.textForUnitTest());
            assertEquals(empty, box.getPreferredSize());
            box.setSize(empty);
            paint(box, 1);
            assertEquals(1, box.boxesForUnitTest().size());
            assertNull(box.markersForUnitTest().get(0));
            // Nothing shown is no point either.
            box.show(java.util.Collections.emptyList());
            assertEquals(VeCellAim.NO_POINT, box.textForUnitTest());
        });
    }

    @Test
    public void theBoxKeepsItsPlaceWhenTheStatusComesOrGoes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (Dimension size : new Dimension[]{new Dimension(240, 220), new Dimension(150, 140)}) {
                VeCellTarget box = new VeCellTarget();
                box.setSize(size);
                box.show(target("", 1650, 37, "Done - move on", VeStatus.Level.WORKING));
                paint(box, 1);
                Rectangle withStatus = new Rectangle(box.boxesForUnitTest().get(0));
                box.show(target("", 1650, 37, "", null));
                paint(box, 1);
                Rectangle without = new Rectangle(box.boxesForUnitTest().get(0));
                box.show(VeCellTarget.Target.empty(""));
                paint(box, 1);
                Rectangle empty = new Rectangle(box.boxesForUnitTest().get(0));
                assertEquals(withStatus, without, "the box keeps its place at " + size);
                assertEquals(withStatus, empty, "no point keeps the same box at " + size);
            }
            // Two targets, one with a status and one without.
            VeCellTarget both = new VeCellTarget();
            both.setSize(492, 220);
            both.show(target("Rear", 1500, 40, "Done - move on", VeStatus.Level.WORKING),
                target("Front", 1650, 40, "", null));
            paint(both, 1);
            List<Rectangle> boxes = both.boxesForUnitTest();
            assertEquals(boxes.get(0).height, boxes.get(1).height, boxes.toString());
            assertEquals(boxes.get(0).y, boxes.get(1).y, boxes.toString());
            assertEquals(boxes.get(0).width, boxes.get(1).width, boxes.toString());
        });
    }

    @Test
    public void markerSitsWhereTheEngineRunsInTheCell() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeCellTarget box = new VeCellTarget();
            // Tall enough that 0.3 of the cell off the centre stays clear of the edge whatever the look and feel's
            // font: closer to the edge the marker stops there (its own rule, checked below).
            Dimension preferred = box.getPreferredSize();
            box.setSize(preferred.width, preferred.height * 3 / 2);
            // Higher RPM and lower load than the cell: right of and below the centre.
            box.show(target("", 1650, 37, "", null));
            paint(box, 1);
            Rectangle cell = box.boxesForUnitTest().get(0);
            Point marker = box.markersForUnitTest().get(0);
            assertNotNull(marker);
            assertEquals(cell.getCenterX() + 0.3 * cell.width, marker.x, 1.5);
            assertEquals(cell.getCenterY() + 0.3 * cell.height, marker.y, 1.5);
            // Lower RPM and higher load: left and above.
            box.show(target("", 1400, 42, "", null));
            paint(box, 1);
            marker = box.markersForUnitTest().get(0);
            assertTrue(marker.x < cell.getCenterX() && marker.y < cell.getCenterY(), marker.toString());
            // On the cell: the centre.
            box.show(target("", 1500, 40, "", null));
            paint(box, 1);
            marker = box.markersForUnitTest().get(0);
            assertEquals(cell.getCenterX(), marker.x, 1.5);
            assertEquals(cell.getCenterY(), marker.y, 1.5);
        });
    }

    @Test
    public void theMarkerStaysWholeInsideTheCellAndTheValueHasItsOwnBand() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (Dimension size : new Dimension[]{new Dimension(240, 220), new Dimension(150, 140),
                new Dimension(308, 128)}) {
                VeCellTarget box = new VeCellTarget();
                box.setSize(size);
                // At the cell's corners and outside the table: the ring stays whole inside the cell.
                for (double[] at : new double[][]{{1740, 44.9}, {1260, 35.1}, {800, 40}, {1740, 35.1}}) {
                    box.show(target("", at[0], at[1], "", null));
                    paint(box, 1);
                    Rectangle cell = box.boxesForUnitTest().get(0);
                    Point marker = box.markersForUnitTest().get(0);
                    int ring = Math.round(6 * VeCellTarget.unit());
                    assertTrue(marker.x - ring >= cell.x && marker.x + ring <= cell.x + cell.width, size + " "
                        + marker + " in " + cell);
                    assertTrue(marker.y - ring >= cell.y && marker.y + ring <= cell.y + cell.height, size + " "
                        + marker + " in " + cell);
                }
            }
            assertFalse(VeCellTarget.TIP.isEmpty(), "the box explains its marks");
        });
    }

    @Test
    public void paintsInBothThemesAtBothScales() throws Exception {
        for (boolean dark : new boolean[]{false, true}) {
            withTheme(dark, () -> {
                for (float scale : new float[]{1f, 1.5f}) {
                    for (VeCellTarget.Target[] shown : new VeCellTarget.Target[][]{
                        {target("", 1500, 40, "Done - move on", VeStatus.Level.WORKING)},
                        {target("Rear", 1700, 44, "Needs more data", VeStatus.Level.WAITING),
                            target("Front", 3000, 60, "Lean", VeStatus.Level.DANGER)},
                        {VeCellTarget.Target.empty("")},
                        {new VeCellTarget.Target("", VeCellAim.of(RPM, LOAD, 1620, 41), "", null, "", null)}}) {
                        VeCellTarget box = new VeCellTarget();
                        box.show(shown);
                        for (Dimension size : new Dimension[]{box.getPreferredSize(), box.getMinimumSize()}) {
                            box.setSize(size);
                            paint(box, scale);
                            for (Rectangle cell : box.boxesForUnitTest()) {
                                assertTrue(cell.width > 0 && cell.height > 0, cell.toString());
                                assertTrue(new Rectangle(size).contains(cell), cell + " in " + size);
                            }
                        }
                    }
                }
            });
        }
    }

    @Test
    public void staysReadableNarrow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeCellTarget box = new VeCellTarget();
            box.show(target("", 1650, 37, "Done - move on", VeStatus.Level.WORKING));
            Dimension minimum = box.getMinimumSize();
            float unit = VeCellTarget.unit();
            assertEquals(Math.round(VeCellTarget.MIN_WIDTH * unit), minimum.width);
            assertEquals(Math.round(VeCellTarget.MIN_HEIGHT * unit), minimum.height);
            box.setSize(minimum);
            paint(box, 1);
            Rectangle cell = box.boxesForUnitTest().get(0);
            // The box keeps a usable size, so the marker can show which way the engine leans.
            assertTrue(cell.width >= minimum.width / 2 && cell.height >= Math.round(30 * unit), cell.toString());
        });
    }

    @Test
    public void preferredSizeScalesWithTheFont() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeCellTarget box = new VeCellTarget();
            Dimension normal = box.getPreferredSize();
            float unit = VeCellTarget.unit();
            assertEquals(Math.round(VeCellTarget.WIDTH * unit), normal.width);
            assertEquals(Math.round(VeCellTarget.HEIGHT * unit), normal.height);
            Font font = UIManager.getFont("Label.font");
            Font base = font != null ? font : new JLabel().getFont();
            // Null when the font was the look and feel's own: that value put back would stay over every later theme.
            Object own = UIManager.put("Label.font",
                new javax.swing.plaf.FontUIResource(base.deriveFont(base.getSize2D() * 1.5f)));
            try {
                Dimension large = box.getPreferredSize();
                assertTrue(large.width >= normal.width * 1.4 && large.height >= normal.height * 1.4,
                    large + " against " + normal);
                box.setSize(large);
                paint(box, 1);
            } finally {
                UIManager.put("Label.font", own);
            }
        });
    }

    @Test
    public void markerColourFollowsTheState() throws Exception {
        withTheme(false, () -> {
            Color on = VeCellTarget.markerColour(VeCellAim.of(RPM, LOAD, 1500, 40));
            Color leaning = VeCellTarget.markerColour(VeCellAim.of(RPM, LOAD, 1650, 40));
            Color between = VeCellTarget.markerColour(VeCellAim.of(RPM, LOAD, 1700, 44));
            assertEquals(VeStatusStrip.dot(VeStatus.Level.WORKING), on);
            // Toward a neighbour is no warning: the accent colour, not the one that asks for the operator.
            assertEquals(TuningStyle.color("Console.Status.accent.dot", Color.GRAY), leaning);
            assertNotEquals(VeStatusStrip.dot(VeStatus.Level.ACTION), leaning);
            assertEquals(VeStatusStrip.dot(VeStatus.Level.WAITING), between);
            assertEquals(VeStatusStrip.dot(VeStatus.Level.ACTION),
                VeCellTarget.markerColour(VeCellAim.of(RPM, LOAD, 800, 40)), "outside the table needs the operator");
        });
    }

    /**
     * Low on height (the column beside the table on a low screen, at 150 %): the words that say where the engine is go up
     * beside the caption, and neither they nor the status line ever run over the cell's box.
     */
    @Test
    public void nothingRunsOverTheBoxWhereTheHeightIsShort() throws Exception {
        for (boolean dark : new boolean[]{false, true}) {
            withTheme(dark, () -> {
                for (String status : new String[]{"Done - move on", ""}) {
                    for (double[] at : new double[][]{{1500, 40}, {1720, 46}}) {
                        VeCellTarget box = new VeCellTarget();
                        box.setCompact(true);
                        box.show(target("", at[0], at[1], status, status.isEmpty() ? null : VeStatus.Level.WORKING));
                        boolean tightSeen = false;
                        boolean roomySeen = false;
                        for (int height = 80; height <= 220; height += 3) {
                            box.setSize(300, height);
                            paint(box, 1);
                            String where = (dark ? "dark " : "light ") + height + " " + status + " " + at[0];
                            Rectangle cell = box.boxesForUnitTest().get(0);
                            assertEquals(1, box.statesForUnitTest().size(), where);
                            Rectangle state = box.statesForUnitTest().get(0);
                            assertFalse(state.intersects(cell), where + ": the state " + state + " over " + cell);
                            for (Rectangle line : box.statusesForUnitTest()) {
                                assertFalse(line.intersects(cell), where + ": the status " + line + " over " + cell);
                                assertTrue(line.y + line.height <= height + 1, where + ": the status inside");
                            }
                            boolean up = state.y < cell.y;
                            tightSeen |= up;
                            roomySeen |= !up;
                        }
                        assertTrue(tightSeen && roomySeen, "both arrangements were checked");
                    }
                }
            });
        }
    }

    @Test
    public void theRingCoversTheWanderAndMarksTheNeighbourItReaches() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeCellTarget box = new VeCellTarget();
            Dimension preferred = box.getPreferredSize();
            box.setSize(preferred.width, preferred.height * 3 / 2);
            // A point that does not move: the ring is the marker's own size, whole in the cell, nothing marked; the
            // same as the raw aim paints.
            VeSteadyAim still = new VeSteadyAim();
            VeCellAim stillAim = VeCellAim.NONE;
            for (int i = 0; i < 300; i++) {
                stillAim = still.add(i / 25.0, VeSteadyAimTest.RPM, VeSteadyAimTest.LOAD, 1036, 50);
            }
            box.show(new VeCellTarget.Target("", stillAim, "84.2", CalibrationColorPalette.high(), "", null));
            paint(box, 1);
            Rectangle cell = box.boxesForUnitTest().get(0);
            Rectangle ring = box.ringsForUnitTest().get(0);
            Point marker = box.markersForUnitTest().get(0);
            assertTrue(cell.contains(ring), ring + " in " + cell);
            assertTrue(box.reachedLabelsForUnitTest().isEmpty());
            box.show(new VeCellTarget.Target("", stillAim.withWander(null), "84.2", CalibrationColorPalette.high(), "",
                null));
            paint(box, 1);
            assertEquals(ring, box.ringsForUnitTest().get(0));
            assertEquals(marker, box.markersForUnitTest().get(0));

            // A wander from 980 to 1080 rpm: the ring reaches past the cell's right edge into 1125, whose label is
            // marked, and the words say so.
            VeSteadyAim wandering = new VeSteadyAim();
            VeCellAim aim = VeCellAim.NONE;
            for (int i = 0; i < 375; i++) {
                double t = i / 25.0;
                aim = wandering.add(t, VeSteadyAimTest.RPM, VeSteadyAimTest.LOAD, 980 + 100 * ((t * 2) % 1), 50);
            }
            box.show(new VeCellTarget.Target("", aim, "84.2", CalibrationColorPalette.high(), "", null));
            paint(box, 1);
            cell = box.boxesForUnitTest().get(0);
            ring = box.ringsForUnitTest().get(0);
            assertTrue(ring.getMaxX() > cell.getMaxX(), ring + " past " + cell);
            assertTrue(ring.width > box.ringsForUnitTest().get(0).height, "wider than tall: it wanders in RPM only");
            assertEquals(cell.getCenterX() + aim.wander.xHigh * cell.width, ring.getMaxX(), 1.5);
            assertEquals(java.util.Collections.singletonList(VeCellAim.Side.RIGHT), box.reachedLabelsForUnitTest());
            assertTrue(box.textForUnitTest().contains("ON CELL - touching 1125 rpm"), box.textForUnitTest());
        });
    }

    /** The steadied aim after a 15 s known wander at 25 Hz: the RPM runs up a sawtooth twice a second. */
    private static VeCellAim wandering(double low, double high, double load) {
        VeSteadyAim steady = new VeSteadyAim();
        VeCellAim aim = VeCellAim.NONE;
        for (int i = 0; i < 375; i++) {
            double t = i / 25.0;
            aim = steady.add(t, VeSteadyAimTest.RPM, VeSteadyAimTest.LOAD, low + (high - low) * ((t * 2) % 1), load);
        }
        return aim;
    }

    /** A wander into both RPM neighbours marks both edges of the box and both labels, and the words name both. */
    @Test
    public void aWanderIntoBothNeighboursMarksBothEdges() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeCellTarget box = new VeCellTarget();
            Dimension preferred = box.getPreferredSize();
            box.setSize(preferred.width, preferred.height * 3 / 2);
            VeCellAim aim = wandering(915, 1085, 50);
            assertEquals("ON CELL - touching 900 and 1125 rpm", aim.stateText());
            box.show(new VeCellTarget.Target("", aim, "84.2", CalibrationColorPalette.high(), "", null));
            paint(box, 1);
            assertEquals(java.util.Arrays.asList(VeCellAim.Side.LEFT, VeCellAim.Side.RIGHT),
                box.reachedEdgesForUnitTest());
            assertTrue(box.reachedLabelsForUnitTest().containsAll(java.util.Arrays.asList(VeCellAim.Side.LEFT,
                VeCellAim.Side.RIGHT)), String.valueOf(box.reachedLabelsForUnitTest()));
            // A still point marks no edge.
            box.show(target("", 1500, 40, "", null));
            paint(box, 1);
            assertTrue(box.reachedEdgesForUnitTest().isEmpty());
            // In the strip without the neighbours' labels the edge still shows it.
            box.setCompact(true);
            box.setSize(360, 90);
            box.show(new VeCellTarget.Target("Rear", aim, "84.2", CalibrationColorPalette.high(), "", null));
            paint(box, 1);
            assertTrue(box.reachedLabelsForUnitTest().isEmpty());
            assertEquals(java.util.Arrays.asList(VeCellAim.Side.LEFT, VeCellAim.Side.RIGHT),
                box.reachedEdgesForUnitTest());
        });
    }

    /** Where the words say BETWEEN, the dot has BETWEEN's colour, whatever the steadied point's own state. */
    @Test
    public void theDotSaysWhatTheWordsSay() throws Exception {
        withTheme(false, () -> {
            VeCellAim two = wandering(1000, 1125, 50);
            assertTrue(two.stateText().startsWith("BETWEEN"), two.stateText());
            assertEquals(VeStatusStrip.dot(VeStatus.Level.WAITING), VeCellTarget.markerColour(two));
            VeCellAim touching = wandering(980, 1080, 50);
            assertEquals("ON CELL - touching 1125 rpm", touching.stateText());
            assertEquals(VeStatusStrip.dot(VeStatus.Level.WORKING), VeCellTarget.markerColour(touching));
        });
    }

    /**
     * In the strip beside the caption (low on height, as at 1280x720 and 150 %), the cell's own RPM and load stay in
     * the caption before the wander's longer words do: where the whole caption does not fit beside the whole words,
     * the short words go first ("ON CELL" for "ON CELL - touching ...", "BETWEEN CELLS" for "BETWEEN 1000 and 1125
     * rpm").
     */
    @Test
    public void theTightCaptionKeepsTheCellBeforeTheLongWords() throws Exception {
        for (boolean dark : new boolean[]{false, true}) {
            withTheme(dark, () -> {
                for (VeCellAim aim : new VeCellAim[]{wandering(915, 1085, 50), wandering(1000, 1125, 50)}) {
                    VeCellTarget box = new VeCellTarget();
                    box.setCompact(true);
                    box.show(new VeCellTarget.Target("Rear", aim, "81.6", CalibrationColorPalette.high(),
                        "Trims not read - fuel only added", VeStatus.Level.WAITING));
                    String full = "Rear  " + aim.caption();
                    boolean shortened = false;
                    boolean whole = false;
                    StringBuilder seen = new StringBuilder();
                    float unit = VeCellTarget.unit();
                    for (int width = Math.round(150 * unit); width <= Math.round(900 * unit); width += 5) {
                        box.setSize(width, Math.round(90 * unit));
                        paint(box, 1);
                        String where = (dark ? "dark " : "light ") + width + " " + aim.stateText();
                        assertEquals(1, box.captionsForUnitTest().size(), where);
                        String caption = box.captionsForUnitTest().get(0);
                        String words = box.stateWordsForUnitTest().get(0);
                        // Once the cell fits in the caption, every wider box keeps it there.
                        assertTrue(!whole || caption.equals(full), where + ": " + caption);
                        whole |= caption.equals(full);
                        seen.append(width).append(": ").append(caption).append(" | ").append(words).append('\n');
                        shortened |= caption.equals(full) && words.equals(aim.shortStateText());
                    }
                    assertTrue(whole && shortened, "a width with the whole caption beside the short words, where the "
                        + "whole words would have pushed the cell out: " + aim.stateText() + "\n" + seen);
                }
            });
        }
    }

    private static final String AVERAGE = "Average 1.3 % lean · band ± 2 %";
    private static final String WANTS = "Wants +3.0 % · data 40 %";

    /** [tag:ve_both_done] A done cell's own target. */
    private static VeCellTarget.Target done(String name) {
        return new VeCellTarget.Target(name, VeCellAim.of(RPM, LOAD, 1650, 37), "84.2",
            CalibrationColorPalette.high(), "Done - move on", VeStatus.Level.WORKING, AVERAGE);
    }

    private static VeBothCells.Words words(String band, String shortBand, VeStatus.Level level, String line) {
        return new VeBothCells.Words(band, shortBand, level, line);
    }

    private static VeBothCells.Words hold(String line) {
        return words("Rear done - hold for Front", "Hold for Front", VeStatus.Level.WAITING, line);
    }

    @Test
    public void aTargetForBothSaysTheOthersLineAndTheBand() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeCellTarget.Target own = done("Rear");
            VeCellTarget.Target both = own.forBoth(hold(WANTS), "Front");
            assertTrue(both.text().endsWith("\nFront: Wants +3.0 % · data 40 %\nRear done - hold for Front"),
                both.text());
            assertEquals(VeStatus.Level.WAITING, both.statusLevel);
            assertEquals("Hold for Front", both.shortStatus);
            assertEquals("Front", both.otherName);
            assertEquals("", own.shortStatus);
            assertEquals("", own.otherName);
            // Without a line the cell keeps its own.
            VeCellTarget.Target noLine = own.forBoth(hold(""), "Front");
            assertEquals(AVERAGE, noLine.detail);
            assertEquals("", noLine.otherName);

            assertEquals(both, own.forBoth(hold(WANTS), "Front"));
            assertEquals(both.hashCode(), own.forBoth(hold(WANTS), "Front").hashCode());
            assertNotEquals(both, own.forBoth(words(both.status, "Hold", VeStatus.Level.WAITING, WANTS), "Front"),
                "another short band");
            // The same words on screen, once as another cylinder's line and once as the cell's own.
            VeCellTarget.Target sameWords = new VeCellTarget.Target("Rear", own.aim, "84.2", own.fill, "Done - move on",
                VeStatus.Level.WORKING, both.detail).forBoth(hold(""), "Front");
            assertEquals(both.detail, sameWords.detail);
            assertNotEquals(both, sameWords, "the other's name");
            VeCellTarget.Target drawn = both.withDrawn(null);
            assertEquals("Hold for Front", drawn.shortStatus);
            assertEquals("Front", drawn.otherName);
        });
    }

    /** The rectangles of the last paint that the other cylinder's line must not move. */
    private static String places(VeCellTarget box) {
        return box.boxesForUnitTest() + " " + box.markersForUnitTest() + " " + box.ringsForUnitTest() + " "
            + box.bandsForUnitTest() + " " + box.statusesForUnitTest();
    }

    @Test
    public void theOthersLineMovesNothing() throws Exception {
        for (boolean dark : new boolean[]{false, true}) {
            withTheme(dark, () -> {
                java.util.List<Dimension> sizes = new java.util.ArrayList<>();
                sizes.add(new Dimension(240, 220));
                sizes.add(new Dimension(150, 140));
                for (int height = 80; height <= 220; height += 10) {
                    sizes.add(new Dimension(300, height));
                }
                for (Dimension size : sizes) {
                    VeCellTarget box = new VeCellTarget();
                    box.setCompact(size.width == 300);
                    box.setSize(size);
                    box.show(done("Rear"));
                    paint(box, 1);
                    String before = places(box);
                    assertEquals(1, box.statusesForUnitTest().size(), size.toString());
                    box.show(done("Rear").forBoth(hold(WANTS), "Front"));
                    paint(box, 1);
                    assertEquals(before, places(box), size.toString());
                }
            });
        }
    }

    /** Every band of the two names, full and short. */
    private static java.util.List<VeBothCells.Words> bands() {
        java.util.List<VeBothCells.Words> bands = new java.util.ArrayList<>();
        bands.add(words(VeBothCells.BOTH_DONE, VeBothCells.BOTH_DONE_SHORT, VeStatus.Level.WORKING, ""));
        for (String[] names : new String[][]{{"Rear", "Front"}, {"Front", "Rear"}}) {
            bands.add(words(String.format(VeBothCells.HOLD, names[0], names[1]),
                String.format(VeBothCells.HOLD_SHORT, names[1]), VeStatus.Level.WAITING, WANTS));
            bands.add(words(String.format(VeBothCells.MOVE_ON, names[0]), VeBothCells.MOVE_ON_SHORT,
                VeStatus.Level.WORKING, "wideband not ready"));
            bands.add(words(String.format(VeBothCells.NOT_DONE, names[0], names[1]),
                String.format(VeBothCells.NOT_DONE_SHORT, names[1]), VeStatus.Level.IDLE, "Locked"));
        }
        return bands;
    }

    @Test
    public void aNarrowBoxTakesTheShortBandAndCutsNothing() throws Exception {
        for (boolean dark : new boolean[]{false, true}) {
            withTheme(dark, () -> {
                VeCellTarget box = new VeCellTarget();
                boolean shortened = false;
                float unit = VeCellTarget.unit();
                Font base = UIManager.getFont("Label.font");
                Font large = base.deriveFont(Font.BOLD, base.getSize2D() * VeCellTarget.STATUS_SCALE);
                FontMetrics smaller = box.getFontMetrics(large.deriveFont(large.getSize2D()
                    * VeCellTarget.STATUS_SMALLER));
                // The band's margins and its icon, as high as the larger font.
                int around = 3 * Math.round(4 * unit) + box.getFontMetrics(large).getAscent();
                for (VeBothCells.Words words : bands()) {
                    box.show(done("Rear").forBoth(words, "Front"));
                    int whole = smaller.stringWidth(words.band) + around;
                    if ("Segoe UI".equals(base.getFamily())) {
                        assertTrue(whole <= 240, "the console's font on Windows: whole from 240, not " + whole);
                    }
                    for (int width = Math.round(150 * unit); width <= Math.round(316 * unit); width++) {
                        box.setSize(width, 220);
                        paint(box, 1);
                        assertEquals(1, box.statusTextsForUnitTest().size());
                        String drawn = box.statusTextsForUnitTest().get(0);
                        assertTrue(drawn.equals(words.band) || drawn.equals(words.shortBand), width + ": " + drawn);
                        shortened |= drawn.equals(words.shortBand);
                        // Whatever the font: the whole band in the smaller font comes before the short band in the
                        // larger one, and the short one only where the whole does not fit.
                        assertEquals(width >= whole ? words.band : words.shortBand, drawn, whole + " whole, at " + width);
                    }
                }
                assertTrue(shortened, "some width needs the short band");
            });
        }
    }

    @Test
    public void theNameOfTheOtherIsNeverDropped() throws Exception {
        String limit = "Session limit, still 12 % lean - Stop, then Start";
        String lug = "Not learned: lugging, to 2000 rpm, from 60 kPa";
        String[] lines = {WANTS, "Collecting · data 60 %", "Inside the band · no change", "Changed · checking",
            "Measured +2.4 % · more data first", "No more fuel taken out", limit, "Limit reached",
            "Trim -8 % holds it", "Trim -8 % holds it - Move trims", "Held by correction", "Held", "Locked",
            "No data yet", "Trims not read - fuel only added", "Trims do not fit - fuel only added", lug,
            "no wideband reading: check the sensor", "load reading and table use different units",
            "not tuned in this session"};
        for (boolean dark : new boolean[]{false, true}) {
            withTheme(dark, () -> {
                VeCellTarget box = new VeCellTarget();
                java.util.Set<String> drawn = new java.util.HashSet<>();
                for (String line : lines) {
                    box.show(done("Rear").forBoth(hold(line), "Front"));
                    // The column's least width, or where this font is wider, the line's own width with its margins.
                    int whole = Math.max(316, box.getFontMetrics(UIManager.getFont("Label.font").deriveFont(Font.PLAIN))
                        .stringWidth("Front: " + line) + box.getInsets().left + box.getInsets().right + 8);
                    if ("Segoe UI".equals(UIManager.getFont("Label.font").getFamily())) {
                        assertEquals(316, whole, "the console's font on Windows: no line needs more: " + line);
                    }
                    for (int width = 150; width <= whole; width++) {
                        box.setSize(width, 220);
                        paint(box, 1);
                        assertEquals(1, box.detailTextsForUnitTest().size());
                        String text = box.detailTextsForUnitTest().get(0);
                        assertTrue(text.startsWith("Front: "), width + ": " + text);
                        assertTrue(!text.contains("Stop") || text.contains("then Start"), width + ": " + text);
                        if (line.equals(lug)) {
                            assertTrue(text.equals("Front: " + lug) || text.endsWith("..."), width + ": " + text);
                        }
                        drawn.add(text);
                    }
                    assertEquals("Front: " + line, box.detailTextsForUnitTest().get(0), "whole at " + whole);
                }
                assertTrue(drawn.contains("Front: Session limit, still 12 % lean"), drawn.toString());
            });
        }
        SwingUtilities.invokeAndWait(() -> {
            FontMetrics metrics = new JLabel().getFontMetrics(new Font(Font.DIALOG, Font.PLAIN, 12));
            for (String[] fit : new String[][]{
                {WANTS, "Front: Wants +3.0 % · data 40 %"}, {WANTS, "Front: +3.0 % · data 40 %"},
                {WANTS, "Front: data 40 %"}, {limit, "Front: Session limit, still 12 % lean"},
                {"Measured +2.4 % · more data first", "Front: Measured +2.4 %"},
                {"Inside the band · no change", "Front: Inside the band"},
                {"Trims do not fit - fuel only added", "Front: Trims do not fit"},
                {"Trim -8 % holds it - Move trims", "Front: Trim -8 % holds it"}}) {
                assertEquals(fit[1], VeCellTarget.fittedOther("Front", "Front: " + fit[0], metrics,
                    metrics.stringWidth(fit[1])));
            }
            // Nothing to leave out: given whole, to be cut where it is drawn.
            assertEquals("Front: " + lug, VeCellTarget.fittedOther("Front", "Front: " + lug, metrics, 100));
        });
    }

    @Test
    public void aBandWithoutAShortTextIsPaintedAsBefore() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeCellTarget box = new VeCellTarget();
            box.setSize(box.getMinimumSize().width, 220);
            box.show(target("Rear", 1650, 37, "Trims do not fit - fuel only added", VeStatus.Level.ACTION));
            paint(box, 1);
            String drawn = box.statusTextsForUnitTest().get(0);
            assertTrue(drawn.endsWith("..."), drawn);
            String kept = drawn.substring(0, drawn.length() - 3);
            assertTrue(kept.length() > 5 && "Trims do not fit - fuel only added".startsWith(kept), drawn);
            box.show(done("Rear"));
            paint(box, 1);
            assertEquals(java.util.Collections.singletonList("Done - move on"), box.statusTextsForUnitTest());
        });
    }

    private static void paint(VeCellTarget box, float scale) {
        BufferedImage image = new BufferedImage(Math.max(1, (int) Math.ceil(box.getWidth() * scale)),
            Math.max(1, (int) Math.ceil(box.getHeight() * scale)), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try {
            g.scale(scale, scale);
            box.paint(g);
        } finally {
            g.dispose();
        }
    }

    static void withTheme(boolean dark, Runnable check) throws Exception {
        LookAndFeel previous = UIManager.getLookAndFeel();
        boolean previousFrameDecorated = JFrame.isDefaultLookAndFeelDecorated();
        boolean previousDialogDecorated = JDialog.isDefaultLookAndFeelDecorated();
        try {
            SwingUtilities.invokeAndWait(() -> {
                UiHelper.configureLaf(dark);
                check.run();
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                UiHelper.unregisterThemeForUnitTest();
                JFrame.setDefaultLookAndFeelDecorated(previousFrameDecorated);
                JDialog.setDefaultLookAndFeelDecorated(previousDialogDecorated);
                try {
                    UIManager.setLookAndFeel(previous);
                } catch (UnsupportedLookAndFeelException e) {
                    throw new AssertionError(e);
                }
            });
        }
    }
}
