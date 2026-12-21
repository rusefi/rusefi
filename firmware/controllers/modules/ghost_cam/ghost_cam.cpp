/*
 * @file ghost_cam.cpp
 *
 * See ghost_cam.h for the feature overview.
 */

#include "pch.h"
#include "ghost_cam.h"
#include "engine_state_machine.h"
#include "io_pins.h"

void GhostCam::setDefaultConfiguration() {
	engineConfiguration->ghostCamEnabled = false;
	engineConfiguration->ghostCamActivatePin = Gpio::Unassigned;
	engineConfiguration->ghostCamActivatePinMode = PI_DEFAULT;
	engineConfiguration->ghostCamCltMin = 60;
	engineConfiguration->ghostCamIdleBaseDuty = 60;
	engineConfiguration->ghostCamIdleRpm = 1100;
	engineConfiguration->ghostCamTargetAfr = 17.0f;
	engineConfiguration->ghostCamIntakeCamAngle = -5;
	engineConfiguration->ghostCamExhaustCamAngle = 0;
	engineConfiguration->ghostCamTimingPid.pFactor = 0.5f;
	engineConfiguration->ghostCamTimingPid.iFactor = 0;
	engineConfiguration->ghostCamTimingPid.dFactor = 0.0005f;
	engineConfiguration->ghostCamTimingPid.offset = 0;
	engineConfiguration->ghostCamTimingPid.periodMs = 0;
	engineConfiguration->ghostCamTimingPid.minValue = -16;
	engineConfiguration->ghostCamTimingPid.maxValue = 10;
}

void GhostCam::onEngineStop() {
	isGhostCamActive = false;
	ghostCamSwitchState = false;
}

void GhostCam::onSlowCallback() {
#if EFI_GPIO_HARDWARE
	ghostCamSwitchState = isBrainPinValid(engineConfiguration->ghostCamActivatePin)
		&& efiReadPin(engineConfiguration->ghostCamActivatePin, engineConfiguration->ghostCamActivatePinMode);
#else
	ghostCamSwitchState = false;
#endif // EFI_GPIO_HARDWARE

	// Idle-only overlay on top of the engine state machine; any other state kills it immediately.
	if (!engineConfiguration->ghostCamEnabled
		|| !engineConfiguration->useEngineStateMachine
		|| !engine->module<EngineStateMachine>().unmock().engineSmIsIdle) {
		isGhostCamActive = false;
		return;
	}

	auto clt = Sensor::get(SensorType::Clt);
	if (clt && clt.Value < static_cast<float>(engineConfiguration->ghostCamCltMin)) {
		isGhostCamActive = false;
		return;
	}

	// Activation is the hardware switch OR the Lua trigger (setGhostCamTrigger).
	isGhostCamActive = ghostCamSwitchState || luaGhostCamState;
}
