#include "pch.h"

#include "engine_csv_reader.h"
#include "trigger_decoder.h"
#include "tooth_logger.h"

extern int tooManyTeethCounter;

TEST(realChryslerPhaser, syntheticV6ReferenceEdges) {
    EngineTestHelper eth(engine_type_e::TEST_ENGINE);
    eth.setTriggerType(trigger_type_e::TT_CHRYSLER_PHASER_v6);
    const auto& shape = eth.engine.triggerCentral.triggerShape;
    ASSERT_FALSE(shape.shapeDefinitionError);
    ASSERT_EQ(24u, shape.getSize());
    EXPECT_EQ(SyncEdge::RiseOnly, shape.syncEdge);
    EXPECT_EQ(10, shape.getTriggerWaveformSynchPointIndex()); // rise at 358 crank degrees
    constexpr int rises[] = {19, 40, 118, 139, 238, 358, 379, 400, 478, 598, 619, 718};
    for (int i = 0; i < 12; i++) {
        EXPECT_FLOAT_EQ(rises[i], shape.getSwitchAngle(2 * i));
    }
}

TEST(realChryslerPhaser, syntheticV6AcquiresFromEveryTooth) {
    constexpr int gapBefore[] = {21, 21, 78, 21, 99, 120, 21, 21, 78, 120, 21, 99};
    for (int start = 0; start < 12; start++) {
        EngineTestHelper eth(engine_type_e::TEST_ENGINE);
        eth.setTriggerType(trigger_type_e::TT_CHRYSLER_PHASER_v6);
        TriggerDecoderBase decoder("Chrysler V6");
        efitick_t now = 0;
        auto& tc = eth.engine.triggerCentral;
        for (int n = 0; n < 48; n++) {
            int tooth = (start + n) % 12;
            now += US2NT(100 * gapBefore[tooth]);
            setTimeNowNt(now);
            decoder.decodeTriggerEvent("V6", tc.triggerShape, nullptr,
                tc.primaryTriggerConfiguration, SHAFT_PRIMARY_RISING, now);
            if (n >= 16) {
                ASSERT_TRUE(decoder.shaft_is_synchronized);
            }
            if (decoder.shaft_is_synchronized) {
                EXPECT_EQ(2 * ((tooth + 12 - 5) % 12), decoder.getCurrentIndex());
            }
        }
        EXPECT_EQ(0u, decoder.totalTriggerErrorCounter);
    }
}

TEST(realChryslerPhaser, phaser_cam_1) {
    tooManyTeethCounter = 0;
    EngineCsvReader reader(/*triggerCount*/ 1, /* vvtCount */ 0);
    reader.open("tests/trigger/resources/chrysler-phaser.csv");

    EngineTestHelper eth(engine_type_e::TEST_ENGINE);

    engineConfiguration->vvtMode[0] = VVT_INACTIVE;
    eth.setTriggerType(trigger_type_e::TT_CHRYSLER_PHASER_v8);

    while (reader.haveMore()) {
        reader.processLine(&eth);
    }

    ASSERT_EQ(6, tooManyTeethCounter);
    
    ASSERT_EQ(0, eth.recentWarnings()->getCount());

    ASSERT_NEAR(808.3, Sensor::getOrZero(SensorType::Rpm), 0.1);
}


TEST(realChryslerPhaser, phaser_cam_2) {
    tooManyTeethCounter = 0;
    EngineCsvReader reader(/*triggerCount*/ 1, /* vvtCount */ 0);
    reader.setReadingOffset(1);
    reader.open("tests/trigger/resources/chrysler_phaser_good392log.csv");

    EngineTestHelper eth(engine_type_e::TEST_ENGINE);

    engineConfiguration->vvtMode[0] = VVT_INACTIVE;
    eth.setTriggerType(trigger_type_e::TT_CHRYSLER_PHASER_v8);

    while (reader.haveMore()) {
        reader.processLine(&eth);
    }

    ASSERT_EQ(6, tooManyTeethCounter);
    
    ASSERT_EQ(0, eth.recentWarnings()->getCount());

    ASSERT_NEAR(774.4, Sensor::getOrZero(SensorType::Rpm), 0.1);
}

// GPEC2A internal flash CSV. Replay only time_us, primary and cam1.
// The remaining columns describe the recording ECU, never input to the replay.
enum class HellcatCam { Stock, Disabled, TwoGapOverride };
enum class HellcatCrank { Filtered, FilteredSteady, Unfiltered };

