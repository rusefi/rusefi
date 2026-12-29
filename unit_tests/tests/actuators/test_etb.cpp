/*
 * @file test_etb.cpp
 *
 * @date Dec 13, 2019
 * @author Andrey Belomutskiy, (c) 2012-2020
 */

#include "pch.h"

#include "electronic_throttle_impl.h"
#include "dc_motor.h"
#include "idle_thread.h"

#include "mocks.h"

using ::testing::_;
using ::testing::Ne;
using ::testing::Return;
using ::testing::StrictMock;

TEST(etb, initializationNoPedal) {
	StrictMock<MockEtb> mocks[ETB_COUNT];

	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	for (int i = 0; i < ETB_COUNT; i++) {
		engine->etbControllers[i] = &mocks[i];
	}

	EXPECT_CALL(mocks[0], init(DC_Throttle1, _, _, _)).WillOnce(Return(false));
	EXPECT_CALL(mocks[1], init(DC_Throttle2, _, _, _)).WillOnce(Return(false));

	// This shouldn't throw, since no throttles are configured, but no pedal is configured either
	EXPECT_NO_FATAL_ERROR(doInitElectronicThrottle(true));
}

TEST(etb, initializationMissingThrottle) {
	StrictMock<MockEtb> mocks[ETB_COUNT];

	EngineTestHelper eth(engine_type_e::TEST_ENGINE, [](engine_configuration_s* cfg) {
		cfg->etbFunctions[0] = DC_None;
		cfg->etbFunctions[1] = DC_None;
	});

	for (int i = 0; i < ETB_COUNT; i++) {
		engine->etbControllers[i] = &mocks[i];
	}

	EXPECT_CALL(mocks[0], init(DC_None, _, _, _)).Times(0);
	EXPECT_CALL(mocks[1], init(DC_None, _, _, _)).Times(0);

	// Must have a sensor configured before init
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0, true);
	Sensor::setMockValue(SensorType::AcceleratorPedalPrimary, 0);

	// This should throw: a pedal is configured but no throttles
	EXPECT_FATAL_ERROR(doInitElectronicThrottle(true));
}

TEST(etb, initializationSingleThrottle) {
	StrictMock<MockEtb> mocks[ETB_COUNT];

	EXPECT_CALL(mocks[0], isEtbMode())
	      .WillOnce(Return(true));

	EngineTestHelper eth(engine_type_e::TEST_ENGINE, [](engine_configuration_s* cfg) {
		cfg->etbFunctions[0] = DC_Throttle1;
		cfg->etbFunctions[1] = DC_None;
	});

	for (int i = 0; i < ETB_COUNT; i++) {
		engine->etbControllers[i] = &mocks[i];
	}

	// Must have a sensor configured before init
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0, true);
	Sensor::setMockValue(SensorType::AcceleratorPedalPrimary, 0);

	// Expect mock0 to be init as throttle 1, and PID params
	EXPECT_CALL(mocks[0], init(DC_Throttle1, _, &engineConfiguration->etb, Ne(nullptr))).WillOnce(Return(true));

	// Expect mock1 to be init as none
	EXPECT_CALL(mocks[1], init(DC_None, _, _, _)).Times(0);

	doInitElectronicThrottle(false);
}

TEST(etb, initializationSingleThrottleInSecondSlot) {
	StrictMock<MockEtb> mocks[ETB_COUNT];

	EXPECT_CALL(mocks[1], isEtbMode())
	      .WillOnce(Return(true));

	EngineTestHelper eth(engine_type_e::TEST_ENGINE, [](engine_configuration_s* cfg) {
		cfg->etbFunctions[0] = DC_None;
		cfg->etbFunctions[1] = DC_Throttle1;
	});

	for (int i = 0; i < ETB_COUNT; i++) {
		engine->etbControllers[i] = &mocks[i];
	}

	// Must have a sensor configured before init
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0, true);
	Sensor::setMockValue(SensorType::AcceleratorPedalPrimary, 0, false);

	// Expect mock0 to be init as none
	EXPECT_CALL(mocks[0], init(DC_None, _, _, _)).Times(0);

	// Expect mock1 to be init as throttle 1, and PID params
	EXPECT_CALL(mocks[1], init(DC_Throttle1, _, &engineConfiguration->etb, Ne(nullptr))).WillOnce(Return(true));

	doInitElectronicThrottle(false);
}

TEST(etb, initializationDualThrottle) {
	StrictMock<MockEtb> mocks[ETB_COUNT];

	EXPECT_CALL(mocks[0], isEtbMode())
	      .WillOnce(Return(true));
	EXPECT_CALL(mocks[1], isEtbMode())
	      .WillOnce(Return(true));

	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	for (int i = 0; i < ETB_COUNT; i++) {
		engine->etbControllers[i] = &mocks[i];
	}

	// Must have a sensor configured before init
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0, true);
	Sensor::setMockValue(SensorType::AcceleratorPedalPrimary, 0, false);

	Sensor::setMockValue(SensorType::Tps1, 25.0f, true);
	Sensor::setMockValue(SensorType::Tps2, 25.0f, true);

	engineConfiguration->etbFunctions[0] = DC_Throttle1;
	engineConfiguration->etbFunctions[1] = DC_Throttle2;

	// Expect mock0 to be init as throttle 1, and PID params
	EXPECT_CALL(mocks[0], init(DC_Throttle1, _, &engineConfiguration->etb, Ne(nullptr))).WillOnce(Return(true));

	// Expect mock1 to be init as throttle 2, and PID params
	EXPECT_CALL(mocks[1], init(DC_Throttle2, _, &engineConfiguration->etb, Ne(nullptr))).WillOnce(Return(true));

	doInitElectronicThrottle(false);
}

