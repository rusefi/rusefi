//
// Created by FDSoftware on 10/04/25.
//

#include "pch.h"
#include "ignition_state.h"
#include "defaults.h"

using ::testing::_;

TEST(ignition_state, idleAdvanceCurveHasDefaultRpmAxis) {
  EngineTestHelper eth(engine_type_e::TEST_ENGINE);

  EXPECT_EQ(500, config->idleAdvanceBins[0]);
  EXPECT_EQ(1200, config->idleAdvanceBins[IDLE_ADVANCE_CURVE_SIZE - 1]);
  EXPECT_TRUE(ensureArrayIsAscending("Idle timing", config->idleAdvanceBins));
}

TEST(ignition_state, optionalTableAxesHaveDefaults) {
  EngineTestHelper eth(engine_type_e::TEST_ENGINE);

  EXPECT_TRUE(ensureArrayIsAscending("Idle VE RPM", config->idleVeRpmBins));
  EXPECT_EQ(600, config->idleVeRpmBins[0]);
  EXPECT_EQ(1200, config->idleVeRpmBins[IDLE_VE_SIZE_RPM - 1]);
  EXPECT_TRUE(ensureArrayIsAscending("Idle VE Load", config->idleVeLoadBins));
  EXPECT_EQ(20, config->idleVeLoadBins[0]);
  EXPECT_EQ(50, config->idleVeLoadBins[IDLE_VE_SIZE - 1]);

  EXPECT_TRUE(ensureArrayIsAscending("airmass to timing", engineConfiguration->airmassToTimingBins));
  EXPECT_EQ(-28, engineConfiguration->airmassToTimingBins[0]);
  EXPECT_EQ(28, engineConfiguration->airmassToTimingBins[7]);

  EXPECT_TRUE(ensureArrayIsAscending("ALS ign skip RPM", config->alsIgnSkiprpmBins));
  EXPECT_TRUE(ensureArrayIsAscending("ALS ign skip load", config->alsIgnSkipLoadBins));
  EXPECT_EQ(2, config->alsIgnSkipLoadBins[0]);
  EXPECT_EQ(10, config->alsIgnSkipLoadBins[ALS_SIZE - 1]);
}

TEST(ignition_state, getRunningAdvanceSimple) {
  EngineTestHelper eth(engine_type_e::TEST_ENGINE);
  const float rpm = 4500;
  const float load = 50;

  setWholeTimingTable(10);
  initIgnitionAdvanceControl();

  // invalid load, should return NAN
  auto correction = getRunningAdvance(rpm, NAN);
  EXPECT_TRUE(std::isnan(correction));

  // valid load, all secondary conditions off == 10°
  Sensor::setMockValue(SensorType::Clt, 35);
  Sensor::setMockValue(SensorType::VehicleSpeed, 50);
  Sensor::setMockValue(SensorType::WheelSlipRatio, 0);

  // coverage on: test_ignition_angle_advance.cpp
  engineConfiguration->launchControlEnabled = false;
  // to cover: (on test_antilag.cpp)
  engineConfiguration->antiLagEnabled = false;
  // coverage on: test_shift_torque_reduction_spark_skip_ratio.cpp
  engineConfiguration->torqueReductionEnabled = false;
  // coverage on: test_nitrous_ignition_retard.cpp
  engineConfiguration->nitrousControlEnabled = false;
  // to cover (this same file)
  engineConfiguration->useSeparateAdvanceForIdle = false;

  correction = getRunningAdvance(rpm, load);
  EXPECT_NEAR(10, getRunningAdvance(rpm, load), EPS2D);
}

struct MockIdle : public MockIdleController {
  bool isIdling = true;

  bool isIdlingOrTaper() const override {
    return isIdling;
  }
};

