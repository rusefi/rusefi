/*
 * @file spark_logic.cpp
 *
 * @date Sep 15, 2016
 * @author Andrey Belomutskiy, (c) 2012-2020
 */

#include "pch.h"

#include "spark_logic.h"

#include "utlist.h"
#include "event_queue.h"

#include "knock_logic.h"

#if EFI_ENGINE_CONTROL

#if EFI_UNIT_TEST
extern bool verboseMode;
#endif /* EFI_UNIT_TEST */

#if EFI_PRINTF_FUEL_DETAILS || FUEL_MATH_EXTREME_LOGGING
	extern bool printFuelDebug;
#endif // EFI_PRINTF_FUEL_DETAILS

#if !EFI_UNIT_TEST
// only consumed by the skipped-spark detection in startDwellByTurningSparkPinHigh()
static const char *prevSparkName = nullptr;
#endif // EFI_UNIT_TEST

static void fireSparkBySettingPinLow(IgnitionEvent *event, IgnitionOutputPin *output) {
#if SPARK_EXTREME_LOGGING
	efiPrintf("[%s] %d spark goes low revolution %d tick %d current value %d",
		event->getOutputForLoggins()->getName(), event->sparkCounter,
		getRevolutionCounter(),  time2print(getTimeNowUs()),
		output->currentLogicValue);
#endif /* SPARK_EXTREME_LOGGING */

	/**
	 * there are two kinds of 'out-of-order'
	 * 1) low goes before high, everything is fine afterwards
	 *
	 * 2) we have an un-matched low followed by legit pairs
	 */
	output->signalFallSparkId = event->sparkCounter;

	if (!output->currentLogicValue && !event->wasSparkLimited && !event->wasSparkCanceled) {
#if SPARK_EXTREME_LOGGING
		efiPrintf("out-of-order coil off %s", output->getName());
#endif /* SPARK_EXTREME_LOGGING */
		warning(ObdCode::CUSTOM_OUT_OF_ORDER_COIL, "out-of-order coil off %s", output->getName());
	}
	output->setLow();
}

static void assertPinAssigned(IgnitionOutputPin* output) {
	if (!output->isInitialized()) {
		warning(ObdCode::CUSTOM_OBD_COIL_PIN_NOT_ASSIGNED, "Pin Not Assigned check configuration #%s", output->getName()); \
	}
}

/**
 * @param cylinderIndex from 0 to cylinderCount, not cylinder number
 */
static int getIgnitionPinForIndex(int cylinderIndex, ignition_mode_e ignitionMode) {
	switch (ignitionMode) {
	case IM_ONE_COIL:
		return 0;
	case IM_WASTED_SPARK: {
		if (engineConfiguration->cylindersCount == 1) {
			// we do not want to divide by zero
			return 0;
		}
		return cylinderIndex % (engineConfiguration->cylindersCount / 2);
	}
	case IM_INDIVIDUAL_COILS:
		return cylinderIndex;
	case IM_TWO_COILS:
		return cylinderIndex % 2;

	default:
		// [tag:user_facing_ini_labels] Qualify the ignition INI's "Mode" field.
		firmwareError(ObdCode::CUSTOM_OBD_IGNITION_MODE, "Invalid Ignition Mode: %d", engineConfiguration->ignitionMode);
		return 0;
	}
}

static void updateIgnitionAngles(IgnitionEvent *event, angle_t advance, angle_t dwellDegrees, floatms_t dwellMs) {
	// Convert wrapped retard (e.g. 710 degrees) to signed advance.
	if (advance > 360) {
		advance -= 720;
	}

	event->sparkAngle = wrapAngleMethod(event->firingOffset - advance, "sparkAngle", ObdCode::CUSTOM_ERR_6550);
	event->dwellAngle = wrapAngleMethod(event->sparkAngle - dwellDegrees, "dwellAngle", ObdCode::CUSTOM_ERR_6550);
	event->sparkDwell = dwellMs;
}

