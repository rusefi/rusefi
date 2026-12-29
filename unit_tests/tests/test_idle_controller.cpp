/*
 * @file test_idle_controller.cpp
 *
 * @date Oct 17, 2013
 * @author Andrey Belomutskiy, (c) 2012-2020
 */

#include "pch.h"

#include "efi_pid.h"
#include "idle_thread.h"
#include "electronic_throttle.h"
#include "fan_control.h"

using ::testing::StrictMock;
using ::testing::_;

using ICP = IIdleController::Phase;
using TgtInfo = IIdleController::TargetInfo;

TEST(idle_v2, timingPid) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	IdleController dut;

	engineConfiguration->useIdleTimingPidControl = true;

	engineConfiguration->idleTimingPid.pFactor = 0.1f;
	engineConfiguration->idleTimingPid.minValue = -10;
	engineConfiguration->idleTimingPid.maxValue = 10;
	engineConfiguration->idleTimingSoftEntryTime = 0.0f;
	dut.init();

	// Check that out of idle mode it doesn't do anything
	EXPECT_EQ(0, dut.getIdleTimingAdjustment(1050, 1000, ICP::Cranking));
	EXPECT_EQ(0, dut.getIdleTimingAdjustment(1050, 1000, ICP::Coasting));
	EXPECT_EQ(0, dut.getIdleTimingAdjustment(1050, 1000, ICP::Running));

	// Check that it works in idle mode
	EXPECT_FLOAT_EQ(-5, dut.getIdleTimingAdjustment(1050, 1000, ICP::Idling));

	// ...but not when disabled
	engineConfiguration->useIdleTimingPidControl = false;
	EXPECT_EQ(0, dut.getIdleTimingAdjustment(1050, 1000, ICP::Idling));

	engineConfiguration->useIdleTimingPidControl = true;

	EXPECT_FLOAT_EQ(5,    dut.getIdleTimingAdjustment(950,  1000, ICP::Idling));
	EXPECT_FLOAT_EQ(2.5,  dut.getIdleTimingAdjustment(975,  1000, ICP::Idling));
	EXPECT_FLOAT_EQ(0,    dut.getIdleTimingAdjustment(1000, 1000, ICP::Idling));
	EXPECT_FLOAT_EQ(-2.5, dut.getIdleTimingAdjustment(1025, 1000, ICP::Idling));
	EXPECT_FLOAT_EQ(-5,   dut.getIdleTimingAdjustment(1050, 1000, ICP::Idling));
}

TEST(idle_v2, testTargetRpm) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	IdleController dut;

	for (size_t i = 0; i < efi::size(config->cltIdleRpmBins); i++) {
		config->cltIdleRpmBins[i] = i * 10;
		config->cltIdleRpm[i] = i * 100;
	}

	engineConfiguration->idlePidRpmUpperLimit = 50;
	EXPECT_EQ((TgtInfo{100, 150, 175}), dut.getTargetRpm(10));
 	EXPECT_EQ((TgtInfo{500, 550, 575}), dut.getTargetRpm(50));

 	engineConfiguration->idlePidRpmUpperLimit = 73;
	EXPECT_EQ((TgtInfo{100, 173, 209.5}), dut.getTargetRpm(10));
 	EXPECT_EQ((TgtInfo{500, 573, 609.5}), dut.getTargetRpm(50));
}

TEST(idle_v2, testDeterminePhase) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	IdleController dut;

	// TPS threshold 5% for easy test
	engineConfiguration->idlePidDeactivationTpsThreshold = 5;

	// Max VSS for idle is 10kph
	engineConfiguration->maxIdleVss = 10;

  TgtInfo targetInfo;
 	// Phase determination should ignore this!
 	targetInfo.ClosedLoopTarget = 9999;

 	// Idling threshold is 1000 + 100 rpm
 	targetInfo.IdleEntryRpm = 1000 + 100;
  targetInfo.IdleExitRpm = 1000 + 100;

	// First test stopped engine
	engine->rpmCalculator.setRpmValue(0);
	EXPECT_EQ(ICP::Cranking, dut.determinePhase(0, targetInfo, unexpected, 0, 10));

	// Now engine is running!
	// Controller doesn't need this other than for isCranking()
	engine->rpmCalculator.setRpmValue(1000);

	// Test invalid TPS, but inside the idle window
	EXPECT_EQ(ICP::Running, dut.determinePhase(1000, targetInfo, unexpected, 0, 10));

	// Valid TPS should now be inside the zone
	EXPECT_EQ(ICP::Idling, dut.determinePhase(1000, targetInfo, 0, 0, 10));

	// Inside the zone, but vehicle speed too fast
	EXPECT_EQ(ICP::Running, dut.determinePhase(1000, targetInfo, 0, 25, 10));

	// Check that shortly after cranking, the cranking taper inhibits closed loop idle
	EXPECT_EQ(ICP::CrankToIdleTaper, dut.determinePhase(1000, targetInfo, 0, 0, 0.5f));

	// Above TPS threshold should be outside the zone
	EXPECT_EQ(ICP::Running, dut.determinePhase(1000, targetInfo, 10, 0, 10));

	// Above target, below (target + upperLimit) should be in idle zone
	EXPECT_EQ(ICP::Idling, dut.determinePhase(1099, targetInfo, 0, 0, 10));

	// above upper limit and on throttle should be out of idle zone
	EXPECT_EQ(ICP::Running, dut.determinePhase(1101, targetInfo, 10, 0, 10));

	// Below TPS but above RPM should be outside the zone
	EXPECT_EQ(ICP::Coasting, dut.determinePhase(1101, targetInfo, 0, 0, 10));
	EXPECT_EQ(ICP::Coasting, dut.determinePhase(5000, targetInfo, 0, 0, 10));
}

