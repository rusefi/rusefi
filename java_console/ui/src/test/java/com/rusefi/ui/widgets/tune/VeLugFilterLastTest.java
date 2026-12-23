package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_lug_filter] The lugging test comes last: a reading is a lugging reading only where no other reason refuses
 * it. Inside the zone a wideband that is not ready gives its own reason, and the units check counts the zone's
 * running seconds as without the filter.
 */
class VeLugFilterLastTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    private static final VeLimits ON = VeLimits.DEFAULTS;
    private static final VeLimits OFF = VeLimits.DEFAULTS.withoutLugFilter();

    private static VeAutotune tune(ConfigurationImage image, VeLimits limits) throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune tune = new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(REAR));
        tune.setLimits(limits);
        return tune;
    }

    private static Map<String, Double> zone(double lambda) {
        return frame(METRIC, 1000, 60, lambda, lambda);
    }

    /** Inside the zone with the wideband not ready the reason and its seconds are the wideband's. */
    @Test
    void insideTheZoneAWidebandNotReadyGivesItsOwnReason() throws IniParsingException {
        VeAutotune tune = tune(VeAutotuneTestModel.image(METRIC), ON);
        for (int i = 0; i < 10; i++) {
            Map<String, Double> at = zone(1.08);
            assertFalse(tune.learn(at, 1.08, 1.08, null, VeRejectReason.WIDEBAND_NOT_READY, false, true,
                VeAutotune.NOMINAL_FRAME_SECONDS));
            assertEquals(VeRejectReason.WIDEBAND_NOT_READY, tune.reason);
        }
        assertEquals(10 * VeAutotune.NOMINAL_FRAME_SECONDS,
            tune.rejectSeconds[VeRejectReason.WIDEBAND_NOT_READY.ordinal()], 1e-9);
        assertEquals(0, tune.rejectSeconds[VeRejectReason.LUGGING.ordinal()], 1e-12);
        // An otherwise good reading in the zone is still a lugging reading, learned by no cell.
        for (int i = 0; i < 10; i++) {
            assertFalse(tune.sample(zone(1.08), true));
            assertEquals(VeRejectReason.LUGGING, tune.reason);
            assertEquals("Engine lugging", tune.reason.text);
        }
        for (int row = 0; row < tune.ve.y.length; row++) {
            for (int col = 0; col < tune.ve.x.length; col++) {
                assertEquals(0, tune.hits(row, col), row + "/" + col);
                assertEquals(0, tune.leanStats.summary(row, col).hits, row + "/" + col);
            }
        }
    }

    /**
     * The units check counts the zone's readings as running time, as before the filter: readings off the load axis
     * (60 kPa on a table that ends at 50) say the units differ, with the filter on as with it off.
     */
    @Test
    void theUnitsCheckCountsTheZoneAsWithoutTheFilter() throws IniParsingException {
        ConfigurationImage image = VeAutotuneTestModel.withBins(VeAutotuneTestModel.image(METRIC),
            VeAutotuneTestModel.RPM_BINS, new double[]{20, 30, 40, 50});
        for (VeLimits limits : new VeLimits[]{OFF, ON}) {
            VeAutotune tune = tune(image, limits);
            for (int i = 0; i < 60; i++) {
                tune.sample(zone(1.0), true);
            }
            assertTrue(tune.unitsMismatch, "filter " + (limits.lugOn ? "on" : "off") + ": " + tune.reason);
            assertEquals(VeRejectReason.UNITS_MISMATCH, tune.reason);
        }
    }

    /**
     * On the table, 2 s in the zone and then 4 s off the load axis: off the axis for more than half of 6 s of running,
     * so the units differ; with the filter on as with it off.
     */
    @Test
    void theZonesSecondsOnTheTableAreRunningTimeForTheUnitsCheck() throws IniParsingException {
        ConfigurationImage image = VeAutotuneTestModel.withBins(VeAutotuneTestModel.image(METRIC),
            VeAutotuneTestModel.RPM_BINS, new double[]{20, 40, 60, 80});
        for (VeLimits limits : new VeLimits[]{OFF, ON}) {
            VeAutotune tune = tune(image, limits);
            for (int i = 0; i < 20; i++) {
                tune.sample(zone(1.0), true);
            }
            assertFalse(tune.unitsMismatch);
            for (int i = 0; i < 40; i++) {
                tune.sample(frame(METRIC, 2000, 95, 1.0, 1.0), true);
            }
            assertTrue(tune.unitsMismatch, "filter " + (limits.lugOn ? "on" : "off") + ": " + tune.reason);
        }
    }

    /** The pane: inside the zone with the wideband not ready the card and the readings line are the wideband's. */
    @Test
    void theCardInsideTheZoneIsTheWidebands() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try {
                com.rusefi.core.preferences.storage.Node settings = new com.rusefi.core.preferences.storage.Node();
                VeOldLimits.LIMITS.save(settings);
                VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(VeAutotuneTestModel.ini(),
                    VeAutotuneTestModel.image(METRIC), null, settings);
                rig.pane.statusClock = () -> rig.time;
                rig.frames(frame(METRIC, 2000, 50, 1.0, 1.0), 1);
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive());
                rig.frames(VeLiveWriterTest.notReady(zone(1.08)), 3);
                String readings = rig.pane.readingsForUnitTest(REAR);
                String what = "card '" + rig.pane.statusStrip.textForUnitTest(REAR) + "', readings '" + readings
                    + "', lugging s " + rig.pane.engine.luggingSeconds;
                System.out.println("zone, wideband not ready: " + what);
                for (int t = 0; t < 2; t++) {
                    assertEquals("waiting: wideband not ready", rig.pane.statusStrip.textForUnitTest(t), what);
                    assertEquals(VeRejectReason.WIDEBAND_NOT_READY, rig.pane.engine.tunes.get(t).reason, what);
                    assertEquals(0, rig.pane.engine.tunes.get(t).rejectSeconds[VeRejectReason.LUGGING.ordinal()],
                        1e-12, what);
                }
                assertTrue(readings.endsWith(VeRejectReason.WIDEBAND_NOT_READY.text), what);
                assertEquals(0, rig.pane.engine.luggingSeconds, 1e-12, what);
            } catch (IniParsingException e) {
                throw new AssertionError(e);
            }
        });
    }
}
