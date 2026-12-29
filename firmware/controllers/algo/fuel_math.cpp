/**
 * @file	fuel_math.cpp
 * @brief	Fuel amount calculation logic
 *
 *
 * @date May 27, 2013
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
 *
 */

#include "pch.h"

#include "airmass.h"
#include "alphan_airmass.h"
#include "maf_airmass.h"
#include "speed_density_airmass.h"
#include "fuel_math.h"
#include "fuel_computer.h"
#include "injector_model.h"
#include "speed_density.h"
#include "speed_density_base.h"
#include "lua_hooks.h"

extern ve_Map3D_t veMap;
static mapEstimate_Map3D_t mapEstimationTable{"mape"};

#if EFI_ENGINE_CONTROL

float getCrankingFuel3(float baseFuel, uint32_t revolutionCounterSinceStart) {

	float baseCrankingFuel;
	if (engineConfiguration->useRunningMathForCranking) {
		baseCrankingFuel = baseFuel;
	} else {
		// Cranking fuel changes over time
		baseCrankingFuel = interpolate3d(
			  config->crankingCycleBaseFuel,
			  config->crankingCycleFuelCltBins, Sensor::getOrZero(SensorType::Clt),
			  config->crankingCycleBins, revolutionCounterSinceStart
		  ) * 0.001f; // parameter is in milligrams, convert to grams
	}

	engine->engineState.crankingFuel.baseFuel = baseCrankingFuel * 1000; // convert to mg

	/**
	 * Cranking fuel is different depending on engine coolant temperature
	 * If the sensor is failed, use 20 deg C
	 */
	auto clt = Sensor::get(SensorType::Clt).value_or(20);

	bool alreadyWarned = false;

	/**
	 * Resolve the cranking coolant-temperature multiplier:
	 *   - Flex fuel ON (flexCranking) with a present flex sensor -> 2D table over (coolant, ethanol%),
	 *     so the whole E0..E100 range is calibrated directly (4-row ethanol axis).
	 *   - Otherwise -> the single coolant curve crankingFuelCoef.
	 *
	 * Note on the base mass this multiplies: with useRunningMathForCranking the base already reflects the
	 * flex-adjusted stoich ratio, so this multiplier is ADDITIONAL ethanol enrichment, not the full correction.
	 */
	float coolantMult;

	if (engineConfiguration->flexCranking && Sensor::hasSensor(SensorType::FuelEthanolPercent)) {
		// If the flex sensor has failed, default to 50% ethanol.
		auto flex = Sensor::get(SensorType::FuelEthanolPercent).value_or(50);

		coolantMult = interpolate3d(
			config->crankingFuelFlexTable,
			config->crankingFuelFlexBins, flex,
			config->crankingFuelBins, clt
		);
	} else {
		coolantMult = interpolate2d(clt, config->crankingFuelBins, config->crankingFuelCoef);
	}

	if (coolantMult <= 0.1f) {
		warning(ObdCode::CUSTOM_ERR_ZERO_E0_MULT, "zero cranking coolant multiplier");
		alreadyWarned = true;
	}

	engine->engineState.crankingFuel.coolantTemperatureCoefficient = coolantMult;

	auto tps = Sensor::get(SensorType::DriverThrottleIntent);
	engine->engineState.crankingFuel.tpsCoefficient =
		tps.Valid
		? interpolate2d(tps.Value, config->crankingTpsBins, config->crankingTpsCoef)
		: 1; // in case of failed TPS, don't correct.

	floatms_t crankingFuel = baseCrankingFuel
			* engine->engineState.crankingFuel.coolantTemperatureCoefficient
			* engine->engineState.crankingFuel.tpsCoefficient;

	engine->engineState.crankingFuel.fuel = crankingFuel * 1000;

	// don't re-warn for zero fuel when we already warned for a more specific problem
	if (!alreadyWarned && crankingFuel <= 0) {
		warning(ObdCode::CUSTOM_ERR_ZERO_CRANKING_FUEL, "Cranking fuel value %f", crankingFuel);
	}
	return crankingFuel;
}

