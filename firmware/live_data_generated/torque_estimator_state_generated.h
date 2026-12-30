// this section was generated automatically by rusEFI tool config_definition_base-all.jar based on (unknown script) controllers/math/torque_estimator_state.txt
// by class com.rusefi.output.CHeaderConsumer
// begin
#pragma once
#include "rusefi_types.h"
// start of torque_estimator_state_s
struct torque_estimator_state_s {
	/**
	 * Indicated torque
	 * units: Nm
	 * offset 0
	 */
	float indicatedTorque = (float)0;
	/**
	 * Adjusted torque
	 * units: Nm
	 * offset 4
	 */
	float adjustedTorque = (float)0;
	/**
	 * Mechanical loss
	 * units: Nm
	 * offset 8
	 */
	float mechanicalTorqueLoss = (float)0;
	/**
	 * Spark efficiency
	 * units: %
	 * offset 12
	 */
	float sparkEfficiency = (float)0;
	/**
	 * Cut efficiency
	 * units: %
	 * offset 16
	 */
	float cutEfficiency = (float)0;
};
static_assert(sizeof(torque_estimator_state_s) == 20);

// end
// this section was generated automatically by rusEFI tool config_definition_base-all.jar based on (unknown script) controllers/math/torque_estimator_state.txt
