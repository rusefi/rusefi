package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** Spreading points over cells, and what a cell offers: blend, deadband, limits, rounding, bounds, reversion hold. */
class VeAutotuneProposalTest {
    private static final boolean METRIC = true;
    private static final double FRAME = VeAutotune.NOMINAL_FRAME_SECONDS;

    private static VeAutotune rear(ConfigurationImage image) throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        return VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0)));
    }

    private static VeAutotune rear() throws IniParsingException {
        return rear(VeAutotuneTestModel.image(METRIC));
    }

    private static void feed(VeAutotune tune, Map<String, Double> frame, int count, double seconds) {
        for (int i = 0; i < count; i++) {
            assertTrue(tune.sample(frame, true, seconds));
        }
    }

    @Test
    void bilinearWeightsSumToOne() throws IniParsingException {
        VeAutotune tune = rear();
        // 2250 rpm is a quarter of the way from 2000 to 3000, 35 kPa a quarter from 30 to 50.
        feed(tune, frame(METRIC, 2250, 35, 1.0, 1.0), 1, VeCellStatistics.SAMPLE_SECONDS);
        assertEquals(0.5625, tune.proposal(0, 1).weight, 1e-12);
        assertEquals(0.1875, tune.proposal(0, 2).weight, 1e-12);
        assertEquals(0.1875, tune.proposal(1, 1).weight, 1e-12);
        assertEquals(0.0625, tune.proposal(1, 2).weight, 1e-12);
        double sum = 0;
        for (int row = 0; row < tune.ve.y.length; row++) {
            for (int col = 0; col < tune.ve.x.length; col++) {
                sum += tune.proposal(row, col).weight;
            }
        }
        assertEquals(1, sum, 1e-12);
    }

    @Test
    void readingsJustPastTheEdgeBelongToTheEdgeCells() throws IniParsingException {
        VeAutotune tune = rear();
        // Within half a bin step of the axes the ECU uses the edge cells, as for 950 rpm / 25 kPa and 5400 rpm / 95 kPa.
        feed(tune, frame(METRIC, 950, 25, 1.0, 1.0), 1, VeCellStatistics.SAMPLE_SECONDS);
        feed(tune, frame(METRIC, 5400, 95, 1.0, 1.0), 1, VeCellStatistics.SAMPLE_SECONDS);
        assertEquals(1, tune.proposal(0, 0).weight, 1e-12);
        assertEquals(1, tune.proposal(3, 4).weight, 1e-12);
        assertEquals(0, tune.proposal(0, 1).weight, 1e-12);
        assertEquals(0, tune.proposal(3, 3).weight, 1e-12);
    }

    @Test
    void aNeighbourThatGetsOnlyASliverOfAHeldPointIsNotDone() throws IniParsingException {
        VeAutotune tune = rear();
        // [tag:ve_autotune_own_data] Held at 2050 rpm: the 3000 rpm cell gets 5 % of every point, decided by the
        // 2000 rpm cell.
        feed(tune, frame(METRIC, 2050, 50, 1.0, 1.0), 400, VeCellStatistics.SAMPLE_SECONDS);
        assertTrue(tune.proposal(1, 2).weight >= VeAutotune.MIN_WEIGHT, "enough weight in all");
        assertEquals(VeCellProposal.Status.WITHIN_DEADBAND, tune.proposal(1, 1).status);
        assertEquals(VeCellProposal.Status.LOW_DATA, tune.proposal(1, 2).status, "ride closer to it first");
    }

    @Test
    void tinyCornersAreDropped() throws IniParsingException {
        VeAutotune tune = rear();
        // 1e-7 of the way to 3000 rpm: that corner's weight is below 1e-6 and not counted at all.
        feed(tune, frame(METRIC, 2000 + 1e-4, 50, 1.0, 1.0), 1, VeCellStatistics.SAMPLE_SECONDS);
        assertEquals(1, tune.proposal(1, 1).weight, 1e-6);
        assertEquals(VeCellProposal.Status.NO_DATA, tune.proposal(1, 2).status);
    }

    @Test
    void blendRampsWithWeight() throws IniParsingException {
        // +4 % measured, 3 % or more off ([tag:ve_fast_rule]): weight w offers min(1, w / 10) of it.
        blendRamps(1.04, new double[]{50.0, 51.0, 52.0, 52.0, 52.0});
        // +2.8 % measured, nearer than 3 %: weight w offers min(1, w / 25) of it.
        blendRamps(1.028, new double[]{50.0, 50.3, 50.6, 51.4, 51.4});
    }

    private static void blendRamps(double factor, double[] expected) throws IniParsingException {
        int[] frames = {4, 5, 10, 25, 50};
        VeCellProposal.Status[] status = {VeCellProposal.Status.LOW_DATA, VeCellProposal.Status.UPDATED,
            VeCellProposal.Status.UPDATED, VeCellProposal.Status.UPDATED, VeCellProposal.Status.UPDATED};
        for (int i = 0; i < frames.length; i++) {
            VeAutotune tune = rear();
            feed(tune, frame(METRIC, 2000, 50, factor, factor), frames[i], FRAME);
            VeCellProposal proposal = tune.proposal(1, 1);
            assertEquals(expected[i], proposal.newVe, 1e-9, factor + ", " + frames[i] + " frames");
            assertEquals(status[i], proposal.status, frames[i] + " frames");
            assertEquals(factor, proposal.factor, 1e-9);
            assertEquals(frames[i] * FRAME, proposal.seconds, 1e-9);
            assertEquals(frames[i] >= 5, tune.ready());
        }
    }

    @Test
    void smallChangesStayInTheDeadband() throws IniParsingException {
        VeAutotune tune = rear();
        feed(tune, frame(METRIC, 2000, 50, 1.004, 1.004), VeAutotuneTestModel.FULL_FRAMES, FRAME);
        VeCellProposal proposal = tune.proposal(1, 1);
        assertEquals(VeCellProposal.Status.WITHIN_DEADBAND, proposal.status);
        assertEquals(50.0, proposal.newVe, 1e-9);
        assertEquals(0.4, proposal.wantedPercent, 1e-9);
        assertFalse(tune.ready());
    }

    @Test
    void stepIsLimitedBothWays() throws IniParsingException {
        VeAutotune lean = rear();
        feed(lean, frame(METRIC, 2000, 50, 1.2, 1.2), VeAutotuneTestModel.FULL_FRAMES, FRAME);
        VeCellProposal up = lean.proposal(1, 1);
        assertEquals(VeCellProposal.Status.LIMITED, up.status);
        assertEquals(52.5, up.newVe, 1e-9);
        assertEquals(20, up.wantedPercent, 1e-9);
        assertEquals(5, up.offeredPercent, 1e-9);
        VeAutotune rich = rear();
        feed(rich, frame(METRIC, 2000, 50, 0.8, 0.8), VeAutotuneTestModel.FULL_FRAMES, FRAME);
        assertEquals(47.5, rich.proposal(1, 1).newVe, 1e-9);
        assertEquals(VeCellProposal.Status.LIMITED, rich.proposal(1, 1).status);
    }

    @Test
    void harnessCanSeeTheFullCorrection() throws IniParsingException {
        VeAutotune tune = rear();
        tune.stepLimitForHarness = Double.POSITIVE_INFINITY;
        feed(tune, frame(METRIC, 2000, 50, 1.2, 1.2), VeAutotuneTestModel.FULL_FRAMES, FRAME);
        assertEquals(60.0, tune.proposal(1, 1).newVe, 1e-9);
        assertEquals(VeCellProposal.Status.UPDATED, tune.proposal(1, 1).status);
    }

    @Test
    void roundingNeverGoesPastTheLimit() throws IniParsingException {
        ConfigurationImage image = VeAutotuneTestModel.image(METRIC);
        // Cell [1][1] at 51.1: +5 % is 53.655, which rounds to 53.7 on the 0.1 grid, past the limit.
        ByteBuffer.wrap(image.getContent()).order(ByteOrder.LITTLE_ENDIAN).putShort(18 + (5 + 1) * 2, (short) 511);
        VeAutotune tune = rear(image);
        assertEquals(51.1, tune.ve.values[1][1], 1e-9);
        feed(tune, ecuVe(frame(METRIC, 2000, 50, 1.2, 1.2), 51.1), VeAutotuneTestModel.FULL_FRAMES, FRAME);
        assertEquals(53.6, tune.proposal(1, 1).newVe, 1e-9);
        // Within the limit the value rounds to the nearest step of the field.
        VeAutotune small = rear(image);
        feed(small, ecuVe(frame(METRIC, 2000, 50, 1.0237, 1.0237), 51.1), VeAutotuneTestModel.FULL_FRAMES, FRAME);
        assertEquals(52.3, small.proposal(1, 1).newVe, 1e-9);
    }

    @Test
    void iniBoundsOnlyShortenAStep() throws IniParsingException {
        IniFileModel ini = boundedModel();
        ConfigurationImage image = boundedImage(98.0, 105.0, 8.0, 170.0);
        VeAutotune tune = VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0)));
        for (int i = 0; i < VeAutotuneTestModel.FULL_FRAMES; i++) {
            assertTrue(tune.sample(bounded(10, 30, 1.2), true, FRAME));
            assertTrue(tune.sample(bounded(20, 30, 1.02), true, FRAME));
            assertTrue(tune.sample(bounded(10, 50, 1.01), true, FRAME));
            assertTrue(tune.sample(bounded(20, 50, 0.95), true, FRAME));
        }
        // 98 + 5 % is past the maximum of 100.
        assertEquals(100.0, tune.proposal(0, 0).newVe, 1e-9);
        assertEquals(VeCellProposal.Status.LIMITED, tune.proposal(0, 0).status);
        // Already above the maximum: never moved further out.
        assertEquals(105.0, tune.proposal(0, 1).newVe, 1e-9);
        assertEquals(VeCellProposal.Status.LIMITED, tune.proposal(0, 1).status);
        // Below the minimum of 10: +1 % moves to 8.1, not onto the minimum.
        assertEquals(8.1, tune.proposal(1, 0).newVe, 1e-9);
        assertEquals(VeCellProposal.Status.UPDATED, tune.proposal(1, 0).status);
        // Above the maximum, a step toward it is fine. The load here is not MAP, so the top third of the load axis
        // (row 1) is high load, where a leaner step is held to 2 %.
        assertTrue(tune.highLoad[1]);
        assertEquals(166.6, tune.proposal(1, 1).newVe, 1e-9);
    }

    @Test
    void reversionShareHoldsACell() throws IniParsingException {
        // In a warning row (90 kPa) half of the weight flagged as reversion holds a rich cell: no fuel is taken out
        // although the clean half would be enough.
        VeAutotune held = rear();
        Map<String, Double> rich = frame(METRIC, 2000, 90, 0.95, 0.95);
        learn(held, rich, 10, true);
        learn(held, rich, 10, false);
        VeCellProposal proposal = held.proposal(3, 1);
        assertEquals(VeCellProposal.Status.REVERSION_HELD, proposal.status);
        assertEquals(0.5, proposal.reversionShare, 1e-12);
        assertEquals(50.0, proposal.newVe, 1e-9);
        assertEquals(10 * FRAME, held.rejectSeconds[VeRejectReason.REVERSION.ordinal()], 1e-9);
        assertFalse(held.ready());

        // Below the warning rows (50 kPa) the flag holds nothing back ([tag:ve_reversion_below_warning_rows]): the
        // same share is learned, and the cell gets its fuel.
        VeAutotune low = rear();
        Map<String, Double> f = frame(METRIC, 2000, 50, 1.1, 1.1);
        learn(low, f, 10, true);
        learn(low, f, 10, false);
        VeCellProposal learned = low.proposal(1, 1);
        assertTrue(VeAutotune.addsFuel(learned), learned.status + " " + learned.newVe);
        assertEquals(0, learned.reversionShare, 1e-12);
        assertEquals(0.5, low.flaggedShare(1, 1), 1e-12);
        assertEquals(0, low.rejectSeconds[VeRejectReason.REVERSION.ordinal()], 1e-9);

        // A little reversion in a cell with plenty of clean data does not hold it.
        VeAutotune clean = rear();
        Map<String, Double> slightlyLean = frame(METRIC, 2000, 50, 1.03, 1.03);
        learn(clean, slightlyLean, 3, true);
        learn(clean, slightlyLean, 22, false);
        // +3 % is far enough for the fast rule: weight 22 is past 10 and offers all of it.
        assertEquals(VeCellProposal.Status.UPDATED, clean.proposal(1, 1).status);
        assertEquals(51.5, clean.proposal(1, 1).newVe, 1e-9);

        // Below the minimum weight a cell is never held, only short of data.
        VeAutotune little = rear();
        learn(little, f, 3, true);
        learn(little, f, 1, false);
        assertEquals(VeCellProposal.Status.LOW_DATA, little.proposal(1, 1).status);
    }

    /** [tag:ve_range_edge] A reading further lean than the range counts at its lean edge. */
    @Test
    void farLeanFactorsAreLearnedAtTheLeanEdge() throws IniParsingException {
        farFactorsAreLearnedAtTheEdge(1.5, VeCellStatistics.FACTOR_MAX);
    }

    /** [tag:ve_range_edge] A reading further rich than the range counts at its rich edge. */
    @Test
    void farRichFactorsAreLearnedAtTheRichEdge() throws IniParsingException {
        farFactorsAreLearnedAtTheEdge(0.6, VeCellStatistics.FACTOR_MIN);
    }

    private static void farFactorsAreLearnedAtTheEdge(double lambda, double edge) throws IniParsingException {
        VeAutotune tune = rear();
        for (int i = 0; i < 10; i++) {
            assertTrue(tune.sample(frame(METRIC, 2000, 50, lambda, lambda), true, FRAME));
            assertNull(tune.reason);
            assertEquals(edge, tune.factor, 1e-12);
        }
        VeCellProposal proposal = tune.proposal(1, 1);
        assertEquals(10, proposal.weight, 1e-9);
        assertEquals(edge, proposal.factor, 1e-9);
        assertEquals(0, tune.rejectSeconds[VeRejectReason.FACTOR_RANGE.ordinal()], 1e-12);
    }

    private static void learn(VeAutotune tune, Map<String, Double> f, int count, boolean reversion) {
        for (int i = 0; i < count; i++) {
            tune.learn(f, f.get("veAnalyzeAfrLambda1"), f.get("lambdaValue"), null, null, reversion, true, FRAME);
        }
    }

    private static Map<String, Double> ecuVe(Map<String, Double> frame, double ve) {
        frame.put("currentVe", ve);
        return frame;
    }

    private static Map<String, Double> bounded(double rpm, double load, double lambda) {
        Map<String, Double> frame = new HashMap<>();
        frame.put("rpm", rpm);
        frame.put("load", load);
        frame.put("afr1", lambda);
        frame.put("ego1", 100.0);
        return frame;
    }

    /** A 2 x 2 VE table (0.1 steps, minimum 10, maximum 100) with target lambda 1.0. */
    private static IniFileModel boundedModel() throws IniParsingException {
        String text = "signature = \"test\"\n[Constants]\npage = 1\n"
            + "rpmBins = array, U08, 0, [2], \"\", 1, 0, 0, 255, 0\n"
            + "loadBins = array, U08, 2, [2], \"\", 1, 0, 0, 255, 0\n"
            + "ve = array, U16, 4, [2x2], \"\", 0.1, 0, 10, 100, 1\n"
            + "lambda = array, U08, 12, [2x2], \"\", 0.01, 0, 0, 2, 2\n"
            + "[TableEditor]\n"
            + "table = veTbl, map, \"Test\", 1\nxBins = rpmBins, rpm\nyBins = loadBins, load\nzBins = ve\n"
            + "table = lambdaTbl, map, \"Target\", 1\nxBins = rpmBins, rpm\nyBins = loadBins, load\nzBins = lambda\n"
            + "[VeAnalyze]\nveAnalyzeMap = veTbl, lambdaTbl, afr1, ego1, { 1 }\n";
        return IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8))), "", mock(IniFileMetaInfo.class));
    }

    private static ConfigurationImage boundedImage(double... ve) {
        ByteBuffer buffer = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
        buffer.put(0, (byte) 10).put(1, (byte) 20).put(2, (byte) 30).put(3, (byte) 50);
        for (int i = 0; i < ve.length; i++) {
            buffer.putShort(4 + 2 * i, (short) Math.round(ve[i] * 10));
            buffer.put(12 + i, (byte) 100);
        }
        return new ConfigurationImage(buffer.array(), ByteOrder.LITTLE_ENDIAN);
    }
}