// [tag:idle_clutch_disengaged] Lua clutch-down permits high-RPM idle correction;
// releasing it restores the RPM hysteresis in IdleController::determinePhase().
TEST(idle_v2, clutchDisengagedAllowsHighRpmIdleCorrection) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	IdleController dut;

	engineConfiguration->clutchDownPin = Gpio::Unassigned;
	engine->engineState.lua.clutchDownState = true;

	setArrayValues(config->cltIdleRpm, 1060);
	engineConfiguration->idlePidRpmUpperLimit = 350;
	engineConfiguration->idlePidDeactivationTpsThreshold = 2;
	engineConfiguration->maxIdleVss = 10;
	engineConfiguration->idleReturnTargetRamp = false;
	engineConfiguration->idlePidRpmDeadZone = 50;

	// Proportional-only gains isolate phase gating from integrator history.
	engineConfiguration->idleRpmPid.pFactor = 0.005f;
	engineConfiguration->idleRpmPid.iFactor = 0;
	engineConfiguration->idleRpmPid.dFactor = 0;
	engineConfiguration->idleRpmPid.minValue = -20;
	engineConfiguration->idleRpmPid.maxValue = 100;
	engineConfiguration->useIdleTimingPidControl = true;
	engineConfiguration->idleTimingSoftEntryTime = 0;
	engineConfiguration->idleTimingPid.pFactor = 0.005f;
	engineConfiguration->idleTimingPid.iFactor = 0;
	engineConfiguration->idleTimingPid.dFactor = 0;
	engineConfiguration->idleTimingPid.minValue = -6;
	engineConfiguration->idleTimingPid.maxValue = 6;
	dut.init();

	auto target = dut.getTargetRpm(80);
	EXPECT_EQ((TgtInfo{1060, 1410, 1585}), target);
	// Allow the air PID's initial entry damping to finish.
	advanceTimeUs(1'000'000);

	// Zero rider demand, stopped vehicle, clutch disengaged, and taper complete.
	for (float rpm : {2500.0f, 1700.0f, 1700.0f, 1500.0f}) {
		SCOPED_TRACE(rpm);
		engine->rpmCalculator.setRpmValue(rpm);
		auto phase = dut.determinePhase(rpm, target, /*tps*/ 0, /*vss*/ 0, /*taper*/ 1);
		ASSERT_EQ(ICP::Idling, phase);
		EXPECT_LT(dut.getClosedLoop(phase, 0, rpm, target.ClosedLoopTarget), 0);
		EXPECT_LT(dut.getIdleTimingAdjustment(rpm, target.ClosedLoopTarget, phase), 0);
		advanceTimeUs(1'000'000);
	}

	// Releasing the clutch restores coasting even inside the hysteresis band.
	engine->engineState.lua.clutchDownState = false;
	auto phase = dut.determinePhase(1500, target, 0, 0, 1);
	ASSERT_EQ(ICP::Coasting, phase);
	EXPECT_FLOAT_EQ(0, dut.getClosedLoop(phase, 0, 1500, target.ClosedLoopTarget));
	EXPECT_FLOAT_EQ(0, dut.getIdleTimingAdjustment(1500, target.ClosedLoopTarget, phase));

	// Without the clutch flag, falling below the entry threshold still permits idle.
	engine->rpmCalculator.setRpmValue(1409);
	phase = dut.determinePhase(1409, target, 0, 0, 1);
	ASSERT_EQ(ICP::Idling, phase);
	// Process pending air PID resets, then allow reset damping to finish.
	dut.getClosedLoop(phase, 0, 1409, target.ClosedLoopTarget);
	dut.getClosedLoop(phase, 0, 1409, target.ClosedLoopTarget);
	advanceTimeUs(1'000'000);
	EXPECT_LT(dut.getClosedLoop(phase, 0, 1409, target.ClosedLoopTarget), 0);
	EXPECT_LT(dut.getIdleTimingAdjustment(1409, target.ClosedLoopTarget, phase), 0);
}

TEST(idle_v2, clutchDisengagedPhaseGuards) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	IdleController dut;
	engineConfiguration->clutchDownPin = Gpio::Unassigned;
	engineConfiguration->idlePidDeactivationTpsThreshold = 2;
	engineConfiguration->maxIdleVss = 10;
	engine->engineState.lua.clutchDownState = true;
	TgtInfo target{1060, 1410, 1585};

	// Clutch-down does not override cranking, invalid rider demand, or open throttle.
	engine->rpmCalculator.setRpmValue(0);
	EXPECT_EQ(ICP::Cranking, dut.determinePhase(0, target, 0, 25, 1));
	engine->rpmCalculator.setRpmValue(2500);
	EXPECT_EQ(ICP::Running, dut.determinePhase(2500, target, unexpected, 25, 1));
	EXPECT_EQ(ICP::Running, dut.determinePhase(2500, target, 3, 25, 1));
	EXPECT_EQ(ICP::CrankToIdleTaper, dut.determinePhase(2500, target, 0, 25, 0.5f));

	// Once taper completes, the disengaged clutch allows idle at high road speed.
	EXPECT_EQ(ICP::Idling, dut.determinePhase(2500, target, 0, 25, 1));
	engine->engineState.lua.clutchDownState = false;
	EXPECT_EQ(ICP::Coasting, dut.determinePhase(2500, target, 0, 25, 1));

	// Below the RPM entry limit, clutch release still restores the vehicle-speed gate.
	engine->rpmCalculator.setRpmValue(1409);
	EXPECT_EQ(ICP::Running, dut.determinePhase(1409, target, 0, 25, 1));
	engine->engineState.lua.clutchDownState = true;
	EXPECT_EQ(ICP::Idling, dut.determinePhase(1409, target, 0, 25, 1));
	engine->engineState.lua.clutchDownState = false;
	EXPECT_EQ(ICP::Idling, dut.determinePhase(1409, target, 0, 0, 1));
}

static void setupNeutralVssTest() {
	engineConfiguration->clutchDownPin = Gpio::Unassigned;
	engineConfiguration->idlePidDeactivationTpsThreshold = 2;
	engineConfiguration->maxIdleVss = 10;
	engineConfiguration->totalGearsCount = 6;
	engine->rpmCalculator.setRpmValue(1000);
}

TEST(idle_v2, neutralVssLimitOffByDefault) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	IdleController dut;
	setupNeutralVssTest();
	TgtInfo target{1000, 1100, 1200};
	EXPECT_FALSE(engineConfiguration->idleNeutralIgnoresVssLimit);

	// neutral makes no difference
	Sensor::setMockValue(SensorType::DetectedGear, 0);
	dut.setParkNeutral(true);
	EXPECT_EQ(ICP::Running, dut.determinePhase(1000, target, 0, 25, 1));
	EXPECT_EQ(ICP::Idling, dut.determinePhase(1000, target, 0, 5, 1));
}

