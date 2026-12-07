/**
* @file    alternator_controller.h
 * @brief   alternator controller
 *
 * @date Apr 6, 2014
 * @author Dmitry Sidin
 * @author Andrey Belomutskiy, (c) 2012-2020
 *
 */

#pragma once

#include "engine_module.h"
#include "closed_loop_controller.h"
#include "engine_configuration.h"
#include "pwm_generator_logic.h"

void initAlternatorCtrl();

class AlternatorController : public EngineModule, public ClosedLoopController<float, percent_t> {
public:
	AlternatorController();

	// EngineModule implementation
	void onFastCallback() override;
	void onConfigurationChange(engine_configuration_s const* previousConfiguration) override;
	// public only for tests on test_alternator_voltage_target_set_point.cpp
	expected<float> getSetpoint() override;
	expected<float> observePlant() override;
	expected<percent_t> getOpenLoop(float target) override;
	expected<percent_t> getClosedLoop(float setpoint, float observation) override;
	void setOutput(expected<percent_t> outputValue) override;

	// starts the PWM once pin and frequency allow it, later applies frequency changes
	void startOrUpdatePwm(bool isFrequencyChanged);
	bool isPwmStarted() const;
	float getPwmFrequencyHz() const { return m_pwm.getFrequencyHz(); }
private:
	Pid alternatorPid;
	SimplePwm m_pwm;
	// pin the PWM driver was started on, meaningful once isPwmStarted()
	brain_pin_e m_pwmStartPin = Gpio::Unassigned;
};