TEST(etb, initializationWastegate) {
	StrictMock<MockEtb> mocks[ETB_COUNT];

	EXPECT_CALL(mocks[0], isEtbMode())
	      .WillOnce(Return(false));

	EngineTestHelper eth(engine_type_e::TEST_ENGINE, [](engine_configuration_s* cfg) {
		cfg->etbFunctions[0] = DC_Wastegate;
		cfg->etbFunctions[1] = DC_None;
	});

	for (int i = 0; i < ETB_COUNT; i++) {
		engine->etbControllers[i] = &mocks[i];
	}

	// Expect mock0 to be init as throttle 1, and PID wastegate params
	EXPECT_CALL(mocks[0], init(DC_Wastegate, _, &engineConfiguration->etbWastegatePid, Ne(nullptr))).WillOnce(Return(true));

	// Expect mock1 to be init as none
	EXPECT_CALL(mocks[1], init(DC_None, _, _, _)).Times(0);

	doInitElectronicThrottle(false);
}

TEST(etb, initializationNoFunction) {
	StrictMock<MockMotor> motor;

	EtbController dut;

	// When init called with DC_None, should ignore the provided params and return false
	EXPECT_FALSE(dut.init(DC_None, &motor, nullptr, nullptr));

	// This should no-op, it shouldn't call motor.set(float duty)
	dut.setOutput(0.5f);
}

TEST(etb, initializationNotRedundantTps) {
	EtbController dut;

	// Needs pedal for init
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);

	// Not redundant, should fail upon init
	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, false);

	ASSERT_FALSE(dut.init(DC_Throttle1, nullptr, nullptr, nullptr));
}

TEST(etb, initializationNotRedundantPedal) {
	EtbController dut;

	// Init pedal without redundancy
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, false);

	// Normal redundant TPS
	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);

	// we require redundancy at runtime, not at initialization time. that would allow for Lua pedal to appear later on.
	ASSERT_TRUE(dut.init(DC_Throttle1, nullptr, nullptr, nullptr));
}

TEST(etb, initializationNoSensor) {
	Sensor::resetAllMocks();

	EtbController dut;

	// Needs pedal for init
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);

	EXPECT_FALSE(dut.init(DC_Throttle1, nullptr, nullptr, nullptr));

	// Redundant
	Sensor::setMockValue(SensorType::Tps1, /*value*/0, /*mockRedundant*/true);

	// With primary TPS, should return true (ie, throttle was configured)
	EXPECT_TRUE(dut.init(DC_Throttle1, nullptr, nullptr, nullptr));
}

TEST(etb, initializationNoThrottles) {
	// This tests the case where you don't want an ETB, and expect everything to go fine
	EtbController duts[2];

	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	for (int i = 0; i < ETB_COUNT; i++) {
		engine->etbControllers[i] = &duts[i];
	}

	// Configure ETB functions, but no pedal
	engineConfiguration->etbFunctions[0] = DC_Throttle1;
	engineConfiguration->etbFunctions[1] = DC_Throttle2;

	// No pedal - don't init ETBs
	Sensor::resetMockValue(SensorType::AcceleratorPedal);

	// Not redundant TPS (aka cable throttle)
	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, false);

	initElectronicThrottle();
}

TEST(etb, idlePlumbing) {
	StrictMock<MockEtb> mocks[ETB_COUNT];

	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	Sensor::setMockValue(SensorType::AcceleratorPedal, 50.0f, true);

	for (int i = 0; i < ETB_COUNT; i++) {
		engine->etbControllers[i] = &mocks[i];

		EXPECT_CALL(mocks[i], setIdlePosition(33.0f));
	}

	applyIACposition(33.0f);
}

TEST(etb, testSetpointOnlyPedal) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	EtbController etb;

	// Mock pedal map that's just passthru pedal -> target
	StrictMock<MockVp3d> pedalMap;
	EXPECT_CALL(pedalMap, getValue(_, _))
		.WillRepeatedly([](float xRpm, float y) {
			return y;
		});

	// Uninitialized ETB must return unexpected (and not deference a null pointer)
	EXPECT_EQ(etb.getSetpoint(), unexpected);

	// Must have TPS & PPS initialized for ETB setup
	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);

	etb.init(DC_Throttle1, nullptr, nullptr, &pedalMap);

	// Check endpoints and midpoint
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);
	EXPECT_EQ(1, etb.getSetpoint().value_or(-1));
	Sensor::setMockValue(SensorType::AcceleratorPedal, 50.0f, true);
	EXPECT_EQ(50, etb.getSetpoint().value_or(-1));
	Sensor::setMockValue(SensorType::AcceleratorPedal, 100.0f, true);
	EXPECT_EQ(100, etb.getSetpoint().value_or(-1));

	// Test some floating point pedal/output values
	Sensor::setMockValue(SensorType::AcceleratorPedal, 50.8302f, true);
	EXPECT_NEAR(50.8302, etb.getSetpoint().value_or(-1), EPS4D);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 51.6605f, true);
	EXPECT_NEAR(51.6605, etb.getSetpoint().value_or(-1), EPS4D);

	// Valid but out of range - should clamp to [0, 100]
	Sensor::setMockValue(SensorType::AcceleratorPedal, -5, true);
	EXPECT_EQ(1, etb.getSetpoint().value_or(-1));
	Sensor::setMockValue(SensorType::AcceleratorPedal, 105, true);
	EXPECT_EQ(100, etb.getSetpoint().value_or(-1));

	// Test invalid pedal position - should give 0 position
	Sensor::resetMockValue(SensorType::AcceleratorPedal);
	EXPECT_EQ(1, etb.getSetpoint().value_or(-1));

	// Check that adjustable clamping works correctly
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0, true);
	EXPECT_EQ(1, etb.getSetpoint().value_or(-1));

	engineConfiguration->etbMaximumPosition = 90;
	Sensor::setMockValue(SensorType::AcceleratorPedal, 85, true);
	EXPECT_EQ(85, etb.getSetpoint().value_or(-1));
	Sensor::setMockValue(SensorType::AcceleratorPedal, 90, true);
	EXPECT_EQ(90, etb.getSetpoint().value_or(-1));
	Sensor::setMockValue(SensorType::AcceleratorPedal, 95, true);
	EXPECT_EQ(90, etb.getSetpoint().value_or(-1));
}

