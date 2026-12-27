package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.opensr5.io.DataListener;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.IncomingDataBuffer;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import com.rusefi.io.serial.AbstractIoStream;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.awt.event.HierarchyEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.trims;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Live tuning from the tab: the start window, writing, Stop and Restore. The ECU's learned trims stay and are counted;
 * the tuner moves them with the engine stopped through Move trims ([tag:ve_trim_floor], [tag:ve_trim_left_out]).
 */
class VeAutotuneLivePaneTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    private static final int FRONT = 1;

    /** A connected ECU that holds what Tuning sends at once; every live write is counted with its undo group. */
    static final class Rig {
        final UIContext context = new UIContext();
        final List<String> notes = new ArrayList<>();
        final VeApplySequenceTest.FakeEcu ecu;
        final VeAutotunePane pane;
        final List<Object> groups = new ArrayList<>();
        boolean[] choice = {true, true};
        /** The Move trims window folds the large negative high-load trims too. */
        boolean fold;
        String moveText;
        String windowText;
        Boolean confirmAnswer;
        String confirmText;
        /** Restore on a running engine that takes fuel out asks first; the tuner answers Restore unless set. */
        boolean restoreAnswer = true;
        String restoreText;
        double time;
        /** Trim reads ("read") and VE edits that add fuel somewhere ("richer") or not ("edit"), with the rig's time. */
        final List<String> events = new ArrayList<>();
        final IniFileModel ini;
        /** The INI the connection reports; another signature is other firmware. */
        IniFileModel linkIni;

        Rig(IniFileModel ini, ConfigurationImage image, double[][][] trims) {
            this(ini, image, trims, new Node());
        }

        Rig(IniFileModel ini, ConfigurationImage image, double[][][] trims, Node settings) {
            this.ini = ini;
            linkIni = ini;
            ecu = new VeApplySequenceTest.FakeEcu(image, trims) {
                @Override
                public boolean edit(Consumer<ConfigurationImage> edit) {
                    ConfigurationImage before = working;
                    boolean done = super.edit(edit);
                    boolean richer = addsFuel(before, working);
                    events.add((richer ? "richer@" : "edit@") + time);
                    if (richer && link != null && !link.uploads.isEmpty()) {
                        // [tag:ve_lean_rescue] Which upload adds fuel, and what the trim clear did meanwhile.
                        richerUploads.add(link.uploads.get(link.uploads.size() - 1));
                        clearSteps.add(stepAtFrame);
                        sendSteps.add(pane.trimClear == null ? VeTrimClear.Step.IDLE : pane.trimClear.step());
                    }
                    context.fireConfigImageChanged(working);
                    return done;
                }

                @Override
                public void readTrims(Consumer<double[][][]> result) {
                    events.add("read@" + time);
                    super.readTrims(result);
                }

                @Override
                public boolean edit(Consumer<ConfigurationImage> edit, Object group) {
                    groups.add(group);
                    return edit(edit);
                }
            };
            link();
            context.iniFileState.setIniFileModelForTest(ini);
            context.fireConfigImageChanged(ecu.working);
            // The OLD six limits unless the test stored its own: a test about the default limits must save
            // VeLimits.DEFAULTS into the settings it hands in. A stored set of the old six values needs the
            // "limits_chosen" marker (VeLimits.save writes it) or it reads as the new defaults ([tag:ve_limits_marker]).
            pane = new VeAutotunePane(context, VeOldLimits.into(settings));
            pane.setEcuForUnitTest(ecu);
            // Start, the ticks and the trim reads run on the rig's one clock, as they do on the pane's in production.
            pane.liveClock = () -> time;
            pane.notifier = notes::add;
            pane.liveChooser = (parent, tables, initial, text) -> {
                windowText = text;
                return choice;
            };
            pane.moveChooser = (parent, initial, planFor) -> {
                boolean[] chosen = initial.clone();
                chosen[chosen.length - 1] = fold;
                moveText = VeApplyWindow.moveHtml(planFor.apply(chosen), VeApplyWindow.leftOutFor(chosen,
                    chosen.length - 1, planFor));
                return chosen;
            };
            pane.confirm = (parent, text) -> {
                confirmText = text;
                return confirmAnswer;
            };
            pane.restoreConfirm = (parent, text) -> {
                restoreText = text;
                // What goes on while the question is open: the refresh timer keeps ticking live tuning.
                Runnable meanwhile = whileAsked;
                whileAsked = null;
                if (meanwhile != null) {
                    meanwhile.run();
                }
                return restoreAnswer;
            };
            pane.refresh();
        }

        /** Runs while Restore's question is open, once. */
        Runnable whileAsked;
        /** [tag:ve_lean_rescue] With {@link VeApplySequenceTest.FakeEcu#link}: the uploads that add fuel. */
        final List<double[]> richerUploads = new ArrayList<>();
        /**
         * Per such upload, the step the trim clear was in when the frame came that made the write due (the clear
         * gives way at once, so by the time the write goes out it waits).
         */
        final List<VeTrimClear.Step> clearSteps = new ArrayList<>();
        private VeTrimClear.Step stepAtFrame = VeTrimClear.Step.IDLE;
        /** Per such upload, the step the trim clear was in when it was sent. */
        final List<VeTrimClear.Step> sendSteps = new ArrayList<>();

        /** A (new) connection to the ECU. */
        void link() {
            AbstractIoStream noStream = new AbstractIoStream() {
                @Override
                public void setInputListener(DataListener listener) {
                }

                @Override
                public IncomingDataBuffer getDataBuffer() {
                    return createDataBuffer();
                }
            };
            context.getLinkManager().setBinaryProtocolForTests(new BinaryProtocol(context.getLinkManager(), noStream) {
                @Override
                public ConfigurationImage getControllerConfiguration() {
                    return ecu.ram;
                }

                @Override
                public IniFileModel getIniFileNullable() {
                    return linkIni;
                }
            });
        }

        void disconnect() {
            context.getLinkManager().setBinaryProtocolForTests(null);
            ecu.connection = null;
        }

        /**
         * Frames at one point; at cell 1/1 the engine follows the ECU's RAM: its VE is reported, and the given
         * lambda, which holds for the VE at the start, changes with it.
         */
        void frames(Map<String, Double> frame, double seconds) {
            for (double t = 0; t < seconds; t += VeAutotunePane.TEST_FRAME_SECONDS) {
                stepAtFrame = pane.trimClear == null ? VeTrimClear.Step.IDLE : pane.trimClear.step();
                pane.showFrame(atCell(frame));
                time += VeAutotunePane.TEST_FRAME_SECONDS;
                ecu.pump(time);
                pane.tickLive(time);
                pane.tickApply(time);
            }
        }

        private Map<String, Double> atCell(Map<String, Double> frame) {
            if (frame.get("RPMValue") != 2000 || frame.get("MAPValue") != 50) {
                return frame;
            }
            Map<String, Double> copy = new HashMap<>(frame);
            double rear = rear(1, 1);
            double front = VeOldLimits.tune(new VeAutotune(ini, ecu.ram,
                ini.getVeAnalyzeMaps().get(1))).ve.values[1][1];
            copy.put("currentVe", rear);
            copy.put("ve2value", front);
            double rearLambda = frame.get("lambdaValue") * VeAutotuneTestModel.REAR_VE / rear;
            double frontLambda = frame.get("lambdaValue2") * VeAutotuneTestModel.FRONT_VE / front;
            copy.put("lambdaValue", rearLambda);
            copy.put("veAnalyzeAfrLambda1", rearLambda);
            copy.put("afrGasolineScale", rearLambda * VeAutotuneTestModel.STOICH_AFR);
            copy.put("lambdaValue2", frontLambda);
            copy.put("veAnalyzeAfrLambda2", frontLambda);
            copy.put("afr2GasolineScale", frontLambda * VeAutotuneTestModel.STOICH_AFR);
            return copy;
        }

        /** Some cell of a VE table has a larger VE after than before. */
        private boolean addsFuel(ConfigurationImage before, ConfigurationImage after) {
            for (int t = 0; t < 2; t++) {
                Double[][] old = VeOldLimits.tune(new VeAutotune(ini, before, ini.getVeAnalyzeMaps().get(t))).ve.values;
                Double[][] now = VeOldLimits.tune(new VeAutotune(ini, after, ini.getVeAnalyzeMaps().get(t))).ve.values;
                for (int r = 0; r < old.length; r++) {
                    for (int c = 0; c < old[r].length; c++) {
                        if (now[r][c] > old[r][c] + 1e-9) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }

        /** Fresh live data with the engine stopped and the ignition on. */
        void stopped() {
            Map<String, Double> stopped = frame(METRIC, 0, 100, 1.0, 1.0);
            stopped.put("TPSValue", 0.0);
            frames(stopped, 0.3);
        }

        double rear(int row, int col) {
            return VeOldLimits.tune(new VeAutotune(ini, ecu.ram, ini.getVeAnalyzeMaps().get(0))).ve.values[row][col];
        }
    }

    private static Map<String, Double> lean() {
        return frame(METRIC, 2000, 50, 1.08, 1.08);
    }

    @Test
    void applyWaitsUntilThePreviewIsPaused() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            VeAutotuneTestModel.collect(rig.pane, lean(), VeAutotuneTestModel.FULL_FRAMES);
            assertFalse(rig.pane.apply.isEnabled(), "a running preview is not applied");
            rig.pane.collect.setSelected(false);
            assertTrue(rig.pane.apply.isEnabled());
        });
    }

    @Test
    void startWritesLiveAsOneUndoStepAndStopSaysItIsNotBurned() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            rig.frames(lean(), 1);
            double before = rig.rear(1, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            assertEquals("Stop", rig.pane.start.getText());
            assertTrue(rig.windowText.contains("change while the engine runs"), rig.windowText);
            rig.frames(lean(), 12);
            // 8 % lean: one step of 5 %, then the rest.
            assertEquals(before * 1.08, rig.rear(1, 1), 0.15);
            assertTrue(rig.ecu.edits >= 2, rig.ecu.edits + " writes");
            assertEquals(1, rig.groups.stream().distinct().count(), "one undo step");
            assertTrue(rig.notes.isEmpty(), rig.notes.toString());

            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            assertEquals(VeAutotunePane.START, rig.pane.start.getText());
            String text = burnTip(rig);
            assertTrue(text.contains("Not burned yet: press Burn to ECU to keep it, or Restore starting VE."), text);
            assertEquals("2 cells not burned yet. Press Burn to ECU to keep them.", rig.pane.burnState.getText());
            int edits = rig.ecu.edits;
            rig.frames(lean(), 5);
            assertEquals(edits, rig.ecu.edits, "nothing after Stop");

            assertTrue(rig.pane.restore.isEnabled());
            rig.pane.restore.doClick();
            rig.frames(lean(), 0.2);
            assertEquals(before, rig.rear(1, 1), 1e-9);
            assertEquals(1, rig.groups.stream().distinct().count(), "Restore joins the session's undo step");
            assertFalse(rig.pane.restore.isEnabled());
        });
    }

    /** A live session that changed one cell of each table; then the ECU is back on a new link with this tune. */
    private static String endedBy(IniFileModel ini, java.util.function.BiConsumer<ConfigurationImage,
            VeAutotune[]> tune) {
        Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
        ConfigurationImage start = rig.ecu.ram.clone();
        VeAutotune[] tables = {new VeAutotune(ini, start, ini.getVeAnalyzeMaps().get(0)),
            new VeAutotune(ini, start, ini.getVeAnalyzeMaps().get(1))};
        rig.frames(lean(), 1);
        rig.pane.start.doClick();
        rig.frames(lean(), 12);
        assertTrue(rig.pane.liveActive());
        ConfigurationImage back = rig.ecu.ram.clone();
        tune.accept(back, tables);
        rig.disconnect();
        rig.pane.refresh();
        rig.ecu.connection = new Object();
        rig.ecu.ram = back;
        rig.ecu.working = back.clone();
        rig.link();
        rig.context.fireConfigImageChanged(rig.ecu.working);
        rig.pane.refresh();
        rig.frames(lean(), 1);
        rig.pane.refresh();
        assertFalse(rig.pane.liveActive());
        String text = rig.pane.liveState.getText();
        assertTrue(text.startsWith("Live tuning stopped: the tune changed outside live tuning. This session: "), text);
        return text;
    }

    private static void startAgain(ConfigurationImage image, VeAutotune table) {
        table.writeVe(image, 1, 1, table.ve.values[1][1]);
    }

    /**
     * Live tuning's cells were changed back outside the tab: the end says how many cells the session changed and that
     * the VE no longer holds them, never "Nothing was changed." beside a count of changed cells.
     */
    @Test
    void theEndSaysWhetherTheVeStillHoldsTheSessionsChanges() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            String gone = endedBy(ini, (image, tables) -> {
                startAgain(image, tables[0]);
                startAgain(image, tables[1]);
            });
            assertTrue(gone.contains("Rear: 1 cell changed, ") && gone.contains("Front: 1 cell changed, "), gone);
            assertFalse(gone.contains("Nothing was changed."), gone);
            assertTrue(gone.contains(" %. The VE no longer holds these changes."), gone);

            String half = endedBy(ini, (image, tables) -> startAgain(image, tables[0]));
            assertTrue(half.contains("Rear: 1 cell changed, ") && half.contains("Front: 1 cell changed, "), half);
            assertTrue(half.contains(" %. The VE no longer holds all of these changes."), half);

            String other = endedBy(ini, (image, tables) -> {
                tables[0].writeVe(image, 1, 1, 80);
                tables[1].writeVe(image, 1, 1, 81);
            });
            assertTrue(other.contains(" %. The VE no longer holds these changes."), other);
        });
    }

    /**
     * Live tuning wrote a cell of each table; the ECU then restarts and is back on a new link with this VE.
     * The tab's tables took each of its several writes by itself, so they last changed from another VE than Start's.
     */
    private static Rig back(IniFileModel ini, boolean burnedFirst, ConfigurationImage ram, boolean tuningFirst,
                            boolean refreshFirst) {
        Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
        rig.frames(lean(), 1);
        rig.pane.start.doClick();
        for (int i = 0; i < 120; i++) {
            rig.frames(lean(), VeAutotunePane.TEST_FRAME_SECONDS);
            rig.pane.refresh();
        }
        assertTrue(rig.ecu.edits >= 2, rig.ecu.edits + " writes");
        if (burnedFirst) {
            rig.context.publishTuneBurn(rig.ecu.working.clone());
            for (int i = 0; i < 6; i++) {
                rig.frames(frame(METRIC, 3000, 70, 1.08, 1.08), 1);
                rig.pane.refresh();
            }
            assertTrue(rig.pane.burnArea.text().contains(" not burned yet. "), rig.pane.burnArea.text());
        }
        assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
        rig.disconnect();
        rig.pane.refresh();
        assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
        rig.ecu.connection = new Object();
        rig.ecu.ram = ram.clone();
        rig.link();
        if (tuningFirst) {
            tuningTakesTheEcusTune(rig);
        }
        if (refreshFirst) {
            rig.pane.refresh();
        } else {
            rig.pane.tickLive(rig.time);
        }
        return rig;
    }

    private static void tuningTakesTheEcusTune(Rig rig) {
        rig.ecu.working = rig.ecu.ram.clone();
        rig.context.fireConfigImageChanged(rig.ecu.working);
    }

    /**
     * The ECU restarted in mid-session and runs the VE burned last: the end says that and how many cells are gone, in
     * the same words whether Tuning takes the ECU's tune before or after the tab's next look, and nothing is written.
     */
    @Test
    void theEndOfASessionTheEcuRestartedInSaysSoInBothOrders() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            String words = "Live tuning stopped: the ECU restarted, so it runs the burned VE again. The 2 cells not "
                + "burned yet are gone. Press Start to go on.";
            for (int order = 0; order < 4; order++) {
                boolean tuningFirst = (order & 1) != 0;
                boolean refreshFirst = (order & 2) != 0;
                Rig rig = back(ini, false, VeAutotuneTestModel.image(METRIC), tuningFirst, refreshFirst);
                int edits = rig.ecu.edits;
                String at = "Tuning first " + tuningFirst + ", refresh " + refreshFirst;
                rig.pane.refresh();
                assertEquals(words, rig.pane.liveState.getText(), at);
                if (!tuningFirst) {
                    tuningTakesTheEcusTune(rig);
                }
                for (int i = 0; i < 3; i++) {
                    rig.pane.refresh();
                    rig.frames(lean(), 1);
                    assertEquals(words, rig.pane.liveState.getText(), at);
                }
                assertFalse(rig.pane.liveActive());
                assertEquals(edits, rig.ecu.edits, "nothing is written");
                assertEquals("", rig.pane.burnArea.text());
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive(), rig.notes.toString());
            }
        });
    }

    /** Only cells that were not burned are gone; a VE that is not the burned one says nothing of a restart. */
    @Test
    void theEndNamesARestartOnlyWhereTheEcuRunsTheVeBurnedLast() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            // The session's first cells, as it leaves them when it is burned.
            Rig first = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            first.frames(lean(), 1);
            first.pane.start.doClick();
            first.frames(lean(), 12);
            ConfigurationImage burned = first.ecu.ram.clone();
            for (boolean tuningFirst : new boolean[]{false, true}) {
                Rig rig = back(ini, true, burned, tuningFirst, !tuningFirst);
                assertEquals("Live tuning stopped: the ECU restarted, so it runs the burned VE again. The 2 cells not "
                    + "burned yet are gone. Press Start to go on.", rig.pane.liveState.getText());
                // The VE of Start, which is not the burned one any more.
                Rig other = back(ini, true, VeAutotuneTestModel.image(METRIC), tuningFirst, !tuningFirst);
                assertFalse(other.pane.liveActive());
                assertFalse(other.pane.liveState.getText().contains("restarted"), other.pane.liveState.getText());
            }
        });
    }

    /** After Stop, a new link with another VE: the result does not go on counting changes the VE does not hold. */
    @Test
    void theResultAfterStopSaysWhetherAnotherVeStillHoldsTheChanges() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotune[] tables = {new VeAutotune(ini, VeAutotuneTestModel.image(METRIC), ini.getVeAnalyzeMaps().get(0)),
                new VeAutotune(ini, VeAutotuneTestModel.image(METRIC), ini.getVeAnalyzeMaps().get(1))};
            for (boolean both : new boolean[]{true, false}) {
                Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
                rig.frames(lean(), 1);
                rig.pane.start.doClick();
                rig.frames(lean(), 12);
                rig.pane.start.doClick();
                String stopped = rig.pane.liveState.getText();
                assertTrue(stopped.contains("Rear: 1 cell changed, "), stopped);
                assertFalse(stopped.contains("no longer holds"), stopped);
                ConfigurationImage other = rig.ecu.ram.clone();
                tables[0].writeVe(other, 1, 1, 80);
                if (both) {
                    tables[1].writeVe(other, 1, 1, 81);
                }
                rig.disconnect();
                rig.pane.refresh();
                rig.ecu.connection = new Object();
                rig.ecu.ram = other;
                rig.link();
                tuningTakesTheEcusTune(rig);
                rig.pane.refresh();
                rig.frames(lean(), 1);
                rig.pane.refresh();
                String text = rig.pane.liveState.getText();
                assertTrue(text.contains("Rear: 1 cell changed, "), text);
                assertTrue(text.contains(both ? " %. The VE no longer holds these changes."
                    : " %. The VE no longer holds all of these changes."), text);
            }
        });
    }

    /**
     * Known gap, pinned as it is: a link that drops right after a live write, before the refresh timer's next tick took
     * the write into the tables (the pane takes a live write only on the link it was sent on), ends the session as if
     * the tune had changed outside live tuning, also where the ECU's RAM read on the new link holds the write. With
     * {@code dropFirst} the timer ticks once while the link is gone, as it can in the console; without, the new link is
     * there at the next tick, as only this rig can do.
     */
    @Test
    void aDropRightAfterALiveWriteEndsTheSessionAsATuneChange() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        for (boolean dropFirst : new boolean[]{false, true}) {
            SwingUtilities.invokeAndWait(() -> {
                Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
                rig.frames(lean(), 1);
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive());
                double until = rig.time + 12;
                while (rig.ecu.edits == 0 && rig.time < until) {
                    rig.frames(lean(), VeAutotunePane.TEST_FRAME_SECONDS);
                }
                assertEquals(1, rig.ecu.edits);
                if (dropFirst) {
                    ConfigurationImage ram = rig.ecu.ram;
                    rig.disconnect();
                    rig.pane.refresh();
                    rig.ecu.connection = new Object();
                    rig.ecu.ram = ram;
                }
                rig.link();
                rig.pane.refresh();
                rig.frames(lean(), 3);
                rig.pane.refresh();
                String text = rig.pane.liveState.getText();
                System.out.println("drop right after a live write, drop first " + dropFirst + ": " + text);
                assertFalse(rig.pane.liveActive(), text);
                assertTrue(text.startsWith("Live tuning stopped: the tune changed outside live tuning."), text);
                assertEquals(1, rig.ecu.edits, text);
            });
        }
    }

    private static boolean saysNotBurned(Rig rig) {
        return notBurnedLines(rig) > 0;
    }

    /** The sentence behind the not-burned line. */
    static String burnTip(Rig rig) {
        String tip = rig.pane.burnArea.getToolTipText();
        return tip == null ? "" : tip.replace("&nbsp;", " ");
    }

    /** How many of the not-burned line, the session line and the messages say that the VE is not burned. */
    private static int notBurnedLines(Rig rig) {
        int lines = 0;
        for (String text : new String[]{rig.pane.liveState.getText(), rig.pane.applyState.getText(),
            rig.pane.sessionText(), rig.pane.burnState.getText()}) {
            if (text.toLowerCase(java.util.Locale.ROOT).contains("not burned")) {
                lines++;
            }
        }
        return lines;
    }

    @Test
    void theSessionLineFollowsEveryChangeAtOnceAndLeavesTheResultToTheLiveLineAfterStop() throws Exception,
        IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            assertEquals(rig.pane.sessionText(), rig.pane.sessionLine.getText(), "Start shows at once");
            rig.frames(lean(), 12);
            // Counts that only grow with data may wait half a second; a confirmed write shows at once.
            String changed = rig.pane.sessionText().replaceAll(" \\d+ done.*", "");
            assertTrue(changed.matches("Rear: [1-9]\\d* changed,"), changed);
            assertTrue(rig.pane.sessionLine.getText().startsWith(changed), rig.pane.sessionLine.getText());
            rig.pane.start.doClick();
            assertEquals(rig.pane.sessionText(), rig.pane.sessionLine.getText(), "Stop shows at once");
            assertTrue(rig.pane.liveState.getText().matches("Stopped\\. This session: Rear: [1-9]\\d* cells? changed.*"),
                rig.pane.liveState.getText());
            assertFalse(rig.pane.sessionLine.getText().contains("changed"), "the live line gives the result: "
                + rig.pane.sessionLine.getText());
            rig.pane.restore.doClick();
            rig.frames(lean(), 0.2);
            assertEquals(rig.pane.sessionText(), rig.pane.sessionLine.getText(), "Restore shows at once");
            rig.context.publishTuneBurn(rig.ecu.working.clone());
            assertEquals(rig.pane.sessionText(), rig.pane.sessionLine.getText(), "a Burn shows at once");
        });
    }

    @Test
    void aRichCellAtHighLoadTakesFuelOutWithoutSendingTheOperatorAnywhere() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 12);
            // Rich at high load: fuel comes out there as it is added where the reading is lean.
            rig.frames(frame(METRIC, 4000, 90, 0.92, 0.92), 12);
            VeLiveSession session = rig.pane.writer.session;
            assertTrue(session.fuelChange(REAR, 3, 3) < 0, String.valueOf(session.fuelChange(REAR, 3, 3)));
            assertNull(session.removalStop(REAR));
            VeStatus.Line line = rig.pane.cylinderLine(REAR);
            assertFalse(line.text.contains("wideband") || line.text.contains("ride"), line.text);
        });
    }

    @Test
    void aLiveStartWithTrimsMovesNothingAndTheEngineMayRun() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                new double[][][]{trims(0.04), trims(-0.02)});
            rig.ecu.running = true;
            rig.frames(lean(), 1);
            rig.confirmText = null;
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            assertNull(rig.confirmText, "nothing is asked");
            assertTrue(rig.notes.isEmpty(), rig.notes.toString());
            // The window says the truth: the trims stay and are counted, how the cells follow and what to do about
            // trims learned on the road, second after the first paragraph so that it shows also at 150 %.
            assertTrue(rig.windowText.contains(VeLiveWindow.TRIMS_STAY + " " + VeLiveWindow.TRIMS_FOLLOW + " "
                + VeLiveWindow.TRIMS_ROAD), rig.windowText);
            assertEquals(1, rig.windowText.split("\n\n")[1].indexOf(VeLiveWindow.TRIMS_STAY) + 1, rig.windowText);
            assertFalse(rig.windowText.contains("must be stopped"), rig.windowText);
            assertEquals(0, rig.ecu.resets, "no trim is cleared");
            assertEquals(0, rig.ecu.edits, "no move into the VE");
            assertNull(rig.pane.sequence);
            rig.frames(lean(), 12);
            // 8 % lean with the trims counted: VE x 1.08, the trims stay where they are.
            assertEquals(50 * 1.08, rig.rear(1, 1), 0.15);
            assertEquals(50.0, rig.rear(3, 4), 1e-9);
            assertEquals(0, rig.ecu.resets);
            assertEquals(0.04, rig.ecu.trims[0][3][4], 1e-9);
            rig.pane.start.doClick();
            String text = burnTip(rig);
            assertTrue(text.contains("Not burned yet: press Burn to ECU to keep it, or Restore starting VE."), text);
            assertEquals("2 cells not burned yet. Press Burn to ECU to keep them.", rig.pane.burnState.getText());
            assertEquals(1, notBurnedLines(rig), "said once after Stop");
        });
    }

    @Test
    void aMoveBeforeLiveTuningLeavesTheBurnToOneLine() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                new double[][][]{trims(0.04), trims(-0.02)});
            rig.stopped();
            rig.pane.moveTrims.doClick();
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            assertEquals(1, rig.ecu.resets);
            rig.stopped();
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.frames(lean(), 6);
            String beforeOff = "Not burned yet: press Burn to ECU before switching off: the learned trims "
                + "were moved into this VE and cleared.";
            assertTrue(burnTip(rig).contains(beforeOff), burnTip(rig));
            assertEquals(1, notBurnedLines(rig), "said once");
            rig.pane.start.doClick();
            assertTrue(burnTip(rig).contains(beforeOff), burnTip(rig));
            assertEquals(1, notBurnedLines(rig), "said once after Stop");
            rig.context.publishTuneBurn(rig.ecu.working.clone());
            assertFalse(saysNotBurned(rig), rig.pane.liveState.getText() + " | " + rig.pane.applyState.getText());
        });
    }

    @Test
    void leavingTheTabWhileTheMoveRunsLetsItFinishAndStartsNothing() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                new double[][][]{trims(0.04), trims(-0.02)});
            rig.stopped();
            rig.ecu.upload = false;
            rig.pane.moveTrims.doClick();
            assertTrue(rig.pane.sequence.busy(), "the move waits for the upload");
            // The tab is hidden: the pane is not showing.
            rig.pane.dispatchEvent(new HierarchyEvent(rig.pane, HierarchyEvent.HIERARCHY_CHANGED, rig.pane, null,
                HierarchyEvent.SHOWING_CHANGED));
            for (int i = 0; i < 10; i++) {
                rig.ecu.write();
                rig.time += 0.1;
                rig.pane.tickApply(rig.time);
            }
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase());
            assertFalse(rig.pane.liveActive(), "no live tuning without a Start");
            int edits = rig.ecu.edits;
            rig.frames(lean(), 6);
            assertEquals(edits, rig.ecu.edits, "nothing written after coming back");
            assertEquals(VeAutotunePane.START, rig.pane.start.getText());
        });
    }

    @Test
    void noLineSaysNotBurnedWhileTheVeIsBurned() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 6);
            assertTrue(rig.ecu.edits >= 1);
            assertEquals("2 cells not burned yet. Stop or Burn to ECU keeps them.", rig.pane.burnState.getText());
            assertEquals(1, notBurnedLines(rig), "said once");

            rig.context.publishTuneBurn(rig.ecu.working.clone());
            assertFalse(saysNotBurned(rig), rig.pane.liveState.getText() + " | " + rig.pane.sessionText());
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            assertTrue(rig.pane.liveState.getText().startsWith("Stopped. This session: Rear: "), rig.pane.liveState.getText());
            assertFalse(saysNotBurned(rig), rig.pane.liveState.getText() + " | " + rig.pane.sessionText());

            // Restore brings back the VE from Start, which is not the one burned now.
            rig.pane.restore.doClick();
            rig.frames(lean(), 0.3);
            String restored = rig.pane.liveState.getText();
            assertTrue(restored.contains("The starting VE is back in the ECU. Live tuning stopped."), restored);
            assertEquals("2 cells not burned yet. Press Burn to ECU to keep them.", rig.pane.burnState.getText());
            assertEquals(1, notBurnedLines(rig), "said once");
            rig.context.publishTuneBurn(rig.ecu.working.clone());
            assertFalse(saysNotBurned(rig), rig.pane.liveState.getText() + " | " + rig.pane.sessionText());
        });
    }

    @Test
    void afterStopTheSessionLineCountsTheCellsThatStillWantAChange() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            Map<String, Double> veryLean = frame(METRIC, 2000, 50, 1.3, 1.0);
            rig.frames(veryLean, 1);
            rig.pane.start.doClick();
            rig.frames(veryLean, 20);
            rig.pane.start.doClick();
            // The live line says what changed; the session line what is left: the rear cell is at the session limit.
            // [tag:ve_changed_count] After Stop the cells' state, in the cell box's words.
            // words-4: "done", as the box ("Done - move on") and the legend say it.
            assertTrue(rig.pane.sessionText().startsWith("Now: Rear: 1 wants a change, 0 done, 0 checking, "
                + "0 collecting; Front: 0 want a change, 1 done"), rig.pane.sessionText());
            assertTrue(rig.pane.liveState.getText().startsWith("Stopped. This session: Rear: 1 cell changed"),
                rig.pane.liveState.getText());
        });
    }

    @Test
    void stopWithoutABurnSaysWhatToDoUntilTheStartingVeIsBack() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 6);
            rig.pane.start.doClick();
            // What a key cycle before the Burn does, from what the console knows: 8 % added at one cell per table.
            assertTrue(burnTip(rig).contains("Not burned yet: press Burn to ECU to keep it, or Restore starting VE. "
                + SINCE_CONNECT), burnTip(rig));
            assertEquals(1, notBurnedLines(rig), "said once");
            // The burned VE is the one from Start: back in the ECU, nothing needs a Burn.
            rig.pane.restore.doClick();
            rig.frames(lean(), 0.3);
            assertFalse(saysNotBurned(rig), rig.pane.liveState.getText() + " | " + rig.pane.sessionText());
        });
    }

    @Test
    void aPreviewAfterAStoppedSessionShowsWhatApplyWouldDo() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 12);
            rig.pane.start.doClick();
            VeTableView view = rig.pane.tableView;
            view.setView(VeTableCells.View.CHANGE);
            assertEquals("Fuel change since Start, %", view.caption.getText(), "after Stop the session shows");
            assertTrue(rig.pane.liveState.getText().startsWith("Stopped. This session: Rear: 1 cell changed"),
                rig.pane.liveState.getText());
            assertTrue(rig.pane.sessionText().startsWith("Now: Rear: 0 want a change, 1 done"),
                "said once: " + rig.pane.sessionText());

            // 8 % rich at another cell, in a preview: the views show the proposal, not the stopped session.
            rig.pane.preview.doClick();
            assertTrue(rig.pane.collect.isSelected());
            rig.frames(frame(METRIC, 3000, 70, 0.92, 1.0), VeAutotuneTestModel.FULL_FRAMES * 0.1 + 1);
            rig.pane.preview.doClick();
            rig.frames(frame(METRIC, 3000, 70, 0.92, 1.0), 0.5);
            VeCellProposal proposal = rig.pane.tableView.cells().source().proposal(REAR, 2, 2);
            assertTrue(proposal.newVe < proposal.oldVe, "the preview takes fuel out there");
            String change = view.textForUnitTest(REAR, VeTableCells.View.CHANGE, 2, 2);
            assertEquals(VeTableCells.changeText(proposal.offeredPercent), change);
            assertEquals("Fuel change Apply would make, %", view.caption.getText());
            assertEquals(VeTableCells.veText(proposal.newVe), view.textForUnitTest(REAR, VeTableCells.View.VE, 2, 2));
            String sentence = view.cells().sentence(REAR, 2, 2);
            assertTrue(sentence.contains("Apply takes out"), sentence);
            assertFalse(sentence.contains("so far"), sentence);
            assertTrue(rig.pane.sessionText().contains("would change"), rig.pane.sessionText());
            view.setView(VeTableCells.View.VE);
            assertEquals("VE after Apply", view.caption.getText());
        });
    }

    @Test
    void aTableTheSessionDoesNotWriteSaysSo() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            rig.pane.statusClock = () -> rig.time;
            rig.frames(lean(), 1);
            rig.choice = new boolean[]{false, true};
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            rig.frames(lean(), 12);
            assertEquals(50.0, rig.rear(1, 1), 1e-9, "the rear is not written");
            assertEquals(VeStatus.Level.IDLE, rig.pane.statusStrip.levelForUnitTest(REAR));
            assertEquals("not tuned in this session: Stop, then Start", rig.pane.statusStrip.textForUnitTest(REAR));
            assertEquals(VeStatus.Level.WORKING, rig.pane.statusStrip.levelForUnitTest(FRONT));
        });
    }

    @Test
    void aRefusalStaysOnScreenUntilTheNextActionAndHasLiveTuningsTitle() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 3);
            rig.pane.start.doClick();
            rig.pane.refresh();
            rig.context.tuneWriteSettings.setManual(true);
            rig.pane.start.doClick();
            String refusal = "Live tuning needs automatic writes. Switch Tuning to automatic write mode, then start.";
            assertEquals(refusal, last(rig.notes));
            assertEquals(VeLiveWindow.TITLE, rig.pane.refusalTitle());
            rig.frames(lean(), 2);
            String text = rig.pane.liveState.getText();
            assertTrue(text.startsWith(refusal), text);
            assertTrue(text.contains("Stopped. This session: Rear: "), "the state of the stopped session follows: " + text);
            rig.context.tuneWriteSettings.setManual(false);
            rig.pane.preview.doClick();
            assertFalse(rig.pane.liveState.getText().contains(refusal), rig.pane.liveState.getText());
        });
    }

    @Test
    void thePlansOwnRefusalIsWordedForTheMove() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            ConfigurationImage image = VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC));
            // Both cylinders on bank 1: bank 2's trims have no table.
            image.getContent()[142] = 0;
            Rig rig = new Rig(ini, image, new double[][][]{trims(0.0), trims(0.03)});
            rig.stopped();
            rig.pane.moveTrims.doClick();
            assertEquals(0, rig.ecu.edits);
            String refusal = last(rig.notes);
            assertTrue(refusal.startsWith("Bank 2 has learned trims but no VE table of its own"), refusal);
            assertFalse(refusal.contains("to apply"), refusal);
            assertTrue(refusal.endsWith("to move them. Nothing changed."), refusal);
            // Start does not move them: it counts what the ECU adds and goes on.
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            assertEquals(0, rig.ecu.edits);
        });
    }

    @Test
    void anEngineStartedWhileTheMoveWindowIsOpenIsRefused() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            double[][][] trims = {trims(0.04), trims(-0.02)};
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)), trims);
            rig.stopped();
            VeApplyWindow.Chooser chooser = rig.pane.moveChooser;
            rig.pane.moveChooser = (parent, initial, planFor) -> {
                // The operator starts the engine while the window is open.
                rig.frames(lean(), 0.3);
                return chooser.choose(parent, initial, planFor);
            };
            rig.pane.moveTrims.doClick();
            assertEquals(0, rig.ecu.edits);
            assertEquals(0, rig.ecu.resets);
            assertEquals("Stop the engine and leave the ignition on first.", last(rig.notes));
        });
    }

    /**
     * Start, the ticks and the trim reads run on the pane's one clock: when the reads fail, a leaner write waits and
     * the line says so; adding fuel goes on; leaner writes come back with the next good read.
     */
    @Test
    void failedTrimReadsHoldLeanerWritesAndTheLineSaysSo() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            double[][][] trims = {trims(-0.04), trims(-0.04)};
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)), trims);
            rig.time = 500;
            rig.pane.liveClock = () -> rig.time;
            Map<String, Double> rich = frame(METRIC, 2000, 50, 0.90, 0.90);
            rig.frames(rich, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            double[][] start = rearTable(rig);
            rig.ecu.readWorks = false;
            rig.frames(rich, 20);
            assertTrue(rig.pane.liveState.getText().contains("Trims not read for"), rig.pane.liveState.getText());
            assertEquals(0, leaner(start, rearTable(rig)), "no fuel is taken out without a fresh trim read");

            rig.ecu.readWorks = true;
            rig.frames(rich, 20);
            assertFalse(rig.pane.liveState.getText().contains("Trims not read"), rig.pane.liveState.getText());
            assertTrue(leaner(start, rearTable(rig)) > 0, "leaner writes go on after a good read");
        });
    }

    /**
     * [tag:ve_trim_floor] What switching the ignition off before Burn undoes is counted against the VE the ECU's
     * flash holds, not against this session's Start: a second session without a Burn that writes nothing still says
     * the first one's changes, and the sentence shows while a session runs too.
     */
    @Test
    void theKeyCycleSentenceCountsAgainstTheBurnedVe() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 6);
            assertTrue(burnTip(rig).contains(SINCE_CONNECT), "while it runs: " + burnTip(rig));
            rig.pane.start.doClick();
            rig.pane.refresh();
            // A second session that writes nothing: the engine idles elsewhere, with no data.
            Map<String, Double> elsewhere = frame(METRIC, 4000, 90, 1.0, 1.0);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.frames(elsewhere, 2);
            rig.pane.start.doClick();
            assertTrue(burnTip(rig).contains(SINCE_CONNECT), burnTip(rig));
            // Burned: nothing is undone any more.
            rig.context.publishTuneBurn(rig.ecu.working.clone());
            assertFalse(burnTip(rig).contains("Switching the ignition off"), burnTip(rig));
            assertEquals(VeAutotunePane.BURNED, rig.pane.burnState.getText());
            // After a Burn seen on this connection the count is against that Burn, and nothing older is unknown.
            Map<String, Double> other = frame(METRIC, 3000, 70, 1.08, 1.08);
            rig.frames(other, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.frames(other, 6);
            rig.pane.start.doClick();
            assertTrue(burnTip(rig).contains("Switching the ignition off before Burn puts the burned VE "
                + "back in 2 cells (this and earlier sessions), up to "), burnTip(rig));
            assertFalse(burnTip(rig).contains("since the console connected"), burnTip(rig));
        });
    }

    /**
     * Rule 3: a console started again on an ECU that still runs unburned live changes reads them as its VE at connect;
     * it cannot know them, so what a key cycle undoes is said as the changes since it connected and any older unburned
     * change.
     */
    @Test
    void afterAConsoleRestartTheKeyCycleSentenceSaysWhatItCannotKnow() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig first = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            first.frames(lean(), 1);
            first.pane.start.doClick();
            first.frames(lean(), 6);
            first.pane.start.doClick();
            // Not burned; the console restarts with the ECU powered: its RAM holds the live changes.
            Rig next = new Rig(ini, first.ecu.working.clone(), null);
            Map<String, Double> other = frame(METRIC, 3000, 70, 1.08, 1.08);
            next.frames(other, 1);
            next.pane.start.doClick();
            assertTrue(next.pane.liveActive(), next.notes.toString());
            next.frames(other, 6);
            next.pane.start.doClick();
            String text = burnTip(next);
            assertTrue(text.contains("(changed since the console connected)"), text);
            assertTrue(text.contains(", and undoes any older unburned change."), text);
        });
    }

    /** [tag:ve_warning_rows_text] The load of the table's first warning row, as the texts name it: "75 kPa". */
    static String firstWarningLoad(VeAutotune tune, VeLimits limits) {
        boolean[] rows = tune.warningRows(limits);
        for (int row = 0; row < rows.length; row++) {
            if (rows[row]) {
                return VeLimits.number(tune.ve.y[row], tune.ve.yRatio) + " " + tune.loadUnit;
            }
        }
        return "";
    }

    /** What a key cycle undoes after two live writes, counted against the VE read when the console connected. */
    private static final String SINCE_CONNECT = "Switching the ignition off before Burn puts back the VE read at "
        + "connect in 2 cells (changed since the console connected), up to 7.4 % less fuel where fuel was added, and "
        + "undoes any older unburned change.";

    @Test
    void keyCycleSentenceShapes() {
        assertNull(VeAutotunePane.keyCycle(0, 0.1, false, false));
        assertEquals("Switching the ignition off before Burn brings back the old VE at 3 cells; where the ECU already "
            + "saved the cleared trims, they get up to 9.1 % less fuel.", VeAutotunePane.keyCycle(3, 0.1, true, false));
        assertEquals("Switching the ignition off before Burn puts the burned VE back in 1 cell (this and earlier "
            + "sessions).", VeAutotunePane.keyCycle(1, 0, false, false));
    }

    /**
     * [tag:ve_trim_floor] Each table's floor counts its own bank's trims (rear veTable = bank 1, front ve2Table =
     * bank 2): with -10 % on the rear and none on the front, the rear's cell is held after one leaner step and the
     * front's goes on.
     */
    @Test
    void eachTableCountsItsOwnBanksTrims() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                new double[][][]{trims(-0.10), trims(0)});
            rig.ecu.running = true;
            Map<String, Double> rich = frame(METRIC, 2000, 50, 0.90, 0.90);
            rig.frames(rich, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.frames(rich, 30);
            VeCellProposal rear = rig.pane.writer.session.proposal(0, 1, 1);
            VeCellProposal front = rig.pane.writer.session.proposal(1, 1, 1);
            assertEquals(VeCellProposal.TrimHold.HELD, rear.trimHold, rig.pane.liveState.getText());
            assertEquals(-0.10, rear.holdingTrim, 1e-9);
            assertEquals(VeCellProposal.TrimHold.NONE, front.trimHold);
            assertEquals(50 * 0.95, rig.rear(1, 1), 0.15, "one leaner step under the rear's trim");
            double frontVe = VeOldLimits.tune(new VeAutotune(ini, rig.ecu.ram,
                ini.getVeAnalyzeMaps().get(1))).ve.values[1][1];
            assertTrue(frontVe < VeAutotuneTestModel.FRONT_VE * 0.95 - 0.05, "the front goes past one step: " + frontVe);
        });
    }

    /**
     * [tag:ve_trim_floor] Adding fuel never waits for a trim read: in one batch a richer cell goes out while a leaner
     * one waits for the trims, and no trim read is asked for in a tick that writes fuel in or while a write is on its
     * way, so that it never goes out ahead of that write on the link. A read already on the link when an upload
     * becomes due gives way ({@link #aTrimReadOnTheLinkGivesWayToAnUploadThatWaits}).
     */
    @Test
    void noTrimReadGoesOutInATickThatWritesOrWhileAWriteIsOnItsWay() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                new double[][][]{trims(-0.04), trims(-0.04)});
            rig.ecu.running = true;
            // Rear lean: its richer write is due again and again; front rich: its leaner write wants trims.
            Map<String, Double> mixed = frame(METRIC, 2000, 50, 1.08, 0.90);
            // The reads fail, so the front's leaner write wants one every half second all along.
            rig.ecu.readWorks = false;
            rig.frames(mixed, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.frames(mixed, 40);
            List<String> reads = new ArrayList<>();
            for (int i = 1; i < rig.events.size(); i++) {
                String event = rig.events.get(i);
                String before = rig.events.get(i - 1);
                if (event.startsWith("richer@") && before.startsWith("read@")
                        && event.substring(7).equals(before.substring(5))) {
                    reads.add(before + " " + event);
                }
            }
            assertTrue(reads.isEmpty(), "a trim read went ahead of a richer write in the same tick: " + reads);
            assertTrue(rig.events.stream().anyMatch(e -> e.startsWith("richer@")), rig.events.toString());
            assertTrue(rig.events.stream().anyMatch(e -> e.startsWith("read@")), rig.events.toString());

            // A write on its way to the ECU (Tuning has the edit, the upload is not through): no read is asked for
            // until the ECU holds it, as it would queue ahead of the upload.
            Rig slow = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                new double[][][]{trims(-0.04), trims(-0.04)});
            slow.ecu.running = true;
            slow.ecu.readWorks = false;
            slow.frames(mixed, 1);
            slow.pane.start.doClick();
            slow.ecu.upload = false;
            for (int i = 0; i < 400 && slow.events.stream().noneMatch(e -> e.startsWith("richer@")); i++) {
                slow.frames(mixed, VeAutotunePane.TEST_FRAME_SECONDS);
            }
            assertTrue(slow.events.stream().anyMatch(e -> e.startsWith("richer@")), slow.events.toString());
            int before = slow.events.size();
            slow.frames(mixed, 2);
            assertTrue(slow.events.subList(before, slow.events.size()).stream().noneMatch(e -> e.startsWith("read@")),
                slow.events.subList(before, slow.events.size()).toString());

            // Reads fail: the rear still gets its fuel, the front takes none out.
            Rig failing = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                new double[][][]{trims(-0.04), trims(-0.04)});
            failing.ecu.running = true;
            failing.ecu.readWorks = false;
            failing.frames(mixed, 1);
            failing.pane.start.doClick();
            failing.frames(mixed, 10);
            double front = VeOldLimits.tune(new VeAutotune(ini, failing.ecu.ram,
                ini.getVeAnalyzeMaps().get(1))).ve.values[1][1];
            assertTrue(failing.rear(1, 1) > 50 + 0.05, "the rear got fuel: " + failing.rear(1, 1));
            assertTrue(front >= VeAutotuneTestModel.FRONT_VE - 1e-9, "the front took none out: " + front);
        });
    }

    /**
     * [tag:ve_trim_other_load] With a VE override on another load than the trims, a trim cell belongs to another
     * operating point, so no read counts; the trim the ECU applied to the cell's readings does: a rich cell gets its
     * leaner write, and nothing says that fuel is only added.
     */
    @Test
    void aVeOnAnotherLoadThanTheTrimsTakesFuelOutByTheAppliedTrim() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, otherLoad(ini), new double[][][]{trims(-0.10), trims(-0.10)});
            rig.ecu.running = true;
            Map<String, Double> rich = applied(frame(METRIC, 2000, 50, 0.90, 0.90), -3);
            rig.frames(rich, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            double[][] start = rearTable(rig);
            rig.frames(rich, 20);
            assertTrue(leaner(start, rearTable(rig)) > 0, "fuel is taken out: " + rig.events);
            assertFalse(rig.pane.liveState.getText().contains(VeAutotunePane.TRIMS_OTHER_LOAD),
                rig.pane.liveState.getText());
            VeTableCells cells = VeTestCells.of(rig.pane.writer.session, VeOldLimits.LIMITS);
            VeCellProposal cell = rig.pane.writer.session.proposal(0, 1, 1);
            assertNotEquals(VeCellProposal.TrimHold.MISMATCH, cell.trimHold);
            assertNotEquals(VeCockpit.TRIMS_MISMATCH, VeCockpit.cellStatus(cells.source(), 0, 1, 1).text);
            // While fuel is taken out the line carries no trims sentence: long past the time an unread trim is said,
            // with the reads answered and then failing.
            assertTrue(rig.time > VeLiveSession.TRIM_UNREAD_SAY_SECONDS + 1);
            assertNoTrimsSentence(rig);
            rig.ecu.readWorks = false;
            rig.frames(rich, VeAutotunePane.LIVE_TRIM_SECONDS + VeLiveSession.TRIM_UNREAD_SAY_SECONDS + 2);
            assertTrue(rig.events.stream().anyMatch(e -> e.startsWith("read@")), "a read failed: " + rig.events);
            assertNoTrimsSentence(rig);
        });
    }

    /** [tag:ve_trim_other_load] The live line and {@link VeAutotunePane#trimsUnread} say nothing about the trims. */
    private static void assertNoTrimsSentence(Rig rig) {
        String line = rig.pane.liveState.getText();
        assertFalse(line.contains("Trims not read"), line);
        assertFalse(line.contains(VeAutotunePane.TRIMS_OTHER_LOAD), line);
        assertNull(VeAutotunePane.trimsUnread(rig.pane.writer.session, true));
        assertNull(VeAutotunePane.trimsUnread(rig.pane.writer.session, false));
    }

    /**
     * [tag:ve_trim_other_load] A held cell (applied trim -20 %) on a tune whose ECU learns no trims: whether the ECU
     * gives the trim back is the table's fact as the pane hands it to the session at every read, so the cell says the
     * VE stays one step ahead, not that it follows.
     */
    @Test
    void aHeldCellOnAnotherLoadWithoutTrimLearningSaysTheTrimStays() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.suspendSettingsIni();
        SwingUtilities.invokeAndWait(() -> {
            ConfigurationImage image = VeAutotuneTestModel.suspendSettings(otherLoad(ini), false, true, false, 0,
                false);
            Rig rig = new Rig(ini, image, new double[][][]{trims(-0.20), trims(-0.20)});
            rig.ecu.running = true;
            // The trim takes 20 % out, so the cylinder reads lean; with the trim counted the cell needs 4 % less.
            Map<String, Double> rich = applied(frame(METRIC, 2000, 50, 0.96 / 0.80, 0.96 / 0.80), -20);
            rig.frames(rich, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            double[][] start = rearTable(rig);
            rig.frames(rich, 20);
            assertTrue(rig.events.stream().anyMatch(e -> e.startsWith("read@")), rig.events.toString());
            assertEquals(0, leaner(start, rearTable(rig)), "held: " + rig.events);
            VeCellProposal cell = rig.pane.writer.session.proposal(0, 1, 1);
            assertEquals(VeCellProposal.TrimHold.HELD, cell.trimHold);
            VeTableCells cells = VeTestCells.of(rig.pane.writer.session, VeOldLimits.LIMITS);
            assertEquals("Held: the ECU's trim already takes 20 % out here. " + VeTableCells.TRIM_STAYS_OTHER_LOAD,
                cells.sentence(0, 1, 1));
            assertNoTrimsSentence(rig);
        });
    }

    /**
     * [tag:ve_trim_other_load] The session knows from the tune at Start that its tables are on another load, read or
     * not: with the Start read failing, and then with every later read never answering, a rich cell still gets its
     * leaner write, no read is asked for by it in the seconds before the first read the ECU's trim learning wants, and
     * the line says nothing about unread trims.
     */
    @Test
    void onAnotherLoadAFailedStartReadStillTakesFuelOut() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        for (boolean answers : new boolean[]{true, false}) {
            SwingUtilities.invokeAndWait(() -> {
                Rig rig = new Rig(ini, otherLoad(ini), new double[][][]{trims(-0.10), trims(-0.10)});
                rig.ecu.running = true;
                rig.ecu.readWorks = false;
                // Live reads stay on the link, never answered.
                rig.ecu.holdReads = !answers;
                Map<String, Double> rich = applied(frame(METRIC, 2000, 50, 0.90, 0.90), -3);
                rig.frames(rich, 1);
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive(), rig.notes.toString());
                String what = answers ? "reads fail: " : "reads never answer: ";
                double[][] start = rearTable(rig);
                int before = rig.events.size();
                rig.frames(rich, VeAutotunePane.LIVE_TRIM_SECONDS - 1);
                List<String> during = rig.events.subList(before, rig.events.size());
                assertTrue(during.stream().noneMatch(e -> e.startsWith("read@")), what + during);
                assertNoTrimsSentence(rig);
                rig.frames(rich, 15);
                assertTrue(leaner(start, rearTable(rig)) > 0, what + "fuel is taken out: " + rig.events);
                assertNotEquals(VeCellProposal.TrimHold.MISMATCH, rig.pane.writer.session.proposal(0, 1, 1).trimHold);
                assertNoTrimsSentence(rig);
            });
        }
    }

    /** veOverrideMode = TPS with speed density: the VE on throttle, the trims on MAP. */
    private static ConfigurationImage otherLoad(IniFileModel ini) {
        ConfigurationImage image = VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC));
        image.getContent()[138] = 2;
        assertFalse(VeLtftTrims.veUsesFuelingLoad(ini, image));
        return image;
    }

    /** The frame with the ECU applying this long-term trim (percent) to both cylinders. */
    private static Map<String, Double> applied(Map<String, Double> frame, double percent) {
        Map<String, Double> copy = new HashMap<>(frame);
        copy.put("ltftCorrecting", 1.0);
        copy.put("ltftCorrection1", percent);
        copy.put("ltftCorrection2", percent);
        return copy;
    }

    /**
     * [tag:ve_trim_other_load] The same tune with an INI that does not report the trim the ECU applies: nothing counts
     * the trim, so no fuel is taken out, and the line and the cell say why, as before.
     */
    @Test
    void aVeOnAnotherLoadWithoutTheAppliedTrimTakesNoFuelOut() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.noAppliedTrimIni();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, otherLoad(ini), new double[][][]{trims(-0.10), trims(-0.10)});
            rig.ecu.running = true;
            Map<String, Double> rich = applied(frame(METRIC, 2000, 50, 0.90, 0.90), -3);
            rig.frames(rich, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            double[][] start = rearTable(rig);
            rig.frames(rich, 20);
            assertEquals(0, leaner(start, rearTable(rig)), "no fuel is taken out");
            assertTrue(rig.pane.liveState.getText().contains(VeAutotunePane.TRIMS_OTHER_LOAD),
                rig.pane.liveState.getText());
            // The cell says that no read will ever count here, not that it waits for one.
            VeTableCells cells = VeTestCells.of(rig.pane.writer.session, VeOldLimits.LIMITS);
            VeCellProposal cell = rig.pane.writer.session.proposal(0, 1, 1);
            assertEquals(VeCellProposal.TrimHold.MISMATCH, cell.trimHold);
            assertTrue(cells.sentence(0, 1, 1).contains("the ECU's learned trims do not match this table's cells"),
                cells.sentence(0, 1, 1));
            assertFalse(cells.sentence(0, 1, 1).contains("until the ECU's learned trims are read"),
                cells.sentence(0, 1, 1));
            assertEquals(VeCockpit.TRIMS_MISMATCH, VeCockpit.cellStatus(cells.source(), 0, 1, 1).text);
        });
    }

    /**
     * The tables' load in percent (a VE override on TPS) with the default limits, which name no high load: the Start
     * window's text names where high load starts, "from 70 %", and that text with its unit never reaches the format
     * pattern: pressing Start opens the Start window, and live tuning starts.
     */
    @Test
    void onAnotherLoadInPercentWithTheDefaultLimitsStartOpensTheStartWindow() throws Exception,
            IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.percentLoadIni();
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            VeLimits.DEFAULTS.save(settings);
            Rig rig = new Rig(ini, otherLoad(ini), new double[][][]{trims(-0.10), trims(-0.10)}, settings);
            assertEquals(VeLimits.DEFAULTS, rig.pane.limits);
            assertEquals("from 70 %", rig.pane.tunesForUnitTest().get(0).highLoadFrom(rig.pane.limits));
            rig.ecu.running = true;
            rig.frames(applied(frame(METRIC, 2000, 50, 0.90, 0.90), -3), 1);
            rig.pane.start.doClick();
            assertNotNull(rig.windowText, "the Start window opens");
            assertTrue(rig.windowText.contains("so a high-load cell (from 70 %) can get up to 50 % richer per update "
                + "and 50 % richer per session from a false reading."), rig.windowText);
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
        });
    }

    /**
     * [tag:ve_trim_other_load] On a VE override no leaner write waits for a trim read, so none asks for one: in the
     * seconds before the first read the ECU's trim learning would want ({@link VeAutotunePane#LIVE_TRIM_SECONDS}), no
     * read goes out while rich cells wait or are written, with and without the applied trim in the INI.
     */
    @Test
    void onAnotherLoadNoTrimReadIsAskedForByALeanerWrite() throws Exception, IniParsingException {
        for (IniFileModel ini : new IniFileModel[]{VeAutotuneTestModel.ini(), VeAutotuneTestModel.noAppliedTrimIni()}) {
            SwingUtilities.invokeAndWait(() -> {
                Rig rig = new Rig(ini, otherLoad(ini), new double[][][]{trims(-0.10), trims(-0.10)});
                rig.ecu.running = true;
                Map<String, Double> rich = applied(frame(METRIC, 2000, 50, 0.90, 0.90), -3);
                rig.frames(rich, 1);
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive(), rig.notes.toString());
                int before = rig.events.size();
                rig.frames(rich, VeAutotunePane.LIVE_TRIM_SECONDS - 1);
                List<String> during = rig.events.subList(before, rig.events.size());
                assertTrue(during.stream().noneMatch(e -> e.startsWith("read@")), during.toString());
            });
        }
    }

    /**
     * [tag:ve_trim_floor] Trims of another shape than the VE tables never count: no fuel is taken out, the line names
     * the tables and says why, without blaming the connection, and fuel is still added.
     */
    @Test
    void trimsThatDoNotFitTheTablesTakeNoFuelOutAndAreSaid() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            double[][][] small = {{{-0.10, -0.10}, {-0.10, -0.10}}, {{-0.10, -0.10}, {-0.10, -0.10}}};
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)), small);
            rig.ecu.running = true;
            Map<String, Double> mixed = frame(METRIC, 2000, 50, 1.08, 0.90);
            rig.frames(mixed, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            double front = VeOldLimits.tune(new VeAutotune(ini, rig.ecu.ram,
                ini.getVeAnalyzeMaps().get(1))).ve.values[1][1];
            rig.frames(mixed, 20);
            String line = rig.pane.liveState.getText();
            assertTrue(line.startsWith(String.format(VeAutotunePane.TRIMS_NO_FIT, "Rear and Front")), line);
            assertFalse(line.contains("did not answer"), line);
            assertTrue(rig.rear(1, 1) > 50 + 0.05, "the rear got fuel: " + rig.rear(1, 1));
            double frontNow = VeOldLimits.tune(new VeAutotune(ini, rig.ecu.ram,
                ini.getVeAnalyzeMaps().get(1))).ve.values[1][1];
            assertTrue(frontNow >= front - 1e-9, "the front took none out: " + frontNow);
        });
    }

    /**
     * [tag:ve_trim_floor] A trim read still on the link when a VE upload becomes due gives way before its next piece:
     * at every richer write that comes while a read is held on the link, that read is told to give way, and its answer
     * then counts as neither a read nor a failure.
     */
    @Test
    void aTrimReadOnTheLinkGivesWayToAnUploadThatWaits() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                new double[][][]{trims(-0.04), trims(-0.04)});
            rig.ecu.running = true;
            Map<String, Double> mixed = frame(METRIC, 2000, 50, 1.08, 0.90);
            rig.frames(mixed, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.ecu.holdReads = true;
            int overlaps = 0;
            // A slow link: a read stays on it until an upload comes (or the pane gives it up and asks again).
            for (int i = 0; i < 1500; i++) {
                int before = rig.events.size();
                boolean held = rig.ecu.heldRead != null;
                rig.frames(mixed, VeAutotunePane.TEST_FRAME_SECONDS);
                boolean richer = rig.events.subList(before, rig.events.size()).stream()
                    .anyMatch(e -> e.startsWith("richer@"));
                if (held && richer) {
                    overlaps++;
                    assertTrue(rig.ecu.heldGiveWay.getAsBoolean(), "a richer write queued behind a read at "
                        + rig.time);
                    rig.ecu.answerHeldRead();
                    assertFalse(rig.pane.liveState.getText().contains("did not answer"),
                        rig.pane.liveState.getText());
                }
            }
            assertTrue(overlaps > 0, "a richer write came while a read was on the link: " + rig.events);
        });
    }

    /**
     * [tag:ve_trim_floor] A Start whose trim read failed, or came while the ECU still loads its stored trims, goes
     * live and its window says the trims could not be read and that only fuel is added until they are.
     */
    @Test
    void theStartWindowSaysWhenTheTrimsCouldNotBeRead() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            for (boolean loading : new boolean[]{false, true}) {
                Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                    new double[][][]{trims(-0.04), trims(-0.04)});
                rig.ecu.running = true;
                Map<String, Double> frame = lean();
                if (loading) {
                    frame.put(VeLtftTrims.LOAD_PENDING, 1.0);
                } else {
                    rig.ecu.readWorks = false;
                }
                rig.frames(frame, 1);
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive(), "loading " + loading + ": " + rig.notes);
                assertTrue(rig.windowText.contains(VeLiveWindow.TRIMS_UNREAD), rig.windowText);
                assertFalse(rig.windowText.contains(VeLiveWindow.TRIMS_STAY), rig.windowText);
            }
        });
    }

    /**
     * The Start window tells a tuner what to do about trims learned on the road only before the first session on this
     * connection; after one, the trims are mostly the ECU's answer to live tuning and the window says to leave them.
     */
    @Test
    void afterASessionTheStartWindowSaysToLeaveTheTrims() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                new double[][][]{trims(-0.04), trims(-0.04)});
            rig.ecu.running = true;
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            assertTrue(rig.windowText.contains(VeLiveWindow.TRIMS_ROAD), rig.windowText);
            assertFalse(rig.windowText.contains(VeLiveWindow.TRIMS_LEAVE), rig.windowText);
            rig.frames(lean(), 2);
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            // The refresh timer's ticks, which the rig's frames leave out: they take in the VE of live tuning's newest
            // write, which no tick saw before Stop.
            rig.pane.refresh();
            rig.frames(lean(), 1);
            rig.pane.refresh();
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            assertTrue(rig.windowText.contains(VeLiveWindow.TRIMS_LEAVE), rig.windowText);
            assertFalse(rig.windowText.contains(VeLiveWindow.TRIMS_ROAD), rig.windowText);
        });
    }

    /**
     * Brief test 4a at the pane: with learned trims and the engine running, five Stop / Start cycles each go live at
     * once, without a question, a refusal or a request to stop the engine, and nothing moves or clears a trim.
     */
    @Test
    void fiveStopStartCyclesWithTrimsNeverAskForAnEngineStop() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                new double[][][]{trims(0.04), trims(-0.02)});
            rig.ecu.running = true;
            rig.frames(lean(), 1);
            for (int cycle = 0; cycle < 5; cycle++) {
                rig.confirmText = null;
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive(), "cycle " + cycle + ": " + rig.notes);
                assertNull(rig.confirmText, "cycle " + cycle);
                rig.frames(lean(), 4);
                rig.pane.start.doClick();
                assertFalse(rig.pane.liveActive());
                rig.pane.refresh();
                rig.frames(lean(), 1);
            }
            assertTrue(rig.notes.isEmpty(), rig.notes.toString());
            assertFalse(rig.pane.liveState.getText().toLowerCase(java.util.Locale.ROOT).contains("stop the engine"),
                rig.pane.liveState.getText());
            assertEquals(0, rig.ecu.resets);
            assertNull(rig.pane.sequence);
        });
    }

    /**
     * Start owes no move: when the trims cannot be read the session starts anyway and takes no fuel out until a read
     * comes; trims still loading need no wait either.
     */
    @Test
    void aStartThatOwesNoMoveDoesNotWaitForTheTrims() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                new double[][][]{trims(-0.04), trims(-0.04)});
            rig.ecu.running = true;
            rig.ecu.readWorks = false;
            Map<String, Double> rich = frame(METRIC, 2000, 50, 0.90, 0.90);
            rig.frames(rich, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            double[][] start = rearTable(rig);
            rig.frames(rich, 10);
            assertEquals(0, leaner(start, rearTable(rig)), "no fuel is taken out without a read");
        });
    }

    private static double[][] rearTable(Rig rig) {
        Double[][] values = VeOldLimits.tune(new VeAutotune(rig.ini, rig.ecu.ram,
            rig.ini.getVeAnalyzeMaps().get(0))).ve.values;
        double[][] copy = new double[values.length][];
        for (int r = 0; r < values.length; r++) {
            copy[r] = new double[values[r].length];
            for (int c = 0; c < values[r].length; c++) {
                copy[r][c] = values[r][c];
            }
        }
        return copy;
    }

    private static int leaner(double[][] before, double[][] after) {
        int count = 0;
        for (int r = 0; r < before.length; r++) {
            for (int c = 0; c < before[r].length; c++) {
                if (after[r][c] < before[r][c] - 1e-9) {
                    count++;
                }
            }
        }
        return count;
    }

    @Test
    void moveTrimsRunsOnlyWithTheEngineStoppedAndStartIsNeverWhatOffersIt() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            double[][][] trims = {trims(0.04), trims(-0.02)};
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)), trims);
            rig.frames(lean(), 1);
            // Restore shows only once there was a session: before, it could never run.
            assertFalse(rig.pane.restore.isVisible());
            assertTrue(rig.pane.moveTrims.isVisible(), "the ECU has trims to move");
            // The engine runs: Move trims is disabled and says why; no line asks to stop the engine for Start.
            assertFalse(rig.pane.moveTrims.isEnabled());
            assertTrue(rig.pane.moveTrims.getToolTipText().contains("Stop the engine"),
                rig.pane.moveTrims.getToolTipText());
            assertTrue(rig.pane.moveTrims.getToolTipText().contains("before live tuning for trims learned on the "
                + "road"), rig.pane.moveTrims.getToolTipText());
            assertNotEquals(VeAutotunePane.STOP_ENGINE, rig.pane.cylinderLine(0).text);
            assertTrue(rig.pane.checklist().stream().noneMatch(item -> item.text.contains("trims")),
                rig.pane.checklist().toString());
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            assertNull(rig.moveText, "Start never opens the move");
            assertFalse(rig.pane.moveTrims.isEnabled(), "not while live tuning runs");
            assertFalse(rig.pane.moveTrims.isVisible(), "hidden while live tuning runs, so the row keeps one line");
            rig.pane.start.doClick();

            rig.stopped();
            rig.pane.refresh();
            assertTrue(rig.pane.moveTrims.isVisible());
            assertTrue(rig.pane.moveTrims.isEnabled(), rig.pane.moveTrims.getToolTipText());
            rig.pane.moveTrims.doClick();
            assertNotNull(rig.moveText);
            assertEquals(1, rig.ecu.resets);
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            assertFalse(rig.pane.liveActive(), "the move starts no live tuning");
            // 50 x 1.04 everywhere: the trims are in the VE, nothing else learned.
            assertEquals(52.0, rig.rear(3, 4), 1e-9);
            rig.pane.refresh();
            assertFalse(rig.pane.moveTrims.isEnabled(), "no trims left to move");
            assertFalse(rig.pane.moveTrims.isVisible(), "and then hidden, so the row keeps one line");
            assertTrue(rig.pane.restore.isVisible(), "a session ran");
        });
    }

    /** A Move trims stopped by an engine start says to press Move trims or Apply to ECU again, not only Apply. */
    @Test
    void aMoveTrimsStoppedByTheEngineNamesMoveTrims() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                new double[][][]{trims(0.04), trims(-0.02)});
            rig.stopped();
            rig.pane.refresh();
            // The upload stays on its way, so the move waits; meanwhile the engine starts.
            rig.ecu.upload = false;
            rig.pane.moveTrims.doClick();
            assertTrue(rig.pane.sequence.busy(), rig.pane.applyState.getText());
            rig.ecu.running = true;
            rig.frames(lean(), 1);
            String text = rig.pane.applyState.getText();
            assertTrue(text.contains("Stop the engine, leave the ignition on and press " + VeApplySequence.MOVE_OR_APPLY
                + " again to finish."), text);
        });
    }

    /** Trims at 90 kPa (high load): -12 % in every rear cell; elsewhere +4 % rear, -2 % front. */
    private static double[][][] highLoadTrims() {
        double[][][] trims = {trims(0.04), trims(-0.02)};
        java.util.Arrays.fill(trims[0][3], -0.12);
        return trims;
    }

    /**
     * [tag:ve_trim_left_out] Move trims leaves the large negative high-load trims out by default and says what those
     * cells gain; ticked, it folds them too. Positive trims are always folded.
     */
    @Test
    void moveTrimsLeavesLargeNegativeHighLoadTrimsOutUnlessTicked() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        for (boolean fold : new boolean[]{false, true}) {
            SwingUtilities.invokeAndWait(() -> {
                Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                    highLoadTrims());
                rig.fold = fold;
                rig.stopped();
                rig.pane.moveTrims.doClick();
                assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
                assertEquals(1, rig.ecu.resets);
                assertTrue(rig.moveText.contains("5 cells at high load have a negative trim of 10 % or more"),
                    rig.moveText);
                // Where they are and the largest of them, in both states of the tick.
                assertTrue(rig.moveText.contains("or at the ECU's limit: 90 kPa, 1000-5000 rpm; largest -12 % in "
                    + "the rear table at 1000 rpm / 90 kPa (that cell gets 13.6 % more fuel)"), rig.moveText);
                assertTrue(rig.moveText.contains(fold ? "Ticked: these trims, up to -12 %, are moved into the VE too"
                    : "they get up to 13.6 % more fuel"), rig.moveText);
                assertTrue(rig.moveText.contains("the fuel stays as it is, except the cells left out below."),
                    rig.moveText);
                assertTrue(rig.moveText.contains(VeAutotunePane.MOVE_WHEN), "when to use it comes first");
                if (!fold) {
                    // Done: said once, with the cells left out to tune live; the Burn is the not-burned line's.
                    assertEquals(VeApplySequence.MOVED_ONLY + " 5 high-load cells kept their VE and now get up to "
                        + "13.6 % more fuel: tune them live. " + VeApplySequence.UNDO_OLD_VE,
                        rig.pane.applyState.getText());
                }
                assertEquals(fold ? 44.0 : 50.0, rig.rear(3, 0), 1e-9);
                assertEquals(52.0, rig.rear(1, 1), 1e-9, "a positive trim is folded");
            });
        }
    }

    /** The Apply window carries the same fold, unticked by default. */
    @Test
    void applyLeavesLargeNegativeHighLoadTrimsOutByDefault() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                highLoadTrims());
            boolean[][] seen = new boolean[1][];
            String[] leftOut = new String[1];
            rig.pane.chooser = (parent, initial, planFor) -> {
                seen[0] = initial.clone();
                leftOut[0] = VeApplyWindow.leftOutFor(initial, 2, planFor);
                return initial;
            };
            VeAutotuneTestModel.collect(rig.pane, lean(), VeAutotuneTestModel.FULL_FRAMES);
            rig.pane.collect.setSelected(false);
            rig.stopped();
            rig.pane.apply.doClick();
            assertArrayEquals(new boolean[]{true, true, false}, seen[0], "both tables, no fold");
            assertNotNull(leftOut[0]);
            assertTrue(leftOut[0].contains("Tick the box"), leftOut[0]);
            rig.stopped();
            assertEquals(50.0, rig.rear(3, 0), 1e-9);
        });
    }

    @Test
    void moveTrimsIsDisabledWithoutTrimsOrConnectionOrInAManualOrRemoteSession() throws Exception,
            IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig none = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                new double[][][]{trims(0), trims(0)});
            none.stopped();
            none.pane.refresh();
            assertFalse(none.pane.moveTrims.isEnabled());
            assertEquals("The ECU has no learned trims to move.", none.pane.moveTrimsBlocked());
            Rig off = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            off.stopped();
            assertFalse(off.pane.moveTrims.isEnabled(), "the ECU does not add trims");
            Rig manual = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                new double[][][]{trims(0.04), trims(-0.02)});
            manual.stopped();
            manual.context.tuneWriteSettings.setManual(true);
            manual.pane.refresh();
            manual.stopped();
            assertFalse(manual.pane.moveTrims.isEnabled());
            assertTrue(manual.pane.moveTrimsBlocked().contains("then move them"), manual.pane.moveTrimsBlocked());
        });
    }

    @Test
    void withANegativeTrimTheMoveEndsOnTheFinalVeAfterTheSecondWrite() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            double[][][] trims = {trims(0.04), trims(-0.02)};
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)), trims);
            // Uploads arrive only when the test says so.
            rig.ecu.upload = false;
            rig.stopped();
            rig.pane.moveTrims.doClick();
            rig.ecu.write();
            rig.stopped();
            // The trims are cleared on the in-between VE: the front keeps 60 until the rest is written.
            assertEquals(1, rig.ecu.resets);
            assertEquals(VeApplySequence.Phase.SENDING, rig.pane.sequence.phase());
            assertEquals(60.0, front(rig, ini), 1e-9);
            assertEquals("Moving the learned trims into the VE: sending the new VE.", rig.pane.applyState.getText());
            rig.ecu.write();
            rig.stopped();
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase());
            assertEquals(58.8, front(rig, ini), 1e-9);
            assertEquals(52.0, rig.rear(3, 4), 1e-9);
            // A session started now starts from the final tables, and the second write is no hand edit.
            rig.ecu.upload = true;
            rig.ecu.write();
            rig.pane.refresh();
            assertArrayEquals(rig.ecu.working.getContent(), rig.ecu.ram.getContent(), "the ECU runs the working tune");
            rig.stopped();
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            assertTrue(rig.pane.writer.session.holdsStart(rig.ecu.working));
            assertFalse(rig.pane.dataState.getText().contains("edited in Tuning"), rig.pane.dataState.getText());
        });
    }

    private static double front(Rig rig, IniFileModel ini) {
        return VeOldLimits.tune(new VeAutotune(ini, rig.ecu.ram, ini.getVeAnalyzeMaps().get(1))).ve.values[3][4];
    }

    @Test
    void trimsStillLoadingOrNotShownYetDoNotStopStart() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            double[][][] none = {trims(0), trims(0)};
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)), none);
            Map<String, Double> pending = lean();
            pending.put(VeLtftTrims.LOAD_PENDING, 1.0);
            rig.frames(pending, 1);
            // A Start that owes no move does not wait: the session counts the trims once they are loaded.
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());

            // The wait for the stored trims timed out and nothing shows them yet: nothing is asked either.
            rig.frames(gaveUp(lean()), 0.5);
            rig.confirmAnswer = false;
            rig.pane.start.doClick();
            assertNull(rig.confirmText);
            assertTrue(rig.notes.isEmpty(), rig.notes.toString());
            assertTrue(rig.pane.liveActive());
        });
    }

    @Test
    void trimsLoadRule() {
        double[][][] none = {trims(0), trims(0)};
        double[][][] some = {trims(0.03), trims(0)};
        assertEquals(VeLtftTrims.Load.LOADED, VeLtftTrims.load(new HashMap<>(), none), "older firmware");
        assertEquals(VeLtftTrims.Load.PENDING, VeLtftTrims.load(load(1, 1, 1, 0), none));
        assertEquals(VeLtftTrims.Load.LOADED, VeLtftTrims.load(load(0, 0, 1, 0), none), "loaded fine");
        assertEquals(VeLtftTrims.Load.LOADED, VeLtftTrims.load(load(0, 1, 0, 0), none), "no SD card");
        assertEquals(VeLtftTrims.Load.LOADED, VeLtftTrims.load(load(0, 1, 1, 0), some), "learned since start");
        assertEquals(VeLtftTrims.Load.UNPROVEN, VeLtftTrims.load(load(0, 1, 1, 0), none));
        assertEquals(VeLtftTrims.Load.UNPROVEN, VeLtftTrims.load(load(0, 1, 1, 5), some),
            "trims counted from a load: they may be from this run");
    }

    /**
     * [tag:ve_trim_load] The firmware sets ltftLoadError on nearly every power-up with an SD card and loads the stored
     * trims late. Once a read proved them loaded, the connection keeps that proof: the move's own reset zeroes the trims
     * and the hits, and learning raises the hits, neither of which brings back a load.
     */
    @Test
    void aProvenLoadHoldsForTheWholeConnection() {
        double[][][] none = {trims(0), trims(0)};
        double[][][] some = {trims(0.03), trims(0)};
        Object connection = new Object();
        VeLtftTrims.Proof proof = new VeLtftTrims.Proof();
        assertEquals(VeLtftTrims.Load.UNPROVEN, proof.load(load(0, 1, 1, 0), none, connection), "not landed yet");
        assertEquals(VeLtftTrims.Load.LOADED, proof.load(load(0, 1, 1, 0), some, connection), "the late load landed");
        assertEquals(VeLtftTrims.Load.LOADED, proof.load(load(0, 1, 1, 0), none, connection), "after the reset");
        assertEquals(VeLtftTrims.Load.LOADED, proof.load(load(0, 1, 1, 7), some, connection), "after learning");
        assertEquals(VeLtftTrims.Load.LOADED, proof.load(load(0, 1, 1, 0), null, connection), "the save after Burn");
        assertEquals(VeLtftTrims.Load.UNPROVEN, proof.load(load(0, 1, 1, 0), none, new Object()), "a new power-up");
        Object silent = new Object();
        proof.load(new HashMap<>(), none, silent);
        assertEquals(VeLtftTrims.Load.UNPROVEN, proof.load(load(0, 1, 1, 0), none, silent), "no live data proves nothing");
    }

    private static Map<String, Double> load(double pending, double error, double sd, double hits) {
        Map<String, Double> latest = new HashMap<>();
        latest.put(VeLtftTrims.LOAD_PENDING, pending);
        latest.put(VeLtftTrims.LOAD_ERROR, error);
        latest.put(VeLtftTrims.SD_PRESENT, sd);
        latest.put(VeLtftTrims.HITS, hits);
        return latest;
    }

    @Test
    void refusalsSayWhyAndWhatToDo() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            rig.frames(lean(), 1);
            rig.context.tuneWriteSettings.setManual(true);
            rig.pane.start.doClick();
            assertEquals("Live tuning needs automatic writes. Switch Tuning to automatic write mode, then start.",
                last(rig.notes));
            rig.context.tuneWriteSettings.setManual(false);

            rig.context.setTuneReviewInProgress(true);
            rig.pane.start.doClick();
            assertEquals("A tune review is open in Tuning. Finish it, then start.", last(rig.notes));
            rig.context.setTuneReviewInProgress(false);

            rig.choice = null;
            rig.pane.start.doClick();
            assertEquals("Live tuning cancelled. Nothing changed.", rig.pane.liveState.getText());
            assertEquals(0, rig.ecu.edits);
            assertFalse(rig.pane.liveActive());
        });
    }

    /**
     * A tune review open in Tuning pauses live tuning: Tuning takes no edit then and checks that the ECU's RAM does not
     * change under the review, so neither a live write nor a keep-armed write goes out. A review closed with the tune
     * unchanged lets it run on; a review that loaded another VE ends it.
     */
    @Test
    void aTuneReviewPausesLiveTuning() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.suspendSettingsIni();
        ConfigurationImage image = VeAutotuneTestModel.suspendSettings(VeAutotuneTestModel.image(METRIC), true, true,
            false, 2, false);
        for (boolean loaded : new boolean[]{false, true}) {
            SwingUtilities.invokeAndWait(() -> {
                VeKeepArmedPaneTest.Keeping keeping = VeKeepArmedPaneTest.rig(ini, image);
                Rig rig = keeping.rig;
                rig.frames(lean(), 1);
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive(), rig.notes.toString());
                rig.frames(lean(), 3);
                rig.context.setTuneReviewInProgress(true);
                rig.pane.refresh();
                int edits = rig.ecu.edits;
                int sent = keeping.sent.size();
                // Far lean at another cell: fuel would be due at once.
                for (int i = 0; i < 30; i++) {
                    rig.frames(leanAt(rig, 3000, 70, 2, 2, 1.1), 0.5);
                    rig.pane.refresh();
                }
                assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
                assertEquals(VeLiveWriter.State.PAUSED, rig.pane.writer.state());
                assertEquals(VeAutotunePane.REVIEW_PAUSE, rig.pane.writer.message());
                assertTrue(rig.pane.liveState.getText().contains(VeAutotunePane.REVIEW_PAUSE),
                    rig.pane.liveState.getText());
                assertEquals(edits, rig.ecu.edits, "no live write while the review is open");
                assertEquals(sent, keeping.sent.size(), "no keep-armed write while the review is open");
                double before = rig.rear(1, 1);
                if (loaded) {
                    // Tuning adopts the reviewed tune, whose VE came from a file, then closes the review.
                    rig.ecu.edit(edited -> setRear(edited, 0, 0, 44));
                    rig.pane.refresh();
                    rig.context.setTuneReviewInProgress(false);
                } else {
                    rig.context.setTuneReviewInProgress(false);
                }
                rig.pane.refresh();
                rig.frames(leanAt(rig, 3000, 70, 2, 2, 1.1), 3);
                if (loaded) {
                    assertFalse(rig.pane.liveActive());
                    assertTrue(rig.pane.liveState.getText().startsWith(VeAutotunePane.TUNE_LOADED),
                        rig.pane.liveState.getText());
                    assertEquals(before, rig.rear(1, 1), 1e-9);
                } else {
                    assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
                    assertTrue(rig.ecu.edits > edits, "writing runs on after the review");
                }
            });
        }
    }

    /** The adopted tune and the review's end come in one step, before the pane's next tick: still a loaded tune. */
    @Test
    void aTuneLoadedJustAsTheReviewClosesEndsLiveTuning() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 3);
            rig.context.setTuneReviewInProgress(true);
            rig.pane.refresh();
            rig.frames(lean(), 1);
            rig.ecu.edit(edited -> setRear(edited, 0, 0, 44));
            rig.context.setTuneReviewInProgress(false);
            rig.pane.refresh();
            assertFalse(rig.pane.liveActive());
            assertTrue(rig.pane.liveState.getText().startsWith(VeAutotunePane.TUNE_LOADED),
                rig.pane.liveState.getText());
        });
    }

    /** Rear VE cell [row][col] as stored, U16 x 0.1 from byte 18. */
    static void setRear(ConfigurationImage image, int row, int col, double ve) {
        java.nio.ByteBuffer.wrap(image.getContent()).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .putShort(18 + (row * VeAutotuneTestModel.RPM_BINS.length + col) * 2, (short) Math.round(ve * 10));
    }

    /** A steady frame at another cell than 1/1, lean by {@code lambda}, with the ECU's VE as its RAM holds it. */
    static Map<String, Double> leanAt(Rig rig, double rpm, double kpa, int row, int col, double lambda) {
        Map<String, Double> frame = frame(METRIC, rpm, kpa, lambda, lambda);
        frame.put("currentVe", rig.rear(row, col));
        frame.put("ve2value", VeOldLimits.tune(new VeAutotune(rig.ini, rig.ecu.ram,
            rig.ini.getVeAnalyzeMaps().get(1))).ve.values[row][col]);
        return frame;
    }

    @Test
    void aLeanCylinderAtHighLoadIsWarnedAndKeepsGettingFuel() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            // The rear reads 25 % lean at full load whatever the VE: it keeps getting fuel up to the session limit.
            boolean warned = false;
            for (int i = 0; i < 30; i++) {
                Map<String, Double> wot = frame(METRIC, 3000, 90, 1.25, 1.0);
                wot.put("currentVe", rig.rear(3, 2));
                wot.put("ve2value", VeOldLimits.tune(new VeAutotune(ini, rig.ecu.ram,
                    ini.getVeAnalyzeMaps().get(1))).ve.values[3][2]);
                rig.frames(wot, 0.5);
                String text = rig.pane.statusStrip.textForUnitTest(REAR);
                warned |= text.equals(VeAutotunePane.LEAN_ADDING);
                if (text.equals(VeAutotunePane.LEAN_ADDING)) {
                    assertEquals(VeStatus.Level.DANGER, rig.pane.statusStrip.levelForUnitTest(REAR));
                }
                assertNotEquals(VeLiveWriter.State.PAUSED, rig.pane.writer.state(), text);
            }
            assertTrue(warned);
            // Richer at high load the session limit is 30 % by default.
            assertEquals(50 * 1.30, rig.rear(3, 2), 0.06);
            String text = rig.pane.statusStrip.textForUnitTest(REAR);
            // The reading stays 25 % lean although the VE rose 30 %, which the reversion check takes for a false lean
            // reading by now. At high load that is no hold ([tag:ve_reversion_adds_fuel]): the cell got its fuel up to
            // the session limit, and that limit is why it gets no more; the operator is told to end the pull.
            // What to do comes first, so that it shows also on a narrow screen; the reason is behind it.
            assertEquals(VeAutotunePane.LEAN_NO_MORE, text);
            String detail = rig.pane.cylinderLine(REAR).detail;
            assertEquals("LEAN at high load and no more fuel here (the cell reached the limit for one session (+30 %)). "
                + "End the pull now.", detail);
            VeAutotune rear = rig.pane.writer.session.tunes.get(REAR);
            assertTrue(rear.reversionLearnedSeconds > 0, "the gate flagged readings the rule learned");
            assertTrue(rig.pane.detailsText().contains(String.format(java.util.Locale.ROOT, "  %s: %.1f s of lean "
                + "readings from " + firstWarningLoad(rear, rig.pane.writer.session.limits) + " up looked like exhaust "
                + "reversion and were learned all the same, so they can add "
                + "fuel there\n",
                rear.ve.title, rear.reversionLearnedSeconds)), rig.pane.detailsText());
            assertFalse(rig.pane.statusStrip.textForUnitTest(FRONT).startsWith("LEAN"),
                rig.pane.statusStrip.textForUnitTest(FRONT));
            assertFalse(rig.pane.liveState.getText().contains("lean"), "the warning stays in the cylinder's line");
            assertTrue(rig.pane.liveActive());
        });
    }

    @Test
    void choosingNoTableChangesNothing() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            rig.frames(lean(), 1);
            rig.choice = new boolean[]{false, false};
            rig.pane.start.doClick();
            assertEquals("Choose at least one table to tune live. Nothing changed.", last(rig.notes));
            assertFalse(rig.pane.liveActive());
            rig.frames(lean(), 5);
            assertEquals(0, rig.ecu.edits);
        });
    }

    @Test
    void aKeptSettingChangedInTuningKeepsLiveTuning() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            rig.frames(lean(), 1);
            double before = rig.rear(1, 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 5);
            assertTrue(rig.ecu.edits >= 1);
            VeLiveWriter writer = rig.pane.writer;
            double change = writer.session.fuelChange(REAR, 1, 1);
            assertTrue(change > 0.01, "written: " + change);
            // The user changes a setting in Tuning that cannot change what the VE needs (a byte no field uses).
            rig.ecu.edit(image -> image.getContent()[VeAutotuneTestModel.SPARE_OFFSET]++);
            rig.pane.refresh();
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertSame(writer, rig.pane.writer, "the same session");
            assertEquals(change, writer.session.fuelChange(REAR, 1, 1), 1e-12, "Change % from the same Start");
            assertTrue(rig.pane.collect.isSelected());
            // A later lean frame elsewhere gets a write.
            int writes = writer.session.writes;
            for (int i = 0; i < 12; i++) {
                rig.frames(leanAt(rig, 3000, 70, 2, 2, 1.06), 0.5);
            }
            assertTrue(writer.session.writes > writes, rig.pane.liveState.getText());
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            // Restore still brings the starting VE back and keeps the setting.
            assertTrue(rig.pane.restore.isEnabled());
            rig.pane.restore.doClick();
            rig.frames(lean(), 0.2);
            assertEquals(before, rig.rear(1, 1), 1e-9);
            assertEquals(50, rig.rear(2, 2), 1e-9);
            assertEquals(1, rig.ecu.working.getContent()[VeAutotuneTestModel.SPARE_OFFSET], "the other setting stays");
        });
    }

    /** afrOverrideMode (bits 0 and 1 of byte 139): the target table's load, a setting outside the keep list. */
    static void otherTargetLoad(ConfigurationImage image) {
        image.getContent()[139] = (byte) ((image.getContent()[139] & ~3) | 1);
    }

    /**
     * A setting that can change what the VE needs clears the collected data, and the session goes on from its Start:
     * Change %, the per-session limit and Restore still count from the VE at Start, and collecting stays on.
     */
    @Test
    void aClearingSettingKeepsTheSessionAndItsStart() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            rig.frames(lean(), 1);
            double before = rig.rear(1, 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 12);
            assertEquals(before * 1.08, rig.rear(1, 1), 0.15);
            VeLiveWriter writer = rig.pane.writer;
            double change = writer.session.fuelChange(REAR, 1, 1);
            int writes = writer.session.writes;
            VeAutotune old = rig.pane.tunesForUnitTest().get(REAR);
            rig.ecu.edit(VeAutotuneLivePaneTest::otherTargetLoad);
            rig.pane.refresh();
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertSame(writer, rig.pane.writer, "the same session");
            assertEquals("Collected data cleared: a setting changed in the tune. Live tuning goes on; the starting VE "
                + "and limits are kept.", VeWordingTest.unstamped(rig.pane.dataState.getText()));
            assertNotSame(old, rig.pane.tunesForUnitTest().get(REAR), "the tables were read again");
            assertSame(rig.pane.tunesForUnitTest().get(REAR), writer.session.tunes.get(REAR), "the session follows them");
            assertFalse(VeAutotuneTestModel.cell(rig.pane, REAR, 1, 1).contains("("), "the data is cleared");
            assertEquals(change, writer.session.fuelChange(REAR, 1, 1), 1e-12, "Change % from the same Start");
            assertEquals(writes, writer.session.writes, "the counters go on");
            assertTrue(rig.pane.collect.isSelected(), "collecting stays on");
            // Far lean at the same cell: the cell gets fuel up to the session limit from the VE at Start (15 %).
            for (int i = 0; i < 40; i++) {
                rig.frames(frame(METRIC, 2000, 50, 1.4, 1.4), 0.5);
            }
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertTrue(writer.session.writes > writes);
            assertEquals(before * 1.15, rig.rear(1, 1), 0.051, "the limit counts from Start, not from the clear");
            rig.pane.restore.doClick();
            rig.frames(lean(), 0.2);
            assertEquals(before, rig.rear(1, 1), 1e-9, "Restore writes the VE of Start");
            assertEquals(1, rig.ecu.working.getContent()[139] & 3, "the setting stays");
        });
    }

    /**
     * Changes that change what the session's cells mean end live tuning with a plain reason: the VE axes, the fuel
     * algorithm, the VE load axis, and the facts the session fixed at Start (whether the trims are counted).
     */
    @Test
    void aStructuralChangeEndsLiveTuningWithAPlainReason() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        List<Consumer<ConfigurationImage>> edits = new ArrayList<>();
        List<String> reasons = new ArrayList<>();
        edits.add(image -> image.getContent()[10] = 25);
        reasons.add(String.format(VeAutotunePane.STRUCTURAL, VeTuneChange.A_SETTING));
        edits.add(image -> image.getContent()[137] = 1);
        reasons.add(String.format(VeAutotunePane.STRUCTURAL, VeTuneChange.A_SETTING));
        edits.add(image -> image.getContent()[138] = 2);
        reasons.add(String.format(VeAutotunePane.STRUCTURAL, VeTuneChange.A_SETTING));
        edits.add(image -> image.getContent()[139] |= 4);
        reasons.add(VeAutotunePane.TRIMS_COUNTED_CHANGED);
        for (int i = 0; i < edits.size(); i++) {
            Consumer<ConfigurationImage> edit = edits.get(i);
            String reason = reasons.get(i);
            SwingUtilities.invokeAndWait(() -> {
                Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
                rig.frames(lean(), 1);
                rig.pane.start.doClick();
                rig.frames(lean(), 5);
                assertTrue(rig.ecu.edits >= 1);
                rig.ecu.edit(edit);
                rig.pane.refresh();
                assertFalse(rig.pane.liveActive(), reason);
                String text = rig.pane.liveState.getText();
                assertTrue(text.startsWith(reason), text);
            });
        }
    }

    /** "Suspend corrections after VE edits" switched in Tuning: the session kept the ECU's suspend from Start. */
    @Test
    void theSuspendSettingChangedEndsLiveTuning() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.suspendSettingsIni();
        ConfigurationImage image = VeAutotuneTestModel.suspendSettings(VeAutotuneTestModel.image(METRIC), true, true,
            false, 2, false);
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, image, null);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 5);
            rig.ecu.edit(edited -> edited.getContent()[140] &= ~1);
            rig.pane.refresh();
            assertFalse(rig.pane.liveActive());
            assertTrue(rig.pane.liveState.getText().startsWith(VeAutotunePane.SUSPEND_CHANGED),
                rig.pane.liveState.getText());
        });
    }

    /**
     * VE cells edited by hand in Tuning: live tuning goes on, the edited cells and their neighbours lose their data,
     * the writer takes the operator's VE as what the ECU holds, and the edited cells' starting VE is the operator's:
     * Restore never undoes a hand edit, and Change % and the session limit count from it.
     */
    @Test
    void aVeCellEditedInTuningKeepsLiveTuning() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            rig.frames(lean(), 1);
            double before = rig.rear(1, 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 12);
            assertTrue(rig.rear(1, 1) > before);
            VeLiveWriter writer = rig.pane.writer;
            rig.ecu.edit(edited -> setRear(edited, 3, 4, 70));
            rig.pane.refresh();
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertSame(writer, rig.pane.writer);
            assertEquals("VE cells were edited in Tuning: 4 cells around them lost their data; the rest is kept. Live "
                + "tuning goes on.", rig.pane.dataState.getText());
            rig.frames(lean(), 2);
            assertTrue(rig.pane.liveActive(), "no abort on the next ticks: " + rig.pane.liveState.getText());
            assertNotEquals(VeLiveWriter.State.STOPPED, writer.state());
            assertEquals(0, writer.session.fuelChange(REAR, 3, 4), 1e-12, "Change % counts from the hand edit");
            // Other cells are written as before.
            int writes = writer.session.writes;
            for (int i = 0; i < 12; i++) {
                rig.frames(leanAt(rig, 3000, 70, 2, 2, 1.06), 0.5);
            }
            assertTrue(writer.session.writes > writes, rig.pane.liveState.getText());
            assertTrue(rig.rear(2, 2) > 50);
            assertTrue(rig.pane.liveActive());
            // Restore puts the VE of Start back where live tuning wrote, and keeps the operator's value.
            rig.pane.restore.doClick();
            rig.frames(lean(), 0.2);
            assertEquals(before, rig.rear(1, 1), 1e-9);
            assertEquals(50, rig.rear(2, 2), 1e-9);
            assertEquals(70, rig.rear(3, 4), 1e-9, "Restore never undoes a hand edit");
        });
    }

    /** The per-session limit of a hand-edited cell is measured from the operator's value. */
    @Test
    void aHandEditedCellsSessionLimitCountsFromTheOperatorsValue() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 3);
            // At full load the cell keeps getting fuel while it reads lean, up to the session limit (30 %).
            rig.ecu.edit(edited -> setRear(edited, 3, 2, 60));
            rig.pane.refresh();
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertTrue(rig.pane.writer.session.highLoad(REAR, 3));
            for (int i = 0; i < 60; i++) {
                rig.frames(leanAt(rig, 3000, 90, 3, 2, 1.25), 0.5);
            }
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertEquals(60 * 1.30, rig.rear(3, 2), 0.051, "from the operator's 60, not the 50 of Start");
        });
    }

    @Test
    void aBurnInTuningKeepsLiveTuning() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            rig.frames(lean(), 1);
            double before = rig.rear(1, 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 6);
            assertTrue(rig.ecu.edits >= 1);
            VeLiveWriter writer = rig.pane.writer;
            double change = writer.session.fuelChange(REAR, 1, 1);
            assertTrue(saysNotBurned(rig));
            rig.context.publishTuneBurn(rig.ecu.working.clone());
            rig.pane.refresh();
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertSame(writer, rig.pane.writer);
            assertFalse(saysNotBurned(rig), rig.pane.sessionText());
            assertEquals(change, writer.session.fuelChange(REAR, 1, 1), 1e-12, "the starting VE stays");
            // A live write after the Burn is not burned.
            int writes = writer.session.writes;
            for (int i = 0; i < 12; i++) {
                rig.frames(leanAt(rig, 3000, 70, 2, 2, 1.06), 0.5);
            }
            assertTrue(writer.session.writes > writes);
            assertTrue(saysNotBurned(rig), rig.pane.sessionText());
            rig.pane.restore.doClick();
            rig.frames(lean(), 0.2);
            assertEquals(before, rig.rear(1, 1), 1e-9, "Restore brings the VE of Start back");
        });
    }

    @Test
    void manualWriteModePausesLiveTuning() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 3);
            rig.ecu.manual = true;
            int edits = rig.ecu.edits;
            for (int i = 0; i < 6; i++) {
                rig.frames(leanAt(rig, 3000, 70, 2, 2, 1.1), 0.5);
            }
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertEquals(VeLiveWriter.State.PAUSED, rig.pane.writer.state());
            assertEquals(VeLiveWriter.MANUAL_PAUSE, rig.pane.writer.message());
            assertEquals(edits, rig.ecu.edits);
            rig.ecu.manual = false;
            rig.frames(leanAt(rig, 3000, 70, 2, 2, 1.1), 3);
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertTrue(rig.ecu.edits > edits, "writing goes on in Auto");
        });
    }

    @Test
    void anEcuRestartDuringTheSessionStopsItForGood() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            double[][][] none = {trims(0), trims(0)};
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)), none);
            Map<String, Double> loaded = lean();
            loaded.put(VeLtftTrims.LOAD_PENDING, 0.0);
            loaded.put(VeLtftTrims.LOAD_ERROR, 0.0);
            loaded.put(VeLtftTrims.SD_PRESENT, 1.0);
            rig.frames(loaded, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            rig.frames(loaded, 3);
            int edits = rig.ecu.edits;
            assertTrue(edits >= 1);
            // The ECU restarted with USB holding the SD card: no trims after 5 s, the read still queued.
            Map<String, Double> restarted = lean();
            restarted.put(VeLtftTrims.LOAD_PENDING, 0.0);
            restarted.put(VeLtftTrims.LOAD_ERROR, 1.0);
            restarted.put(VeLtftTrims.SD_PRESENT, 1.0);
            restarted.put(VeLtftTrims.HITS, 0.0);
            rig.frames(restarted, 0.3);
            assertFalse(rig.pane.liveActive());
            String text = rig.pane.liveState.getText();
            assertTrue(text.contains("the ECU restarted"), text);
            // Only counted, the trims cannot come back on top of a VE they were moved into: the ECU runs as burned.
            assertTrue(text.startsWith(VeAutotunePane.RESTARTED), text);
            // The working tune is sent again: writing does not go on by itself.
            rig.ecu.ram = rig.ecu.working.clone();
            rig.frames(restarted, 5);
            assertEquals(edits, rig.ecu.edits);
            // Restore reads the trims first. Here the ECU loaded other trims than it had at Start: neither VE is known
            // to give the fuel of Start, so nothing is written.
            rig.ecu.trims = new double[][][]{trims(0.05), trims(0.03)};
            rig.pane.restore.doClick();
            text = rig.pane.liveState.getText();
            assertTrue(text.contains("Nothing was written: the ECU's learned trims are not the ones it had at Start"),
                text);
            assertEquals(edits, rig.ecu.edits);
            // With the trims of Start the starting VE gives the fuel of Start.
            rig.ecu.trims = none;
            rig.pane.restore.doClick();
            text = rig.pane.liveState.getText();
            assertTrue(text.contains("The ECU's learned trims are as they were at Start, so with the starting VE fuel is as "
                + "at Start."), text);
            assertEquals(1, text.split("Restoring the starting VE", -1).length - 1, "said once: " + text);
            assertEquals(edits + 1, rig.ecu.edits);
        });
    }

    @Test
    void trimsTooSmallToChangeTheVeStayAndLiveBeginsAtOnce() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            double[][][] tiny = {trims(0.0003), trims(-0.0003)};
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)), tiny);
            rig.frames(lean(), 1);
            assertNotEquals(VeAutotunePane.STOP_ENGINE, rig.pane.cylinderLine(0).text, "Start needs no stopped engine");
            rig.stopped();
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertEquals(0, rig.ecu.resets);
            assertFalse(rig.windowText.contains("moved into the VE"), rig.windowText);
        });
    }

    private static void type(javax.swing.JTextField field, String text) {
        field.setText(text);
    }

    @Test
    void limitsAreCheckedSavedRestoredAndLockedWhileLiveTuningWrites() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        Node settings = new Node();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, settings);
            VeLimitsPanel panel = rig.pane.limitsPanel;
            int step = VeLimits.Setting.STEP.ordinal();
            assertEquals("5", panel.fields[step].getText());
            assertEquals("75", panel.highLoad.getText());
            assertEquals("kPa", panel.highLoadUnit.getText());
            assertEquals("1 of 4 rows: 90 kPa.", panel.highLoadRows.getText());
            assertFalse(panel.risk.isVisible());

            // A wrong entry is only reported; the limits in force stay.
            type(panel.fields[step], "abc");
            assertEquals("Enter a number, such as 5 or 2,5.", panel.messages[step].getText());
            assertEquals(VeLimitsPanel.INVALID, panel.note.getText());
            assertEquals(VeOldLimits.LIMITS, rig.pane.limits);
            type(panel.fields[step], "1,5");
            assertEquals("May not be more than the change per update (1.5 %).",
                panel.messages[VeLimits.Setting.STEP_LEANER_HIGH_LOAD.ordinal()].getText());
            assertEquals(VeOldLimits.LIMITS, rig.pane.limits);
            type(panel.fields[VeLimits.Setting.STEP_LEANER_HIGH_LOAD.ordinal()], "0");
            assertEquals("", panel.note.getText());
            assertEquals(1.5, rig.pane.limits.percent(VeLimits.Setting.STEP), 0);
            assertEquals(0, rig.pane.limits.percent(VeLimits.Setting.STEP_LEANER_HIGH_LOAD), 0);
            type(panel.highLoad, "40");
            assertEquals(40, rig.pane.limits.highLoadKpa, 0);
            assertEquals("3 of 4 rows: 50 to 90 kPa.", panel.highLoadRows.getText());
            type(panel.highLoad, "500");
            assertEquals("Enter 20 to 400 kPa.", panel.highLoadMessage.getText());
            assertEquals(40, rig.pane.limits.highLoadKpa, 0);
            type(panel.highLoad, "40");
            type(panel.fields[VeLimits.Setting.STEP_RICHER_HIGH_LOAD.ordinal()], "20");
            assertTrue(panel.risk.isVisible(), "more rows get the larger richer limits: one calm line");
            assertTrue(rig.pane.limitsLine.getText().contains("+1.5 % / -1.5 % per update (+20 % / no leaner change at "
                + "high load)"), rig.pane.limitsLine.getText());
            assertEquals("1.5", settings.getProperty(VeLimits.Setting.STEP.key, null));

            // Live tuning starts with the limits shown and they cannot change while it writes.
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            assertTrue(rig.windowText.contains("+1.5 % / -1.5 % per update (+20 % / no leaner change at high load)"),
                rig.windowText);
            assertTrue(rig.windowText.contains("High load: from 50 kPa."), rig.windowText);
            assertTrue(rig.windowText.contains("up to 20 % richer per update and 30 % richer per session"),
                rig.windowText);
            assertSame(rig.pane.limits, rig.pane.writer.session.limits);
            assertFalse(panel.fields[step].isEnabled());
            assertFalse(panel.defaults.isEnabled());
            assertEquals(VeLimitsPanel.LOCKED, panel.note.getText());
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            assertTrue(panel.fields[step].isEnabled());

            // The next start of the console has them back.
            Rig again = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, settings);
            assertEquals(rig.pane.limits, again.pane.limits);
            assertEquals("1.5", again.pane.limitsPanel.fields[step].getText());
            assertEquals("40", again.pane.limitsPanel.highLoad.getText());
            again.pane.limitsPanel.defaults.doClick();
            assertEquals(VeLimits.DEFAULTS, again.pane.limits);
            assertEquals("50", again.pane.limitsPanel.fields[step].getText());
            assertEquals(VeLimits.DEFAULTS, VeLimits.load(settings));
        });
    }

    @Test
    void limitsThatAreNotInForceStopStartAndApply() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            type(rig.pane.limitsPanel.fields[VeLimits.Setting.STEP.ordinal()], "1");
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive(), "the fields show limits that are not in force");
            assertTrue(last(rig.notes).startsWith("Fix the change limits first, then start. Largest change per update"),
                last(rig.notes));
            assertTrue(rig.pane.limitsPanel.editable());
            type(rig.pane.limitsPanel.fields[VeLimits.Setting.STEP.ordinal()], "5");
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
        });
    }

    @Test
    void theHighLoadStartIsEnteredInTheDisplayUnitAndStaysWhenTheUnitChanges() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(false), null);
            VeLimitsPanel panel = rig.pane.limitsPanel;
            assertEquals("psi", panel.highLoadUnit.getText());
            assertEquals("10.88", panel.highLoad.getText());
            type(panel.highLoad, "5,8");
            assertEquals(40.0, rig.pane.limits.highLoadKpa, 1e-9);
            assertEquals("3 of 4 rows: 7.25 to 13.05 psi.", panel.highLoadRows.getText());
            type(panel.highLoad, "60");
            assertEquals("Enter 2.9 to 58.02 psi.", panel.highLoadMessage.getText());
            type(panel.highLoad, "5.8");
            // Switching the tune to Metric shows the same start in kPa.
            rig.ecu.edit(image -> image.getContent()[136] |= 2);
            rig.pane.refresh();
            assertEquals("kPa", panel.highLoadUnit.getText());
            assertEquals("40", panel.highLoad.getText());
            assertEquals(40.0, rig.pane.limits.highLoadKpa, 1e-9);
            assertEquals("3 of 4 rows: 50 to 90 kPa.", panel.highLoadRows.getText());
        });
    }

    @Test
    void damagedSavedLimitsFallBackToTheirDefaultsAndSaySo() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        Node settings = VeOldLimits.node();
        settings.setProperty(VeLimits.Setting.SESSION_RICHER_HIGH_LOAD.key, "lots");
        settings.setProperty(VeLimits.Setting.SESSION.key, "20");
        settings.setProperty(VeLimits.HIGH_LOAD_KPA_KEY, "1e9");
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, settings);
            assertEquals(VeLimits.Setting.SESSION_RICHER_HIGH_LOAD.defaultPercent,
                rig.pane.limits.percent(VeLimits.Setting.SESSION_RICHER_HIGH_LOAD), 0);
            assertEquals(20, rig.pane.limits.percent(VeLimits.Setting.SESSION), 0);
            assertEquals(5, rig.pane.limits.percent(VeLimits.Setting.STEP), 0);
            assertEquals(75, rig.pane.limits.highLoadKpa, 0);
            assertEquals(VeLimitsPanel.DAMAGED, rig.pane.limitsPanel.note.getText());
        });
    }

    /** Fresh live data with the engine stopped, from an ECU that loaded its stored trims late at power-up. */
    private static Map<String, Double> lateLoad() {
        Map<String, Double> boot = frame(METRIC, 0, 100, 1.0, 1.0);
        boot.put("TPSValue", 0.0);
        boot.put(VeLtftTrims.LOAD_PENDING, 0.0);
        boot.put(VeLtftTrims.LOAD_ERROR, 1.0);
        boot.put(VeLtftTrims.SD_PRESENT, 1.0);
        boot.put(VeLtftTrims.HITS, 0.0);
        return boot;
    }

    /**
     * [tag:ve_trim_load] A tune that adds the ECU's learned trims; whether the ECU learns them during a session is the
     * tune's too. The trim clear is off, and the pane judges the load by its own rule.
     */
    private static Rig trimRig(boolean learns, double[][][] trims) {
        Node settings = new Node();
        settings.setProperty(VeSettingsSection.RESCUE_KEY, "false");
        IniFileModel ini;
        try {
            ini = learns ? VeAutotuneTestModel.rescueIni()
                : VeAutotuneTestModel.rescueIni(VeAutotuneTestModel.MASTER_SIGNATURE, true);
        } catch (IniParsingException e) {
            throw new IllegalStateException(e);
        }
        Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)), trims, settings);
        rig.ecu.loads = rig.pane::trimLoad;
        return rig;
    }

    /** The load channels after the ECU gave up its wait for the stored trims: error, an SD card, nothing learned. */
    static Map<String, Double> gaveUp(Map<String, Double> frame) {
        frame.putAll(load(0, 1, 1, 0));
        return frame;
    }

    /** Right after a power-up: the engine stands, the wait for the stored trims timed out. */
    static Map<String, Double> boot() {
        Map<String, Double> boot = VeAutotuneTestModel.rescueFrame(0, 100, 1.0, 1.0);
        boot.put("TPSValue", 0.0);
        return gaveUp(boot);
    }

    /**
     * Data of a cell (row 2, column 2) at this lambda is kept from before; the ECU is on a new connection, gave up its
     * wait for its stored trims and has not run; live tuning is started.
     */
    private static void startBeforeTheRun(Rig rig, double lambda, Map<String, Double> boot) {
        VeAutotuneTestModel.collect(rig.pane, VeAutotuneTestModel.rescueFrame(3000, 70, lambda, lambda),
            VeAutotuneTestModel.FULL_FRAMES);
        rig.ecu.connection = new Object();
        rig.frames(boot, 0.5);
        rig.pane.start.doClick();
        assertNull(rig.confirmText);
        assertTrue(rig.pane.liveActive(), rig.notes.toString());
    }

    private static List<String> from(Rig rig, int from) {
        return new ArrayList<>(rig.events.subList(from, rig.events.size()));
    }

    private static long reads(List<String> events) {
        return events.stream().filter(e -> e.startsWith("read@")).count();
    }

    /** When the event happened, on the rig's clock. */
    private static double at(String event) {
        return Double.parseDouble(event.substring(event.indexOf('@') + 1));
    }

    /** The engine idles far from the kept cell, on its target; the load channels as {@link #boot}. */
    private static Map<String, Double> idling() {
        return gaveUp(VeAutotuneTestModel.rescueFrame(1000, 30, 1.0, 1.0));
    }

    /**
     * [tag:ve_trim_load] With the engine stopped, before the stored trims landed, a kept rich cell takes no fuel out: a
     * read there shows zeros. Once the engine has run the trims are read, and the removal counts on that read.
     */
    @Test
    void noFuelComesOutOnTrimsReadBeforeTheEngineRan() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (boolean learns : new boolean[]{true, false}) {
                Rig rig = trimRig(learns, new double[][][]{trims(0), trims(0)});
                startBeforeTheRun(rig, 0.90, boot());
                double before = rig.rear(2, 2);
                int from = rig.events.size();
                rig.frames(boot(), 10);
                String what = "learns " + learns + ": ";
                assertTrue(rig.windowText.contains(VeLiveWindow.TRIMS_UNREAD), rig.windowText);
                assertTrue(rig.pane.whatStartDoesText().contains(VeLiveWindow.TRIMS_UNREAD));
                assertEquals(new ArrayList<String>(), from(rig, from), what + "no read and no write");
                assertEquals(before, rig.rear(2, 2), 0, what);
                assertEquals(VeCellProposal.TrimHold.UNREAD, rig.pane.writer.session.proposal(REAR, 2, 2).trimHold);

                rig.ecu.trims = new double[][][]{trims(-0.10), trims(-0.10)};
                double running = rig.time;
                double first = Double.NaN;
                for (int i = 0; i < 60 && Double.isNaN(first); i++) {
                    rig.frames(idling(), VeAutotunePane.TEST_FRAME_SECONDS);
                    if (rig.rear(2, 2) != before) {
                        first = rig.rear(2, 2);
                    }
                }
                List<String> events = from(rig, from);
                what += events;
                assertFalse(Double.isNaN(first), what);
                assertFalse(rig.pane.whatStartDoesText().contains(VeLiveWindow.TRIMS_UNREAD), what);
                assertTrue(events.get(0).startsWith("read@"), what);
                // The first frame of the run is one step after the clock: 2 s of frames end one step later.
                assertEquals(running + VeLtftTrims.Proof.RUN_SECONDS, at(events.get(0)),
                    1.5 * VeAutotunePane.TEST_FRAME_SECONDS, what);
                assertTrue(first < before && first >= 0.95 * before - 1e-9, what + " " + first);
                String edit = events.stream().filter(e -> e.startsWith("edit@")).findFirst().orElse("");
                assertTrue(at(edit) >= at(events.get(0)), what);
            }
        });
    }

    /** [tag:ve_trim_load] Adding fuel never waits for the engine to have run: the same moment as with loaded trims. */
    @Test
    void fuelIsAddedBeforeTheEngineCountsAsRun() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (boolean learns : new boolean[]{true, false}) {
                String[] first = new String[2];
                for (int error = 0; error < 2; error++) {
                    Rig rig = trimRig(learns, new double[][][]{trims(0), trims(0)});
                    Map<String, Double> boot = boot();
                    boot.put(VeLtftTrims.LOAD_ERROR, (double) error);
                    startBeforeTheRun(rig, 1.08, boot);
                    int from = rig.events.size();
                    rig.frames(boot, 10);
                    first[error] = from(rig, from).stream().filter(e -> e.startsWith("richer@")).findFirst()
                        .orElse(null);
                }
                assertNotNull(first[0]);
                assertEquals(first[0], first[1]);
            }
        });
    }

    /** [tag:ve_trim_load] Stored trims that have landed (not zero, nothing learned) count, engine running or not. */
    @Test
    void trimsThatHaveLandedTakeFuelOutAsBefore() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (boolean learns : new boolean[]{true, false}) {
                Rig rig = trimRig(learns, new double[][][]{trims(-0.04), trims(-0.04)});
                startBeforeTheRun(rig, 0.90, boot());
                double before = rig.rear(2, 2);
                int from = rig.events.size();
                rig.frames(boot(), 10);
                assertTrue(rig.rear(2, 2) < before, "learns " + learns + ": " + from(rig, from));
                assertTrue(reads(from(rig, from)) > 0, "learns " + learns + ": " + from(rig, from));
            }
        });
    }

    /** [tag:ve_trim_load] What stands for no doubt about the trims read before: no error, or no such channels. */
    private static List<Map<String, Double>> noDoubt() {
        List<Map<String, Double>> frames = new ArrayList<>();
        Map<String, Double> loaded = idling();
        loaded.put(VeLtftTrims.LOAD_ERROR, 0.0);
        frames.add(loaded);
        frames.add(VeAutotuneTestModel.rescueFrame(1000, 30, 1.0, 1.0));
        return frames;
    }

    @Test
    void theTrimsAreReadOnceMoreWhenTheEngineHasRun() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            // Outside live tuning.
            Rig rig = trimRig(false, new double[][][]{trims(0), trims(0)});
            rig.ecu.connection = new Object();
            rig.frames(boot(), 0.5);
            int from = rig.events.size();
            rig.ecu.trims = new double[][][]{trims(-0.04), trims(-0.04)};
            rig.frames(idling(), 1.9);
            assertEquals(new ArrayList<String>(), from(rig, from));
            rig.frames(idling(), 0.4);
            assertEquals(1, reads(from(rig, from)), from(rig, from).toString());
            assertEquals(48.0, rig.pane.tunesForUnitTest().get(REAR).proposal(0, 0).newVe, 1e-9, "the preview");
            rig.frames(idling(), 8);
            assertEquals(1, reads(from(rig, from)), from(rig, from).toString());

            // In a session of a tune that does not learn trims, so nothing else reads them.
            Rig live = trimRig(false, new double[][][]{trims(0), trims(0)});
            live.ecu.connection = new Object();
            live.frames(boot(), 0.5);
            live.pane.start.doClick();
            assertTrue(live.pane.liveActive(), live.notes.toString());
            int start = live.events.size();
            live.ecu.trims = new double[][][]{trims(-0.04), trims(-0.04)};
            live.frames(idling(), 1.9);
            assertEquals(0, reads(from(live, start)), from(live, start).toString());
            live.frames(idling(), 0.4);
            assertEquals(1, reads(from(live, start)), from(live, start).toString());
            live.frames(idling(), 8);
            assertEquals(1, reads(from(live, start)), from(live, start).toString());
            // A session keeps the trims in the ECU, so they show in the list of Details, not in the preview's VE.
            assertTrue(live.pane.detailsText().contains("Rear -4 % at"), live.pane.detailsText());
            // The ECU restarts: Restore compares with the trims the engine first ran on, not with the zeros of Start.
            Map<String, Double> lean = VeAutotuneTestModel.rescueFrame(2000, 50, 1.08, 1.08);
            live.frames(gaveUp(lean), 6);
            assertTrue(live.ecu.edits > 0, live.events.toString());
            Map<String, Double> pending = boot();
            pending.put(VeLtftTrims.LOAD_PENDING, 1.0);
            live.frames(pending, 0.3);
            assertFalse(live.pane.liveActive());
            live.ecu.ram = live.ecu.working.clone();
            live.frames(boot(), 0.3);
            int edits = live.ecu.edits;
            live.pane.restore.doClick();
            assertFalse(live.pane.liveState.getText().contains("Nothing was written"), live.pane.liveState.getText());
            assertEquals(edits + 1, live.ecu.edits, live.pane.liveState.getText());

            // Nothing was in doubt, or the ECU adds no trims: no read more.
            for (boolean session : new boolean[]{false, true}) {
                for (Map<String, Double> frame : noDoubt()) {
                    Rig sure = trimRig(false, new double[][][]{trims(-0.04), trims(-0.04)});
                    noReadMore(sure, frame, session);
                }
                IniFileModel ini;
                try {
                    ini = VeAutotuneTestModel.rescueIni();
                } catch (IniParsingException e) {
                    throw new IllegalStateException(e);
                }
                noReadMore(new Rig(ini, VeAutotuneTestModel.image(METRIC), null), idling(), session);
            }
        });
    }

    private static void noReadMore(Rig rig, Map<String, Double> frame, boolean session) {
        rig.frames(frame, 0.3);
        if (session) {
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
        }
        int from = rig.events.size();
        rig.frames(frame, 5);
        assertEquals(0, reads(from(rig, from)), "session " + session + ": " + from(rig, from));
    }

    /** [tag:ve_trim_load] No read is asked for before the engine has run, so the line does not blame the ECU. */
    @Test
    void beforeTheEngineRanTheLineDoesNotSayTheEcuDidNotAnswer() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (boolean learns : new boolean[]{true, false}) {
                Rig rig = trimRig(learns, new double[][][]{trims(0), trims(0)});
                rig.ecu.readWorks = false;
                startBeforeTheRun(rig, 0.90, boot());
                rig.frames(boot(), 10);
                assertTrue(rig.pane.liveActive());
                assertFalse(rig.pane.liveState.getText().contains("Trims not read"), rig.pane.liveState.getText());
            }
        });
    }

    /** [tag:ve_trim_load] An ECU that restarted on a link that outlived it has not run since. */
    @Test
    void aRestartOnTheSameLinkForgetsThatTheEngineRan() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            double[][][] zeros = {trims(0), trims(0)};
            Rig rig = trimRig(false, VeApplySequenceTest.FakeEcu.copy(zeros));
            Map<String, Double> running = idling();
            running.put(VeLtftTrims.UPTIME, 100.0);
            rig.frames(running, 2.3);
            Map<String, Double> stopped = boot();
            stopped.put(VeLtftTrims.UPTIME, 103.0);
            rig.frames(stopped, 0.3);
            assertEquals(VeLtftTrims.Load.LOADED, rig.pane.trimLoad(zeros));
            stopped.put(VeLtftTrims.UPTIME, 2.0);
            rig.frames(stopped, 0.1);
            assertEquals(VeLtftTrims.Load.UNPROVEN, rig.pane.trimLoad(zeros));

            // Seen by the pane: the load was fine at Start and timed out now.
            Rig live = trimRig(false, VeApplySequenceTest.FakeEcu.copy(zeros));
            Map<String, Double> fine = idling();
            fine.put(VeLtftTrims.LOAD_ERROR, 0.0);
            live.frames(fine, 0.5);
            live.pane.start.doClick();
            assertTrue(live.pane.liveActive(), live.notes.toString());
            live.frames(fine, 3);
            assertEquals(VeLtftTrims.Load.LOADED, live.pane.trimLoad(zeros));
            live.frames(boot(), 0.2);
            assertFalse(live.pane.liveActive());
            assertEquals(VeLtftTrims.Load.UNPROVEN, live.pane.trimLoad(zeros));
        });
    }

    private static Map<String, Double> up(Map<String, Double> frame, double seconds) {
        frame.put(VeLtftTrims.UPTIME, seconds);
        return frame;
    }

    /** The ignition is on and the engine stands: the ECU still loads its stored trims, or the load is over and went well. */
    private static Map<String, Double> bootLoad(boolean pending) {
        Map<String, Double> boot = boot();
        boot.put(VeLtftTrims.LOAD_PENDING, pending ? 1.0 : 0.0);
        boot.put(VeLtftTrims.LOAD_ERROR, 0.0);
        return boot;
    }

    /**
     * [tag:ve_trim_load] The console connects while the ECU still loads its stored trims, and the load goes well: the
     * trims read at the connect are of no use.
     */
    @Test
    void theTrimsAreReadOnceMoreWhenTheLoadIsOver() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = trimRig(false, new double[][][]{trims(-0.04), trims(-0.04)});
            assertEquals(1, reads(rig.events), "at the connect");
            rig.frames(bootLoad(true), 1);
            assertEquals(1, reads(rig.events), "none while it loads");
            assertTrue(rig.pane.whatStartDoesText().contains(VeLiveWindow.TRIMS_UNREAD));
            rig.frames(bootLoad(false), VeAutotunePane.TEST_FRAME_SECONDS);
            assertEquals(2, reads(rig.events), "at once when the load is over");
            String text = rig.pane.whatStartDoesText();
            assertFalse(text.contains(VeLiveWindow.TRIMS_UNREAD), text);
            assertTrue(text.contains(VeLiveWindow.TRIMS_STAY), text);
            assertTrue(text.contains(VeLiveWindow.TRIMS_ROAD), text);
            rig.frames(bootLoad(false), 5);
            assertEquals(2, reads(rig.events), "once");
            assertEquals(48.0, rig.pane.tunesForUnitTest().get(REAR).proposal(0, 0).newVe, 1e-9, "they are counted");
            assertEquals(0, rig.ecu.edits + rig.ecu.resets + rig.ecu.saves + rig.ecu.trimWrites.size(), "only read");

            // The read of the connect saw zeros and its answer comes only after the load: the later read counts.
            Rig late = trimRig(false, new double[][][]{trims(0), trims(0)});
            late.ecu.holdStartRead = true;
            late.pane.readTrims();
            Consumer<double[][][]> first = late.ecu.heldStartRead;
            late.ecu.holdStartRead = false;
            late.frames(bootLoad(true), 0.5);
            late.ecu.trims = new double[][][]{trims(-0.04), trims(-0.04)};
            late.frames(bootLoad(false), 0.5);
            first.accept(new double[][][]{trims(0), trims(0)});
            assertTrue(late.pane.whatStartDoesText().contains(VeLiveWindow.TRIMS_STAY), late.pane.whatStartDoesText());
            assertEquals(48.0, late.pane.tunesForUnitTest().get(REAR).proposal(0, 0).newVe, 1e-9);

            // A read asked after the newest frame said "still loading" is one from during the load.
            Rig during = trimRig(false, new double[][][]{trims(0), trims(0)});
            during.frames(bootLoad(true), VeAutotunePane.TEST_FRAME_SECONDS);
            during.pane.readTrims();
            during.ecu.trims = new double[][][]{trims(-0.04), trims(-0.04)};
            during.frames(bootLoad(false), 5);
            assertEquals(3, reads(during.events), during.events.toString());
            assertTrue(during.pane.whatStartDoesText().contains(VeLiveWindow.TRIMS_STAY));
        });
    }

    /**
     * [tag:ve_trim_load] The load timed out: the trims are read once more, but stored trims may still land, so nothing
     * that waits for the engine to have run goes ahead on that read.
     */
    @Test
    void aReadAfterALoadThatTimedOutLeavesEveryGuardUp() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            double[][][] zeros = {trims(0), trims(0)};
            for (double trim : new double[]{0, -0.04}) {
                String what = "trim " + trim;
                Rig rig = trimRig(false, new double[][][]{trims(trim), trims(trim)});
                VeAutotuneTestModel.collect(rig.pane, VeAutotuneTestModel.rescueFrame(3000, 70, 0.90, 0.90),
                    VeAutotuneTestModel.FULL_FRAMES);
                Map<String, Double> loading = boot();
                loading.put(VeLtftTrims.LOAD_PENDING, 1.0);
                // The engine stopped after it ran, which is read at once as ever: during the load, so it does not count.
                rig.frames(loading, 0.5);
                int from = rig.events.size();
                rig.frames(boot(), 5);
                assertEquals(1, reads(from(rig, from)), what + from(rig, from));
                assertTrue(rig.pane.whatStartDoesText().contains(VeLiveWindow.TRIMS_UNREAD), what);
                assertEquals(VeLtftTrims.Load.UNPROVEN, rig.pane.trimLoad(zeros), what);
                if (trim != 0) {
                    // Move trims still asks when its own read shows no trims that have landed.
                    rig.ecu.trims = VeApplySequenceTest.FakeEcu.copy(zeros);
                    rig.confirmAnswer = false;
                    rig.pane.moveTrims.doClick();
                    assertNotNull(rig.confirmText, "Move trims asks: " + rig.notes);
                    assertEquals(0, rig.ecu.resets + rig.ecu.edits, "nothing is moved");
                    rig.confirmText = null;
                }
                rig.pane.start.doClick();
                assertNull(rig.confirmText);
                assertTrue(rig.pane.liveActive(), rig.notes.toString());
                restartsWithZeros(rig, boot(), what);
                rig.pane.start.doClick();
                assertFalse(rig.pane.liveActive());

                // The engine runs: read again as before, and now the read counts.
                rig.ecu.trims = new double[][][]{trims(-0.04), trims(-0.04)};
                from = rig.events.size();
                rig.frames(idling(), 2.3);
                assertEquals(1, reads(from(rig, from)), what + from(rig, from));
                assertFalse(rig.pane.whatStartDoesText().contains(VeLiveWindow.TRIMS_UNREAD), what);
            }
        });
    }

    /** [tag:ve_trim_load] A restart that no pending frame shows, only the uptime that goes down. */
    @Test
    void theTrimsAreReadOnceMoreAfterARestartOnlyTheUptimeShows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = trimRig(false, new double[][][]{trims(-0.04), trims(-0.04)});
            rig.frames(up(bootLoad(false), 100), 1);
            assertEquals(1, reads(rig.events), "at the connect");
            assertTrue(rig.pane.whatStartDoesText().contains(VeLiveWindow.TRIMS_STAY));
            for (int restart = 1; restart <= 2; restart++) {
                // The stored trims are others than the ones it had learned by then.
                double stored = -0.02 * restart;
                rig.ecu.trims = new double[][][]{trims(stored), trims(stored)};
                rig.frames(up(bootLoad(false), 10 - restart), 5);
                assertEquals(1 + restart, reads(rig.events), rig.events.toString());
                assertEquals(50 * (1 + stored), rig.pane.tunesForUnitTest().get(REAR).proposal(0, 0).newVe, 0.11);
                assertTrue(rig.pane.whatStartDoesText().contains(VeLiveWindow.TRIMS_STAY));
            }
        });
    }

    /** [tag:ve_trim_load] A read that fails or is never answered is not asked again at every frame. */
    @Test
    void aFailedReadAfterTheLoadIsNotRepeated() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (boolean answers : new boolean[]{true, false}) {
                Rig rig = trimRig(false, new double[][][]{trims(-0.04), trims(-0.04)});
                rig.frames(bootLoad(true), 0.5);
                rig.ecu.readWorks = false;
                rig.ecu.holdStartRead = !answers;
                rig.frames(bootLoad(false), 10);
                rig.pane.refresh();
                rig.frames(bootLoad(false), 10);
                assertEquals(2, reads(rig.events), "answers " + answers + ": " + rig.events);
                assertTrue(rig.pane.whatStartDoesText().contains(VeLiveWindow.TRIMS_UNREAD));
                // The next restart is another reason to ask.
                rig.ecu.readWorks = true;
                rig.ecu.holdStartRead = false;
                rig.frames(bootLoad(true), 0.5);
                rig.frames(bootLoad(false), 5);
                assertEquals(3, reads(rig.events), "answers " + answers + ": " + rig.events);
                assertTrue(rig.pane.whatStartDoesText().contains(VeLiveWindow.TRIMS_STAY));
            }
        });
    }

    /** [tag:ve_trim_load] A restart while Start reads the trims or live tuning runs: read once that is over. */
    @Test
    void theReadAfterARestartWaitsForStartAndLiveTuning() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = trimRig(false, new double[][][]{trims(-0.04), trims(-0.04)});
            Map<String, Double> idle = idling();
            idle.put(VeLtftTrims.LOAD_ERROR, 0.0);
            rig.frames(up(idle, 100), 1);
            rig.ecu.holdStartRead = true;
            rig.pane.start.doClick();
            rig.ecu.holdStartRead = false;
            int from = rig.events.size();
            rig.frames(up(idle, 5), 3);
            assertEquals(0, reads(from(rig, from)), "Start's own read is out");
            rig.ecu.heldStartRead.accept(VeApplySequenceTest.FakeEcu.copy(rig.ecu.trims));
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.frames(up(idle, 8), 10);
            rig.frames(up(idle, 2), 10);
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertEquals(0, reads(from(rig, from)), "live tuning runs: " + from(rig, from));
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            rig.frames(up(idle, 20), 10);
            assertEquals(1, reads(from(rig, from)), "after Stop, once: " + from(rig, from));
            assertFalse(rig.pane.whatStartDoesText().contains(VeLiveWindow.TRIMS_UNREAD));
        });
    }

    /** [tag:ve_trim_load] The same while a move of the trims into the VE is under way. */
    @Test
    void theReadAfterARestartWaitsForTheMoveOfTheTrims() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = trimRig(false, new double[][][]{trims(-0.04), trims(-0.04)});
            rig.frames(up(bootLoad(false), 100), 1);
            rig.ecu.upload = false;
            rig.pane.moveTrims.doClick();
            assertTrue(rig.pane.sequence.busy(), rig.notes.toString());
            int from = rig.events.size();
            for (int i = 0; i < 10; i++) {
                rig.frames(up(bootLoad(false), 5), VeAutotunePane.TEST_FRAME_SECONDS);
                assertTrue(rig.pane.sequence.busy(), rig.pane.applyState.getText());
            }
            assertEquals(0, reads(from(rig, from)), "the move waits for its write: " + from(rig, from));
            rig.ecu.write();
            for (int i = 0; i < 200 && rig.pane.sequence.busy(); i++) {
                rig.frames(up(bootLoad(false), 6), VeAutotunePane.TEST_FRAME_SECONDS);
            }
            assertFalse(rig.pane.sequence.busy(), rig.pane.applyState.getText());
            rig.frames(up(bootLoad(false), 30), 1);
            assertTrue(reads(from(rig, from)) > 0, from(rig, from).toString());
            assertFalse(rig.pane.whatStartDoesText().contains(VeLiveWindow.TRIMS_UNREAD));
            from = rig.events.size();
            rig.frames(up(bootLoad(false), 40), 5);
            assertEquals(0, reads(from(rig, from)), from(rig, from).toString());
        });
    }

    /** [tag:ve_trim_load] Without a restart, and on a new connection to an ECU that went on running, nothing is added. */
    @Test
    void withoutARestartNoReadIsAdded() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (boolean uptime : new boolean[]{true, false}) {
                Rig rig = trimRig(false, new double[][][]{trims(-0.04), trims(-0.04)});
                for (int i = 0; i < 50; i++) {
                    rig.frames(uptime ? up(bootLoad(false), 100 + i) : bootLoad(false), VeAutotunePane.TEST_FRAME_SECONDS);
                }
                rig.pane.refresh();
                assertEquals(1, reads(rig.events), "the read of the connect");
                rig.ecu.connection = new Object();
                rig.link();
                rig.pane.refresh();
                assertEquals(2, reads(rig.events), "the read of the reconnect");
                rig.frames(uptime ? up(bootLoad(false), 3) : bootLoad(false), 5);
                rig.pane.refresh();
                rig.frames(uptime ? up(bootLoad(false), 8) : bootLoad(false), 5);
                assertEquals(2, reads(rig.events), rig.events.toString());
            }
        });
    }

    /**
     * [tag:ve_trim_load] Trims read before the ECU restarted on the same link do not prove its new load: with the engine
     * stopped nothing is read and nothing written, however the restart shows. A kept rich cell waits in the session.
     */
    @Test
    void trimsReadBeforeARestartOnTheSameLinkDoNotProveTheNewLoad() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            double[][][] zeros = {trims(0), trims(0)};
            for (boolean learns : new boolean[]{true, false}) {
                // The uptime goes down: the session goes on.
                Rig rig = trimRig(learns, new double[][][]{trims(-0.10), trims(-0.10)});
                VeAutotuneTestModel.collect(rig.pane, VeAutotuneTestModel.rescueFrame(3000, 70, 0.90, 0.90),
                    VeAutotuneTestModel.FULL_FRAMES);
                rig.ecu.connection = new Object();
                rig.frames(up(idling(), 100), 2.3);
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive(), rig.notes.toString());
                rig.ecu.readWorks = false;
                rig.frames(up(idling(), 103), 0.5);
                restartsWithZeros(rig, up(boot(), 2), "uptime, learns " + learns);
                assertTrue(rig.pane.liveActive());

                // The load was fine at Start and timed out now: the session ends, and the next Start waits as well.
                Rig noticed = trimRig(learns, new double[][][]{trims(-0.10), trims(-0.10)});
                VeAutotuneTestModel.collect(noticed.pane, VeAutotuneTestModel.rescueFrame(3000, 70, 0.90, 0.90),
                    VeAutotuneTestModel.FULL_FRAMES);
                noticed.ecu.connection = new Object();
                Map<String, Double> fine = idling();
                fine.put(VeLtftTrims.LOAD_ERROR, 0.0);
                noticed.frames(fine, 0.5);
                noticed.pane.start.doClick();
                noticed.ecu.readWorks = false;
                noticed.frames(fine, 0.5);
                noticed.ecu.trims = VeApplySequenceTest.FakeEcu.copy(zeros);
                noticed.ecu.readWorks = true;
                noticed.frames(boot(), 0.3);
                assertFalse(noticed.pane.liveActive());
                assertEquals(VeLtftTrims.Load.UNPROVEN, noticed.pane.trimLoad(zeros));
                noticed.pane.start.doClick();
                assertTrue(noticed.pane.liveActive(), noticed.notes.toString());
                restartsWithZeros(noticed, boot(), "noticed, learns " + learns);

                // A load that is pending again, seen outside a session.
                Rig pending = trimRig(learns, new double[][][]{trims(-0.10), trims(-0.10)});
                VeAutotuneTestModel.collect(pending.pane, VeAutotuneTestModel.rescueFrame(3000, 70, 0.90, 0.90),
                    VeAutotuneTestModel.FULL_FRAMES);
                pending.ecu.connection = new Object();
                pending.frames(boot(), 0.5);
                pending.pane.readTrims();
                assertEquals(VeLtftTrims.Load.LOADED, pending.pane.trimLoad(
                    new double[][][]{trims(-0.10), trims(-0.10)}));
                Map<String, Double> loading = boot();
                loading.put(VeLtftTrims.LOAD_PENDING, 1.0);
                pending.frames(loading, 0.3);
                pending.frames(boot(), 0.1);
                // What Start does is worked out from the trims read before.
                assertTrue(pending.pane.whatStartDoesText().contains(VeLiveWindow.TRIMS_UNREAD));
                assertEquals(VeLtftTrims.Load.UNPROVEN, pending.pane.trimLoad(zeros));
                pending.ecu.trims = VeApplySequenceTest.FakeEcu.copy(zeros);
                pending.pane.start.doClick();
                assertTrue(pending.pane.liveActive(), pending.notes.toString());
                restartsWithZeros(pending, boot(), "pending, learns " + learns);
            }
        });
    }

    /** 10 s with the engine stopped and trims that read zero: no read, no write, and the load is not proven. */
    private static void restartsWithZeros(Rig rig, Map<String, Double> boot, String what) {
        double[][][] zeros = {trims(0), trims(0)};
        rig.ecu.trims = VeApplySequenceTest.FakeEcu.copy(zeros);
        rig.ecu.readWorks = true;
        double before = rig.rear(2, 2);
        int from = rig.events.size();
        rig.frames(boot, 10);
        assertEquals(new ArrayList<String>(), from(rig, from), what);
        assertEquals(before, rig.rear(2, 2), 0, what);
        assertEquals(VeLtftTrims.Load.UNPROVEN, rig.pane.trimLoad(zeros), what);
    }

    /**
     * [tag:ve_trim_load] Frames of the link before that are still queued after a reconnect say nothing about the load on
     * the new one: until its own first frame no trims are read there and none count.
     */
    @Test
    void framesOfTheLinkBeforeSayNothingAboutTheNewConnection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            double[][][] zeros = {trims(0), trims(0)};
            Rig rig = trimRig(true, new double[][][]{trims(-0.04), trims(-0.04)});
            VeAutotuneTestModel.collect(rig.pane, VeAutotuneTestModel.rescueFrame(3000, 70, 0.90, 0.90),
                VeAutotuneTestModel.FULL_FRAMES);
            Map<String, Double> fine = idling();
            fine.put(VeLtftTrims.LOAD_ERROR, 0.0);
            rig.frames(fine, 0.5);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.ecu.readWorks = false;
            rig.frames(fine, 0.5);
            rig.ecu.readWorks = true;
            rig.ecu.trims = VeApplySequenceTest.FakeEcu.copy(zeros);
            rig.ecu.connection = new Object();
            rig.link();
            double before = rig.rear(2, 2);
            int from = rig.events.size();
            for (int i = 0; i < 40; i++) {
                rig.pane.queue.add(new VeAutotuneFrame(1000 + i * VeAutotunePane.TEST_FRAME_SECONDS, fine, false, false));
                rig.pane.drainFrames();
                rig.time += VeAutotunePane.TEST_FRAME_SECONDS;
                rig.pane.tickLive(rig.time);
            }
            assertEquals(VeLtftTrims.Load.PENDING, rig.pane.trimLoad(zeros));
            assertEquals(new ArrayList<String>(), from(rig, from));
            assertEquals(before, rig.rear(2, 2), 0);
            // The new link's own frames: its ECU restarted and has not run, which ends the session. The next one waits.
            rig.pane.refresh();
            rig.frames(boot(), 0.3);
            assertFalse(rig.pane.liveActive());
            assertEquals(VeLtftTrims.Load.UNPROVEN, rig.pane.trimLoad(zeros));
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            restartsWithZeros(rig, boot(), "the new link");
            assertEquals(before, rig.rear(2, 2), 0);
        });
    }

    /** [tag:ve_trim_load] The trims last read on the connection before say nothing about the load on this one. */
    @Test
    void trimsOfTheConnectionBeforeDoNotProveTheNewOne() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.rescueIni();
        SwingUtilities.invokeAndWait(() -> {
            double[][][] zeros = {trims(0), trims(0)};
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                new double[][][]{trims(-0.04), trims(-0.04)});
            rig.ecu.loads = rig.pane::trimLoad;
            rig.frames(boot(), 0.5);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.frames(boot(), 1);
            rig.ecu.trims = VeApplySequenceTest.FakeEcu.copy(zeros);
            rig.ecu.connection = new Object();
            rig.link();
            rig.pane.refresh();
            rig.frames(boot(), 1);
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertEquals(VeLtftTrims.Load.UNPROVEN, rig.pane.trimLoad(zeros));
            assertTrue(rig.pane.detailsText().contains("Waiting: old trims can be cleared once the engine has run for a "
                + "few seconds."), rig.pane.detailsText());
        });
    }

    /**
     * [tag:ve_trim_load] The firmware sets ltftLoadError on nearly every power-up with an SD card and loads the stored
     * trims late. Start's read proves them loaded; the move's own clear and the save after the Burn keep that proof.
     */
    @Test
    void aLateLoadAtPowerUpNeitherStopsTheMoveNorSkipsTheSaveAfterTheBurn() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                new double[][][]{trims(0.04), trims(-0.02)});
            rig.ecu.loads = rig.pane::trimLoad;
            rig.frames(lateLoad(), 0.3);
            rig.pane.moveTrims.doClick();
            assertNull(rig.confirmText, "the load is proven: nothing to ask");
            assertEquals(1, rig.ecu.resets);
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            rig.frames(lateLoad(), 0.3);
            rig.context.publishTuneBurn(rig.ecu.working.clone());
            assertEquals(1, rig.ecu.saves, "the cleared trims are saved after the Burn");
        });
    }

    /**
     * A move that stopped after the clear, with the new VE landing afterwards: no line says the trims were moved and
     * cleared, the burn advice asks to finish first, and if the operator burns anyway and switches the ignition off
     * and on, the stored trims back on that burned VE are cleared at once, with the engine running.
     */
    @Test
    void anUnfinishedMoveAsksToFinishBeforeTheBurnAndItsTrimsBackOnTheBurnedVeAreCleared() throws Exception,
            IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            double[][][] trims = {VeTrimDebtTest.learned(0.04), VeTrimDebtTest.learned(-0.02)};
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)), trims);
            rig.ecu.upload = false;
            rig.stopped();
            rig.pane.moveTrims.doClick();
            rig.ecu.write();
            rig.stopped();
            assertEquals(1, rig.ecu.resets);
            assertEquals(VeApplySequence.Phase.SENDING, rig.pane.sequence.phase(), "the new VE is out");
            rig.ecu.running = true;
            rig.frames(lean(), 0.3);
            assertEquals(VeApplySequence.Phase.FAILED, rig.pane.sequence.phase());
            rig.ecu.write();
            rig.pane.refresh();
            String session = rig.pane.sessionText();
            assertFalse(session.contains(VeAutotunePane.BURN_BEFORE_OFF), session);
            assertTrue(session.endsWith("Not burned yet: " + VeAutotunePane.FINISH_FIRST + "."), session);

            rig.context.publishTuneBurn(rig.ecu.working.clone());
            rig.ecu.connection = new Object();
            rig.ecu.trims = VeApplySequenceTest.FakeEcu.copy(trims);
            rig.frames(lean(), 0.3);
            rig.pane.refresh();
            assertEquals(2, rig.ecu.resets, "the trims back on the burned VE that contains them are cleared");
            assertTrue(VeTrimMove.within(rig.ecu.trims, 0));
        });
    }

    /**
     * The tables' own feed pauses while the ECU's RAM takes a write of the move (and while the tab is hidden); the
     * move's engine check follows every live poll instead, so that pause is no running engine.
     */
    @Test
    void theMovesEngineCheckFollowsEveryPollAlsoWhileTheTablesWait() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            VeApplySequence.Ecu live = rig.pane.liveEcuForUnitTest();
            rig.stopped();
            assertTrue(rig.pane.engineStopped(), "the pane");
            assertTrue(live.engineStopped(), "before the tab first shows, the tables' feed");
            rig.pane.engineWatch.start();
            rig.pane.engineWatch.poll(0);
            rig.pane.showFrame(new HashMap<>());
            assertFalse(rig.pane.engineStopped(), "the tables' feed went silent");
            assertTrue(live.engineStopped());
            rig.pane.engineWatch.poll(900);
            assertFalse(live.engineStopped());
        });
    }

    /** Start that finishes an earlier move says so, and refuses a running engine before its window. */
    @Test
    void startAfterAnUndoOfTheMoveSaysItFinishesItAndNeedsTheEngineStopped() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            ConfigurationImage image = VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC));
            Rig rig = new Rig(ini, image, new double[][][]{trims(0.04), trims(-0.02)});
            rig.stopped();
            rig.pane.moveTrims.doClick();
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            assertFalse(rig.pane.liveActive());
            // Undo in Tuning back to the VE from before the move; the trims stay cleared.
            rig.ecu.undoTo(image);
            rig.context.fireConfigImageChanged(rig.ecu.working);
            rig.pane.refresh();
            rig.windowText = null;
            rig.frames(lean(), 0.5);
            rig.pane.start.doClick();
            assertNull(rig.windowText, "refused before the window");
            assertEquals(VeApplySequence.stopEngine(true), last(rig.notes));
            rig.ecu.running = false;
            rig.stopped();
            rig.pane.start.doClick();
            assertNotNull(rig.windowText, last(rig.notes));
            assertTrue(rig.windowText.contains("Start first finishes an earlier move of the learned trims into the VE."),
                rig.windowText);
            assertFalse(rig.windowText.contains("The ECU has learned trims."), rig.windowText);
            // The owed move is finished before live writing begins: "Trims moved. Start the engine." only while live
            // tuning waits for the engine, then the plain fact.
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertEquals(VeApplySequence.MOVED_FOR_LIVE, rig.pane.applyState.getText());
            rig.ecu.running = true;
            rig.frames(lean(), 0.5);
            assertEquals(VeAutotunePane.MOVED, rig.pane.applyState.getText(), "the engine runs");
        });
    }

    private static String last(List<String> notes) {
        assertFalse(notes.isEmpty());
        return notes.get(notes.size() - 1);
    }

    /**
     * A move stopped after its clear (the engine was started) and the ECU learned other trims on the in-between VE:
     * Start makes a fresh plan, which takes the earlier record over. The first trims may still be in flash (the save
     * of the new clear does not land while USB holds the SD card): after a key cycle they come back on the burned VE,
     * which contains them, and are cleared.
     */
    @Test
    void aFreshMoveAfterOneStoppedAfterItsClearKeepsTheTrimsFlashMayStillHold() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            double[][][] first = {VeTrimDebtTest.learned(0.06), VeTrimDebtTest.learned(-0.04)};
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                VeApplySequenceTest.FakeEcu.copy(first));
            rig.stopped();
            rig.ecu.resetAnswers = false;
            rig.pane.moveTrims.doClick();
            assertEquals(1, rig.ecu.resets);
            // The reset cleared the trims, but its answer was lost; then the engine was started.
            rig.ecu.trims = new double[][][]{trims(0), trims(0)};
            rig.ecu.running = true;
            rig.frames(lean(), 0.3);
            assertEquals(VeApplySequence.Phase.FAILED, rig.pane.sequence.phase());
            // Learned on the in-between VE.
            rig.ecu.trims = new double[][][]{trims(0), trims(-0.035)};
            rig.ecu.running = false;
            rig.ecu.resetAnswers = true;
            rig.stopped();
            rig.pane.moveTrims.doClick();
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            assertEquals(2, rig.ecu.resets);
            rig.context.publishTuneBurn(rig.ecu.working.clone());
            assertEquals(1, rig.ecu.saves);

            rig.ecu.connection = new Object();
            rig.ecu.trims = VeApplySequenceTest.FakeEcu.copy(first);
            rig.stopped();
            rig.pane.refresh();
            assertEquals(3, rig.ecu.resets, rig.pane.applyState.getText());
            assertTrue(VeTrimMove.within(rig.ecu.trims, 0));
        });
    }

    /**
     * The tables' feed pauses while the ECU's RAM takes a write of the move; the trim load check keeps the last load
     * channels of the connection, so the read right after the write does not stop the move as "still loading".
     */
    @Test
    void theMovesLoadCheckKeepsTheLastLoadChannelsWhileTheTablesWaitForAWrite() throws Exception,
            IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                new double[][][]{trims(0.04), trims(-0.02)});
            rig.ecu.loads = rig.pane::trimLoad;
            rig.ecu.upload = false;
            rig.stopped();
            rig.pane.moveTrims.doClick();
            assertEquals(VeApplySequence.Phase.SENDING, rig.pane.sequence.phase());
            rig.pane.refresh();
            rig.ecu.write();
            rig.pane.refresh();
            rig.pane.tickApply(rig.time);
            assertNotEquals(VeApplySequence.Phase.FAILED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            assertEquals(1, rig.ecu.resets);
            rig.ecu.write();
            rig.pane.refresh();
            rig.pane.tickApply(rig.time);
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
        });
    }

    /**
     * [tag:ve_trim_load] After the cleared trims were saved, the stored trims are zero and their late load never shows:
     * the check of the earlier move waits for the engine to run, and Start asks nothing.
     */
    @Test
    void unprovenZeroTrimsAfterASavedClearDoNotSendTheOperatorRoundInCircles() throws Exception,
            IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                new double[][][]{trims(0.04), trims(-0.02)});
            rig.ecu.loads = rig.pane::trimLoad;
            rig.stopped();
            rig.pane.moveTrims.doClick();
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            rig.context.publishTuneBurn(rig.ecu.working.clone());
            assertEquals(1, rig.ecu.saves);

            // A key cycle: ltftLoadError, and the late load of the saved zeros.
            rig.ecu.connection = new Object();
            rig.ecu.trims = new double[][][]{trims(0), trims(0)};
            rig.frames(lateLoad(), 0.3);
            rig.pane.refresh();
            assertEquals(VeLtftTrims.Load.UNPROVEN, rig.pane.trimLoad(rig.ecu.trims));
            assertTrue(rig.pane.applyState.getText().contains("once the engine has run"),
                rig.pane.applyState.getText());
            rig.confirmAnswer = true;
            rig.pane.start.doClick();
            assertNull(rig.confirmText);
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
        });
    }

    /** No line asks to stop the engine for the trims: Start counts them; the checklist still names what blocks. */
    @Test
    void noLineAsksToStopTheEngineForTheTrims() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                new double[][][]{trims(0.04), trims(-0.02)});
            rig.ecu.running = true;
            rig.frames(lean(), 0.5);
            VeStatus.Line line = rig.pane.cylinderLine(REAR);
            assertNotEquals(VeAutotunePane.STOP_ENGINE, line.text, line.detail);
            assertEquals("ready: press Start live tuning", line.text);
            assertTrue(rig.pane.checklist().stream().noneMatch(item -> item.text.contains("stop the engine")),
                rig.pane.checklist().toString());
            rig.context.tuneWriteSettings.setManual(true);
            rig.pane.refresh();
            assertTrue(rig.pane.checklist().stream().anyMatch(item -> !item.ok
                && item.text.contains("automatic write mode")), rig.pane.checklist().toString());
        });
    }

    /** The session line's Burn advice follows the record: under way, not finished, or moved and cleared. */
    @Test
    void theBurnAdviceFollowsTheRecord() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                new double[][][]{trims(0.04), trims(-0.02)});
            rig.ecu.upload = false;
            rig.stopped();
            rig.pane.moveTrims.doClick();
            assertTrue(rig.pane.sequence.busy(), rig.pane.applyState.getText() + " / " + rig.notes);
            assertEquals(VeAutotunePane.NOT_BURNED + " " + VeAutotunePane.MOVING, rig.pane.burnAdvice());
            rig.ecu.write();
            rig.pane.tickApply(1);
            rig.ecu.write();
            rig.pane.tickApply(2);
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase());
            assertEquals(VeAutotunePane.NOT_BURNED + " " + VeAutotunePane.BURN_BEFORE_OFF,
                rig.pane.burnAdvice());
            rig.ecu.upload = true;
            rig.ecu.write();
            rig.pane.refresh();
            assertArrayEquals(rig.ecu.working.getContent(), rig.ecu.ram.getContent(), "the ECU runs the working tune");
            // Start now: no trims left, and the VE still holds the moved ones unburned.
            rig.stopped();
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            assertEquals(VeAutotunePane.NOT_BURNED + " " + VeAutotunePane.BURN_BEFORE_OFF,
                rig.pane.burnAdvice());
        });
    }

    /**
     * The engine started before the in-between VE landed: nothing was cleared, so fuel is as before Start and stays so
     * over a key cycle. Neither the stop nor the status line says that cells may run lean.
     */
    @Test
    void aMoveStoppedBeforeItsClearSaysNoCellRunsLean() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                new double[][][]{trims(0.04), trims(-0.02)});
            rig.ecu.upload = false;
            rig.stopped();
            rig.pane.moveTrims.doClick();
            rig.ecu.running = true;
            rig.frames(lean(), 0.3);
            assertEquals(VeApplySequence.Phase.FAILED, rig.pane.sequence.phase());
            assertEquals(0, rig.ecu.resets);
            assertFalse(rig.pane.sequence.message().contains("lean"), rig.pane.sequence.message());
            rig.ecu.write();
            rig.frames(lean(), 0.3);
            VeStatus.Line line = rig.pane.cylinderLine(REAR);
            assertEquals(VeAutotunePane.UNFINISHED_NOT_LEAN, line.detail, line.text);
            assertNotEquals(VeStatus.Level.DANGER, line.level);
        });
    }

    /**
     * The ECU saves its trims only every 1000 learning hits and not at power-off, and none lands while USB holds the
     * SD card: after a key cycle the stored trims are an older save than the ones Start moved. On the burned VE that
     * contains them they still count twice, and are cleared. The Burn's save is worded for the trims the ECU holds by
     * then: learned during the session, not cleared ones.
     */
    @Test
    void storedTrimsOlderThanTheMovedOnesAreClearedAfterAKeyCycle() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            double[][][] moved = {VeTrimDebtTest.learned(0.06), VeTrimDebtTest.learned(-0.04)};
            double[][][] stored = VeApplySequenceTest.FakeEcu.copy(moved);
            stored[1][2][3] = -0.03;
            stored[0][3][2] = 0.065;
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                VeApplySequenceTest.FakeEcu.copy(moved));
            rig.ecu.loads = rig.pane::trimLoad;
            rig.stopped();
            rig.pane.moveTrims.doClick();
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            // Learned since, while the engine ran.
            rig.ecu.trims[0][1][1] = 0.05;
            rig.context.publishTuneBurn(rig.ecu.working.clone());
            assertEquals(1, rig.ecu.saves);
            assertEquals(VeAutotunePane.SAVED, rig.pane.applyState.getText());
            assertTrue(VeAutotunePane.SAVED.startsWith("Burned, and the ECU was asked to save its learned trims over the "
                + "ones moved into the VE."), VeAutotunePane.SAVED);
            // The save did not land: the key cycle loads the older save.
            rig.ecu.connection = new Object();
            rig.ecu.trims = VeApplySequenceTest.FakeEcu.copy(stored);
            rig.stopped();
            rig.pane.refresh();
            rig.stopped();
            assertEquals(2, rig.ecu.resets, rig.pane.applyState.getText());
            assertTrue(VeTrimMove.within(rig.ecu.trims, 0));
        });
    }

    /**
     * A chained move that stops before its first write leaves the ECU on the first move's VE with trims learned since,
     * while flash may still hold the first trims. Neither the fresh plan of the next press nor the check of a reconnect
     * forgets them: after that move, a Burn and a key cycle that brings the first trims back, they are cleared.
     */
    @Test
    void aChainedMoveThatStopsBeforeItsWriteKeepsTheTrimsFlashMayStillHold() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        for (boolean reconnect : new boolean[]{false, true}) {
            SwingUtilities.invokeAndWait(() -> {
                double[][][] first = {VeTrimDebtTest.learned(0.06), VeTrimDebtTest.learned(-0.06)};
                Node settings = new Node();
                Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                    VeApplySequenceTest.FakeEcu.copy(first), settings);
                rig.stopped();
                rig.pane.moveTrims.doClick();
                rig.context.publishTuneBurn(rig.ecu.working.clone());
                assertEquals(1, rig.ecu.saves, "it does not land");
                // Learned while the engine ran; read once it stops.
                rig.ecu.trims = new double[][][]{VeTrimDebtTest.learned(0.03), VeTrimDebtTest.learned(-0.03)};
                rig.frames(lean(), 0.3);
                rig.stopped();
                rig.ecu.editsAllowed = false;
                rig.pane.moveTrims.doClick();
                assertEquals(VeApplySequence.Phase.FAILED, rig.pane.sequence.phase());
                rig.ecu.editsAllowed = true;
                if (reconnect) {
                    // A link drop without a power loss: the check finds the trims on the VE they belong to.
                    rig.ecu.connection = new Object();
                    rig.stopped();
                    rig.pane.refresh();
                    rig.stopped();
                    assertNotNull(VeTrimDebt.load(settings.getChild(VeTrimDebt.NODE)), rig.pane.applyState.getText());
                }
                rig.stopped();
                rig.pane.moveTrims.doClick();
                assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
                assertEquals(2, rig.ecu.resets);
                rig.context.publishTuneBurn(rig.ecu.working.clone());
                rig.ecu.connection = new Object();
                rig.ecu.trims = VeApplySequenceTest.FakeEcu.copy(first);
                rig.stopped();
                rig.pane.refresh();
                rig.stopped();
                assertEquals(3, rig.ecu.resets, "reconnect " + reconnect + ": " + rig.pane.applyState.getText());
                assertTrue(VeTrimMove.within(rig.ecu.trims, 0));
            });
        }
    }

    /** Stop of a session after a move does not say that nothing was changed: the move changed the VE. */
    @Test
    void stopOfASessionAfterAMoveDoesNotSayNothingWasChanged() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                new double[][][]{trims(0.04), trims(-0.02)});
            rig.stopped();
            rig.pane.moveTrims.doClick();
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            rig.stopped();
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            rig.pane.start.doClick();
            String text = rig.pane.liveState.getText();
            assertTrue(text.contains("no cell changed"), text);
            // The session changed nothing; the move before it did, and the Burn advice and what switching the ignition
            // off before the Burn undoes say so.
            text = burnTip(rig);
            assertTrue(text.contains(VeAutotunePane.BURN_BEFORE_OFF + ". Switching the ignition off before Burn "
                + "brings back the old VE at "), text);
            assertTrue(text.contains("where the ECU already saved the cleared trims"), text);
        });
    }
}
