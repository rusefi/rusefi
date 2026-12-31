/*
 * @file	test_start_stop.cpp
 *
 * @date Nov 18, 2020
 * @author Andrey Belomutskiy, (c) 2012-2020
*/

#include "pch.h"
#include "rusefi_lua.h"
#include "start_stop.h"
#include "bench_test.h"
#include "board_overrides.h"

// [tag:max_cylinder_count_engine_guard] the start button tests used to run on PROTEUS_BMW_M73 only for
// its start/stop pins, but that preset is compiled out when a board's prepend.txt shrinks
// MAX_CYLINDER_COUNT below 12 (see bmw_m73.cpp). Give TEST_ENGINE equivalent pins instead, before
// commonInitEngineController() registers the button debounce. The pins only need to be unused by
// TEST_ENGINE; the pull-up mode is what the tests rely on.
static void setStartStopButtonPins(engine_configuration_s* configuration) {
	configuration->starterControlPin = Gpio::D0;
	configuration->startStopButtonPin = Gpio::D1;
	configuration->startStopButtonMode = PI_PULLUP;
}

class StartStopTest : public testing::Test {
protected:
	void SetUp() override {
		enginePins.starterControl.setValue(false);
	}

	void TearDown() override {
		// EngineTestHelper resets injector/coil outputs, but not the starter's logical state.
		setOutputOnTheBenchTestForUnitTest(nullptr);
		enginePins.starterControl.setValue(false);
	}
};

TEST_F(StartStopTest, stopCrankingReleasesStarterOnly) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->engineShutDownPeriod = 3;
	ASSERT_FALSE(isStarterEngaged());
	// Nothing to release yet.
	EXPECT_FALSE(doStopCranking());

	doStartCranking();
	ASSERT_TRUE(isStarterEngaged());
	auto startTimestamp = engine->startStopState.startStopStateLastPush.get();
	eth.moveTimeForwardSec(1);
	doScheduleStopEngine(StopRequestedReason::Lua);
	ASSERT_TRUE(getLimpManager()->shutdownController.isEngineStop(getTimeNowNt()));

	EXPECT_TRUE(doStopCranking());
	EXPECT_FALSE(isStarterEngaged());
	EXPECT_FALSE(enginePins.starterControl.getLogicValue());
	// Repeated release is safe and reports that nothing was engaged.
	EXPECT_FALSE(doStopCranking());
	EXPECT_FALSE(isStarterEngaged());

	// Release touches neither the start timestamp nor the engine-stop window.
	EXPECT_EQ(startTimestamp, engine->startStopState.startStopStateLastPush.get());
	EXPECT_TRUE(getLimpManager()->shutdownController.isEngineStop(getTimeNowNt()));
}

TEST_F(StartStopTest, benchTestKeepsStarterAndReportsNoRelease) {
	// The starter relay bench test owns the pin: non-forced writes are dropped, so the
	// cranking timeout cannot release the starter while the bench pulse is active.
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->startCrankingDuration = 3;
	eth.moveTimeForwardSec(10);
	setOutputOnTheBenchTestForUnitTest(&enginePins.starterControl);
	enginePins.starterControl.setValue("bench", true, /*isForce*/ true);
	ASSERT_TRUE(isStarterEngaged());

	slowStartStopButtonCallback();
	EXPECT_TRUE(isStarterEngaged());
	// Nothing was released, so no release is reported: this keeps "Cranking timeout"
	// from printing on every slow callback for the whole bench pulse.
	EXPECT_FALSE(doStopCranking());
	EXPECT_TRUE(isStarterEngaged());

	// The bench test's own forced write still turns the starter off.
	enginePins.starterControl.setValue("bench", false, /*isForce*/ true);
	setOutputOnTheBenchTestForUnitTest(nullptr);
	EXPECT_FALSE(isStarterEngaged());
	EXPECT_FALSE(doStopCranking());
}

