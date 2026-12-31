#include "pch.h"
#include "engine_test_helper.h"
#include "torque_estimator.h"
#include "second_tables.h"
#include "value_lookup.h"
#include "live_data.h"
#include "tunerstudio.h"
#include "binary_mlg_logging.h"
#include "mlg_field.h"

TEST(TorqueEstimator, FirmwareAvailabilityAndTuneDefault) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	updateTunerStudioState();
	EXPECT_EQ(bool(EFI_TORQUE_ESTIMATOR), engineConfiguration->enableTorqueEstimator);
	EXPECT_EQ(!EFI_TORQUE_ESTIMATOR, engine->outputChannels.torqueEstimatorUnavailable);
}

#if EFI_TORQUE_ESTIMATOR
TEST(TorqueEstimator, TorqueLossDefaults) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	constexpr int rpm[] = { 800, 1500, 2500, 3500, 4500, 5500, 6500, 7500 };
	constexpr int warmLoss[] = { 25, 30, 36, 44, 53, 64, 76, 90 };
	constexpr int clt[] = { -40, -30, -20, -10, 0, 20, 40, 80 };
	constexpr int coldAdder[] = { 65, 48, 35, 28, 22, 12, 5, 0 };

	static_assert(TORQUE_LOSS_CURVE_SIZE == 8);
	for (int i = 0; i < TORQUE_LOSS_CURVE_SIZE; i++) {
		EXPECT_EQ(rpm[i], config->torqueLossRpmBins[i]);
		EXPECT_EQ(clt[i], config->coldFrictionCltBins[i]);
		EXPECT_FLOAT_EQ(warmLoss[i], TorqueEstimator::calcTorqueLoss(rpm[i], 80));
		EXPECT_FLOAT_EQ(25 + coldAdder[i], TorqueEstimator::calcTorqueLoss(800, clt[i]));
	}
}

TEST(TorqueEstimator, TorqueLossInterpolatesAndClampsBothCurves) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	// At 2000 RPM and 10 C the losses are 33 Nm and 17 Nm.
	EXPECT_FLOAT_EQ(50, TorqueEstimator::calcTorqueLoss(2000, 10));
	EXPECT_FLOAT_EQ(90, TorqueEstimator::calcTorqueLoss(500, -50));
	EXPECT_FLOAT_EQ(90, TorqueEstimator::calcTorqueLoss(8000, 100));

	config->torqueLossValues[1] = 32.5f;
	config->coldFrictionLossAdder[4] = 20.2f;
	EXPECT_FLOAT_EQ(52.7f, TorqueEstimator::calcTorqueLoss(1500, 0));
}

TEST(TorqueEstimator, AvailableTorqueIsIndependentOfLoadAndIgnition) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	auto& torque = *engine->module<TorqueEstimator>();
	auto* page = secondTablesGetState();
	setLinearCurve(page->torqueLoadBins, 0, 250, 1);
	setLinearCurve(page->torqueRpmBins, 1000, 6000, 1);
	setTable(page->torqueTable, 0);
	page->torqueTable[2][2] = 200;
	engineConfiguration->referenceMapForGenerator = 100;
	Sensor::setInvalidMockValue(SensorType::Map);
	Sensor::setMockValue(SensorType::Clt, 80);
	torque.updateBeforeIgnition(3000);
	EXPECT_FLOAT_EQ(0, torque.indicatedTorque);
	EXPECT_FLOAT_EQ(-40, torque.minimumAvailableTorque);
	EXPECT_FLOAT_EQ(160, torque.maximumAvailableTorque);

	Sensor::setMockValue(SensorType::Clt, 0);
	Sensor::setMockValue(SensorType::Map, 100);
	config->minimumTorqueValues[2] = -36.5f;
	torque.updateBeforeIgnition(3000);
	torque.updateAdjustedTorque(0.75f);
	EXPECT_FLOAT_EQ(88, torque.adjustedTorque);
	EXPECT_FLOAT_EQ(-40.25f, torque.minimumAvailableTorque);
	EXPECT_FLOAT_EQ(138, torque.maximumAvailableTorque);

	page->torqueTable[2][2] = 10;
	torque.updateBeforeIgnition(3000);
	EXPECT_FLOAT_EQ(0, torque.maximumAvailableTorque);
	engineConfiguration->referenceMapForGenerator = 0;
	torque.updateBeforeIgnition(3000);
	EXPECT_TRUE(std::isnan(torque.maximumAvailableTorque));
	Sensor::setInvalidMockValue(SensorType::Clt);
	torque.updateBeforeIgnition(800);
	EXPECT_FLOAT_EQ(0, torque.minimumAvailableTorque);
	config->minimumTorqueRpmBins[1] = 0;
	torque.updateBeforeIgnition(800);
	EXPECT_TRUE(std::isnan(torque.minimumAvailableTorque));
	EXPECT_TRUE(std::isnan(torque.maximumAvailableTorque));
	torque.updateBeforeIgnition(0);
	EXPECT_TRUE(std::isnan(torque.minimumAvailableTorque));
}

