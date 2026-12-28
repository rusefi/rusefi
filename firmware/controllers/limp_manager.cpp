/**
 * @file limp_manager.cpp
 * @brief Limp-home / protection manager.
 *
 * Central place that decides when fuel, spark or engine power must be cut or limited.
 * Aggregates the various protection inputs (RPM/CLT/oil-pressure/boost limits, lambda
 * protection, etc.) into the allowed-injection/allowed-ignition state machine.
 */

#include "pch.h"

#include "limp_manager.h"
#include "fuel_math.h"
#include "main_trigger_callback.h"
#include "board_overrides.h"

std::optional<setup_custom_bool_type> custom_board_requirePhaseSyncForFiring;
std::optional<setup_custom_bool_type> custom_board_isImmobilizerBlocking;

#if EFI_ENGINE_CONTROL

#define CLEANUP_MODE_TPS 90

#if EFI_SHAFT_POSITION_INPUT
static bool noFiringUntilVvtSync() {
	auto operationMode = getEngineRotationState()->getOperationMode();

	if (engineConfiguration->isPhaseSyncRequiredForIgnition) {
	  warningTsReport(ObdCode::CUSTOM_NEED_PHASE, "Phase sync required per Setting");
		// in rare cases engines do not like random sequential mode
		return true;
	}
	if (isGdiEngine()) {
#if EFI_PROD_CODE
	    criticalError("For GDI please configure CAM and require sync for ignition");
#endif
	}

	if (engineConfiguration->ignitionMode == IM_ONE_COIL) {
	  // distributor routes to the correct cylinder, no need to worry about sync
	  return false;
	}

	// Symmetrical crank modes require cam sync before firing
	// non-symmetrical cranks can use faster spin-up mode (firing in wasted/batch before VVT sync)
	// Examples include Nissan MR/VQ, Miata NB, etc
	// see limp.noFiringUntilCamSyncOnSymmetricalCrank unit test
	bool result =
		operationMode == FOUR_STROKE_SYMMETRICAL_CRANK_SENSOR ||
		operationMode == FOUR_STROKE_THREE_TIMES_CRANK_SENSOR ||
		operationMode == FOUR_STROKE_FIVE_TIMES_CRANK_SENSOR ||
		operationMode == FOUR_STROKE_SIX_TIMES_CRANK_SENSOR ||
		operationMode == FOUR_STROKE_TWELVE_TIMES_CRANK_SENSOR;
  if (result) {
    float rpm = Sensor::getOrZero(SensorType::Rpm);
    if (rpm > 200) { // only showing warning above specific RPM to reduce confusion
	    warningTsReport(ObdCode::CUSTOM_SYMMETRICAL_CRANK, "Not firing until we get cam sync");
    }
	}
	return result;
}
#endif // EFI_SHAFT_POSITION_INPUT

void LimpManager::onFastCallback() {
	updateState(Sensor::getOrZero(SensorType::Rpm), getTimeNowNt());
}

void LimpManager::updateRevLimit(float rpm) {
	// User-configured hard RPM limit, either constant or CLT-lookup
	m_revLimit = engineConfiguration->useCltBasedRpmLimit
		? interpolate2d(Sensor::getOrZero(SensorType::Clt), config->cltRevLimitRpmBins, config->cltRevLimitRpm)
		: (float)engineConfiguration->rpmHardLimit;

	// Require configurable rpm drop before resuming
	resumeRpm = m_revLimit - engineConfiguration->rpmHardLimitHyst;

	m_timingRetard = interpolateClamped(resumeRpm, 0, m_revLimit, engineConfiguration->rpmSoftLimitTimingRetard, rpm);

	percent_t fuelAdded = interpolateClamped(resumeRpm, 0, m_revLimit, engineConfiguration->rpmSoftLimitFuelAdded, rpm);
	m_fuelCorrection = 1.0f + fuelAdded / 100;
}

bool LimpManager::shouldReportCutWarning(efitick_t nowNt) {
	// Use 64-bit ticks: Timer's elapsed helpers saturate at UINT32_MAX ticks.
	if (nowNt - m_lastCutWarning.get() < MS2NT(30000)) {
		return false;
	}

	m_lastCutWarning.reset(nowNt);
	return true;
}

