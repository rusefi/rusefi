package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * "Read-out smoothing" calms only the two big numbers of the cylinder cards: the learning, the writes, the LEAN card,
 * the status texts and the Details readings take every raw reading as before.
 */
class VeReadoutSmoothingPaneTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    private static final int FRONT = 1;

    private static VeAutotuneLivePaneTest.Rig rig(IniFileModel ini, Node settings) {
        VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC), null,
            settings);
        rig.pane.statusClock = () -> rig.time;
        rig.pane.resetConfirm = (parent, text) -> true;
        return rig;
    }

    private static Node stored(VeReadoutSmoother.Mode mode) {
        Node settings = new Node();
        settings.setProperty(VeSettingsSection.READOUT_KEY, mode.stored());
        return settings;
    }

    private static String bigNumber(VeAutotunePane pane, int t) {
        return pane.statusStrip.rows.get(t).reading.now;
    }

    private static String raw(VeAutotune tune) {
        return String.format(Locale.ROOT, tune.measured > 3 ? "%.1f" : "%.2f", tune.measured);
    }

    /** Rear by turns 0.96 / 1.04: the card reads 1.00 and stays, while the tool and the Details line take each one. */
    @Test
    void theCardIsCalmWhileTheRawReadingDrivesTheLearning() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini, new Node());
            VeAutotunePane pane = rig.pane;
            assertEquals(VeReadoutSmoother.Mode.NORMAL, pane.settingsSection.readout.getSelectedItem(), "the default");
            rig.frames(frame(METRIC, 2500, 60, 1.0, 1.0), 2);
            List<String> shown = new ArrayList<>();
            for (int i = 0; i < 30; i++) {
                double rear = i % 2 == 0 ? 0.96 : 1.04;
                Map<String, Double> frame = frame(METRIC, 2500, 60, rear, 1.0);
                rig.frames(frame, 0.1);
                VeAutotune tune = pane.tunesForUnitTest().get(REAR);
                assertEquals(rear, tune.measured, 1e-12, "the tool reads the raw reading");
                assertEquals(tune.measured, tune.shownReading(frame), 0.0, "the smoother is fed what the card reads");
                assertTrue(pane.readingsForUnitTest(REAR).contains(String.format(Locale.ROOT, "%.3f", rear)),
                    pane.readingsForUnitTest(REAR));
                shown.add(bigNumber(pane, REAR));
            }
            for (String now : shown.subList(5, shown.size())) {
                assertEquals("1.00", now, "calm: " + shown);
            }
            assertEquals("1.00", bigNumber(pane, FRONT));

            pane.settingsSection.readout.setSelectedItem(VeReadoutSmoother.Mode.OFF);
            assertEquals(raw(pane.tunesForUnitTest().get(REAR)), bigNumber(pane, REAR), "Off shows the raw reading at once");
        });
    }

    /** Everything the tab shows or does, frame by frame, except the two big numbers. */
    private static final class Trace {
        final List<String> lines = new ArrayList<>();
        final List<String> numbers = new ArrayList<>();
        final List<String> raws = new ArrayList<>();
        final List<String> writes = new ArrayList<>();
        int leanFrames;
    }

    private static String line(VeStatus.Line line) {
        return line == null ? "-" : line.level + "|" + line.text + "|" + line.detail;
    }

    private static Trace drive(IniFileModel ini, VeReadoutSmoother.Mode mode) {
        VeAutotuneLivePaneTest.Rig rig = rig(ini, stored(mode));
        VeAutotunePane pane = rig.pane;
        Trace trace = new Trace();
        int[] edits = {rig.ecu.edits};
        Random random = new Random(13);
        Runnable record = () -> {
            if (rig.ecu.edits != edits[0]) {
                edits[0] = rig.ecu.edits;
                VeAutotune rear = new VeAutotune(ini, rig.ecu.working, ini.getVeAnalyzeMaps().get(0));
                VeAutotune front = new VeAutotune(ini, rig.ecu.working, ini.getVeAnalyzeMaps().get(1));
                trace.writes.add(Math.round(rig.time * 1000) + ":" + java.util.Arrays.deepToString(rear.ve.values)
                    + "/" + java.util.Arrays.deepToString(front.ve.values));
            }
            StringBuilder text = new StringBuilder(Math.round(rig.time * 1000) + " " + pane.status.getText() + " | "
                + pane.sessionText() + " | " + pane.builtIn.getText());
            for (int t = 0; t < 2; t++) {
                VeStatusStrip.Reading reading = pane.statusStrip.rows.get(t).reading;
                VeStatus.Line lean = pane.leanWarning(t);
                if (lean != null) {
                    trace.leanFrames++;
                }
                text.append(" || ").append(pane.statusStrip.textForUnitTest(t))
                    .append(" | ").append(pane.statusStrip.levelForUnitTest(t))
                    .append(" | ").append(line(lean))
                    .append(" | ").append(reading.unit).append(" target ").append(reading.target)
                    .append(" ").append(reading.origin).append(" ").append(reading.originShort)
                    .append(" | ").append(pane.readingsForUnitTest(t));
                trace.numbers.add(reading.now);
                VeAutotune tune = pane.tunesForUnitTest().get(t);
                trace.raws.add(reading.now.isEmpty() ? "" : raw(tune));
            }
            trace.lines.add(text.toString());
        };
        double[] lambda = {1.08, 1.08};
        java.util.function.BiConsumer<Double, Integer> run = (seconds, cell) -> {
            for (double s = 0; s < seconds - 1e-9; s += VeAutotunePane.TEST_FRAME_SECONDS) {
                double rear = lambda[0] + 0.04 * random.nextGaussian();
                double front = lambda[1] + 0.04 * random.nextGaussian();
                Map<String, Double> frame = cell == 0 ? frame(METRIC, 2000, 50, rear, front)
                    : frame(METRIC, 3000, 80, rear, front);
                rig.frames(frame, VeAutotunePane.TEST_FRAME_SECONDS);
                record.run();
            }
        };
        run.accept(3.0, 0);
        pane.start.doClick();
        assertTrue(pane.liveActive());
        run.accept(25.0, 0);
        // A lean excursion that brings the LEAN card.
        lambda[0] = 1.40;
        run.accept(1.5, 1);
        lambda[0] = 1.08;
        run.accept(10.0, 1);
        // A pause in the data, then on.
        rig.pane.showFrame(java.util.Collections.emptyMap());
        record.run();
        run.accept(5.0, 0);
        // Start again stops.
        pane.start.doClick();
        assertFalse(pane.liveActive());
        run.accept(2.0, 0);
        for (VeAutotune tune : pane.tunesForUnitTest()) {
            StringBuilder cells = new StringBuilder("cells");
            for (int row = 0; row < tune.ve.values.length; row++) {
                for (int col = 0; col < tune.ve.values[row].length; col++) {
                    VeCellProposal p = tune.proposal(row, col);
                    cells.append(' ').append(p.status).append('/').append(p.newVe).append('/').append(p.weight)
                        .append('/').append(p.wantedPercent).append('/').append(p.offeredPercent);
                }
            }
            trace.lines.add(cells.toString());
        }
        return trace;
    }

    /** Off, Normal and Strong: the same proposals, writes, LEAN lines and status texts; only the big numbers differ. */
    @Test
    void theSettingChangesOnlyTheTwoBigNumbers() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Trace off = drive(ini, VeReadoutSmoother.Mode.OFF);
            Trace normal = drive(ini, VeReadoutSmoother.Mode.NORMAL);
            Trace strong = drive(ini, VeReadoutSmoother.Mode.STRONG);
            assertFalse(off.writes.isEmpty(), "the session writes");
            assertTrue(off.leanFrames > 0, "the LEAN card shows");
            assertEquals(off.raws, off.numbers, "Off: today's number, digit for digit");
            assertEquals(off.writes, normal.writes);
            assertEquals(off.writes, strong.writes);
            assertEquals(off.lines.size(), normal.lines.size());
            for (int i = 0; i < off.lines.size(); i++) {
                assertEquals(off.lines.get(i), normal.lines.get(i), "Normal, line " + i);
                assertEquals(off.lines.get(i), strong.lines.get(i), "Strong, line " + i);
            }
            assertEquals(off.raws, normal.raws, "the raw readings are the same");
            assertNotEquals(off.numbers, normal.numbers, "Normal calms the numbers");
            assertNotEquals(normal.numbers, strong.numbers, "Strong calms them more");
            assertTrue(changes(normal.numbers) < changes(off.numbers) / 2, changes(normal.numbers) + " vs "
                + changes(off.numbers));
            assertTrue(changes(strong.numbers) <= changes(normal.numbers), changes(strong.numbers) + " vs "
                + changes(normal.numbers));
        });
    }

    /** How often a card's number changes (the list holds rear, front, rear, front ...). */
    private static int changes(List<String> numbers) {
        int changes = 0;
        for (int i = 2; i < numbers.size(); i++) {
            if (!numbers.get(i).equals(numbers.get(i - 2))) {
                changes++;
            }
        }
        return changes;
    }

    /** The choice is stored, read back by the next tab, and can change while live tuning writes. */
    @Test
    void theSettingIsStoredReadBackAndChangesWhileLive() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            VeAutotuneLivePaneTest.Rig rig = rig(ini, settings);
            VeAutotunePane pane = rig.pane;
            rig.frames(frame(METRIC, 2000, 50, 1.08, 1.08), 2);
            pane.start.doClick();
            assertTrue(pane.liveActive());
            assertTrue(pane.settingsSection.readout.isEnabled(), "not locked while live tuning writes");
            pane.settingsSection.readout.setSelectedItem(VeReadoutSmoother.Mode.STRONG);
            assertEquals("strong", settings.getProperty(VeSettingsSection.READOUT_KEY, null));
            List<String> strong = new ArrayList<>();
            for (int i = 0; i < 30; i++) {
                rig.frames(frame(METRIC, 2500, 60, i % 2 == 0 ? 1.02 : 1.14, 1.08), 0.1);
                strong.add(bigNumber(pane, REAR));
            }
            assertEquals(1, new java.util.HashSet<>(strong.subList(10, 30)).size(), "Strong is calm: " + strong);
            pane.settingsSection.readout.setSelectedItem(VeReadoutSmoother.Mode.OFF);
            assertEquals("off", settings.getProperty(VeSettingsSection.READOUT_KEY, null));
            List<String> off = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                rig.frames(frame(METRIC, 2500, 60, i % 2 == 0 ? 1.02 : 1.14, 1.08), 0.1);
                off.add(bigNumber(pane, REAR));
                assertEquals(raw(pane.tunesForUnitTest().get(REAR)), bigNumber(pane, REAR));
            }
            assertTrue(pane.liveActive(), "live tuning goes on");

            VeAutotuneLivePaneTest.Rig next = rig(ini, settings);
            assertEquals(VeReadoutSmoother.Mode.OFF, next.pane.settingsSection.readout.getSelectedItem());
            settings.setProperty(VeSettingsSection.READOUT_KEY, "damaged");
            VeAutotuneLivePaneTest.Rig third = rig(ini, settings);
            assertEquals(VeReadoutSmoother.Mode.NORMAL, third.pane.settingsSection.readout.getSelectedItem());
            assertTrue(VeSettingsSection.READOUT_TIP.contains("only"), VeSettingsSection.READOUT_TIP);
        });
    }
}
