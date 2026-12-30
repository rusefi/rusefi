//
// Created by kifir on 11/5/24.
//

#include "pch.h"

#include "flat_shift_condition_test_base.h"

constexpr float TEST_BASE_ADVANCE = 17.4f;
constexpr float TEST_TORQUE_REDUCTION_IGNITION_RETARD = 23.0f;

namespace {
    class ShiftTorqueReductionAngleAdvanceTest : public FlatShiftConditionTestBase {
    protected:
        ShiftTorqueReductionAngleAdvanceTest();

        void SetUp() override;

        void checkCorrectedAdvance(const char* context, float expectedAdvance);
    private:
        void configureTestIgnitionTable();
    };

    ShiftTorqueReductionAngleAdvanceTest::ShiftTorqueReductionAngleAdvanceTest()
    : FlatShiftConditionTestBase(0, TEST_TORQUE_REDUCTION_IGNITION_RETARD) {
    }

    void ShiftTorqueReductionAngleAdvanceTest::SetUp() {
        FlatShiftConditionTestBase::SetUp();
        configureTestIgnitionTable();
        setTable(config->torqueReductionIgnitionRetardTable, TEST_TORQUE_REDUCTION_IGNITION_RETARD);
    }

    void ShiftTorqueReductionAngleAdvanceTest::checkCorrectedAdvance(
        const char* const context,
        const float expectedAdvance
    ) {
        periodicFastCallback();
        EXPECT_NEAR(expectedAdvance, engine->ignitionState.correctedIgnitionAdvance, EPS5D) << context;
    }

    void ShiftTorqueReductionAngleAdvanceTest::configureTestIgnitionTable() {
        IgnitionTable testIgnitionTable;
        for (IgnitionTable::size_type loadIdx = 0; loadIdx < testIgnitionTable.size(); loadIdx++) {
            const IgnitionTable::value_type& rpms = testIgnitionTable[loadIdx];
            for (IgnitionTable::size_type rpmIdx = 0; rpmIdx < rpms.size(); rpmIdx++) {
                testIgnitionTable[loadIdx][rpmIdx] = TEST_BASE_ADVANCE;
            }
        };
        getTestPersistentConfiguration().setIgnitionTable(testIgnitionTable);
    }

    TEST(ShiftTorqueReduction, DefaultIgnitionTableUsesRpm) {
        EngineTestHelper eth(engine_type_e::TEST_ENGINE);
        EXPECT_FALSE(engineConfiguration->torqueReductionEnabled);
        EXPECT_EQ(GPPWM_Rpm, config->torqueReductionIgnitionRetardXaxis);
        EXPECT_THAT(config->torqueReductionIgnitionRetardXBins, testing::ElementsAre(1000, 2000, 3000, 4000, 5000, 6000));
        EXPECT_THAT(config->torqueReductionIgnitionRetardGearBins, testing::ElementsAre(1, 8));
        for (const auto& row : config->torqueReductionIgnitionRetardTable) {
            EXPECT_THAT(row, testing::ElementsAre(5, 6, 7, 8, 9, 10));
        }

        engineConfiguration->torqueReductionEnabled = true;
        auto& controller = engine->shiftTorqueReductionController;
        controller.isFlatShiftConditionSatisfied = true;
        Sensor::setMockValue(SensorType::Rpm, 3500);
        Sensor::setMockValue(SensorType::DetectedGear, 4);
        EXPECT_FLOAT_EQ(7.5f, controller.getTorqueReductionIgnitionRetard(20, 16));
    }

    TEST_F(ShiftTorqueReductionAngleAdvanceTest, FixedAdvanceUsesTableAngleDirectly) {
        ASSERT_EQ(TorqueReductionIgnitionMode::FixedAdvance, config->torqueReductionIgnitionMode);
        setTable(config->ignitionTable, 20);
        setTable(config->torqueReductionIgnitionRetardTable, 5);
        Sensor::setMockValue(SensorType::Iat, 30);
        setTable(config->ignitionIatCorrTable, -4);

        checkCorrectedAdvance("Before shift", 16);
        satisfyFlatShiftCondition();
        checkCorrectedAdvance("Absolute angle", 5);
        setTable(config->torqueReductionIgnitionRetardTable, -3);
        checkCorrectedAdvance("After TDC", -3);
        unsatisfyFlatShiftCondition();
        checkCorrectedAdvance("After shift", 16);
    }

