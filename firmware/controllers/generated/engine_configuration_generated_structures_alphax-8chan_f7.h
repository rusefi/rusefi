// this section was generated automatically by rusEFI tool config_definition-all.jar based on (unknown script) integration/rusefi_config.txt
// by class com.rusefi.output.CHeaderConsumer
// begin
#pragma once
#include "rusefi_types.h"
// start of stft_cell_cfg_s
struct stft_cell_cfg_s {
	/**
	 * Maximum % that the short term fuel trim can add
	 * units: %
	 * offset 0
	 */
	scaled_channel<uint8_t, 10, 1> maxAdd;
	/**
	 * Maximum % that the short term fuel trim can remove
	 * units: %
	 * offset 1
	 */
	scaled_channel<uint8_t, 10, 1> maxRemove;
	/**
	 * Commonly referred as Integral gain.
	 * Time constant for correction while in this cell: this sets responsiveness of the closed loop correction. A value of 5.0 means it will try to make most of the correction within 5 seconds, and a value of 1.0 will try to correct within 1 second.
	 * Lower values makes the correction more sensitive, higher values slow the correction down.
	 * units: sec
	 * offset 2
	 */
	scaled_channel<uint16_t, 10, 1> timeConstant;
};
static_assert(sizeof(stft_cell_cfg_s) == 4);

// start of stft_s
struct stft_s {
	/**
	 * Below this RPM, the idle region is active, idle+300 would be a good value
	 * units: RPM
	 * offset 0
	 */
	scaled_channel<uint8_t, 1, 50> maxIdleRegionRpm;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1
	 */
	uint8_t alignmentFill_at_1[1] = {};
	/**
	 * Below this engine load, the overrun region is active
	 * When tuning by MAP the units are kPa/psi, e.g. 30 would mean 30kPa. When tuning TPS, 30 would be 30%
	 * units: load
	 * offset 2
	 */
	uint16_t maxOverrunLoad;
	/**
	 * Above this engine load, the power region is active
	 * When tuning by MAP the units are kPa/psi
	 * units: load
	 * offset 4
	 */
	uint16_t minPowerLoad;
	/**
	 * When close to correct AFR, pause correction. This can improve stability by not changing the adjustment if the error is extremely small, but is not required.
	 * units: %
	 * offset 6
	 */
	scaled_channel<uint8_t, 10, 1> deadband;
	/**
	 * Minimum coolant temperature before closed loop operation is allowed.
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 7
	 */
	int8_t minClt;
	/**
	 * Below this AFR, correction is paused
	 * units: afr
	 * offset 8
	 */
	scaled_channel<uint8_t, 10, 1> minAfr;
	/**
	 * Above this AFR, correction is paused
	 * units: afr
	 * offset 9
	 */
	scaled_channel<uint8_t, 10, 1> maxAfr;
	/**
	 * Time after startup before closed loop operation is allowed.
	 * units: seconds
	 * offset 10
	 */
	uint8_t startupDelay;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 11
	 */
	uint8_t alignmentFill_at_11[1] = {};
	/**
	 * offset 12
	 */
	stft_cell_cfg_s cellCfgs[STFT_CELL_COUNT] = {};
};
static_assert(sizeof(stft_s) == 28);

// start of ltft_s
struct ltft_s {
	/**
	 * Enables lambda sensor long term fuel corrections data gathering into LTFT trim tables
	offset 0 bit 0 */
	bool enabled : 1 {};
	/**
	 * Apply LTFT trims into fuel calculation on top of VE table.
	 * We do not adjust VE table automatically, please click 'Apply to VE' if you want to adjust your VE tables and reset trims.
	offset 0 bit 1 */
	bool correctionEnabled : 1 {};
	/**
	offset 0 bit 2 */
	bool unusedBit_2_2 : 1 {};
	/**
	offset 0 bit 3 */
	bool unusedBit_2_3 : 1 {};
	/**
	offset 0 bit 4 */
	bool unusedBit_2_4 : 1 {};
	/**
	offset 0 bit 5 */
	bool unusedBit_2_5 : 1 {};
	/**
	offset 0 bit 6 */
	bool unusedBit_2_6 : 1 {};
	/**
	offset 0 bit 7 */
	bool unusedBit_2_7 : 1 {};
	/**
	offset 0 bit 8 */
	bool unusedBit_2_8 : 1 {};
	/**
	offset 0 bit 9 */
	bool unusedBit_2_9 : 1 {};
	/**
	offset 0 bit 10 */
	bool unusedBit_2_10 : 1 {};
	/**
	offset 0 bit 11 */
	bool unusedBit_2_11 : 1 {};
	/**
	offset 0 bit 12 */
	bool unusedBit_2_12 : 1 {};
	/**
	offset 0 bit 13 */
	bool unusedBit_2_13 : 1 {};
	/**
	offset 0 bit 14 */
	bool unusedBit_2_14 : 1 {};
	/**
	offset 0 bit 15 */
	bool unusedBit_2_15 : 1 {};
	/**
	offset 0 bit 16 */
	bool unusedBit_2_16 : 1 {};
	/**
	offset 0 bit 17 */
	bool unusedBit_2_17 : 1 {};
	/**
	offset 0 bit 18 */
	bool unusedBit_2_18 : 1 {};
	/**
	offset 0 bit 19 */
	bool unusedBit_2_19 : 1 {};
	/**
	offset 0 bit 20 */
	bool unusedBit_2_20 : 1 {};
	/**
	offset 0 bit 21 */
	bool unusedBit_2_21 : 1 {};
	/**
	offset 0 bit 22 */
	bool unusedBit_2_22 : 1 {};
	/**
	offset 0 bit 23 */
	bool unusedBit_2_23 : 1 {};
	/**
	offset 0 bit 24 */
	bool unusedBit_2_24 : 1 {};
	/**
	offset 0 bit 25 */
	bool unusedBit_2_25 : 1 {};
	/**
	offset 0 bit 26 */
	bool unusedBit_2_26 : 1 {};
	/**
	offset 0 bit 27 */
	bool unusedBit_2_27 : 1 {};
	/**
	offset 0 bit 28 */
	bool unusedBit_2_28 : 1 {};
	/**
	offset 0 bit 29 */
	bool unusedBit_2_29 : 1 {};
	/**
	offset 0 bit 30 */
	bool unusedBit_2_30 : 1 {};
	/**
	offset 0 bit 31 */
	bool unusedBit_2_31 : 1 {};
	/**
	 * When close to correct AFR, pause correction. This can improve stability by not changing the adjustment if the error is extremely small, but is not required.
	 * units: %
	 * offset 4
	 */
	scaled_channel<uint8_t, 10, 1> deadband;
	/**
	 * Maximum % that the long term fuel trim can add
	 * units: %
	 * offset 5
	 */
	scaled_channel<uint8_t, 10, 1> maxAdd;
	/**
	 * Maximum % that the long term fuel trim can remove
	 * units: %
	 * offset 6
	 */
	scaled_channel<uint8_t, 10, 1> maxRemove;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 7
	 */
	uint8_t alignmentFill_at_7[1] = {};
	/**
	 * Commonly referred as Integral gain.
	 * Time constant for correction while in this cell: this sets responsiveness of the closed loop correction. A value of 30.0 means it will try to make most of the correction within 30 seconds, and a value of 300.0 will try to correct within 5 minutes.
	 * Lower values makes the correction more sensitive, higher values slow the correction down.
	 * units: sec
	 * offset 8
	 */
	scaled_channel<uint16_t, 10, 1> timeConstant[STFT_CELL_COUNT] = {};
};
static_assert(sizeof(ltft_s) == 16);

// start of pid_s
struct pid_s {
	/**
	 * offset 0
	 */
	float pFactor;
	/**
	 * offset 4
	 */
	float iFactor;
	/**
	 * offset 8
	 */
	float dFactor;
	/**
	 * Linear addition to PID logic
	 * Also known as feedforward.
	 * offset 12
	 */
	int16_t offset;
	/**
	 * PID dTime
	 * units: ms
	 * offset 14
	 */
	int16_t periodMs;
	/**
	 * Output Min Duty Cycle
	 * offset 16
	 */
	int16_t minValue;
	/**
	 * Output Max Duty Cycle
	 * offset 18
	 */
	int16_t maxValue;
};
static_assert(sizeof(pid_s) == 20);

// start of MsIoBox_config_s
struct MsIoBox_config_s {
	/**
	 * offset 0
	 */
	MsIoBoxId id;
	/**
	 * offset 1
	 */
	MsIoBoxVss vss;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 2
	 */
	uint8_t alignmentFill_at_2[2] = {};
};
static_assert(sizeof(MsIoBox_config_s) == 4);

// start of cranking_parameters_s
struct cranking_parameters_s {
	/**
	 * This sets the RPM limit below which the ECU will use cranking fuel and ignition logic, typically this is around 350-450rpm.
	 * units: RPM
	 * offset 0
	 */
	int16_t rpm;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 2
	 */
	uint8_t alignmentFill_at_2[2] = {};
};
static_assert(sizeof(cranking_parameters_s) == 4);

// start of gppwm_channel
struct gppwm_channel {
	/**
	 * Select a pin to use for PWM or on-off output.
	 * offset 0
	 */
	output_pin_e pin;
	/**
	 * If an error (with a sensor, etc) is detected, this value is used instead of reading from the table.
	 * This should be a safe value for whatever hardware is connected to prevent damage.
	 * units: %
	 * offset 2
	 */
	uint8_t dutyIfError;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3
	 */
	uint8_t alignmentFill_at_3[1] = {};
	/**
	 * Select a frequency to run PWM at.
	 * Set this to 0hz to enable on-off mode.
	 * units: hz
	 * offset 4
	 */
	uint16_t pwmFrequency;
	/**
	 * Hysteresis: in on-off mode, turn the output on when the table value is above this duty.
	 * units: %
	 * offset 6
	 */
	uint8_t onAboveDuty;
	/**
	 * Hysteresis: in on-off mode, turn the output off when the table value is below this duty.
	 * units: %
	 * offset 7
	 */
	uint8_t offBelowDuty;
	/**
	 * Selects the Y axis to use for the table.
	 * offset 8
	 */
	gppwm_channel_e loadAxis;
	/**
	 * Selects the X axis to use for the table.
	 * offset 9
	 */
	gppwm_channel_e rpmAxis;
	/**
	 * offset 10
	 */
	scaled_channel<int16_t, 2, 1> loadBins[GPPWM_LOAD_COUNT] = {};
	/**
	 * offset 26
	 */
	int16_t rpmBins[GPPWM_RPM_COUNT] = {};
	/**
	 * units: duty
	 * offset 42
	 */
	scaled_channel<uint8_t, 2, 1> table[GPPWM_LOAD_COUNT][GPPWM_RPM_COUNT] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 106
	 */
	uint8_t alignmentFill_at_106[2] = {};
};
static_assert(sizeof(gppwm_channel) == 108);

// start of air_pressure_sensor_config_s
struct air_pressure_sensor_config_s {
	/**
	 * kPa/psi value at low volts
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 0
	 */
	float lowValue;
	/**
	 * kPa/psi value at high volts
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 4
	 */
	float highValue;
	/**
	 * offset 8
	 */
	air_pressure_sensor_type_e type;
	/**
	 * offset 9
	 */
	adc_channel_e hwChannel;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 10
	 */
	uint8_t alignmentFill_at_10[2] = {};
};
static_assert(sizeof(air_pressure_sensor_config_s) == 12);

// start of MAP_sensor_config_s
struct MAP_sensor_config_s {
	/**
	 * offset 0
	 */
	float samplingAngleBins[MAP_ANGLE_SIZE] = {};
	/**
	 * MAP averaging sampling start crank degree angle
	 * units: deg
	 * offset 32
	 */
	float samplingAngle[MAP_ANGLE_SIZE] = {};
	/**
	 * offset 64
	 */
	float samplingWindowBins[MAP_WINDOW_SIZE] = {};
	/**
	 * MAP averaging angle crank degree duration
	 * units: deg
	 * offset 96
	 */
	float samplingWindow[MAP_WINDOW_SIZE] = {};
	/**
	 * offset 128
	 */
	air_pressure_sensor_config_s sensor;
};
static_assert(sizeof(MAP_sensor_config_s) == 140);

/**
 * @brief Thermistor known values

*/
// start of thermistor_conf_s
struct thermistor_conf_s {
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 0
	 */
	float tempC_1;
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 4
	 */
	float tempC_2;
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 8
	 */
	float tempC_3;
	/**
	 * units: Ohm
	 * offset 12
	 */
	float resistance_1;
	/**
	 * units: Ohm
	 * offset 16
	 */
	float resistance_2;
	/**
	 * units: Ohm
	 * offset 20
	 */
	float resistance_3;
	/**
	 * Pull-up resistor value on your board
	 * units: Ohm
	 * offset 24
	 */
	float bias_resistor;
};
static_assert(sizeof(thermistor_conf_s) == 28);

// start of linear_sensor_s
struct linear_sensor_s {
	/**
	 * offset 0
	 */
	adc_channel_e hwChannel;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1
	 */
	uint8_t alignmentFill_at_1[3] = {};
	/**
	 * units: volts
	 * offset 4
	 */
	float v1;
	/**
	 * offset 8
	 */
	float value1;
	/**
	 * units: volts
	 * offset 12
	 */
	float v2;
	/**
	 * offset 16
	 */
	float value2;
};
static_assert(sizeof(linear_sensor_s) == 20);

// start of ThermistorConf
struct ThermistorConf {
	/**
	 * offset 0
	 */
	thermistor_conf_s config;
	/**
	 * offset 28
	 */
	adc_channel_e adcChannel;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 29
	 */
	uint8_t alignmentFill_at_29[3] = {};
};
static_assert(sizeof(ThermistorConf) == 32);

// start of injector_s
struct injector_s {
	/**
	 * This is your injector flow at the fuel pressure used in the vehicle
	 * See units setting below
	 * offset 0
	 */
	float flow;
	/**
	 * units: volts
	 * offset 4
	 */
	scaled_channel<int16_t, 100, 1> battLagCorrBattBins[VBAT_INJECTOR_CURVE_SIZE] = {};
	/**
	 * Injector correction pressure
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 20
	 */
	scaled_channel<uint32_t, 10, 1> battLagCorrPressBins[VBAT_INJECTOR_CURVE_PRESSURE_SIZE] = {};
	/**
	 * ms delay between injector open and close dead times
	 * units: ms
	 * offset 36
	 */
	scaled_channel<int16_t, 100, 1> battLagCorrTable[VBAT_INJECTOR_CURVE_PRESSURE_SIZE][VBAT_INJECTOR_CURVE_SIZE] = {};
};
static_assert(sizeof(injector_s) == 100);

// start of trigger_config_s
struct trigger_config_s {
	/**
	 * https://wiki.rusefi.com/All-Supported-Triggers
	 * offset 0
	 */
	trigger_type_e type;
	/**
	 * units: number
	 * offset 4
	 */
	int customTotalToothCount;
	/**
	 * units: number
	 * offset 8
	 */
	int customSkippedToothCount;
};
static_assert(sizeof(trigger_config_s) == 12);

// start of afr_sensor_s
struct afr_sensor_s {
	/**
	 * offset 0
	 */
	adc_channel_e hwChannel;
	/**
	 * offset 1
	 */
	adc_channel_e hwChannel2;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 2
	 */
	uint8_t alignmentFill_at_2[2] = {};
	/**
	 * units: volts
	 * offset 4
	 */
	float v1;
	/**
	 * units: AFR
	 * offset 8
	 */
	float value1;
	/**
	 * units: volts
	 * offset 12
	 */
	float v2;
	/**
	 * units: AFR
	 * offset 16
	 */
	float value2;
};
static_assert(sizeof(afr_sensor_s) == 20);

// start of idle_hardware_s
struct idle_hardware_s {
	/**
	 * units: Hz
	 * offset 0
	 */
	int solenoidFrequency;
	/**
	 * offset 4
	 */
	output_pin_e solenoidPin;
	/**
	 * offset 6
	 */
	Gpio stepperDirectionPin;
	/**
	 * offset 8
	 */
	Gpio stepperStepPin;
	/**
	 * offset 10
	 */
	pin_output_mode_e solenoidPinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 11
	 */
	uint8_t alignmentFill_at_11[1] = {};
};
static_assert(sizeof(idle_hardware_s) == 12);

// start of dc_io
struct dc_io {
	/**
	 * offset 0
	 */
	Gpio directionPin1;
	/**
	 * offset 2
	 */
	Gpio directionPin2;
	/**
	 * Acts as EN pin in two-wire mode
	 * offset 4
	 */
	Gpio controlPin;
	/**
	 * offset 6
	 */
	Gpio disablePin;
};
static_assert(sizeof(dc_io) == 8);

// start of vr_threshold_s
struct vr_threshold_s {
	/**
	 * units: rpm
	 * offset 0
	 */
	scaled_channel<uint8_t, 1, 50> rpmBins[6] = {};
	/**
	 * units: volts
	 * offset 6
	 */
	scaled_channel<uint8_t, 100, 1> values[6] = {};
	/**
	 * offset 12
	 */
	Gpio pin;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 14
	 */
	uint8_t alignmentFill_at_14[2] = {};
};
static_assert(sizeof(vr_threshold_s) == 16);

// start of wbo_s
struct wbo_s {
	/**
	 * offset 0
	 */
	can_wbo_type_e type;
	/**
	 * offset 1
	 */
	can_wbo_re_id_e reId;
	/**
	 * offset 2
	 */
	can_wbo_aem_id_e aemId;
	/**
	 * offset 3
	 */
	can_wbo_re_hwidx_e reHwidx;
	/**
	offset 4 bit 0 */
	bool enableRemap : 1 {};
	/**
	offset 4 bit 1 */
	bool unusedBit_5_1 : 1 {};
	/**
	offset 4 bit 2 */
	bool unusedBit_5_2 : 1 {};
	/**
	offset 4 bit 3 */
	bool unusedBit_5_3 : 1 {};
	/**
	offset 4 bit 4 */
	bool unusedBit_5_4 : 1 {};
	/**
	offset 4 bit 5 */
	bool unusedBit_5_5 : 1 {};
	/**
	offset 4 bit 6 */
	bool unusedBit_5_6 : 1 {};
	/**
	offset 4 bit 7 */
	bool unusedBit_5_7 : 1 {};
	/**
	offset 4 bit 8 */
	bool unusedBit_5_8 : 1 {};
	/**
	offset 4 bit 9 */
	bool unusedBit_5_9 : 1 {};
	/**
	offset 4 bit 10 */
	bool unusedBit_5_10 : 1 {};
	/**
	offset 4 bit 11 */
	bool unusedBit_5_11 : 1 {};
	/**
	offset 4 bit 12 */
	bool unusedBit_5_12 : 1 {};
	/**
	offset 4 bit 13 */
	bool unusedBit_5_13 : 1 {};
	/**
	offset 4 bit 14 */
	bool unusedBit_5_14 : 1 {};
	/**
	offset 4 bit 15 */
	bool unusedBit_5_15 : 1 {};
	/**
	offset 4 bit 16 */
	bool unusedBit_5_16 : 1 {};
	/**
	offset 4 bit 17 */
	bool unusedBit_5_17 : 1 {};
	/**
	offset 4 bit 18 */
	bool unusedBit_5_18 : 1 {};
	/**
	offset 4 bit 19 */
	bool unusedBit_5_19 : 1 {};
	/**
	offset 4 bit 20 */
	bool unusedBit_5_20 : 1 {};
	/**
	offset 4 bit 21 */
	bool unusedBit_5_21 : 1 {};
	/**
	offset 4 bit 22 */
	bool unusedBit_5_22 : 1 {};
	/**
	offset 4 bit 23 */
	bool unusedBit_5_23 : 1 {};
	/**
	offset 4 bit 24 */
	bool unusedBit_5_24 : 1 {};
	/**
	offset 4 bit 25 */
	bool unusedBit_5_25 : 1 {};
	/**
	offset 4 bit 26 */
	bool unusedBit_5_26 : 1 {};
	/**
	offset 4 bit 27 */
	bool unusedBit_5_27 : 1 {};
	/**
	offset 4 bit 28 */
	bool unusedBit_5_28 : 1 {};
	/**
	offset 4 bit 29 */
	bool unusedBit_5_29 : 1 {};
	/**
	offset 4 bit 30 */
	bool unusedBit_5_30 : 1 {};
	/**
	offset 4 bit 31 */
	bool unusedBit_5_31 : 1 {};
};
static_assert(sizeof(wbo_s) == 8);

// start of vvl_s
struct vvl_s {
	/**
	 * units: %
	 * offset 0
	 */
	int8_t fuelAdderPercent;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1
	 */
	uint8_t alignmentFill_at_1[3] = {};
	/**
	 * Retard timing to remove from actual final timing (after all corrections) due to additional air.
	 * units: deg
	 * offset 4
	 */
	float ignitionRetard;
	/**
	 * offset 8
	 */
	int minimumTps;
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 12
	 */
	int16_t minimumClt;
	/**
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 14
	 */
	int16_t maximumMap;
	/**
	 * units: afr
	 * offset 16
	 */
	scaled_channel<uint8_t, 10, 1> maximumAfr;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 17
	 */
	uint8_t alignmentFill_at_17[1] = {};
	/**
	 * units: rpm
	 * offset 18
	 */
	uint16_t activationRpm;
	/**
	 * units: rpm
	 * offset 20
	 */
	uint16_t deactivationRpm;
	/**
	 * units: rpm
	 * offset 22
	 */
	uint16_t deactivationRpmWindow;
};
static_assert(sizeof(vvl_s) == 24);

// start of rotational_idle_accumulator_s
struct rotational_idle_accumulator_s {
	/**
	 * Accumulator adder
	 * offset 0
	 */
	uint8_t acc_adder;
	/**
	 * Max value for the rotational idle accumulator to skip
	 * offset 1
	 */
	uint8_t acc_max;
	/**
	 * Rotational pattern shift
	 * offset 2
	 */
	uint8_t acc_offset;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3
	 */
	uint8_t alignmentFill_at_3[1] = {};
};
static_assert(sizeof(rotational_idle_accumulator_s) == 4);

// start of rotational_idle_s
struct rotational_idle_s {
	/**
	 * rotational idle enable feature
	offset 0 bit 0 */
	bool enabled : 1 {};
	/**
	offset 0 bit 1 */
	bool unusedBit_1_1 : 1 {};
	/**
	offset 0 bit 2 */
	bool unusedBit_1_2 : 1 {};
	/**
	offset 0 bit 3 */
	bool unusedBit_1_3 : 1 {};
	/**
	offset 0 bit 4 */
	bool unusedBit_1_4 : 1 {};
	/**
	offset 0 bit 5 */
	bool unusedBit_1_5 : 1 {};
	/**
	offset 0 bit 6 */
	bool unusedBit_1_6 : 1 {};
	/**
	offset 0 bit 7 */
	bool unusedBit_1_7 : 1 {};
	/**
	offset 0 bit 8 */
	bool unusedBit_1_8 : 1 {};
	/**
	offset 0 bit 9 */
	bool unusedBit_1_9 : 1 {};
	/**
	offset 0 bit 10 */
	bool unusedBit_1_10 : 1 {};
	/**
	offset 0 bit 11 */
	bool unusedBit_1_11 : 1 {};
	/**
	offset 0 bit 12 */
	bool unusedBit_1_12 : 1 {};
	/**
	offset 0 bit 13 */
	bool unusedBit_1_13 : 1 {};
	/**
	offset 0 bit 14 */
	bool unusedBit_1_14 : 1 {};
	/**
	offset 0 bit 15 */
	bool unusedBit_1_15 : 1 {};
	/**
	offset 0 bit 16 */
	bool unusedBit_1_16 : 1 {};
	/**
	offset 0 bit 17 */
	bool unusedBit_1_17 : 1 {};
	/**
	offset 0 bit 18 */
	bool unusedBit_1_18 : 1 {};
	/**
	offset 0 bit 19 */
	bool unusedBit_1_19 : 1 {};
	/**
	offset 0 bit 20 */
	bool unusedBit_1_20 : 1 {};
	/**
	offset 0 bit 21 */
	bool unusedBit_1_21 : 1 {};
	/**
	offset 0 bit 22 */
	bool unusedBit_1_22 : 1 {};
	/**
	offset 0 bit 23 */
	bool unusedBit_1_23 : 1 {};
	/**
	offset 0 bit 24 */
	bool unusedBit_1_24 : 1 {};
	/**
	offset 0 bit 25 */
	bool unusedBit_1_25 : 1 {};
	/**
	offset 0 bit 26 */
	bool unusedBit_1_26 : 1 {};
	/**
	offset 0 bit 27 */
	bool unusedBit_1_27 : 1 {};
	/**
	offset 0 bit 28 */
	bool unusedBit_1_28 : 1 {};
	/**
	offset 0 bit 29 */
	bool unusedBit_1_29 : 1 {};
	/**
	offset 0 bit 30 */
	bool unusedBit_1_30 : 1 {};
	/**
	offset 0 bit 31 */
	bool unusedBit_1_31 : 1 {};
	/**
	 * rotational idle cut mode
	 * offset 4
	 */
	RotationalCutMode cut_mode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 5
	 */
	uint8_t alignmentFill_at_5[3] = {};
	/**
	 * Automatic engagement of rotational idle
	offset 8 bit 0 */
	bool auto_engage : 1 {};
	/**
	offset 8 bit 1 */
	bool unusedBit_35_1 : 1 {};
	/**
	offset 8 bit 2 */
	bool unusedBit_35_2 : 1 {};
	/**
	offset 8 bit 3 */
	bool unusedBit_35_3 : 1 {};
	/**
	offset 8 bit 4 */
	bool unusedBit_35_4 : 1 {};
	/**
	offset 8 bit 5 */
	bool unusedBit_35_5 : 1 {};
	/**
	offset 8 bit 6 */
	bool unusedBit_35_6 : 1 {};
	/**
	offset 8 bit 7 */
	bool unusedBit_35_7 : 1 {};
	/**
	offset 8 bit 8 */
	bool unusedBit_35_8 : 1 {};
	/**
	offset 8 bit 9 */
	bool unusedBit_35_9 : 1 {};
	/**
	offset 8 bit 10 */
	bool unusedBit_35_10 : 1 {};
	/**
	offset 8 bit 11 */
	bool unusedBit_35_11 : 1 {};
	/**
	offset 8 bit 12 */
	bool unusedBit_35_12 : 1 {};
	/**
	offset 8 bit 13 */
	bool unusedBit_35_13 : 1 {};
	/**
	offset 8 bit 14 */
	bool unusedBit_35_14 : 1 {};
	/**
	offset 8 bit 15 */
	bool unusedBit_35_15 : 1 {};
	/**
	offset 8 bit 16 */
	bool unusedBit_35_16 : 1 {};
	/**
	offset 8 bit 17 */
	bool unusedBit_35_17 : 1 {};
	/**
	offset 8 bit 18 */
	bool unusedBit_35_18 : 1 {};
	/**
	offset 8 bit 19 */
	bool unusedBit_35_19 : 1 {};
	/**
	offset 8 bit 20 */
	bool unusedBit_35_20 : 1 {};
	/**
	offset 8 bit 21 */
	bool unusedBit_35_21 : 1 {};
	/**
	offset 8 bit 22 */
	bool unusedBit_35_22 : 1 {};
	/**
	offset 8 bit 23 */
	bool unusedBit_35_23 : 1 {};
	/**
	offset 8 bit 24 */
	bool unusedBit_35_24 : 1 {};
	/**
	offset 8 bit 25 */
	bool unusedBit_35_25 : 1 {};
	/**
	offset 8 bit 26 */
	bool unusedBit_35_26 : 1 {};
	/**
	offset 8 bit 27 */
	bool unusedBit_35_27 : 1 {};
	/**
	offset 8 bit 28 */
	bool unusedBit_35_28 : 1 {};
	/**
	offset 8 bit 29 */
	bool unusedBit_35_29 : 1 {};
	/**
	offset 8 bit 30 */
	bool unusedBit_35_30 : 1 {};
	/**
	offset 8 bit 31 */
	bool unusedBit_35_31 : 1 {};
	/**
	 * Engage rotational idle under this Driver Intent.
	 * units: %TPS
	 * offset 12
	 */
	uint8_t max_tps;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 13
	 */
	uint8_t alignmentFill_at_13[3] = {};
	/**
	 * Rotational Idle Auto engage CLT
	offset 16 bit 0 */
	bool auto_engage_clt_enable : 1 {};
	/**
	offset 16 bit 1 */
	bool unusedBit_69_1 : 1 {};
	/**
	offset 16 bit 2 */
	bool unusedBit_69_2 : 1 {};
	/**
	offset 16 bit 3 */
	bool unusedBit_69_3 : 1 {};
	/**
	offset 16 bit 4 */
	bool unusedBit_69_4 : 1 {};
	/**
	offset 16 bit 5 */
	bool unusedBit_69_5 : 1 {};
	/**
	offset 16 bit 6 */
	bool unusedBit_69_6 : 1 {};
	/**
	offset 16 bit 7 */
	bool unusedBit_69_7 : 1 {};
	/**
	offset 16 bit 8 */
	bool unusedBit_69_8 : 1 {};
	/**
	offset 16 bit 9 */
	bool unusedBit_69_9 : 1 {};
	/**
	offset 16 bit 10 */
	bool unusedBit_69_10 : 1 {};
	/**
	offset 16 bit 11 */
	bool unusedBit_69_11 : 1 {};
	/**
	offset 16 bit 12 */
	bool unusedBit_69_12 : 1 {};
	/**
	offset 16 bit 13 */
	bool unusedBit_69_13 : 1 {};
	/**
	offset 16 bit 14 */
	bool unusedBit_69_14 : 1 {};
	/**
	offset 16 bit 15 */
	bool unusedBit_69_15 : 1 {};
	/**
	offset 16 bit 16 */
	bool unusedBit_69_16 : 1 {};
	/**
	offset 16 bit 17 */
	bool unusedBit_69_17 : 1 {};
	/**
	offset 16 bit 18 */
	bool unusedBit_69_18 : 1 {};
	/**
	offset 16 bit 19 */
	bool unusedBit_69_19 : 1 {};
	/**
	offset 16 bit 20 */
	bool unusedBit_69_20 : 1 {};
	/**
	offset 16 bit 21 */
	bool unusedBit_69_21 : 1 {};
	/**
	offset 16 bit 22 */
	bool unusedBit_69_22 : 1 {};
	/**
	offset 16 bit 23 */
	bool unusedBit_69_23 : 1 {};
	/**
	offset 16 bit 24 */
	bool unusedBit_69_24 : 1 {};
	/**
	offset 16 bit 25 */
	bool unusedBit_69_25 : 1 {};
	/**
	offset 16 bit 26 */
	bool unusedBit_69_26 : 1 {};
	/**
	offset 16 bit 27 */
	bool unusedBit_69_27 : 1 {};
	/**
	offset 16 bit 28 */
	bool unusedBit_69_28 : 1 {};
	/**
	offset 16 bit 29 */
	bool unusedBit_69_29 : 1 {};
	/**
	offset 16 bit 30 */
	bool unusedBit_69_30 : 1 {};
	/**
	offset 16 bit 31 */
	bool unusedBit_69_31 : 1 {};
	/**
	 * Rotational Idle Auto engage CLT.
	 * units: C
	 * offset 20
	 */
	int8_t auto_engage_clt;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 21
	 */
	uint8_t alignmentFill_at_21[3] = {};
	/**
	 * Rotational Idle accumulators
	 * offset 24
	 */
	rotational_idle_accumulator_s accumulators[3] = {};
};
static_assert(sizeof(rotational_idle_s) == 36);

// start of i2c_config_s
struct i2c_config_s {
	/**
	offset 0 bit 0 */
	bool enabled : 1 {};
	/**
	offset 0 bit 1 */
	bool unusedBit_1_1 : 1 {};
	/**
	offset 0 bit 2 */
	bool unusedBit_1_2 : 1 {};
	/**
	offset 0 bit 3 */
	bool unusedBit_1_3 : 1 {};
	/**
	offset 0 bit 4 */
	bool unusedBit_1_4 : 1 {};
	/**
	offset 0 bit 5 */
	bool unusedBit_1_5 : 1 {};
	/**
	offset 0 bit 6 */
	bool unusedBit_1_6 : 1 {};
	/**
	offset 0 bit 7 */
	bool unusedBit_1_7 : 1 {};
	/**
	offset 0 bit 8 */
	bool unusedBit_1_8 : 1 {};
	/**
	offset 0 bit 9 */
	bool unusedBit_1_9 : 1 {};
	/**
	offset 0 bit 10 */
	bool unusedBit_1_10 : 1 {};
	/**
	offset 0 bit 11 */
	bool unusedBit_1_11 : 1 {};
	/**
	offset 0 bit 12 */
	bool unusedBit_1_12 : 1 {};
	/**
	offset 0 bit 13 */
	bool unusedBit_1_13 : 1 {};
	/**
	offset 0 bit 14 */
	bool unusedBit_1_14 : 1 {};
	/**
	offset 0 bit 15 */
	bool unusedBit_1_15 : 1 {};
	/**
	offset 0 bit 16 */
	bool unusedBit_1_16 : 1 {};
	/**
	offset 0 bit 17 */
	bool unusedBit_1_17 : 1 {};
	/**
	offset 0 bit 18 */
	bool unusedBit_1_18 : 1 {};
	/**
	offset 0 bit 19 */
	bool unusedBit_1_19 : 1 {};
	/**
	offset 0 bit 20 */
	bool unusedBit_1_20 : 1 {};
	/**
	offset 0 bit 21 */
	bool unusedBit_1_21 : 1 {};
	/**
	offset 0 bit 22 */
	bool unusedBit_1_22 : 1 {};
	/**
	offset 0 bit 23 */
	bool unusedBit_1_23 : 1 {};
	/**
	offset 0 bit 24 */
	bool unusedBit_1_24 : 1 {};
	/**
	offset 0 bit 25 */
	bool unusedBit_1_25 : 1 {};
	/**
	offset 0 bit 26 */
	bool unusedBit_1_26 : 1 {};
	/**
	offset 0 bit 27 */
	bool unusedBit_1_27 : 1 {};
	/**
	offset 0 bit 28 */
	bool unusedBit_1_28 : 1 {};
	/**
	offset 0 bit 29 */
	bool unusedBit_1_29 : 1 {};
	/**
	offset 0 bit 30 */
	bool unusedBit_1_30 : 1 {};
	/**
	offset 0 bit 31 */
	bool unusedBit_1_31 : 1 {};
	/**
	 * offset 4
	 */
	i2c_speed_e speed;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 5
	 */
	uint8_t alignmentFill_at_5[1] = {};
	/**
	 * offset 6
	 */
	Gpio sdaPin;
	/**
	 * offset 8
	 */
	Gpio sclPin;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 10
	 */
	uint8_t alignmentFill_at_10[2] = {};
};
static_assert(sizeof(i2c_config_s) == 12);

// start of pca9685_config_s
struct pca9685_config_s {
	/**
	 * Inverted outputs, if set active level will be 0
	offset 0 bit 0 */
	bool inverted : 1 {};
	/**
	 * Open Drain outputs
	offset 0 bit 1 */
	bool od : 1 {};
	/**
	offset 0 bit 2 */
	bool unusedBit_2_2 : 1 {};
	/**
	offset 0 bit 3 */
	bool unusedBit_2_3 : 1 {};
	/**
	offset 0 bit 4 */
	bool unusedBit_2_4 : 1 {};
	/**
	offset 0 bit 5 */
	bool unusedBit_2_5 : 1 {};
	/**
	offset 0 bit 6 */
	bool unusedBit_2_6 : 1 {};
	/**
	offset 0 bit 7 */
	bool unusedBit_2_7 : 1 {};
	/**
	offset 0 bit 8 */
	bool unusedBit_2_8 : 1 {};
	/**
	offset 0 bit 9 */
	bool unusedBit_2_9 : 1 {};
	/**
	offset 0 bit 10 */
	bool unusedBit_2_10 : 1 {};
	/**
	offset 0 bit 11 */
	bool unusedBit_2_11 : 1 {};
	/**
	offset 0 bit 12 */
	bool unusedBit_2_12 : 1 {};
	/**
	offset 0 bit 13 */
	bool unusedBit_2_13 : 1 {};
	/**
	offset 0 bit 14 */
	bool unusedBit_2_14 : 1 {};
	/**
	offset 0 bit 15 */
	bool unusedBit_2_15 : 1 {};
	/**
	offset 0 bit 16 */
	bool unusedBit_2_16 : 1 {};
	/**
	offset 0 bit 17 */
	bool unusedBit_2_17 : 1 {};
	/**
	offset 0 bit 18 */
	bool unusedBit_2_18 : 1 {};
	/**
	offset 0 bit 19 */
	bool unusedBit_2_19 : 1 {};
	/**
	offset 0 bit 20 */
	bool unusedBit_2_20 : 1 {};
	/**
	offset 0 bit 21 */
	bool unusedBit_2_21 : 1 {};
	/**
	offset 0 bit 22 */
	bool unusedBit_2_22 : 1 {};
	/**
	offset 0 bit 23 */
	bool unusedBit_2_23 : 1 {};
	/**
	offset 0 bit 24 */
	bool unusedBit_2_24 : 1 {};
	/**
	offset 0 bit 25 */
	bool unusedBit_2_25 : 1 {};
	/**
	offset 0 bit 26 */
	bool unusedBit_2_26 : 1 {};
	/**
	offset 0 bit 27 */
	bool unusedBit_2_27 : 1 {};
	/**
	offset 0 bit 28 */
	bool unusedBit_2_28 : 1 {};
	/**
	offset 0 bit 29 */
	bool unusedBit_2_29 : 1 {};
	/**
	offset 0 bit 30 */
	bool unusedBit_2_30 : 1 {};
	/**
	offset 0 bit 31 */
	bool unusedBit_2_31 : 1 {};
	/**
	 * offset 4
	 */
	i2c_bus_e i2c_bus;
	/**
	 * I2C address of chip (dec)
	 * offset 5
	 */
	uint8_t i2c_addr;
	/**
	 * PWM frequency (one for all outputs)
	 * units: Hz
	 * offset 6
	 */
	uint16_t pwm_freq;
};
static_assert(sizeof(pca9685_config_s) == 8);

