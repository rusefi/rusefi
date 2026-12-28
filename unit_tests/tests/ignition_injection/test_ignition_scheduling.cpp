/*
 * @file test_ignition_scheduling.cpp
 *
 * @date Nov 17, 2019
 * @author Andrey Belomutskiy, (c) 2012-2020
 */

#include "pch.h"
#include "defaults.h"
#include "spark_logic.h"
#include "main_trigger_callback.h"

using ::testing::_;
using ::testing::InSequence;
using ::testing::StrictMock;

static void checkColdStartDwellTransition(bool reduceDwell, bool missingTeeth = false) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->cylindersCount = 1;
	engineConfiguration->firingOrder = FO_1;
	engineConfiguration->ignitionMode = IM_ONE_COIL;
	engineConfiguration->isInjectionEnabled = false;
	engineConfiguration->isIgnitionEnabled = true;
	engineConfiguration->timingMode = TM_FIXED;
	engineConfiguration->fixedTiming = -30;
	engineConfiguration->cranking.rpm = 400;
	engineConfiguration->ignitionDwellForCrankingMs = 6;
	engineConfiguration->sparkHardwareLatencyCorrection = 0;
	setArrayValues(config->dwellVoltageCorrValues, 1.0f);

	// Isolate the scheduling transition from changes in speed or synchronization.
	// At 400 RPM, consecutive 6-degree crank teeth are exactly 2500 us apart.
	constexpr float rpm = 400;
	engine->rpmCalculator.setRpmValue(rpm);
	ASSERT_EQ(RUNNING, engine->rpmCalculator.getState());
	engine->ignitionState.updateDwell(rpm, true);
	setArrayValues(engine->engineState.timingAdvance, -30.0f);
	initializeIgnitionActions();
	auto& event = engine->ignitionEvents.elements[0];
	ASSERT_FLOAT_EQ(6, event.sparkDwell);
	ASSERT_NEAR(15.6f, event.dwellAngle, 1e-4);
	ASSERT_FLOAT_EQ(30, event.sparkAngle);

	int chargeCount = 0;
	int fireCount = 0;
	efitick_t chargeTime = 0;
	efitick_t fireTime = 0;
	engine->onIgnitionEvent = [&](IgnitionEvent* firedEvent, bool charging) {
		EXPECT_EQ(&event, firedEvent);
		if (charging) {
			chargeCount++;
			chargeTime = getTimeNowNt();
		} else {
			fireCount++;
			fireTime = getTimeNowNt();
		}
	};

	const int startUs = getTimeNowUs();
	onTriggerEventSparkLogic(rpm, getTimeNowNt(), 12, 18);
	// The N52 log drops 6 -> 3.251616 ms after the timers are committed.
	// The unchanged-dwell case is a control: identical teeth must fire normally.
	setArrayValues(config->sparkDwellValues, reduceDwell ? 3.251616f : 6.0f);
	// The tune stores dwell in 0.01 ms steps, so the next plan uses 3.25 ms.
	const float runningDwell = config->sparkDwellValues[0];
	engine->ignitionState.updateDwell(rpm, false);
	ASSERT_FLOAT_EQ(runningDwell, engine->ignitionState.getDwell());
	ASSERT_FLOAT_EQ(6, event.sparkDwell);

	eth.setTimeAndInvokeEventsUs(startUs + 1600);
	ASSERT_EQ(1, chargeCount);
	ASSERT_TRUE(enginePins.coils[0].getLogicValue());

	for (int tooth = 1; tooth <= 2; tooth++) {
		eth.setTimeAndInvokeEventsUs(startUs + tooth * 2500);
		const float phase = 12 + tooth * 6;
		engine->module<TriggerScheduler>()->scheduleEventsUntilNextTriggerTooth(rpm, getTimeNowNt(), phase, phase + 6);
		onTriggerEventSparkLogic(rpm, getTimeNowNt(), phase, phase + 6);
	}
	ASSERT_EQ(0, fireCount);
	ASSERT_EQ(0, eth.getWarningCounter());

	// Dwell started at +1500 us. Previously, reducing global dwell fired the
	// watchdog at about +6377 us, before the normal spark at +7500 us.
	eth.setTimeAndInvokeEventsUs(startUs + 6400);
	EXPECT_EQ(0, fireCount);
	EXPECT_TRUE(enginePins.coils[0].getLogicValue());
	EXPECT_EQ(0, engine->engineState.overDwellCanceledCounter);
	EXPECT_FALSE(hasRecentWarningCode(ObdCode::CUSTOM_Ignition_Coil_Overcharge_1));

	if (missingTeeth) {
		// No further trigger edges: protection must still discharge the coil
		// after 1.5 * the pending 6 ms dwell, i.e. at +10500 us.
		eth.setTimeAndInvokeEventsUs(startUs + 10490);
		EXPECT_EQ(0, fireCount);
		EXPECT_TRUE(enginePins.coils[0].getLogicValue());
		eth.setTimeAndInvokeEventsUs(startUs + 10510);
		EXPECT_EQ(1, fireCount);
		EXPECT_FALSE(enginePins.coils[0].getLogicValue());
		EXPECT_EQ(1, engine->engineState.overDwellCanceledCounter);
		EXPECT_TRUE(hasRecentWarningCode(ObdCode::CUSTOM_Ignition_Coil_Overcharge_1));
	} else {
		eth.setTimeAndInvokeEventsUs(startUs + 7500);
		engine->module<TriggerScheduler>()->scheduleEventsUntilNextTriggerTooth(rpm, getTimeNowNt(), 30, 36);
		eth.executeActions();
	}

	eth.setTimeAndInvokeEventsUs(startUs + 12000);
	if (missingTeeth) {
		// Even a late arrival of the missing tooth must not fire the canceled spark.
		engine->module<TriggerScheduler>()->scheduleEventsUntilNextTriggerTooth(rpm, getTimeNowNt(), 30, 36);
		eth.executeActions();
	}
	EXPECT_EQ(1, chargeCount);
	EXPECT_EQ(1, fireCount) << "Canceled normal spark must not fire a second time";
	EXPECT_FALSE(enginePins.coils[0].getLogicValue());
	const float actualDwellMs = NT2US(fireTime - chargeTime) / 1000.0f;
	EXPECT_NEAR(missingTeeth ? 9.0f : 6.0f, actualDwellMs, 0.01f);
	EXPECT_NEAR(actualDwellMs / 6, engine->engineState.dwellActualRatio, 0.002f);
	EXPECT_EQ(missingTeeth ? 1 : 0, engine->engineState.dwellOverChargeCounter);
	EXPECT_EQ(0, engine->engineState.dwellUnderChargeCounter);
	EXPECT_EQ(missingTeeth ? 1 : 0, engine->engineState.overDwellCanceledCounter);
	EXPECT_EQ(missingTeeth ? 1 : 0, eth.getWarningCounter());

	// The completed event prepares the next cycle with the new global dwell.
	ASSERT_FLOAT_EQ(runningDwell, event.sparkDwell);
	// One 720-degree cycle later at 400 RPM: +300000 us. Keep six-degree
	// trigger steps and verify the next physical pulse uses the new request.
	onTriggerEventSparkLogic(rpm, getTimeNowNt(), 360, 390);
	for (int tooth = 0; tooth <= 3; tooth++) {
		eth.setTimeAndInvokeEventsUs(startUs + 300000 + tooth * 2500);
		const float phase = 12 + tooth * 6;
		engine->module<TriggerScheduler>()->scheduleEventsUntilNextTriggerTooth(rpm, getTimeNowNt(), phase, phase + 6);
		onTriggerEventSparkLogic(rpm, getTimeNowNt(), phase, phase + 6);
		eth.executeActions();
	}
	eth.setTimeAndInvokeEventsUs(startUs + 312000);
	EXPECT_EQ(2, chargeCount);
	EXPECT_EQ(2, fireCount);
	EXPECT_FALSE(enginePins.coils[0].getLogicValue());
	EXPECT_NEAR(runningDwell, NT2US(fireTime - chargeTime) / 1000.0f, 0.01f);
	EXPECT_NEAR(1.0f, engine->engineState.dwellActualRatio, 0.002f);
	EXPECT_EQ(missingTeeth ? 1 : 0, engine->engineState.overDwellCanceledCounter);
	EXPECT_EQ(missingTeeth ? 1 : 0, eth.getWarningCounter());
	engine->onIgnitionEvent = nullptr;
}

