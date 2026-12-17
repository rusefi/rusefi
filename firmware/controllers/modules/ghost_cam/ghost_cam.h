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
 */

#pragma once

#include "ghost_cam_state_generated.h"

class GhostCam : public ghost_cam_state_s, public EngineModule {
public:
	using interface_t = GhostCam;

	void setDefaultConfiguration() override;
	void onSlowCallback() override;
	void onEngineStop() override;

	bool isActive() const { return isGhostCamActive; }
};
