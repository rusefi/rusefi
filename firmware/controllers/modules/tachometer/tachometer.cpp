/*
 * @file tachometer.cpp
 * @brief This is about driving external analog tachometers
 *
 * This implementation produces one pulse per engine cycle
 *
 * @date Aug 18, 2015
 * @author Andrey Belomutskiy, (c) 2012-2020
 */

#include "pch.h"

#include "tachometer.h"

static float tachFreq;
static float duty;

#if EFI_UNIT_TEST
float getTachFreq() {
	return tachFreq;
}

float getTachDuty() {
	return duty;
}
#endif


void TachometerModule::onFastCallback() {
	// Only do anything if tach enabled
	if (!tachHasInit) {
		return;
	}

	// How many tach pulse periods do we have?
	float periods = engineConfiguration->tachPulsePerRev;

	if (periods == 0 || periods > 10) {
		firmwareError(ObdCode::CUSTOM_ERR_6709, "Invalid tachometer pulse per rev: %.2f", periods);
		tachHasInit = false; // disable until nex fw init to avoid spamming the output
		return;
	}

	// What is the angle per tach output period?
	float cycleTimeMs = 60000.0f / Sensor::getOrZero(SensorType::Rpm);
	float periodTimeMs = cycleTimeMs / periods;
	tachFreq = 1000.0f / periodTimeMs;

	if (engineConfiguration->tachPulseDurationAsDutyCycle) {
		// Simple case - duty explicitly set
		duty = engineConfiguration->tachPulseDuractionMs;
	} else {
		// Constant high-time mode - compute the correct duty cycle
		duty = engineConfiguration->tachPulseDuractionMs / periodTimeMs;
	}

	// In case Freq is under 1Hz, we stop pwm to avoid warnings!
	if (tachFreq < 1) {
		tachFreq = NAN;
	}

	m_pwm.setSimplePwmDutyCycle(duty);
	m_pwm.setFrequency(tachFreq);
}

void TachometerModule::startOrUpdatePwm() {
	// NAN: the PWM starts paused, onFastCallback() owns frequency and duty cycle
	m_pwm.startOrUpdate("Tachometer",
				&engine->scheduler,
				&enginePins.tachOut,
				engineConfiguration->tachOutputPin,
				NAN);

	tachHasInit = m_pwm.isStarted() && !m_pwm.isHeldOff();
}

void TachometerModule::init() {
	startOrUpdatePwm();
}

void TachometerModule::onConfigurationChange(engine_configuration_s const* /*previousConfiguration*/) {
	startOrUpdatePwm();
}
