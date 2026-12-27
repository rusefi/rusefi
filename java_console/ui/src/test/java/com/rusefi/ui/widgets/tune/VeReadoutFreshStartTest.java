package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_readout_smoothing] The big number of a cylinder card starts fresh, showing the raw reading first, at Start,
 * after a reconnect and once a cylinder's wideband was not ready: the readings from before never hold it back.
 */
class VeReadoutFreshStartTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;

    private static VeAutotuneLivePaneTest.Rig rig(IniFileModel ini) {
        VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC), null,
            new Node());
        rig.pane.statusClock = () -> rig.time;
        assertEquals(VeReadoutSmoother.Mode.NORMAL, rig.pane.settingsSection.readout.getSelectedItem());
        return rig;
    }

    private static String bigNumber(VeAutotuneLivePaneTest.Rig rig) {
        return rig.pane.statusStrip.rows.get(REAR).reading.now;
    }

    private static Map<String, Double> rear(double lambda) {
        return frame(METRIC, 2000, 50, lambda, 1.0);
    }

    private static void finish(VeAutotuneLivePaneTest.Rig rig) {
        if (rig.pane.liveActive()) {
            rig.pane.start.doClick();
        }
        rig.pane.showingChanged(false);
        rig.pane.refresh();
    }

    /** Steady at 1.00, then one reading of 1.20 would show 1.00 on a smoothed card: the window still holds 1.00. */
    private static void steady(VeAutotuneLivePaneTest.Rig rig) {
        rig.frames(rear(1.0), 2);
        assertEquals("1.00", bigNumber(rig));
        rig.frames(rear(1.2), 0.1);
        assertEquals("1.00", bigNumber(rig), "smoothed: one new reading does not move the number");
        rig.frames(rear(1.0), 1);
        assertEquals("1.00", bigNumber(rig));
    }

    @Test
    void theNumberStartsFreshAtStart() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            try {
                steady(rig);
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive(), rig.notes.toString());
                rig.frames(rear(1.2), 0.1);
                assertEquals("1.20", bigNumber(rig), "the first reading after Start shows raw");
            } finally {
                finish(rig);
            }
        });
    }

    @Test
    void theNumberStartsFreshAfterAReconnect() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            // The wall clock stands still, so the data never counts as stale: a reconnect also passes through stale
            // data, which starts the numbers fresh by itself; here only the reconnect's own reset can.
            rig.pane.wallClock = () -> 0L;
            try {
                steady(rig);
                // The same ECU on a new link, seen at one refresh.
                rig.link();
                rig.pane.refresh();
                assertTrue(rig.pane.listensForTests());
                rig.frames(rear(1.2), 0.1);
                assertEquals("1.20", bigNumber(rig), "the first reading after the reconnect shows raw");
            } finally {
                finish(rig);
            }
        });
    }

    @Test
    void theNumberStartsFreshOnceTheWidebandWasNotReady() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            try {
                steady(rig);
                Map<String, Double> notReady = rear(1.0);
                notReady.put("wb1isValid", 0.0);
                // For the window's length: shorter gaps only leave readings out.
                rig.frames(notReady, 0.6);
                // Ready again, but held as not ready for its first second: the card shows each raw reading.
                rig.frames(rear(1.2), 0.1);
                assertEquals("1.20", bigNumber(rig), "a reading of a wideband that is not ready yet shows raw");
                rig.frames(rear(1.0), 0.1);
                assertEquals("1.00", bigNumber(rig), "raw again");
            } finally {
                finish(rig);
            }
        });
    }
}