static void prepareCylinderIgnitionSchedule(angle_t dwellAngleDuration, floatms_t sparkDwell, IgnitionEvent *event) {
	auto ignitionMode = getCurrentIgnitionMode();

	// On an odd cylinder (or odd fire) wasted spark engine, map outputs as if in sequential.
	// During actual scheduling, the events just get scheduled every 360 deg instead
	// of every 720 deg.
	if (ignitionMode == IM_WASTED_SPARK && engine->engineState.useOddFireWastedSpark) {
		ignitionMode = IM_INDIVIDUAL_COILS;
	}

	const int index = getIgnitionPinForIndex(event->cylinderIndex, ignitionMode);
	const int coilIndex = getCylinderNumberAtIndex(index);
	event->coilIndex = coilIndex;

	// The odd-fire offset belongs to the firing cylinder even when coils are shared.
	event->firingOffset = getPerCylinderFiringOrderOffset(event->cylinderIndex, getCylinderNumberAtIndex(event->cylinderIndex));
	updateIgnitionAngles(event, getEngineState()->timingAdvance[coilIndex], dwellAngleDuration, sparkDwell);

	engine->outputChannels.currentIgnitionMode = static_cast<uint8_t>(ignitionMode);

	IgnitionOutputPin *output = &enginePins.coils[coilIndex];
	event->outputs[0] = output;
	IgnitionOutputPin *secondOutput;

	// We need two outputs if:
	//  - we are running wasted spark, and have "two wire" mode enabled
	//  - We are running sequential mode, but we're cranking, so we should run in two wire wasted mode (not one wire wasted)
	bool isTwoWireWasted = engineConfiguration->twoWireBatchIgnition || (engineConfiguration->ignitionMode == IM_INDIVIDUAL_COILS);
	if (ignitionMode == IM_WASTED_SPARK && isTwoWireWasted) {
		int secondIndex = index + engineConfiguration->cylindersCount / 2;
		int secondCoilIndex = getCylinderNumberAtIndex(secondIndex);
		secondOutput = &enginePins.coils[secondCoilIndex];
		assertPinAssigned(secondOutput);
	} else {
		secondOutput = nullptr;
	}

	assertPinAssigned(output);

	event->outputs[1] = secondOutput;

#if FUEL_MATH_EXTREME_LOGGING
	if (printFuelDebug) {
		efiPrintf("addIgnitionEvent %s angle=%.1f", output->getName(), event->dwellAngle);
	}
	//	efiPrintf("addIgnitionEvent %s ind=%d", output->name, event->dwellPosition->eventIndex);
#endif /* FUEL_MATH_EXTREME_LOGGING */
}

static void fireTrailingSpark(IgnitionEvent* event) {
	IgnitionOutputPin* pin = &enginePins.trailingCoils[event->coilIndex];
#if SPARK_EXTREME_LOGGING
	efiPrintf("fireTrailingSpark %s", pin->getName());
#endif /* SPARK_EXTREME_LOGGING */
	pin->setLow();
	engine->scheduler.cancel(&event->trailingOverDwellTimer);
}

static void overFireTrailingSpark(IgnitionEvent* event) {
	engine->engineState.overDwellCanceledCounter++;
	fireTrailingSpark(event);
}

static void chargeTrailingSpark(IgnitionEvent* event) {
	IgnitionOutputPin* pin = &enginePins.trailingCoils[event->coilIndex];
#if SPARK_EXTREME_LOGGING
	efiPrintf("chargeTrailingSpark %s", pin->getName());
#endif /* SPARK_EXTREME_LOGGING */
	pin->setHigh();

	// [tag:overdwell] The trailing fire is scheduled by the leading fire and can run
	// before this charge, so the trailing coil keeps its own deadline.
	efitick_t fireTime = sumTickAndFloat(getTimeNowNt(), MSF2NT(1.5f * event->sparkDwell));
	engine->scheduler.schedule("trailing overdwell", &event->trailingOverDwellTimer, fireTime,
		action_s::make<overFireTrailingSpark>(event));
}

static void overFireSparkAndPrepareNextSchedule(IgnitionEvent *event) {
#if SPARK_EXTREME_LOGGING
	efiPrintf("[%s] %d %s",
		event->getOutputForLoggins()->getName(), event->sparkCounter,
		__func__);
#endif /* SPARK_EXTREME_LOGGING */
	float actualDwellMs = event->actualDwellTimer.getElapsedSeconds() * 1e3f;

	// Coastdown can miss the scheduled firing tooth. Keep the protective
	// discharge below active, but do not report it as a fault after a stop request.
	if (!getLimpManager()->shutdownController.isEngineStop(getTimeNowNt())) {
		warning((ObdCode)((int)ObdCode::CUSTOM_Ignition_Coil_Overcharge_1 + event->cylinderIndex),
			"cylinder %d %s overcharge %f ms",
			event->cylinderIndex + 1, event->outputs[0]->getName(), actualDwellMs);
	}

	// The firing tooth may already have moved the spark to the time queue.
	engine->module<TriggerScheduler>()->cancel(&event->sparkEvent);
	engine->scheduler.cancel(&event->sparkEvent.eventScheduling);

	engine->engineState.overDwellCanceledCounter++;
	event->wasSparkCanceled = true;
	fireSparkAndPrepareNextSchedule(event);
}

