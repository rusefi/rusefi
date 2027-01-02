package com.rusefi.ui.widgets.tune;

import com.rusefi.autotune.AutotuneSession;
import com.rusefi.autotune.AutotuneTestModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static java.util.Collections.singletonList;
import static org.junit.jupiter.api.Assertions.*;

/** Checks target summaries for shared, varying and unreadable tables before live tuning starts. */
class VeStartLinesTest {
    private static Double[] row(double... values) {
        return Arrays.stream(values).boxed().toArray(Double[]::new);
    }

    private static List<String> one(Double[]... values) {
        return VeStartLines.target(singletonList("Rear VE Table"), singletonList("lambdaTable"),
            Collections.<Double[][]>singletonList(values));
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
        assertEquals(singletonList("Every cell in your target table is 0."), one(row(0, 0), row(0, 0)));
    }

    @Test
    void itReadsTheLearnersTableAndLeavesItAlone() throws IniParsingException {
        AutotuneSession session = new AutotuneSession(AutotuneTestModel.ini(), AutotuneTestModel.image(true));
        session.targets().get(0).values[0][0] = 99.0;
        assertEquals(singletonList("Target λ in your table: 1.00 at the lowest load, 1.00 at the highest load."),
            VeStartLines.target(session));
        String preview = VeStartLines.review(session, null, false, session.rescueBlocker());
        assertTrue(preview.contains("Waiting for a valid wideband"));
        assertTrue(preview.contains("LTFT correction off"));
        assertTrue(preview.contains(session.rescueBlocker()));
        assertTrue(preview.contains(VeStartCopy.START_LINE));
        assertTrue(preview.contains("Stop automatically burns the whole working tune"));
        session.add(1, AutotuneTestModel.frame(true, 2000, 50, 1, 1), false);
        assertTrue(VeStartLines.review(session, null, true, null).contains("Waiting for a valid wideband"));
        for (int i = 1; i <= 30; i++) {
            session.add(1 + i * .04, AutotuneTestModel.frame(true, 2000, 50, 1, 1), false);
        }
        assertTrue(VeStartLines.review(session, null, true, null).contains("Wideband reading available"));
    }
}