TEST_F(StartStopTest, runningEngineReleasesStarterBeforeTimeout) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->startCrankingDuration = 10;
	doStartCranking();
	ASSERT_TRUE(isStarterEngaged());

	// Still cranking and well inside the timeout: starter stays engaged.
	eth.moveTimeForwardSec(1);
	ASSERT_FALSE(engine->rpmCalculator.isRunning());
	slowStartStopButtonCallback();
	EXPECT_TRUE(isStarterEngaged());

	engine->rpmCalculator.setRpmValue(1000);
	ASSERT_TRUE(engine->rpmCalculator.isRunning());
	slowStartStopButtonCallback();
	EXPECT_FALSE(isStarterEngaged());
}

TEST_F(StartStopTest, luaStartAfterStopRequest) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->engineShutDownPeriod = 3;
	auto* limp = getLimpManager();

	ASSERT_FALSE(limp->shutdownController.isEngineStop(getTimeNowNt()));
	limp->updateState(0, getTimeNowNt());
	ASSERT_TRUE(limp->allowInjection());

	doScheduleStopEngine(StopRequestedReason::Lua);
	eth.moveTimeForwardMs(100);
	limp->updateState(0, getTimeNowNt());
	ASSERT_TRUE(limp->shutdownController.isEngineStop(getTimeNowNt()));
	ASSERT_EQ(ClearReason::StopRequested, limp->allowInjection().reason);
	engine->rpmCalculator.lastTdcTimer.reset();
	engine->triggerCentral.m_lastEventTimer.reset();
	ASSERT_FALSE(engine->rpmCalculator.checkIfSpinning(getTimeNowNt()));

	testLuaExecString("startCrankingEngine()");
	EXPECT_TRUE(enginePins.starterControl.getLogicValue());
	limp->updateState(0, getTimeNowNt());
	// A fresh start cancels the old stop window for both fuel and RPM detection.
	EXPECT_FALSE(limp->shutdownController.isEngineStop(getTimeNowNt()));
	EXPECT_TRUE(limp->allowInjection());
	EXPECT_TRUE(engine->rpmCalculator.checkIfSpinning(getTimeNowNt()));

	// Cancellation is not a lasting override: a subsequent stop takes effect immediately.
	doScheduleStopEngine(StopRequestedReason::Lua);
	limp->updateState(0, getTimeNowNt());
	EXPECT_TRUE(limp->shutdownController.isEngineStop(getTimeNowNt()));
	EXPECT_EQ(ClearReason::StopRequested, limp->allowInjection().reason);
}

TEST_F(StartStopTest, stopWindowExpiresAndRestarts) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->engineShutDownPeriod = 3;
	auto& shutdown = getLimpManager()->shutdownController;
	ASSERT_FALSE(shutdown.isEngineStop(getTimeNowNt()));

	shutdown.stopEngine(StopRequestedReason::Console);
	eth.moveTimeForwardMs(2999);
	EXPECT_TRUE(shutdown.isEngineStop(getTimeNowNt()));
	eth.moveTimeForwardMs(1);
	EXPECT_FALSE(shutdown.isEngineStop(getTimeNowNt()));

	shutdown.stopEngine(StopRequestedReason::TsCommand);
	eth.moveTimeForwardSec(2);
	shutdown.stopEngine(StopRequestedReason::Lua);
	eth.moveTimeForwardMs(2999);
	EXPECT_TRUE(shutdown.isEngineStop(getTimeNowNt()));
	eth.moveTimeForwardMs(1);
	EXPECT_FALSE(shutdown.isEngineStop(getTimeNowNt()));
}