// Prepare a baseline for the next firing after the final discharge.
// Running teeth can refine this plan until the next charge is scheduled.
void fireSparkAndPrepareNextSchedule(IgnitionEvent *event) {
#if EFI_UNIT_TEST
	if (engine->onIgnitionEvent) {
		engine->onIgnitionEvent(event, false);
	}
#endif

	bool hasChargedOutput = false;
	for (auto* output : event->chargedOutputs) {
		hasChargedOutput |= output != nullptr;
	}

	for (int i = 0; i< MAX_OUTPUTS_FOR_IGNITION;i++) {
		IgnitionOutputPin *output = hasChargedOutput ? event->chargedOutputs[i] : event->outputs[i];

		if (output) {
			fireSparkBySettingPinLow(event, output);
		}
		event->chargedOutputs[i] = nullptr;
	}

	efitick_t nowNt = getTimeNowNt();
	engine->scheduler.cancel(&event->overDwellTimer);

#if EFI_TOOTH_LOGGER
	LogTriggerCoilState(nowNt, event->coilIndex, false);
#endif // EFI_TOOTH_LOGGER
	if (!event->wasSparkLimited) {
		/**
		 * ratio of desired dwell duration to actual dwell duration gives us some idea of how good is input trigger jitter
		 */
		float actualDwellMs = event->actualDwellTimer.getElapsedSeconds(nowNt) * 1e3f;
		// Compare against the dwell this spark was charged for: the main spark's from the dwell
		// table, or the (usually much shorter) multispark dwell for a restrike
		float intendedDwellMs = event->isRestrike ? engine->engineState.multispark.dwellMs : event->sparkDwell;
		float ratio = actualDwellMs / intendedDwellMs;

		if (ratio > 1.2f) {
			engine->engineState.dwellOverChargeCounter++;
		} else if (ratio < 0.8f) {
			engine->engineState.dwellUnderChargeCounter++;
		}
		engine->engineState.dwellActualRatio = ratio;
	}

	// now that we've just fired a coil let's prepare the new schedule for the next engine revolution

	angle_t dwellAngleDuration = engine->ignitionState.dwellDurationAngle;
	floatms_t sparkDwell = engine->ignitionState.getDwell();
	if (std::isnan(dwellAngleDuration) || std::isnan(sparkDwell)) {
		// we are here if engine has just stopped
		event->inFlight = false;
		return;
	}

	// If there are more sparks to fire, schedule them
	if (event->sparksRemaining > 0) {
		event->sparksRemaining--;
		event->isRestrike = true;

		// each restrike is its own spark: grab a fresh id, otherwise the out-of-order
		// protection in startDwellByTurningSparkPinHigh bails restrike dwell since
		// signalFallSparkId already matches this event's sparkCounter
		event->sparkCounter = engine->engineState.globalSparkCounter++;

		efitick_t nextDwellStart = nowNt + engine->engineState.multispark.delay;
		efitick_t nextFiring = nextDwellStart + engine->engineState.multispark.dwell;
#if SPARK_EXTREME_LOGGING
		efiPrintf("schedule multispark");
#endif /* SPARK_EXTREME_LOGGING */

		// We can schedule both of these right away, since we're going for "asap" not "particular angle"
		engine->scheduler.schedule("dwell", &event->dwellStartTimer, nextDwellStart, action_s::make<turnSparkPinHighStartCharging>( event ));
		engine->scheduler.schedule("firing", &event->sparkEvent.eventScheduling, nextFiring, action_s::make<fireSparkAndPrepareNextSchedule>( event ));
	} else {
		event->isRestrike = false;

		if (engineConfiguration->enableTrailingSparks) {
#if SPARK_EXTREME_LOGGING
			efiPrintf("scheduleByAngle TrailingSparks");
#endif /* SPARK_EXTREME_LOGGING */

			// Trailing sparks are enabled - schedule an event for the corresponding trailing coil
			scheduleByAngle(
				&event->trailingSparkFire, nowNt, engine->ignitionState.trailingSparkAngle,
				action_s::make<fireTrailingSpark>( event )
			);
		}

		// If all events have been scheduled, prepare for next time.
		prepareCylinderIgnitionSchedule(dwellAngleDuration, sparkDwell, event);
		event->inFlight = false;
	}

	engine->onSparkFireKnockSense(event->cylinderIndex, nowNt);
}

static bool startDwellByTurningSparkPinHigh(IgnitionEvent *event, IgnitionOutputPin *output) {
	// todo: no reason for this to be disabled in unit_test mode?!
#if ! EFI_UNIT_TEST

	if (Sensor::getOrZero(SensorType::Rpm) > 2 * engineConfiguration->cranking.rpm) {
		const char *outputName = output->getName();
		if (prevSparkName == outputName && getCurrentIgnitionMode() != IM_ONE_COIL) {
			warning(ObdCode::CUSTOM_OBD_SKIPPED_SPARK, "looks like skipped spark event revolution=%d [%s]", getRevolutionCounter(), outputName);
		}
		prevSparkName = outputName;
	}
#endif /* EFI_UNIT_TEST */


#if SPARK_EXTREME_LOGGING
	efiPrintf("[%s] %d spark goes high revolution %d tick %d current value %d",
		event->getOutputForLoggins()->getName(), event->sparkCounter,
		getRevolutionCounter(), time2print(getTimeNowUs()),
		output->currentLogicValue, event->sparkCounter);
#endif /* SPARK_EXTREME_LOGGING */

	// Reset error flag(s)
	event->wasSparkCanceled = false;

	if (output->signalFallSparkId >= event->sparkCounter) {
	  /**
	   * fact: we schedule both start of dwell and spark firing using a combination of time and trigger event domain
	   * in case of bad/noisy signal we can get unexpected trigger events and a small time delay for spark firing before
	   * we even start dwell if it scheduled with a longer time-only delay with fewer trigger events
	   *
	   * here we are detecting such out-of-order processing and choose the safer route of not even starting dwell
	   * [tag] #6349
	   */

#if SPARK_EXTREME_LOGGING
		efiPrintf("[%s] bail spark dwell\n", output->getName());
#endif /* SPARK_EXTREME_LOGGING */
		// let's save this coil if things do not look right
		engine->engineState.sparkOutOfOrderCounter++;
		return true;
	}

	output->setHigh();
	return false;
}

