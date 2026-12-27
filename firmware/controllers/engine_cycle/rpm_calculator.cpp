/**
 * @file    rpm_calculator.cpp
 * @brief   RPM calculator
 *
 * Here we listen to position sensor events in order to figure our if engine is currently running or not.
 * Actual getRpm() is calculated once per crankshaft revolution, based on the amount of time passed
 * since the start of previous shaft revolution.
 *
 * We also have 'instant RPM' logic separate from this 'cycle RPM' logic. Open question is why do we not use
 * instant RPM instead of cycle RPM more often.
 *
 * @date Jan 1, 2013
 * @author Andrey Belomutskiy, (c) 2012-2020
 */

#include "pch.h"

#include "trigger_central.h"

#include "engine_sniffer.h"

// See RpmCalculator::checkIfSpinning()
#ifndef NO_RPM_EVENTS_TIMEOUT_SECS
#define NO_RPM_EVENTS_TIMEOUT_SECS 2
#endif /* NO_RPM_EVENTS_TIMEOUT_SECS */

float RpmRateCalculator::update(float rpm, efitick_t sampleNt, uint16_t windowMs) {
	if (rpm <= 0 || m_anchorRpm <= 0 || sampleNt < m_anchor.get()) {
		m_rate = 0;
	} else {
		const auto elapsedNt = sampleNt - m_anchor.get();
		if (elapsedNt < MS2NT(windowMs)) {
			return m_rate;
		}

		m_rate = elapsedNt > 0 ? (rpm - m_anchorRpm) / m_anchor.getElapsedSeconds(sampleNt) : 0;
	}

	m_anchor.reset(sampleNt);
	m_anchorRpm = rpm;
	return m_rate;
}

float RpmCalculator::getRpmAcceleration() const {
	return rpmRate;
}

bool RpmCalculator::isStopped() const {
	// Spinning-up with zero RPM means that the engine is not ready yet, and is treated as 'stopped'.
	return state == STOPPED || (state == SPINNING_UP && cachedRpmValue == 0);
}

bool RpmCalculator::isCranking() const {
	// Spinning-up with non-zero RPM is suitable for all engine math, as good as cranking
	return state == CRANKING || (state == SPINNING_UP && cachedRpmValue > 0);
}

/**
 * @return true if there was a full shaft revolution within the last second
 */
bool RpmCalculator::isRunning() const {
	return state == RUNNING;
}

bool RpmCalculator::isSpinningUp() const {
	return state == SPINNING_UP;
}

uint32_t RpmCalculator::getRevolutionCounterSinceStart(void) const {
	return revolutionCounterSinceStart;
}

float RpmCalculator::getCachedRpm() const {
	return cachedRpmValue;
}

float RpmCalculator::getMinCrankingRpm() const {
	return minCrankingRpm;
}

operation_mode_e lookupOperationMode() {
	if (engineConfiguration->twoStroke) {
		return TWO_STROKE;
	} else {
		return engineConfiguration->skippedWheelOnCam ? FOUR_STROKE_CAM_SENSOR : FOUR_STROKE_CRANK_SENSOR;
	}
}

#if EFI_SHAFT_POSITION_INPUT
// see also in TunerStudio project '[doesTriggerImplyOperationMode] tag
// this is related to 'knownOperationMode' flag
static bool doesTriggerImplyOperationMode(trigger_type_e type) {
	switch (type) {
		case trigger_type_e::TT_TOOTHED_WHEEL:
		case trigger_type_e::TT_HALF_MOON:
		case trigger_type_e::TT_3_1_CAM:   // huh why is this trigger with CAM suffix right in the name on this exception list?!
		case trigger_type_e::TT_36_2_2_2:	// this trigger is special due to rotary application https://github.com/rusefi/rusefi/issues/5566
		case trigger_type_e::TT_TOOTHED_WHEEL_60_2:
		case trigger_type_e::TT_TOOTHED_WHEEL_36_1:
			// These modes could be either cam or crank speed
			return false;
		default:
			return true;
	}
}
#endif // EFI_SHAFT_POSITION_INPUT