TEST(etb, setpointSecondThrottleTrim) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	// Mock pedal map that's just passthru pedal -> target
	StrictMock<MockVp3d> pedalMap;
	EXPECT_CALL(pedalMap, getValue(_, _))
		.WillRepeatedly([](float xRpm, float y) {
			return y;
		});

	// Should get called with the un-adjusted setpoint
	StrictMock<MockVp3d> throttleTrimTable;
	EXPECT_CALL(throttleTrimTable, getValue(0, 47))
		.WillOnce(Return(4));

	// Must have TPS & PPS initialized for ETB setup
	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);

	EtbController2 etb(throttleTrimTable);
	etb.init(DC_Throttle1, nullptr, nullptr, &pedalMap);

	Sensor::setMockValue(SensorType::AcceleratorPedal, 47, true);
	EXPECT_EQ(51, etb.getSetpoint().value_or(-1));
}

TEST(etb, setpointIdle) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	// Use ETB for idle, but don't give it any range (yet)
	engineConfiguration->etbIdleThrottleRange = 0;

	// Must have TPS & PPS initialized for ETB setup
	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);

	EtbController etb;

	// Mock pedal map that's just passthru pedal -> target
	StrictMock<MockVp3d> pedalMap;
	EXPECT_CALL(pedalMap, getValue(_, _))
		.WillRepeatedly([](float xRpm, float y) {
			return y;
		});
	etb.init(DC_Throttle1, nullptr, nullptr, &pedalMap);

	// No idle range, should just pass pedal
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);
	EXPECT_EQ(1, etb.getSetpoint().value_or(-1));
	Sensor::setMockValue(SensorType::AcceleratorPedal, 50.0f, true);
	EXPECT_EQ(50, etb.getSetpoint().value_or(-1));

	// Idle should now have 10% range
	engineConfiguration->etbIdleThrottleRange = 10;

	// 50% idle position should increase setpoint by 5% when closed, and 0% when open
	etb.setIdlePosition(50);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);
	EXPECT_FLOAT_EQ(5, etb.getSetpoint().value_or(-1));
	Sensor::setMockValue(SensorType::AcceleratorPedal, 50.0f, true);
	EXPECT_FLOAT_EQ(52.5, etb.getSetpoint().value_or(-1));
	Sensor::setMockValue(SensorType::AcceleratorPedal, 100.0f, true);
	EXPECT_FLOAT_EQ(100, etb.getSetpoint().value_or(-1));

	// 100% setpoint should increase by 10% closed, scaled 0% at wot
	etb.setIdlePosition(100);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);
	EXPECT_FLOAT_EQ(10, etb.getSetpoint().value_or(-1));
	Sensor::setMockValue(SensorType::AcceleratorPedal, 50.0f, true);
	EXPECT_FLOAT_EQ(55, etb.getSetpoint().value_or(-1));
	Sensor::setMockValue(SensorType::AcceleratorPedal, 100.0f, true);
	EXPECT_FLOAT_EQ(100, etb.getSetpoint().value_or(-1));

	// 125% setpoint should clamp to 10% increase
	etb.setIdlePosition(125);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);
	EXPECT_FLOAT_EQ(10, etb.getSetpoint().value_or(-1));
	Sensor::setMockValue(SensorType::AcceleratorPedal, 50.0f, true);
	EXPECT_FLOAT_EQ(55, etb.getSetpoint().value_or(-1));
}

TEST(etb, setpointCrankingTarget) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->cranking.rpm = 500;

	// Must have TPS & PPS initialized for ETB setup
	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);
	Sensor::setMockValue(SensorType::VehicleSpeed, 0);

	EtbController1 etb;
	float pedalTarget = 10;
	StrictMock<MockVp3d> pedalMap;
	EXPECT_CALL(pedalMap, getValue(_, _))
		.WillRepeatedly([&](float, float) {
			return pedalTarget;
		});
	etb.init(DC_Throttle1, nullptr, nullptr, &pedalMap);
	auto setpoint = [&] { return etb.getSetpoint().value_or(-1); };
	auto setRpm = [](float rpm) {
		Sensor::setMockValue(SensorType::Rpm, rpm);
		engine->rpmCalculator.setRpmValue(rpm);
	};

	// off by default
	EXPECT_EQ(0, engineConfiguration->etbCrankingTarget);
	setRpm(200);
	ASSERT_TRUE(engine->rpmCalculator.isCranking());
	EXPECT_NEAR(10, setpoint(), EPS4D);

	engineConfiguration->etbCrankingTarget = 50;
	EXPECT_NEAR(50, setpoint(), EPS4D);

	// the pedal can ask for more
	pedalTarget = 80;
	EXPECT_NEAR(80, setpoint(), EPS4D);
	pedalTarget = 10;

	// maximum position applies
	engineConfiguration->etbCrankingTarget = 100;
	engineConfiguration->etbMaximumPosition = 90;
	EXPECT_NEAR(90, setpoint(), EPS4D);
	engineConfiguration->etbCrankingTarget = 50;

	// stopped or running: normal target
	setRpm(0);
	EXPECT_NEAR(10, setpoint(), EPS4D);
	setRpm(800);
	ASSERT_TRUE(engine->rpmCalculator.isRunning());
	EXPECT_NEAR(10, setpoint(), EPS4D);
}

// The cranking target must not leak into the crank-to-idle taper: that would flare the engine
TEST(etb, setpointCrankingTargetHandsOverToIdlePosition) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->cranking.rpm = 500;
	engineConfiguration->etbCrankingTarget = 50;
	engineConfiguration->etbIdleThrottleRange = 15;

	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);
	Sensor::setMockValue(SensorType::VehicleSpeed, 0);

	EtbController1 etb;
	StrictMock<MockVp3d> pedalMap;
	EXPECT_CALL(pedalMap, getValue(_, _)).WillRepeatedly(Return(0));
	etb.init(DC_Throttle1, nullptr, nullptr, &pedalMap);
	// the cltCrankingCorr position: 50% of the 15% idle range
	etb.setIdlePosition(50);
	auto setpointAt = [&](float rpm) {
		Sensor::setMockValue(SensorType::Rpm, rpm);
		engine->rpmCalculator.setRpmValue(rpm);
		return etb.getSetpoint().value_or(-1);
	};

	EXPECT_NEAR(50, setpointAt(200), EPS4D);
	EXPECT_NEAR(50, setpointAt(499), EPS4D);
	// no taper from 50: the very next setpoint is the usual cranking idle position
	EXPECT_NEAR(7.5, setpointAt(500), EPS4D);
	// RPM sag of a started engine does not open the throttle again
	EXPECT_NEAR(7.5, setpointAt(300), EPS4D);
}