void turnSparkPinHighStartCharging(IgnitionEvent *event) {
	efitick_t nowNt = getTimeNowNt();

	event->actualDwellTimer.reset(nowNt);

  bool skippedDwellDueToTriggerNoised = false;
	for (int i = 0; i< MAX_OUTPUTS_FOR_IGNITION;i++) {
		IgnitionOutputPin *output = event->outputs[i];
		event->chargedOutputs[i] = nullptr;
		if (output != NULL) {
		  // at the moment we have a funny xor as if outputs could have different destiny. That's probably an over exaggeration,
		  // realistically it should be enough to check the sequencing of only the first output but that would be less elegant
		  //
		  // maybe it would have need nicer if instead of an array of outputs we had a linked list of outputs? but that's just daydreaming.
			bool skipped = startDwellByTurningSparkPinHigh(event, output);
			skippedDwellDueToTriggerNoised |= skipped;
			if (!skipped) {
				event->chargedOutputs[i] = output;
			}
		}
	}

#if EFI_UNIT_TEST
	engine->incrementBailedOnDwellCount();
#endif


  if (!skippedDwellDueToTriggerNoised) {

#if EFI_UNIT_TEST
  	if (engine->onIgnitionEvent) {
  		engine->onIgnitionEvent(event, true);
  	}
#endif

#if EFI_TOOTH_LOGGER
		LogTriggerCoilState(nowNt, event->coilIndex, true);
#endif // EFI_TOOTH_LOGGER
  }


	if (engineConfiguration->enableTrailingSparks) {
		// Trailing sparks are enabled - schedule an event for the corresponding trailing coil
		scheduleByAngle(
			&event->trailingSparkCharge, nowNt, engine->ignitionState.trailingSparkAngle,
			action_s::make<chargeTrailingSpark>( event )
		);
	}
}


