#include "pch.h"
#include "tunerstudio.h"

TEST(engine, testRpmAcceleration) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	eth.setTriggerType(trigger_type_e::TT_HALF_MOON);

	// first revolution
	eth.smartFireTriggerEvents2(/*count*/1, /*delay*/ 40);
    ASSERT_EQ(0u,  engine->triggerCentral.triggerState.totalTriggerErrorCounter);
	ASSERT_EQ(1500, Sensor::getOrZero(SensorType::Rpm));
	// no acceleration info YET, huh?
	ASSERT_EQ(0, engine->rpmCalculator.getRpmAcceleration());

	// second revolution same speed
	eth.smartFireTriggerEvents2(/*count*/1, /*delay*/ 40);
	ASSERT_EQ(0u,  engine->triggerCentral.triggerState.totalTriggerErrorCounter);
	ASSERT_EQ(1500, Sensor::getOrZero(SensorType::Rpm));
	// we got RPM we got acceleration
	ASSERT_EQ(9375, engine->rpmCalculator.getRpmAcceleration());

	// third revolution slow down
	eth.smartFireTriggerEvents2(/*count*/1, /*delay*/ 80);
	ASSERT_EQ(1000, Sensor::getOrZero(SensorType::Rpm));
	ASSERT_NEAR(-2083.3335, engine->rpmCalculator.getRpmAcceleration(), EPS3D);
    ASSERT_EQ(0u,  engine->triggerCentral.triggerState.totalTriggerErrorCounter);
}

// [tag:rpm_rate] Trigger timestamps determine the interval even when the
// slow callback runs late.
TEST(engine, rpmAccelerationWithAlwaysInstantRpm) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->alwaysInstantRpm = true;
	eth.setTriggerType(trigger_type_e::TT_HALF_MOON);
	auto& rpm = engine->rpmCalculator;

	eth.smartFireTriggerEvents2(3, 40);
	ASSERT_EQ(0u, engine->triggerCentral.triggerState.totalTriggerErrorCounter);
	ASSERT_NEAR(1500, rpm.getCachedRpm(), 1);
	rpm.onSlowCallback();
	EXPECT_EQ(0, rpm.getRpmAcceleration());

	// Four 80 ms tooth intervals, then another 20 ms before sampling.
	eth.smartFireTriggerEvents2(2, 80);
	ASSERT_EQ(0u, engine->triggerCentral.triggerState.totalTriggerErrorCounter);
	ASSERT_NEAR(750, rpm.getCachedRpm(), 1);
	eth.moveTimeForwardUs(20000);
	rpm.onSlowCallback();
	EXPECT_NEAR(-750.0f / 0.32f, rpm.getRpmAcceleration(), 0.1f);

	// A callback with no fresh tooth clears the rate and keeps the reference.
	eth.moveTimeForwardUs(50000);
	rpm.onSlowCallback();
	EXPECT_EQ(0, rpm.getRpmAcceleration());
	eth.smartFireTriggerEvents2(2, 40);
	rpm.onSlowCallback();
	ASSERT_NEAR(1500, rpm.getCachedRpm(), 1);
	EXPECT_NEAR(750.0f / 0.23f, rpm.getRpmAcceleration(), 0.1f);
}

TEST(engine, instantRpmRateResetsAfterStop) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->alwaysInstantRpm = true;
	eth.setTriggerType(trigger_type_e::TT_HALF_MOON);
	auto& rpm = engine->rpmCalculator;
	eth.smartFireTriggerEvents2(3, 40);
	rpm.onSlowCallback();
	eth.smartFireTriggerEvents2(2, 30);
	rpm.onSlowCallback();
	ASSERT_GT(rpm.getRpmAcceleration(), 0);

	rpm.setStopSpinning();
	EXPECT_EQ(0, rpm.getRpmAcceleration());
	eth.smartFireTriggerEvents2(3, 60);
	rpm.onSlowCallback();
	ASSERT_NEAR(1000, rpm.getCachedRpm(), 1);
	EXPECT_EQ(0, rpm.getRpmAcceleration());
}

TEST(engine, instantRpmRateIndependentOfStateMachineWindow) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->alwaysInstantRpm = true;
	engineConfiguration->useEngineStateMachine = true;
	engineConfiguration->smRpmRateWindowMs = 100;
	engine->triggerCentral.directSelfStimulation = true;
	auto& rpm = engine->rpmCalculator;
	auto& sm = engine->module<EngineStateMachine>().unmock();
	auto sample = [&](float value) {
		eth.moveTimeForwardUs(50000);
		rpm.setInstantRpm(value, getTimeNowNt());
		rpm.onSlowCallback();
		sm.onSlowCallback();
		updateTunerStudioState();
	};

	// The instantaneous rate exceeds the 16-bit channel in both directions.
	// The state machine sees only the net change over its 100 ms window.
	sample(2000);
	sample(4000);
	EXPECT_NEAR(40000, rpm.getRpmAcceleration(), 0.1f);
	EXPECT_EQ(INT16_MAX, engine->outputChannels.rpmAcceleration);
	EXPECT_EQ(0, sm.getLastRpmRate());
	sample(2200);
	EXPECT_NEAR(-36000, rpm.getRpmAcceleration(), 0.1f);
	EXPECT_EQ(INT16_MIN, engine->outputChannels.rpmAcceleration);
	EXPECT_NEAR(2000, sm.getLastRpmRate(), 0.1f);
}
