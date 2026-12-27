/**
 * @file    rpm_calculator.h
 * @brief   Shaft position sensor(s) decoder header
 *
 * @date Jan 1, 2013
 * @author Andrey Belomutskiy, (c) 2012-2020
 */

#pragma once

#include "scheduler.h"
#include "stored_value_sensor.h"
#include <rusefi/timer.h>
#include "rpm_calculator_api.h"
#include "trigger_decoder.h"

#define MAX_ALLOWED_RPM 30000

typedef enum {
	/**
	 * The engine is not spinning, RPM=0
	 */
	STOPPED,
	/**
	 * The engine is spinning up (reliable RPM is not detected yet).
	 * In this state, rpmValue is >= 0 (can be zero).
	 */
	SPINNING_UP,
	/**
	 * The engine is cranking (0 < RPM < cranking.rpm)
	 */
	CRANKING,
	/**
	 * The engine is running (RPM >= cranking.rpm)
	 */
	RUNNING,
} spinning_state_e;

// [tag:rpm_rate] Each consumer owns its sampling window. A zero window processes
// every sample, including repeated timestamps when no new tooth has arrived.
class RpmRateCalculator {
public:
	float update(float rpm, efitick_t sampleNt, uint16_t windowMs = 0);

private:
	Timer m_anchor;
	float m_anchorRpm = 0;
	float m_rate = 0;
};

/**
 * Most consumers should access value via Sensor framework by SensorType::Rpm key
 */
class RpmCalculator : public StoredValueSensor, public EngineRotationState {
public:
	RpmCalculator();

	operation_mode_e getOperationMode() const override;

	void onSlowCallback();

	/**
	 * Returns true if the engine is not spinning (RPM==0)
	 */
	bool isStopped() const override;
	/**
	 * Returns true if the engine is spinning up
	 */
	bool isSpinningUp() const;
	/**
	 * Returns true if the engine is cranking OR spinning up
	 */
	bool isCranking() const override;
	/**
	 * Returns true if the engine is running and not cranking
	 */
	bool isRunning() const;

	// Call once per primary tooth count error. C9002 and C9003 share a repeat window.
	bool shouldReportPrimaryToothError();

	bool checkIfSpinning(efitick_t nowNt) const;

	/**
	 * This accessor is used in unit-tests.
	 */
	spinning_state_e getState() const;

	/**
	 * Should be called on every trigger event when the engine is just starting to spin up.
	 */
	void setSpinningUp(efitick_t nowNt );
	/**
	 * Called if the synchronization is lost due to a trigger timeout.
	 */
	void setStopSpinning();

	/**
	 * Just a quick getter for rpmValue
	 * Should be same exact value as Sensor::get(SensorType::Rpm).Value just quicker.
	 * Open question if we have any cases where this opimization is needed.
	 */
	float getCachedRpm() const;

	float getMinCrankingRpm() const;
	
	/**
	 * This method is invoked once per engine cycle right after we calculate new RPM value
	 */
	void onNewEngineCycle();
	/**
	 * Called when engine phase re-sync (see PrimaryTriggerDecoder::syncEnginePhase) shifts the
	 * trigger synchronization counter: the next trigger cycle start no longer arrives one full
	 * engine cycle after the previous one, so the next cycle-RPM sample must be discarded -
	 * otherwise RPM momentarily reads double on a crank-speed trigger.
	 */
	void onEnginePhaseResync();
	/**
	 * Returns true at most once after onEnginePhaseResync(), see above
	 */
	bool consumeCyclePeriodDisturbed();
	uint32_t getRevolutionCounterM(void) const;
	void setRpmValue(float value);
	void setInstantRpm(float value, efitick_t timestamp);
	/**
	 * The same as setRpmValue() but without state change.
	 * We need this to be public because of calling rpmState->assignRpmValue() from rpmShaftPositionCallback()
	 */
	void assignRpmValue(float value);
	uint32_t getRevolutionCounterSinceStart(void) const;
	/**
	 * RPM/s from cycle periods or timestamped instant RPM samples.
	 * see also SC_RPM_ACCEL
	 */
	float getRpmAcceleration() const;

	// Get elapsed time since the engine transitioned to the running state.
	float getSecondsSinceEngineStart(efitick_t nowNt) const;

	/**
	 * this is RPM on previous engine cycle.
	 */
	float previousRpmValue = 0;

	/**
	 * This is a performance optimization: let's pre-calculate this each time RPM changes
	 * NaN while engine is not spinning
	 */
	floatus_t oneDegreeUs = NAN;

	floatus_t getOneDegreeUs() override {
		return oneDegreeUs;
	}

	Timer lastTdcTimer;

	// RPM rate of change, in RPM per second
	float rpmRate = 0;

protected:
	// Print sensor info - current RPM state
	void showInfo(const char* sensorName) const override;

private:
	/**
	 * At this point this value is same exact value as in private m_value variable
	 * At this point all this is performance optimization?
	 * Open question is when do we need it for performance reasons.
	 */
	 float cachedRpmValue = 0;

	/**
	 * The slowest RPM encountered during cranking, used for interpolating ignition advance
	 */
	float minCrankingRpm = 0;

	/**
	 * This counter is incremented with each revolution of one of the shafts. Could be
	 * crankshaft could be camshaft.
	 */
	uint32_t revolutionCounterSinceBoot = 0;
	/**
	 * Same as the above, but since the engine started spinning
	 */
	uint32_t revolutionCounterSinceStart = 0;

	spinning_state_e state = STOPPED;

	/**
	 * True if the engine is spinning (regardless of its state), i.e. if shaft position changes.
	 * Needed by spinning-up logic.
	 */
	bool isSpinning = false;

	// see onEnginePhaseResync()
	bool m_cyclePeriodDisturbed = false;

	uint8_t m_toothErrorCyclesLeft = 0;

	Timer engineStartTimer;

	// [tag:rpm_rate] The trigger interrupt publishes the value and time together.
	efitick_t m_instantRpmTime = 0;
	float m_instantRpm = 0;
	RpmRateCalculator m_instantRate;
};

void rpmShaftPositionCallback(trigger_event_e ckpSignalType, uint32_t trgEventIndex, efitick_t edgeTimestamp);

void tdcMarkCallback(
		uint32_t trgEventIndex, efitick_t edgeTimestamp);

operation_mode_e lookupOperationMode();

#define getRevolutionCounter() (engine->rpmCalculator.getRevolutionCounterM())

/**
  * @return tick time of scheduled action
  */
// When the crank will have turned by this angle, at the current speed
efitick_t getTimeAfterAngle(efitick_t nowNt, angle_t angle);
efitick_t scheduleByAngle(scheduling_s *timer, efitick_t nowNt, angle_t angle, action_s const& action);
