#include "pch.h"
#include "warning_assertions.h"
#include "real_trigger_helper.h"

static void runCoyoteIntakeCam(bool invertPrimaryTriggerSignal, int rpm, std::initializer_list<ObdCode> expectedWarnings) {
	RealTriggerHelper helper;


	printf("Reading intake %d...\n", invertPrimaryTriggerSignal);
	helper.runTest("tests/trigger/resources/ford-coyote-intake-cam.csv", trigger_type_e::TT_VVT_FORD_COYOTE, invertPrimaryTriggerSignal);

	expectRecentWarnings(expectedWarnings);
	ASSERT_EQ(rpm, round(Sensor::getOrZero(SensorType::Rpm)));
}

TEST(fordCoyote, intakeCam) {
	runCoyoteIntakeCam(false, 1093, {ObdCode::CUSTOM_PRIMARY_TOO_MANY_TEETH});
}

static void runCoyoteExhaustCam(bool invertPrimaryTriggerSignal, int rpm, std::initializer_list<ObdCode> expectedWarnings) {
	RealTriggerHelper helper;

	printf("Reading exhaust...\n");
	helper.runTest("tests/trigger/resources/ford-coyote-exhaust-cam.csv", trigger_type_e::TT_VVT_FORD_COYOTE, invertPrimaryTriggerSignal);

	expectRecentWarnings(expectedWarnings);
	ASSERT_EQ(rpm, round(Sensor::getOrZero(SensorType::Rpm)));
}

TEST(fordCoyote, exhaustCam) {
	runCoyoteExhaustCam(false, 1093, {ObdCode::CUSTOM_PRIMARY_TOO_MANY_TEETH});
}

TEST(fordCoyote, exhaustCamInverted) {
	runCoyoteExhaustCam(true, 1046, {
		ObdCode::CUSTOM_PRIMARY_TOO_MANY_TEETH,
		ObdCode::CUSTOM_PRIMARY_BAD_TOOTH_TIMING_LATE,
		ObdCode::CUSTOM_PRIMARY_BAD_TOOTH_TIMING_EARLY,
	});
}