TEST(ignition, ColdStartUnchangedDwellFiresNormally) {
	checkColdStartDwellTransition(false);
}

TEST(ignition, ColdStartDwellReductionPreservesPendingSixMsPlan) {
	checkColdStartDwellTransition(true);
}

TEST(ignition, ColdStartDwellReductionStillProtectsAgainstMissingTeeth) {
	checkColdStartDwellTransition(true, true);
}

// [tag:max_cylinder_count_engine_guard] this preset puts all 12 M73 cylinders on one ECU, so it is
// compiled out when a board's prepend.txt shrinks MAX_CYLINDER_COUNT below 12
#if MAX_CYLINDER_COUNT >= 12
TEST(ignition, twoCoils) {
	EngineTestHelper eth(engine_type_e::FRANKENSO_BMW_M73_F);

	// let's recalculate with zero timing so that we can focus on relation advance between cylinders
	setArrayValues(engine->engineState.timingAdvance, 0.0f);
	initializeIgnitionActions();

	// first one to fire uses first coil
	EXPECT_EQ(engine->ignitionEvents.elements[0].coilIndex, 0);
	EXPECT_EQ(engine->ignitionEvents.elements[1].coilIndex, 6);
	EXPECT_EQ(engine->ignitionEvents.elements[2].coilIndex, 0);
	EXPECT_EQ(engine->ignitionEvents.elements[3].coilIndex, 6);
	EXPECT_EQ(engine->ignitionEvents.elements[4].coilIndex, 0);
	EXPECT_EQ(engine->ignitionEvents.elements[5].coilIndex, 6);
	EXPECT_EQ(engine->ignitionEvents.elements[6].coilIndex, 0);
	EXPECT_EQ(engine->ignitionEvents.elements[7].coilIndex, 6);
	EXPECT_EQ(engine->ignitionEvents.elements[8].coilIndex, 0);
	EXPECT_EQ(engine->ignitionEvents.elements[9].coilIndex, 6);
	EXPECT_EQ(engine->ignitionEvents.elements[10].coilIndex, 0);
	EXPECT_EQ(engine->ignitionEvents.elements[11].coilIndex, 6);

	ASSERT_EQ(engine->ignitionEvents.elements[0].sparkAngle, 0);
	ASSERT_EQ((void*)engine->ignitionEvents.elements[0].outputs[0], (void*)&enginePins.coils[0]);


	ASSERT_EQ(engine->ignitionEvents.elements[1].sparkAngle, 720 / 12);
	ASSERT_EQ((void*)engine->ignitionEvents.elements[1].outputs[0], (void*)&enginePins.coils[6]);

	ASSERT_EQ(engine->ignitionEvents.elements[3].sparkAngle, 3 * 720 / 12);
	ASSERT_EQ((void*)engine->ignitionEvents.elements[3].outputs[0], (void*)&enginePins.coils[6]);
}
#endif // MAX_CYLINDER_COUNT >= 12

