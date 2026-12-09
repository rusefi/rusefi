package com.rusefi.ui.widgets;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A detached gauge window fits as many gauges side by side as its width allows. */
class TextGaugeStripColumnsTest {
    @Test
    void columnsFollowTheWindowWidth() {
        assertEquals(1, TextGaugeStrip.columnsFor(0));
        assertEquals(1, TextGaugeStrip.columnsFor(200), "a tall narrow window stacks them");
        assertEquals(2, TextGaugeStrip.columnsFor(2 * 156));
        assertEquals(3, TextGaugeStrip.columnsFor(480));
        assertEquals(8, TextGaugeStrip.columnsFor(5000), "never more columns than gauges");
    }
}
