/*
 * test_cam_vvt_input.cpp
 *
 *  Created on: Jan 13, 2019
 * @author Andrey Belomutskiy, (c) 2012-2020
 */

#include "pch.h"
#include "warning_assertions.h"

#include "engine_sniffer.h"
extern WaveChart waveChart;

TEST(trigger, testNoStartUpWarningsNoSynchronizationTrigger) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	// one tooth does not need synchronization it just counts tooth
	eth.setTriggerType(trigger_type_e::TT_HALF_MOON);
	ASSERT_EQ( 0,  round(Sensor::getOrZero(SensorType::Rpm))) << "testNoStartUpWarnings RPM";

	eth.fireTriggerEvents2(/*count*/10, /*duration*/50);
	ASSERT_EQ(1200,  round(Sensor::getOrZero(SensorType::Rpm))) << "testNoStartUpWarnings RPM";
	ASSERT_EQ( 0u,  getRecentWarnings()->getCount()) << "warningCounter#testNoStartUpWarningsNoSynchronizationTrigger";
}

TEST(trigger, testNoStartUpWarnings) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	// for this test we need a trigger with isSynchronizationNeeded=true
	engineConfiguration->trigger.customTotalToothCount = 3;
	engineConfiguration->trigger.customSkippedToothCount = 1;
	eth.setTriggerType(trigger_type_e::TT_TOOTHED_WHEEL);
	ASSERT_EQ( 0,  round(Sensor::getOrZero(SensorType::Rpm))) << "testNoStartUpWarnings RPM";

	// This test moves time without running scheduled events. Left queued, injection events would
	// use up the scheduling pool, which is reported as a warning [tag:scheduling_pool_exhaustion]
	engineConfiguration->isInjectionEnabled = false;

	for (int i = 0;i < 10;i++) {
		eth.fireRise(50);
		eth.fireFall(50);
		eth.fireRise(50);
		eth.fireFall(150);
	}

	ASSERT_EQ(400,  round(Sensor::getOrZero(SensorType::Rpm))) << "testNoStartUpWarnings RPM";
	ASSERT_EQ( 0u,  getRecentWarnings()->getCount()) << "warningCounter#testNoStartUpWarnings";
	// now let's post something unneeded
	eth.fireRise(50);
	eth.fireFall(50);
	eth.fireRise(50); // this is noise
	eth.fireFall(50); // this is noise
	eth.fireRise(50);
	eth.fireFall(150);
	for (int i = 0;i < 1;i++) {
		eth.fireRise(50);
		eth.fireFall(50);
		eth.fireRise(50);
		eth.fireFall(150);
	}
	EXPECT_EQ(1u, engine->triggerCentral.triggerState.totalTriggerErrorCounter);
	expectRecentWarnings({});
}

TEST(trigger, primaryToothWarningRequiresRunning) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->cranking.rpm = 400;
	engineConfiguration->isFasterEngineSpinUpEnabled = true;
	auto& rpm = engine->rpmCalculator;
	auto& decoder = engine->triggerCentral.triggerState;

	decoder.onNotEnoughTeeth(1, 2);
	rpm.setSpinningUp(getTimeNowNt());
	rpm.assignRpmValue(2000);
	ASSERT_TRUE(rpm.isSpinningUp());
	decoder.onTooManyTeeth(3, 2);
	rpm.setRpmValue(230);
	ASSERT_TRUE(rpm.isCranking());
	decoder.onNotEnoughTeeth(1, 2);
	decoder.onTooManyTeeth(3, 2);
	expectRecentWarnings({});

	// A drop below cranking RPM after firing keeps RUNNING latched.
	rpm.setRpmValue(799);
	rpm.setRpmValue(316);
	ASSERT_TRUE(rpm.isRunning());
	decoder.onTooManyTeeth(3, 2);
	expectRecentWarnings({});
	decoder.onNotEnoughTeeth(1, 2);
	expectRecentWarnings({ObdCode::CUSTOM_PRIMARY_NOT_ENOUGH_TEETH});
}