TEST(ignition_state, getRunningAdvanceIdleTable) {
  EngineTestHelper eth(engine_type_e::TEST_ENGINE);
  const float rpm = 900;
  const float load = 30;
  setWholeTimingTable(10);
  setArrayValues(config->idleAdvance, 5);

  MockIdle idler;
  engine->engineModules.get<IdleController>().set(&idler);

  Sensor::setMockValue(SensorType::DriverThrottleIntent, 0);

  engineConfiguration->useSeparateAdvanceForIdle = true;
  engineConfiguration->idlePidDeactivationTpsThreshold = 2;

  // no TPS === running advance
  EXPECT_NEAR(10, getRunningAdvance(rpm, load), EPS2D);

  idler.isIdling = true;
  EXPECT_TRUE(engine->module<IdleController>()->isIdlingOrTaper());

  // 0% of idle threshold -> idle table
  Sensor::setMockValue(SensorType::DriverThrottleIntent, 0.001f);
  EXPECT_NEAR(5, getRunningAdvance(rpm, load), EPS2D);

  // 50% of idle threshold -> idle table
  Sensor::setMockValue(SensorType::DriverThrottleIntent, 1);
  EXPECT_NEAR(5, getRunningAdvance(rpm, load), EPS2D);

  // 75% of idle threshold -> idle table
  Sensor::setMockValue(SensorType::DriverThrottleIntent, 1.5);
  EXPECT_NEAR(7.5, getRunningAdvance(rpm, load), EPS2D);

  // idle threshold -> normal table
  Sensor::setMockValue(SensorType::DriverThrottleIntent, 2);
  EXPECT_NEAR(10, getRunningAdvance(rpm, load), EPS2D);
}

TEST(ignition_state, getRunningAdvanceTractionDrop) {
  EngineTestHelper eth(engine_type_e::TEST_ENGINE);
  engineConfiguration->torqueReductionEnabled = true;
  const float rpm = 4500;
  const float load = 50;

  setWholeTimingTable(10);
  initIgnitionAdvanceControl();

  Sensor::setMockValue(SensorType::Clt, 35);
  setTable(engineConfiguration->tractionControlTimingDrop, 0);
  engineConfiguration->tractionControlTimingDrop[0][0] = -15;
  engineConfiguration->tractionControlTimingDrop[0][1] = -15;

  size_t lastYIndex = TRACTION_CONTROL_ETB_DROP_SLIP_SIZE - 1;
  size_t lastXIndex = TRACTION_CONTROL_ETB_DROP_SPEED_SIZE - 1;

  engineConfiguration->tractionControlTimingDrop[lastYIndex - 1][lastXIndex - 1] = 15;
  engineConfiguration->tractionControlTimingDrop[lastYIndex][lastXIndex] = 15;

  // test correct X/Y on table
  // we expect here that the first values are -5 (10° base - 15° from traction table),
  // and the last on the rigth side of the table are 25 (10° base + 15° from traction table)

  Sensor::setMockValue(SensorType::VehicleSpeed, 10.0);
  Sensor::setMockValue(SensorType::WheelSlipRatio, 0);
  EXPECT_NEAR(-5, getRunningAdvance(rpm, load), EPS2D);

  Sensor::setMockValue(SensorType::VehicleSpeed, 120.0);
  Sensor::setMockValue(SensorType::WheelSlipRatio, 1.2f);
  EXPECT_NEAR(25, getRunningAdvance(rpm, load), EPS2D);
}

