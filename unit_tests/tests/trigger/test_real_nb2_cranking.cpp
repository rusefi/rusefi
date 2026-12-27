/*
 * @file test_real_nb2_cranking.cpp
 *
 * @date July 13, 2019
 * @author Andrey Belomutskiy, (c) 2012-2020
 */

#include "pch.h"
#include "warning_assertions.h"
#include "logicdata_csv_reader.h"

TEST(realCrankingNB2, normalCranking) {
	CsvReader reader(1, /* vvtCount */ 1);

	reader.open("tests/trigger/resources/nb2-cranking-good.csv");
	EngineTestHelper eth (engine_type_e::MAZDA_MIATA_NB2);
	engineConfiguration->alwaysInstantRpm = true;

	while (reader.haveMore()) {
		reader.processLine(&eth);
	}

	// VVT position nearly zero!
	EXPECT_NEAR(engine->triggerCentral.getVVTPosition(0, 0), 4.2627f, 1e-4);

	// Check the number of times VVT information was used to adjust crank phase
	// This should happen exactly once: once we sync, we shouldn't lose it.
	EXPECT_EQ(engine->triggerCentral.triggerState.phaseResyncCounter, 2);

	ASSERT_EQ(876, round(Sensor::getOrZero(SensorType::Rpm)));

	// engine is actually firing up at the end of this recording, so the range is
	// noticeably larger than in no-plugs recordings (see test_real_k24a2.cpp)
	EXPECT_NEAR(12.09f, engine->triggerCentral.instantRpm.getInstantRpmRange(), 0.1);

	// The cam decoder is fed while the crank is still finding sync, so it no longer starts from a
	// partial pattern and reports no CUSTOM_CAM_TOO_MANY_TEETH here
	expectRecentWarnings({
		ObdCode::CUSTOM_SYMMETRICAL_CRANK,
		ObdCode::CUSTOM_PRIMARY_NOT_ENOUGH_TEETH,
	});
}

TEST(realCrankingNB2, crankingMissingInjector) {
	CsvReader reader(1, /* vvtCount */ 1);

	reader.open("tests/trigger/resources/nb2-cranking-good-missing-injector-1.csv");
	EngineTestHelper eth (engine_type_e::MAZDA_MIATA_NB2);
	engineConfiguration->alwaysInstantRpm = true;

	while (reader.haveMore()) {
		reader.processLine(&eth);
	}

	// VVT position nearly zero!
	EXPECT_NEAR(engine->triggerCentral.getVVTPosition(0, 0), -2.5231f, 1e-4);

	ASSERT_EQ(316, round(Sensor::getOrZero(SensorType::Rpm)));
	expectRecentWarnings({
		ObdCode::CUSTOM_SYMMETRICAL_CRANK,
		ObdCode::CUSTOM_PRIMARY_NOT_ENOUGH_TEETH,
		ObdCode::CUSTOM_CAM_TOO_MANY_TEETH,
		ObdCode::CUSTOM_PRIMARY_TOO_MANY_TEETH,
	});
}
