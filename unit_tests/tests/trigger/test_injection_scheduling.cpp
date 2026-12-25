#include "pch.h"
#include "fuel_math.h"
#include "main_trigger_callback.h"
#include "injector_model.h"

using ::testing::_;
using ::testing::StrictMock;
using ::testing::InSequence;

using ::testing::Eq;
using ::testing::Not;
using ::testing::Property;
using ::testing::Truly;

// #9540: at 1200 rpm the 3.92 -> 1.74 ms step in the capture shifts the
// End-timed opening by 15.696 degrees. Both starts fit before the same 320° end.
static void checkShortPulse9540(bool recoverBeforeClose) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engine->rpmCalculator.setRpmValue(1200);
	ASSERT_EQ(InjectionTimingMode::End, engineConfiguration->injectionTimingMode);
	auto& state = engine->engineState;
	ASSERT_FLOAT_EQ(320, state.injectionOffset);
	auto& event = engine->injectionEvents.elements[0];
	state.injectionDuration = 3.92f;
	ASSERT_TRUE(event.update());
	ASSERT_NEAR(291.776f, event.injectionStartAngle, 0.001f);

	// Fuel demand drops after the opening angle was calculated. Use the real
	// injector model with zero deadtime to isolate the scheduler from sensors.
	setTable(engineConfiguration->injector.battLagCorrTable, 0.0f);
	auto& injector = engine->module<InjectorModelPrimary>().unmock();
	injector.prepare();
	auto requestPulse = [&](float durationMs) {
		state.injectionMass[0] = injector.getFuelMassForDuration(durationMs);
		state.injectionDuration = injector.getInjectionDuration(state.injectionMass[0]);
	};
	requestPulse(1.74f);

	// Regular 60-2 teeth are 833.33 us apart. Run the actual open/close
	// callbacks between teeth, all within one 5 ms fast-callback interval.
	event.onTriggerTooth(getTimeNowNt(), 288, 294);
	eth.setTimeAndInvokeEventsUs(833);
	ASSERT_TRUE(enginePins.injectors[0].getLogicValue());
	event.onTriggerTooth(getTimeNowNt(), 294, 300);
	eth.setTimeAndInvokeEventsUs(1667);
	event.onTriggerTooth(getTimeNowNt(), 300, 306);
	if (recoverBeforeClose) {
		// The close is already queued. Only the next angle uses the new width.
		requestPulse(3.92f);
	}
	eth.setTimeAndInvokeEventsUs(2500);
	ASSERT_FALSE(enginePins.injectors[0].getLogicValue());
	ASSERT_NEAR(recoverBeforeClose ? 291.776f : 307.472f, event.injectionStartAngle, 0.001f);

	// [tag:injection_occurrence] Both openings would target the same 320° end.
	event.onTriggerTooth(getTimeNowNt(), 306, 312);
	EXPECT_EQ(0, engine->scheduler.size());
	EXPECT_EQ(1, event.getWallFuel().invocationCounter);
	eth.setTimeAndInvokeEventsUs(3333);
	EXPECT_FALSE(enginePins.injectors[0].getLogicValue());

	// The next cycle must use the refreshed angle, including after a fuel cut.
	event.onTriggerTooth(getTimeNowNt(), 312, 288, false);
	eth.moveTimeForwardUs(96667);
	event.onTriggerTooth(getTimeNowNt(), 288, 312);
	ASSERT_EQ(2, engine->scheduler.size());
	EXPECT_NEAR(recoverBeforeClose ? 100524 : 102704, engine->scheduler.getHead()->getMomentUs(), 1);
	eth.setTimeAndInvokeEventsUs(104500);
	EXPECT_EQ(2, event.getWallFuel().invocationCounter);
	EXPECT_FALSE(enginePins.injectors[0].getLogicValue());
}

TEST(injectionScheduling, shortPulseDoesNotRepeat9540) {
	checkShortPulse9540(false);
}

TEST(injectionScheduling, singleShortPulseIfDemandRecovers9540) {
	checkShortPulse9540(true);
}