TEST(ignition_state, getRunningAdvanceTractionSparkSkip) {
  EngineTestHelper eth(engine_type_e::TEST_ENGINE);
  engineConfiguration->torqueReductionEnabled = true;
  const float rpm = 4500;
  const float load = 50;

  setWholeTimingTable(10);
  initIgnitionAdvanceControl();

  // invalid load, should return NAN
  auto correction = getRunningAdvance(rpm, NAN);
  EXPECT_TRUE(std::isnan(correction));

  // valid load, all secondary conditions off == 10°
  Sensor::setMockValue(SensorType::Clt, 35);
  setTable(engineConfiguration->tractionControlIgnitionSkip, 5);
  engineConfiguration->tractionControlIgnitionSkip[0][0] = 0;
  engineConfiguration->tractionControlIgnitionSkip[0][1] = 0;

  size_t lastYIndex = TRACTION_CONTROL_ETB_DROP_SLIP_SIZE - 1;
  size_t lastXIndex = TRACTION_CONTROL_ETB_DROP_SPEED_SIZE - 1;

  engineConfiguration->tractionControlIgnitionSkip[lastYIndex - 1][lastXIndex - 1] = 50;
  engineConfiguration->tractionControlIgnitionSkip[lastYIndex][lastXIndex] = 50;

  // test correct X/Y on table
  // we expect here that the first values are 0, and the last on the rigth side of the table are 50
  Sensor::setMockValue(SensorType::VehicleSpeed, 10.0);
  Sensor::setMockValue(SensorType::WheelSlipRatio, 0);
  getRunningAdvance(rpm, load);
  EXPECT_NEAR(0, engine->engineState.tractionControlSparkSkip, EPS2D);

  Sensor::setMockValue(SensorType::VehicleSpeed, 120.0);
  Sensor::setMockValue(SensorType::WheelSlipRatio, 1.2f);
  getRunningAdvance(rpm, load);
  EXPECT_NEAR(50, engine->engineState.tractionControlSparkSkip, EPS2D);
}

TEST(ignition_state, tsAdvanceIndicators) {
  EngineTestHelper eth(engine_type_e::TEST_ENGINE);
  const float rpm = 900;
  const float load = 30;
  setWholeTimingTable(10);
  setArrayValues(config->idleAdvance, 5);

  MockIdle idler;
  engine->engineModules.get<IdleController>().set(&idler);

  Sensor::setMockValue(SensorType::DriverThrottleIntent, 0);

  engineConfiguration->useSeparateAdvanceForIdle = true;
  engineConfiguration->idlePidDeactivationTpsThreshold = 2;

  idler.isIdling = true;
  EXPECT_TRUE(engine->module<IdleController>()->isIdlingOrTaper());

  // 0% of idle threshold -> idle table
  Sensor::setMockValue(SensorType::DriverThrottleIntent, 0.001f);
  EXPECT_NEAR(5, getRunningAdvance(rpm, load), EPS2D);
  EXPECT_EQ(-1, engine->ignitionState.rpmForIgnitionTableDot);
  EXPECT_EQ(-1, engine->ignitionState.loadForIgnitionTableDot);
  EXPECT_EQ(rpm, engine->ignitionState.rpmForIgnitionIdleTableDot);

  // Coasting uses idle timing but keeps the running table indicator.
  idler.isIdling = false;
  EXPECT_CALL(idler, isCoastingAdvance())
    .WillOnce(testing::Return(true))
    .WillOnce(testing::Return(false));
  EXPECT_NEAR(5, getRunningAdvance(rpm, load), EPS2D);
  EXPECT_EQ(rpm, engine->ignitionState.rpmForIgnitionTableDot);
  EXPECT_EQ(load, engine->ignitionState.loadForIgnitionTableDot);
  EXPECT_EQ(-1, engine->ignitionState.rpmForIgnitionIdleTableDot);

  // idle threshold -> normal table
  Sensor::setMockValue(SensorType::DriverThrottleIntent, 2);
  EXPECT_NEAR(10, getRunningAdvance(rpm, load), EPS2D);
  EXPECT_EQ(rpm, engine->ignitionState.rpmForIgnitionTableDot);
  EXPECT_EQ(load, engine->ignitionState.loadForIgnitionTableDot);
  EXPECT_EQ(-1, engine->ignitionState.rpmForIgnitionIdleTableDot);
}