TEST(idle_v2, neutralSignalIgnoresVssLimit) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	IdleController dut;
	setupNeutralVssTest();
	TgtInfo target{1000, 1100, 1200};
	engineConfiguration->idleNeutralIgnoresVssLimit = true;

	// in gear, or gear not known
	EXPECT_EQ(ICP::Running, dut.determinePhase(1000, target, 0, 25, 1));
	Sensor::setMockValue(SensorType::DetectedGear, 3);
	EXPECT_EQ(ICP::Running, dut.determinePhase(1000, target, 0, 25, 1));

	// follows the signal in both directions
	dut.setParkNeutral(true);
	EXPECT_EQ(ICP::Idling, dut.determinePhase(1000, target, 0, 25, 1));
	dut.setParkNeutral(false);
	EXPECT_EQ(ICP::Running, dut.determinePhase(1000, target, 0, 25, 1));
	dut.setCanParkNeutral(true);
	EXPECT_EQ(ICP::Idling, dut.determinePhase(1000, target, 0, 25, 1));

	// pedal, high RPM and the cranking taper still win
	EXPECT_EQ(ICP::Running, dut.determinePhase(1000, target, 10, 25, 1));
	EXPECT_EQ(ICP::Coasting, dut.determinePhase(1300, target, 0, 25, 1));
	EXPECT_EQ(ICP::CrankToIdleTaper, dut.determinePhase(1000, target, 0, 25, 0.5f));
}

TEST(idle_v2, detectedNeutralIgnoresVssLimit) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	IdleController dut;
	setupNeutralVssTest();
	TgtInfo target{1000, 1100, 1200};
	engineConfiguration->idleNeutralIgnoresVssLimit = true;

	Sensor::setMockValue(SensorType::DetectedGear, 0);
	EXPECT_EQ(ICP::Idling, dut.determinePhase(1000, target, 0, 25, 1));

	// idle RPM happens to match a gear while slowing down: keep idling
	Sensor::setMockValue(SensorType::DetectedGear, 4);
	EXPECT_EQ(ICP::Idling, dut.determinePhase(1000, target, 0, 25, 1));

	// pedal ends it, the gear counts again
	EXPECT_EQ(ICP::Running, dut.determinePhase(1000, target, 10, 25, 1));
	EXPECT_EQ(ICP::Running, dut.determinePhase(1000, target, 0, 25, 1));

	// so does RPM pulled up by the wheels
	Sensor::setMockValue(SensorType::DetectedGear, 0);
	EXPECT_EQ(ICP::Idling, dut.determinePhase(1000, target, 0, 25, 1));
	Sensor::setMockValue(SensorType::DetectedGear, 4);
	EXPECT_EQ(ICP::Coasting, dut.determinePhase(1300, target, 0, 25, 1));
	EXPECT_EQ(ICP::Running, dut.determinePhase(1000, target, 0, 25, 1));

	// neutral at a stop does not carry over to creeping away in gear
	Sensor::setMockValue(SensorType::DetectedGear, 0);
	EXPECT_EQ(ICP::Idling, dut.determinePhase(1000, target, 0, 0, 1));
	Sensor::setMockValue(SensorType::DetectedGear, 1);
	EXPECT_EQ(ICP::Running, dut.determinePhase(1000, target, 0, 11, 1));

	// without gear ratios the detector always reports 0, which is not a real neutral
	Sensor::setMockValue(SensorType::DetectedGear, 0);
	engineConfiguration->totalGearsCount = 0;
	EXPECT_EQ(ICP::Running, dut.determinePhase(1000, target, 0, 25, 1));
}

TEST(idle_v2, crankingOpenLoop) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	IdleController dut;


	for (size_t i = 0; i < efi::size(config->cltCrankingCorrBins); i++) {
		config->cltCrankingCorrBins[i] = i * 10;
		// 50 as base idle value
		config->cltCrankingCorr[i] = 50 * i * 0.1f;

		// different values in running so we can tell which one is used
		config->cltIdleCorrBins[i] = i * 10;
		config->cltIdleCorrTable[0][i] = i * 0.2f;
		config->cltIdleCorrTable[1][i] = i * 0.2f;
	}

	EXPECT_FLOAT_EQ(5, dut.getCrankingOpenLoop(10));
	EXPECT_FLOAT_EQ(25, dut.getCrankingOpenLoop(50));
}

TEST(idle_v2, runningOpenLoopBasic) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	IdleController dut;


	for (size_t i = 0; i < efi::size(config->cltIdleCorrBins); i++) {
		config->cltIdleCorrBins[i] = i * 10;
		config->cltIdleCorrTable[0][i] = 50 * (i * 0.1f);
		config->cltIdleCorrTable[1][i] = 50 * (i * 0.1f);
	}

	EXPECT_FLOAT_EQ(5, dut.getRunningOpenLoop(IIdleController::Phase::Cranking, 0, 10, 0));
	EXPECT_FLOAT_EQ(25, dut.getRunningOpenLoop(IIdleController::Phase::Cranking, 0, 50, 0));
}

TEST(idle_v2, runningFanAcBump) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	IdleController dut;

	engineConfiguration->acIdleExtraOffset = 9;
	engineConfiguration->fan1ExtraIdle = 7;
	engineConfiguration->fan2ExtraIdle = 3;
	engineConfiguration->fanPin = Gpio::A1;
	engineConfiguration->fan2Pin = Gpio::A2;

	setTable(config->cltIdleCorrTable, 50.0f);

	// Start with fan off
	enginePins.fanRelay.setValue(0);

	// Should be base position
	EXPECT_FLOAT_EQ(50, dut.getRunningOpenLoop(IIdleController::Phase::Cranking, 0, 10, 0));

	// Turn on AC!
	engine->module<AcController>()->acButtonState = true;
	EXPECT_FLOAT_EQ(50 + 9, dut.getRunningOpenLoop(IIdleController::Phase::Idling, 0, 10, 0));
	engine->module<AcController>()->acButtonState = false;

	// Turn the fan on!
	enginePins.fanRelay.setValue(1);
	EXPECT_FLOAT_EQ(50 + 7, dut.getRunningOpenLoop(IIdleController::Phase::Idling, 0, 10, 0));
	enginePins.fanRelay.setValue(0);

	// Turn on the other fan!
	enginePins.fanRelay2.setValue(1);
	EXPECT_FLOAT_EQ(50 + 3, dut.getRunningOpenLoop(IIdleController::Phase::Idling, 0, 10, 0));

	// Turn on everything!
	engine->module<AcController>()->acButtonState = true;
	enginePins.fanRelay.setValue(1);
	enginePins.fanRelay2.setValue(1);
	EXPECT_FLOAT_EQ(50 + 9 + 7 + 3, dut.getRunningOpenLoop(IIdleController::Phase::Idling, 0, 10, 0));
}