static void replayHellcatCrank(HellcatCrank crank, HellcatCam mode, int expectedCharges, int expectedInjections, bool forceCorrections = false) {
	ScopedUnitTestCreateLogs noLogs(false);
	const bool withCam = mode != HellcatCam::Disabled;
	EngineTestHelper eth(engine_type_e::TEST_ENGINE, {
		{SensorType::Clt, 31.1f}, {SensorType::Iat, 21.3f},
		{SensorType::BatteryVoltage, 10.5f}, {SensorType::Map, 98.0f},
	});
	auto& cfg = *engineConfiguration;
	cfg.cylindersCount = 8;
	setCrankOperationMode();
	cfg.firingOrder = FO_1_8_4_3_6_5_7_2;
	cfg.globalTriggerAngleOffset = 339;
	cfg.camInputs[0] = withCam ? Gpio::A10 : Gpio::Unassigned;
	cfg.vvtMode[0] = withCam ? VVT_CHRYSLER_PHASER_V8 : VVT_INACTIVE;
	cfg.vvtOffsets[0] = -200;
	if (mode == HellcatCam::TwoGapOverride) {
		// Without the third ratio, two positions per cam revolution match.
		// Reproduce the recorded sync losses as a control for the stock decoder.
		cfg.overrideVvtTriggerGaps = true;
		cfg.gapVvtTrackingLengthOverride = 2;
		cfg.triggerVVTGapOverrideFrom[0] = 2.5f;
		cfg.triggerVVTGapOverrideTo[0] = 3.5f;
		cfg.triggerVVTGapOverrideFrom[1] = 0.25f;
		cfg.triggerVVTGapOverrideTo[1] = 0.40f;
	}
	cfg.isFasterEngineSpinUpEnabled = true;
	cfg.alwaysInstantRpm = false;
	cfg.useNoiselessTriggerDecoder = crank != HellcatCrank::Unfiltered;
	cfg.isPhaseSyncRequiredForIgnition = false;
	cfg.cranking.rpm = 550;
	cfg.crankingTimingAngle = 6;
	cfg.ignitionDwellForCrankingMs = 6;
	cfg.ignitionMode = IM_WASTED_SPARK;
	cfg.twoWireBatchIgnition = true;
	cfg.injectionMode = IM_SEQUENTIAL;
	cfg.crankingInjectionMode = IM_SIMULTANEOUS;
	// Fixed cranking point from the tune and the companion engine log.
	cfg.injector.flow = 575.7f;
	cfg.injectionTimingMode = InjectionTimingMode::End;
	setTable(config->injectionPhase, -400.0f);
	setTable(config->crankingCycleBaseFuel, 27.0f);
	setArrayValues(config->crankingFuelCoef, 1.365f);
	setTable(cfg.injector.battLagCorrTable, 1.41f);
	eth.engine.updateSlowSensors();
	cfg.isIgnitionEnabled = true;
	cfg.isInjectionEnabled = true;
	eth.setTriggerType(trigger_type_e::TT_TOOTHED_WHEEL_60_2);

	// Allow the key-on prime pulse to finish before counting crank outputs.
	constexpr int startUs = 1'000'000;
	CsvReader reader(1, withCam ? 1 : 0, startUs * 1e-6);
	reader.timestampScale = 1e-6;
	reader.open("tests/trigger/resources/hellcat-crank-tooth.csv");

	auto& tc = eth.engine.triggerCentral;
	auto& decoder = tc.triggerState;
	auto& cam = tc.vvtState[0][0];
	ASSERT_EQ(58u, tc.triggerShape.getExpectedEventCount(TriggerWheel::T_PRIMARY));
	int rows = 0;
	float peakRpm = 0;
	int firstCamSyncUs = 0;
	std::vector<int> camLosses;
	while (reader.haveMore()) {
		++rows;
		// Start at 303755 us, after the first long, uneven tooth periods.
		// This isolates filter initialization while keeping filtering enabled.
		if (crank == HellcatCrank::FilteredSteady && rows <= 71) {
			continue;
		}
		const bool crankSynced = decoder.getShaftSynchronized();
		const bool camSynced = cam.getShaftSynchronized();
		const auto phaseCorrections = decoder.phaseResyncCounter;
		const auto lastPosition = tc.vvtPosition[0][0];
		reader.processLine(&eth);
		if (crankSynced) {
			ASSERT_TRUE(decoder.getShaftSynchronized()) << rows;
		}
		if (!firstCamSyncUs && cam.getShaftSynchronized()) {
			firstCamSyncUs = getTimeNowUs() - startUs;
		}
		if (camSynced && !cam.getShaftSynchronized()) {
			EXPECT_EQ(phaseCorrections, decoder.phaseResyncCounter) << rows;
			EXPECT_EQ(lastPosition, tc.vvtPosition[0][0]) << rows;
			EXPECT_GT(tc.vvtPositionUpdateTimer[0][0].getElapsedNt(getTimeNowNt()), 0u) << rows;
			camLosses.push_back(getTimeNowUs() - startUs);
			if (forceCorrections) {
				// Exercise the scheduler independently of the cam decoder's rejection.
				// Flip the crank phase here. The next valid cam reference flips it back.
				ASSERT_EQ(360, tc.syncEnginePhaseAndReport(2, 1 - decoder.getSynchronizationCounter() % 2));
			}
		}
		peakRpm = std::max(peakRpm, Sensor::getOrZero(SensorType::Rpm));
	}
	ASSERT_EQ(1160, rows);
	ASSERT_FALSE(hasFirmwareError());
	// The recording first reports sync at 734386 us, just after this cam rise.
	EXPECT_NEAR(withCam ? 734386 : 0, firstCamSyncUs, 50);
	EXPECT_EQ(withCam, cam.getShaftSynchronized());
	if (mode == HellcatCam::TwoGapOverride) {
		// The board logs each sync change just after the corresponding cam rise.
		constexpr int recordedLossUs[] = {1148210, 1815912, 2487542};
		ASSERT_EQ(3u, camLosses.size());
		for (size_t i = 0; i < camLosses.size(); ++i) {
			EXPECT_NEAR(recordedLossUs[i], camLosses[i], 50);
		}
	} else {
		EXPECT_TRUE(camLosses.empty());
	}

	const bool stalledFilter = crank == HellcatCrank::Filtered;
	EXPECT_EQ(stalledFilter ? 472u : 0u, tc.triggerNoiseFilterDropCount);
	EXPECT_EQ(!stalledFilter, decoder.getShaftSynchronized());
	EXPECT_EQ(!stalledFilter && withCam, decoder.hasSynchronizedPhase());
	EXPECT_EQ(forceCorrections ? 6 : 0, decoder.phaseResyncCounter);
	EXPECT_NEAR(stalledFilter ? 0.0f : 187.0f, peakRpm, 3.0f);

	// The host composite log reduces each output mask to a boolean. Count
	// low-to-high transitions, so a simultaneous injector bank counts once.
	int charges = 0;
	int injections = 0;
	bool coil = false;
	bool injector = false;
	for (const auto& event : getCompositeEvents()) {
		if (event.timestamp >= US2NT(startUs)) {
			charges += event.coil && !coil;
			injections += event.injector && !injector;
		}
		coil = event.coil;
		injector = event.injector;
	}
	EXPECT_EQ(expectedCharges, charges);
	EXPECT_EQ(expectedInjections, injections);
}