TEST_F(StartStopTest, repeatedLuaStartPreservesTimeoutAndNewStop) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->engineShutDownPeriod = 3;
	engineConfiguration->startCrankingDuration = 3;
	engineConfiguration->startButtonSuppressOnStartUpMs = 0;
	Sensor::setMockValue(SensorType::BatteryVoltage, 15);
	slowStartStopButtonCallback();

	testLuaExecString("startCrankingEngine()");
	ASSERT_TRUE(enginePins.starterControl.getLogicValue());
	auto initialStart = engine->startStopState.startStopStateLastPush.get();
	eth.moveTimeForwardSec(1);
	doScheduleStopEngine(StopRequestedReason::Lua);
	testLuaExecString("startCrankingEngine()");
	EXPECT_EQ(initialStart, engine->startStopState.startStopStateLastPush.get());
	EXPECT_TRUE(getLimpManager()->shutdownController.isEngineStop(getTimeNowNt()));

	eth.moveTimeForwardMs(2001);
	slowStartStopButtonCallback();
	EXPECT_FALSE(enginePins.starterControl.getLogicValue());
	ASSERT_TRUE(getLimpManager()->shutdownController.isEngineStop(getTimeNowNt()));

	// Once the starter disengages, a fresh request can cancel the remaining window.
	testLuaExecString("startCrankingEngine()");
	EXPECT_TRUE(enginePins.starterControl.getLogicValue());
	EXPECT_FALSE(getLimpManager()->shutdownController.isEngineStop(getTimeNowNt()));
}

TEST_F(StartStopTest, buttonStartCancelsStopRequest) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->engineShutDownPeriod = 3;
	doScheduleStopEngine(StopRequestedReason::Console);
	ASSERT_TRUE(getLimpManager()->shutdownController.isEngineStop(getTimeNowNt()));
	ASSERT_TRUE(engine->rpmCalculator.isStopped());

	startStopButtonToggle();
	EXPECT_TRUE(enginePins.starterControl.getLogicValue());
	EXPECT_FALSE(getLimpManager()->shutdownController.isEngineStop(getTimeNowNt()));
}

TEST_F(StartStopTest, boardOverrideSuppressesButtonCranking) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE, setStartStopButtonPins);
	engineConfiguration->crankingCondition = CC_BRAKE;
	engineConfiguration->startButtonSuppressOnStartUpMs = 0;
	Sensor::setMockValue(SensorType::BatteryVoltage, 15);
	engine->brakePedalSwitchedState.update(true);
	eth.moveTimeForwardSec(1);

	struct RestoreOverride {
		decltype(custom_board_isCrankingSuppressed) previous = custom_board_isCrankingSuppressed;
		~RestoreOverride() { custom_board_isCrankingSuppressed = previous; }
	} restoreOverride;
	custom_board_isCrankingSuppressed = [] { return true; };

	setMockState(engineConfiguration->startStopButtonPin, true);
	slowStartStopButtonCallback();
	setMockState(engineConfiguration->startStopButtonPin, false);
	slowStartStopButtonCallback();
	EXPECT_FALSE(isStarterEngaged());

	custom_board_isCrankingSuppressed.reset();
	setMockState(engineConfiguration->startStopButtonPin, true);
	slowStartStopButtonCallback();
	setMockState(engineConfiguration->startStopButtonPin, false);
	slowStartStopButtonCallback();
	EXPECT_TRUE(isStarterEngaged());
}

TEST_F(StartStopTest, BrakeInterlockRequiresPressedPedal) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE, setStartStopButtonPins);
	engineConfiguration->crankingCondition = CC_BRAKE;
	engineConfiguration->startButtonSuppressOnStartUpMs = 0;
	Sensor::setMockValue(SensorType::BatteryVoltage, 15);
	engine->brakePedalSwitchedState.update(false);
	ASSERT_EQ(0, engine->engineState.brakePedalState);
	ASSERT_FALSE(enginePins.starterControl.getLogicValue());

	eth.moveTimeForwardSec(1);
	setMockState(engineConfiguration->startStopButtonPin, true);
	slowStartStopButtonCallback();
	setMockState(engineConfiguration->startStopButtonPin, false);
	slowStartStopButtonCallback();
	EXPECT_FALSE(enginePins.starterControl.getLogicValue());

	engine->brakePedalSwitchedState.update(true);
	setMockState(engineConfiguration->startStopButtonPin, true);
	slowStartStopButtonCallback();
	setMockState(engineConfiguration->startStopButtonPin, false);
	slowStartStopButtonCallback();
	EXPECT_TRUE(enginePins.starterControl.getLogicValue());
}

