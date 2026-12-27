#include "pch.h"
#include "ghost_cam.h"
#include "engine_state_machine.h"
#include "rusefi_lua.h"

// Ghost Cam: switch-activated idle-only overlay. It engages only while the engine state machine
// reports Idle, the feature is enabled and CLT is above the gate, and drives the AFR target.

static GhostCam& getGc() {
	return engine->module<GhostCam>().unmock();
}

static void setupGc() {
	engineConfiguration->useEngineStateMachine = true;
	engineConfiguration->ghostCamEnabled = true;
	engineConfiguration->ghostCamActivatePin = Gpio::A0;
	engineConfiguration->ghostCamActivatePinMode = PI_DEFAULT;
	engineConfiguration->ghostCamCltMin = 60;
	engineConfiguration->ghostCamTargetAfr = 16.0f;
	Sensor::setMockValue(SensorType::Clt, 90);
}

static void step(bool isIdle, bool switchOn) {
	engine->module<EngineStateMachine>().unmock().engineSmIsIdle = isIdle;
	setMockState(engineConfiguration->ghostCamActivatePin, switchOn);
	getGc().onSlowCallback();
	// Mock pins are global, do not leak the state into other tests.
	setMockState(engineConfiguration->ghostCamActivatePin, false);
}

TEST(GhostCam, requiresEnableIdleStateAndSwitch) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupGc();

	step(true, false);
	EXPECT_FALSE(getGc().isActive());

	step(true, true);
	EXPECT_TRUE(getGc().isActive());

	// Leaving Idle kills it immediately even with the switch still asserted.
	step(false, true);
	EXPECT_FALSE(getGc().isActive());

	engineConfiguration->ghostCamEnabled = false;
	step(true, true);
	EXPECT_FALSE(getGc().isActive());
}

TEST(GhostCam, switchPinPolarityAndAssignment) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupGc();

	// With an inverted input the switch is asserted at low level.
	engineConfiguration->ghostCamActivatePinMode = PI_INVERTED_DEFAULT;
	step(true, true);
	EXPECT_FALSE(getGc().isActive());
	step(true, false);
	EXPECT_TRUE(getGc().ghostCamSwitchState);
	EXPECT_TRUE(getGc().isActive());

	engineConfiguration->ghostCamActivatePin = Gpio::Unassigned;
	getGc().onSlowCallback();
	EXPECT_FALSE(getGc().ghostCamSwitchState);
	EXPECT_FALSE(getGc().isActive());
}

TEST(GhostCam, coldEngineCannotEngage) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupGc();
	Sensor::setMockValue(SensorType::Clt, 40);

	step(true, true);
	EXPECT_FALSE(getGc().isActive());

	Sensor::setMockValue(SensorType::Clt, 70);
	step(true, true);
	EXPECT_TRUE(getGc().isActive());
}

TEST(GhostCam, overridesTargetAfr) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupGc();

	engine->fuelComputer.getCycleFuel(0.5f, 800, 40);
	float normalAfr = engine->fuelComputer.targetAFR;
	EXPECT_NE(normalAfr, 16.0f);

	step(true, true);
	ASSERT_TRUE(getGc().isActive());
	engine->fuelComputer.getCycleFuel(0.5f, 800, 40);
	EXPECT_NEAR(engine->fuelComputer.targetAFR, 16.0f, 1e-3);
	EXPECT_NEAR(engine->fuelComputer.targetLambda, 16.0f / engine->fuelComputer.stoichiometricRatio, 1e-3);
}

TEST(GhostCam, LuaTriggerIsOrCombinedWithSwitch) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupGc();
	engineConfiguration->ghostCamActivatePin = Gpio::Unassigned;

	EXPECT_EQ(testLuaReturnsNumber(R"(
		function testFunc()
			setGhostCamTrigger(1)
			return 1
		end
	)"), 1);
	getGc().onSlowCallback();
	EXPECT_FALSE(getGc().isActive()); // the Idle gate still applies

	engine->module<EngineStateMachine>().unmock().engineSmIsIdle = true;
	getGc().onSlowCallback();
	EXPECT_TRUE(getGc().isActive());
	EXPECT_FALSE(getGc().ghostCamSwitchState);

	// So do the coolant gate and the enable setting.
	Sensor::setMockValue(SensorType::Clt, 40);
	getGc().onSlowCallback();
	EXPECT_FALSE(getGc().isActive());
	Sensor::setMockValue(SensorType::Clt, 90);
	engineConfiguration->ghostCamEnabled = false;
	getGc().onSlowCallback();
	EXPECT_FALSE(getGc().isActive());
	engineConfiguration->ghostCamEnabled = true;

	EXPECT_EQ(testLuaReturnsNumber(R"(
		function testFunc()
			setGhostCamTrigger(0)
			return 0
		end
	)"), 0);
	getGc().onSlowCallback();
	EXPECT_FALSE(getGc().isActive());

	// Lua cannot override an asserted switch.
	engineConfiguration->ghostCamActivatePin = Gpio::A0;
	step(true, true);
	EXPECT_TRUE(getGc().isActive());
}

TEST(GhostCam, LuaResetReleasesOnlyLuaRequest) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupGc();

	getGc().luaGhostCamState = true;
	step(true, false);
	ASSERT_TRUE(getGc().isActive());

	engine->resetLua();
	EXPECT_FALSE(getGc().luaGhostCamState);
	step(true, false);
	EXPECT_FALSE(getGc().isActive());

	getGc().luaGhostCamState = true;
	engine->resetLua();
	step(true, true);
	EXPECT_TRUE(getGc().isActive());
}

