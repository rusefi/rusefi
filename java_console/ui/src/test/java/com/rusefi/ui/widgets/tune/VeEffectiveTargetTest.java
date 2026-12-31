package com.rusefi.ui.widgets.tune;

import com.rusefi.autotune.AutotuneSession;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import static com.rusefi.autotune.AutotuneTestModel.*;
import static org.junit.jupiter.api.Assertions.*;

/** Checks which displayed target changes when temperature compensation is active. */
class VeEffectiveTargetTest {
    @Test
    void temperatureChangesTheDisplayedAimOnly() throws IniParsingException {
        AutotuneSession session = new AutotuneSession(ini(), image(true));
        java.util.Map<String, Double> values = frame(true, 2000, 50, .96, 1);
        values.put("running_intakeTemperatureCoefficient", 1.04);
        for (int i = 0; i < 100; i++) {
            session.add(i * .04, values, false);
        }
        assertEquals(1, session.snapshot().tables.get(0).target, .001);
        VeStatusStrip.Reading air = VeTableView.reading(.96, 1, session.displayEnrichment());
        assertEquals("λ 0.96   target 0.96", air.text());
        assertEquals("table 1.00, +4 % fuel for hot air", air.origin);
        assertEquals("AFR 14.7   target 14.1", VeTableView.reading(14.7, 14.7, session.displayEnrichment()).text());
        assertEquals("0.91", VeTableView.reading(.96, .952, session.displayEnrichment()).target);
        assertTrue(VeStartLines.review(session, null, true, null).contains("hot intake air"));
        values.put("running_intakeTemperatureCoefficient", 1.0);
        values.put("running_coolantTemperatureCoefficient", 1.06);
        session.add(4, values, false);
        assertTrue(session.displayEnrichment().startSentence().contains("coolant temperature"));
        assertEquals("table 1.00, +6 % fuel for warm-up", VeTableView.reading(.96, 1, session.displayEnrichment()).origin);
    }
}
