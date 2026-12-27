package com.rusefi.ui.widgets.tune;

import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_session_limit_step] The advice of a cell at its session limit: a cell that still reads lean names what else
 * reads lean; a cell that still reads rich, or has no reading outside its band, keeps the general advice, since a
 * misfire or a leak reads lean, never rich. Made-up frames on a dyno with the default limits (+50 % / -50 %).
 */
class VeSessionLimitAdviceTest {
    private static final String LEAN_ADVICE = "First check what else reads lean: spark (plugs, coils), an exhaust leak, "
        + "injectors at full duty, low fuel pressure, or the wideband itself.";
    private static final String GENERAL_ADVICE = "Check the engine and the wideband reading first.";
    private static final String LIMITS = " Live tuning moves a cell's fuel at most +50 % / -50 % per session.";
    private static final String STOP_THEN_START = " - Stop, then press Start again to go further. ";

    /** What the cell's sentences read while it is at its session limit, in order, each once. */
    private static List<String> atTheLimit(double before, double after) throws IniParsingException {
        double[] truth = {before};
        VeLiveDyno dyno = new VeLiveDyno(63, (c, rpm, load) -> truth[0], 0.3);
        dyno.limit(VeLimits.DEFAULTS);
        VeLiveDyno.Scenario hold = VeLiveDyno.hold(1, 2);
        dyno.run(hold, 5);
        dyno.startLive();
        dyno.run(hold, 20);
        truth[0] = after;
        List<String> sentences = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            dyno.run(hold, 0.1);
            VeCellProposal cell = dyno.session.proposal(0, 1, 2);
            if (cell.status != VeCellProposal.Status.SESSION_LIMIT || VeCockpit.lastStep(cell)) {
                continue;
            }
            String sentence = VeTestCells.of(dyno.session, VeLimits.DEFAULTS).sentence(0, 1, 2);
            if (sentences.isEmpty() || !sentences.get(sentences.size() - 1).equals(sentence)) {
                sentences.add(sentence);
            }
        }
        return sentences;
    }

    @Test
    void aLeanCellAtItsSessionLimitNamesWhatElseReadsLean() throws IniParsingException {
        List<String> sentences = atTheLimit(1.3, 1.68);
        assertTrue(sentences.size() >= 2, sentences.toString());
        // Right after the last step no reading since it is outside the band yet: the general advice.
        assertEquals("At this session's limit" + STOP_THEN_START + GENERAL_ADVICE + LIMITS, sentences.get(0));
        assertEquals("At this session's limit, still reads 12 % lean" + STOP_THEN_START + LEAN_ADVICE + LIMITS,
            sentences.get(1));
        for (String sentence : sentences.subList(1, sentences.size())) {
            assertTrue(sentence.contains(" % lean - ") && sentence.contains(LEAN_ADVICE), sentence);
            assertFalse(sentence.contains(GENERAL_ADVICE), sentence);
        }
    }

    @Test
    void aRichCellAtItsSessionLimitKeepsTheGeneralAdvice() throws IniParsingException {
        List<String> sentences = atTheLimit(0.8, 0.45);
        assertFalse(sentences.isEmpty());
        assertTrue(sentences.contains("At this session's limit, still reads 10 % rich" + STOP_THEN_START
            + GENERAL_ADVICE + LIMITS), sentences.toString());
        for (String sentence : sentences) {
            assertTrue(sentence.contains(GENERAL_ADVICE), sentence);
            assertFalse(sentence.contains("spark"), sentence);
            assertFalse(sentence.contains("exhaust leak"), sentence);
            assertFalse(sentence.contains("reads lean"), sentence);
        }
    }

    /** [tag:ve_result_card] The result card says lean or rich where the cell box's line does, from the same number. */
    @Test
    void theCardsNumberIsTheOneOfTheCellBox() throws IniParsingException {
        boolean[] seen = new boolean[3];
        for (double[] truth : new double[][]{{1.3, 1.68}, {0.8, 0.45}}) {
            double[] now = {truth[0]};
            VeLiveDyno dyno = new VeLiveDyno(63, (c, rpm, load) -> now[0], 0.3);
            dyno.limit(VeLimits.DEFAULTS);
            VeLiveDyno.Scenario hold = VeLiveDyno.hold(1, 2);
            dyno.run(hold, 5);
            dyno.startLive();
            dyno.run(hold, 20);
            now[0] = truth[1];
            for (int i = 0; i < 300; i++) {
                dyno.run(hold, 0.1);
                VeCellProposal cell = dyno.session.proposal(0, 1, 2);
                if (cell.status != VeCellProposal.Status.SESSION_LIMIT || VeCockpit.lastStep(cell)) {
                    continue;
                }
                double error = VeTableCells.stillOffError(dyno.session.tunes.get(0), 1, 2, dyno.session.proposal(0, 1, 2));
                String line = VeTableCells.sessionLimitLine(VeTestCells.of(dyno.session, VeLimits.DEFAULTS).source(), 0,
                    1, 2, cell);
                assertEquals(error > 0, line.contains("lean"), error + ": " + line);
                assertEquals(error < 0, line.contains("rich"), error + ": " + line);
                seen[Double.isNaN(error) ? 0 : error > 0 ? 1 : 2] = true;
            }
        }
        assertTrue(seen[0] && seen[1] && seen[2], "no number, lean and rich: " + java.util.Arrays.toString(seen));
    }

    /** The mark's tooltip says only what the mark means: unchanged. */
    @Test
    void theMarksTooltipIsUnchanged() {
        assertEquals("Session limit: the cell's fuel changed as far as one session may",
            VeTableView.markTip(VeTableCells.Mark.SESSION_LIMIT, VeLimits.DEFAULTS));
    }
}
