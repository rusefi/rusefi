package com.rusefi.ui.widgets.tune;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

import static com.rusefi.ui.widgets.tune.VeCellNeed.Look.*;
import static com.rusefi.ui.widgets.tune.VeSessionResult.Line.LOOK_FIRST;
import static com.rusefi.ui.widgets.tune.VeSessionResult.Line.MORE_TIME;
import static org.junit.jupiter.api.Assertions.*;

/** [tag:ve_result_card] What the card at Stop says, from hand-made looks. */
class VeSessionResultTest {
    private static final int REAR = 0;
    private static final int FRONT = 1;
    private static final String[] TWO = {"Rear", "Front"};
    private static final String[] ONE = {"Rear"};
    private static final double LEAN = 12;
    private static final double RICH = -8;
    private static final double NO_NUMBER = Double.NaN;
    private static final String LEAN_CHECKS = "First check what else reads lean: spark (plugs, coils), an exhaust leak, "
        + "injectors at full duty, low fuel pressure, or the wideband itself.";
    private static final String GENERAL_CHECKS = "Check the engine and the wideband reading first.";

    /** One table of one row per 10 cells: the looks in order, each this many times; the rest of the last row CANNOT. */
    private static VeCellNeed.Look[][] looks(Object... looksAndCounts) {
        List<VeCellNeed.Look> all = new ArrayList<>();
        for (int i = 0; i < looksAndCounts.length; i += 2) {
            for (int k = 0; k < (Integer) looksAndCounts[i + 1]; k++) {
                all.add((VeCellNeed.Look) looksAndCounts[i]);
            }
        }
        VeCellNeed.Look[][] table = new VeCellNeed.Look[Math.max(1, (all.size() + 9) / 10)][10];
        for (VeCellNeed.Look[] row : table) {
            Arrays.fill(row, CANNOT);
        }
        for (int i = 0; i < all.size(); i++) {
            table[i / 10][i % 10] = all.get(i);
        }
        return table;
    }

    /** What the cells at the session limit read, from cell 0/0 of each table on. */
    private static final class Limits {
        final boolean[][][] at;
        final double[][][] off;

        Limits(int tables) {
            at = new boolean[tables][1][10];
            off = new double[tables][1][10];
        }

        Limits cells(int table, double error, int count) {
            for (int col = 0; count > 0; col++) {
                if (!at[table][0][col]) {
                    at[table][0][col] = true;
                    off[table][0][col] = error;
                    count--;
                }
            }
            return this;
        }
    }

    private static boolean[] all(int tables) {
        boolean[] all = new boolean[tables];
        Arrays.fill(all, true);
        return all;
    }

    private static VeSessionResult result(String[] names, Limits limits, VeCellNeed.Look[][]... looks) {
        VeSessionResult result = new VeSessionResult(names, all(names.length), limits.at, limits.off);
        result.update(looks, all(names.length), true);
        return result;
    }

    private static VeSessionResult result(VeCellNeed.Look[][]... looks) {
        return result(looks.length == 1 ? ONE : TWO, new Limits(looks.length), looks);
    }

    private static String cells(VeSessionResult result, VeSessionResult.Line line, int table) {
        StringBuilder text = new StringBuilder();
        for (int[] cell : result.cells(line, table)) {
            text.append(cell[0]).append('/').append(cell[1]).append(' ');
        }
        return text.toString().trim();
    }

    @Test
    void theLinesCountTheLooks() {
        VeSessionResult result = result(looks(DONE, 2, STILL_OFF, 1, RIDE_MORE, 1, NO_DATA, 3, CANNOT, 1),
            looks(DONE, 1, NO_DATA, 2));
        assertTrue(result.shows());
        assertEquals("Done: Rear 2, Front 1.", result.doneText());
        assertEquals("Still off: Rear 1, Front 0. Ride more: Rear 1, Front 0. No data yet: Rear 3, Front 2.", result.restText());
    }

