package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * A wideband that does not read makes its cylinder wait: nothing is learned from its frames and its card says it waits
 * for the wideband. Its table is learned and written again the moment the wideband reads, in the same session; nothing
 * about it stops a table or ends live tuning.
 */
class VeAutotuneWidebandWaitTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    private static final int FRONT = 1;
    private static final String WAITING = "waiting: wideband not ready";

    private static Map<String, Double> lean(double lambda) {
        return frame(METRIC, 2000, 50, lambda, lambda);
    }

    /** The engine runs at cell 1/1 with both widebands not valid, as after an engine start while they warm. */
    private static Map<String, Double> warming() {
        return VeLiveWriterTest.notReady(lean(1.0));
    }

    private static Map<String, Double> engineStopped() {
        Map<String, Double> stopped = VeLiveWriterTest.notReady(frame(METRIC, 0, 100, 1.0, 1.0));
        stopped.put("TPSValue", 0.0);
        return stopped;
    }

    private static VeAutotuneLivePaneTest.Rig rig(IniFileModel ini) {
        VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC), null);
        rig.pane.statusClock = () -> rig.time;
        return rig;
    }

    /** The cylinder waits for its wideband: a waiting card, its table still written in the session. */
    private static void assertWaits(VeAutotuneLivePaneTest.Rig rig, int t) {
        VeStatus.Line line = rig.pane.cylinderLine(t);
        assertEquals(VeStatus.Level.WAITING, line.level, line.text + " at " + rig.time);
        assertEquals(WAITING, line.text, "at " + rig.time);
        assertEquals(WAITING, rig.pane.statusStrip.textForUnitTest(t), "at " + rig.time);
        assertTrue(rig.pane.writer.session.writable(t), "at " + rig.time);
        assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
    }

    private static void assertNotStopped(VeAutotuneLivePaneTest.Rig rig) {
        String text = rig.pane.detailsText() + rig.pane.liveState.getText();
        assertFalse(text.contains("no longer"), text);
        for (int t = 0; t < 2; t++) {
            assertNotEquals(VeStatus.Level.DANGER, rig.pane.cylinderLine(t).level, rig.pane.cylinderLine(t).text);
        }
    }

    /** The owner's case: the engine restarts inside a session; once the widebands read again a due cell is written. */
    @Test
    void anEngineRestartInsideASessionWaitsForTheWidebandsAndThenWrites() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            rig.frames(lean(1.08), 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.frames(lean(1.08), 3);
            rig.frames(engineStopped(), 3);
            rig.frames(warming(), 3);
            assertWaits(rig, REAR);
            assertWaits(rig, FRONT);
            rig.frames(warming(), 11);
            assertWaits(rig, REAR);
            assertWaits(rig, FRONT);
            assertNotStopped(rig);
            int edits = rig.ecu.edits;
            double before = rig.rear(1, 1);

            // Valid again: a due cell (6 % lean now) is written in the same session, no Stop and Start.
            rig.frames(lean(1.15), 12);
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            for (int t = 0; t < 2; t++) {
                assertTrue(rig.pane.writer.session.writable(t));
            }
            assertNotStopped(rig);
            assertTrue(rig.ecu.edits > edits, rig.ecu.edits + " writes");
            assertTrue(rig.rear(1, 1) > before + 1, before + " -> " + rig.rear(1, 1));
            assertEquals(VeStatus.Level.WORKING, rig.pane.cylinderLine(REAR).level, rig.pane.cylinderLine(REAR).text);
        });
    }

    /** Start pressed while the widebands still warm: the session waits, then writes by itself. */
    @Test
    void aStartWhileTheWidebandsWarmWaitsAndThenWrites() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            rig.frames(warming(), 1);
            double before = rig.rear(1, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.frames(warming(), 12);
            assertWaits(rig, REAR);
            assertWaits(rig, FRONT);
            assertNotStopped(rig);
            assertEquals(before, rig.rear(1, 1), 1e-9, "nothing learned while not ready");

            rig.frames(lean(1.08), 12);
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertNotStopped(rig);
            assertEquals(before * 1.08, rig.rear(1, 1), 0.15);
        });
    }

    /**
     * A front wideband that dies while the engine runs and never comes back: the front waits for the rest of the
     * session, the rear is written, keep-armed goes on and nothing ends.
     */
    @Test
    void aWidebandThatNeverComesBackLeavesItsCylinderWaitingAndTheOtherWritten() throws Exception,
        IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.suspendSettingsIni();
        ConfigurationImage image = VeAutotuneTestModel.suspendSettings(VeAutotuneTestModel.image(METRIC), true, true,
            false, 2, false);
        SwingUtilities.invokeAndWait(() -> {
            VeKeepArmedPaneTest.Keeping keeping = VeKeepArmedPaneTest.rig(ini, image);
            VeAutotuneLivePaneTest.Rig rig = keeping.rig;
            rig.pane.statusClock = () -> rig.time;
            rig.frames(lean(1.08), 1);
            double rear = rig.rear(1, 1);
            double front = VeOldLimits.tune(new VeAutotune(ini, rig.ecu.ram, ini.getVeAnalyzeMaps().get(FRONT)))
                .ve.values[1][1];
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            Map<String, Double> frontDead = lean(1.08);
            frontDead.put("wb2isValid", 0.0);
            for (String lambda : new String[]{"lambdaValue2", "veAnalyzeAfrLambda2", "afr2GasolineScale"}) {
                frontDead.put(lambda, 0.0);
            }
            for (int i = 0; i < 12; i++) {
                rig.frames(frontDead, 5);
                assertWaits(rig, FRONT);
                assertNotStopped(rig);
                assertTrue(rig.pane.detailsText().contains(WAITING), rig.pane.detailsText());
            }
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertEquals(rear * 1.08, rig.rear(1, 1), 0.15, "the rear is written");
            assertEquals(front, VeOldLimits.tune(new VeAutotune(ini, rig.ecu.ram, ini.getVeAnalyzeMaps().get(FRONT)))
                .ve.values[1][1], 1e-9, "nothing learned from the dead front");
            // The rear's own writes keep the ECU suspended while they come; keep-armed re-sends fill the time after them.
            assertTrue(keeping.sent.size() >= 10, keeping.sent.toString());
            for (int i = 1; i < keeping.sent.size(); i++) {
                assertTrue(keeping.sent.get(i) - keeping.sent.get(i - 1) >= VeKeepArmed.KEEP_ARMED_SECONDS - 1e-6,
                    keeping.sent.toString());
            }
            assertTrue(rig.time - keeping.sent.get(keeping.sent.size() - 1) <= VeKeepArmed.KEEP_ARMED_SECONDS + 1,
                "keep-armed goes on to the end: " + keeping.sent);
        });
    }

    /** A cylinder lean at high load whose wideband then stops being ready: no line says fuel is being added. */
    @Test
    void noLeanLineForAWidebandThatIsNotReady() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            rig.frames(lean(1.0), 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            Map<String, Double> wot = frame(METRIC, 3000, 90, 1.3, 1.3);
            boolean warned = false;
            for (int i = 0; i < 20; i++) {
                wot.put("currentVe", rig.rear(3, 2));
                rig.frames(wot, 0.1);
                warned |= VeAutotunePane.LEAN_ADDING.equals(rig.pane.cylinderLine(REAR).text);
            }
            assertTrue(warned, "lean at high load is warned while the wideband reads");
            Map<String, Double> notReady = new java.util.HashMap<>(wot);
            notReady.put("wb1isValid", 0.0);
            notReady.put("wb2isValid", 0.0);
            for (int i = 0; i < 20; i++) {
                rig.frames(notReady, 0.1);
                for (int t = 0; t < 2; t++) {
                    String text = rig.pane.cylinderLine(t).text;
                    assertFalse(text.startsWith("LEAN"), "at " + rig.time + ": " + text);
                }
            }
        });
    }

    /**
     * While a cylinder's wideband is not ready and the engine runs, its card says so on every frame, also while RPM,
     * load or throttle change; not once the engine stops.
     */
    @Test
    void aNotReadyWidebandWinsOverPassingReasonsWhileTheEngineRuns() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            rig.frames(lean(1.0), 1);
            rig.pane.start.doClick();
            rig.frames(warming(), 2);
            for (int i = 0; i < 40; i++) {
                Map<String, Double> moving = VeLiveWriterTest.notReady(frame(METRIC, i % 2 == 0 ? 2000 : 2600,
                    i % 2 == 0 ? 50 : 65, 1.0, 1.0));
                moving.put("TPSValue", i % 2 == 0 ? 20.0 : 35.0);
                rig.frames(moving, 0.1);
                for (int t = 0; t < 2; t++) {
                    assertEquals(WAITING, rig.pane.cylinderLine(t).text, "at " + rig.time);
                }
            }
            rig.frames(engineStopped(), 1);
            for (int t = 0; t < 2; t++) {
                assertNotEquals(WAITING, rig.pane.cylinderLine(t).text, "the engine stopped");
            }
        });
    }

    /**
     * Below the running RPM, cranking or not, the card gives the RPM reason as with a stopped engine: the wait for the
     * wideband wins only while the engine runs.
     */
    @Test
    void theRpmReasonWinsOverANotReadyWidebandWhileCranking() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            rig.frames(lean(1.0), 1);
            rig.pane.start.doClick();
            rig.frames(warming(), 2);
            for (int t = 0; t < 2; t++) {
                assertEquals(WAITING, rig.pane.cylinderLine(t).text);
            }
            rig.frames(engineStopped(), 1);
            String stopped = rig.pane.cylinderLine(REAR).text;
            assertNotEquals(WAITING, stopped);
            for (boolean flag : new boolean[]{false, true}) {
                Map<String, Double> cranking = VeLiveWriterTest.notReady(frame(METRIC, 220, 95, 1.0, 1.0));
                cranking.put("TPSValue", 0.0);
                if (flag) {
                    cranking.put("isCranking", 1.0);
                }
                rig.frames(cranking, 1);
                // words-5: cranking is no stopped engine; the RPM reason still wins over the wideband's.
                String crankingLine = "waiting: RPM below 600";
                for (int t = 0; t < 2; t++) {
                    assertEquals(crankingLine, rig.pane.cylinderLine(t).text, "cranking flag " + flag);
                    assertEquals(crankingLine, rig.pane.statusStrip.textForUnitTest(t), "cranking flag " + flag);
                }
            }
        });
    }

    /** Both widebands drop out for 5 s in the middle of a run: nothing from those seconds is learned, writes resume. */
    @Test
    void aFiveSecondDropoutLearnsNothingAndWritesResume() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            rig.frames(lean(1.0), 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.frames(lean(1.0), 5);
            double onTarget = rig.rear(1, 1);
            int edits = rig.ecu.edits;

            // The flag drops; the sensor's numbers meanwhile read 40 % lean.
            Map<String, Double> dropped = lean(1.4);
            dropped.put("wb1isValid", 0.0);
            dropped.put("wb2isValid", 0.0);
            rig.frames(dropped, 1);
            VeAutotune tune = rig.pane.writer.session.tunes.get(REAR);
            double learned = tune.seconds(1, 1);
            rig.frames(dropped, 4);
            assertWaits(rig, REAR);
            assertWaits(rig, FRONT);
            assertNotStopped(rig);
            // On target again; the first second after the flag returns is not learned either.
            rig.frames(lean(1.0), VeAutotuneEngine.WIDEBAND_READY_SECONDS - 0.1);
            assertEquals(learned, tune.seconds(1, 1), 1e-9, "no reading from the not-ready seconds is learned");
            rig.frames(lean(1.0), 5);
            assertEquals(edits, rig.ecu.edits, "nothing was due from the dropout");
            assertEquals(onTarget, rig.rear(1, 1), 1e-9);

            // Writes resume: 8 % lean adds fuel in the same session (weighed against the cell's on-target data).
            rig.frames(lean(1.08), 12);
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertNotStopped(rig);
            assertTrue(rig.ecu.edits > edits, rig.ecu.edits + " writes");
            assertTrue(rig.rear(1, 1) > onTarget + 1, onTarget + " -> " + rig.rear(1, 1));
        });
    }
}