TEST(injectionScheduling, endTimingAcrossZero9540) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engine->rpmCalculator.setRpmValue(1200);
	MockInjectorModel2 injector;
	EXPECT_CALL(injector, getInjectionDuration(_)).Times(2).WillRepeatedly(Return(1.0f));
	engine->module<InjectorModelPrimary>().set(&injector);

	// A 60 ms plan ends at 12°, so it opens at 300° in the previous engine cycle.
	// The new 1 ms plan opens at 4.8°, over half a cycle later, for the same end.
	auto& state = engine->engineState;
	state.injectionOffset = 12;
	state.injectionDuration = 60;
	auto& event = engine->injectionEvents.elements[0];
	ASSERT_TRUE(event.update());
	ASSERT_NEAR(300, event.injectionStartAngle, 0.001f);
	state.injectionDuration = 1;
	event.onTriggerTooth(getTimeNowNt(), 300, 360);
	eth.setTimeAndInvokeEventsUs(1100);
	ASSERT_NEAR(4.8f, event.injectionStartAngle, 0.001f);
	eth.moveTimeForwardUs(7233);
	event.onTriggerTooth(getTimeNowNt(), 360, 714);
	eth.moveTimeForwardUs(49167);
	event.onTriggerTooth(getTimeNowNt(), 714, 6);
	EXPECT_EQ(0, engine->scheduler.size());

	// A sparse tooth can span the rearm point and the next valid opening.
	eth.moveTimeForwardUs(1667);
	event.onTriggerTooth(getTimeNowNt(), 6, 6);
	EXPECT_EQ(2, engine->scheduler.size());
}

TEST(injectionScheduling, longPulseCanStartEarlyForNextEnd9540) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engine->rpmCalculator.setRpmValue(1200);
	MockInjectorModel2 injector;
	EXPECT_CALL(injector, getInjectionDuration(_)).WillOnce(Return(1.0f)).WillOnce(Return(60.0f));
	engine->module<InjectorModelPrimary>().set(&injector);
	auto& event = engine->injectionEvents.elements[0];
	auto& state = engine->engineState;
	state.injectionOffset = 12;
	state.injectionDuration = 1;
	ASSERT_TRUE(event.update());
	event.onTriggerTooth(getTimeNowNt(), 0, 18);
	state.injectionDuration = 60;
	eth.setTimeAndInvokeEventsUs(2500);
	ASSERT_NEAR(300, event.injectionStartAngle, 0.001f);

	// Only 295.2° between openings, but the two ends are a full 720° apart.
	event.onTriggerTooth(getTimeNowNt(), 18, 294);
	eth.moveTimeForwardUs(38333);
	event.onTriggerTooth(getTimeNowNt(), 294, 306);
	EXPECT_EQ(2, engine->scheduler.size());
}

// [tag:injection_occurrence] At 6000 RPM a four-stroke cycle takes 20 ms.
// Check the gap on a shared output as well as on a sequential injector.
static void check99PercentDuty(injection_mode_e mode, bool correctPhase = false) {
	testing::NiceMock<MockInjectorModel2> injector;
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	if (correctPhase) {
		setCrankOperationMode();
		eth.setTriggerType(trigger_type_e::TT_TOOTHED_WHEEL_60_2);
	}
	engineConfiguration->injectionMode = mode;
	setTable(config->injectionPhase, 0.0f);
	const int pulsesPerCycle = mode == IM_BATCH ? 2 : 1;
	const int intervalUs = 20000 / pulsesPerCycle;
	const int gapUs = intervalUs / 100;

	// Begin below the sustained duty limit so its timer starts normally.
	engine->rpmCalculator.setRpmValue(6000);
	ON_CALL(injector, getInjectionDuration(_)).WillByDefault(Return(19.8f / pulsesPerCycle));
	engine->module<InjectorModelPrimary>().set(&injector);
	engine->periodicFastCallback();
	ASSERT_NEAR(99, getInjectorDutyCycle(6000), 0.01f);
	ASSERT_FALSE(engine->engineState.shouldUpdateInjectionTiming);
	auto& schedule = engine->injectionEvents;
	schedule.invalidate();
	schedule.addFuelEvents();
	ASSERT_TRUE(schedule.isReady);

	// Each 36° tooth window takes 1 ms. The next pulse must open just
	// after the 200 us sequential or 100 us batch gap, every time.
	auto& pin = enginePins.injectors[0];
	int correction = 0;
	for (int us = 0; us < 60000; us += 1000) {
		eth.setTimeAndInvokeEventsUs(us);
		if (correctPhase && (us == 5000 || us == 25000)) {
			// Shift phase while the bank is open. The next interval belongs to
			// the same slot again, with only 100 us between physical pulses.
			auto& tc = engine->triggerCentral;
			ASSERT_EQ(360, tc.syncEnginePhaseAndReport(2, 1 - tc.triggerState.getSynchronizationCounter() % 2));
			correction = 360 - correction;
		}
		const int phase = (us / 1000 * 36 + correction) % 720;
		schedule.onTriggerTooth(getTimeNowNt(), phase, (phase + 36) % 720, getLimpManager()->allowInjection().value);
		if (us % intervalUs == 0) {
			eth.setTimeAndInvokeEventsUs(us + gapUs - 10);
			ASSERT_FALSE(pin.getLogicValue()) << us;
		}
		eth.setTimeAndInvokeEventsUs(us + gapUs + 10);
		ASSERT_TRUE(pin.getLogicValue()) << us;
	}
	eth.setTimeAndInvokeEventsUs(60010);
	EXPECT_FALSE(pin.getLogicValue());
	EXPECT_EQ(3, schedule.elements[0].getWallFuel().invocationCounter);
}