TEST(ignition_state, secondIgnitionTablePin) {
  EngineTestHelper eth(engine_type_e::TEST_ENGINE);
  const float rpm = 4500;
  const float load = 50;

  setWholeTimingTable(10);
  setTable(secondTablesGetState()->secondIgnitionTable, 30);
  initIgnitionAdvanceControl();

  Sensor::setMockValue(SensorType::Clt, 35);
  Sensor::setMockValue(SensorType::VehicleSpeed, 0);
  Sensor::setMockValue(SensorType::WheelSlipRatio, 0);
  engineConfiguration->launchControlEnabled = false;
  engineConfiguration->antiLagEnabled = false;
  engineConfiguration->torqueReductionEnabled = false;
  engineConfiguration->nitrousControlEnabled = false;
  engineConfiguration->useSeparateAdvanceForIdle = false;

  secondTablesGetState()->secondIgnitionTableInput = Gpio::A0;

  // Pin HIGH -> second table
  setMockState(Gpio::A0, true);
  EXPECT_NEAR(30, getRunningAdvance(rpm, load), EPS2D);

  // Pin LOW -> primary table
  setMockState(Gpio::A0, false);
  EXPECT_NEAR(10, getRunningAdvance(rpm, load), EPS2D);

  // No pin configured -> primary table
  secondTablesGetState()->secondIgnitionTableInput = Gpio::Unassigned;
  EXPECT_NEAR(10, getRunningAdvance(rpm, load), EPS2D);
}

TEST(ignition_state, secondIgnitionTableBlend) {
  EngineTestHelper eth(engine_type_e::TEST_ENGINE);
  constexpr float rpm = 4500;
  constexpr float load = 50;

  setWholeTimingTable(10);
  setTable(secondTablesGetState()->secondIgnitionTable, 30);
  initIgnitionAdvanceControl();

  Sensor::setMockValue(SensorType::Clt, 35);
  Sensor::setMockValue(SensorType::VehicleSpeed, 0);
  Sensor::setMockValue(SensorType::WheelSlipRatio, 0);
  engineConfiguration->launchControlEnabled = false;
  engineConfiguration->antiLagEnabled = false;
  engineConfiguration->torqueReductionEnabled = false;
  engineConfiguration->nitrousControlEnabled = false;
  engineConfiguration->useSeparateAdvanceForIdle = false;

  secondTablesGetState()->secondIgnitionTableInput = Gpio::Unassigned; // no pin, blend controls it

  // Configure blend: TPS controls blend, 0% TPS -> 0% blend, 100% TPS -> 100% blend
  secondTablesGetState()->secondIgnitionBlendParameter = GPPWM_Tps;
  setLinearCurve(secondTablesGetState()->secondIgnitionBlendBins, 0, 100, 1);
  setLinearCurve(secondTablesGetState()->secondIgnitionBlendValues, 0, 100, 1);

  // TPS = 0 -> 0% blend -> primary table (10 deg)
  Sensor::setMockValue(SensorType::Tps1, 0);
  EXPECT_NEAR(10, getRunningAdvance(rpm, load), EPS2D);

  // TPS = 50 -> 50% blend -> midpoint between 10 and 30 = 20 deg
  Sensor::setMockValue(SensorType::Tps1, 50);
  EXPECT_NEAR(20, getRunningAdvance(rpm, load), EPS2D);

  // TPS = 100 -> 100% blend -> fully switched (30 deg)
  Sensor::setMockValue(SensorType::Tps1, 100);
  EXPECT_NEAR(30, getRunningAdvance(rpm, load), EPS2D);

  // Pin takes priority over blend when active
  secondTablesGetState()->secondIgnitionTableInput = Gpio::A0;
  setMockState(Gpio::A0, true);
  Sensor::setMockValue(SensorType::Tps1, 0); // blend would give primary, but pin forces switch
  EXPECT_NEAR(30, getRunningAdvance(rpm, load), EPS2D);
}