TEST(ignition, ScheduleRebuildTurnsOffPreviouslyChargedCoil) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->ignitionMode = IM_TWO_COILS;
	engine->rpmCalculator.setRpmValue(1500);
	engine->ignitionState.updateDwell(1500, false);
	setArrayValues(engine->engineState.timingAdvance, 0.0f);
	initializeIgnitionActions();
	auto& event = engine->ignitionEvents.elements[1];
	auto* chargedCoil = event.outputs[0];
	ASSERT_NE(nullptr, chargedCoil);
	ASSERT_NE(&enginePins.coils[0], chargedCoil);
	ASSERT_EQ(1u, event.sparkCounter);
	turnSparkPinHighStartCharging(&event);
	ASSERT_TRUE(chargedCoil->getLogicValue());
	const auto fireTime = getTimeNowNt() + MS2NT(3);
	engine->scheduler.schedule("firing", &event.sparkEvent.eventScheduling,
		fireTime, action_s::make<fireSparkAndPrepareNextSchedule>(&event));

	// A changed trigger configuration rebuilds these event objects while
	// the previously scheduled fire callback is still pending.
	engineConfiguration->ignitionMode = IM_ONE_COIL;
	engine->ignitionEvents.isReady = false;
	onTriggerEventSparkLogic(1500, getTimeNowNt(), 0, 0);
	ASSERT_EQ(&enginePins.coils[0], event.outputs[0]);
	ASSERT_TRUE(chargedCoil->getLogicValue());

	// The pending callback must discharge the coil that was actually charged.
	eth.setTimeAndInvokeEventsUs(getTimeNowUs() + 3001);
	EXPECT_FALSE(enginePins.coils[0].getLogicValue());
	EXPECT_FALSE(chargedCoil->getLogicValue());
	EXPECT_EQ(0, eth.getWarningCounter());
}

TEST(ignition, trailingSpark) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->isFasterEngineSpinUpEnabled = false;

	EXPECT_CALL(*eth.mockAirmass, getAirmass(_, _))
		.WillRepeatedly(Return(AirmassResult{0.1008f, 50.0f}));

	setupSimpleTestEngineWithMafAndTT_ONE_trigger(&eth);
	engineConfiguration->cylindersCount = 1;
	engineConfiguration->firingOrder = FO_1;
	engineConfiguration->isInjectionEnabled = false;
	engineConfiguration->isIgnitionEnabled = true;

	// Fire trailing spark 10 degrees after main spark
	engine->engineState.trailingSparkAngle = 10;

	engineConfiguration->injectionMode = IM_SEQUENTIAL;

	setWholeTimingTable(0);

	eth.fireTriggerEventsWithDuration(20);
	// still no RPM since need to cycles measure cycle duration
	eth.fireTriggerEventsWithDuration(20);
	ASSERT_EQ( 3000,  Sensor::getOrZero(SensorType::Rpm)) << "RPM#0";

	/**
	 * Trigger up - scheduling fuel for full engine cycle
	 */
	eth.smartFireRise(20);

	// Primary coil should be high
	EXPECT_EQ(enginePins.coils[0].getLogicValue(), true);
	EXPECT_EQ(enginePins.trailingCoils[0].getLogicValue(), false);

	// TDC callback, spark firing and the watchdog retained until discharge.
	EXPECT_EQ(3, engine->scheduler.size());

	// execute all actions
	eth.executeActions();

	// Primary and secondary coils should be low - primary just fired
	EXPECT_EQ(enginePins.coils[0].getLogicValue(), false);
	EXPECT_EQ(enginePins.trailingCoils[0].getLogicValue(), false);

	// Now enable trailing sparks
	engineConfiguration->enableTrailingSparks = true;

	// Fire trigger fall - should schedule ignition chargings (rising edges)
	eth.fireFall(20);
	eth.moveTimeForwardMs(18);
	eth.executeActions();

	// Primary low, scheduling trailing
	EXPECT_EQ(enginePins.coils[0].getLogicValue(), true);
	EXPECT_EQ(enginePins.trailingCoils[0].getLogicValue(), false);

	eth.moveTimeForwardMs(2);
	eth.executeActions();

	// and secondary coils should be low
	EXPECT_EQ(enginePins.trailingCoils[0].getLogicValue(), true);

	// Fire trigger rise - should schedule ignition firings
	eth.fireRise(0);
	eth.moveTimeForwardMs(1);
	eth.executeActions();

	// Primary goes low, scheduling trailing
	EXPECT_EQ(enginePins.coils[0].getLogicValue(), false);
	EXPECT_EQ(enginePins.trailingCoils[0].getLogicValue(), true);

	eth.moveTimeForwardMs(1);
	eth.executeActions();
	// secondary coils should be low
	EXPECT_EQ(enginePins.trailingCoils[0].getLogicValue(), false);
}

// #10895: the trailing coil has no overdwell watchdog.
// Coverage of the current behavior: sync is lost while the leading coil charges
// and the trailing coil stays charged with nothing scheduled to discharge it.
TEST(ignition, trailingSparkSyncLossDuringDwell) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->isFasterEngineSpinUpEnabled = false;

	EXPECT_CALL(*eth.mockAirmass, getAirmass(_, _))
		.WillRepeatedly(Return(AirmassResult{0.1008f, 50.0f}));

	setupSimpleTestEngineWithMafAndTT_ONE_trigger(&eth);
	engineConfiguration->cylindersCount = 1;
	engineConfiguration->firingOrder = FO_1;
	engineConfiguration->isInjectionEnabled = false;
	engineConfiguration->isIgnitionEnabled = true;
	engineConfiguration->enableTrailingSparks = true;
	// At 200 RPM one degree takes 833 us, so 10 degrees is 8.3 ms: longer than the 6 ms cranking dwell.
	setTable(config->trailingSparkTable, 10);
	setWholeTimingTable(0);

	eth.fireTriggerEventsWithDuration(300);
	eth.fireTriggerEventsWithDuration(300);
	eth.smartFireRise(300);
	eth.executeActions();
	ASSERT_NEAR(200, Sensor::getOrZero(SensorType::Rpm), 1);
	ASSERT_FLOAT_EQ(6, engine->ignitionState.getDwell());

	// This tooth schedules the leading charge 289 ms later.
	eth.fireFall(300);
	eth.moveTimeForwardMs(290);
	eth.executeActions();
	EXPECT_TRUE(enginePins.coils[0].getLogicValue());
	EXPECT_FALSE(enginePins.trailingCoils[0].getLogicValue());

	// RPM drops to zero, so angles can no longer be converted to time.
	engine->OnTriggerSynchronizationLost();

	// Leading fires after its 6 ms dwell. The trailing fire it schedules runs right away.
	eth.moveTimeForwardMs(6);
	eth.executeActions();
	EXPECT_FALSE(enginePins.coils[0].getLogicValue());
	EXPECT_FALSE(enginePins.trailingCoils[0].getLogicValue());

	// The trailing charge was scheduled before sync loss and still runs, 8.3 ms after the leading charge.
	eth.moveTimeForwardMs(3);
	eth.executeActions();
	EXPECT_TRUE(enginePins.trailingCoils[0].getLogicValue());
	EXPECT_EQ(0, engine->engineState.overDwellCanceledCounter);

	// 9 ms later (1.5 * 6 ms dwell) the trailing coil is still charged: no watchdog discharged it.
	eth.moveTimeForwardMs(9);
	eth.executeActions();
	EXPECT_TRUE(enginePins.trailingCoils[0].getLogicValue());
	EXPECT_EQ(0, engine->engineState.overDwellCanceledCounter);
	EXPECT_EQ(0, engine->scheduler.size());
}

