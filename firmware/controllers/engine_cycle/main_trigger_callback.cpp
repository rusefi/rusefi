/**
 * @file    main_trigger_callback.cpp
 * @brief   Main logic is here!
 *
 * See http://rusefi.com/docs/html/
 *
 * @date Feb 7, 2013
 * @author Andrey Belomutskiy, (c) 2012-2020
 *
 * This file is part of rusEfi - see http://rusefi.com
 *
 * rusEfi is free software; you can redistribute it and/or modify it under the terms of
 * the GNU General Public License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 *
 * rusEfi is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without
 * even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with this program.
 * If not, see <http://www.gnu.org/licenses/>.
 */

#include "pch.h"

#if EFI_PRINTF_FUEL_DETAILS
	bool printFuelDebug = false;
#endif // EFI_PRINTF_FUEL_DETAILS

#if EFI_ENGINE_CONTROL && EFI_SHAFT_POSITION_INPUT

#include "main_trigger_callback.h"
#include "trigger_central.h"
#include "spark_logic.h"
#include "advance_map.h"
#include "cyclic_buffer.h"
#include "fuel_math.h"
#include "cdm_ion_sense.h"
#include "local_version_holder.h"
#include "event_queue.h"
#include "injector_model.h"

#if EFI_LAUNCH_CONTROL
#include "launch_control.h"
#endif // EFI_LAUNCH_CONTROL

#include "backup_ram.h"

