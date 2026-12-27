package com.rusefi.maintenance.migration.default_migration;

import static com.rusefi.maintenance.migration.default_migration.CalibrationsTestHelpers.checkField;
import static com.rusefi.maintenance.migration.default_migration.DefaultTestTuneMigrationContext.*;
import static com.rusefi.maintenance.migration.IniFieldMigrationUtils.checkIfUnitsCanBeMigrated;
import static com.rusefi.maintenance.migration.migrators.TableAddColumnsMigrator.VE_RPM_BINS_FIELD_NAME;
import static com.rusefi.maintenance.migration.migrators.TableAddColumnsMigrator.VE_TABLE_FIELD_NAME;
import static java.util.Collections.emptySet;
import static org.junit.jupiter.api.Assertions.*;

import java.util.Optional;

import jakarta.xml.bind.JAXBException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.rusefi.maintenance.CalibrationsHelper;
import com.rusefi.maintenance.CalibrationsInfo;
import com.rusefi.maintenance.TestTuneMigrationContext;
import com.rusefi.maintenance.migration.migrators.ComposedTuneMigrator;
import com.rusefi.tune.xml.Constant;

/**
 * DefaultTuneMigratorTest is an integration-style test for the full tune migration pipeline.
 *
 * It uses a set of "previous" and "updated" .ini and .msq files located in the {@code test_data/} folder.
 * The test simulates a scenario where a user upgrades from an older firmware (represented by {@code prev_calibrations})
 * to a newer one (represented by {@code updated_calibrations}).
 *
 * Testing Strategy:
 * 1. Load the test context with previous and updated configuration/tune.
 * 2. Execute the {@link com.rusefi.maintenance.migration.migrators.ComposedTuneMigrator#INSTANCE}.
 * 3. Verify that individual fields are correctly migrated from the old tune to the new one.
 *
 * The {@link #checkValueToUpdateExist} helper method is used to assert that a field:
 * - Had a specific value in the old tune.
 * - Has a (possibly different) default value in the new tune.
 * - Was correctly migrated (the old value was carried over to the new configuration).
 */
public class DefaultTuneMigratorTest {
    private TestTuneMigrationContext testContext;

    @BeforeEach
    public void setUp() throws JAXBException {
        testContext = DefaultTestTuneMigrationContext.load();
        ComposedTuneMigrator.INSTANCE.migrateTune(testContext);
    }

    @Test
    public void testVehicleName() {
        checkValueToUpdateExist(VEHICLE_NAME_FIELD_NAME, PREV_VEHICLE_NAME_VALUE, null);
    }

    @Test
    public void testDifferentUnitsAreNotMigratable() {
        assertFalse(checkIfUnitsCanBeMigrated("afr", "lambda"));
    }

    @Test
    public void testMax31855spiDevice() {
        checkValueToUpdateExist("max31855spiDevice", "\"Off\"", "\"SPI3\"");
    }

    @Test
    public void testIsEnabledSpi3() {
        checkValueToUpdateExist("is_enabled_spi_3", "\"false\"", "\"yes\"");
    }

    @Test
    public void testMax31855Cs1() {
        checkValueToUpdateExist("max31855_cs1", "\"NONE\"", "\"PA15\"");
    }

    @Test
    public void testSpi3misoPin() {
        checkValueToUpdateExist("spi3misoPin", "\"NONE\"", "\"PC11\"");
    }

    @Test
    public void testSpi3sckPin() {
    	 final Optional<CalibrationsInfo> result = CalibrationsHelper.mergeCalibrations(
                 testContext.getPrevIniFile(),
                 testContext.getPrevTune(),
                 testContext.getUpdatedCalibrationsInfo(),
                 testContext.getCallbacks(),
                 emptySet()
             );

             assertTrue(result.isPresent());

        checkField(testContext, result.get(), "spi3sckPin", "\"NONE\"", "\"PC10\"");
    }