float getRunningFuel(float baseFuel) {
	ScopePerf perf(PE::GetRunningFuel);

	float iatCorrection = engine->fuelComputer.running.intakeTemperatureCoefficient;
	float cltCorrection = engine->fuelComputer.running.coolantTemperatureCoefficient;
	float postCrankingFuelCorrection = engine->fuelComputer.running.postCrankingFuelCorrection;
	float baroCorrection = engine->engineState.baroCorrection;

	efiAssert(ObdCode::CUSTOM_ERR_ASSERT, !std::isnan(iatCorrection), "NaN iatCorrection", 0);
	efiAssert(ObdCode::CUSTOM_ERR_ASSERT, !std::isnan(cltCorrection), "NaN cltCorrection", 0);
	efiAssert(ObdCode::CUSTOM_ERR_ASSERT, !std::isnan(postCrankingFuelCorrection), "NaN postCrankingFuelCorrection", 0);

	float correction = baroCorrection * iatCorrection * cltCorrection * postCrankingFuelCorrection;

#if EFI_ANTILAG_SYSTEM
	correction *= (1 + engine->antilagController.fuelALSCorrection / 100);
#endif /* EFI_ANTILAG_SYSTEM */

#if EFI_LAUNCH_CONTROL
	correction *= engine->launchController.getFuelCoefficient();
	correction *= engine->module<RollingLaunchControl>().unmock().getFuelCoefficient();
	correction *= engine->module<NitrousController>().unmock().getFuelCoefficient();
#endif

#if MODULE_VVL_CONTROLLER
	correction *= engine->module<VvlController>().unmock().getFuelCoefficient();
#endif /* MODULE_VVL_CONTROLLER */

	correction *= getLimpManager()->getLimitingFuelCorrection();

	float runningFuel = baseFuel * correction;

	efiAssert(ObdCode::CUSTOM_ERR_ASSERT, !std::isnan(runningFuel), "NaN runningFuel", 0);

	// Publish output state
	engine->fuelComputer.running.baseFuel = baseFuel * 1000;
	engine->fuelComputer.totalFuelCorrection = correction;
	engine->fuelComputer.running.fuel = runningFuel * 1000;

	return runningFuel;
}

static SpeedDensityAirmass sdAirmass(veMap, mapEstimationTable);
static MafAirmass mafAirmass(veMap);
static AlphaNAirmass alphaNAirmass(veMap);

AirmassModelBase* getAirmassModel(engine_load_mode_e mode) {
#if EFI_UNIT_TEST
	if (mode == engine_load_mode_e::UNSUPPORTED_ENUM_VALUE) {
		return engine->mockAirmassModel;
	}
#endif

	switch (mode) {
	case engine_load_mode_e::LM_SPEED_DENSITY: return &sdAirmass;
	case engine_load_mode_e::LM_REAL_MAF: return &mafAirmass;
	case engine_load_mode_e::LM_ALPHA_N: return &alphaNAirmass;
#if EFI_LUA
	case engine_load_mode_e::LM_LUA: return &(getLuaAirmassModel());
#endif
	default:
		// [tag:user_facing_ini_labels] The INI calls this setting "Fuel strategy".
		firmwareError(ObdCode::CUSTOM_ERR_ASSERT, "Invalid Fuel strategy: %d", engineConfiguration->fuelAlgorithm);
		return nullptr;
	}
}

float getMaxAirflowAtMap(float map) {
	return sdAirmass.getAirflow(Sensor::getOrZero(SensorType::Rpm), map, false);
}

#if EFI_ENGINE_CONTROL

// Per-cylinder base fuel mass
static float getBaseFuelMass(float rpm) {
	ScopePerf perf(PE::GetBaseFuel);

	// airmass modes - get airmass first, then convert to fuel
	auto model = getAirmassModel(engineConfiguration->fuelAlgorithm);
	// [tag:user_facing_ini_labels] Use the same INI label for the null-model fallback.
	efiAssert(ObdCode::CUSTOM_ERR_ASSERT, model != nullptr, "Invalid Fuel strategy", 0.0f);

	auto airmass = model->getAirmass(rpm, true);

	// Plop some state for others to read
	float normalizedCylinderFilling = 100 * airmass.CylinderAirmass / getStandardAirCharge();
	engine->fuelComputer.sdAirMassInOneCylinder = airmass.CylinderAirmass;
	engine->fuelComputer.normalizedCylinderFilling = normalizedCylinderFilling;
	engine->engineState.fuelingLoad = airmass.EngineLoadPercent;
	engine->engineState.ignitionLoad = engine->fuelComputer.getLoadOverride(airmass.EngineLoadPercent, engineConfiguration->ignOverrideMode);

	auto gramPerCycle = airmass.CylinderAirmass * engineConfiguration->cylindersCount;
	auto gramPerMs = rpm == 0 ? 0 : gramPerCycle / getEngineCycleDuration(rpm);

	// convert g/s -> kg/h
	engine->engineState.airflowEstimate = gramPerMs * 3600000 /* milliseconds per hour */ / 1000 /* grams per kg */;

	float baseFuelMass = engine->fuelComputer.getCycleFuel(airmass.CylinderAirmass, rpm, airmass.EngineLoadPercent);

	engine->engineState.baseFuel = baseFuelMass;

	if (std::isnan(baseFuelMass)) {
		// todo: we should not have this here but https://github.com/rusefi/rusefi/issues/1690
		return 0;
	}

	return baseFuelMass;
}