void InjectionEvent::onTriggerTooth(efitick_t nowNt, float currentPhase, float nextPhase, bool allowInjection) {
	const angle_t cycle = getEngineState()->engineCycle;
	// Advance through cuts too. Equal phases represent one full cycle on a single-tooth trigger.
	const angle_t window = nextPhase > currentPhase ? nextPhase - currentPhase : nextPhase - currentPhase + cycle;
	const angle_t minReferenceDelay = m_minReferenceDelay;
	if (minReferenceDelay > 0) {
		m_minReferenceDelay = minReferenceDelay - window;
	}

	const angle_t eventAngle = injectionStartAngle;
	if (!allowInjection || !isPhaseInRange(eventAngle, currentPhase, nextPhase)) {
		return;
	}

	angle_t angleFromNow = eventAngle - currentPhase;
	if (angleFromNow < 0) {
		angleFromNow += cycle;
	}

	// [tag:injection_occurrence] After close, a shorter pulse can move the opening
	// into another tooth window for the same target (#9540). Match occurrences by
	// the timing table's reference, so even large duration changes and crossing
	// zero do not change which cycle owns the pulse. Each firing-order event
	// tracks its own reference, even when batch events share an output.
	const angle_t referenceDelay = angleFromNow + m_referenceOffset;
	if (referenceDelay < minReferenceDelay) {
		return;
	}

#if ROTATIONAL_IDLE_CONTROLLER
	if (engine->rotationalIdleController.shouldSkipFuelRotationalIdle()) {
		return;
	}
#endif // ROTATIONAL_IDLE_CONTROLLER

	// Select fuel mass from the correct cylinder
	auto injectionMassGrams = getEngineState()->injectionMass[this->cylinderNumber];

	// Perform wall wetting adjustment on fuel mass, not duration, so that
	// it's correct during fuel pressure (injector flow) or battery voltage (deadtime) transients
	// TODO: is it correct to wall wet on both pulses?
	injectionMassGrams = wallFuel.adjust(injectionMassGrams);

	// Disable staging in simultaneous mode
	float stage2Fraction = isSimultaneous ? 0 : getEngineState()->injectionStage2Fraction;

	// Compute fraction of fuel on stage 2, remainder goes on stage 1
	const float injectionMassStage2 = stage2Fraction * injectionMassGrams;
	float injectionMassStage1 = injectionMassGrams - injectionMassStage2;

#if EFI_VEHICLE_SPEED
	{
		// Log this fuel as consumed

		bool isCranking = getEngineRotationState()->isCranking();
		int numberOfInjections = isCranking ? getNumberOfInjections(engineConfiguration->crankingInjectionMode) : getNumberOfInjections(engineConfiguration->injectionMode);

		float actualInjectedMass = numberOfInjections * (injectionMassStage1 + injectionMassStage2);

#ifdef MODULE_ODOMETER
		engine->module<TripOdometer>()->consumeFuel(actualInjectedMass, nowNt);
#endif // MODULE_ODOMETER

	}
#endif // EFI_VEHICLE_SPEED

	const floatms_t injectionDurationStage1 = engine->module<InjectorModelPrimary>()->getInjectionDuration(injectionMassStage1);
	const floatms_t injectionDurationStage2 = injectionMassStage2 > 0 ? engine->module<InjectorModelSecondary>()->getInjectionDuration(injectionMassStage2) : 0;

#if EFI_PRINTF_FUEL_DETAILS
	if (printFuelDebug) {
		printf("fuel injectionDuration=%.2fms adjusted=%.2fms\n",
				getEngineState()->injectionDuration,
		  injectionDurationStage1);
	}
#endif /*EFI_PRINTF_FUEL_DETAILS */

	if (this->cylinderNumber == 0) {
		if (engine->outputChannels.actualLastInjection != 0) {
			engine->outputChannels.actualLastInjectionRatio = injectionDurationStage1 / engine->outputChannels.actualLastInjection;
		} else {
			engine->outputChannels.actualLastInjectionRatio = 0;
		}
		if (engine->outputChannels.actualLastInjectionStage2 != 0) {
			engine->outputChannels.actualLastInjectionRatioStage2 = injectionDurationStage2 / engine->outputChannels.actualLastInjectionStage2;
		} else {
			engine->outputChannels.actualLastInjectionRatioStage2 = 0;
		}
		engine->outputChannels.actualLastInjection = injectionDurationStage1;
		engine->outputChannels.actualLastInjectionStage2 = injectionDurationStage2;
	}

	if (std::isnan(injectionDurationStage1) || std::isnan(injectionDurationStage2)) {
		warning(ObdCode::CUSTOM_OBD_NAN_INJECTION, "NaN injection pulse");
		return;
	}
	if (injectionDurationStage1 < 0) {
		warning(ObdCode::CUSTOM_OBD_NEG_INJECTION, "Negative injection pulse %.2f", injectionDurationStage1);
		return;
	}

	// If somebody commanded an impossibly short injection, do nothing.
	// Durations under 50us-ish aren't safe for the scheduler
	// as their order may be swapped, resulting in a stuck open injector
	// see https://github.com/rusefi/rusefi/pull/596 for more details
	if (injectionDurationStage1 < MIN_INJECTION_DURATION_MS)
	{
		// Zero duration means zero commanded fuel mass - an intentional "no injection"
		// (deceleration fuel cut-off, zero-fuel transients), not a misconfiguration.
		// Only a nonzero-but-impossibly-short pulse deserves a warning. See #9874.
		if (injectionDurationStage1 > 0) {
			warning(ObdCode::CUSTOM_OBD_impossibly_short_INJECTION, "Short pulse %.2f", injectionDurationStage1);
		}
		return;
	}

	floatus_t durationUsStage1 = MS2US(injectionDurationStage1);
	floatus_t durationUsStage2 = MS2US(injectionDurationStage2);

	// Only bother with the second stage if it's long enough to be relevant
	bool hasStage2Injection = durationUsStage2 > 50;
	// [tag:injection_action_snapshot] Capture the same outputs for both stages
	// before a cranking/running mode transition can rebuild this event.
	const InjectorContext ctx(calculateInjectorOutputMask(), getIndex(), hasStage2Injection);

#if EFI_PRINTF_FUEL_DETAILS
	if (printFuelDebug) {
		printf("handleFuelInjectionEvent fuelout %06x injection_duration %dus engineCycleDuration=%.1fms\t\n", unsigned(ctx.outputsMask()), (int)durationUsStage1,
				(int)MS2US(getCrankshaftRevolutionTimeMs(Sensor::getOrZero(SensorType::Rpm))) / 1000.0);
	}
#endif /*EFI_PRINTF_FUEL_DETAILS */

	// Opening (stage 1 + stage 2 open together), closing stage 1, and closing stage 2 if applicable.
	// These are scheduled all together or not at all: an opening without its closing would leave the
	// injector open. [tag:scheduling_pool_exhaustion]
	efitick_t startTime = getTimeAfterAngle(nowNt, angleFromNow);

	TimedAction actions[3] = {
			{startTime, action_s::make<startInjection>(ctx.raw)},
			{startTime + US2NT((int)durationUsStage1), action_s::make<endInjection>(ctx.raw)},
	};
	size_t actionCount = 2;

	if (hasStage2Injection) {
		actions[actionCount++] = {startTime + US2NT((int)durationUsStage2), action_s::make<endInjectionStage2>(ctx.raw)};
	}

	if (!getScheduler()->scheduleTogether("inj", actions, actionCount)) {
		return;
	}

	// The midpoint between successive references separates this occurrence
	// from the next. Express it relative to the next tooth, not the current one.
	m_minReferenceDelay = referenceDelay + cycle * 0.5f - window;

#if EFI_DETAILED_LOGGING
	printf("scheduling injection angle=%.2f/delay=%d injectionDuration=%d %d\r\n", angleFromNow, (int)NT2US(startTime - nowNt), (int)durationUsStage1, (int)durationUsStage2);
#endif
#if EFI_DETAILED_LOGGING
	efiPrintf("handleFuel mask=%x eventIndex %d duration=%.2fms %u", unsigned(ctx.outputsMask()),
			cylinderNumber,
			injectionDurationStage1,
			(unsigned)getRevolutionCounter());
	efiPrintf("handleFuel mask=%x delay=%.2f %u", unsigned(ctx.outputsMask()), NT2USF(startTime - nowNt),
			(unsigned)getRevolutionCounter());
#endif /* EFI_DETAILED_LOGGING */
}