static void checkPrimaryToothWarningWindow(bool twoStroke, int cycles) {
	EngineTestHelper eth(engine_type_e::TEST_CRANK_ENGINE);
	if (twoStroke) {
		engineConfiguration->twoStroke = true;
		eth.setTriggerType(trigger_type_e::TT_HALF_MOON);
	}
	engineConfiguration->cranking.rpm = 400;
	auto& rpm = engine->rpmCalculator;
	auto& decoder = engine->triggerCentral.triggerState;
	rpm.setRpmValue(799);

	decoder.onNotEnoughTeeth(1, 2);
	expectRecentWarnings({});
	for (int i = 0; i < cycles; i++) {
		rpm.onNewEngineCycle();
	}

	// Exactly six revolutions still qualifies, even for the other code.
	decoder.onTooManyTeeth(3, 2);
	expectRecentWarnings({ObdCode::CUSTOM_PRIMARY_TOO_MANY_TEETH});
	for (int i = 0; i <= cycles; i++) {
		rpm.onNewEngineCycle();
	}

	decoder.onNotEnoughTeeth(1, 2);
	expectRecentWarnings({ObdCode::CUSTOM_PRIMARY_TOO_MANY_TEETH});
	decoder.onNotEnoughTeeth(1, 2);
	expectRecentWarnings({ObdCode::CUSTOM_PRIMARY_TOO_MANY_TEETH, ObdCode::CUSTOM_PRIMARY_NOT_ENOUGH_TEETH});
}

TEST(trigger, primaryToothWarningFourStroke) {
	checkPrimaryToothWarningWindow(false, 3);
}

TEST(trigger, primaryToothWarningTwoStroke) {
	checkPrimaryToothWarningWindow(true, 6);
}

TEST(trigger, primaryToothWarningStopAndSpeedThreshold) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->cranking.rpm = 400;
	auto& rpm = engine->rpmCalculator;
	auto& decoder = engine->triggerCentral.triggerState;

	rpm.setRpmValue(799);
	decoder.onTooManyTeeth(3, 2);
	rpm.setStopSpinning();
	rpm.setRpmValue(799);
	decoder.onTooManyTeeth(3, 2);
	rpm.setRpmValue(0);
	rpm.setRpmValue(799);
	decoder.onTooManyTeeth(3, 2);
	expectRecentWarnings({});

	// No pending error at the threshold. The first fault must report.
	rpm.setStopSpinning();
	rpm.setRpmValue(800);
	decoder.onNotEnoughTeeth(1, 2);
	expectRecentWarnings({ObdCode::CUSTOM_PRIMARY_NOT_ENOUGH_TEETH});
}

TEST(trigger, camToothWarningsAreIndependent) {
	EngineTestHelper eth(engine_type_e::BMW_N52);
	engineConfiguration->cranking.rpm = 550;
	engine->rpmCalculator.setRpmValue(877);
	auto& tc = engine->triggerCentral;
	tc.triggerState.onTooManyTeeth(3, 2);
	tc.vvtState[0][0].onTooManyTeeth(3, 2);
	tc.vvtState[0][1].onNotEnoughTeeth(1, 2);
	expectRecentWarnings({});

	engine->rpmCalculator.onNewEngineCycle();
	tc.vvtState[0][0].onNotEnoughTeeth(1, 2);
	expectRecentWarnings({ObdCode::CUSTOM_CAM_NOT_ENOUGH_TEETH});
	tc.vvtState[0][1].onTooManyTeeth(3, 2);
	expectRecentWarnings({ObdCode::CUSTOM_CAM_NOT_ENOUGH_TEETH, ObdCode::CUSTOM_CAM_TOO_MANY_TEETH});
}