static void scheduleSparkEvent(bool limitedSpark, IgnitionEvent *event,
		float rpm, float dwellMs, float dwellAngle, float sparkAngle, efitick_t edgeTimestamp, float currentPhase, float nextPhase) {
	UNUSED(rpm);

	float angleOffset = dwellAngle - currentPhase;
	if (angleOffset < 0) {
		angleOffset += engine->engineState.engineCycle;
	}

	// For single-tooth triggers (currentPhase == nextPhase), all dwell angles map to the
	// same trigger tooth. When the dwell angle is just below the current phase, the offset
	// wraps to nearly a full engine cycle, scheduling the dwell far in the future
	// Clamp to 0 so the spark starts immediately.
	if (currentPhase == nextPhase && angleOffset > engine->engineState.engineCycle / 2) {
		angleOffset = 0;
#if SPARK_EXTREME_LOGGING
	    efiPrintf("Clamping spark dwell to current phase due to single-tooth trigger");
#endif /* SPARK_EXTREME_LOGGING */
	}

	/**
	 * By the way 32-bit value should hold at least 400 hours of events at 6K RPM x 12 events per revolution
	 * [tag:duration_limit]
	 */
	event->sparkCounter = engine->engineState.globalSparkCounter++;
	event->wasSparkLimited = limitedSpark;
	event->isRestrike = false;

	efitick_t chargeTime = 0;

	/**
	 * The start of charge is always within the current trigger event range, so just plain time-based scheduling
	 */
	if (!limitedSpark) {
		// Log the committed plan before scheduling can run callbacks inline.
		// The saved angle excludes the 360 degree shift of a wasted spark.
		const angle_t advance = wrapAngleMethod(event->firingOffset - event->sparkAngle, "committedAdvance");
		const angle_t cycle = engine->engineState.engineCycle;
		engine->outputChannels.ignitionAdvanceCyl[event->cylinderIndex] = advance > cycle / 2 ? advance - cycle : advance;

#if SPARK_EXTREME_LOGGING
		efiPrintf("[%s] %d sparkUp scheduling revolution %d angle %.1f (+%.1f) later",
			event->getOutputForLoggins()->getName(), event->sparkCounter,
			getRevolutionCounter(), dwellAngle, angleOffset);
#endif /* SPARK_EXTREME_LOGGING */

		/**
		 * Note how we do not check if spark is limited or not while scheduling 'spark down'
		 * This way we make sure that coil dwell started while spark was enabled would fire and not burn
		 * the coil.
		 */
		chargeTime = scheduleByAngle(&event->dwellStartTimer, edgeTimestamp, angleOffset, action_s::make<turnSparkPinHighStartCharging>( event ));

#if EFI_UNIT_TEST
		engine->onScheduleTurnSparkPinHighStartCharging(*event, edgeTimestamp, angleOffset, chargeTime);
#endif

#if SPARK_EXTREME_LOGGING
		efitimeus_t chargeTimeUs = NT2US(chargeTime);
		efiPrintf("[%s] %d sparkUp scheduled at %d ticks (%d.%06d)",
			event->getOutputForLoggins()->getName(), event->sparkCounter,
			time2print(chargeTime), time2print(chargeTimeUs / (1000 * 1000)), time2print(chargeTimeUs % (1000 * 1000)));
#endif /* SPARK_EXTREME_LOGGING */

		event->sparksRemaining = engine->engineState.multispark.count;
	} else {
		// don't fire multispark if spark is cut completely!
		event->sparksRemaining = 0;

#if SPARK_EXTREME_LOGGING
		efiPrintf("[%s] %d sparkUp NOT scheduled because of limitedSpark",
			event->getOutputForLoggins()->getName(), event->sparkCounter);
#endif /* SPARK_EXTREME_LOGGING */
	}

	/**
	 * Spark event is often happening during a later trigger event timeframe
	 */

	efiAssertVoid(ObdCode::CUSTOM_ERR_6591, !std::isnan(sparkAngle), "findAngle#4");
	assertAngleRange(sparkAngle, "findAngle#a5", ObdCode::CUSTOM_ERR_6549);

#if SPARK_EXTREME_LOGGING
	efiPrintf("[%s] %d sparkDown scheduling revolution %d angle %.1f",
		event->getOutputForLoggins()->getName(), event->sparkCounter,
		getRevolutionCounter(), sparkAngle);
#endif /* FUEL_MATH_EXTREME_LOGGING */


	// During cranking the next tooth can arrive early, late, or not at all.
	// Use the dwell-start tooth for both timers so RPM changes cannot stretch
	// or truncate the pulse. A cut has no charge time and still needs spark down.
	if (!limitedSpark && getEngineRotationState()->isCranking()) {
		const efitick_t fireTime = sumTickAndFloat(chargeTime, MSF2NT(dwellMs));
		engine->scheduler.schedule("spark", &event->sparkEvent.eventScheduling, fireTime,
			action_s::make<fireSparkAndPrepareNextSchedule>(event));
		return;
	}

	bool isTimeScheduled = engine->module<TriggerScheduler>()->scheduleOrQueue(
		"spark",
		&event->sparkEvent, edgeTimestamp, sparkAngle,
		action_s::make<fireSparkAndPrepareNextSchedule>( event ),
		currentPhase, nextPhase);

#if SPARK_EXTREME_LOGGING
	efiPrintf("[%s] %d sparkDown scheduled %s",
		event->getOutputForLoggins()->getName(), event->sparkCounter,
		isTimeScheduled ? "later" : "to queue");
#endif /* FUEL_MATH_EXTREME_LOGGING */

	if (isTimeScheduled) {
		// event was scheduled by time, we expect it to happen reliably
	} else {
		// event was queued in relation to some expected tooth event in the future which might just never come so we shall protect from over-dwell
		if (!limitedSpark) {
			// auto fire spark at 1.5x nominal dwell
			efitick_t fireTime = sumTickAndFloat(chargeTime, MSF2NT(1.5f * dwellMs));

#if SPARK_EXTREME_LOGGING
			efitimeus_t fireTimeUs = NT2US(fireTime);
			efiPrintf("[%s] %d overdwell scheduling at %d ticks (%d.%06d)",
				event->getOutputForLoggins()->getName(), event->sparkCounter,
				time2print(fireTime), time2print(fireTimeUs / (1000 * 1000)), time2print(fireTimeUs % (1000 * 1000)));
#endif /* SPARK_EXTREME_LOGGING */

			// [tag:overdwell] A late tooth can schedule the spark beyond this deadline.
			// Keep protection independent until the firing callback discharges the coil.
			engine->scheduler.schedule("overdwell", &event->overDwellTimer, fireTime,
				action_s::make<overFireSparkAndPrepareNextSchedule>(event));

#if EFI_UNIT_TEST
			engine->onScheduleOverFireSparkAndPrepareNextSchedule(*event, fireTime);
#endif
		} else {
		  engine->engineState.overDwellNotScheduledCounter++;
		}
	}

#if EFI_UNIT_TEST
	if (verboseMode) {
		efiPrintf("spark dwell@ %.1f spark@ %.2f id=%d sparkCounter=%d", event->dwellAngle,
			event->sparkEvent.getAngle(),
			event->coilIndex,
			event->sparkCounter);
	}
#endif
}