TEST(injectionScheduling, sequential99PercentDuty9540) {
	check99PercentDuty(IM_SEQUENTIAL);
}

TEST(injectionScheduling, batch99PercentDutyPhaseCorrections9540) {
	check99PercentDuty(IM_BATCH, true);
}

TEST(injectionScheduling, batch99PercentDuty9540) {
	check99PercentDuty(IM_BATCH);
}

TEST(injectionScheduling, InjectionIsScheduled) {
	StrictMock<MockExecutor> mockExec;

	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engine->scheduler.setMockExecutor(&mockExec);

	efitick_t nowNt = 1000000;

	InjectionEvent event;

	// Injection duration of 20ms
	MockInjectorModel2 im;
	EXPECT_CALL(im, getInjectionDuration(_)).WillOnce(Return(20.0f));
	engine->module<InjectorModelPrimary>().set(&im);

	engine->rpmCalculator.oneDegreeUs = 100;

	{
		InSequence is;

		// Should schedule one normal injection:
		// rising edge 5 degrees from now
		float nt5deg = USF2NT(engine->rpmCalculator.oneDegreeUs * 5);
		efitick_t startTime = static_cast<efitick_t>(nowNt + nt5deg);
		EXPECT_CALL(mockExec, schedule(testing::NotNull(), _, startTime, Property(&action_s::getArgumentRaw, Eq(InjectorContext(1, 0xF, false).raw))));
		// falling edge 20ms later
		EXPECT_CALL(mockExec, schedule(testing::NotNull(), _, startTime + MS2NT(20), Property(&action_s::getArgumentRaw, Eq(InjectorContext(1, 0xF, false).raw))));
	}

	// Event scheduled at 125 degrees
	event.injectionStartAngle = 125;

	// We are at 120 degrees now, next tooth 130
	event.onTriggerTooth(nowNt, 120, 130);
}

TEST(injectionScheduling, InjectionIsScheduledDualStage) {
	StrictMock<MockExecutor> mockExec;
	StrictMock<MockInjectorModel2> im;

	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engine->scheduler.setMockExecutor(&mockExec);
	engine->module<InjectorModelPrimary>().set(&im);
	engine->module<InjectorModelSecondary>().set(&im);

	efitick_t nowNt = 1000000;

	InjectionEvent event;

	engine->rpmCalculator.oneDegreeUs = 100;

	// Some nonzero fuel quantity on both stages
	engine->engineState.injectionMass[0] = 50;
	engine->engineState.injectionStage2Fraction = 0.2f;

	{
		InSequence is;

		// Primary injection duration of 20ms, secondary 10ms
		EXPECT_CALL(im, getInjectionDuration(40)).WillOnce(Return(20.0f));
		EXPECT_CALL(im, getInjectionDuration(10)).WillOnce(Return(10.0f));
	}

	{
		InSequence is;

		// Should schedule one normal injection:
		// rising edge 5 degrees from now
		float nt5deg = USF2NT(engine->rpmCalculator.oneDegreeUs * 5);
		efitick_t startTime = static_cast<efitick_t>(nowNt + nt5deg);
		EXPECT_CALL(mockExec, schedule(testing::NotNull(), _, startTime, Property(&action_s::getArgumentRaw, Eq(InjectorContext(1, 0xF, true).raw))));
		// falling edge (primary) 20ms later
		EXPECT_CALL(mockExec, schedule(testing::NotNull(), _, startTime + MS2NT(20), Property(&action_s::getArgumentRaw, Eq(InjectorContext(1, 0xF, true).raw))));
		// falling edge (secondary) 10ms later
		EXPECT_CALL(mockExec, schedule(testing::NotNull(), _, startTime + MS2NT(10), Property(&action_s::getArgumentRaw, Eq(InjectorContext(1, 0xF, true).raw))));
	}

	// Event scheduled at 125 degrees
	event.injectionStartAngle = 125;

	// We are at 120 degrees now, next tooth 130
	event.onTriggerTooth(nowNt, 120, 130);
}