TEST(trigger, camToothWarningStopAndSpeedThreshold) {
	EngineTestHelper eth(engine_type_e::BMW_N52);
	engineConfiguration->cranking.rpm = 550;
	auto& rpm = engine->rpmCalculator;
	auto& cam = engine->triggerCentral.vvtState[0][0];
	rpm.setRpmValue(250);
	cam.onTooManyTeeth(3, 2);
	rpm.setRpmValue(877);
	cam.onTooManyTeeth(3, 2);
	rpm.setRpmValue(0);
	rpm.setRpmValue(877);
	cam.onTooManyTeeth(3, 2);
	expectRecentWarnings({});

	rpm.setRpmValue(1100);
	engine->triggerCentral.vvtState[0][1].onNotEnoughTeeth(1, 2);
	expectRecentWarnings({ObdCode::CUSTOM_CAM_NOT_ENOUGH_TEETH});
}

static void checkNoisyInput(bool requestStop) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	ASSERT_EQ(0, Sensor::getOrZero(SensorType::Rpm));
	if (requestStop) {
		engineConfiguration->engineShutDownPeriod = 5;
		doScheduleStopEngine(StopRequestedReason::Lua);
	}

	eth.firePrimaryTriggerRise();
	eth.firePrimaryTriggerFall();
	eth.firePrimaryTriggerRise();
	eth.firePrimaryTriggerFall();

	// Establish RUNNING after the first edge resets RPM. Stay below the
	// 1000 RPM doubled-edge filter so these zero-time edges reach the decoder.
	engineConfiguration->cranking.rpm = 400;
	engine->rpmCalculator.setRpmValue(850);
	eth.firePrimaryTriggerRise();
	eth.firePrimaryTriggerFall();
	eth.firePrimaryTriggerRise();
	eth.firePrimaryTriggerFall();

	EXPECT_EQ(requestStop ? 0u : 1u, getRecentWarnings()->getCount());
	EXPECT_EQ(!requestStop, hasRecentWarningCode(ObdCode::CUSTOM_PRIMARY_NOT_ENOUGH_TEETH));
	EXPECT_EQ(1u, engine->triggerCentral.triggerState.totalTriggerErrorCounter);
}

TEST(trigger, testNoisyInput) {
	checkNoisyInput(false);
}

TEST(trigger, NoisyInputDuringRequestedStop) {
	checkNoisyInput(true);
}

TEST(trigger, testCamInput) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->globalTriggerAngleOffset = -37;
	engineConfiguration->crankingTimingAngle = 3;
	engineConfiguration->triggerInputPins[1] = Gpio::Unassigned;

	// changing to 'ONE TOOTH' trigger on CRANK with CAM/VVT
	setCrankOperationMode();
	engineConfiguration->vvtMode[0] = VVT_SINGLE_TOOTH;
	engineConfiguration->vvtOffsets[0] = 360;
	eth.setTriggerType(trigger_type_e::TT_HALF_MOON);
	engineConfiguration->camInputs[0] = Gpio::A10; // we just need to indicate that we have CAM

	ASSERT_EQ( 0,  round(Sensor::getOrZero(SensorType::Rpm))) << "testCamInput RPM";

	for (int i = 0; i < 5;i++) {
		eth.fireRise(25);
		eth.fireFall(25);
	}

	ASSERT_EQ(1200,  round(Sensor::getOrZero(SensorType::Rpm)));
	ASSERT_EQ(0u,  getRecentWarnings()->getCount()) << "warningCounter#testCamInput";

	for (int i = 0; i < 600;i++) {
		eth.fireRise(25);
		eth.fireFall(25);
	}

	// asserting that lack of camshaft signal would be detecting
	ASSERT_EQ(1u,  getRecentWarnings()->getCount()) << "warningCounter#testCamInput #2";
	ASSERT_EQ(ObdCode::OBD_Camshaft_Position_Sensor_Circuit_Range_Performance, getRecentWarnings()->get(0).Code) << "@0";
	getRecentWarnings()->clear();

	for (int i = 0; i < 600;i++) {
		eth.moveTimeForwardUs(MS2US(10));

		// cam comes every other crank rev
		if (i % 2 == 0) {
			hwHandleVvtCamSignal(TriggerValue::RISE, getTimeNowNt(), 0);
		}

		eth.moveTimeForwardUs(MS2US(15));

		eth.firePrimaryTriggerRise();
		EXPECT_EQ(1200,  round(Sensor::getOrZero(SensorType::Rpm)));

		eth.moveTimeForwardUs(MS2US(25));
		eth.firePrimaryTriggerFall();
	}

	// asserting that error code has cleared
	ASSERT_EQ(0u, getRecentWarnings()->getCount()) << "warningCounter#testCamInput #3";
	EXPECT_NEAR_M3(71, engine->triggerCentral.getVVTPosition(0, 0));
}