    @Test
    void partsThatAreAllZeroAreLeftOut() {
        assertEquals("Ride more: Rear 1, Front 0.", result(looks(RIDE_MORE, 1), looks(DONE, 1)).restText());
        assertEquals("Still off: Rear 0, Front 2.", result(looks(DONE, 1), looks(STILL_OFF, 2)).restText());
        assertEquals("No data yet: Rear 0, Front 4.", result(looks(DONE, 1), looks(NO_DATA, 4)).restText());
        assertNull(result(looks(DONE, 1), looks(CANNOT, 1)).restText());
        assertEquals("Done: none yet.", result(looks(NO_DATA, 1), looks(STILL_OFF, 1)).doneText());
        assertEquals("Done: Rear 0, Front 1.", result(looks(NO_DATA, 1), looks(DONE, 1)).doneText());
    }

    @Test
    void oneTableHasNoName() {
        assertEquals("Done: 36 cells.", result(looks(DONE, 36)).doneText());
        assertEquals("Done: 1 cell.", result(looks(DONE, 1)).doneText());
        assertEquals("Done: none yet.", result(looks(NO_DATA, 1)).doneText());
        assertEquals("Still off: 5 cells. Ride more: 7 cells. No data yet: 224 cells.",
            result(looks(STILL_OFF, 5, RIDE_MORE, 7, NO_DATA, 224)).restText());
        assertEquals("Still off: 1 cell. No data yet: 1 cell.", result(looks(STILL_OFF, 1, NO_DATA, 1)).restText());
        VeCellNeed.Look[][] looks = looks(STILL_OFF, 3);
        assertEquals("Look at these first: 3 cells at the session limit at Stop, still lean. " + LEAN_CHECKS,
            result(ONE, new Limits(1).cells(0, LEAN, 3), new VeCellNeed.Look[][][]{looks}).lookText());
        assertEquals("Look at these first: 2 cells at the session limit at Stop, still rich. " + GENERAL_CHECKS,
            result(ONE, new Limits(1).cells(0, RICH, 2), new VeCellNeed.Look[][][]{looks}).lookText());
        assertEquals("Look at these first: 1 cell at the session limit at Stop. " + GENERAL_CHECKS,
            result(ONE, new Limits(1).cells(0, NO_NUMBER, 1), new VeCellNeed.Look[][][]{looks}).lookText());
        assertEquals("Next: no cell is left under \"Still off\" or \"Ride more\", by these readings.",
            result(looks(DONE, 1)).nextText());
    }

    @Test
    void aTableNotChosenOrNotLearnableIsInNoLine() {
        for (boolean notChosen : new boolean[]{true, false}) {
            Limits limits = new Limits(2).cells(FRONT, LEAN, 1);
            VeSessionResult result = new VeSessionResult(TWO, new boolean[]{true, !notChosen}, limits.at, limits.off);
            VeCellNeed.Look[][][] looks = {looks(NO_DATA, 2, CANNOT, 1), looks(DONE, 2, STILL_OFF, 3, NO_DATA, 4)};
            boolean[] learnable = {true, notChosen};
            result.update(looks, learnable, true);
            assertTrue(result.shows());
            assertEquals("Done: Rear 0.", result.doneText());
            assertEquals("No data yet: Rear 2.", result.restText());
            assertNull(result.lookText());
            assertEquals("Next: press Start and hold one point steady until the box says to move on.",
                result.nextText());
            for (VeSessionResult.Line line : VeSessionResult.Line.values()) {
                assertTrue(result.cells(line, FRONT).isEmpty(), line.name());
            }
            looks[REAR] = looks(DONE, 1, NO_DATA, 2);
            result.update(looks, learnable, true);
            assertEquals("Done: Rear 1.", result.doneText());
            assertEquals("Next: no Rear cell is left under \"Still off\" or \"Ride more\", by these readings. Cells with "
                + "little or no data are still open.", result.nextText());
            looks[REAR] = looks(DONE, 1);
            result.update(looks, learnable, true);
            assertEquals("Next: no Rear cell is left under \"Still off\" or \"Ride more\", by these readings.",
                result.nextText());
        }
        VeSessionResult none = new VeSessionResult(TWO, new boolean[]{true, false}, new Limits(2).at, new Limits(2).off);
        none.update(new VeCellNeed.Look[][][]{looks(DONE, 1), looks(DONE, 1)}, new boolean[]{false, true}, true);
        assertFalse(none.shows());
    }

