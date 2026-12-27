package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.rusefi.autotune.AutotuneTestModel.KPA_TO_PSI;
import static com.rusefi.autotune.AutotuneTestModel.STOICH_AFR;
import static com.rusefi.autotune.AutotuneTestModel.feed;
import static com.rusefi.autotune.AutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/** Load units, the final target, trims and coefficients in the VE correction, and when a table cannot learn. */
class AutotuneCorrectionTest {
    private static final boolean METRIC = true;
    private static final boolean IMPERIAL = false;
    private static final int REAR = 0;
    private static final int FRONT = 1;

    private static Autotune tune(IniFileModel ini, ConfigurationImage image, int map) {
        return AutotuneTestModel.withTestLimits(new Autotune(ini, image, ini.getVeAnalyzeMaps().get(map)));
    }

    private static Autotune tune(int map) throws IniParsingException {
        return tune(AutotuneTestModel.ini(), AutotuneTestModel.image(METRIC), map);
    }

    @Test
    void channelsComeFromTheIni() throws IniParsingException {
        Autotune rear = tune(REAR);
        Autotune front = tune(FRONT);
        assertEquals("lambdaValue", rear.inputs.rawLambda);
        assertEquals("lambdaValue2", front.inputs.rawLambda);
        assertEquals(1, rear.inputs.bank);
        assertEquals(2, front.inputs.bank);
        assertEquals(1, rear.inputs.egoBank);
        assertEquals(2, front.inputs.egoBank);
        assertEquals("ltftCorrection1", rear.inputs.ltft);
        assertEquals("ltftCorrection2", front.inputs.ltft);
        assertEquals("currentVe", rear.inputs.ecuVe);
        assertEquals("ve2value", front.inputs.ecuVe);
        assertEquals("targetLambda", rear.inputs.targetLambda);
        assertNull(rear.blocked);
        assertNull(front.blocked);
    }

