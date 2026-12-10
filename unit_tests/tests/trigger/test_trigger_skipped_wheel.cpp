#include "pch.h"

#include "trigger_decoder.h"

TEST(trigger, testCustomSkipped) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	engineConfiguration->trigger.customTotalToothCount = 24;
	engineConfiguration->trigger.customSkippedToothCount = 2;
	eth.setTriggerType(trigger_type_e::TT_TOOTHED_WHEEL);

}

TEST(trigger, sixtyMinusTwoAngleLookup) {
	EngineTestHelper eth(engine_type_e::TEST_CRANK_ENGINE);
	eth.setTriggerType(trigger_type_e::TT_TOOTHED_WHEEL_60_2);

	auto& shape = engine->triggerCentral.triggerShape;
	auto& details = engine->triggerCentral.triggerFormDetails;
	constexpr unsigned teethPerRevolution = 58;
	ASSERT_EQ(teethPerRevolution, shape.getExpectedEventCount(TriggerWheel::T_PRIMARY));
	ASSERT_EQ(2 * teethPerRevolution, shape.getSize());
	ASSERT_EQ(4 * teethPerRevolution, shape.getLength());

	for (int revolution = 0; revolution < 2; revolution++) {
		for (unsigned tooth = 0; tooth < teethPerRevolution; tooth++) {
			const unsigned index = 2 * (revolution * teethPerRevolution + tooth);
			const float angle = 360 * revolution + 6 * tooth;
			SCOPED_TRACE(index);
			EXPECT_NEAR(angle + 3, shape.getAngle(index), 0.001f);
			// The waveform generator places the last fall at the revolution boundary.
			const float fallAngle = tooth == teethPerRevolution - 1 ? 360 * (revolution + 1) : angle + 6;
			EXPECT_NEAR(fallAngle, shape.getAngle(index + 1), 0.001f);
			EXPECT_NEAR(angle, details.eventAngles[index], 0.001f);
			EXPECT_FLOAT_EQ(details.eventAngles[index], details.eventAngles[index + 1]);
			EXPECT_EQ(index, shape.findAngleIndex(&details, details.eventAngles[index]));
			// The last rising edge remains current throughout the two missing teeth.
			const float nextAngle = angle + (tooth == teethPerRevolution - 1 ? 18 : 6);
			EXPECT_EQ(index, shape.findAngleIndex(&details, nextAngle - 0.01f));
		}
	}
}

TEST(trigger, sixtyMinusTwoDecodesAcrossGap) {
	EngineTestHelper eth(engine_type_e::TEST_CRANK_ENGINE);
	eth.setTriggerType(trigger_type_e::TT_TOOTHED_WHEEL_60_2);
	auto& state = engine->triggerCentral.triggerState;

	// At 1000 RPM, one tooth pitch takes 1 ms and the missing-tooth interval takes 3 ms.
	for (int revolution = 0; revolution < 4; revolution++) {
		for (int tooth = 0; tooth < 58; tooth++) {
			SCOPED_TRACE(::testing::Message() << "revolution " << revolution << ", tooth " << tooth);
			eth.fireRise(tooth == 0 ? 2.5f : 0.5f);
			if (revolution == 0) {
				ASSERT_FALSE(state.getShaftSynchronized());
			} else {
				ASSERT_TRUE(state.getShaftSynchronized());
				ASSERT_EQ(2 * tooth, state.getCurrentIndex());
			}
			eth.fireFall(0.5f);
			if (revolution > 0) {
				ASSERT_EQ(2 * tooth, state.getCurrentIndex());
			}
			eth.executeActions();
		}
	}
	EXPECT_NEAR(1000, Sensor::getOrZero(SensorType::Rpm), 1);
	EXPECT_NEAR(1000, engine->triggerCentral.instantRpm.getInstantRpm(), 1);
	ASSERT_EQ(0u, state.totalTriggerErrorCounter);

	// An extra tooth where the gap should begin takes the index past the waveform.
	eth.fireRise(0.5f);
	EXPECT_FALSE(state.getShaftSynchronized());
	EXPECT_EQ(1u, state.totalTriggerErrorCounter);
	eth.fireFall(0.5f);
	eth.fireRise(2.5f);
	EXPECT_TRUE(state.getShaftSynchronized());
	EXPECT_EQ(0, state.getCurrentIndex());
}
