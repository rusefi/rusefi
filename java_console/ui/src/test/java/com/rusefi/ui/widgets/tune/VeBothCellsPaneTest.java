package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/** [tag:ve_both_done] The cell box of a done cell in the tab: the band for both cylinders and the other one's line. */
class VeBothCellsPaneTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    private static final int FRONT = 1;
    private static final int BOTH = 2;
    /** 50 kPa, 2000 rpm: the cell the rig follows the ECU's VE at. */
    private static final int ROW = 1;
    private static final int COL = 1;
    private static final String HOLD = "Rear done - hold for Front";
    private static final String MOVE_ON = "Rear done - move on";
    private static final String NOT_DONE = "Rear done, Front not done";
    private static final String BOTH_DONE = "Both done - move on";
    private static final List<String> HOLD_CURES = Arrays.asList(VeCockpit.COLLECTING, VeCockpit.MORE_NEXT,
        VeCockpit.LESS_SOON, VeCockpit.LESS_DUE, VeCockpit.LESS_NEXT);

    private static void sized(JComponent c, int width, int height) {
        c.setSize(width, height);
        for (int i = 0; i < 3; i++) {
            layoutAll(c);
        }
    }

    private static void layoutAll(Component c) {
        c.doLayout();
        if (c instanceof Container) {
            for (Component child : ((Container) c).getComponents()) {
                layoutAll(child);
            }
        }
    }

    /** The choice is taken at once here: the chooser's own refresh comes through the event queue. */
    private static void choose(VeAutotunePane pane, int cylinders) {
        pane.tableView.cylinders[cylinders].doClick();
        sized(pane, pane.getWidth(), pane.getHeight());
        pane.showCockpit();
    }

    private static VeAutotuneLivePaneTest.Rig rig(IniFileModel ini, ConfigurationImage image, double band) {
        Node settings = new Node();
        VeOldLimits.LIMITS.withDoneWithin(band).save(settings);
        VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, image, null, settings);
        rig.pane.statusClock = () -> rig.time;
        sized(rig.pane, 1580, 760);
        choose(rig.pane, REAR);
        return rig;
    }

    private static VeAutotuneLivePaneTest.Rig rig() {
        try {
            return rig(VeAutotuneTestModel.ini(), VeAutotuneTestModel.image(METRIC), 2);
        } catch (IniParsingException e) {
            throw new AssertionError(e);
        }
    }

    /** Both cylinders at the cell, each with this lambda at the VE of the start. */
    private static Map<String, Double> at(double rear, double front) {
        return frame(METRIC, 2000, 50, rear, front);
    }

    private static String status(VeAutotuneLivePaneTest.Rig rig, int table) {
        return VeCockpit.cellStatus(rig.pane.tableView.cells().source(), table, ROW, COL).text;
    }

    private static VeCellTarget.Target box(VeAutotuneLivePaneTest.Rig rig) {
        rig.pane.showCockpit();
        return rig.pane.cockpit.target.targets().get(0);
    }

    /** Feeds this frame, 0.1 s at a time, until the condition holds. */
    private static void until(VeAutotuneLivePaneTest.Rig rig, Supplier<Map<String, Double>> frame,
                              BooleanSupplier condition, double maxSeconds) {
        for (double t = 0; t < maxSeconds; t += 0.1) {
            rig.frames(frame.get(), 0.1);
            if (condition.getAsBoolean()) {
                return;
            }
        }
        rig.pane.showCockpit();
        fail("not within " + maxSeconds + " s: " + rig.pane.cockpit.target.textForUnitTest() + "\nRear "
            + status(rig, REAR) + ", Front " + status(rig, FRONT) + ", " + rig.pane.liveState.getText());
    }

    /** One cylinder's cell is done and the other's collects or changes. */
    private static void untilDone(VeAutotuneLivePaneTest.Rig rig, int done, Map<String, Double> frame) {
        until(rig, () -> frame, () -> status(rig, done).equals(VeCockpit.DONE)
            && HOLD_CURES.contains(status(rig, 1 - done)), 10);
    }

    private static void untilBothDone(VeAutotuneLivePaneTest.Rig rig, Map<String, Double> frame) {
        until(rig, () -> frame, () -> status(rig, REAR).equals(VeCockpit.DONE)
            && status(rig, FRONT).equals(VeCockpit.DONE), 40);
    }

    private static void start(VeAutotuneLivePaneTest.Rig rig, Map<String, Double> frame) {
        rig.frames(frame, 1);
        rig.pane.start.doClick();
        assertTrue(rig.pane.liveActive(), rig.notes.toString());
    }

    /** A live session whose Rear cell is done while Front, 12 % lean, still needs data. */
    private static VeAutotuneLivePaneTest.Rig rearDone() {
        VeAutotuneLivePaneTest.Rig rig = rig();
        start(rig, at(1.0, 1.12));
        untilDone(rig, REAR, at(1.0, 1.12));
        return rig;
    }

    private static VeBothCells.Cylinders cylinders(boolean writing, @Nullable String lasting) {
        return new VeBothCells.Cylinders() {
            @Override
            public boolean writing() {
                return writing;
            }

            @Override
            public String lasting(int table) {
                return lasting;
            }
        };
    }

    @Test
    void withoutCylindersTheTargetsAreAsBefore() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rearDone();
            VeTableCells cells = rig.pane.tableView.cells();
            List<VeCellGrid> all = rig.pane.tableView.grids;
            for (List<VeCellGrid> shown : Arrays.asList(all.subList(0, 1), all.subList(1, 2), all)) {
                List<VeCellTarget.Target> boxes = VeCockpit.targets(shown, all, cells, null, "", null);
                assertEquals(shown.size(), boxes.size());
                for (int i = 0; i < boxes.size(); i++) {
                    VeCellGrid grid = shown.get(i);
                    assertEquals(VeCockpit.targetOf(grid, cells.source(), grid.name), boxes.get(i), grid.name);
                }
                if (shown.get(0).index == REAR) {
                    assertEquals("Done - move on", boxes.get(0).status);
                    assertTrue(boxes.get(0).detail.startsWith("Average "), boxes.get(0).detail);
                }
            }
        });
    }

    @Test
    void aFeatureThatThrowsLeavesTheBoxAsBefore() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rearDone();
            VeTableCells cells = rig.pane.tableView.cells();
            List<VeCellGrid> all = rig.pane.tableView.grids;
            assertTrue(all.get(FRONT).steadyAim().hasPoint());
            assertNotEquals(VeCockpit.DONE, status(rig, FRONT));
            int[] asked = new int[1];
            VeBothCells.Cylinders broken = new VeBothCells.Cylinders() {
                @Override
                public boolean writing() {
                    asked[0]++;
                    throw new IllegalStateException("test");
                }

                @Override
                public String lasting(int table) {
                    throw new IllegalStateException("test");
                }
            };
            List<VeCellGrid> rear = all.subList(0, 1);
            assertEquals(VeCockpit.targets(rear, cells, null, ""),
                VeCockpit.targets(rear, all, cells, null, "", broken));
            assertEquals(1, asked[0], "it was asked and threw");
        });
    }

    @Test
    void theBandNamesTheOther() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rearDone();
            List<VeCellGrid> all = rig.pane.tableView.grids;
            assertEquals("Rear", all.get(REAR).name);
            assertEquals("Front", all.get(FRONT).name);
            VeCellTarget.Target box = VeCockpit.targets(all.subList(0, 1), all, rig.pane.tableView.cells(), null, "",
                cylinders(true, null)).get(0);
            assertEquals(HOLD, box.status);
            assertEquals("Hold for Front", box.shortStatus);
            assertEquals(VeStatus.Level.WAITING, box.statusLevel);
            assertTrue(box.detail.startsWith("Front: "), box.detail);
        });
    }

    /** The other cylinder's cell is the one of its own steadied point: tables may have different bins. */
    @Test
    void theOtherCellIsAtItsOwnPoint() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rearDone();
            List<VeCellGrid> all = rig.pane.tableView.grids;
            VeCellGrid front = all.get(FRONT);
            front.clearSteadyPoint();
            front.steadyPoint(1, 3000, 70);
            assertEquals(2, front.steadyAim().row());
            assertEquals(2, front.steadyAim().column());
            assertEquals(ROW, all.get(REAR).steadyAim().row());
            VeCellTarget.Target box = VeCockpit.targets(all.subList(0, 1), all, rig.pane.tableView.cells(), null, "",
                cylinders(true, null)).get(0);
            assertBox(NOT_DONE, VeStatus.Level.IDLE, "Front: No data yet", box);
        });
    }

    private static void assertBox(String band, VeStatus.Level level, String detail, VeCellTarget.Target box) {
        assertEquals(band, box.status, box.text());
        assertEquals(level, box.statusLevel, band);
        assertTrue(box.detail.startsWith(detail), box.detail);
    }

    /** Rear alone is on screen, at a size where Both does not fit. */
    @Test
    void rearAloneHoldsForTheFront() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rearDone();
            for (int width = 1000; width >= 400 && rig.pane.tableView.cylinders[BOTH].isEnabled(); width -= 50) {
                sized(rig.pane, width, 600);
            }
            assertFalse(rig.pane.tableView.cylinders[BOTH].isEnabled(), "both tables do not fit");
            assertBox(HOLD, VeStatus.Level.WAITING, "Front: ", box(rig));
            assertEquals(1, rig.pane.cockpit.target.targets().size());
            String own = VeCockpit.detail(rig.pane.tableView.cells().source(), FRONT, ROW, COL, VeTableCells.View.VE);
            assertFalse(own.isEmpty());
            assertEquals("Front: " + own, box(rig).detail);
        });
    }

    @Test
    void bothDoneInBothViews() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig();
            start(rig, at(1.013, 1.013));
            untilBothDone(rig, at(1.013, 1.013));
            assertBox(BOTH_DONE, VeStatus.Level.WORKING, "Average 1.3 % lean", box(rig));
            choose(rig.pane, BOTH);
            List<VeCellTarget.Target> boxes = rig.pane.cockpit.target.targets();
            assertEquals(2, boxes.size());
            for (VeCellTarget.Target box : boxes) {
                assertBox(BOTH_DONE, VeStatus.Level.WORKING, "Average 1.3 % lean", box);
            }
        });
    }

    @Test
    void theBothViewHasNoLine() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rearDone();
            choose(rig.pane, BOTH);
            List<VeCellTarget.Target> boxes = rig.pane.cockpit.target.targets();
            assertEquals(2, boxes.size());
            assertBox(HOLD, VeStatus.Level.WAITING, "Average ", boxes.get(REAR));
            VeCellGrid front = rig.pane.tableView.grids.get(FRONT);
            assertEquals(VeCockpit.targetOf(front, rig.pane.tableView.cells().source(), front.name), boxes.get(FRONT));
        });
    }

    @Test
    void frontShownSwapsTheNames() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig();
            start(rig, at(1.12, 1.0));
            untilDone(rig, FRONT, at(1.12, 1.0));
            choose(rig.pane, FRONT);
            assertBox("Front done - hold for Rear", VeStatus.Level.WAITING, "Rear: ", box(rig));
        });
    }

    @Test
    void aFrontNotChosenAtStart() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig();
            rig.choice = new boolean[]{true, false};
            start(rig, at(1.0, 1.12));
            untilDone(rig, REAR, at(1.0, 1.12));
            assertBox(MOVE_ON, VeStatus.Level.WORKING, "", box(rig));
            assertEquals("Front: not tuned in this session", box(rig).detail);
            assertEquals("not tuned in this session: Stop, then Start", rig.pane.cylinderLine(FRONT).text);
        });
    }

    /** Front's cylinder is on the rear's fuel bank: whether it was chosen says nothing, so the reason is named. */
    @Test
    void aFrontThatCannotBeLearned() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            for (boolean chosen : new boolean[]{true, false}) {
                ConfigurationImage image = VeAutotuneTestModel.image(METRIC);
                image.getContent()[142] = 0;
                VeAutotuneLivePaneTest.Rig rig = rig(ini, image, 2);
                rig.choice = new boolean[]{true, chosen};
                start(rig, at(1.0, 1.12));
                until(rig, () -> at(1.0, 1.12), () -> status(rig, REAR).equals(VeCockpit.DONE), 10);
                assertFalse(rig.pane.writer.session.writable(FRONT));
                assertBox(MOVE_ON, VeStatus.Level.WORKING, "", box(rig));
                assertEquals("Front: cylinder is on another fuel bank", box(rig).detail);
                assertEquals("not learned: this table cannot be learned now", rig.pane.cylinderLine(FRONT).text);
                // Its own reason also stands where its wideband is not ready.
                rig.frames(frontNotReady(at(1.0, 1.12)), 1);
                assertEquals(VeRejectReason.WIDEBAND_NOT_READY, rig.pane.engine.liveWideband[FRONT]);
                assertEquals("cylinder is on another fuel bank", rig.pane.lastingForTests(FRONT));
            }
        });
    }

    /** One frame just as it is, where {@link VeAutotuneLivePaneTest.Rig#frames} works out the reading again. */
    private static void show(VeAutotuneLivePaneTest.Rig rig, Map<String, Double> frame) {
        rig.pane.showFrame(frame);
        rig.time += VeAutotunePane.TEST_FRAME_SECONDS;
    }

    /** This frame, again and again, is a reason once it stood for {@link VeAutotunePane#LASTING_SECONDS}, not before. */
    private static void lasts(VeAutotuneLivePaneTest.Rig rig, Map<String, Double> frame, String reason) {
        double from = rig.time;
        while (rig.time - from < VeAutotunePane.LASTING_SECONDS - 1e-6) {
            assertNull(rig.pane.lastingForTests(FRONT), "after " + (rig.time - from) + " s");
            show(rig, frame);
        }
        assertEquals(reason, rig.pane.lastingForTests(FRONT));
    }

    /**
     * Feeds this frame until the front's reason lasts: it never says "move on" before, and does so
     * {@link VeAutotunePane#LASTING_SECONDS} after the reason came up, at most this long after the first frame.
     */
    private static void lastsFrom(VeAutotuneLivePaneTest.Rig rig, Supplier<Map<String, Double>> frame, String reason,
                                  double comesWithin) {
        double from = rig.time;
        while (rig.pane.lastingForTests(FRONT) == null) {
            assertTrue(rig.time - from < VeAutotunePane.LASTING_SECONDS + comesWithin - 1e-6, reason + ": too late");
            rig.frames(frame.get(), 0.1);
            VeCellTarget.Target box = box(rig);
            assertEquals(rig.pane.lastingForTests(FRONT) != null, box.status.equals(MOVE_ON), box.text());
        }
        assertTrue(rig.time - from > VeAutotunePane.LASTING_SECONDS - 1e-6, reason + ": " + (rig.time - from) + " s");
        assertEquals(reason, rig.pane.lastingForTests(FRONT));
    }

    /** Right after a write the reading may name the new VE as the reason for a moment: the band does not flash. */
    @Test
    void aMismatchForABlinkAfterAWriteNeverSaysMoveOn() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rearDone();
            Map<String, Double> other = at(1.0, 1.06);
            other.put("ve2value", 90.0);
            for (int blink = 0; blink < 5; blink++) {
                show(rig, other);
                assertEquals(VeRejectReason.ECU_VE_MISMATCH, rig.pane.tunesForUnitTest().get(FRONT).reason);
                assertNotEquals(VeLiveWriter.State.UPLOADING, rig.pane.writer.state());
                assertNull(rig.pane.lastingForTests(FRONT));
                assertBox(HOLD, VeStatus.Level.WAITING, "Front: ", box(rig));
                show(rig, at(1.0, 1.06));
                assertNull(rig.pane.lastingForTests(FRONT));
            }
        });
    }

    /** Dropouts of 2 s, one after the other, never say "move on"; one of 4 s does from 3 s on, until it ends. */
    @Test
    void aWidebandThatDropsOutSaysMoveOnFromThreeSecondsOn() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(3, VeAutotunePane.LASTING_SECONDS);
            VeAutotuneLivePaneTest.Rig rig = rearDone();
            // The wideband counts as ready 1 s after it says so: 2 s of the wait, in all.
            for (int dropout = 0; dropout < 3; dropout++) {
                for (int i = 0; i < 30; i++) {
                    rig.frames(i < 10 ? frontNotReady(at(1.0, 1.12)) : at(1.0, 1.12), 0.1);
                    assertNull(rig.pane.lastingForTests(FRONT), dropout + ": " + i);
                    assertNotEquals(MOVE_ON, box(rig).status, dropout + ": " + i);
                }
                assertNull(rig.pane.engine.liveWideband[FRONT], "ready again");
            }
            rig = rearDone();
            double from = Double.NaN;
            int said = 0;
            for (int i = 0; i < 60; i++) {
                double at = rig.time;
                // What the refresh itself puts on screen, not asked for again.
                rig.pane.showFrame(i < 30 ? frontNotReady(at(1.0, 1.12)) : at(1.0, 1.12));
                boolean waits = rig.pane.engine.liveWideband[FRONT] == VeRejectReason.WIDEBAND_NOT_READY;
                from = !waits ? Double.NaN : Double.isNaN(from) ? at : from;
                boolean lasts = waits && at - from > VeAutotunePane.LASTING_SECONDS - 1e-6;
                VeCellTarget.Target box = rig.pane.cockpit.target.targets().get(0);
                assertEquals(lasts, box.status.equals(MOVE_ON), "at " + i + ": " + box.text());
                if (lasts) {
                    assertEquals("Front: wideband not ready", box.detail);
                    said++;
                }
                rig.time += VeAutotunePane.TEST_FRAME_SECONDS;
            }
            assertTrue(said > 5 && Double.isNaN(from), said + ": it lasted, and it ended");
        });
    }

    /** What is a property of the session, the table or the cell counts at once: no wait for the 3 s. */
    @Test
    void theSessionTheTableAndTheCellCountAtOnce() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig();
            rig.choice = new boolean[]{true, false};
            start(rig, at(1.0, 1.12));
            assertEquals("not tuned in this session", rig.pane.lastingForTests(FRONT));

            ConfigurationImage image = VeAutotuneTestModel.image(METRIC);
            image.getContent()[142] = 0;
            rig = rig(ini, image, 2);
            rig.pane.showFrame(at(1.0, 1.12));
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.pane.showFrame(at(1.0, 1.12));
            assertEquals("cylinder is on another fuel bank", rig.pane.lastingForTests(FRONT));

            // The front's point in a cell that lies wholly in the lugging zone; its table learns.
            rig = rig(ini, VeAutotuneTestModel.withBins(VeAutotuneTestModel.image(METRIC),
                new double[]{800, 1200, 2000, 3000, 4000}, new double[]{30, 55, 65, 75}), 2);
            start(rig, frame(METRIC, 3000, 55, 1.0, 1.12));
            VeAutotuneLivePaneTest.Rig lug = rig;
            until(rig, () -> frame(METRIC, 3000, 55, 1.0, 1.12), () -> VeCockpit.cellStatus(
                lug.pane.tableView.cells().source(), REAR, 1, 3).text.equals(VeCockpit.DONE), 10);
            assertNull(rig.pane.lastingForTests(FRONT));
            VeCellGrid front = rig.pane.tableView.grids.get(FRONT);
            front.clearSteadyPoint();
            front.steadyPoint(1, 800, 65);
            assertBox(MOVE_ON, VeStatus.Level.WORKING, "Front: engine lugging", box(rig));
        });
    }

    private static Map<String, Double> frontNotReady(Map<String, Double> frame) {
        frame.put("wb2isValid", 0.0);
        return frame;
    }

    @Test
    void aFrontWidebandNotReady() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rearDone();
            lastsFrom(rig, () -> frontNotReady(at(1.0, 1.12)), "wideband not ready", 1);
            assertBox(MOVE_ON, VeStatus.Level.WORKING, "", box(rig));
            assertEquals("Front: wideband not ready", box(rig).detail);
            assertNull(rig.pane.lastingForTests(REAR));
            // A dead wideband stays the reason while the point moves.
            for (int i = 0; i < 40; i++) {
                Map<String, Double> moving = frontNotReady(frame(METRIC, i % 2 == 0 ? 2000 : 2600,
                    i % 2 == 0 ? 50 : 65, 1.0, 1.12));
                moving.put("TPSValue", i % 2 == 0 ? 20.0 : 35.0);
                rig.frames(moving, 0.1);
                assertEquals("wideband not ready", rig.pane.lastingForTests(FRONT), "at " + rig.time);
                VeCellTarget.Target box = box(rig);
                assertFalse(box.status.contains("hold for"), box.text());
            }
            // Back at the cell and valid again.
            rig.frames(at(1.0, 1.12), 2);
            assertBox(HOLD, VeStatus.Level.WAITING, "Front: ", box(rig));

            VeAutotuneLivePaneTest.Rig done = rig();
            start(done, at(1.0, 1.0));
            untilBothDone(done, at(1.0, 1.0));
            done.frames(frontNotReady(at(1.0, 1.0)), 4);
            assertEquals("wideband not ready", done.pane.lastingForTests(FRONT));
            assertBox(BOTH_DONE, VeStatus.Level.WORKING, "Average ", box(done));
        });
    }

    /** A cut makes the wideband read free air, which counts as not ready: it ends by itself, so the box says hold. */
    @Test
    void aCutIsNoReason() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (String[] cut : new String[][]{{"fuelCutReason", null}, {"fuelCutReason", "wb2faeDetected"},
                {"sparkCutReason", null}}) {
                VeAutotuneLivePaneTest.Rig rig = rearDone();
                Map<String, Double> frame = at(1.0, 2.5);
                frame.put(cut[0], 1.0);
                if (cut[1] != null) {
                    frame.put(cut[1], 1.0);
                }
                for (int i = 0; i < 10; i++) {
                    rig.frames(frame, 0.1);
                    assertEquals(VeRejectReason.WIDEBAND_NOT_READY, rig.pane.engine.liveWideband[FRONT], cut[0]);
                    assertEquals(cut[0].startsWith("fuel") ? VeRejectReason.FUEL_CUT : VeRejectReason.IGNITION_CUT,
                        rig.pane.tunesForUnitTest().get(FRONT).reason);
                    assertNull(rig.pane.lastingForTests(FRONT), cut[0]);
                    assertBox(HOLD, VeStatus.Level.WAITING, "Front: ", box(rig));
                }
                // The same reading without a cut: the time in the cut does not count.
                double end = rig.time;
                until(rig, () -> at(1.0, 2.5), () -> "wideband not ready".equals(rig.pane.lastingForTests(FRONT)), 5);
                assertTrue(rig.time - end > VeAutotunePane.LASTING_SECONDS - 1e-6, cut[0] + ": " + (rig.time - end));
                assertBox(MOVE_ON, VeStatus.Level.WORKING, "Front: wideband not ready", box(rig));
            }
        });
    }

    /** The card and the box take the wait for the wideband from one rule. */
    @Test
    void theGuardIsTheCards() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig();
            start(rig, at(1.0, 1.0));
            Map<String, Double> cranking = VeLiveWriterTest.notReady(frame(METRIC, 220, 95, 1.0, 1.0));
            cranking.put("isCranking", 1.0);
            Map<String, Double> stopped = VeLiveWriterTest.notReady(frame(METRIC, 0, 100, 1.0, 1.0));
            int[] waits = new int[2];
            // Since when each table is kept from learning without a break, by the wideband or, while cranking and
            // stopped, by the RPM; the box says it once it stood for LASTING_SECONDS.
            double[] since = {Double.NaN, Double.NaN};
            int[] said = new int[2];
            java.util.function.BiConsumer<Map<String, Double>, Integer> feed = (frame, count) -> {
                for (int i = 0; i < count; i++) {
                    double at = rig.time;
                    rig.frames(frame, 0.1);
                    for (int t = 0; t < 2; t++) {
                        boolean card = rig.pane.cylinderLine(t).text.equals("waiting: wideband not ready");
                        VeRejectReason reason = rig.pane.tunesForUnitTest().get(t).reason;
                        boolean blocked = card || reason == VeRejectReason.RPM_RANGE;
                        since[t] = !blocked ? Double.NaN : Double.isNaN(since[t]) ? at : since[t];
                        boolean lasts = card && rig.time - since[t] > VeAutotunePane.LASTING_SECONDS - 1e-6;
                        assertEquals(lasts, "wideband not ready".equals(rig.pane.lastingForTests(t)), "table " + t
                            + " at " + rig.time + ": " + rig.pane.cylinderLine(t).text);
                        said[t] += lasts ? 1 : 0;
                        waits[t] += card ? 1 : 0;
                    }
                }
            };
            feed.accept(at(1.0, 1.0), 10);
            assertEquals(0, waits[REAR] + waits[FRONT]);
            feed.accept(frontNotReady(at(1.0, 1.0)), 40);
            assertEquals(0, waits[REAR]);
            assertEquals(40, waits[FRONT]);
            assertEquals(11, said[FRONT], "from 3 s on");
            rig.pane.pauseForUnitTest(2);
            feed.accept(frontNotReady(at(1.0, 1.0)), 1);
            assertEquals(VeRejectReason.DATA_GAP, rig.pane.tunesForUnitTest().get(FRONT).reason);
            assertEquals(40, waits[FRONT], "not in a gap of the data");
            feed.accept(VeLiveWriterTest.notReady(at(1.0, 1.0)), 50);
            assertTrue(waits[REAR] > 0 && said[REAR] > 0);
            int[] before = waits.clone();
            feed.accept(cranking, 10);
            feed.accept(stopped, 10);
            assertArrayEquals(before, waits, "neither while cranking nor with the engine stopped");
            feed.accept(at(1.0, 1.0), 20);
        });
    }

    private static double front(VeAutotuneLivePaneTest.Rig rig, ConfigurationImage image) {
        return VeOldLimits.tune(new VeAutotune(rig.ini, image, rig.ini.getVeAnalyzeMaps().get(FRONT)))
            .ve.values[ROW][COL];
    }

    /**
     * While a write is on its way the ECU may run the new VE before the tab's table has it: no reason however long the
     * write takes. Once it is confirmed the count starts.
     */
    @Test
    void aWriteOnItsWayIsNoReason() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig();
            // A slow link: a write takes 8 s, within VeLiveWriter.CONFIRM_SECONDS.
            rig.ecu.link = new VeApplySequenceTest.FakeEcu.Link(8, () -> rig.time);
            start(rig, at(1.0, 1.12));
            until(rig, () -> at(1.0, 1.12), () -> rig.pane.writer.state() == VeLiveWriter.State.UPLOADING, 10);
            until(rig, () -> at(1.0, 1.12), () -> status(rig, REAR).equals(VeCockpit.DONE), 2);
            assertNotEquals(front(rig, rig.ecu.ram), front(rig, rig.ecu.working));
            Map<String, Double> newVe = at(1.0, 1.06);
            newVe.put("ve2value", front(rig, rig.ecu.working));
            double from = rig.time;
            while (rig.time - from < 5) {
                String at = "after " + (rig.time - from) + " s";
                showAndTick(rig, newVe);
                assertEquals(VeRejectReason.ECU_VE_MISMATCH, rig.pane.tunesForUnitTest().get(FRONT).reason, at);
                assertEquals(VeLiveWriter.State.UPLOADING, rig.pane.writer.state(), at);
                assertNull(rig.pane.lastingForTests(FRONT), at);
                assertNotEquals(MOVE_ON, box(rig).status, at);
            }
            // The ECU runs yet another VE, so the mismatch goes on without a break when the write is confirmed. The step
            // that waited for this write goes out at once then, so two of them pass.
            Map<String, Double> other = at(1.0, 1.06);
            other.put("ve2value", 90.0);
            while (rig.pane.writer.state() == VeLiveWriter.State.UPLOADING) {
                assertTrue(rig.time - from < 2 * VeLiveWriter.CONFIRM_SECONDS, "the writes are confirmed");
                showAndTick(rig, other);
                assertEquals(VeRejectReason.ECU_VE_MISMATCH, rig.pane.tunesForUnitTest().get(FRONT).reason);
                assertNull(rig.pane.lastingForTests(FRONT));
            }
            assertEquals(VeLiveWriter.State.RUNNING, rig.pane.writer.state());
            assertEquals(2, rig.ecu.link.uploads.size());
            lasts(rig, other, "ECU is using a different VE value");
            assertBox(MOVE_ON, VeStatus.Level.WORKING, "Front: ECU is using a different VE value", box(rig));
        });
    }

    /** Before the first Start there is no writer: the same mismatch in preview shows the frame as ever. */
    @Test
    void aMismatchBeforeAnyStartShowsTheFrame() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig();
            rig.frames(at(1.0, 1.06), 1);
            assertNull(rig.pane.writer);
            Map<String, Double> other = at(1.0, 1.06);
            other.put("ve2value", 90.0);
            show(rig, other);
            assertEquals(VeRejectReason.ECU_VE_MISMATCH, rig.pane.tunesForUnitTest().get(FRONT).reason);
            assertNull(rig.pane.lastingForTests(FRONT));
        });
    }

    /** As {@link #show}, and the link and the writer go on. */
    private static void showAndTick(VeAutotuneLivePaneTest.Rig rig, Map<String, Double> frame) {
        show(rig, frame);
        rig.ecu.pump(rig.time);
        rig.pane.tickLive(rig.time);
        rig.pane.tickApply(rig.time);
    }

    /** The other lasting reasons, in the card's words. */
    @Test
    void theOtherLastingReasonsAreTheCards() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rearDone();
            Map<String, Double> cold = at(1.0, 1.12);
            cold.put("coolant", 40.0);
            lastsFrom(rig, () -> cold, "coolant below 60 C", 0);
            assertEquals("waiting: coolant below 60 C", rig.pane.cylinderLine(FRONT).text);
            assertBox(MOVE_ON, VeStatus.Level.WORKING, "", box(rig));
            assertEquals("Front: coolant below 60 C", box(rig).detail);

            rig = rearDone();
            Map<String, Double> none = at(1.0, 1.12);
            // Past the rig, which works out the reading again.
            none.put("ve2value", front(rig, rig.ecu.ram));
            none.remove("lambdaValue2");
            none.remove("veAnalyzeAfrLambda2");
            lasts(rig, none, "no wideband reading: check the sensor");
            assertEquals("no wideband reading: check the sensor", rig.pane.cylinderLine(FRONT).text);
            assertEquals("Front: no wideband reading: check the sensor", box(rig).detail);
        });
    }

    /** Front just outside its 2 % band: its cell still says "Collecting" when Rear's is done. */
    private static final double JUST_OUTSIDE = 1.021;

    private static void untilRearDoneFrontCollecting(VeAutotuneLivePaneTest.Rig rig) {
        until(rig, () -> at(1.0, JUST_OUTSIDE), () -> status(rig, REAR).equals(VeCockpit.DONE)
            && status(rig, FRONT).equals(VeCockpit.COLLECTING), 10);
    }

    @Test
    void previewOnlyNeverSaysHold() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig();
            rig.frames(at(1.0, JUST_OUTSIDE), 1);
            rig.pane.collect.setSelected(true);
            untilRearDoneFrontCollecting(rig);
            assertFalse(rig.pane.liveActive());
            assertBox(NOT_DONE, VeStatus.Level.IDLE, "Front: Wants +2.1 % · data ", box(rig));
            // On target the front's average comes into its band.
            for (int i = 0; i < 600 && !status(rig, FRONT).equals(VeCockpit.DONE); i++) {
                rig.frames(at(1.0, 1.0), 0.1);
                assertFalse(box(rig).status.contains("hold for"), box(rig).text());
            }
            assertBox(BOTH_DONE, VeStatus.Level.WORKING, "Average ", box(rig));
        });
    }

    @Test
    void pausedNeverSaysHold() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rearDone();
            rig.context.setTuneReviewInProgress(true);
            rig.pane.refresh();
            rig.frames(at(1.0, 1.12), 1);
            assertEquals(VeLiveWriter.State.PAUSED, rig.pane.writer.state());
            assertTrue(HOLD_CURES.contains(status(rig, FRONT)), status(rig, FRONT));
            String own = VeCockpit.detail(rig.pane.tableView.cells().source(), FRONT, ROW, COL, VeTableCells.View.VE);
            assertBox(NOT_DONE, VeStatus.Level.IDLE, "Front: " + own, box(rig));

            rig.context.setTuneReviewInProgress(false);
            rig.pane.refresh();
            until(rig, () -> at(1.0, 1.12), () -> box(rig).status.equals(HOLD), 2);
            assertNotEquals(VeLiveWriter.State.PAUSED, rig.pane.writer.state());
        });
    }

    @Test
    void aReconnectWithTheSameTune() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rearDone();
            rig.disconnect();
            rig.pane.refresh();
            rig.pane.showFrame(Collections.emptyMap());
            rig.pane.tickLive(rig.time);
            assertFalse(box(rig).aim.hasPoint());
            assertEquals("", box(rig).status);
            assertEquals(VeLiveWriter.State.PAUSED, rig.pane.writer.state());

            rig.ecu.connection = new Object();
            rig.link();
            // The first readings are back before live tuning writes again.
            for (int i = 0; i < 5; i++) {
                rig.pane.showFrame(at(1.0, 1.12));
            }
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertEquals(VeLiveWriter.State.PAUSED, rig.pane.writer.state());
            assertTrue(HOLD_CURES.contains(status(rig, FRONT)), status(rig, FRONT));
            assertBox(NOT_DONE, VeStatus.Level.IDLE, "Front: ", box(rig));
            rig.pane.refresh();
            int writing = 0;
            for (int i = 0; i < 300; i++) {
                rig.frames(at(1.0, 1.12), 0.1);
                VeCellTarget.Target box = box(rig);
                // Also right after a write landed, when the last reading may still name the new VE as the reason.
                assertTrue(Arrays.asList(HOLD, NOT_DONE, BOTH_DONE).contains(box.status), box.text());
                assertEquals(status(rig, FRONT).equals(VeCockpit.DONE), box.status.equals(BOTH_DONE), box.text());
                writing += box.status.equals(HOLD) ? 1 : 0;
            }
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertTrue(writing > 0, "it goes on writing");
        });
    }

    @Test
    void afterStopNothingSaysHold() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig();
            rig.frames(at(1.0, JUST_OUTSIDE), 1);
            assertNull(rig.pane.lastingForTests(FRONT), "no session yet");
            start(rig, at(1.0, JUST_OUTSIDE));
            untilRearDoneFrontCollecting(rig);
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            assertEquals(VeCockpit.COLLECTING, status(rig, FRONT));
            assertBox(NOT_DONE, VeStatus.Level.IDLE, "Front: Wants +2.1 % · data ", box(rig));
            assertNull(rig.pane.lastingForTests(FRONT));
            rig.frames(at(1.0, JUST_OUTSIDE), 1);
            assertBox(NOT_DONE, VeStatus.Level.IDLE, "Front: ", box(rig));

            VeAutotuneLivePaneTest.Rig both = rig();
            start(both, at(1.0, 1.0));
            untilBothDone(both, at(1.0, 1.0));
            both.pane.start.doClick();
            both.frames(at(1.0, 1.0), 0.3);
            assertBox(BOTH_DONE, VeStatus.Level.WORKING, "Average ", box(both));
        });
    }

    @Test
    void lostLinkStoppedEngineResetAndRestore() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rearDone();
            double before = front(rig, rig.ecu.ram);
            rig.pane.showFrame(Collections.emptyMap());
            assertFalse(box(rig).aim.hasPoint(), "no live data");
            assertEquals("", box(rig).status);
            // Front is written, then the engine stops.
            until(rig, () -> at(1.0, 1.12), () -> front(rig, rig.ecu.ram) != before, 20);
            rig.stopped();
            assertFalse(box(rig).aim.hasPoint(), "the engine is stopped");
            assertTrue(box(rig).status.isEmpty() || box(rig).status.startsWith("Burn now: "), box(rig).status);

            until(rig, () -> at(1.0, 1.12), () -> status(rig, REAR).equals(VeCockpit.DONE), 10);
            rig.pane.start.doClick();
            rig.pane.restore.doClick();
            rig.frames(at(1.0, 1.12), 0.3);
            assertEquals(before, front(rig, rig.ecu.ram), 1e-9);
            assertEquals(VeCockpit.NO_DATA, status(rig, FRONT), "a restored cell starts again");
            assertBox(NOT_DONE, VeStatus.Level.IDLE, "Front: No data yet", box(rig));
            choose(rig.pane, FRONT);
            assertEquals(VeCockpit.NO_DATA, box(rig).status);
            choose(rig.pane, REAR);

            rig.pane.reset.doClick();
            rig.frames(at(1.0, 1.12), 0.3);
            assertTrue(box(rig).aim.hasPoint());
            assertEquals(VeCockpit.NO_DATA, box(rig).status);
        });
    }

    @Test
    void aTuneWithOneTableIsAsBefore() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.oneTableIni();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC),
                null);
            assertEquals(1, rig.pane.tableView.tableCount());
            rig.pane.collect.setSelected(true);
            for (int i = 0; i < 100 && !status(rig, REAR).equals(VeCockpit.DONE); i++) {
                rig.pane.showFrame(at(1.0, 1.0));
            }
            assertBox("Done - move on", VeStatus.Level.WORKING, "Average on target", box(rig));
            assertEquals("", box(rig).name);
            assertEquals("", box(rig).shortStatus);
            assertEquals("", box(rig).otherName);
        });
    }

    /** Both cylinders at a cell, each with this lambda at the VE of the start: the engine follows the ECU's VE. */
    private static Map<String, Double> at(VeAutotuneLivePaneTest.Rig rig, double rpm, double kpa, int row, int col,
                                          double rear, double front) {
        double rearVe = rig.rear(row, col);
        double frontVe = VeOldLimits.tune(new VeAutotune(rig.ini, rig.ecu.ram, rig.ini.getVeAnalyzeMaps().get(FRONT)))
            .ve.values[row][col];
        Map<String, Double> frame = frame(METRIC, rpm, kpa, rear * VeAutotuneTestModel.REAR_VE / rearVe,
            front * VeAutotuneTestModel.FRONT_VE / frontVe);
        frame.put("currentVe", rearVe);
        frame.put("ve2value", frontVe);
        return frame;
    }

    /** The leave-alone band decides what counts as done; at high load a lean cell only within the smaller one. */
    @Test
    void band2And5Percent() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            // Row, the rear's and the front's reading, the band at 2 % and at 5 %.
            Object[][] cases = {
                {1, 1.013, 1.03, HOLD, BOTH_DONE},
                {1, 1.013, 1.06, HOLD, HOLD},
                {3, 0.987, 0.97, NOT_DONE, BOTH_DONE},
                {3, 0.987, 1.03, NOT_DONE, NOT_DONE}};
            for (Object[] c : cases) {
                int row = (Integer) c[0];
                double kpa = VeAutotuneTestModel.LOAD_BINS_KPA[row];
                for (double band : new double[]{2, 5}) {
                    String what = Arrays.toString(c) + " at " + band + " %";
                    VeAutotuneLivePaneTest.Rig rig = rig(ini, VeAutotuneTestModel.image(METRIC), band);
                    Supplier<Map<String, Double>> frame = () -> at(rig, 3000, kpa, row, 2, (Double) c[1],
                        (Double) c[2]);
                    rig.frames(frame.get(), 1);
                    rig.pane.start.doClick();
                    assertTrue(rig.pane.liveActive(), rig.notes.toString());
                    String expected = (String) c[band == 2 ? 3 : 4];
                    until(rig, frame, () -> VeCockpit.cellStatus(rig.pane.tableView.cells().source(), REAR, row, 2)
                        .text.equals(VeCockpit.DONE), 20);
                    assertEquals(expected, box(rig).status, what);
                }
            }
        });
    }
}
