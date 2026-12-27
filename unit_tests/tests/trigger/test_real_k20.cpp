#include "pch.h"
#include "warning_assertions.h"

#include "logicdata_csv_reader.h"

TEST(realk20, cranking) {
	CsvReader reader(/* triggerCount */ 1, /* vvtCount */ 2);

	reader.open("tests/trigger/resources/civic-K20-cranking.csv", NORMAL_ORDER, REVERSE_ORDER);
	reader.twoBanksSingleCamMode = false;

	EngineTestHelper eth (engine_type_e::HONDA_K);

	float maxSpinUpAngleError = 0;
	while (reader.haveMore()) {
		reader.processLine(&eth);

		if (engine->rpmCalculator.isSpinningUp() && engine->rpmCalculator.getCachedRpm() > 1000) {
			maxSpinUpAngleError = std::max(maxSpinUpAngleError, engine->triggerCentral.triggerToothAngleError);
		}

		float vvtI = engine->triggerCentral.getVVTPosition(/*bankIndex*/0, /*camIndex*/0);
		if (vvtI != 0) {
			EXPECT_TRUE(vvtI > -10 && vvtI < 10);
		}

		float vvtE = engine->triggerCentral.getVVTPosition(/*bankIndex*/0, /*camIndex*/1);
		if (vvtE != 0) {
			EXPECT_TRUE(vvtE > -10 && vvtE < 10) << vvtE;
		}

	}

	// The transient RPM estimate puts a real spin-up tooth beyond the 10 degree warning threshold.
	EXPECT_NEAR(15, maxSpinUpAngleError, 0.1);
	EXPECT_EQ(1182, round(Sensor::getOrZero(SensorType::Rpm)));
	EXPECT_TRUE(getTriggerCentral()->triggerState.hasSynchronizedPhase());
	expectRecentWarnings({
		ObdCode::CUSTOM_ERR_ZERO_CRANKING_FUEL,
		ObdCode::CUSTOM_DWELL_TOO_LONG,
	});
}