// todo: move to triggerCentral/triggerShape since has nothing to do with rotation state!
operation_mode_e RpmCalculator::getOperationMode() const {
#if EFI_SHAFT_POSITION_INPUT
	// Ignore user-provided setting for well known triggers.
	if (doesTriggerImplyOperationMode(engineConfiguration->trigger.type)) {
		// For example for Miata NA, there is no reason to allow user to set FOUR_STROKE_CRANK_SENSOR
		return engine->triggerCentral.triggerShape.getWheelOperationMode();
	} else
#endif // EFI_SHAFT_POSITION_INPUT
	{
		// For example 36-1, could be on either cam or crank, so we have to ask the user
		return lookupOperationMode();
	}
}


#if EFI_SHAFT_POSITION_INPUT

RpmCalculator::RpmCalculator() :
		StoredValueSensor(SensorType::Rpm, 0)
	{
	assignRpmValue(0);
}

/**
 * @return true if engine is spinning (cranking or running)
 *
 * If a stop was recently requested (see ShutdownController::isEngineStop and
 * StopRequestedReason - start button, Lua, console, TS command, board hook), we
 * deliberately return false here even if trigger pulses are still arriving while the
 * engine winds down. This guarantees the engine is treated as stopped during the
 * shutdown window, which - via the STOPPED state path and RpmCalculator::setStopSpinning() -
 * lets trigger state (noise filter accumulators, shaft sync, instant-RPM history) be
 * reset cleanly without re-entering RUNNING/CRANKING from leftover trigger events.
 */
bool RpmCalculator::checkIfSpinning(efitick_t nowNt) const {
#if EFI_ENGINE_CONTROL
	// Engine-stop window: force "not spinning" so the rest of the code path resets trigger
	// state instead of latching back into a running state from residual trigger pulses.
	if (getLimpManager()->shutdownController.isEngineStop(nowNt)) {
		return false;
	}
#endif // EFI_ENGINE_CONTROL

	// Anything below 60 rpm is not running
	bool noRpmEventsForTooLong = lastTdcTimer.getElapsedSeconds(nowNt) > NO_RPM_EVENTS_TIMEOUT_SECS;

	/**
	 * Also check if there were no trigger events
	 */
	bool noTriggerEventsForTooLong = !engine->triggerCentral.engineMovedRecently(nowNt);

	if (noRpmEventsForTooLong || noTriggerEventsForTooLong) {
		return false;
	}

	return true;
}

void RpmCalculator::assignRpmValue(float floatRpmValue) {
	previousRpmValue = cachedRpmValue;

	cachedRpmValue = floatRpmValue;

	setValidValue(floatRpmValue, 0);	// 0 for current time since RPM sensor never times out
	if (cachedRpmValue <= 0) {
		oneDegreeUs = NAN;
	} else {
		// here it's really important to have more precise float RPM value, see #796
		oneDegreeUs = getOneDegreeTimeUs(floatRpmValue);
		if (previousRpmValue == 0) {
			/**
			 * this would make sure that we have good numbers for first cranking revolution
			 * #275 cranking could be improved
			 */
			engine->periodicFastCallback();
		}
	}
}

void RpmCalculator::setRpmValue(float value) {
	if (value > MAX_ALLOWED_RPM) {
		value = 0;
	}

	assignRpmValue(value);
#if EFI_ENGINE_CONTROL
	// only read in the guarded cranking-to-running transition check below
	spinning_state_e oldState = state;
#endif // EFI_ENGINE_CONTROL
	// Change state
	if (cachedRpmValue == 0) {
		// Reset minCrankingRpm between attempts
		minCrankingRpm = 0;
		m_toothErrorCyclesLeft = 0;
		state = STOPPED;
	} else if (cachedRpmValue >= engineConfiguration->cranking.rpm) {
		if (state != RUNNING) {
			// Store the time the engine started
			engineStartTimer.reset();
		}

		state = RUNNING;
	} else if (state == STOPPED || state == SPINNING_UP) {
		/**
		 * We are here if RPM is above zero but we have not seen running RPM yet.
		 * This gives us cranking hysteresis - a drop of RPM during running is still running, not cranking.
		 */
		if (value < minCrankingRpm || minCrankingRpm == 0)
			minCrankingRpm = value;
		state = CRANKING;
	}
#if EFI_ENGINE_CONTROL
	// This presumably fixes injection mode change for cranking-to-running transition.
	// 'isSimultaneous' flag should be updated for events if injection modes differ for cranking and running.
	if (state != oldState && engineConfiguration->crankingInjectionMode != engineConfiguration->injectionMode) {
		// Rebuild future events for the new mode. In-flight actions retain their
		// output mask and must be allowed to close their original injectors.
		engine->injectionEvents.addFuelEvents();
	}
#endif
}