    TEST_F(ShiftTorqueReductionAngleAdvanceTest, TargetSparkEfficiencyUsesSeparateTableAndCurve) {
        engineConfiguration->enableTorqueEstimator = false;
        config->torqueReductionIgnitionMode = TorqueReductionIgnitionMode::TargetSparkEfficiency;
        config->torqueReductionIgnitionRetardXaxis = GPPWM_Tps;
        setLinearCurve(config->torqueReductionIgnitionRetardXBins, 0, 100, 1);
        setLinearCurve(config->torqueReductionIgnitionRetardGearBins, 2, 4, 1);
        Sensor::setMockValue(SensorType::Tps1, 10);
        Sensor::setMockValue(SensorType::DetectedGear, 3);

        auto& controller = engine->shiftTorqueReductionController;
        EXPECT_FLOAT_EQ(16, controller.getTorqueReductionIgnitionRetard(20, 16));
        satisfyFlatShiftCondition();
        EXPECT_FLOAT_EQ(100, config->torqueReductionTargetEfficiencyTable[0][0]);
        EXPECT_FLOAT_EQ(20, controller.getTorqueReductionIgnitionRetard(20, 20));

        // Midway between gears and X bins gives 75% efficiency and 24 degrees of retard.
        auto& targets = config->torqueReductionTargetEfficiencyTable;
        targets[0][0] = 60;
        targets[0][1] = 70;
        targets[1][0] = 80;
        targets[1][1] = 90;
        EXPECT_NEAR(16, controller.getTorqueReductionIgnitionRetard(40, 36), EPS2D);
        EXPECT_FLOAT_EQ(12, controller.getTorqueReductionIgnitionRetard(40, 12));

        config->torqueReductionIgnitionMode = TorqueReductionIgnitionMode::Retard;
        EXPECT_FLOAT_EQ(20 - TEST_TORQUE_REDUCTION_IGNITION_RETARD, controller.getTorqueReductionIgnitionRetard(20, 16));
        config->torqueReductionIgnitionMode = static_cast<TorqueReductionIgnitionMode>(3);
        EXPECT_FLOAT_EQ(16, controller.getTorqueReductionIgnitionRetard(20, 16));
    }

    TEST_F(ShiftTorqueReductionAngleAdvanceTest, DefaultEfficiencyRetardCurve) {
        config->torqueReductionIgnitionMode = TorqueReductionIgnitionMode::TargetSparkEfficiency;
        satisfyFlatShiftCondition();
        auto& controller = engine->shiftTorqueReductionController;
        const struct { float target; float retard; } points[] = {
            {100, 0}, {99.5f, 1.25f}, {98, 5}, {95, 9}, {90, 14}, {80, 21}, {70, 27}, {60, 33}, {50, 33}
        };
        for (const auto& point : points) {
            setTable(config->torqueReductionTargetEfficiencyTable, point.target);
            EXPECT_NEAR(40 - point.retard, controller.getTorqueReductionIgnitionRetard(40, 40), EPS2D) << point.target;
        }
    }

    TEST_F(ShiftTorqueReductionAngleAdvanceTest, MinimumAdvanceOnlyLimitsActiveEfficiencyMode) {
        config->torqueReductionIgnitionMode = TorqueReductionIgnitionMode::TargetSparkEfficiency;
        setTable(config->torqueReductionTargetEfficiencyTable, 60);
        auto& controller = engine->shiftTorqueReductionController;
        EXPECT_FLOAT_EQ(-20, controller.getTorqueReductionIgnitionRetard(10, -20));
        satisfyFlatShiftCondition();

        const struct { float rpm; float minimum; } points[] = {
            {800, 0}, {1000, 0}, {2000, -5}, {2500, -7.5f}, {3000, -10}, {4500, -15}, {6000, -15}
        };
        for (const auto& point : points) {
            Sensor::setMockValue(SensorType::Rpm, point.rpm);
            EXPECT_NEAR(point.minimum, controller.getTorqueReductionIgnitionRetard(10, 10), EPS2D) << point.rpm;
        }

        // The RPM floor also applies when another correction requested less advance.
        Sensor::setMockValue(SensorType::Rpm, 2000);
        setTable(config->torqueReductionTargetEfficiencyTable, 100);
        EXPECT_FLOAT_EQ(-5, controller.getTorqueReductionIgnitionRetard(10, -20));

        config->torqueReductionIgnitionMode = TorqueReductionIgnitionMode::Retard;
        EXPECT_FLOAT_EQ(-13, controller.getTorqueReductionIgnitionRetard(10, 10));
        config->torqueReductionIgnitionMode = TorqueReductionIgnitionMode::FixedAdvance;
        setTable(config->torqueReductionIgnitionRetardTable, -18);
        EXPECT_FLOAT_EQ(-18, controller.getTorqueReductionIgnitionRetard(10, 10));
    }

