package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.LOAD_BINS_KPA;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.RPM_BINS;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_range_edge] A reading further from its target than {@link VeCellStatistics#FACTOR_MIN} ..
 * {@link VeCellStatistics#FACTOR_MAX} counts at that edge, the owner's rule ("Yes count it. I'd like as little hand
 * edits as possible"): a cell far off is corrected in steps, never by more than the limits, and a reading another
 * check rejects is still not learned, however far off it reads.
 */
class VeFarOffReadingTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    /** The owner's limits: 50 % everywhere, the 2 % leave-alone band. */
    private static final VeLimits OWNER = VeLimits.DEFAULTS;
    /** 50 kPa, 2000 rpm: below high load. */
    private static final int LOW_ROW = 1;
    private static final int COL = 1;
    private static final double FRAME = VeAutotune.NOMINAL_FRAME_SECONDS;
    /** Beyond the grid's rounding: one step may move this much past its limit. */
    private static final double GRID_SLACK = 0.002;

    /** One cell fed as the ECU runs its VE: the wideband reads the fuel needed over the fuel the cell gets. */
    private static final class Cell {
        final ConfigurationImage working = VeAutotuneTestModel.image(METRIC);
        final VeAutotune tune;
        final int row;
        final double start;
        final List<Double> values = new ArrayList<>();
        int firstWriteFrame = -1;
        double time;

        Cell(VeLimits limits, int row) throws IniParsingException {
            IniFileModel ini = VeAutotuneTestModel.ini();
            tune = new VeAutotune(ini, working, ini.getVeAnalyzeMaps().get(REAR));
            tune.setLimits(limits);
            this.row = row;
            start = ve();
            values.add(start);
        }

        double ve() {
            return tune.ve.values[row][COL];
        }

        /** {@code frames} readings while the engine needs {@code needed}; every proposal that changes the cell goes out. */
        void run(double needed, int frames) {
            for (int i = 0; i < frames; i++) {
                double lambda = needed / ve();
                Map<String, Double> point = frame(METRIC, RPM_BINS[COL], LOAD_BINS_KPA[row], lambda, lambda);
                point.put("currentVe", ve());
                tune.learn(point, lambda, lambda, null, null, false, true, FRAME, time);
                time += FRAME;
                VeCellProposal cell = tune.proposal(row, COL);
                if ((cell.status == VeCellProposal.Status.UPDATED || cell.status == VeCellProposal.Status.LIMITED)
                        && cell.newVe != cell.oldVe) {
                    tune.writeVe(working, row, COL, cell.newVe);
                    tune.reloadVe(working, time);
                    values.add(cell.newVe);
                    if (firstWriteFrame < 0) {
                        firstWriteFrame = i;
                    }
                }
            }
        }
    }

    /** Every step of a cell's values, as a fraction of the value before it. */
    private static List<Double> steps(List<Double> values) {
        List<Double> steps = new ArrayList<>();
        for (int i = 1; i < values.size(); i++) {
            steps.add(values.get(i) / values.get(i - 1) - 1);
        }
        return steps;
    }

    private static void assertWithinLimits(List<Double> values, double up, double down, String where) {
        for (double step : steps(values)) {
            assertTrue(step <= up + GRID_SLACK && step >= -down - GRID_SLACK, where + ": step " + step + " in " + values);
        }
    }

    @Test
    void aCellEightyPercentRichIsCorrectedInStepsAndEndsInsideTheBand() throws IniParsingException {
        Cell cell = new Cell(OWNER, LOW_ROW);
        double needed = cell.start / 1.8;
        cell.run(needed, 3000);
        String where = String.valueOf(cell.values);
        assertTrue(cell.values.size() >= 3, "in steps: " + where);
        // The first step takes out fuel, never more than one reading can measure: 30 %.
        double first = steps(cell.values).get(0);
        assertTrue(first < 0 && first >= -0.30 - GRID_SLACK, where);
        assertWithinLimits(cell.values, 0.5, 0.5, where);
        assertEquals(0, cell.ve() / needed - 1, 0.02, "inside the 2 % band: " + where);
    }

    @Test
    void aCellThirtyFivePercentLeanGetsFuelAtOnceAndEndsInsideTheBand() throws IniParsingException {
        Cell cell = new Cell(OWNER, LOW_ROW);
        // The cell gets 35 % less fuel than the engine needs: it reads lambda 1.54.
        double needed = cell.start / 0.65;
        cell.run(needed, 3000);
        String where = String.valueOf(cell.values);
        assertTrue(cell.firstWriteFrame >= 0 && cell.firstWriteFrame <= VeAutotuneTestModel.FULL_FRAMES,
            "first fuel at frame " + cell.firstWriteFrame + ": " + where);
        double first = steps(cell.values).get(0);
        assertTrue(first > 0 && first <= 0.45 + GRID_SLACK, "never more than one reading measures: " + where);
        assertWithinLimits(cell.values, 0.5, 0.5, where);
        assertEquals(0, cell.ve() / needed - 1, 0.02, where);
    }

    /** With limits far below the edge every step of a far cell stays inside them. */
    @Test
    void aFarCellNeverStepsPastTheLimits() throws IniParsingException {
        VeLimits small = OWNER.withPercents(new double[]{10, 10, 10, 10, 50, 50});
        for (double ratio : new double[]{1 / 1.8, 1 / 0.65}) {
            Cell cell = new Cell(small, LOW_ROW);
            cell.run(cell.start * ratio, 1500);
            String where = ratio + ": " + cell.values;
            assertTrue(cell.values.size() >= 3, where);
            assertWithinLimits(cell.values, 0.10, 0.10, where);
        }
    }

    /**
     * A reading far off that another check rejects is not learned: a fuel cut (free air at 1.9) and acceleration
     * enrichment (0.6), flagged while the engine runs them and read one delay later, and a wideband not valid (0.6)
     * while it reads; the engine runs on its target otherwise.
     */
    @Test
    void aFarReadingAnotherCheckRejectsIsStillNotLearned() throws IniParsingException {
        Object[][] cases = {
            {"dfcoActive", 1.0, 1.9, VeRejectReason.FUEL_CUT, false},
            {"tpsAccelFuel", 0.5, 0.6, VeRejectReason.ACCEL_ENRICHMENT, false},
            {"wb1isValid", 0.0, 0.6, VeRejectReason.WIDEBAND_NOT_READY, true},
        };
        for (Object[] c : cases) {
            String channel = (String) c[0];
            double value = (Double) c[1];
            double far = (Double) c[2];
            VeRejectReason reason = (VeRejectReason) c[3];
            boolean atReading = (Boolean) c[4];
            IniFileModel ini = VeAutotuneTestModel.ini();
            VeAutotune rear = new VeAutotune(ini, VeAutotuneTestModel.image(METRIC), ini.getVeAnalyzeMaps().get(REAR));
            VeAutotuneEngine engine = new VeAutotuneEngine(ini, java.util.Collections.singletonList(rear));
            List<Double> learned = new ArrayList<>();
            engine.setListener(point -> {
                if (rear.reason == null && point.collecting) {
                    learned.add(rear.factor);
                }
            });
            double delay = VeAutotuneEngine.delay(2000);
            for (int i = 0; i <= 2000; i++) {
                double t = i * 0.005;
                // The far mixture burns from 4 to 5 s and reaches the wideband one delay later.
                boolean burns = t >= 4 && t < 5;
                boolean reads = t >= 4 + delay && t < 5 + delay;
                Map<String, Double> f = frame(METRIC, 2000, 50, reads ? far : 1.0, reads ? far : 1.0);
                if (atReading ? reads : burns) {
                    f.put(channel, value);
                }
                engine.add(new VeAutotuneFrame(t, f, true, true));
            }
            engine.finish();
            assertTrue(rear.rejectSeconds[reason.ordinal()] > 0.9, channel + ": " + rear.rejectSeconds[reason.ordinal()]);
            assertFalse(learned.isEmpty(), channel);
            for (double factor : learned) {
                assertEquals(1, factor, 0.01, channel + ": a far reading was learned");
            }
            assertEquals(1, rear.proposal(LOW_ROW, COL).factor, 1e-6, channel);
        }
    }

    // One live session each

    private static VeLiveDyno dyno(long seed, double ratio) throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> ratio, 0.3);
        dyno.limit(OWNER);
        return dyno;
    }

    /** When the first write after Start reached the cell, per cylinder; NaN where none came. */
    private static double[] firstWrite(VeLiveDyno dyno, VeLiveDyno.Scenario where, double seconds, int row, int col) {
        double[] first = {Double.NaN, Double.NaN};
        int[] before = {dyno.history()[0][row][col].size(), dyno.history()[1][row][col].size()};
        double start = dyno.time;
        double end = dyno.time + seconds;
        while (dyno.time < end) {
            dyno.run(where, 0.1);
            for (int c = 0; c < 2; c++) {
                if (Double.isNaN(first[c]) && dyno.history()[c][row][col].size() > before[c]) {
                    first[c] = dyno.time - start;
                }
            }
        }
        return first;
    }

    @Test
    void liveACellEightyPercentRichIsCorrectedInStepsAndEndsInsideTheBand() throws IniParsingException {
        VeLiveDyno dyno = dyno(71, 1 / 1.8);
        VeLiveDyno.Scenario hold = VeLiveDyno.hold(LOW_ROW, 2);
        dyno.run(hold, 5);
        dyno.startLive();
        double[] first = firstWrite(dyno, hold, 60, LOW_ROW, 2);
        for (int c = 0; c < 2; c++) {
            List<Double> values = dyno.history()[c][LOW_ROW][2];
            String where = "cylinder " + c + ": " + values + ", first write " + first[c] + " s";
            assertTrue(first[c] <= 5, where);
            assertTrue(values.size() >= 3, "in steps: " + where);
            assertWithinLimits(values, 0.5, 0.5, where);
            assertEquals(0, dyno.cellError(c, LOW_ROW, 2), 0.02, "inside the 2 % band: " + where);
        }
    }

    @Test
    void liveACellThirtyFivePercentLeanGetsFuelWithinSecondsAndStopsOnlyAtTheSessionLimit()
            throws IniParsingException {
        VeLiveDyno dyno = dyno(72, 1 / 0.65);
        VeLiveDyno.Scenario hold = VeLiveDyno.hold(LOW_ROW, 2);
        dyno.run(hold, 5);
        dyno.startLive();
        double[] first = firstWrite(dyno, hold, 60, LOW_ROW, 2);
        for (int c = 0; c < 2; c++) {
            List<Double> values = dyno.history()[c][LOW_ROW][2];
            VeCellProposal cell = dyno.session.proposal(c, LOW_ROW, 2);
            String where = "cylinder " + c + ": " + values + ", first write " + first[c] + " s, " + cell.status;
            assertTrue(first[c] <= 5, where);
            assertTrue(values.get(1) > values.get(0), where);
            assertWithinLimits(values, 0.5, 0.5, where);
            assertEquals(values.get(0) * 1.5, values.get(values.size() - 1), 0.1, "at the session limit: " + where);
            assertEquals(VeCellProposal.Status.SESSION_LIMIT, cell.status, where);
        }
    }

    /**
     * Pulls with overrun fuel cuts on a right table: the widebands read free air at lambda 1.9 in the cuts, which is
     * past the lean edge, and none of it is learned.
     */
    @Test
    void liveFuelCutsThatReadFreeAirFarLeanAreNotLearned() throws IniParsingException {
        VeLiveDyno dyno = dyno(73, 1);
        double[] farLearned = new double[2];
        dyno.engine.setListener(point -> {
            for (int c = 0; c < 2; c++) {
                VeAutotune tune = dyno.tunes.get(c);
                if (point.collecting && tune.reason == null
                        && (tune.factor > 1.2 || tune.factor < 0.8)) {
                    farLearned[c] += point.seconds;
                }
            }
        });
        VeLiveDyno.Scenario pulls = VeLiveDyno.pulls(800, 1500, 4500, 40, 85);
        dyno.run(pulls, 3);
        dyno.startLive();
        dyno.run(pulls, 90);
        for (int c = 0; c < 2; c++) {
            assertTrue(dyno.tunes.get(c).rejectSeconds[VeRejectReason.FUEL_CUT.ordinal()] > 10,
                "cylinder " + c + " saw the cuts");
            assertEquals(0, farLearned[c], 1e-12, "cylinder " + c);
            for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
                for (int col = 0; col < RPM_BINS.length; col++) {
                    List<Double> values = dyno.history()[c][row][col];
                    assertTrue(values.get(values.size() - 1) <= values.get(0) * 1.05,
                        "cylinder " + c + " " + row + "/" + col + " got fuel: " + values);
                }
            }
        }
    }

    // What the operator sees

    private static VeAutotune rear() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune tune = new VeAutotune(ini, VeAutotuneTestModel.image(METRIC), ini.getVeAnalyzeMaps().get(REAR));
        tune.setLimits(OWNER);
        return tune;
    }

    private static void feed(VeAutotune tune, double rpm, double kpa, double lambda, int frames) {
        Map<String, Double> point = frame(METRIC, rpm, kpa, lambda, lambda);
        for (int i = 0; i < frames; i++) {
            assertTrue(tune.sample(point, true, FRAME), () -> "rejected: " + tune.reason);
        }
    }

    /** 50 kPa 2000 rpm reads 0.6 (past the rich edge), 70 kPa 3000 rpm 1.6 (past the lean edge), 30 kPa 1000 rpm 0.96. */
    private static VeAutotune farTable() throws IniParsingException {
        VeAutotune tune = rear();
        feed(tune, 2000, 50, 0.6, VeAutotuneTestModel.FULL_FRAMES);
        feed(tune, 3000, 70, 1.6, VeAutotuneTestModel.FULL_FRAMES);
        feed(tune, 1000, 30, 0.96, VeAutotuneTestModel.FULL_FRAMES);
        return tune;
    }

    @Test
    void theAfrErrorViewMarksACellRestingOnAnEdgeAsAtLeastThatFarOff() throws IniParsingException {
        VeAutotune tune = farTable();
        VeTableCells cells = VeTestCells.of(OWNER, tune);
        cells.refresh((table, row, col) -> { });
        VeTableCells.Table table = cells.tables[REAR];
        // Whole per cent on an edge, so that the text fits a cell of the Both view.
        assertEquals("<-30", table.text(VeTableCells.View.ERROR, 1, 1), "more than 30 % rich");
        assertEquals(">+45", table.text(VeTableCells.View.ERROR, 2, 2), "more than 45 % lean");
        assertEquals("-4.0", table.text(VeTableCells.View.ERROR, 0, 0), "inside the range: the number alone");
        assertEquals(-1, tune.errorEdge(1, 1, tune.proposal(1, 1)));
        assertEquals(1, tune.errorEdge(2, 2, tune.proposal(2, 2)));
        assertEquals(0, tune.errorEdge(0, 0, tune.proposal(0, 0)));
    }

    @Test
    void theCellBoxTheTooltipAndDetailsSayMoreThan() throws IniParsingException {
        VeAutotune tune = farTable();
        VeTableCells cells = VeTestCells.of(OWNER, tune);
        cells.refresh((table, row, col) -> { });
        String box = VeCockpit.detail(cells.source(), REAR, 1, 1, VeTableCells.View.ERROR);
        assertTrue(box.endsWith("(<-0.300 λ)"), box);
        String lean = VeCockpit.detail(cells.source(), REAR, 2, 2, VeTableCells.View.ERROR);
        assertTrue(lean.endsWith("(>+0.450 λ)"), lean);
        String numbers = cells.numbers(REAR, 1, 1);
        assertTrue(numbers.contains("; measured more than 30 % rich (<-0.300 λ);"), numbers);
        assertFalse(numbers.contains("measured -30.0"), numbers);
        assertTrue(cells.numbers(REAR, 2, 2).contains("; measured more than 45 % lean (>+0.450 λ);"),
            cells.numbers(REAR, 2, 2));
        assertTrue(cells.numbers(REAR, 0, 0).contains("; measured -4.0 % (-0.040 λ);"), cells.numbers(REAR, 0, 0));
        String sentence = cells.sentence(REAR, 1, 1);
        assertTrue(sentence.startsWith("Needs more than 30 % less fuel"), sentence);
        assertTrue(cells.sentence(REAR, 2, 2).startsWith("Needs more than 45 % more fuel"), cells.sentence(REAR, 2, 2));
        assertTrue(cells.sentence(REAR, 0, 0).startsWith("Needs about 4 % less fuel"), cells.sentence(REAR, 0, 0));
        String details = VeTableCells.farOffDetails(cells.source(), REAR);
        assertNotNull(details);
        assertTrue(details.contains("2 cells read further off than one reading can measure, so they are corrected in "
            + "steps: 50 kPa 2000 rpm more than 30 % rich, 70 kPa 3000 rpm more than 45 % lean"), details);
        assertNull(VeTableCells.farOffDetails(VeTestCells.of(OWNER, rear()).source(), REAR), "none: no line");
    }

    /** The readings line and the card take a far reading as the learner does: learned, far off, in steps. */
    @Test
    void aFarReadingIsPreviewedAsLearnedAtTheEdge() throws IniParsingException {
        VeAutotune tune = rear();
        assertTrue(tune.preview(frame(METRIC, 2000, 50, 0.6, 0.6), null, null), "reason " + tune.reason);
        assertNull(tune.reason);
        assertEquals(-1, tune.readingEdge);
        assertTrue(tune.preview(frame(METRIC, 2000, 50, 1.6, 1.6), null, null));
        assertEquals(1, tune.readingEdge);
        assertTrue(tune.preview(frame(METRIC, 2000, 50, 1.02, 1.02), null, null));
        assertEquals(0, tune.readingEdge);
        assertEquals("learning: mixture far off, corrected in steps", VeAutotunePane.learningLine(true, -1).text);
        assertEquals("This cell needs more than 30 % less fuel, further from its target than one reading measures, so "
            + "each reading counts at that edge and the fuel is corrected in steps. If the fuel here was right before, "
            + "check the wideband and its wiring first.", VeAutotunePane.learningLine(true, -1).detail);
        assertTrue(VeAutotunePane.learningLine(true, 1).detail.startsWith("This cell needs more than 45 % more fuel,"));
        assertEquals("learning (preview, nothing is written): mixture far off", VeAutotunePane.learningLine(false, 1).text);
        assertEquals("learning", VeAutotunePane.learningLine(true, 0).text);
        assertNull(VeAutotunePane.learningLine(true, 0).detail);
    }

    /** [tag:ve_range_edge] A factor that is not a number is the one reading the range check still rejects. */
    @Test
    void aFactorThatIsNotANumberIsStillRejectedWithItsOwnWords() throws IniParsingException {
        VeAutotune tune = rear();
        Map<String, Double> point = frame(METRIC, 2000, 50, 1.0, 1.0);
        point.put("running_intakeTemperatureCoefficient", Double.POSITIVE_INFINITY);
        assertFalse(tune.sample(point, true, FRAME));
        assertEquals(VeRejectReason.FACTOR_RANGE, tune.reason);
        assertEquals("Mixture reading not a number", VeRejectReason.FACTOR_RANGE.text);
        assertEquals(0, tune.proposal(1, 1).weight, 1e-12);
        assertFalse(Arrays.asList(VeRejectReason.values()).stream().anyMatch(r -> r.text.contains("too far")));
    }
}
