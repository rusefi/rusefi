//
// Created by kifir on 9/27/24.
//

#include "pch.h"

#if EFI_LAUNCH_CONTROL
#include "shift_torque_reduction_controller.h"
#include "boost_control.h"
#include "launch_control.h"
#include "advance_map.h"
#include "engine_state.h"
#include "advance_map.h"
#include "tinymt32.h"
#include "gppwm_channel_reader.h"

void ShiftTorqueReductionController::update() {
    if (engineConfiguration->torqueReductionAutomatic) {
        // Clear manual trigger, arming and table indicators when switching modes.
        static_cast<shift_torque_reduction_state_s&>(*this) = {};
#if EFI_ENGINE_CONTROL && (EFI_CAN_SUPPORT || EFI_UNIT_TEST)
        if (engineConfiguration->torqueReductionEnabled) {
            const auto target = engine->module<Purple8hpGateway>()->getTargetSparkEfficiency();
            if (target) {
                m_tcuTargetEfficiency = target.Value;
                isFlatShiftConditionSatisfied = true;
            }
        }
#endif
        return;
    }

    if (engineConfiguration->torqueReductionEnabled) {
        updateTriggerPinState();
        updateTimeConditionSatisfied();
        updateRpmConditionSatisfied();
        updateAppConditionSatisfied();

        isFlatShiftConditionSatisfied = torqueReductionTriggerPinState && isTimeConditionSatisfied
            && isRpmConditionSatisfied && isAppConditionSatisfied && !engine->launchController.ownsSharedTrigger();
    }
}

float ShiftTorqueReductionController::getSparkSkipRatio() {
    if (engineConfiguration->torqueReductionAutomatic) {
        return 0;
    }

    float result = 0.0f;
    auto torqueReductionXAxis = readGppwmChannel(config->torqueReductionCutXaxis);
    trqRedCutXaxisValue = static_cast<int16_t>(torqueReductionXAxis.value_or(0));
    int8_t currentGear = static_cast<int8_t>(Sensor::getOrZero(SensorType::DetectedGear));

    if (engineConfiguration->torqueReductionEnabled && isFlatShiftConditionSatisfied && torqueReductionXAxis) {
        result =  interpolate3d(
                config->torqueReductionIgnitionCutTable,
                config->torqueReductionCutGearBins, currentGear,
                config->torqueReductionCutXBins, torqueReductionXAxis.Value
            ) / 100.0f;
    }
    return result;
}

void ShiftTorqueReductionController::updateTriggerPinState() {
    switch (engineConfiguration->torqueReductionActivationMode) {
        case TORQUE_REDUCTION_BUTTON: {
            updateTriggerPinState(
                engineConfiguration->torqueReductionTriggerPin,
                engineConfiguration->torqueReductionTriggerPinMode,
                /*invertPhysicalPin*/false,
                engine->engineState.lua.torqueReductionState
            );
            break;
        }
        case LAUNCH_BUTTON: {
            updateTriggerPinState(
                engineConfiguration->launchActivatePin,
                engineConfiguration->launchActivatePinMode,
                /*invertPhysicalPin*/false,
                false
            );
            break;
        }
        case TORQUE_REDUCTION_CLUTCH_DOWN_SWITCH: {
            updateTriggerPinState(
                engineConfiguration->clutchDownPin,
                engineConfiguration->clutchDownPinMode,
                /*invertPhysicalPin*/false,
                engine->engineState.lua.clutchDownState
            );
            break;
        }
        case TORQUE_REDUCTION_CLUTCH_UP_SWITCH: {
            updateTriggerPinState(
                engineConfiguration->clutchUpPin,
                engineConfiguration->clutchUpPinMode,
                /*invertPhysicalPin*/true,
                engine->engineState.lua.clutchUpState
            );
            break;
        }
        default: {
            break; // we shouldn't be here!
        }
    }
}

static bool isShiftTorqueBelowTemperatureThreshold() {
  if (engineConfiguration->torqueReductionActivationTemperature == 0) {
    return false;
  }
  return Sensor::getOrZero(SensorType::Clt) < engineConfiguration->torqueReductionActivationTemperature;
}

