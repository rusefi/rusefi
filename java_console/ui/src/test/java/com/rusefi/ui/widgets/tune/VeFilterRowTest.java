package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.VeAnalyzeFilter;
import com.rusefi.core.preferences.storage.Node;
import org.junit.jupiter.api.Test;

import javax.swing.*;

import static org.junit.jupiter.api.Assertions.*;

/** Checks filter units, editable thresholds and removal of stale verdicts when data disappears. */
class VeFilterRowTest {
    static VeFilterRow throttle(Node settings, boolean editable) {
        return new VeFilterRow(new VeAnalyzeFilter("maxChange", "Maximum change", "deltaTps", ">", 5, editable),
            null, settings, Runnable::run);
    }

    @Test
    void theThrottleChangeFilterHasAUnitAlsoWhenTheIniGivesNone() {
        assertEquals("%", VeFilterRow.units(null, "deltaTps"));
        assertEquals("", VeFilterRow.units(null, "someChannel"));
    }

    @Test
    void onlyAdjustableLimitsUseTheSavedValue() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            settings.setProperty(VeFilterRow.KEY + "maxChange", "Infinity");
            VeFilterRow row = throttle(settings, true);
            assertEquals(5, row.limit());
            assertSame(row.limit, row.name.getLabelFor());
            assertTrue(row.limit.getAccessibleContext().getAccessibleName().contains("(%)"));
            row.limit.setValue(7.5);
            assertEquals(7.5, throttle(settings, true).limit());
            VeFilterRow fixed = throttle(settings, false);
            assertFalse(fixed.limit.isEnabled());
            assertEquals(5, fixed.limit());
        });
    }

    @Test
    void missingDataClearsThePreviousIconAndVerdict() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeFilterRow row = throttle(new Node(), true);
            row.update(4, true);
            assertEquals("OK", row.mark.getText());
            row.update(8, false);
            assertEquals("Blocked", row.mark.getText());
            assertNotNull(row.mark.getIcon());
            assertEquals("throttle change above 5 %", row.blockedText());
            row.update(Double.NaN, false);
            assertEquals("no reading", row.now.getText());
            assertEquals("", row.mark.getText());
            assertNull(row.mark.getIcon());
        });
    }
}
