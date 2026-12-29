/*
 * @file launch_control.cpp
 *
 *  @date 10. sep. 2019
 *      Author: Ola Ruud
 *      Rework: Patryk Chmura
 */

#include "pch.h"

#if EFI_LAUNCH_CONTROL
#include "boost_control.h"
#include "launch_control.h"
#include "engine_state.h"
#include "tinymt32.h" // TL,DR: basic implementation of 'random'
#include "gppwm_channel_reader.h"

/**
 * We can have active condition from switch or from clutch.
 * In case we are dependent on VSS we just return true.
 */
bool LaunchControlBase::isInsideSwitchCondition() {
	isSwitchActivated = engineConfiguration->launchActivationMode == SWITCH_INPUT_LAUNCH;
	const bool isClutchUpActivated = engineConfiguration->launchActivationMode == CLUTCH_UP_INPUT_LAUNCH;
	isClutchActivated = engineConfiguration->launchActivationMode == CLUTCH_INPUT_LAUNCH || isClutchUpActivated;
	isBrakePedalActivated = engineConfiguration->launchActivationMode == STOP_INPUT_LAUNCH;

	if (isSwitchActivated) {
#if !EFI_SIMULATOR
		if (isBrainPinValid(engineConfiguration->launchActivatePin)) {
			launchActivatePinState = efiReadPin(engineConfiguration->launchActivatePin, engineConfiguration->launchActivatePinMode);
		}
#endif // EFI_PROD_CODE
		return launchActivatePinState;
	} else if (isClutchUpActivated) {
		// The switch is active with the pedal released, so launch needs it inactive. Without a pin
		// it would always read inactive and keep launch armed.
		return isBrainPinValid(engineConfiguration->clutchUpPin) && !getClutchUpState();
	} else if (isClutchActivated) {
		return getClutchDownState();
	} else if (isBrakePedalActivated) {
		return getBrakePedalState();
	} else if (engineConfiguration->launchActivationMode == LUA_LAUNCH) {
		return luaLaunchState;
	} else {
		// ALWAYS_ACTIVE_LAUNCH
		return true;
	}
}

/**
 * Returns True when Vehicle speed ALLOWS launch control
 */
bool LaunchControlBase::isInsideSpeedCondition() const {
	if (engineConfiguration->launchSpeedThreshold == 0) {
		return true; // allow launch, speed does not matter
	}

	auto speed = Sensor::get(SensorType::VehicleSpeed);
	return speed.Valid && engineConfiguration->launchSpeedThreshold > speed.Value;
}

/**
 * Returns false if TPS is invalid or TPS > preset threshold
 */
bool LaunchControlBase::isInsideTpsCondition() const {
	auto tps = Sensor::get(SensorType::DriverThrottleIntent);

	// Disallow launch without valid TPS
	if (!tps.Valid) {
		return false;
	}

    // todo: should this be 'launchTpsThreshold <= tps.Value' so that nicely calibrated TPS of zero does not prevent launch?
	return engineConfiguration->launchTpsThreshold < tps.Value;
}

LaunchCondition LaunchControlBase::calculateRPMLaunchCondition(const float rpm) {
	if ((engineConfiguration->launchActivationMode == SWITCH_INPUT_LAUNCH)
		&& (engineConfiguration->torqueReductionActivationMode == LAUNCH_BUTTON)
		&& engineConfiguration->torqueReductionEnabled
		&& !engineConfiguration->torqueReductionAutomatic
		&& (engineConfiguration->torqueReductionArmingRpm <= rpm)
	) {
		// We need perform Shift Torque Reduction stuff (see
		// https://github.com/rusefi/rusefi/issues/5608#issuecomment-2391500472 and
		// https://github.com/rusefi/rusefi/issues/5608#issuecomment-2391772899 for details)
		return LaunchCondition::NotMet;
	}

	const int launchRpm = engineConfiguration->launchRpm;
	const int preLaunchRpm = launchRpm - engineConfiguration->launchRpmWindow;
	if (rpm < preLaunchRpm) {
		return LaunchCondition::NotMet;
	} else if (launchRpm <= rpm) {
		return LaunchCondition::Launch;
	} else {
		return LaunchCondition::PreLaunch;
	}
}

LaunchCondition LaunchControlBase::calculateLaunchCondition(const float rpm) {
	const LaunchCondition currentRpmLaunchCondition = calculateRPMLaunchCondition(rpm);

	const bool rawSwitchCondition = isInsideSwitchCondition();
	if (engineConfiguration->launchRpmThreshold > 0) {
		if (!rawSwitchCondition) {
			isLaunchLatched = false;
		} else if (!activateSwitchCondition) {
			isLaunchLatched = (rpm <= engineConfiguration->launchRpmThreshold);
		}
	} else {
		isLaunchLatched = rawSwitchCondition;
	}
	activateSwitchCondition = rawSwitchCondition;

	rpmLaunchCondition = (currentRpmLaunchCondition == LaunchCondition::Launch);
	rpmPreLaunchCondition = (currentRpmLaunchCondition == LaunchCondition::PreLaunch);
	speedCondition = isInsideSpeedCondition();
	tpsCondition = isInsideTpsCondition();

	if(speedCondition && isLaunchLatched && tpsCondition) {
		return currentRpmLaunchCondition;
	} else {
		return LaunchCondition::NotMet;
	}
}