TEST(ignition, CylinderTimingTrim) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	// Base timing 15 degrees
	setTable(config->ignitionTable, 15);

	// negative numbers retard timing, positive advance
	setTable(config->ignTrims[0].table, -4);
	setTable(config->ignTrims[1].table, -2);
	setTable(config->ignTrims[2].table,  2);
	setTable(config->ignTrims[3].table,  4);

	// run the ignition math
	engine->periodicFastCallback();

	// Check that each cylinder gets the expected timing
	float unadjusted = 15;
	EXPECT_NEAR(engine->engineState.timingAdvance[0], unadjusted - 4, EPS4D);
	EXPECT_NEAR(engine->engineState.timingAdvance[1], unadjusted - 2, EPS4D);
	EXPECT_NEAR(engine->engineState.timingAdvance[2], unadjusted + 2, EPS4D);
	EXPECT_NEAR(engine->engineState.timingAdvance[3], unadjusted + 4, EPS4D);
}

TEST(ignition, negativeAdvance) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

  int rpm = 0;
  float load = 50;

	engineConfiguration->fixedTiming = -13;
	engineConfiguration->timingMode = TM_FIXED;
	// run the ignition math
	engine->periodicFastCallback();

	ASSERT_EQ(0, Sensor::getOrZero(SensorType::Rpm));

	ASSERT_EQ(DEFAULT_CRANKING_ANGLE, getCrankingAdvance(rpm, load));
	ASSERT_EQ(0, getAdvanceCorrections(load));
	ASSERT_EQ(707, engine->ignitionState.getWrappedAdvance(rpm, load));

	ASSERT_NEAR(-13, engine->ignitionState.baseIgnitionAdvance, EPS4D);
	ASSERT_NEAR(-13, engine->ignitionState.correctedIgnitionAdvance, EPS4D);
}

TEST(ignition, negativeAdvance2stroke) {
	EngineTestHelper eth(engine_type_e::SACHS);

	int rpm = 0;
	float load = 50;

	ASSERT_EQ(360, getEngineState()->engineCycle);

	engineConfiguration->fixedTiming = -13;
	engineConfiguration->timingMode = TM_FIXED;
	// run the ignition math
	engine->periodicFastCallback();

	ASSERT_EQ(0, Sensor::getOrZero(SensorType::Rpm));
	ASSERT_EQ(347, engine->ignitionState.getWrappedAdvance(rpm, load));

	ASSERT_NEAR(-13, engine->ignitionState.correctedIgnitionAdvance, EPS4D);
}

TEST(ignition, oddCylinderWastedSpark) {
	StrictMock<MockExecutor> mockExec;

	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engine->scheduler.setMockExecutor(&mockExec);
	engineConfiguration->cylindersCount = 1;
	engineConfiguration->firingOrder = FO_1;
	engineConfiguration->ignitionMode = IM_WASTED_SPARK;

	efitick_t nowNt1 = 1000000;
	efitick_t nowNt2 = 2222222;


	engine->rpmCalculator.oneDegreeUs = 100;

	{
		InSequence is;

		// Should schedule one dwell+fire pair:
		// Dwell 5 deg from now
		float nt1deg = USF2NT(engine->rpmCalculator.oneDegreeUs);
		efitick_t startTime = static_cast<efitick_t>(nowNt1 + nt1deg * 5);
		EXPECT_CALL(mockExec, schedule(testing::NotNull(), _, startTime, _));
		// Spark 15 deg from now
		efitick_t endTime = static_cast<efitick_t>(startTime + nt1deg * 10);
		EXPECT_CALL(mockExec, schedule(testing::NotNull(), _, endTime, _));
		EXPECT_CALL(mockExec, cancel(&engine->ignitionEvents.elements[0].overDwellTimer));

		// Should schedule second dwell+fire pair, the out of phase copy
		// Dwell 5 deg from now
		startTime = static_cast<efitick_t>(nowNt2 + nt1deg * 5);
		EXPECT_CALL(mockExec, schedule(testing::NotNull(), _, startTime, _));
		// Spark 15 deg from now
		endTime = static_cast<efitick_t>(startTime + nt1deg * 10);
		EXPECT_CALL(mockExec, schedule(testing::NotNull(), _, endTime, _));
	}

	engine->ignitionState.sparkDwell = 1;

	// dwell should start at 15 degrees ATDC and firing at 25 deg ATDC
	engine->ignitionState.dwellDurationAngle = 10;
	engine->engineState.timingAdvance[0] = -25;
	engine->engineState.useOddFireWastedSpark = true;
	engineConfiguration->minimumIgnitionTiming = -25;

	// expect to schedule the on-phase dwell and spark (not the wasted spark copy)
	onTriggerEventSparkLogic(1200, nowNt1, 10, 30);

	// The mock records timers but does not execute them. Complete this spark
	// and advance through the opposite half of its 360 degree interval.
	auto& event = engine->ignitionEvents.elements[0];
	turnSparkPinHighStartCharging(&event);
	fireSparkAndPrepareNextSchedule(&event);
	onTriggerEventSparkLogic(1200, nowNt1, 180, 210);

	// expect to schedule second events, the out-of-phase dwell and spark (the wasted spark copy)
	onTriggerEventSparkLogic(1200, nowNt2, 360 + 10, 360 + 30);
	EXPECT_FLOAT_EQ(-25, engine->outputChannels.ignitionAdvanceCyl[0]);
}