// Coverage for #10414: stage 2 must close the outputs chosen before a mode change.
TEST(injectionScheduling, Stage2CloseAfterOutputChange) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	MockInjectorModel2 im;
	engine->module<InjectorModelPrimary>().set(&im);
	engine->module<InjectorModelSecondary>().set(&im);
	EXPECT_CALL(im, getInjectionDuration(40)).WillOnce(Return(20.0f));
	EXPECT_CALL(im, getInjectionDuration(10)).WillOnce(Return(10.0f));

	engine->rpmCalculator.oneDegreeUs = 100;
	engine->engineState.injectionMass[0] = 50;
	engine->engineState.injectionStage2Fraction = 0.2f;
	engine->engineState.injectionOffset = 0;
	engine->engineState.injectionDuration = 20;

	InjectionEvent event;
	event.setIndex(0);
	event.injectionStartAngle = 125;
	event.onTriggerTooth(1000000, 120, 130);
	ASSERT_EQ(3, engine->scheduler.size());

	auto open = engine->scheduler.getForUnitTest(0)->action;
	auto closeStage2 = engine->scheduler.getForUnitTest(1)->action;
	open.execute();
	EXPECT_EQ(1, enginePins.injectorsStage2[0].getOverlappingCounter());

	// A mode change rebuilds the event while its previous pulse is active.
	engineConfiguration->injectionMode = IM_BATCH;
	ASSERT_TRUE(event.update());
	ASSERT_NE(1, event.calculateInjectorOutputMask());
	closeStage2.execute();
	EXPECT_EQ(0, enginePins.injectorsStage2[0].getOverlappingCounter());
}

TEST(injectionScheduling, InjectionIsScheduledBeforeWraparound) {
	StrictMock<MockExecutor> mockExec;

	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engine->scheduler.setMockExecutor(&mockExec);

	efitick_t nowNt = 1000000;

	InjectionEvent event;

	// Injection duration of 20ms
	MockInjectorModel2 im;
	EXPECT_CALL(im, getInjectionDuration(_)).WillOnce(Return(20.0f));
	engine->module<InjectorModelPrimary>().set(&im);

	engine->rpmCalculator.oneDegreeUs = 100;

	{
		InSequence is;

		// Should schedule one normal injection:
		// rising edge 5 degrees from now
		float nt5deg = USF2NT(engine->rpmCalculator.oneDegreeUs * 5);
		efitick_t startTime = static_cast<efitick_t>(nowNt + nt5deg);
		EXPECT_CALL(mockExec, schedule(testing::NotNull(), _, startTime, Property(&action_s::getArgumentRaw, Eq(InjectorContext(1, 0xF, false).raw))));
		// falling edge 20ms later
		EXPECT_CALL(mockExec, schedule(testing::NotNull(), _, startTime + MS2NT(20), Property(&action_s::getArgumentRaw, Eq(InjectorContext(1, 0xF, false).raw))));
	}

	// Event scheduled at 715 degrees
	event.injectionStartAngle = 715;

	// We are at 710 degrees now, next tooth 010
	event.onTriggerTooth(nowNt, 710, 010);
}