// start of can_sniffer_channel_s
struct can_sniffer_channel_s {
	/**
	 * Sniffer listens to this CAN channel
	offset 0 bit 0 */
	bool read : 1 {};
	/**
	 * Sniffer also listen to what RusEFI ECU says
	offset 0 bit 1 */
	bool listenOurs : 1 {};
	/**
	 * Messages transmitted from PC will be also handled by RusEFI ECU like it received from CAN
	offset 0 bit 2 */
	bool handleInjected : 1 {};
	/**
	offset 0 bit 3 */
	bool unusedBit_3_3 : 1 {};
	/**
	offset 0 bit 4 */
	bool unusedBit_3_4 : 1 {};
	/**
	offset 0 bit 5 */
	bool unusedBit_3_5 : 1 {};
	/**
	offset 0 bit 6 */
	bool unusedBit_3_6 : 1 {};
	/**
	offset 0 bit 7 */
	bool unusedBit_3_7 : 1 {};
	/**
	offset 0 bit 8 */
	bool unusedBit_3_8 : 1 {};
	/**
	offset 0 bit 9 */
	bool unusedBit_3_9 : 1 {};
	/**
	offset 0 bit 10 */
	bool unusedBit_3_10 : 1 {};
	/**
	offset 0 bit 11 */
	bool unusedBit_3_11 : 1 {};
	/**
	offset 0 bit 12 */
	bool unusedBit_3_12 : 1 {};
	/**
	offset 0 bit 13 */
	bool unusedBit_3_13 : 1 {};
	/**
	offset 0 bit 14 */
	bool unusedBit_3_14 : 1 {};
	/**
	offset 0 bit 15 */
	bool unusedBit_3_15 : 1 {};
	/**
	offset 0 bit 16 */
	bool unusedBit_3_16 : 1 {};
	/**
	offset 0 bit 17 */
	bool unusedBit_3_17 : 1 {};
	/**
	offset 0 bit 18 */
	bool unusedBit_3_18 : 1 {};
	/**
	offset 0 bit 19 */
	bool unusedBit_3_19 : 1 {};
	/**
	offset 0 bit 20 */
	bool unusedBit_3_20 : 1 {};
	/**
	offset 0 bit 21 */
	bool unusedBit_3_21 : 1 {};
	/**
	offset 0 bit 22 */
	bool unusedBit_3_22 : 1 {};
	/**
	offset 0 bit 23 */
	bool unusedBit_3_23 : 1 {};
	/**
	offset 0 bit 24 */
	bool unusedBit_3_24 : 1 {};
	/**
	offset 0 bit 25 */
	bool unusedBit_3_25 : 1 {};
	/**
	offset 0 bit 26 */
	bool unusedBit_3_26 : 1 {};
	/**
	offset 0 bit 27 */
	bool unusedBit_3_27 : 1 {};
	/**
	offset 0 bit 28 */
	bool unusedBit_3_28 : 1 {};
	/**
	offset 0 bit 29 */
	bool unusedBit_3_29 : 1 {};
	/**
	offset 0 bit 30 */
	bool unusedBit_3_30 : 1 {};
	/**
	offset 0 bit 31 */
	bool unusedBit_3_31 : 1 {};
};
static_assert(sizeof(can_sniffer_channel_s) == 4);

