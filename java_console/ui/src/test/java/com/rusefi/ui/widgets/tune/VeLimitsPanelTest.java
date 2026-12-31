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

/** Checks validation and persistence of change limits and the high-load constraints on band edits. */
class VeLimitsPanelTest {
    @Test
    void liveBandChangesDoNotAlterOtherLimitsOrRelaxGuardedLeanRows() throws Exception, IniParsingException {
        AutotuneSession session = new AutotuneSession(ini(), image(true));
        SwingUtilities.invokeAndWait(() -> {
            Node prefs = new Node();
            VeLimitsPanel panel = new VeLimitsPanel(() -> {}, () -> {}, prefs, () -> {});
            panel.bind(session);
            panel.band.setText("0.5");
            panel.use.doClick(0);
            session.beginLive(new boolean[]{true, true});
            panel.freeze(true);
            panel.showTarget(14.7);
            assertEquals("% = ±0.07 AFR at 14.7", panel.bandAt.getText());
            assertTrue(panel.band.isEnabled());
            assertTrue(panel.use.isEnabled());
            assertFalse(panel.step.isEnabled());
            assertFalse(panel.defaults.isEnabled());
            assertFalse(panel.warm.isEnabled());
            for (int i = 0; i < 250; i++) {
                session.add(i * .04, frame(true, 2000, 50, 1.02, 1.02), true);
            }
            assertTrue(session.snapshot().tables.get(0).cell(1, 1).proposal.newVe > 50);
            panel.band.setText("9");
            panel.use.doClick(0);
            assertEquals(.5, panel.current().doneWithinPercent);
            panel.band.setText("3");
            panel.use.doClick(0);
            assertEquals(3, panel.current().doneWithinPercent);
            panel.showTarget(.85);
            assertTrue(panel.bandAt.getText().contains("λ at 0.85"));
            assertFalse(panel.step.isEnabled());
            assertEquals(50, session.snapshot().tables.get(0).cell(1, 1).proposal.newVe);
            for (int i = 250; i < 500; i++) {
                session.add(i * .04, frame(true, 2000, 90, 1.02, 1.02), true);
            }
            assertTrue(session.snapshot().tables.get(0).cell(3, 1).proposal.newVe > 50);
            assertEquals(3, Limits.load(key -> prefs.getProperty(key, null)).doneWithinPercent);
        });
    }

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