TEST(ignition, hardwareLatencyCorrection) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	// we dont need corrections nor diferent values on timing table for this test
	engineConfiguration->fixedTiming = 15;
	engineConfiguration->timingMode = TM_FIXED;
	engineConfiguration->sparkHardwareLatencyCorrection = 0;

	// simulate some RPM for the getSparkHardwareLatencyCorrection() func
	eth.smartFireTriggerEvents2(/*count*/2, /*delay*/ 20);
	eth.smartFireTriggerEvents2(/*count*/2, /*delay*/ 20);

	ASSERT_EQ(1500, Sensor::getOrZero(SensorType::Rpm));

	// default == no correction, should be 15 deg
	eth.engine.periodicFastCallback();
	ASSERT_NEAR(15, engine->engineState.timingAdvance[0], EPS4D);

	// 200us of latency correction, should be 16.8 deg (at 1500 rpm)
	engineConfiguration->sparkHardwareLatencyCorrection = 200;
	eth.engine.periodicFastCallback();
	ASSERT_NEAR(16.8, engine->engineState.timingAdvance[0], EPS4D);
}

// A trigger error drops phase sync, and ignition events prepared from then on are wasted spark.
// The error also invalidates the events prepared before it (and the injection schedule), so they
// are prepared again before they next fire: otherwise each cylinder fired once more on its single
// sequential coil, on a phase which is now a guess. Same fix as FOME commit 8bbe9297de.
TEST(ignition, triggerErrorInvalidatesSequentialEvents) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->cylindersCount = 4;
	engineConfiguration->firingOrder = FO_1_3_4_2;
	engineConfiguration->ignitionMode = IM_INDIVIDUAL_COILS;

	constexpr float rpm = 1000;
	engine->rpmCalculator.setRpmValue(rpm);
	engine->ignitionState.updateDwell(rpm, false);
	setArrayValues(engine->engineState.timingAdvance, 0.0f);

	auto& decoder = engine->triggerCentral.triggerState;
	decoder.setNeedsDisambiguation(true);
	decoder.syncEnginePhase(/*divider*/ 2, /*remainder*/ 0, /*engineCycle*/ 720);
	ASSERT_TRUE(decoder.hasSynchronizedPhase());
	ASSERT_EQ(IM_INDIVIDUAL_COILS, getCurrentIgnitionMode());

	initializeIgnitionActions();
	ASSERT_TRUE(engine->ignitionEvents.isReady);
	auto& event = engine->ignitionEvents.elements[0];
	ASSERT_EQ(nullptr, event.outputs[1]);
	engine->injectionEvents.isReady = true;

	decoder.onTriggerError();
	ASSERT_FALSE(decoder.hasSynchronizedPhase());
	ASSERT_EQ(IM_WASTED_SPARK, getCurrentIgnitionMode());

	EXPECT_FALSE(engine->ignitionEvents.isReady);
	EXPECT_FALSE(engine->injectionEvents.isReady);

	// the next tooth prepares the events again, now firing both coils of the pair
	initializeIgnitionActions();
	EXPECT_TRUE(engine->ignitionEvents.isReady);
	EXPECT_NE(nullptr, event.outputs[1]);
}

static void prepareCrankingDwell() {
	engineConfiguration->cylindersCount = 1;
	engineConfiguration->firingOrder = FO_1;
	engineConfiguration->ignitionMode = IM_ONE_COIL;
	engineConfiguration->isIgnitionEnabled = true;
	engineConfiguration->isInjectionEnabled = false;
	engineConfiguration->cranking.rpm = 400;
	engine->rpmCalculator.setRpmValue(250);
	ASSERT_TRUE(getEngineRotationState()->isCranking());
	engine->ignitionState.sparkDwell = 4;
	engine->ignitionState.dwellDurationAngle = 6;
	engine->engineState.timingAdvance[0] = -20;
	initializeIgnitionActions();
}

// Check the marker directly. A host that handles NaN correctly can still
// schedule sparks with a NaN marker and hide a portability bug.
TEST(ignition, CrankingRearmAcrossPhaseCorrection) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	const auto& event = engine->ignitionEvents.elements[0];
	const auto inactive = event.rearmAngle;
	EXPECT_TRUE(std::isfinite(inactive));
	EXPECT_LT(inactive, 0);

	prepareCrankingDwell();
	EXPECT_EQ(inactive, event.rearmAngle);
	onHalfCyclePhaseCorrection();
	EXPECT_EQ(inactive, event.rearmAngle);

	// First dwell starts at 14 degrees. Its guard is half a cycle later.
	const auto start = getTimeNowNt();
	onTriggerEventSparkLogic(250, start, 11, 20);
	ASSERT_FLOAT_EQ(374, event.rearmAngle);
	eth.setTimeAndInvokeEventsNt(start + US2NT(10000));
	ASSERT_FALSE(event.inFlight);

	onHalfCyclePhaseCorrection();
	EXPECT_FLOAT_EQ(14, event.rearmAngle);
	onHalfCyclePhaseCorrection();
	EXPECT_FLOAT_EQ(374, event.rearmAngle);

	// Passing the guard must restore the same finite inactive state.
	onTriggerEventSparkLogic(250, getTimeNowNt(), 370, 380);
	EXPECT_EQ(inactive, event.rearmAngle);
}

