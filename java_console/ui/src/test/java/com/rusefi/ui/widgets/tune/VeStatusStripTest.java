package com.rusefi.ui.widgets.tune;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

/** Checks stable cylinder card layout and removal of stale target text when readings clear. */
class VeStatusStripTest {
    private static final String NOT_CONNECTED = "Not connected: connect the ECU.";

    /**
     * The cylinder cards keep their height whatever they say. Without cylinders (not connected, no tables) one general
     * card shows and no room waits for cards that are not there, so the checklist under the strip gets it.
     */
    @Test
    void theStatusLinesKeepTheirHeightWhateverTheySayAndKeepNoRoomForMissingCylinders() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (boolean horizontal : new boolean[]{false, true}) {
                VeStatusStrip strip = new VeStatusStrip();
                strip.setHorizontal(horizontal);
                strip.showGeneral(new VeStatus.Line(VeStatus.Level.ACTION, NOT_CONNECTED));
                int general = strip.getPreferredSize().height;
                assertEquals(NOT_CONNECTED, strip.textForUnitTest(0));
                assertEquals(1, strip.shownRowsForUnitTest(), "one general card");
                strip.setRows(Arrays.asList("Rear", "Front"));
                strip.show(0, new VeStatus.Line(VeStatus.Level.DANGER, VeStatusStrip.LEAN_ADDING),
                    new VeStatusStrip.Reading("λ", "1.12", "0.85"));
                strip.show(1, new VeStatus.Line(VeStatus.Level.WORKING, "learning"), VeStatusStrip.Reading.NONE);
                int cylinders = strip.getPreferredSize().height;
                assertEquals(2, strip.shownRowsForUnitTest());
                assertTrue(general < cylinders, general + " < " + cylinders + (horizontal ? " side by side" : ""));
                strip.show(0, new VeStatus.Line(VeStatus.Level.WORKING, "learning"), new VeStatusStrip.Reading("λ", "1.0",
                    ""));
                strip.show(1, new VeStatus.Line(VeStatus.Level.DANGER, VeStatusStrip.LEAN_ADDING),
                    new VeStatusStrip.Reading("λ", "1.12", "0.85"));
                assertEquals(cylinders, strip.getPreferredSize().height, "whatever they say");
                // Not connected again: one card, as high as before.
                strip.setRows(Collections.emptyList());
                strip.showGeneral(new VeStatus.Line(VeStatus.Level.ACTION, NOT_CONNECTED));
                assertEquals(general, strip.getPreferredSize().height);
            }
            VeStatusStrip strip = new VeStatusStrip();
            strip.setRows(Arrays.asList("Rear", "Front"));
            strip.show(0, new VeStatus.Line(VeStatus.Level.DANGER, VeStatusStrip.LEAN_ADDING),
                new VeStatusStrip.Reading("λ", "1.12", "0.85"));
            assertEquals("Rear: Problem: " + VeStatusStrip.LEAN_ADDING + ", λ 1.12   target 0.85",
                strip.rows.get(0).getAccessibleContext().getAccessibleName());
        });
    }

    @Test
    void tooltipShowsTheFullWarningAndDropsThePreviousTargetWhenReadingsClear() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeStatusStrip strip = new VeStatusStrip();
            strip.setRows(Collections.singletonList("Rear"));
            VeStatusStrip.Row row = strip.rows.get(0);
            strip.show(0, new VeStatus.Line(VeStatus.Level.DANGER, "lean", "check fuel & air"),
                new VeStatusStrip.Reading("AFR", "13.2", "13.3", "table 14.0, +5 % fuel", "+5 %"));
            assertTrue(row.getToolTipText().contains("Check fuel &amp; air"));
            assertTrue(row.getToolTipText().contains("Target 13.3: table 14.0, +5&nbsp;% fuel"));
            assertEquals(row.getToolTipText(), row.text.getToolTipText());
            strip.show(0, new VeStatus.Line(VeStatus.Level.IDLE, "stopped"), VeStatusStrip.Reading.NONE);
            assertEquals(VeMessageArea.tooltipHtml("Stopped"), row.getToolTipText());
            assertFalse(row.getAccessibleContext().getAccessibleName().contains("13.3"));
        });
    }
}