angle_t getInjectionOffset(float rpm, float load) {
	if (std::isnan(rpm)) {
		return 0; // error already reported
	}

	if (std::isnan(load)) {
		return 0; // error already reported
	}

	angle_t value = interpolate3d(
		config->injectionPhase,
		config->injPhaseLoadBins, load,
		config->injPhaseRpmBins, rpm
	);

	if (std::isnan(value)) {
		// we could be here while resetting configuration for example
		// huh? what? when do we have RPM while resetting configuration? is that CI edge case? shall we fix CI?
		warning(ObdCode::CUSTOM_ERR_6569, "phase map not ready");
		return 0;
	}

	angle_t result = value;
	wrapAngle(result, "inj offset#2", ObdCode::CUSTOM_ERR_6553);
	return result;
}

/**
 * Number of injections using each injector per engine cycle
 * @see getNumberOfSparks
 */
int getNumberOfInjections(injection_mode_e mode) {
	switch (mode) {
	case IM_SIMULTANEOUS:
	case IM_SINGLE_POINT:
		return engineConfiguration->cylindersCount;
	case IM_BATCH:
		// Batch pairs each injector with the cylinder 360 degrees later in the firing order, so
		// every injector fires twice per cycle. A single cylinder has no distinct twin -
		// InjectionEvent::update() resolves secondIndex to the same injector - and FuelSchedule
		// holds one event per cylinder, so exactly one pulse is produced. #8345
		return engineConfiguration->cylindersCount == 1 ? 1 : 2;
	case IM_SEQUENTIAL:
		return 1;
	default:
		// [tag:user_facing_ini_labels] "Mode" in the Injection INI dialog.
		firmwareError(ObdCode::CUSTOM_ERR_INVALID_INJECTION_MODE, "Invalid Injection Mode: %d", mode);
		return 1;
	}
}

float getInjectionModeDurationMultiplier() {
	injection_mode_e mode = getCurrentInjectionMode();

	switch (mode) {
	case IM_SIMULTANEOUS: {
		auto cylCount = engineConfiguration->cylindersCount;

		if (cylCount == 0) {
			// we can end up here during configuration reset
			return 0;
		}

		return 1.0f / cylCount;
	}
	case IM_SEQUENTIAL:
	case IM_SINGLE_POINT:
		return 1;
	case IM_BATCH:
		// See getNumberOfInjections(): a single cylinder only gets one pulse per cycle, so halving
		// the fuel for a second pulse which never happens leaves the engine running lean. #8345
		return engineConfiguration->cylindersCount == 1 ? 1 : 0.5f;
	default:
		// [tag:user_facing_ini_labels] "Mode" in the Injection INI dialog.
		firmwareError(ObdCode::CUSTOM_ERR_INVALID_INJECTION_MODE, "Invalid Injection Mode: %d", mode);
		return 0;
	}
}

percent_t getInjectorDutyCycle(float rpm) {
	floatms_t totalInjectiorAmountPerCycle = engine->engineState.injectionDuration * getNumberOfInjections(engineConfiguration->injectionMode);
	floatms_t engineCycleDuration = getEngineCycleDuration(rpm);
	return 100 * totalInjectiorAmountPerCycle / engineCycleDuration;
}

percent_t getInjectorDutyCycleStage2(float rpm) {
	floatms_t totalInjectiorAmountPerCycle = engine->engineState.injectionDurationStage2 * getNumberOfInjections(engineConfiguration->injectionMode);
	floatms_t engineCycleDuration = getEngineCycleDuration(rpm);
	return 100 * totalInjectiorAmountPerCycle / engineCycleDuration;
}

float getCycleFuelMass(bool isCranking, float baseFuelMass) {
	if (isCranking) {
		return getCrankingFuel(baseFuelMass);
	} else {
		return getRunningFuel(baseFuelMass);
	}
}

/**
 * @returns	Mass of each individual fuel injection, in grams
 *     in case of single point injection mode the amount of fuel into all cylinders, otherwise the amount for one cylinder
 */