TEST(ignition_state, testCrankingAdvance) {
  EngineTestHelper eth(engine_type_e::TEST_ENGINE);
  constexpr float rpm = 100;
  constexpr float load = 10;

  engineConfiguration->useSeparateAdvanceForCranking = false;

  Sensor::setMockValue(SensorType::Clt, 35);
  Sensor::setMockValue(SensorType::VehicleSpeed, 0);
  Sensor::setMockValue(SensorType::WheelSlipRatio, 0);

  setWholeTimingTable(10);
  initIgnitionAdvanceControl();

  engine->rpmCalculator.setRpmValue(rpm);

  // Using getState instead of isCranking to make failure more informative
	EXPECT_EQ(CRANKING, engine->rpmCalculator.getState());

  EXPECT_EQ(rpm, engine->rpmCalculator.getMinCrankingRpm());

  engine->rpmCalculator.setRpmValue(0);

	EXPECT_EQ(STOPPED, engine->rpmCalculator.getState());

  engine->rpmCalculator.setRpmValue(rpm + 10);

	EXPECT_EQ(CRANKING, engine->rpmCalculator.getState());

  EXPECT_EQ(rpm + 10, engine->rpmCalculator.getMinCrankingRpm());

  const auto correction = getCrankingAdvance(rpm, load);
  EXPECT_NEAR(6, correction, EPS2D);
}

TEST(ignition_state, dwellMapDefaultsAndRepair) {
  EngineTestHelper eth(engine_type_e::TEST_ENGINE);

  auto checkDefaults = [] {
    EXPECT_EQ(30, config->dwellMapBins[0]);
    EXPECT_EQ(150, config->dwellMapBins[DWELL_CURVE_SIZE - 1]);
    EXPECT_TRUE(ensureArrayIsAscending("Dwell MAP", config->dwellMapBins));
    for (auto value : config->dwellMapValues) {
      EXPECT_EQ(100, value);
    }
  };
  checkDefaults();

  config->dwellMapBins[0] = 20;
  config->dwellMapValues[0] = 1275;
  applyDefaultsOrFixAfterBurn(nullptr);
  EXPECT_EQ(20, config->dwellMapBins[0]);
  EXPECT_EQ(1275, config->dwellMapValues[0]);

  config->dwellMapBins[DWELL_CURVE_SIZE - 1] = 0;
  EXPECT_TRUE(applyDefaultsOrFixAfterBurn(nullptr));
  checkDefaults();
}

TEST(ignition_state, dwellMapAdjustment) {
  EngineTestHelper eth(engine_type_e::TEST_ENGINE);
  setArrayValues(config->sparkDwellValues, 4);
  setArrayValues(config->dwellVoltageCorrValues, 1.2f);
  config->dwellMapBins[0] = 20;
  config->dwellMapBins[1] = 40;
  config->dwellMapValues[0] = 80;
  config->dwellMapValues[DWELL_CURVE_SIZE - 1] = 300;

  Sensor::setMockValue(SensorType::Map, 30);
  engine->ignitionState.updateDwell(3000, false);
  EXPECT_NEAR(4.32, engine->ignitionState.getDwell(), EPS2D);

  Sensor::setMockValue(SensorType::Map, 180);
  engine->ignitionState.updateDwell(3000, false);
  EXPECT_NEAR(14.4, engine->ignitionState.getDwell(), EPS2D);

  engine->ignitionState.updateDwell(200, true);
  EXPECT_NEAR(engineConfiguration->ignitionDwellForCrankingMs, engine->ignitionState.getDwell(), EPS2D);

  Sensor::setInvalidMockValue(SensorType::Map);
  engine->ignitionState.updateDwell(3000, false);
  EXPECT_NEAR(4.8, engine->ignitionState.getDwell(), EPS2D);
}

