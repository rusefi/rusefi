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
            UIManager.put("Label.font", new javax.swing.plaf.FontUIResource(base.deriveFont(base.getSize2D() * 1.5f)));
            try {
                Dimension large = box.getPreferredSize();
                assertTrue(large.width >= normal.width * 1.4 && large.height >= normal.height * 1.4,
                    large + " against " + normal);
                box.setSize(large);
                paint(box, 1);
            } finally {
                UIManager.put("Label.font", font);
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
            VeCellGridLookTest.withTheme(dark, () -> {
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
            VeCellGridLookTest.withTheme(dark, () -> {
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

    private static void withTheme(boolean dark, Runnable check) throws Exception {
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