TEST(trigger, testNB2CamInput) {
	EngineTestHelper eth(engine_type_e::MAZDA_MIATA_NB2);

	engineConfiguration->isFasterEngineSpinUpEnabled = false;

	ASSERT_EQ( 0,  round(Sensor::getOrZero(SensorType::Rpm)));
	for (int i = 0; i < 6;i++) {
		eth.fireRise(25 * 70 / 180);
		eth.fireRise(25 * 110 / 180);
		ASSERT_EQ( 0,  round(Sensor::getOrZero(SensorType::Rpm)));
	}
	eth.fireRise(25 * 70 / 180);
	eth.fireRise(25 * 110 / 180);
	// first time we have RPM
	ASSERT_EQ(1250,  round(Sensor::getOrZero(SensorType::Rpm)));

	int totalRevolutionCountBeforeVvtSync = 5;
	// need to be out of VVT sync to see VVT sync in action
	eth.fireRise(25 * 70 / 180);
	eth.fireRise(25 * 110 / 180);
	ASSERT_EQ(totalRevolutionCountBeforeVvtSync, engine->triggerCentral.triggerState.getSynchronizationCounter());
	ASSERT_TRUE((totalRevolutionCountBeforeVvtSync % SYMMETRICAL_CRANK_SENSOR_DIVIDER) != 0);

	eth.moveTimeForwardUs(MS2US(3)); // shifting VVT phase a few angles

	hwHandleVvtCamSignal(true, getTimeNowNt(), 0);

	// first gap - long

	eth.moveTimeForwardUs(MS2US(130));
	hwHandleVvtCamSignal(false, getTimeNowNt(), 0);
	eth.moveTimeForwardUs(MS2US( 30));
	hwHandleVvtCamSignal(true, getTimeNowNt(), 0);

	// second gap - short

	eth.moveTimeForwardUs(MS2US(10));
	hwHandleVvtCamSignal(false, getTimeNowNt(), 0);
	eth.moveTimeForwardUs(MS2US(10));
	hwHandleVvtCamSignal(true, getTimeNowNt(), 0);

	ASSERT_FLOAT_EQ(0, engine->triggerCentral.getVVTPosition(0, 0));
	ASSERT_EQ(totalRevolutionCountBeforeVvtSync, engine->triggerCentral.triggerState.getSynchronizationCounter());

	// Third gap - long

	eth.moveTimeForwardUs(MS2US(130));
	hwHandleVvtCamSignal(false, getTimeNowNt(), 0);
	eth.moveTimeForwardUs(MS2US( 30));
	hwHandleVvtCamSignal(true, getTimeNowNt(), 0);

	EXPECT_NEAR(290.5f, engine->triggerCentral.getVVTPosition(0, 0), EPS2D);
	// actually position based on VVT!
	ASSERT_EQ(totalRevolutionCountBeforeVvtSync + 3, engine->triggerCentral.triggerState.getSynchronizationCounter());

	EXPECT_EQ(40, waveChart.getSize());
}