TEST(ignition_state, getSparkDwellTableAndVoltageCorrection) {
  EngineTestHelper eth(engine_type_e::TEST_ENGINE);

  for (int i = 0; i < DWELL_CURVE_SIZE; i++) {
    config->sparkDwellRpmBins[i] = 1000 * i;
    config->sparkDwellValues[i] = 2 + i;
    config->dwellVoltageCorrVoltBins[i] = 8 + i;
    config->dwellVoltageCorrValues[i] = 0.8f + 0.1f * i;
  }

  // rpm=3000 lands exactly on bin index 3 -> base dwell 5ms
  // 11V lands exactly on bin index 3 -> correction 1.1x
  Sensor::setMockValue(SensorType::BatteryVoltage, 11);
  engine->ignitionState.updateDwell(3000, false);
  EXPECT_NEAR(5.5, engine->ignitionState.getDwell(), EPS2D);

  // an all-zero correction table is treated as "no correction" (1x) for backwards compat
  setArrayValues(config->dwellVoltageCorrValues, 0);
  engine->ignitionState.updateDwell(3000, false);
  EXPECT_NEAR(5, engine->ignitionState.getDwell(), EPS2D);

  Sensor::setMockValue(SensorType::Map, 150);
  setArrayValues(config->dwellMapValues, 125);
  // Duty mode (for Ford TFI modules) bypasses the table/voltage-correction
  // calculation above entirely, computing dwell as a fixed percentage of the
  // inter-spark interval instead.
  engineConfiguration->ignitionMode = IM_WASTED_SPARK;
  engineConfiguration->dwellDutyModeEnabled = true;
  engineConfiguration->dwellDutyPercent = 50;

  // engine cycle @3000rpm = 40ms, 2 sparks per cycle (wasted spark) -> 20ms interval, 50% = 10ms
  engine->ignitionState.updateDwell(3000, false);
  EXPECT_NEAR(10, engine->ignitionState.getDwell(), EPS2D);

  // duty mode ignores battery voltage correction entirely
  Sensor::setMockValue(SensorType::BatteryVoltage, 8);
  engine->ignitionState.updateDwell(3000, false);
  EXPECT_NEAR(10, engine->ignitionState.getDwell(), EPS2D);
}

// TunerStudio shows these tables with speed as X (columns) and slip as Y (rows), i.e. [slip][speed]
TEST(ignition_state, tractionControlTableAxes) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setWholeTimingTable(10);
	initIgnitionAdvanceControl();
	Sensor::setMockValue(SensorType::Clt, 35);

	setLinearCurve(engineConfiguration->tractionControlSlipBins, /*from*/0.9f, /*to*/1.2f, 0.05f);
	setLinearCurve(engineConfiguration->tractionControlSpeedBins, /*from*/10, /*to*/120, 5);
	setTable(engineConfiguration->tractionControlTimingDrop, 0);
	setTable(engineConfiguration->tractionControlIgnitionSkip, 0);
	// high slip at low speed
	engineConfiguration->tractionControlTimingDrop[TRACTION_CONTROL_ETB_DROP_SLIP_SIZE - 1][0] = -15;
	engineConfiguration->tractionControlIgnitionSkip[TRACTION_CONTROL_ETB_DROP_SLIP_SIZE - 1][0] = 50;

	// FIXME: axes are swapped, nothing is applied at high slip and low speed...
	Sensor::setMockValue(SensorType::VehicleSpeed, 10);
	Sensor::setMockValue(SensorType::WheelSlipRatio, 1.2f);
	getRunningAdvance(4500, 50);
	EXPECT_NEAR(0, engine->ignitionState.tractionAdvanceDrop, EPS2D);
	EXPECT_NEAR(0, engine->engineState.tractionControlSparkSkip, EPS2D);

	// ...but both are applied without slip at high speed
	Sensor::setMockValue(SensorType::VehicleSpeed, 120);
	Sensor::setMockValue(SensorType::WheelSlipRatio, 0.9f);
	getRunningAdvance(4500, 50);
	EXPECT_NEAR(-15, engine->ignitionState.tractionAdvanceDrop, EPS2D);
	EXPECT_NEAR(50, engine->engineState.tractionControlSparkSkip, EPS2D);
}