    @Test
    public void testStepperDcIo1DirectionPin1() {
        checkValueToUpdateExist("stepperDcIo1_directionPin1", "\"NONE\"", "\"PB15\"");
    }

    @Test
    public void testStepperDcIo1ControlPin() {
        checkValueToUpdateExist("stepperDcIo1_controlPin", "\"NONE\"", "\"PC9\"");
    }

    @Test
    public void testStepperDcIo1DisablePin() {
        checkValueToUpdateExist("stepperDcIo1_disablePin", "\"NONE\"", "\"PA10\"");
    }

    @Test
    public void testStepperDcIo2DirectionPin1() {
        checkValueToUpdateExist("stepperDcIo2_directionPin1", "\"NONE\"", "\"PC8\"");
    }

    @Test
    public void testStepperDcIo2ControlPin() {
        checkValueToUpdateExist("stepperDcIo2_controlPin", "\"NONE\"", "\"PC7\"");
    }

    @Test
    public void testStepperDcIo2DisablePin() {
        checkValueToUpdateExist("stepperDcIo2_disablePin", "\"NONE\"", "\"PB14\"");
    }

    @Test
    public void testDebugMode() {
        checkValueToUpdateExist("debugMode", "\"MAP\"", "\"Executor\"");
    }

    @Test
    public void testMc33810maxDwellTimer() {
        checkValueToUpdateExist("mc33810maxDwellTimer", "\"2 mS\"", "\"8 mS\"");
    }

    @Test
    public void testCan2TxPin() {
        checkValueToUpdateExist("can2TxPin", "\"NONE\"", "\"PB13\"");
    }

    @Test
    public void testCan2RxPin() {
        checkValueToUpdateExist("can2RxPin", "\"NONE\"", "\"PB12\"");
    }

    @Test
    public void testIgnitionTable() {
        checkValueToUpdateExist(IGNITION_TABLE_FIELD_NAME, PREV_IGNITION_TABLE_VALUE, UPDATED_IGNITION_TABLE_VALUE);
    }

    @Test
    public void testVeRpmBins() {
        checkValueToUpdateExist(VE_RPM_BINS_FIELD_NAME, PREV_VE_RPM_BINS_VALUE, UPDATED_VE_RPM_BINS_VALUE);
    }

    @Test
    public void testVeTable() {
        checkValueToUpdateExist(VE_TABLE_FIELD_NAME, PREV_VE_TABLE_VALUE, UPDATED_VE_TABLE_VALUE);
    }

    @Test
    public void testLambdaLoadBins() {
        checkValueToUpdateExist(
            "lambdaLoadBins",
            "\n" +
                "         31.0\n" +
                "         41.0\n" +
                "         51.0\n" +
                "         61.0\n" +
                "         71.0\n" +
                "         81.0\n" +
                "         91.0\n" +
                "         101.0\n" +
                "         111.0\n" +
                "         121.0\n" +
                "         131.0\n" +
                "         151.0\n" +
                "         171.0\n" +
                "         201.0\n" +
                "         221.0\n" +
                "         251.0\n",
            "\n" +
                "         30.0\n" +
                "         40.0\n" +
                "         50.0\n" +
                "         60.0\n" +
                "         70.0\n" +
                "         80.0\n" +
                "         90.0\n" +
                "         100.0\n" +
                "         110.0\n" +
                "         120.0\n" +
                "         130.0\n" +
                "         150.0\n" +
                "         175.0\n" +
                "         200.0\n" +
                "         225.0\n" +
                "         250.0\n"
        );
    }

    @Test
    public void testThrottlePedalUpVoltage() {
        checkValueToUpdateExist("throttlePedalUpVoltage", "1.7", "0.0");
    }

    @Test
    public void testCltCrankingCorr() {
        checkValueToUpdateExist(
            "cltCrankingCorr",
            "\n" +
                "         1.0\n" +
                "         1.1\n" +
                "         1.2\n" +
                "         1.3\n" +
                "         1.4\n" +
                "         1.5\n" +
                "         1.6\n" +
                "         1.7\n",
            "\n" +
                "         1.0\n" +
                "         1.0\n" +
                "         1.0\n" +
                "         1.0\n" +
                "         1.0\n" +
                "         1.0\n" +
                "         1.0\n" +
                "         1.0\n"
        );
    }