static void checkToothTimingAfterStop(bool requestStop, float toothIntervalMs, ObdCode code) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->isIgnitionEnabled = false;
	engineConfiguration->isInjectionEnabled = false;
	engineConfiguration->engineShutDownPeriod = 5;
	engineConfiguration->trigger.customTotalToothCount = 12;
	engineConfiguration->trigger.customSkippedToothCount = 0;
	setCrankOperationMode();
	eth.setTriggerType(trigger_type_e::TT_TOOTHED_WHEEL);
	for (int i = 0; i < 60; i++) {
		eth.fireRise(2);
	}
	ASSERT_GT(Sensor::getOrZero(SensorType::Rpm), 1000);
	ASSERT_EQ(0, eth.getWarningCounter());
	if (requestStop) {
		doScheduleStopEngine(StopRequestedReason::Lua);
	}
	eth.fireRise(toothIntervalMs);
	// The same tooth timing still gets decoded during an explicit stop window.
	const bool doubledEdge = code == ObdCode::CUSTOM_PRIMARY_DOUBLED_EDGE;
	EXPECT_EQ(doubledEdge || !requestStop, hasRecentWarningCode(code));
	EXPECT_NEAR(30 - 15 * toothIntervalMs, engine->triggerCentral.triggerToothAngleError, 0.1);
	EXPECT_EQ(doubledEdge ? 1 : 0, engine->triggerCentral.triggerIgnoredToothCount);
}

TEST(trigger, EarlyToothWithoutStopRequest) {
	checkToothTimingAfterStop(false, 1, ObdCode::CUSTOM_PRIMARY_BAD_TOOTH_TIMING_EARLY);
}

TEST(trigger, EarlyToothDuringRequestedStop) {
	checkToothTimingAfterStop(true, 1, ObdCode::CUSTOM_PRIMARY_BAD_TOOTH_TIMING_EARLY);
}

TEST(trigger, LateToothWithoutStopRequest) {
	checkToothTimingAfterStop(false, 4, ObdCode::CUSTOM_PRIMARY_BAD_TOOTH_TIMING_LATE);
}

TEST(trigger, LateToothDuringRequestedStop) {
	checkToothTimingAfterStop(true, 4, ObdCode::CUSTOM_PRIMARY_BAD_TOOTH_TIMING_LATE);
}

TEST(trigger, DoubledToothDuringRequestedStop) {
	checkToothTimingAfterStop(true, 0.001f, ObdCode::CUSTOM_PRIMARY_DOUBLED_EDGE);
}

TEST(trigger, DoubledToothWithoutStopRequest) {
	checkToothTimingAfterStop(false, 0.001f, ObdCode::CUSTOM_PRIMARY_DOUBLED_EDGE);
}

// The cam decoder is fed every cam edge, also while the crank is not synchronized (cranking, or
// resynchronizing after a crank trigger error). Dropping those edges left a hole in its pattern,
// so it had to find its own sync again afterwards, or found a false one.
TEST(trigger, camDecoderFedWhileCrankNotSynchronized) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->vvtMode[0] = VVT_BOSCH_QUICK_START;
	eth.setTriggerType(trigger_type_e::TT_TOOTHED_WHEEL_60_2);

	auto& tc = engine->triggerCentral;
	ASSERT_FALSE(tc.triggerState.getShaftSynchronized());
	auto& camDecoder = tc.vvtState[0][0];
	const auto camCounterBefore = tc.vvtCamCounter;

	for (int i = 0; i < 12; i++) {
		eth.moveTimeForwardUs(MS2US(10));
		handleVvtCamSignal(i % 2 == 0 ? TriggerValue::RISE : TriggerValue::FALL, getTimeNowNt(), 0);
	}

	EXPECT_EQ(6u, tc.vvtEventRiseCounter[0]);
	EXPECT_EQ(6u, tc.vvtEventFallCounter[0]);
	// the cam decoder has seen the edges: it uses the rising ones, 20 ms apart
	EXPECT_EQ(20000u, camDecoder.vvtToothDurations0);
	// nothing which compares the cam against crank position has run
	EXPECT_EQ(camCounterBefore, tc.vvtCamCounter);
	EXPECT_FALSE(tc.triggerState.hasSynchronizedPhase() && tc.triggerState.getShaftSynchronized());
}

