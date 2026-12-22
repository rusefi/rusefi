#include "pch.h"
#include "real_trigger_helper.h"

TEST(arctic, realStartFromFile) {
	RealTriggerHelper helper;
	// The capture is high across missing teeth. TT_ARCTIC_CAT expects low gaps.
	helper.runTest("tests/trigger/resources/arctic-cat.csv", trigger_type_e::TT_ARCTIC_CAT, /*flipOnRead*/ true);

	EXPECT_EQ(0, helper.eth.getWarningCounter());
	EXPECT_EQ(2165, round(Sensor::getOrZero(SensorType::Rpm)));
	// Final RPM alone cannot detect inverted polarity. The last complete
	// revolution spans about 1585 RPM if the gaps are on the wrong edge.
	EXPECT_NEAR(116.47f, engine->triggerCentral.instantRpm.getInstantRpmRange(), 0.1f);

	EXPECT_EQ(11, engine->engineState.dwellUnderChargeCounter);
	EXPECT_EQ(0, engine->engineState.dwellOverChargeCounter);
	EXPECT_EQ(0, engine->engineState.overDwellCanceledCounter);
}