spinning_state_e RpmCalculator::getState() const {
	return state;
}

void RpmCalculator::onNewEngineCycle() {
	revolutionCounterSinceBoot++;
	revolutionCounterSinceStart++;
	if (m_toothErrorCyclesLeft) {
		m_toothErrorCyclesLeft--;
	}
}

bool RpmCalculator::shouldReportPrimaryToothError() {
#if EFI_ENGINE_CONTROL
	if (getLimpManager()->shutdownController.isEngineStop(getTimeNowNt())) {
		m_toothErrorCyclesLeft = 0;
		return false;
	}
#endif
	// Spin-up can produce large instantaneous RPM spikes. RUNNING, on the
	// other hand, stays latched as the engine slows below cranking speed.
	if (!isRunning()) {
		return false;
	}

	if (cachedRpmValue >= 2 * engineConfiguration->cranking.rpm) {
		return true;
	}

	// Include the current cycle and the next six crank revolutions. Age the
	// window on engine cycles because the decoder sync counter resets on error.
	const bool repeated = m_toothErrorCyclesLeft != 0;
	const int cycles = getOperationMode() == TWO_STROKE ? 6 : 3;
	m_toothErrorCyclesLeft = cycles + 1;
	return repeated;
}

void RpmCalculator::onEnginePhaseResync() {
	m_cyclePeriodDisturbed = true;
}

bool RpmCalculator::consumeCyclePeriodDisturbed() {
	bool result = m_cyclePeriodDisturbed;
	m_cyclePeriodDisturbed = false;
	return result;
}

uint32_t RpmCalculator::getRevolutionCounterM(void) const {
	return revolutionCounterSinceBoot;
}

void RpmCalculator::setInstantRpm(float value, efitick_t timestamp) {
	setRpmValue(value);

	chibios_rt::CriticalSectionLocker csl;
	m_instantRpmTime = timestamp;
	m_instantRpm = cachedRpmValue;
}

void RpmCalculator::onSlowCallback() {
	// Stop the engine if it's been too long since we got a trigger event
	if (!engine->triggerCentral.engineMovedRecently(getTimeNowNt())) {
		setStopSpinning();
		return;
	}

	// [tag:rpm_rate] Sample at the slow callback cadence, but use the actual
	// interval between the two trigger edges, which can differ on sparse wheels.
	// A loss of sync can reset the history from the trigger interrupt.
	chibios_rt::CriticalSectionLocker csl;
	if (engineConfiguration->alwaysInstantRpm) {
		rpmRate = m_instantRate.update(m_instantRpm, m_instantRpmTime);
	} else {
		m_instantRpm = 0;
		m_instantRate = {};
	}
}

/**
 * Called when we conclude the engine is no longer spinning - either because no trigger events
 * have been seen for a while (see RpmCalculator::onSlowCallback -> engineMovedRecently) or as
 * part of an explicit engine stop request (see ShutdownController / LimpManager).
 *
 * This is where trigger-related state is reset back to a clean "engine off" baseline so that
 * the next start attempt begins from a known state:
 *   - noise filter accumulators are cleared (required by 'useNoiselessTriggerDecoder')
 *   - revolution counter since start is zeroed
 *   - cached RPM and rpmRate are zeroed
 *   - spinning_state_e is forced to STOPPED
 *   - engine->onEngineStopped() notifies all engine modules so they can reset their own
 *     per-run state (trigger sync, instant RPM, schedulers, etc.) - see Engine::onEngineStopped.
 */