TEST(trigger, auxiliaryCamStores32EdgesThenReconfigures) {
	EngineTestHelper eth(engine_type_e::TEST_CRANK_ENGINE);
	auto& cam = engine->triggerCentral.vvtShape[0];
	trigger_config_s wheel{};
	wheel.type = trigger_type_e::TT_TOOTHED_WHEEL;
	wheel.customTotalToothCount = 16;
	cam.initializeTriggerWaveform(FOUR_STROKE_CAM_SENSOR, wheel, /*isCrankWheel*/ false);

	ASSERT_FALSE(cam.shapeDefinitionError);
	ASSERT_EQ(32u, cam.getSize());
	EXPECT_FLOAT_EQ(697.5f, cam.getSwitchAngle(30));
	EXPECT_EQ(TriggerValue::RISE, cam.wave.getChannelState(0, 30));
	EXPECT_FLOAT_EQ(720, cam.getSwitchAngle(31));
	EXPECT_EQ(TriggerValue::FALL, cam.wave.getChannelState(0, 31));

	engineConfiguration->vvtMode[0] = VVT_SINGLE_TOOTH;
	engine->updateTriggerConfiguration();
	ASSERT_FALSE(cam.shapeDefinitionError);
	ASSERT_EQ(2u, cam.getSize());
	EXPECT_FLOAT_EQ(360, cam.getSwitchAngle(0));
	EXPECT_FLOAT_EQ(720, cam.getSwitchAngle(1));
}

TEST(trigger, auxiliaryCamCapacityAndRecovery) {
	EngineTestHelper eth(engine_type_e::TEST_CRANK_ENGINE);
	auto& cam = engine->triggerCentral.vvtShape[0];
	cam.initialize(FOUR_STROKE_CAM_SENSOR, SyncEdge::RiseOnly);
	constexpr size_t limit = VVT_TRIGGER_PHASE_MAX_COUNT;
	for (size_t i = 0; i < limit; i++) {
		cam.addEvent(float(i + 1) / (limit + 1), i % 2 ? TriggerValue::FALL : TriggerValue::RISE);
	}
	ASSERT_FALSE(cam.shapeDefinitionError);
	ASSERT_EQ(limit, cam.getSize());
	const auto lastAngle = cam.getSwitchAngle(limit - 1);
	const auto warnings = eth.getWarningCounter();

	cam.addEvent(1, TriggerValue::RISE, TriggerWheel::T_SECONDARY);
	EXPECT_TRUE(cam.shapeDefinitionError);
	EXPECT_EQ(warnings + 1, eth.getWarningCounter());
	EXPECT_EQ(limit, cam.getSize());
	EXPECT_EQ(lastAngle, cam.getSwitchAngle(limit - 1));
	EXPECT_EQ(0u, cam.expectedEventCount[1]);
	EXPECT_FALSE(cam.needSecondTriggerInput);

	// Finalizing an oversized custom cam disables it for decoding and stimulation.
	trigger_config_s oversized{};
	oversized.type = trigger_type_e::TT_TOOTHED_WHEEL;
	oversized.customTotalToothCount = limit / 2 + 1;
	cam.initializeTriggerWaveform(FOUR_STROKE_CAM_SENSOR, oversized, false);
	EXPECT_TRUE(cam.shapeDefinitionError);
	EXPECT_EQ(0u, cam.getSize());

	engineConfiguration->vvtMode[0] = VVT_SINGLE_TOOTH;
	engine->updateTriggerConfiguration();
	EXPECT_FALSE(cam.shapeDefinitionError);
	ASSERT_EQ(2u, cam.getSize());
	EXPECT_FLOAT_EQ(720, cam.getSwitchAngle(1));
}