    @Test
    public void testFanOffTemperature() {
        checkValueToUpdateExist("fanOffTemperature", "98.0", "88.0");
    }

    @Test
    public void testFirmwareHashIsNotMigrated() {
        assertEquals("old-firmware-sha", testContext.getPrevValue("hash3").getValue());
        assertEquals("new-firmware-sha", testContext.getUpdatedValue("hash3").getValue());
        assertNull(testContext.getMigratedConstants().get("hash3"));
    }

    @Test
    public void testContent() {
        assertEquals(
            "Setting `auxSerialRxPin` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `auxSerialSpeed` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `auxSerialTxPin` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `boardUse2stepPullDown` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `boardUseCamPullDown` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `boardUseCamVrPullUp` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `boardUseCrankPullUp` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `boardUseD2PullDown` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `boardUseD3PullDown` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `boardUseD4PullDown` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `boardUseD5PullDown` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `boardUseTachPullUp` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `boardUseTempPullUp` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `boostTpsBins` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `communityCommsLedPid` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `crankingCycleCoef` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `enableInnovateLC2` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `enableKnockSpectrogram` needs no change: its value was only renamed: `\"false\"` -> `\"no\"`\r\n" +
                "Setting `etb1configured` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `etb2configured` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `etbExpAverageLength` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `etbJamIntegratorLimit` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `etbRocExpAverageLength` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `isManualSpinningMode` was not restored: the new firmware doesn't have it\r\n"+
                "Setting `kickStartCranking` needs no change: its value was only renamed: `\"false\"` -> `\"no\"`\r\n" +
                "Setting `knockBandCustom` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `mapAveragingSchedulingAtIndex` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `noAccelAfterHardLimitPeriodSecs` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `oddFireEngine` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `pauseEtbControl` needs no change: its value was only renamed: `\"false\"` -> `\"no\"`\r\n" +
                "Setting `showHumanReadableWarning` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `skipADC12bitAssert` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `skipBoardCanDash` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `targetVBatt` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `test557pin` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `throttlePedalUpPin` was not restored: the new firmware doesn't have it\r\n" +
                "Setting `throttlePedalUpPinMode` was not restored: the new firmware doesn't have it\r\n",
            testContext.getTestCallbacks().getContent()
        );
    }

    /**
     * Asserts that a field was correctly migrated.
     *
     * @param fieldName The name of the field to check.
     * @param expectedPrevFieldValue The value the field had in the "old" tune.
     * @param expectedUpdatedFieldValue The default value the field has in the "new" tune (can be null if missing).
     */
    private void checkValueToUpdateExist(
        final String fieldName,
        final String expectedPrevFieldValue,
        final String expectedUpdatedFieldValue
    ) {
        final Constant prevValue = testContext.getPrevValue(fieldName);
        assertEquals(
            expectedPrevFieldValue,
            prevValue.getValue(),
            String.format("Unexpected prev value for `%s` field.", fieldName)
        );
        final Constant updatedValue = testContext.getUpdatedValue(fieldName);
        if (expectedUpdatedFieldValue != null) {
            assertEquals(
                expectedUpdatedFieldValue,
                updatedValue.getValue(),
                String.format("Unexpected updated value for `%s` field.", fieldName)
            );
        } else {
            assertNull(updatedValue);
        }

        final Constant valueToUpdate = testContext.getMigratedConstants().get(fieldName);
        assertNotNull(valueToUpdate);
        final Constant expectedValueToUpdate = updatedValue != null ?
            updatedValue.cloneWithValue(prevValue.getValue()) :
            prevValue;
        assertEquals(expectedValueToUpdate.getName(), valueToUpdate.getName());
    }
}
