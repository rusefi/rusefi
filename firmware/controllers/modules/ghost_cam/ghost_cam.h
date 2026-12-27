/*
 * @file ghost_cam.h
 *
 * Ghost Cam: a manually activated (switch pin or Lua) idle "lope" effect. While the engine state machine
 * reports Idle, the CLT gate is met and the switch or Lua trigger is asserted, consumers override:
 *  - VVT intake/exhaust targets (cam overlap is the primary lope mechanism),
 *  - target AFR (short term trim stays active and chases it),
 *  - idle RPM target and open-loop idle valve position,
 *  - the idle ignition timing PID gains.
 * Overrides are instant; there is no blend.
 *
 * A closed loop hunting around fixed targets settles into a metronome-like limit cycle, which does not
 * sound like a real cam. While active, a random RPM target offset and a random ignition timing offset are
 * therefore re-drawn at random intervals, see ghostCamRandomRpm, ghostCamRandomTiming and ghostCamRandomPeriod.
 */

#pragma once

#include "ghost_cam_state_generated.h"
#include "tinymt32.h"

class GhostCam : public ghost_cam_state_s, public EngineModule {
public:
	using interface_t = GhostCam;

	void setDefaultConfiguration() override;
	void onSlowCallback() override;
	void onFastCallback() override;
	void onEngineStop() override;

	bool isActive() const { return isGhostCamActive; }

	// Random wander, both are zero while Ghost Cam is not active.
	float getRpmOffset() const { return ghostCamRpmOffset; }
	float getTimingOffset() const { return ghostCamTimingOffset; }

private:
	void clearWander();
	// uniform in [-1, 1)
	float randomSigned();

	tinymt32_t m_random;
	bool m_isRandomSeeded = false;
	Timer m_wanderTimer;
	// zero means "draw new offsets on the next fast callback"
	float m_wanderHoldMs = 0;
};
