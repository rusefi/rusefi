package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Random;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.LOAD_BINS_KPA;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.RPM_BINS;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/** The operator's change limits and high-load start: checks, saving, rows, and what proposals make of them. */
class VeLimitsTest {
    private static final boolean METRIC = true;
    private static final boolean IMPERIAL = false;

    /** Valid random limits, on a 0.1 % grid, high load from 20 to 100 kPa. */
    static VeLimits random(Random random) {
        double step = between(random, 0.5, 25);
        double session = between(random, Math.max(step, 1), 50);
        // A leaner limit at high load is 0 or at least the smallest general one.
        double stepLeaner = random.nextInt(5) == 0 ? 0 : between(random, 0.5, step);
        double sessionLeaner = random.nextInt(5) == 0 && stepLeaner == 0 ? 0
            : between(random, Math.max(stepLeaner, 1), session);
        double stepRicher = between(random, step, 25);
        double sessionRicher = between(random, Math.max(stepRicher, session), 50);
        VeLimits limits = VeLimits.DEFAULTS.withPercents(new double[]{step, stepLeaner, session, sessionLeaner,
            stepRicher, sessionRicher}).withHighLoadKpa(Math.rint(between(random, 20, 100)));
        assertTrue(VeLimits.valid(limits.percents()), limits.toString());
        return limits;
    }

    private static double between(Random random, double low, double high) {
        double value = Math.rint((low + random.nextDouble() * (high - low)) * 10) / 10;
        return Math.max(low, Math.min(high, value));
    }

    private static double[] percents(double... values) {
        return values;
    }

    /** The owner's choice: TunerStudio's 50 % everywhere ({@link VeTunerStudioLimitsTest}). */
    @Test
    void defaultsAreTheOwnersValues() {
        VeLimits limits = VeLimits.DEFAULTS;
        assertEquals(0.5, limits.maxStepUp(false), 1e-12);
        assertEquals(0.5, limits.maxStepDown(false), 1e-12);
        assertEquals(0.5, limits.maxStepDown(true), 1e-12);
        assertEquals(0.5, limits.maxStepUp(true), 1e-12);
        assertEquals(0.5, limits.maxSessionUp(false), 1e-12);
        assertEquals(0.5, limits.maxSessionDown(false), 1e-12);
        assertEquals(0.5, limits.maxSessionDown(true), 1e-12);
        assertEquals(0.5, limits.maxSessionUp(true), 1e-12);
        assertEquals(75, limits.highLoadKpa, 0);
        assertTrue(VeLimits.valid(limits.percents()));
        // Equal pairs are named once (words-6).
        assertEquals("+50 % / -50 % per update", limits.stepText());
        assertEquals("+50 % / -50 % per session", limits.sessionText());
    }

    @Test
    void numbersAreReadWithAPointOrAComma() {
        assertEquals(2.5, VeLimits.parse("2,5"), 0);
        assertEquals(2.5, VeLimits.parse(" 2.5 "), 0);
        assertEquals(0.5, VeLimits.parse(",5"), 0);
        assertEquals(5, VeLimits.parse("5"), 0);
        for (String junk : new String[]{"", "abc", "5 %", "1e3", "NaN", "Infinity", "2,5,1", "--1", "0x10", null}) {
            assertTrue(Double.isNaN(VeLimits.parse(junk)), junk);
        }
    }

