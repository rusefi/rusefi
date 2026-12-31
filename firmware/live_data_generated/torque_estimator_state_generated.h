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
	/**
	 * Minimum available
	 * units: Nm
	 * offset 20
	 */
	float minimumAvailableTorque = (float)0;
	/**
	 * Maximum available
	 * units: Nm
	 * offset 24
	 */
	float maximumAvailableTorque = (float)0;
	/**
	 * Driver demand
	 * units: %
	 * offset 28
	 */
	float driverDemandPercent = (float)0;
	/**
	 * Full load MAP
	 * units: kPa
	 * offset 32
	 */
	float maximumTorqueMap = (float)0;
	/**
	 * Maximum extrapolated
	offset 36 bit 0 */
	bool maximumTorqueExtrapolated : 1 {};
	/**
	offset 36 bit 1 */
	bool unusedBit_10_1 : 1 {};
	/**
	offset 36 bit 2 */
	bool unusedBit_10_2 : 1 {};
	/**
	offset 36 bit 3 */
	bool unusedBit_10_3 : 1 {};
	/**
	offset 36 bit 4 */
	bool unusedBit_10_4 : 1 {};
	/**
	offset 36 bit 5 */
	bool unusedBit_10_5 : 1 {};
	/**
	offset 36 bit 6 */
	bool unusedBit_10_6 : 1 {};
	/**
	offset 36 bit 7 */
	bool unusedBit_10_7 : 1 {};
	/**
	offset 36 bit 8 */
	bool unusedBit_10_8 : 1 {};
	/**
	offset 36 bit 9 */
	bool unusedBit_10_9 : 1 {};
	/**
	offset 36 bit 10 */
	bool unusedBit_10_10 : 1 {};
	/**
	offset 36 bit 11 */
	bool unusedBit_10_11 : 1 {};
	/**
	offset 36 bit 12 */
	bool unusedBit_10_12 : 1 {};
	/**
	offset 36 bit 13 */
	bool unusedBit_10_13 : 1 {};
	/**
	offset 36 bit 14 */
	bool unusedBit_10_14 : 1 {};
	/**
	offset 36 bit 15 */
	bool unusedBit_10_15 : 1 {};
	/**
	offset 36 bit 16 */
	bool unusedBit_10_16 : 1 {};
	/**
	offset 36 bit 17 */
	bool unusedBit_10_17 : 1 {};
	/**
	offset 36 bit 18 */
	bool unusedBit_10_18 : 1 {};
	/**
	offset 36 bit 19 */
	bool unusedBit_10_19 : 1 {};
	/**
	offset 36 bit 20 */
	bool unusedBit_10_20 : 1 {};
	/**
	offset 36 bit 21 */
	bool unusedBit_10_21 : 1 {};
	/**
	offset 36 bit 22 */
	bool unusedBit_10_22 : 1 {};
	/**
	offset 36 bit 23 */
	bool unusedBit_10_23 : 1 {};
	/**
	offset 36 bit 24 */
	bool unusedBit_10_24 : 1 {};
	/**
	offset 36 bit 25 */
	bool unusedBit_10_25 : 1 {};
	/**
	offset 36 bit 26 */
	bool unusedBit_10_26 : 1 {};
	/**
	offset 36 bit 27 */
	bool unusedBit_10_27 : 1 {};
	/**
	offset 36 bit 28 */
	bool unusedBit_10_28 : 1 {};
	/**
	offset 36 bit 29 */
	bool unusedBit_10_29 : 1 {};
	/**
	offset 36 bit 30 */
	bool unusedBit_10_30 : 1 {};
	/**
	offset 36 bit 31 */
	bool unusedBit_10_31 : 1 {};
};
static_assert(sizeof(torque_estimator_state_s) == 40);

// end
// this section was generated automatically by rusEFI tool config_definition_base-all.jar based on (unknown script) controllers/math/torque_estimator_state.txt