// Level-triggered: the fuel and spark permissions are rebuilt from scratch on every call, so a
// cut added below lasts exactly as long as its condition. Only the m_allow* members cleared
// outside of this function (fatalError(), ETB jam) are latched until reboot.
// Config errors are not consulted here: configError() only shows a message, and a bad tune stops
// the engine today only through a critical error, see fatalError(). A recoverable condition which
// must stop the engine adds its own clear() below with its own ClearReason, so that the
// "Fuel cut"/"Ign cut" indicators (fuelIgnCutCodeList) tell the user why.
void LimpManager::updateState(float rpm, efitick_t nowNt) {
	// ClearReason::Settings: the user disabled injection or ignition in the tune, see Clearable
	Clearable allowFuel = engineConfiguration->isInjectionEnabled;
	Clearable allowSpark = engineConfiguration->isIgnitionEnabled;

	// A jam is latched even if the ETB controller no longer reports it.
	if (m_allowEtb.clearReason == ClearReason::EtbProblem && shouldReportCutWarning(nowNt)) {
		warning(ObdCode::OBD_Throttle_Actuator_Control_Range_Performance_Bank_1, "ETB jam protection active");
	}

#if EFI_SHAFT_POSITION_INPUT && !EFI_UNIT_TEST
	if (!m_ignitionOn
	&& !engine->triggerCentral.directSelfStimulation // useful to try things on real ECU even without ignition voltage
	) {
		allowFuel.clear(ClearReason::IgnitionOff);
		allowSpark.clear(ClearReason::IgnitionOff);
	}
#endif

    if (isGdiEngine() && engineConfiguration->externalRusEfiGdiModule) {
        if (externalGdiCanBusComms.getElapsedSeconds() > 1) {
            allowFuel.clear(ClearReason::GdiComms);
        }
    }

	if (engine->engineState.lua.luaIgnCut) {
		allowSpark.clear(ClearReason::Lua);
	}

	if (engine->engineState.lua.luaFuelCut) {
		allowFuel.clear(ClearReason::Lua);
	}

	// Board-specific immobilizer hook (e.g. m74_9 BCM challenge-response).
	// When the hook is set and returns true, fuel and spark stay cut.
	if (custom_board_isImmobilizerBlocking.has_value() && custom_board_isImmobilizerBlocking.value()()) {
		allowFuel.clear(ClearReason::Immobilizer);
		allowSpark.clear(ClearReason::Immobilizer);
	}

	updateRevLimit(rpm);
	if (m_revLimitHysteresis.test(rpm, m_revLimit, resumeRpm)) {
		if (engineConfiguration->cutFuelOnHardLimit) {
			allowFuel.clear(ClearReason::HardLimit);
		}

		if (engineConfiguration->cutSparkOnHardLimit) {
			allowSpark.clear(ClearReason::HardLimit);
		}
	}

#if EFI_SHAFT_POSITION_INPUT
	// An external module fires the coil on its own until the engine runs. Stopped is included, not
	// only cranking: this runs periodically, so the first cranking teeth still see the previous result.
	if (engineConfiguration->crankingNoSparkEnabled && !engine->rpmCalculator.isRunning()) {
		allowSpark.clear(ClearReason::CrankingNoSpark);
	}

	if (engine->lambdaMonitor.isCut()) {
		allowFuel.clear(ClearReason::LambdaProtection);
		if (shouldReportCutWarning(nowNt)) {
			warning(ObdCode::OBD_System_Too_Lean_Bank_1, "Lambda protection fuel cut");
		}
	}

  if (!engine->triggerCentral.triggerState.hasSynchronizedPhase()) {
	  // The board hook is a dynamic version of isPhaseSyncRequiredForIgnition:
	  // it can require phase sync for a bounded cranking window (while a
	  // board-side phase detector votes) and then release, see board_overrides.h
	  bool boardRequiresPhaseSync = custom_board_requirePhaseSyncForFiring.has_value()
			  && custom_board_requirePhaseSyncForFiring.value()();
	  if (noFiringUntilVvtSync() || boardRequiresPhaseSync) {
		// Any engine that requires cam-assistance for a full crank sync (symmetrical crank) can't schedule until we have cam sync
		// examples:
		// NB2, Nissan VQ/MR: symmetrical crank wheel and we need to make sure no spark happens out of sync
		// VTwin Harley: uneven firing order, so we need "cam" MAP sync to make sure no spark happens out of sync
		  allowFuel.clear(ClearReason::EnginePhase);
		  allowSpark.clear(ClearReason::EnginePhase);
		}
	}

	// Force fuel limiting on the fault rev limit
	if (rpm > m_faultRevLimit) {
		allowFuel.clear(m_rpmLimitReason);
	}

	// Limit fuel only on boost pressure (limiting spark bends valves)
	float mapCut = engineConfiguration->boostCutPressure;
	if (mapCut != 0) {
		// Keep an active cut until a valid MAP reading falls below the resume pressure.
		auto map = Sensor::get(SensorType::Map);
		if (map.Valid) {
			m_boostCutHysteresis.checkIfLimitIsExceeded(map.Value, mapCut, engineConfiguration->boostCutPressureHyst);
		}
		if (m_boostCutHysteresis.isLimitExceeded()) {
			allowFuel.clear(ClearReason::BoostCut);
			if (shouldReportCutWarning(nowNt)) {
				warning(ObdCode::OBD_Engine_Overboost, "Boost pressure fuel cut");
			}
		}
	} else {
		m_boostCutHysteresis = {};
	}

	if (engine->rpmCalculator.isRunning()) {
		bool hasOilpSensor = Sensor::hasSensor(SensorType::OilPressure);
		auto oilp = Sensor::get(SensorType::OilPressure);
		uint16_t minOilPressure = engineConfiguration->minOilPressureAfterStart;
		bool isInAfterStartWindow = false;

		// Only check if the setting is enabled and you have an oil pressure sensor
		if (minOilPressure > 0 && hasOilpSensor) {
			// Has it been long enough we should have pressure?
			bool isTimedOut = engine->rpmCalculator.getSecondsSinceEngineStart(nowNt) > 5.0f;
			isInAfterStartWindow = !isTimedOut;

			if (!isTimedOut) {
				if (oilp && oilp.Value > minOilPressure) {
					// We had oil pressure! Set the flag.
					m_hadOilPressureAfterStart = true;
				}
			} else if (!m_checkedOilPressureAfterStart) {
				// Decide once, when time is up: if the sensor works and there was no pressure, kill
				// the engine. If the sensor isn't working right now, assume things are fine (the
				// sensor error is reported separately), even if it read low before it failed:
				// pressure is expected to be low while it builds, and a broken wire would
				// otherwise stop the engine after every start.
				m_checkedOilPressureAfterStart = true;
				m_noOilPressureAfterStart = !m_hadOilPressureAfterStart && oilp.Valid;
			}

			if (m_noOilPressureAfterStart) {
				allowFuel.clear(ClearReason::OilPressure);
			}
		}

		if (oilp && engineConfiguration->enableOilPressureProtect) {
			float minPressure = interpolate2d(rpm, config->minimumOilPressureBins, config->minimumOilPressureValues);
			bool isPressureSufficient = oilp.Value > minPressure;

			// #9879: cold oil needs time to reach running pressure, so the
			// running check waits until the after-start window is over
			if (isPressureSufficient || isInAfterStartWindow) {
				m_lowOilPressureTimer.reset(nowNt);
			}

			if (!isPressureSufficient && !isInAfterStartWindow
				&& m_lowOilPressureTimer.hasElapsedSec(engineConfiguration->minimumOilPressureTimeout)) {
				allowFuel.clear(ClearReason::OilPressure);
			}
		}

		// check the maximum oil pressure
		float maxOilPressure = interpolate2d(rpm, config->maximumOilPressureBins, config->maximumOilPressureValues);
		if (maxOilPressure > 0 && oilp) {
			bool isPressureTooHigh = oilp.Value >= maxOilPressure;
			if (m_highOilPressureTimer.get() == Timer::InitialState || !isPressureTooHigh) {
				m_highOilPressureTimer.reset(nowNt);
			}
			if (isPressureTooHigh
				&& m_highOilPressureTimer.hasElapsedSec(engineConfiguration->maxOilPressureTimeout)) {
				allowFuel.clear(ClearReason::OilPressure);
			}
		} else {
			m_highOilPressureTimer.reset(nowNt);
		}

	} else {
		// reset state in case of stalled engine
		m_hadOilPressureAfterStart = false;
		m_checkedOilPressureAfterStart = false;
		m_noOilPressureAfterStart = false;
		m_lowOilPressureTimer.reset(nowNt);
		m_highOilPressureTimer.reset(nowNt);
	}

	// If we're in the engine-stop window (a stop was requested recently via start button, Lua,
	// console, TS command or a board hook - see ShutdownController::isEngineStop and
	// StopRequestedReason), inhibit fuel so the engine actually winds down instead of restarting
	// from residual trigger events.
	//
	// Note: this works together with RpmCalculator::checkIfSpinning(), which also consults
	// shutdownController.isEngineStop() and forces the "not spinning" state during the same
	// window. That in turn lets trigger-related state (noise filter accumulators, shaft sync,
	// instant-RPM state) be reset cleanly via RpmCalculator::setStopSpinning() ->
	// triggerCentral.noiseFilter.resetAccumSignalData() and engine->onEngineStopped().
	if (shutdownController.isEngineStop(nowNt)) {
		/**
		 * todo: we need explicit clarification on why do we cut fuel but do not cut spark here!
		 */
		allowFuel.clear(ClearReason::StopRequested);
	}

	{
		// todo: we need to add some tests of this?
		// If duty cycle is high, impose a fuel cut rev limiter.
		// This is safer than attempting to limp along with injectors or a pump that are out of flow.
		// Two conditions will trigger a cut:
		// - An instantaneous excursion above maxInjectorDutyInstant
		// - A sustained excursion above maxInjectorDutySustained for a duration of >= maxInjectorDutySustainedTimeout
		// Only reset once below 20% duty to force the driver to lift off the pedal

		auto injDutyCycle = getInjectorDutyCycle(rpm);
		bool isOverInstantDutyCycle = injDutyCycle > engineConfiguration->maxInjectorDutyInstant;
		bool isOverSustainedDutyCycle = injDutyCycle > engineConfiguration->maxInjectorDutySustained;
		bool isUnderLowDuty = injDutyCycle < 20;

		if (!isOverSustainedDutyCycle) {
			// Duty cycle is OK, reset timer.
			m_injectorDutySustainedTimer.reset(nowNt);
		}

		// True if isOverSustainedDutyCycle has been true for longer than the timeout
		bool sustainedLimitTimedOut = isOverSustainedDutyCycle
			&& m_injectorDutySustainedTimer.hasElapsedSec(engineConfiguration->maxInjectorDutySustainedTimeout);

		bool someLimitTripped = isOverInstantDutyCycle || sustainedLimitTimedOut;

		if (m_injectorDutyCutHysteresis.test(someLimitTripped, isUnderLowDuty)) {
			allowFuel.clear(ClearReason::InjectorDutyCycle);
			if (shouldReportCutWarning(nowNt)) {
				warning(ObdCode::CUSTOM_TOO_LONG_FUEL_INJECTION, "Injector duty cycle cut %.1f", injDutyCycle);
			}
		}
	}

	{
		// GDI Fuel cut
		bool isGDIDriverInjectorTimeTooLong = engine->engineState.injectionDuration > engineConfiguration->mc33_t_hold_tot;

		if (isGdiEngine() && isGDIDriverInjectorTimeTooLong) {
			allowFuel.clear(ClearReason::GdiLimits);
			warning(ObdCode::CUSTOM_TOO_LONG_FUEL_INJECTION, "Injection duration excess PT2001 limits time: %.4f", engine->engineState.injectionDuration);
		}
	}

	// If the pedal is pushed while not running, cut fuel to clear a flood condition.
	if (!engine->rpmCalculator.isRunning() &&
		engineConfiguration->isCylinderCleanupEnabled &&
		Sensor::getOrZero(SensorType::DriverThrottleIntent) > CLEANUP_MODE_TPS) {
		allowFuel.clear(ClearReason::FloodClear);
	}
#endif // EFI_SHAFT_POSITION_INPUT

#if EFI_LAUNCH_CONTROL
	// Fuel cut if launch control engaged
	if (engine->launchController.isLaunchFuelRpmRetardCondition()) {
		allowFuel.clear(ClearReason::LaunchCut);
	}

	// Spark cut if launch control engaged
	if (engine->launchController.isLaunchSparkRpmRetardCondition()) {
		allowSpark.clear(ClearReason::LaunchCut);
	}
#endif // EFI_LAUNCH_CONTROL

	if (engineConfiguration->kickStartCranking && rpm < KICK_START_MODE_MAX_RPM) {
		// Suppress normal spark scheduling without hiding another ignition cut
		// from the kick-start path in handleShaftSignal().
		allowSpark.clear(ClearReason::KickStart);
	}

	m_transientAllowInjection = allowFuel;
	m_transientAllowIgnition = allowSpark;

	if (!m_transientAllowInjection || !m_transientAllowIgnition) {
		// Tracks the last time any cut happened
		m_lastCutTime.reset(nowNt);
	}
}