// Issue #10310: unassigned fan outputs must not add idle air.
TEST(idle_v2, unassignedFanOutputDoesNotAddIdleAir) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	IdleController dut;

	engineConfiguration->fanPin = Gpio::Unassigned;
	engineConfiguration->fan2Pin = Gpio::Unassigned;
	engineConfiguration->fan1ExtraIdle = 7;
	engineConfiguration->fan2ExtraIdle = 3;
	engineConfiguration->fanOnTemperature = 90;
	engineConfiguration->fanOffTemperature = 85;
	engineConfiguration->fan2OnTemperature = 110;
	engineConfiguration->fan2OffTemperature = 105;
	setTable(config->cltIdleCorrTable, 50.0f);

	// Cold: neither fan requests extra idle air.
	Sensor::setMockValue(SensorType::Clt, 75);
	engine->module<FanControl1>()->onSlowCallback();
	engine->module<FanControl2>()->onSlowCallback();
	EXPECT_FLOAT_EQ(50, dut.getRunningOpenLoop(IIdleController::Phase::Idling, 0, 10, 0));

	Sensor::setMockValue(SensorType::Clt, 95);
	engine->module<FanControl1>()->onSlowCallback();
	engine->module<FanControl2>()->onSlowCallback();
	EXPECT_TRUE(enginePins.fanRelay.getLogicValue());
	EXPECT_FALSE(enginePins.fanRelay2.getLogicValue());
	EXPECT_FLOAT_EQ(50, dut.getRunningOpenLoop(IIdleController::Phase::Idling, 0, 10, 0));

	engineConfiguration->fanOnTemperature = 110;
	engineConfiguration->fanOffTemperature = 105;
	engineConfiguration->fan2OnTemperature = 90;
	engineConfiguration->fan2OffTemperature = 85;
	engine->module<FanControl1>()->onSlowCallback();
	engine->module<FanControl2>()->onSlowCallback();
	EXPECT_FALSE(enginePins.fanRelay.getLogicValue());
	EXPECT_TRUE(enginePins.fanRelay2.getLogicValue());
	EXPECT_FLOAT_EQ(50, dut.getRunningOpenLoop(IIdleController::Phase::Idling, 0, 10, 0));
}

TEST(idle_v2, parkNeutralOffset) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	auto& dut = engine->module<IdleController>().unmock();
	setTable(config->cltIdleCorrTable, 50.0f);
	setArrayValues(config->cltCrankingCorr, 30.0f);

	// Older tunes and scripts that don't report P/N retain their idle position.
	dut.setParkNeutral(true);
	EXPECT_FLOAT_EQ(50, dut.getOpenLoop(ICP::Idling, 800, 80, 0, 1));
	engineConfiguration->idleParkNeutralOffset = -12.5f;
	dut.setParkNeutral(false);
	EXPECT_FLOAT_EQ(50, dut.getOpenLoop(ICP::Idling, 800, 80, 0, 1));

	dut.setParkNeutral(true);
	EXPECT_FLOAT_EQ(37.5f, dut.getOpenLoop(ICP::Idling, 800, 80, 0, 1));
	// The modifier leaves cranking alone and blends in during the cranking taper.
	EXPECT_FLOAT_EQ(30, dut.getOpenLoop(ICP::Cranking, 200, 80, 0, 0));
	EXPECT_FLOAT_EQ(33.75f, dut.getOpenLoop(ICP::CrankToIdleTaper, 800, 80, 0, 0.5f));

	// Calibration edits take effect even without a gear transition.
	engineConfiguration->idleParkNeutralOffset = 7.5f;
	dut.luaAdd = 2;
	EXPECT_FLOAT_EQ(59.5f, dut.getOpenLoop(ICP::Idling, 800, 80, 0, 1));
	engineConfiguration->idleParkNeutralOffset = -100;
	EXPECT_FLOAT_EQ(0, dut.getOpenLoop(ICP::Idling, 800, 80, 0, 1));
	engineConfiguration->idleParkNeutralOffset = 100;
	EXPECT_FLOAT_EQ(100, dut.getOpenLoop(ICP::Idling, 800, 80, 0, 1));

	dut.setParkNeutral(false);
	EXPECT_FLOAT_EQ(52, dut.getOpenLoop(ICP::Idling, 800, 80, 0, 1));
	dut.setParkNeutral(true);
	engine->resetLua();
	EXPECT_FLOAT_EQ(50, dut.getOpenLoop(ICP::Idling, 800, 80, 0, 1));
}

// This can be seen as a kind of some close-loop logic, please read:
// https://github.com/rusefi/rusefi/issues/6977
TEST(idle_v2, idleAdderShouldNotAffectNonIdleAreas) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	IdleController dut;

	engineConfiguration->acIdleExtraOffset = 9;

	setTable(config->cltIdleCorrTable, 50.0f);

	// Should be base position
	EXPECT_FLOAT_EQ(50, dut.getRunningOpenLoop(IIdleController::Phase::Cranking, 0, 10, 0));

	// [A/C ON && Phase::Cranking] => should be equal to base time
	engine->module<AcController>()->acButtonState = true;
	EXPECT_FLOAT_EQ(50, dut.getRunningOpenLoop(IIdleController::Phase::Cranking, 0, 10, 0));

	// [A/C ON && Phase::Running] => should be equal to base time plus a/c extra offset
	EXPECT_FLOAT_EQ(50 + 9, dut.getRunningOpenLoop(IIdleController::Phase::Idling, 0, 10, 0));
}

TEST(idle_v2, runningOpenLoopTpsTaper) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	IdleController dut;

	// Zero out base tempco table
	setTable(config->cltIdleCorrTable, 0.0f);

	// Add 50% idle position
	engineConfiguration->iacByTpsTaper = 50;
	// At 10% TPS
	engineConfiguration->idlePidDeactivationTpsThreshold = 10;

	// Check in-bounds points
	EXPECT_FLOAT_EQ(0, dut.getRunningOpenLoop(IIdleController::Phase::Cranking, 0, 0, 0));
	EXPECT_FLOAT_EQ(25, dut.getRunningOpenLoop(IIdleController::Phase::Cranking, 0, 0, 5));
	EXPECT_FLOAT_EQ(50, dut.getRunningOpenLoop(IIdleController::Phase::Cranking, 0, 0, 10));

	// Check out of bounds - shouldn't leave the interval [0, 10]
	EXPECT_FLOAT_EQ(0, dut.getRunningOpenLoop(IIdleController::Phase::Cranking, 0, 0, -5));
	EXPECT_FLOAT_EQ(50, dut.getRunningOpenLoop(IIdleController::Phase::Cranking, 0, 0, 20));
}