    @Test
    void eachValueIsCheckedWithAMessageAndNothingIsCorrected() {
        String[] ok = VeLimits.problems(percents(5, 2, 15, 6, 15, 30));
        for (String problem : ok) {
            assertNull(problem);
        }
        // The edges of every range are allowed.
        assertTrue(VeLimits.valid(percents(0.5, 0, 1, 0, 0.5, 1)));
        assertTrue(VeLimits.valid(percents(25, 25, 50, 50, 25, 50)));
        assertTrue(VeLimits.valid(percents(50, 50, 50, 50, 50, 50)));
        String[] problems = VeLimits.problems(percents(0.4, 0, 0.9, 0, 51, 51));
        assertEquals("Enter 0.5 to 50 %.", problems[VeLimits.Setting.STEP.ordinal()]);
        assertEquals("Enter 1 to 50 %.", problems[VeLimits.Setting.SESSION.ordinal()]);
        assertEquals("Enter 0.5 to 50 %.", problems[VeLimits.Setting.STEP_RICHER_HIGH_LOAD.ordinal()]);
        assertEquals("Enter 1 to 50 %.", problems[VeLimits.Setting.SESSION_RICHER_HIGH_LOAD.ordinal()]);
        assertEquals("Enter a number, such as 5 or 2,5.",
            VeLimits.problems(percents(Double.NaN, 2, 15, 6, 15, 30))[0]);
        // Per update no more than per session.
        assertEquals("May not be more than the change per session (4 %).",
            VeLimits.problems(percents(5, 2, 4, 2, 15, 30))[VeLimits.Setting.STEP.ordinal()]);
        // Leaner at high load no more than the general limits.
        assertEquals("May not be more than the change per update (5 %).",
            VeLimits.problems(percents(5, 6, 15, 6, 15, 30))[VeLimits.Setting.STEP_LEANER_HIGH_LOAD.ordinal()]);
        assertEquals("May not be more than the change per session (15 %).",
            VeLimits.problems(percents(5, 2, 15, 16, 15, 30))[VeLimits.Setting.SESSION_LEANER_HIGH_LOAD.ordinal()]);
        assertEquals("May not be more than the leaner change per session at high load (1 %).",
            VeLimits.problems(percents(5, 2, 15, 1, 15, 30))[VeLimits.Setting.STEP_LEANER_HIGH_LOAD.ordinal()]);
        // Richer at high load not less than the general limits.
        assertEquals("May not be less than the change per update (5 %).",
            VeLimits.problems(percents(5, 2, 15, 6, 4, 30))[VeLimits.Setting.STEP_RICHER_HIGH_LOAD.ordinal()]);
        assertEquals("May not be less than the change per session (15 %).",
            VeLimits.problems(percents(5, 2, 15, 6, 15, 14))[VeLimits.Setting.SESSION_RICHER_HIGH_LOAD.ordinal()]);
        assertEquals("May not be more than the richer change per session at high load (20 %).",
            VeLimits.problems(percents(5, 2, 15, 6, 25, 20))[VeLimits.Setting.STEP_RICHER_HIGH_LOAD.ordinal()]);
        assertNull(VeLimits.highLoadKpaProblem(20, 1, "kPa"));
        assertNull(VeLimits.highLoadKpaProblem(400, 1, "kPa"));
        assertEquals("Enter 20 to 400 kPa.", VeLimits.highLoadKpaProblem(19.9, 1, "kPa"));
        assertEquals("Enter 2.9 to 58.02 psi.", VeLimits.highLoadKpaProblem(401, VeLimits.PSI_RATIO, "psi"));
    }

    @Test
    void aLeanerLimitAtHighLoadIsZeroOrAtLeastTheDeadband() throws IniParsingException {
        // Between 0 and the deadband a limit would work as 0 while the texts promised a change.
        String[] problems = VeLimits.problems(percents(5, 0.3, 15, 0.5, 15, 30));
        assertEquals("Enter 0, or 0.5 to 50 %.", problems[VeLimits.Setting.STEP_LEANER_HIGH_LOAD.ordinal()]);
        assertEquals("Enter 0, or 1 to 50 %.", problems[VeLimits.Setting.SESSION_LEANER_HIGH_LOAD.ordinal()]);
        assertTrue(VeLimits.valid(percents(5, 0.5, 15, 1, 15, 30)));
        Node node = new Node();
        VeLimits.DEFAULTS.save(node);
        node.setProperty(VeLimits.Setting.STEP_LEANER_HIGH_LOAD.key, "0.3");
        assertEquals(VeLimits.Setting.STEP_LEANER_HIGH_LOAD.defaultPercent,
            VeLimits.load(node).percent(VeLimits.Setting.STEP_LEANER_HIGH_LOAD), 0);
        assertTrue(VeLimits.damaged(node));
        // The smallest limit other than 0 moves a rich high-load cell.
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune rear = new VeAutotune(ini, VeAutotuneTestModel.image(METRIC), ini.getVeAnalyzeMaps().get(0));
        rear.setLimits(VeLimits.DEFAULTS.withPercents(percents(5, 0.5, 15, 1, 15, 30)));
        feed(rear, frame(METRIC, 2000, 90, 0.9, 1.0));
        VeCellProposal rich = rear.proposal(3, 1);
        assertEquals(VeCellProposal.Status.LIMITED, rich.status);
        assertEquals(49.8, rich.newVe, 1e-9);
    }