TEST(etb, setpointCrankingTargetVehicleSpeed) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->cranking.rpm = 500;
	engineConfiguration->etbCrankingTarget = 50;
	engineConfiguration->vehicleSpeedSensorInputPin = Gpio::Unassigned;
	engineConfiguration->enableCanVss = false;

	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);
	Sensor::setMockValue(SensorType::Rpm, 200);
	engine->rpmCalculator.setRpmValue(200);
	ASSERT_TRUE(engine->rpmCalculator.isCranking());

	EtbController1 etb;
	StrictMock<MockVp3d> pedalMap;
	EXPECT_CALL(pedalMap, getValue(_, _))
		.WillRepeatedly([](float, float) {
			return 10;
		});
	etb.init(DC_Throttle1, nullptr, nullptr, &pedalMap);
	auto setpoint = [&] { return etb.getSetpoint().value_or(-1); };

	// no speed sensor at all
	Sensor::resetMockValue(SensorType::VehicleSpeed);
	EXPECT_NEAR(10, setpoint(), EPS4D);

	Sensor::setMockValue(SensorType::VehicleSpeed, 1);
	EXPECT_NEAR(50, setpoint(), EPS4D);
	Sensor::setMockValue(SensorType::VehicleSpeed, 5);
	EXPECT_NEAR(10, setpoint(), EPS4D);

	// CAN speed is configured but missing
	engineConfiguration->enableCanVss = true;
	Sensor::setInvalidMockValue(SensorType::VehicleSpeed);
	EXPECT_NEAR(10, setpoint(), EPS4D);

	// a wired sensor has no pulses at standstill
	engineConfiguration->enableCanVss = false;
	engineConfiguration->vehicleSpeedSensorInputPin = Gpio::A0;
	EXPECT_NEAR(50, setpoint(), EPS4D);
	Sensor::setMockValue(SensorType::VehicleSpeed, 5);
	EXPECT_NEAR(10, setpoint(), EPS4D);
}

TEST(etb, setpointRevLimit) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	// Configure 5000 limit start, with 750 rpm taper
	engineConfiguration->etbRevLimitStart = 5000;
	engineConfiguration->etbRevLimitRange = 750;

	// Must have TPS & PPS initialized for ETB setup
	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);

	EtbController etb;

	// Mock pedal map to just return 80%
	StrictMock<MockVp3d> pedalMap;
	EXPECT_CALL(pedalMap, getValue(_, _))
		.WillRepeatedly([](float, float) {
			return 80;
		});
	etb.init(DC_Throttle1, nullptr, nullptr, &pedalMap);

	// Below threshold, should return unadjusted throttle
	Sensor::setMockValue(SensorType::Rpm,  1000);
	EXPECT_NEAR(80, etb.getSetpoint().value_or(-1), 1e-4);

	// At threshold, should return unadjusted throttle
	Sensor::setMockValue(SensorType::Rpm,  5000);
	EXPECT_NEAR(80, etb.getSetpoint().value_or(-1), 1e-4);

	// Middle of range, should return half of unadjusted
	Sensor::setMockValue(SensorType::Rpm, 5375);
	EXPECT_NEAR(40, etb.getSetpoint().value_or(-1), 1e-4);

	// At limit+range, should return 0
	Sensor::setMockValue(SensorType::Rpm, 5750);
	EXPECT_NEAR(1, etb.getSetpoint().value_or(-1), 1e-4);

	// Above limit+range, should return 0
	Sensor::setMockValue(SensorType::Rpm, 6000);
	EXPECT_NEAR(1, etb.getSetpoint().value_or(-1), 1e-4);
}

// The "ETB RPM Limit" indicator turns off once the limiter is turned off in the tune.
TEST(etb, revLimitIndicatorClearsAfterLimiterDisabled) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	engineConfiguration->etbRevLimitStart = 5000;
	engineConfiguration->etbRevLimitRange = 750;

	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);

	EtbController etb;

	StrictMock<MockVp3d> pedalMap;
	EXPECT_CALL(pedalMap, getValue(_, _))
		.WillRepeatedly([](float, float) {
			return 80;
		});
	etb.init(DC_Throttle1, nullptr, nullptr, &pedalMap);

	Sensor::setMockValue(SensorType::Rpm, 1000);
	EXPECT_NEAR(80, etb.getSetpoint().value_or(-1), 1e-4);
	EXPECT_FALSE(etb.etbRevLimitActive);

	// limiter pulls the throttle back
	Sensor::setMockValue(SensorType::Rpm, 5375);
	EXPECT_NEAR(40, etb.getSetpoint().value_or(-1), 1e-4);
	EXPECT_TRUE(etb.etbRevLimitActive);

	// limiter turned off in the tune: the throttle is no longer limited...
	engineConfiguration->etbRevLimitStart = 0;
	EXPECT_NEAR(80, etb.getSetpoint().value_or(-1), 1e-4);
	// ...and the indicator agrees
	EXPECT_FALSE(etb.etbRevLimitActive);
}

TEST(etb, setpointNoPedalMap) {
	EtbController etb;

	// Must have TPS & PPS initialized for ETB setup
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);

	// Don't pass a pedal map
	etb.init(DC_Throttle1, nullptr, nullptr, nullptr);

	EXPECT_EQ(etb.getSetpoint(), unexpected);
}

TEST(etb, setpointIdleValveController) {
	EtbController etb;

	etb.init(DC_IdleValve, nullptr, nullptr, nullptr);

	etb.setIdlePosition(0);
	EXPECT_FLOAT_EQ(0, etb.getSetpoint().value_or(-1));
	etb.setIdlePosition(50);
	EXPECT_FLOAT_EQ(50, etb.getSetpoint().value_or(-1));
	etb.setIdlePosition(100);
	EXPECT_FLOAT_EQ(100, etb.getSetpoint().value_or(-1));

	// Out of range should be clamped
	etb.setIdlePosition(-10);
	EXPECT_FLOAT_EQ(0, etb.getSetpoint().value_or(-1));
	etb.setIdlePosition(110);
	EXPECT_FLOAT_EQ(100, etb.getSetpoint().value_or(-1));
}

