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
	engineConfiguration->ghostCamRandomRpm = 80;
	engineConfiguration->ghostCamRandomTiming = 4;
	engineConfiguration->ghostCamRandomPeriod = 400;
}

void GhostCam::clearWander() {
	ghostCamRpmOffset = 0;
	ghostCamTimingOffset = 0;
	m_wanderHoldMs = 0;
}

float GhostCam::randomSigned() {
	return 2 * tinymt32_generate_float(&m_random) - 1;
}

// The offsets are held for a random time rather than re-drawn on every tick: per-tick noise would
// average out long before the engine reacts, while holds comparable to the hunting period shift
// both when the next "thump" happens and how strong it is.
void GhostCam::onFastCallback() {
	if (!isGhostCamActive) {
		clearWander();
		return;
	}

	if (m_wanderHoldMs > 0 && !m_wanderTimer.hasElapsedMs(m_wanderHoldMs)) {
		return;
	}

	if (!m_isRandomSeeded) {
		// The sequence continues across activations, so the lope never replays from its start.
		tinymt32_init(&m_random, 0x6C07E);
		m_isRandomSeeded = true;
	}

	m_wanderTimer.reset();
	// 25%..100% of the configured period, never shorter than one fast callback
	float holdFraction = 0.25f + 0.75f * tinymt32_generate_float(&m_random);
	m_wanderHoldMs = std::max<float>(FAST_CALLBACK_PERIOD_MS, holdFraction * engineConfiguration->ghostCamRandomPeriod);
	ghostCamRpmOffset = static_cast<int16_t>(engineConfiguration->ghostCamRandomRpm * randomSigned());
	ghostCamTimingOffset = engineConfiguration->ghostCamRandomTiming * randomSigned();
}

void GhostCam::onEngineStop() {
	clearWander();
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