float getInjectionMass(float rpm) {
	ScopePerf perf(PE::GetInjectionDuration);

	// Always update base fuel - some cranking modes use it
	float baseFuelMass = getBaseFuelMass(rpm);

	bool isCranking = engine->rpmCalculator.isCranking();
	float cycleFuelMass = getCycleFuelMass(isCranking, baseFuelMass);
	efiAssert(ObdCode::CUSTOM_ERR_ASSERT, !std::isnan(cycleFuelMass), "NaN cycleFuelMass", 0);

	if (engine->module<DfcoController>()->cutFuel()) {
		// If decel fuel cut, zero out fuel
		cycleFuelMass = 0;
	}

	float durationMultiplier = getInjectionModeDurationMultiplier();
	float injectionFuelMass = cycleFuelMass * durationMultiplier;

	// Prepare injector flow rate & deadtime
	engine->module<InjectorModelPrimary>()->prepare();

	if (engineConfiguration->enableStagedInjection) {
		engine->module<InjectorModelSecondary>()->prepare();
	}

	// Extra fuel mass per injection from the selected AE implementation.
	float tpsFuelMass = 0;

	auto& ae = engine->module<TpsAccelEnrichment>();
	// Legacy units stay separate from Lua's grams-per-cycle diagnostic.
	float tpsAccelEnrich = ae->getTpsEnrichment();
	float luaAccelEnrich = ae->getLuaEnrichment();
	efiAssert(ObdCode::CUSTOM_ERR_ASSERT, !std::isnan(tpsAccelEnrich), "NaN tpsAccelEnrich", 0);
	engine->engineState.tpsAccelEnrich = tpsAccelEnrich;

	float tpsAccelPerInjection = durationMultiplier * tpsAccelEnrich;

	// Use a switch to handle all AE modes
	switch ((accel_enrichment_mode_e)engineConfiguration->accelEnrichmentMode) {
		case AE_MODE_PERCENT_ADDER:
			// Treat the tpsAccelEnrich value as a percentage
			tpsFuelMass = injectionFuelMass * tpsAccelPerInjection;
			break;

		case AE_MODE_MS_ADDER:
			// For legacy reasons, the TPS accel table is in units of milliseconds,
			// so we have to convert BACK to mass
			tpsFuelMass = engine->module<InjectorModelPrimary>()->getFuelMassForDuration(tpsAccelPerInjection);
			break;

		case AE_MODE_PREDICTIVE_MAP:
			// Do nothing here. Fuel correction has already been handled by providing a
			// corrected MAP value to the getBaseFuelMass() calculation.
			break;

		case AE_MODE_LUA:
			// [tag:lua_accel_enrichment] Convert extra cycle mass to mass per injection.
			tpsFuelMass = durationMultiplier * luaAccelEnrich;
			break;

		default:
			// [tag:user_facing_ini_labels] Match the "Accel Enrichment Mode" field label
			// in tunerstudio.template.ini so users can find the setting (#10363).
			// See error_handling.h for the diagnostic naming rule.
			criticalError("Invalid Accel Enrichment Mode: %d", engineConfiguration->accelEnrichmentMode);
			break;
	}

	return injectionFuelMass + tpsFuelMass;
}
#endif

/**
 * @brief	Initialize fuel map data structure
 * @note this method has nothing to do with fuel map VALUES - it's job
 * is to prepare the fuel map data structure for 3d interpolation
 */
void initFuelMap() {
	mapEstimationTable.initTable(config->mapEstimateTable, config->mapEstimateRpmBins, config->mapEstimateTpsBins);
}

/**
 * @brief Engine warm-up fuel correction.
 */
float getCltFuelCorrection() {
	const auto clt = Sensor::get(SensorType::Clt);

	if (!clt)
		return 1; // this error should be already reported somewhere else, let's just handle it

	return interpolate2d(clt.Value, config->cltFuelCorrBins, config->cltFuelCorr);
}

float getIatFuelCorrection() {
	const auto iat = Sensor::get(SensorType::Iat);

	if (!iat)
		return 1; // this error should be already reported somewhere else, let's just handle it

	return interpolate2d(iat.Value, config->iatFuelCorrBins, config->iatFuelCorr);
}

float getPostCrankingFuelCorrection() {
	const auto revolutionCounter = engine->rpmCalculator.getRevolutionCounterSinceStart();
	// if the engine run time is past the last bin, disable ASE in case the table is filled with values more than 1.0, helps with compatibility
	if (revolutionCounter > config->postCrankingDurationBins[efi::size(config->postCrankingDurationBins) - 1])
		return 1;

	// TODO:
	//const auto clt = Sensor::get(SensorType::Clt);
	//if (!clt)
	//	return 1; // this error should be already reported somewhere else, let's just handle it

	// post-cranking fuel enrichment.
	float postCrankingFactor = interpolate3d(
		config->postCrankingFactor,
		config->postCrankingCLTBins, Sensor::getOrZero(SensorType::Clt),
		config->postCrankingDurationBins, revolutionCounter
	);

	// for compatibility reasons, apply only if the factor is greater than unity (only allow adding fuel)
	if (postCrankingFactor < 1.0f)
		postCrankingFactor = 1.0f;

	return postCrankingFactor;
}