TEST(etb, setpointWastegateController) {
	EtbController etb;

	etb.init(DC_Wastegate, nullptr, nullptr, nullptr);

	etb.setWastegatePosition(0);
	EXPECT_FLOAT_EQ(0, etb.getSetpoint().value_or(-1));
	etb.setWastegatePosition(50);
	EXPECT_FLOAT_EQ(50, etb.getSetpoint().value_or(-1));
	etb.setWastegatePosition(100);
	EXPECT_FLOAT_EQ(100, etb.getSetpoint().value_or(-1));

	// Out of range should be clamped
	etb.setWastegatePosition(-10);
	EXPECT_FLOAT_EQ(0, etb.getSetpoint().value_or(-1));
	etb.setWastegatePosition(110);
	EXPECT_FLOAT_EQ(100, etb.getSetpoint().value_or(-1));
}

TEST(etb, setpointLuaAdder) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	// Must have TPS & PPS initialized for ETB setup
	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);

	EtbController etb;

	// Mock pedal map to just return 50%
	StrictMock<MockVp3d> pedalMap;
	EXPECT_CALL(pedalMap, getValue(_, _))
		.WillRepeatedly([](float, float) {
			return 50;
		});
	etb.init(DC_Throttle1, nullptr, nullptr, &pedalMap);

	// No adjustment, should be unadjusted
	etb.setLuaAdjustment(0);
	EXPECT_EQ(50, etb.getSetpoint().value_or(-1));

	// Normal adjustments should do as expected
	etb.setLuaAdjustment(10);
	EXPECT_EQ(60, etb.getSetpoint().value_or(-1));
	etb.setLuaAdjustment(-10);
	EXPECT_EQ(40, etb.getSetpoint().value_or(-1));

	// Crazy adjustments don't cause unreasonable target
	etb.setLuaAdjustment(1000);
	EXPECT_EQ(100, etb.getSetpoint().value_or(-1));
	etb.setLuaAdjustment(-1000);
	EXPECT_EQ(1, etb.getSetpoint().value_or(-1));

	int startTime = 1e6;
	setTimeNowUs(startTime);

	// Adjustment works immediately after setting
	etb.setLuaAdjustment(10);
	EXPECT_EQ(60, etb.getSetpoint().value_or(-1));

	// Adjustment works 0.19 second after setting
	setTimeNowUs(static_cast<int>(startTime + 0.19f * 1e6f));
	EXPECT_EQ(60, etb.getSetpoint().value_or(-1));

	// Adjustment resets to 0 after 0.21 second
	setTimeNowUs(static_cast<int>(startTime + 0.21f * 1e6f));
	EXPECT_EQ(50, etb.getSetpoint().value_or(-1));
}

TEST(etb, etbTpsSensor) {
	// Throw some distinct values on the TPS sensors so we can identify that we're getting the correct one
	Sensor::setMockValue(SensorType::Tps1, 25.0f, true);
	Sensor::setMockValue(SensorType::Tps2, 75.0f, true);
	Sensor::setMockValue(SensorType::WastegatePosition, 33.0f);
	Sensor::setMockValue(SensorType::IdlePosition, 66.0f);

	// Redundant accelerator pedal required for init
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0, true);

	// Test first throttle
	{
		EtbController etb;
		etb.init(DC_Throttle1, nullptr, nullptr, nullptr);
		EXPECT_EQ(etb.observePlant().Value, 25.0f);
	}

	// Test second throttle
	{
		EtbController etb;
		etb.init(DC_Throttle2, nullptr, nullptr, nullptr);
		EXPECT_EQ(etb.observePlant().Value, 75.0f);
	}

	// Test wastegate control
	{
		EtbController etb;
		etb.init(DC_Wastegate, nullptr, nullptr, nullptr);
		EXPECT_EQ(etb.observePlant().Value, 33.0f);
	}

	// Test idle valve control
	{
		EtbController etb;
		etb.init(DC_IdleValve, nullptr, nullptr, nullptr);
		EXPECT_EQ(etb.observePlant().Value, 66.0f);
	}
}

TEST(etb, setOutputInvalid) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	// Redundant TPS & accelerator pedal required for init
	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0, true);

	StrictMock<MockMotor> motor;

	EtbController etb;
	etb.init(DC_Throttle1, &motor, nullptr, nullptr);

	// Should be disabled in case of unexpected
	EXPECT_CALL(motor, disable(_));

	etb.setOutput(unexpected);
}

TEST(etb, setOutputValid) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	StrictMock<MockMotor> motor;

	// Must have TPS & PPS initialized for ETB setup
	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);

	EtbController etb;
	etb.init(DC_Throttle1, &motor, nullptr, nullptr);

	// Should be enabled and value set
	EXPECT_CALL(motor, enable());
	EXPECT_CALL(motor, set(0.25f))
		.WillOnce(Return(false));

	etb.setOutput(25.0f);
}

TEST(etb, setOutputValid2) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	StrictMock<MockMotor> motor;

	// Must have TPS & PPS initialized for ETB setup
	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);

	EtbController etb;
	etb.init(DC_Throttle1, &motor, nullptr, nullptr);

	// Should be enabled and value set
	EXPECT_CALL(motor, enable());
	EXPECT_CALL(motor, set(-0.25f))
		.WillOnce(Return(false));

	etb.setOutput(-25.0f);
}

TEST(etb, setOutputOutOfRangeHigh) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	StrictMock<MockMotor> motor;

	// Must have TPS & PPS initialized for ETB setup
	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);

	EtbController etb;
	etb.init(DC_Throttle1, &motor, nullptr, nullptr);

	// Should be enabled and value set
	EXPECT_CALL(motor, enable());
	EXPECT_CALL(motor, set(0.90f));

	// Off scale - should get clamped to 90%
	etb.setOutput(110);
}