// At 250 RPM, the 11° tooth predicts charge at 14° (+2 ms) and spark at
// 20° (+6 ms). Vary the arrival of the 20° tooth after charging has begun.
static void checkCrankingDwell(int nextToothUs, float nextRpm) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	prepareCrankingDwell();
	// This pending plan retains both timing and dwell across background updates.
	engine->ignitionState.sparkDwell = 3;
	engine->engineState.timingAdvance[0] = 5;

	int charges = 0;
	int fires = 0;
	efitick_t charged = 0;
	efitick_t fired = 0;
	engine->onIgnitionEvent = [&](IgnitionEvent*, bool charging) {
		if (charging) {
			charges++;
			charged = getTimeNowNt();
		} else {
			fires++;
			fired = getTimeNowNt();
		}
	};

	const auto start = getTimeNowNt();
	const auto counter = engine->engineState.globalSparkCounter;
	onTriggerEventSparkLogic(250, start, 11, 20);
	ASSERT_EQ(2, engine->scheduler.size());
	EXPECT_FLOAT_EQ(-20, engine->outputChannels.ignitionAdvanceCyl[0]);
	const auto& event = engine->ignitionEvents.elements[0];
	EXPECT_EQ(event.dwellStartTimer.getMomentNt() + US2NT(4000), event.sparkEvent.eventScheduling.getMomentNt());
	eth.setTimeAndInvokeEventsNt(start + US2NT(2100));
	ASSERT_TRUE(enginePins.coils[0].getLogicValue());

	if (nextToothUs) {
		eth.setTimeAndInvokeEventsNt(start + US2NT(nextToothUs));
		engine->rpmCalculator.setRpmValue(nextRpm);
		engine->module<TriggerScheduler>()->scheduleEventsUntilNextTriggerTooth(nextRpm, getTimeNowNt(), 20, 29);
		onTriggerEventSparkLogic(nextRpm, getTimeNowNt(), 20, 29);
	}

	eth.setTimeAndInvokeEventsNt(start + US2NT(10000));
	engine->onIgnitionEvent = nullptr;
	EXPECT_EQ(1, charges);
	EXPECT_EQ(1, fires);
	EXPECT_EQ(counter + 1, engine->engineState.globalSparkCounter);
	EXPECT_FALSE(enginePins.coils[0].getLogicValue());
	EXPECT_NEAR(2000, NT2USF(charged - start), 0.1f);
	EXPECT_NEAR(4000, NT2USF(fired - charged), 0.1f);
	EXPECT_EQ(0, engine->engineState.overDwellCanceledCounter);
	EXPECT_EQ(0, engine->engineState.dwellUnderChargeCounter);
	EXPECT_EQ(0, engine->engineState.dwellOverChargeCounter);
}

TEST(ignition, CrankingDwellEarlyTooth) {
	checkCrankingDwell(4000, 375);
}

TEST(ignition, CrankingDwellLateTooth) {
	checkCrankingDwell(7500, 200);
}

TEST(ignition, CrankingDwellMissingTooth) {
	checkCrankingDwell(0, 0);
}

TEST(ignition, CrankingDwellTransitionToRunning) {
	checkCrankingDwell(3750, 400);
}

// Both edges originally shared a tooth. Acceleration moves the charge one tooth earlier.
// Keep dwell and advance constant so only the RPM changes between cycles.
TEST(ignition, RunningAccelerationRefreshesDwell) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->cylindersCount = 1;
	engineConfiguration->firingOrder = FO_1;
	engineConfiguration->ignitionMode = IM_ONE_COIL;
	engineConfiguration->isIgnitionEnabled = true;
	engineConfiguration->isInjectionEnabled = false;
	engineConfiguration->cranking.rpm = 600;
	setArrayValues(config->sparkDwellValues, 1.37f);
	setArrayValues(config->dwellVoltageCorrValues, 1.0f);
	engine->rpmCalculator.setRpmValue(680);
	engine->ignitionState.updateDwell(680, false);
	engine->engineState.timingAdvance[0] = 5;
	initializeIgnitionActions();

	// At 680 RPM the 1.37 ms dwell occupies 5.59 degrees. Both edges fall
	// in the final 11.25 degrees before TDC on a 32-tooth wheel.
	auto fireCycle = [&](float rpm) {
		engine->rpmCalculator.setRpmValue(rpm);
		engine->ignitionState.updateDwell(rpm, false);
		engine->engineState.timingAdvance[0] = 5;
		ASSERT_EQ(RUNNING, engine->rpmCalculator.getState());
		const auto start = getTimeNowNt();
		const auto tooth = sumTickAndFloat(start, USF2NT(11.25f * engine->rpmCalculator.oneDegreeUs));
		onTriggerEventSparkLogic(rpm, start, 697.5f, 708.75f);
		eth.setTimeAndInvokeEventsNt(tooth);
		EXPECT_EQ(rpm == 950, enginePins.coils[0].getLogicValue());
		engine->module<TriggerScheduler>()->scheduleEventsUntilNextTriggerTooth(rpm, tooth, 708.75f, 0);
		onTriggerEventSparkLogic(rpm, tooth, 708.75f, 0);
		eth.setTimeAndInvokeEventsNt(tooth + US2NT(400));
		ASSERT_TRUE(enginePins.coils[0].getLogicValue());
		eth.setTimeAndInvokeEventsNt(tooth + US2NT(2500));
		ASSERT_FALSE(enginePins.coils[0].getLogicValue());
	};

	fireCycle(680);
	EXPECT_NEAR(1, engine->engineState.dwellActualRatio, 0.002f);
	EXPECT_EQ(0, engine->engineState.dwellUnderChargeCounter);

	// Reusing the 680 RPM angle at 950 RPM gives only 0.981 ms.
	onTriggerEventSparkLogic(680, getTimeNowNt(), 330, 380);
	eth.setTimeAndInvokeEventsNt(getTimeNowNt() + MS2NT(125));
	fireCycle(950);
	EXPECT_NEAR(1, engine->engineState.dwellActualRatio, 0.002f);
	EXPECT_EQ(0, engine->engineState.dwellUnderChargeCounter);
	EXPECT_EQ(0, engine->engineState.overDwellCanceledCounter);
}

static void setupRunningSpark(float advance, float dwellMs) {
	engineConfiguration->cylindersCount = 1;
	engineConfiguration->firingOrder = FO_1;
	engineConfiguration->ignitionMode = IM_ONE_COIL;
	engineConfiguration->isIgnitionEnabled = true;
	engineConfiguration->isInjectionEnabled = false;
	engineConfiguration->cranking.rpm = 600;
	engine->rpmCalculator.setRpmValue(1000);
	engine->ignitionState.sparkDwell = dwellMs;
	engine->ignitionState.dwellDurationAngle = dwellMs * 6;
	engine->engineState.timingAdvance[0] = advance;
	initializeIgnitionActions();
}

