/*
 * engine2.cpp
 *
 * @date Jan 5, 2019
 * @author Andrey Belomutskiy, (c) 2012-2020
 */

// todo: move this code to more proper locations

#include "pch.h"


#include "speed_density.h"
#include "fuel_math.h"
#include "torque_estimator.h"
#include "advance_map.h"
#include "aux_valves.h"
#include "closed_loop_fuel.h"
#include "launch_control.h"
#include "injector_model.h"
#include "tunerstudio.h"

#if ! EFI_UNIT_TEST
#include "status_loop.h"
#endif

EngineState::EngineState() {
	timeSinceLastTChargeK.reset(getTimeNowNt());
}

void EngineState::updateSparkSkip() {
#if EFI_LAUNCH_CONTROL
		engine->softSparkLimiter.updateTargetSkipRatio(luaSoftSparkSkip, tractionControlSparkSkip);
		engine->hardSparkLimiter.updateTargetSkipRatio(
			luaHardSparkSkip,
			tractionControlSparkSkip,
			/*
			 * We are applying launch controller spark skip ratio only for hard skip limiter (see
			 * https://github.com/rusefi/rusefi/issues/6566#issuecomment-2153149902).
			 */
			engine->launchController.getSparkSkipRatio() + engine->shiftTorqueReductionController.getSparkSkipRatio()
				+ engine->module<RollingLaunchControl>().unmock().getSparkSkipRatio()
		);
#endif // EFI_LAUNCH_CONTROL
}

void EngineState::updateBrakePressure() {
	const auto pressure = Sensor::get(SensorType::BrakePressure);
	brakePressureValid = pressure && std::isfinite(pressure.Value);
	brakePressure = brakePressureValid ? static_cast<uint16_t>(clampF(0, pressure.Value, 65535)) : 0;

	// An invalid torque curve leaves the pressure reading available for calibration.
	const auto& bins = config->brakePressureBins;
	if (brakePressureValid && ensureArrayIsAscending("Brake pressure", bins, /* reportError */ false)) {
		brakeTorqueRequest = interpolate2d(pressure.Value, bins, config->requestedBrakeTorque);
		brakeTorqueRequestValid = true;
	} else {
		brakeTorqueRequestValid = false;
		brakeTorqueRequest = 0;
	}
}

#define MAKE_HUMAN_READABLE_ADVANCE(advance) (advance > getEngineState()->engineCycle / 2 ? advance - getEngineState()->engineCycle : advance)

