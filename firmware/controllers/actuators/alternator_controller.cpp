/**
 * @file    alternator_controller.cpp
 * @brief   alternator controller - some newer vehicles control alternator with ECU
 *
 * @date Apr 6, 2014
 * @author Dmitry Sidin
 * @author Andrey Belomutskiy, (c) 2012-2020
 */

#include "pch.h"

#if EFI_ALTERNATOR_CONTROL
#include "alternator_controller.h"
#include "efi_pid.h"
#include "local_version_holder.h"
#include "periodic_task.h"

#if defined(HAS_OS_ACCESS)
#error "Unexpected OS ACCESS HERE"
#endif /* HAS_OS_ACCESS */

AlternatorController::AlternatorController() : m_pwm("alt") {
	alternatorPid.initPidClass(&engineConfiguration->alternatorControl);
}

void AlternatorController::onFastCallback() {
	if (!isBrainPinValid(engineConfiguration->alternatorControlPin)) {
		return;
	}

	// this block could be executed even in on/off alternator control mode
	// but at least we would reflect latest state
#if EFI_TUNER_STUDIO
	alternatorPid.postState(engine->outputChannels.alternatorStatus);
#endif /* EFI_TUNER_STUDIO */

	update();
}

expected<float> AlternatorController::getSetpoint() {
	const float rpm = Sensor::getOrZero(SensorType::Rpm);
	bool alternatorShouldBeEnabledAtCurrentRpm = rpm > engineConfiguration->cranking.rpm;

	if (!engineConfiguration->isAlternatorControlEnabled || !alternatorShouldBeEnabledAtCurrentRpm) {
		return unexpected;
	}

	const float load = getEngineState()->fuelingLoad;
	return interpolate3d(
		config->alternatorVoltageTargetTable,
		config->alternatorVoltageTargetLoadBins, load,
		config->alternatorVoltageTargetRpmBins, rpm
	);
}

expected<float> AlternatorController::observePlant() {
	return Sensor::get(SensorType::BatteryVoltage);
}

expected<percent_t> AlternatorController::getOpenLoop(float /*target*/) {
	// see "idle air Bump for AC" comment
	return engine->module<AcController>().unmock().acButtonState ? engineConfiguration->acRelayAlternatorDutyAdder : 0;
}

expected<percent_t> AlternatorController::getClosedLoop(float setpoint, float observation) {
		alternatorPid.iTermMin = engineConfiguration->alternator_iTermMin;
		alternatorPid.iTermMax = engineConfiguration->alternator_iTermMax;
	return alternatorPid.getOutput(setpoint, observation, FAST_CALLBACK_PERIOD_MS / 1000.0f);
}

void AlternatorController::setOutput(expected<percent_t> outputValue) {
	// a gpio chip PWM channel stays bound to the pad it was started on, see startOrUpdatePwm()
	bool isBoundToOtherPin = m_pwm.hardPwm != nullptr && engineConfiguration->alternatorControlPin != m_pwmStartPin;

	if (outputValue && !isBoundToOtherPin) {
		m_pwm.setSimplePwmDutyCycle(PERCENT_TO_DUTY(outputValue.Value));
	} else {
		// Shut off output if not needed
		alternatorPid.reset();
		m_pwm.setSimplePwmDutyCycle(0);
	}
}

bool AlternatorController::isPwmStarted() const {
	// hardware PWM never gets an executor, software PWM never gets a hardware channel
	return m_pwm.hardPwm != nullptr || m_pwm.m_executor != nullptr;
}

/**
 * Runs on ECU start and on every configuration change, after output pins are registered.
 * The PWM driver cannot be torn down, so it is started the first time a pin and a usable frequency
 * are both configured and then kept: it drives enginePins.alternatorPin, which follows the
 * configured pin on its own.
 */
void AlternatorController::startOrUpdatePwm(bool isFrequencyChanged) {
	bool hasPin = isBrainPinValid(engineConfiguration->alternatorControlPin);
	float frequency = engineConfiguration->alternatorPwmFrequency;

	if (!isPwmStarted()) {
		// startSimplePwm() rejects anything below 1 Hz with a warning, wait for a usable frequency
		if (hasPin && frequency >= 1) {
			m_pwmStartPin = engineConfiguration->alternatorControlPin;
			startSimplePwm(&m_pwm,
					"Alternator control",
					&engine->scheduler,
					&enginePins.alternatorPin,
					frequency, 0);
		}
		return;
	}

	if (!hasPin) {
		// onFastCallback() no longer updates the output: do not leave the last duty cycle behind,
		// which matters for an external gpio chip channel that keeps running without the pin
		alternatorPid.reset();
		m_pwm.setSimplePwmDutyCycle(0);
		return;
	}

	if (m_pwm.hardPwm != nullptr && engineConfiguration->alternatorControlPin != m_pwmStartPin) {
		// the chip channel cannot be released or moved: setOutput() holds it off until restart
		warning(ObdCode::CUSTOM_ERR_PWM_STATE_ASSERT, "alternator pin change needs ECU restart");
		m_pwm.setSimplePwmDutyCycle(0);
		return;
	}

	if (isFrequencyChanged) {
		// software PWM pauses on NAN, see PwmConfig::setFrequency
		if (!m_pwm.setFrequency(frequency >= 1 ? frequency : NAN)) {
			warning(ObdCode::CUSTOM_OBD_LOW_FREQUENCY, "alternator PWM cannot do %.0f Hz", frequency);
		}
	}
}

void AlternatorController::onConfigurationChange(engine_configuration_s const * previousConfiguration) {
	if(!alternatorPid.isSame(&previousConfiguration->alternatorControl)) {
		alternatorPid.reset();
	}
	startOrUpdatePwm(previousConfiguration->alternatorPwmFrequency != engineConfiguration->alternatorPwmFrequency);
}

void initAlternatorCtrl() {
	engine->module<AlternatorController>()->startOrUpdatePwm(false);
}

#endif /* EFI_ALTERNATOR_CONTROL */
