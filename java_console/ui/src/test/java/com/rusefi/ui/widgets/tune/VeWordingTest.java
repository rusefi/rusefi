package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.FontMetrics;
import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * What the screen says, for an operator a metre from the screen: one word and one number for one thing, results that
 * go with their moment, no line that breaks inside a number and its unit. Wording and display only: the write digest
 * proves that nothing here changes what live tuning writes.
 */
class VeWordingTest {
    private static final boolean METRIC = true;

    /**
     * The writes of one scripted session (lean, on target, rich, lean at high load, the engine stopped, Stop, Reset
     * data, Restore), every VE write with its time and both tables, as the earlier write digests are taken. Recorded on the
     * tree before the wording changes: they change no write. The lean high-load cell takes its whole need in one write
     * at 43.1 s, as its 0.1 s readings count the time they cover ([tag:ve_high_load_real_time]).
     */
    static final int WRITES = 8;
    static final int DIGEST = 1963943099;

    @Test
    void theWordingChangesNoWrite() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            List<String> writes = drive(ini);
            String digest = writes.size() + " " + String.join(";", writes).hashCode();
            assertEquals(WRITES + " " + DIGEST, digest);
        });
    }

    /** Every VE write the ECU takes in the scripted session, as text. */
    static List<String> drive(IniFileModel ini) {
        return drive(ini, new Node());
    }

    /** The same, with these settings (the OLD six limits unless they hold others). */
    static List<String> drive(IniFileModel ini, Node settings) {
        VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC), null,
            settings);
        rig.pane.resetConfirm = (parent, text) -> true;
        List<String> writes = new ArrayList<>();
        int[] edits = {rig.ecu.edits};
        Runnable seen = () -> {
            if (rig.ecu.edits != edits[0]) {
                edits[0] = rig.ecu.edits;
                VeAutotune rear = new VeAutotune(ini, rig.ecu.working, ini.getVeAnalyzeMaps().get(0));
                VeAutotune front = new VeAutotune(ini, rig.ecu.working, ini.getVeAnalyzeMaps().get(1));
                writes.add(Math.round(rig.time * 1000) + ":" + java.util.Arrays.deepToString(rear.ve.values) + "/"
                    + java.util.Arrays.deepToString(front.ve.values));
            }
        };
        rig.frames(frame(METRIC, 2000, 50, 1.08, 1.08), 1);
        rig.pane.start.doClick();
        assertTrue(rig.pane.liveActive());
        {
            for (int step = 0; step < 120; step++) {
                Map<String, Double> frame;
                if (step < 30) {
                    frame = frame(METRIC, 2000, 50, 1.08, 1.08);
                } else if (step < 50) {
                    frame = frame(METRIC, 2000, 50, 1.0, 1.0);
                } else if (step < 80) {
                    frame = VeAutotuneLivePaneTest.leanAt(rig, 3000, 70, 2, 2, 0.95);
                } else if (step < 110) {
                    frame = VeAutotuneLivePaneTest.leanAt(rig, 4000, 90, 3, 3, 1.3);
                } else {
                    frame = frame(METRIC, 0, 100, 1.0, 1.0);
                }
                rig.frames(frame, 0.5);
                seen.run();
            }
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            rig.frames(frame(METRIC, 0, 100, 1.0, 1.0), 1);
            seen.run();
        }
        rig.pane.reset.doClick();
        rig.stopped();
        rig.pane.restore.doClick();
        rig.frames(frame(METRIC, 0, 100, 1.0, 1.0), 2);
        seen.run();
        return writes;
    }

    /** A data line without its clock time, for tests that check what it says rather than when. */
    static String unstamped(String text) {
        return text.replaceFirst("^Collected data cleared at \\d\\d:\\d\\d: ", "Collected data cleared: ");
    }

    private static Map<String, Double> lean() {
        return frame(METRIC, 2000, 50, 1.08, 1.08);
    }

    private static VeAutotuneLivePaneTest.Rig rig(IniFileModel ini) {
        VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC), null);
        rig.pane.resetConfirm = (parent, text) -> true;
        return rig;
    }

    /** Cells of both tables whose VE in the ECU differs from the image at Start. */
    private static int changedCells(IniFileModel ini, VeAutotuneLivePaneTest.Rig rig) {
        int changed = 0;
        for (int t = 0; t < 2; t++) {
            VeAutotune before = new VeAutotune(ini, VeAutotuneTestModel.image(METRIC), ini.getVeAnalyzeMaps().get(t));
            VeAutotune now = new VeAutotune(ini, rig.ecu.working, ini.getVeAnalyzeMaps().get(t));
            for (int row = 0; row < now.ve.y.length; row++) {
                for (int col = 0; col < now.ve.x.length; col++) {
                    if (Math.abs(now.ve.values[row][col] - before.ve.values[row][col]) > 1e-9) {
                        changed++;
                    }
                }
            }
        }
        return changed;
    }

    /** W1: a result line goes when the operator starts another action. */
    @Test
    void aResultLineGoesAtTheNextAction() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            rig.frames(lean(), 1);
            rig.context.tuneWriteSettings.setManual(true);
            rig.pane.start.doClick();
            String refusal = "Live tuning needs automatic writes.";
            assertTrue(rig.pane.liveState.getText().startsWith(refusal), rig.pane.liveState.getText());
            rig.pane.reset.doClick();
            assertFalse(rig.pane.liveState.getText().contains(refusal), "Reset data starts another action: "
                + rig.pane.liveState.getText());
        });
        // words-1: Apply's line goes when live tuning starts, and does not come back during the session.
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            rig.pane.chooser = (parent, initial, planFor) -> initial;
            Map<String, Double> frame = frame(METRIC, 2000, 50, 1.1, 1.1);
            VeAutotuneTestModel.collect(rig.pane, frame, VeAutotuneTestModel.FULL_FRAMES);
            rig.pane.collect.setSelected(false);
            for (int i = 0; i < 10; i++) {
                rig.pane.showFrame(frame);
            }
            rig.pane.apply.doClick();
            rig.pane.tickApply(1);
            rig.pane.refresh();
            assertTrue(rig.pane.applyState.getText().startsWith("Applied "), rig.pane.applyState.getText());
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            assertEquals("", rig.pane.applyState.getText(), "Start is the next action");
            rig.frames(lean(), 3);
            assertEquals("", rig.pane.applyState.getText(), "3 s into the session");
        });
    }

    /** W3: the live line counts the cells whose VE differs from Start, both tables together. */
    @Test
    void theLiveLineCountsTheCellsThatDifferFromStart() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            // Writes, then re-writes of the same cell, then another cell.
            rig.frames(lean(), 12);
            rig.frames(frame(METRIC, 2000, 50, 1.0, 1.0), 4);
            rig.frames(VeAutotuneLivePaneTest.leanAt(rig, 3000, 70, 2, 2, 1.08), 12);
            rig.stopped();
            String text = rig.pane.liveState.getText();
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("Live tuning: (\\d+) cells? changed\\.").matcher(text);
            assertTrue(m.find(), text);
            int changed = Integer.parseInt(m.group(1));
            assertEquals(changedCells(ini, rig), changed, text);
            assertTrue(changed >= 2, "both tables: " + text);
        });
    }

    /** W4: after Stop the session's result comes first, the cells' state second, in the box's words. */
    @Test
    void afterStopTheResultComesFirstAndTheCellsStateSecond() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 12);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveState.getText().startsWith("Stopped. This session: Rear: "),
                rig.pane.liveState.getText());
            String now = rig.pane.sessionLine.getText();
            assertTrue(now.startsWith("Now: Rear: "), now);
            // words-4: "done", as the box ("Done - move on") and the legend say it.
            assertTrue(now.contains(" done, ") && now.contains(" checking, ")
                && now.contains(" collecting"), now);
            // Together below the table, the result first.
            String area = rig.pane.sessionArea.text();
            assertTrue(area.startsWith("Stopped. This session: "), area);
            assertTrue(area.indexOf("Now: ") > area.indexOf("This session: "), area);
        });
    }

    /** W5: no line breaks between a number and its unit, or inside "after Stop". */
    @Test
    void noLineBreaksInsideANumberAndItsUnit() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JLabel note = new JLabel("Accel enrichment is off until about 20 s after Stop: open the throttle gently. "
                + "The tune adds 4 % fuel at 75 kPa and 3000 rpm.");
            VeMessageArea area = new VeMessageArea(1, note);
            FontMetrics metrics = area.getFontMetrics(area.getFont());
            for (int width = 40; width < 900; width++) {
                List<String> lines = area.wrapped(metrics, width);
                for (int i = 1; i < lines.size(); i++) {
                    String line = lines.get(i);
                    String before = lines.get(i - 1);
                    assertFalse(line.matches("^(s|%|kPa|rpm)\\b.*"), width + ": " + lines);
                    assertFalse(line.startsWith("Stop") && before.endsWith("after"), width + ": " + lines);
                }
            }
        });
    }

    /** W6: with the engine stopped the cards say so at once, never "learning" or "conditions keep changing". */
    @Test
    void aStoppedEngineIsSaidAtOnce() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 4);
            // words-5: "engine stopped" only at 0 rpm; cranking or an idle that dips is below the tool's lowest RPM.
            for (double rpm : new double[]{0, 250, 300, 580}) {
                rig.frames(frame(METRIC, 2000, 50, 1.0, 1.0), 2);
                rig.frames(frame(METRIC, rpm, 100, 1.0, 1.0), 0.1);
                String says = rpm == 0 ? "engine stopped" : "RPM below 600";
                for (int t = 0; t < 2; t++) {
                    assertEquals("waiting: " + says, rig.pane.cylinderLine(t).text, rpm + " rpm");
                }
                rig.pane.showStatus();
                List<VeCellTarget.Target> targets = rig.pane.cockpit.target.targets();
                assertFalse(targets.isEmpty());
                for (VeCellTarget.Target target : targets) {
                    assertEquals(rpm == 0 ? "Engine stopped" : "RPM below 600", target.aim.stateText(), rpm + " rpm");
                    assertFalse(target.aim.hasPoint(), "no cell and no distances");
                    assertEquals("", target.detail);
                }
            }
        });
    }

    /** W7: the load read-out always shows one decimal. */
    @Test
    void theLoadShowsOneDecimal() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            rig.frames(frame(METRIC, 2000, 49, 1.0, 1.0), 0.5);
            assertEquals("49.0", rig.pane.cockpit.load.value.getText());
            rig.frames(frame(METRIC, 2000, 103.04, 1.0, 1.0), 0.5);
            assertEquals("103.0", rig.pane.cockpit.load.value.getText());
        });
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

    /** W8: the table grid stays where it is through Start and Stop. */
    @Test
    void theTableStaysInPlaceThroughStartAndStop() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            for (int[] size : new int[][]{{1256, 532}, {1576, 712}}) {
                VeAutotuneLivePaneTest.Rig rig = rig(ini);
                rig.frames(lean(), 1);
                sized(rig.pane, size[0], size[1]);
                rig.pane.start.doClick();
                rig.frames(lean(), 12);
                sized(rig.pane, size[0], size[1]);
                Point running = SwingUtilities.convertPoint(rig.pane.tableView, 0, 0, rig.pane);
                int height = rig.pane.tableView.getHeight();
                String runningAreas = "session area " + rig.pane.sessionArea.getHeight() + " at "
                    + rig.pane.sessionArea.getWidth() + ", messages " + rig.pane.messageArea.getHeight() + " at "
                    + rig.pane.messageArea.getWidth() + " [" + rig.pane.messageArea.text() + "]";
                rig.pane.start.doClick();
                rig.frames(lean(), 1);
                sized(rig.pane, size[0], size[1]);
                Point stopped = SwingUtilities.convertPoint(rig.pane.tableView, 0, 0, rig.pane);
                String why = size[0] + " x " + size[1] + ": session area " + rig.pane.sessionArea.getHeight() + " at "
                    + rig.pane.sessionArea.getWidth() + ", messages " + rig.pane.messageArea.getHeight() + " at "
                    + rig.pane.messageArea.getWidth() + "; running: " + runningAreas;
                assertEquals(running, stopped, why);
                assertEquals(height, rig.pane.tableView.getHeight(), why);
            }
        });
    }

    /** W10: the Rear and Front buttons carry this session's changed count. */
    @Test
    void theCylinderButtonsCarryTheChangedCount() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            rig.frames(lean(), 1);
            assertEquals("Rear", rig.pane.tableView.cylinders[0].getText());
            rig.pane.start.doClick();
            rig.frames(lean(), 12);
            rig.stopped();
            assertEquals("Rear \u00b7 1", rig.pane.tableView.cylinders[0].getText());
            assertEquals("Front \u00b7 1", rig.pane.tableView.cylinders[1].getText());
            assertTrue(rig.pane.tableView.cylinders[0].getToolTipText().contains("changed in this session"));
        });
    }

    /** W18: an edge cell's table text fits: whole per cent. */
    @Test
    void anEdgeCellsTableTextFits() {
        assertEquals("<-30", VeTableCells.cellErrorText(-30, -1));
        assertEquals(">+45", VeTableCells.cellErrorText(45, 1));
        assertEquals("+3.1", VeTableCells.cellErrorText(3.1, 0));
        // look-9: a value that rounds to zero prints "0.0", never "-0.0".
        assertEquals("0.0", VeTableCells.cellErrorText(-0.04, 0));
        assertEquals("0.0", VeTableCells.cellErrorText(0.04, 0));
        assertEquals("0.0", VeTableCells.cellErrorText(-0.0, 0));
        assertEquals("-0.1", VeTableCells.cellErrorText(-0.05, 0));
        assertEquals("0.0 %", VeTableCells.errorText(-0.01, Double.NaN));
    }

    /** W21: the card says what the cell needs, as the tooltip does. */
    @Test
    void theFarOffCardSaysWhatTheCellNeeds() {
        assertTrue(VeAutotunePane.learningLine(true, -1).detail.startsWith("This cell needs more than 30 % less fuel"),
            VeAutotunePane.learningLine(true, -1).detail);
        assertTrue(VeAutotunePane.learningLine(true, 1).detail.startsWith("This cell needs more than 45 % more fuel"),
            VeAutotunePane.learningLine(true, 1).detail);
    }

    /** W14/W17: at the session limit, nothing more this session: status and line say so, and what to do. */
    @Test
    void aCellAtItsSessionLimitSaysWhatToDo() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            Map<String, Double> veryLean = frame(METRIC, 2000, 50, 1.3, 1.0);
            rig.frames(veryLean, 1);
            rig.pane.start.doClick();
            rig.frames(veryLean, 40);
            rig.stopped();
            VeTableCells.Source source = rig.pane.tableView.cells().source();
            VeCellProposal cell = source.proposal(0, 1, 1);
            assertEquals(VeCellProposal.Status.SESSION_LIMIT, cell.status);
            assertEquals(cell.oldVe, cell.newVe, 1e-9, "the last step landed");
            assertEquals("Session limit - move on", VeCockpit.cellStatus(source, 0, 1, 1).text);
            // look-2 / words-6: short enough for the box, and true while live tuning runs (the button reads Stop).
            assertTrue(rig.pane.liveActive());
            String line = VeCockpit.detail(source, 0, 1, 1, VeTableCells.View.VE);
            assertTrue(line.matches("Session limit, still [0-9.]+ % lean - Stop, then Start"), line);
            String sentence = rig.pane.tableView.cells().sentence(0, 1, 1);
            assertTrue(sentence.matches("At this session's limit, still reads [0-9.]+ % lean - Stop, then press Start "
                + "again to go further\\. First check what else reads lean: spark \\(plugs, coils\\), an exhaust leak, "
                + "injectors at full duty, low fuel pressure, or the wideband itself\\. Live tuning moves a cell's fuel "
                + "at most .* per session.*"), sentence);
            assertFalse(sentence.matches(".*\\([^)]*\\(.*"), "no nested brackets: " + sentence);
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive(), "stopped");
            // After Stop the cell shows what a new Start would do; nothing tells the operator to press Stop.
            line = VeCockpit.detail(source, 0, 1, 1, VeTableCells.View.VE);
            assertFalse(line.contains("Stop"), line);
            assertFalse(rig.pane.tableView.cells().sentence(0, 1, 1).contains("Stop, then"));
        });
    }

    /**
     * [tag:ve_session_limit_step] On an edge of what a reading measures: a lean cell's sentence names what else reads
     * lean, a rich cell's keeps the general advice; status and box line are as before.
     */
    @Test
    void aCellAtItsSessionLimitOnAnEdgeGetsTheAdviceOfItsSide() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            for (double lambda : new double[]{1.8, 0.55}) {
                VeAutotuneLivePaneTest.Rig rig = rig(ini);
                Map<String, Double> off = frame(METRIC, 2000, 50, lambda, 1.0);
                rig.frames(off, 1);
                rig.pane.start.doClick();
                rig.frames(off, 60);
                VeTableCells.Source source = rig.pane.tableView.cells().source();
                VeCellProposal cell = source.proposal(0, 1, 1);
                assertEquals(VeCellProposal.Status.SESSION_LIMIT, cell.status, "λ " + lambda);
                assertFalse(VeCockpit.lastStep(cell), "λ " + lambda);
                assertEquals("Session limit - move on", VeCockpit.cellStatus(source, 0, 1, 1).text);
                boolean lean = lambda > 1;
                String side = lean ? "more than 45 % lean" : "more than 30 % rich";
                assertEquals("Session limit, " + side + " - Stop, then Start",
                    VeCockpit.detail(source, 0, 1, 1, VeTableCells.View.VE));
                String sentence = rig.pane.tableView.cells().sentence(0, 1, 1);
                String advice = lean ? "First check what else reads lean: spark (plugs, coils), an exhaust leak, "
                    + "injectors at full duty, low fuel pressure, or the wideband itself."
                    : "Check the engine and the wideband reading first.";
                assertTrue(sentence.startsWith("At this session's limit, still reads " + side + " - Stop, then press "
                    + "Start again to go further. " + advice + " Live tuning moves a cell's fuel at most "), sentence);
                if (!lean) {
                    assertFalse(sentence.contains("spark"), sentence);
                    assertFalse(sentence.contains("exhaust leak"), sentence);
                }
                rig.pane.start.doClick();
            }
        });
    }

    private static VeCellAim aim() {
        return VeCellAim.of(VeCellAim.Axis.rpm(new Double[]{1000.0, 1500.0, 2000.0, 2500.0}, 4),
            VeCellAim.Axis.load(new Double[]{30.0, 40.0, 50.0}, 3, "kPa", 1), 1650, 37);
    }

    /** What the cell box draws of this line at this width, with its own fonts. */
    private static List<String> drawn(String line, int width) {
        VeCellTarget box = new VeCellTarget();
        box.setSize(width, 226);
        box.show(new VeCellTarget.Target("", aim(), "+1.0", null, VeCockpit.SESSION_LIMIT_STATUS,
            VeStatus.Level.ACTION, line));
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(width, 226,
            java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D g = image.createGraphics();
        try {
            box.paint(g);
        } finally {
            g.dispose();
        }
        return box.detailTextsForUnitTest();
    }

    /**
     * look-2, words-6, screen-1: the cell box is 316 px wide at 1366x768 and 1920x1080, 277 px at 1280x720; its line
     * cuts no sentence: the session-limit lines live and after Stop, at a reading's edge too (λ 1.8 and 0.55), and a
     * touched cell's sentence. Measured in the default look and in the console's own light and dark look, which is put
     * back afterwards.
     */
    @Test
    void theCellBoxCutsNoSentence() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        List<String> lines = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            // The lines the pane gives a cell at its session limit, live and after Stop.
            for (double lambda : new double[]{1.3, 1.8, 0.55}) {
                VeAutotuneLivePaneTest.Rig rig = rig(ini);
                Map<String, Double> off = frame(METRIC, 2000, 50, lambda, 1.0);
                rig.frames(off, 1);
                rig.pane.start.doClick();
                rig.frames(off, lambda == 1.3 ? 40 : 60);
                VeTableCells.Source source = rig.pane.tableView.cells().source();
                assertEquals(VeCellProposal.Status.SESSION_LIMIT, source.proposal(0, 1, 1).status, "λ " + lambda);
                String live = VeCockpit.detail(source, 0, 1, 1, VeTableCells.View.VE);
                if (lambda != 1.3) {
                    assertTrue(live.contains(lambda > 1 ? "more than 45 % lean" : "more than 30 % rich"), live);
                }
                lines.add(live);
                rig.pane.start.doClick();
                lines.add(VeCockpit.detail(source, 0, 1, 1, VeTableCells.View.VE));
            }
        });
        lines.add("Session limit, still 13.7 % lean - Stop, then Start");
        lines.add("Session limit, still 13.7 % lean - Start again");
        lines.add("Session limit, more than 45 % lean - Stop, then Start");
        lines.add("Session limit, more than 30 % rich - Start again");
        lines.add("The tool changed this cell on 22 Dec 08:32");
        // [tag:ve_lug_filter] A cell that gets no reading at the filter's setting.
        lines.add(VeLugFilterPaneTest.CELL_LINE);
        // The widest it shows: a cell gets no reading only while the filter's load is below 75 kPa.
        lines.add(VeLimits.DEFAULTS.withLugFilter(true, 2999.99, 74.99).lugCellLine());
        System.out.println("box lines: " + lines);
        SwingUtilities.invokeAndWait(() -> fitsTheBox(lines, "default look"));
        for (boolean dark : new boolean[]{false, true}) {
            withTheme(dark, () -> fitsTheBox(lines, dark ? "dark" : "light"));
        }
    }

    /** Every line is drawn whole in the cell box at 316 and 277 px. */
    private static void fitsTheBox(List<String> lines, String look) {
        for (String line : lines) {
            for (int width : new int[]{316, 277}) {
                assertEquals(java.util.Collections.singletonList(line), drawn(line, width), width + " px, " + look);
            }
        }
    }

    /** Runs {@code check} on the event thread in the console's own look, light or dark, and puts the look back. */
    private static void withTheme(boolean dark, Runnable check) throws Exception {
        javax.swing.LookAndFeel previous = javax.swing.UIManager.getLookAndFeel();
        boolean previousFrameDecorated = javax.swing.JFrame.isDefaultLookAndFeelDecorated();
        boolean previousDialogDecorated = javax.swing.JDialog.isDefaultLookAndFeelDecorated();
        try {
            SwingUtilities.invokeAndWait(() -> {
                com.rusefi.ui.basic.UiHelper.configureLaf(dark);
                check.run();
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                com.rusefi.ui.basic.UiHelper.unregisterThemeForUnitTest();
                javax.swing.JFrame.setDefaultLookAndFeelDecorated(previousFrameDecorated);
                javax.swing.JDialog.setDefaultLookAndFeelDecorated(previousDialogDecorated);
                try {
                    javax.swing.UIManager.setLookAndFeel(previous);
                } catch (javax.swing.UnsupportedLookAndFeelException e) {
                    throw new AssertionError(e);
                }
            });
        }
    }

    /**
     * look-3: a card that reads a mixture far off is not the working colour: the action level, its words as before;
     * the plain learning line stays working.
     */
    @Test
    void aFarOffCardTakesTheActionLevel() {
        for (int edge : new int[]{-1, 1}) {
            assertEquals(VeStatus.Level.ACTION, VeAutotunePane.learningLine(true, edge).level, "edge " + edge);
            assertEquals(VeStatus.Level.ACTION, VeAutotunePane.learningLine(false, edge).level, "preview, edge " + edge);
        }
        assertEquals("learning: mixture far off, corrected in steps", VeAutotunePane.learningLine(true, -1).text);
        assertEquals("learning (preview, nothing is written): mixture far off",
            VeAutotunePane.learningLine(false, 1).text);
        assertEquals(VeStatus.Level.WORKING, VeAutotunePane.learningLine(true, 0).level);
        assertEquals("learning", VeAutotunePane.learningLine(true, 0).text);
    }

    /** words-6: where both pairs of limits are equal the texts name them once. */
    @Test
    void equalLimitsAreNamedOnce() {
        assertEquals("+50 % / -50 % per update", VeLimits.DEFAULTS.stepText());
        assertEquals("+50 % / -50 % per session", VeLimits.DEFAULTS.sessionText());
        assertEquals("+15 % / -15 % per session (+30 % / -6 % at high load)", VeOldLimits.LIMITS.sessionText());
    }

    /** W19/W20: after Stop nothing says "Changing" or "next update". */
    @Test
    void afterStopNothingSaysItChanges() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            // Very lean: after Stop the rear cell still wants a change, but nothing is sent after Stop.
            Map<String, Double> veryLean = frame(METRIC, 2000, 50, 1.3, 1.0);
            rig.frames(veryLean, 1);
            rig.pane.start.doClick();
            rig.frames(veryLean, 20);
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            VeTableCells cells = rig.pane.tableView.cells();
            int coming = 0;
            for (int t = 0; t < 2; t++) {
                for (int row = 0; row < cells.tables[t].rows; row++) {
                    for (int col = 0; col < cells.tables[t].cols; col++) {
                        if (VeCockpit.changes(cells.source().proposal(t, row, col))) {
                            coming++;
                        }
                    }
                }
            }
            assertTrue(coming > 0, "a cell that a new Start would change");
            for (int t = 0; t < 2; t++) {
                for (int row = 0; row < cells.tables[t].rows; row++) {
                    for (int col = 0; col < cells.tables[t].cols; col++) {
                        String status = VeCockpit.cellStatus(cells.source(), t, row, col).text;
                        assertFalse(status.startsWith("Changing"), row + "," + col + ": " + status);
                        assertFalse(cells.numbers(t, row, col).contains("next update"), cells.numbers(t, row, col));
                        assertFalse(cells.sentence(t, row, col).contains("next update"), cells.sentence(t, row, col));
                    }
                }
            }
        });
    }

    /** W3: the key-off sentence counts against the burned tune and says so. */
    @Test
    void theKeyOffSentenceSaysWhatItCounts() {
        assertEquals("Switching the ignition off before Burn puts the burned VE back in 3 cells (this and earlier "
            + "sessions), up to 9.1 % less fuel where fuel was added.",
            VeAutotunePane.keyCycle(3, 0.1, false, false));
    }

    /**
     * W22: Stop with a write in flight: the result and the key-off sentence give one count, true to what the ECU
     * holds, before and after the write lands.
     */
    @Test
    void stopWithAWriteInFlightGivesOneCount() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.ecu.upload = false;
            int edits = rig.ecu.edits;
            for (int i = 0; i < 400 && rig.ecu.edits == edits; i++) {
                rig.frames(lean(), 0.1);
            }
            assertTrue(rig.ecu.edits > edits, "a live write was sent");
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            String text = rig.pane.liveState.getText();
            assertTrue(text.contains("Rear: no cell changed"), text);
            assertEquals("", rig.pane.burnState.getText(), "the ECU holds no change yet");
            // The ECU's RAM takes the write after Stop.
            rig.ecu.ram = rig.ecu.working.clone();
            rig.ecu.upload = true;
            rig.frames(lean(), 1);
            text = rig.pane.liveState.getText();
            assertTrue(text.contains("This session: Rear: 1 cell changed"), "the write landed: " + text);
            assertEquals("2 cells not burned yet. Press Burn to ECU to keep them.", rig.pane.burnState.getText());
        });
    }
}
