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
