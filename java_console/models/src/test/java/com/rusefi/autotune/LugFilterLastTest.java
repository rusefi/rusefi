package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.rusefi.autotune.AutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_lug_filter] The lugging test comes last: a reading is a lugging reading only where no other reason refuses
 * it. Inside the zone a wideband that is not ready gives its own reason, and the units check counts the zone's
 * running seconds as without the filter.
 */
class LugFilterLastTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    private static final Limits ON = Limits.DEFAULTS;
    private static final Limits OFF = Limits.DEFAULTS.withoutLugFilter();

    private static Autotune tune(ConfigurationImage image, Limits limits) throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        Autotune tune = new Autotune(ini, image, ini.getVeAnalyzeMaps().get(REAR));
        tune.setLimits(limits);
        return tune;
    }

    private static Map<String, Double> zone(double lambda) {
        return frame(METRIC, 1000, 60, lambda, lambda);
    }

    /** Inside the zone with the wideband not ready the reason and its seconds are the wideband's. */
    @Test
    void insideTheZoneAWidebandNotReadyGivesItsOwnReason() throws IniParsingException {
        Autotune tune = tune(AutotuneTestModel.image(METRIC), ON);
        for (int i = 0; i < 10; i++) {
            Map<String, Double> at = zone(1.08);
            assertFalse(tune.learn(at, 1.08, 1.08, null, RejectReason.WIDEBAND_NOT_READY, false, true,
                Autotune.NOMINAL_FRAME_SECONDS));
            assertEquals(RejectReason.WIDEBAND_NOT_READY, tune.reason);
        }
        assertEquals(10 * Autotune.NOMINAL_FRAME_SECONDS,
            tune.rejectSeconds[RejectReason.WIDEBAND_NOT_READY.ordinal()], 1e-9);
        assertEquals(0, tune.rejectSeconds[RejectReason.LUGGING.ordinal()], 1e-12);
        // An otherwise good reading in the zone is still a lugging reading, learned by no cell.
        for (int i = 0; i < 10; i++) {
            assertFalse(tune.sample(zone(1.08), true));
            assertEquals(RejectReason.LUGGING, tune.reason);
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
        ConfigurationImage image = AutotuneTestModel.withBins(AutotuneTestModel.image(METRIC),
            AutotuneTestModel.RPM_BINS, new double[]{20, 30, 40, 50});
        for (Limits limits : new Limits[]{OFF, ON}) {
            Autotune tune = tune(image, limits);
            for (int i = 0; i < 60; i++) {
                tune.sample(zone(1.0), true);
            }
            assertTrue(tune.unitsMismatch, "filter " + (limits.lugOn ? "on" : "off") + ": " + tune.reason);
            assertEquals(RejectReason.UNITS_MISMATCH, tune.reason);
        }
    }

    /**
     * On the table, 2 s in the zone and then 4 s off the load axis: off the axis for more than half of 6 s of running,
     * so the units differ; with the filter on as with it off.
     */
    @Test
    void theZonesSecondsOnTheTableAreRunningTimeForTheUnitsCheck() throws IniParsingException {
        ConfigurationImage image = AutotuneTestModel.withBins(AutotuneTestModel.image(METRIC),
            AutotuneTestModel.RPM_BINS, new double[]{20, 40, 60, 80});
        for (Limits limits : new Limits[]{OFF, ON}) {
            Autotune tune = tune(image, limits);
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

}