void EngineState::periodicFastCallback() {
	ScopePerf perf(PE::EngineStatePeriodicFastCallback);

	updateBrakePressure();

#if EFI_ENGINE_CONTROL
#if EFI_TORQUE_ESTIMATOR || EFI_SHAFT_POSITION_INPUT
	const float rpm = Sensor::getOrZero(SensorType::Rpm);
#endif
#if EFI_TORQUE_ESTIMATOR
	// Automatic shift reduction needs the current indicated torque and loss before timing is calculated.
	auto& torque = *engine->module<TorqueEstimator>();
	const bool estimateTorque = torque.updateBeforeIgnition(rpm);
	float meanSparkEfficiency = NAN;
#endif

#if EFI_SHAFT_POSITION_INPUT
	if (!engine->slowCallBackWasInvoked) {
		warning(ObdCode::CUSTOM_SLOW_NOT_INVOKED, "Slow not invoked yet");
	}

	efitick_t nowNt = getTimeNowNt();
	bool isCranking = engine->rpmCalculator.isCranking();

	if (isCranking) {
		crankingTimer.reset(nowNt);
	}

	engine->fuelComputer.running.timeSinceCrankingInSecs = crankingTimer.getElapsedSeconds(nowNt);

#if EFI_AUX_VALVES
	recalculateAuxValveTiming();
#endif //EFI_AUX_VALVES

	engine->ignitionState.updateDwell(rpm, isCranking);

	// todo: move this into slow callback, no reason for IAT corr to be here
	engine->fuelComputer.running.intakeTemperatureCoefficient = getIatFuelCorrection();
	// todo: move this into slow callback, no reason for CLT corr to be here
	engine->fuelComputer.running.coolantTemperatureCoefficient = getCltFuelCorrection();

	engine->module<DfcoController>()->update();
	// should be called before getInjectionMass() and getLimitingTimingRetard()
	getLimpManager()->updateRevLimit(rpm);

	engine->fuelComputer.running.postCrankingFuelCorrection = getPostCrankingFuelCorrection();

	baroCorrection = getBaroCorrection();

	auto tps = Sensor::get(SensorType::Tps1);
	updateTChargeK(rpm, tps.value_or(0));

	float untrimmedInjectionMass = getInjectionMass(rpm) * engine->engineState.lua.fuelMult + engine->engineState.lua.fuelAdd;
	float fuelLoad = getFuelingLoad();

	auto clResult = engine->module<ShortTermFuelTrim>()->getCorrection(rpm, fuelLoad);

#if EFI_LTFT_CONTROL
	engine->module<LongTermFuelTrim>()->learn(clResult, rpm, fuelLoad);
	auto ltftResult = engine->module<LongTermFuelTrim>()->getTrims(rpm, fuelLoad);
#endif

	injectionStage2Fraction = getStage2InjectionFraction(rpm, engine->fuelComputer.afrTableYAxis);
	float stage2InjectionMass = untrimmedInjectionMass * injectionStage2Fraction;
	float stage1InjectionMass = untrimmedInjectionMass - stage2InjectionMass;

	// Store the pre-wall wetting injection duration for scheduling purposes only, not the actual injection duration
	engine->engineState.injectionDuration = engine->module<InjectorModelPrimary>()->getInjectionDuration(stage1InjectionMass);
	engine->engineState.injectionDurationStage2 =
		engineConfiguration->enableStagedInjection
		? engine->module<InjectorModelSecondary>()->getInjectionDuration(stage2InjectionMass)
		: 0;

	injectionOffset = getInjectionOffset(rpm, fuelLoad);
	engine->lambdaMonitor.update(rpm, fuelLoad);

#if EFI_LAUNCH_CONTROL
	engine->launchController.update();
	engine->shiftTorqueReductionController.update();
#endif //EFI_LAUNCH_CONTROL

	float l_ignitionLoad = getIgnitionLoad();
	engine->ignitionState.updateAdvanceCorrections(l_ignitionLoad);
	IgnitionReference reference;
	float baseAdvance = engine->ignitionState.getWrappedAdvance(rpm, l_ignitionLoad, &reference);
#if EFI_LAUNCH_CONTROL || EFI_TORQUE_ESTIMATOR
	const angle_t tableAdvance = reference.tableAdvance;
#endif
	float corrections = engineConfiguration->timingMode == TM_DYNAMIC ?
			// Pull any extra timing for knock retard
			- engine->module<KnockController>()->getKnockRetard()
			// Degrees of timing REMOVED from actual timing during soft RPM limit window
			- getLimpManager()->getLimitingTimingRetard() :
			0;
	float correctedIgnitionAdvance = baseAdvance + corrections;
#if EFI_LAUNCH_CONTROL
	if (reference.allowShiftRetard && std::isfinite(tableAdvance)) {
		// Compare signed degrees BTDC before the per-cylinder trims and final wrapping.
		correctedIgnitionAdvance = engine->shiftTorqueReductionController.getTorqueReductionIgnitionRetard(
			tableAdvance, MAKE_HUMAN_READABLE_ADVANCE(correctedIgnitionAdvance));
	}
#endif
	// these fields are scaled_channel so let's only use for observability, with a local variables holding value while it matters locally
	engine->ignitionState.baseIgnitionAdvance = MAKE_HUMAN_READABLE_ADVANCE(baseAdvance);
	engine->ignitionState.correctedIgnitionAdvance = MAKE_HUMAN_READABLE_ADVANCE(correctedIgnitionAdvance);

	// compute per-bank fueling
	for (size_t bankIndex = 0; bankIndex < FT_BANK_COUNT; bankIndex++) {
		engine->engineState.stftCorrection[bankIndex] = clResult.banks[bankIndex];
	}

#if EFI_TORQUE_ESTIMATOR
	const bool estimateEfficiency = estimateTorque && std::isfinite(tableAdvance);
	float efficiencySum = 0;
	angle_t previousAdvance = NAN;
	float efficiency = NAN;
#endif

	// Now apply that to per-cylinder fueling and timing
	for (size_t cylinderIndex = 0; cylinderIndex < engineConfiguration->cylindersCount; cylinderIndex++) {
		uint8_t bankIndex = engineConfiguration->cylinderBankSelect[cylinderIndex];
    efiAssertVoid(ObdCode::CUSTOM_OBD_BAD_BANK_INDEX, bankIndex < FT_BANK_COUNT, "bankIndex");
		/* TODO: add LTFT trims when ready */
		auto bankTrim = clResult.banks[bankIndex] *
#if EFI_LTFT_CONTROL
			ltftResult.banks[bankIndex] *
#endif
			1.0f;
		auto cylinderTrim = getCylinderFuelTrim(cylinderIndex, rpm, fuelLoad);
		auto knockTrim = engine->module<KnockController>()->getFuelTrimMultiplier();

		// Apply both per-bank and per-cylinder trims
		engine->engineState.injectionMass[cylinderIndex] = untrimmedInjectionMass * bankTrim * cylinderTrim * knockTrim;

		angle_t cylinderIgnitionAdvance = correctedIgnitionAdvance
									+ getCylinderIgnitionTrim(cylinderIndex, rpm, l_ignitionLoad);
#if EFI_TORQUE_ESTIMATOR
		// Latency compensates the hardware delay and does not change combustion timing.
		if (estimateEfficiency) {
			if (previousAdvance != cylinderIgnitionAdvance) {
				previousAdvance = cylinderIgnitionAdvance;
				efficiency = TorqueEstimator::getSparkEfficiencyForRetard(
					tableAdvance - MAKE_HUMAN_READABLE_ADVANCE(cylinderIgnitionAdvance));
			}
			efficiencySum += efficiency;
		}
#endif

		// https://github.com/rusefi/rusefi/issues/6832
		cylinderIgnitionAdvance += engine->ignitionState.getSparkHardwareLatencyCorrection();
		wrapAngle(cylinderIgnitionAdvance, "EngineState::periodicFastCallback", ObdCode::CUSTOM_ERR_ADCANCE_CALC_ANGLE);
		// todo: is it OK to apply cylinder trim with FIXED timing?
		timingAdvance[cylinderIndex] = cylinderIgnitionAdvance;
	}

#if EFI_TORQUE_ESTIMATOR
	if (estimateEfficiency && engineConfiguration->cylindersCount) {
		meanSparkEfficiency = efficiencySum / engineConfiguration->cylindersCount;
	}
#endif

	shouldUpdateInjectionTiming = getInjectorDutyCycle(rpm) < 90;

	engine->ignitionState.trailingSparkAngle = engine->ignitionState.getTrailingSparkAngle(rpm, l_ignitionLoad);

	multispark.count = getMultiSparkCount(rpm);

#if EFI_ANTILAG_SYSTEM
	engine->antilagController.update();
#endif //EFI_ANTILAG_SYSTEM
#endif // EFI_SHAFT_POSITION_INPUT

#if EFI_TORQUE_ESTIMATOR
	if (estimateTorque) {
		torque.updateAdjustedTorque(meanSparkEfficiency);
	}
#endif
#endif // EFI_ENGINE_CONTROL
}