void LimpManager::onIgnitionStateChanged(bool ignitionOn) {
	m_ignitionOn = ignitionOn;
}

void LimpManager::reportEtbJammed() {
	m_allowEtb.clear(ClearReason::EtbProblem);
	setFaultRevLimit(/*rpm*/1500, ClearReason::EtbJammedRevLimit);
}

void LimpManager::fatalError() {
	m_allowEtb.clear(ClearReason::Fatal);
	m_allowIgnition.clear(ClearReason::Fatal);
	m_allowInjection.clear(ClearReason::Fatal);
	m_allowTriggerInput.clear(ClearReason::Fatal);

	setFaultRevLimit(/*rpm*/0, ClearReason::FatalErrorRevLimit);
}

void LimpManager::setFaultRevLimit(int limit, ClearReason rpmLimitReason) {
	// Only allow decreasing the limit
	// aka uses the limit of the worst fault to yet occur
	if (limit < m_faultRevLimit) {
	  m_faultRevLimit = limit;
	  m_rpmLimitReason = rpmLimitReason;
	}
}

#if EFI_ELECTRONIC_THROTTLE_BODY
bool LimpManager::allowElectronicThrottle() const {
	return m_allowEtb || engine->etbIgnoreJamProtection;
}
#endif // EFI_ELECTRONIC_THROTTLE_BODY

bool LimpManager::allowTriggerInput() const {
	return m_allowTriggerInput;
}

LimpState LimpManager::allowInjection() const {
	if (!m_allowInjection) {
		return {false, m_allowInjection.clearReason};
	}
	if (!m_transientAllowInjection) {
		return {false, m_transientAllowInjection.clearReason};
	}
	return {true, ClearReason::None};
}

LimpState LimpManager::allowIgnition() const {
	if (!m_allowIgnition) {
		return {false, m_allowIgnition.clearReason};
	}
	if (!m_transientAllowIgnition) {
		return {false, m_transientAllowIgnition.clearReason};
	}
	return {true, ClearReason::None};
}

angle_t LimpManager::getLimitingTimingRetard() const {
	if (!engineConfiguration->cutSparkOnHardLimit)
		return 0;
	return m_timingRetard;
}

float LimpManager::getLimitingFuelCorrection() const {
	if (!engineConfiguration->cutFuelOnHardLimit)
		return 1.0f;	// no correction
	return m_fuelCorrection;
}

float LimpManager::getTimeSinceAnyCut() const {
	return m_lastCutTime.getElapsedSeconds();
}
#endif // EFI_ENGINE_CONTROL