bool LaunchControlBase::ownsSharedTrigger() const {
	// SWITCH_INPUT_LAUNCH + LAUNCH_BUTTON already has its own RPM-based guard in
	// calculateRPMLaunchCondition() that doesn't touch the latch, so it's excluded here.
	const auto launchMode = engineConfiguration->launchActivationMode;
	const bool shiftOnClutchDown = engineConfiguration->torqueReductionActivationMode == TORQUE_REDUCTION_CLUTCH_DOWN_SWITCH;
	const bool shiftOnClutchUp = engineConfiguration->torqueReductionActivationMode == TORQUE_REDUCTION_CLUTCH_UP_SWITCH;
	// Both switches are on the same pedal: a pressed pedal also releases the clutch-up switch.
	const bool sameTrigger =
		(launchMode == CLUTCH_INPUT_LAUNCH && shiftOnClutchDown)
		|| (launchMode == CLUTCH_UP_INPUT_LAUNCH && (shiftOnClutchDown || shiftOnClutchUp));

	return sameTrigger
		&& engineConfiguration->launchControlEnabled
		&& engineConfiguration->launchRpmThreshold > 0
		&& isLaunchLatched;
}

LaunchControlBase::LaunchControlBase() {
	launchActivatePinState = false;
	isPreLaunchCondition = false;
	isLaunchCondition = false;
}

float LaunchControlBase::getFuelCoefficient() const {
    return 1 + (isLaunchCondition && engineConfiguration->launchControlEnabled ? engineConfiguration->launchFuelAdderPercent / 100.0f : 0);
}

void LaunchControlBase::update() {
	if (!engineConfiguration->launchControlEnabled) {
		isLaunchCondition = false;
		isPreLaunchCondition = false;
		isLaunchLatched = false;
		activateSwitchCondition = false;
		sparkSkipRatio = 0;
		return;
	}

	const float rpm = Sensor::getOrZero(SensorType::Rpm);
	const LaunchCondition launchCondition = calculateLaunchCondition(rpm);
	isLaunchCondition = (launchCondition == LaunchCondition::Launch);
	isPreLaunchCondition = (launchCondition == LaunchCondition::PreLaunch);

	//and still recalculate in case user changed the values
	retardThresholdRpm = engineConfiguration->launchRpm;

	sparkSkipRatio = calculateSparkSkipRatio(rpm);
}

bool LaunchControlBase::isLaunchRpmRetardCondition() const {
	return isLaunchCondition && engineConfiguration->launchControlEnabled && (retardThresholdRpm < Sensor::getOrZero(SensorType::Rpm));
}

bool LaunchControlBase::isLaunchOrPreLaunchCondition() const {
	return engineConfiguration->launchControlEnabled && (isLaunchCondition || isPreLaunchCondition);
}

bool LaunchControlBase::isLaunchSparkRpmRetardCondition() const {
	return isLaunchRpmRetardCondition() && engineConfiguration->launchSparkCutEnable;
}

bool LaunchControlBase::isLaunchFuelRpmRetardCondition() const {
	return isLaunchRpmRetardCondition() && engineConfiguration->launchFuelCutEnable;
}

float LaunchControlBase::calculateSparkSkipRatio(const float rpm) const {
	float result = 0.0f;
	if (engineConfiguration->launchControlEnabled && engineConfiguration->launchSparkCutEnable) {
		if (isLaunchCondition) {
			result = 1.0f;
		} else if (isPreLaunchCondition) {
			const int launchRpm = engineConfiguration->launchRpm;
			const int sparkSkipStartRpm = launchRpm - engineConfiguration->launchRpmWindow;
			if (sparkSkipStartRpm <= rpm) {
				const float initialIgnitionCutRatio = engineConfiguration->initialIgnitionCutPercent / 100.0f;
				const int sparkSkipEndRpm = launchRpm - engineConfiguration->launchCorrectionsEndRpm;
				const float finalIgnitionCutRatio = engineConfiguration->finalIgnitionCutPercentBeforeLaunch / 100.0f;
				result = interpolateClamped(sparkSkipStartRpm, initialIgnitionCutRatio, sparkSkipEndRpm, finalIgnitionCutRatio, rpm);
			}
		}
	}
	return result;
}

SoftSparkLimiter::SoftSparkLimiter(const bool p_allowHardCut)
	: allowHardCut(p_allowHardCut) {
#if EFI_UNIT_TEST
    initLaunchControl();
#endif // EFI_UNIT_TEST
}

void SoftSparkLimiter::updateTargetSkipRatio(
	const float luaSparkSkip,
	const float tractionControlSparkSkip,
	const float launchOrShiftTorqueReductionControllerSparkSkipRatio
) {
	targetSkipRatio = luaSparkSkip;
	if (engineConfiguration->useHardSkipInTraction) {
		if (allowHardCut) {
			targetSkipRatio += tractionControlSparkSkip / 100.0f;
		}
	} else if (!allowHardCut) {
		targetSkipRatio += tractionControlSparkSkip / 100.0f;
	}

	if (allowHardCut) {
		/*
		 * We are applying launch controller spark skip ratio only for hard skip limiter (see
		 * https://github.com/rusefi/rusefi/issues/6566#issuecomment-2153149902).
		 */
		targetSkipRatio += launchOrShiftTorqueReductionControllerSparkSkipRatio;
	}
}

static tinymt32_t tinymt;

bool SoftSparkLimiter::shouldSkip()  {
	if (targetSkipRatio == 0 || (!allowHardCut && wasJustSkipped)) {
		wasJustSkipped = false;
		return false;
	}

	float random = tinymt32_generate_float(&tinymt);
	wasJustSkipped = random < (allowHardCut ? 1 : 2) * targetSkipRatio;
	return wasJustSkipped;
}

void initLaunchControl() {
    tinymt32_init(&tinymt, 1345135);
}

#endif /* EFI_LAUNCH_CONTROL */
