/*
 * @file tachometer.h
 *
 * @date Aug 18, 2015
 * @author Andrey Belomutskiy, (c) 2012-2020
 */

#pragma once

#include "pwm_generator_logic.h"


class TachometerModule : public EngineModule {
public:
    void init();
    void onFastCallback() override;
    void onConfigurationChange(engine_configuration_s const* previousConfiguration) override;
    bool isPwmStarted() const { return m_pwm.isStarted(); }
private:
    // starts the PWM once a pin is configured; runs on ECU start and on every configuration change
    void startOrUpdatePwm();

    // onFastCallback() gates everything on this flag, so it has to start false rather than
    // depend on the instance being zero initialized at file scope
    bool tachHasInit = false;
    ConfigurablePwm m_pwm{"tach"};
};