    @Test
    void theEntryJustTypedShowsTheRuleItBreaksToo() {
        String[] problems = VeLimits.problems(percents(1, 2, 15, 6, 15, 30));
        assertEquals("May not be more than the change per update (1 %).",
            problems[VeLimits.Setting.STEP_LEANER_HIGH_LOAD.ordinal()]);
        assertEquals("May not be less than the leaner change per update at high load (2 %).",
            problems[VeLimits.Setting.STEP.ordinal()]);
        problems = VeLimits.problems(percents(30 / 2.0, 2, 10, 6, 15, 30));
        assertEquals("May not be less than the change per update, richer or leaner (15 %).",
            problems[VeLimits.Setting.SESSION.ordinal()]);
    }

    @Test
    void highLoadStartingLowerThanByDefaultIsARiskWhenHighLoadMayGetRicher() throws IniParsingException {
        VeLimits forty = VeOldLimits.LIMITS.withHighLoadKpa(40);
        assertTrue(forty.risky(null, true, "kPa"));
        assertFalse(VeLimits.DEFAULTS.risky(null, true, "kPa"));
        assertFalse(forty.withPercents(percents(5, 2, 15, 6, 5, 15)).risky(null, true, "kPa"),
            "no more richer change at high load than elsewhere");
        assertTrue(VeOldLimits.LIMITS.withHighLoadKpa(95).risky(null, true, "kPa"));
        // With the same limits at every load, where high load starts gives no row a larger one.
        assertFalse(VeLimits.DEFAULTS.withHighLoadKpa(40).risky(null, true, "kPa"));
        assertFalse(VeLimits.DEFAULTS.withHighLoadKpa(95).risky(null, true, "kPa"));
        assertFalse(VeOldLimits.LIMITS.withHighLoadKpa(95).withPercents(percents(5, 5, 15, 15, 15, 30))
            .risky(null, true, "kPa"), "no less leaner change at high load than elsewhere");
        // A load that is not MAP: below the top third.
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.image(METRIC);
        image.getContent()[138] = 2;
        VeAutotune tps = new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0));
        assertFalse(VeLimits.DEFAULTS.risky(tps.ve.y, false, tps.loadUnit));
        assertFalse(forty.risky(tps.ve.y, false, tps.loadUnit), "the kPa value is not this axis's");
        assertTrue(VeOldLimits.LIMITS.withHighLoadOther(50, tps.loadUnit).risky(tps.ve.y, false, tps.loadUnit));
    }

    @Test
    void aStartTypedInPsiShowsAsTypedAfterARestart() {
        for (String typed : new String[]{"11", "12", "8", "10.5", "14.5", "10.88"}) {
            double kpa = VeLimits.enteredKpa(VeLimits.parse(typed), VeLimits.PSI_RATIO);
            Node node = new Node();
            VeLimits.DEFAULTS.withHighLoadKpa(kpa).save(node);
            assertEquals(typed, VeLimits.number(VeLimits.load(node).highLoadKpa * VeLimits.PSI_RATIO,
                VeLimits.PSI_RATIO), typed);
        }
    }

    @Test
    void aDamagedStartForALoadThatIsNotMapSaysSo() {
        Node node = new Node();
        VeLimits.DEFAULTS.withHighLoadOther(66, "%").save(node);
        assertFalse(VeLimits.damaged(node));
        node.setProperty(VeLimits.HIGH_LOAD_OTHER_KEY, "abc");
        assertTrue(Double.isNaN(VeLimits.load(node).highLoadOther));
        assertTrue(VeLimits.damaged(node));
        Node noUnit = new Node();
        VeLimits.DEFAULTS.save(noUnit);
        noUnit.setProperty(VeLimits.HIGH_LOAD_OTHER_KEY, "66");
        assertTrue(VeLimits.damaged(noUnit));
    }

    @Test
    void thePanelNamesWhatBlocksStartAndApplyAndSavesDefaultsOverDamagedValues() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            java.util.List<VeLimits> given = new java.util.ArrayList<>();
            VeLimitsPanel panel = new VeLimitsPanel(VeOldLimits.LIMITS, true, given::add);
            assertNull(panel.problem());
            int step = VeLimits.Setting.STEP.ordinal();
            panel.fields[step].setText("1");
            assertEquals("May not be less than the leaner change per update at high load (2 %).",
                panel.messages[step].getText(), "the field just typed in");
            assertEquals("Fix the change limits first, then apply. Largest change per update, richer or leaner: May "
                + "not be less than the leaner change per update at high load (2 %).", panel.problem());
            assertTrue(given.isEmpty());
            panel.fields[step].setText("5");
            assertNull(panel.problem());
            // Damaged saved values: the defaults are saved even though they are in force already.
            assertEquals(VeLimitsPanel.DAMAGED, panel.note.getText());
            panel.defaults.doClick();
            assertEquals(java.util.Collections.singletonList(VeLimits.DEFAULTS), given);
            assertEquals("", panel.note.getText());

            // A start typed in psi that is not valid stays, with its message, when the tables are read again.
            VeAutotune psi = new VeAutotune(ini, VeAutotuneTestModel.image(IMPERIAL), ini.getVeAnalyzeMaps().get(0));
            panel.setTable(psi);
            panel.highLoad.setText("500");
            assertEquals("Enter 2.9 to 58.02 psi.", panel.highLoadMessage.getText());
            panel.setTable(new VeAutotune(ini, VeAutotuneTestModel.image(IMPERIAL), ini.getVeAnalyzeMaps().get(0)));
            assertEquals("500", panel.highLoad.getText());
            assertEquals("Enter 2.9 to 58.02 psi.", panel.highLoadMessage.getText());
            assertTrue(panel.problem().startsWith("Fix the change limits first, then apply. High load starts at: "),
                panel.problem());
            // With the same limits at every load, a lower start gives no row a larger one.
            panel.highLoad.setText("2,9");
            assertNull(panel.problem());
            assertFalse(panel.risk.isVisible());
            // Lowering the start gives more rows the larger richer limits: the risk line says so.
            panel.fields[VeLimits.Setting.STEP_LEANER_HIGH_LOAD.ordinal()].setText("5");
            panel.fields[step].setText("5");
            assertNull(panel.problem());
            assertTrue(panel.risk.isVisible());
        });
    }

    @Test
    void messagesUseTheThemesErrorColour() throws Exception {
        java.awt.Color theme = new java.awt.Color(0xFF, 0x80, 0x80);
        Object before = javax.swing.UIManager.get("Console.ErrorText.foreground");
        javax.swing.UIManager.put("Console.ErrorText.foreground", theme);
        try {
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                VeLimitsPanel panel = new VeLimitsPanel(VeLimits.DEFAULTS, false, limits -> {
                });
                assertEquals(theme, panel.messages[0].getForeground());
                assertEquals(theme, panel.highLoadMessage.getForeground());
            });
        } finally {
            javax.swing.UIManager.put("Console.ErrorText.foreground", before);
        }
    }

    @Test
    void savedLimitsComeBackAndDamagedOnesAreTheirDefaults() {
        Node node = new Node();
        assertEquals(VeLimits.DEFAULTS, VeLimits.load(node), "nothing saved yet");
        assertFalse(VeLimits.damaged(node));
        VeLimits mine = VeLimits.DEFAULTS.withPercents(percents(2.5, 0, 10, 0, 20, 40)).withHighLoadKpa(62.5);
        mine.save(node);
        assertEquals(mine, VeLimits.load(node));
        assertFalse(VeLimits.damaged(node));
        VeLimits other = VeLimits.DEFAULTS.withHighLoadOther(66, "%");
        other.save(node);
        assertEquals(other, VeLimits.load(node));

        node.setProperty(VeLimits.Setting.STEP.key, "five");
        node.setProperty(VeLimits.HIGH_LOAD_KPA_KEY, "900");
        VeLimits read = VeLimits.load(node);
        assertEquals(VeLimits.Setting.STEP.defaultPercent, read.percent(VeLimits.Setting.STEP), 0);
        assertEquals(75, read.highLoadKpa, 0);
        assertTrue(VeLimits.damaged(node));

        // Values that are each fine but do not fit together: all defaults.
        Node mixed = new Node();
        VeLimits.DEFAULTS.save(mixed);
        mixed.setProperty(VeLimits.Setting.STEP.key, "20");
        assertEquals(VeLimits.DEFAULTS, VeLimits.load(mixed));
        assertTrue(VeLimits.damaged(mixed));
    }

    @Test
    void highLoadRowsFollowTheStartInStoredKpaInAnyDisplayUnit() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        for (boolean metric : new boolean[]{METRIC, IMPERIAL}) {
            VeAutotune tune = new VeAutotune(ini, VeAutotuneTestModel.image(metric), ini.getVeAnalyzeMaps().get(0));
            String unit = metric ? "kPa" : "psi";
            assertEquals(unit, tune.loadUnit);
            assertArrayEquals(new boolean[]{false, false, false, true}, tune.highLoad);
            assertEquals(metric ? "1 of 4 rows: 90 kPa." : "1 of 4 rows: 13.05 psi.",
                tune.highLoadRowsText(VeLimits.DEFAULTS));
            VeLimits forty = VeLimits.DEFAULTS.withHighLoadKpa(40);
            tune.setLimits(forty);
            assertArrayEquals(new boolean[]{false, true, true, true}, tune.highLoad);
            assertEquals(metric ? "3 of 4 rows: 50 to 90 kPa." : "3 of 4 rows: 7.25 to 13.05 psi.",
                tune.highLoadRowsText(forty));
            // At the breakpoint itself the row counts.
            assertArrayEquals(new boolean[]{false, false, true, true}, tune.highLoadRows(forty.withHighLoadKpa(70)));
            assertEquals("No row counts as high load: the top row is " + (metric ? "90 kPa." : "13.05 psi."),
                tune.highLoadRowsText(forty.withHighLoadKpa(95)));
            assertEquals("Every row counts as high load (4 of 4: " + (metric ? "30 to 90 kPa)." : "4.35 to 13.05 psi)."),
                tune.highLoadRowsText(forty.withHighLoadKpa(20)));
        }
        // A value typed in psi is kept to 0.1 kPa, so it shows the same again and the 75 kPa row still counts.
        assertEquals(75.0, VeLimits.enteredKpa(10.88, VeLimits.PSI_RATIO), 1e-9);
        assertEquals("10.88", VeLimits.number(75 * VeLimits.PSI_RATIO, VeLimits.PSI_RATIO));
        assertEquals(62.5, VeLimits.enteredKpa(62.5, 1), 1e-9);
    }

    @Test
    void theLeanWarningStartsAtTheLowerOfTheSettingAndTheDefault() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune tune = new VeAutotune(ini, VeAutotuneTestModel.image(METRIC), ini.getVeAnalyzeMaps().get(0));
        assertArrayEquals(new boolean[]{false, false, false, true}, tune.warningRows(VeLimits.DEFAULTS));
        assertArrayEquals(new boolean[]{false, false, false, true},
            tune.warningRows(VeLimits.DEFAULTS.withHighLoadKpa(95)), "raising the start never hides the warning");
        assertArrayEquals(new boolean[]{false, true, true, true}, tune.warningRows(VeLimits.DEFAULTS.withHighLoadKpa(40)));
    }

    @Test
    void theHighLoadStartNeverDecidesWhichCellsWaitForTheWallFilm() throws IniParsingException {
        // Raising the start must not hold back fuel for lean high-load cells, lowering it must not let film tails into
        // low-load cells: the same slow ramp learns the same points whatever the setting.
        double[] starts = {VeLimits.DEFAULT_HIGH_LOAD_KPA, VeLimits.MIN_HIGH_LOAD_KPA, VeLimits.MAX_HIGH_LOAD_KPA};
        double[] settling = new double[starts.length];
        double[][] hits = new double[starts.length][];
        for (int i = 0; i < starts.length; i++) {
            IniFileModel ini = VeAutotuneTestModel.ini();
            VeAutotune rear = new VeAutotune(ini, VeAutotuneTestModel.image(METRIC), ini.getVeAnalyzeMaps().get(0));
            rear.setLimits(VeLimits.DEFAULTS.withHighLoadKpa(starts[i]));
            VeAutotuneEngine engine = new VeAutotuneEngine(ini, java.util.Collections.singletonList(rear));
            java.util.function.DoubleUnaryOperator load = t -> 45 + 30 * Math.min(1, Math.max(0, (t - 3) / 0.75));
            for (int f = 0; f < 1400; f++) {
                double t = f * 0.005;
                Map<String, Double> frame = frame(METRIC, 2000, load.applyAsDouble(t), 0.95, 0.95);
                engine.add(new VeAutotuneFrame(t, frame, true, true));
            }
            engine.finish();
            settling[i] = engine.rejectSeconds[VeRejectReason.TRANSIENT.ordinal()];
            hits[i] = new double[]{rear.hits(1, 1), rear.hits(2, 1), rear.hits(3, 1)};
        }
        assertTrue(hits[0][2] > 0, "the 90 kPa row learns during the ramp");
        for (int i = 1; i < starts.length; i++) {
            assertEquals(settling[0], settling[i], 1e-9, "high load from " + starts[i] + " kPa");
            assertArrayEquals(hits[0], hits[i], 1e-9, "high load from " + starts[i] + " kPa");
        }
    }

    @Test
    void loadThatIsNotMapKeepsItsOwnStartApartFromTheKpaValue() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.image(METRIC);
        // veOverrideMode = TPS: the load bins 30..90 are throttle, the top third starts at 70.
        image.getContent()[138] = 2;
        VeAutotune tune = new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0));
        assertFalse(tune.mapBased);
        assertArrayEquals(new boolean[]{false, false, true, true}, tune.highLoad);
        // The kPa value is never read as throttle.
        assertArrayEquals(new boolean[]{false, false, true, true},
            tune.highLoadRows(VeLimits.DEFAULTS.withHighLoadKpa(20)));
        VeLimits fifty = VeLimits.DEFAULTS.withHighLoadOther(50, tune.loadUnit);
        assertArrayEquals(new boolean[]{false, true, true, true}, tune.highLoadRows(fifty));
        // A value entered for another unit is not used either.
        assertArrayEquals(new boolean[]{false, false, true, true},
            tune.highLoadRows(VeLimits.DEFAULTS.withHighLoadOther(50, tune.loadUnit + "x")));
        // The lean warning: the lower of the setting and the top third.
        assertArrayEquals(new boolean[]{false, false, true, true},
            tune.warningRows(VeLimits.DEFAULTS.withHighLoadOther(90, tune.loadUnit)));
    }

    @Test
    void zeroMeansNoLeanerChangeAtHighLoadAndRicherHasItsOwnLimit() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        for (boolean metric : new boolean[]{METRIC, IMPERIAL}) {
            VeAutotune rear = new VeAutotune(ini, VeAutotuneTestModel.image(metric), ini.getVeAnalyzeMaps().get(0));
            VeLimits limits = VeLimits.DEFAULTS.withPercents(percents(5, 0, 15, 0, 20, 30));
            rear.setLimits(limits);
            feed(rear, frame(metric, 2000, 90, 0.8, 1.0));
            feed(rear, frame(metric, 3000, 90, 1.3, 1.0));
            feed(rear, frame(metric, 2000, 70, 0.8, 1.0));
            VeCellProposal rich = rear.proposal(3, 1);
            assertEquals(VeCellProposal.Status.LIMITED, rich.status);
            assertEquals(rich.oldVe, rich.newVe, 0);
            assertFalse(rich.learned());
            VeTableCells cells = VeTestCells.of(limits, rear);
            String held = cells.sentence(0, 3, 1);
            assertTrue(held.startsWith("Needs about ") && held.endsWith(" % less fuel, but no fuel is taken out here: the "
                + "limit at high load is 0 %."), held);
            assertEquals(60.0, rear.proposal(3, 2).newVe, 1e-9, "20 % richer at high load");
            assertEquals(47.5, rear.proposal(2, 1).newVe, 1e-9, "5 % leaner below high load");
            String limited = cells.sentence(0, 2, 1);
            assertTrue(limited.endsWith(", more than one step may change: Apply takes out 5 %."), limited);
        }
    }

    private static void feed(VeAutotune tune, Map<String, Double> frame) {
        for (int i = 0; i < VeAutotuneTestModel.FULL_FRAMES; i++) {
            assertTrue(tune.sample(frame, true), () -> "rejected: " + tune.reason);
        }
    }

    /** Random limits and data: a proposal keeps to its limits exactly, on the VE grid. */
    @Test
    void proposalsKeepToRandomLimitsExactly() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        int learned = 0;
        for (int seed = 0; seed < 200; seed++) {
            Random random = new Random(seed);
            VeLimits limits = random(random);
            VeAutotune tune = new VeAutotune(ini, VeAutotuneTestModel.image(random.nextBoolean()),
                ini.getVeAnalyzeMaps().get(0));
            for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
                for (int col = 0; col < RPM_BINS.length; col++) {
                    Map<String, Double> frame = frame(true, RPM_BINS[col], LOAD_BINS_KPA[row],
                        0.7 + random.nextDouble() * 0.7, 1.0);
                    int count = random.nextInt(40);
                    for (int i = 0; i < count; i++) {
                        tune.sample(frame, true);
                    }
                }
            }
            for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
                boolean high = tune.highLoadRows(limits)[row];
                for (int col = 0; col < RPM_BINS.length; col++) {
                    VeCellProposal cell = tune.proposal(row, col, 0, false, true, limits);
                    String where = "seed " + seed + " " + limits + " cell " + row + "," + col;
                    assertTrue(cell.newVe <= cell.oldVe * (1 + limits.maxStepUp(high)) + 1e-9, where);
                    assertTrue(cell.newVe >= cell.oldVe * (1 - limits.maxStepDown(high)) - 1e-9, where);
                    assertEquals(Math.rint(cell.newVe * 10) / 10, cell.newVe, 1e-9, where);
                    learned += cell.learned() ? 1 : 0;
                }
            }
        }
        assertTrue(learned > 500, "learned " + learned);
    }

    @Test
    void theStartWindowNamesTheLimitsInForceAndWhatIsNotASetting() {
        VeLimits wide = VeLimits.DEFAULTS.withPercents(percents(10, 10, 25, 25, 25, 50)).withHighLoadKpa(40);
        String text = VeLiveWindow.text(wide, "from 50 kPa", false, false, false, false);
        assertTrue(text.contains("each change of a cell's fuel is at most +10 % / -10 % per update (+25 % / -10 % at "
            + "high load). Over one session a cell's fuel moves at most +25 % / -25 % per session (+50 % / -25 % at "
            + "high load) from the fuel at Start. High load: from 50 kPa."), text);
        assertTrue(text.contains("a high-load cell can get up to 25 % richer per update and 50 % richer per session "
            + "from a false reading"), text);
        // The first leaner step in a cell is the setting's: no smaller one is said.
        assertFalse(text.contains("first leaner step"), text);
        assertTrue(VeLimits.DEFAULTS.withPercents(percents(5, 0, 15, 0, 15, 30)).stepText()
            .contains("(+15 % / no leaner change at high load)"));
    }
}