// todo: rename method since we now check temperature not just pin state
void ShiftTorqueReductionController::updateTriggerPinState(
    const switch_input_pin_e pin,
    const pin_input_mode_e mode,
    const bool invertPhysicalPin,
    const bool invalidPinState
) {
  if (!torqueReductionTriggerPinState) {
    isBelowTemperatureThreshold = isShiftTorqueBelowTemperatureThreshold();
    if (isBelowTemperatureThreshold) {
        // disable by not even reading control pin below threshold temperature, unless already active
      return;
    }
  }

#if !EFI_SIMULATOR
    isTorqueReductionTriggerPinValid = isBrainPinValid(pin);
    const bool previousTorqueReductionTriggerPinState = torqueReductionTriggerPinState;
    if (isTorqueReductionTriggerPinValid) {
        torqueReductionTriggerPinState = efiReadPin(pin, mode) ^ invertPhysicalPin;
    } else {
        torqueReductionTriggerPinState = invalidPinState;
    }
    if (!previousTorqueReductionTriggerPinState && torqueReductionTriggerPinState) {
    m_pinTriggeredTimer.reset();
    }
#else
  UNUSED(pin);UNUSED(mode);UNUSED(invertPhysicalPin);UNUSED(invalidPinState);
#endif // !EFI_SIMULATOR
}

void ShiftTorqueReductionController::updateTimeConditionSatisfied() {
    auto torqueReductionTimeXaxis = readGppwmChannel(config->torqueReductionTimeXaxis);
    trqRedTimeXaxisValue = static_cast<int16_t>(torqueReductionTimeXaxis.value_or(0));
    if (!torqueReductionTimeXaxis) {
        isTimeConditionSatisfied = torqueReductionTriggerPinState && !engineConfiguration->limitTorqueReductionTime;
        return;
    }
    int8_t currentGear = static_cast<int8_t>(Sensor::getOrZero(SensorType::DetectedGear));

    auto torqueReductionTime = interpolate3d(
        config->torqueReductionTimeTable,
        config->torqueReductionTimeGearBins, currentGear,
        config->torqueReductionTimeXBins, torqueReductionTimeXaxis.Value
    );

    isTimeConditionSatisfied = torqueReductionTriggerPinState
        ? !engineConfiguration->limitTorqueReductionTime ||
            ((0.0f < torqueReductionTime)
                && !m_pinTriggeredTimer.hasElapsedMs(torqueReductionTime)
            )
        : false;
}

void ShiftTorqueReductionController::updateRpmConditionSatisfied() {
    const float currentRpm = Sensor::getOrZero(SensorType::Rpm);
    isRpmConditionSatisfied = (engineConfiguration->torqueReductionArmingRpm <= currentRpm);
}

void ShiftTorqueReductionController::updateAppConditionSatisfied() {
    const SensorResult currentApp = Sensor::get(SensorType::DriverThrottleIntent);

    if (currentApp.Valid) {
        isAppConditionSatisfied = (engineConfiguration->torqueReductionArmingApp <= currentApp.Value);
    } else {
        isAppConditionSatisfied = false;
    }
}

static angle_t applySparkEfficiency(float target, angle_t baseAdvance, angle_t correctedAdvance) {
    const angle_t retard = interpolate2d(target, config->targetSparkEfficiencyBins, config->targetSparkEfficiencyRetard);
    const float rpm = Sensor::getOrZero(SensorType::Rpm);
    const angle_t minAdvance = interpolate2d(rpm, config->shiftMinAdvanceRpmBins, config->shiftMinAdvance);
    return std::max(minAdvance, std::min(correctedAdvance, baseAdvance - retard));
}

angle_t ShiftTorqueReductionController::getTorqueReductionIgnitionRetard(angle_t baseAdvance, angle_t correctedAdvance) {
    if (!engineConfiguration->torqueReductionEnabled || !isFlatShiftConditionSatisfied) {
        return correctedAdvance;
    }

    if (engineConfiguration->torqueReductionAutomatic) {
        return applySparkEfficiency(m_tcuTargetEfficiency, baseAdvance, correctedAdvance);
    }

    auto torqueReductionXAxis = readGppwmChannel(config->torqueReductionIgnitionRetardXaxis);
    trqRedIgnRetXaxisValue = static_cast<int16_t>(torqueReductionXAxis.value_or(0));
    if (!torqueReductionXAxis) {
        return correctedAdvance;
    }

    const auto currentGear = static_cast<int8_t>(Sensor::getOrZero(SensorType::DetectedGear));
    const auto lookup = [&](const auto& table) {
        return interpolate3d(table,
            config->torqueReductionIgnitionRetardGearBins, currentGear,
            config->torqueReductionIgnitionRetardXBins, torqueReductionXAxis.Value);
    };

    switch (config->torqueReductionIgnitionMode) {
        case TorqueReductionIgnitionMode::FixedAdvance:
            return lookup(config->torqueReductionIgnitionRetardTable);
        case TorqueReductionIgnitionMode::Retard:
            return std::min(correctedAdvance, baseAdvance - lookup(config->torqueReductionIgnitionRetardTable));
        case TorqueReductionIgnitionMode::TargetSparkEfficiency:
            return applySparkEfficiency(lookup(config->torqueReductionTargetEfficiencyTable), baseAdvance, correctedAdvance);
        default:
            return correctedAdvance;
    }
}

#endif // EFI_LAUNCH_CONTROL