#if EFI_BOOST_CONTROL
TEST(TorqueEstimator, MaximumTorqueUsesFullDemandBoostAtCurrentRpm) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	auto& torque = *engine->module<TorqueEstimator>();
	auto* page = secondTablesGetState();
	copyArray(page->torqueLoadBins, { 40, 60, 80, 100, 120, 140 });
	setLinearCurve(page->torqueRpmBins, 1000, 6000, 1);
	setTable(page->torqueTable, 200);
	// At 2500 RPM the first two rows give 110 and 150 Nm, the last two 260 and 320 Nm.
	page->torqueTable[0][1] = 100;
	page->torqueTable[0][2] = 120;
	page->torqueTable[1][1] = 140;
	page->torqueTable[1][2] = 160;
	page->torqueTable[4][1] = 240;
	page->torqueTable[4][2] = 280;
	page->torqueTable[5][1] = 300;
	page->torqueTable[5][2] = 340;
	engineConfiguration->isBoostControlEnabled = true;
	engineConfiguration->boostType = CLOSED_LOOP;
	engineConfiguration->referenceMapForGenerator = 100;
	setLinearCurve(config->boostRpmBins, 1000, 8000, 1);
	setLinearCurve(config->boostClosedLoopLoadBins, 0, 140, 1);
	setTable(config->boostTableClosedLoop, 80);
	config->boostTableClosedLoop[5][1] = 140;
	config->boostTableClosedLoop[5][2] = 180;
	Sensor::setMockValue(SensorType::DriverThrottleIntent, 10);
	Sensor::setMockValue(SensorType::Clt, 80);
	Sensor::setMockValue(SensorType::Map, 160);
	Sensor::setMockValue(SensorType::Rpm, 2500);
	engine->engineState.periodicFastCallback();
	EXPECT_FLOAT_EQ(160, getOutputValueByName("maximumTorqueMap"));
	EXPECT_FLOAT_EQ(1, getOutputValueByName("maximumTorqueExtrapolated"));
	EXPECT_FLOAT_EQ(344, torque.maximumAvailableTorque); // 320 + 60 - 36
	EXPECT_TRUE(torque.maximumTorqueExtrapolated);
	EXPECT_FLOAT_EQ(320, torque.indicatedTorque); // live MAP lookup still clamps
	EXPECT_FLOAT_EQ(320, TorqueEstimator::getIndicatedTorque(160, 2500));

	torque.updateBeforeIgnition(3000);
	EXPECT_FLOAT_EQ(180, torque.maximumTorqueMap);
	EXPECT_FLOAT_EQ(420, torque.maximumAvailableTorque);

	// Only targets strictly outside the calibrated MAP axis require extrapolation.
	constexpr struct {
		int target;
		int expectedTorque;
		bool extrapolated;
	} points[] = { {140, 284, false}, {130, 254, false}, {40, 74, false}, {20, 34, true} };
	for (const auto& point : points) {
		setTable(config->boostTableClosedLoop, point.target);
		torque.updateBeforeIgnition(2500);
		EXPECT_FLOAT_EQ(point.expectedTorque, torque.maximumAvailableTorque);
		EXPECT_EQ(point.extrapolated, torque.maximumTorqueExtrapolated);
	}

	engineConfiguration->boostType = OPEN_LOOP;
	torque.updateBeforeIgnition(2500);
	EXPECT_FLOAT_EQ(100, torque.maximumTorqueMap);
	EXPECT_FLOAT_EQ(164, torque.maximumAvailableTorque);
	EXPECT_FALSE(torque.maximumTorqueExtrapolated);
	engineConfiguration->boostType = CLOSED_LOOP;
	engineConfiguration->isBoostControlEnabled = false;
	torque.updateBeforeIgnition(2500);
	EXPECT_FLOAT_EQ(164, torque.maximumAvailableTorque);
}
#endif