TEST_F(StartStopTest, ClutchUpInterlockRequiresActiveInput) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE, setStartStopButtonPins);
	engineConfiguration->crankingCondition = CC_CLUTCH;
	engineConfiguration->startButtonSuppressOnStartUpMs = 0;
	Sensor::setMockValue(SensorType::BatteryVoltage, 15);
	engine->clutchUpSwitchedState.update(false);
	ASSERT_EQ(0, engine->engineState.clutchUpState);
	ASSERT_FALSE(enginePins.starterControl.getLogicValue());

	eth.moveTimeForwardSec(1);
	setMockState(engineConfiguration->startStopButtonPin, true);
	slowStartStopButtonCallback();
	setMockState(engineConfiguration->startStopButtonPin, false);
	slowStartStopButtonCallback();
	EXPECT_FALSE(enginePins.starterControl.getLogicValue());

	engine->clutchUpSwitchedState.update(true);
	setMockState(engineConfiguration->startStopButtonPin, true);
	slowStartStopButtonCallback();
	setMockState(engineConfiguration->startStopButtonPin, false);
	slowStartStopButtonCallback();
	EXPECT_TRUE(enginePins.starterControl.getLogicValue());
}

TEST_F(StartStopTest, ReleasingClutchDownDoesNotBypassStarterCrankingTimeout) {
	// Reproduce a button start with the required clutch-down input and no RPM signal.
	// The starter must eventually time out even if the driver releases the clutch.
	EngineTestHelper eth(engine_type_e::TEST_ENGINE, setStartStopButtonPins);
	engineConfiguration->startCrankingDuration = 2;
	engineConfiguration->startButtonSuppressOnStartUpMs = 0;
	engineConfiguration->crankingCondition = CC_CLUTCH_DOWN;
	Sensor::setMockValue(SensorType::BatteryVoltage, 15);
	engine->engineState.clutchDownState = true;
	eth.moveTimeForwardSec(1);
	setMockState(engineConfiguration->startStopButtonPin, true);
	slowStartStopButtonCallback();
	setMockState(engineConfiguration->startStopButtonPin, false);
	slowStartStopButtonCallback();
	ASSERT_TRUE(enginePins.starterControl.getLogicValue());
	ASSERT_TRUE(engine->rpmCalculator.isStopped());

	// Release the clutch while the starter is on, then pass the two-second limit.
	// The clutch check must not skip the timeout: a starter left active while
	// the clutch is released could move a car left in gear.
	engine->engineState.clutchDownState = false;
	eth.moveTimeForwardSec(3);
	ASSERT_TRUE(engine->rpmCalculator.isStopped());
	slowStartStopButtonCallback();
	EXPECT_FALSE(enginePins.starterControl.getLogicValue());

	// Reasserting clutch-down must not restart the expired attempt.
	engine->engineState.clutchDownState = true;
	slowStartStopButtonCallback();
	EXPECT_FALSE(enginePins.starterControl.getLogicValue());
}

static void prepareLuaStartDisabledTest(EngineTestHelper& eth) {
	engineConfiguration->startButtonSuppressOnStartUpMs = 0;
	Sensor::setMockValue(SensorType::BatteryVoltage, 15);
	eth.moveTimeForwardSec(1);
}

static void pressAndReleaseStartButton() {
	// PI_PULLUP: the button pulls the pin low
	setMockState(engineConfiguration->startStopButtonPin, false);
	slowStartStopButtonCallback();
	setMockState(engineConfiguration->startStopButtonPin, true);
	slowStartStopButtonCallback();
}

