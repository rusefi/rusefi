package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/** The operator's screen: status lines, what is enabled when, Settings, the checklist and the words used. */
class VeAutotuneScreenTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    private static final int FRONT = 1;

    private static Map<String, Double> lean() {
        return frame(METRIC, 2000, 50, 1.08, 1.08);
    }

    private static VeAutotuneLivePaneTest.Rig rig(Node settings) throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC), null,
            settings);
        rig.pane.statusClock = () -> rig.time;
        return rig;
    }

    private static VeStatus.Line waiting(String why) {
        return new VeStatus.Line(VeStatus.Level.WAITING, "waiting: " + why);
    }

    @Test
    void aWaitingReasonShowsOnlyOnceItHeldHalfASecond() {
        VeStatus.Steady steady = new VeStatus.Steady();
        VeStatus.Line learning = new VeStatus.Line(VeStatus.Level.WORKING, "learning");
        assertEquals(learning, steady.update(learning, 10.0));
        assertEquals(learning, steady.update(waiting("throttle moving"), 10.1));
        assertEquals(learning, steady.update(waiting("throttle moving"), 10.4), "0.3 s is a flicker");
        assertEquals(learning, steady.update(learning, 10.5));
        assertEquals(learning, steady.update(waiting("throttle moving"), 10.6), "the time starts again");
        assertEquals(learning, steady.update(waiting("throttle moving"), 11.0));
        assertEquals(waiting("throttle moving"), steady.update(waiting("throttle moving"), 11.1));
        // Working shows again at once.
        assertEquals(learning, steady.update(learning, 11.2));
        // A reason shown once held; then others alternate faster than half a second: the old reason goes once it has
        // not applied for half a second.
        VeStatus.Line coolant = waiting("coolant below 60 C");
        double t = 20;
        for (; t <= 21.05; t += 0.1) {
            steady.update(coolant, t);
        }
        assertEquals(coolant, steady.shown());
        VeStatus.Line shown = coolant;
        for (int i = 0; i < 15; i++) {
            shown = steady.update(waiting(i % 2 == 0 ? "throttle moving" : "RPM changing"), t + 0.2 * i);
            if (i <= 1) {
                assertEquals(coolant, shown, "0.2 s after it last applied");
            }
        }
        assertEquals(VeStatus.CHANGING, shown.text);
        assertEquals(VeStatus.Level.WAITING, shown.level);
        // The old reason, back for good, shows once it held again.
        steady.update(coolant, 30);
        assertEquals(coolant, steady.update(coolant, 30.5));
    }

    @Test
    void dangerAndWhatToDoShowAtOnceAndAChangingReasonSaysSo() {
        VeStatus.Steady steady = new VeStatus.Steady();
        VeStatus.Line learning = new VeStatus.Line(VeStatus.Level.WORKING, "learning");
        VeStatus.Line lean = new VeStatus.Line(VeStatus.Level.DANGER, VeAutotunePane.LEAN_ADDING);
        VeStatus.Line noWideband = new VeStatus.Line(VeStatus.Level.ACTION, "no wideband reading: check the sensor");
        steady.update(learning, 0);
        assertEquals(lean, steady.update(lean, 0.05));
        assertEquals(noWideband, steady.update(noWideband, 0.1));
        assertEquals(learning, steady.update(learning, 0.15));
        // Reasons that alternate faster than half a second: none of them shows, but after half a second of waiting the
        // line says that it waits.
        double t = 1;
        steady.update(waiting("fuel cut"), t);
        steady.update(waiting("throttle moving"), t + 0.2);
        steady.update(waiting("fuel cut"), t + 0.4);
        VeStatus.Line shown = steady.update(waiting("throttle moving"), t + 0.6);
        assertEquals(VeStatus.Level.WAITING, shown.level);
        assertEquals(VeStatus.CHANGING, shown.text);
    }

    @Test
    void theCylinderLinesTellWorkingFromWaitingAndDangerByLevel() throws Exception, IniParsingException {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(new Node());
            rig.frames(lean(), 1);
            assertEquals(VeStatus.Level.IDLE, rig.pane.statusStrip.levelForUnitTest(REAR));
            assertEquals("ready: press Start live tuning", rig.pane.statusStrip.textForUnitTest(REAR));
            rig.pane.start.doClick();
            rig.frames(lean(), 2);
            for (int t : new int[]{REAR, FRONT}) {
                assertEquals(VeStatus.Level.WORKING, rig.pane.statusStrip.levelForUnitTest(t));
                assertEquals("learning", rig.pane.statusStrip.textForUnitTest(t));
                String reading = rig.pane.statusStrip.readingForUnitTest(t);
                assertTrue(reading.startsWith("λ "), reading);
                assertTrue(reading.contains("target"), reading);
            }
            Map<String, Double> cold = lean();
            cold.put("coolant", 40.0);
            rig.frames(cold, 0.3);
            assertEquals("learning", rig.pane.statusStrip.textForUnitTest(REAR), "a short wait does not flicker");
            rig.frames(cold, 1);
            assertEquals(VeStatus.Level.WAITING, rig.pane.statusStrip.levelForUnitTest(REAR));
            assertEquals("waiting: coolant below 60 C", rig.pane.statusStrip.textForUnitTest(REAR));
            assertTrue(rig.pane.liveActive(), "waiting never stops live tuning");
            rig.frames(lean(), 0.3);
            assertEquals("learning", rig.pane.statusStrip.textForUnitTest(REAR), "working shows at once");
            rig.pane.start.doClick();
            rig.frames(lean(), 0.2);
            assertEquals(VeStatus.Level.IDLE, rig.pane.statusStrip.levelForUnitTest(REAR));
            assertEquals("stopped", rig.pane.statusStrip.textForUnitTest(REAR));
        });
    }

    @Test
    void theCardsNeverWaitForAGearShiftWhileAShiftStateSignalIsOn() throws Exception, IniParsingException {
        SwingUtilities.invokeAndWait(() -> {
            for (String channel : new String[]{"alphaShiftState", "alphaDownShiftState", "engineSmIsUpshifting",
                "engineSmIsDownshifting"}) {
                VeAutotuneLivePaneTest.Rig rig = rigOrFail(new Node());
                Map<String, Double> shifting = lean();
                shifting.put(channel, 1.0);
                rig.frames(shifting, 1);
                rig.pane.start.doClick();
                for (int i = 0; i < 20; i++) {
                    rig.frames(shifting, 0.1);
                    for (int t : new int[]{REAR, FRONT}) {
                        assertNotEquals("waiting: gear shift", rig.pane.statusStrip.textForUnitTest(t), channel);
                    }
                }
                for (int t : new int[]{REAR, FRONT}) {
                    assertEquals("learning", rig.pane.statusStrip.textForUnitTest(t), channel);
                }
                rig.pane.start.doClick();
            }
        });
    }

    @Test
    void theMainButtonAlwaysOpensTheStartWindowAndStopEndsCollectingToo() throws Exception, IniParsingException {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(new Node());
            rig.frames(lean(), 1);
            assertEquals(VeAutotunePane.START, rig.pane.start.getText());
            rig.choice = null;
            rig.pane.start.doClick();
            assertNotNull(rig.windowText, "the Start window opened");
            assertFalse(rig.pane.liveActive());
            assertFalse(rig.pane.collect.isSelected());
            assertEquals("Live tuning cancelled. Nothing changed.", rig.pane.liveState.getText());
            // A preview that runs pauses when live tuning starts, and live tuning still asks first.
            rig.pane.preview.doClick();
            assertTrue(rig.pane.collect.isSelected());
            assertEquals(VeAutotunePane.PAUSE_PREVIEW, rig.pane.preview.getText());
            rig.windowText = null;
            rig.choice = new boolean[]{true, true};
            rig.pane.start.doClick();
            assertNotNull(rig.windowText);
            assertTrue(rig.pane.liveActive());
            assertEquals(VeAutotunePane.STOP, rig.pane.start.getText());
            assertEquals(VeAutotunePane.PREVIEW, rig.pane.preview.getText());
            assertFalse(rig.pane.preview.isEnabled());
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            assertFalse(rig.pane.collect.isSelected(), "Stop ends collecting and writing together");
            assertEquals(VeAutotunePane.START, rig.pane.start.getText());
        });
    }

    @Test
    void applyIsForAPreviewAndItsTooltipSaysWhyNot() throws Exception, IniParsingException {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(new Node());
            rig.frames(lean(), 1);
            assertFalse(rig.pane.apply.isEnabled());
            assertTrue(rig.pane.apply.getToolTipText().contains("Press Preview only"), rig.pane.apply.getToolTipText());
            rig.pane.preview.doClick();
            rig.frames(lean(), VeAutotuneTestModel.FULL_FRAMES * VeAutotunePane.TEST_FRAME_SECONDS);
            assertFalse(rig.pane.apply.isEnabled());
            assertTrue(rig.pane.apply.getToolTipText().contains("Press Pause preview first."));
            rig.pane.preview.doClick();
            assertFalse(rig.pane.collect.isSelected());
            rig.frames(lean(), 1);
            assertTrue(rig.pane.apply.isEnabled(), rig.pane.apply.getToolTipText());
            assertTrue(rig.pane.statusStrip.textForUnitTest(REAR).equals("preview paused"),
                rig.pane.statusStrip.textForUnitTest(REAR));
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            assertFalse(rig.pane.apply.isEnabled());
            assertTrue(rig.pane.apply.getToolTipText().contains("Live tuning writes the VE itself"));
            rig.pane.start.doClick();
            assertFalse(rig.pane.apply.isEnabled(), "after live tuning there is no preview to apply");
            assertTrue(rig.pane.apply.getToolTipText().contains("Press Preview only"));
        });
    }

    @Test
    void settingsOpenByThemselvesWhenAnEntryBlocksStartAndAreLockedWhileLive() throws Exception, IniParsingException {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(settings);
            rig.frames(lean(), 1);
            assertFalse(rig.pane.settingsSection.isOpen(), "closed by default");
            rig.pane.limitsPanel.fields[VeLimits.Setting.STEP.ordinal()].setText("50");
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            assertTrue(rig.notes.get(rig.notes.size() - 1).startsWith(VeLimitsPanel.FIX), rig.notes.toString());
            assertTrue(rig.pane.settingsSection.isOpen());
            assertEquals("true", settings.getProperty(VeSettingsSection.OPEN_KEY, null), "remembered");
            rig.pane.limitsPanel.fields[VeLimits.Setting.STEP.ordinal()].setText("5");
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            assertFalse(rig.pane.limitsPanel.fields[0].isEnabled());
            assertEquals(VeSettingsSection.FILTERS_LOCKED, rig.pane.settingsSection.filtersNote.getText());
            for (VeFilterRow row : rig.pane.checks) {
                if (row.limit != null) {
                    assertFalse(row.limit.isEnabled(), row.name.getText());
                }
            }
            assertEquals(VeLimitsPanel.LOCKED, rig.pane.limitsPanel.note.getText());
            rig.pane.start.doClick();
            assertTrue(rig.pane.limitsPanel.fields[0].isEnabled());
            assertEquals("", rig.pane.settingsSection.filtersNote.getText());
        });
    }

    @Test
    void choicesAreRememberedAndDamagedOnesFallBack() throws Exception, IniParsingException {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            VeAutotuneLivePaneTest.Rig first = rigOrFail(settings);
            assertTrue(first.pane.introCard.isVisible(), "the checklist shows before the first session");
            first.frames(lean(), 1);
            first.pane.preview.doClick();
            assertTrue(first.pane.collect.isSelected());
            assertFalse(first.pane.introCard.isVisible(), "a session started: it has done its job");
            first.pane.howItWorks.doClick();
            assertTrue(first.pane.introCard.isVisible(), "How it works brings it back");
            first.pane.introCard.dontShow.doClick();
            first.pane.introCard.hide.doClick();
            assertFalse(first.pane.introCard.isVisible());
            first.pane.settingsSection.toggle.doClick();
            assertTrue(first.pane.settingsSection.isOpen());

            VeAutotuneLivePaneTest.Rig again = rigOrFail(settings);
            assertFalse(again.pane.introCard.isVisible(), "Don't show again is remembered");
            assertTrue(again.pane.settingsSection.isOpen(), "Settings stay open");
            again.pane.howItWorks.doClick();
            assertTrue(again.pane.introCard.isVisible());

            settings.setProperty(VeSettingsSection.OPEN_KEY, "maybe");
            settings.setProperty(VeIntroCard.HIDDEN_KEY, "%");
            VeAutotuneLivePaneTest.Rig damaged = rigOrFail(settings);
            assertFalse(damaged.pane.settingsSection.isOpen(), "a damaged value is the default: closed");
            assertTrue(damaged.pane.introCard.isVisible(), "a damaged value is the default: shown");
        });
    }

    @Test
    void openSettingsHideTheChecklistUnlessItIsAskedFor() throws Exception, IniParsingException {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(new Node());
            assertTrue(rig.pane.introCard.isVisible());
            // On a small screen both together leave the table no room.
            rig.pane.settingsSection.toggle.doClick();
            assertFalse(rig.pane.introCard.isVisible());
            rig.pane.settingsSection.toggle.doClick();
            assertTrue(rig.pane.introCard.isVisible(), "back once Settings close");
            rig.pane.settingsSection.toggle.doClick();
            rig.pane.howItWorks.doClick();
            assertTrue(rig.pane.introCard.isVisible(), "How it works shows it anyway");
        });
    }

    @Test
    void theChecklistTicksItselfFromLiveData() throws Exception, IniParsingException {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(new Node());
            String before = rig.pane.introCard.textForUnitTest();
            assertTrue(before.contains("Done: ECU connected, and it runs the working tune."), before);
            assertTrue(before.contains("To do: Widebands: no live data yet."), before);
            rig.frames(lean(), 2);
            String ready = rig.pane.introCard.textForUnitTest();
            assertFalse(ready.contains("To do:"), ready);
            assertTrue(ready.contains("Done: Engine warm (coolant 90 C)."), ready);
            assertTrue(ready.contains("Done: Both widebands read."), ready);
            Map<String, Double> cold = lean();
            cold.put("coolant", 40.0);
            rig.frames(cold, 0.2);
            String text = rig.pane.introCard.textForUnitTest();
            assertTrue(text.contains("To do: Warm the engine up: coolant below 60 C."), text);
            assertTrue(text.contains("To do: Sample filters block now: coolant below 60 C."), text);
        });
    }

    @Test
    void theSessionLineCountsCellsAndAsksForABurnUntilOneCame() throws Exception, IniParsingException {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(new Node());
            rig.frames(lean(), 1);
            assertEquals("No data yet.", rig.pane.sessionText());
            rig.pane.start.doClick();
            rig.frames(lean(), 12);
            String text = rig.pane.sessionText();
            assertTrue(text.matches("Rear: [1-9]\\d* changed, \\d+ done, \\d+ needs? more data;  Front: .*"), text);
            assertTrue(text.endsWith(VeAutotunePane.NOT_BURNED + " press Burn to ECU in Tuning to keep it."),
                text);
            rig.context.publishTuneBurn(rig.ecu.working.clone());
            assertFalse(rig.pane.sessionText().contains(VeAutotunePane.NOT_BURNED), rig.pane.sessionText());
            assertEquals(rig.pane.sessionText(), rig.pane.sessionLine.getText(), "a Burn shows at once");
        });
    }

    /** camelCase or snake_case words: the INI's channel and field names. */
    private static final Pattern RAW = Pattern.compile("\\b[a-z]+[A-Z]\\w*|\\b\\w+_\\w+\\b");
    private static final List<String> JARGON = Arrays.asList("LTFT", "RAM", "EGO", "lambda factor", "deadband", "epoch",
        "proof", "INI options", "Built-in checks", "Gego");

    @Test
    void theScreenSpeaksWithoutRawChannelNamesOrJargon() throws Exception, IniParsingException {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(new Node());
            List<String> texts = new ArrayList<>();
            rig.frames(lean(), 1);
            collect(rig.pane, texts);
            rig.pane.start.doClick();
            rig.frames(lean(), 8);
            Map<String, Double> cold = lean();
            cold.put("coolant", 40.0);
            rig.frames(cold, 1);
            collect(rig.pane, texts);
            rig.pane.start.doClick();
            rig.pane.settingsSection.setOpen(true);
            collect(rig.pane, texts);
            for (String text : texts) {
                Matcher raw = RAW.matcher(text);
                assertFalse(raw.find(), "raw name \"" + (raw.find(0) ? raw.group() : "") + "\" in: " + text);
                for (String word : JARGON) {
                    assertFalse(text.contains(word), word + " in: " + text);
                }
            }
            // The INI's unconfigured custom filter is not shown.
            for (Component c : rig.pane.settingsSection.filters.getComponents()) {
                if (c instanceof JLabel) {
                    assertFalse(((JLabel) c).getText().contains(VeFilterRow.CUSTOM));
                }
            }
            // Experts still find the numbers and channels in the Details window.
            String details = rig.pane.detailsText();
            assertTrue(details.contains("Channels used"), details);
            assertTrue(details.contains("lambdaValue"), details);
            assertTrue(details.contains("Built-in checks"), details);
        });
    }

    private static void collect(VeAutotunePane pane, List<String> texts) {
        for (int i = 0; i < pane.statusStrip.rows.size(); i++) {
            texts.add(pane.statusStrip.textForUnitTest(i));
            texts.add(pane.statusStrip.rows.get(i).getAccessibleContext().getAccessibleName());
            texts.add(pane.statusStrip.rows.get(i).readingText());
        }
        texts.add(pane.sessionLine.getText());
        texts.add(pane.limitsLine.getText());
        texts.add(VeMessageArea.plain(pane.liveState.getText()));
        texts.add(VeMessageArea.plain(pane.applyState.getText()));
        texts.add(VeMessageArea.plain(pane.dataState.getText()));
        texts.add(pane.introCard.textForUnitTest());
        for (JButton button : new JButton[]{pane.start, pane.preview, pane.apply, pane.restore, pane.reset, pane.details,
            pane.howItWorks}) {
            texts.add(button.getText());
            texts.add(VeMessageArea.plain(button.getToolTipText()));
        }
        for (VeFilterRow row : pane.checks) {
            if (!VeFilterRow.hidden(row.rule)) {
                texts.add(row.name.getText() + " " + row.unit.getText() + " " + row.now.getText() + " " + row.mark.getText());
                texts.add(row.blockedText());
            }
        }
    }

    @Test
    void messagesKeepTheirSpaceAndGrowInsteadOfCuttingALongOne() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JLabel first = new JLabel();
            JLabel second = new JLabel();
            VeMessageArea area = new VeMessageArea(2, first, second);
            FontMetrics metrics = area.getFontMetrics(area.getFont());
            area.setSize(2000, area.getPreferredSize().height);
            int height = area.getPreferredSize().height;
            assertEquals(2 * metrics.getHeight(), height, "two lines are kept free");
            second.setText("Collected data kept.");
            assertEquals(height, area.getPreferredSize().height, "a short message takes the space kept for it");
            first.setText("<html>Live tuning stopped: the ECU restarted &amp; loads its stored learned trims again, "
                + "which may come back on top of the VE they were moved into. Check the trims in Tuning.</html>");
            assertTrue(area.text().startsWith("Live tuning stopped: the ECU restarted & loads"), area.text());
            assertTrue(area.text().endsWith("Collected data kept."), area.text());
            assertEquals(area.text(), area.getAccessibleContext().getAccessibleDescription());
            // Narrow, the whole text is painted on as many lines as it needs: the space grows.
            area.setSize(200, height);
            List<String> lines = area.wrapped(metrics, 200);
            assertTrue(lines.size() > 2, lines.toString());
            assertFalse(lines.get(lines.size() - 1).endsWith(VeMessageArea.MORE), lines.toString());
            assertEquals(area.text().replaceAll(" +", " "), String.join(" ", lines));
            assertEquals(lines.size(), area.shownLines());
            assertEquals(lines.size() * metrics.getHeight(), area.getPreferredSize().height);
            // Only beyond the most lines it may take is the text cut, and the tooltip has all of it.
            List<String> cut = area.wrapped(metrics, 40);
            assertEquals(VeMessageArea.MAX_LINES, cut.size(), cut.toString());
            assertTrue(cut.get(cut.size() - 1).endsWith(VeMessageArea.MORE), cut.toString());
            assertEquals(Collections.singletonList("Collected data kept."), wrappedAlone("Collected data kept."));
        });
    }

    private static List<String> wrappedAlone(String text) {
        JLabel label = new JLabel(text);
        VeMessageArea area = new VeMessageArea(2, label);
        return area.wrapped(area.getFontMetrics(area.getFont()), 2000);
    }

    @Test
    void waitingReasonsKeepTheirSpelling() {
        for (VeRejectReason reason : VeRejectReason.values()) {
            String said = VeAutotunePane.lowerFirst(reason.text);
            assertEquals(reason.text.substring(1), said.substring(1), said);
        }
        assertEquals("live data paused or just started", VeAutotunePane.lowerFirst(VeRejectReason.DATA_GAP.text));
        assertEquals("ECU is using a different VE value", VeAutotunePane.lowerFirst(VeRejectReason.ECU_VE_MISMATCH.text));
    }

    /** The console's font at 150 %, as a 150 % font scale gives it. */
    private static void withLargeFont(Runnable body) {
        Font normal = UIManager.getFont("Label.font");
        Font base = normal != null ? normal : new JLabel().getFont();
        UIManager.put("Label.font", new javax.swing.plaf.FontUIResource(base.deriveFont(base.getSize2D() * 1.5f)));
        try {
            body.run();
        } finally {
            UIManager.put("Label.font", normal);
        }
    }

    /** The sentence of a card, wrapped in its room: no more lines than kept for it, and none cut with "…". */
    static void assertWhole(VeStatusStrip.Row row, String what) {
        row.doLayout();
        FontMetrics metrics = row.text.getFontMetrics(row.text.getFont());
        List<String> lines = row.text.wrapped(metrics, row.text.getWidth());
        assertTrue(lines.size() <= VeStatusStrip.SENTENCE_LINES, what + ": " + lines);
        assertFalse(lines.get(lines.size() - 1).endsWith(VeMessageArea.MORE), what + ": " + lines);
        assertEquals(row.sentence.getText().replaceAll(" +", " "), String.join(" ", lines), what);
    }

    @Test
    void everyProblemLineFitsA1280PixelScreenAt150Percent() throws Exception {
        SwingUtilities.invokeAndWait(() -> withLargeFont(() -> {
            String[] problems = {VeAutotunePane.LEAN_ADDING, VeAutotunePane.LEAN_NO_MORE,
                VeAutotunePane.TRIMS_CHANGED_LINE};
            // At 150 % a 1280 pixel screen gives the narrow arrangement: the cards between the live numbers and two
            // targets in the strip above the table. On a wider screen the cards stack in the column at the right.
            // Either way the sentence keeps the full-width lines' 1.45 x bold font and wraps whole within its lines.
            for (boolean wide : new boolean[]{false, true}) {
                VeCockpit cockpit = new VeCockpit(new VeStatusStrip());
                cockpit.cylinders.setRows(Arrays.asList("Front", "Rear"));
                cockpit.target.show(Arrays.asList(target("Front"), target("Rear")));
                cockpit.setWide(wide);
                cockpit.setSize(wide ? VeCockpit.WIDTH * 3 / 2 : 1280 - 24 - 16, 1);
                cockpit.setSize(cockpit.getWidth(), wide ? 700 : cockpit.getPreferredSize().height);
                cockpit.doLayout();
                VeStatusStrip strip = cockpit.cylinders;
                strip.doLayout();
                float base = UIManager.getFont("Label.font").getSize2D();
                for (String problem : problems) {
                    strip.show(0, new VeStatus.Line(VeStatus.Level.DANGER, problem),
                        new VeStatusStrip.Reading("AFR", "15.4", "12.7"));
                    VeStatusStrip.Row row = strip.rows.get(0);
                    String where = (wide ? "column: " : "strip: ") + problem;
                    assertWhole(row, where);
                    // At least as large and bold as the full-width status lines were ([tag:ve_status_sentence_scale]).
                    assertTrue(row.text.getFont().getSize2D() >= 1.45f * base - 0.01f, where);
                    assertTrue(row.text.getFont().isBold(), where);
                    assertTrue(row.name.getFont().getSize2D() >= 1.45f * base - 0.01f, where);
                    // Light on the strong colour: the loudest card of the pane.
                    assertEquals(VeStatusStrip.background(VeStatus.Level.DANGER), row.text.getForeground(), where);
                    assertEquals(VeStatusStrip.foreground(VeStatus.Level.DANGER),
                        VeStatusStrip.fill(VeStatus.Level.DANGER), where);
                }
                if (!wide) {
                    // Low as well as narrow, the cards take the full width over the table with one sentence line:
                    // every problem fits it whole, at the same size.
                    strip.setInline(true);
                    strip.setSize(1280 - 24 - 16, strip.getPreferredSize().height);
                    strip.doLayout();
                    for (String problem : problems) {
                        strip.show(0, new VeStatus.Line(VeStatus.Level.DANGER, problem),
                            new VeStatusStrip.Reading("AFR", "15.4", "12.7"));
                        VeStatusStrip.Row row = strip.rows.get(0);
                        row.doLayout();
                        assertWhole(row, "full width: " + problem);
                        assertEquals(1, row.text.wrapped(row.text.getFontMetrics(row.text.getFont()),
                            row.text.getWidth()).size(), "full width: " + problem);
                        assertTrue(row.text.getFont().getSize2D() >= 1.45f * base - 0.01f, problem);
                    }
                    assertEquals(strip.inlineHeight(), strip.getPreferredSize().height, "one line kept");
                    strip.setInline(false);
                }
                strip.setRows(Collections.emptyList());
                strip.doLayout();
                strip.showGeneral(VeAutotunePane.generalLine(VeAutotunePane.NO_TUNE));
                assertEquals(VeAutotunePane.NOT_CONNECTED, strip.textForUnitTest(0));
                assertWhole(strip.rows.get(0), VeAutotunePane.NOT_CONNECTED);
            }
        }));
    }

    static VeCellTarget.Target target(String name) {
        return VeCellTarget.Target.empty(name);
    }

    @Test
    void theStartWindowKeepsItsButtonsOnALowScreen() throws Exception {
        SwingUtilities.invokeAndWait(() -> withLargeFont(() -> {
            String text = VeLiveWindow.text(VeLimits.DEFAULTS, "from 75 kPa", true, false, true, false);
            boolean[] chosen = {true, true};
            List<String> tables = Arrays.asList("Rear VE Table", "Front VE Table");
            JComponent tall = VeLiveWindow.content(tables, chosen, text, 4000);
            int whole = tall.getPreferredSize().height;
            // A 720 pixel screen less the taskbar, the title bar, the buttons and the borders.
            int room = 720 - 40 - 255;
            assertTrue(whole > room, "the whole text is taller than that: " + whole);
            JComponent low = VeLiveWindow.content(tables, chosen, text, room);
            assertTrue(low.getPreferredSize().height <= room, low.getPreferredSize().height + " > " + room);
            JScrollPane scroll = (JScrollPane) low.getComponent(1);
            assertTrue(scroll.getViewport().getView().getPreferredSize().height > scroll.getPreferredSize().height,
                "the text scrolls");
            JPanel boxes = (JPanel) low.getComponent(0);
            ((JCheckBox) boxes.getComponent(1)).doClick();
            assertArrayEquals(new boolean[]{true, false}, chosen);
            assertTrue(VeLiveWindow.html(text).contains("+50&nbsp;%"), "a number keeps its unit on its line");
        }));
    }

    /**
     * [tag:ve_keep_armed_learns_no_trims] The Start window of a kept session whose tune learns trims, with learned trims:
     * the longest trim paragraph ({@link VeLiveWindow#TRIMS_KEPT}) still shows with the first one, without scrolling, on
     * a low screen at 150 %, and the window keeps its buttons.
     */
    @Test
    void theKeptTrimParagraphShowsWithoutScrollingOnALowScreen() throws Exception {
        SwingUtilities.invokeAndWait(() -> withLargeFont(() -> {
            VeLiveWindow.Suspended off = new VeLiveWindow.Suspended(true, true, true, true);
            String text = VeLiveWindow.text(VeLimits.DEFAULTS, "from 75 kPa", VeLiveWindow.Trims.LEARNED, false, false,
                false, false, true, off, true, "");
            assertTrue(text.contains(VeLiveWindow.TRIMS_KEPT), text);
            boolean[] chosen = {true, true};
            List<String> tables = Arrays.asList("Rear VE Table", "Front VE Table");
            int room = 720 - 40 - 255;
            JComponent low = VeLiveWindow.content(tables, chosen, text, room);
            assertTrue(low.getPreferredSize().height <= room, low.getPreferredSize().height + " > " + room);
            JScrollPane scroll = (JScrollPane) low.getComponent(1);
            String[] parts = text.split("\n\n");
            JComponent firstTwo = VeLiveWindow.content(tables, chosen, parts[0] + "\n\n" + parts[1], 4000);
            JComponent boxes = (JComponent) low.getComponent(0);
            int shown = firstTwo.getPreferredSize().height - boxes.getPreferredSize().height;
            assertTrue(shown <= scroll.getPreferredSize().height, "the first two paragraphs take " + shown
                + " px of the " + scroll.getPreferredSize().height + " px shown: " + parts[1]);
        }));
    }

    /**
     * [tag:ve_wait_for_warm] The Start window with the most text: a kept session, learned trims, closed loop on, the
     * faster idle setting on, and warm-up enrichment that live tuning waits for with hot intake air on top. It keeps
     * its buttons and shows its first two paragraphs without scrolling on a low screen at 150 %.
     */
    @Test
    void theStartWindowWithTheWarmUpWaitStillFitsALowScreen() throws Exception {
        SwingUtilities.invokeAndWait(() -> withLargeFont(() -> {
            VeLiveWindow.Suspended off = new VeLiveWindow.Suspended(true, true, true, true);
            String enrichment = VeEnrichment.of(1.04, 1.05).withWaitSetting(true).startSentence();
            assertTrue(enrichment.contains(VeSettingsSection.WAIT_FOR_WARM_TEXT), enrichment);
            assertTrue(enrichment.contains("live tuning will keep this extra fuel"), "the IAT part: " + enrichment);
            String text = VeLiveWindow.text(VeLimits.DEFAULTS, "from 75 kPa", VeLiveWindow.Trims.LEARNED, false, false,
                false, true, true, off, true, VeLiveWindow.TrimLoad.OTHER, enrichment);
            assertTrue(text.contains(enrichment), text);
            boolean[] chosen = {true, true};
            List<String> tables = Arrays.asList("Rear VE Table", "Front VE Table");
            int room = 720 - 40 - 255;
            JComponent low = VeLiveWindow.content(tables, chosen, text, room);
            assertTrue(low.getPreferredSize().height <= room, low.getPreferredSize().height + " > " + room);
            JScrollPane scroll = (JScrollPane) low.getComponent(1);
            String[] parts = text.split("\n\n");
            JComponent firstTwo = VeLiveWindow.content(tables, chosen, parts[0] + "\n\n" + parts[1], 4000);
            JComponent boxes = (JComponent) low.getComponent(0);
            int shown = firstTwo.getPreferredSize().height - boxes.getPreferredSize().height;
            assertTrue(shown <= scroll.getPreferredSize().height, "the first two paragraphs take " + shown
                + " px of the " + scroll.getPreferredSize().height + " px shown: " + parts[1]);
            System.out.println("most text: whole " + VeLiveWindow.content(tables, chosen, text, 4000)
                .getPreferredSize().height + " px, shown " + low.getPreferredSize().height + " of " + room
                + " px, first two paragraphs " + shown + " of " + scroll.getPreferredSize().height + " px");
        }));
    }

    @Test
    void theThrottleChangeFilterHasAUnitAlsoWhenTheIniGivesNone() {
        assertEquals("%", VeFilterRow.units(null, "deltaTps"));
        assertEquals("", VeFilterRow.units(null, "someChannel"));
    }

    /**
     * The cylinder cards keep their height whatever they say. Without cylinders (not connected, no tables) one general
     * card shows and no room waits for cards that are not there, so the checklist under the strip gets it.
     */
    @Test
    void theStatusLinesKeepTheirHeightWhateverTheySayAndKeepNoRoomForMissingCylinders() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (boolean horizontal : new boolean[]{false, true}) {
                VeStatusStrip strip = new VeStatusStrip();
                strip.setHorizontal(horizontal);
                strip.showGeneral(new VeStatus.Line(VeStatus.Level.ACTION, VeAutotunePane.NOT_CONNECTED));
                int general = strip.getPreferredSize().height;
                assertEquals(VeAutotunePane.NOT_CONNECTED, strip.textForUnitTest(0));
                assertEquals(1, strip.shownRowsForUnitTest(), "one general card");
                strip.setRows(Arrays.asList("Rear", "Front"));
                strip.show(0, new VeStatus.Line(VeStatus.Level.DANGER, VeAutotunePane.LEAN_ADDING),
                    new VeStatusStrip.Reading("λ", "1.12", "0.85"));
                strip.show(1, new VeStatus.Line(VeStatus.Level.WORKING, "learning"), VeStatusStrip.Reading.NONE);
                int cylinders = strip.getPreferredSize().height;
                assertEquals(2, strip.shownRowsForUnitTest());
                assertTrue(general < cylinders, general + " < " + cylinders + (horizontal ? " side by side" : ""));
                strip.show(0, new VeStatus.Line(VeStatus.Level.WORKING, "learning"), new VeStatusStrip.Reading("λ", "1.0",
                    ""));
                strip.show(1, new VeStatus.Line(VeStatus.Level.DANGER, VeAutotunePane.LEAN_ADDING),
                    new VeStatusStrip.Reading("λ", "1.12", "0.85"));
                assertEquals(cylinders, strip.getPreferredSize().height, "whatever they say");
                // Not connected again: one card, as high as before.
                strip.setRows(Collections.emptyList());
                strip.showGeneral(new VeStatus.Line(VeStatus.Level.ACTION, VeAutotunePane.NOT_CONNECTED));
                assertEquals(general, strip.getPreferredSize().height);
            }
            VeStatusStrip strip = new VeStatusStrip();
            strip.setRows(Arrays.asList("Rear", "Front"));
            strip.show(0, new VeStatus.Line(VeStatus.Level.DANGER, VeAutotunePane.LEAN_ADDING),
                new VeStatusStrip.Reading("λ", "1.12", "0.85"));
            assertEquals("Rear: Problem: " + VeAutotunePane.LEAN_ADDING + ", λ 1.12   target 0.85",
                strip.rows.get(0).getAccessibleContext().getAccessibleName());
        });
    }

    @Test
    void lambdaFollowsTheTunesAfrOrLambdaChoice() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune tune = VeOldLimits.tune(new VeAutotune(ini, VeAutotuneTestModel.image(METRIC),
            ini.getVeAnalyzeMaps().get(0)));
        tune.measured = 14.2;
        tune.desired = 14.7;
        assertEquals("AFR 14.2   target 14.7", VeAutotunePane.lambdaText(tune, false));
        tune.measured = 0.966;
        tune.desired = 1.0;
        assertEquals("λ 0.97   target 1.00", VeAutotunePane.lambdaText(tune, false));
        assertEquals("", VeAutotunePane.lambdaText(tune, true), "no reading without live data");
    }

    @Test
    void settingsSitSideBySideWhenBothFitWholeAndNeedNoScrollingAt1600By900() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(defaultLimits());
            rig.frames(lean(), 1);
            VeSettingsSection section = rig.pane.settingsSection;
            section.setOpen(true);
            // The tab's share of a 1600 x 900 screen.
            sized(rig.pane, 1580, 760);
            assertTrue(section.sideBySide());
            JScrollPane body = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, section.content);
            assertTrue(section.content.getPreferredSize().height <= body.getViewport().getExtentSize().height,
                section.content.getPreferredSize() + " in " + body.getViewport().getExtentSize());
            for (Component box : section.content.getComponents()) {
                assertTrue(box.getWidth() >= box.getPreferredSize().width, box.getWidth() + " < "
                    + box.getPreferredSize().width);
            }
            // Narrow, one below the other.
            sized(rig.pane, 700, 760);
            assertFalse(section.sideBySide());
            Component[] boxes = section.content.getComponents();
            assertTrue(boxes[1].getY() >= boxes[0].getY() + boxes[0].getHeight(), "stacked");
        });
    }

    @Test
    void aButtonTheRowHasNoRoomForGoesToASecondLineInsteadOfBeingCutOff() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rigOrFail(defaultLimits());
            VeAutotunePane pane = rig.pane;
            // Whatever the font and the buttons shown: the pane is made just narrower than the row of its visible
            // buttons needs, as at 1280 x 720 at 150 %.
            Container row = pane.start.getParent();
            sized(pane, 2000, 480);
            int needed = 0;
            int visible = 0;
            for (Component c : row.getComponents()) {
                if (c.isVisible()) {
                    needed += c.getPreferredSize().width;
                    visible++;
                }
            }
            assertTrue(visible >= 2, "buttons shown: " + visible);
            for (int width = 2000; width > 200 && !(row.getWidth() < needed); width -= 10) {
                sized(pane, width, 480);
            }
            assertTrue(row.getWidth() < needed, row.getWidth() + " of " + needed);
            int lines = 0;
            int firstY = pane.start.getY();
            for (JButton button : new JButton[]{pane.start, pane.preview, pane.apply, pane.restore, pane.reset,
                pane.moveTrims, pane.howItWorks, pane.details}) {
                for (Component c = button; c != pane; c = c.getParent()) {
                    Container parent = c.getParent();
                    assertTrue(c.getX() >= 0 && c.getY() >= 0 && c.getX() + c.getWidth() <= parent.getWidth()
                            && c.getY() + c.getHeight() <= parent.getHeight(),
                        button.getText() + ": " + c.getBounds() + " outside " + parent.getSize());
                }
                if (button.getParent() == pane.start.getParent() && button.getY() > firstY) {
                    lines = 1;
                }
            }
            assertEquals(1, lines, "the narrow row wraps");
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

    /** Settings that hold the default limits, so that a layout is measured with the texts of the defaults. */
    private static Node defaultLimits() {
        Node settings = new Node();
        VeLimits.DEFAULTS.save(settings);
        return settings;
    }

    private static VeAutotuneLivePaneTest.Rig rigOrFail(Node settings) {
        try {
            return rig(settings);
        } catch (IniParsingException e) {
            throw new AssertionError(e);
        }
    }
}