TEST(TorqueEstimator, MaximumTorqueExtrapolationClearsAndRespectsCanRange) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	auto& torque = *engine->module<TorqueEstimator>();
	auto* page = secondTablesGetState();
	engineConfiguration->isBoostControlEnabled = false;
	engineConfiguration->referenceMapForGenerator = 200;
	Sensor::setMockValue(SensorType::Clt, 80);
	setTable(page->torqueTable, 100);
	setArrayValues(page->torqueTable[5], 2000);
	torque.updateBeforeIgnition(2500);
	EXPECT_TRUE(torque.maximumTorqueExtrapolated);
	EXPECT_FLOAT_EQ(2550, torque.maximumAvailableTorque);

	page->torqueLoadBins[5] = page->torqueLoadBins[4];
	torque.updateBeforeIgnition(2500);
	EXPECT_FALSE(torque.maximumTorqueExtrapolated);
	EXPECT_TRUE(std::isnan(torque.maximumAvailableTorque));
	page->torqueLoadBins[5] = 100;
	torque.updateBeforeIgnition(2500);
	EXPECT_TRUE(torque.maximumTorqueExtrapolated);
	engine->onEngineStopped();
	EXPECT_FALSE(torque.maximumTorqueExtrapolated);
	EXPECT_TRUE(std::isnan(torque.maximumTorqueMap));
	torque.updateBeforeIgnition(2500);
	engineConfiguration->enableTorqueEstimator = false;
	EXPECT_FALSE(torque.updateBeforeIgnition(2500));
	EXPECT_FALSE(torque.maximumTorqueExtrapolated);
	EXPECT_TRUE(std::isnan(torque.maximumAvailableTorque));
}

