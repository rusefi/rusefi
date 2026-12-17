package com.rusefi.ui.widgets;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A detached gauge window fits as many gauges side by side as its width allows. */
class TextGaugeStripColumnsTest {
    @Test
    void columnsFollowTheWindowWidth() {
        assertEquals(1, TextGaugeStrip.columnsFor(0, 8));
        assertEquals(1, TextGaugeStrip.columnsFor(200, 8), "a tall narrow window stacks them");
        assertEquals(2, TextGaugeStrip.columnsFor(2 * 156, 8));
        assertEquals(3, TextGaugeStrip.columnsFor(480, 8));
        assertEquals(8, TextGaugeStrip.columnsFor(5000, 8), "never more columns than gauges");
        assertEquals(12, TextGaugeStrip.columnsFor(5000, 12), "an added gauge gets a column too");
    }
}