TEST(etb, setOutputOutOfRangeLow) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	StrictMock<MockMotor> motor;

	// Must have TPS & PPS initialized for ETB setup
	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);

	EtbController etb;
	etb.init(DC_Throttle1, &motor, nullptr, nullptr);

	// Should be enabled and value set
	EXPECT_CALL(motor, enable());
	EXPECT_CALL(motor, set(-0.90f));

	// Off scale - should get clamped to -90%
	etb.setOutput(-110);
}

TEST(etb, setOutputPauseControl) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	StrictMock<MockMotor> motor;

	// Must have TPS & PPS initialized for ETB setup
	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);

	EtbController etb;
	etb.init(DC_Throttle1, &motor, nullptr, nullptr);

	// Pause control - should get no output
	engineConfiguration->pauseEtbControl = true;

	// Disable should be called, and set shouldn't be called
	EXPECT_CALL(motor, disable(_));

	etb.setOutput(25.0f);
}

TEST(etb, setOutputLimpHome) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	StrictMock<MockMotor> motor;

	// Must have TPS & PPS initialized for ETB setup
	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);

	EtbController etb;
	etb.init(DC_Throttle1, &motor, nullptr, nullptr);

	// Should be disabled when in ETB limp mode
	EXPECT_CALL(motor, disable(_));

	// Trip a fatal error
	getLimpManager()->fatalError();

	etb.setOutput(25.0f);
}

// The ETB duty channel reports what the motor is driven with: 0 while it is disabled,
// whatever duty was requested.
TEST(etb, dutyChannelReportsZeroWhileMotorDisabled) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	StrictMock<MockMotor> motor;

	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);

	EtbController etb;
	etb.init(DC_Throttle1, &motor, nullptr, nullptr);

	// paused: the motor is disabled and never given a duty
	engineConfiguration->pauseEtbControl = true;
	EXPECT_CALL(motor, disable(_)).Times(3);

	etb.setOutput(25.0f);
	EXPECT_EQ((uint8_t)EtbState::Paused, etb.state);
	EXPECT_FLOAT_EQ(0, engine->outputChannels.etb1DutyCycle);

	// control resumes: the driven duty is reported
	engineConfiguration->pauseEtbControl = false;
	EXPECT_CALL(motor, enable());
	EXPECT_CALL(motor, set(0.25f));
	etb.setOutput(25.0f);
	EXPECT_FLOAT_EQ(25, engine->outputChannels.etb1DutyCycle);

	// no valid output
	etb.setOutput(unexpected);
	EXPECT_FLOAT_EQ(0, engine->outputChannels.etb1DutyCycle);

	// same in limp mode
	engineConfiguration->pauseEtbControl = false;
	getLimpManager()->fatalError();
	etb.setOutput(40.0f);
	EXPECT_EQ((uint8_t)EtbState::LimpProhibited, etb.state);
	EXPECT_FLOAT_EQ(0, engine->outputChannels.etb1DutyCycle);
}

TEST(etb, closedLoopPid) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	pid_s pid = {};
	pid.pFactor = 5;
	pid.maxValue = 75;
	pid.minValue = -60;

	// Must have TPS & PPS initialized for ETB setup
	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);

	EtbController etb;
	etb.init(DC_Throttle1, nullptr, &pid, nullptr);

	// Disable autotune for now
	engine->etbAutoTune = false;

	// Setpoint greater than actual, should be positive output
	EXPECT_FLOAT_EQ(etb.getClosedLoop(50, 40).value_or(-1), 50);
	// Likewise but negative
	EXPECT_FLOAT_EQ(etb.getClosedLoop(50, 52).value_or(-1), -10);

	// Test PID limiting
	EXPECT_FLOAT_EQ(etb.getClosedLoop(50, 70).value_or(-1), -60);
	EXPECT_FLOAT_EQ(etb.getClosedLoop(50, 30).value_or(-1), 75);
}

TEST(etb, jamDetection) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	MockIgnitionController ignController;

	EXPECT_CALL(ignController, getIgnState).WillRepeatedly(Return(true));

	// This only works when the ignition is on!
	engine->module<IgnitionController>().set(&ignController);

	// Must have TPS & PPS initialized for ETB setup
	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);

	// Limit of 5%, 1 second
	engineConfiguration->etbJamDetectThreshold = 5;
	engineConfiguration->etbJamTimeout = 1;

	EtbController etb;
	etb.init(DC_Throttle1, nullptr, nullptr, nullptr);

	setTimeNowUs(0);

	// Reset timer while under error limit
	etb.checkJam(10, 14);
	EXPECT_EQ(etb.jamTimer, 0);
	EXPECT_FALSE(etb.jamDetected);

	// Start a jam
	etb.checkJam(10, 16);

	// Just under time limit, no jam yet
	setTimeNowUs(0.9e6);
	etb.checkJam(10, 16);
	EXPECT_NEAR(etb.jamTimer, 0.9f, 1e-3);
	EXPECT_FALSE(etb.jamDetected);

	// Above the time limit, jam detected!
	setTimeNowUs(1.1e6);
	etb.checkJam(10, 16);
	EXPECT_TRUE(etb.jamDetected);
}

// A DC motor used for something other than a throttle (wastegate, idle valve) is disabled when
// there is no valid output, for example with position feedback lost. Throttle pause and limp
// do not apply to it.
TEST(etb, dcWastegateDisabledWithInvalidOutput) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	StrictMock<MockMotor> motor;

	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);

	EtbController etb;
	etb.init(DC_Wastegate, &motor, nullptr, nullptr);

	::testing::InSequence sequence;
	EXPECT_CALL(motor, disable(_));
	etb.setOutput(unexpected);
	EXPECT_EQ((uint8_t)EtbState::NoOutput, etb.state);

	// a valid output is driven again, even with throttle control paused and limp active
	engineConfiguration->pauseEtbControl = true;
	getLimpManager()->fatalError();
	EXPECT_CALL(motor, enable());
	EXPECT_CALL(motor, set(0.25f));
	etb.setOutput(25.0f);
	EXPECT_EQ((uint8_t)EtbState::NotEbt, etb.state);

	EXPECT_CALL(motor, disable(_));
	etb.setOutput(UnexpectedCode::Timeout);
	EXPECT_EQ((uint8_t)EtbState::NoOutput, etb.state);
}