void initializeIgnitionActions() {
	IgnitionEventList *list = &engine->ignitionEvents;
	angle_t dwellAngle = engine->ignitionState.dwellDurationAngle;
	floatms_t sparkDwell = engine->ignitionState.getDwell();
	if (std::isnan(engine->engineState.timingAdvance[0]) || std::isnan(dwellAngle)) {
		// error should already be reported
		// need to invalidate previous ignition schedule
		list->isReady = false;
		return;
	}
	// [tag:user_facing_ini_labels] Match the engine setting label in tunerstudio.template.ini.
	efiAssertVoid(ObdCode::CUSTOM_ERR_6592, engineConfiguration->cylindersCount > 0, "Number of cylinders must be greater than zero");

	for (size_t cylinderIndex = 0; cylinderIndex < engineConfiguration->cylindersCount; cylinderIndex++) {
		auto& event = list->elements[cylinderIndex];
		if (!event.inFlight) {
			event.cylinderIndex = cylinderIndex;
			event.rearmAngle = IgnitionEvent::NoRearm;
			prepareCylinderIgnitionSchedule(dwellAngle, sparkDwell, &event);
		}
	}
	list->isReady = true;
}

static void prepareIgnitionSchedule() {
	ScopePerf perf(PE::PrepareIgnitionSchedule);

	operation_mode_e operationMode = getEngineRotationState()->getOperationMode();
	float maxAllowedDwellAngle;

	if (getCurrentIgnitionMode() == IM_ONE_COIL) {
		maxAllowedDwellAngle = getEngineCycle(operationMode) / engineConfiguration->cylindersCount / 1.1f;
	} else {
	  maxAllowedDwellAngle = (int) (getEngineCycle(operationMode) / 2); // the cast is about making Coverity happy
	}

	if (engine->ignitionState.dwellDurationAngle == 0) {
		warning(ObdCode::CUSTOM_ZERO_DWELL, "dwell is zero?");
	}
	if (engine->ignitionState.dwellDurationAngle > maxAllowedDwellAngle) {
		warning(ObdCode::CUSTOM_DWELL_TOO_LONG, "dwell angle too long: %.2f", engine->ignitionState.dwellDurationAngle);
	}

	// todo: add some check for dwell overflow? like 4 times 6 ms while engine cycle is less then that

	initializeIgnitionActions();
}

// If a refresh advanced the start past this tooth, charge immediately while
// the target spark is still ahead. Never wrap a late start into the next cycle.
static bool dwellDue(angle_t& start, angle_t spark, angle_t current, angle_t next, bool allowLate, angle_t previousStart) {
	if (isPhaseInRange(start, current, next)) {
		return true;
	}
	if (allowLate && start != spark && isPhaseInRange(current, start, spark)) {
		// After sync recovery both starts can already be behind this tooth.
		// Only catch up if the old start was still ahead (or exactly due).
		const angle_t previousDelay = wrapAngleMethod(previousStart - current, "previousDwellDelay");
		if (previousDelay >= engine->engineState.engineCycle * 0.5f) {
			return false;
		}
		start = current;
		return true;
	}
	return false;
}