TEST(TorqueEstimator, FastCallbackLogsTorqueAndEfficienciesEvenWithoutCan) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->enableVerboseCanTx = false;
	const auto* live = getLiveData<torque_estimator_state_s>(0);
	ASSERT_EQ(static_cast<const torque_estimator_state_s*>(&engine->module<TorqueEstimator>().unmock()), live);
	EXPECT_TRUE(std::isnan(live->sparkEfficiency));
	EXPECT_FLOAT_EQ(1.0f, live->cutEfficiency);

	setTable(secondTablesGetState()->torqueTable, 200);
	Sensor::setMockValue(SensorType::Rpm, 2500);
	Sensor::setMockValue(SensorType::Map, 100);
	Sensor::setMockValue(SensorType::Clt, 0);
	Sensor::setMockValue(SensorType::Iat, 30);
	setTable(config->ignitionTable, 20);
	setTable(config->ignitionIatCorrTable, -24);
	engine->engineState.periodicFastCallback();
	EXPECT_FLOAT_EQ(200, live->indicatedTorque);
	EXPECT_FLOAT_EQ(0.75f, live->sparkEfficiency);
	EXPECT_FLOAT_EQ(75, getOutputValueByName("sparkEfficiency"));
	EXPECT_FLOAT_EQ(100, getOutputValueByName("cutEfficiency"));
	EXPECT_FLOAT_EQ(58, live->mechanicalTorqueLoss);
	EXPECT_FLOAT_EQ(92, live->adjustedTorque);

	EXPECT_FLOAT_EQ(200, getOutputValueByName("indicatedTorque"));
	EXPECT_FLOAT_EQ(92, getOutputValueByName("adjustedTorque"));
	EXPECT_FLOAT_EQ(58, getOutputValueByName("mechanicalTorqueLoss"));
	EXPECT_FLOAT_EQ(-36, getOutputValueByName("minimumAvailableTorque"));
	EXPECT_FLOAT_EQ(142, getOutputValueByName("maximumAvailableTorque"));

	constexpr struct {
		const char* name;
		const char* units;
		double value;
	} expectedFields[] = {
		{ "Torque: Indicated torque", "Nm", 200 },
		{ "Torque: Adjusted torque", "Nm", 92 },
		{ "Torque: Mechanical loss", "Nm", 58 },
		{ "Torque: Minimum available", "Nm", -36 },
		{ "Torque: Maximum available", "Nm", 142 },
		{ "Torque: Spark efficiency", "%", 75 },
		{ "Torque: Cut efficiency", "%", 100 },
	};
	int matches = 0;
	MLG::forEachField([&](const MLG::Entries::Field& field) {
		for (const auto& expected : expectedFields) {
			if (strcmp(field.getName(), expected.name) == 0) {
				matches++;
				EXPECT_STREQ(expected.units, field.getUnits());
				EXPECT_DOUBLE_EQ(expected.value, field.readValueAsDouble());
			}
		}
	});
	EXPECT_EQ(7, matches);

	engineConfiguration->enableTorqueEstimator = false;
	engine->engineState.periodicFastCallback();
	EXPECT_FLOAT_EQ(0, live->indicatedTorque);
	EXPECT_TRUE(std::isnan(live->adjustedTorque));
	EXPECT_TRUE(std::isnan(live->mechanicalTorqueLoss));
	EXPECT_TRUE(std::isnan(live->minimumAvailableTorque));
	EXPECT_TRUE(std::isnan(live->maximumAvailableTorque));
	EXPECT_TRUE(std::isnan(live->sparkEfficiency));
	EXPECT_TRUE(std::isnan(live->cutEfficiency));

	engineConfiguration->enableTorqueEstimator = true;
	engine->engineState.periodicFastCallback();
	EXPECT_FLOAT_EQ(92, live->adjustedTorque);
	Sensor::setMockValue(SensorType::Rpm, 0);
	engine->engineState.periodicFastCallback();
	EXPECT_FLOAT_EQ(0, live->indicatedTorque);
	EXPECT_TRUE(std::isnan(live->adjustedTorque));
	EXPECT_TRUE(std::isnan(live->mechanicalTorqueLoss));
	EXPECT_TRUE(std::isnan(live->minimumAvailableTorque));
	EXPECT_TRUE(std::isnan(live->maximumAvailableTorque));
}

TEST(TorqueEstimator, AppliesCutsBeforeMechanicalLoss) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	Sensor::setMockValue(SensorType::Clt, 0);
	auto& torque = *engine->module<TorqueEstimator>();
	Sensor::setMockValue(SensorType::Map, 100);
	setTable(secondTablesGetState()->torqueTable, 200);
	ASSERT_TRUE(torque.updateBeforeIgnition(2500));
	torque.updateAdjustedTorque(0.75f, 0.5f);
	EXPECT_FLOAT_EQ(17, torque.adjustedTorque); // 200 * 0.75 * 0.5 - 58
	torque.updateAdjustedTorque(0.75f, 0.25f);
	EXPECT_FLOAT_EQ(-20.5f, getOutputValueByName("adjustedTorque"));
	EXPECT_FLOAT_EQ(25, getOutputValueByName("cutEfficiency"));

	engine->onEngineStopped();
	EXPECT_FLOAT_EQ(0, torque.indicatedTorque);
	EXPECT_TRUE(std::isnan(torque.adjustedTorque));
	EXPECT_TRUE(std::isnan(torque.mechanicalTorqueLoss));
	EXPECT_TRUE(std::isnan(torque.sparkEfficiency));
	EXPECT_FLOAT_EQ(1, torque.cutEfficiency);
}
#else
TEST(TorqueEstimator, OmittedFromFirmware) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->enableTorqueEstimator = true;
	engine->engineState.periodicFastCallback();
	EXPECT_EQ(nullptr, getLiveData<torque_estimator_state_s>(0));
}
#endif
