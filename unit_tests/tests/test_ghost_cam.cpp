#include "pch.h"
#include "ghost_cam.h"
#include "engine_state_machine.h"

// Ghost Cam: switch-activated idle-only overlay. It engages only while the engine state machine
// reports Idle, the feature is enabled and CLT is above the gate, and drives the AFR target.

static GhostCam& getGc() {
	return engine->module<GhostCam>().unmock();
}

static void setupGc() {
	engineConfiguration->useEngineStateMachine = true;
	engineConfiguration->ghostCamEnabled = true;
	engineConfiguration->ghostCamCltMin = 60;
	engineConfiguration->ghostCamTargetAfr = 16.0f;
	Sensor::setMockValue(SensorType::Clt, 90);
}

static void step(bool isIdle, bool switchOn) {
	engine->module<EngineStateMachine>().unmock().engineSmIsIdle = isIdle;
	getGc().ghostCamSwitchState = switchOn;
	getGc().onSlowCallback();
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