TEST(etb, wastegateEngineStoppedCutoffIsOptional) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	StrictMock<MockMotor> motor;
	pid_s pid = {};
	pid.pFactor = 1;
	pid.minValue = -100;
	pid.maxValue = 100;
	setLinearCurve(config->dcWastegateBiasValues, 0, 0);
	Sensor::setMockValue(SensorType::WastegatePosition, 40);
	Sensor::setMockValue(SensorType::Rpm, 0);
	setTimeNowUs(2'000'000);

	EtbController etb;
	etb.init(DC_Wastegate, &motor, &pid, nullptr);
	etb.setWastegatePosition(70);

	::testing::InSequence sequence;
	EXPECT_CALL(motor, enable());
	EXPECT_CALL(motor, set(::testing::FloatEq(0.3f)));
	etb.update();

	engineConfiguration->disableEwgWhenEngineStopped = true;
	EXPECT_CALL(motor, disable(_));
	etb.update();

	Sensor::setMockValue(SensorType::Rpm, 1000);
	EXPECT_CALL(motor, enable());
	EXPECT_CALL(motor, set(::testing::FloatEq(0.3f)));
	etb.update();
}

// Time spent not commanding the throttle (paused, disabled with the engine stopped, autotune)
// is not jam time: once control resumes, a jam needs the position error to last for the timeout.
TEST(etb, jamTimerRestartsAfterThrottleWasNotCommanded) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	MockIgnitionController ignController;
	EXPECT_CALL(ignController, getIgnState).WillRepeatedly(Return(true));
	engine->module<IgnitionController>().set(&ignController);

	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);

	// Limit of 5%, 1 second
	engineConfiguration->etbJamDetectThreshold = 5;
	engineConfiguration->etbJamTimeout = 1;

	::testing::NiceMock<MockMotor> motor;
	EtbController etb;
	etb.init(DC_Throttle1, &motor, nullptr, nullptr);

	setTimeNowUs(0);
	// commanded and on target
	etb.checkJam(10, 10);
	EXPECT_FALSE(etb.jamDetected);

	// ten seconds paused: the plate rests at its default position, away from the target,
	// while the control loop keeps running
	engineConfiguration->pauseEtbControl = true;
	for (int ms = 0; ms <= 10000; ms += 10) {
		setTimeNowUs(ms * 1000);
		etb.checkJam(10, 16);
		etb.setOutput(25.0f);
	}
	EXPECT_FALSE(etb.jamDetected);
	EXPECT_EQ((uint8_t)EtbState::Paused, etb.state);
	EXPECT_EQ(etb.jamTimer, 0);

	// control resumes: the first sample with an error is not a jam
	engineConfiguration->pauseEtbControl = false;
	etb.checkJam(10, 16);
	EXPECT_FALSE(etb.jamDetected);

	// 0.9 second with the error, not yet
	setTimeNowUs(10.9e6);
	etb.checkJam(10, 16);
	EXPECT_FALSE(etb.jamDetected);

	// the error lasted for the timeout: jammed
	setTimeNowUs(11.1e6);
	etb.checkJam(10, 16);
	EXPECT_TRUE(etb.jamDetected);

	// the limp manager now keeps the throttle disabled; the indicator stays on
	etb.setOutput(25.0f);
	EXPECT_EQ((uint8_t)EtbState::LimpProhibited, etb.state);
	etb.checkJam(10, 16);
	EXPECT_TRUE(etb.jamDetected);
}

TEST(etb, openLoopThrottle) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	// Redundant TPS & accelerator pedal required for init
	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0, true);

	EtbController etb;
	etb.init(DC_Throttle1, nullptr, nullptr, nullptr);

	// Map [0, 100] -> [-50, 50]
	setLinearCurve(config->etbBiasBins, 0, 100);
	setLinearCurve(config->etbBiasValues, -50, 50);

	EXPECT_NEAR(-50, etb.getOpenLoop(0).value_or(-1), EPS4D);
	EXPECT_NEAR(-25, etb.getOpenLoop(25).value_or(-1), EPS4D);
	EXPECT_NEAR(0, etb.getOpenLoop(50).value_or(-1), EPS4D);
	EXPECT_NEAR(25, etb.getOpenLoop(75).value_or(-1), EPS4D);
	EXPECT_NEAR(50, etb.getOpenLoop(100).value_or(-1), EPS4D);
}

TEST(etb, openLoopDCWastegate) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	// Redundant TPS & accelerator pedal required for init
	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0, true);

	EtbController etb;
	etb.init(DC_Wastegate, nullptr, nullptr, nullptr);

	// Map [0, 100] -> [-50, 50]
	setLinearCurve(config->dcWastegateBiasBins, 0, 100);
	setLinearCurve(config->dcWastegateBiasValues, -50, 50);

	EXPECT_NEAR(-50, etb.getOpenLoop(0).value_or(-1), EPS2D);
	EXPECT_NEAR(-24.48, etb.getOpenLoop(25).value_or(-1), EPS2D);
	EXPECT_NEAR(0.47, etb.getOpenLoop(50).value_or(-1), EPS2D);
	EXPECT_NEAR(25.51, etb.getOpenLoop(75).value_or(-1), EPS2D);
	EXPECT_NEAR(50, etb.getOpenLoop(100).value_or(-1), EPS2D);
}

TEST(etb, openLoopNonThrottle) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	// Redundant TPS & accelerator pedal required for init
	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0, true);

	EtbController etb;
	etb.init(DC_IdleValve, nullptr, nullptr, nullptr);

	// Map [0, 100] -> [-50, 50]
	setLinearCurve(config->etbBiasBins, 0, 100);
	setLinearCurve(config->etbBiasValues, -50, 50);

	// Should all return 0, as non-throttles don't use open loop table
	EXPECT_EQ(0, etb.getOpenLoop(0).value_or(-1));
	EXPECT_EQ(0, etb.getOpenLoop(25).value_or(-1));
	EXPECT_EQ(0, etb.getOpenLoop(50).value_or(-1));
	EXPECT_EQ(0, etb.getOpenLoop(75).value_or(-1));
	EXPECT_EQ(0, etb.getOpenLoop(100).value_or(-1));
}

