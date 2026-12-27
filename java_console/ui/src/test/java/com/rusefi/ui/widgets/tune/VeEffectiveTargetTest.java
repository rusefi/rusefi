package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.IniField;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;
import org.mockito.AdditionalAnswers;

import javax.swing.*;
import java.awt.*;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * [tag:ve_effective_target] What the tab says about the target live tuning aims at while the tune adds fuel for hot
 * intake air or warm-up: the card's target and where it comes from, the message, the Start window, the Details window,
 * the lean warning against the richer target, and the quiet line about slow live data.
 */
class VeEffectiveTargetTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;

    /** The frame with the tune's IAT and CLT coefficients, and the total correction the ECU reports with them. */
    private static Map<String, Double> enriched(Map<String, Double> frame, double iat, double clt) {
        frame.put("running_intakeTemperatureCoefficient", iat);
        frame.put("running_coolantTemperatureCoefficient", clt);
        frame.put("totalFuelCorrection", iat * clt);
        return frame;
    }

    private static Map<String, Double> lean(double iat, double clt) {
        return enriched(frame(METRIC, 2000, 50, 1.08, 1.08), iat, clt);
    }

    private static VeAutotune tune(IniFileModel ini, boolean lambdaDisplay) {
        ConfigurationImage image = VeAutotuneTestModel.image(METRIC, lambdaDisplay);
        return VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(REAR)));
    }

    /** The card's reading of the rear table; in AFR the map's channel reads AFR, as the INI's expression does. */
    private static VeStatusStrip.Reading reading(VeAutotune tune, boolean afr, double rearLambda, double iat,
                                                 double clt) {
        Map<String, Double> frame = enriched(frame(METRIC, 2000, 50, rearLambda, rearLambda), iat, clt);
        if (afr) {
            frame.put("veAnalyzeAfrLambda1", rearLambda * VeAutotuneTestModel.STOICH_AFR);
        }
        tune.preview(frame, null, null);
        return VeAutotunePane.reading(tune, false);
    }

    // ---- the words ----

    @Test
    void correctionsWithinHalfAPercentChangeNothing() {
        for (VeEnrichment neutral : new VeEnrichment[]{VeEnrichment.NONE, VeEnrichment.of(1, 1),
            VeEnrichment.of(1.004, 1), VeEnrichment.of(1, 0.996), VeEnrichment.of(1.002, 1.002)}) {
            assertFalse(neutral.shown(), neutral.total() + "");
            assertEquals("", neutral.origin("14.0"));
            assertEquals("", neutral.originShort("14.0"));
            assertEquals("", neutral.message(true, true));
            assertEquals("", neutral.startSentence());
        }
        assertTrue(VeEnrichment.of(1.006, 1).shown());
        assertTrue(VeEnrichment.of(1, 0.994).shown());
    }

    @Test
    void hotIntakeAirOnly() {
        VeEnrichment air = VeEnrichment.of(1.04, 1);
        assertEquals(14.0 / 1.04, air.effective(14.0), 1e-12);
        assertEquals("table 14.0, +4 % fuel for hot air", air.origin("14.0"));
        assertEquals("table 14.0, +4 % fuel", air.originShort("14.0"));
        assertEquals("The tune adds 4 % fuel for hot air. Live tuning keeps it: the mixture reads 4 % richer than the "
            + "target table.", air.message(false, true));
        assertEquals("The tune adds 4 % fuel for hot air. Live tuning keeps it: the mixture reads 4 % richer than the "
            + "target table, the ECU's correction about -4 %.", air.message(true, true));
        assertEquals("The tune adds 4 % fuel for hot air. Live tuning will keep it: the mixture will read 4 % richer "
            + "than the target table, the ECU's correction about -4 %.", air.message(true, false),
            "before live tuning starts");
        assertEquals("The tune adds 4 % fuel now for hot intake air; live tuning will keep this extra fuel, so the "
            + "mixture will read about 4 % richer than the target table.", air.startSentence());
    }

    @Test
    void warmUpOnly() {
        VeEnrichment warmUp = VeEnrichment.of(1, 1.06);
        assertEquals("table 0.95, +6 % fuel for warm-up", warmUp.origin("0.95"));
        assertEquals("The tune adds 6 % fuel for warm-up. Live tuning keeps it: the mixture reads 6 % richer than the "
            + "target table.", warmUp.message(false, true));
    }

    @Test
    void hotIntakeAirAndWarmUp() {
        VeEnrichment both = VeEnrichment.of(1.035, 1.02);
        assertEquals(1.035 * 1.02, both.total(), 1e-12);
        assertEquals("table 14.0, +5.6 % fuel for hot air and warm-up", both.origin("14.0"));
        assertEquals("The tune adds 5.6 % fuel for hot air and warm-up. Live tuning keeps it: the mixture reads 5.6 % "
            + "richer than the target table, the ECU's correction about -5.6 %.", both.message(true, true));
        assertEquals("The tune adds 5.6 % fuel now for hot intake air and warm-up; live tuning will keep this extra "
            + "fuel, so the mixture will read about 5.6 % richer than the target table.", both.startSentence());
        assertEquals("IAT correction 1.035 (+3.5 %), CLT correction 1.020 (+2 %): live tuning aims at the target / "
            + "1.056.", both.details());
    }

    @Test
    void lessFuelIsSaidAsLessFuel() {
        VeEnrichment cool = VeEnrichment.of(0.97, 1);
        assertEquals("table 14.0, -3 % fuel for cool air", cool.origin("14.0"));
        assertEquals("The tune takes 3 % fuel out for cool air. Live tuning keeps that cut: the mixture reads 3 % "
            + "leaner than the target table, the ECU's correction about +3 %.", cool.message(true, true));
    }

    @Test
    void partsThatPullOppositeWaysAreNotCalledHotOrWarmUp() {
        VeEnrichment mixed = VeEnrichment.of(1.06, 0.97);
        assertEquals("table 14.0, +2.8 % fuel for air and coolant", mixed.origin("14.0"));
        assertTrue(mixed.message(false, true).startsWith("The tune adds 2.8 % fuel for air and coolant."),
            mixed.message(false, true));
        assertTrue(mixed.startSentence().startsWith("The tune adds 2.8 % fuel now for intake air and coolant "
            + "temperature;"), mixed.startSentence());
        assertEquals("table 14.0, -3.1 % fuel for air and coolant", VeEnrichment.of(0.95, 1.02).origin("14.0"));
    }

    @Test
    void aShareThatRoundsToNothingHasNoMinusSign() {
        assertEquals("+0 %", VeEnrichment.percent(0.9996));
        assertEquals("+0 %", VeEnrichment.percent(1.0004));
        assertEquals("-0.1 %", VeEnrichment.percent(0.999));
        assertTrue(VeEnrichment.of(1.04, 0.9996).details().contains("CLT correction 1.000 (+0 %)"));
    }

    @Test
    void aMissingOrUnusableChannelCountsAsNoCorrection() {
        Map<String, Double> frame = enriched(frame(METRIC, 2000, 50, 1, 1), 1.04, 1.06);
        VeEnrichment undeclared = VeEnrichment.of(frame, null, null);
        assertFalse(undeclared.shown());
        assertFalse(undeclared.known);
        assertEquals("The INI has no IAT or CLT fuel correction channel: live tuning aims at the target table.",
            undeclared.details());
        frame.put("running_intakeTemperatureCoefficient", Double.NaN);
        frame.put("running_coolantTemperatureCoefficient", 0.0);
        assertFalse(VeEnrichment.of(frame, "running_intakeTemperatureCoefficient",
            "running_coolantTemperatureCoefficient").shown());
    }

    // ---- no flicker at the threshold ----

    @Test
    void theShownStateHasHysteresisAndTheNumbersHoldStill() {
        VeEnrichment shown = VeEnrichment.NONE;
        shown = shown.next(VeEnrichment.of(1.004, 1));
        assertFalse(shown.shown(), "0.4 % is not shown");
        shown = shown.next(VeEnrichment.of(1.006, 1));
        assertTrue(shown.shown());
        String message = shown.message(false, true);
        for (int i = 0; i < 50; i++) {
            shown = shown.next(VeEnrichment.of(i % 2 == 0 ? 1.004 : 1.006, 1));
            assertTrue(shown.shown(), "once shown it stays above " + VeEnrichment.HIDE_BELOW);
            assertEquals(message, shown.message(false, true), "the number holds still");
        }
        shown = shown.next(VeEnrichment.of(1.002, 1));
        assertFalse(shown.shown(), "below " + VeEnrichment.HIDE_BELOW + " it goes");

        // Near a rounding edge the shown number does not jump back and forth.
        shown = VeEnrichment.NONE.next(VeEnrichment.of(1.04449, 1));
        String origin = shown.origin("14.0");
        for (int i = 0; i < 50; i++) {
            shown = shown.next(VeEnrichment.of(i % 2 == 0 ? 1.04451 : 1.04449, 1));
            assertEquals(origin, shown.origin("14.0"));
        }
        // A real change does show.
        assertEquals("table 14.0, +5 % fuel for hot air", shown.next(VeEnrichment.of(1.05, 1)).origin("14.0"));
    }

    // ---- the card's reading ----

    @Test
    void theCardShowsTheEffectiveTargetInAfr() throws IniParsingException {
        VeAutotune tune = tune(VeAutotuneTestModel.ini(), false);
        VeStatusStrip.Reading plain = reading(tune, true, 1.0, 1, 1);
        assertEquals("AFR 14.7   target 14.7", plain.text());
        assertEquals("", plain.origin);
        assertEquals("AFR 14.7   target 14.7", reading(tune, true, 1.0, 1.004, 1).text(), "within 0.5 %: as before");

        VeStatusStrip.Reading air = reading(tune, true, 1.0, 1.04, 1);
        assertEquals("AFR 14.7   target 14.1", air.text());
        assertEquals("table 14.7, +4 % fuel for hot air", air.origin);
        assertEquals("table 14.7, +4 % fuel", air.originShort);
        assertEquals("table 14.7, +6 % fuel for warm-up", reading(tune, true, 1.0, 1, 1.06).origin);
        VeStatusStrip.Reading both = reading(tune, true, 1.0, 1.035, 1.02);
        assertEquals("AFR 14.7   target 13.9", both.text());
        assertEquals("table 14.7, +5.6 % fuel for hot air and warm-up", both.origin);
    }

    @Test
    void theCardShowsTheEffectiveTargetInLambda() throws IniParsingException {
        VeAutotune tune = tune(VeAutotuneTestModel.ini(), true);
        assertEquals("λ 1.00   target 1.00", reading(tune, false, 1.0, 1, 1).text());
        VeStatusStrip.Reading air = reading(tune, false, 0.96, 1.04, 1);
        assertEquals("λ 0.96   target 0.96", air.text(), "on the target live tuning aims at");
        assertEquals("table 1.00, +4 % fuel for hot air", air.origin);
        assertEquals("table 1.00, +6 % fuel for warm-up", reading(tune, false, 1.0, 1, 1.06).origin);
        assertEquals("table 1.00, +5.6 % fuel for hot air and warm-up", reading(tune, false, 1.0, 1.035, 1.02).origin);
    }

    /** The card's numbers add up: the effective target is the table's value as shown / the correction. */
    @Test
    void theEffectiveTargetFollowsTheTableValueAsShown() throws IniParsingException {
        VeAutotune tune = tune(VeAutotuneTestModel.ini(), true);
        tune.preview(enriched(frame(METRIC, 2000, 50, 0.95, 0.95), 1.04, 1), null, null);
        tune.desired = 0.952;
        VeStatusStrip.Reading reading = VeAutotunePane.reading(tune, false, VeEnrichment.of(1.04, 1));
        assertEquals("table 0.95, +4 % fuel for hot air", reading.origin);
        assertEquals("0.91", reading.target, "0.95 / 1.04, not 0.952 / 1.04 = 0.92");
    }

    @Test
    void withoutTheCorrectionChannelsInTheIniTheCardIsAsBefore() throws IniParsingException {
        VeAutotune tune = tune(withoutCorrectionChannels(), false);
        assertNull(tune.inputs.iatCoefficient);
        VeStatusStrip.Reading reading = reading(tune, true, 1.0, 1.04, 1.06);
        assertEquals("AFR 14.7   target 14.7", reading.text());
        assertEquals("", reading.origin);
    }

    /** The test INI without the IAT and CLT fuel coefficient channels. */
    private static IniFileModel withoutCorrectionChannels() throws IniParsingException {
        IniFileModel full = VeAutotuneTestModel.ini();
        Map<String, IniField> channels = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        channels.putAll(full.getAllOutputChannels());
        channels.remove(VeMapChannels.IAT_COEFFICIENT);
        channels.remove(VeMapChannels.CLT_COEFFICIENT);
        IniFileModel ini = mock(IniFileModel.class, AdditionalAnswers.delegatesTo(full));
        when(ini.getAllOutputChannels()).thenReturn(channels);
        return ini;
    }

    // ---- the lean warning ----

    /** Half a second and more of high-load frames reading this lean against the tune's target. */
    private static boolean leanWarned(IniFileModel ini, double iat, double clt, double lambda) {
        ConfigurationImage image = VeAutotuneTestModel.image(METRIC);
        List<VeAutotune> tunes = Arrays.asList(VeOldLimits.tune(new VeAutotune(ini, image,
            ini.getVeAnalyzeMaps().get(0))),
            VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(1))));
        VeLiveGuard guard = new VeLiveGuard(tunes, VeOldLimits.LIMITS);
        double time = 0;
        for (; time <= 1.0; time += 0.1) {
            Map<String, Double> values = enriched(frame(METRIC, 3000, 90, lambda, lambda), iat, clt);
            guard.add(new VeAutotuneFrame(time, values, true, true), 0, false, new VeRejectReason[2]);
        }
        return guard.lean(0, time);
    }

    private static boolean leanWarned(double iat, double clt, double lambda) throws IniParsingException {
        return leanWarned(VeAutotuneTestModel.ini(), iat, clt, lambda);
    }

    @Test
    void enrichmentMakesTheLeanWarningMoreSensitiveNeverLess() throws IniParsingException {
        assertFalse(leanWarned(1, 1, 1.12), "12 % lean against the tune's target is below the warning");
        assertTrue(leanWarned(1.04, 1, 1.12), "16.5 % lean against the richer effective target is warned of");
        assertFalse(leanWarned(0.96, 1, 1.12), "a leaner effective target is not used");
        assertTrue(leanWarned(1, 1, 1.16));
        assertTrue(leanWarned(0.96, 1, 1.16), "a leaner effective target never softens the warning");
        assertTrue(leanWarned(1, 0.9, 1.16));
    }

    /** A missing, zero, negative or unreadable coefficient counts as 1: the warning is exactly as without enrichment. */
    @Test
    void anUnusableCorrectionNeverSoftensTheLeanWarning() throws IniParsingException {
        for (double bad : new double[]{Double.NaN, 0, -1, Double.POSITIVE_INFINITY}) {
            assertTrue(leanWarned(bad, 1, 1.16), bad + " in IAT");
            assertTrue(leanWarned(1, bad, 1.16), bad + " in CLT");
            assertTrue(leanWarned(bad, bad, 1.16), bad + " in both");
            assertFalse(leanWarned(bad, bad, 1.12), bad + ": as with 1.00");
        }
        IniFileModel without = withoutCorrectionChannels();
        assertTrue(leanWarned(without, 1.04, 1.06, 1.16), "an INI without the channels warns as without enrichment");
        assertFalse(leanWarned(without, 1.04, 1.06, 1.12));
        assertTrue(leanWarned(without, 0.9, 0.9, 1.16), "nor does a leaner value in undeclared channels soften it");
    }

    // ---- the card's layout ----

    private static void layoutAll(Component c) {
        c.doLayout();
        if (c instanceof Container) {
            for (Component child : ((Container) c).getComponents()) {
                layoutAll(child);
            }
        }
    }

    private static VeStatusStrip strip(boolean horizontal, boolean inline, VeStatus.Line line,
                                       VeStatusStrip.Reading reading, int width) {
        VeStatusStrip strip = new VeStatusStrip();
        strip.setRows(Arrays.asList("Rear", "Front"));
        strip.setHorizontal(horizontal);
        strip.setInline(inline);
        for (int i = 0; i < 2; i++) {
            strip.show(i, line, reading);
        }
        for (int round = 0; round < 3; round++) {
            strip.setSize(width, strip.getPreferredSize().height);
            layoutAll(strip);
        }
        return strip;
    }

    private static boolean cut(VeMessageArea area) {
        List<String> lines = area.wrapped(area.getFontMetrics(area.getFont()), area.getWidth());
        return !lines.isEmpty() && lines.get(lines.size() - 1).endsWith(VeMessageArea.MORE);
    }

    /** The sentence's lines as painted at its width. */
    private static List<String> lines(VeStatusStrip.Row row) {
        return row.text.wrapped(row.text.getFontMetrics(row.text.getFont()), row.text.getWidth());
    }

    private static final VeStatusStrip.Reading PLAIN = new VeStatusStrip.Reading("AFR", "13.4", "14.0");
    private static final VeStatusStrip.Reading BOTH = new VeStatusStrip.Reading("AFR", "13.2", "13.3",
        "table 14.0, +5.6 % fuel for hot air and warm-up", "table 14.0, +5.6 % fuel");
    private static final VeStatus.Line LEARNING = new VeStatus.Line(VeStatus.Level.WORKING, "learning");
    private static final VeStatus.Line LEAN = new VeStatus.Line(VeStatus.Level.DANGER, VeAutotunePane.LEAN_ADDING);

    /**
     * In the column the origin takes the sentence's free second line: the card never grows for it, and a sentence that
     * needs both lines (the LEAN warning) keeps them, with the warning right under the reading.
     */
    @Test
    void inTheColumnTheOriginTakesOnlyTheSentencesFreeLine() throws Exception {
        for (boolean dark : new boolean[]{false, true}) {
            VeCellGridLookTest.withTheme(dark, () -> {
                for (int width : new int[]{301, 340, 510}) {
                    String at = (dark ? "dark " : "light ") + width;
                    VeStatusStrip before = strip(false, false, LEARNING, PLAIN, width);
                    VeStatusStrip after = strip(false, false, LEARNING, BOTH, width);
                    VeStatusStrip.Row row = after.rows.get(0);
                    assertEquals(1, lines(row).size(), at);
                    String shown = after.originForUnitTest(0);
                    assertTrue(shown.equals(BOTH.origin) || shown.equals(BOTH.originShort), at + ": " + shown);
                    assertEquals("", before.originForUnitTest(0), at);
                    assertTrue(row.origin.getPreferredSize().width <= row.origin.getWidth(), at + ": whole");
                    int lineHeight = row.text.getFontMetrics(row.text.getFont()).getHeight();
                    assertTrue(row.origin.getY() >= row.text.getY() + lineHeight, at + ": under the sentence's line");
                    assertTrue(row.origin.getY() + row.origin.getHeight() <= row.text.getY() + row.text.getHeight(),
                        at + ": in the sentence's room");
                    assertEquals(before.getPreferredSize().height, after.getPreferredSize().height,
                        at + ": the card keeps its height");
                    assertEquals(before.rows.get(0).text.getBounds(), row.text.getBounds(), at + ": the sentence stays");
                    assertTrue(row.getAccessibleContext().getAccessibleName().contains(BOTH.origin), at);
                    assertTrue(row.getToolTipText().contains("table 14.0, +5.6&nbsp;% fuel for hot air and warm-up"),
                        at + ": the tooltip has it");

                    VeStatusStrip warnedBefore = strip(false, false, LEAN, PLAIN, width);
                    VeStatusStrip warned = strip(false, false, LEAN, BOTH, width);
                    VeStatusStrip.Row lean = warned.rows.get(0);
                    assertEquals(lines(warnedBefore.rows.get(0)), lines(lean), at + ": the warning's lines are the same");
                    assertFalse(cut(lean.text), at + ": the warning is whole");
                    assertEquals(warnedBefore.rows.get(0).text.getBounds(), lean.text.getBounds(),
                        at + ": the warning stays right under the reading");
                    assertEquals(warnedBefore.getPreferredSize().height, warned.getPreferredSize().height, at);
                    if (lines(lean).size() > 1) {
                        assertEquals("", warned.originForUnitTest(0), at + ": the warning needs both lines");
                    }
                    assertEquals(before.rows.get(0).measured.getFont(), row.measured.getFont(), at + ": reading size");
                    assertEquals(warnedBefore.rows.get(0).text.getFont(), lean.text.getFont(), at + ": warning size");
                    assertTrue(lean.getAccessibleContext().getAccessibleName().contains(BOTH.origin), at);
                }
            });
        }
    }

    /**
     * Side by side, at every width: wherever the short origin shows, the sentence keeps the lines it has without it and
     * is not cut, and the card keeps its height.
     */
    @Test
    void sideBySideTheShortOriginTakesOnlyRoomTheSentenceDoesNotNeed() throws Exception {
        for (boolean dark : new boolean[]{false, true}) {
            VeCellGridLookTest.withTheme(dark, () -> {
                String theme = dark ? "dark" : "light";
                for (boolean inline : new boolean[]{true, false}) {
                    VeStatusStrip wide = strip(true, inline, LEARNING, BOTH, 1250);
                    VeStatusStrip.Row row = wide.rows.get(0);
                    assertEquals(BOTH.originShort, wide.originForUnitTest(0), theme + " inline " + inline);
                    assertFalse(row.origin.isVisible(), "not in the column's place side by side");
                    Rectangle beside = row.originBeside.getBounds();
                    assertFalse(beside.intersects(row.text.getBounds()), theme);
                    assertFalse(beside.intersects(row.measured.getBounds()), theme);
                    assertTrue(beside.x + beside.width <= row.measured.getX() + 1, theme + ": left of the reading");
                    boolean shown = false;
                    boolean hidden = false;
                    for (VeStatus.Line line : new VeStatus.Line[]{LEARNING, LEAN}) {
                        for (int width = 500; width <= 1400; width += 25) {
                            String at = theme + " inline " + inline + " " + line.text + " at " + width;
                            VeStatusStrip without = strip(true, inline, line, PLAIN, width);
                            VeStatusStrip with = strip(true, inline, line, BOTH, width);
                            VeStatusStrip.Row plainRow = without.rows.get(0);
                            VeStatusStrip.Row withRow = with.rows.get(0);
                            assertEquals(without.getPreferredSize().height, with.getPreferredSize().height, at);
                            if (withRow.originBeside.isVisible()) {
                                shown = true;
                                assertTrue(lines(withRow).size() <= Math.max(1, lines(plainRow).size()),
                                    at + ": its lines");
                                assertFalse(cut(withRow.text), at + ": not cut");
                                assertTrue(withRow.originBeside.getPreferredSize().width
                                    <= withRow.originBeside.getWidth(), at + ": whole");
                                assertFalse(withRow.originBeside.getBounds().intersects(withRow.text.getBounds()), at);
                            } else {
                                hidden = true;
                                assertEquals("", with.originForUnitTest(0), at);
                            }
                            assertTrue(withRow.getAccessibleContext().getAccessibleName().contains(BOTH.origin),
                                at + ": the accessible name always says where the target comes from");
                        }
                    }
                    assertTrue(shown && hidden, theme + ": both cases were met");
                }
            });
        }
    }

    @Test
    void withoutEnrichmentTheCardIsAsBefore() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (boolean horizontal : new boolean[]{false, true}) {
                VeStatusStrip strip = strip(horizontal, false, LEARNING, PLAIN, 400);
                VeStatusStrip.Row row = strip.rows.get(0);
                assertFalse(row.origin.isVisible());
                assertFalse(row.originBeside.isVisible());
                assertEquals("", strip.originForUnitTest(0));
                int height = strip.getPreferredSize().height;
                // A reading with enrichment and then without: nothing stays, and the card never changed its height.
                strip.show(0, LEARNING, BOTH);
                assertEquals(height, strip.getPreferredSize().height);
                strip.show(0, LEARNING, PLAIN);
                assertFalse(row.origin.isVisible());
                assertFalse(row.originBeside.isVisible());
                assertEquals(height, strip.getPreferredSize().height);
                assertFalse(row.getToolTipText().contains("table 14.0"));
            }
        });
    }

    // ---- the pane ----

    private static VeAutotuneLivePaneTest.Rig rig() throws IniParsingException {
        VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(VeAutotuneTestModel.ini(),
            VeAutotuneTestModel.image(METRIC), null);
        rig.pane.statusClock = () -> rig.time;
        return rig;
    }

    private static VeAutotuneLivePaneTest.Rig newRig() {
        try {
            return rig();
        } catch (IniParsingException e) {
            throw new AssertionError(e);
        }
    }

    private static final String AIR_MESSAGE = "The tune adds 4 % fuel for hot air. Live tuning keeps it: the mixture "
        + "reads 4 % richer than the target table.";
    private static final String AIR_MESSAGE_BEFORE = "The tune adds 4 % fuel for hot air. Live tuning will keep it: the "
        + "mixture will read 4 % richer than the target table.";

    @Test
    void theMessageShowsWithTheChecklistAndWhileLiveTuningRunsAndIsNeverAProblem() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = newRig();
            VeAutotunePane pane = rig.pane;
            rig.frames(lean(1, 1), 1);
            assertTrue(pane.introCard.isVisible(), "the checklist shows before the first session");
            assertEquals("", pane.noteState.getText(), "no enrichment, nothing said");

            rig.frames(lean(1.04, 1), 1);
            assertEquals(AIR_MESSAGE_BEFORE, pane.noteState.getText(), "before Start it says what live tuning will do");
            String all = pane.messageArea.text();
            assertTrue(all.contains("\n" + AIR_MESSAGE_BEFORE) || all.equals(AIR_MESSAGE_BEFORE),
                "on a line of its own: " + all);
            for (int t = 0; t < 2; t++) {
                assertNotEquals(VeStatus.Level.DANGER, pane.statusStrip.levelForUnitTest(t), "never a problem");
            }
            assertTrue(pane.detailsText().contains("Fuel for temperature\n  IAT correction 1.040 (+4 %), CLT correction "
                + "1.000 (+0 %): live tuning aims at the target / 1.040.\n"), pane.detailsText());
            assertTrue(pane.detailsText().contains("  " + AIR_MESSAGE_BEFORE + "\n"), "Details has the message too");
            assertTrue(pane.detailsText().contains("Target  1.000 (aims at 0.962)"),
                "the readings line names both targets: " + pane.detailsText());

            pane.introCard.hide.doClick();
            rig.frames(lean(1.04, 1), 0.3);
            assertEquals("", pane.noteState.getText(), "neither the checklist nor live tuning: nothing said");

            pane.start.doClick();
            assertTrue(pane.liveActive());
            assertTrue(rig.windowText.contains("The tune adds 4 % fuel now for hot intake air; live tuning will keep "
                + "this extra fuel, so the mixture will read about 4 % richer than the target table."), rig.windowText);
            rig.frames(lean(1.04, 1), 2);
            assertEquals(AIR_MESSAGE, pane.noteState.getText());
            for (int t = 0; t < 2; t++) {
                VeStatus.Level level = pane.statusStrip.levelForUnitTest(t);
                assertNotEquals(VeStatus.Level.DANGER, level);
                assertNotEquals(VeStatus.Level.ACTION, level);
            }
            // The test frames read lambda: 1.00 / 1.04.
            assertTrue(pane.statusStrip.readingForUnitTest(REAR).endsWith("target 0.96"),
                pane.statusStrip.readingForUnitTest(REAR));
            assertTrue(pane.statusStrip.rows.get(REAR).getAccessibleContext().getAccessibleName()
                .contains("table 1.00, +4 % fuel for hot air"));

            rig.frames(lean(1.002, 1), 0.3);
            assertEquals("", pane.noteState.getText(), "within 0.3 % nothing is said");
            assertTrue(pane.statusStrip.readingForUnitTest(REAR).endsWith("target 1.00"));
            assertEquals("", pane.statusStrip.originForUnitTest(REAR));
            assertFalse(pane.detailsText().contains("(aims at"), "the readings line as before");
        });
    }

    /** A correction hovering at the threshold flickers neither the message nor the card. */
    @Test
    void aCorrectionAtTheThresholdDoesNotFlicker() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = newRig();
            VeAutotunePane pane = rig.pane;
            rig.frames(lean(1.006, 1), 1);
            String message = pane.noteState.getText();
            assertFalse(message.isEmpty());
            String reading = pane.statusStrip.readingForUnitTest(REAR);
            String target = reading.substring(reading.indexOf("target"));
            int height = pane.statusStrip.getPreferredSize().height;
            java.util.Set<String> messages = new java.util.HashSet<>();
            for (int i = 0; i < 30; i++) {
                rig.frames(lean(i % 2 == 0 ? 1.004 : 1.006, 1), 0.1);
                messages.add(pane.noteState.getText());
                assertEquals(height, pane.statusStrip.getPreferredSize().height);
                String now = pane.statusStrip.readingForUnitTest(REAR);
                assertEquals(target, now.substring(now.indexOf("target")));
            }
            assertEquals(Collections.singleton(message), messages);
            assertTrue(pane.statusStrip.rows.get(REAR).getAccessibleContext().getAccessibleName()
                .contains("table 1.00, +0.6 % fuel"));
        });
    }

    @Test
    void withoutEnrichmentTheStartWindowSaysNothingAboutIt() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = newRig();
            rig.frames(lean(1, 1), 1);
            rig.pane.start.doClick();
            assertFalse(rig.windowText.contains("The tune adds"), rig.windowText);
            assertFalse(rig.windowText.contains("The tune takes"), rig.windowText);
            assertTrue(rig.windowText.contains("A cylinder that runs lean keeps getting more fuel"), rig.windowText);
        });
    }

    @Test
    void theMessageAreaStartsEachNoteOnALineOfItsOwn() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JLabel first = new JLabel("Accel enrichment is off while live tuning writes: open the throttle gently.");
            JLabel note = new JLabel("The tune adds 4 % fuel for hot air. Live tuning keeps it.");
            JLabel slow = new JLabel("Live data 9 a second: cells fill slowly.");
            VeMessageArea area = new VeMessageArea(1, first, note, slow);
            area.setOwnLine(note);
            area.setOwnLine(slow);
            FontMetrics metrics = area.getFontMetrics(area.getFont());
            // [tag:ve_no_break] The wrapped lines keep a number and its unit together.
            assertEquals(Arrays.asList(first.getText(), note.getText().replace("4 %", "4\u00a0%"), slow.getText()),
                area.wrapped(metrics, 4000), "wide: still a line each");
            int narrow = metrics.stringWidth("The tune adds 4 % fuel now");
            for (String line : area.wrapped(metrics, narrow)) {
                assertFalse(line.contains("gently. The") || line.contains("it. Live"), line);
            }
            first.setText("");
            assertEquals(Arrays.asList(note.getText().replace("4 %", "4\u00a0%"), slow.getText()),
                area.wrapped(metrics, 4000), "no empty line where a message is empty");
            note.setText("");
            slow.setText("");
            first.setText("One.");
            JLabel second = new JLabel("Two.");
            VeMessageArea plain = new VeMessageArea(1, first, second);
            assertEquals(Collections.singletonList("One.  Two.".replaceAll(" +", " ")), plain.wrapped(metrics, 4000),
                "other messages still share a line");
        });
    }

    // ---- slow live data ----

    @Test
    void theFrameRateSaysSlowDataOnlyAfterAFewSeconds() {
        VeFrameRate rate = new VeFrameRate();
        double time = 0;
        for (; time < 10; time += 0.05) {
            rate.add(time);
        }
        assertEquals(20, rate.rate(), 0.5);
        assertEquals("", rate.text(true), "20 frames a second are not slow");

        rate.reset();
        for (time = 0; time < 3.5; time += 0.1) {
            rate.add(time);
        }
        assertEquals("", rate.text(false), "slow for less than three seconds after the rate is known");
        for (; time < 5; time += 0.1) {
            rate.add(time);
        }
        assertEquals("Live data 10 a second: cells below high load fill slowly.", rate.text(false));
        assertEquals("Live data 10 a second: cells below high load fill slowly. The full "
            + "data log slows it.", rate.text(true));

        // A gap is lost data, not slow data: counting starts again.
        rate.add(time + 2);
        assertEquals("", rate.text(false));
        rate.reset();
        for (time = 0; time < 6; time += 1 / 9.2) {
            rate.add(time);
        }
        assertEquals("Live data 9 a second: cells below high load fill slowly.", rate.text(false));
        // [tag:ve_high_load_real_time] A high-load reading counts the time it covers up to 0.12 s: slower than 8.5 a
        // second the high-load cells fill more slowly too.
        rate.reset();
        for (time = 0; time < 6; time += 1 / 7.6) {
            rate.add(time);
        }
        assertEquals("Live data 8 a second: cells fill slowly.", rate.text(false));
    }

    /** Frames that scatter as polls do: the line comes once and then holds its number. */
    @Test
    void theSlowDataLineHoldsStillWhenFramesScatter() {
        java.util.Random random = new java.util.Random(7);
        for (double[] spread : new double[][]{{0.09, 0.13}, {0.095, 0.125}, {0.085, 0.135}}) {
            VeFrameRate rate = new VeFrameRate();
            String last = "";
            int changes = 0;
            for (double time = 0; time < 30; time += spread[0] + random.nextDouble() * (spread[1] - spread[0])) {
                rate.add(time);
                String text = rate.text(false);
                if (!text.equals(last)) {
                    changes++;
                    last = text;
                }
            }
            assertEquals(1, changes, "said once and kept: " + last);
            assertTrue(last.startsWith("Live data 9 a second") || last.startsWith("Live data 8 a second"),
                last);
        }
        // Around the threshold: once said, it stays until the data is clearly fast again.
        VeFrameRate rate = new VeFrameRate();
        double time = 0;
        for (; time < 6; time += 1 / 12.0) {
            rate.add(time);
        }
        assertTrue(rate.slow());
        for (int i = 0; i < 400; i++) {
            time += i % 2 == 0 ? 1 / 14.0 : 1 / 16.5;
            rate.add(time);
            assertTrue(rate.slow(), "between 14 and 16.5 a second it does not go, frame " + i);
        }
        for (int i = 0; i < 60; i++) {
            time += 1 / 20.0;
            rate.add(time);
        }
        assertFalse(rate.slow(), "20 a second clears it");
    }

    @Test
    void thePaneSaysSlowDataWhileItCollectsAndNamesTheFullLogWhenThatIsTheCause() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = newRig();
            VeAutotunePane pane = rig.pane;
            pane.fullLog = () -> false;
            rig.frames(lean(1, 1), 6);
            assertEquals("", pane.slowState.getText(), "not collecting: nothing said");

            pane.preview.doClick();
            assertTrue(pane.collect.isSelected());
            rig.frames(lean(1, 1), 2);
            assertEquals("", pane.slowState.getText(), "not for a short while");
            rig.frames(lean(1, 1), 3);
            // The test frames come 10 times a second.
            assertEquals("Live data 10 a second: cells below high load fill slowly.",
                pane.slowState.getText());
            assertTrue(pane.messageArea.text().endsWith("\n" + pane.slowState.getText())
                || pane.messageArea.text().equals(pane.slowState.getText()), "on a line of its own");
            assertEquals("", pane.noteState.getText());
            pane.fullLog = () -> true;
            rig.frames(lean(1, 1), 0.2);
            assertEquals("Live data 10 a second: cells below high load fill slowly. The "
                + "full data log slows it.", pane.slowState.getText());
            assertNotEquals(VeStatus.Level.DANGER, pane.statusStrip.levelForUnitTest(REAR));
            assertTrue(pane.detailsText().contains("  " + pane.slowState.getText() + "\n"), "Details has it");

            pane.preview.doClick();
            rig.frames(lean(1, 1), 0.2);
            assertEquals("", pane.slowState.getText(), "the preview paused: nothing said");
            pane.showFrames(Collections.emptyList());
            assertEquals("", pane.slowState.getText());
        });
    }

    /**
     * Slow data that pauses for a moment: the card does not call the data paused or just started while the line below
     * says how many frames a second arrive; with data that is not slow it says what it said before.
     */
    @Test
    void aPauseInSlowDataIsCalledThat() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = newRig();
            VeAutotunePane pane = rig.pane;
            rig.frames(lean(1, 1), 1);
            pane.preview.doClick();
            assertTrue(pane.collect.isSelected());
            rig.frames(lean(1, 1), 1.5);
            assertEquals("", pane.slowState.getText(), "not slow yet");
            pane.pauseForUnitTest(0.3);
            rig.frames(lean(1, 1), 0.6);
            assertEquals("waiting: live data paused or just started", pane.statusStrip.textForUnitTest(REAR));

            rig.frames(lean(1, 1), 5);
            assertFalse(pane.slowState.getText().isEmpty(), "slow now");
            pane.pauseForUnitTest(0.3);
            rig.frames(lean(1, 1), 0.6);
            assertEquals(VeAutotunePane.SLOW_GAP, pane.statusStrip.textForUnitTest(REAR));
            assertEquals(VeStatus.Level.WAITING, pane.statusStrip.levelForUnitTest(REAR));
            assertFalse(pane.slowState.getText().isEmpty(), "and the line still says why");
        });
    }
}