// start of engine_configuration_s
struct engine_configuration_s {
	/**
	 * http://rusefi.com/wiki/index.php?title=Manual:Engine_Type
	 * offset 0
	 */
	engine_type_e engineType;
	/**
	 * offset 2
	 */
	uint16_t startButtonSuppressOnStartUpMs;
	/**
	 * The target engine speed (RPM) to maintain during launch.
	 * units: rpm
	 * offset 4
	 */
	uint16_t launchRpm;
	/**
	 * units: rpm
	 * offset 6
	 */
	uint16_t rpmHardLimit;
	/**
	 * Engine sniffer would be disabled above this rpm
	 * units: RPM
	 * offset 8
	 */
	uint16_t engineSnifferRpmThreshold;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 10
	 */
	uint8_t alignmentFill_at_10[2] = {};
	/**
	 * Enable LTIT (Long Term Idle Trim) learning
	offset 12 bit 0 */
	bool ltitEnabled : 1 {};
	/**
	offset 12 bit 1 */
	bool useMetricOnInterface : 1 {};
	/**
	offset 12 bit 2 */
	bool useLambdaOnInterface : 1 {};
	/**
	offset 12 bit 3 */
	bool unusedBit_9_3 : 1 {};
	/**
	offset 12 bit 4 */
	bool unusedBit_9_4 : 1 {};
	/**
	offset 12 bit 5 */
	bool unusedBit_9_5 : 1 {};
	/**
	offset 12 bit 6 */
	bool unusedBit_9_6 : 1 {};
	/**
	offset 12 bit 7 */
	bool unusedBit_9_7 : 1 {};
	/**
	offset 12 bit 8 */
	bool unusedBit_9_8 : 1 {};
	/**
	offset 12 bit 9 */
	bool unusedBit_9_9 : 1 {};
	/**
	offset 12 bit 10 */
	bool unusedBit_9_10 : 1 {};
	/**
	offset 12 bit 11 */
	bool unusedBit_9_11 : 1 {};
	/**
	offset 12 bit 12 */
	bool unusedBit_9_12 : 1 {};
	/**
	offset 12 bit 13 */
	bool unusedBit_9_13 : 1 {};
	/**
	offset 12 bit 14 */
	bool unusedBit_9_14 : 1 {};
	/**
	offset 12 bit 15 */
	bool unusedBit_9_15 : 1 {};
	/**
	offset 12 bit 16 */
	bool unusedBit_9_16 : 1 {};
	/**
	offset 12 bit 17 */
	bool unusedBit_9_17 : 1 {};
	/**
	offset 12 bit 18 */
	bool unusedBit_9_18 : 1 {};
	/**
	offset 12 bit 19 */
	bool unusedBit_9_19 : 1 {};
	/**
	offset 12 bit 20 */
	bool unusedBit_9_20 : 1 {};
	/**
	offset 12 bit 21 */
	bool unusedBit_9_21 : 1 {};
	/**
	offset 12 bit 22 */
	bool unusedBit_9_22 : 1 {};
	/**
	offset 12 bit 23 */
	bool unusedBit_9_23 : 1 {};
	/**
	offset 12 bit 24 */
	bool unusedBit_9_24 : 1 {};
	/**
	offset 12 bit 25 */
	bool unusedBit_9_25 : 1 {};
	/**
	offset 12 bit 26 */
	bool unusedBit_9_26 : 1 {};
	/**
	offset 12 bit 27 */
	bool unusedBit_9_27 : 1 {};
	/**
	offset 12 bit 28 */
	bool unusedBit_9_28 : 1 {};
	/**
	offset 12 bit 29 */
	bool unusedBit_9_29 : 1 {};
	/**
	offset 12 bit 30 */
	bool unusedBit_9_30 : 1 {};
	/**
	offset 12 bit 31 */
	bool unusedBit_9_31 : 1 {};
	/**
	 * Disable multispark above this engine speed.
	 * units: rpm
	 * offset 16
	 */
	scaled_channel<uint8_t, 1, 50> multisparkMaxRpm;
	/**
	 * Above this RPM, disable AC. Set to 0 to disable check.
	 * units: rpm
	 * offset 17
	 */
	scaled_channel<uint8_t, 1, 50> maxAcRpm;
	/**
	 * Above this TPS, disable AC. Set to 0 to disable check.
	 * units: %
	 * offset 18
	 */
	uint8_t maxAcTps;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 19
	 */
	uint8_t alignmentFill_at_19[1] = {};
	/**
	 * Above this CLT, disable AC to prevent overheating the engine. Set to 0 to disable check.
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 20
	 */
	int16_t maxAcClt;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 22
	 */
	uint8_t alignmentFill_at_22[2] = {};
	/**
	 * Just for reference really, not taken into account by any logic at this point
	 * units: CR
	 * offset 24
	 */
	float compressionRatio;
	/**
	 * Voltage when the idle valve is closed.
	 * You probably don't have one of these!
	 * units: mv
	 * offset 28
	 */
	uint16_t idlePositionMin;
	/**
	 * Voltage when the idle valve is open.
	 * You probably don't have one of these!
	 * 1 volt = 1000 units
	 * units: mv
	 * offset 30
	 */
	uint16_t idlePositionMax;
	/**
	 * EMA filter constant for LTIT (0-255)
	 * units: 0-255
	 * offset 32
	 */
	uint8_t ltitEmaAlpha;
	/**
	 * RPM range to consider stable idle
	 * units: rpm
	 * offset 33
	 */
	uint8_t ltitStableRpmThreshold;
	/**
	 * Minimum time of stable idle before learning
	 * units: s
	 * offset 34
	 */
	uint8_t ltitStableTime;
	/**
	 * LTIT learning rate
	 * units: %/s
	 * offset 35
	 */
	uint8_t ltitCorrectionRate;
	/**
	 * Delay after ignition ON before LTIT learning/application
	 * units: s
	 * offset 36
	 */
	uint8_t ltitIgnitionOnDelay;
	/**
	 * Delay after ignition OFF before LTIT save
	 * units: s
	 * offset 37
	 */
	uint8_t ltitIgnitionOffSaveDelay;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 38
	 */
	uint8_t alignmentFill_at_38[2] = {};
	/**
	 * Minimum LTIT multiplicative correction value
	 * units: %
	 * offset 40
	 */
	float ltitClampMin;
	/**
	 * Maximum LTIT multiplicative correction value
	 * units: %
	 * offset 44
	 */
	float ltitClampMax;
	/**
	 * LTIT table regional smoothing intensity (0=no smoothing)
	 * units: ratio
	 * offset 48
	 */
	scaled_channel<uint8_t, 100, 1> ltitSmoothingIntensity;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 49
	 */
	uint8_t alignmentFill_at_49[3] = {};
	/**
	 * Minimum threshold of PID integrator for LTIT correction
	 * units: %
	 * offset 52
	 */
	float ltitIntegratorThreshold;
	/**
	 * offset 56
	 */
	output_pin_e mainRelayPin;
	/**
	 * offset 58
	 */
	Gpio sdCardCsPin;
	/**
	 * offset 60
	 */
	Gpio canTxPin;
	/**
	 * offset 62
	 */
	Gpio canRxPin;
	/**
	 * Pin that activates the reduction/cut for shifting. Sometimes shared with the Launch Control pin
	 * offset 64
	 */
	switch_input_pin_e torqueReductionTriggerPin;
	/**
	 * Fuel enrichment adder percentage.
	 * units: %
	 * offset 66
	 */
	int8_t launchFuelAdderPercent;
	/**
	 * Time after which the throttle is considered jammed.
	 * units: sec
	 * offset 67
	 */
	scaled_channel<uint8_t, 50, 1> etbJamTimeout;
	/**
	 * offset 68
	 */
	output_pin_e tachOutputPin;
	/**
	 * offset 70
	 */
	pin_output_mode_e tachOutputPinMode;
	/**
	 * Additional idle % while A/C is active
	 * units: %
	 * offset 71
	 */
	uint8_t acIdleExtraOffset;
	/**
	 * This parameter sets the latest that the last multispark can occur after the main ignition event. For example, if the ignition timing is 30 degrees BTDC, and this parameter is set to 45, no multispark will ever be fired after 15 degrees ATDC.
	 * units: deg
	 * offset 72
	 */
	uint8_t multisparkMaxSparkingAngle;
	/**
	 * Configures the maximum number of extra sparks to fire (does not include main spark)
	 * units: count
	 * offset 73
	 */
	uint8_t multisparkMaxExtraSparkCount;
	/**
	 * units: RPM
	 * offset 74
	 */
	int16_t vvtControlMinRpm;
	/**
	 * offset 76
	 */
	injector_s injector;
	/**
	 * offset 176
	 */
	injector_s injectorSecondary;
	/**
	 * Does the vehicle have a turbo or supercharger?
	offset 276 bit 0 */
	bool isForcedInduction : 1 {};
	/**
	 * On some Ford and Toyota vehicles one of the throttle sensors is not linear on the full range, i.e. in the specific range of the positions we effectively have only one sensor.
	offset 276 bit 1 */
	bool useFordRedundantTps : 1 {};
	/**
	offset 276 bit 2 */
	bool enableKline : 1 {};
	/**
	offset 276 bit 3 */
	bool overrideTriggerGaps : 1 {};
	/**
	offset 276 bit 4 */
	bool unusedBit_enableFan1WithAc : 1 {};
	/**
	offset 276 bit 5 */
	bool unusedBit_enableFan2WithAc : 1 {};
	/**
	 * Enable secondary spark outputs that fire after the primary (rotaries, twin plug engines).
	offset 276 bit 6 */
	bool enableTrailingSparks : 1 {};
	/**
	 * TLE7209 and L6205 use two-wire mode. TLE9201 and VNH2SP30 do NOT use two wire mode.
	offset 276 bit 7 */
	bool etb_use_two_wires : 1 {};
	/**
	 * Subaru/BMW style where default valve position is somewhere in the middle. First solenoid opens it more while second can close it more than default position.
	offset 276 bit 8 */
	bool isDoubleSolenoidIdle : 1 {};
	/**
	offset 276 bit 9 */
	bool useEeprom : 1 {};
	/**
	 * Switch between Industrial and Cic PID implementation
	offset 276 bit 10 */
	bool useCicPidForIdle : 1 {};
	/**
	offset 276 bit 11 */
	bool useTLE8888_cranking_hack : 1 {};
	/**
	 * Kick-start cranking mode: below 800 RPM both coils are charged right at the trigger mark and fired a dwell-time later, normal spark scheduling is suppressed.
	offset 276 bit 12 */
	bool kickStartCranking : 1 {};
	/**
	 * This uses separate ignition timing and VE tables not only for idle conditions, also during the postcranking-to-idle taper transition (See also afterCrankingIACtaperDuration).
	offset 276 bit 13 */
	bool useSeparateIdleTablesForCrankingTaper : 1 {};
	/**
	offset 276 bit 14 */
	bool launchControlEnabled : 1 {};
	/**
	offset 276 bit 15 */
	bool antiLagEnabled : 1 {};
	/**
	 * For cranking either use the specified fixed base fuel mass, or use the normal running math (VE table). Note: in 'Fuel Map' (running math) mode the base mass already reflects the flex-adjusted stoich ratio, so the cranking flex multipliers act as ADDITIONAL enrichment on top of that - do not re-apply the full ethanol correction there.
	offset 276 bit 16 */
	bool useRunningMathForCranking : 1 {};
	/**
	 * Shall we display real life signal or just the part consumed by trigger decoder.
	 * Applies to both trigger and cam/vvt input.
	offset 276 bit 17 */
	bool displayLogicLevelsInEngineSniffer : 1 {};
	/**
	offset 276 bit 18 */
	bool useTLE8888_stepper : 1 {};
	/**
	offset 276 bit 19 */
	bool usescriptTableForCanSniffingFiltering : 1 {};
	/**
	 * Print incoming and outgoing first bus CAN messages in rusEFI console
	offset 276 bit 20 */
	bool verboseCan : 1 {};
	/**
	 * Experimental setting that will cause a misfire
	 * DO NOT ENABLE.
	offset 276 bit 21 */
	bool artificialTestMisfire : 1 {};
	/**
	 * On some Ford and Toyota vehicles one of the pedal sensors is not linear on the full range, i.e. in the specific range of the positions we effectively have only one sensor.
	offset 276 bit 22 */
	bool useFordRedundantPps : 1 {};
	/**
	offset 276 bit 23 */
	bool cltSensorPulldown : 1 {};
	/**
	offset 276 bit 24 */
	bool iatSensorPulldown : 1 {};
	/**
	offset 276 bit 25 */
	bool allowIdenticalPps : 1 {};
	/**
	offset 276 bit 26 */
	bool overrideVvtTriggerGaps : 1 {};
	/**
	 * If enabled - use onboard SPI Accelerometer, otherwise listen for CAN messages
	offset 276 bit 27 */
	bool useSpiImu : 1 {};
	/**
	offset 276 bit 28 */
	bool enableStagedInjection : 1 {};
	/**
	offset 276 bit 29 */
	bool useIdleAdvanceWhileCoasting : 1 {};
	/**
	offset 276 bit 30 */
	bool unusedBit_104_30 : 1 {};
	/**
	offset 276 bit 31 */
	bool unusedBit_104_31 : 1 {};
	/**
	 * Closed voltage for primary throttle position sensor
	 * offset 280
	 */
	tps_limit_t tpsMin;
	/**
	 * Fully opened voltage for primary throttle position sensor
	 * offset 282
	 */
	tps_limit_t tpsMax;
	/**
	 * TPS error detection: what throttle % is unrealistically low?
	 * Also used for accelerator pedal error detection if so equipped.
	 * units: %
	 * offset 284
	 */
	int16_t tpsErrorDetectionTooLow;
	/**
	 * TPS error detection: what throttle % is unrealistically high?
	 * Also used for accelerator pedal error detection if so equipped.
	 * units: %
	 * offset 286
	 */
	int16_t tpsErrorDetectionTooHigh;
	/**
	 * offset 288
	 */
	cranking_parameters_s cranking;
	/**
	 * Dwell duration while cranking
	 * units: ms
	 * offset 292
	 */
	float ignitionDwellForCrankingMs;
	/**
	 * Once engine speed passes this value, start reducing ETB angle.
	 * units: rpm
	 * offset 296
	 */
	uint16_t etbRevLimitStart;
	/**
	 * This far above 'Soft limiter start', fully close the throttle. At the bottom of the range, throttle control is normal. At the top of the range, the throttle is fully closed.
	 * units: rpm
	 * offset 298
	 */
	uint16_t etbRevLimitRange;
	/**
	 * @see isMapAveragingEnabled
	 * offset 300
	 */
	MAP_sensor_config_s map;
	/**
	 * todo: merge with channel settings, use full-scale Thermistor here!
	 * offset 440
	 */
	ThermistorConf clt;
	/**
	 * offset 472
	 */
	ThermistorConf iat;
	/**
	 * The target absolute ignition timing value (e.g., -10 means -10 degrees, not 10 degrees of retard relative to base timing).
	 * units: deg
	 * offset 504
	 */
	float launchTimingRetard;
	/**
	 * Maximum commanded airmass for the idle controller.
	 * units: mg
	 * offset 508
	 */
	scaled_channel<uint8_t, 1, 2> idleMaximumAirmass;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 509
	 */
	uint8_t alignmentFill_at_509[1] = {};
	/**
	 * iTerm min value
	 * offset 510
	 */
	int16_t alternator_iTermMin;
	/**
	 * iTerm max value
	 * offset 512
	 */
	int16_t alternator_iTermMax;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 514
	 */
	uint8_t alignmentFill_at_514[2] = {};
	/**
	 * @@DISPLACEMENT_TOOLTIP@@
	 * units: L
	 * offset 516
	 */
	float displacement;
	/**
	 * units: RPM
	 * offset 520
	 */
	uint16_t triggerSimulatorRpm;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 522
	 */
	uint8_t alignmentFill_at_522[2] = {};
	/**
	 * Number of cylinder the engine has.
	 * offset 524
	 */
	uint32_t cylindersCount;
	/**
	 * offset 528
	 */
	firing_order_e firingOrder;
	/**
	 * offset 529
	 */
	uint8_t justATempTest;
	/**
	 * Delta kPa/psi for MAP sync
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 530
	 */
	uint8_t mapSyncThreshold;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 531
	 */
	uint8_t alignmentFill_at_531[1] = {};
	/**
	 * @@CYLINDER_BORE_TOOLTIP@@
	 * units: mm
	 * offset 532
	 */
	float cylinderBore;
	/**
	 * Determines the method used for calculating fuel delivery. The following options are available:
	 * Uses intake manifold pressure (MAP) and intake air temperature (IAT) to calculate air density and fuel requirements. This is a common strategy, especially for naturally aspirated or turbocharged engines.
	 * Alpha-N: Uses throttle position as the primary load input for fuel calculation. This strategy is generally used in engines with individual throttle bodies or those that lack a reliable MAP signal.
	 * MAF Air Charge: Relies on a Mass Air Flow (MAF) sensor to measure the amount of air entering the engine directly, making it effective for engines equipped with a MAF sensor.
	 * Lua: Allows for custom fuel calculations using Lua scripting, enabling highly specific tuning applications where the other strategies don't apply.
	 * offset 536
	 */
	engine_load_mode_e fuelAlgorithm;
	/**
	 * units: %
	 * offset 537
	 */
	uint8_t ALSMaxTPS;
	/**
	 * This is the injection strategy during engine start. See Fuel/Injection settings for more detail. It is suggested to use "Simultaneous".
	 * offset 538
	 */
	injection_mode_e crankingInjectionMode;
	/**
	 * This is where the fuel injection type is defined: "Simultaneous" means all injectors will fire together at once. "Sequential" fires the injectors on a per cylinder basis, which requires individually wired injectors. "Batched" will fire the injectors in groups.
	 * offset 539
	 */
	injection_mode_e injectionMode;
	/**
	 * Minimum RPM to enable boost control. Use this to avoid solenoid noise at idle, and help spool in some cases.
	 * offset 540
	 */
	uint16_t boostControlMinRpm;
	/**
	 * Minimum TPS to enable boost control. Use this to avoid solenoid noise at idle, and help spool in some cases.
	 * offset 542
	 */
	uint8_t boostControlMinTps;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 543
	 */
	uint8_t alignmentFill_at_543[1] = {};
	/**
	 * Minimum MAP to enable boost control. Use this to avoid solenoid noise at idle, and help spool in some cases.
	 * offset 544
	 */
	uint16_t boostControlMinMap;
	/**
	 * @#WG_NAME#@ control Solenoid, set to 'NONE' if you are using DC @#WG_IN_SENTENCE#@
	 * offset 546
	 */
	output_pin_e boostControlPin;
	/**
	 * offset 548
	 */
	pin_output_mode_e boostControlPinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 549
	 */
	uint8_t alignmentFill_at_549[3] = {};
	/**
	 * Ignition advance angle used during engine cranking, 5-10 degrees will work as a base setting for most engines.
	 * There is tapering towards running timing advance
	 * units: deg
	 * offset 552
	 */
	angle_t crankingTimingAngle;
	/**
	 * Single coil = distributor
	 * Individual coils = one coil per cylinder (COP, coil-near-plug), requires sequential mode
	 * Wasted spark = Fires pairs of cylinders together, either one coil per pair of cylinders or one coil per cylinder
	 * Two distributors = A pair of distributors, found on some BMW, Toyota and other engines
	 * offset 556
	 */
	ignition_mode_e ignitionMode;
	/**
	 * How many consecutive gap rations have to match expected ranges for sync to happen
	 * units: count
	 * offset 557
	 */
	int8_t gapTrackingLengthOverride;
	/**
	 * Above this speed, disable closed loop idle control. Set to 0 to disable (allow closed loop idle at any speed).
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 558
	 */
	uint8_t maxIdleVss;
	/**
	 * Allowed range around detection position
	 * offset 559
	 */
	uint8_t camDecoder2jzPrecision;
	/**
	 * Expected oil pressure after starting the engine. If oil pressure does not reach this level within 5 seconds of engine start, fuel will be cut. Set to 0 to disable and always allow starting.
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 560
	 */
	uint16_t minOilPressureAfterStart;
	/**
	 * Dynamic uses the timing map to decide the ignition timing
	 * Static timing fixes the timing to the value set below (only use for checking static timing with a timing light).
	 * offset 562
	 */
	timing_mode_e timingMode;
	/**
	 * offset 563
	 */
	can_nbc_e canNbcType;
	/**
	 * This value is the ignition timing used when in 'fixed timing' mode, i.e. constant timing
	 * This mode is useful when adjusting distributor location.
	 * units: RPM
	 * offset 564
	 */
	angle_t fixedModeTiming;
	/**
	 * Angle between Top Dead Center (TDC) and the first trigger event.
	 * Positive value in case of synchronization point before TDC and negative in case of synchronization point after TDC
	 * .Knowing this angle allows us to control timing and other angles in reference to TDC.
	 * HOWTO:
	 * 1: Switch to fixed timing mode on 'ignition setting' dialog
	 * 2: use an actual timing light to calibrate
	 * 3: add/subtract until timing light confirms desired fixed timing value!'
	 * units: deg btdc
	 * offset 568
	 */
	angle_t globalTriggerAngleOffset;
	/**
	 * Ratio/coefficient of input voltage dividers on your PCB. For example, use '2' if your board divides 5v into 2.5v. Use '1.66' if your board divides 5v into 3v.
	 * units: coef
	 * offset 572
	 */
	float analogInputDividerCoefficient;
	/**
	 * This is the ratio of the resistors for the battery voltage, measure the voltage at the battery and then adjust this number until the gauge matches the reading.
	 * units: coef
	 * offset 576
	 */
	float vbattDividerCoeff;
	/**
	 * offset 580
	 */
	output_pin_e fanPin;
	/**
	 * offset 582
	 */
	pin_output_mode_e fanPinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 583
	 */
	uint8_t alignmentFill_at_583[1] = {};
	/**
	 * Cooling fan turn-on temperature threshold, in Celsius. Only used by the on/off relay path - ignored when PWM mode is enabled, which uses the PWM curve's own bins instead.
	 * units: SPECIAL_CASE_TEMPERATURE
	 * offset 584
	 */
	int16_t fanOnTemperature;
	/**
	 * Cooling fan turn-off temperature threshold, in Celsius. Only used by the on/off relay path - ignored when PWM mode is enabled, which uses the PWM curve's own bins instead.
	 * units: SPECIAL_CASE_TEMPERATURE
	 * offset 586
	 */
	int16_t fanOffTemperature;
	/**
	 * offset 588
	 */
	output_pin_e fan2Pin;
	/**
	 * offset 590
	 */
	pin_output_mode_e fan2PinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 591
	 */
	uint8_t alignmentFill_at_591[1] = {};
	/**
	 * Cooling fan turn-on temperature threshold, in Celsius. Only used by the on/off relay path - ignored when PWM mode is enabled, which uses the PWM curve's own bins instead.
	 * units: SPECIAL_CASE_TEMPERATURE
	 * offset 592
	 */
	int16_t fan2OnTemperature;
	/**
	 * Cooling fan turn-off temperature threshold, in Celsius. Only used by the on/off relay path - ignored when PWM mode is enabled, which uses the PWM curve's own bins instead.
	 * units: SPECIAL_CASE_TEMPERATURE
	 * offset 594
	 */
	int16_t fan2OffTemperature;
	/**
	 * Inhibit the fan above this vehicle speed. Zero disables the check.
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 596
	 */
	int8_t disableFan1AtSpeed;
	/**
	 * Inhibit the fan above this vehicle speed. Zero disables the check.
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 597
	 */
	int8_t disableFan2AtSpeed;
	/**
	 * Hysteresis below the disable-at-speed threshold before the fan is allowed back on. Prevents rapid on/off cycling at the threshold speed.
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 598
	 */
	int8_t disableFan1AtSpeedHysteresis;
	/**
	 * Hysteresis below the disable-at-speed threshold before the fan is allowed back on. Prevents rapid on/off cycling at the threshold speed.
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 599
	 */
	int8_t disableFan2AtSpeedHysteresis;
	/**
	 * Inhibit operation of this fan while the engine is not running.
	offset 600 bit 0 */
	bool disableFan1WhenStopped : 1 {};
	/**
	 * Inhibit operation of this fan while the engine is not running.
	offset 600 bit 1 */
	bool disableFan2WhenStopped : 1 {};
	/**
	 * Enable PWM mode for Fan 1. When enabled, the fan output is driven by the PWM curve instead of on/off relay logic.
	offset 600 bit 2 */
	bool fan1PwmEnabled : 1 {};
	/**
	 * Enable PWM mode for Fan 2. When enabled, the fan output is driven by the PWM curve instead of on/off relay logic.
	offset 600 bit 3 */
	bool fan2PwmEnabled : 1 {};
	/**
	offset 600 bit 4 */
	bool unusedBit_173_4 : 1 {};
	/**
	offset 600 bit 5 */
	bool unusedBit_173_5 : 1 {};
	/**
	offset 600 bit 6 */
	bool unusedBit_173_6 : 1 {};
	/**
	offset 600 bit 7 */
	bool unusedBit_173_7 : 1 {};
	/**
	offset 600 bit 8 */
	bool unusedBit_173_8 : 1 {};
	/**
	offset 600 bit 9 */
	bool unusedBit_173_9 : 1 {};
	/**
	offset 600 bit 10 */
	bool unusedBit_173_10 : 1 {};
	/**
	offset 600 bit 11 */
	bool unusedBit_173_11 : 1 {};
	/**
	offset 600 bit 12 */
	bool unusedBit_173_12 : 1 {};
	/**
	offset 600 bit 13 */
	bool unusedBit_173_13 : 1 {};
	/**
	offset 600 bit 14 */
	bool unusedBit_173_14 : 1 {};
	/**
	offset 600 bit 15 */
	bool unusedBit_173_15 : 1 {};
	/**
	offset 600 bit 16 */
	bool unusedBit_173_16 : 1 {};
	/**
	offset 600 bit 17 */
	bool unusedBit_173_17 : 1 {};
	/**
	offset 600 bit 18 */
	bool unusedBit_173_18 : 1 {};
	/**
	offset 600 bit 19 */
	bool unusedBit_173_19 : 1 {};
	/**
	offset 600 bit 20 */
	bool unusedBit_173_20 : 1 {};
	/**
	offset 600 bit 21 */
	bool unusedBit_173_21 : 1 {};
	/**
	offset 600 bit 22 */
	bool unusedBit_173_22 : 1 {};
	/**
	offset 600 bit 23 */
	bool unusedBit_173_23 : 1 {};
	/**
	offset 600 bit 24 */
	bool unusedBit_173_24 : 1 {};
	/**
	offset 600 bit 25 */
	bool unusedBit_173_25 : 1 {};
	/**
	offset 600 bit 26 */
	bool unusedBit_173_26 : 1 {};
	/**
	offset 600 bit 27 */
	bool unusedBit_173_27 : 1 {};
	/**
	offset 600 bit 28 */
	bool unusedBit_173_28 : 1 {};
	/**
	offset 600 bit 29 */
	bool unusedBit_173_29 : 1 {};
	/**
	offset 600 bit 30 */
	bool unusedBit_173_30 : 1 {};
	/**
	offset 600 bit 31 */
	bool unusedBit_173_31 : 1 {};
	/**
	 * Fan 1 PWM frequency
	 * units: Hz
	 * offset 604
	 */
	uint16_t fan1PwmFrequency;
	/**
	 * Fan 2 PWM frequency
	 * units: Hz
	 * offset 606
	 */
	uint16_t fan2PwmFrequency;
	/**
	 * Fan 1 PWM curve temperature bins
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 608
	 */
	int16_t fan1TempBins[FAN_PWM_CURVE_SIZE] = {};
	/**
	 * Fan 1 speed demand (0% off, 100% full speed)
	 * units: %
	 * offset 624
	 */
	uint8_t fan1PwmValues[FAN_PWM_CURVE_SIZE] = {};
	/**
	 * Fan 2 PWM curve temperature bins
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 632
	 */
	int16_t fan2TempBins[FAN_PWM_CURVE_SIZE] = {};
	/**
	 * Fan 2 speed demand (0% off, 100% full speed)
	 * units: %
	 * offset 648
	 */
	uint8_t fan2PwmValues[FAN_PWM_CURVE_SIZE] = {};
	/**
	 * PWM duty cycle meaning "fan off" (0% demand). May be greater than the full-speed duty to describe hardware that drives the fan with an inverted PWM signal (e.g. NPN transistor + pull-up: high duty = off, low duty = full speed) (Fan 1)
	 * units: %
	 * offset 656
	 */
	uint8_t fan1MinPwm;
	/**
	 * PWM duty cycle meaning "fan full speed" (100% demand) (Fan 1)
	 * units: %
	 * offset 657
	 */
	uint8_t fan1MaxPwm;
	/**
	 * PWM duty cycle meaning "fan off" (0% demand). May be greater than the full-speed duty to describe hardware that drives the fan with an inverted PWM signal (e.g. NPN transistor + pull-up: high duty = off, low duty = full speed) (Fan 2)
	 * units: %
	 * offset 658
	 */
	uint8_t fan2MinPwm;
	/**
	 * PWM duty cycle meaning "fan full speed" (100% demand) (Fan 2)
	 * units: %
	 * offset 659
	 */
	uint8_t fan2MaxPwm;
	/**
	 * Time to ramp speed demand from 0 to 100% (Fan 1)
	 * units: s
	 * offset 660
	 */
	float fan1SoftStartSec;
	/**
	 * Time to ramp speed demand from 0 to 100% (Fan 2)
	 * units: s
	 * offset 664
	 */
	float fan2SoftStartSec;
	/**
	 * A/C assistance: Disabled, compressor Relay, or high-side Pressure independent of compressor state. Pressure mode requires an A/C pressure sensor.
	 * offset 668
	 */
	fan_ac_mode_e fan1AcMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 669
	 */
	uint8_t alignmentFill_at_669[1] = {};
	/**
	 * Pressure for relay fan turn-on or 100% PWM demand. Must exceed the off threshold.
	 * units: kPa
	 * offset 670
	 */
	uint16_t fan1AcPressureOn;
	/**
	 * Pressure below which relay assistance turns off, or at which PWM pressure demand reaches zero.
	 * units: kPa
	 * offset 672
	 */
	uint16_t fan1AcPressureOff;
	/**
	 * A/C assistance: Disabled, compressor Relay, or high-side Pressure independent of compressor state. Pressure mode requires an A/C pressure sensor.
	 * offset 674
	 */
	fan_ac_mode_e fan2AcMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 675
	 */
	uint8_t alignmentFill_at_675[1] = {};
	/**
	 * Pressure for relay fan turn-on or 100% PWM demand. Must exceed the off threshold.
	 * units: kPa
	 * offset 676
	 */
	uint16_t fan2AcPressureOn;
	/**
	 * Pressure below which relay assistance turns off, or at which PWM pressure demand reaches zero.
	 * units: kPa
	 * offset 678
	 */
	uint16_t fan2AcPressureOff;
	/**
	 * offset 680
	 */
	int wizardPanelToShow;
	/**
	 * offset 684
	 */
	output_pin_e acrPin;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 686
	 */
	uint8_t alignmentFill_at_686[2] = {};
	/**
	 * Number of revolutions per kilometer for the wheels your vehicle speed sensor is connected to. Use an online calculator to determine this based on your tire size.
	 * units: revs/km
	 * offset 688
	 */
	float driveWheelRevPerKm;
	/**
	 * CANbus thread period in ms
	 * units: ms
	 * offset 692
	 */
	int canSleepPeriodMs;
	/**
	 * units: index
	 * offset 696
	 */
	int byFirmwareVersion;
	/**
	 * First analog throttle body, first sensor. See also pedalPositionAdcChannel
	 * Analog TPS inputs have 200Hz low-pass cutoff.
	 * offset 700
	 */
	adc_channel_e tps1_1AdcChannel;
	/**
	 * This is the processor input pin that the battery voltage circuit is connected to, if you are unsure of what pin to use, check the schematic that corresponds to your PCB.
	 * offset 701
	 */
	adc_channel_e vbattAdcChannel;
	/**
	 * This is the processor pin that your fuel level sensor in connected to. This is a non standard input so will need to be user defined.
	 * offset 702
	 */
	adc_channel_e fuelLevelSensor;
	/**
	 * Second throttle body position sensor, single channel so far
	 * offset 703
	 */
	adc_channel_e tps2_1AdcChannel;
	/**
	 * 0.1 is a good default value
	 * units: x
	 * offset 704
	 */
	float idle_derivativeFilterLoss;
	/**
	 * offset 708
	 */
	trigger_config_s trigger;
	/**
	 * Extra air taper amount
	 * units: %
	 * offset 720
	 */
	float airByRpmTaper;
	/**
	 * Fallback solenoid duty or @#EWG_ABBREVIATION#@ opening on sensor failure or below the RPM, TPS or MAP limits. For minimum boost with @#EWG_ABBREVIATION#@, 100% requests fully open.
	 * units: %
	 * offset 724
	 */
	uint8_t boostControlSafeDutyCycle;
	/**
	 * offset 725
	 */
	adc_channel_e mafAdcChannel;
	/**
	 * offset 726
	 */
	uint8_t acrRevolutions;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 727
	 */
	uint8_t alignmentFill_at_727[1] = {};
	/**
	 * offset 728
	 */
	int calibrationBirthday;
	/**
	 * units: volts
	 * offset 732
	 */
	float adcVcc;
	/**
	 * Magic engine phase: we compare instant MAP at X to instant MAP at x+360 angle in one complete cycle
	 * units: Deg
	 * offset 736
	 */
	float mapCamDetectionAnglePosition;
	/**
	 * Camshaft input could be used either just for engine phase detection if your trigger shape does not include cam sensor as 'primary' channel, or it could be used for Variable Valve timing on one of the camshafts.
	 * offset 740
	 */
	brain_input_pin_e camInputs[CAM_INPUTS_COUNT] = {};
	/**
	 * offset 748
	 */
	afr_sensor_s afr;
	/**
	 * Electronic throttle pedal position first channel
	 * See throttlePedalPositionSecondAdcChannel for second channel
	 * See also tps1_1AdcChannel
	 * See throttlePedalUpVoltage and throttlePedalWOTVoltage
	 * offset 768
	 */
	adc_channel_e throttlePedalPositionAdcChannel;
	/**
	 * TPS/PPS error threshold
	 * units: %
	 * offset 769
	 */
	scaled_channel<uint8_t, 10, 1> etbSplit;
	/**
	 * offset 770
	 */
	Gpio tle6240_cs;
	/**
	 * offset 772
	 */
	pin_output_mode_e tle6240_csPinMode;
	/**
	 * offset 773
	 */
	pin_output_mode_e mc33810_csPinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 774
	 */
	uint8_t alignmentFill_at_774[2] = {};
	/**
	 * @see hasBaroSensor
	 * offset 776
	 */
	air_pressure_sensor_config_s baroSensor;
	/**
	 * offset 788
	 */
	idle_hardware_s idle;
	/**
	 * Ignition timing to remove when a knock event occurs. Advice: 5% (mild), 10% (turbo/high comp.), 15% (high knock, e.g. GDI), 20% (spicy lump),
	 * units: %
	 * offset 800
	 */
	scaled_channel<uint8_t, 10, 1> knockRetardAggression;
	/**
	 * After a knock event, reapply timing at this rate.
	 * units: deg/s
	 * offset 801
	 */
	scaled_channel<uint8_t, 10, 1> knockRetardReapplyRate;
	/**
	 * Select which cam is used for engine sync. Other cams will be used only for VVT measurement, but not engine sync.
	 * offset 802
	 */
	engineSyncCam_e engineSyncCam;
	/**
	 * offset 803
	 */
	pin_output_mode_e sdCardCsPinMode;
	/**
	 * Number of turns of your vehicle speed sensor per turn of the wheels. For example if your sensor is on the transmission output, enter your axle/differential ratio. If you are using a hub-mounted sensor, enter a value of 1.0.
	 * units: ratio
	 * offset 804
	 */
	scaled_channel<uint16_t, 1000, 1> vssGearRatio;
	/**
	 * Set this so your vehicle speed signal is responsive, but not noisy. Larger value give smoother but slower response.
	 * offset 806
	 */
	uint8_t vssFilterReciprocal;
	/**
	 * Number of pulses output per revolution of the shaft where your VSS is mounted. For example, GM applications of the T56 output 17 pulses per revolution of the transmission output shaft.
	 * units: count
	 * offset 807
	 */
	uint8_t vssToothCount;
	/**
	 * Allows you to change the default load axis used for the VE table, which is typically MAP (manifold absolute pressure).
	 * offset 808
	 */
	ve_override_e idleVeOverrideMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 809
	 */
	uint8_t alignmentFill_at_809[1] = {};
	/**
	 * offset 810
	 */
	Gpio l9779_cs;
	/**
	 * offset 812
	 */
	output_pin_e injectionPins[MAX_CYLINDER_COUNT] = {};
	/**
	 * offset 836
	 */
	output_pin_e ignitionPins[MAX_CYLINDER_COUNT] = {};
	/**
	 * offset 860
	 */
	pin_output_mode_e injectionPinMode;
	/**
	 * offset 861
	 */
	pin_output_mode_e ignitionPinMode;
	/**
	 * offset 862
	 */
	output_pin_e fuelPumpPin;
	/**
	 * offset 864
	 */
	pin_output_mode_e fuelPumpPinMode;
	/**
	 * How many consecutive VVT gap rations have to match expected ranges for sync to happen
	 * units: count
	 * offset 865
	 */
	int8_t gapVvtTrackingLengthOverride;
	/**
	 * Check engine light, also malfunction indicator light. Solid while ignition is on and the engine is stopped (see malfunctionIndicatorKeyOnDisabled), blinks active error codes.
	 * offset 866
	 */
	output_pin_e malfunctionIndicatorPin;
	/**
	 * offset 868
	 */
	pin_output_mode_e malfunctionIndicatorPinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 869
	 */
	uint8_t alignmentFill_at_869[1] = {};
	/**
	 * Some cars have a switch to indicate that clutch pedal is all the way down
	 * offset 870
	 */
	switch_input_pin_e clutchDownPin;
	/**
	 * offset 872
	 */
	output_pin_e alternatorControlPin;
	/**
	 * offset 874
	 */
	pin_output_mode_e alternatorControlPinMode;
	/**
	 * offset 875
	 */
	pin_input_mode_e clutchDownPinMode;
	/**
	 * offset 876
	 */
	Gpio digitalPotentiometerChipSelect[DIGIPOT_COUNT] = {};
	/**
	 * offset 884
	 */
	pin_output_mode_e electronicThrottlePin1Mode;
	/**
	 * offset 885
	 */
	spi_device_e max31855spiDevice;
	/**
	 * offset 886
	 */
	Gpio debugTriggerSync;
	/**
	 * offset 888
	 */
	Gpio debugTriggerState;
	/**
	 * Digital Potentiometer is used by stock ECU stimulation code
	 * offset 890
	 */
	spi_device_e digitalPotentiometerSpiDevice;
	/**
	 * offset 891
	 */
	pin_input_mode_e brakePedalPinMode;
	/**
	 * offset 892
	 */
	Gpio mc33972_cs;
	/**
	 * offset 894
	 */
	pin_output_mode_e mc33972_csPinMode;
	/**
	 * Useful in Research&Development phase
	 * offset 895
	 */
	adc_channel_e auxFastSensor1_adcChannel;
	/**
	 * First throttle body, second sensor.
	 * offset 896
	 */
	adc_channel_e tps1_2AdcChannel;
	/**
	 * Second throttle body, second sensor.
	 * offset 897
	 */
	adc_channel_e tps2_2AdcChannel;
	/**
	 * Electronic throttle pedal position input
	 * Second channel
	 * See also tps1_1AdcChannel
	 * See throttlePedalSecondaryUpVoltage and throttlePedalSecondaryWOTVoltage
	 * offset 898
	 */
	adc_channel_e throttlePedalPositionSecondAdcChannel;
	/**
	 * AFR, WBO, EGO - whatever you like to call it
	 * offset 899
	 */
	ego_sensor_e afr_type;
	/**
	 * offset 900
	 */
	Gpio mc33810_cs[C_MC33810_COUNT] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 902
	 */
	uint8_t alignmentFill_at_902[2] = {};
	/**
	 * 0.1 is a good default value
	 * units: x
	 * offset 904
	 */
	float idle_antiwindupFreq;
	/**
	 * offset 908
	 */
	brain_input_pin_e triggerInputPins[TRIGGER_INPUT_PIN_COUNT] = {};
	/**
	 * Minimum allowed time for the boost phase. If the boost target current is reached before this time elapses, it is assumed that the injector has failed short circuit.
	 * units: us
	 * offset 912
	 */
	uint16_t mc33_t_min_boost;
	/**
	 * Ratio between the wheels and your transmission output.
	 * units: ratio
	 * offset 914
	 */
	scaled_channel<uint16_t, 100, 1> finalGearRatio;
	/**
	 * offset 916
	 */
	brain_input_pin_e tcuInputSpeedSensorPin;
	/**
	 * offset 918
	 */
	uint8_t tcuInputSpeedSensorTeeth;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 919
	 */
	uint8_t alignmentFill_at_919[1] = {};
	/**
	 * Each rusEFI piece can provide synthetic trigger signal for external ECU. Sometimes these wires are routed back into trigger inputs of the same rusEFI board.
	 * See also directSelfStimulation which is different.
	 * offset 920
	 */
	Gpio triggerSimulatorPins[TRIGGER_SIMULATOR_PIN_COUNT] = {};
	/**
	 * units: g/s
	 * offset 924
	 */
	scaled_channel<uint16_t, 1000, 1> fordInjectorSmallPulseSlope;
	/**
	 * offset 926
	 */
	pin_output_mode_e triggerSimulatorPinModes[TRIGGER_SIMULATOR_PIN_COUNT] = {};
	/**
	 * offset 928
	 */
	adc_channel_e maf2AdcChannel;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 929
	 */
	uint8_t alignmentFill_at_929[1] = {};
	/**
	 * On-off O2 sensor heater control. 'ON' if engine is running, 'OFF' if stopped or cranking.
	 * offset 930
	 */
	output_pin_e o2heaterPin;
	/**
	 * offset 932
	 */
	pin_output_mode_e o2heaterPinModeTodO;
	/**
	 * units: RPM
	 * offset 933
	 */
	scaled_channel<uint8_t, 1, 100> lambdaProtectionMinRpm;
	/**
	 * units: %
	 * offset 934
	 */
	scaled_channel<uint8_t, 1, 10> lambdaProtectionMinLoad;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 935
	 */
	uint8_t alignmentFill_at_935[1] = {};
	/**
	offset 936 bit 0 */
	bool is_enabled_spi_1 : 1 {};
	/**
	offset 936 bit 1 */
	bool is_enabled_spi_2 : 1 {};
	/**
	offset 936 bit 2 */
	bool is_enabled_spi_3 : 1 {};
	/**
	offset 936 bit 3 */
	bool isSdCardEnabled : 1 {};
	/**
	 * Use 11 bit (standard) or 29 bit (extended) IDs for rusEFI verbose CAN format.
	offset 936 bit 4 */
	bool rusefiVerbose29b : 1 {};
	/**
	offset 936 bit 5 */
	bool rethrowHardFault : 1 {};
	/**
	offset 936 bit 6 */
	bool verboseQuad : 1 {};
	/**
	 * This setting should only be used if you have a stepper motor idle valve and a stepper motor driver installed.
	offset 936 bit 7 */
	bool useStepperIdle : 1 {};
	/**
	offset 936 bit 8 */
	bool lambdaProtectionEnable : 1 {};
	/**
	offset 936 bit 9 */
	bool verboseTLE8888 : 1 {};
	/**
	 * CAN broadcast using custom rusEFI protocol
	offset 936 bit 10 */
	bool enableVerboseCanTx : 1 {};
	/**
	offset 936 bit 11 */
	bool externalRusEfiGdiModule : 1 {};
	/**
	 * Sample MAP during only one cylinder's intake per engine cycle instead of every cylinder.
	 * Enable for individual throttle bodies, where the MAP sensor reads a single runner with its own pressure pulses. Leave disabled for a shared plenum or single throttle so every intake event is averaged together for a smoother reading.
	offset 936 bit 12 */
	bool measureMapOnlyInOneCylinder : 1 {};
	/**
	offset 936 bit 13 */
	bool stepperForceParkingEveryRestart : 1 {};
	/**
	 * If enabled, RPM is estimated from ~90 degrees of rotation using tooth timestamps collected even before trigger sync, and fuel/ignition scheduling starts as soon as the trigger syncs (sequential ignition temporarily runs as wasted spark until full phase sync). As soon as the trigger syncs plus 90 degrees rotation, fuel and ignition events will occur. If disabled, worst case may require up to 4 full crank rotations before any events are scheduled.
	offset 936 bit 14 */
	bool isFasterEngineSpinUpEnabled : 1 {};
	/**
	 * Enable fuel cutoff in the selected Overrun, Decel or Both mode. Coolant, MAP, tuning and Lua guards apply to every mode.
	offset 936 bit 15 */
	bool coastingFuelCutEnabled : 1 {};
	/**
	 * Override the IAC position during overrun conditions to help reduce engine breaking, this can be helpful for large engines in light weight cars or engines that have trouble returning to idle.
	offset 936 bit 16 */
	bool useIacTableForCoasting : 1 {};
	/**
	offset 936 bit 17 */
	bool useNoiselessTriggerDecoder : 1 {};
	/**
	offset 936 bit 18 */
	bool useIdleTimingPidControl : 1 {};
	/**
	 * Allows disabling the ETB when the engine is stopped. You may not like the power draw or PWM noise from the motor, so this lets you turn it off until it's necessary.
	offset 936 bit 19 */
	bool disableEtbWhenEngineStopped : 1 {};
	/**
	offset 936 bit 20 */
	bool is_enabled_spi_4 : 1 {};
	/**
	 * Disable the electronic throttle motor and DC idle motor for testing.
	 * This mode is for testing ETB/DC idle position sensors, etc without actually driving the throttle.
	offset 936 bit 21 */
	bool pauseEtbControl : 1 {};
	/**
	offset 936 bit 22 */
	bool verboseKLine : 1 {};
	/**
	offset 936 bit 23 */
	bool idleIncrementalPidCic : 1 {};
	/**
	 * AEM X-Series or rusEFI Wideband
	offset 936 bit 24 */
	bool enableAemXSeries : 1 {};
	/**
	offset 936 bit 25 */
	bool modeledFlowIdle : 1 {};
	/**
	offset 936 bit 26 */
	bool isTuningDetectorEnabled : 1 {};
	/**
	offset 936 bit 27 */
	bool useAbsolutePressureForLagTime : 1 {};
	/**
	 * When returning to idle from coasting, start the closed-loop RPM target at the RPM the engine has on entering idle (no higher than normal target + 'RPM upper limit'), then ramp it down to the normal target over the 'Ramp target duration'. Helps prevent RPM from dipping below the idle target on return to idle.
	offset 936 bit 28 */
	bool idleReturnTargetRamp : 1 {};
	/**
	offset 936 bit 29 */
	bool useInjectorFlowLinearizationTable : 1 {};
	/**
	 * If enabled we use two H-bridges to drive stepper idle air valve
	offset 936 bit 30 */
	bool useHbridgesToDriveIdleStepper : 1 {};
	/**
	offset 936 bit 31 */
	bool multisparkEnable : 1 {};
	/**
	 * Enables absolute ignition timing control during launch (sets timing to the "Absolute Timing at Launch" value).
	offset 940 bit 0 */
	bool enableLaunchRetard : 1 {};
	/**
	offset 940 bit 1 */
	bool canInputBCM : 1 {};
	/**
	 * This property is useful if using rusEFI as TCM or BCM only
	offset 940 bit 2 */
	bool consumeObdSensors : 1 {};
	/**
	 * Read VSS from OEM CAN bus according to selected CAN vehicle configuration.
	offset 940 bit 3 */
	bool enableCanVss : 1 {};
	/**
	 * If enabled, adjust at a constant rate instead of a rate proportional to the current lambda error. This mode may be easier to tune, and more tolerant of sensor noise.
	offset 940 bit 4 */
	bool stftIgnoreErrorMagnitude : 1 {};
	/**
	offset 940 bit 5 */
	bool vvtBooleanForVerySpecialCases : 1 {};
	/**
	offset 940 bit 6 */
	bool enableSoftwareKnock : 1 {};
	/**
	 * Verbose info in console below engineSnifferRpmThreshold
	offset 940 bit 7 */
	bool verboseVVTDecoding : 1 {};
	/**
	offset 940 bit 8 */
	bool invertCamVVTSignal : 1 {};
	/**
	 * When set to yes, it enables intake air temperature-based corrections for Alpha-N tuning strategies.
	offset 940 bit 9 */
	bool alphaNUseIat : 1 {};
	/**
	offset 940 bit 10 */
	bool knockBankCyl1 : 1 {};
	/**
	offset 940 bit 11 */
	bool knockBankCyl2 : 1 {};
	/**
	offset 940 bit 12 */
	bool knockBankCyl3 : 1 {};
	/**
	offset 940 bit 13 */
	bool knockBankCyl4 : 1 {};
	/**
	offset 940 bit 14 */
	bool knockBankCyl5 : 1 {};
	/**
	offset 940 bit 15 */
	bool knockBankCyl6 : 1 {};
	/**
	offset 940 bit 16 */
	bool knockBankCyl7 : 1 {};
	/**
	offset 940 bit 17 */
	bool knockBankCyl8 : 1 {};
	/**
	offset 940 bit 18 */
	bool knockBankCyl9 : 1 {};
	/**
	offset 940 bit 19 */
	bool knockBankCyl10 : 1 {};
	/**
	offset 940 bit 20 */
	bool knockBankCyl11 : 1 {};
	/**
	offset 940 bit 21 */
	bool knockBankCyl12 : 1 {};
	/**
	offset 940 bit 22 */
	bool tcuEnabled : 1 {};
	/**
	 * If enabled we use four Push-Pull outputs to directly drive stepper idle air valve coils
	offset 940 bit 23 */
	bool useRawOutputToDriveIdleStepper : 1 {};
	/**
	 * Print incoming and outgoing second bus CAN messages in rusEFI console
	offset 940 bit 24 */
	bool verboseCan2 : 1 {};
	/**
	 * De-energize the @#WG_IN_SENTENCE#@ motor when the engine stops. Position calibration can still drive the motor with the engine stopped.
	offset 940 bit 25 */
	bool disableEwgWhenEngineStopped : 1 {};
	/**
	offset 940 bit 26 */
	bool unusedBit_366_26 : 1 {};
	/**
	offset 940 bit 27 */
	bool unusedBit_366_27 : 1 {};
	/**
	offset 940 bit 28 */
	bool unusedBit_366_28 : 1 {};
	/**
	offset 940 bit 29 */
	bool unusedBit_366_29 : 1 {};
	/**
	offset 940 bit 30 */
	bool unusedBit_366_30 : 1 {};
	/**
	offset 940 bit 31 */
	bool unusedBit_366_31 : 1 {};
	/**
	 * offset 944
	 */
	brain_input_pin_e logicAnalyzerPins[LOGIC_ANALYZER_CHANNEL_COUNT] = {};
	/**
	 * offset 952
	 */
	pin_output_mode_e mainRelayPinMode;
	/**
	 * Time after ignition turn-off before the main relay is disabled.
	 * units: s
	 * offset 953
	 */
	uint8_t mainRelayDisableTime;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 954
	 */
	uint8_t alignmentFill_at_954[2] = {};
	/**
	 * offset 956
	 */
	uint32_t verboseCanBaseAddress;
	/**
	 * Boost Voltage
	 * units: v
	 * offset 960
	 */
	uint8_t mc33_hvolt;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 961
	 */
	uint8_t alignmentFill_at_961[1] = {};
	/**
	 * Minimum MAP before closed loop boost is enabled. Use to prevent misbehavior upon entering boost.
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 962
	 */
	uint16_t minimumBoostClosedLoopMap;
	/**
	 * The percentage of ignition events to cut when entering the launch control window (e.g., at Launch RPM minus Launch Control Window).
	 * units: %
	 * offset 964
	 */
	int8_t initialIgnitionCutPercent;
	/**
	 * The percentage of ignition events to cut when the engine speed reaches the end of the corrections RPM (Launch RPM minus Launch Corrections End RPM). Between the start of the window and the end of corrections RPM, the cut percentage interpolates linearly from initial to final cut percentage.
	 * units: %
	 * offset 965
	 */
	int8_t finalIgnitionCutPercentBeforeLaunch;
	/**
	 * offset 966
	 */
	gppwm_channel_e boostOpenLoopYAxis;
	/**
	 * offset 967
	 */
	spi_device_e l9779spiDevice;
	/**
	 * offset 968
	 */
	imu_type_e imuType;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 969
	 */
	uint8_t alignmentFill_at_969[1] = {};
	/**
	 * How far above idle speed do we consider idling, i.e. coasting detection threshold.
	 * For example, if target = 800, this param = 200, then anything below 1000 RPM is considered idle.
	 * units: RPM
	 * offset 970
	 */
	int16_t idlePidRpmUpperLimit;
	/**
	 * Apply nonlinearity correction below a pulse of this duration. Pulses longer than this duration will receive no adjustment.
	 * units: ms
	 * offset 972
	 */
	scaled_channel<uint16_t, 1000, 1> applyNonlinearBelowPulse;
	/**
	 * offset 974
	 */
	Gpio lps25BaroSensorScl;
	/**
	 * offset 976
	 */
	Gpio lps25BaroSensorSda;
	/**
	 * offset 978
	 */
	brain_input_pin_e vehicleSpeedSensorInputPin;
	/**
	 * Some vehicles have a switch to indicate that clutch pedal is all the way up
	 * offset 980
	 */
	switch_input_pin_e clutchUpPin;
	/**
	 * offset 982
	 */
	InjectorNonlinearMode injectorNonlinearMode;
	/**
	 * offset 983
	 */
	pin_input_mode_e clutchUpPinMode;
	/**
	 * offset 984
	 */
	Gpio max31855_cs[EGT_CHANNEL_COUNT] = {};
	/**
	 * Continental/GM flex fuel sensor, 50-150hz type
	 * offset 1000
	 */
	brain_input_pin_e flexSensorPin;
	/**
	 * Since torque reduction pin is usually shared with launch control, most people have an RPM where behavior under that is Launch Control, over that is Flat Shift/Torque Reduction
	 * units: rpm
	 * offset 1002
	 */
	uint16_t torqueReductionArmingRpm;
	/**
	 * offset 1004
	 */
	pin_output_mode_e stepperDirectionPinMode;
	/**
	 * offset 1005
	 */
	spi_device_e mc33972spiDevice;
	/**
	 * Stoichiometric ratio for your secondary fuel. This value is used when the Flex Fuel sensor indicates E100, typically 9.0
	 * units: :1
	 * offset 1006
	 */
	scaled_channel<uint8_t, 10, 1> stoichRatioSecondary;
	/**
	 * Maximum allowed ETB position. Some throttles go past fully open, so this allows you to limit it to fully open.
	 * units: %
	 * offset 1007
	 */
	uint8_t etbMaximumPosition;
	/**
	 * Rate the ECU will log to the SD card, in hz (log lines per second).
	 * units: hz
	 * offset 1008
	 */
	uint16_t sdCardLogFrequency;
	/**
	 * offset 1010
	 */
	adc_channel_e idlePositionChannel;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1011
	 */
	uint8_t alignmentFill_at_1011[1] = {};
	/**
	 * The RPM difference below the Launch RPM at which corrections (timing retard interpolation and/or ignition cut ramp) reach their final/maximum target. For example, if Launch RPM is 4000, and this is 50, corrections reach their final target at 3950 RPM.
	 * units: RPM
	 * offset 1012
	 */
	uint16_t launchCorrectionsEndRpm;
	/**
	 * offset 1014
	 */
	output_pin_e starterRelayDisablePin;
	/**
	 * On some vehicles we can disable starter once engine is already running
	 * offset 1016
	 */
	pin_output_mode_e starterRelayDisablePinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1017
	 */
	uint8_t alignmentFill_at_1017[1] = {};
	/**
	 * Some Subaru and some Mazda use double-solenoid idle air valve
	 * offset 1018
	 */
	output_pin_e secondSolenoidPin;
	/**
	 * See also starterControlPin
	 * offset 1020
	 */
	switch_input_pin_e startStopButtonPin;
	/**
	 * units: RPM
	 * offset 1022
	 */
	scaled_channel<uint8_t, 1, 100> lambdaProtectionRestoreRpm;
	/**
	 * offset 1023
	 */
	pin_output_mode_e acRelayPinMode;
	/**
	 * This many MAP samples are used to estimate the current MAP. This many samples are considered, and the minimum taken. Recommended value is 1 for single-throttle engines, and your number of cylinders for individual throttle bodies.
	 * units: count
	 * offset 1024
	 */
	int mapMinBufferLength;
	/**
	 * Below this throttle position, the engine is considered idling. If you have an electronic throttle, this checks accelerator pedal position instead of throttle position, and should be set to 1-2%.
	 * units: %
	 * offset 1028
	 */
	int16_t idlePidDeactivationTpsThreshold;
	/**
	 * units: %
	 * offset 1030
	 */
	int16_t stepperParkingExtraSteps;
	/**
	 * Closed voltage for secondary throttle position sensor
	 * offset 1032
	 */
	tps_limit_t tps1SecondaryMin;
	/**
	 * Fully opened voltage for secondary throttle position sensor
	 * offset 1034
	 */
	tps_limit_t tps1SecondaryMax;
	/**
	 * Maximum time to crank starter when start/stop button is pressed
	 * units: Seconds
	 * offset 1036
	 */
	uint16_t startCrankingDuration;
	/**
	 * This pin is used for debugging - snap a logic analyzer on it and see if it's ever high
	 * offset 1038
	 */
	Gpio triggerErrorPin;
	/**
	 * offset 1040
	 */
	pin_output_mode_e triggerErrorPinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1041
	 */
	uint8_t alignmentFill_at_1041[1] = {};
	/**
	 * offset 1042
	 */
	output_pin_e acRelayPin;
	/**
	 * units: %
	 * offset 1044
	 */
	uint8_t lambdaProtectionMinTps;
	/**
	 * Only respond once lambda is out of range for this period of time. Use to avoid transients triggering lambda protection when not needed
	 * units: s
	 * offset 1045
	 */
	scaled_channel<uint8_t, 10, 1> lambdaProtectionTimeout;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1046
	 */
	uint8_t alignmentFill_at_1046[2] = {};
	/**
	 * offset 1048
	 */
	script_setting_t scriptSetting[SCRIPT_SETTING_COUNT] = {};
	/**
	 * offset 1080
	 */
	Gpio spi1mosiPin;
	/**
	 * offset 1082
	 */
	Gpio spi1misoPin;
	/**
	 * offset 1084
	 */
	Gpio spi1sckPin;
	/**
	 * offset 1086
	 */
	Gpio spi2mosiPin;
	/**
	 * offset 1088
	 */
	Gpio spi2misoPin;
	/**
	 * offset 1090
	 */
	Gpio spi2sckPin;
	/**
	 * offset 1092
	 */
	Gpio spi3mosiPin;
	/**
	 * offset 1094
	 */
	Gpio spi3misoPin;
	/**
	 * offset 1096
	 */
	Gpio spi3sckPin;
	/**
	 * UNUSED
	 * Will remove in 2026 for sure
	 * Saab Combustion Detection Module knock signal input pin
	 * also known as Saab Ion Sensing Module
	 * offset 1098
	 */
	Gpio cdmInputPin;
	/**
	 * offset 1100
	 */
	uart_device_e consoleUartDevice;
	/**
	 * offset 1101
	 */
	can_broadcast_channel_e canBroadcastUseChannel;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1102
	 */
	uint8_t alignmentFill_at_1102[2] = {};
	/**
	 * offset 1104
	 */
	dc_io etbIo[ETB_COUNT] = {};
	/**
	 * offset 1120
	 */
	switch_input_pin_e ALSActivatePin;
	/**
	 * offset 1122
	 */
	switch_input_pin_e launchActivatePin;
	/**
	 * offset 1124
	 */
	pid_s boostPid;
	/**
	 * offset 1144
	 */
	boostType_e boostType;
	/**
	 * offset 1145
	 */
	pin_input_mode_e ignitionKeyDigitalPinMode;
	/**
	 * offset 1146
	 */
	switch_input_pin_e ignitionKeyDigitalPin;
	/**
	 * units: Hz
	 * offset 1148
	 */
	int boostPwmFrequency;
	/**
	 * offset 1152
	 */
	launchActivationMode_e launchActivationMode;
	/**
	 * offset 1153
	 */
	antiLagActivationMode_e antiLagActivationMode;
	/**
	 * offset 1154
	 */
	cranking_condition_e crankingCondition;
	/**
	 * TPS history window for additive AE. The detector selects an adjacent-sample step within this window. A longer window keeps an older step eligible longer. Zero disables additive AE. MAP Prediction derives its history from the duration curve. Lua ignores this setting.
	 * units: sec
	 * offset 1155
	 */
	scaled_channel<uint8_t, 20, 1> tpsAccelLookback;
	/**
	 * Deceleration is detected when the largest signed TPS change between adjacent samples in the history is below the negative of this threshold. Units are TPS percentage points per sample (50 ms). A zero or positive change elsewhere in the history can mask a throttle-closing step.
	 * units: %/sample
	 * offset 1156
	 */
	float tpsDecelEnleanmentThreshold;
	/**
	 * Scale fuel reduction from the selected TPS closing step in additive modes. Larger values increase reduction. RPM and flex multipliers also apply. Fractional-pump processing can suppress the reduction. This setting is independent of DFCO and ignored by MAP Prediction and Lua.
	 * units: coeff
	 * offset 1160
	 */
	float tpsDecelEnleanmentMultiplier;
	/**
	 * Select transient enrichment strategy. MS Adder uses milliseconds. Percent Adder uses fractions. MAP Prediction corrects Speed Density MAP. Lua supplies extra g/cylinder/cycle with setAccelEnrichment(grams), refreshed before 200 ms. Wall wetting is independent.
	 * offset 1164
	 */
	accel_enrichment_mode_e accelEnrichmentMode;
	/**
	 * Pause closed loop fueling after deceleration fuel cut occurs. Set this to a little longer than however long is required for normal fueling behavior to resume after fuel cut.
	 * units: sec
	 * offset 1165
	 */
	scaled_channel<uint8_t, 10, 1> noFuelTrimAfterDfcoTime;
	/**
	 * Pause closed loop fueling after acceleration fuel occurs. Set this to a little longer than however long is required for normal fueling behavior to resume after fuel accel.
	 * units: sec
	 * offset 1166
	 */
	scaled_channel<uint8_t, 10, 1> noFuelTrimAfterAccelTime;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1167
	 */
	uint8_t alignmentFill_at_1167[1] = {};
	/**
	 * Launch disabled above this speed if setting is above zero
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 1168
	 */
	int launchSpeedThreshold;
	/**
	 * The RPM window before the Launch RPM where launch control strategies (like retard/cut) begin to activate. For example, if Launch RPM is 4000 and Window is 500, activation starts at 3500 RPM.
	 * units: RPM
	 * offset 1172
	 */
	int launchRpmWindow;
	/**
	 * units: ms
	 * offset 1176
	 */
	float triggerEventsTimeoutMs;
	/**
	 * A higher alpha (closer to 1) means the EMA reacts more quickly to changes in the data.
	 * '100%' means no filtering, 98% would be some filtering.
	 * units: percent
	 * offset 1180
	 */
	float ppsExpAverageAlpha;
	/**
	 * A higher alpha (closer to 1) means the EMA reacts more quickly to changes in the data.
	 * '1' means no filtering, 0.98 would be some filtering.
	 * offset 1184
	 */
	float mapExpAverageAlpha;
	/**
	 * offset 1188
	 */
	float magicNumberAvailableForDevTricks;
	/**
	 * offset 1192
	 */
	float turbochargerFilter;
	/**
	 * offset 1196
	 */
	int launchTpsThreshold;
	/**
	 * offset 1200
	 */
	float launchActivateDelay;
	/**
	 * offset 1204
	 */
	stft_s stft;
	/**
	 * offset 1232
	 */
	ltft_s ltft;
	/**
	 * offset 1248
	 */
	dc_io stepperDcIo[DC_PER_STEPPER] = {};
	/**
	 * For example, BMW, GM or Chevrolet
	 * REQUIRED for rusEFI Online
	 * offset 1264
	 */
	vehicle_info_t engineMake;
	/**
	 * For example, LS1 or NB2
	 * REQUIRED for rusEFI Online
	 * offset 1296
	 */
	vehicle_info_t engineCode;
	/**
	 * For example, Hunchback or Orange Miata
	 * Vehicle name has to be unique between your vehicles.
	 * REQUIRED for rusEFI Online
	 * offset 1328
	 */
	vehicle_info_t vehicleName;
	/**
	 * offset 1360
	 */
	output_pin_e tcu_solenoid[TCU_SOLENOID_COUNT] = {};
	/**
	 * offset 1372
	 */
	dc_function_e etbFunctions[ETB_COUNT] = {};
	/**
	 * offset 1374
	 */
	spi_device_e drv8860spiDevice;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1375
	 */
	uint8_t alignmentFill_at_1375[1] = {};
	/**
	 * offset 1376
	 */
	Gpio drv8860_cs;
	/**
	 * offset 1378
	 */
	pin_output_mode_e drv8860_csPinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1379
	 */
	uint8_t alignmentFill_at_1379[1] = {};
	/**
	 * offset 1380
	 */
	Gpio drv8860_miso;
	/**
	 * offset 1382
	 */
	output_pin_e luaOutputPins[LUA_PWM_COUNT] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1398
	 */
	uint8_t alignmentFill_at_1398[2] = {};
	/**
	 * Angle between cam sensor and VVT zero position
	 * units: value
	 * offset 1400
	 */
	float vvtOffsets[CAM_INPUTS_COUNT] = {};
	/**
	 * offset 1416
	 */
	vr_threshold_s vrThreshold[VR_THRESHOLD_COUNT] = {};
	/**
	 * Closed voltage for secondary throttle position sensor
	 * offset 1464
	 */
	tps_limit_t tps2SecondaryMin;
	/**
	 * Fully opened voltage for secondary throttle position sensor
	 * offset 1466
	 */
	tps_limit_t tps2SecondaryMax;
	/**
	 * Select which bus the wideband controller is attached to.
	offset 1468 bit 0 */
	bool widebandOnSecondBus : 1 {};
	/**
	 * Enables lambda sensor closed loop feedback for fuelling.
	offset 1468 bit 1 */
	bool fuelClosedLoopCorrectionEnabled : 1 {};
	/**
	 * Write SD card log even when powered by USB
	offset 1468 bit 2 */
	bool alwaysWriteSdCard : 1 {};
	/**
	 * Second harmonic (aka double) is usually quieter background noise
	offset 1468 bit 3 */
	bool knockDetectionUseDoubleFrequency : 1 {};
	/**
	 * Unlocking only via rusEFI console. Use 'reset to default firmware' if pincode is lost.
	offset 1468 bit 4 */
	bool yesUnderstandLocking : 1 {};
	/**
	 * Sometimes we have a performance issue while printing error
	offset 1468 bit 5 */
	bool silentTriggerError : 1 {};
	/**
	offset 1468 bit 6 */
	bool useLinearCltSensor : 1 {};
	/**
	offset 1468 bit 7 */
	bool canReadEnabled : 1 {};
	/**
	 * See also can1ListenMode
	offset 1468 bit 8 */
	bool canWriteEnabled : 1 {};
	/**
	offset 1468 bit 9 */
	bool useLinearIatSensor : 1 {};
	/**
	offset 1468 bit 10 */
	bool enableOilPressureProtect : 1 {};
	/**
	 * Treat milliseconds value as duty cycle value, i.e. 0.5ms would become 50%
	offset 1468 bit 11 */
	bool tachPulseDurationAsDutyCycle : 1 {};
	/**
	 * This enables smart alternator control and activates the extra alternator settings.
	offset 1468 bit 12 */
	bool isAlternatorControlEnabled : 1 {};
	/**
	 * https://wiki.rusefi.com/Trigger-Configuration-Guide
	 * This setting flips the signal from the primary engine speed sensor.
	offset 1468 bit 13 */
	bool invertPrimaryTriggerSignal : 1 {};
	/**
	 * https://wiki.rusefi.com/Trigger-Configuration-Guide
	 * This setting flips the signal from the secondary engine speed sensor.
	offset 1468 bit 14 */
	bool invertSecondaryTriggerSignal : 1 {};
	/**
	 * When enabled, this option cuts the fuel supply when the RPM limit is reached. Cutting fuel provides a smoother limiting action; however, it may lead to slightly higher combustion chamber temperatures since unburned fuel is not present to cool the combustion process.
	offset 1468 bit 15 */
	bool cutFuelOnHardLimit : 1 {};
	/**
	 * When selected, this option cuts the spark to limit RPM. Cutting spark can produce flames from the exhaust due to unburned fuel igniting in the exhaust system. Additionally, this unburned fuel can help cool the combustion chamber, which may be beneficial in high-performance applications.
	 * Be careful enabling this: some engines are known to self-disassemble their valvetrain with a spark cut. Fuel cut is much safer.
	offset 1468 bit 16 */
	bool cutSparkOnHardLimit : 1 {};
	/**
	offset 1468 bit 17 */
	bool launchFuelCutEnable : 1 {};
	/**
	 * Enables or disables ignition/spark cut during launch control.
	offset 1468 bit 18 */
	bool launchSparkCutEnable : 1 {};
	/**
	offset 1468 bit 19 */
	bool torqueReductionEnabled : 1 {};
	/**
	 * When we sync cam sensor is that first or second full engine revolution of the four stroke cycle?
	offset 1468 bit 20 */
	bool camSyncOnSecondCrankRevolution : 1 {};
	/**
	offset 1468 bit 21 */
	bool limitTorqueReductionTime : 1 {};
	/**
	 * Are you a developer troubleshooting TS over CAN ISO/TP?
	offset 1468 bit 22 */
	bool verboseIsoTp : 1 {};
	/**
	 * In this mode only trigger events go into engine sniffer and not coils/injectors etc
	offset 1468 bit 23 */
	bool engineSnifferFocusOnInputs : 1 {};
	/**
	offset 1468 bit 24 */
	bool twoStroke : 1 {};
	/**
	 * Where is your primary skipped wheel located?
	offset 1468 bit 25 */
	bool skippedWheelOnCam : 1 {};
	/**
	 * Manual uses the configured shift trigger. Automatic uses torque reduction requests from the Purple 8HP gateway and the spark efficiency curves.
	offset 1468 bit 26 */
	bool torqueReductionAutomatic : 1 {};
	/**
	offset 1468 bit 27 */
	bool unusedBit_513_27 : 1 {};
	/**
	offset 1468 bit 28 */
	bool unusedBit_513_28 : 1 {};
	/**
	offset 1468 bit 29 */
	bool unusedBit_513_29 : 1 {};
	/**
	offset 1468 bit 30 */
	bool unusedBit_513_30 : 1 {};
	/**
	offset 1468 bit 31 */
	bool unusedBit_513_31 : 1 {};
	/**
	 * A/C button input
	 * offset 1472
	 */
	switch_input_pin_e acSwitch;
	/**
	 * offset 1474
	 */
	adc_channel_e vRefAdcChannel;
	/**
	 * Expected neutral position
	 * units: %
	 * offset 1475
	 */
	uint8_t etbNeutralPosition;
	/**
	 * See also idleRpmPid
	 * offset 1476
	 */
	idle_mode_e idleMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1477
	 */
	uint8_t alignmentFill_at_1477[3] = {};
	/**
	offset 1480 bit 0 */
	bool isInjectionEnabled : 1 {};
	/**
	offset 1480 bit 1 */
	bool isIgnitionEnabled : 1 {};
	/**
	 * When enabled if TPS is held above 95% no fuel is injected while cranking to clear excess fuel from the cylinders.
	offset 1480 bit 2 */
	bool isCylinderCleanupEnabled : 1 {};
	/**
	 * Should we use tables to vary tau/beta based on CLT/MAP, or just with fixed values?
	offset 1480 bit 3 */
	bool complexWallModel : 1 {};
	/**
	 * RPM is measured based on last 720 degrees while instant RPM is measured based on the last 90 degrees of crank revolution
	offset 1480 bit 4 */
	bool alwaysInstantRpm : 1 {};
	/**
	offset 1480 bit 5 */
	bool isMapAveragingEnabled : 1 {};
	/**
	 * This activates a separate ignition timing table for idle conditions, this can help idle stability by using ignition retard and advance either side of the desired idle speed. Extra advance at low idle speeds will prevent stalling and extra retard at high idle speeds can help reduce engine power and slow the idle speed.
	offset 1480 bit 6 */
	bool useSeparateAdvanceForIdle : 1 {};
	/**
	offset 1480 bit 7 */
	bool isWaveAnalyzerEnabled : 1 {};
	/**
	 * This activates a separate fuel table for Idle, this allows fine tuning of the idle fuelling.
	offset 1480 bit 8 */
	bool useSeparateVeForIdle : 1 {};
	/**
	 * Verbose info in console below engineSnifferRpmThreshold
	offset 1480 bit 9 */
	bool verboseTriggerSynchDetails : 1 {};
	/**
	offset 1480 bit 10 */
	bool hondaK : 1 {};
	/**
	 * This is needed if your coils are individually wired (COP) and you wish to use batch ignition (Wasted Spark).
	offset 1480 bit 11 */
	bool twoWireBatchIgnition : 1 {};
	/**
	 * Read MAP sensor on ECU start-up to use as baro value.
	offset 1480 bit 12 */
	bool useFixedBaroCorrFromMap : 1 {};
	/**
	 * In Constant mode, timing is automatically tapered to running as RPM increases.
	 * In Table mode, the "Cranking ignition advance" table is used directly.
	offset 1480 bit 13 */
	bool useSeparateAdvanceForCranking : 1 {};
	/**
	 * This enables the various ignition corrections during cranking (IAT, CLT and PID idle).
	 * You probably don't need this.
	offset 1480 bit 14 */
	bool useAdvanceCorrectionsForCranking : 1 {};
	/**
	 * Enable flex-fuel compensation for engine start. When on (and a flex fuel sensor is present) the cranking coolant multiplier and the priming pulse mass each come from a 2D table over coolant and ethanol % (crankingFuelFlexTable / primeFlexTable, 4-row ethanol axis) instead of their 1D coolant curves. When off, the 1D curves (crankingFuelCoef / primeValues) are used.
	offset 1480 bit 15 */
	bool flexCranking : 1 {};
	/**
	 * Shared CLT/ethanol compensation for additive TPS AE and wall-film tau/beta. AE multiplier applies only to MS/Percent Adder. tau/beta apply in every AE strategy and Basic/Advanced. Requires a registered ethanol sensor. Does not control base stoichiometry, cranking or priming.
	offset 1480 bit 16 */
	bool flexFuelTransientComp : 1 {};
	/**
	 * This flag allows to use a special 'PID Multiplier' table (0.0-1.0) to compensate for nonlinear nature of IAC-RPM controller
	offset 1480 bit 17 */
	bool useIacPidMultTable : 1 {};
	/**
	offset 1480 bit 18 */
	bool isBoostControlEnabled : 1 {};
	/**
	 * Gradually interpolates the ignition timing from the base timing table value down to the target "Absolute Timing at Launch" value, starting from the beginning of the launch window.
	offset 1480 bit 19 */
	bool launchSmoothRetard : 1 {};
	/**
	 * Some engines are OK running semi-random sequential while other engine require phase synchronization
	offset 1480 bit 20 */
	bool isPhaseSyncRequiredForIgnition : 1 {};
	/**
	 * If enabled, use a curve for RPM limit (based on coolant temperature) instead of a constant value.
	offset 1480 bit 21 */
	bool useCltBasedRpmLimit : 1 {};
	/**
	 * If enabled, don't wait for engine start to heat O2 sensors.
	 * WARNING: this will reduce the life of your sensor, as condensation in the exhaust from a cold start can crack the sensing element.
	offset 1480 bit 22 */
	bool forceO2Heating : 1 {};
	/**
	 * If increased VVT duty cycle increases the indicated VVT angle, set this to 'advance'. If it decreases, set this to 'retard'. Most intake cams use 'advance', and most exhaust cams use 'retard'.
	offset 1480 bit 23 */
	bool invertVvtControlIntake : 1 {};
	/**
	 * If increased VVT duty cycle increases the indicated VVT angle, set this to 'advance'. If it decreases, set this to 'retard'. Most intake cams use 'advance', and most exhaust cams use 'retard'.
	offset 1480 bit 24 */
	bool invertVvtControlExhaust : 1 {};
	/**
	offset 1480 bit 25 */
	bool useBiQuadOnAuxSpeedSensors : 1 {};
	/**
	offset 1480 bit 26 */
	bool stepper_dc_use_two_wires : 1 {};
	/**
	offset 1480 bit 27 */
	bool watchOutForLinearTime : 1 {};
	/**
	 * Only write the SD log while trigger conditions are met (start/stop). Off = always log, the current behavior.
	offset 1480 bit 28 */
	bool sdCardConditionalLogging : 1 {};
	/**
	 * Compensated MAP: in Speed Density mode, normalize MAP by barometric pressure before it is used as a table load axis.
	 * MAP_ref = MAP / (baro / 101.325 kPa) feeds the VE lookup and the fuel/spark load axes, so the same table cells are hit regardless of altitude (WOT reads ~100 kPa at any elevation).
	 * The physical air mass calculation still uses actual MAP. Requires a barometric pressure sensor; without a valid baro reading no compensation is applied.
	 * Works together with the Barometric pressure correction table, which serves a different goal: this setting keeps table lookups stable across altitude, while the baro table multiplies fueling for exhaust-side scavenging effects. Either or both can be used.
	offset 1480 bit 29 */
	bool useCompensatedMap : 1 {};
	/**
	offset 1480 bit 30 */
	bool unusedBit_553_30 : 1 {};
	/**
	offset 1480 bit 31 */
	bool unusedBit_553_31 : 1 {};
	/**
	 * Start logging at/above this RPM
	 * units: rpm
	 * offset 1484
	 */
	uint16_t sdLogStartRpm;
	/**
	 * Stop logging below this RPM. Set below 'start' for hysteresis
	 * units: rpm
	 * offset 1486
	 */
	uint16_t sdLogStopRpm;
	/**
	 * Keep logging this many seconds after RPM drops below the stop threshold
	 * units: sec
	 * offset 1488
	 */
	uint8_t sdLogStopDelay;
	/**
	 * Also require TPS at/above this to start logging (0 = ignore)
	 * units: %
	 * offset 1489
	 */
	uint8_t sdLogMinTps;
	/**
	 * Also require MAP at/above this to start logging (0 = ignore)
	 * units: kPa
	 * offset 1490
	 */
	uint16_t sdLogMinMap;
	/**
	 * Also require vehicle speed at/above this to start logging (0 = ignore)
	 * units: kph
	 * offset 1492
	 */
	uint8_t sdLogMinVss;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1493
	 */
	uint8_t alignmentFill_at_1493[1] = {};
	/**
	 * Optional toggle button to start/stop logging (press on, press off)
	 * offset 1494
	 */
	switch_input_pin_e sdLogTriggerPin;
	/**
	 * offset 1496
	 */
	pin_input_mode_e sdLogTriggerPinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1497
	 */
	uint8_t alignmentFill_at_1497[3] = {};
	/**
	 * units: count
	 * offset 1500
	 */
	uint32_t engineChartSize;
	/**
	 * units: mult
	 * offset 1504
	 */
	float turboSpeedSensorMultiplier;
	/**
	 * Idle target speed when A/C is enabled. Some cars need the extra speed to keep the AC efficient while idling.
	 * units: RPM
	 * offset 1508
	 */
	int16_t acIdleRpmTarget;
	/**
	 * units: seconds
	 * offset 1510
	 */
	int16_t warningPeriod;
	/**
	 * units: angle
	 * offset 1512
	 */
	float knockDetectionWindowStart;
	/**
	 * units: ms
	 * offset 1516
	 */
	float idleStepperReactionTime;
	/**
	 * units: count
	 * offset 1520
	 */
	int idleStepperTotalSteps;
	/**
	 * Pedal position to realize that we need to reduce torque when the trigger pin is triggered
	 * offset 1524
	 */
	int torqueReductionArmingApp;
	/**
	 * Reference Torque value
	 * units: Nm
	 * offset 1528
	 */
	float referenceTorqueForGenerator;
	/**
	 * kPa/psi value at which Reference Torque is archived
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 1532
	 */
	float referenceMapForGenerator;
	/**
	 * offset 1536
	 */
	float referenceVeForGenerator;
	/**
	 * Duration in ms or duty cycle depending on selected mode
	 * offset 1540
	 */
	float tachPulseDuractionMs;
	/**
	 * Evaporation time constant for the Basic fuel-film model, in seconds. Higher values make the film respond more slowly. This is an exponential time constant, not the time for all deposited fuel to evaporate. Effective values below 0.01 bypass compensation.
	 * units: Seconds
	 * offset 1544
	 */
	float wwaeTau;
	/**
	 * offset 1548
	 */
	pid_s alternatorControl;
	/**
	 * offset 1568
	 */
	pid_s etb;
	/**
	 * RPM range above upper limit for extra air taper
	 * units: RPM
	 * offset 1588
	 */
	int16_t airTaperRpmRange;
	/**
	 * offset 1590
	 */
	brain_input_pin_e turboSpeedSensorInputPin;
	/**
	 * Closed voltage for primary throttle position sensor
	 * offset 1592
	 */
	tps_limit_t tps2Min;
	/**
	 * Fully opened voltage for primary throttle position sensor
	 * offset 1594
	 */
	tps_limit_t tps2Max;
	/**
	 * See also startStopButtonPin
	 * offset 1596
	 */
	output_pin_e starterControlPin;
	/**
	 * offset 1598
	 */
	pin_input_mode_e startStopButtonMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1599
	 */
	uint8_t alignmentFill_at_1599[1] = {};
	/**
	 * offset 1600
	 */
	Gpio mc33816_flag0;
	/**
	 * offset 1602
	 */
	scaled_channel<uint16_t, 1000, 1> tachPulsePerRev;
	/**
	 * kPa/psi value which is too low to be true
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 1604
	 */
	float mapErrorDetectionTooLow;
	/**
	 * kPa/psi value which is too high to be true
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 1608
	 */
	float mapErrorDetectionTooHigh;
	/**
	 * How long to wait for the spark to fire before recharging the coil for another spark.
	 * units: ms
	 * offset 1612
	 */
	scaled_channel<uint16_t, 1000, 1> multisparkSparkDuration;
	/**
	 * This sets the dwell time for subsequent sparks. The main spark's dwell is set by the dwell table.
	 * units: ms
	 * offset 1614
	 */
	scaled_channel<uint16_t, 1000, 1> multisparkDwell;
	/**
	 * See cltIdleRpmBins
	 * offset 1616
	 */
	pid_s idleRpmPid;
	/**
	 * Fraction of injected fuel deposited on the wall in the Basic model. 0.20 represents 20%. Larger values increase modeled deposition. Effective values below 0.01 bypass compensation. Downstream controller limits still apply.
	 * units: Fraction
	 * offset 1636
	 */
	float wwaeBeta;
	/**
	 * See also EFI_CONSOLE_RX_BRAIN_PIN
	 * offset 1640
	 */
	Gpio binarySerialTxPin;
	/**
	 * offset 1642
	 */
	Gpio binarySerialRxPin;
	/**
	 * offset 1644
	 */
	Gpio auxValves[AUX_DIGITAL_VALVE_COUNT] = {};
	/**
	 * offset 1648
	 */
	switch_input_pin_e tcuUpshiftButtonPin;
	/**
	 * offset 1650
	 */
	switch_input_pin_e tcuDownshiftButtonPin;
	/**
	 * units: volts
	 * offset 1652
	 */
	float throttlePedalUpVoltage;
	/**
	 * Pedal in the floor
	 * units: volts
	 * offset 1656
	 */
	float throttlePedalWOTVoltage;
	/**
	 * on IGN voltage detection turn fuel pump on to build fuel pressure
	 * units: seconds
	 * offset 1660
	 */
	int16_t startUpFuelPumpDuration;
	/**
	 * larger value = larger intake manifold volume
	 * offset 1662
	 */
	uint16_t mafFilterParameter;
	/**
	 * If the RPM closer to target than this value, disable closed loop idle correction to prevent oscillation
	 * units: RPM
	 * offset 1664
	 */
	int16_t idlePidRpmDeadZone;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1666
	 */
	uint8_t alignmentFill_at_1666[2] = {};
	/**
	 * See Over/Undervoltage Shutdown/Retry bit in documentation
	offset 1668 bit 0 */
	bool mc33810DisableRecoveryMode : 1 {};
	/**
	offset 1668 bit 1 */
	bool mc33810Gpgd0Mode : 1 {};
	/**
	offset 1668 bit 2 */
	bool mc33810Gpgd1Mode : 1 {};
	/**
	offset 1668 bit 3 */
	bool mc33810Gpgd2Mode : 1 {};
	/**
	offset 1668 bit 4 */
	bool mc33810Gpgd3Mode : 1 {};
	/**
	 * Send out board verbose statistics. Base CANID 0x770000
	offset 1668 bit 5 */
	bool enableExtendedCanBroadcast : 1 {};
	/**
	 * global_can_data performance hack
	offset 1668 bit 6 */
	bool luaCanRxWorkaround : 1 {};
	/**
	offset 1668 bit 7 */
	bool flexSensorInverted : 1 {};
	/**
	offset 1668 bit 8 */
	bool useHardSkipInTraction : 1 {};
	/**
	 * Use Aux Speed 1 as one of speeds for wheel slip ratio?
	offset 1668 bit 9 */
	bool useAuxSpeedForSlipRatio : 1 {};
	/**
	 * VSS and Aux Speed 1 or Aux Speed 1 with Aux Speed 2?
	offset 1668 bit 10 */
	bool useVssAsSecondWheelSpeed : 1 {};
	/**
	offset 1668 bit 11 */
	bool is_enabled_spi_5 : 1 {};
	/**
	offset 1668 bit 12 */
	bool is_enabled_spi_6 : 1 {};
	/**
	 * AEM X-Series EGT gauge kit or rusEFI EGT sensor from Wideband controller
	offset 1668 bit 13 */
	bool enableAemXSeriesEgt : 1 {};
	/**
	offset 1668 bit 14 */
	bool startRequestPinInverted : 1 {};
	/**
	offset 1668 bit 15 */
	bool tcu_rangeSensorPulldown : 1 {};
	/**
	offset 1668 bit 16 */
	bool devBit01 : 1 {};
	/**
	offset 1668 bit 17 */
	bool devBit0 : 1 {};
	/**
	offset 1668 bit 18 */
	bool devBit1 : 1 {};
	/**
	offset 1668 bit 19 */
	bool devBit2 : 1 {};
	/**
	offset 1668 bit 20 */
	bool devBit3 : 1 {};
	/**
	offset 1668 bit 21 */
	bool devBit4 : 1 {};
	/**
	offset 1668 bit 22 */
	bool devBit5 : 1 {};
	/**
	offset 1668 bit 23 */
	bool devBit6 : 1 {};
	/**
	offset 1668 bit 24 */
	bool devBit7 : 1 {};
	/**
	offset 1668 bit 25 */
	bool invertExhaustCamVVTSignal : 1 {};
	/**
	 * "Available via TS Plugin see https://rusefi.com/s/knock"
	offset 1668 bit 26 */
	bool enableKnockSpectrogram : 1 {};
	/**
	offset 1668 bit 27 */
	bool enableKnockSpectrogramFilter : 1 {};
	/**
	offset 1668 bit 28 */
	bool unusedBit_634_28 : 1 {};
	/**
	offset 1668 bit 29 */
	bool unusedBit_634_29 : 1 {};
	/**
	offset 1668 bit 30 */
	bool unusedBit_634_30 : 1 {};
	/**
	offset 1668 bit 31 */
	bool unusedBit_634_31 : 1 {};
	/**
	 * This value is an added for base idle value. Idle Value added when coasting and transitioning into idle.
	 * units: percent
	 * offset 1672
	 */
	int16_t iacByTpsTaper;
	/**
	 * offset 1674
	 */
	Gpio accelerometerCsPin;
	/**
	 * Below this speed, disable DFCO. Use this to prevent jerkiness from fuel enable/disable in low gears.
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 1676
	 */
	uint8_t coastingFuelCutVssLow;
	/**
	 * Above this speed, allow DFCO. Use this to prevent jerkiness from fuel enable/disable in low gears.
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 1677
	 */
	uint8_t coastingFuelCutVssHigh;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1678
	 */
	uint8_t alignmentFill_at_1678[2] = {};
	/**
	 * Acceleration is detected when the largest signed TPS change between adjacent samples in the history exceeds this threshold. Units are TPS percentage points per sample (50 ms), not percent per second or total change over the lookback window. A change from 10% to 20% is 10 percentage points.
	 * units: %/sample
	 * offset 1680
	 */
	float tpsAccelEnrichmentThreshold;
	/**
	 * offset 1684
	 */
	brain_input_pin_e auxSpeedSensorInputPin[AUX_SPEED_SENSOR_COUNT] = {};
	/**
	 * offset 1688
	 */
	uint8_t totalGearsCount;
	/**
	 * Selects which point of the nominal injector pulse follows the Injection Timing table: End, Start, or Center.
	 * Table angles are crank degrees relative to each cylinder's compression TDC. Negative = before TDC, positive = after TDC.
	 * End/Center modes advance the start by the full/half pulse duration. See Injection Timing table help for examples.
	 * offset 1689
	 */
	InjectionTimingMode injectionTimingMode;
	/**
	 * See http://rusefi.com/s/debugmode
	 * offset 1690
	 */
	debug_mode_e debugMode;
	/**
	 * Additional idle % when fan #1 is active
	 * units: %
	 * offset 1691
	 */
	uint8_t fan1ExtraIdle;
	/**
	 * Band rate for primary TTL
	 * units: BPs
	 * offset 1692
	 */
	uint32_t uartConsoleSerialSpeed;
	/**
	 * units: volts
	 * offset 1696
	 */
	float throttlePedalSecondaryUpVoltage;
	/**
	 * Pedal in the floor
	 * units: volts
	 * offset 1700
	 */
	float throttlePedalSecondaryWOTVoltage;
	/**
	 * offset 1704
	 */
	can_baudrate_e canBaudRate;
	/**
	 * Override the Y axis (load) value used for the VE table.
	 * Advanced users only: If you aren't sure you need this, you probably don't need this.
	 * offset 1705
	 */
	ve_override_e veOverrideMode;
	/**
	 * offset 1706
	 */
	can_baudrate_e can2BaudRate;
	/**
	 * Override the Y axis (load) value used for the AFR table.
	 * Advanced users only: If you aren't sure you need this, you probably don't need this.
	 * offset 1707
	 */
	load_override_e afrOverrideMode;
	/**
	 * units: A
	 * offset 1708
	 */
	scaled_channel<uint8_t, 10, 1> mc33_hpfp_i_peak;
	/**
	 * units: A
	 * offset 1709
	 */
	scaled_channel<uint8_t, 10, 1> mc33_hpfp_i_hold;
	/**
	 * How long to deactivate power when hold current is reached before applying power again
	 * units: us
	 * offset 1710
	 */
	uint8_t mc33_hpfp_i_hold_off;
	/**
	 * Maximum amount of time the solenoid can be active before assuming a programming error
	 * units: ms
	 * offset 1711
	 */
	uint8_t mc33_hpfp_max_hold;
	/**
	 * Enable if DC-motor driver (H-bridge) inverts the signals (eg. RZ7899 on Hellen boards)
	offset 1712 bit 0 */
	bool stepperDcInvertedPins : 1 {};
	/**
	 * Select whether to configure injector flow in volumetric flow (default, cc/min) or mass flow (g/s).
	offset 1712 bit 1 */
	bool injectorFlowAsMassFlow : 1 {};
	/**
	offset 1712 bit 2 */
	bool kLineDoHondaSend : 1 {};
	/**
	 * ListenMode is about acknowledging CAN traffic on the protocol level. Different from canWriteEnabled
	offset 1712 bit 3 */
	bool can1ListenMode : 1 {};
	/**
	offset 1712 bit 4 */
	bool can2ListenMode : 1 {};
	/**
	offset 1712 bit 5 */
	bool unusedBit_665_5 : 1 {};
	/**
	offset 1712 bit 6 */
	bool unusedBit_665_6 : 1 {};
	/**
	offset 1712 bit 7 */
	bool unusedBit_665_7 : 1 {};
	/**
	offset 1712 bit 8 */
	bool unusedBit_665_8 : 1 {};
	/**
	offset 1712 bit 9 */
	bool unusedBit_665_9 : 1 {};
	/**
	offset 1712 bit 10 */
	bool unusedBit_665_10 : 1 {};
	/**
	offset 1712 bit 11 */
	bool unusedBit_665_11 : 1 {};
	/**
	offset 1712 bit 12 */
	bool unusedBit_665_12 : 1 {};
	/**
	offset 1712 bit 13 */
	bool unusedBit_665_13 : 1 {};
	/**
	offset 1712 bit 14 */
	bool unusedBit_665_14 : 1 {};
	/**
	offset 1712 bit 15 */
	bool unusedBit_665_15 : 1 {};
	/**
	offset 1712 bit 16 */
	bool unusedBit_665_16 : 1 {};
	/**
	offset 1712 bit 17 */
	bool unusedBit_665_17 : 1 {};
	/**
	offset 1712 bit 18 */
	bool unusedBit_665_18 : 1 {};
	/**
	offset 1712 bit 19 */
	bool unusedBit_665_19 : 1 {};
	/**
	offset 1712 bit 20 */
	bool unusedBit_665_20 : 1 {};
	/**
	offset 1712 bit 21 */
	bool unusedBit_665_21 : 1 {};
	/**
	offset 1712 bit 22 */
	bool unusedBit_665_22 : 1 {};
	/**
	offset 1712 bit 23 */
	bool unusedBit_665_23 : 1 {};
	/**
	offset 1712 bit 24 */
	bool unusedBit_665_24 : 1 {};
	/**
	offset 1712 bit 25 */
	bool unusedBit_665_25 : 1 {};
	/**
	offset 1712 bit 26 */
	bool unusedBit_665_26 : 1 {};
	/**
	offset 1712 bit 27 */
	bool unusedBit_665_27 : 1 {};
	/**
	offset 1712 bit 28 */
	bool unusedBit_665_28 : 1 {};
	/**
	offset 1712 bit 29 */
	bool unusedBit_665_29 : 1 {};
	/**
	offset 1712 bit 30 */
	bool unusedBit_665_30 : 1 {};
	/**
	offset 1712 bit 31 */
	bool unusedBit_665_31 : 1 {};
	/**
	 * Angle of tooth detection within engine phase cycle
	 * units: angle
	 * offset 1716
	 */
	uint16_t camDecoder2jzPosition;
	/**
	 * offset 1718
	 */
	mc33810maxDwellTimer_e mc33810maxDwellTimer;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1719
	 */
	uint8_t alignmentFill_at_1719[1] = {};
	/**
	 * Duration of each test pulse
	 * units: ms
	 * offset 1720
	 */
	scaled_channel<uint16_t, 100, 1> benchTestOnTime;
	/**
	 * units: %
	 * offset 1722
	 */
	uint8_t lambdaProtectionRestoreTps;
	/**
	 * units: %
	 * offset 1723
	 */
	scaled_channel<uint8_t, 1, 10> lambdaProtectionRestoreLoad;
	/**
	 * offset 1724
	 */
	pin_input_mode_e launchActivatePinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1725
	 */
	uint8_t alignmentFill_at_1725[1] = {};
	/**
	 * offset 1726
	 */
	Gpio can2TxPin;
	/**
	 * offset 1728
	 */
	Gpio can2RxPin;
	/**
	 * offset 1730
	 */
	pin_output_mode_e starterControlPinMode;
	/**
	 * offset 1731
	 */
	adc_channel_e wastegatePositionSensor;
	/**
	 * Override the Y axis (load) value used for the ignition table.
	 * Advanced users only: If you aren't sure you need this, you probably don't need this.
	 * offset 1732
	 */
	load_override_e ignOverrideMode;
	/**
	 * Select which fuel pressure sensor measures the pressure of the fuel at your injectors.
	 * offset 1733
	 */
	injector_pressure_type_e injectorPressureType;
	/**
	 * offset 1734
	 */
	output_pin_e hpfpValvePin;
	/**
	 * offset 1736
	 */
	pin_output_mode_e hpfpValvePinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1737
	 */
	uint8_t alignmentFill_at_1737[3] = {};
	/**
	 * Specifies the boost pressure allowed before triggering a cut. Setting this to 0 will DISABLE overboost cut.
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 1740
	 */
	float boostCutPressure;
	/**
	 * units: kg/h
	 * offset 1744
	 */
	scaled_channel<uint8_t, 1, 5> tchargeBins[16] = {};
	/**
	 * units: ratio
	 * offset 1760
	 */
	scaled_channel<uint8_t, 100, 1> tchargeValues[16] = {};
	/**
	 * Fixed timing, useful for TDC testing
	 * units: deg
	 * offset 1776
	 */
	float fixedTiming;
	/**
	 * MAP voltage for low point
	 * units: v
	 * offset 1780
	 */
	float mapLowValueVoltage;
	/**
	 * MAP voltage for low point
	 * units: v
	 * offset 1784
	 */
	float mapHighValueVoltage;
	/**
	 * EGO value correction
	 * units: value
	 * offset 1788
	 */
	float egoValueShift;
	/**
	 * VVT output solenoid pin for this cam
	 * offset 1792
	 */
	output_pin_e vvtPins[CAM_INPUTS_COUNT] = {};
	/**
	 * offset 1800
	 */
	scaled_channel<uint8_t, 200, 1> tChargeMinRpmMinTps;
	/**
	 * offset 1801
	 */
	scaled_channel<uint8_t, 200, 1> tChargeMinRpmMaxTps;
	/**
	 * offset 1802
	 */
	scaled_channel<uint8_t, 200, 1> tChargeMaxRpmMinTps;
	/**
	 * offset 1803
	 */
	scaled_channel<uint8_t, 200, 1> tChargeMaxRpmMaxTps;
	/**
	 * offset 1804
	 */
	pwm_freq_t vvtOutputFrequency;
	/**
	 * Minimim timing advance allowed. No spark on any cylinder will ever fire after this angle BTDC. For example, setting -10 here means no spark ever fires later than 10 deg ATDC. Note that this only concerns the primary spark: any trailing sparks or multispark may violate this constraint.
	 * units: deg BTDC
	 * offset 1806
	 */
	int8_t minimumIgnitionTiming;
	/**
	 * Maximum timing advance allowed. No spark on any cylinder will ever fire before this angle BTDC. For example, setting 45 here means no spark ever fires earlier than 45 deg BTDC
	 * units: deg BTDC
	 * offset 1807
	 */
	int8_t maximumIgnitionTiming;
	/**
	 * units: Hz
	 * offset 1808
	 */
	int alternatorPwmFrequency;
	/**
	 * offset 1812
	 */
	vvt_mode_e vvtMode[CAMS_PER_BANK] = {};
	/**
	 * Additional idle % when fan #2 is active
	 * units: %
	 * offset 1814
	 */
	uint8_t fan2ExtraIdle;
	/**
	 * Delay to allow fuel pressure to build before firing the priming pulse.
	 * units: sec
	 * offset 1815
	 */
	scaled_channel<uint8_t, 100, 1> primingDelay;
	/**
	 * offset 1816
	 */
	adc_channel_e auxAnalogInputs[LUA_ANALOG_INPUT_COUNT] = {};
	/**
	 * offset 1824
	 */
	output_pin_e trailingCoilPins[MAX_CYLINDER_COUNT] = {};
	/**
	 * offset 1848
	 */
	tle8888_mode_e tle8888mode;
	/**
	 * offset 1849
	 */
	pin_output_mode_e accelerometerCsPinMode;
	/**
	 * None = I have a MAP-referenced fuel pressure regulator
	 * Fixed rail pressure = I have an atmosphere-referenced fuel pressure regulator (returnless, typically)
	 * Sensed rail pressure = I have a fuel pressure sensor
	 *  HPFP fuel mass compensation = manual mode for GDI engines
	 * offset 1850
	 */
	injector_compensation_mode_e injectorCompensationMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1851
	 */
	uint8_t alignmentFill_at_1851[1] = {};
	/**
	 * This is the pressure at which your injector flow is known.
	 * For example if your injectors flow 400cc/min at 3.5 bar, enter 350kpa/50.7psi here.
	 * This is gauge pressure/in reference to atmospheric.
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 1852
	 */
	float fuelReferencePressure;
	/**
	 * offset 1856
	 */
	ThermistorConf auxTempSensor1;
	/**
	 * offset 1888
	 */
	ThermistorConf auxTempSensor2;
	/**
	 * units: Deg
	 * offset 1920
	 */
	int16_t knockSamplingDuration;
	/**
	 * units: Hz
	 * offset 1922
	 */
	int16_t etbFreq;
	/**
	 * offset 1924
	 */
	pid_s etbWastegatePid;
	/**
	 * For micro-stepping, make sure that PWM frequency (etbFreq) is high enough
	 * offset 1944
	 */
	stepper_num_micro_steps_e stepperNumMicroSteps;
	/**
	 * Use to limit the current when the stepper motor is idle, not moving (100% = no limit)
	 * units: %
	 * offset 1945
	 */
	uint8_t stepperMinDutyCycle;
	/**
	 * Use to limit the max.current through the stepper motor (100% = no limit)
	 * units: %
	 * offset 1946
	 */
	uint8_t stepperMaxDutyCycle;
	/**
	 * offset 1947
	 */
	spi_device_e sdCardSpiDevice;
	/**
	 * per-cylinder ignition and fueling timing correction for uneven engines
	 * units: deg
	 * offset 1948
	 */
	angle_t timing_offset_cylinder[MAX_CYLINDER_COUNT] = {};
	/**
	 * units: seconds
	 * offset 1996
	 */
	float idlePidActivationTime;
	/**
	 * Minimum coolant temperature to activate VVT
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 2000
	 */
	int16_t vvtControlMinClt;
	/**
	 * offset 2002
	 */
	pin_mode_e spi1SckMode;
	/**
	 * Modes count be used for 3v<>5v integration using pull-ups/pull-downs etc.
	 * offset 2003
	 */
	pin_mode_e spi1MosiMode;
	/**
	 * offset 2004
	 */
	pin_mode_e spi1MisoMode;
	/**
	 * offset 2005
	 */
	pin_mode_e spi2SckMode;
	/**
	 * offset 2006
	 */
	pin_mode_e spi2MosiMode;
	/**
	 * offset 2007
	 */
	pin_mode_e spi2MisoMode;
	/**
	 * offset 2008
	 */
	pin_mode_e spi3SckMode;
	/**
	 * offset 2009
	 */
	pin_mode_e spi3MosiMode;
	/**
	 * offset 2010
	 */
	pin_mode_e spi3MisoMode;
	/**
	 * offset 2011
	 */
	pin_output_mode_e stepperEnablePinMode;
	/**
	 * ResetB
	 * offset 2012
	 */
	Gpio mc33816_rstb;
	/**
	 * offset 2014
	 */
	Gpio mc33816_driven;
	/**
	 * Brake pedal switch
	 * offset 2016
	 */
	switch_input_pin_e brakePedalPin;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 2018
	 */
	uint8_t alignmentFill_at_2018[2] = {};
	/**
	 * VVT output PID
	 * TODO: rename to vvtPid
	 * offset 2020
	 */
	pid_s auxPid[CAMS_PER_BANK] = {};
	/**
	 * offset 2060
	 */
	float injectorCorrectionPolynomial[8] = {};
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 2092
	 */
	scaled_channel<int16_t, 1, 1> primeBins[PRIME_CURVE_COUNT] = {};
	/**
	 * offset 2108
	 */
	linear_sensor_s oilPressure;
	/**
	 * offset 2128
	 */
	spi_device_e accelerometerSpiDevice;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 2129
	 */
	uint8_t alignmentFill_at_2129[1] = {};
	/**
	 * offset 2130
	 */
	Gpio stepperEnablePin;
	/**
	 * offset 2132
	 */
	Gpio tle8888_cs;
	/**
	 * offset 2134
	 */
	pin_output_mode_e tle8888_csPinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 2135
	 */
	uint8_t alignmentFill_at_2135[1] = {};
	/**
	 * offset 2136
	 */
	Gpio mc33816_cs;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 2138
	 */
	uint8_t alignmentFill_at_2138[2] = {};
	/**
	 * units: hz
	 * offset 2140
	 */
	float auxFrequencyFilter;
	/**
	 * offset 2144
	 */
	sent_input_pin_e sentInputPins[SENT_INPUT_COUNT] = {};
	/**
	 * This sets the RPM above which fuel cut is active.
	 * units: rpm
	 * offset 2146
	 */
	int16_t coastingFuelCutRpmHigh;
	/**
	 * This sets the RPM below which fuel cut is deactivated, this prevents jerking or issues transitioning to idle
	 * units: rpm
	 * offset 2148
	 */
	int16_t coastingFuelCutRpmLow;
	/**
	 * Throttle position below which fuel cut is active. With an electronic throttle enabled, this checks against pedal position.
	 * units: %
	 * offset 2150
	 */
	int16_t coastingFuelCutTps;
	/**
	 * Fuel cutoff is disabled when the engine is cold.
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 2152
	 */
	int16_t coastingFuelCutClt;
	/**
	 * Increases PID reaction for RPM<target by adding extra percent to PID-error
	 * units: %
	 * offset 2154
	 */
	int16_t pidExtraForLowRpm;
	/**
	 * MAP value above which fuel injection is re-enabled.
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 2156
	 */
	int16_t coastingFuelCutMap;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 2158
	 */
	uint8_t alignmentFill_at_2158[2] = {};
	/**
	 * offset 2160
	 */
	linear_sensor_s highPressureFuel;
	/**
	 * offset 2180
	 */
	linear_sensor_s lowPressureFuel;
	/**
	 * Heat transfer coefficient at zero flow.
	 * 0 means the air charge is fully heated to the same temperature as CLT.
	 * 1 means the air charge gains no heat, and enters the cylinder at the temperature measured by IAT.
	 * offset 2200
	 */
	float tChargeAirCoefMin;
	/**
	 * Heat transfer coefficient at high flow, as defined by "max air flow".
	 * 0 means the air charge is fully heated to the same temperature as CLT.
	 * 1 means the air charge gains no heat, and enters the cylinder at the temperature measured by IAT.
	 * offset 2204
	 */
	float tChargeAirCoefMax;
	/**
	 * High flow point for heat transfer estimation.
	 * Set this to perhaps 50-75% of your maximum airflow at wide open throttle.
	 * units: kg/h
	 * offset 2208
	 */
	float tChargeAirFlowMax;
	/**
	 * Maximum allowed rate of increase allowed for the estimated charge temperature
	 * units: deg/sec
	 * offset 2212
	 */
	float tChargeAirIncrLimit;
	/**
	 * Maximum allowed rate of decrease allowed for the estimated charge temperature
	 * units: deg/sec
	 * offset 2216
	 */
	float tChargeAirDecrLimit;
	/**
	 * iTerm min value
	 * offset 2220
	 */
	int16_t etb_iTermMin;
	/**
	 * iTerm max value
	 * offset 2222
	 */
	int16_t etb_iTermMax;
	/**
	 * See useIdleTimingPidControl
	 * offset 2224
	 */
	pid_s idleTimingPid;
	/**
	 * When entering idle, and the PID settings are aggressive, it's good to make a soft entry upon entering closed loop
	 * offset 2244
	 */
	float idleTimingSoftEntryTime;
	/**
	 * offset 2248
	 */
	pin_input_mode_e torqueReductionTriggerPinMode;
	/**
	 * offset 2249
	 */
	torqueReductionActivationMode_e torqueReductionActivationMode;
	/**
	 * Spread each additive enrichment portion evenly across this number of engine cycles. Higher values reduce delivery per cycle and spread it longer. Period 1 and divisor 1 disable fractional spreading. Ignored by MAP Prediction and Lua.
	 * units: cycles
	 * offset 2250
	 */
	int16_t tpsAccelFractionPeriod;
	/**
	 * Divide accumulated additive enrichment into diminishing portions. 1 delivers a full portion. Larger values reduce the initial delivery and extend the tail. With period 1 and divisor 2: 1/2, 1/4, 1/8. Ignored by MAP Prediction and Lua.
	 * units: coef
	 * offset 2252
	 */
	float tpsAccelFractionDivisor;
	/**
	 * offset 2256
	 */
	spi_device_e tle8888spiDevice;
	/**
	 * offset 2257
	 */
	spi_device_e mc33816spiDevice;
	/**
	 * iTerm min value
	 * offset 2258
	 */
	int16_t idlerpmpid_iTermMin;
	/**
	 * offset 2260
	 */
	spi_device_e tle6240spiDevice;
	/**
	 * Stoichiometric ratio for your primary fuel. When Flex Fuel is enabled, this value is used when the Flex Fuel sensor indicates E0.
	 * E0 = 14.7
	 * E10 = 14.1
	 * E85 = 9.9
	 * E100 = 9.0
	 * units: :1
	 * offset 2261
	 */
	scaled_channel<uint8_t, 10, 1> stoichRatioPrimary;
	/**
	 * iTerm max value
	 * offset 2262
	 */
	int16_t idlerpmpid_iTermMax;
	/**
	 * This sets the range of the idle control on the ETB. At 100% idle position, the value specified here sets the base ETB position. Can also be interpreted as the maximum allowed TPS% Opening for Idle Control.
	 * units: %
	 * offset 2264
	 */
	float etbIdleThrottleRange;
	/**
	 * Select which fuel correction bank this cylinder belongs to. Group cylinders that share the same O2 sensor
	 * offset 2268
	 */
	uint8_t cylinderBankSelect[MAX_CYLINDER_COUNT] = {};
	/**
	 * units: mg
	 * offset 2280
	 */
	scaled_channel<uint8_t, 1, 5> primeValues[PRIME_CURVE_COUNT] = {};
	/**
	 * Ethanol % axis (Y) for primeFlexTable.
	 * units: %
	 * offset 2288
	 */
	uint8_t primeFlexBins[PRIME_FLEX_SIZE] = {};
	/**
	 * Priming pulse fuel mass as a function of coolant (X axis, shared primeBins) and ethanol % (Y axis, primeFlexBins). Used instead of primeValues when flexCranking is enabled and a flex sensor is present.
	 * units: mg
	 * offset 2292
	 */
	scaled_channel<uint8_t, 1, 5> primeFlexTable[PRIME_FLEX_SIZE][PRIME_CURVE_COUNT] = {};
	/**
	 * Trigger comparator center point voltage
	 * units: V
	 * offset 2324
	 */
	scaled_channel<uint8_t, 50, 1> triggerCompCenterVolt;
	/**
	 * Trigger comparator hysteresis voltage (Min)
	 * units: V
	 * offset 2325
	 */
	scaled_channel<uint8_t, 50, 1> triggerCompHystMin;
	/**
	 * Trigger comparator hysteresis voltage (Max)
	 * units: V
	 * offset 2326
	 */
	scaled_channel<uint8_t, 50, 1> triggerCompHystMax;
	/**
	 * VR-sensor saturation RPM
	 * units: RPM
	 * offset 2327
	 */
	scaled_channel<uint8_t, 1, 50> triggerCompSensorSatRpm;
	/**
	 * units: ratio
	 * offset 2328
	 */
	scaled_channel<uint16_t, 100, 1> tractionControlSlipBins[TRACTION_CONTROL_ETB_DROP_SLIP_SIZE] = {};
	/**
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 2340
	 */
	uint8_t tractionControlSpeedBins[TRACTION_CONTROL_ETB_DROP_SPEED_SIZE] = {};
	/**
	 * offset 2346
	 */
	can_vss_nbc_e canVssNbcType;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 2347
	 */
	uint8_t alignmentFill_at_2347[1] = {};
	/**
	 * offset 2348
	 */
	gppwm_channel gppwm[GPPWM_CHANNELS] = {};
	/**
	 * Boost Current
	 * units: mA
	 * offset 2780
	 */
	uint16_t mc33_i_boost;
	/**
	 * Peak Current
	 * units: mA
	 * offset 2782
	 */
	uint16_t mc33_i_peak;
	/**
	 * Hold Current
	 * units: mA
	 * offset 2784
	 */
	uint16_t mc33_i_hold;
	/**
	 * Maximum allowed boost phase time. If the injector current doesn't reach the threshold before this time elapses, it is assumed that the injector is missing or has failed open circuit.
	 * units: us
	 * offset 2786
	 */
	uint16_t mc33_t_max_boost;
	/**
	 * units: us
	 * offset 2788
	 */
	uint16_t mc33_t_peak_off;
	/**
	 * Peak phase duration
	 * units: us
	 * offset 2790
	 */
	uint16_t mc33_t_peak_tot;
	/**
	 * units: us
	 * offset 2792
	 */
	uint16_t mc33_t_bypass;
	/**
	 * units: us
	 * offset 2794
	 */
	uint16_t mc33_t_hold_off;
	/**
	 * Hold phase duration
	 * units: us
	 * offset 2796
	 */
	uint16_t mc33_t_hold_tot;
	/**
	 * offset 2798
	 */
	pin_input_mode_e tcuUpshiftButtonPinMode;
	/**
	 * offset 2799
	 */
	pin_input_mode_e tcuDownshiftButtonPinMode;
	/**
	 * offset 2800
	 */
	pin_input_mode_e acSwitchMode;
	/**
	 * offset 2801
	 */
	pin_output_mode_e tcu_solenoid_mode[TCU_SOLENOID_COUNT] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 2807
	 */
	uint8_t alignmentFill_at_2807[1] = {};
	/**
	 * units: ratio
	 * offset 2808
	 */
	float triggerGapOverrideFrom[GAP_TRACKING_LENGTH] = {};
	/**
	 * units: ratio
	 * offset 2880
	 */
	float triggerGapOverrideTo[GAP_TRACKING_LENGTH] = {};
	/**
	 * Below this RPM, use camshaft information to synchronize the crank's position for full sequential operation. Use this if your cam sensor does weird things at high RPM. Set to 0 to disable, and always use cam to help sync crank.
	 * units: rpm
	 * offset 2952
	 */
	scaled_channel<uint8_t, 1, 50> maxCamPhaseResolveRpm;
	/**
	 * Delay before cutting fuel. Set to 0 to cut immediately with no delay. May cause rumbles and pops out of your exhaust...
	 * units: sec
	 * offset 2953
	 */
	scaled_channel<uint8_t, 10, 1> dfcoDelay;
	/**
	 * Delay before engaging the AC compressor. Set to 0 to engage immediately with no delay. Use this to prevent bogging at idle when AC engages.
	 * units: sec
	 * offset 2954
	 */
	scaled_channel<uint8_t, 10, 1> acDelay;
	/**
	 * offset 2955
	 */
	tChargeMode_e tChargeMode;
	/**
	 * units: mg
	 * offset 2956
	 */
	scaled_channel<uint16_t, 1000, 1> fordInjectorSmallPulseBreakPoint;
	/**
	 * Threshold in ETB error (target vs. actual) above which the jam timer is started. If the timer reaches the time specified in the jam detection timeout period, the throttle is considered jammed, and engine operation limited.
	 * units: %
	 * offset 2958
	 */
	uint8_t etbJamDetectThreshold;
	/**
	 * units: lobes/cam
	 * offset 2959
	 */
	uint8_t hpfpCamLobes;
	/**
	 * offset 2960
	 */
	hpfp_cam_e hpfpCam;
	/**
	 * Low engine speed for A/C. Larger engines can survive lower values
	 * units: RPM
	 * offset 2961
	 */
	scaled_channel<int8_t, 1, 10> acLowRpmLimit;
	/**
	 * If the requested activation time is below this angle, don't bother running the pump
	 * units: deg
	 * offset 2962
	 */
	uint8_t hpfpMinAngle;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 2963
	 */
	uint8_t alignmentFill_at_2963[1] = {};
	/**
	 * Size of the pump chamber in cc. Typical Bosch HDP5 has a 9.0mm diameter, typical BMW N* stroke is 4.4mm.
	 * units: cc
	 * offset 2964
	 */
	scaled_channel<uint16_t, 1000, 1> hpfpPumpVolume;
	/**
	 * How long to keep the valve activated (in order to allow the pump to build pressure and keep the valve open on its own)
	 * https://rusefi.com/forum/viewtopic.php?t=2192
	 * units: deg
	 * offset 2966
	 */
	uint8_t hpfpActivationAngle;
	/**
	 * offset 2967
	 */
	uint8_t issFilterReciprocal;
	/**
	 * units: %/kPa
	 * offset 2968
	 */
	scaled_channel<uint16_t, 1000, 1> hpfpPidP;
	/**
	 * units: %/kPa/lobe
	 * offset 2970
	 */
	scaled_channel<uint16_t, 100000, 1> hpfpPidI;
	/**
	 * iTerm min value
	 * offset 2972
	 */
	int16_t hpfpPid_iTermMin;
	/**
	 * iTerm max value
	 * offset 2974
	 */
	int16_t hpfpPid_iTermMax;
	/**
	 * The fastest rate the target pressure can be reduced by. This is because HPFP have no way to bleed off pressure other than injecting fuel.
	 * units: kPa/s
	 * offset 2976
	 */
	uint16_t hpfpTargetDecay;
	/**
	 * offset 2978
	 */
	output_pin_e stepper_raw_output[4] = {};
	/**
	 * units: ratio
	 * offset 2986
	 */
	scaled_channel<uint16_t, 100, 1> gearRatio[TCU_GEAR_COUNT] = {};
	/**
	 * We need to give engine time to build oil pressure without diverting it to VVT
	 * units: ms
	 * offset 3006
	 */
	uint16_t vvtActivationDelayMs;
	/**
	 * offset 3008
	 */
	GearControllerMode gearControllerMode;
	/**
	 * offset 3009
	 */
	TransmissionControllerMode transmissionControllerMode;
	/**
	 * During revolution where ACR should be disabled at what specific angle to disengage
	 * units: deg
	 * offset 3010
	 */
	uint16_t acrDisablePhase;
	/**
	 * offset 3012
	 */
	linear_sensor_s auxLinear1;
	/**
	 * offset 3032
	 */
	linear_sensor_s auxLinear2;
	/**
	 * offset 3052
	 */
	output_pin_e tcu_tcc_onoff_solenoid;
	/**
	 * offset 3054
	 */
	pin_output_mode_e tcu_tcc_onoff_solenoid_mode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3055
	 */
	uint8_t alignmentFill_at_3055[1] = {};
	/**
	 * offset 3056
	 */
	output_pin_e tcu_tcc_pwm_solenoid;
	/**
	 * offset 3058
	 */
	pin_output_mode_e tcu_tcc_pwm_solenoid_mode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3059
	 */
	uint8_t alignmentFill_at_3059[1] = {};
	/**
	 * offset 3060
	 */
	pwm_freq_t tcu_tcc_pwm_solenoid_freq;
	/**
	 * offset 3062
	 */
	output_pin_e tcu_pc_solenoid_pin;
	/**
	 * offset 3064
	 */
	pin_output_mode_e tcu_pc_solenoid_pin_mode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3065
	 */
	uint8_t alignmentFill_at_3065[1] = {};
	/**
	 * offset 3066
	 */
	pwm_freq_t tcu_pc_solenoid_freq;
	/**
	 * offset 3068
	 */
	output_pin_e tcu_32_solenoid_pin;
	/**
	 * offset 3070
	 */
	pin_output_mode_e tcu_32_solenoid_pin_mode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3071
	 */
	uint8_t alignmentFill_at_3071[1] = {};
	/**
	 * offset 3072
	 */
	pwm_freq_t tcu_32_solenoid_freq;
	/**
	 * offset 3074
	 */
	output_pin_e acrPin2;
	/**
	 * Set a minimum allowed target position to avoid slamming/driving against the hard mechanical stop in the throttle.
	 * units: %
	 * offset 3076
	 */
	scaled_channel<uint8_t, 10, 1> etbMinimumPosition;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3077
	 */
	uint8_t alignmentFill_at_3077[1] = {};
	/**
	 * offset 3078
	 */
	uint16_t tuneHidingKey;
	/**
	 * Individual characters are accessible using vin(index) Lua function
	 * offset 3080
	 */
	vin_number_t vinNumber;
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 3097
	 */
	int8_t torqueReductionActivationTemperature;
	/**
	 * Absolute: Sensor reads ~100 kPa (14.7 psi) with engine off and no fuel pressure.
	 * Gauge: Sensor reads 0 with engine off and no fuel pressure (most common standard 0-10 bar / 0-150 psi sensors).
	 * Differential: Sensor is connected to intake manifold vacuum and measures pressure difference directly.
	 * offset 3098
	 */
	fuel_pressure_sensor_mode_e fuelPressureSensorMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3099
	 */
	uint8_t alignmentFill_at_3099[1] = {};
	/**
	 * offset 3100
	 */
	switch_input_pin_e luaDigitalInputPins[LUA_DIGITAL_INPUT_COUNT] = {};
	/**
	 * units: rpm
	 * offset 3116
	 */
	int16_t ALSMinRPM;
	/**
	 * units: rpm
	 * offset 3118
	 */
	int16_t ALSMaxRPM;
	/**
	 * Longest single anti-lag activation, counted from the moment all activation conditions are met. Releasing any condition re-arms it. 0 = no limit
	 * units: sec
	 * offset 3120
	 */
	int16_t ALSMaxDuration;
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 3122
	 */
	int8_t ALSMinCLT;
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 3123
	 */
	int8_t ALSMaxCLT;
	/**
	 * offset 3124
	 */
	uint8_t alsMinTimeBetween;
	/**
	 * offset 3125
	 */
	uint8_t alsEtbPosition;
	/**
	 * units: %
	 * offset 3126
	 */
	uint8_t acRelayAlternatorDutyAdder;
	/**
	 * If you have digital SENT TPS sensor please select type. For analog TPS leave None
	 * offset 3127
	 */
	SentEtbType sentEtbType;
	/**
	 * offset 3128
	 */
	uint16_t customSentTpsMin;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3130
	 */
	uint8_t alignmentFill_at_3130[2] = {};
	/**
	 * units: %
	 * offset 3132
	 */
	int ALSIdleAdd;
	/**
	 * units: %
	 * offset 3136
	 */
	int ALSEtbAdd;
	/**
	 * offset 3140
	 */
	float ALSSkipRatio;
	/**
	 * Hysterisis: if Pressure High Disable is 240kpa, and acPressureEnableHyst is 20, when the ECU sees 240kpa, A/C will be disabled, and stay disabled until 240-20=220kpa is reached
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 3144
	 */
	scaled_channel<uint16_t, 2, 1> acPressureEnableHyst;
	/**
	 * offset 3146
	 */
	pin_input_mode_e ALSActivatePinMode;
	/**
	 * For Ford TPS, use 53%. For Toyota ETCS-i, use ~65%
	 * units: %
	 * offset 3147
	 */
	scaled_channel<uint8_t, 2, 1> tpsSecondaryMaximum;
	/**
	 * For Toyota ETCS-i, use ~69%
	 * units: %
	 * offset 3148
	 */
	scaled_channel<uint8_t, 2, 1> ppsSecondaryMaximum;
	/**
	 * offset 3149
	 */
	pin_input_mode_e luaDigitalInputPinModes[LUA_DIGITAL_INPUT_COUNT] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3157
	 */
	uint8_t alignmentFill_at_3157[1] = {};
	/**
	 * offset 3158
	 */
	uint16_t customSentTpsMax;
	/**
	 * offset 3160
	 */
	uint16_t kLineBaudRate;
	/**
	 * offset 3162
	 */
	CanGpioType canGpioType;
	/**
	 * offset 3163
	 */
	UiMode uiMode;
	/**
	 * Crank angle ATDC of first lobe peak
	 * units: deg
	 * offset 3164
	 */
	int16_t hpfpPeakPos;
	/**
	 * units: us
	 * offset 3166
	 */
	int16_t kLinePeriodUs;
	/**
	 * Degrees of timing REMOVED from actual timing during soft RPM limit window
	 * units: deg
	 * offset 3168
	 */
	scaled_channel<uint8_t, 5, 1> rpmSoftLimitTimingRetard;
	/**
	 * % of fuel ADDED during window
	 * units: %
	 * offset 3169
	 */
	scaled_channel<uint8_t, 5, 1> rpmSoftLimitFuelAdded;
	/**
	 * Sets a buffer below the RPM hard limit, helping avoid rapid cycling of cut actions by defining a range within which RPM must drop before cut actions are re-enabled.
	 * Hysterisis: if the hard limit is 7200rpm and rpmHardLimitHyst is 200rpm, then when the ECU sees 7200rpm, fuel/ign will cut, and stay cut until 7000rpm (7200-200) is reached
	 * units: RPM
	 * offset 3170
	 */
	scaled_channel<uint8_t, 1, 10> rpmHardLimitHyst;
	/**
	 * How far below the RPM hard limit the soft limit timing retard and added fuel start. They reach their full value at the hard limit. 0 = start at the RPM where the hard limit cut releases, see RPM limit hysteresis.
	 * units: RPM
	 * offset 3171
	 */
	scaled_channel<uint8_t, 1, 10> rpmSoftLimitRange;
	/**
	 * Time between bench test pulses
	 * units: ms
	 * offset 3172
	 */
	scaled_channel<uint16_t, 10, 1> benchTestOffTime;
	/**
	 * Defines a pressure range below the cut limit at which boost can resume, providing smoother control over boost cut actions.
	 * For example: if hard cut is 240kpa, and boost cut hysteresis is 20, when the ECU sees 240kpa, fuel/ign will cut, and stay cut until 240-20=220kpa is reached
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 3174
	 */
	scaled_channel<uint8_t, 2, 1> boostCutPressureHyst;
	/**
	 * Boost duty cycle modified by gear
	 * units: %
	 * offset 3175
	 */
	scaled_channel<int8_t, 2, 1> gearBasedOpenLoopBoostAdder[TCU_GEAR_COUNT] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3185
	 */
	uint8_t alignmentFill_at_3185[3] = {};
	/**
	 * How many test bench pulses do you want
	 * offset 3188
	 */
	uint32_t benchTestCount;
	/**
	 * How long initial idle adder is held before starting to decay.
	 * units: seconds
	 * offset 3192
	 */
	scaled_channel<uint8_t, 10, 1> iacByTpsHoldTime;
	/**
	 * How long it takes to remove initial IAC adder to return to normal idle.
	 * units: seconds
	 * offset 3193
	 */
	scaled_channel<uint8_t, 10, 1> iacByTpsDecayTime;
	/**
	 * offset 3194
	 */
	switch_input_pin_e tcu_rangeInput[RANGE_INPUT_COUNT] = {};
	/**
	 * offset 3206
	 */
	pin_input_mode_e tcu_rangeInputMode[RANGE_INPUT_COUNT] = {};
	/**
	 * Scale the reported vehicle speed value from CAN. Example: Parameter set to 1.1, CAN VSS reports 50kph, ECU will report 55kph instead.
	 * units: ratio
	 * offset 3212
	 */
	scaled_channel<uint16_t, 10000, 1> canVssScaling;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3214
	 */
	uint8_t alignmentFill_at_3214[2] = {};
	/**
	 * offset 3216
	 */
	ThermistorConf oilTempSensor;
	/**
	 * offset 3248
	 */
	ThermistorConf fuelTempSensor;
	/**
	 * offset 3280
	 */
	ThermistorConf ambientTempSensor;
	/**
	 * offset 3312
	 */
	ThermistorConf compressorDischargeTemperature;
	/**
	 * Place the sensor before the throttle, but after any turbocharger/supercharger and intercoolers if fitted. Uses the same calibration as the MAP sensor.
	 * offset 3344
	 */
	adc_channel_e throttleInletPressureChannel;
	/**
	 * Place the sensor after the turbocharger/supercharger, but before any intercoolers if fitted. Uses the same calibration as the MAP sensor.
	 * offset 3345
	 */
	adc_channel_e compressorDischargePressureChannel;
	/**
	 * offset 3346
	 */
	Gpio dacOutputPins[DAC_OUTPUT_COUNT] = {};
	/**
	 * offset 3350
	 */
	output_pin_e speedometerOutputPin;
	/**
	 * Number of speedometer pulses per kilometer travelled.
	 * offset 3352
	 */
	uint16_t speedometerPulsePerKm;
	/**
	 * Frequency used by the "Test Speedo" bench test button, pulsed for a fixed duration.
	 * units: Hz
	 * offset 3354
	 */
	uint16_t speedometerBenchTestFrequency;
	/**
	 * offset 3356
	 */
	uint8_t simulatorCamPosition[CAM_INPUTS_COUNT] = {};
	/**
	 * offset 3360
	 */
	adc_channel_e ignKeyAdcChannel;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3361
	 */
	uint8_t alignmentFill_at_3361[3] = {};
	/**
	 * This is the ratio of the resistors for the Ingition key input, measure the voltage at the terminal and then adjust this number until the gauge matches the reading.
	 * units: coef
	 * offset 3364
	 */
	float ignKeyAdcDivider;
	/**
	 * offset 3368
	 */
	pin_mode_e spi6MisoMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3369
	 */
	uint8_t alignmentFill_at_3369[3] = {};
	/**
	 * units: ratio
	 * offset 3372
	 */
	float triggerVVTGapOverrideFrom[VVT_TRACKING_LENGTH] = {};
	/**
	 * units: ratio
	 * offset 3388
	 */
	float triggerVVTGapOverrideTo[VVT_TRACKING_LENGTH] = {};
	/**
	 * units: %
	 * offset 3404
	 */
	int8_t tractionControlEtbDrop[TRACTION_CONTROL_ETB_DROP_SLIP_SIZE][TRACTION_CONTROL_ETB_DROP_SPEED_SIZE] = {};
	/**
	 * This sets an immediate limit on injector duty cycle. If this threshold is reached, the system will immediately cut the injectors.
	 * units: %
	 * offset 3440
	 */
	uint8_t maxInjectorDutyInstant;
	/**
	 * This limit allows injectors to operate up to the specified duty cycle percentage for a short period (as defined by the delay). After this delay, if the duty cycle remains above the limit, it will trigger a cut.
	 * units: %
	 * offset 3441
	 */
	uint8_t maxInjectorDutySustained;
	/**
	 * Timeout period for duty cycle over the sustained limit to trigger duty cycle protection.
	 * units: sec
	 * offset 3442
	 */
	scaled_channel<uint8_t, 10, 1> maxInjectorDutySustainedTimeout;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3443
	 */
	uint8_t alignmentFill_at_3443[1] = {};
	/**
	 * offset 3444
	 */
	output_pin_e injectionPinsStage2[MAX_CYLINDER_COUNT] = {};
	/**
	 * units: Deg
	 * offset 3468
	 */
	int8_t tractionControlTimingDrop[TRACTION_CONTROL_ETB_DROP_SLIP_SIZE][TRACTION_CONTROL_ETB_DROP_SPEED_SIZE] = {};
	/**
	 * units: %
	 * offset 3504
	 */
	int8_t tractionControlIgnitionSkip[TRACTION_CONTROL_ETB_DROP_SLIP_SIZE][TRACTION_CONTROL_ETB_DROP_SPEED_SIZE] = {};
	/**
	 * offset 3540
	 */
	float auxSpeed1Multiplier;
	/**
	 * offset 3544
	 */
	float brakeMeanEffectivePressureDifferential;
	/**
	 * offset 3548
	 */
	Gpio spi4mosiPin;
	/**
	 * offset 3550
	 */
	Gpio spi4misoPin;
	/**
	 * offset 3552
	 */
	Gpio spi4sckPin;
	/**
	 * offset 3554
	 */
	Gpio spi5mosiPin;
	/**
	 * offset 3556
	 */
	Gpio spi5misoPin;
	/**
	 * offset 3558
	 */
	Gpio spi5sckPin;
	/**
	 * offset 3560
	 */
	Gpio spi6mosiPin;
	/**
	 * offset 3562
	 */
	Gpio spi6misoPin;
	/**
	 * offset 3564
	 */
	Gpio spi6sckPin;
	/**
	 * offset 3566
	 */
	pin_mode_e spi4SckMode;
	/**
	 * offset 3567
	 */
	pin_mode_e spi4MosiMode;
	/**
	 * offset 3568
	 */
	pin_mode_e spi4MisoMode;
	/**
	 * offset 3569
	 */
	pin_mode_e spi5SckMode;
	/**
	 * offset 3570
	 */
	pin_mode_e spi5MosiMode;
	/**
	 * offset 3571
	 */
	pin_mode_e spi5MisoMode;
	/**
	 * offset 3572
	 */
	pin_mode_e spi6SckMode;
	/**
	 * offset 3573
	 */
	pin_mode_e spi6MosiMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3574
	 */
	uint8_t alignmentFill_at_3574[2] = {};
	/**
	 * Secondary TTL channel baud rate
	 * units: BPs
	 * offset 3576
	 */
	uint32_t tunerStudioSerialSpeed;
	/**
	 * offset 3580
	 */
	Gpio camSimulatorPin;
	/**
	 * offset 3582
	 */
	pin_output_mode_e camSimulatorPinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3583
	 */
	uint8_t alignmentFill_at_3583[1] = {};
	/**
	 * offset 3584
	 */
	uint32_t device_uid[MCU_UID_WORDS] = {};
	/**
	 * offset 3596
	 */
	adc_channel_e tcu_rangeAnalogInput[RANGE_INPUT_COUNT] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3602
	 */
	uint8_t alignmentFill_at_3602[2] = {};
	/**
	 * units: Ohm
	 * offset 3604
	 */
	float tcu_rangeSensorBiasResistor;
	/**
	 * offset 3608
	 */
	MsIoBox_config_s msIoBox0;
	/**
	 * Nominal coil charge current, 0.25A step
	 * units: A
	 * offset 3612
	 */
	scaled_channel<uint8_t, 4, 1> mc33810Nomi;
	/**
	 * Maximum coil charge current, 1A step
	 * units: A
	 * offset 3613
	 */
	uint8_t mc33810Maxi;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3614
	 */
	uint8_t alignmentFill_at_3614[2] = {};
	/**
	 * offset 3616
	 */
	linear_sensor_s acPressure;
	/**
	 * value of A/C pressure in kPa/psi before that compressor is disengaged
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 3636
	 */
	uint16_t minAcPressure;
	/**
	 * value of A/C pressure in kPa/psi after that compressor is disengaged
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 3638
	 */
	uint16_t maxAcPressure;
	/**
	 * Delay before cutting fuel due to low oil pressure. Use this to ignore short pressure blips and sensor noise.
	 * units: sec
	 * offset 3640
	 */
	scaled_channel<uint8_t, 10, 1> minimumOilPressureTimeout;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3641
	 */
	uint8_t alignmentFill_at_3641[3] = {};
	/**
	 * offset 3644
	 */
	linear_sensor_s auxLinear3;
	/**
	 * offset 3664
	 */
	linear_sensor_s auxLinear4;
	/**
	 * offset 3684
	 */
	float engineShutDownPeriod;
	/**
	 * Below TPS value all knock suppression will be disabled.
	 * units: %
	 * offset 3688
	 */
	scaled_channel<uint8_t, 1, 1> knockSuppressMinTps;
	/**
	 * Fuel to odd when a knock event occurs. Advice: 5% (mild), 10% (turbo/high comp.), 15% (high knock, e.g. GDI), 20% (spicy lump),
	 * units: %
	 * offset 3689
	 */
	scaled_channel<uint8_t, 10, 1> knockFuelTrimAggression;
	/**
	 * After a knock event, reapply fuel at this rate.
	 * units: 1%/s
	 * offset 3690
	 */
	scaled_channel<uint8_t, 10, 1> knockFuelTrimReapplyRate;
	/**
	 * Maximum Amount of Fuel trim when knock
	 * units: %
	 * offset 3691
	 */
	scaled_channel<uint8_t, 1, 1> knockFuelTrim;
	/**
	 * units: sense
	 * offset 3692
	 */
	float knockSpectrumSensitivity;
	/**
	 * "Estimated knock frequency, ignore cylinderBore if this one > 0"
	 * units: Hz
	 * offset 3696
	 */
	float knockFrequency;
	/**
	 * None = I have a MAP-referenced fuel pressure regulator
	 * Fixed rail pressure = I have an atmosphere-referenced fuel pressure regulator (returnless, typically)
	 * Sensed rail pressure = I have a fuel pressure sensor
	 * offset 3700
	 */
	injector_compensation_mode_e secondaryInjectorCompensationMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3701
	 */
	uint8_t alignmentFill_at_3701[3] = {};
	/**
	 * This is the pressure at which your injector flow is known.
	 * For example if your injectors flow 400cc/min at 3.5 bar, enter 350kpa here.
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 3704
	 */
	float secondaryInjectorFuelReferencePressure;
	/**
	 * SENT input connected to ETB
	 * offset 3708
	 */
	SentInput EtbSentInput;
	/**
	 * SENT input used for high pressure fuel sensor
	 * offset 3709
	 */
	SentInput FuelHighPressureSentInput;
	/**
	 * If you have SENT High Pressure Fuel Sensor please select type. For analog TPS leave None
	 * offset 3710
	 */
	SentFuelHighPressureType FuelHighPressureSentType;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3711
	 */
	uint8_t alignmentFill_at_3711[1] = {};
	/**
	offset 3712 bit 0 */
	bool nitrousControlEnabled : 1 {};
	/**
	offset 3712 bit 1 */
	bool vvlControlEnabled : 1 {};
	/**
	 * By default the idle solenoid is switched off whenever the engine is not turning, to be quieter and save power. Enable this to keep driving it to the position the idle controller asks for, which at zero RPM is the cranking curve for the current coolant temperature - for valves which need to rest somewhere other than de-energized. The valve is only driven for a minute after the engine stops turning, then switched off anyway to protect the coil and the battery.
	offset 3712 bit 2 */
	bool keepIdleSolenoidWhenStopped : 1 {};
	/**
	 * Include CAN bus in trace using Elmue SLCAN prefixes (CAN1: none, CAN2: &, CAN3: $). Disable for standard SLCAN clients such as SavvyCAN or slcand. Reconnect the sniffer after changing this setting.
	offset 3712 bit 3 */
	bool canSnifferIncludeBus : 1 {};
	/**
	offset 3712 bit 4 */
	bool useCustomSdLoggingProfile : 1 {};
	/**
	 * Stepper idle: which end of travel the valve parks at. Normal: step 0 (the parking end) is 0% idle position. Flipped: step 0 is 100% idle position, so the valve parks fully open. Set the direction pin mode so that parking moves toward the end that is safe to push against.
	offset 3712 bit 5 */
	bool stepperFlipDirection : 1 {};
	/**
	 * Estimate engine torque from MAP, RPM, ignition timing and friction losses. Required for automatic TCU torque reduction. Manual shift reduction and brake torque reporting work independently.
	offset 3712 bit 6 */
	bool enableTorqueEstimator : 1 {};
	/**
	 * Check engine light with the key on and the engine stopped. On: lit, to show that the light works. Off: stays dark. Active error codes are shown either way.
	offset 3712 bit 7 */
	bool malfunctionIndicatorKeyOnDisabled : 1 {};
	/**
	offset 3712 bit 8 */
	bool unusedBit_Fancy9 : 1 {};
	/**
	offset 3712 bit 9 */
	bool unusedBit_Fancy10 : 1 {};
	/**
	offset 3712 bit 10 */
	bool unusedBit_Fancy11 : 1 {};
	/**
	offset 3712 bit 11 */
	bool unusedBit_Fancy12 : 1 {};
	/**
	offset 3712 bit 12 */
	bool unusedBit_Fancy13 : 1 {};
	/**
	offset 3712 bit 13 */
	bool unusedBit_Fancy14 : 1 {};
	/**
	offset 3712 bit 14 */
	bool unusedBit_Fancy15 : 1 {};
	/**
	offset 3712 bit 15 */
	bool unusedBit_Fancy16 : 1 {};
	/**
	 * Driveshaft reference for gear detection. Main Vehicle Speed uses wheel revolutions/km and final drive ratio. Output Shaft Speed reads shaft RPM directly and requires an OSS provider.
	offset 3712 bit 16 */
	bool gearDetectionUseOutputShaftSpeed : 1 {};
	/**
	 * RPM source when Speed Source is Output Shaft Speed. Main Vehicle Speed retains automatic input-shaft selection when that sensor is registered.
	offset 3712 bit 17 */
	bool gearDetectionRpmSourceIsInputShaftSpeed : 1 {};
	/**
	offset 3712 bit 18 */
	bool unusedBit_Fancy19 : 1 {};
	/**
	 * How much idle air to add while the A/C is on: a fixed amount, or a curve by A/C pressure.
	offset 3712 bit 19 */
	bool useAcIdlePressureCurve : 1 {};
	/**
	offset 3712 bit 20 */
	bool unusedBit_Fancy21 : 1 {};
	/**
	 * Compare the selected Slip RPM Source with expected RPM for the detected gear. Requires Speed Source = Output Shaft Speed, a valid gear and the minimum vehicle speed. Wheel-based references cannot identify transmission slip.
	offset 3712 bit 21 */
	bool transmissionSlipDetectionEnabled : 1 {};
	/**
	 * Input Shaft Speed measures internal gearbox slip. Engine RPM also includes clutch or torque-converter slip. Accurate gear ratios are required.
	offset 3712 bit 22 */
	bool transmissionSlipRpmSourceIsInputShaftSpeed : 1 {};
	/**
	 * Use the Purple 8HP gateway on the rusEFI CAN data bus. Requires rusEFI CAN broadcast and CAN read. Replaces both local shaft speed inputs.
	offset 3712 bit 23 */
	bool purple8hpEnabled : 1 {};
	/**
	offset 3712 bit 24 */
	bool unusedBit_Fancy25 : 1 {};
	/**
	offset 3712 bit 25 */
	bool unusedBit_Fancy26 : 1 {};
	/**
	offset 3712 bit 26 */
	bool unusedBit_Fancy27 : 1 {};
	/**
	offset 3712 bit 27 */
	bool unusedBit_Fancy28 : 1 {};
	/**
	offset 3712 bit 28 */
	bool unusedBit_Fancy29 : 1 {};
	/**
	offset 3712 bit 29 */
	bool unusedBit_Fancy30 : 1 {};
	/**
	offset 3712 bit 30 */
	bool unusedBit_Fancy31 : 1 {};
	/**
	offset 3712 bit 31 */
	bool unusedBit_Fancy32 : 1 {};
	/**
	 * offset 3716
	 */
	nitrous_arming_method_e nitrousControlArmingMethod;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3717
	 */
	uint8_t alignmentFill_at_3717[1] = {};
	/**
	 * Pin that activates nitrous control
	 * offset 3718
	 */
	switch_input_pin_e nitrousControlTriggerPin;
	/**
	 * offset 3720
	 */
	pin_input_mode_e nitrousControlTriggerPinMode;
	/**
	 * offset 3721
	 */
	lua_gauge_e nitrousLuaGauge;
	/**
	 * offset 3722
	 */
	lua_gauge_meaning_e nitrousLuaGaugeMeaning;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3723
	 */
	uint8_t alignmentFill_at_3723[1] = {};
	/**
	 * offset 3724
	 */
	float nitrousLuaGaugeArmingValue;
	/**
	 * offset 3728
	 */
	int nitrousMinimumTps;
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 3732
	 */
	int16_t nitrousMinimumClt;
	/**
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 3734
	 */
	int16_t nitrousMaximumMap;
	/**
	 * units: afr
	 * offset 3736
	 */
	scaled_channel<uint8_t, 10, 1> nitrousMaximumAfr;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3737
	 */
	uint8_t alignmentFill_at_3737[1] = {};
	/**
	 * units: rpm
	 * offset 3738
	 */
	uint16_t nitrousActivationRpm;
	/**
	 * units: rpm
	 * offset 3740
	 */
	uint16_t nitrousDeactivationRpm;
	/**
	 * units: rpm
	 * offset 3742
	 */
	uint16_t nitrousDeactivationRpmWindow;
	/**
	 * Retard timing by this amount during DFCO. Smooths the transition back from fuel cut. After fuel is restored, ramp timing back in over the period specified.
	 * units: deg
	 * offset 3744
	 */
	uint8_t dfcoRetardDeg;
	/**
	 * Smooths the transition back from fuel cut. After fuel is restored, ramp timing back in over the period specified.
	 * units: s
	 * offset 3745
	 */
	scaled_channel<uint8_t, 10, 1> dfcoRetardRampInTime;
	/**
	 * offset 3746
	 */
	output_pin_e nitrousRelayPin;
	/**
	 * offset 3748
	 */
	pin_output_mode_e nitrousRelayPinMode;
	/**
	 * units: %
	 * offset 3749
	 */
	int8_t nitrousFuelAdderPercent;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3750
	 */
	uint8_t alignmentFill_at_3750[2] = {};
	/**
	 * Retard timing to remove from actual final timing (after all corrections) due to additional air.
	 * units: deg
	 * offset 3752
	 */
	float nitrousIgnitionRetard;
	/**
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 3756
	 */
	uint16_t nitrousMinimumVehicleSpeed;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3758
	 */
	uint8_t alignmentFill_at_3758[2] = {};
	/**
	 * Exponential Average Alpha filtering parameter
	 * offset 3760
	 */
	float fuelLevelAveragingAlpha;
	/**
	 * How often do we update fuel level gauge
	 * units: seconds
	 * offset 3764
	 */
	float fuelLevelUpdatePeriodSec;
	/**
	 * Error below specified value
	 * units: v
	 * offset 3768
	 */
	float fuelLevelLowThresholdVoltage;
	/**
	 * Error above specified value
	 * units: v
	 * offset 3772
	 */
	float fuelLevelHighThresholdVoltage;
	/**
	 * A higher alpha (closer to 1) means the EMA reacts more quickly to changes in the data.
	 * '1' means no filtering, 0.98 would be some filtering.
	 * offset 3776
	 */
	float afrExpAverageAlpha;
	/**
	 * Compensates for trigger delay due to belt stretch, or other electromechanical issues. beware that raising this value advances ignition timing!
	 * units: uS
	 * offset 3780
	 */
	scaled_channel<uint8_t, 1, 1> sparkHardwareLatencyCorrection;
	/**
	 * Delay before cutting fuel due to extra high oil pressure. Use this to ignore short pressure blips and sensor noise.
	 * units: sec
	 * offset 3781
	 */
	scaled_channel<uint8_t, 10, 1> maxOilPressureTimeout;
	/**
	 * units: kg/h
	 * offset 3782
	 */
	scaled_channel<uint16_t, 100, 1> idleFlowEstimateFlow[8] = {};
	/**
	 * units: %
	 * offset 3798
	 */
	scaled_channel<uint8_t, 2, 1> idleFlowEstimatePosition[8] = {};
	/**
	 * units: mg
	 * offset 3806
	 */
	int8_t airmassToTimingBins[8] = {};
	/**
	 * units: deg
	 * offset 3814
	 */
	int8_t airmassToTimingValues[8] = {};
	/**
	 * Time for the idle RPM target to ramp down from the elevated return-to-idle value (the RPM on entering idle, at most normal target + 'RPM upper limit') to the normal target. Longer duration gives a gentler, slower settle to idle. Only used when 'Ramp target on return to idle' is enabled.
	 * units: seconds
	 * offset 3822
	 */
	scaled_channel<uint8_t, 10, 1> idleReturnTargetRampDuration;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3823
	 */
	uint8_t alignmentFill_at_3823[1] = {};
	/**
	 * Voltage when the @#WG_IN_SENTENCE#@ is fully open
	 * units: v
	 * offset 3824
	 */
	float wastegatePositionOpenedVoltage;
	/**
	 * Voltage when the @#WG_IN_SENTENCE#@ is closed
	 * units: v
	 * offset 3828
	 */
	float wastegatePositionClosedVoltage;
	/**
	 * offset 3832
	 */
	wbo_s canWbo[CAN_WBO_COUNT] = {};
	/**
	 * offset 3848
	 */
	output_pin_e vvlRelayPin;
	/**
	 * offset 3850
	 */
	pin_output_mode_e vvlRelayPinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3851
	 */
	uint8_t alignmentFill_at_3851[1] = {};
	/**
	 * offset 3852
	 */
	vvl_s vvlController;
	/**
	 * offset 3876
	 */
	rotational_idle_s rotationalIdleController;
	/**
	 * Launch RPM Threshold: when above 0, launch only engages if the activation switch (button/clutch) is pressed at or below this RPM, and stays latched while held - even past this RPM. This lets a standing launch (switch pressed low, revved up) coexist with flat shift / torque reduction (switch blipped high during an upshift). 0 disables the gate (legacy behavior).
	 * units: rpm
	 * offset 3912
	 */
	uint16_t launchRpmThreshold;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3914
	 */
	uint8_t alignmentFill_at_3914[2] = {};
	/**
	 * Misfire Detection: master enable. Active at idle only. Latches check-engine light (P0300) once the count threshold is reached.
	offset 3916 bit 0 */
	bool misfireDetectionEnabled : 1 {};
	/**
	offset 3916 bit 1 */
	bool unusedBit_1085_1 : 1 {};
	/**
	offset 3916 bit 2 */
	bool unusedBit_1085_2 : 1 {};
	/**
	offset 3916 bit 3 */
	bool unusedBit_1085_3 : 1 {};
	/**
	offset 3916 bit 4 */
	bool unusedBit_1085_4 : 1 {};
	/**
	offset 3916 bit 5 */
	bool unusedBit_1085_5 : 1 {};
	/**
	offset 3916 bit 6 */
	bool unusedBit_1085_6 : 1 {};
	/**
	offset 3916 bit 7 */
	bool unusedBit_1085_7 : 1 {};
	/**
	offset 3916 bit 8 */
	bool unusedBit_1085_8 : 1 {};
	/**
	offset 3916 bit 9 */
	bool unusedBit_1085_9 : 1 {};
	/**
	offset 3916 bit 10 */
	bool unusedBit_1085_10 : 1 {};
	/**
	offset 3916 bit 11 */
	bool unusedBit_1085_11 : 1 {};
	/**
	offset 3916 bit 12 */
	bool unusedBit_1085_12 : 1 {};
	/**
	offset 3916 bit 13 */
	bool unusedBit_1085_13 : 1 {};
	/**
	offset 3916 bit 14 */
	bool unusedBit_1085_14 : 1 {};
	/**
	offset 3916 bit 15 */
	bool unusedBit_1085_15 : 1 {};
	/**
	offset 3916 bit 16 */
	bool unusedBit_1085_16 : 1 {};
	/**
	offset 3916 bit 17 */
	bool unusedBit_1085_17 : 1 {};
	/**
	offset 3916 bit 18 */
	bool unusedBit_1085_18 : 1 {};
	/**
	offset 3916 bit 19 */
	bool unusedBit_1085_19 : 1 {};
	/**
	offset 3916 bit 20 */
	bool unusedBit_1085_20 : 1 {};
	/**
	offset 3916 bit 21 */
	bool unusedBit_1085_21 : 1 {};
	/**
	offset 3916 bit 22 */
	bool unusedBit_1085_22 : 1 {};
	/**
	offset 3916 bit 23 */
	bool unusedBit_1085_23 : 1 {};
	/**
	offset 3916 bit 24 */
	bool unusedBit_1085_24 : 1 {};
	/**
	offset 3916 bit 25 */
	bool unusedBit_1085_25 : 1 {};
	/**
	offset 3916 bit 26 */
	bool unusedBit_1085_26 : 1 {};
	/**
	offset 3916 bit 27 */
	bool unusedBit_1085_27 : 1 {};
	/**
	offset 3916 bit 28 */
	bool unusedBit_1085_28 : 1 {};
	/**
	offset 3916 bit 29 */
	bool unusedBit_1085_29 : 1 {};
	/**
	offset 3916 bit 30 */
	bool unusedBit_1085_30 : 1 {};
	/**
	offset 3916 bit 31 */
	bool unusedBit_1085_31 : 1 {};
	/**
	 * Misfire Detection: minimum flagged firings within the recent-firings window before a misfire is counted.
	 * units: events
	 * offset 3920
	 */
	uint8_t misfireConsecutiveCount;
	/**
	 * Misfire Detection: sliding window size in firings across all cylinders.
	 * units: firings
	 * offset 3921
	 */
	uint8_t misfireWindowFirings;
	/**
	 * Misfire Detection: total counted misfires before the MIL latches. 0 = monitor-only.
	 * units: events
	 * offset 3922
	 */
	uint16_t misfireCountThreshold;
	/**
	 * Misfire Detection: threshold multiplier (baseline + K * wobble). Default 3.0.
	 * offset 3924
	 */
	float misfireK;
	/**
	 * Misfire Detection: window start, degrees after each cylinder's TDC.
	 * units: deg
	 * offset 3928
	 */
	float misfireWindowStart;
	/**
	 * Misfire Detection: window end, degrees after each cylinder's TDC.
	 * units: deg
	 * offset 3932
	 */
	float misfireWindowEnd;
	/**
	 * Misfire Detection: EMA alpha when segment is slowing (above baseline).
	 * offset 3936
	 */
	float misfireEmaAlphaDecel;
	/**
	 * Misfire Detection: EMA alpha when segment is recovering (below baseline).
	 * offset 3940
	 */
	float misfireEmaAlphaAccel;
	/**
	 * Misfire Detection: wobble EMA alpha when spread is increasing.
	 * offset 3944
	 */
	float misfireWobbleAlphaRise;
	/**
	 * Misfire Detection: wobble EMA alpha when spread is decreasing.
	 * offset 3948
	 */
	float misfireWobbleAlphaFall;
	/**
	 * Misfire Detection: firings to wait after entering idle before flagging starts. 0 = immediate.
	 * units: cycles
	 * offset 3952
	 */
	uint16_t misfireSettleCycles;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3954
	 */
	uint8_t alignmentFill_at_3954[2] = {};
	/**
	 * offset 3956
	 */
	i2c_config_s i2c[I2C_BUS_TOTAL_COUNT] = {};
	/**
	 * offset 4004
	 */
	pca9685_config_s pca9685[PCA9685_COUNT] = {};
	/**
	 * offset 4012
	 */
	can_sniffer_channel_s canSniffer[EFI_CAN_BUS_COUNT] = {};
	/**
	 * Bus for Tx
	 * offset 4020
	 */
	can_bus_channel_e canSnifferTxBus;
	/**
	 * 'Trigger' mode will write a high speed log of trigger events (warning: uses lots of space!). 'Full MLG' mode will write a standard MLG of sensors, engine function, etc. similar to the one captured in TunerStudio. 'DTC Freeze Frame' will write one frame MLG log and short CSV trigger log on every DTC
	 * offset 4021
	 */
	SDLoggerMode sdLoggerMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 4022
	 */
	uint8_t alignmentFill_at_4022[2] = {};
	/**
	 * Dwell Duty Mode: when enabled, ignores the RPM/voltage dwell tables and computes dwell as a fixed percentage of the time between consecutive ignition pulses. Required for Ford TFI modules that expect a 50% duty cycle square wave.
	offset 4024 bit 0 */
	bool dwellDutyModeEnabled : 1 {};
	/**
	offset 4024 bit 1 */
	bool unusedBit_1135_1 : 1 {};
	/**
	offset 4024 bit 2 */
	bool unusedBit_1135_2 : 1 {};
	/**
	offset 4024 bit 3 */
	bool unusedBit_1135_3 : 1 {};
	/**
	offset 4024 bit 4 */
	bool unusedBit_1135_4 : 1 {};
	/**
	offset 4024 bit 5 */
	bool unusedBit_1135_5 : 1 {};
	/**
	offset 4024 bit 6 */
	bool unusedBit_1135_6 : 1 {};
	/**
	offset 4024 bit 7 */
	bool unusedBit_1135_7 : 1 {};
	/**
	offset 4024 bit 8 */
	bool unusedBit_1135_8 : 1 {};
	/**
	offset 4024 bit 9 */
	bool unusedBit_1135_9 : 1 {};
	/**
	offset 4024 bit 10 */
	bool unusedBit_1135_10 : 1 {};
	/**
	offset 4024 bit 11 */
	bool unusedBit_1135_11 : 1 {};
	/**
	offset 4024 bit 12 */
	bool unusedBit_1135_12 : 1 {};
	/**
	offset 4024 bit 13 */
	bool unusedBit_1135_13 : 1 {};
	/**
	offset 4024 bit 14 */
	bool unusedBit_1135_14 : 1 {};
	/**
	offset 4024 bit 15 */
	bool unusedBit_1135_15 : 1 {};
	/**
	offset 4024 bit 16 */
	bool unusedBit_1135_16 : 1 {};
	/**
	offset 4024 bit 17 */
	bool unusedBit_1135_17 : 1 {};
	/**
	offset 4024 bit 18 */
	bool unusedBit_1135_18 : 1 {};
	/**
	offset 4024 bit 19 */
	bool unusedBit_1135_19 : 1 {};
	/**
	offset 4024 bit 20 */
	bool unusedBit_1135_20 : 1 {};
	/**
	offset 4024 bit 21 */
	bool unusedBit_1135_21 : 1 {};
	/**
	offset 4024 bit 22 */
	bool unusedBit_1135_22 : 1 {};
	/**
	offset 4024 bit 23 */
	bool unusedBit_1135_23 : 1 {};
	/**
	offset 4024 bit 24 */
	bool unusedBit_1135_24 : 1 {};
	/**
	offset 4024 bit 25 */
	bool unusedBit_1135_25 : 1 {};
	/**
	offset 4024 bit 26 */
	bool unusedBit_1135_26 : 1 {};
	/**
	offset 4024 bit 27 */
	bool unusedBit_1135_27 : 1 {};
	/**
	offset 4024 bit 28 */
	bool unusedBit_1135_28 : 1 {};
	/**
	offset 4024 bit 29 */
	bool unusedBit_1135_29 : 1 {};
	/**
	offset 4024 bit 30 */
	bool unusedBit_1135_30 : 1 {};
	/**
	offset 4024 bit 31 */
	bool unusedBit_1135_31 : 1 {};
	/**
	 * Dwell Duty Mode: percentage of the inter-spark interval used as coil dwell time. 50 = half the interval between pulses (standard TFI target).
	 * units: %
	 * offset 4028
	 */
	uint8_t dwellDutyPercent;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 4029
	 */
	uint8_t alignmentFill_at_4029[1] = {};
	/**
	 * Match Purple's rusEfiOutputBaseAddress. The next ID carries shaft speeds, oil temperature and converter status. IDs above 2047 use extended frames.
	 * offset 4030
	 */
	uint16_t purple8hpBaseAddress;
	/**
	 * Signed idle position offset when Lua reports Park or Neutral via setParkNeutral(boolean). Negative values reduce opening, positive values increase it. Added to running open-loop idle, not target RPM. Zero disables the correction.
	 * units: %
	 * offset 4032
	 */
	float idleParkNeutralOffset;
	/**
	 * Below this vehicle speed, transmission slip is invalid. Zero is reset to the 5 km/h default.
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 4036
	 */
	uint8_t transmissionSlipMinVss;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 4037
	 */
	uint8_t alignmentFill_at_4037[1] = {};
	/**
	 * Output-shaft pulse input. Leave unassigned for a Lua/CAN provider using Sensor.new("OutputShaftSpeed") in RPM. Use a separate input from the main vehicle speed sensor.
	 * offset 4038
	 */
	brain_input_pin_e outputShaftSpeedSensorPin;
	/**
	 * Pulses per output-shaft revolution.
	 * units: count
	 * offset 4040
	 */
	uint8_t outputShaftSpeedSensorTeeth;
	/**
	 * Output-shaft low-pass filter reciprocal. Higher values average more teeth.
	 * offset 4041
	 */
	uint8_t ossFilterReciprocal;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 4042
	 */
	uint8_t alignmentFill_at_4042[2] = {};
	/**
	 * Hold a captured RPM window while moving with the activation switch or Lua trigger held.
	offset 4044 bit 0 */
	bool rollingLaunchEnabled : 1 {};
	/**
	offset 4044 bit 1 */
	bool unusedBit_1177_1 : 1 {};
	/**
	offset 4044 bit 2 */
	bool unusedBit_1177_2 : 1 {};
	/**
	offset 4044 bit 3 */
	bool unusedBit_1177_3 : 1 {};
	/**
	offset 4044 bit 4 */
	bool unusedBit_1177_4 : 1 {};
	/**
	offset 4044 bit 5 */
	bool unusedBit_1177_5 : 1 {};
	/**
	offset 4044 bit 6 */
	bool unusedBit_1177_6 : 1 {};
	/**
	offset 4044 bit 7 */
	bool unusedBit_1177_7 : 1 {};
	/**
	offset 4044 bit 8 */
	bool unusedBit_1177_8 : 1 {};
	/**
	offset 4044 bit 9 */
	bool unusedBit_1177_9 : 1 {};
	/**
	offset 4044 bit 10 */
	bool unusedBit_1177_10 : 1 {};
	/**
	offset 4044 bit 11 */
	bool unusedBit_1177_11 : 1 {};
	/**
	offset 4044 bit 12 */
	bool unusedBit_1177_12 : 1 {};
	/**
	offset 4044 bit 13 */
	bool unusedBit_1177_13 : 1 {};
	/**
	offset 4044 bit 14 */
	bool unusedBit_1177_14 : 1 {};
	/**
	offset 4044 bit 15 */
	bool unusedBit_1177_15 : 1 {};
	/**
	offset 4044 bit 16 */
	bool unusedBit_1177_16 : 1 {};
	/**
	offset 4044 bit 17 */
	bool unusedBit_1177_17 : 1 {};
	/**
	offset 4044 bit 18 */
	bool unusedBit_1177_18 : 1 {};
	/**
	offset 4044 bit 19 */
	bool unusedBit_1177_19 : 1 {};
	/**
	offset 4044 bit 20 */
	bool unusedBit_1177_20 : 1 {};
	/**
	offset 4044 bit 21 */
	bool unusedBit_1177_21 : 1 {};
	/**
	offset 4044 bit 22 */
	bool unusedBit_1177_22 : 1 {};
	/**
	offset 4044 bit 23 */
	bool unusedBit_1177_23 : 1 {};
	/**
	offset 4044 bit 24 */
	bool unusedBit_1177_24 : 1 {};
	/**
	offset 4044 bit 25 */
	bool unusedBit_1177_25 : 1 {};
	/**
	offset 4044 bit 26 */
	bool unusedBit_1177_26 : 1 {};
	/**
	offset 4044 bit 27 */
	bool unusedBit_1177_27 : 1 {};
	/**
	offset 4044 bit 28 */
	bool unusedBit_1177_28 : 1 {};
	/**
	offset 4044 bit 29 */
	bool unusedBit_1177_29 : 1 {};
	/**
	offset 4044 bit 30 */
	bool unusedBit_1177_30 : 1 {};
	/**
	offset 4044 bit 31 */
	bool unusedBit_1177_31 : 1 {};
	/**
	 * Hardware activation switch, OR-ed with setRollingLaunchTrigger(1). Unassigned allows Lua-only activation.
	 * offset 4048
	 */
	switch_input_pin_e rollingLaunchActivatePin;
	/**
	 * offset 4050
	 */
	pin_input_mode_e rollingLaunchActivatePinMode;
	/**
	 * Ignition timing removed while armed. This is relative retard, not an absolute timing target.
	 * units: deg
	 * offset 4051
	 */
	uint8_t rollingLaunchTimingRetard;
	/**
	 * Additional fuel while armed. Removed immediately when disarmed.
	 * units: %
	 * offset 4052
	 */
	uint8_t rollingLaunchFuelAdderPercent;
	/**
	 * Time for the timing retard to decay to zero after release or loss of an arming gate. Zero removes retard immediately.
	 * units: s
	 * offset 4053
	 */
	scaled_channel<uint8_t, 10, 1> rollingLaunchRampOutTime;
	/**
	 * RPM above the captured arming RPM where spark skip reaches 100%. Zero requests a hard cut at the captured RPM.
	 * units: rpm
	 * offset 4054
	 */
	uint16_t rollingLaunchRpmWindow;
	/**
	 * Minimum RPM while the trigger is held. Crossing this gate can arm without another button press.
	 * units: rpm
	 * offset 4056
	 */
	uint16_t rollingLaunchMinArmRpm;
	/**
	 * Maximum captured target RPM. The normal rev limiter remains independent.
	 * units: rpm
	 * offset 4058
	 */
	uint16_t rollingLaunchMaxRpm;
	/**
	 * Minimum vehicle speed while the trigger is held. Requires valid vehicle speed.
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 4060
	 */
	uint16_t rollingLaunchMinVss;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 4062
	 */
	uint8_t alignmentFill_at_4062[2] = {};
	/**
	 * Exponential smoothing applied independently to TPS1 and TPS2 on each resolved sensor read.
	 * 1 passes readings through. Lower values add smoothing and feedback delay. This is not a fixed-rate filter.
	 * offset 4064
	 */
	float tpsExpAverageAlpha;
	/**
	 * If TPS changes by at least this much within tpsExpAverageResetTimeMs, the ExpAverage filter resets and jumps straight to the new raw value instead of smoothing into it. Set to 0 to disable.
	 * units: %
	 * offset 4068
	 */
	float tpsExpAverageResetThreshold;
	/**
	 * Time window for tpsExpAverageResetThreshold - a change of that size within this many milliseconds triggers an immediate ExpAverage reset. Set to 0 to disable.
	 * units: ms
	 * offset 4072
	 */
	float tpsExpAverageResetTimeMs;
	/**
	 * Pull ignition timing while the TPS acceleration-enrichment threshold is exceeded, then decay the retard to zero. This uses the TPS delta and lookback, not acoustic knock detection.
	offset 4076 bit 0 */
	bool burstKnockEnabled : 1 {};
	/**
	offset 4076 bit 1 */
	bool unusedBit_1222_1 : 1 {};
	/**
	offset 4076 bit 2 */
	bool unusedBit_1222_2 : 1 {};
	/**
	offset 4076 bit 3 */
	bool unusedBit_1222_3 : 1 {};
	/**
	offset 4076 bit 4 */
	bool unusedBit_1222_4 : 1 {};
	/**
	offset 4076 bit 5 */
	bool unusedBit_1222_5 : 1 {};
	/**
	offset 4076 bit 6 */
	bool unusedBit_1222_6 : 1 {};
	/**
	offset 4076 bit 7 */
	bool unusedBit_1222_7 : 1 {};
	/**
	offset 4076 bit 8 */
	bool unusedBit_1222_8 : 1 {};
	/**
	offset 4076 bit 9 */
	bool unusedBit_1222_9 : 1 {};
	/**
	offset 4076 bit 10 */
	bool unusedBit_1222_10 : 1 {};
	/**
	offset 4076 bit 11 */
	bool unusedBit_1222_11 : 1 {};
	/**
	offset 4076 bit 12 */
	bool unusedBit_1222_12 : 1 {};
	/**
	offset 4076 bit 13 */
	bool unusedBit_1222_13 : 1 {};
	/**
	offset 4076 bit 14 */
	bool unusedBit_1222_14 : 1 {};
	/**
	offset 4076 bit 15 */
	bool unusedBit_1222_15 : 1 {};
	/**
	offset 4076 bit 16 */
	bool unusedBit_1222_16 : 1 {};
	/**
	offset 4076 bit 17 */
	bool unusedBit_1222_17 : 1 {};
	/**
	offset 4076 bit 18 */
	bool unusedBit_1222_18 : 1 {};
	/**
	offset 4076 bit 19 */
	bool unusedBit_1222_19 : 1 {};
	/**
	offset 4076 bit 20 */
	bool unusedBit_1222_20 : 1 {};
	/**
	offset 4076 bit 21 */
	bool unusedBit_1222_21 : 1 {};
	/**
	offset 4076 bit 22 */
	bool unusedBit_1222_22 : 1 {};
	/**
	offset 4076 bit 23 */
	bool unusedBit_1222_23 : 1 {};
	/**
	offset 4076 bit 24 */
	bool unusedBit_1222_24 : 1 {};
	/**
	offset 4076 bit 25 */
	bool unusedBit_1222_25 : 1 {};
	/**
	offset 4076 bit 26 */
	bool unusedBit_1222_26 : 1 {};
	/**
	offset 4076 bit 27 */
	bool unusedBit_1222_27 : 1 {};
	/**
	offset 4076 bit 28 */
	bool unusedBit_1222_28 : 1 {};
	/**
	offset 4076 bit 29 */
	bool unusedBit_1222_29 : 1 {};
	/**
	offset 4076 bit 30 */
	bool unusedBit_1222_30 : 1 {};
	/**
	offset 4076 bit 31 */
	bool unusedBit_1222_31 : 1 {};
	/**
	 * Linear decay time measured from the last above-threshold TPS sample. Zero removes retard as soon as the transient ends.
	 * units: s
	 * offset 4080
	 */
	scaled_channel<uint8_t, 10, 1> burstKnockDecayTime;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 4081
	 */
	uint8_t alignmentFill_at_4081[3] = {};
	/**
	 * Ghost Cam: master enable. Requires the Engine State Machine.
	offset 4084 bit 0 */
	bool ghostCamEnabled : 1 {};
	/**
	offset 4084 bit 1 */
	bool unusedBit_1256_1 : 1 {};
	/**
	offset 4084 bit 2 */
	bool unusedBit_1256_2 : 1 {};
	/**
	offset 4084 bit 3 */
	bool unusedBit_1256_3 : 1 {};
	/**
	offset 4084 bit 4 */
	bool unusedBit_1256_4 : 1 {};
	/**
	offset 4084 bit 5 */
	bool unusedBit_1256_5 : 1 {};
	/**
	offset 4084 bit 6 */
	bool unusedBit_1256_6 : 1 {};
	/**
	offset 4084 bit 7 */
	bool unusedBit_1256_7 : 1 {};
	/**
	offset 4084 bit 8 */
	bool unusedBit_1256_8 : 1 {};
	/**
	offset 4084 bit 9 */
	bool unusedBit_1256_9 : 1 {};
	/**
	offset 4084 bit 10 */
	bool unusedBit_1256_10 : 1 {};
	/**
	offset 4084 bit 11 */
	bool unusedBit_1256_11 : 1 {};
	/**
	offset 4084 bit 12 */
	bool unusedBit_1256_12 : 1 {};
	/**
	offset 4084 bit 13 */
	bool unusedBit_1256_13 : 1 {};
	/**
	offset 4084 bit 14 */
	bool unusedBit_1256_14 : 1 {};
	/**
	offset 4084 bit 15 */
	bool unusedBit_1256_15 : 1 {};
	/**
	offset 4084 bit 16 */
	bool unusedBit_1256_16 : 1 {};
	/**
	offset 4084 bit 17 */
	bool unusedBit_1256_17 : 1 {};
	/**
	offset 4084 bit 18 */
	bool unusedBit_1256_18 : 1 {};
	/**
	offset 4084 bit 19 */
	bool unusedBit_1256_19 : 1 {};
	/**
	offset 4084 bit 20 */
	bool unusedBit_1256_20 : 1 {};
	/**
	offset 4084 bit 21 */
	bool unusedBit_1256_21 : 1 {};
	/**
	offset 4084 bit 22 */
	bool unusedBit_1256_22 : 1 {};
	/**
	offset 4084 bit 23 */
	bool unusedBit_1256_23 : 1 {};
	/**
	offset 4084 bit 24 */
	bool unusedBit_1256_24 : 1 {};
	/**
	offset 4084 bit 25 */
	bool unusedBit_1256_25 : 1 {};
	/**
	offset 4084 bit 26 */
	bool unusedBit_1256_26 : 1 {};
	/**
	offset 4084 bit 27 */
	bool unusedBit_1256_27 : 1 {};
	/**
	offset 4084 bit 28 */
	bool unusedBit_1256_28 : 1 {};
	/**
	offset 4084 bit 29 */
	bool unusedBit_1256_29 : 1 {};
	/**
	offset 4084 bit 30 */
	bool unusedBit_1256_30 : 1 {};
	/**
	offset 4084 bit 31 */
	bool unusedBit_1256_31 : 1 {};
	/**
	 * Ghost Cam: hardware activation switch, OR-ed with setGhostCamTrigger(1). Asserting either while the engine is idling engages Ghost Cam. Unassigned allows Lua-only activation.
	 * offset 4088
	 */
	switch_input_pin_e ghostCamActivatePin;
	/**
	 * offset 4090
	 */
	pin_input_mode_e ghostCamActivatePinMode;
	/**
	 * Ghost Cam: minimum coolant temperature required to engage. Below this the mode cannot activate.
	 * units: deg C
	 * offset 4091
	 */
	int8_t ghostCamCltMin;
	/**
	 * Ghost Cam: open-loop idle valve base duty override. Replaces the CLT-table idle position while active (closed-loop idle correction still adds on top).
	 * units: %
	 * offset 4092
	 */
	scaled_channel<uint8_t, 1, 1> ghostCamIdleBaseDuty;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 4093
	 */
	uint8_t alignmentFill_at_4093[1] = {};
	/**
	 * Ghost Cam: idle RPM target override. Used as the closed-loop idle RPM setpoint while active.
	 * units: rpm
	 * offset 4094
	 */
	uint16_t ghostCamIdleRpm;
	/**
	 * Ghost Cam: AFR target override. Short term trim stays active and chases this target.
	 * units: AFR
	 * offset 4096
	 */
	float ghostCamTargetAfr;
	/**
	 * Ghost Cam: VVT intake cam target override. Cam overlap is the primary lope mechanism on VVT engines.
	 * units: deg
	 * offset 4100
	 */
	float ghostCamIntakeCamAngle;
	/**
	 * Ghost Cam: VVT exhaust cam target override.
	 * units: deg
	 * offset 4104
	 */
	float ghostCamExhaustCamAngle;
	/**
	 * Ghost Cam: idle ignition timing PID used in place of the normal idle timing PID while active. Output is degrees of advance per rpm of error.
	 * offset 4108
	 */
	pid_s ghostCamTimingPid;
	/**
	 * Engine SM: TPS threshold above which the engine is at Wide Open Throttle.
	 * units: %
	 * offset 4128
	 */
	uint8_t smWotTpsThreshold;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 4129
	 */
	uint8_t alignmentFill_at_4129[3] = {};
	/**
	 * Engine SM: drive STFT region selection from the live SM state (Idle/Overrun/WOT/Cruise) instead of the RPM/load region thresholds. The per-region STFT settings (time constant, max add/remove) are reused unchanged.
	offset 4132 bit 0 */
	bool stateBasedStft : 1 {};
	/**
	 * Engine SM: a second clutch switch is also wired (e.g. both Clutch-Up and Clutch-Down, not just whichever is selected below). Lets shift detection open the window on the earliest available press edge and close it on the earliest available release edge, instead of relying solely on the configured switch's own edges.
	offset 4132 bit 1 */
	bool smSecondClutchSwitchAvailable : 1 {};
	/**
	 * Engine SM: while the shift latch (smShiftLatchTimeMs) is active, a fresh Clutch-Down full-press resets it back to the full duration instead of letting it expire -- keeps Upshifting/Downshifting asserted through a flurry of quick consecutive shifts. Requires smSecondClutchSwitchAvailable (both Clutch-Up and Clutch-Down wired).
	offset 4132 bit 2 */
	bool smRelatchOnClutchDown : 1 {};
	/**
	offset 4132 bit 3 */
	bool unusedBit_1302_3 : 1 {};
	/**
	offset 4132 bit 4 */
	bool unusedBit_1302_4 : 1 {};
	/**
	offset 4132 bit 5 */
	bool unusedBit_1302_5 : 1 {};
	/**
	offset 4132 bit 6 */
	bool unusedBit_1302_6 : 1 {};
	/**
	offset 4132 bit 7 */
	bool unusedBit_1302_7 : 1 {};
	/**
	offset 4132 bit 8 */
	bool unusedBit_1302_8 : 1 {};
	/**
	offset 4132 bit 9 */
	bool unusedBit_1302_9 : 1 {};
	/**
	offset 4132 bit 10 */
	bool unusedBit_1302_10 : 1 {};
	/**
	offset 4132 bit 11 */
	bool unusedBit_1302_11 : 1 {};
	/**
	offset 4132 bit 12 */
	bool unusedBit_1302_12 : 1 {};
	/**
	offset 4132 bit 13 */
	bool unusedBit_1302_13 : 1 {};
	/**
	offset 4132 bit 14 */
	bool unusedBit_1302_14 : 1 {};
	/**
	offset 4132 bit 15 */
	bool unusedBit_1302_15 : 1 {};
	/**
	offset 4132 bit 16 */
	bool unusedBit_1302_16 : 1 {};
	/**
	offset 4132 bit 17 */
	bool unusedBit_1302_17 : 1 {};
	/**
	offset 4132 bit 18 */
	bool unusedBit_1302_18 : 1 {};
	/**
	offset 4132 bit 19 */
	bool unusedBit_1302_19 : 1 {};
	/**
	offset 4132 bit 20 */
	bool unusedBit_1302_20 : 1 {};
	/**
	offset 4132 bit 21 */
	bool unusedBit_1302_21 : 1 {};
	/**
	offset 4132 bit 22 */
	bool unusedBit_1302_22 : 1 {};
	/**
	offset 4132 bit 23 */
	bool unusedBit_1302_23 : 1 {};
	/**
	offset 4132 bit 24 */
	bool unusedBit_1302_24 : 1 {};
	/**
	offset 4132 bit 25 */
	bool unusedBit_1302_25 : 1 {};
	/**
	offset 4132 bit 26 */
	bool unusedBit_1302_26 : 1 {};
	/**
	offset 4132 bit 27 */
	bool unusedBit_1302_27 : 1 {};
	/**
	offset 4132 bit 28 */
	bool unusedBit_1302_28 : 1 {};
	/**
	offset 4132 bit 29 */
	bool unusedBit_1302_29 : 1 {};
	/**
	offset 4132 bit 30 */
	bool unusedBit_1302_30 : 1 {};
	/**
	offset 4132 bit 31 */
	bool unusedBit_1302_31 : 1 {};
	/**
	 * Engine SM: Clutch switch that signals an upshift. 'Clutch Up' opens the shift window when the pedal leaves rest (falling edge, drivetrain still locked) and closes it when the pedal returns to rest
	 * units: 'Clutch Down' opens the window on full press and closes it on release. Flat-shift torque reduction always overrides this.
	 * offset 4136
	 */
	sm_clutch_switch_e smUpshiftClutchSwitch;
	/**
	 * Engine SM: Clutch switch that signals a downshift.
	 * offset 4137
	 */
	sm_clutch_switch_e smDownshiftClutchSwitch;
	/**
	 * Engine SM: Signal source for the shift-direction accumulator. RPM Rate: accumulates positive/negative based on engine RPM rate of change. VSS Rate: accumulates based on vehicle speed rate of change (needs VSS sensor).
	 * offset 4138
	 */
	sm_shift_detection_mode_e smShiftDetectionMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 4139
	 */
	uint8_t alignmentFill_at_4139[1] = {};
	/**
	 * Engine SM: RPM/s rate threshold to enter the Accelerating state. Also the accumulator gain normalizer while accelerating -- at exactly this rate the accumulator climbs at smAccumulatorGain pct/s, faster rates climb proportionally faster. 0 disables the Accelerating state. In VSS Rate mode this numeric value also normalizes the accumulator signal in km/h/s.
	 * units: RPM/s
	 * offset 4140
	 */
	int16_t smAccelRateThreshold;
	/**
	 * Engine SM: RPM/s rate threshold to enter the Decelerating state (RPM falling faster than this). Also the accumulator normalizer in Overrun. 0 disables the Decelerating state. In VSS Rate mode this numeric value also normalizes the accumulator signal in km/h/s.
	 * units: RPM/s
	 * offset 4142
	 */
	int16_t smDecelRateThreshold;
	/**
	 * Engine SM: Time window used to compute RPM rate of change (RPM/s, "RPM/t") for Accelerating/Decelerating state detection and the RPM-rate shift-accumulator signal. Larger values smooth out sensor/tooth noise at the cost of slower response, smaller values track faster but are noisier. Internally floored to one slow-callback tick (50 ms). smAccelRateThreshold/smDecelRateThreshold stay in RPM/s regardless of this setting and do not need re-tuning when it changes.
	 * units: ms
	 * offset 4144
	 */
	uint16_t smRpmRateWindowMs;
	/**
	 * Engine SM: once shift direction is confirmed, hold Upshifting/Downshifting true for at least this long. 0 = no latch.
	 * units: ms
	 * offset 4146
	 */
	uint16_t smShiftLatchTimeMs;
	/**
	 * Engine SM: time to hold the Transient state after the accel-enrichment threshold drops. 0 = no hold.
	 * units: ms
	 * offset 4148
	 */
	uint16_t smTransientHoldTimeMs;
	/**
	 * Engine SM: VSS Rate mode only -- minimum vehicle speed. Below this the accumulator decays instead of accumulating. 0 = no minimum.
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 4150
	 */
	uint16_t smShiftMinVss;
	/**
	 * Engine SM: Accumulator must reach or exceed this value (0..100) to confirm an upshift. The accumulator runs from -100 to +100.
	 * offset 4152
	 */
	int8_t smAccumulatorUpshiftThreshold;
	/**
	 * Engine SM: Accumulator must reach or fall below the negative of this value (0..100) to confirm a downshift.
	 * offset 4153
	 */
	int8_t smAccumulatorDownshiftThreshold;
	/**
	 * Engine SM: once the Accelerating rate threshold is met, hold the Accelerating state for at least this long after the rate drops back below threshold. A fresh threshold crossing during the hold resets it back to the full duration. Broken immediately by a lift into the Coasting/Overrun phase, so a stale hold can never mask Overrun/DFCO. 0 = no hold (raw signal, legacy behavior).
	 * units: ms
	 * offset 4154
	 */
	uint16_t smAccelHoldMs;
	/**
	 * Engine SM: Accumulator climb rate in %/s per 1x threshold ratio. At exactly the threshold rate, the accumulator changes by this many %/s. Larger = faster response.
	 * units: %/s
	 * offset 4156
	 */
	float smAccumulatorGain;
	/**
	 * Engine SM: Rate at which the accumulator decays toward 0 (%/s) when the signal is within the �threshold dead-band. Larger = faster decay.
	 * units: %/s
	 * offset 4160
	 */
	float smAccumulatorDecayRate;
	/**
	 * Engine SM: once continuously in the Accelerating state for this long, a still-negative accumulator (left over from a prior decel run) is forced to 0 instead of waiting for it to decay/climb across zero on its own. Symmetrically, once continuously in Decelerating or Overrun for this long, a still-positive accumulator is forced to 0. Lets a same-gear direction reversal (e.g. a long overrun immediately followed by acceleration) shed a large stale opposite-sign accumulator quickly, rather than needing an equally long run the other way to null it out and risking a stale shift-direction call (e.g. a spurious downshift blip on clutch-in right after tipping back into the throttle). 0 = disabled (legacy decay/cross-only behavior).
	 * units: ms
	 * offset 4164
	 */
	uint16_t smAccumulatorSnapTimeMs;
	/**
	 * Engine Temperature Overlay: CLT below this is Cold engine. Between this and smHotTempThreshold is Operating temperature.
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 4166
	 */
	int16_t smColdTempThreshold;
	/**
	 * Engine Temperature Overlay: CLT above this is Hot engine. Below smColdTempThreshold is Cold, between both is Operating temperature.
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 4168
	 */
	int16_t smHotTempThreshold;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 4170
	 */
	uint8_t alignmentFill_at_4170[2] = {};
	/**
	 * Add an AFR offset according to continuous time in the Engine State Machine WOT state. Requires Enable Engine State Machine. Negative values richen; positive values lean. Leaving WOT resets the timer and offset.
	offset 4172 bit 0 */
	bool wotEnrichmentEnabled : 1 {};
	/**
	offset 4172 bit 1 */
	bool unusedBit_1351_1 : 1 {};
	/**
	offset 4172 bit 2 */
	bool unusedBit_1351_2 : 1 {};
	/**
	offset 4172 bit 3 */
	bool unusedBit_1351_3 : 1 {};
	/**
	offset 4172 bit 4 */
	bool unusedBit_1351_4 : 1 {};
	/**
	offset 4172 bit 5 */
	bool unusedBit_1351_5 : 1 {};
	/**
	offset 4172 bit 6 */
	bool unusedBit_1351_6 : 1 {};
	/**
	offset 4172 bit 7 */
	bool unusedBit_1351_7 : 1 {};
	/**
	offset 4172 bit 8 */
	bool unusedBit_1351_8 : 1 {};
	/**
	offset 4172 bit 9 */
	bool unusedBit_1351_9 : 1 {};
	/**
	offset 4172 bit 10 */
	bool unusedBit_1351_10 : 1 {};
	/**
	offset 4172 bit 11 */
	bool unusedBit_1351_11 : 1 {};
	/**
	offset 4172 bit 12 */
	bool unusedBit_1351_12 : 1 {};
	/**
	offset 4172 bit 13 */
	bool unusedBit_1351_13 : 1 {};
	/**
	offset 4172 bit 14 */
	bool unusedBit_1351_14 : 1 {};
	/**
	offset 4172 bit 15 */
	bool unusedBit_1351_15 : 1 {};
	/**
	offset 4172 bit 16 */
	bool unusedBit_1351_16 : 1 {};
	/**
	offset 4172 bit 17 */
	bool unusedBit_1351_17 : 1 {};
	/**
	offset 4172 bit 18 */
	bool unusedBit_1351_18 : 1 {};
	/**
	offset 4172 bit 19 */
	bool unusedBit_1351_19 : 1 {};
	/**
	offset 4172 bit 20 */
	bool unusedBit_1351_20 : 1 {};
	/**
	offset 4172 bit 21 */
	bool unusedBit_1351_21 : 1 {};
	/**
	offset 4172 bit 22 */
	bool unusedBit_1351_22 : 1 {};
	/**
	offset 4172 bit 23 */
	bool unusedBit_1351_23 : 1 {};
	/**
	offset 4172 bit 24 */
	bool unusedBit_1351_24 : 1 {};
	/**
	offset 4172 bit 25 */
	bool unusedBit_1351_25 : 1 {};
	/**
	offset 4172 bit 26 */
	bool unusedBit_1351_26 : 1 {};
	/**
	offset 4172 bit 27 */
	bool unusedBit_1351_27 : 1 {};
	/**
	offset 4172 bit 28 */
	bool unusedBit_1351_28 : 1 {};
	/**
	offset 4172 bit 29 */
	bool unusedBit_1351_29 : 1 {};
	/**
	offset 4172 bit 30 */
	bool unusedBit_1351_30 : 1 {};
	/**
	offset 4172 bit 31 */
	bool unusedBit_1351_31 : 1 {};
	/**
	 * Continuous time in WOT, capped at 30 seconds.
	 * units: s
	 * offset 4176
	 */
	float wotEnrichmentTimeBins[WOT_ENRICHMENT_SIZE] = {};
	/**
	 * Offset added to the target AFR after the fuel-dependent stoichiometric conversion. This is an AFR change, not a fuel percentage.
	 * units: afr
	 * offset 4208
	 */
	float wotEnrichmentAfrAdder[WOT_ENRICHMENT_SIZE] = {};
	/**
	 * VVT Advanced Mode: master enable. Replaces the fixed PID offset (Hold Duty) with an oil-pressure-based base duty curve, and the fixed PID P factor with a distance-from-target P factor curve.
	offset 4240 bit 0 */
	bool vvtAdvancedModeEnabled : 1 {};
	/**
	offset 4240 bit 1 */
	bool unusedBit_1385_1 : 1 {};
	/**
	offset 4240 bit 2 */
	bool unusedBit_1385_2 : 1 {};
	/**
	offset 4240 bit 3 */
	bool unusedBit_1385_3 : 1 {};
	/**
	offset 4240 bit 4 */
	bool unusedBit_1385_4 : 1 {};
	/**
	offset 4240 bit 5 */
	bool unusedBit_1385_5 : 1 {};
	/**
	offset 4240 bit 6 */
	bool unusedBit_1385_6 : 1 {};
	/**
	offset 4240 bit 7 */
	bool unusedBit_1385_7 : 1 {};
	/**
	offset 4240 bit 8 */
	bool unusedBit_1385_8 : 1 {};
	/**
	offset 4240 bit 9 */
	bool unusedBit_1385_9 : 1 {};
	/**
	offset 4240 bit 10 */
	bool unusedBit_1385_10 : 1 {};
	/**
	offset 4240 bit 11 */
	bool unusedBit_1385_11 : 1 {};
	/**
	offset 4240 bit 12 */
	bool unusedBit_1385_12 : 1 {};
	/**
	offset 4240 bit 13 */
	bool unusedBit_1385_13 : 1 {};
	/**
	offset 4240 bit 14 */
	bool unusedBit_1385_14 : 1 {};
	/**
	offset 4240 bit 15 */
	bool unusedBit_1385_15 : 1 {};
	/**
	offset 4240 bit 16 */
	bool unusedBit_1385_16 : 1 {};
	/**
	offset 4240 bit 17 */
	bool unusedBit_1385_17 : 1 {};
	/**
	offset 4240 bit 18 */
	bool unusedBit_1385_18 : 1 {};
	/**
	offset 4240 bit 19 */
	bool unusedBit_1385_19 : 1 {};
	/**
	offset 4240 bit 20 */
	bool unusedBit_1385_20 : 1 {};
	/**
	offset 4240 bit 21 */
	bool unusedBit_1385_21 : 1 {};
	/**
	offset 4240 bit 22 */
	bool unusedBit_1385_22 : 1 {};
	/**
	offset 4240 bit 23 */
	bool unusedBit_1385_23 : 1 {};
	/**
	offset 4240 bit 24 */
	bool unusedBit_1385_24 : 1 {};
	/**
	offset 4240 bit 25 */
	bool unusedBit_1385_25 : 1 {};
	/**
	offset 4240 bit 26 */
	bool unusedBit_1385_26 : 1 {};
	/**
	offset 4240 bit 27 */
	bool unusedBit_1385_27 : 1 {};
	/**
	offset 4240 bit 28 */
	bool unusedBit_1385_28 : 1 {};
	/**
	offset 4240 bit 29 */
	bool unusedBit_1385_29 : 1 {};
	/**
	offset 4240 bit 30 */
	bool unusedBit_1385_30 : 1 {};
	/**
	offset 4240 bit 31 */
	bool unusedBit_1385_31 : 1 {};
	/**
	 * Intake VVT integral minimum. Applies in both basic and advanced modes.
	 * units: %
	 * offset 4244
	 */
	int16_t vvtIntake_iTermMin;
	/**
	 * Intake VVT integral maximum. Applies in both basic and advanced modes.
	 * units: %
	 * offset 4246
	 */
	int16_t vvtIntake_iTermMax;
	/**
	 * Exhaust VVT integral minimum. Applies in both basic and advanced modes.
	 * units: %
	 * offset 4248
	 */
	int16_t vvtExhaust_iTermMin;
	/**
	 * Exhaust VVT integral maximum. Applies in both basic and advanced modes.
	 * units: %
	 * offset 4250
	 */
	int16_t vvtExhaust_iTermMax;
	/**
	 * Overrun uses the TPS, RPM and vehicle-speed thresholds below. Decel requires the engine state machine Decelerating state, or RPM falling faster than the Decel RPM rate threshold when no vehicle-speed sensor is configured. Decel does not use the overrun TPS/RPM/speed/gear gates. Both accepts either path. Coolant, MAP, tuning and Lua guards apply in all modes. Active state-machine shifts suppress fuel cut.
	 * offset 4252
	 */
	dfco_fuel_cut_mode_e dfcoFuelCutMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 4253
	 */
	uint8_t alignmentFill_at_4253[3] = {};
	/**
	 * Require a valid DetectedGear greater than zero for the Overrun path. Neutral, unknown or invalid gear prevents overrun fuel cut. Configure gear detection before enabling. Does not restrict the Decel path.
	offset 4256 bit 0 */
	bool coastingFuelCutRequiresGear : 1 {};
	/**
	offset 4256 bit 1 */
	bool unusedBit_1423_1 : 1 {};
	/**
	offset 4256 bit 2 */
	bool unusedBit_1423_2 : 1 {};
	/**
	offset 4256 bit 3 */
	bool unusedBit_1423_3 : 1 {};
	/**
	offset 4256 bit 4 */
	bool unusedBit_1423_4 : 1 {};
	/**
	offset 4256 bit 5 */
	bool unusedBit_1423_5 : 1 {};
	/**
	offset 4256 bit 6 */
	bool unusedBit_1423_6 : 1 {};
	/**
	offset 4256 bit 7 */
	bool unusedBit_1423_7 : 1 {};
	/**
	offset 4256 bit 8 */
	bool unusedBit_1423_8 : 1 {};
	/**
	offset 4256 bit 9 */
	bool unusedBit_1423_9 : 1 {};
	/**
	offset 4256 bit 10 */
	bool unusedBit_1423_10 : 1 {};
	/**
	offset 4256 bit 11 */
	bool unusedBit_1423_11 : 1 {};
	/**
	offset 4256 bit 12 */
	bool unusedBit_1423_12 : 1 {};
	/**
	offset 4256 bit 13 */
	bool unusedBit_1423_13 : 1 {};
	/**
	offset 4256 bit 14 */
	bool unusedBit_1423_14 : 1 {};
	/**
	offset 4256 bit 15 */
	bool unusedBit_1423_15 : 1 {};
	/**
	offset 4256 bit 16 */
	bool unusedBit_1423_16 : 1 {};
	/**
	offset 4256 bit 17 */
	bool unusedBit_1423_17 : 1 {};
	/**
	offset 4256 bit 18 */
	bool unusedBit_1423_18 : 1 {};
	/**
	offset 4256 bit 19 */
	bool unusedBit_1423_19 : 1 {};
	/**
	offset 4256 bit 20 */
	bool unusedBit_1423_20 : 1 {};
	/**
	offset 4256 bit 21 */
	bool unusedBit_1423_21 : 1 {};
	/**
	offset 4256 bit 22 */
	bool unusedBit_1423_22 : 1 {};
	/**
	offset 4256 bit 23 */
	bool unusedBit_1423_23 : 1 {};
	/**
	offset 4256 bit 24 */
	bool unusedBit_1423_24 : 1 {};
	/**
	offset 4256 bit 25 */
	bool unusedBit_1423_25 : 1 {};
	/**
	offset 4256 bit 26 */
	bool unusedBit_1423_26 : 1 {};
	/**
	offset 4256 bit 27 */
	bool unusedBit_1423_27 : 1 {};
	/**
	offset 4256 bit 28 */
	bool unusedBit_1423_28 : 1 {};
	/**
	offset 4256 bit 29 */
	bool unusedBit_1423_29 : 1 {};
	/**
	offset 4256 bit 30 */
	bool unusedBit_1423_30 : 1 {};
	/**
	offset 4256 bit 31 */
	bool unusedBit_1423_31 : 1 {};
	/**
	 * Single relay preserves normal priming and engine-motion control. Dual stages a second relay. PWM regulates low fuel pressure. Burn changes to mode, pins or PWM frequency before use.
	 * offset 4260
	 */
	fuel_pump_mode_e fuelPumpMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 4261
	 */
	uint8_t alignmentFill_at_4261[1] = {};
	/**
	 * Secondary pump relay output, used in Dual relay mode.
	 * offset 4262
	 */
	output_pin_e fuelPump2Pin;
	/**
	 * Secondary pump output polarity.
	 * offset 4264
	 */
	pin_output_mode_e fuelPump2PinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 4265
	 */
	uint8_t alignmentFill_at_4265[1] = {};
	/**
	 * Secondary pump engages only when RPM, fueling load and TPS all exceed their thresholds.
	 * units: rpm
	 * offset 4266
	 */
	uint16_t secondaryFpActivationRpm;
	/**
	 * Fueling-load threshold for the secondary pump. Speed Density uses MAP in kPa, other fueling algorithms use their own load scale.
	 * units: load
	 * offset 4268
	 */
	uint16_t secondaryFpActivationLoad;
	/**
	 * TPS threshold for the secondary pump.
	 * units: %
	 * offset 4270
	 */
	uint8_t secondaryFpActivationTps;
	/**
	 * Secondary pump releases when any input falls below its activation threshold minus hysteresis.
	 * units: %
	 * offset 4271
	 */
	uint8_t secondaryFpTpsHysteresis;
	/**
	 * RPM release hysteresis for the secondary pump.
	 * units: rpm
	 * offset 4272
	 */
	uint16_t secondaryFpRpmHysteresis;
	/**
	 * Fueling-load release hysteresis for the secondary pump.
	 * units: load
	 * offset 4274
	 */
	uint16_t secondaryFpLoadHysteresis;
	/**
	 * PWM command frequency. Use a compatible pump controller or power driver and its specified frequency. Burn frequency changes.
	 * units: Hz
	 * offset 4276
	 */
	uint16_t fuelPumpPwmFrequency;
	/**
	 * Minimum duty while pressure control is active, including relief or an invalid control result. An inactive pump always receives zero duty.
	 * units: %
	 * offset 4278
	 */
	uint8_t fuelPumpMinDuty;
	/**
	 * Maximum running duty and key-on prime duty.
	 * units: %
	 * offset 4279
	 */
	uint8_t fuelPumpMaxDuty;
	/**
	 * Fuel-pressure PID correction added to the base-duty map. Output limits are signed duty corrections, not total pump duty.
	 * offset 4280
	 */
	pid_s fuelPumpControl;
	/**
	 * Minimum integral correction.
	 * units: %
	 * offset 4300
	 */
	int16_t fuelPump_iTermMin;
	/**
	 * Maximum integral correction.
	 * units: %
	 * offset 4302
	 */
	int16_t fuelPump_iTermMax;
	/**
	 * Hold minimum active duty during low-demand overpressure. Intended for returnless systems. Feedback resumes below the recovery threshold or when fuel demand increases.
	offset 4304 bit 0 */
	bool fuelPumpAggressiveRelief : 1 {};
	/**
	offset 4304 bit 1 */
	bool unusedBit_1472_1 : 1 {};
	/**
	offset 4304 bit 2 */
	bool unusedBit_1472_2 : 1 {};
	/**
	offset 4304 bit 3 */
	bool unusedBit_1472_3 : 1 {};
	/**
	offset 4304 bit 4 */
	bool unusedBit_1472_4 : 1 {};
	/**
	offset 4304 bit 5 */
	bool unusedBit_1472_5 : 1 {};
	/**
	offset 4304 bit 6 */
	bool unusedBit_1472_6 : 1 {};
	/**
	offset 4304 bit 7 */
	bool unusedBit_1472_7 : 1 {};
	/**
	offset 4304 bit 8 */
	bool unusedBit_1472_8 : 1 {};
	/**
	offset 4304 bit 9 */
	bool unusedBit_1472_9 : 1 {};
	/**
	offset 4304 bit 10 */
	bool unusedBit_1472_10 : 1 {};
	/**
	offset 4304 bit 11 */
	bool unusedBit_1472_11 : 1 {};
	/**
	offset 4304 bit 12 */
	bool unusedBit_1472_12 : 1 {};
	/**
	offset 4304 bit 13 */
	bool unusedBit_1472_13 : 1 {};
	/**
	offset 4304 bit 14 */
	bool unusedBit_1472_14 : 1 {};
	/**
	offset 4304 bit 15 */
	bool unusedBit_1472_15 : 1 {};
	/**
	offset 4304 bit 16 */
	bool unusedBit_1472_16 : 1 {};
	/**
	offset 4304 bit 17 */
	bool unusedBit_1472_17 : 1 {};
	/**
	offset 4304 bit 18 */
	bool unusedBit_1472_18 : 1 {};
	/**
	offset 4304 bit 19 */
	bool unusedBit_1472_19 : 1 {};
	/**
	offset 4304 bit 20 */
	bool unusedBit_1472_20 : 1 {};
	/**
	offset 4304 bit 21 */
	bool unusedBit_1472_21 : 1 {};
	/**
	offset 4304 bit 22 */
	bool unusedBit_1472_22 : 1 {};
	/**
	offset 4304 bit 23 */
	bool unusedBit_1472_23 : 1 {};
	/**
	offset 4304 bit 24 */
	bool unusedBit_1472_24 : 1 {};
	/**
	offset 4304 bit 25 */
	bool unusedBit_1472_25 : 1 {};
	/**
	offset 4304 bit 26 */
	bool unusedBit_1472_26 : 1 {};
	/**
	offset 4304 bit 27 */
	bool unusedBit_1472_27 : 1 {};
	/**
	offset 4304 bit 28 */
	bool unusedBit_1472_28 : 1 {};
	/**
	offset 4304 bit 29 */
	bool unusedBit_1472_29 : 1 {};
	/**
	offset 4304 bit 30 */
	bool unusedBit_1472_30 : 1 {};
	/**
	offset 4304 bit 31 */
	bool unusedBit_1472_31 : 1 {};
	/**
	 * Relief is eligible below this injected mass per cycle.
	 * units: mg
	 * offset 4308
	 */
	uint16_t fuelPumpReliefMaxInjectedMass;
	/**
	 * Engage relief above target pressure plus this value.
	 * units: kPa
	 * offset 4310
	 */
	uint16_t fuelPumpReliefEngageOverpressure;
	/**
	 * Release relief at or below target plus this value. Set below the engagement threshold.
	 * units: kPa
	 * offset 4312
	 */
	uint16_t fuelPumpReliefRecoverOverpressure;
	/**
	 * Maximum open-loop command before PID correction
	 * units: %
	 * offset 4314
	 */
	scaled_channel<uint8_t, 2, 1> gearBasedOpenLoopBoostLimiter[TCU_GEAR_COUNT] = {};
	/**
	 * Pressure added to the corrected boost target
	 * units: kPa
	 * offset 4324
	 */
	scaled_channel<int8_t, 1, 5> gearBasedClosedLoopBoostAdder[TCU_GEAR_COUNT] = {};
	/**
	 * Maximum absolute boost target
	 * units: kPa
	 * offset 4334
	 */
	scaled_channel<uint8_t, 1, 5> gearBasedClosedLoopBoostLimiter[TCU_GEAR_COUNT] = {};
};
static_assert(sizeof(engine_configuration_s) == 4344);