TEST(idle_v2, runningOpenLoopTpsTaperWithDashpot) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	IdleController dut;

	// Zero out base tempco table
	setTable(config->cltIdleCorrTable, 0.0f);

	// Add 50% idle position
	engineConfiguration->iacByTpsTaper = 50;
	// At 10% TPS
	engineConfiguration->idlePidDeactivationTpsThreshold = 10;

	// set hold and decay time
	engineConfiguration->iacByTpsHoldTime = 10;	// 10 secs
	engineConfiguration->iacByTpsDecayTime = 10;	// 10 secs

	// save the lastTimeRunningUs time - let it be the start of the hold phase
	advanceTimeUs(5'000'000);
	// full throttle = max.iac
	EXPECT_FLOAT_EQ(50, dut.getRunningOpenLoop(ICP::Running, 0, 0, 100));

	// jump to the end of the 'hold' phase of dashpot
	advanceTimeUs(10'000'000);

	// change the state to idle (release the pedal) - but still 100% max.iac!
    EXPECT_FLOAT_EQ(50, dut.getRunningOpenLoop(ICP::Idling, 0, 0, 0));
    // now we're in the middle of decay
    advanceTimeUs(5'000'000);
    // 50% decay (50% of 50 is 25)
    EXPECT_FLOAT_EQ(25, dut.getRunningOpenLoop(ICP::Idling, 0, 0, 0));
    // now the decay is finished
    advanceTimeUs(5'000'000);
    // no correction
    EXPECT_FLOAT_EQ(0, dut.getRunningOpenLoop(ICP::Idling, 0, 0, 0));
    // still react to the pedal
    EXPECT_FLOAT_EQ(50, dut.getRunningOpenLoop(ICP::Idling, 0, 0, 10));
}

struct MockOpenLoopIdler : public IdleController {
	MOCK_METHOD(float, getCrankingOpenLoop, (float clt), (const, override));
	MOCK_METHOD(float, getRunningOpenLoop, (IIdleController::Phase phase, float rpm, float clt, SensorResult tps), (override));
};

TEST(idle_v2, testOpenLoopCranking) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	StrictMock<MockOpenLoopIdler> dut;

	EXPECT_CALL(dut, getCrankingOpenLoop(30)).WillOnce(Return(44));

	// Should return the value from getCrankingOpenLoop, and ignore running numbers
	EXPECT_FLOAT_EQ(44, dut.getOpenLoop(ICP::Cranking, 0, 30, 0, 0));
}

TEST(idle_v2, openLoopRunningTaper) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	StrictMock<MockOpenLoopIdler> dut;

	EXPECT_CALL(dut, getRunningOpenLoop(ICP::CrankToIdleTaper, 0, 30, SensorResult(0))).WillRepeatedly(Return(25));
	EXPECT_CALL(dut, getRunningOpenLoop(ICP::Running, 0, 30, SensorResult(0))).WillRepeatedly(Return(25));
	EXPECT_CALL(dut, getCrankingOpenLoop(30)).WillRepeatedly(Return(75));

	// 0 cycles - no taper yet, pure cranking value
	EXPECT_FLOAT_EQ(75, dut.getOpenLoop(ICP::Running, 0, 30, 0, 0));
	EXPECT_FLOAT_EQ(75, dut.getOpenLoop(ICP::CrankToIdleTaper, 0, 30, 0, 0));

	// 1/2 taper - half way, 50% each value -> outputs 50
	EXPECT_FLOAT_EQ(50, dut.getOpenLoop(ICP::Running, 0, 30, 0, 0.5f));
	EXPECT_FLOAT_EQ(50, dut.getOpenLoop(ICP::CrankToIdleTaper, 0, 30, 0, 0.5f));

	// 1x taper - fully tapered, should be running value
	EXPECT_FLOAT_EQ(25, dut.getOpenLoop(ICP::Running, 0, 30, 0, 1.0f));
	EXPECT_FLOAT_EQ(25, dut.getOpenLoop(ICP::CrankToIdleTaper, 0, 30, 0, 1.0f));

	// 2x taper - still fully tapered, should be running value
	EXPECT_FLOAT_EQ(25, dut.getOpenLoop(ICP::Running, 0, 30, 0, 2.0f));
	EXPECT_FLOAT_EQ(25, dut.getOpenLoop(ICP::CrankToIdleTaper, 0, 30, 0, 2.0f));
}

TEST(idle_v2, getCrankingTaperFraction) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	StrictMock<MockOpenLoopIdler> dut;
	const float mockedTemperature = 50;

	setArrayValues(config->afterCrankingIACtaperDuration, 500);

	// 0 cycles - no taper yet, pure cranking value
	EXPECT_FLOAT_EQ(0, dut.getCrankingTaperFraction(mockedTemperature));

	// 250 cycles - half way, 50% each value -> outputs 50
	for (size_t i = 0; i < 250; i++) {
		engine->rpmCalculator.onNewEngineCycle();
	}
	EXPECT_FLOAT_EQ(0.5f, dut.getCrankingTaperFraction(mockedTemperature));

	// 500 cycles - fully tapered, should be running value
	for (size_t i = 0; i < 250; i++) {
		engine->rpmCalculator.onNewEngineCycle();
	}
	EXPECT_FLOAT_EQ(1, dut.getCrankingTaperFraction(mockedTemperature));

	// 1000 cycles - still fully tapered, should be running value
	for (size_t i = 0; i < 500; i++) {
		engine->rpmCalculator.onNewEngineCycle();
	}
	EXPECT_FLOAT_EQ(2, dut.getCrankingTaperFraction(mockedTemperature));
}

TEST(idle_v2, openLoopCoastingTable) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	IdleController dut;

	// enable & configure feature
	engineConfiguration->useIacTableForCoasting = true;
	for (size_t i = 0; i < CLT_CURVE_SIZE; i++) {
		config->iacCoastingRpmBins[i] = 100 * i;
		config->iacCoasting[i] = 5 * i;
	}

	EXPECT_FLOAT_EQ(40, dut.getOpenLoop(ICP::Coasting, 800, 0, 0, 2));
	EXPECT_FLOAT_EQ(75, dut.getOpenLoop(ICP::Coasting, 1500, 0, 0, 2));
}

