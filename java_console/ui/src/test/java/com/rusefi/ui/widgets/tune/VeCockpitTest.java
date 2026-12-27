package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileMetaInfoImpl;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.RawIniFile;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/** The VE Autotune tab's cockpit: its arrangement by width, its cards, its cell target and its counts. */
public class VeCockpitTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    private static final int FRONT = 1;

    private static Map<String, Double> lean() {
        return frame(METRIC, 2000, 50, 1.08, 1.08);
    }

    private static IniFileModel ini() {
        try {
            return VeAutotuneTestModel.ini();
        } catch (IniParsingException e) {
            throw new AssertionError(e);
        }
    }

    private static VeAutotuneLivePaneTest.Rig rig() {
        try {
            IniFileModel ini = VeAutotuneTestModel.ini();
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC),
                null, new Node());
            rig.pane.statusClock = () -> rig.time;
            return rig;
        } catch (IniParsingException e) {
            throw new AssertionError(e);
        }
    }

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

    /** Bounds within the pane. */
    private static Rectangle in(VeAutotunePane pane, Component c) {
        return SwingUtilities.convertRectangle(c.getParent(), c.getBounds(), pane);
    }

    @Test
    void aWidePaneHasTheCockpitBesideTheTableANarrowOneAboveItAndTheCardsKeepTheirState() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(VeCockpit.wideFor(VeCockpit.WIDE_FROM));
            assertFalse(VeCockpit.wideFor(VeCockpit.WIDE_FROM - 1));
            VeAutotuneLivePaneTest.Rig rig = rig();
            rig.frames(lean(), 1);
            VeAutotunePane pane = rig.pane;
            assertSame(pane.statusStrip, pane.cockpit.cylinders, "the cylinders' cards are the cockpit's");
            String rear = pane.statusStrip.textForUnitTest(REAR);
            sized(pane, 1580, 760);
            assertTrue(pane.cockpitWide());
            assertTrue(pane.cockpit.isWide());
            assertFalse(pane.statusStrip.isHorizontal(), "the cards stack in the column");
            Rectangle cockpit = in(pane, pane.cockpit);
            Rectangle table = in(pane, pane.tableView);
            assertTrue(cockpit.x >= table.x + table.width, cockpit + " right of " + table);
            assertTrue(table.width > 3 * cockpit.width, "the table takes most of the width");
            assertTrue(pane.cockpit.target.isVisible());

            sized(pane, 1000, 600);
            assertFalse(pane.cockpitWide());
            assertTrue(pane.statusStrip.isHorizontal(), "the cards lie side by side in the strip");
            assertTrue(pane.cockpit.target.isCompact());
            cockpit = in(pane, pane.cockpit);
            table = in(pane, pane.tableView);
            assertTrue(cockpit.y + cockpit.height <= table.y, cockpit + " above " + table);
            assertEquals(table.width, cockpit.width);
            assertEquals(rear, pane.statusStrip.textForUnitTest(REAR), "switching keeps what the cards say");

            sized(pane, 1580, 760);
            assertTrue(pane.cockpitWide());
            assertFalse(pane.cockpit.target.isCompact());
        });
    }

    @Test
    void theTableStaysInPlaceWhileTheMessagesBelowItGrow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig();
            rig.frames(lean(), 1);
            VeAutotunePane pane = rig.pane;
            for (int width : new int[]{1580, 1000}) {
                sized(pane, width, 700);
                int top = in(pane, pane.tableView).y;
                Rectangle messages = in(pane, pane.messageArea);
                Rectangle table = in(pane, pane.tableView);
                assertTrue(messages.y >= table.y + table.height, "the messages are below the table");
                int lineHeight = pane.messageArea.getFontMetrics(pane.messageArea.getFont()).getHeight();
                // [tag:ve_fixed_status_height] The session area keeps the two lines a session needs; the others none
                // until a message comes.
                assertEquals(0, pane.messageArea.getHeight(), "no line is kept here");
                assertEquals(2 * lineHeight, pane.sessionArea.getHeight(), "two lines are kept for the session");
                pane.applyState.setText("<html>Live tuning stopped: the ECU restarted and loads its stored learned "
                    + "trims again, which may come back on top of the VE they were moved into. Check the trims in "
                    + "Tuning, then start again; the collected data is kept for the next session. Live tuning "
                    + "stopped: the ECU restarted and loads its stored learned trims again, which may come back on "
                    + "top of the VE they were moved into. Check the trims in Tuning, then start again.</html>");
                pane.dataState.setText("Collected data kept.");
                sized(pane, width, 700);
                assertEquals(top, in(pane, pane.tableView).y, "the table's top edge does not move");
                assertTrue(pane.messageArea.shownLines() > 1, "the long message grows");
                assertEquals(pane.messageArea.shownLines() * lineHeight, pane.messageArea.getHeight());
                List<String> lines = pane.messageArea.wrapped(pane.messageArea.getFontMetrics(
                    pane.messageArea.getFont()), pane.messageArea.getWidth());
                assertFalse(lines.get(lines.size() - 1).endsWith(VeMessageArea.MORE), lines.toString());
                pane.applyState.setText("");
                pane.dataState.setText("");
            }
        });
    }

    @Test
    void theCardsSayLearningWaitingAndDangerWithTheReadingLarge() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig();
            rig.frames(lean(), 1);
            VeAutotunePane pane = rig.pane;
            pane.start.doClick();
            rig.frames(lean(), 2);
            VeStatusStrip.Row row = pane.statusStrip.rows.get(REAR);
            assertEquals(VeStatus.Level.WORKING, row.level);
            assertEquals("learning", row.sentence.getText());
            assertEquals("Rear", row.name.getText());
            assertEquals("λ", row.unit.getText());
            assertFalse(row.measured.getText().isEmpty());
            assertTrue(row.targetText().startsWith("target "), row.targetText());
            assertTrue(row.measured.getFont().getSize2D() > 1.5f * row.target.getFont().getSize2D(),
                "the measured value is the large one");
            if (pane.cockpitWide()) {
                // In the column the target is a second number at least half the reading's size.
                assertTrue(row.targetCaption.isVisible());
                assertTrue(row.target.getFont().getSize2D() >= 0.5f * row.measured.getFont().getSize2D(),
                    "AFR against target reads from two metres");
                assertEquals(row.reading.target, row.target.getText());
            }
            assertEquals("Rear: Working: learning, " + row.readingText(), row.getAccessibleContext().getAccessibleName());

            Map<String, Double> cold = lean();
            cold.put("coolant", 40.0);
            rig.frames(cold, 1.5);
            assertEquals(VeStatus.Level.WAITING, row.level);
            assertEquals("waiting: coolant below 60 C", row.sentence.getText());
            assertTrue(row.getAccessibleContext().getAccessibleName().startsWith("Rear: Waiting: waiting: coolant"),
                row.getAccessibleContext().getAccessibleName());

            // Lean at full load: the card turns to danger with the reading beside it.
            rig.frames(lean(), 0.5);
            IniFileModel ini = ini();
            boolean danger = false;
            for (int i = 0; i < 20 && !danger; i++) {
                Map<String, Double> wot = frame(METRIC, 3000, 90, 1.25, 1.0);
                wot.put("currentVe", rig.rear(3, 2));
                wot.put("ve2value", VeOldLimits.tune(new VeAutotune(ini, rig.ecu.ram,
                    ini.getVeAnalyzeMaps().get(1))).ve.values[3][2]);
                rig.frames(wot, 0.5);
                danger = row.level == VeStatus.Level.DANGER;
            }
            assertTrue(danger);
            assertTrue(row.sentence.getText().startsWith("LEAN"), row.sentence.getText());
            assertTrue(row.getAccessibleContext().getAccessibleName().startsWith("Rear: Problem: LEAN"),
                row.getAccessibleContext().getAccessibleName());
            assertNotNull(row.getAccessibleContext().getAccessibleDescription());
            assertEquals(row.getToolTipText(), row.text.getToolTipText(), "the whole text is in the tooltip");
            assertNotEquals(VeStatus.Level.DANGER, pane.statusStrip.rows.get(FRONT).level);
        });
    }

    /** Clicks the chooser as the operator does and lets the event it queued run, without calling the pane. */
    private static void choose(VeAutotunePane pane, int cylinder) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            pane.tableView.cylinders[cylinder].doClick();
            sized(pane, pane.getWidth(), pane.getHeight());
        });
        // The chooser's own listener refreshes the cockpit through the event queue.
        SwingUtilities.invokeAndWait(() -> {
        });
    }

    @Test
    void theCellTargetFollowsTheTableShownAndShowsBothInTheBothView() throws Exception {
        VeAutotuneLivePaneTest.Rig[] made = new VeAutotuneLivePaneTest.Rig[1];
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig();
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 2);
            sized(rig.pane, 1580, 760);
            made[0] = rig;
        });
        VeAutotunePane pane = made[0].pane;
        choose(pane, REAR);
        String[] rearName = new String[1];
        SwingUtilities.invokeAndWait(() -> {
            List<VeCellTarget.Target> targets = pane.cockpit.target.targets();
            assertEquals(1, targets.size());
            VeCellTarget.Target rear = targets.get(0);
            rearName[0] = pane.tableView.shownGrids().get(0).name;
            assertEquals(rearName[0], rear.name);
            assertTrue(rear.aim.hasPoint());
            assertFalse(rear.value.isEmpty());
            assertFalse(rear.status.isEmpty(), "the cell's own status");
        });

        choose(pane, FRONT);
        SwingUtilities.invokeAndWait(() -> {
            List<VeCellTarget.Target> targets = pane.cockpit.target.targets();
            assertEquals(1, targets.size());
            assertNotEquals(rearName[0], targets.get(0).name, "the click alone moved the target to Front");
            assertEquals(pane.tableView.shownGrids().get(0).name, targets.get(0).name);
            assertTrue(pane.tableView.cylinders[2].isEnabled());
        });

        choose(pane, 2);
        SwingUtilities.invokeAndWait(() -> {
            List<VeCellTarget.Target> targets = pane.cockpit.target.targets();
            assertEquals(2, targets.size(), "one target per table in the Both view");
            assertEquals(rearName[0], targets.get(0).name);
            assertNotEquals(targets.get(0).name, targets.get(1).name);
        });
    }

    private static final Pattern COUNTS = Pattern.compile("Done\u00a0(\\d+) · Changing\u00a0(\\d+) · Collecting\u00a0(\\d+)"
        + " · No\u00a0data\u00a0yet\u00a0(\\d+)");

    private static int[] counts(VeAutotunePane pane) {
        Matcher m = COUNTS.matcher(pane.cockpit.countsForUnitTest());
        assertTrue(m.matches(), pane.cockpit.countsForUnitTest());
        return new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))};
    }

    @Test
    void theCountsAreTheShownTablesCellsAndAddUpInTheBothView() throws Exception {
        VeAutotuneLivePaneTest.Rig[] made = new VeAutotuneLivePaneTest.Rig[1];
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig();
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(frame(METRIC, 2500, 60, 1.0, 1.0), 3);
            rig.frames(lean(), 3);
            sized(rig.pane, 1580, 760);
            // The session line counts at most twice a second; at once here.
            rig.pane.showSession(true);
            made[0] = rig;
        });
        VeAutotunePane pane = made[0].pane;
        choose(pane, REAR);
        int[][] rear = new int[1][];
        SwingUtilities.invokeAndWait(() -> {
            rear[0] = counts(pane);
            String session = pane.sessionLine.getText();
            Matcher said = Pattern.compile("Rear: \\d+ changed, (\\d+) done[;.]").matcher(session);
            assertTrue(said.find(), session);
            assertEquals(Integer.parseInt(said.group(1)), rear[0][0], session);
            assertTrue(rear[0][1] > 0 || rear[0][0] > 0, "the cells ridden count");
            // Every cell with data is one of the three: with Details' count of them, Collecting is checked as well.
            Matcher held = Pattern.compile("  (.+): (\\d+) cells with data").matcher(pane.detailsText());
            assertTrue(held.find(), pane.detailsText());
            assertTrue(rear[0][2] > 0, "some cells collect");
            assertEquals(Integer.parseInt(held.group(2)) - rear[0][0] - rear[0][1], rear[0][2], pane.detailsText());
        });
        choose(pane, FRONT);
        int[][] front = new int[1][];
        SwingUtilities.invokeAndWait(() -> front[0] = counts(pane));
        choose(pane, 2);
        SwingUtilities.invokeAndWait(() -> {
            int[] both = counts(pane);
            for (int i = 0; i < 3; i++) {
                assertEquals(rear[0][i] + front[0][i], both[i], "the click alone summed both tables");
            }
            assertEquals(VeLiveWindow.html(VeCockpit.COUNTS_TIP), pane.cockpit.counts.getToolTipText());
        });
    }

    /** One cell's proposal and session for {@link VeCockpit#cellStatus}. */
    private static VeTableCells.Source source(VeCellProposal cell, double sinceStart, double dueShare) {
        return new VeTableCells.Source() {
            @Override
            public double dueShare(int table, int row, int col) {
                return dueShare;
            }

            @Override
            public int count() {
                return 1;
            }

            @Override
            public VeAutotune tune(int table) {
                throw new UnsupportedOperationException();
            }

            @Override
            public VeCellProposal proposal(int table, int row, int col) {
                return cell;
            }

            @Override
            public double sinceStart(int table, int row, int col) {
                return sinceStart;
            }

            @Override
            public boolean live() {
                return !Double.isNaN(sinceStart);
            }

            @Override
            public VeLimits limits() {
                return VeOldLimits.LIMITS;
            }

            @Override
            public long stamp() {
                return 0;
            }
        };
    }

    private static VeCellProposal cell(VeCellProposal.Status status, double oldVe, double newVe) {
        return new VeCellProposal(status, newVe / oldVe, 0.01, 100, 4, 0, (newVe / oldVe - 1) * 100, oldVe, newVe);
    }

    private static VeCockpit.CellStatus status(VeCellProposal cell, double sinceStart) {
        return status(cell, sinceStart, Double.NaN);
    }

    private static VeCockpit.CellStatus status(VeCellProposal cell, double sinceStart, double dueShare) {
        return VeCockpit.cellStatus(source(cell, sinceStart, dueShare), 0, 0, 0);
    }

    @Test
    void theTargetsCellStatusIsShort() {
        VeCockpit.CellStatus done = status(cell(VeCellProposal.Status.WITHIN_DEADBAND, 50, 50), 0);
        assertEquals("Done - move on", done.text);
        assertEquals(VeStatus.Level.WORKING, done.level);
        assertEquals("Collecting", status(cell(VeCellProposal.Status.LOW_DATA, 50, 50), 0).text);
        assertEquals("More fuel next", status(cell(VeCellProposal.Status.UPDATED, 50, 51.55), 0).text);
        assertEquals("Changing with Apply", status(cell(VeCellProposal.Status.UPDATED, 50, 49), Double.NaN).text);
        assertEquals("Less fuel soon", status(cell(VeCellProposal.Status.UPDATED, 50, 49), 0).text);
        assertEquals("More fuel next", status(cell(VeCellProposal.Status.LIMITED, 50, 52.5), 0).text);
        // All of its data is there: the removal is due and waits for the point to hold still or to be far from the
        // cell. No "move on": the cell next to it does not release it (VeDueRemovalWaitsTest).
        assertEquals("Less fuel soon", status(cell(VeCellProposal.Status.UPDATED, 50, 49), 0, 0.99).text);
        assertEquals("Less fuel due", status(cell(VeCellProposal.Status.UPDATED, 50, 49), 0, 1).text);
        assertEquals("More fuel next", status(cell(VeCellProposal.Status.UPDATED, 50, 51), 0, 1).text);
        VeCockpit.CellStatus limit = status(cell(VeCellProposal.Status.LIMITED, 50, 50), 0);
        assertEquals("Limit reached - move on", limit.text);
        assertEquals(VeStatus.Level.ACTION, limit.level);
        assertEquals("Session limit - move on", status(cell(VeCellProposal.Status.SESSION_LIMIT, 50, 50), 0).text);
        assertEquals("Held", status(cell(VeCellProposal.Status.REVERSION_HELD, 50, 50), 0).text);
        assertEquals("Locked", status(cell(VeCellProposal.Status.LOCKED, 50, 50), 0).text);
        assertEquals("No data yet", status(cell(VeCellProposal.Status.NO_DATA, 50, 50), Double.NaN).text);
        assertTrue(VeCockpit.changes(cell(VeCellProposal.Status.UPDATED, 50, 51)));
        assertFalse(VeCockpit.changes(cell(VeCellProposal.Status.LIMITED, 50, 50)));
        assertFalse(VeCockpit.changes(cell(VeCellProposal.Status.WITHIN_DEADBAND, 50, 50)));
    }

    @Test
    void theLiveNumbersShowTheLoadInTheTablesUnitAndADashWithoutData() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeCockpit cockpit = new VeCockpit(new VeStatusStrip());
            cockpit.showLive(Double.NaN, Double.NaN, "kPa", 1);
            assertEquals(VeCockpit.NO_VALUE, cockpit.rpm.value.getText());
            assertEquals(VeCockpit.NO_VALUE, cockpit.load.value.getText());
            cockpit.showLive(2480, 61.3, "kPa", 1);
            assertEquals("2480", cockpit.rpm.value.getText());
            assertEquals("61.3", cockpit.load.value.getText());
            assertEquals("kPa", cockpit.load.unit.getText());
            assertEquals("", cockpit.countsForUnitTest(), "no counts without data");
            cockpit.showCounts(new int[]{3, 4, 5}, 6);
            assertEquals("Done\u00a03 · Changing\u00a04 · Collecting\u00a05 · No\u00a0data\u00a0yet\u00a06",
                cockpit.countsForUnitTest());
            assertEquals(VeLiveWindow.html(VeCockpit.COUNTS_TIP), cockpit.counts.getToolTipText(),
                "the tooltip explains the counts");
            assertEquals(cockpit.countsForUnitTest(), cockpit.counts.text());
        });
    }

    /** The console's font at 150 %, as a 150 % font scale gives it. */
    private static void withLargeFont(Runnable body) {
        Font normal = UIManager.getFont("Label.font");
        Font base = normal != null ? normal : new JLabel().getFont();
        // Null when the font was the look and feel's own: that value put back would stay over every later theme.
        Object own = UIManager.put("Label.font",
            new javax.swing.plaf.FontUIResource(base.deriveFont(base.getSize2D() * 1.5f)));
        try {
            body.run();
        } finally {
            UIManager.put("Label.font", own);
        }
    }

    /** Lean at full load until the rear cylinder's card is a danger card. */
    private static void leanAtFullLoad(VeAutotuneLivePaneTest.Rig rig) {
        IniFileModel ini = ini();
        for (int i = 0; i < 20 && rig.pane.statusStrip.rows.get(REAR).level != VeStatus.Level.DANGER; i++) {
            Map<String, Double> wot = frame(METRIC, 3000, 90, 1.25, 1.0);
            wot.put("currentVe", rig.rear(3, 2));
            wot.put("ve2value", VeOldLimits.tune(new VeAutotune(ini, rig.ecu.ram,
                ini.getVeAnalyzeMaps().get(1))).ve.values[3][2]);
            rig.frames(wot, 0.5);
        }
        assertEquals(VeStatus.Level.DANGER, rig.pane.statusStrip.rows.get(REAR).level);
    }

    /** The part of a component the pane shows: inside its parents' bounds and the pane's. */
    private static Rectangle visible(VeAutotunePane pane, Component c) {
        Rectangle shown = new Rectangle(0, 0, pane.getWidth(), pane.getHeight());
        for (Component at = c; at != pane && at != null; at = at.getParent()) {
            shown = shown.intersection(in(pane, at));
        }
        return shown;
    }

    @Test
    void openSettingsNeverCutACylinderCardOrTheCounts() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig();
            rig.frames(lean(), 1);
            VeAutotunePane pane = rig.pane;
            pane.start.doClick();
            rig.frames(lean(), 2);
            leanAtFullLoad(rig);
            pane.settingsSection.setOpen(true);
            pane.applyState.setText("Live tuning stopped: the ECU restarted and loads its stored learned trims again, "
                + "which may come back on top of the VE they were moved into. Check the trims in Tuning.");
            // The tab's share of a 1280 x 720, 1366 x 768 and 1920 x 1080 screen at 100 %.
            for (Dimension size : new Dimension[]{new Dimension(1264, 595), new Dimension(1350, 643),
                new Dimension(1904, 955)}) {
                sized(pane, size.width, size.height);
                String at = size.width + " x " + size.height + (pane.cockpitWide() ? " wide" : " narrow");
                for (VeStatusStrip.Row row : pane.statusStrip.rows) {
                    Rectangle card = in(pane, row);
                    assertEquals(card, visible(pane, row), at + ": every card shows whole");
                    assertTrue(row.getHeight() >= row.getPreferredSize().height, at);
                    if (row.level == VeStatus.Level.DANGER) {
                        assertWhole(row, at);
                    }
                }
                if (pane.cockpitWide()) {
                    Rectangle counts = in(pane, pane.cockpit.counts);
                    assertEquals(counts, visible(pane, pane.cockpit.counts), at + ": the counts show whole");
                    assertTrue(counts.height >= pane.cockpit.counts.getPreferredSize().height, at);
                    // Live tuning collects: the target box keeps its least height, which leaves the cell itself a
                    // usable height; the Settings scroll instead.
                    assertTrue(pane.cockpit.target.isVisible(), at + ": the target box stays");
                    assertTrue(pane.cockpit.target.getHeight() >= Math.round(VeCockpit.MIN_TARGET_HEIGHT
                        * VeCellTarget.unit()), at + ": " + pane.cockpit.target.getHeight());
                    assertEquals(in(pane, pane.cockpit.target), visible(pane, pane.cockpit.target), at);
                }
                assertTrue(visible(pane, pane.settingsSection).height > 0, at + ": Settings stay open");
            }
        });
    }

    /** The sentence of a card, wrapped in its room: no more lines than kept for it, and none cut. */
    private static void assertWhole(VeStatusStrip.Row row, String what) {
        VeAutotuneScreenTest.assertWhole(row, what);
    }

    @Test
    void theTableKeepsEveryColumnAndTheColumnOnlyComesWhereItFits() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig();
            rig.frames(lean(), 1);
            VeAutotunePane pane = rig.pane;
            int readable = pane.tableView.readableWidth();
            assertTrue(readable > 0);
            boolean sawWide = false;
            boolean sawNarrow = false;
            for (int width = 900; width <= 2000; width += 25) {
                sized(pane, width, 760);
                int body = pane.body.getWidth();
                int gap = com.formdev.flatlaf.util.UIScale.scale(VeCockpit.GAP);
                boolean fits = readable <= body - pane.cockpit.columnWidth() - gap;
                assertEquals(VeCockpit.wideFor(width) && fits, pane.cockpitWide(), width + ": a column only where "
                    + "the table keeps every column beside it");
                if (pane.cockpitWide()) {
                    assertTrue(pane.tableView.getWidth() >= readable, width + ": every column shows");
                    sawWide = true;
                } else {
                    assertEquals(body, pane.tableView.getWidth(), width + ": narrow, the table has the full width");
                    sawNarrow = true;
                }
            }
            assertTrue(sawWide && sawNarrow);
        });
    }

    @Test
    void theColumnNarrowsForTheTableDownToItsNarrowest() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            float unit = VeCellTarget.unit();
            int full = Math.round(VeCockpit.WIDTH * unit);
            int narrowest = Math.round(VeCockpit.NARROWEST * unit);
            VeCockpit cockpit = new VeCockpit(new VeStatusStrip());
            cockpit.setRoom(Integer.MAX_VALUE);
            assertEquals(full, cockpit.columnWidth());
            cockpit.setRoom(narrowest + 10);
            assertEquals(narrowest + 10, cockpit.columnWidth(), "as wide as the table leaves room");
            cockpit.setRoom(0);
            assertEquals(narrowest, cockpit.columnWidth(), "never narrower than its narrowest");
        });
    }

    @Test
    void aTwentyFourColumnTableFitsBesideTheColumnOnA1280Screen() throws Exception {
        VeCellGridLookTest.withTheme(false, () -> {
            float unit = VeCellTarget.unit();
            int narrowest = Math.round(VeCockpit.NARROWEST * unit);
            int full = Math.round(VeCockpit.WIDTH * unit);
            int gap = com.formdev.flatlaf.util.UIScale.scale(VeCockpit.GAP);
            VeAutotuneLivePaneTest.Rig rig = rig();
            rig.frames(lean(), 1);
            VeAutotunePane pane = rig.pane;
            VeCellGrid grid = pane.tableView.grids.get(0);
            // The test's small table stands for a usual 24-column one.
            pane.tableView.extraColumnsForUnitTest = 24 - (grid.table.getColumnCount() - 1);
            int table24 = pane.tableView.readableWidth();
            // The tab on a 1280 x 720 screen and on a 1366 x 768 one, at 100 %; with Settings open too.
            for (boolean settings : new boolean[]{false, true}) {
                pane.settingsSection.setOpen(settings);
                for (Dimension screen : new Dimension[]{new Dimension(1264, 595), new Dimension(1350, 643)}) {
                    sized(pane, screen.width, screen.height);
                    String at = screen + (settings ? " with Settings" : "") + ": " + table24 + " wide";
                    // Whatever the font: the column comes exactly where the table and the narrowest column fit.
                    boolean fits = table24 + gap + narrowest <= pane.body.getWidth();
                    assertEquals(fits, pane.cockpitWide(), at);
                    if (pane.cockpitWide()) {
                        Rectangle table = in(pane, pane.tableView);
                        Rectangle cockpit = in(pane, pane.cockpit);
                        assertTrue(table.width >= table24, at + ": every column without scrolling sideways");
                        assertTrue(cockpit.x >= table.x + table.width, at);
                        assertTrue(cockpit.width >= narrowest, at);
                        for (VeStatusStrip.Row card : pane.statusStrip.rows) {
                            assertEquals(card.getPreferredSize().height, card.getHeight(), at + ": a card whole");
                        }
                    }
                }
            }
            pane.settingsSection.setOpen(false);
            // The pixels: measured for the console's font on Windows, Segoe UI.
            Font font = new JTable().getFont();
            org.junit.jupiter.api.Assumptions.assumeTrue("Segoe UI".equals(font.getFamily()),
                "measured for Segoe UI, not " + font);
            assertTrue(Math.abs(table24 - Math.round(VeAutotunePane.TYPICAL_TABLE_WIDTH * unit)) <= 20,
                table24 + " against " + VeAutotunePane.TYPICAL_TABLE_WIDTH);
            sized(pane, 1264, 595);
            assertTrue(pane.cockpitWide(), "1280: the column");
            sized(pane, 1350, 643);
            assertTrue(pane.cockpitWide(), "1366: the column");
            assertTrue(table24 + gap + full <= pane.body.getWidth(), "1366: the full column");
        });
    }

    @Test
    void theChecklistNeverCoversTheChoicesTheTableOrTheMessagesAndHideStaysInView() throws Exception {
        SwingUtilities.invokeAndWait(() -> withLargeFont(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig();
            rig.frames(lean(), 1);
            VeAutotunePane pane = rig.pane;
            pane.statusStrip.updateUI();
            assertTrue(pane.introCard.isVisible());
            // The tab on a 1280 x 720 screen at 150 %, and on 1366 x 768 at 100 %.
            for (Dimension size : new Dimension[]{new Dimension(1256, 532), new Dimension(1350, 643)}) {
                sized(pane, size.width, size.height);
                String at = size.width + " x " + size.height;
                Rectangle intro = in(pane, pane.introCard);
                Rectangle table = in(pane, pane.tableView);
                Rectangle messages = in(pane, pane.messageArea);
                assertFalse(intro.intersects(table), at + ": " + intro + " over " + table);
                assertFalse(intro.intersects(messages), at + ": " + intro + " over " + messages);
                assertFalse(intro.intersects(in(pane, pane.cockpit)), at);
                assertTrue(table.height >= pane.tableView.choicesHeight(), at + ": the choices stay in view");
                if (size.width > 1300) {
                    assertTrue(table.height >= pane.tableView.heightFor(VeAutotunePane.ROWS_UNDER_CHECKLIST),
                        at + ": with room for it, a row of the table, too");
                }
                Rectangle hide = in(pane, pane.introCard.hide);
                assertEquals(hide, visible(pane, pane.introCard.hide), at + ": Hide shows whole");
                assertEquals(in(pane, pane.introCard.dontShow), visible(pane, pane.introCard.dontShow), at);
                if (pane.introCard.heightFor(pane.introCard.getWidth()) > pane.introCard.getHeight()) {
                    JScrollPane scroll = pane.introCard.scroll;
                    assertTrue(scroll.getViewport().getView().getHeight() > scroll.getViewport().getHeight(),
                        at + ": what does not fit scrolls inside the card");
                }
            }
        }));
    }

    /**
     * Not connected on a 1280 x 720 screen at 150 %: the strip is as high as its tallest part, the general card or the
     * live numbers side by side, with no room kept for cylinder cards or counts that are not there; the checklist
     * under it shows every item and the ride sentences whole, without scrolling; the table area, empty, keeps its
     * choices and no legend row.
     */
    @Test
    void notConnectedTheStripKeepsNoEmptyRoomAndTheChecklistShowsWhole() throws Exception {
        SwingUtilities.invokeAndWait(() -> withLargeFont(VeCockpitTest::notConnectedTheChecklistShowsWhole));
        VeTestFonts.inTheConsole(() -> withLargeFont(VeCockpitTest::notConnectedTheChecklistShowsWhole));
    }

    private static void notConnectedTheChecklistShowsWhole() {
        VeAutotunePane pane = new VeAutotunePane(new com.rusefi.ui.UIContext(), VeOldLimits.node());
        pane.refresh();
        pane.statusStrip.updateUI();
        pane.cockpit.updateUI();
        assertTrue(pane.introCard.isVisible());
        sized(pane, 1256, 532);
        assertFalse(pane.cockpitWide());
        assertEquals(1, pane.statusStrip.shownRowsForUnitTest(), "one general card");
        VeCockpit cockpit = pane.cockpit;
        int tallest = Math.max(pane.statusStrip.getPreferredSize().height,
            Math.max(cockpit.rpm.getPreferredSize().height, cockpit.load.getPreferredSize().height));
        Insets insets = cockpit.getInsets();
        assertEquals(tallest + insets.top + insets.bottom, cockpit.getHeight(), "as high as its tallest part");
        assertEquals(cockpit.rpm.getY(), cockpit.load.getY(), "the live numbers side by side");
        assertEquals(pane.tableView.choices.getPreferredSize().height, pane.tableView.choicesHeight(),
            "no legend row without tables");
        assertTrue(pane.tableView.getHeight() >= pane.tableView.choicesHeight(), "the choices stay in view");
        JScrollPane scroll = pane.introCard.scroll;
        int missing = pane.introCard.heightFor(pane.introCard.getWidth()) - pane.introCard.getHeight();
        if (missing > 0 && !VeTestFonts.noWiderThanOnWindows(UIManager.getFont("Label.font"))) {
            // A font that needs more than the screen has: the card has all the room but the choices', and scrolls.
            assertEquals(pane.tableView.choicesHeight(), pane.tableView.getHeight(), "short by " + missing
                + " with room left in the table area");
            assertTrue(scroll.getVerticalScrollBar().isVisible(), "what does not fit scrolls inside the card");
        } else {
            assertTrue(missing <= 0, "the checklist is short of " + missing + " pixels");
            assertTrue(scroll.getViewport().getView().getHeight() <= scroll.getViewport().getHeight(),
                "no scrolling");
        }
    }

    @Test
    void theLiveNumbersKeepFiveDigitsOfRpmWhole() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeCockpit cockpit = new VeCockpit(new VeStatusStrip());
            cockpit.showLive(10500, 101.3, "kPa", 1);
            for (boolean wide : new boolean[]{true, false}) {
                cockpit.setWide(wide);
                cockpit.setSize(cockpit.getPreferredSize().width + 400, cockpit.getPreferredSize().height + 200);
                sized(cockpit, cockpit.getWidth(), cockpit.getHeight());
                JLabel value = cockpit.rpm.value;
                assertEquals("10500", value.getText());
                assertTrue(value.getWidth() >= value.getPreferredSize().width, value.getWidth() + " < "
                    + value.getPreferredSize().width);
            }
        });
    }

    @Test
    void theAfrIsTheLargestNumberAndTheCellValueStaysBelowIt() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeCockpit cockpit = new VeCockpit(new VeStatusStrip());
            cockpit.cylinders.setRows(java.util.Arrays.asList("Rear", "Front"));
            for (boolean wide : new boolean[]{true, false}) {
                cockpit.setWide(wide);
                VeStatusStrip.Row row = cockpit.cylinders.rows.get(0);
                float afr = row.measured.getFont().getSize2D();
                assertTrue(afr > cockpit.rpm.value.getFont().getSize2D(), "AFR above RPM");
                assertTrue(afr > row.text.getFont().getSize2D(), "AFR above the sentence");
            }
        });
    }

    @Test
    void theCountsNeverEndOrStartALineWithTheirSeparator() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeCockpit cockpit = new VeCockpit(new VeStatusStrip());
            cockpit.showCounts(new int[]{12, 2, 121}, 249);
            VeMessageArea counts = cockpit.counts;
            FontMetrics metrics = counts.getFontMetrics(counts.getFont());
            int whole = metrics.stringWidth(counts.text());
            for (int width = whole / 4; width <= whole + 10; width += 3) {
                for (String line : counts.wrapped(metrics, width)) {
                    assertFalse(line.startsWith(VeCockpit.SEPARATOR) || line.endsWith(VeCockpit.SEPARATOR),
                        width + ": '" + line + "'");
                    assertFalse(line.matches(".*(Done|Changing|Collecting|No|data|yet)$"), "a count keeps its number: " + line);
                }
            }
            assertEquals(1, counts.wrapped(metrics, whole).size());
        });
    }

    @Test
    void onALowScreenTheCardsGoOverTheTableAndTheTableKeepsRows() throws Exception {
        SwingUtilities.invokeAndWait(() -> withLargeFont(VeCockpitTest::onALowScreen));
    }

    /** The same in a font a sixth wider than the machine's. */
    @Test
    void onALowScreenAWiderFontKeepsTheCardsOverTheTableToo() throws Exception {
        SwingUtilities.invokeAndWait(() -> withLargeFont(() -> {
            Font font = UIManager.getFont("Label.font");
            Object large = UIManager.put("Label.font", new javax.swing.plaf.FontUIResource(
                font.deriveFont(java.awt.geom.AffineTransform.getScaleInstance(1.16, 1))));
            try {
                onALowScreen();
            } finally {
                UIManager.put("Label.font", large);
            }
        }));
    }

    private static void onALowScreen() {
        VeAutotuneLivePaneTest.Rig rig = rig();
        rig.frames(lean(), 1);
        VeAutotunePane pane = rig.pane;
        pane.start.doClick();
        rig.frames(lean(), 2);
        leanAtFullLoad(rig);
        // The tab on a 1280 x 720 screen at 150 %.
        sized(pane, 1256, 532);
        assertTrue(pane.cockpitLow(), "the strip would leave the table only a few rows");
        Rectangle cards = in(pane, pane.statusStrip);
        Rectangle table = in(pane, pane.tableView);
        Rectangle column = in(pane, pane.cockpit);
        assertEquals(pane.body.getWidth(), cards.width, "the cards take the full width");
        assertTrue(cards.y + cards.height <= table.y && cards.y + cards.height <= column.y);
        assertTrue(column.x >= table.x + table.width, "the live numbers and the target beside the table");
        for (VeStatusStrip.Row row : pane.statusStrip.rows) {
            assertEquals(in(pane, row), visible(pane, row), "every card shows whole");
        }
        assertWhole(pane.statusStrip.rows.get(REAR), "the lean warning, whole on one line");
        assertEquals(in(pane, pane.cockpit.rpm), visible(pane, pane.cockpit.rpm));
        assertEquals(in(pane, pane.cockpit.counts), visible(pane, pane.cockpit.counts));
        assertTrue(table.height >= pane.tableView.heightFor(2), "the table keeps rows: " + table.height
            + " < " + pane.tableView.heightFor(2));
        // A tall pane goes back to the strip, the cards back into the cockpit.
        sized(pane, 1256, 1200);
        assertFalse(pane.cockpitLow());
        assertSame(pane.cockpit, pane.statusStrip.getParent());
        assertFalse(pane.statusStrip.isInline());
    }

    private static final int BIG_COLS = 24;
    private static final int BIG_ROWS = 16;
    private static final int BIG_CELLS = BIG_COLS * BIG_ROWS;
    private static final int BIG_LOAD = 4 + 2 * BIG_COLS;
    private static final int BIG_REAR = BIG_LOAD + 2 * BIG_ROWS;
    private static final int BIG_FRONT = BIG_REAR + 2 * BIG_CELLS;
    private static final int BIG_TARGET = BIG_FRONT + 2 * BIG_CELLS;

    /** Two VE tables of 24 RPM columns by 16 load rows, as large as a usual tune's: what the layout is measured with. */
    private static IniFileModel bigIni() {
        String filter = "filter = minRPMFilter, \"Minimum RPM\", RPMValue, <, 500, , true\n";
        String text = "[MegaTune]\nsignature = \"rusEFI test big tables\"\n[Constants]\nendianness = little\nnPages = 1\n"
            + "pageSize = " + (BIG_TARGET + BIG_CELLS) + "\npageReadCommand = \"R%2i%2o%2c\"\npage = 1\n"
            + "useLambdaOnInterface = bits, U32, 0, [0:0], \"AFR\", \"Lambda\"\n"
            + "veRpmBins = array, U16, 4, [24], \"RPM\", 1, 0, 0, 18000, 0\n"
            + "veLoadBins = array, U16, " + BIG_LOAD + ", [16], \"kPa\", 1, 0, 0, 650, 0\n"
            + "veTable = array, U16, " + BIG_REAR + ", [24x16], \"%\", 0.1, 0, 0, 999, 1\n"
            + "ve2Table = array, U16, " + BIG_FRONT + ", [24x16], \"%\", 0.1, 0, 0, 999, 1\n"
            + "lambdaTable = array, U08, " + BIG_TARGET + ", [24x16], \"afr\", 0.1, 0, 0, 25, 1\n"
            + "[OutputChannels]\nochBlockSize = 24\nRPMValue = scalar, U16, 0, \"RPM\", 1, 0\n"
            + "Gego = scalar, U16, 10, \"%\", 0.01, 0\nafrGasolineScale = scalar, U16, 12, \"AFR\", 0.001, 0\n"
            + "veTableYAxis = scalar, U16, 14, \"kPa\", 0.01, 0\n"
            + "[TableEditor]\ntable = veTableTbl, veTableMap, \"Rear VE Table\", 1\n"
            + "xBins = veRpmBins, RPMValue\nyBins = veLoadBins, veTableYAxis\nzBins = veTable\n"
            + "table = ve2TableTbl, ve2TableMap, \"Front VE Table\", 1\n"
            + "xBins = veRpmBins, RPMValue\nyBins = veLoadBins, veTableYAxis\nzBins = ve2Table\n"
            + "table = target, targetMap, \"Target\", 1\n"
            + "xBins = veRpmBins, RPMValue\nyBins = veLoadBins, veTableYAxis\nzBins = lambdaTable\n"
            + "[VeAnalyze]\nveAnalyzeMap = veTableTbl, target, afrGasolineScale, Gego, { 1 }\n" + filter
            + "veAnalyzeMap = ve2TableTbl, target, afrGasolineScale, Gego, { 1 }\n" + filter;
        try {
            RawIniFile raw = IniFileReaderUtil.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
            return IniFileReaderUtil.readIniFile(raw, "", new IniFileMetaInfoImpl(raw));
        } catch (IniParsingException e) {
            throw new AssertionError(e);
        }
    }

    private static ConfigurationImage bigImage() {
        ByteBuffer buffer = ByteBuffer.allocate(BIG_TARGET + BIG_CELLS).order(ByteOrder.LITTLE_ENDIAN);
        for (int col = 0; col < BIG_COLS; col++) {
            buffer.putShort(4 + 2 * col, (short) (800 + 250 * col));
        }
        for (int row = 0; row < BIG_ROWS; row++) {
            buffer.putShort(BIG_LOAD + 2 * row, (short) (25 + 5 * row));
        }
        for (int i = 0; i < BIG_CELLS; i++) {
            buffer.putShort(BIG_REAR + 2 * i, (short) (700 + i % 300));
            buffer.putShort(BIG_FRONT + 2 * i, (short) (700 + i % 300));
            buffer.put(BIG_TARGET + i, (byte) 140);
        }
        return new ConfigurationImage(buffer.array(), ByteOrder.LITTLE_ENDIAN);
    }

    /** A pane with the 24 x 16 tables, or with the test's small ones and data; Both chosen, the checklist hidden. */
    private static VeAutotunePane layoutPane(boolean big) {
        VeAutotuneLivePaneTest.Rig rig;
        if (big) {
            rig = new VeAutotuneLivePaneTest.Rig(bigIni(), bigImage(), null, new Node());
        } else {
            rig = rig();
            rig.frames(lean(), 1);
        }
        VeAutotunePane pane = rig.pane;
        assertEquals(2, pane.tableView.tableCount());
        VeCellGrid grid = pane.tableView.grids.get(0);
        assertEquals(big ? BIG_COLS : 5, grid.table.getColumnCount() - 1);
        if (!big) {
            pane.tableView.extraColumnsForUnitTest = 24 - (grid.table.getColumnCount() - 1);
        }
        pane.introCard.setVisible(false);
        return pane;
    }

    /** What the pane shows: both tables or one cylinder, and where the cockpit is. */
    private static String arrangement(VeAutotunePane pane, int width, int height) {
        sized(pane, width, height);
        int shown = pane.tableView.shown();
        return (shown < 0 ? "both" : "one " + shown) + " " + (pane.cockpitWide() ? "column" : pane.cockpitLow() ? "low"
            : "strip");
    }

    /**
     * What every window of the tests shows, taken from the layout without the view button "To do": the button and the
     * fourth count take Both, a cylinder or an arrangement from no window. Per size: 24 x 16 tables, the same with
     * the large font, the small tables, the same with the large font. The last is the lowest pane this wide that shows
     * both 24 x 16 tables at the normal font.
     */
    private static final String[][] ARRANGEMENTS = {
        {"1580x760", "one 0 column", "one 0 strip", "both column", "both strip"},
        {"1904x955", "one 0 column", "one 0 column", "both column", "both column"},
        {"1350x643", "one 0 column", "one 0 strip", "both column", "both strip"},
        {"1264x595", "one 0 column", "one 0 strip", "both column", "both strip"},
        {"1256x532", "one 0 column", "one 0 low", "both column", "both low"},
        {"1000x600", "one 0 strip", "one 0 strip", "both strip", "both strip"},
        {"700x760", "one 0 strip", "one 0 strip", "both strip", "both strip"},
        {"1256x1200", "both column", "one 0 strip", "both column", "both strip"},
        {"2000x480", "one 0 column", "one 0 column", "both column", "both column"},
        {"1500x900", "one 0 column", "one 0 strip", "both column", "both strip"},
        {"1900x1000", "both column", "one 0 column", "both column", "both column"},
        {"1576x712", "one 0 column", "one 0 strip", "both column", "both strip"},
        {"1580x700", "one 0 column", "one 0 strip", "both column", "both strip"},
        {"1000x700", "one 0 strip", "one 0 strip", "both strip", "both strip"},
        {"2560x1300", "both column", "both column", "both column", "both column"},
        {"1256x1446", "both column", "both strip", "both column", "both strip"},
        {"1100x1085", "both strip", "one 0 strip", "both strip", "both strip"}
    };

    @Test
    void theToDoButtonTakesBothFromNoWindow() throws Exception {
        VeCellGridLookTest.withTheme(false, () -> {
            // The theme's own fonts: a test that puts a font back leaves it over every later theme of this JVM.
            for (String font : new String[]{"Label.font", "Table.font", "TableHeader.font"}) {
                UIManager.put(font, null);
            }
            VeAutotunePane[] panes = new VeAutotunePane[4];
            panes[0] = layoutPane(true);
            panes[2] = layoutPane(false);
            withLargeFont(() -> {
                panes[1] = layoutPane(true);
                panes[3] = layoutPane(false);
            });
            // Every arrangement was measured for the console's font on Windows, Segoe UI.
            Font console = new JTable().getFont();
            org.junit.jupiter.api.Assumptions.assumeTrue("Segoe UI".equals(console.getFamily()),
                "measured for Segoe UI, not " + console);
            StringBuilder wrong = new StringBuilder();
            for (String[] line : ARRANGEMENTS) {
                int width = Integer.parseInt(line[0].split("x")[0]);
                int height = Integer.parseInt(line[0].split("x")[1]);
                String[] now = new String[4];
                now[0] = arrangement(panes[0], width, height);
                now[2] = arrangement(panes[2], width, height);
                withLargeFont(() -> {
                    now[1] = arrangement(panes[1], width, height);
                    now[3] = arrangement(panes[3], width, height);
                });
                for (int i = 0; i < 4; i++) {
                    if (!now[i].equals(line[i + 1])) {
                        wrong.append(line[0]).append(" pane ").append(i).append(": ").append(now[i]).append(" not ")
                            .append(line[i + 1]).append("\n");
                    }
                }
            }
            assertEquals("", wrong.toString());
        });
    }

    @Test
    void theCountsTooltipNamesNoDataYet() {
        assertTrue(VeCockpit.COUNTS_TIP.endsWith("just changed and being measured again). No data yet: cells with no "
            + "steady reading that riding can still fill."), VeCockpit.COUNTS_TIP);
    }

    /** [tag:ve_fixed_status_height] The counts never move the table, and their text is whole. */
    @Test
    void theCountsLineKeepsItsHeightWhateverItCounts() throws Exception {
        VeCellGridLookTest.withTheme(false, () -> {
            Runnable check = () -> {
                VeAutotunePane pane = layoutPane(true);
                for (int[] size : new int[][]{{1580, 760}, {1264, 595}, {1000, 600}}) {
                    String where = size[0] + "x" + size[1];
                    java.awt.Rectangle[][] bounds = new java.awt.Rectangle[2][];
                    for (int i = 0; i < 2; i++) {
                        int n = i == 0 ? 0 : 384;
                        pane.cockpit.showCounts(new int[]{n, n, n}, n);
                        sized(pane, size[0], size[1]);
                        VeMessageArea counts = pane.cockpit.counts;
                        FontMetrics metrics = counts.getFontMetrics(counts.getFont());
                        int inside = counts.getWidth() - counts.getInsets().left - counts.getInsets().right;
                        int lines = counts.wrapped(metrics, inside).size();
                        assertTrue(lines * metrics.getHeight() <= counts.getHeight(), where + ": whole, " + lines);
                        for (String line : counts.wrapped(metrics, inside)) {
                            assertTrue(metrics.stringWidth(line) <= inside, where + ": '" + line + "'");
                        }
                        // The number of lines is measured for the console's font on Windows, Segoe UI.
                        if (i == 1 && !pane.cockpitWide() && !pane.cockpitLow()
                            && "Segoe UI".equals(counts.getFont().getFamily())) {
                            assertEquals(2, lines, where + ": two lines in the strip");
                        }
                        bounds[i] = new java.awt.Rectangle[]{counts.getBounds(), pane.tableView.getBounds()};
                    }
                    assertEquals(bounds[0][0], bounds[1][0], where + ": the counts");
                    assertEquals(bounds[0][1], bounds[1][1], where + ": the table");
                }
            };
            check.run();
            withLargeFont(check);
        });
    }
}