float getBaroCorrection() {
	if (Sensor::hasSensor(SensorType::BarometricPressure)) {
		// Default to 1atm if failed
		float pressure = Sensor::get(SensorType::BarometricPressure).value_or(STD_ATMOSPHERE);

		float correction = interpolate3d(
			config->baroCorrTable,
			config->baroCorrPressureBins, pressure,
			config->baroCorrRpmBins, Sensor::getOrZero(SensorType::Rpm)
		);

		if (std::isnan(correction) || correction < 0.01f) {
			warning(ObdCode::OBD_Barometric_Press_Circ_Range_Perf, "Invalid baro correction %f", correction);
			return 1;
		}

		return correction;
	} else {
		return 1;
	}
}

percent_t getFuelALSCorrection(float rpm) {
#if EFI_ANTILAG_SYSTEM
		if (engine->antilagController.isAntilagCondition) {
			float throttleIntent = Sensor::getOrZero(SensorType::DriverThrottleIntent);
			auto AlsFuelAdd = interpolate3d(
			config->ALSFuelAdjustment,
			config->alsFuelAdjustmentLoadBins, throttleIntent,
			config->alsFuelAdjustmentrpmBins, rpm
		);
		return AlsFuelAdd;
	} else
#endif /* EFI_ANTILAG_SYSTEM */
	{
		return 0;
	}
}

#if EFI_ENGINE_CONTROL
/**
 * @return Duration of fuel injection while craning
 */
float getCrankingFuel(float baseFuel) {
	return getCrankingFuel3(baseFuel, engine->rpmCalculator.getRevolutionCounterSinceStart());
}

/**
 * Standard cylinder air charge - 100% VE at standard temperature, grams per cylinder
 *
 * Should we bother caching 'getStandardAirCharge' result or can we afford to run the math every time we calculate fuel?
 */
float getStandardAirCharge() {
	float totalDisplacement = engineConfiguration->displacement;
	float cylDisplacement = totalDisplacement / engineConfiguration->cylindersCount;

	// Calculation of 100% VE air mass in g/cyl - 1 cylinder filling at 1.204/L
	// 101.325kpa, 20C
	return idealGasLaw(cylDisplacement, STD_ATMOSPHERE, C_K_OFFSET + STD_IAT);
}

#include "board_overrides.h"

std::optional<setup_custom_get_cylinder_fuel_trim_type> custom_board_getCylinderFuelTrim;

float getCylinderFuelTrim(size_t cylinderNumber, float rpm, float fuelLoad) {
	if (custom_board_getCylinderFuelTrim.has_value()) {
		return custom_board_getCylinderFuelTrim.value()(cylinderNumber, rpm, fuelLoad);
	}
	auto trimPercent = interpolate3d(
		config->fuelTrims[cylinderNumber].table,
		config->fuelTrimLoadBins, fuelLoad,
		config->fuelTrimRpmBins, rpm
	);

	// Convert from percent +- to multiplier
	// 5% -> 1.05
	// possible optimization: remove division by moving this scaling to TS level
	return (100 + trimPercent) / 100;
}

float getBankFuelTrim(size_t bankIndex, float rpm, float fuelLoad) {
	auto trimPercent = interpolate3d(
		config->fuelBankTrims[bankIndex].table,
		config->fuelTrimLoadBins, fuelLoad,
		config->fuelTrimRpmBins, rpm
	);

	return (100 + trimPercent) / 100;
}

static Hysteresis stage2Hysteresis;

float getStage2InjectionFraction(float rpm, float load) {
	if (!engineConfiguration->enableStagedInjection) {
		return 0;
	}

	float frac = 0.01f * interpolate3d(
		config->injectorStagingTable,
		config->injectorStagingLoadBins, load,
		config->injectorStagingRpmBins, rpm
	);

	// don't allow very small fraction, with some hysteresis
	if (!stage2Hysteresis.test(frac, 0.1f, 0.03f)) {
		return 0;
	}

	// Clamp to 90%
	if (frac > 0.9f) {
		frac = 0.9f;
	}

	return frac;
}

#endif
#endif