// [tag:overdwell] At 1000 RPM a spark 3 degrees after TDC needs a 500 us
// timer on the TDC tooth. Slowing down can put that timer past the watchdog.
static void checkRunningFireAfterPromotion(bool lateTooth) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupRunningSpark(-3, 2);
	int fireCount = 0;
	engine->onIgnitionEvent = [&](IgnitionEvent*, bool charging) {
		if (!charging) {
			fireCount++;
		}
	};

	const auto start = getTimeNowNt();
	onTriggerEventSparkLogic(1000, start, 708, 0);
	// Charge at +500 us. TDC schedules spark at +2500 or +3700 us.
	const auto tdc = start + US2NT(lateTooth ? 3200 : 2000);
	eth.setTimeAndInvokeEventsNt(tdc);
	ASSERT_TRUE(enginePins.coils[0].getLogicValue());
	engine->module<TriggerScheduler>()->scheduleEventsUntilNextTriggerTooth(1000, tdc, 0, 12);

	// The watchdog at +3500 us must remain armed until discharge.
	EXPECT_EQ(2, engine->scheduler.size());
	const int fireUs = lateTooth ? 3500 : 2500;
	eth.setTimeAndInvokeEventsNt(start + US2NT(fireUs - 10));
	EXPECT_TRUE(enginePins.coils[0].getLogicValue());
	eth.setTimeAndInvokeEventsNt(start + US2NT(fireUs + 10));
	EXPECT_FALSE(enginePins.coils[0].getLogicValue());
	EXPECT_EQ(0, engine->scheduler.size());

	// The other timer must never fire, even after both deadlines have passed.
	eth.setTimeAndInvokeEventsNt(start + US2NT(3800));
	EXPECT_EQ(1, fireCount);
	EXPECT_NEAR(lateTooth ? 1.5f : 1.0f, engine->engineState.dwellActualRatio, 0.001f);
	EXPECT_EQ(lateTooth ? 1 : 0, engine->engineState.overDwellCanceledCounter);
	EXPECT_EQ(lateTooth, hasRecentWarningCode(ObdCode::CUSTOM_Ignition_Coil_Overcharge_1));
	EXPECT_EQ(lateTooth ? 1 : 0, eth.getWarningCounter());
	engine->onIgnitionEvent = nullptr;
}

TEST(ignition, RunningLateFireAfterPromotion) {
	checkRunningFireAfterPromotion(true);
}

TEST(ignition, RunningNormalFireAfterPromotion) {
	checkRunningFireAfterPromotion(false);
}

TEST(ignition, RunningRefreshWithBothDwellStartsBehindTooth) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->alwaysInstantRpm = true;
	setupRunningSpark(6, 1);
	// Sync was regained after the 708 degree start. Moving it to 707
	// must not create a partial charge on the 710 degree tooth.
	engine->engineState.timingAdvance[0] = 7;
	onTriggerEventSparkLogic(1000, getTimeNowNt(), 710, 716);
	EXPECT_FLOAT_EQ(707, engine->ignitionEvents.elements[0].dwellAngle);
	EXPECT_EQ(0, engine->scheduler.size());
	EXPECT_FALSE(enginePins.coils[0].getLogicValue());
}

TEST(ignition, RunningAdvanceMovesDwellBehindCurrentTooth) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupRunningSpark(2, 1);
	auto& event = engine->ignitionEvents.elements[0];
	// Old start 712. Latest request moves start to 704 and spark to 716.
	const auto start = getTimeNowNt();
	onTriggerEventSparkLogic(1000, start, 700, 706);
	ASSERT_EQ(0, engine->scheduler.size());
	engine->ignitionState.sparkDwell = 2;
	engine->engineState.timingAdvance[0] = 4;
	const auto tooth = start + US2NT(1000);
	eth.setTimeAndInvokeEventsNt(tooth);
	onTriggerEventSparkLogic(1000, tooth, 706, 712);
	eth.executeActions();
	EXPECT_TRUE(enginePins.coils[0].getLogicValue());
	EXPECT_FLOAT_EQ(2, event.sparkDwell);
	EXPECT_FLOAT_EQ(716, event.sparkAngle);
	// A retard after scheduling cannot move this spark or repeat it after fire.
	engine->engineState.timingAdvance[0] = -12;
	engine->ignitionState.sparkDwell = 1;
	eth.setTimeAndInvokeEventsNt(tooth + US2NT(1000));
	engine->module<TriggerScheduler>()->scheduleEventsUntilNextTriggerTooth(1000, getTimeNowNt(), 712, 0);
	onTriggerEventSparkLogic(1000, getTimeNowNt(), 712, 0);
	EXPECT_FLOAT_EQ(716, event.sparkAngle);
	eth.setTimeAndInvokeEventsNt(tooth + US2NT(1700));
	EXPECT_FALSE(enginePins.coils[0].getLogicValue());
	EXPECT_NEAR(10.0f / 12, engine->engineState.dwellActualRatio, 0.002f);
	onTriggerEventSparkLogic(1000, getTimeNowNt(), 0, 10);
	EXPECT_EQ(0, engine->scheduler.size());
	EXPECT_EQ(0, engine->engineState.overDwellCanceledCounter);
}

TEST(ignition, RunningRetardMovesUnscheduledDwellToLaterTooth) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	auto& loggedAdvance = engine->outputChannels.ignitionAdvanceCyl[0];
	loggedAdvance = 9.0f;
	setupRunningSpark(6, 1);
	EXPECT_FLOAT_EQ(9, loggedAdvance);
	const auto start = getTimeNowNt();
	// The new target crosses TDC. The old 708 degree start must be ignored.
	engine->engineState.timingAdvance[0] = 718;
	onTriggerEventSparkLogic(1000, start, 706, 712);
	ASSERT_EQ(0, engine->scheduler.size());
	EXPECT_FLOAT_EQ(9, loggedAdvance);
	eth.setTimeAndInvokeEventsNt(start + US2NT(1000));
	onTriggerEventSparkLogic(1000, getTimeNowNt(), 712, 0);
	EXPECT_FLOAT_EQ(-2, loggedAdvance);
	engine->engineState.timingAdvance[0] = 12;
	eth.setTimeAndInvokeEventsNt(start + US2NT(1800));
	ASSERT_TRUE(enginePins.coils[0].getLogicValue());
	eth.setTimeAndInvokeEventsNt(start + US2NT(2333));
	engine->module<TriggerScheduler>()->scheduleEventsUntilNextTriggerTooth(1000, getTimeNowNt(), 0, 6);
	onTriggerEventSparkLogic(1000, getTimeNowNt(), 0, 6);
	eth.setTimeAndInvokeEventsNt(start + US2NT(2700));
	EXPECT_FALSE(enginePins.coils[0].getLogicValue());
	EXPECT_FLOAT_EQ(-2, loggedAdvance);
	EXPECT_NEAR(1, engine->engineState.dwellActualRatio, 0.002f);
	EXPECT_EQ(0, engine->engineState.overDwellCanceledCounter);
}