// start of ign_cyl_trim_s
struct ign_cyl_trim_s {
	/**
	 * offset 0
	 */
	scaled_channel<int8_t, 5, 1> table[IGN_TRIM_SIZE][IGN_TRIM_SIZE] = {};
};
static_assert(sizeof(ign_cyl_trim_s) == 16);

// start of fuel_cyl_trim_s
struct fuel_cyl_trim_s {
	/**
	 * offset 0
	 */
	scaled_channel<int8_t, 5, 1> table[FUEL_TRIM_SIZE][FUEL_TRIM_SIZE] = {};
};
static_assert(sizeof(fuel_cyl_trim_s) == 16);

// start of blend_table_s
struct blend_table_s {
	/**
	 * offset 0
	 */
	scaled_channel<int16_t, 1, 1> table[BLEND_TABLE_COUNT][BLEND_TABLE_COUNT] = {};
	/**
	 * units: Load
	 * offset 128
	 */
	uint16_t loadBins[BLEND_TABLE_COUNT] = {};
	/**
	 * units: RPM
	 * offset 144
	 */
	uint16_t rpmBins[BLEND_TABLE_COUNT] = {};
	/**
	 * offset 160
	 */
	gppwm_channel_e blendParameter;
	/**
	 * offset 161
	 */
	gppwm_channel_e yAxisOverride;
	/**
	 * offset 162
	 */
	scaled_channel<int16_t, 10, 1> blendBins[BLEND_FACTOR_SIZE] = {};
	/**
	 * units: %
	 * offset 178
	 */
	scaled_channel<uint8_t, 2, 1> blendValues[BLEND_FACTOR_SIZE] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 186
	 */
	uint8_t alignmentFill_at_186[2] = {};
};
static_assert(sizeof(blend_table_s) == 188);