// A cam correction changes the phase label without advancing the crank.
// Keep already committed work on its original outputs and timers.
void onHalfCyclePhaseCorrection() {
	const int count = engineConfiguration->cylindersCount;
	const bool paired = !engine->engineState.useOddFireWastedSpark && count % 2 == 0;
	auto& ignition = engine->ignitionEvents;
	auto& fuel = engine->injectionEvents;
	for (int i = 0; i < count; ++i) {
		auto& event = ignition.elements[i];
		// An angle-queued discharge still has to fire at the same physical
		// tooth. Time-scheduled edges and the overdwell deadline do not move.
		// action remains set after promotion. Updating the unused angle then
		// has no effect, and a time-only event may have no initialized angle.
		if (event.inFlight && event.sparkEvent.action) {
			event.sparkEvent.setAngle(wrapAngleMethod(event.sparkEvent.getAngle() + 360, "phaseShiftSpark"));
		}
		if (event.rearmAngle != IgnitionEvent::NoRearm) {
			event.rearmAngle = wrapAngleMethod(event.rearmAngle + 360, "phaseShiftRearm");
		}
	}

	if (!paired) {
		return;
	}

	// Only exchange occurrence history between slots driving the same
	// physical outputs. Keep cylinder-specific plans and wall fuel in place.
	const int half = count / 2;
	for (int i = 0; i < half; ++i) {
		auto& a = ignition.elements[i];
		auto& b = ignition.elements[i + half];
		if (ignition.isReady && a.outputs[0] == b.outputs[0] && a.outputs[1] == b.outputs[1]) {
			std::swap(a.rearmAngle, b.rearmAngle);
		}
		if (fuel.isReady) {
			fuel.elements[i].swapOccurrenceWith(fuel.elements[i + half]);
		}
	}
}

static void handleFuel(efitick_t nowNt, float currentPhase, float nextPhase) {
	ScopePerf perf(PE::HandleFuel);

	efiAssertVoid(ObdCode::CUSTOM_STACK_6627, hasLotsOfRemainingStack(), "lowstck#3");

	LimpState limitedFuelState = getLimpManager()->allowInjection();

	// todo: eliminate state copy logic by giving limpManager it's owm limp_manager.txt and leveraging LiveData
	engine->outputChannels.fuelCutReason = (int8_t)limitedFuelState.reason;

	// This is called in the fast callback already, but since we may have just achieved engine sync (and RPM)
	// for the first time, force update the schedule so that we can inject immediately if necessary
	FuelSchedule *fs = getFuelSchedule();
	if (limitedFuelState.value && !fs->isReady) {
		fs->addFuelEvents();
	}

#if FUEL_MATH_EXTREME_LOGGING
	if (printFuelDebug) {
		efiPrintf("handleFuel [%.1f, %.1f) %d", currentPhase, nextPhase, getRevolutionCounter());
	}
#endif /* FUEL_MATH_EXTREME_LOGGING */

	fs->onTriggerTooth(nowNt, currentPhase, nextPhase, limitedFuelState.value);
}

/**
 * This is the main trigger event handler.
 * Both injection and ignition are controlled from this method.
 */
void mainTriggerCallback(uint32_t trgEventIndex, efitick_t edgeTimestamp, angle_t currentPhase, angle_t nextPhase) {
	ScopePerf perf(PE::MainTriggerCallback);

	if (hasFirmwareError()) {
		/**
		 * In case on a major error we should not process any more events.
		 */
		return;
	}

	float rpm = engine->rpmCalculator.getCachedRpm();
	if (rpm == 0) {
		// this happens while we just start cranking

		// todo: check for 'trigger->is_synchnonized?'
		return;
	}

	if (trgEventIndex == 0) {

		if (getTriggerCentral()->checkIfTriggerConfigChanged()) {
			getIgnitionEvents()->isReady = false; // we need to rebuild complete ignition schedule
			getFuelSchedule()->invalidate();
			// moved 'triggerIndexByAngle' into trigger initialization (why was it invoked from here if it's only about trigger shape & optimization?)
			// see updateTriggerConfiguration() -> prepareOutputSignals()

			// we need this to apply new 'triggerIndexByAngle' values
			engine->periodicFastCallback();
		}
	}

	engine->engineModules.apply_all([=](auto & m) {
		m.onEnginePhase(rpm, edgeTimestamp, currentPhase, nextPhase);
	});

	/**
	 * For fuel we schedule start of injection based on trigger angle, and then inject for
	 * specified duration of time
	 */
	handleFuel(edgeTimestamp, currentPhase, nextPhase);

	engine->module<TriggerScheduler>()->scheduleEventsUntilNextTriggerTooth(
		rpm, edgeTimestamp, currentPhase, nextPhase);

	/**
	 * For spark we schedule both start of coil charge and actual spark based on trigger angle
	 */
	onTriggerEventSparkLogic(rpm, edgeTimestamp, currentPhase, nextPhase);
}

#endif /* EFI_ENGINE_CONTROL */