TEST_F(StartStopTest, luaStartDisabledBlocksButton) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE, setStartStopButtonPins);
	prepareLuaStartDisabledTest(eth);

	testLuaExecString("startDisabled(true)");
	pressAndReleaseStartButton();
	EXPECT_FALSE(isStarterEngaged());

	// Too late: the press is forgotten, only a new one starts
	for (int i = 0; i < 15; i++) {
		eth.moveTimeForwardMs(100);
		testLuaExecString("startDisabled(true)");
		slowStartStopButtonCallback();
	}
	testLuaExecString("startDisabled(false)");
	slowStartStopButtonCallback();
	EXPECT_FALSE(isStarterEngaged());
	pressAndReleaseStartButton();
	EXPECT_TRUE(isStarterEngaged());
}

TEST_F(StartStopTest, luaStartPermissionJustAfterPress) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE, setStartStopButtonPins);
	prepareLuaStartDisabledTest(eth);

	testLuaExecString("startDisabled(true)");
	pressAndReleaseStartButton();
	eth.moveTimeForwardMs(500);
	slowStartStopButtonCallback();
	ASSERT_FALSE(isStarterEngaged());
	testLuaExecString("startDisabled(false)");
	slowStartStopButtonCallback();
	EXPECT_TRUE(isStarterEngaged());
}

TEST_F(StartStopTest, luaStartDisabledExpires) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE, setStartStopButtonPins);
	prepareLuaStartDisabledTest(eth);

	testLuaExecString("startDisabled(true)");
	eth.moveTimeForwardMs(900);
	EXPECT_TRUE(isStartDisabledByLua());
	eth.moveTimeForwardMs(200);
	EXPECT_FALSE(isStartDisabledByLua());
	pressAndReleaseStartButton();
	EXPECT_TRUE(isStarterEngaged());
}

TEST_F(StartStopTest, luaRestartClearsStartDisabled) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE, setStartStopButtonPins);
	prepareLuaStartDisabledTest(eth);

	setStartDisabledByLua(true);
	pressAndReleaseStartButton();
	ASSERT_FALSE(isStarterEngaged());
	engine->resetLua();
	EXPECT_FALSE(isStartDisabledByLua());
	// The rejected press is dropped too: a script restart must not crank the engine
	slowStartStopButtonCallback();
	EXPECT_FALSE(isStarterEngaged());
	pressAndReleaseStartButton();
	EXPECT_TRUE(isStarterEngaged());
}

TEST_F(StartStopTest, luaStartDisabledKeepsButtonStop) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE, setStartStopButtonPins);
	prepareLuaStartDisabledTest(eth);
	engineConfiguration->engineShutDownPeriod = 3;
	engine->rpmCalculator.setRpmValue(1000);

	setStartDisabledByLua(true);
	pressAndReleaseStartButton();
	EXPECT_TRUE(getLimpManager()->shutdownController.isEngineStop(getTimeNowNt()));
	EXPECT_FALSE(isStarterEngaged());
}

TEST_F(StartStopTest, luaStartPreservesOtherFuelCuts) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->rpmHardLimit = 2500;
	engineConfiguration->cutFuelOnHardLimit = true;
	engineConfiguration->engineShutDownPeriod = 3;
	auto* limp = getLimpManager();
	doScheduleStopEngine(StopRequestedReason::TsCommand);
	ASSERT_TRUE(limp->shutdownController.isEngineStop(getTimeNowNt()));

	testLuaExecString("startCrankingEngine()");
	limp->updateState(3000, getTimeNowNt());
	EXPECT_FALSE(limp->shutdownController.isEngineStop(getTimeNowNt()));
	EXPECT_FALSE(limp->allowInjection());
	EXPECT_EQ(ClearReason::HardLimit, limp->allowInjection().reason);
}