void onTriggerEventSparkLogic(float rpm, efitick_t edgeTimestamp, float currentPhase, float nextPhase) {
	ScopePerf perf(PE::OnTriggerEventSparkLogic);

	if (!engineConfiguration->isIgnitionEnabled) {
		return;
	}

	LimpState limitedSparkState = getLimpManager()->allowIgnition();

	// todo: eliminate state copy logic by giving limpManager it's owm limp_manager.txt and leveraging LiveData
	engine->outputChannels.sparkCutReason = (int8_t)limitedSparkState.reason;
	bool limitedSpark = !limitedSparkState.value;

	const floatms_t dwellMs = engine->ignitionState.getDwell();
	if (std::isnan(dwellMs) || dwellMs <= 0) {
		warning(ObdCode::CUSTOM_DWELL, "invalid dwell to handle: %.2f", dwellMs);
		return;
	}

	if (!engine->ignitionEvents.isReady) {
		prepareIgnitionSchedule();
	}

	const bool refresh = engine->rpmCalculator.isRunning();
	// Match scheduleByAngle even if RPM changed since the fast callback.
	const angle_t dwellDegrees = refresh ? MS2US(dwellMs) / engine->rpmCalculator.oneDegreeUs : 0;
	if (!std::isfinite(dwellDegrees)) {
		return;
	}

	// Only apply odd cylinder count wasted logic if:
	// - odd cyl count
	// - current mode is wasted spark
	// - four stroke
	bool enableOddCylinderWastedSpark =
		engine->engineState.useOddFireWastedSpark
		&& getCurrentIgnitionMode() == IM_WASTED_SPARK;

	if (engine->ignitionEvents.isReady) {
		for (size_t i = 0; i < engineConfiguration->cylindersCount; i++) {
			IgnitionEvent *event = &engine->ignitionEvents.elements[i];

			const angle_t rearm = event->rearmAngle;
			if (rearm != IgnitionEvent::NoRearm) {
				if (!isPhaseInRange(rearm, currentPhase, nextPhase)) {
					continue;
				}
				event->rearmAngle = IgnitionEvent::NoRearm;
			}
			if (event->inFlight) {
				continue;
			}

			const angle_t previousStart = event->dwellAngle;
			if (refresh) {
				const angle_t advance = getEngineState()->timingAdvance[event->coilIndex];
				if (!std::isfinite(advance)) {
					warning(ObdCode::CUSTOM_ADVANCE_SPARK, "Invalid advance");
					continue;
				}
				updateIgnitionAngles(event, advance, dwellDegrees, dwellMs);
			}

			angle_t dwellAngle = event->dwellAngle;
			angle_t sparkAngle = event->sparkAngle;
			if (std::isnan(sparkAngle)) {
				warning(ObdCode::CUSTOM_ADVANCE_SPARK, "NaN advance");
				continue;
			}

			// Only consider starts after the rearm point, even when a sparse
			// trigger spans half a cycle in one interval.
			const angle_t first = rearm == IgnitionEvent::NoRearm ? currentPhase : rearm;
			const bool allowLate = refresh && dwellAngle != previousStart && first == currentPhase;
			if (!dwellDue(dwellAngle, sparkAngle, first, nextPhase, allowLate, previousStart)) {
				if (!enableOddCylinderWastedSpark) {
					continue;
				}

				// The same coil also fires 360 degrees out of phase.
				dwellAngle = wrapAngleMethod(dwellAngle + 360, "wastedDwell");
				sparkAngle = wrapAngleMethod(sparkAngle + 360, "wastedSpark");
				if (!dwellDue(dwellAngle, sparkAngle, first, nextPhase, allowLate, previousStart + 360)) {
					continue;
				}
			}

			// Consume this occurrence even when a limiter skips it. A later
			// retard must not schedule it again. A single-tooth window can
			// contain the rearm point itself.
			const angle_t period = enableOddCylinderWastedSpark ? 360 : engine->engineState.engineCycle;
			const angle_t opposite = wrapAngleMethod(dwellAngle + period * 0.5f, "rearmOpposite");
			const bool rearmed = currentPhase == nextPhase || isPhaseInRange(opposite, dwellAngle, nextPhase);
			event->rearmAngle = rearmed ? IgnitionEvent::NoRearm : opposite;

			if (i == 0 && engineConfiguration->artificialTestMisfire && (getRevolutionCounter() % ((int)engineConfiguration->scriptSetting[5]) == 0)) {
				// artificial misfire on cylinder #1 for testing purposes
				// enable artificialMisfire
				warning(ObdCode::CUSTOM_ARTIFICIAL_MISFIRE, "artificial misfire on cylinder #1 for testing purposes %d", engine->engineState.globalSparkCounter);
				continue;
			}
#if ROTATIONAL_IDLE_CONTROLLER
		if (engine->rotationalIdleController.shouldSkipSparkRotationalIdle()) {
			continue;
		}
#endif // ROTATIONAL_IDLE_CONTROLLER

#if EFI_LAUNCH_CONTROL
            bool sparkLimited = engine->softSparkLimiter.shouldSkip() || engine->hardSparkLimiter.shouldSkip();
            engine->ignitionState.luaIgnitionSkip = sparkLimited;
			if (sparkLimited) {
				continue;
			}
#endif // EFI_LAUNCH_CONTROL

#if EFI_ANTILAG_SYSTEM && EFI_LAUNCH_CONTROL
/*
       if (engine->antilagController.isAntilagCondition) {
			if (engine->ALSsoftSparkLimiter.shouldSkip()) {
				continue;
			}
		}
		float throttleIntent = Sensor::getOrZero(SensorType::DriverThrottleIntent);
		engine->antilagController.timingALSSkip = interpolate3d(
			config->ALSIgnSkipTable,
			config->alsIgnSkipLoadBins, throttleIntent,
			config->alsIgnSkiprpmBins, rpm
		);

			auto ALSSkipRatio = engine->antilagController.timingALSSkip;
            engine->ALSsoftSparkLimiter.setTargetSkipRatio(ALSSkipRatio/100);
*/
#endif // EFI_ANTILAG_SYSTEM

			// Scheduling can execute callbacks inline. Freeze the plan first.
			event->inFlight = true;
			scheduleSparkEvent(limitedSpark, event, rpm, event->sparkDwell, dwellAngle, sparkAngle, edgeTimestamp, currentPhase, nextPhase);
		}
	}
}

/**
 * Number of sparks per physical coil
 * @see getNumberOfInjections
 */
int getNumberOfSparks(ignition_mode_e mode) {
	switch (mode) {
	case IM_ONE_COIL:
		return engineConfiguration->cylindersCount;
	case IM_TWO_COILS:
		return engineConfiguration->cylindersCount / 2;
	case IM_INDIVIDUAL_COILS:
		return 1;
	case IM_WASTED_SPARK:
		return 2;
	default:
		// [tag:user_facing_ini_labels] Qualify the ignition INI's "Mode" field.
		firmwareError(ObdCode::CUSTOM_ERR_IGNITION_MODE, "Invalid Ignition Mode: %d", mode);
		return 1;
	}
}