TEST(idle_v2, closedLoopBasic) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	IdleController dut;
	dut.init();

	// Not testing PID here, so we can set very simple PID gains
	engineConfiguration->idleRpmPid.pFactor = 0.5;	// 0.5 output per 1 RPM error = 50% per 100 rpm
	engineConfiguration->idleRpmPid.iFactor = 0;
	engineConfiguration->idleRpmPid.dFactor = 0;
	engineConfiguration->idleRpmPid.iFactor = 0;
	engineConfiguration->idleRpmPid.periodMs = 0;
	engineConfiguration->idleRpmPid.minValue = -50;
	engineConfiguration->idleRpmPid.maxValue = 50;

	engineConfiguration->idlePidRpmDeadZone = 0;

	// burn one update then advance time 5 seconds to avoid difficulty from wasResetPid
	dut.getClosedLoop(ICP::Idling, 0, 900, 900);
	advanceTimeUs(5'000'000);

	// Test above target, should return negative
	EXPECT_FLOAT_EQ(-25, dut.getClosedLoop(ICP::Idling, 0, /*rpm*/ 950, /*tgt*/ 900));

	// Below target, should return positive
	EXPECT_FLOAT_EQ(25, dut.getClosedLoop(ICP::Idling, 0, /*rpm*/ 850, /*tgt*/ 900));
}

TEST(idle_v2, closedLoopDeadzone) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	IdleController dut;
	dut.init();


	// Not testing PID here, so we can set very simple PID gains
	engineConfiguration->idleRpmPid.pFactor = 0.5;	// 0.5 output per 1 RPM error = 50% per 100 rpm
	engineConfiguration->idleRpmPid.iFactor = 0;
	engineConfiguration->idleRpmPid.dFactor = 0;
	engineConfiguration->idleRpmPid.iFactor = 0;
	engineConfiguration->idleRpmPid.periodMs = 0;
	engineConfiguration->idleRpmPid.minValue = -50;
	engineConfiguration->idleRpmPid.maxValue = 50;

	engineConfiguration->idlePidRpmDeadZone = 25;

	// burn one then advance time 5 seconds to avoid difficulty from wasResetPid
	dut.getClosedLoop(ICP::Idling, 0, 900, 900);
	advanceTimeUs(5'000'000);

	// Test above target, should return negative
	EXPECT_FLOAT_EQ(-25, dut.getClosedLoop(ICP::Idling, 0, /*rpm*/ 950, /*tgt*/ 900));

	// Inside deadzone, should return same as last time
	EXPECT_FLOAT_EQ(-25, dut.getClosedLoop(ICP::Idling, 0, /*rpm*/ 900, /*tgt*/ 900));
}

// Target idle is 1000 RPM. At 940 RPM, the controller adds air to raise RPM.
// At 1020 RPM, it still requests the same extra air because RPM is now inside
// the +/-50 RPM deadzone. With only P enabled, it should instead reduce air.
// This test passes by checking the current unwanted behavior in both directions.
// When fixing it, keep the same RPM sequence and update the expected results.
TEST(idle_v2, deadzoneReturnsStaleCorrectionAndPidState) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	IdleController dut;

	engineConfiguration->idleRpmPid.pFactor = 0.01f;
	engineConfiguration->idleRpmPid.iFactor = 0;
	engineConfiguration->idleRpmPid.dFactor = 0;
	engineConfiguration->idleRpmPid.offset = 0;
	engineConfiguration->idleRpmPid.periodMs = 0;
	engineConfiguration->idleRpmPid.minValue = -50;
	engineConfiguration->idleRpmPid.maxValue = 50;
	engineConfiguration->idlePidRpmDeadZone = 50;
	engineConfiguration->useCicPidForIdle = false;
	engineConfiguration->useIacPidMultTable = false;
	engineConfiguration->pidExtraForLowRpm = 0;
	engineConfiguration->idle_antiwindupFreq = 0;
	engineConfiguration->idle_derivativeFilterLoss = 0;
	engineConfiguration->idlePidDeactivationTpsThreshold = 2;
	dut.init();

	// Let the post-reset output damping finish before checking the cached value.
	dut.getClosedLoop(ICP::Idling, 0, /*rpm*/ 940, /*target*/ 1000);
	advanceTimeUs(1'000'000);
	EXPECT_FLOAT_EQ(0.6f, dut.getClosedLoop(ICP::Idling, 0, /*rpm*/ 940, /*target*/ 1000));
	EXPECT_FALSE(dut.isInDeadZone);

	// Error reverses from +60 to -20 RPM. With I=D=0, live P would be -0.2,
	// but current behavior retains +0.6 and the last posted error of +60 RPM.
	EXPECT_FLOAT_EQ(0.6f, dut.getClosedLoop(ICP::Idling, 0, /*rpm*/ 1020, /*target*/ 1000));
	EXPECT_TRUE(dut.isInDeadZone);
	EXPECT_TRUE(dut.isIdleClosedLoop);
	EXPECT_EQ(RPM_DEAD_ZONE, dut.idleState);
	EXPECT_FLOAT_EQ(60, dut.getIdlePid()->getPrevError());
	dut.getIdlePid()->postState(engine->outputChannels.idleStatus);
	EXPECT_FLOAT_EQ(60, engine->outputChannels.idleStatus.error);
	EXPECT_FLOAT_EQ(0.6f, engine->outputChannels.idleStatus.pTerm);
	EXPECT_FLOAT_EQ(0, engine->outputChannels.idleStatus.iTerm);

	// The configured 50 RPM boundary is included in the deadzone too.
	EXPECT_FLOAT_EQ(0.6f, dut.getClosedLoop(ICP::Idling, 0, /*rpm*/ 1050, /*target*/ 1000));
	EXPECT_TRUE(dut.isInDeadZone);
	EXPECT_FLOAT_EQ(60, dut.getIdlePid()->getPrevError());

	// A new error outside the band refreshes the cached correction in the other
	// direction; reversing again to +20 RPM holds that negative value and -60 error.
	EXPECT_FLOAT_EQ(-0.6f, dut.getClosedLoop(ICP::Idling, 0, /*rpm*/ 1060, /*target*/ 1000));
	EXPECT_FALSE(dut.isInDeadZone);
	EXPECT_FLOAT_EQ(-0.6f, dut.getClosedLoop(ICP::Idling, 0, /*rpm*/ 980, /*target*/ 1000));
	EXPECT_TRUE(dut.isInDeadZone);
	EXPECT_EQ(RPM_DEAD_ZONE, dut.idleState);
	EXPECT_FLOAT_EQ(-60, dut.getIdlePid()->getPrevError());
	dut.getIdlePid()->postState(engine->outputChannels.idleStatus);
	EXPECT_FLOAT_EQ(-60, engine->outputChannels.idleStatus.error);
	EXPECT_FLOAT_EQ(-0.6f, engine->outputChannels.idleStatus.pTerm);
	EXPECT_FLOAT_EQ(0, engine->outputChannels.idleStatus.iTerm);
}