// Runs the fast callback for the given time and returns how many times the wander was re-drawn.
static int runWander(EngineTestHelper& eth, int durationMs, float& minRpm, float& maxRpm, float& minTiming, float& maxTiming) {
	int changes = 0;
	float lastRpm = getGc().getRpmOffset();
	float lastTiming = getGc().getTimingOffset();
	for (float t = 0; t < durationMs; t += FAST_CALLBACK_PERIOD_MS) {
		eth.moveTimeForwardMs(FAST_CALLBACK_PERIOD_MS);
		getGc().onFastCallback();
		float rpm = getGc().getRpmOffset();
		float timing = getGc().getTimingOffset();
		if (rpm != lastRpm || timing != lastTiming) {
			changes++;
		}
		lastRpm = rpm;
		lastTiming = timing;
		minRpm = std::min(minRpm, rpm);
		maxRpm = std::max(maxRpm, rpm);
		minTiming = std::min(minTiming, timing);
		maxTiming = std::max(maxTiming, timing);
	}
	return changes;
}

TEST(GhostCam, randomWanderIsBoundedAndHeld) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupGc();
	engineConfiguration->ghostCamRandomRpm = 80;
	engineConfiguration->ghostCamRandomTiming = 4;
	engineConfiguration->ghostCamRandomPeriod = 400;

	// not active: no wander
	getGc().onFastCallback();
	EXPECT_EQ(getGc().getRpmOffset(), 0);
	EXPECT_EQ(getGc().getTimingOffset(), 0);

	step(true, true);
	ASSERT_TRUE(getGc().isActive());

	float minRpm = 0, maxRpm = 0, minTiming = 0, maxTiming = 0;
	int changes = runWander(eth, 20000, minRpm, maxRpm, minTiming, maxTiming);

	// holds last 100..400ms, so 20 seconds give between 50 and 200 re-draws
	EXPECT_GE(changes, 50);
	EXPECT_LE(changes, 200);
	// bounded, and both directions are well used
	EXPECT_GE(minRpm, -80);
	EXPECT_LE(maxRpm, 80);
	EXPECT_LT(minRpm, -40);
	EXPECT_GT(maxRpm, 40);
	EXPECT_GE(minTiming, -4);
	EXPECT_LE(maxTiming, 4);
	EXPECT_LT(minTiming, -2);
	EXPECT_GT(maxTiming, 2);

	// deactivation clears the wander at once
	step(true, false);
	getGc().onFastCallback();
	EXPECT_EQ(getGc().getRpmOffset(), 0);
	EXPECT_EQ(getGc().getTimingOffset(), 0);
}

TEST(GhostCam, randomWanderDisabledByZeroAmplitude) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupGc();
	engineConfiguration->ghostCamRandomRpm = 0;
	engineConfiguration->ghostCamRandomTiming = 0;
	engineConfiguration->ghostCamRandomPeriod = 400;
	step(true, true);

	float minRpm = 0, maxRpm = 0, minTiming = 0, maxTiming = 0;
	EXPECT_EQ(0, runWander(eth, 5000, minRpm, maxRpm, minTiming, maxTiming));
	EXPECT_EQ(minRpm, 0);
	EXPECT_EQ(maxRpm, 0);
	EXPECT_EQ(minTiming, 0);
	EXPECT_EQ(maxTiming, 0);
}

TEST(GhostCam, randomWanderMovesIdleTargetButNotThresholds) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupGc();
	engineConfiguration->ghostCamIdleRpm = 1100;
	engineConfiguration->idlePidRpmUpperLimit = 300;
	engineConfiguration->idleReturnTargetRamp = false;
	engineConfiguration->ghostCamRandomRpm = 80;
	engineConfiguration->ghostCamRandomTiming = 0;
	engineConfiguration->ghostCamRandomPeriod = 400;
	step(true, true);

	auto& idle = engine->module<IdleController>().unmock();
	bool sawOffset = false;
	for (int i = 0; i < 400; i++) {
		eth.moveTimeForwardMs(FAST_CALLBACK_PERIOD_MS);
		getGc().onFastCallback();
		auto target = idle.getTargetRpm(90);
		EXPECT_FLOAT_EQ(target.ClosedLoopTarget, 1100 + getGc().getRpmOffset());
		EXPECT_FLOAT_EQ(target.IdleEntryRpm, 1400);
		EXPECT_FLOAT_EQ(target.IdleExitRpm, 1550);
		sawOffset |= getGc().getRpmOffset() != 0;
	}
	EXPECT_TRUE(sawOffset);
}
