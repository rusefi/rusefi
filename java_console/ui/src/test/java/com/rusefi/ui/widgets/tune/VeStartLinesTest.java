package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static java.util.Collections.singletonList;
import static org.junit.jupiter.api.Assertions.*;

/** [tag:ve_start_at_once] The words before Start, letter for letter, and the target line. */
class VeStartLinesTest {
    private static final String LEAK =
        "Fix exhaust leaks first. They read as lean, so live tuning can add fuel that is not needed.";
    private static final String FUEL = "Live tuning changes the fuel while the engine runs. Start keeps a copy of the "
        + "tune. Find it under File > Restore Points\u2026 in the menu.";
    private static final String STOP = "Stop burns the whole tune to the ECU, not only the VE.";
    private static final String ROAD = "The ECU has learned trims, and live tuning counts them. If they come from the "
        + "road and no live tuning ran since, stop the engine and use Move trims first.";
    private static final String AFTER_STOP = "After Stop, ride a few minutes before you judge the mixture. The ECU's "
        + "closed loop has to settle first.";

    private static Double[] row(double... values) {
        return Arrays.stream(values).boxed().toArray(Double[]::new);
    }

    private static List<String> one(Double[]... values) {
        return VeStartLines.target(singletonList("Rear VE Table"), singletonList("lambdaTable"),
            Collections.<Double[][]>singletonList(values));
    }

    @Test
    void theFactsStandInThisOrder() {
        List<String> target = singletonList("t");
        assertEquals(Arrays.asList(LEAK, FUEL, STOP, "t"), VeStartLines.facts(false, false, target));
        assertEquals(Arrays.asList(ROAD, LEAK, FUEL, STOP, AFTER_STOP, "t"), VeStartLines.facts(true, true, target));
        assertEquals("Switch on \"Suspend corrections after VE edits\" in the tune.", VeStartLines.CLOSED_LOOP_ITEM);
        assertEquals("Closed loop keeps correcting (\"Suspend corrections after VE edits\" is off). For dyno tuning, press "
            + "Stop, switch it on in the tune, then press Start.", VeStartLines.CLOSED_LOOP_NOTE);
    }

    @Test
    void theTargetLineNamesTheFirstAndLastLoadRow() {
        assertEquals(singletonList("Target AFR in your table: 14.7 at the lowest load, 12.8 at the highest load."),
            one(row(14.7, 14.7), row(13.5, 13.5), row(12.8, 12.8)));
        assertEquals(singletonList(
            "Target \u03bb in your table: 1.00 at the lowest load, 0.87 at the highest load."),
            one(row(1, 1), row(0.9, 0.9), row(0.87, 0.87)));
    }

    @Test
    void aRowThatVariesIsARangeAndAWiderTableIsSaid() {
        assertEquals(singletonList("Target AFR in your table: 14.0 to 14.7 at the lowest load, 12.8 at the highest load."
            + " Whole table: 12.5 to 15.2."), one(row(14.7, 14.0), row(15.2, 12.5), row(12.8, 12.8)));
        assertEquals(singletonList(
            "Target AFR in your table: 14.0 to 14.7 at the lowest load, 12.5 to 12.8 at the highest load."),
            one(row(14.7, 14.0), row(14.7, 12.5), row(12.8, 12.5)), "every cell lies within the two rows");
        assertEquals(singletonList("Target AFR in your table: 14.7 at the lowest load, 12.8 at the highest load."),
            one(row(14.71, 14.68), row(14.74, 12.76), row(12.8, 12.82)), "values that round the same are one value");
    }

    @Test
    void twoTargetTablesGetTwoLinesAndOneSharedTableGetsOne() {
        List<String> titles = Arrays.asList("Rear VE Table", "Front VE Table");
        Double[][] rear = {row(14.7, 14.7), row(12.8, 12.8)};
        Double[][] front = {row(14.5, 14.5), row(12.6, 12.6)};
        assertEquals(Arrays.asList(
            "Target AFR for Rear VE Table: 14.7 at the lowest load, 12.8 at the highest load.",
            "Target AFR for Front VE Table: 14.5 at the lowest load, 12.6 at the highest load."),
            VeStartLines.target(titles, Arrays.asList("a", "b"), Arrays.asList(rear, front)));
        assertEquals(singletonList("Target AFR in your table: 14.7 at the lowest load, 12.8 at the highest load."),
            VeStartLines.target(titles, Arrays.asList("a", "a"), Arrays.asList(rear, rear)));
    }

    @Test
    void whatCannotBeReadIsSaidAndNeverThrows() {
        List<String> unread = singletonList("Your target table could not be read.");
        assertEquals(unread, one(new Double[]{14.7, null}, row(12.8, 12.8)));
        assertEquals(unread, one(row(14.7, Double.NaN), row(12.8, 12.8)));
        assertEquals(unread, one());
        assertEquals(unread, VeStartLines.target(Collections.emptyList(), Collections.emptyList(),
            Collections.emptyList()));
        assertEquals(unread, VeStartLines.target(Collections.emptyList()));
        assertEquals(unread, VeStartLines.target((List<VeAutotune>) null));
        assertEquals(singletonList("Every cell in your target table is 0."), one(row(0, 0), row(0, 0)));
    }

    @Test
    void itReadsTheLearnersTableAndLeavesItAlone() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.image(true);
        VeAutotune rear = new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0));
        VeAutotune front = new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(1));
        Double[][] before = Arrays.stream(rear.targetValues()).map(Double[]::clone).toArray(Double[][]::new);
        String line = "Target \u03bb in your table: 1.00 at the lowest load, 1.00 at the highest load.";
        assertEquals(singletonList(line), VeStartLines.target(Arrays.asList(rear, front)));
        assertEquals(singletonList(line), VeStartLines.target(singletonList(rear)));
        assertEquals(singletonList(line), VeStartLines.target(singletonList(front)));
        assertTrue(Arrays.deepEquals(before, rear.targetValues()), "read only");
        rear.unitsMismatch = true;
        assertEquals(singletonList(line), VeStartLines.target(Arrays.asList(rear, front)), "the front's still shows");
        front.unitsMismatch = true;
        assertEquals(singletonList(VeStartLines.NO_TARGET), VeStartLines.target(Arrays.asList(rear, front)),
            "a table that cannot be learned is left out");
    }
}