    @Test
    void afrDisplayGivesTheSameFactorAsLambdaDisplay() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        Autotune lambda = tune(ini, AutotuneTestModel.image(METRIC, true), REAR);
        Autotune afr = tune(ini, AutotuneTestModel.image(METRIC, false), REAR);
        Map<String, Double> f = frame(METRIC, 2000, 50, 1.1, 1.0);
        f.put("targetLambda", 0.9);
        assertTrue(lambda.sample(f, false));
        assertTrue(afr.sample(AutotuneTestModel.afrDisplay(f), false));
        assertEquals(1.1 / 0.9, lambda.factor, 1e-9);
        assertEquals(lambda.factor, afr.factor, 1e-9);
        // Shown in AFR, and shown measured / shown target is the ratio used.
        assertEquals(1.1 * STOICH_AFR, afr.measured, 1e-9);
        assertEquals(0.9 * STOICH_AFR, afr.desired, 1e-9);
        assertEquals(afr.factor, afr.measured / afr.desired, 1e-9);
        assertEquals(lambda.factor, lambda.measured / lambda.desired, 1e-9);
    }

    @Test
    void olderIniAfrMapFindsTheWidebandThroughTheLambdaMap() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.oldMapsIni(true);
        Autotune lambda = tune(ini, AutotuneTestModel.image(METRIC, true), 0);
        Autotune afr = tune(ini, AutotuneTestModel.image(METRIC, false), 1);
        assertEquals("afrGasolineScale", afr.inputs.shownLambda);
        assertEquals("lambdaValue", afr.inputs.rawLambda);
        assertEquals(1, afr.inputs.bank);
        assertEquals(1, afr.inputs.egoBank);
        assertEquals("ltftCorrection1", afr.inputs.ltft);
        assertNull(afr.blocked);
        // WOT enrichment on target while the long-term trim takes 8 % out.
        Map<String, Double> f = frame(METRIC, 2000, 50, 0.85, 0.85);
        f.put("targetLambda", 0.85);
        f.put("ltftCorrecting", 1.0);
        f.put("ltftCorrection1", -8.0);
        assertTrue(lambda.sample(f, false));
        assertTrue(afr.sample(f, false));
        assertEquals(0.92, lambda.factor, 1e-9);
        assertEquals(lambda.factor, afr.factor, 1e-9);
        assertEquals(0.85 * STOICH_AFR, afr.measured, 1e-9);
        assertEquals(0.85 * STOICH_AFR, afr.desired, 1e-9);
    }

    @Test
    void olderIniFrontTableWithTheBankOneCorrectionIsBlocked() throws IniParsingException {
        Autotune front = tune(AutotuneTestModel.oldMapsIni(true), AutotuneTestModel.image(METRIC), 2);
        assertEquals(2, front.inputs.bank);
        assertEquals(1, front.inputs.egoBank);
        assertEquals("Front VE Table is not learned: it reads the bank 2 wideband but another bank's closed-loop "
            + "correction. Update the ECU firmware to learn this table.", front.stopMessage());
        assertFalse(front.sample(frame(METRIC, 2000, 50, 1.1, 1.1), true));
        assertEquals(RejectReason.CHANNELS_UNMATCHED, front.reason);
    }

    @Test
    void afrMapWithoutAKnownWidebandIsBlockedWhileTrimsExist() throws IniParsingException {
        Autotune afr = tune(AutotuneTestModel.oldMapsIni(false), AutotuneTestModel.image(METRIC, false), 0);
        assertNull(afr.inputs.rawLambda);
        assertEquals("Rear VE Table is not learned: its wideband reading cannot be matched to a fuel bank, so "
            + "long-term trims cannot be counted. Update the ECU firmware to learn this table.", afr.stopMessage());
        assertFalse(afr.sample(frame(METRIC, 2000, 50, 1.1, 1.1), true));
        assertEquals(RejectReason.CHANNELS_UNMATCHED, afr.reason);
    }

    @Test
    void afrDisplayWithoutFinalTargetUsesTheTargetTableInAfr() throws IniParsingException {
        Autotune afr = tune(AutotuneTestModel.ini(), AutotuneTestModel.image(METRIC, false), REAR);
        Map<String, Double> f = AutotuneTestModel.afrDisplay(frame(METRIC, 2000, 50, 1.1, 1.0));
        f.remove("targetLambda");
        assertTrue(afr.sample(f, false));
        assertEquals(STOICH_AFR, afr.desired, 1e-9);
        assertEquals(1.1, afr.factor, 1e-9);
    }

    @Test
    void imperialTablesLearnTheSameRowForEveryLoad() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        ConfigurationImage image = AutotuneTestModel.image(IMPERIAL);
        Autotune rear = tune(ini, image, REAR);
        Autotune front = tune(ini, image, FRONT);
        assertEquals(1, rear.ve.yScale, 1e-12);
        assertEquals(KPA_TO_PSI, front.ve.yScale, 1e-12);
        double[] loads = AutotuneTestModel.LOAD_BINS_KPA;
        for (int row = 0; row < loads.length; row++) {
            Map<String, Double> f = frame(IMPERIAL, 3000, loads[row], 1.1, 1.1);
            feed(rear, f, 1);
            feed(front, f, 1);
            assertEquals(1, rear.hits(row, 2), "rear row " + row);
            assertEquals(1, front.hits(row, 2), "front row " + row);
        }
    }

    @Test
    void limaShapedIniConvertsEveryRawLoadChannel() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.limaIni();
        ConfigurationImage image = AutotuneTestModel.image(IMPERIAL);
        Autotune rear = tune(ini, image, REAR);
        Autotune front = tune(ini, image, FRONT);
        assertEquals("veTableYAxis", rear.ve.yChannel);
        assertEquals(KPA_TO_PSI, rear.ve.yScale, 1e-12);
        assertEquals(KPA_TO_PSI, front.ve.yScale, 1e-12);
        Map<String, Double> f = frame(IMPERIAL, 2000, 70, 1.1, 1.1);
        // Without the final target the target table is looked up through the raw afrTableYAxis.
        f.remove("targetLambda");
        feed(rear, f, AutotuneTestModel.FULL_FRAMES);
        feed(front, f, AutotuneTestModel.FULL_FRAMES);
        assertEquals(AutotuneTestModel.TABLE_TARGET_LAMBDA, rear.desired, 1e-9);
        assertEquals(AutotuneTestModel.FULL_FRAMES, rear.hits(2, 1));
        assertEquals(AutotuneTestModel.FULL_FRAMES, front.hits(2, 1));
        assertEquals(52.5, rear.proposal(2, 1).newVe, 1e-9);
        assertEquals(63.0, front.proposal(2, 1).newVe, 1e-9);
    }

    @Test
    void metricRawChannelIsUsedAsIs() throws IniParsingException {
        Autotune front = tune(FRONT);
        assertEquals(1, front.ve.yScale, 1e-12);
        feed(front, frame(METRIC, 2000, 90, 1.1, 1.1), 1);
        assertEquals(1, front.hits(3, 1));
    }

    @Test
    void readingWithinHalfABinStepBeyondTheEdgeIsLearnedInTheEdgeCell() throws IniParsingException {
        Autotune rear = tune(REAR);
        // RPM bins end at 5000 with 1000 steps, load bins start at 30 with 20 kPa steps.
        feed(rear, frame(METRIC, 5450, 21, 1.1, 1.1), 1);
        assertEquals(1, rear.hits(0, 4));
        assertFalse(rear.sample(frame(METRIC, 5550, 50, 1.1, 1.1), true));
        assertEquals(RejectReason.OFF_TABLE, rear.reason);
        assertFalse(rear.sample(frame(METRIC, 3000, 19, 1.1, 1.1), true));
        assertEquals(RejectReason.OFF_TABLE, rear.reason);
    }

    @Test
    void mostlyOffTableStopsTheTable() throws IniParsingException {
        Autotune rear = tune(REAR);
        feed(rear, frame(METRIC, 2000, 50, 1.1, 1.1), 10);
        assertTrue(rear.ready());
        Map<String, Double> off = frame(METRIC, 2000, 400, 1.1, 1.1);
        // The table is flat, so the ECU's VE matching the lookup proves nothing about the units: the table stops once
        // half of 5 s of running is off the table, after 1 s on the table and 4 s off it.
        for (int i = 0; i < 39; i++) {
            assertFalse(rear.sample(off, true));
            assertEquals(RejectReason.OFF_TABLE, rear.reason);
        }
        assertFalse(rear.sample(off, true));
        assertEquals(RejectReason.UNITS_MISMATCH, rear.reason);
        assertTrue(rear.unitsMismatch);
        assertFalse(rear.ready());
        assertNotNull(rear.stopMessage());
        assertTrue(rear.stopMessage().startsWith("Load reading and table use different units"));
        // Stopped for good: valid frames are not learned and nothing is proposed.
        assertFalse(rear.sample(frame(METRIC, 2000, 50, 1.1, 1.1), true));
        assertEquals(RejectReason.UNITS_MISMATCH, rear.reason);
        assertEquals(50.0, rear.proposal(1, 1).newVe, 1e-9);
    }

    @Test
    void decelerationBelowTheTableDoesNotStopATableWithProvenUnits() throws IniParsingException {
        Autotune rear = tune(AutotuneTestModel.ini(), AutotuneTestModel.shapedVe(AutotuneTestModel.image(METRIC)),
            REAR);
        // 1 s on the table where the ECU's own VE matches the lookup: the load units are right.
        Map<String, Double> cruise = withEcuVe(rear, frame(METRIC, 2500, 60, 1.02, 1.02));
        feed(rear, cruise, 10);
        assertTrue(rear.unitsProven);
        // A long deceleration at 18 kPa, below the first breakpoint (30 kPa, 20 kPa with the half step).
        for (int i = 0; i < 80; i++) {
            assertFalse(rear.sample(frame(METRIC, 2500, 18, 1.4, 1.4), true));
            assertEquals(RejectReason.OFF_TABLE, rear.reason);
        }
        assertFalse(rear.unitsMismatch);
        assertNull(rear.stopMessage());
        feed(rear, cruise, 1);
    }

    @Test
    void unprovenUnitsStopAfterFiveSecondsAndProofLiftsTheStop() throws IniParsingException {
        Autotune rear = tune(AutotuneTestModel.ini(), AutotuneTestModel.shapedVe(AutotuneTestModel.image(METRIC)),
            REAR);
        Map<String, Double> unknownVe = frame(METRIC, 2500, 60, 1.02, 1.02);
        unknownVe.put("currentVe", Double.NaN);
        feed(rear, unknownVe, 10);
        Map<String, Double> decel = frame(METRIC, 2500, 18, 1.4, 1.4);
        // Half of the running time off the table after 2 s is not enough any more: 5 s are needed.
        for (int i = 0; i < 39; i++) {
            assertFalse(rear.sample(decel, true));
            assertEquals(RejectReason.OFF_TABLE, rear.reason, "frame " + i);
        }
        assertFalse(rear.sample(decel, true));
        assertEquals(RejectReason.UNITS_MISMATCH, rear.reason);
        assertTrue(rear.stopMessage().startsWith("Load reading and table use different units"));
        // The ECU's VE then matches the lookup for 1 s: the units are right after all, and the table learns again.
        Map<String, Double> cruise = withEcuVe(rear, frame(METRIC, 2500, 60, 1.02, 1.02));
        for (int i = 0; i < 9; i++) {
            assertFalse(rear.sample(cruise, true));
            assertEquals(RejectReason.UNITS_MISMATCH, rear.reason);
        }
        assertTrue(rear.sample(cruise, true));
        assertTrue(rear.unitsProven);
        assertFalse(rear.unitsMismatch);
        assertNull(rear.stopMessage());
    }

    @Test
    void ecuVeThatDisagreesProvesNothing() throws IniParsingException {
        Autotune rear = tune(AutotuneTestModel.ini(), AutotuneTestModel.shapedVe(AutotuneTestModel.image(METRIC)),
            REAR);
        Map<String, Double> other = frame(METRIC, 2500, 60, 1.02, 1.02);
        // As if the ECU looked the table up at another load.
        other.put("currentVe", AutotuneTestModel.shapedRearVe(0, 1));
        for (int i = 0; i < 20; i++) {
            assertFalse(rear.sample(other, true));
            assertEquals(RejectReason.ECU_VE_MISMATCH, rear.reason);
        }
        assertFalse(rear.unitsProven);
    }

    /** The frame with the VE the ECU reports when it looks the rear table up at the frame's own point. */
    private static Map<String, Double> withEcuVe(Autotune tune, Map<String, Double> frame) {
        frame.put("currentVe", TableRebin.lookup(tune.ve.x, tune.ve.y, tune.ve.values, tune.ve.xValue(frame),
            tune.ve.yValue(frame)));
        return frame;
    }

    @Test
    void engineOffStallAndUncollectedFramesDoNotStopTheTable() throws IniParsingException {
        Autotune rear = tune(REAR);
        // Key on with a heated wideband, then cranking or a stall: RPM is below the table, MAP near baro.
        for (int i = 0; i < 30; i++) {
            assertFalse(rear.sample(frame(METRIC, 0, 120, 1.3, 1.3), false));
            assertFalse(rear.sample(frame(METRIC, 300, 120, 1.3, 1.3), true));
            assertEquals(RejectReason.OFF_TABLE, rear.reason);
        }
        // Load off the table while not collecting (filters blocked or Start not pressed).
        for (int i = 0; i < 30; i++) {
            assertFalse(rear.sample(frame(METRIC, 2000, 400, 1.1, 1.1), false));
            assertEquals(RejectReason.OFF_TABLE, rear.reason);
        }
        assertFalse(rear.unitsMismatch);
        feed(rear, frame(METRIC, 2000, 50, 1.1, 1.1), AutotuneTestModel.FULL_FRAMES);
        assertTrue(rear.ready());
        assertNull(rear.stopMessage());
    }

    @Test
    void occasionalOffTableReadingsDoNotStopTheTable() throws IniParsingException {
        Autotune rear = tune(REAR);
        for (int i = 0; i < 100; i++) {
            rear.sample(frame(METRIC, 2000, i % 3 == 0 ? 400 : 50, 1.1, 1.1), true);
        }
        assertFalse(rear.unitsMismatch);
        assertNull(rear.stopMessage());
        assertEquals(66, rear.hits(1, 1));
        assertEquals(3.4, rear.rejectSeconds[RejectReason.OFF_TABLE.ordinal()], 1e-9);
    }

    @Test
    void ecuVeMismatchIsNotLearned() throws IniParsingException {
        Autotune rear = tune(REAR);
        Autotune front = tune(FRONT);
        Map<String, Double> f = frame(METRIC, 2000, 50, 1.1, 1.1);
        f.put("currentVe", 45.0);
        f.put("ve2value", 58.0);
        assertFalse(rear.sample(f, true));
        assertEquals(RejectReason.ECU_VE_MISMATCH, rear.reason);
        assertFalse(front.sample(f, true));
        assertEquals(RejectReason.ECU_VE_MISMATCH, front.reason);
        // Within 2 % of the lookup (rear 1.0, front 1.2 VE).
        f.put("currentVe", 50.9);
        f.put("ve2value", 58.9);
        assertTrue(rear.sample(f, true));
        assertTrue(front.sample(f, true));
        assertEquals(1, rear.hits(1, 1));
        assertEquals(1, front.hits(1, 1));
    }

    @Test
    void missingOptionalChannelsStillLearn() throws IniParsingException {
        Autotune rear = tune(REAR);
        Map<String, Double> f = frame(METRIC, 2000, 50, 1.1, 1.1);
        for (String optional : new String[]{"targetLambda", "lambdaValue", "ltftCorrecting", "ltftCorrection1",
                "running_intakeTemperatureCoefficient", "running_coolantTemperatureCoefficient", "currentVe"}) {
            f.remove(optional);
        }
        feed(rear, f, AutotuneTestModel.FULL_FRAMES);
        assertEquals(1.1, rear.factor, 1e-9);
        assertEquals(52.5, rear.proposal(1, 1).newVe, 1e-9);
    }

    @Test
    void missingRequiredChannelsSayWhich() throws IniParsingException {
        Autotune rear = tune(REAR);
        Map<String, Double> f = frame(METRIC, 2000, 50, 1.1, 1.1);
        f.remove("egoCorrectionForVeAnalyze");
        assertFalse(rear.sample(f, true));
        assertEquals(RejectReason.NO_EGO, rear.reason);
        f.remove("lambdaValue");
        f.remove("veAnalyzeAfrLambda1");
        assertFalse(rear.sample(f, true));
        assertEquals(RejectReason.NO_LAMBDA, rear.reason);
        f.remove("RPMValue");
        assertFalse(rear.sample(f, true));
        assertEquals(RejectReason.NO_POSITION, rear.reason);
    }

    @Test
    void longTermTrimCountsOnlyWhileCorrecting() throws IniParsingException {
        Autotune rear = tune(REAR);
        Autotune front = tune(FRONT);
        Map<String, Double> f = frame(METRIC, 2000, 50, 1.0, 1.0);
        f.put("ltftCorrection1", 8.0);
        f.put("ltftCorrection2", -4.0);
        assertTrue(rear.sample(f, false));
        assertEquals(1.0, rear.factor, 1e-9);
        f.put("ltftCorrecting", 1.0);
        assertTrue(rear.sample(f, false));
        assertTrue(front.sample(f, false));
        assertEquals(1.08, rear.factor, 1e-9);
        assertEquals(0.96, front.factor, 1e-9);
    }

    @Test
    void closedLoopAndCoefficientsAreIntendedFuel() throws IniParsingException {
        Autotune front = tune(FRONT);
        // A 7 % warm intake correction makes a right VE read target / 1.07.
        Map<String, Double> f = frame(METRIC, 2000, 50, 1.0, 1.0 / 1.07);
        f.put("running_intakeTemperatureCoefficient", 1.07);
        assertTrue(front.sample(f, false));
        assertEquals(1.0, front.factor, 1e-9);
        f.put("running_coolantTemperatureCoefficient", 1.1);
        f.put("stftCorrection2", 5.0);
        f.put("egoCorrectionForVeAnalyze2", 105.0);
        assertTrue(front.sample(f, false));
        assertEquals(1.1 * 1.05, front.factor, 1e-9);
    }

    @Test
    void cylinderOnTheOtherBankBlocksItsTable() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        ConfigurationImage image = AutotuneTestModel.image(METRIC);
        image.getContent()[142] = 0;
        Autotune rear = tune(ini, image, REAR);
        Autotune front = tune(ini, image, FRONT);
        assertNull(rear.blocked);
        assertEquals("Cylinder 2 is on fuel bank 1, but this table follows the bank 2 wideband and trims. "
            + "Set Cylinder Banks so cylinder 2 uses bank 2 to learn this table.", front.blocked);
        assertEquals(front.blocked, front.stopMessage());
        assertFalse(front.sample(frame(METRIC, 2000, 50, 1.1, 1.1), true));
        assertEquals(RejectReason.BANK_MISMATCH, front.reason);
        assertTrue(rear.sample(frame(METRIC, 2000, 50, 1.1, 1.1), true));
    }
}
