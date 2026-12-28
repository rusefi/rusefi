package com.rusefi.ui.widgets.tune;

import com.rusefi.autotune.AutotuneSession;
import com.rusefi.autotune.Limits;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;
import javax.swing.SwingUtilities;
import static com.rusefi.autotune.AutotuneTestModel.*;
import static com.rusefi.autotune.Limits.Setting.*;
import static org.junit.jupiter.api.Assertions.*;

class VeLimitsPanelTest {
    @Test
    void onlyValidatedSetsSurviveReopening() throws Exception, IniParsingException {
        AutotuneSession session = new AutotuneSession(ini(), image(true));
        SwingUtilities.invokeAndWait(() -> {
            Node prefs = new Node();
            VeLimitsPanel panel = new VeLimitsPanel(() -> {}, () -> {}, prefs, () -> {});
            panel.bind(session);
            panel.fields.get(SESSION).setText("15");
            assertTrue(panel.pendingEdits());
            panel.use.doClick(0);
            assertEquals(Limits.DEFAULTS, panel.current());
            assertTrue(prefs.getConfig().isEmpty());
            panel.step.setText("5");
            panel.leaner.setText("2");
            panel.richer.setText("10");
            panel.fields.get(SESSION_LEANER_HIGH_LOAD).setText("6");
            panel.fields.get(SESSION_RICHER_HIGH_LOAD).setText("30");
            panel.load.setText("85");
            panel.band.setText("3");
            panel.warm.setSelected(false);
            panel.use.doClick(0);
            assertFalse(panel.pendingEdits(), panel.message.getText());
            VeLimitsPanel next = new VeLimitsPanel(() -> {}, () -> {}, prefs, () -> {});
            next.bind(session);
            assertEquals(panel.current(), next.current());
            assertEquals(15, next.current().percent(SESSION));
            assertTrue(session.describeLimits(next.current()).contains("85 kPa"));
            assertFalse(next.warm.isSelected());
            next.defaults.doClick(0);
            assertEquals(Limits.DEFAULTS, Limits.load(key -> prefs.getProperty(key, null)));
            prefs.setProperty("step_percent", "NaN");
            assertEquals(Limits.DEFAULTS, Limits.load(key -> prefs.getProperty(key, null)));
        });
    }
}
