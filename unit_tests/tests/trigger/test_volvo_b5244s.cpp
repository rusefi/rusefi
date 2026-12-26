#include "pch.h"

namespace {
// Successive arc lengths from the issue drawing, in tenths of a crank degree.
// Start at the end of the longest tooth and go clockwise around the drawing.
constexpr int intervals[] = {1260, 170, 964, 478, 658, 786, 536, 914, 234, 1200};
constexpr int edgeCount = efi::size(intervals);
}

TEST(VolvoB5244s, AcquiresUniquePhaseAtCrankingAndRunningSpeeds) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->vvtMode[0] = VVT_VOLVO_B5244S;
	eth.engine.updateTriggerConfiguration();
	const auto& tc = eth.engine.triggerCentral;
	const auto& cam = tc.vvtShape[0];
	ASSERT_FALSE(cam.shapeDefinitionError);
	ASSERT_EQ(efi::size(intervals), cam.getSize());
	EXPECT_EQ(FOUR_STROKE_CAM_SENSOR, cam.getWheelOperationMode());
	EXPECT_EQ(SyncEdge::Both, cam.syncEdge);

	int angle = 0;
	for (int i = 0; i < edgeCount; i++) {
		angle += intervals[i];
		EXPECT_NEAR(angle / 10.0f, cam.getSwitchAngle(i), 0.001f);
		EXPECT_EQ(i % 2 ? TriggerValue::FALL : TriggerValue::RISE, cam.wave.getChannelState(0, i));
	}

	for (int rpm : {120, 200, 1000, 6500}) {
		for (int start = 0; start < edgeCount; start++) {
			SCOPED_TRACE(::testing::Message() << "rpm=" << rpm << " start=" << start);
			TriggerDecoderBase decoder("Volvo B5244S cam");
			efitick_t now = 0;
			for (int i = 0; i < 3 * edgeCount; i++) {
				const int edge = (start + i) % edgeCount;
				const float jitter = i % 2 ? 0.95f : 1.05f;
				now += US2NT(static_cast<int>(intervals[edge] * (60000000.0f / (3600 * rpm)) * jitter));
				decoder.decodeTriggerEvent("cam", cam, nullptr, tc.vvtTriggerConfiguration[0],
					edge % 2 ? SHAFT_PRIMARY_FALLING : SHAFT_PRIMARY_RISING, now);
				// The fifth ratio needs six complete intervals before sync is possible.
				if (i >= edgeCount + 5) {
					ASSERT_TRUE(decoder.getShaftSynchronized());
				}
				if (decoder.getShaftSynchronized()) {
					EXPECT_EQ((edge + 1) % edgeCount, decoder.getCurrentIndex());
				}
			}
			EXPECT_EQ(0u, decoder.totalTriggerErrorCounter);
		}
	}
}

TEST(VolvoB5244s, RejectsReverseRotation) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->vvtMode[0] = VVT_VOLVO_B5244S;
	eth.engine.updateTriggerConfiguration();
	const auto& tc = eth.engine.triggerCentral;
	TriggerDecoderBase decoder("Volvo B5244S reverse cam");
	efitick_t now = 0;
	for (int i = 0; i < 4 * edgeCount; i++) {
		const int interval = edgeCount - 1 - i % edgeCount;
		now += US2NT(intervals[interval] * 100);
		decoder.decodeTriggerEvent("cam", tc.vvtShape[0], nullptr, tc.vvtTriggerConfiguration[0],
			interval % 2 ? SHAFT_PRIMARY_FALLING : SHAFT_PRIMARY_RISING, now);
		EXPECT_FALSE(decoder.getShaftSynchronized());
	}
}

TEST(VolvoB5244s, Resolves60Minus2CrankPhaseThroughCamInput) {
	for (int start : {0, 3600}) {
		SCOPED_TRACE(start);
		EngineTestHelper eth(engine_type_e::TEST_CRANK_ENGINE);
		engineConfiguration->isIgnitionEnabled = false;
		engineConfiguration->isInjectionEnabled = false;
		engineConfiguration->vvtMode[0] = VVT_VOLVO_B5244S;
		engineConfiguration->engineSyncCam = 0;
		engineConfiguration->globalTriggerAngleOffset = 0;
		engineConfiguration->vvtOffsets[0] = 108;
		eth.setTriggerType(trigger_type_e::TT_TOOTHED_WHEEL_60_2);

		// Synthetic relationship: crank sync at 12 degrees, cam sync at 120.
		int camEdge = edgeCount - 1;
		int nextCam = 1200;
		int previousAngle = start;
		auto& tc = eth.engine.triggerCentral;
		for (int crank = 0; crank < 5 * 7200; crank += 60) {
			while (nextCam <= crank) {
				if (nextCam >= start) {
					eth.moveTimeForwardUs((nextCam - previousAngle) * 10);
					previousAngle = nextCam;
					hwHandleVvtCamSignal(camEdge % 2 ? TriggerValue::FALL : TriggerValue::RISE, getTimeNowNt(), 0);
				}
				camEdge = (camEdge + 1) % edgeCount;
				nextCam += intervals[camEdge];
			}
			if (crank < start || crank % 3600 < 120) {
				continue;
			}
			eth.moveTimeForwardUs((crank - previousAngle) * 10);
			previousAngle = crank;
			eth.firePrimaryTriggerRise();
			if (crank >= 3 * 7200) {
				ASSERT_TRUE(tc.triggerState.hasSynchronizedPhase());
				const auto phase = tc.getCurrentEnginePhase(getTimeNowNt());
				ASSERT_TRUE(phase);
				EXPECT_NEAR((crank - 120) % 7200 / 10.0f, phase.Value, 0.1f);
			}
		}
		EXPECT_NEAR(1666.67f, Sensor::getOrZero(SensorType::Rpm), 1.0f);
		EXPECT_TRUE(tc.isVvtPositionFresh(0, 0));
		EXPECT_NEAR(0, tc.getVVTPosition(0, 0), 0.1f);
		EXPECT_EQ(0u, tc.triggerState.totalTriggerErrorCounter);
		EXPECT_EQ(0u, tc.vvtState[0][0].totalTriggerErrorCounter);
	}
}