/**
 * @see getInjectorDutyCycle
 */
percent_t getCoilDutyCycle(float rpm) {
	floatms_t totalPerCycle = engine->ignitionState.getDwell() * getNumberOfSparks(getCurrentIgnitionMode());
	floatms_t engineCycleDuration = getCrankshaftRevolutionTimeMs(rpm) * (getEngineRotationState()->getOperationMode() == TWO_STROKE ? 1 : 2);
	return 100 * totalPerCycle / engineCycleDuration;
}

// [tag:coil_duty_limit] Lowest battery voltage the dwell curve is always judged at: an engine
// running on the battery alone, without a charging alternator. The voltage correction lengthens
// dwell as voltage drops, so judging at charging voltage only would accept tunes which run out
// of time between sparks with a weak battery - the original report in #8131.
static constexpr float COIL_DUTY_CHECK_VOLTAGE = 12.0f;

static floatms_t getConfiguredDwell(float rpm, float voltageCorrection) {
	return voltageCorrection * interpolate2d(rpm, config->sparkDwellRpmBins, config->sparkDwellValues);
}

// share of the time between two sparks of the same coil which is spent charging it
static percent_t getConfiguredCoilDutyCycle(float rpm, float voltageCorrection) {
	// the configured mode: individual coils briefly run as wasted spark while phase is unknown
	return 100 * getConfiguredDwell(rpm, voltageCorrection)
		* getNumberOfSparks(engineConfiguration->ignitionMode) / getEngineCycleDuration(rpm);
}

/**
 * [tag:coil_duty_limit] Config-error producer, see refreshConfigErrorState(). Coils which fire
 * several times per engine cycle (a distributor fires once per cylinder) share that cycle
 * between their sparks. Once dwell is longer than the gap between two sparks, each spark cuts
 * the next charge short: the coil only charges for dwell minus the gap, close to nothing just
 * past that point. The engine stops revving higher, which looks like a rev limiter (#8131).
 *
 * Walks the dwell curve up to the rev limit, without the Dwell MAP adjustment. Dwell is taken
 * with the voltage correction at 12 V, or at the measured battery voltage while the engine
 * runs below that.
 */
bool checkCoilDutyCycle() {
#if EFI_UNIT_TEST
	if (engine == nullptr) {
		// host tests refresh config errors without an EngineTestHelper
		return false;
	}
#endif // EFI_UNIT_TEST
	if (!engineConfiguration->isIgnitionEnabled || engineConfiguration->dwellDutyModeEnabled) {
		// duty mode sets dwell as a fixed share of the time between sparks
		return false;
	}

	float revLimit = engineConfiguration->rpmHardLimit;
	if (engineConfiguration->useCltBasedRpmLimit) {
		revLimit = 0;
		for (auto rpm : config->cltRevLimitRpm) {
			revLimit = std::max(revLimit, static_cast<float>(rpm));
		}
	}
	if (revLimit <= 0) {
		return false;
	}

	// a battery sagging below 12 V only counts while running: cranking has its own dwell
	float voltage = COIL_DUTY_CHECK_VOLTAGE;
	auto battery = Sensor::get(SensorType::BatteryVoltage);
	if (battery && battery.Value < voltage && engine->rpmCalculator.isRunning()) {
		voltage = battery.Value;
	}
	float voltageCorrection = interpolate2d(voltage, config->dwellVoltageCorrVoltBins, config->dwellVoltageCorrValues);
	// for compat (table full of zeroes), same as IgnitionState::getSparkDwell()
	if (voltageCorrection < 0.1f) {
		voltageCorrection = 1;
	}

	// lowest point of the curve, or the rev limit itself, where dwell no longer fits
	float passingRpm = 0;
	float failingRpm = 0;
	for (float binRpm : config->sparkDwellRpmBins) {
		if (binRpm <= 0 || binRpm >= revLimit) {
			continue;
		}
		if (getConfiguredCoilDutyCycle(binRpm, voltageCorrection) >= 100) {
			failingRpm = binRpm;
			break;
		}
		passingRpm = binRpm;
	}
	if (failingRpm == 0) {
		if (getConfiguredCoilDutyCycle(revLimit, voltageCorrection) < 100) {
			return false;
		}
		failingRpm = revLimit;
	}

	// narrow down the RPM where dwell starts to fill the whole gap; only runs for a bad tune
	for (int i = 0; i < 10; i++) {
		float middleRpm = (passingRpm + failingRpm) / 2;
		if (getConfiguredCoilDutyCycle(middleRpm, voltageCorrection) >= 100) {
			failingRpm = middleRpm;
		} else {
			passingRpm = middleRpm;
		}
	}

	configError("Dwell time too long to charge and fire coil at %d RPM (%.1f ms at %.1f V)",
		10 * (int)(failingRpm / 10 + 0.5f), getConfiguredDwell(failingRpm, voltageCorrection), voltage);
	return true;
}

#endif // EFI_ENGINE_CONTROL
