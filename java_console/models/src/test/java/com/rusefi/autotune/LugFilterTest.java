package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.rusefi.autotune.AutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_lug_filter] The lugging filter: no cell learns a reading at or below its RPM, from its load up to the start
 * of the warning rows, of a table whose load is MAP; every other reading is learned as without it.
 */
class LugFilterTest {
    private static final boolean METRIC = true;
    private static final Limits ON = Limits.DEFAULTS;
    private static final Limits OFF = Limits.DEFAULTS.withoutLugFilter();

    private static Autotune tune(IniFileModel ini, ConfigurationImage image, int map, Limits limits) {
        Autotune tune = new Autotune(ini, image, ini.getVeAnalyzeMaps().get(map));
        tune.setLimits(limits);
        return tune;
    }

    /** Every cell's learned data and proposal, as text. */
    private static String data(Autotune tune) {
        StringBuilder text = new StringBuilder();
        for (int row = 0; row < tune.ve.y.length; row++) {
            for (int col = 0; col < tune.ve.x.length; col++) {
                CellProposal p = tune.proposal(row, col);
                text.append(row).append('/').append(col).append(' ').append(tune.hits(row, col)).append(' ')
                    .append(tune.seconds(row, col)).append(' ').append(p.status).append(' ').append(p.factor)
                    .append(' ').append(p.newVe).append(' ').append(tune.leanStats.summary(row, col).hits)
                    .append(';');
            }
        }
        return text.toString();
    }

    private static boolean noData(Autotune tune) {
        for (int row = 0; row < tune.ve.y.length; row++) {
            for (int col = 0; col < tune.ve.x.length; col++) {
                if (tune.hits(row, col) != 0 || tune.leanStats.summary(row, col).hits != 0) {
                    return false;
                }
            }
        }
        return true;
    }