    @Test
    void theLimitLineHasItsOwnWordsForLeanRichAndNoNumber() {
        VeCellNeed.Look[][] looks = looks(STILL_OFF, 10);
        assertEquals("Look at these first: Rear 3, Front 1 at the session limit at Stop, still lean. First check what "
                + "else reads lean: spark (plugs, coils), an exhaust leak, injectors at full duty, low fuel pressure, or "
                + "the wideband itself.",
            result(TWO, new Limits(2).cells(REAR, LEAN, 3).cells(FRONT, LEAN, 1), looks, looks).lookText());
        assertEquals("Look at these first: Rear 2 at the session limit at Stop, still rich. Check the engine and the "
            + "wideband reading first.", result(TWO, new Limits(2).cells(REAR, RICH, 2), looks, looks).lookText());
        assertEquals("Look at these first: Rear 1 at the session limit at Stop. Check the engine and the wideband "
            + "reading first.", result(TWO, new Limits(2).cells(REAR, NO_NUMBER, 1), looks, looks).lookText());
        assertEquals("Look at these first: Rear 3 at the session limit at Stop, still lean. First check what else reads "
                + "lean: spark (plugs, coils), an exhaust leak, injectors at full duty, low fuel pressure, or the "
                + "wideband itself. Rear 1 at the session limit at Stop, still rich. Front 1 at the session limit at "
                + "Stop. Check the engine and the wideband reading first.",
            result(TWO, new Limits(2).cells(REAR, LEAN, 3).cells(REAR, RICH, 1).cells(FRONT, NO_NUMBER, 1), looks, looks)
                .lookText());
        assertNull(result(looks, looks).lookText());
    }

    @Test
    void theLimitLineStaysAsAtStop() {
        VeSessionResult result = result(TWO, new Limits(2).cells(REAR, LEAN, 2).cells(FRONT, RICH, 1),
            looks(STILL_OFF, 3), looks(STILL_OFF, 3));
        String text = result.lookText();
        assertNotNull(text);
        assertEquals("0/0 0/1", cells(result, LOOK_FIRST, REAR));
        assertEquals("0/0", cells(result, LOOK_FIRST, FRONT));
        for (VeCellNeed.Look later : new VeCellNeed.Look[]{DONE, NO_DATA}) {
            result.update(new VeCellNeed.Look[][][]{looks(later, 10), looks(later, 10)}, all(2), true);
            assertEquals(text, result.lookText());
            assertEquals("0/0 0/1", cells(result, LOOK_FIRST, REAR));
            assertEquals("0/0", cells(result, LOOK_FIRST, FRONT));
        }
    }

    @Test
    void theNextStepIsTheFirstThatFits() {
        String checkFirst = "Next: check those things before the next Start.";
        Limits limit = new Limits(2).cells(FRONT, LEAN, 1);
        assertEquals(checkFirst, result(TWO, limit, looks(STILL_OFF, 2), looks(STILL_OFF, 1)).nextText());
        assertEquals(checkFirst, result(TWO, limit, looks(NO_DATA, 2), looks(NO_DATA, 1)).nextText());
        assertEquals("Next: press Start and hold one point steady until the box says to move on.",
            result(looks(NO_DATA, 2), looks(CANNOT, 1)).nextText());
        // It names the kinds that have cells, in the words of the line above it.
        String more = "Next: press Start and hold the cells under %s. The To do view shows them.";
        assertEquals(String.format(more, "\"Still off\""),
            result(looks(DONE, 1, STILL_OFF, 1, NO_DATA, 5), looks(NO_DATA, 1)).nextText());
        assertEquals(String.format(more, "\"Ride more\""), result(looks(NO_DATA, 1), looks(RIDE_MORE, 1)).nextText());
        assertEquals(String.format(more, "\"Still off\" and \"Ride more\""),
            result(looks(RIDE_MORE, 1), looks(STILL_OFF, 1)).nextText());
        assertEquals("Next: no cell is left under \"Still off\" or \"Ride more\", by these readings.",
            result(looks(DONE, 1), looks(CANNOT, 1)).nextText());
        assertEquals("Next: no cell is left under \"Still off\" or \"Ride more\", by these readings. Cells with little "
            + "or no data are still open.", result(looks(DONE, 1), looks(NO_DATA, 1)).nextText());
        assertEquals("Next: no cell is left under \"Still off\" or \"Ride more\", by these readings.",
            result(looks(CANNOT, 1), looks(CANNOT, 1)).nextText());
    }