TEST(ignition, SparkCutPreservesLastScheduledAdvance) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupRunningSpark(2, 1);
	engine->outputChannels.ignitionAdvanceCyl[0] = 9.0f;
	getLimpManager()->fatalError();
	onTriggerEventSparkLogic(1000, getTimeNowNt(), 710, 0);
	ASSERT_TRUE(engine->ignitionEvents.elements[0].wasSparkLimited);
	EXPECT_FLOAT_EQ(9, engine->outputChannels.ignitionAdvanceCyl[0]);
}

TEST(ignition, RunningSameToothUsesCurrentRpmAndSurvivesRebuild) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupRunningSpark(2, 1.37f);
	engine->rpmCalculator.setRpmValue(680);
	engine->ignitionState.dwellDurationAngle = 1.37f * 0.006f * 680;
	initializeIgnitionActions();

	// Change speed between fast callbacks. Both edges still fit on this tooth.
	engine->rpmCalculator.setRpmValue(950);
	const auto start = getTimeNowNt();
	onTriggerEventSparkLogic(950, start, 708.75f, 0);
	ASSERT_EQ(2, engine->scheduler.size());
	ASSERT_FALSE(enginePins.coils[0].getLogicValue());

	// Rebuilding after dispatch, even before charge starts, must preserve
	// the pulse and its saved duration for dwell diagnostics.
	engine->engineState.timingAdvance[0] = 4;
	engine->ignitionState.sparkDwell = 3;
	engine->ignitionState.dwellDurationAngle = 17.1f;
	initializeIgnitionActions();
	auto& event = engine->ignitionEvents.elements[0];
	EXPECT_FLOAT_EQ(718, event.sparkAngle);
	EXPECT_FLOAT_EQ(1.37f, event.sparkDwell);

	// Charge at +253 us and fire at +1623 us. The 680 RPM plan would
	// only start at +642 us, leaving 0.981 ms for charge.
	eth.setTimeAndInvokeEventsNt(start + US2NT(240));
	EXPECT_FALSE(enginePins.coils[0].getLogicValue());
	eth.setTimeAndInvokeEventsNt(start + US2NT(270));
	EXPECT_TRUE(enginePins.coils[0].getLogicValue());
	eth.setTimeAndInvokeEventsNt(start + US2NT(1610));
	EXPECT_TRUE(enginePins.coils[0].getLogicValue());
	eth.setTimeAndInvokeEventsNt(start + US2NT(1640));
	EXPECT_FALSE(enginePins.coils[0].getLogicValue());
	EXPECT_NEAR(1, engine->engineState.dwellActualRatio, 0.002f);
	EXPECT_EQ(0, engine->engineState.dwellUnderChargeCounter);
	EXPECT_FLOAT_EQ(3, event.sparkDwell);
	EXPECT_FLOAT_EQ(716, event.sparkAngle);
	EXPECT_FLOAT_EQ(2, engine->outputChannels.ignitionAdvanceCyl[0]);
}

TEST(ignition, RunningAdvancePastSparkDoesNotCharge) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupRunningSpark(2, 1);
	// Old charge at 712, spark at 718. The new spark is already behind us.
	engine->engineState.timingAdvance[0] = 15;
	onTriggerEventSparkLogic(1000, getTimeNowNt(), 706, 714);
	eth.executeActions();
	EXPECT_FALSE(enginePins.coils[0].getLogicValue());
	EXPECT_EQ(0, engine->scheduler.size());
	EXPECT_EQ(0, engine->getBailedOnDwellCount());
}

TEST(ignition, phaseCorrectionDuringWastedDwell) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setCrankOperationMode();
	eth.setTriggerType(trigger_type_e::TT_TOOTHED_WHEEL_60_2);
	setupRunningSpark(-3, 2);
	engineConfiguration->cylindersCount = 4;
	engineConfiguration->firingOrder = FO_1_3_4_2;
	engineConfiguration->ignitionMode = IM_WASTED_SPARK;
	engine->engineState.useOddFireWastedSpark = false;
	initializeIgnitionActions();

	// At 1000 RPM charge begins at +500 us. Fire is queued for 3 degrees ATDC.
	const auto start = getTimeNowNt();
	onTriggerEventSparkLogic(1000, start, 708, 0);
	eth.setTimeAndInvokeEventsNt(start + US2NT(1500));
	ASSERT_TRUE(enginePins.coils[0].getLogicValue());
	auto& tc = engine->triggerCentral;
	ASSERT_EQ(360, tc.syncEnginePhaseAndReport(2, 1 - tc.triggerState.getSynchronizationCounter() % 2));
	const auto tdc = start + US2NT(2000);
	eth.setTimeAndInvokeEventsNt(tdc);
	engine->module<TriggerScheduler>()->scheduleEventsUntilNextTriggerTooth(1000, tdc, 360, 372);
	eth.setTimeAndInvokeEventsNt(start + US2NT(2490));
	EXPECT_TRUE(enginePins.coils[0].getLogicValue());
	eth.setTimeAndInvokeEventsNt(start + US2NT(2510));
	// The spark fires on time and cancels the watchdog.
	EXPECT_FALSE(enginePins.coils[0].getLogicValue());
	eth.setTimeAndInvokeEventsNt(start + US2NT(3510));
	EXPECT_FALSE(enginePins.coils[0].getLogicValue());
	EXPECT_EQ(0, engine->engineState.overDwellCanceledCounter);
	EXPECT_NEAR(1.0f, engine->engineState.dwellActualRatio, 0.001f);
}
