#include "pch.h"
#include "engine_test_helper.h"
#include "torque_estimator.h"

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
		EXPECT_FLOAT_EQ(warmLoss[i], getTorqueLoss(rpm[i], 80));
		EXPECT_FLOAT_EQ(25 + coldAdder[i], getTorqueLoss(800, clt[i]));
	}
}

TEST(TorqueEstimator, TorqueLossInterpolatesAndClampsBothCurves) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	// At 2000 RPM and 10 C the losses are 33 Nm and 17 Nm.
	EXPECT_FLOAT_EQ(50, getTorqueLoss(2000, 10));
	EXPECT_FLOAT_EQ(90, getTorqueLoss(500, -50));
	EXPECT_FLOAT_EQ(90, getTorqueLoss(8000, 100));

	config->torqueLossValues[1] = 32.5f;
	config->coldFrictionLossAdder[4] = 20.2f;
	EXPECT_FLOAT_EQ(52.7f, getTorqueLoss(1500, 0));
}