    @Test
    void noNextWithoutTheEcu() {
        Limits limits = new Limits(2).cells(REAR, LEAN, 1);
        VeSessionResult result = new VeSessionResult(TWO, all(2), limits.at, limits.off);
        VeCellNeed.Look[][][] looks = {looks(DONE, 1, STILL_OFF, 1), looks(NO_DATA, 1)};
        result.update(looks, all(2), true);
        String done = result.doneText();
        String rest = result.restText();
        String look = result.lookText();
        assertNotNull(result.nextText());
        result.update(looks, all(2), false);
        assertNull(result.nextText());
        assertTrue(result.shows());
        assertEquals(done, result.doneText());
        assertEquals(rest, result.restText());
        assertEquals(look, result.lookText());
    }

    @Test
    void eachLineKnowsItsCells() {
        VeCellNeed.Look[][] rear = {{NO_DATA, DONE, RIDE_MORE}, {CANNOT, STILL_OFF, NO_DATA}};
        VeCellNeed.Look[][] front = {{NO_DATA, CANNOT, NO_DATA}, {DONE, DONE, CANNOT}};
        boolean[][][] at = new boolean[2][2][3];
        at[REAR][1][0] = true;
        VeSessionResult result = new VeSessionResult(TWO, all(2), at, new double[2][2][3]);
        result.update(new VeCellNeed.Look[][][]{rear, front}, all(2), true);
        assertEquals("0/1", cells(result, VeSessionResult.Line.DONE, REAR));
        assertEquals("1/0 1/1", cells(result, VeSessionResult.Line.DONE, FRONT));
        assertEquals("0/2 1/1", cells(result, MORE_TIME, REAR), "those that need more time, none without data");
        assertEquals("", cells(result, MORE_TIME, FRONT), "only cells without data: none to show");
        assertEquals("1/0", cells(result, LOOK_FIRST, REAR));
        assertEquals("", cells(result, LOOK_FIRST, FRONT));
        VeSessionResult more = result(looks(DONE, 1, RIDE_MORE, 1), looks(CANNOT, 1));
        assertEquals("0/1", cells(more, MORE_TIME, REAR), "only cells that need more time");
        assertEquals("", cells(more, MORE_TIME, FRONT));
    }

    @Test
    void noForbiddenWord() {
        Pattern forbidden = Pattern.compile("(?i)\\b(safe|finished|good|ready)\\b");
        assertFalse(forbidden.matcher(VeSessionResult.BLIND).find());
        List<VeCellNeed.Look[][]> tables = new ArrayList<>();
        tables.add(looks());
        for (VeCellNeed.Look look : VeCellNeed.Look.values()) {
            tables.add(looks(look, 1));
        }
        tables.add(looks(DONE, 1, STILL_OFF, 1, RIDE_MORE, 1, NO_DATA, 1, CANNOT, 1));
        double[] errors = {LEAN, RICH, NO_NUMBER};
        for (int groups = 0; groups < 64; groups++) {
            Limits limits = new Limits(2);
            for (int g = 0; g < 6; g++) {
                if ((groups & 1 << g) != 0) {
                    limits.cells(g / 3, errors[g % 3], 1);
                }
            }
            for (int flags = 0; flags < 32; flags++) {
                boolean[] chosen = {(flags & 1) != 0, (flags & 2) != 0};
                boolean[] learnable = {(flags & 4) != 0, (flags & 8) != 0};
                VeSessionResult result = new VeSessionResult(TWO, chosen, limits.at, limits.off);
                for (VeCellNeed.Look[][] rear : tables) {
                    for (VeCellNeed.Look[][] front : tables) {
                        result.update(new VeCellNeed.Look[][][]{rear, front}, learnable, (flags & 16) != 0);
                        boolean rearCounted = chosen[REAR] && learnable[REAR];
                        boolean frontCounted = chosen[FRONT] && learnable[FRONT];
                        assertEquals(rearCounted || frontCounted, result.shows());
                        String look = result.lookText();
                        for (String text : new String[]{result.doneText(), result.restText(), look,
                            result.nextText()}) {
                            assertFalse(text != null && forbidden.matcher(text).find(), text);
                        }
                        boolean lean = rearCounted && (groups & 1) != 0 || frontCounted && (groups & 8) != 0;
                        assertEquals(lean, look != null && look.contains("lean"), look);
                    }
                }
            }
        }
    }
}