#if EFI_ENGINE_CONTROL
void EngineState::updateTChargeK(float rpm, float tps) {
	// [tag:charge_temperature_startup] Finite fallbacks must not consume startup
	// initialization. Bypass the limiter once for each sensor's first valid reading,
	// including staggered CLT/IAT arrival. Later sensor loss must not reset these latches.
	const bool firstClt = !m_tChargeCltInitialized && Sensor::get(SensorType::Clt);
	const bool firstIat = !m_tChargeIatInitialized && Sensor::get(SensorType::Iat);
	float newTCharge = engine->fuelComputer.getTCharge(rpm, tps);
	if (!std::isnan(newTCharge)) {
		// control the rate of change or just fill with the initial value
		efitick_t nowNt = getTimeNowNt();
		float secsPassed = timeSinceLastTChargeK.getElapsedSeconds(nowNt);
		sd.tCharge = (sd.tChargeK == 0 || firstClt || firstIat)
			? newTCharge
			: limitRateOfChange(newTCharge, sd.tCharge, engineConfiguration->tChargeAirIncrLimit, engineConfiguration->tChargeAirDecrLimit, secsPassed);
		sd.tChargeK = convertCelsiusToKelvin(sd.tCharge);
		timeSinceLastTChargeK.reset(nowNt);
		m_tChargeCltInitialized |= firstClt;
		m_tChargeIatInitialized |= firstIat;
	}
}
#endif

void TriggerConfiguration::update() {
	VerboseTriggerSynchDetails = isVerboseTriggerSynchDetails();
	TriggerType = getType();
}

trigger_config_s PrimaryTriggerConfiguration::getType() const {
	return engineConfiguration->trigger;
}

bool PrimaryTriggerConfiguration::isVerboseTriggerSynchDetails() const {
	return engineConfiguration->verboseTriggerSynchDetails;
}

trigger_config_s VvtTriggerConfiguration::getType() const {
	// Convert from VVT type to trigger_config_s
	return { getVvtTriggerType(engineConfiguration->vvtMode[index]), 0, 0 };
}

bool VvtTriggerConfiguration::isVerboseTriggerSynchDetails() const {
	return engineConfiguration->verboseVVTDecoding;
}

bool isLockedFromUser() {
	int lock = engineConfiguration->tuneHidingKey;
	bool isLocked = lock > 0;
	if (isLocked) {
		criticalError("Tune is password protected. Please use console to unlock tune.");
	}
	return isLocked;
}

void unlockEcu(int password) {
	if (password != engineConfiguration->tuneHidingKey) {
		efiPrintf("Nope rebooting...");
#if EFI_PROD_CODE
		scheduleReboot();
#endif // EFI_PROD_CODE
	} else {
		efiPrintf("Unlocked! Burning...");
		engineConfiguration->tuneHidingKey = 0;
		requestBurn();
	}
}
