// file test_hd_cranking.cpp

#include "pch.h"
#include "warning_assertions.h"
#include "engine_csv_reader.h"

class HdCranking {
public:
	HdCranking(const char *fileName) :
			reader(1, /* vvtCount */1), eth(engine_type_e::HARLEY) {
		engineConfiguration->vvtMode[0] = VVT_BOSCH_QUICK_START;
		eth.applyTriggerWaveform();
		reader.open(fileName);
	}

	EngineCsvReader reader;
	EngineTestHelper eth;
};

static void runTest(const char* fileName, std::initializer_list<ObdCode> expectedWarnings) {
	HdCranking test(fileName);

	EngineCsvReader &reader = test.reader;

	while (reader.haveMore()) {
		reader.processLine(&test.eth);
	}
	expectRecentWarnings(expectedWarnings);
}

TEST(harley, hdCrankingWithCam1) {
	runTest("tests/ignition_injection/resources/hd-req-sync_1.csv", {
		ObdCode::CUSTOM_CAM_NOT_ENOUGH_TEETH,
		ObdCode::CUSTOM_CAM_TOO_MANY_TEETH,
		ObdCode::CUSTOM_PRIMARY_NOT_ENOUGH_TEETH,
	});
}

TEST(harley, hdCranking2006) {
	runTest("tests/trigger/resources/hd-re-sd.teeth", {});
}

TEST(harley, hdCrankingWithCam3) {
	HdCranking test("tests/ignition_injection/resources/hd-req-sync_3.csv");

	EngineCsvReader &reader = test.reader;

	while (reader.haveMore()) {
		reader.processLine(&test.eth);

		reader.assertFirstRpm(184, 60);

		if (!reader.gotSync && engine->triggerCentral.triggerState.hasSynchronizedPhase()) {
			// the cam decoder is fed while the crank is not synchronized yet, so phase sync
			// arrives as soon as the crank syncs rather than a cam revolution later
			EXPECT_EQ(reader.lineIndex(), 141);
			reader.gotSync = true;
		}

		if (reader.gotSync) {
			// we have loss of sync, interesting!
//		  EXPECT_TRUE(engine->triggerCentral.triggerState.hasSynchronizedPhase()) << "Loss " << reader.lineIndex();
		}
	}

	expectRecentWarnings({
		ObdCode::CUSTOM_PRIMARY_NOT_ENOUGH_TEETH,
		ObdCode::CUSTOM_CAM_NOT_ENOUGH_TEETH,
		ObdCode::CUSTOM_CAM_TOO_MANY_TEETH,
	});
	ASSERT_EQ(2, engine->triggerCentral.triggerState.phaseResyncCounter); // interesting!
}

TEST(harley, hdCrankingWithCam4) {
	runTest("tests/ignition_injection/resources/hd-req-sync_4.csv", {});
}

TEST(harley, hdCrankingWithCamAnother) {
	runTest("tests/ignition_injection/resources/hd-req-sync-another-one_1.csv", {
		ObdCode::CUSTOM_CAM_TOO_MANY_TEETH,
		ObdCode::CUSTOM_PRIMARY_TOO_MANY_TEETH,
	});
}

TEST(harley, hdCrankingWithCamAnother2) {
	runTest("tests/ignition_injection/resources/hd-req-sync-another-one_2.csv", {
		ObdCode::CUSTOM_CAM_TOO_MANY_TEETH,
		ObdCode::CUSTOM_PRIMARY_TOO_MANY_TEETH,
	});
}

TEST(harley, hdCrankingWithCamAnother3) {
	runTest("tests/ignition_injection/resources/hd-req-sync-another-one_3.csv", {
		ObdCode::CUSTOM_CAM_NOT_ENOUGH_TEETH,
		ObdCode::CUSTOM_PRIMARY_NOT_ENOUGH_TEETH,
	});
}