TEST(etb, tractionControlEtbDrop) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	setTable(engineConfiguration->tractionControlEtbDrop, -10);
	setLinearCurve(engineConfiguration->tractionControlSlipBins, /*from*/0.9f, /*to*/1.2f, 0.05f);
	setLinearCurve(engineConfiguration->tractionControlSpeedBins, /*from*/10, /*to*/120, 5);

	// Mock pedal map that's just passthru pedal -> target
	StrictMock<MockVp3d> pedalMap;
	EXPECT_CALL(pedalMap, getValue(_, _))
		.WillRepeatedly([](float xRpm, float y) {
			return y;
		});

	// Must have TPS & PPS initialized for ETB setup
	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);

	EtbController1 etb;
	etb.init(DC_Throttle1, nullptr, nullptr, &pedalMap);

	Sensor::setMockValue(SensorType::AcceleratorPedal, 47, true);
	EXPECT_EQ(37, etb.getSetpoint().value_or(-1));

	// test correct X/Y on table
	Sensor::setMockValue(SensorType::VehicleSpeed, 40.0);
	Sensor::setMockValue(SensorType::WheelSlipRatio, 0.9f);

	engineConfiguration->tractionControlEtbDrop[0][0] = -15;
	engineConfiguration->tractionControlEtbDrop[0][1] = -15;

	size_t lastYIndex = TRACTION_CONTROL_ETB_DROP_SLIP_SIZE - 1;
	size_t lastXIndex = TRACTION_CONTROL_ETB_DROP_SPEED_SIZE - 1;

	engineConfiguration->tractionControlEtbDrop[lastYIndex - 1][lastXIndex - 1] = 15;
	engineConfiguration->tractionControlEtbDrop[lastYIndex][lastXIndex] = 15;

	// we expect here that the first values are 37, and the last on the rigth side of the table are 62

	EXPECT_EQ(37, etb.getSetpoint().value_or(-1));

	Sensor::setMockValue(SensorType::VehicleSpeed, 120.0);
	Sensor::setMockValue(SensorType::WheelSlipRatio, 1.2f);

	EXPECT_EQ(62, etb.getSetpoint().value_or(-1));
}

// Mock sensors report zero raw voltage, so open and closed captures are identical:
// the throttle "did not move".
TEST(etb, autoCalibrateNoMovement) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	Sensor::setMockValue(SensorType::AcceleratorPedal, 0.0f, true);
	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);

	// the real controller implements auto calibration; drive it with a mock motor
	initElectronicThrottle();
	IEtbController* dut = engine->etbControllers[0];
	ASSERT_NE(nullptr, dut);

	StrictMock<MockMotor> motor;
	ASSERT_TRUE(dut->init(DC_Throttle1, &motor, &engineConfiguration->etb, nullptr));

	engineConfiguration->tpsMin = 111;
	engineConfiguration->tpsMax = 999;

	etbAutocal(DC_Throttle1, /*reportToTs*/false);

	// Start: drive open
	EXPECT_CALL(motor, set(0.5f)).WillOnce(Return(true));
	EXPECT_CALL(motor, enable());
	dut->update();

	// Open -> drive closed
	advanceTimeUs(1100000);
	EXPECT_CALL(motor, set(-0.5f)).WillOnce(Return(true));
	dut->update();

	// Close -> evaluate result
	advanceTimeUs(1100000);
	EXPECT_CALL(motor, disable(_));
	EXPECT_NO_FATAL_ERROR(dut->update());

	// soft error: reported as a warning, firmware keeps running
	EXPECT_FALSE(hasFirmwareError());
	EXPECT_TRUE(engine->engineState.warnings.isWarningNow(ObdCode::OBD_TPS_Configuration));

	// calibration is not applied
	EXPECT_EQ(111, engineConfiguration->tpsMin);
	EXPECT_EQ(999, engineConfiguration->tpsMax);

	// do not leave the mock motor in the static controller
	resetElectronicThrottleForUnitTest();
}

// TunerStudio shows these tables with speed as X (columns) and slip as Y (rows), i.e. [slip][speed]
TEST(etb, tractionControlEtbDropAxes) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	setLinearCurve(engineConfiguration->tractionControlSlipBins, /*from*/0.9f, /*to*/1.2f, 0.05f);
	setLinearCurve(engineConfiguration->tractionControlSpeedBins, /*from*/10, /*to*/120, 5);
	setTable(engineConfiguration->tractionControlEtbDrop, 0);
	// high slip at low speed
	engineConfiguration->tractionControlEtbDrop[TRACTION_CONTROL_ETB_DROP_SLIP_SIZE - 1][0] = -20;

	StrictMock<MockVp3d> pedalMap;
	EXPECT_CALL(pedalMap, getValue(_, _))
		.WillRepeatedly([](float /*xRpm*/, float y) {
			return y;
		});

	Sensor::setMockValue(SensorType::Tps1Primary, 0);
	Sensor::setMockValue(SensorType::Tps1, 0.0f, true);
	Sensor::setMockValue(SensorType::AcceleratorPedal, 47, true);

	EtbController1 etb;
	etb.init(DC_Throttle1, nullptr, nullptr, &pedalMap);

	// FIXME: axes are swapped, the drop is not applied at high slip and low speed...
	Sensor::setMockValue(SensorType::VehicleSpeed, 10);
	Sensor::setMockValue(SensorType::WheelSlipRatio, 1.2f);
	EXPECT_EQ(47, etb.getSetpoint().value_or(-1));

	// ...but is applied without slip at high speed
	Sensor::setMockValue(SensorType::VehicleSpeed, 120);
	Sensor::setMockValue(SensorType::WheelSlipRatio, 0.9f);
	EXPECT_EQ(27, etb.getSetpoint().value_or(-1));
}
