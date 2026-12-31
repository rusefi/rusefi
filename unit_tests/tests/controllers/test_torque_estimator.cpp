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