    /** New test 1: a lugging reading is refused with its reason, no cell learns it, its seconds count. */
    @Test
    void aLuggingReadingIsLearnedByNoCellAndItsSecondsCount() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        ConfigurationImage image = AutotuneTestModel.image(METRIC);
        for (int map = 0; map < 2; map++) {
            for (double lambda : new double[]{1.1, 0.9}) {
                Autotune tune = tune(ini, image, map, ON);
                for (int i = 0; i < 20; i++) {
                    assertFalse(tune.sample(frame(METRIC, 1000, 60, lambda, lambda), true), "map " + map);
                    assertEquals(RejectReason.LUGGING, tune.reason);
                }
                assertTrue(noData(tune), data(tune));
                assertEquals(20 * Autotune.NOMINAL_FRAME_SECONDS,
                    tune.rejectSeconds[RejectReason.LUGGING.ordinal()], 1e-9);
                assertEquals("Engine lugging", RejectReason.LUGGING.text);
                // The same readings with the filter off are learned.
                Autotune off = tune(ini, image, map, OFF);
                AutotuneTestModel.feed(off, frame(METRIC, 1000, 60, lambda, lambda), 20);
                assertFalse(noData(off));
            }
        }
    }

    /** New test 2: the edges of the zone. */
    @Test
    void theZonesEdges() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        ConfigurationImage image = AutotuneTestModel.image(METRIC);
        Object[][] cases = {
            {1300.0, 60.0, true, "RPM at the setting"},
            {1300.5, 60.0, false, "RPM just above"},
            {1000.0, 55.0, true, "load at the setting"},
            {1000.0, 54.9, false, "load just below"},
            {1000.0, 74.9, true, "load just below the high-load start"},
            {1000.0, 75.0, false, "load at the high-load start"},
        };
        for (Object[] c : cases) {
            double rpm = (Double) c[0];
            double load = (Double) c[1];
            boolean lugs = (Boolean) c[2];
            Autotune tune = tune(ini, image, 0, ON);
            Autotune off = tune(ini, image, 0, OFF);
            for (int i = 0; i < 5; i++) {
                tune.sample(frame(METRIC, rpm, load, 1.05, 1.05), true);
                off.sample(frame(METRIC, rpm, load, 1.05, 1.05), true);
            }
            assertEquals(lugs ? RejectReason.LUGGING : null, tune.reason, (String) c[3]);
            if (lugs) {
                assertTrue(noData(tune), c[3] + ": " + data(tune));
            } else {
                assertEquals(data(off), data(tune), (String) c[3]);
            }
        }
    }

    /**
     * New test 3: the top edge is the start of the warning rows. Rows at 70, 75 and 85 kPa: 73 kPa is learned by no
     * cell, 75 and 80 kPa as with the filter off; so too with high load from 90 kPa (the warning rows never lose a
     * reading); with high load from 60 kPa the zone is 55 up to 60 kPa.
     */
    @Test
    void theTopEdgeIsTheStartOfTheWarningRows() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        ConfigurationImage image = AutotuneTestModel.withBins(AutotuneTestModel.image(METRIC),
            AutotuneTestModel.RPM_BINS, new double[]{30, 70, 75, 85});
        for (double highLoad : new double[]{75, 90}) {
            Limits on = ON.withHighLoadKpa(highLoad);
            Limits off = on.withoutLugFilter();
            Autotune lugged = tune(ini, image, 0, on);
            TestFeed.lean(lugged, 1000, 73);
            assertTrue(noData(lugged), "73 kPa, high load from " + highLoad + ": " + data(lugged));
            for (double load : new double[]{75, 80}) {
                Autotune withFilter = tune(ini, image, 0, on);
                Autotune without = tune(ini, image, 0, off);
                TestFeed.lean(withFilter, 1000, load);
                TestFeed.lean(without, 1000, load);
                assertFalse(noData(without));
                assertEquals(data(without), data(withFilter), load + " kPa, high load from " + highLoad);
            }
        }
        Limits sixty = ON.withHighLoadKpa(60);
        for (double load : new double[]{54, 55, 59.9, 60, 62}) {
            Autotune withFilter = tune(ini, image, 0, sixty);
            Autotune without = tune(ini, image, 0, sixty.withoutLugFilter());
            TestFeed.lean(withFilter, 1000, load);
            TestFeed.lean(without, 1000, load);
            boolean zone = load >= 55 && load < 60;
            if (zone) {
                assertTrue(noData(withFilter), load + " kPa: " + data(withFilter));
            } else {
                assertEquals(data(without), data(withFilter), load + " kPa, high load from 60");
            }
        }
    }

    /** Frames for a table, all at one point. */
    private static final class TestFeed {
        static void lean(Autotune tune, double rpm, double load) {
            for (int i = 0; i < 20; i++) {
                tune.sample(frame(METRIC, rpm, load, 1.06, 1.06), true);
            }
        }
    }

    /** A table whose load is not MAP: nothing changes. */
    @Test
    void aTableWhoseLoadIsNotMapIsNeverFiltered() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        ConfigurationImage image = AutotuneTestModel.image(METRIC);
        // veOverrideMode = TPS: the load bins 30..90 are throttle.
        image.getContent()[138] = 2;
        Autotune withFilter = tune(ini, image, 0, ON);
        Autotune without = tune(ini, image, 0, OFF);
        assertFalse(withFilter.mapBased);
        TestFeed.lean(withFilter, 1000, 60);
        TestFeed.lean(without, 1000, 60);
        assertNotEquals(RejectReason.LUGGING, withFilter.reason);
        assertEquals(data(without), data(withFilter));
        assertFalse(withFilter.lugOnly(1, 0));
    }

    /** New test 6: the three settings are stored, read back, default when absent, damaged values use defaults. */
    @Test
    void theSettingsAreStoredAndReadBack() {
        Map<String, String> empty = new java.util.HashMap<>();
        Limits read = Limits.load(empty::get);
        assertTrue(read.lugOn);
        assertEquals(1300, read.lugRpm, 0);
        assertEquals(55, read.lugKpa, 0);

        // Limits stored before the filter existed: the filter's defaults.
        Map<String, String> old = new java.util.HashMap<>();
        AutotuneTestModel.TEST_LIMITS.save(old::put);
        old.remove(Limits.LUG_ON_KEY);
        old.remove(Limits.LUG_RPM_KEY);
        old.remove(Limits.LUG_KPA_KEY);
        assertEquals(AutotuneTestModel.TEST_LIMITS, Limits.load(old::get));

        Map<String, String> node = new java.util.HashMap<>();
        Limits mine = Limits.DEFAULTS.withLugFilter(false, 1150, 62.5);
        mine.save(node::put);
        assertEquals("false", node.get(Limits.LUG_ON_KEY));
        assertEquals(mine, Limits.load(node::get));
        assertNotEquals(Limits.DEFAULTS, mine);

        node.put(Limits.LUG_RPM_KEY, "fast");
        node.put(Limits.LUG_KPA_KEY, "5");
        node.put(Limits.LUG_ON_KEY, "maybe");
        Limits damaged = Limits.load(node::get);
        assertTrue(damaged.lugOn);
        assertEquals(1300, damaged.lugRpm, 0);
        assertEquals(55, damaged.lugKpa, 0);

        assertEquals("Enter 500 to 3000 rpm.", Limits.lugRpmProblem(100));
        assertEquals("Enter a number, such as 1300.", Limits.lugRpmProblem(Double.NaN));
        assertNull(Limits.lugRpmProblem(1300));
        assertEquals("Enter 20 to 400 kPa.", Limits.lugKpaProblem(10));
        // A load without a zone is no problem: it is said, not refused.
        assertNull(Limits.lugKpaProblem(80));
        assertNull(Limits.DEFAULTS.lugNoZoneNote());
        assertEquals("No zone: from 75 kPa up every reading is learned.",
            Limits.DEFAULTS.withLugFilter(true, 1300, 80).lugNoZoneNote());
        assertEquals("No zone: from 50 kPa up every reading is learned.",
            Limits.DEFAULTS.withHighLoadKpa(50).lugNoZoneNote());
        assertNull(OFF.withHighLoadKpa(50).lugNoZoneNote(), "off says nothing");
        assertFalse(Limits.DEFAULTS.withHighLoadKpa(50).lugZone());
        assertEquals("Not learned while lugging: at or below 1300 rpm, from 55 to 75 kPa.",
            Limits.DEFAULTS.lugSentence());
        assertEquals("Not learned while lugging: at or below 1300 rpm, from 55 to 60 kPa.",
            Limits.DEFAULTS.withHighLoadKpa(60).lugSentence());
        assertEquals("", OFF.lugSentence());
        assertEquals("", Limits.DEFAULTS.withHighLoadKpa(50).lugSentence());
    }

    /** The cells whose whole box lies in the zone, on hd81's axes (as many breakpoints as the test tune has). */
    @Test
    void cellsWhoseWholeBoxIsInTheZoneGetNoReading() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        ConfigurationImage image = AutotuneTestModel.withBins(AutotuneTestModel.image(METRIC),
            new double[]{800, 1125, 1250, 1500, 2000}, new double[]{55, 60, 70, 75});
        Autotune tune = tune(ini, image, 0, ON);
        List<String> only = new ArrayList<>();
        for (int row = 0; row < 4; row++) {
            for (int col = 0; col < 5; col++) {
                if (tune.lugOnly(row, col)) {
                    only.add(tune.ve.x[col].intValue() + "/" + tune.ve.y[row].intValue());
                }
            }
        }
        // 1125 reaches up to 1250 rpm; 1250 up to 1500. 55 kPa is the first row: its box starts at 55. 70 reaches
        // up to 75, the start of the warning rows; the 75 kPa row is a warning row.
        assertEquals("[800/55, 1125/55, 800/60, 1125/60, 800/70, 1125/70]", only.toString());
        tune.setLimits(OFF);
        assertFalse(tune.lugOnly(1, 0));
        // Readings all over the table: those cells get none, the cells next to them do.
        tune.setLimits(ON);
        for (double rpm = 801; rpm < 2000; rpm += 37) {
            for (double load = 55; load < 75; load += 1.3) {
                tune.sample(frame(METRIC, rpm, load, 1.05, 1.05), true);
            }
            // The warning row's own breakpoint: never a lugging reading.
            tune.sample(frame(METRIC, rpm, 75, 1.05, 1.05), true);
        }
        for (int row = 0; row < 4; row++) {
            for (int col = 0; col < 5; col++) {
                assertEquals(tune.lugOnly(row, col), tune.hits(row, col) == 0, row + "/" + col + ": " + data(tune));
            }
        }
    }

    /**
     * New test 4, today's behaviour: on the dyno a lug at 1000 rpm / 70 kPa for 30 s reads lean whatever the fuel,
     * then a hold at 60 kPa where the mixture answers the fuel. With the filter off fuel goes into the lugged cell step
     * after step, and the correct 50 kPa cell beside it arrives lean.
     */
    @Test
    void withTheFilterOffALugAddsFuelStepAfterStepAndACorrectCellArrivesLean() throws IniParsingException {
        Case run = lug(OFF);
        assertTrue(run.additions >= 3, "additions to the lugged cell: " + run.additions);
        assertTrue(run.luggedEnd > 0.05, "lugged cell " + run.luggedEnd);
        assertTrue(run.correctArrival < -0.02, "correct cell arrives " + run.correctArrival);
    }

    /** New test 4 with the filter on: nothing is added to the lugged cell, the correct cell arrives within 0.5 %. */
    @Test
    void withTheFilterOnTheLugAddsNothingAndTheCorrectCellArrivesRight() throws IniParsingException {
        Case run = lug(ON);
        assertEquals(0, run.additions, "additions to the lugged cell");
        assertEquals(0, run.luggedEnd, 1e-9, "lugged cell");
        assertTrue(Math.abs(run.correctArrival) <= 0.005, "correct cell arrives " + run.correctArrival);
        assertTrue(run.luggingSeconds > 25, "lugging seconds " + run.luggingSeconds);
        // Outside the zone the correct cell learns its own readings and stays right.
        assertTrue(run.correctHits > 0);
        assertTrue(Math.abs(run.correctEnd) <= 0.005, "correct cell after its own hold " + run.correctEnd);
    }

    private static final class Case {
        int additions;
        double luggedEnd;
        double correctArrival;
        double luggingSeconds;
        double correctEnd;
        int correctHits;
    }

    private static final int LUGGED_ROW = 2;
    private static final int CORRECT_ROW = 1;

    /** The lug, then the hold, on both cylinders; every cell is correct. */
    private static Case lug(Limits limits) throws IniParsingException {
        LiveDyno dyno = new LiveDyno(861001, (c, rpm, load) -> 1, IdleHoldTest.UPLOAD_SECONDS);
        dyno.limit(limits);
        double lugEnd = 5 + 30;
        // While the engine lugs the wideband reads lean whatever the fuel.
        dyno.reversion = (c, time, rpm, load, reading) -> time < lugEnd && time >= 5 ? 1.12 : reading;
        Case result = new Case();
        dyno.onWrite = x -> {
            if ((int) x[2] == LUGGED_ROW && (int) x[3] == 0 && x[5] > x[4]) {
                result.additions++;
            }
        };
        LiveDyno.Scenario path = t -> new double[]{1000, t < lugEnd ? 70 : 60, 20, 0};
        dyno.run(path, 5);
        dyno.startLive();
        dyno.run(path, lugEnd - dyno.time);
        dyno.run(path, 30);
        result.luggedEnd = dyno.cellError(0, LUGGED_ROW, 0);
        result.correctArrival = dyno.cellError(0, CORRECT_ROW, 0);
        // Then a hold on the correct cell itself, outside the zone.
        dyno.run(t -> new double[]{1000, 50, 20, 0}, 15);
        result.correctEnd = dyno.cellError(0, CORRECT_ROW, 0);
        result.correctHits = dyno.tunes.get(0).hits(CORRECT_ROW, 0);
        result.luggingSeconds = dyno.tunes.get(0).rejectSeconds[RejectReason.LUGGING.ordinal()];
        System.out.println("lug case, filter " + (limits.lugOn ? "on" : "off") + ": additions " + result.additions
            + ", lugged cell " + result.luggedEnd + ", correct cell " + result.correctArrival + ", lugging s "
            + result.luggingSeconds + ", after the hold at 50 kPa: correct cell " + result.correctEnd + ", hits "
            + result.correctHits);
        return result;
    }

    /** The hd81 zone in kPa on a table shown in psi: the filter reads the stored kPa. */
    @Test
    void aTableShownInPsiFiltersOnStoredKpa() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        Autotune tune = tune(ini, AutotuneTestModel.image(false), 0, ON);
        assertEquals("psi", tune.loadUnit);
        Map<String, Double> lugging = frame(false, 1000, 60, 1.05, 1.05);
        assertFalse(tune.sample(lugging, true));
        assertEquals(RejectReason.LUGGING, tune.reason);
        assertTrue(tune.sample(frame(false, 1000, 50, 1.05, 1.05), true));
    }
}
