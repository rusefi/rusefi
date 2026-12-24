/**
 * @file dfco.h
 */

#pragma once
#include "engine_module.h"
#include <rusefi/timer.h>
#include "hysteresis.h"

class EngineStateMachine;

// DFCO = deceleration fuel cut off, ie, save gas when your foot is off the pedal
class DfcoController : public EngineModule {
public:
	void update();

	// Includes the entry delay so transmission coordination can precede fuel cut.
	bool fuelCutRequested() const { return m_isDfco; }

	// true if fuel should be cut, false during normal running
	bool cutFuel() const;
	// Degrees of timing to retard due to DFCO, positive removes timing
	float getTimingRetard() const;

	float getTimeSinceCut() const;

private:
	bool commonGuards() const;
	bool overrunActive() const;
	bool getState(const EngineStateMachine& sm) const;
	bool m_isDfco = false;

	mutable Hysteresis m_mapHysteresis;

	Timer m_timeSinceCut;
	Timer m_timeSinceNoCut;
};
