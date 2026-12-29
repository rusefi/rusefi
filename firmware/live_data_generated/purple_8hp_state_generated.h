// this section was generated automatically by rusEFI tool config_definition_base-all.jar based on (unknown script) controllers/can/purple_8hp_state.txt
// by class com.rusefi.output.CHeaderConsumer
// begin
#pragma once
#include "rusefi_types.h"
// start of purple_8hp_state_s
struct purple_8hp_state_s {
	/**
	 * Torque request
	 * units: Nm
	 * offset 0
	 */
	int16_t transmissionTorqueRequest = (int16_t)0;
	/**
	 * Current gear
	 * offset 2
	 */
	int8_t transmissionGear = (int8_t)0;
	/**
	 * Target gear
	 * offset 3
	 */
	int8_t transmissionTargetGear = (int8_t)0;
	/**
	 * Selector
	 * offset 4
	 */
	int8_t transmissionSelector = (int8_t)0;
	/**
	 * Shift active
	 * offset 5
	 */
	int8_t transmissionShiftActive = (int8_t)0;
	/**
	 * Shift direction
	 * offset 6
	 */
	int8_t transmissionShiftDirection = (int8_t)0;
	/**
	 * Torque mode
	 * offset 7
	 */
	int8_t transmissionTorqueMode = (int8_t)0;
	/**
	 * Input shaft speed
	 * units: RPM
	 * offset 8
	 */
	int16_t transmissionInputRpm = (int16_t)0;
	/**
	 * Output shaft speed
	 * units: RPM
	 * offset 10
	 */
	int16_t transmissionOutputRpm = (int16_t)0;
	/**
	 * Oil temperature
	 * units: deg C
	 * offset 12
	 */
	scaled_channel<int16_t, 100, 1> transmissionOilTemperature = (int16_t)0;
	/**
	 * Converter lock state
	 * offset 14
	 */
	int8_t transmissionConverterLock = (int8_t)0;
	/**
	 * Fan request
	 * offset 15
	 */
	int8_t transmissionFanRequest = (int8_t)0;
};
static_assert(sizeof(purple_8hp_state_s) == 16);

// end
// this section was generated automatically by rusEFI tool config_definition_base-all.jar based on (unknown script) controllers/can/purple_8hp_state.txt