TEST(realChryslerPhaser, hellcatCrankFiltered) {
	replayHellcatCrank(HellcatCrank::Filtered, HellcatCam::Stock, 0, 0);
}

TEST(realChryslerPhaser, hellcatCrankFilteredSteady) {
	replayHellcatCrank(HellcatCrank::FilteredSteady, HellcatCam::Stock, 29, 30);
}

TEST(realChryslerPhaser, hellcatCrankWithCam) {
	replayHellcatCrank(HellcatCrank::Unfiltered, HellcatCam::Stock, 29, 30);
}

TEST(realChryslerPhaser, hellcatCrankWithoutCam) {
	replayHellcatCrank(HellcatCrank::Unfiltered, HellcatCam::Disabled, 29, 30);
}

TEST(realChryslerPhaser, hellcatCrankTwoGapOverride) {
	replayHellcatCrank(HellcatCrank::Unfiltered, HellcatCam::TwoGapOverride, 29, 30);
}

TEST(realChryslerPhaser, hellcatCrankPhaseCorrections) {
	// Known issue: the same crank trace yields 29 charges and 30 bank pulses
	// with stable phase. Wasted spark and simultaneous fuel repeat every revolution.
	replayHellcatCrank(HellcatCrank::Unfiltered, HellcatCam::TwoGapOverride, 11, 23, true);
}