// start of blend_table_s_BLEND_PRECISION
struct blend_table_s_BLEND_PRECISION {
	/**
	 * offset 0
	 */
	scaled_channel<int16_t, 10, 1> table[BLEND_TABLE_COUNT][BLEND_TABLE_COUNT] = {};
	/**
	 * units: Load
	 * offset 128
	 */
	uint16_t loadBins[BLEND_TABLE_COUNT] = {};
	/**
	 * units: RPM
	 * offset 144
	 */
	uint16_t rpmBins[BLEND_TABLE_COUNT] = {};
	/**
	 * offset 160
	 */
	gppwm_channel_e blendParameter;
	/**
	 * offset 161
	 */
	gppwm_channel_e yAxisOverride;
	/**
	 * offset 162
	 */
	scaled_channel<int16_t, 10, 1> blendBins[BLEND_FACTOR_SIZE] = {};
	/**
	 * units: %
	 * offset 178
	 */
	scaled_channel<uint8_t, 2, 1> blendValues[BLEND_FACTOR_SIZE] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 186
	 */
	uint8_t alignmentFill_at_186[2] = {};
};
static_assert(sizeof(blend_table_s_BLEND_PRECISION) == 188);

// start of blend_table_s_TARGET_AFR_BLEND_PRECISION
struct blend_table_s_TARGET_AFR_BLEND_PRECISION {
	/**
	 * offset 0
	 */
	scaled_channel<int16_t, 100, 1> table[BLEND_TABLE_COUNT][BLEND_TABLE_COUNT] = {};
	/**
	 * units: Load
	 * offset 128
	 */
	uint16_t loadBins[BLEND_TABLE_COUNT] = {};
	/**
	 * units: RPM
	 * offset 144
	 */
	uint16_t rpmBins[BLEND_TABLE_COUNT] = {};
	/**
	 * offset 160
	 */
	gppwm_channel_e blendParameter;
	/**
	 * offset 161
	 */
	gppwm_channel_e yAxisOverride;
	/**
	 * offset 162
	 */
	scaled_channel<int16_t, 10, 1> blendBins[BLEND_FACTOR_SIZE] = {};
	/**
	 * units: %
	 * offset 178
	 */
	scaled_channel<uint8_t, 2, 1> blendValues[BLEND_FACTOR_SIZE] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 186
	 */
	uint8_t alignmentFill_at_186[2] = {};
};
static_assert(sizeof(blend_table_s_TARGET_AFR_BLEND_PRECISION) == 188);