TEST(trigger, auxiliaryCamWaveformEdgeCounts) {
	EngineTestHelper eth(engine_type_e::TEST_CRANK_ENGINE);
	constexpr struct {
		vvt_mode_e mode;
		size_t edges;
	} cases[] = {
		{VVT_SINGLE_TOOTH, 2}, {VVT_TOYOTA_3_TOOTH, 6}, {VVT_MIATA_NB, 6},
		{VVT_MITSUBISHI_4G69, 12}, {VVT_BOSCH_QUICK_START, 8}, {VVT_TOYOTA_4_1, 6},
		{VVT_FORD_ST170, 10}, {VVT_BARRA_3_PLUS_1, 8}, {VVT_NISSAN_VQ, 12},
		{VVT_HONDA_K_INTAKE, 2}, {VVT_NISSAN_MR, 20}, {VVT_MITSUBISHI_3A92, 8},
		{VVT_MAP_V_TWIN, 2}, {VVT_CHRYSLER_PHASER_V8, 30}, {VVT_MAZDA_SKYACTIV, 12},
		{VVT_HONDA_K_EXHAUST, 10}, {VVT_BMW_VANOS_RELUCTOR, 6}, {VVT_MITSUBISHI_4G63, 4},
		{VVT_FORD_COYOTE, 14}, {VVT_MITSUBISHI_6G72, 8}, {VVT_HONDA_CBR_600, 6},
		{VVT_MAZDA_L, 12}, {VVT_DEV, 14}, {VVT_HR12DDR_IN, 8}, {VVT_TOYOTA_3TOOTH_UZ, 6},
		{VVT_SUBARU_7TOOTH, 14}, {VVT_MITSUBISHI_6G75, 14}, {VVT_NISSAN_VK56DE, 20},
		{VVT_CHRYSLER_PHASER_v6, 24},
	};

	for (const auto& test : cases) {
		SCOPED_TRACE(static_cast<int>(test.mode));
		engineConfiguration->vvtMode[0] = test.mode;
		engine->updateTriggerConfiguration();
		const auto& cam = engine->triggerCentral.vvtShape[0];
		ASSERT_FALSE(cam.shapeDefinitionError);
		EXPECT_EQ(test.edges, cam.getSize());
	}
}

#if CAMS_PER_BANK >= 2
TEST(trigger, auxiliaryCamWaveformsSwapWithoutChangingPrimary) {
	EngineTestHelper eth(engine_type_e::TEST_CRANK_ENGINE);
	eth.setTriggerType(trigger_type_e::TT_TOOTHED_WHEEL_60_2);
	const auto& tc = engine->triggerCentral;

	// Grow one cam while shrinking the other. Read all three waveforms after both
	// cams have been built to catch shared backing storage.
	for (int largeCam = 0; largeCam < 2; largeCam++) {
		SCOPED_TRACE(largeCam);
		engineConfiguration->vvtMode[largeCam] = VVT_CHRYSLER_PHASER_V8;
		engineConfiguration->vvtMode[1 - largeCam] = VVT_SINGLE_TOOTH;
		engine->updateTriggerConfiguration();

		const auto& large = tc.vvtShape[largeCam];
		ASSERT_EQ(30u, large.getSize());
		EXPECT_NEAR(60, large.getSwitchAngle(0), 0.001f);
		EXPECT_NEAR(710, large.getSwitchAngle(28), 0.001f);
		EXPECT_FLOAT_EQ(720, large.getSwitchAngle(29));
		EXPECT_EQ(TriggerValue::RISE, large.wave.getChannelState(0, 28));
		EXPECT_EQ(TriggerValue::FALL, large.wave.getChannelState(0, 29));

		const auto& small = tc.vvtShape[1 - largeCam];
		ASSERT_EQ(2u, small.getSize());
		EXPECT_FLOAT_EQ(360, small.getSwitchAngle(0));
		EXPECT_FLOAT_EQ(720, small.getSwitchAngle(1));

		ASSERT_EQ(116u, tc.triggerShape.getSize());
		EXPECT_NEAR(3, tc.triggerShape.getSwitchAngle(0), 0.001f);
		EXPECT_NEAR(345, tc.triggerShape.getSwitchAngle(114), 0.001f);
		EXPECT_FLOAT_EQ(360, tc.triggerShape.getSwitchAngle(115));
	}
}
#endif
