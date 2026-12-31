package com.rusefi.ui.widgets.tune;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.rusefi.ui.widgets.tune.VeCellNeed.Look;
import static com.rusefi.ui.widgets.tune.VeSessionResult.Line;
import static org.junit.jupiter.api.Assertions.*;

/** Checks that result actions select the displayed cells and stay unavailable for empty results. */
class VeResultCardTest {
    private static VeSessionResult result(boolean atLimit, Look state) {
        VeSessionResult result = new VeSessionResult(new String[]{"Rear"}, new boolean[]{true},
            new boolean[][][]{{{atLimit}}}, new double[][][]{{{12}}});
        result.update(new Look[][][]{{{state}}}, new boolean[]{true}, true);
        return result;
    }

    @Test
    void showButtonsFollowTheDisplayedCellsAndOkClosesTheCard() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            List<Line> requested = new ArrayList<>();
            AtomicBoolean closed = new AtomicBoolean();
            VeResultCard card = new VeResultCard(() -> closed.set(true), requested::add);
            card.setResult(result(true, Look.STILL_OFF));
            JButton done = card.showButtons.get(Line.DONE);
            JButton more = card.showButtons.get(Line.MORE_TIME);
            JButton check = card.showButtons.get(Line.LOOK_FIRST);
            assertFalse(done.isEnabled());
            assertTrue(more.isVisible());
            assertTrue(check.isVisible());
            more.doClick(0);
            check.doClick(0);
            assertEquals(List.of(Line.MORE_TIME, Line.LOOK_FIRST), requested);
            assertFalse(closed.get());

            VeSessionResult finished = result(false, Look.DONE);
            card.setResult(finished);
            assertFalse(check.isVisible());
            assertFalse(more.isVisible());
            assertTrue(done.isEnabled());
            assertEquals("Show: " + finished.doneText(), done.getAccessibleContext().getAccessibleName());
            done.doClick(0);
            assertEquals(Line.DONE, requested.get(2));
            card.ok.doClick(0);
            assertTrue(closed.get());
        });
    }

    @Test
    void aBlankTableExplainsMissingDataWithoutOfferingAnEmptySelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeResultCard card = new VeResultCard(() -> {}, line -> fail(line.toString()));
            VeSessionResult summary = result(false, Look.NO_DATA);
            card.setResult(summary);
            JButton more = card.showButtons.get(Line.MORE_TIME);
            assertTrue(more.isVisible());
            assertFalse(more.isEnabled());
            assertTrue(card.textForUnitTest().contains(summary.restText()));
            assertTrue(card.textForUnitTest().contains(VeSessionResult.BLIND));
            summary.update(new Look[][][]{{{Look.RIDE_MORE}}}, new boolean[]{true}, false);
            card.setResult(summary);
            assertTrue(more.isEnabled());
            assertFalse(card.textForUnitTest().contains("Next:"));
        });
    }
}