TEST(idle_v2, RunningToIdleTransition) {
  EngineTestHelper eth(engine_type_e::TEST_ENGINE);
  IdleController dut;
  dut.init();

  engineConfiguration->idleRpmPid.pFactor = 0.0040f;	// 0.5 output per 1 RPM error = 50% per 100 rpm
  engineConfiguration->idleRpmPid.iFactor = 0.0040f;
  engineConfiguration->idleRpmPid.dFactor = 0.0001f;
  engineConfiguration->idleRpmPid.periodMs = 0;
  engineConfiguration->idleRpmPid.minValue = -50;
  engineConfiguration->idleRpmPid.maxValue = 50;

  SensorResult expectedTps = 0;
  float expectedClt = 37;
  Sensor::setMockValue(SensorType::DriverThrottleIntent, expectedTps.Value);
  Sensor::setMockValue(SensorType::Clt, expectedClt);
  Sensor::setMockValue(SensorType::VehicleSpeed, 15.0);

  // we are on running state still, so 0 idle position
  EXPECT_EQ(0, dut.getClosedLoop(ICP::Running, expectedTps.Value, 950, 1100));
  dut.getIdlePid()->postState(engine->outputChannels.idleStatus);

  EXPECT_EQ(0, engine->outputChannels.idleStatus.dTerm);
  EXPECT_EQ(0, engine->outputChannels.idleStatus.iTerm);
  EXPECT_EQ(0, engine->outputChannels.idleStatus.pTerm);

  // now we are idling
  dut.getClosedLoop(ICP::Idling, expectedTps.Value, 950, 1100);
  advanceTimeUs(5'000'000);

  EXPECT_NEAR(3.603, dut.getClosedLoop(ICP::Idling, expectedTps.Value, 950, 1100), EPS2D);
  dut.getIdlePid()->postState(engine->outputChannels.idleStatus);

  EXPECT_NEAR(3, engine->outputChannels.idleStatus.dTerm, EPS2D);
  EXPECT_NEAR(0, engine->outputChannels.idleStatus.iTerm, EPS2D);
  EXPECT_NEAR(0.6, engine->outputChannels.idleStatus.pTerm, EPS2D);

  // still idle, add some error:
  EXPECT_NEAR(1.086, dut.getClosedLoop(ICP::Idling, expectedTps.Value, 950, 1120), EPS2D);
  dut.getIdlePid()->postState(engine->outputChannels.idleStatus);

  EXPECT_NEAR(0.4, engine->outputChannels.idleStatus.dTerm, EPS2D);
  EXPECT_NEAR(0.01, engine->outputChannels.idleStatus.iTerm, EPS2D);
  EXPECT_NEAR(0.68, engine->outputChannels.idleStatus.pTerm, EPS2D);

  // back to running mode, should reset all:
  EXPECT_EQ(0, dut.getClosedLoop(ICP::Running, expectedTps.Value, 950, 1100));
  dut.getIdlePid()->postState(engine->outputChannels.idleStatus);

  // first cycle we set shouldResetPid, now we test the reset:
  EXPECT_EQ(0, dut.getClosedLoop(ICP::Running, expectedTps.Value, 400, 1100));
  dut.getIdlePid()->postState(engine->outputChannels.idleStatus);

  EXPECT_NEAR(0, engine->outputChannels.idleStatus.dTerm, EPS2D);
  EXPECT_NEAR(0, engine->outputChannels.idleStatus.iTerm, EPS2D);
  EXPECT_NEAR(0, engine->outputChannels.idleStatus.pTerm, EPS2D);
}

struct IntegrationIdleMock : public IdleController {
	MOCK_METHOD(TargetInfo, getTargetRpm, (float clt), (override));
 	MOCK_METHOD(ICP, determinePhase, (float rpm, TargetInfo targetRpm, SensorResult tps, float vss, float crankingTaperFraction), (override));
	MOCK_METHOD(float, getOpenLoop, (ICP phase, float rpm, float clt, SensorResult tps, float crankingTaperFraction), (override));
	MOCK_METHOD(float, getClosedLoop, (ICP phase, float tps, float rpm, float target), (override));
	MOCK_METHOD(float, getCrankingTaperFraction, (float clt), (const, override));
};

TEST(idle_v2, IntegrationManual) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	StrictMock<IntegrationIdleMock> dut;

	SensorResult expectedTps = 1;
	float expectedClt = 37;
	Sensor::setMockValue(SensorType::DriverThrottleIntent, expectedTps.Value);
	Sensor::setMockValue(SensorType::Clt, expectedClt);
	Sensor::setMockValue(SensorType::VehicleSpeed, 15.0);

  TgtInfo target{1000, 1100, 1100};

	// Target of 1000 rpm
	EXPECT_CALL(dut, getTargetRpm(expectedClt))
		.WillOnce(Return(target));

	// 30% of the way through cranking taper
	EXPECT_CALL(dut, getCrankingTaperFraction(expectedClt))
		.WillOnce(Return(0.3f));

	// Determine phase will claim we're idling
	EXPECT_CALL(dut, determinePhase(950, target, expectedTps, 15, 0.3f))
		.WillOnce(Return(ICP::Idling));

	// Open loop should be asked for an open loop position
	EXPECT_CALL(dut, getOpenLoop(ICP::Idling, 950, expectedClt, expectedTps, 0.3f))
		.WillOnce(Return(13));

	// getClosedLoop() should not be called!

	EXPECT_EQ(13, dut.getIdlePosition(950));
}

TEST(idle_v2, IntegrationAutomatic) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	StrictMock<IntegrationIdleMock> dut;

	engineConfiguration->idleMode = idle_mode_e::IM_AUTO;

	SensorResult expectedTps = 1;
	float expectedClt = 37;
	Sensor::setMockValue(SensorType::DriverThrottleIntent, expectedTps.Value);
	Sensor::setMockValue(SensorType::Clt, expectedClt);
	Sensor::setMockValue(SensorType::VehicleSpeed, 15.0);

  TgtInfo target{1000, 1100, 1100};

	// Target of 1000 rpm
	EXPECT_CALL(dut, getTargetRpm(expectedClt))
		.WillOnce(Return(target));

	// 40% of the way through cranking taper
	EXPECT_CALL(dut, getCrankingTaperFraction(expectedClt))
		.WillOnce(Return(0.4f));

	// Determine phase will claim we're idling
	EXPECT_CALL(dut, determinePhase(950, target, expectedTps, 15, 0.4f))
		.WillOnce(Return(ICP::Idling));

	// Open loop should be asked for an open loop position
	EXPECT_CALL(dut, getOpenLoop(ICP::Idling, 950, expectedClt, expectedTps, 0.4f))
		.WillOnce(Return(13));

	// Closed loop should get called
	EXPECT_CALL(dut, getClosedLoop(ICP::Idling, expectedTps.Value, 950, 1000))
		.WillOnce(Return(7));

	// Result should be open + closed
	EXPECT_EQ(13 + 7, dut.getIdlePosition(950));
}