    TEST_F(ShiftTorqueReductionAngleAdvanceTest, ShiftWithTimingCorrection) {
        config->torqueReductionIgnitionMode = TorqueReductionIgnitionMode::Retard;
        setTable(config->ignitionTable, 20);
        setTable(config->torqueReductionIgnitionRetardTable, 5);
        Sensor::setMockValue(SensorType::Iat, 30);
        setTable(config->ignitionIatCorrTable, -4);
        checkCorrectedAdvance("Before shift", 16);
        satisfyFlatShiftCondition();
        checkCorrectedAdvance("During shift", 15);
        EXPECT_FLOAT_EQ(16, engine->ignitionState.baseIgnitionAdvance);

        setTable(config->ignitionIatCorrTable, -8);
        checkCorrectedAdvance("Stronger correction", 12);
        setTable(config->ignitionIatCorrTable, -25);
        checkCorrectedAdvance("Correction after TDC", -5);
        setTable(config->ignitionIatCorrTable, -4);
        unsatisfyFlatShiftCondition();
        checkCorrectedAdvance("After shift", 16);
    }

    TEST_F(ShiftTorqueReductionAngleAdvanceTest, InactivePassesThroughCorrectedAdvance) {
        auto& controller = engine->shiftTorqueReductionController;
        EXPECT_FLOAT_EQ(16, controller.getTorqueReductionIgnitionRetard(20, 16));
        satisfyFlatShiftCondition();
        engineConfiguration->torqueReductionEnabled = false;
        EXPECT_FLOAT_EQ(16, controller.getTorqueReductionIgnitionRetard(20, 16));
    }

    TEST_F(ShiftTorqueReductionAngleAdvanceTest, ShiftPreservesStrongerRpmLimitRetard) {
        config->torqueReductionIgnitionMode = TorqueReductionIgnitionMode::Retard;
        setTable(config->ignitionTable, 20);
        setTable(config->torqueReductionIgnitionRetardTable, 5);
        engineConfiguration->rpmHardLimit = 4500;
        engineConfiguration->rpmHardLimitHyst = 200;
        engineConfiguration->rpmSoftLimitTimingRetard = 10;
        engineConfiguration->cutSparkOnHardLimit = true;
        updateRpm(4500);
        satisfyFlatShiftCondition();
        checkCorrectedAdvance("Soft limiter remains in effect", 10);
        updateRpm(4300);
        checkCorrectedAdvance("Only shift retard", 15);
    }

    TEST_F(ShiftTorqueReductionAngleAdvanceTest, FixedTimingBypassesShiftRetard) {
        engineConfiguration->timingMode = TM_FIXED;
        engineConfiguration->fixedTiming = 12;
        satisfyFlatShiftCondition();
        checkCorrectedAdvance("Fixed timing", 12);
    }

    TEST_F(ShiftTorqueReductionAngleAdvanceTest, checkAngleAdvance) {
        config->torqueReductionIgnitionMode = TorqueReductionIgnitionMode::Retard;
        checkCorrectedAdvance("Initial state", TEST_BASE_ADVANCE);

        satisfyFlatShiftCondition();
        checkCorrectedAdvance("Flat Shift condition is satisfied", TEST_BASE_ADVANCE - TEST_TORQUE_REDUCTION_IGNITION_RETARD);
        EXPECT_NEAR(TEST_BASE_ADVANCE, engine->ignitionState.baseIgnitionAdvance, EPS5D);

        unsatisfyFlatShiftCondition();
        checkCorrectedAdvance("Flat Shift condition is not satisfied", TEST_BASE_ADVANCE);
    }
}