void RpmCalculator::setStopSpinning() {
	isSpinning = false;
	revolutionCounterSinceStart = 0;
	m_toothErrorCyclesLeft = 0;
	rpmRate = 0;
	m_instantRpm = 0;
	m_instantRate = {};
	m_cyclePeriodDisturbed = false;

	if (cachedRpmValue != 0) {
		assignRpmValue(0);
#if EFI_ENGINE_CONTROL
		// [tag:injection_occurrence] The next start has no phase continuity with this run.
		engine->injectionEvents.invalidate();
#endif
		// Reset trigger-decoder noise filter accumulators - otherwise stale per-tooth statistics
		// from the previous run would bias the noiseless trigger decoder on the next start.
		// needed by 'useNoiselessTriggerDecoder'
		engine->triggerCentral.noiseFilter.resetAccumSignalData();
		efiPrintf("engine stopped");
	}
	state = STOPPED;

	// Broadcast "engine stopped" to all engine modules so they can reset their own state
	// (trigger sync, instant RPM history, schedulers, etc.). See Engine::onEngineStopped.
	engine->onEngineStopped();
}

void RpmCalculator::setSpinningUp(efitick_t nowNt) {
	if (!engineConfiguration->isFasterEngineSpinUpEnabled)
		return;
	// Only a completely stopped and non-spinning engine can enter the spinning-up state.
	if (isStopped() && !isSpinning) {
		state = SPINNING_UP;
		engine->triggerCentral.instantRpm.spinningEventIndex = 0;
		isSpinning = true;
	}
	// update variables needed by early instant RPM calc.
	if (isSpinningUp() && !engine->triggerCentral.triggerState.getShaftSynchronized()) {
		engine->triggerCentral.instantRpm.setLastEventTimeForInstantRpm(nowNt);
	}
}

/**
 * @brief Shaft position callback used by RPM calculation logic.
 *
 * This callback should always be the first of trigger callbacks because other callbacks depend of values
 * updated here.
 * This callback is invoked on interrupt thread.
 */
void rpmShaftPositionCallback(trigger_event_e ckpSignalType,
		uint32_t trgEventIndex, efitick_t nowNt) {

	bool alwaysInstantRpm = engineConfiguration->alwaysInstantRpm;

	RpmCalculator *rpmState = &engine->rpmCalculator;

	if (trgEventIndex == 0) {
		if (HAVE_CAM_INPUT()) {
			engine->triggerCentral.validateCamVvtCounters();
		}


		bool hadRpmRecently = rpmState->checkIfSpinning(nowNt);

		float periodSeconds = engine->rpmCalculator.lastTdcTimer.getElapsedSecondsAndReset(nowNt);

		// An engine phase re-sync since the previous cycle start shifted which trigger cycle
		// begins the engine cycle, so 'periodSeconds' does not span exactly one engine cycle.
		// Drop this one sample, otherwise RPM momentarily reads double on a crank-speed trigger.
		bool cyclePeriodDisturbed = rpmState->consumeCyclePeriodDisturbed();

		if (hadRpmRecently) {
		/**
		 * Four stroke cycle is two crankshaft revolutions
		 *
		 * We always do '* 2' because the event signal is already adjusted to 'per engine cycle'
		 * and each revolution of crankshaft consists of two engine cycles revolutions
		 *
		 */
			if (!alwaysInstantRpm && !cyclePeriodDisturbed) {
				if (periodSeconds == 0) {
					rpmState->setRpmValue(0);
					rpmState->rpmRate = 0;
				} else {
				  // todo: extract utility method? see duplication with high_pressure_pump.cpp
					int mult = (int)getEngineCycle(getEngineRotationState()->getOperationMode()) / 360;
					float rpm = 60 * mult / periodSeconds;

					auto rpmDelta = rpm - rpmState->previousRpmValue;
					rpmState->rpmRate = rpmDelta / (mult * periodSeconds);

					rpmState->setRpmValue(rpm);
				}
			}
		} else {
			// we are here only once trigger is synchronized for the first time
			// while transitioning  from 'spinning' to 'running'
			engine->triggerCentral.instantRpm.movePreSynchTimestamps();
		}

		rpmState->onNewEngineCycle();
	}


	// Always update instant RPM even when not spinning up
	engine->triggerCentral.instantRpm.updateInstantRpm(
			engine->triggerCentral.triggerState.currentCycle.current_index,

		engine->triggerCentral.triggerShape, &engine->triggerCentral.triggerFormDetails,
		trgEventIndex, nowNt);

	float instantRpm = engine->triggerCentral.instantRpm.getInstantRpm();
	if (alwaysInstantRpm) {
		rpmState->setInstantRpm(instantRpm, nowNt);
	} else if (rpmState->isSpinningUp()) {
		rpmState->assignRpmValue(instantRpm);
#if 0
		efiPrintf("** RPM: idx=%d sig=%d iRPM=%d", trgEventIndex, ckpSignalType, instantRpm);
#else
		UNUSED(ckpSignalType);
#endif
	}
}