TEST(injectionScheduling, InjectionIsScheduledAfterWraparound) {
	StrictMock<MockExecutor> mockExec;

	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engine->scheduler.setMockExecutor(&mockExec);

	efitick_t nowNt = 1000000;

	InjectionEvent event;

	// Injection duration of 20ms
	MockInjectorModel2 im;
	EXPECT_CALL(im, getInjectionDuration(_)).WillOnce(Return(20.0f));
	engine->module<InjectorModelPrimary>().set(&im);

	engine->rpmCalculator.oneDegreeUs = 100;

	{
		InSequence is;

		// Should schedule one normal injection:
		// rising edge 15 degrees from now
		float nt5deg = USF2NT(engine->rpmCalculator.oneDegreeUs * 15);
		efitick_t startTime = static_cast<efitick_t>(nowNt + nt5deg);
		EXPECT_CALL(mockExec, schedule(testing::NotNull(), _, startTime, Property(&action_s::getArgumentRaw, Eq(InjectorContext(1, 0xF, false).raw))));
		// falling edge 20ms later
		EXPECT_CALL(mockExec, schedule(testing::NotNull(), _, startTime + MS2NT(20), Property(&action_s::getArgumentRaw, Eq(InjectorContext(1, 0xF, false).raw))));
	}

	// Event scheduled at 5 degrees
	event.injectionStartAngle = 5;

	// We are at 710 degrees now, next tooth 010
	event.onTriggerTooth(nowNt, 710, 010);
}

TEST(injectionScheduling, InjectionNotScheduled) {
	// StrictMock since we expect no scheduler calls!
	StrictMock<MockExecutor> mockExec;

	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engine->scheduler.setMockExecutor(&mockExec);

	efitick_t nowNt = 1000000;

	InjectionEvent event;

	// Expect no calls to injector model
	StrictMock<MockInjectorModel2> im;
	engine->module<InjectorModelPrimary>().set(&im);

	engine->rpmCalculator.oneDegreeUs = 100;

	{
		InSequence is;

		// Expect no scheduler calls!
	}


	// Event scheduled at 125 degrees
	event.injectionStartAngle = 125;

	// We are at 130 degrees now, next tooth 140
	event.onTriggerTooth(nowNt, 130, 140);
}

TEST(injectionScheduling, batchShortPulseAcrossPhaseCorrection9540) {
	testing::NiceMock<MockInjectorModel2> injector;
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setCrankOperationMode();
	eth.setTriggerType(trigger_type_e::TT_TOOTHED_WHEEL_60_2);
	engineConfiguration->injectionMode = IM_BATCH;
	engine->rpmCalculator.setRpmValue(1200);
	ON_CALL(injector, getInjectionDuration(_)).WillByDefault(Return(1.74f));
	engine->module<InjectorModelPrimary>().set(&injector);
	auto& state = engine->engineState;
	state.injectionOffset = 320;
	state.injectionDuration = 3.92f;
	auto& schedule = engine->injectionEvents;
	schedule.addFuelEvents();
	ASSERT_TRUE(schedule.isReady);
	auto& a = schedule.elements[0];
	auto& b = schedule.elements[engineConfiguration->cylindersCount / 2];
	ASSERT_EQ(a.calculateInjectorOutputMask(), b.calculateInjectorOutputMask());

	// The first pulse closes before the shorter plan's opening for the same end.
	state.injectionDuration = 1.74f;
	schedule.onTriggerTooth(getTimeNowNt(), 288, 306);
	eth.setTimeAndInvokeEventsUs(2500);
	ASSERT_FALSE(enginePins.injectors[0].getLogicValue());
	ASSERT_EQ(1, a.getWallFuel().invocationCounter);
	schedule.addFuelEvents();
	auto& tc = engine->triggerCentral;
	ASSERT_EQ(360, tc.syncEnginePhaseAndReport(2, 1 - tc.triggerState.getSynchronizationCounter() % 2));
	schedule.onTriggerTooth(getTimeNowNt(), 666, 672);
	// The companion slot must not repeat the same physical pulse.
	EXPECT_EQ(0, b.getWallFuel().invocationCounter);
	eth.setTimeAndInvokeEventsUs(3333);
	EXPECT_FALSE(enginePins.injectors[0].getLogicValue());
	eth.setTimeAndInvokeEventsUs(5000);
	EXPECT_FALSE(enginePins.injectors[0].getLogicValue());
}