// start of KnockGain
struct KnockGain {
	/**
	 * units: dB
	 * offset 0
	 */
	int8_t table[6][6] = {};
};
static_assert(sizeof(KnockGain) == 36);

// start of persistent_config_s
struct persistent_config_s {
	/**
	 * offset 0
	 */
	engine_configuration_s engineConfiguration;
	/**
	 * offset 4344
	 */
	float tmfTable[TMF_RATIO_SIZE][TMF_SIZE] = {};
	/**
	 * offset 4360
	 */
	float tmfRatioBins[TMF_RATIO_SIZE] = {};
	/**
	 * offset 4368
	 */
	float tmfOpeningBins[TMF_SIZE] = {};
	/**
	 * units: mult
	 * offset 4376
	 */
	float postCrankingFactor[CRANKING_ENRICH_CLT_COUNT][CRANKING_ENRICH_COUNT] = {};
	/**
	 * units: count
	 * offset 4520
	 */
	uint16_t postCrankingDurationBins[CRANKING_ENRICH_COUNT] = {};
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 4532
	 */
	int16_t postCrankingCLTBins[CRANKING_ENRICH_CLT_COUNT] = {};
	/**
	 * target TPS value, 0 to 100%
	 * TODO: use int8 data date once we template interpolation method
	 * units: target TPS position
	 * offset 4544
	 */
	float etbBiasBins[ETB_BIAS_CURVE_LENGTH] = {};
	/**
	 * PWM bias, open loop component of PID closed loop control
	 * units: ETB duty cycle bias
	 * offset 4576
	 */
	float etbBiasValues[ETB_BIAS_CURVE_LENGTH] = {};
	/**
	 * target @#WG_NAME#@ value, 0 to 100%
	 * units: target DC position
	 * offset 4608
	 */
	int8_t dcWastegateBiasBins[ETB_BIAS_CURVE_LENGTH] = {};
	/**
	 * PWM bias, open loop component of PID closed loop control
	 * units: DC wastegate duty cycle bias
	 * offset 4616
	 */
	scaled_channel<int16_t, 100, 1> dcWastegateBiasValues[ETB_BIAS_CURVE_LENGTH] = {};
	/**
	 * units: %
	 * offset 4632
	 */
	scaled_channel<uint8_t, 20, 1> iacPidMultTable[IAC_PID_MULT_SIZE][IAC_PID_MULT_SIZE] = {};
	/**
	 * units: Load
	 * offset 4696
	 */
	uint8_t iacPidMultLoadBins[IAC_PID_MULT_SIZE] = {};
	/**
	 * units: RPM
	 * offset 4704
	 */
	scaled_channel<uint8_t, 1, 10> iacPidMultRpmBins[IAC_PID_MULT_RPM_SIZE] = {};
	/**
	 * On Single Coil or Wasted Spark setups you have to lower dwell at high RPM
	 * units: RPM
	 * offset 4712
	 */
	uint16_t sparkDwellRpmBins[DWELL_CURVE_SIZE] = {};
	/**
	 * units: ms
	 * offset 4728
	 */
	scaled_channel<uint16_t, 100, 1> sparkDwellValues[DWELL_CURVE_SIZE] = {};
	/**
	 * CLT-based target RPM for automatic idle controller
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 4744
	 */
	scaled_channel<int16_t, 1, 1> cltIdleRpmBins[CLT_CURVE_SIZE] = {};
	/**
	 * See idleRpmPid
	 * units: RPM
	 * offset 4776
	 */
	scaled_channel<uint8_t, 1, 20> cltIdleRpm[CLT_CURVE_SIZE] = {};
	/**
	 * units: deg
	 * offset 4792
	 */
	scaled_channel<int16_t, 10, 1> ignitionCltCorrTable[CLT_TIMING_LOAD_AXIS_SIZE][CLT_TIMING_TEMP_AXIS_SIZE] = {};
	/**
	 * CLT-based timing correction
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 4842
	 */
	scaled_channel<int16_t, 1, 1> ignitionCltCorrTempBins[CLT_TIMING_TEMP_AXIS_SIZE] = {};
	/**
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 4852
	 */
	scaled_channel<uint8_t, 1, 5> ignitionCltCorrLoadBins[CLT_TIMING_LOAD_AXIS_SIZE] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 4857
	 */
	uint8_t alignmentFill_at_4857[3] = {};
	/**
	 * units: x
	 * offset 4860
	 */
	float scriptCurve1Bins[SCRIPT_CURVE_16] = {};
	/**
	 * units: y
	 * offset 4924
	 */
	float scriptCurve1[SCRIPT_CURVE_16] = {};
	/**
	 * units: x
	 * offset 4988
	 */
	float scriptCurve2Bins[SCRIPT_CURVE_16] = {};
	/**
	 * units: y
	 * offset 5052
	 */
	float scriptCurve2[SCRIPT_CURVE_16] = {};
	/**
	 * units: x
	 * offset 5116
	 */
	float scriptCurve3Bins[SCRIPT_CURVE_8] = {};
	/**
	 * units: y
	 * offset 5148
	 */
	float scriptCurve3[SCRIPT_CURVE_8] = {};
	/**
	 * units: x
	 * offset 5180
	 */
	float scriptCurve4Bins[SCRIPT_CURVE_8] = {};
	/**
	 * units: y
	 * offset 5212
	 */
	float scriptCurve4[SCRIPT_CURVE_8] = {};
	/**
	 * units: x
	 * offset 5244
	 */
	float scriptCurve5Bins[SCRIPT_CURVE_8] = {};
	/**
	 * units: y
	 * offset 5276
	 */
	float scriptCurve5[SCRIPT_CURVE_8] = {};
	/**
	 * units: x
	 * offset 5308
	 */
	float scriptCurve6Bins[SCRIPT_CURVE_8] = {};
	/**
	 * units: y
	 * offset 5340
	 */
	float scriptCurve6[SCRIPT_CURVE_8] = {};
	/**
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 5372
	 */
	float baroCorrPressureBins[BARO_CORR_SIZE] = {};
	/**
	 * units: RPM
	 * offset 5388
	 */
	float baroCorrRpmBins[BARO_CORR_SIZE] = {};
	/**
	 * units: ratio
	 * offset 5404
	 */
	float baroCorrTable[BARO_CORR_SIZE][BARO_CORR_SIZE] = {};
	/**
	 * Cranking fuel correction coefficient based on TPS
	 * units: Ratio
	 * offset 5468
	 */
	float crankingTpsCoef[CRANKING_CURVE_SIZE] = {};
	/**
	 * units: %
	 * offset 5500
	 */
	float crankingTpsBins[CRANKING_CURVE_SIZE] = {};
	/**
	 * Optional timing advance table for Cranking (see useSeparateAdvanceForCranking)
	 * units: RPM
	 * offset 5532
	 */
	uint16_t crankingAdvanceBins[CRANKING_ADVANCE_CURVE_SIZE] = {};
	/**
	 * Optional timing advance table for Cranking (see useSeparateAdvanceForCranking)
	 * units: deg
	 * offset 5540
	 */
	scaled_channel<int16_t, 100, 1> crankingAdvance[CRANKING_ADVANCE_CURVE_SIZE] = {};
	/**
	 * RPM-based idle position for coasting
	 * units: RPM
	 * offset 5548
	 */
	scaled_channel<uint8_t, 1, 100> iacCoastingRpmBins[CLT_CURVE_SIZE] = {};
	/**
	 * RPM-based idle position for coasting
	 * units: %
	 * offset 5564
	 */
	scaled_channel<uint8_t, 2, 1> iacCoasting[CLT_CURVE_SIZE] = {};
	/**
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 5580
	 */
	uint16_t acIdlePressureBins[AC_IDLE_PRESSURE_CURVE_SIZE] = {};
	/**
	 * Idle air added while the A/C is on. Without a working A/C pressure sensor the first value is used.
	 * units: %
	 * offset 5596
	 */
	scaled_channel<uint8_t, 2, 1> acIdlePressureAdder[AC_IDLE_PRESSURE_CURVE_SIZE] = {};
	/**
	 * offset 5604
	 */
	scaled_channel<uint8_t, 2, 1> boostTableOpenLoop[BOOST_LOAD_COUNT][BOOST_RPM_COUNT] = {};
	/**
	 * units: RPM
	 * offset 5668
	 */
	scaled_channel<uint8_t, 1, 100> boostRpmBins[BOOST_RPM_COUNT] = {};
	/**
	 * offset 5676
	 */
	uint16_t boostOpenLoopLoadBins[BOOST_LOAD_COUNT] = {};
	/**
	 * offset 5692
	 */
	scaled_channel<uint8_t, 1, 2> boostTableClosedLoop[BOOST_LOAD_COUNT][BOOST_RPM_COUNT] = {};
	/**
	 * offset 5756
	 */
	uint16_t boostClosedLoopLoadBins[BOOST_LOAD_COUNT] = {};
	/**
	 * units: %
	 * offset 5772
	 */
	uint8_t pedalToTpsTable[PEDAL_TO_TPS_SIZE][PEDAL_TO_TPS_RPM_SIZE] = {};
	/**
	 * units: %
	 * offset 5836
	 */
	uint8_t pedalToTpsPedalBins[PEDAL_TO_TPS_SIZE] = {};
	/**
	 * units: RPM
	 * offset 5844
	 */
	scaled_channel<uint8_t, 1, 100> pedalToTpsRpmBins[PEDAL_TO_TPS_RPM_SIZE] = {};
	/**
	 * CLT-based cranking position %. The values in this curve represent a percentage of the ETB Maximum angle. e.g. If "ETB Idle Maximum Angle" is 10, a value of 70 means 7% ETB Position.
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 5852
	 */
	float cltCrankingCorrBins[CLT_CRANKING_CURVE_SIZE] = {};
	/**
	 * CLT-based cranking position %. The values in this curve represent a percentage of the ETB Maximum angle. e.g. If "ETB Idle Maximum Angle" is 10, a value of 70 means 7% ETB Position.
	 * units: percent
	 * offset 5884
	 */
	float cltCrankingCorr[CLT_CRANKING_CURVE_SIZE] = {};
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 5916
	 */
	float afterCrankingIACtaperDurationBins[CLT_CRANKING_TAPER_CURVE_SIZE] = {};
	/**
	 * This is the duration in cycles that the IAC will take to reach its normal idle position, it can be used to hold the idle higher for a few seconds after cranking to improve startup.
	 * Should be 100 once tune is better
	 * units: cycles
	 * offset 5940
	 */
	uint16_t afterCrankingIACtaperDuration[CLT_CRANKING_TAPER_CURVE_SIZE] = {};
	/**
	 * How many cycles to hold the cranking idle position before the taper to the normal idle position begins, by the same coolant temperatures as the taper duration. The taper duration is added after the hold. 0 = start the taper immediately.
	 * units: cycles
	 * offset 5952
	 */
	uint16_t afterCrankingIACtaperHoldDuration[CLT_CRANKING_TAPER_CURVE_SIZE] = {};
	/**
	 * Optional timing advance table for Idle (see useSeparateAdvanceForIdle)
	 * units: RPM
	 * offset 5964
	 */
	scaled_channel<uint8_t, 1, 50> idleAdvanceBins[IDLE_ADVANCE_CURVE_SIZE] = {};
	/**
	 * Optional timing advance table for Idle (see useSeparateAdvanceForIdle)
	 * units: deg
	 * offset 5972
	 */
	float idleAdvance[IDLE_ADVANCE_CURVE_SIZE] = {};
	/**
	 * units: RPM
	 * offset 6004
	 */
	scaled_channel<uint8_t, 1, 10> idleVeRpmBins[IDLE_VE_SIZE_RPM] = {};
	/**
	 * units: load
	 * offset 6008
	 */
	uint8_t idleVeLoadBins[IDLE_VE_SIZE] = {};
	/**
	 * units: %
	 * offset 6012
	 */
	scaled_channel<uint16_t, 10, 1> idleVeTable[IDLE_VE_SIZE][IDLE_VE_SIZE_RPM] = {};
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 6044
	 */
	float cltFuelCorrBins[CLT_FUEL_CURVE_SIZE] = {};
	/**
	 * units: ratio
	 * offset 6108
	 */
	float cltFuelCorr[CLT_FUEL_CURVE_SIZE] = {};
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 6172
	 */
	float iatFuelCorrBins[IAT_CURVE_SIZE] = {};
	/**
	 * units: ratio
	 * offset 6236
	 */
	float iatFuelCorr[IAT_CURVE_SIZE] = {};
	/**
	 * units: ratio
	 * offset 6300
	 */
	float crankingFuelCoef[CRANKING_CURVE_SIZE] = {};
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 6332
	 */
	float crankingFuelBins[CRANKING_CURVE_SIZE] = {};
	/**
	 * units: counter
	 * offset 6364
	 */
	float crankingCycleBins[CRANKING_CURVE_SIZE] = {};
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 6396
	 */
	int16_t crankingCycleFuelCltBins[CRANKING_CYCLE_CLT_SIZE] = {};
	/**
	 * Base mass of the per-cylinder fuel injected during cranking. This is then modified by the multipliers for IAT, TPS ect, to give the final cranking pulse width.
	 * A reasonable starting point is 60mg per liter per cylinder.
	 * ex: 2 liter 4 cyl = 500cc/cyl, so 30mg cranking fuel.
	 * units: mg
	 * offset 6404
	 */
	float crankingCycleBaseFuel[CRANKING_CYCLE_CLT_SIZE][CRANKING_CURVE_SIZE] = {};
	/**
	 * CLT-based idle position for simple manual idle controller
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 6532
	 */
	float cltIdleCorrBins[CLT_IDLE_TABLE_CLT_SIZE] = {};
	/**
	 * CLT-based idle position for simple manual idle controller
	 * units: %
	 * offset 6556
	 */
	float cltIdleCorrTable[CLT_IDLE_TABLE_RPM_SIZE][CLT_IDLE_TABLE_CLT_SIZE] = {};
	/**
	 * units: Target RPM
	 * offset 6652
	 */
	scaled_channel<uint8_t, 1, 100> rpmIdleCorrBins[CLT_IDLE_TABLE_RPM_SIZE] = {};
	/**
	 * Long Term Idle Trim (LTIT) multiplicativo para idle open loop
	 * units: %
	 * offset 6656
	 */
	scaled_channel<uint16_t, 10, 1> ltitTable[CLT_IDLE_TABLE_CLT_SIZE] = {};
	/**
	 * Also known as MAF transfer function.
	 * kg/hour value.
	 * By the way 2.081989116 kg/h = 1 ft3/m
	 * units: kg/hour
	 * offset 6668
	 */
	float mafDecoding[MAF_DECODING_COUNT] = {};
	/**
	 * units: V
	 * offset 6796
	 */
	float mafDecodingBins[MAF_DECODING_COUNT] = {};
	/**
	 * units: deg
	 * offset 6924
	 */
	scaled_channel<int16_t, 10, 1> ignitionIatCorrTable[IAT_IGN_CORR_LOAD_COUNT][IAT_IGN_CORR_TEMP_COUNT] = {};
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 7052
	 */
	int8_t ignitionIatCorrTempBins[IAT_IGN_CORR_TEMP_COUNT] = {};
	/**
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 7060
	 */
	scaled_channel<uint8_t, 1, 5> ignitionIatCorrLoadBins[IAT_IGN_CORR_LOAD_COUNT] = {};
	/**
	 * Crank degrees relative to each cylinder's compression TDC: 0 = TDC, negative = before, positive = after.
	 * Injection timing control mode selects End, Start, or Center of the nominal pulse.
	 * On a four-stroke engine angles wrap every 720 degrees: -400 = +320, -250 = +470, +400 = -320. Valve timing depends on the camshaft and VVT.
	 * units: deg
	 * offset 7068
	 */
	int16_t injectionPhase[INJ_PHASE_LOAD_COUNT][INJ_PHASE_RPM_COUNT] = {};
	/**
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 7580
	 */
	uint16_t injPhaseLoadBins[INJ_PHASE_LOAD_COUNT] = {};
	/**
	 * units: RPM
	 * offset 7612
	 */
	uint16_t injPhaseRpmBins[INJ_PHASE_RPM_COUNT] = {};
	/**
	 * units: onoff
	 * offset 7644
	 */
	uint8_t tcuSolenoidTable[TCU_SOLENOID_COUNT][TCU_GEAR_COUNT] = {};
	/**
	 * This table represents MAP at a given TPS vs RPM, which we use if our MAP sensor has failed, or if we are using MAP Prediciton. 
	 *  This table should be a direct representation of MAP, you can tune it manually by disconnecting MAP sensor, and filling out the table with values that match an external gauge that shows MAP.
	 * Additionally, you can also use MLV to get the map values and/or generate the table for you
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 7704
	 */
	scaled_channel<uint16_t, 100, 1> mapEstimateTable[MAP_EST_LOAD_COUNT][MAP_EST_RPM_COUNT] = {};
	/**
	 * units: % TPS
	 * offset 8216
	 */
	scaled_channel<uint16_t, 100, 1> mapEstimateTpsBins[MAP_EST_LOAD_COUNT] = {};
	/**
	 * units: RPM
	 * offset 8248
	 */
	uint16_t mapEstimateRpmBins[MAP_EST_RPM_COUNT] = {};
	/**
	 * units: value
	 * offset 8280
	 */
	int8_t vvtTable1[VVT_TABLE_SIZE][VVT_TABLE_RPM_SIZE] = {};
	/**
	 * units: L
	 * offset 8344
	 */
	uint16_t vvtTable1LoadBins[VVT_TABLE_SIZE] = {};
	/**
	 * units: RPM
	 * offset 8360
	 */
	uint16_t vvtTable1RpmBins[VVT_TABLE_RPM_SIZE] = {};
	/**
	 * units: value
	 * offset 8376
	 */
	int8_t vvtTable2[VVT_TABLE_SIZE][VVT_TABLE_RPM_SIZE] = {};
	/**
	 * units: L
	 * offset 8440
	 */
	uint16_t vvtTable2LoadBins[VVT_TABLE_SIZE] = {};
	/**
	 * units: RPM
	 * offset 8456
	 */
	uint16_t vvtTable2RpmBins[VVT_TABLE_RPM_SIZE] = {};
	/**
	 * units: deg
	 * offset 8472
	 */
	scaled_channel<int16_t, 10, 1> ignitionTable[IGN_LOAD_COUNT][IGN_RPM_COUNT] = {};
	/**
	 * units: {bitStringValue(ignLoadUnitLabels, ignLoadUnitIdx)}
	 * offset 8984
	 */
	uint16_t ignitionLoadBins[IGN_LOAD_COUNT] = {};
	/**
	 * units: RPM
	 * offset 9016
	 */
	uint16_t ignitionRpmBins[IGN_RPM_COUNT] = {};
	/**
	 * units: %
	 * offset 9048
	 */
	scaled_channel<uint16_t, 10, 1> veTable[VE_LOAD_COUNT][VE_RPM_COUNT] = {};
	/**
	 * units: {bitStringValue(veLoadUnitLabels, veLoadUnitIdx)}
	 * offset 9560
	 */
	uint16_t veLoadBins[VE_LOAD_COUNT] = {};
	/**
	 * units: RPM
	 * offset 9592
	 */
	uint16_t veRpmBins[VE_RPM_COUNT] = {};
	/**
	 * units: {useLambdaOnInterface ? "lambda" : "afr"}
	 * offset 9624
	 */
	scaled_channel<uint8_t, 147, 1> lambdaTable[FUEL_LOAD_COUNT][FUEL_RPM_COUNT] = {};
	/**
	 * units: {bitStringValue(afrLoadUnitLabels, afrLoadUnitIdx)}
	 * offset 9880
	 */
	uint16_t lambdaLoadBins[FUEL_LOAD_COUNT] = {};
	/**
	 * units: RPM
	 * offset 9912
	 */
	uint16_t lambdaRpmBins[FUEL_RPM_COUNT] = {};
	/**
	 * X: previous TPS. Y: new TPS. MS Adder values are milliseconds. Percent Adder values are fractions: 0.20 adds 20% in sequential injection with neutral corrections. Injection-mode scaling also applies. MAP Prediction and Lua ignore this table. Changing modes reinterprets existing values.
	 * units: ms/frac
	 * offset 9944
	 */
	float tpsTpsAccelTable[TPS_TPS_ACCEL_TABLE][TPS_TPS_ACCEL_TABLE] = {};
	/**
	 * units: %
	 * offset 10200
	 */
	float tpsTpsAccelFromRpmBins[TPS_TPS_ACCEL_TABLE] = {};
	/**
	 * units: %
	 * offset 10232
	 */
	float tpsTpsAccelToRpmBins[TPS_TPS_ACCEL_TABLE] = {};
	/**
	 * units: value
	 * offset 10264
	 */
	float scriptTable1[SCRIPT_TABLE_8][SCRIPT_TABLE_8] = {};
	/**
	 * units: L
	 * offset 10520
	 */
	int16_t scriptTable1LoadBins[SCRIPT_TABLE_8] = {};
	/**
	 * units: RPM
	 * offset 10536
	 */
	int16_t scriptTable1RpmBins[SCRIPT_TABLE_8] = {};
	/**
	 * units: value
	 * offset 10552
	 */
	float scriptTable2[TABLE_2_LOAD_SIZE][TABLE_2_RPM_SIZE] = {};
	/**
	 * units: L
	 * offset 10808
	 */
	int16_t scriptTable2LoadBins[TABLE_2_LOAD_SIZE] = {};
	/**
	 * units: RPM
	 * offset 10824
	 */
	int16_t scriptTable2RpmBins[TABLE_2_RPM_SIZE] = {};
	/**
	 * units: value
	 * offset 10840
	 */
	uint8_t scriptTable3[TABLE_3_LOAD_SIZE][TABLE_3_RPM_SIZE] = {};
	/**
	 * units: L
	 * offset 10904
	 */
	int16_t scriptTable3LoadBins[TABLE_3_LOAD_SIZE] = {};
	/**
	 * units: RPM
	 * offset 10920
	 */
	int16_t scriptTable3RpmBins[TABLE_3_RPM_SIZE] = {};
	/**
	 * units: value
	 * offset 10936
	 */
	uint8_t scriptTable4[TABLE_4_LOAD_SIZE][TABLE_4_RPM_SIZE] = {};
	/**
	 * units: L
	 * offset 11016
	 */
	int16_t scriptTable4LoadBins[TABLE_4_LOAD_SIZE] = {};
	/**
	 * units: RPM
	 * offset 11032
	 */
	int16_t scriptTable4RpmBins[TABLE_4_RPM_SIZE] = {};
	/**
	 * units: {bitStringValue(ignLoadUnitLabels, ignLoadUnitIdx)}
	 * offset 11052
	 */
	uint16_t ignTrimLoadBins[IGN_TRIM_SIZE] = {};
	/**
	 * units: rpm
	 * offset 11060
	 */
	uint16_t ignTrimRpmBins[IGN_TRIM_SIZE] = {};
	/**
	 * offset 11068
	 */
	ign_cyl_trim_s ignTrims[MAX_CYLINDER_COUNT] = {};
	/**
	 * units: {bitStringValue(veLoadUnitLabels, veLoadUnitIdx)}
	 * offset 11260
	 */
	uint16_t fuelTrimLoadBins[FUEL_TRIM_SIZE] = {};
	/**
	 * units: rpm
	 * offset 11268
	 */
	uint16_t fuelTrimRpmBins[FUEL_TRIM_SIZE] = {};
	/**
	 * offset 11276
	 */
	fuel_cyl_trim_s fuelTrims[MAX_CYLINDER_COUNT] = {};
	/**
	 * units: ratio
	 * offset 11468
	 */
	scaled_channel<uint16_t, 100, 1> unusedCrankingFuelCoefE100[CRANKING_CURVE_SIZE] = {};
	/**
	 * Ethanol % axis (Y) for crankingFuelFlexTable.
	 * units: %
	 * offset 11484
	 */
	uint8_t crankingFuelFlexBins[CRANKING_FLEX_SIZE] = {};
	/**
	 * Cranking coolant multiplier as a function of coolant (X axis, shared crankingFuelBins) and ethanol % (Y axis, crankingFuelFlexBins). Used instead of crankingFuelCoef when flexCranking is enabled and a flex sensor is present.
	 * units: mult
	 * offset 11488
	 */
	scaled_channel<uint8_t, 50, 1> crankingFuelFlexTable[CRANKING_FLEX_SIZE][CRANKING_CURVE_SIZE] = {};
	/**
	 * units: Airmass
	 * offset 11520
	 */
	scaled_channel<uint8_t, 1, 5> tcu_pcAirmassBins[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11528
	 */
	uint8_t tcu_pcValsR[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11536
	 */
	uint8_t tcu_pcValsN[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11544
	 */
	uint8_t tcu_pcVals1[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11552
	 */
	uint8_t tcu_pcVals2[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11560
	 */
	uint8_t tcu_pcVals3[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11568
	 */
	uint8_t tcu_pcVals4[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11576
	 */
	uint8_t tcu_pcVals12[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11584
	 */
	uint8_t tcu_pcVals23[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11592
	 */
	uint8_t tcu_pcVals34[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11600
	 */
	uint8_t tcu_pcVals21[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11608
	 */
	uint8_t tcu_pcVals32[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11616
	 */
	uint8_t tcu_pcVals43[TCU_TABLE_WIDTH] = {};
	/**
	 * units: TPS
	 * offset 11624
	 */
	uint8_t tcu_tccTpsBins[8] = {};
	/**
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 11632
	 */
	uint8_t tcu_tccLockSpeed[8] = {};
	/**
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 11640
	 */
	uint8_t tcu_tccUnlockSpeed[8] = {};
	/**
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 11648
	 */
	uint8_t tcu_32SpeedBins[8] = {};
	/**
	 * units: %
	 * offset 11656
	 */
	uint8_t tcu_32Vals[8] = {};
	/**
	 * units: %
	 * offset 11664
	 */
	scaled_channel<int8_t, 10, 1> throttle2TrimTable[ETB2_TRIM_SIZE][ETB2_TRIM_RPM_SIZE] = {};
	/**
	 * units: %
	 * offset 11700
	 */
	uint8_t throttle2TrimTpsBins[ETB2_TRIM_SIZE] = {};
	/**
	 * units: RPM
	 * offset 11706
	 */
	scaled_channel<uint8_t, 1, 100> throttle2TrimRpmBins[ETB2_TRIM_RPM_SIZE] = {};
	/**
	 * units: deg
	 * offset 11712
	 */
	scaled_channel<uint8_t, 4, 1> maxKnockRetardTable[KNOCK_TABLE_SIZE][KNOCK_TABLE_RPM_SIZE] = {};
	/**
	 * units: %
	 * offset 11748
	 */
	uint8_t maxKnockRetardLoadBins[KNOCK_TABLE_SIZE] = {};
	/**
	 * units: RPM
	 * offset 11754
	 */
	scaled_channel<uint8_t, 1, 100> maxKnockRetardRpmBins[KNOCK_TABLE_RPM_SIZE] = {};
	/**
	 * units: deg
	 * offset 11760
	 */
	scaled_channel<int16_t, 10, 1> ALSTimingRetardTable[ALS_SIZE][ALS_RPM_SIZE] = {};
	/**
	 * units: TPS
	 * offset 11792
	 */
	uint16_t alsIgnRetardLoadBins[ALS_SIZE] = {};
	/**
	 * units: RPM
	 * offset 11800
	 */
	uint16_t alsIgnRetardrpmBins[ALS_RPM_SIZE] = {};
	/**
	 * units: percent
	 * offset 11808
	 */
	scaled_channel<int16_t, 10, 1> ALSFuelAdjustment[ALS_SIZE][ALS_RPM_SIZE] = {};
	/**
	 * units: TPS
	 * offset 11840
	 */
	uint16_t alsFuelAdjustmentLoadBins[ALS_SIZE] = {};
	/**
	 * units: RPM
	 * offset 11848
	 */
	uint16_t alsFuelAdjustmentrpmBins[ALS_RPM_SIZE] = {};
	/**
	 * units: ratio
	 * offset 11856
	 */
	scaled_channel<int16_t, 1, 10> ALSIgnSkipTable[ALS_SIZE][ALS_RPM_SIZE] = {};
	/**
	 * units: TPS
	 * offset 11888
	 */
	uint16_t alsIgnSkipLoadBins[ALS_SIZE] = {};
	/**
	 * units: RPM
	 * offset 11896
	 */
	uint16_t alsIgnSkiprpmBins[ALS_RPM_SIZE] = {};
	/**
	 * offset 11904
	 */
	blend_table_s_BLEND_PRECISION ignBlends[IGN_BLEND_COUNT] = {};
	/**
	 * offset 12656
	 */
	blend_table_s_BLEND_PRECISION veBlends[VE_BLEND_COUNT] = {};
	/**
	 * units: %
	 * offset 13408
	 */
	scaled_channel<uint16_t, 10, 1> throttleEstimateEffectiveAreaBins[THR_EST_SIZE] = {};
	/**
	 * In units of g/s normalized to choked flow conditions
	 * units: g/s
	 * offset 13432
	 */
	scaled_channel<uint16_t, 10, 1> throttleEstimateEffectiveAreaValues[THR_EST_SIZE] = {};
	/**
	 * offset 13456
	 */
	blend_table_s_BLEND_PRECISION boostOpenLoopBlends[BOOST_BLEND_COUNT] = {};
	/**
	 * offset 13832
	 */
	blend_table_s_BLEND_PRECISION boostClosedLoopBlends[BOOST_BLEND_COUNT] = {};
	/**
	 * units: level
	 * offset 14208
	 */
	float tcu_rangeP[RANGE_INPUT_COUNT] = {};
	/**
	 * units: level
	 * offset 14232
	 */
	float tcu_rangeR[RANGE_INPUT_COUNT] = {};
	/**
	 * units: level
	 * offset 14256
	 */
	float tcu_rangeN[RANGE_INPUT_COUNT] = {};
	/**
	 * units: level
	 * offset 14280
	 */
	float tcu_rangeD[RANGE_INPUT_COUNT] = {};
	/**
	 * units: level
	 * offset 14304
	 */
	float tcu_rangeM[RANGE_INPUT_COUNT] = {};
	/**
	 * units: level
	 * offset 14328
	 */
	float tcu_rangeM3[RANGE_INPUT_COUNT] = {};
	/**
	 * units: level
	 * offset 14352
	 */
	float tcu_rangeM2[RANGE_INPUT_COUNT] = {};
	/**
	 * units: level
	 * offset 14376
	 */
	float tcu_rangeM1[RANGE_INPUT_COUNT] = {};
	/**
	 * units: level
	 * offset 14400
	 */
	float tcu_rangePlus[RANGE_INPUT_COUNT] = {};
	/**
	 * units: level
	 * offset 14424
	 */
	float tcu_rangeMinus[RANGE_INPUT_COUNT] = {};
	/**
	 * units: level
	 * offset 14448
	 */
	float tcu_rangeLow[RANGE_INPUT_COUNT] = {};
	/**
	 * units: lambda
	 * offset 14472
	 */
	scaled_channel<uint8_t, 100, 1> lambdaMaxDeviationTable[LAM_SIZE][LAM_RPM_SIZE] = {};
	/**
	 * units: {bitStringValue(afrLoadUnitLabels, afrLoadUnitIdx)}
	 * offset 14488
	 */
	uint16_t lambdaMaxDeviationLoadBins[LAM_SIZE] = {};
	/**
	 * units: RPM
	 * offset 14496
	 */
	uint16_t lambdaMaxDeviationRpmBins[LAM_RPM_SIZE] = {};
	/**
	 * units: %
	 * offset 14504
	 */
	uint8_t injectorStagingTable[INJ_STAGING_COUNT][INJ_STAGING_RPM_SIZE] = {};
	/**
	 * units: {bitStringValue(afrLoadUnitLabels, afrLoadUnitIdx)}
	 * offset 14540
	 */
	uint16_t injectorStagingLoadBins[INJ_STAGING_COUNT] = {};
	/**
	 * units: RPM
	 * offset 14552
	 */
	uint16_t injectorStagingRpmBins[INJ_STAGING_RPM_SIZE] = {};
	/**
	 * Injector open time before the correction, without dead time. No correction is applied from the last value up.
	 * units: ms
	 * offset 14564
	 */
	scaled_channel<uint16_t, 1000, 1> injectorSmallPulseCurveBins[INJECTOR_SMALL_PULSE_CURVE_SIZE] = {};
	/**
	 * Change to the injector open time. For example 40 turns 0.25 ms into 0.35 ms, before dead time is added.
	 * units: %
	 * offset 14588
	 */
	scaled_channel<int16_t, 10, 1> injectorSmallPulseCurve[INJECTOR_SMALL_PULSE_CURVE_SIZE] = {};
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 14612
	 */
	int16_t wwCltBins[WWAE_TABLE_SIZE] = {};
	/**
	 * offset 14628
	 */
	scaled_channel<uint8_t, 100, 1> wwTauCltValues[WWAE_TABLE_SIZE] = {};
	/**
	 * offset 14636
	 */
	scaled_channel<uint8_t, 100, 1> wwBetaCltValues[WWAE_TABLE_SIZE] = {};
	/**
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 14644
	 */
	uint8_t wwMapBins[WWAE_TABLE_SIZE] = {};
	/**
	 * offset 14652
	 */
	scaled_channel<uint8_t, 100, 1> wwTauMapValues[WWAE_TABLE_SIZE] = {};
	/**
	 * offset 14660
	 */
	scaled_channel<uint8_t, 100, 1> wwBetaMapValues[WWAE_TABLE_SIZE] = {};
	/**
	 * units: %
	 * offset 14668
	 */
	scaled_channel<uint8_t, 2, 1> hpfpLobeProfileQuantityBins[HPFP_LOBE_PROFILE_SIZE] = {};
	/**
	 * units: deg
	 * offset 14684
	 */
	scaled_channel<uint8_t, 2, 1> hpfpLobeProfileAngle[HPFP_LOBE_PROFILE_SIZE] = {};
	/**
	 * units: volts
	 * offset 14700
	 */
	uint8_t hpfpDeadtimeVoltsBins[HPFP_DEADTIME_SIZE] = {};
	/**
	 * units: ms
	 * offset 14708
	 */
	scaled_channel<uint16_t, 1000, 1> hpfpDeadtimeMS[HPFP_DEADTIME_SIZE] = {};
	/**
	 * units: kPa
	 * offset 14724
	 */
	uint16_t hpfpTarget[HPFP_TARGET_SIZE][HPFP_TARGET_SIZE] = {};
	/**
	 * units: load
	 * offset 14924
	 */
	scaled_channel<uint16_t, 10, 1> hpfpTargetLoadBins[HPFP_TARGET_SIZE] = {};
	/**
	 * units: RPM
	 * offset 14944
	 */
	scaled_channel<uint8_t, 1, 50> hpfpTargetRpmBins[HPFP_TARGET_SIZE] = {};
	/**
	 * units: %
	 * offset 14954
	 */
	int8_t hpfpCompensation[HPFP_COMPENSATION_SIZE][HPFP_COMPENSATION_RPM_SIZE] = {};
	/**
	 * units: cc/lobe
	 * offset 15054
	 */
	scaled_channel<uint16_t, 1000, 1> hpfpCompensationLoadBins[HPFP_COMPENSATION_SIZE] = {};
	/**
	 * units: RPM
	 * offset 15074
	 */
	scaled_channel<uint8_t, 1, 50> hpfpCompensationRpmBins[HPFP_COMPENSATION_RPM_SIZE] = {};
	/**
	 * units: %
	 * offset 15084
	 */
	scaled_channel<uint16_t, 100, 1> hpfpFuelMassCompensation[HPFP_FUEL_MASS_COMPENSATION_SIZE][HPFP_FUEL_MASS_COMPENSATION_SIZE] = {};
	/**
	 * units: fuel mass/mg
	 * offset 15212
	 */
	scaled_channel<uint16_t, 100, 1> hpfpFuelMassCompensationFuelMass[HPFP_FUEL_MASS_COMPENSATION_SIZE] = {};
	/**
	 * units: bar
	 * offset 15228
	 */
	scaled_channel<uint16_t, 10, 1> hpfpFuelMassCompensationFuelPressure[HPFP_FUEL_MASS_COMPENSATION_SIZE] = {};
	/**
	 * units: ms
	 * offset 15244
	 */
	scaled_channel<uint16_t, 100, 1> injectorFlowLinearization[FLOW_LINEARIZATION_PRESSURE_SIZE][FLOW_LINEARIZATION_MASS_SIZE] = {};
	/**
	 * units: fuel mass/mg
	 * offset 15756
	 */
	scaled_channel<uint16_t, 100, 1> injectorFlowLinearizationFuelMassBins[FLOW_LINEARIZATION_MASS_SIZE] = {};
	/**
	 * units: bar
	 * offset 15788
	 */
	scaled_channel<uint16_t, 10, 1> injectorFlowLinearizationPressureBins[FLOW_LINEARIZATION_PRESSURE_SIZE] = {};
	/**
	 * units: RPM
	 * offset 15820
	 */
	uint16_t knockNoiseRpmBins[ENGINE_NOISE_CURVE_SIZE] = {};
	/**
	 * Knock sensor output knock detection threshold depending on current RPM.
	 * units: dB
	 * offset 15852
	 */
	scaled_channel<int8_t, 2, 1> knockBaseNoise[ENGINE_NOISE_CURVE_SIZE] = {};
	/**
	 * units: RPM
	 * offset 15868
	 */
	scaled_channel<uint8_t, 1, 50> tpsTspCorrValuesBins[TPS_TPS_ACCEL_CLT_CORR_TABLE] = {};
	/**
	 * Multiplier applied to additive TPS enrichment at each RPM. 1.00 is neutral, 0.50 halves and 2.00 doubles. Ignored by MAP Prediction and Lua.
	 * units: multiplier
	 * offset 15872
	 */
	scaled_channel<uint8_t, 50, 1> tpsTspCorrValues[TPS_TPS_ACCEL_CLT_CORR_TABLE] = {};
	/**
	 * units: RPM
	 * offset 15876
	 */
	scaled_channel<uint8_t, 1, 50> predictiveMapBlendDurationBins[TPS_TPS_ACCEL_CLT_CORR_TABLE] = {};
	/**
	 * Transition duration and total event time limit from estimated MAP toward current measured MAP, interpolated at current RPM. Rising estimated MAP restarts blending without extending the event time limit. Prediction may exit earlier. The largest duration in this curve also sizes TPS history. Used only by MAP Prediction.
	 * units: second
	 * offset 15880
	 */
	scaled_channel<uint8_t, 50, 1> predictiveMapBlendDurationValues[TPS_TPS_ACCEL_CLT_CORR_TABLE] = {};
	/**
	 * Coolant temperature axis for the flex-fuel transient compensation tables
	 * units: C
	 * offset 15884
	 */
	int16_t flexTransientCltBins[FLEX_TRANSIENT_CLT_SIZE] = {};
	/**
	 * Ethanol percentage axis for the flex-fuel transient compensation tables
	 * units: %
	 * offset 15900
	 */
	uint8_t flexTransientEthanolBins[FLEX_TRANSIENT_ETH_SIZE] = {};
	/**
	 * Additive TPS AE multiplier over CLT (X) and ethanol (Y), enabled by Flex fuel transient compensation. 1.00 is neutral. Ignored by MAP Prediction and Lua. CLT/ethanol bins are shared with both wall-film flex tables.
	 * units: mult
	 * offset 15908
	 */
	scaled_channel<uint8_t, 50, 1> flexAeMult[FLEX_TRANSIENT_ETH_SIZE][FLEX_TRANSIENT_CLT_SIZE] = {};
	/**
	 * Multiplier of wall-film evaporation time constant over CLT (X) and ethanol (Y). Above 1 makes evaporation slower. Applies with every AE strategy and Basic/Advanced. CLT/ethanol bins are shared with the other flex transient tables.
	 * units: mult
	 * offset 15972
	 */
	scaled_channel<uint8_t, 50, 1> flexWwTauMult[FLEX_TRANSIENT_ETH_SIZE][FLEX_TRANSIENT_CLT_SIZE] = {};
	/**
	 * Multiplier of wall-film deposition fraction over CLT (X) and ethanol (Y). Above 1 increases modeled deposition. Applies with every AE strategy and Basic/Advanced. CLT/ethanol bins are shared with the other flex transient tables.
	 * units: mult
	 * offset 16036
	 */
	scaled_channel<uint8_t, 50, 1> flexWwBetaMult[FLEX_TRANSIENT_ETH_SIZE][FLEX_TRANSIENT_CLT_SIZE] = {};
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 16100
	 */
	scaled_channel<int16_t, 1, 1> cltRevLimitRpmBins[CLT_LIMITER_CURVE_SIZE] = {};
	/**
	 * units: RPM
	 * offset 16108
	 */
	uint16_t cltRevLimitRpm[CLT_LIMITER_CURVE_SIZE] = {};
	/**
	 * units: volt
	 * offset 16116
	 */
	scaled_channel<uint16_t, 1000, 1> fuelLevelBins[FUEL_LEVEL_TABLE_COUNT] = {};
	/**
	 * units: %
	 * offset 16132
	 */
	uint8_t fuelLevelValues[FUEL_LEVEL_TABLE_COUNT] = {};
	/**
	 * units: volts
	 * offset 16140
	 */
	scaled_channel<uint8_t, 10, 1> dwellVoltageCorrVoltBins[DWELL_CURVE_SIZE] = {};
	/**
	 * units: multiplier
	 * offset 16148
	 */
	scaled_channel<uint8_t, 50, 1> dwellVoltageCorrValues[DWELL_CURVE_SIZE] = {};
	/**
	 * units: %
	 * offset 16156
	 */
	scaled_channel<uint8_t, 1, 1> tcu_shiftTpsBins[TCU_TABLE_WIDTH] = {};
	/**
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 16164
	 */
	uint8_t tcu_shiftSpeed12[TCU_TABLE_WIDTH] = {};
	/**
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 16172
	 */
	uint8_t tcu_shiftSpeed23[TCU_TABLE_WIDTH] = {};
	/**
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 16180
	 */
	uint8_t tcu_shiftSpeed34[TCU_TABLE_WIDTH] = {};
	/**
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 16188
	 */
	uint8_t tcu_shiftSpeed21[TCU_TABLE_WIDTH] = {};
	/**
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 16196
	 */
	uint8_t tcu_shiftSpeed32[TCU_TABLE_WIDTH] = {};
	/**
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 16204
	 */
	uint8_t tcu_shiftSpeed43[TCU_TABLE_WIDTH] = {};
	/**
	 * units: ms
	 * offset 16212
	 */
	float tcu_shiftTime;
	/**
	 * units: volts
	 * offset 16216
	 */
	scaled_channel<int16_t, 10, 1> alternatorVoltageTargetTable[ALTERNATOR_VOLTAGE_TARGET_SIZE][ALTERNATOR_VOLTAGE_RPM_SIZE] = {};
	/**
	 * units: Load
	 * offset 16248
	 */
	uint16_t alternatorVoltageTargetLoadBins[ALTERNATOR_VOLTAGE_TARGET_SIZE] = {};
	/**
	 * units: RPM
	 * offset 16256
	 */
	uint16_t alternatorVoltageTargetRpmBins[ALTERNATOR_VOLTAGE_RPM_SIZE] = {};
	/**
	 * units: C
	 * offset 16264
	 */
	float cltBoostCorrBins[BOOST_CURVE_SIZE] = {};
	/**
	 * units: ratio
	 * offset 16284
	 */
	float cltBoostCorr[BOOST_CURVE_SIZE] = {};
	/**
	 * units: C
	 * offset 16304
	 */
	float iatBoostCorrBins[BOOST_CURVE_SIZE] = {};
	/**
	 * units: ratio
	 * offset 16324
	 */
	float iatBoostCorr[BOOST_CURVE_SIZE] = {};
	/**
	 * units: C
	 * offset 16344
	 */
	float cltBoostAdderBins[BOOST_CURVE_SIZE] = {};
	/**
	 * offset 16364
	 */
	float cltBoostAdder[BOOST_CURVE_SIZE] = {};
	/**
	 * units: C
	 * offset 16384
	 */
	float iatBoostAdderBins[BOOST_CURVE_SIZE] = {};
	/**
	 * offset 16404
	 */
	float iatBoostAdder[BOOST_CURVE_SIZE] = {};
	/**
	 * "Minimum Battery Voltage"
	 * units: V
	 * offset 16424
	 */
	scaled_channel<uint8_t, 10, 1> cel_battery_min_v;
	/**
	 * "Maximum Battery Voltage"
	 * units: V
	 * offset 16425
	 */
	scaled_channel<uint8_t, 10, 1> cel_battery_max_v;
	/**
	 * "Minimum MAP V"
	 * units: V
	 * offset 16426
	 */
	scaled_channel<uint8_t, 50, 1> cel_map_min_v;
	/**
	 * "Maximum MAP V"
	 * units: V
	 * offset 16427
	 */
	scaled_channel<uint8_t, 50, 1> cel_map_max_v;
	/**
	 * "Minimum IAT V"
	 * units: V
	 * offset 16428
	 */
	scaled_channel<uint8_t, 50, 1> cel_iat_min_v;
	/**
	 * "Maximum IAT V"
	 * units: V
	 * offset 16429
	 */
	scaled_channel<uint8_t, 50, 1> cel_iat_max_v;
	/**
	 * "Minimum TPS V"
	 * units: V
	 * offset 16430
	 */
	scaled_channel<uint8_t, 50, 1> cel_tps_min_v;
	/**
	 * "Maximum TPS V"
	 * units: V
	 * offset 16431
	 */
	scaled_channel<uint8_t, 50, 1> cel_tps_max_v;
	/**
	 * units: RPM
	 * offset 16432
	 */
	scaled_channel<uint8_t, 1, 100> minimumOilPressureBins[8] = {};
	/**
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 16440
	 */
	scaled_channel<uint8_t, 1, 10> minimumOilPressureValues[8] = {};
	/**
	 * offset 16448
	 */
	blend_table_s_TARGET_AFR_BLEND_PRECISION targetAfrBlends[TARGET_AFR_BLEND_COUNT] = {};
	/**
	 * @@DYNO_RPM_STEP_TOOLTIP@@
	 * units: Rpm
	 * offset 16824
	 */
	scaled_channel<uint8_t, 1, 1> dynoRpmStep;
	/**
	 * @@DYNO_SAE_TEMPERATURE_C_TOOLTIP@@
	 * units: C
	 * offset 16825
	 */
	scaled_channel<int8_t, 1, 1> dynoSaeTemperatureC;
	/**
	 * @@DYNO_SAE_RELATIVE_HUMIDITY_TOOLTIP@@
	 * units: %
	 * offset 16826
	 */
	scaled_channel<uint8_t, 1, 1> dynoSaeRelativeHumidity;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 16827
	 */
	uint8_t alignmentFill_at_16827[1] = {};
	/**
	 * @@DYNO_SAE_BARO_TOOLTIP@@
	 * units: KPa
	 * offset 16828
	 */
	scaled_channel<float, 1, 1> dynoSaeBaro;
	/**
	 * @@DYNO_CAR_WHEEL_DIA_INCH_TOOLTIP@@
	 * units: Inch
	 * offset 16832
	 */
	scaled_channel<int8_t, 1, 1> dynoCarWheelDiaInch;
	/**
	 * @@DYNO_CAR_WHEEL_ASPECT_RATIO_TOOLTIP@@
	 * units: Aspect Ratio (height)
	 * offset 16833
	 */
	scaled_channel<int8_t, 1, 1> dynoCarWheelAspectRatio;
	/**
	 * @@DYNO_CAR_WHEEL_TIRE_WIDTH_TOOLTIP@@
	 * units: Width mm
	 * offset 16834
	 */
	scaled_channel<int16_t, 1, 1> dynoCarWheelTireWidthMm;
	/**
	 * @@DYNO_CAR_GEAR_PRIMARY_REDUCTION_TOOLTIP@@
	 * units: Units
	 * offset 16836
	 */
	scaled_channel<float, 1, 1> dynoCarGearPrimaryReduction;
	/**
	 * @@DYNO_CAR_GEAR_RATIO_TOOLTIP@@
	 * units: Units
	 * offset 16840
	 */
	scaled_channel<float, 1, 1> dynoCarGearRatio;
	/**
	 * @@DYNO_CAR_GEAR_FINAL_DRIVE_TOOLTIP@@
	 * units: Units
	 * offset 16844
	 */
	scaled_channel<float, 1, 1> dynoCarGearFinalDrive;
	/**
	 * @@DYNO_CAR_CAR_MASS_TOOLTIP@@
	 * units: Kg
	 * offset 16848
	 */
	scaled_channel<int16_t, 1, 1> dynoCarCarMassKg;
	/**
	 * @@DYNO_CAR_CARGO_MASS_TOOLTIP@@
	 * units: Kg
	 * offset 16850
	 */
	scaled_channel<int16_t, 1, 1> dynoCarCargoMassKg;
	/**
	 * @@DYNO_CAR_COEFF_OF_DRAG_TOOLTIP@@
	 * units: Coeff
	 * offset 16852
	 */
	scaled_channel<float, 1, 1> dynoCarCoeffOfDrag;
	/**
	 * @@DYNO_CAR_FRONTAL_AREA_TOOLTIP@@
	 * units: m2
	 * offset 16856
	 */
	scaled_channel<float, 1, 1> dynoCarFrontalAreaM2;
	/**
	 * units: deg
	 * offset 16860
	 */
	scaled_channel<uint8_t, 10, 1> trailingSparkTable[TRAILING_SPARK_SIZE][TRAILING_SPARK_RPM_SIZE] = {};
	/**
	 * units: rpm
	 * offset 16876
	 */
	scaled_channel<uint8_t, 1, 50> trailingSparkRpmBins[TRAILING_SPARK_RPM_SIZE] = {};
	/**
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 16880
	 */
	scaled_channel<uint8_t, 1, 5> trailingSparkLoadBins[TRAILING_SPARK_SIZE] = {};
	/**
	 * units: RPM
	 * offset 16884
	 */
	scaled_channel<uint8_t, 1, 100> maximumOilPressureBins[4] = {};
	/**
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 16888
	 */
	scaled_channel<uint8_t, 1, 10> maximumOilPressureValues[4] = {};
	/**
	 * Selects the X axis to use for the table.
	 * offset 16892
	 */
	gppwm_channel_e torqueReductionCutXaxis;
	/**
	 * How many % of ignition events will be cut
	 * units: %
	 * offset 16893
	 */
	int8_t torqueReductionIgnitionCutTable[TORQUE_TABLE_Y_SIZE][TORQUE_TABLE_X_SIZE] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 16905
	 */
	uint8_t alignmentFill_at_16905[1] = {};
	/**
	 * offset 16906
	 */
	int16_t torqueReductionCutXBins[TORQUE_TABLE_X_SIZE] = {};
	/**
	 * units: gear N°
	 * offset 16918
	 */
	int8_t torqueReductionCutGearBins[TORQUE_TABLE_Y_SIZE] = {};
	/**
	 * Selects the X axis to use for the table.
	 * offset 16920
	 */
	gppwm_channel_e torqueReductionTimeXaxis;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 16921
	 */
	uint8_t alignmentFill_at_16921[3] = {};
	/**
	 * For how long after the pin has been triggered will the cut/reduction stay active. After that, even if the pin is still triggered, torque is re-introduced
	 * units: ms
	 * offset 16924
	 */
	float torqueReductionTimeTable[TORQUE_TABLE_Y_SIZE][TORQUE_TABLE_X_SIZE] = {};
	/**
	 * offset 16972
	 */
	int16_t torqueReductionTimeXBins[TORQUE_TABLE_X_SIZE] = {};
	/**
	 * units: gear N°
	 * offset 16984
	 */
	int8_t torqueReductionTimeGearBins[TORQUE_TABLE_Y_SIZE] = {};
	/**
	 * Selects the X axis to use for the table.
	 * offset 16986
	 */
	gppwm_channel_e torqueReductionIgnitionRetardXaxis;
	/**
	 * Fixed Advance and Retard share a table in degrees. Target Spark Efficiency uses a separate percentage table with the same axes.
	 * offset 16987
	 */
	TorqueReductionIgnitionMode torqueReductionIgnitionMode;
	/**
	 * Fixed advance in degrees BTDC or retard from base advance in degrees.
	 * units: deg
	 * offset 16988
	 */
	float torqueReductionIgnitionRetardTable[TORQUE_TABLE_Y_SIZE][TORQUE_TABLE_X_SIZE] = {};
	/**
	 * offset 17036
	 */
	int16_t torqueReductionIgnitionRetardXBins[TORQUE_TABLE_X_SIZE] = {};
	/**
	 * units: gear N°
	 * offset 17048
	 */
	int8_t torqueReductionIgnitionRetardGearBins[TORQUE_TABLE_Y_SIZE] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 17050
	 */
	uint8_t alignmentFill_at_17050[2] = {};
	/**
	offset 17052 bit 0 */
	bool wizardNumberOfCylinders : 1 {};
	/**
	offset 17052 bit 1 */
	bool wizardFiringOrder : 1 {};
	/**
	offset 17052 bit 2 */
	bool wizardMapSensorType : 1 {};
	/**
	offset 17052 bit 3 */
	bool wizardCrankTrigger : 1 {};
	/**
	offset 17052 bit 4 */
	bool wizardCamTrigger : 1 {};
	/**
	offset 17052 bit 5 */
	bool wizardInjectorFlow : 1 {};
	/**
	offset 17052 bit 6 */
	bool wizardDisplacement : 1 {};
	/**
	offset 17052 bit 7 */
	bool wizardCltSensor : 1 {};
	/**
	offset 17052 bit 8 */
	bool wizardTps : 1 {};
	/**
	offset 17052 bit 9 */
	bool wizardIgnitionOutputs : 1 {};
	/**
	offset 17052 bit 10 */
	bool wizardInjectorOutputs : 1 {};
	/**
	offset 17052 bit 11 */
	bool wizardVeTable : 1 {};
	/**
	offset 17052 bit 12 */
	bool boardUseTempPullUp : 1 {};
	/**
	offset 17052 bit 13 */
	bool boardUse2stepPullDown : 1 {};
	/**
	offset 17052 bit 14 */
	bool boardUseD2PullDown : 1 {};
	/**
	offset 17052 bit 15 */
	bool boardUseD3PullDown : 1 {};
	/**
	offset 17052 bit 16 */
	bool boardUseCrankPullUp : 1 {};
	/**
	offset 17052 bit 17 */
	bool boardUseH1PullDown : 1 {};
	/**
	offset 17052 bit 18 */
	bool boardUseH2PullDown : 1 {};
	/**
	offset 17052 bit 19 */
	bool boardUseH3PullDown : 1 {};
	/**
	offset 17052 bit 20 */
	bool boardUseH4PullDown : 1 {};
	/**
	offset 17052 bit 21 */
	bool boardUseH5PullDown : 1 {};
	/**
	offset 17052 bit 22 */
	bool boardUseFlexPullDown : 1 {};
	/**
	offset 17052 bit 23 */
	bool unusedBit_313_23 : 1 {};
	/**
	offset 17052 bit 24 */
	bool unusedBit_313_24 : 1 {};
	/**
	offset 17052 bit 25 */
	bool unusedBit_313_25 : 1 {};
	/**
	offset 17052 bit 26 */
	bool unusedBit_313_26 : 1 {};
	/**
	offset 17052 bit 27 */
	bool unusedBit_313_27 : 1 {};
	/**
	offset 17052 bit 28 */
	bool unusedBit_313_28 : 1 {};
	/**
	offset 17052 bit 29 */
	bool unusedBit_313_29 : 1 {};
	/**
	offset 17052 bit 30 */
	bool unusedBit_313_30 : 1 {};
	/**
	offset 17052 bit 31 */
	bool unusedBit_313_31 : 1 {};
	/**
	 * offset 17056
	 */
	scaled_channel<uint8_t, 1, 10> knockGainLoadBins[6] = {};
	/**
	 * units: RPM
	 * offset 17062
	 */
	scaled_channel<uint8_t, 1, 100> knockGainRpmBins[6] = {};
	/**
	 * offset 17068
	 */
	KnockGain knockGains[MAX_CYLINDER_COUNT] = {};
	/**
	 * Low fuel pressure target using the same pressure reference as the low-pressure sensor.
	 * units: kPa
	 * offset 17500
	 */
	scaled_channel<uint16_t, 10, 1> fuelPressureTargetTable[FP_PRESSURE_TABLE_SIZE][FP_PRESSURE_RPM_SIZE] = {};
	/**
	 * Fueling-load axis. Speed Density uses MAP in kPa.
	 * units: load
	 * offset 17532
	 */
	uint16_t fuelPressureTargetLoadBins[FP_PRESSURE_TABLE_SIZE] = {};
	/**
	 * units: rpm
	 * offset 17540
	 */
	uint16_t fuelPressureTargetRpmBins[FP_PRESSURE_RPM_SIZE] = {};
	/**
	 * Base duty before PID correction. Also used without pressure feedback when the sensor is absent or invalid.
	 * units: %
	 * offset 17548
	 */
	scaled_channel<uint16_t, 10, 1> fuelPumpBaseDutyTable[FP_DUTY_TABLE_SIZE][FP_DUTY_RPM_SIZE] = {};
	/**
	 * Target-pressure axis for the base-duty map.
	 * units: kPa
	 * offset 17580
	 */
	uint16_t fuelPumpBaseDutyFpBins[FP_DUTY_TABLE_SIZE] = {};
	/**
	 * units: rpm
	 * offset 17588
	 */
	uint16_t fuelPumpBaseDutyRpmBins[FP_DUTY_RPM_SIZE] = {};
	/**
	 * offset 17596
	 */
	gppwm_note_t gpPwmNote[GPPWM_CHANNELS] = {};
	/**
	 * offset 17660
	 */
	gppwm_note_t scriptCurveName[SCRIPT_CURVE_COUNT] = {};
	/**
	 * offset 17756
	 */
	gppwm_note_t scriptTableName[SCRIPT_TABLE_COUNT] = {};
	/**
	 * offset 17820
	 */
	gppwm_note_t scriptSettingName[SCRIPT_SETTING_COUNT] = {};
	/**
	 * units: rpm
	 * offset 17948
	 */
	float burstKnockRpmBins[BURST_KNOCK_RPM_SIZE] = {};
	/**
	 * TPS acceleration-enrichment delta divided by its configured lookback (minimum 0.001 seconds).
	 * units: %/s
	 * offset 17980
	 */
	float burstKnockTpsRateBins[BURST_KNOCK_TPS_RATE_SIZE] = {};
	/**
	 * Ignition timing to remove during the transient. Zero disables retard for that cell.
	 * units: deg
	 * offset 18012
	 */
	float burstKnockRetardTable[BURST_KNOCK_TPS_RATE_SIZE][BURST_KNOCK_RPM_SIZE] = {};
	/**
	 * VVT Advanced Mode: intake signed target-minus-position axis after control-direction inversion, shared by the P factor curve below.
	 * units: deg
	 * offset 18268
	 */
	float vvtAdvDistanceBinsIntake[VVT_ADV_DISTANCE_SIZE] = {};
	/**
	 * VVT Advanced Mode: intake PID P factor at each distance from target (curve Y). Replaces the fixed Intake PID "P factor" field. Entered/displayed x100 for friendlier decimal precision (e.g. 100 = 1.000 actual P factor, 0.1 = 0.001 actual).
	 * units: x100
	 * offset 18304
	 */
	float vvtAdvPFactorIntake[VVT_ADV_DISTANCE_SIZE] = {};
	/**
	 * VVT Advanced Mode: intake oil pressure axis (curve X), shared by the base duty curve below.
	 * units: kPa
	 * offset 18340
	 */
	float vvtAdvOilPressureBinsIntake[VVT_ADV_OILP_SIZE] = {};
	/**
	 * VVT Advanced Mode: intake base duty cycle at each oil pressure (curve Y). Evaluated at 0 kPa if oil pressure is unavailable.
	 * units: %
	 * offset 18364
	 */
	float vvtAdvDutyIntake[VVT_ADV_OILP_SIZE] = {};
	/**
	 * VVT Advanced Mode: exhaust signed target-minus-position axis after control-direction inversion, shared by the P factor curve below.
	 * units: deg
	 * offset 18388
	 */
	float vvtAdvDistanceBinsExhaust[VVT_ADV_DISTANCE_SIZE] = {};
	/**
	 * VVT Advanced Mode: exhaust PID P factor at each distance from target (curve Y). Replaces the fixed Exhaust PID "P factor" field. Entered/displayed x100 for friendlier decimal precision (e.g. 100 = 1.000 actual P factor, 0.1 = 0.001 actual).
	 * units: x100
	 * offset 18424
	 */
	float vvtAdvPFactorExhaust[VVT_ADV_DISTANCE_SIZE] = {};
	/**
	 * VVT Advanced Mode: exhaust oil pressure axis (curve X), shared by the base duty curve below.
	 * units: kPa
	 * offset 18460
	 */
	float vvtAdvOilPressureBinsExhaust[VVT_ADV_OILP_SIZE] = {};
	/**
	 * VVT Advanced Mode: exhaust base duty cycle at each oil pressure (curve Y). Evaluated at 0 kPa if oil pressure is unavailable.
	 * units: %
	 * offset 18484
	 */
	float vvtAdvDutyExhaust[VVT_ADV_OILP_SIZE] = {};
	/**
	 * offset 18508
	 */
	uint8_t sdLoggingFieldMask[SD_LOGGING_FIELD_MASK_SIZE] = {};
	/**
	 * offset 18764
	 */
	uint32_t sdLoggingSchemaId;
	/**
	 * units: kPa
	 * offset 18768
	 */
	uint16_t dwellMapBins[DWELL_CURVE_SIZE] = {};
	/**
	 * Percentage of voltage-corrected dwell in 5% steps
	 * units: %
	 * offset 18784
	 */
	scaled_channel<uint8_t, 1, 5> dwellMapValues[DWELL_CURVE_SIZE] = {};
	/**
	 * Target spark efficiency during a shift, converted to retard by the Target Spark Efficiency curve.
	 * units: %
	 * offset 18792
	 */
	scaled_channel<uint8_t, 2, 1> torqueReductionTargetEfficiencyTable[TORQUE_TABLE_Y_SIZE][TORQUE_TABLE_X_SIZE] = {};
	/**
	 * units: %
	 * offset 18804
	 */
	scaled_channel<uint8_t, 2, 1> targetSparkEfficiencyBins[SPARK_EFFICIENCY_CURVE_SIZE] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 18811
	 */
	uint8_t alignmentFill_at_18811[1] = {};
	/**
	 * Retard from base ignition advance for each target spark efficiency.
	 * units: deg
	 * offset 18812
	 */
	scaled_channel<uint16_t, 10, 1> targetSparkEfficiencyRetard[SPARK_EFFICIENCY_CURVE_SIZE] = {};
	/**
	 * units: RPM
	 * offset 18826
	 */
	uint16_t shiftMinAdvanceRpmBins[SHIFT_MIN_ADVANCE_CURVE_SIZE] = {};
	/**
	 * Minimum advance during shifts in Target Spark Efficiency mode, applied after timing corrections.
	 * units: deg
	 * offset 18834
	 */
	scaled_channel<int16_t, 10, 1> shiftMinAdvance[SHIFT_MIN_ADVANCE_CURVE_SIZE] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 18842
	 */
	uint8_t alignmentFill_at_18842[2] = {};
	/**
	 * offset 18844
	 */
	linear_sensor_s brakePressure;
	/**
	 * Brake line pressure in ascending order.
	 * units: kPa
	 * offset 18864
	 */
	uint16_t brakePressureBins[BRAKE_TORQUE_CURVE_SIZE] = {};
	/**
	 * Positive magnitude of the requested braking torque for the rusEFI CAN broadcast.
	 * units: Nm
	 * offset 18872
	 */
	scaled_channel<uint16_t, 10, 1> requestedBrakeTorque[BRAKE_TORQUE_CURVE_SIZE] = {};
	/**
	 * units: RPM
	 * offset 18880
	 */
	uint16_t torqueLossRpmBins[TORQUE_LOSS_CURVE_SIZE] = {};
	/**
	 * Torque loss at normal operating temperature.
	 * units: Nm
	 * offset 18896
	 */
	scaled_channel<uint16_t, 10, 1> torqueLossValues[TORQUE_LOSS_CURVE_SIZE] = {};
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 18912
	 */
	int16_t coldFrictionCltBins[TORQUE_LOSS_CURVE_SIZE] = {};
	/**
	 * Additional torque loss due to cold engine friction.
	 * units: Nm
	 * offset 18928
	 */
	scaled_channel<uint16_t, 10, 1> coldFrictionLossAdder[TORQUE_LOSS_CURVE_SIZE] = {};
	/**
	 * units: RPM
	 * offset 18944
	 */
	uint16_t minimumTorqueRpmBins[TORQUE_LOSS_CURVE_SIZE] = {};
	/**
	 * Minimum available net crankshaft torque at this RPM.
	 * units: Nm
	 * offset 18960
	 */
	scaled_channel<int16_t, 10, 1> minimumTorqueValues[TORQUE_LOSS_CURVE_SIZE] = {};
};
static_assert(sizeof(persistent_config_s) == 18976);

// end
// this section was generated automatically by rusEFI tool config_definition-all.jar based on (unknown script) integration/rusefi_config.txt