float RpmCalculator::getSecondsSinceEngineStart(efitick_t nowNt) const {
	return engineStartTimer.getElapsedSeconds(nowNt);
}


/**
 * This callback has nothing to do with actual engine control, it just sends a Top Dead Center mark to the rusEfi console
 * digital sniffer.
 */
#if EFI_ENGINE_CONTROL
static void onTdcCallback() {
#if EFI_UNIT_TEST
	if (!engine->needTdcCallback) {
		return;
	}
#endif /* EFI_UNIT_TEST */

	float rpm = Sensor::getOrZero(SensorType::Rpm);
	addEngineSnifferTdcEvent(static_cast<int>(rpm));
#if EFI_TOOTH_LOGGER
	LogTriggerTopDeadCenter(getTimeNowNt());
#endif /* EFI_TOOTH_LOGGER */
}
#endif // EFI_ENGINE_CONTROL

/**
 * This trigger callback schedules the actual physical TDC callback in relation to trigger synchronization point.
 */
void tdcMarkCallback(
		uint32_t trgEventIndex, efitick_t nowNt) {
#if EFI_ENGINE_CONTROL
	bool isTriggerSynchronizationPoint = trgEventIndex == 0;
	if (isTriggerSynchronizationPoint && getTriggerCentral()->isEngineSnifferEnabled) {

#if EFI_UNIT_TEST
		if (!engine->tdcMarkEnabled) {
			return;
		}
#endif // EFI_UNIT_TEST


		// two instances of scheduling_s are needed to properly handle event overlap
		int revIndex2 = getRevolutionCounter() % 2;
		float rpm = Sensor::getOrZero(SensorType::Rpm);
		// todo: use tooth event-based scheduling, not just time-based scheduling
		if (rpm != 0) {
			angle_t tdcPosition = tdcPosition();
			// we need a positive angle offset here
			wrapAngle(tdcPosition, "tdcPosition", ObdCode::CUSTOM_ERR_6553);
			scheduleByAngle(&engine->tdcScheduler[revIndex2], nowNt, tdcPosition, action_s::make<onTdcCallback>());
		}
	}
#else
	// no tdcScheduler to schedule the engine sniffer TDC mark on without engine control
	UNUSED(trgEventIndex);
	UNUSED(nowNt);
#endif // EFI_ENGINE_CONTROL
}

efitick_t getTimeAfterAngle(efitick_t nowNt, angle_t angle) {
	float delayUs = engine->rpmCalculator.oneDegreeUs * angle;

	return sumTickAndFloat(nowNt, USF2NT(delayUs));
}

/**
 * Schedules a callback 'angle' degree of crankshaft from now.
 * The callback would be executed once after the duration of time which
 * it takes the crankshaft to rotate to the specified angle.
 *
 * @return tick time of scheduled action
 */
efitick_t scheduleByAngle(scheduling_s *timer, efitick_t nowNt, angle_t angle, action_s const& action) {
	efitick_t actionTimeNt = getTimeAfterAngle(nowNt, angle);

	engine->scheduler.schedule("angle", timer, actionTimeNt, action);

	return actionTimeNt;
}

#else
RpmCalculator::RpmCalculator() :
		StoredValueSensor(SensorType::Rpm, 0)
{

}

#endif /* EFI_SHAFT_POSITION_INPUT */