TEST(start, startStop) {
	std::unordered_map<SensorType, float> sensorVals = {{ SensorType::AcceleratorPedal, 0 }};
	EngineTestHelper eth(engine_type_e::TEST_ENGINE, setStartStopButtonPins, sensorVals);

	Sensor::setMockValue(SensorType::BatteryVoltage, 15);
	eth.moveTimeForwardAndInvokeEventsSec(1); // '0' time has special meaning for implementation so let's move forward

	// pull-up means inverted value
	ASSERT_TRUE(engine->startStopState.startStopButtonDebounce.readPinState());
	// this is a pull-up, so 'true' on start-up
	setMockState(engineConfiguration->startStopButtonPin, true);
	// remember about debounce?
	ASSERT_TRUE(engine->startStopState.startStopButtonDebounce.readPinState());
	eth.moveTimeForwardAndInvokeEventsSec(10);
	ASSERT_FALSE(engine->startStopState.startStopButtonDebounce.readPinState());

	ASSERT_FALSE(efiReadPin(engineConfiguration->starterControlPin));

	slowStartStopButtonCallback();
	ASSERT_FALSE(efiReadPin(engineConfiguration->starterControlPin));

	// startup 'timeout' duration of time is a special case so let's sleep a bit
	eth.moveTimeForwardAndInvokeEventsSec(10);
	slowStartStopButtonCallback();
	ASSERT_FALSE(efiReadPin(engineConfiguration->starterControlPin));

	eth.moveTimeForwardAndInvokeEventsSec(10);
	// hit 'start' button! inverted since pull-up
	setMockState(engineConfiguration->startStopButtonPin, false);
	slowStartStopButtonCallback();
	ASSERT_TRUE(efiReadPin(engineConfiguration->starterControlPin));

	eth.moveTimeForwardAndInvokeEventsSec(5);
	slowStartStopButtonCallback();

	eth.moveTimeForwardAndInvokeEventsSec(5);
	slowStartStopButtonCallback();

	eth.moveTimeForwardAndInvokeEventsSec(5);
	slowStartStopButtonCallback();
	// starter is now OFF due to timeout
	ASSERT_FALSE(efiReadPin(engineConfiguration->starterControlPin));
}

// The shutdown window suppresses even tooth faults at running speed.
TEST_F(StartStopTest, ToothCountWarningsAcrossStopWindow) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->engineShutDownPeriod = 3;
	auto& shutdown = getLimpManager()->shutdownController;
	auto reportToothCounts = [&]() {
		auto& tc = engine->triggerCentral;
		tc.triggerState.onNotEnoughTeeth(1, 2);
		tc.triggerState.onTooManyTeeth(3, 2);
		tc.vvtState[0][0].onNotEnoughTeeth(1, 2);
		tc.vvtState[0][0].onTooManyTeeth(3, 2);
	};

	engine->rpmCalculator.setRpmValue(2 * engineConfiguration->cranking.rpm);
	reportToothCounts();
	EXPECT_EQ(4, eth.getWarningCounter());
	ASSERT_TRUE(hasRecentWarningCode(ObdCode::CUSTOM_CAM_TOO_MANY_TEETH));
	doScheduleStopEngine(StopRequestedReason::Lua);
	reportToothCounts();
	// Existing warnings remain, but the stop window adds no new reports.
	EXPECT_EQ(4, eth.getWarningCounter());
	EXPECT_TRUE(hasRecentWarningCode(ObdCode::CUSTOM_CAM_TOO_MANY_TEETH));
	warning(ObdCode::OBD_Map_Timeout, "unrelated sensor timeout");
	EXPECT_EQ(5, eth.getWarningCounter());
	EXPECT_TRUE(hasRecentWarningCode(ObdCode::OBD_Map_Timeout));

	eth.moveTimeForwardMs(3000);
	ASSERT_FALSE(shutdown.isEngineStop(getTimeNowNt()));
	reportToothCounts();
	EXPECT_EQ(eth.getWarningCounter(), 5);

	const auto beforeRestart = eth.getWarningCounter();
	doScheduleStopEngine(StopRequestedReason::Console);
	ASSERT_TRUE(shutdown.isEngineStop(getTimeNowNt()));
	testLuaExecString("startCrankingEngine()");
	ASSERT_FALSE(shutdown.isEngineStop(getTimeNowNt()));
	// The source remains latched, but it must not suppress a fresh start's faults.
	EXPECT_NE(0, engine->outputChannels.stopEngineCode);
	reportToothCounts();
	EXPECT_EQ(eth.getWarningCounter(), beforeRestart);
}