TEST(idle_v2, IntegrationClamping) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	StrictMock<IntegrationIdleMock> dut;

	engineConfiguration->idleMode = idle_mode_e::IM_AUTO;

	SensorResult expectedTps = 1;
	float expectedClt = 37;
	Sensor::setMockValue(SensorType::DriverThrottleIntent, expectedTps.Value);
	Sensor::setMockValue(SensorType::Clt, expectedClt);
	Sensor::setMockValue(SensorType::VehicleSpeed, 15.0);
  TgtInfo target{1000, 1100, 1100};

	// Target of 1000 rpm
	EXPECT_CALL(dut, getTargetRpm(expectedClt))
		.WillOnce(Return(target));

	// 50% of the way through cranking taper
	EXPECT_CALL(dut, getCrankingTaperFraction(expectedClt))
		.WillOnce(Return(0.5f));

	// Determine phase will claim we're idling
	EXPECT_CALL(dut, determinePhase(950, target, expectedTps, 15, 0.5f))
		.WillOnce(Return(ICP::Idling));

	// Open loop should be asked for an open loop position
	EXPECT_CALL(dut, getOpenLoop(ICP::Idling, 950, expectedClt, expectedTps, 0.5f))
		.WillOnce(Return(75));

	// Closed loop should get called
	EXPECT_CALL(dut, getClosedLoop(ICP::Idling, expectedTps.Value, 950, 1000))
		.WillOnce(Return(75));

	// Result would be 75 + 75 = 150, but it should clamp to 100
	EXPECT_EQ(100, dut.getIdlePosition(950));
}

// With "Ramp target on return to idle" the target ramp starts from the RPM the engine has on
// entering idle: no higher than normal target + "RPM upper limit", no lower than normal target.
TEST(idle_v2, idleReturnRampStartsAtActualRpm) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	IdleController dut;

	setArrayValues(config->cltIdleRpm, 1000);
	engineConfiguration->idlePidRpmUpperLimit = 300;
	engineConfiguration->idlePidDeactivationTpsThreshold = 2;
	engineConfiguration->idleReturnTargetRamp = true;
	engineConfiguration->idleReturnTargetRampDuration = 3;
	dut.init();

	Sensor::setMockValue(SensorType::Clt, 80);
	Sensor::setMockValue(SensorType::VehicleSpeed, 0);
	engine->rpmCalculator.setRpmValue(1050);
	// well past the after-cranking taper
	setArrayValues(config->afterCrankingIACtaperDuration, 10);
	for (int i = 0; i < 20; i++) {
		engine->rpmCalculator.onNewEngineCycle();
	}
	advanceTimeUs(10'000'000);

	// driving
	Sensor::setMockValue(SensorType::DriverThrottleIntent, 30);
	dut.getIdlePosition(1050);
	ASSERT_FALSE(dut.isIdling);

	// throttle released with the engine 50 RPM above the idle target
	Sensor::setMockValue(SensorType::DriverThrottleIntent, 0);
	dut.getIdlePosition(1050);
	ASSERT_TRUE(dut.isIdlingOrTaper());
	ASSERT_TRUE(dut.isIdling);

	EXPECT_NEAR(1050, dut.getTargetRpm(80).ClosedLoopTarget, 1);
	// the entry and exit thresholds do not move
	EXPECT_NEAR(1300, dut.getTargetRpm(80).IdleEntryRpm, 1);
	EXPECT_NEAR(1450, dut.getTargetRpm(80).IdleExitRpm, 1);

	// half of the ramp duration
	advanceTimeUs(1'500'000);
	dut.getIdlePosition(1040);
	EXPECT_NEAR(1025, dut.getTargetRpm(80).ClosedLoopTarget, 1);

	advanceTimeUs(1'500'000);
	dut.getIdlePosition(1010);
	EXPECT_NEAR(1000, dut.getTargetRpm(80).ClosedLoopTarget, 1);

	// drive again, then release the throttle below the normal target: no elevation
	Sensor::setMockValue(SensorType::DriverThrottleIntent, 30);
	dut.getIdlePosition(950);
	ASSERT_FALSE(dut.isIdling);
	Sensor::setMockValue(SensorType::DriverThrottleIntent, 0);
	dut.getIdlePosition(950);
	ASSERT_TRUE(dut.isIdling);
	EXPECT_NEAR(1000, dut.getTargetRpm(80).ClosedLoopTarget, 1);

	// and near the entry threshold: almost the full elevation
	Sensor::setMockValue(SensorType::DriverThrottleIntent, 30);
	dut.getIdlePosition(1290);
	ASSERT_FALSE(dut.isIdling);
	Sensor::setMockValue(SensorType::DriverThrottleIntent, 0);
	dut.getIdlePosition(1290);
	ASSERT_TRUE(dut.isIdling);
	EXPECT_NEAR(1290, dut.getTargetRpm(80).ClosedLoopTarget, 1);
}

// boards may shorten these curves in prepend.txt, the defaults have to stay usable at any size
template<typename T, size_t N>
static void expectAscending(const char *name, const T (&bins)[N]) {
	for (size_t i = 1; i < N; i++) {
		EXPECT_LT(static_cast<float>(bins[i - 1]), static_cast<float>(bins[i])) << name << " at " << i;
	}
}

TEST(defaultCurves, usableAtAnyCurveSize) {
	EngineTestHelper eth(engine_type_e::MINIMAL_PINS);

	expectAscending("crankingFuelBins", config->crankingFuelBins);
	expectAscending("cltIdleRpmBins", config->cltIdleRpmBins);
	expectAscending("iatFuelCorrBins", config->iatFuelCorrBins);

	EXPECT_GE(config->crankingFuelCoef[0], 2);
	EXPECT_GE(config->crankingFuelCoef[CRANKING_CURVE_SIZE - 1], 1);
	EXPECT_GE(config->cltIdleRpm[0], 1300);
	EXPECT_GE(config->cltIdleRpm[CLT_CURVE_SIZE - 1], 900);
	EXPECT_FLOAT_EQ(110, config->iatFuelCorrBins[IAT_CURVE_SIZE - 1]);
}
