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
	 * offset 28
	 */
	scaled_channel<int16_t, 100, 1> battLagCorrTable[VBAT_INJECTOR_CURVE_PRESSURE_SIZE][VBAT_INJECTOR_CURVE_SIZE] = {};
};
static_assert(sizeof(injector_s) == 60);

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
	 * offset 136
	 */
	injector_s injectorSecondary;
	/**
	 * Does the vehicle have a turbo or supercharger?
	offset 196 bit 0 */
	bool isForcedInduction : 1 {};
	/**
	 * On some Ford and Toyota vehicles one of the throttle sensors is not linear on the full range, i.e. in the specific range of the positions we effectively have only one sensor.
	offset 196 bit 1 */
	bool useFordRedundantTps : 1 {};
	/**
	offset 196 bit 2 */
	bool enableKline : 1 {};
	/**
	offset 196 bit 3 */
	bool overrideTriggerGaps : 1 {};
	/**
	offset 196 bit 4 */
	bool unusedBit_enableFan1WithAc : 1 {};
	/**
	offset 196 bit 5 */
	bool unusedBit_enableFan2WithAc : 1 {};
	/**
	 * Enable secondary spark outputs that fire after the primary (rotaries, twin plug engines).
	offset 196 bit 6 */
	bool enableTrailingSparks : 1 {};
	/**
	 * TLE7209 and L6205 use two-wire mode. TLE9201 and VNH2SP30 do NOT use two wire mode.
	offset 196 bit 7 */
	bool etb_use_two_wires : 1 {};
	/**
	 * Subaru/BMW style where default valve position is somewhere in the middle. First solenoid opens it more while second can close it more than default position.
	offset 196 bit 8 */
	bool isDoubleSolenoidIdle : 1 {};
	/**
	offset 196 bit 9 */
	bool useEeprom : 1 {};
	/**
	 * Switch between Industrial and Cic PID implementation
	offset 196 bit 10 */
	bool useCicPidForIdle : 1 {};
	/**
	offset 196 bit 11 */
	bool useTLE8888_cranking_hack : 1 {};
	/**
	 * Kick-start cranking mode: below 800 RPM both coils are charged right at the trigger mark and fired a dwell-time later, normal spark scheduling is suppressed.
	offset 196 bit 12 */
	bool kickStartCranking : 1 {};
	/**
	 * This uses separate ignition timing and VE tables not only for idle conditions, also during the postcranking-to-idle taper transition (See also afterCrankingIACtaperDuration).
	offset 196 bit 13 */
	bool useSeparateIdleTablesForCrankingTaper : 1 {};
	/**
	offset 196 bit 14 */
	bool launchControlEnabled : 1 {};
	/**
	offset 196 bit 15 */
	bool antiLagEnabled : 1 {};
	/**
	 * For cranking either use the specified fixed base fuel mass, or use the normal running math (VE table). Note: in 'Fuel Map' (running math) mode the base mass already reflects the flex-adjusted stoich ratio, so the cranking flex multipliers act as ADDITIONAL enrichment on top of that - do not re-apply the full ethanol correction there.
	offset 196 bit 16 */
	bool useRunningMathForCranking : 1 {};
	/**
	 * Shall we display real life signal or just the part consumed by trigger decoder.
	 * Applies to both trigger and cam/vvt input.
	offset 196 bit 17 */
	bool displayLogicLevelsInEngineSniffer : 1 {};
	/**
	offset 196 bit 18 */
	bool useTLE8888_stepper : 1 {};
	/**
	offset 196 bit 19 */
	bool usescriptTableForCanSniffingFiltering : 1 {};
	/**
	 * Print incoming and outgoing first bus CAN messages in rusEFI console
	offset 196 bit 20 */
	bool verboseCan : 1 {};
	/**
	 * Experimental setting that will cause a misfire
	 * DO NOT ENABLE.
	offset 196 bit 21 */
	bool artificialTestMisfire : 1 {};
	/**
	 * On some Ford and Toyota vehicles one of the pedal sensors is not linear on the full range, i.e. in the specific range of the positions we effectively have only one sensor.
	offset 196 bit 22 */
	bool useFordRedundantPps : 1 {};
	/**
	offset 196 bit 23 */
	bool cltSensorPulldown : 1 {};
	/**
	offset 196 bit 24 */
	bool iatSensorPulldown : 1 {};
	/**
	offset 196 bit 25 */
	bool allowIdenticalPps : 1 {};
	/**
	offset 196 bit 26 */
	bool overrideVvtTriggerGaps : 1 {};
	/**
	 * If enabled - use onboard SPI Accelerometer, otherwise listen for CAN messages
	offset 196 bit 27 */
	bool useSpiImu : 1 {};
	/**
	offset 196 bit 28 */
	bool enableStagedInjection : 1 {};
	/**
	offset 196 bit 29 */
	bool useIdleAdvanceWhileCoasting : 1 {};
	/**
	offset 196 bit 30 */
	bool unusedBit_104_30 : 1 {};
	/**
	offset 196 bit 31 */
	bool unusedBit_104_31 : 1 {};
	/**
	 * Closed voltage for primary throttle position sensor
	 * offset 200
	 */
	tps_limit_t tpsMin;
	/**
	 * Fully opened voltage for primary throttle position sensor
	 * offset 202
	 */
	tps_limit_t tpsMax;
	/**
	 * TPS error detection: what throttle % is unrealistically low?
	 * Also used for accelerator pedal error detection if so equipped.
	 * units: %
	 * offset 204
	 */
	int16_t tpsErrorDetectionTooLow;
	/**
	 * TPS error detection: what throttle % is unrealistically high?
	 * Also used for accelerator pedal error detection if so equipped.
	 * units: %
	 * offset 206
	 */
	int16_t tpsErrorDetectionTooHigh;
	/**
	 * offset 208
	 */
	cranking_parameters_s cranking;
	/**
	 * Dwell duration while cranking
	 * units: ms
	 * offset 212
	 */
	float ignitionDwellForCrankingMs;
	/**
	 * Once engine speed passes this value, start reducing ETB angle.
	 * units: rpm
	 * offset 216
	 */
	uint16_t etbRevLimitStart;
	/**
	 * This far above 'Soft limiter start', fully close the throttle. At the bottom of the range, throttle control is normal. At the top of the range, the throttle is fully closed.
	 * units: rpm
	 * offset 218
	 */
	uint16_t etbRevLimitRange;
	/**
	 * @see isMapAveragingEnabled
	 * offset 220
	 */
	MAP_sensor_config_s map;
	/**
	 * todo: merge with channel settings, use full-scale Thermistor here!
	 * offset 360
	 */
	ThermistorConf clt;
	/**
	 * offset 392
	 */
	ThermistorConf iat;
	/**
	 * The target absolute ignition timing value (e.g., -10 means -10 degrees, not 10 degrees of retard relative to base timing).
	 * units: deg
	 * offset 424
	 */
	float launchTimingRetard;
	/**
	 * Maximum commanded airmass for the idle controller.
	 * units: mg
	 * offset 428
	 */
	scaled_channel<uint8_t, 1, 2> idleMaximumAirmass;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 429
	 */
	uint8_t alignmentFill_at_429[1] = {};
	/**
	 * iTerm min value
	 * offset 430
	 */
	int16_t alternator_iTermMin;
	/**
	 * iTerm max value
	 * offset 432
	 */
	int16_t alternator_iTermMax;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 434
	 */
	uint8_t alignmentFill_at_434[2] = {};
	/**
	 * @@DISPLACEMENT_TOOLTIP@@
	 * units: L
	 * offset 436
	 */
	float displacement;
	/**
	 * units: RPM
	 * offset 440
	 */
	uint16_t triggerSimulatorRpm;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 442
	 */
	uint8_t alignmentFill_at_442[2] = {};
	/**
	 * Number of cylinder the engine has.
	 * offset 444
	 */
	uint32_t cylindersCount;
	/**
	 * offset 448
	 */
	firing_order_e firingOrder;
	/**
	 * offset 449
	 */
	uint8_t justATempTest;
	/**
	 * Delta kPa/psi for MAP sync
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 450
	 */
	uint8_t mapSyncThreshold;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 451
	 */
	uint8_t alignmentFill_at_451[1] = {};
	/**
	 * @@CYLINDER_BORE_TOOLTIP@@
	 * units: mm
	 * offset 452
	 */
	float cylinderBore;
	/**
	 * Determines the method used for calculating fuel delivery. The following options are available:
	 * Uses intake manifold pressure (MAP) and intake air temperature (IAT) to calculate air density and fuel requirements. This is a common strategy, especially for naturally aspirated or turbocharged engines.
	 * Alpha-N: Uses throttle position as the primary load input for fuel calculation. This strategy is generally used in engines with individual throttle bodies or those that lack a reliable MAP signal.
	 * MAF Air Charge: Relies on a Mass Air Flow (MAF) sensor to measure the amount of air entering the engine directly, making it effective for engines equipped with a MAF sensor.
	 * Lua: Allows for custom fuel calculations using Lua scripting, enabling highly specific tuning applications where the other strategies don't apply.
	 * offset 456
	 */
	engine_load_mode_e fuelAlgorithm;
	/**
	 * units: %
	 * offset 457
	 */
	uint8_t ALSMaxTPS;
	/**
	 * This is the injection strategy during engine start. See Fuel/Injection settings for more detail. It is suggested to use "Simultaneous".
	 * offset 458
	 */
	injection_mode_e crankingInjectionMode;
	/**
	 * This is where the fuel injection type is defined: "Simultaneous" means all injectors will fire together at once. "Sequential" fires the injectors on a per cylinder basis, which requires individually wired injectors. "Batched" will fire the injectors in groups.
	 * offset 459
	 */
	injection_mode_e injectionMode;
	/**
	 * Minimum RPM to enable boost control. Use this to avoid solenoid noise at idle, and help spool in some cases.
	 * offset 460
	 */
	uint16_t boostControlMinRpm;
	/**
	 * Minimum TPS to enable boost control. Use this to avoid solenoid noise at idle, and help spool in some cases.
	 * offset 462
	 */
	uint8_t boostControlMinTps;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 463
	 */
	uint8_t alignmentFill_at_463[1] = {};
	/**
	 * Minimum MAP to enable boost control. Use this to avoid solenoid noise at idle, and help spool in some cases.
	 * offset 464
	 */
	uint16_t boostControlMinMap;
	/**
	 * @#WG_NAME#@ control Solenoid, set to 'NONE' if you are using DC @#WG_IN_SENTENCE#@
	 * offset 466
	 */
	output_pin_e boostControlPin;
	/**
	 * offset 468
	 */
	pin_output_mode_e boostControlPinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 469
	 */
	uint8_t alignmentFill_at_469[3] = {};
	/**
	 * Ignition advance angle used during engine cranking, 5-10 degrees will work as a base setting for most engines.
	 * There is tapering towards running timing advance
	 * units: deg
	 * offset 472
	 */
	angle_t crankingTimingAngle;
	/**
	 * Single coil = distributor
	 * Individual coils = one coil per cylinder (COP, coil-near-plug), requires sequential mode
	 * Wasted spark = Fires pairs of cylinders together, either one coil per pair of cylinders or one coil per cylinder
	 * Two distributors = A pair of distributors, found on some BMW, Toyota and other engines
	 * offset 476
	 */
	ignition_mode_e ignitionMode;
	/**
	 * How many consecutive gap rations have to match expected ranges for sync to happen
	 * units: count
	 * offset 477
	 */
	int8_t gapTrackingLengthOverride;
	/**
	 * Above this speed, disable closed loop idle control. Set to 0 to disable (allow closed loop idle at any speed).
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 478
	 */
	uint8_t maxIdleVss;
	/**
	 * Allowed range around detection position
	 * offset 479
	 */
	uint8_t camDecoder2jzPrecision;
	/**
	 * Expected oil pressure after starting the engine. If oil pressure does not reach this level within 5 seconds of engine start, fuel will be cut. Set to 0 to disable and always allow starting.
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 480
	 */
	uint16_t minOilPressureAfterStart;
	/**
	 * Dynamic uses the timing map to decide the ignition timing
	 * Static timing fixes the timing to the value set below (only use for checking static timing with a timing light).
	 * offset 482
	 */
	timing_mode_e timingMode;
	/**
	 * offset 483
	 */
	can_nbc_e canNbcType;
	/**
	 * This value is the ignition timing used when in 'fixed timing' mode, i.e. constant timing
	 * This mode is useful when adjusting distributor location.
	 * units: RPM
	 * offset 484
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
	 * offset 488
	 */
	angle_t globalTriggerAngleOffset;
	/**
	 * Ratio/coefficient of input voltage dividers on your PCB. For example, use '2' if your board divides 5v into 2.5v. Use '1.66' if your board divides 5v into 3v.
	 * units: coef
	 * offset 492
	 */
	float analogInputDividerCoefficient;
	/**
	 * This is the ratio of the resistors for the battery voltage, measure the voltage at the battery and then adjust this number until the gauge matches the reading.
	 * units: coef
	 * offset 496
	 */
	float vbattDividerCoeff;
	/**
	 * offset 500
	 */
	output_pin_e fanPin;
	/**
	 * offset 502
	 */
	pin_output_mode_e fanPinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 503
	 */
	uint8_t alignmentFill_at_503[1] = {};
	/**
	 * Cooling fan turn-on temperature threshold, in Celsius. Only used by the on/off relay path - ignored when PWM mode is enabled, which uses the PWM curve's own bins instead.
	 * units: SPECIAL_CASE_TEMPERATURE
	 * offset 504
	 */
	int16_t fanOnTemperature;
	/**
	 * Cooling fan turn-off temperature threshold, in Celsius. Only used by the on/off relay path - ignored when PWM mode is enabled, which uses the PWM curve's own bins instead.
	 * units: SPECIAL_CASE_TEMPERATURE
	 * offset 506
	 */
	int16_t fanOffTemperature;
	/**
	 * offset 508
	 */
	output_pin_e fan2Pin;
	/**
	 * offset 510
	 */
	pin_output_mode_e fan2PinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 511
	 */
	uint8_t alignmentFill_at_511[1] = {};
	/**
	 * Cooling fan turn-on temperature threshold, in Celsius. Only used by the on/off relay path - ignored when PWM mode is enabled, which uses the PWM curve's own bins instead.
	 * units: SPECIAL_CASE_TEMPERATURE
	 * offset 512
	 */
	int16_t fan2OnTemperature;
	/**
	 * Cooling fan turn-off temperature threshold, in Celsius. Only used by the on/off relay path - ignored when PWM mode is enabled, which uses the PWM curve's own bins instead.
	 * units: SPECIAL_CASE_TEMPERATURE
	 * offset 514
	 */
	int16_t fan2OffTemperature;
	/**
	 * Inhibit the fan above this vehicle speed. Zero disables the check.
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 516
	 */
	int8_t disableFan1AtSpeed;
	/**
	 * Inhibit the fan above this vehicle speed. Zero disables the check.
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 517
	 */
	int8_t disableFan2AtSpeed;
	/**
	 * Hysteresis below the disable-at-speed threshold before the fan is allowed back on. Prevents rapid on/off cycling at the threshold speed.
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 518
	 */
	int8_t disableFan1AtSpeedHysteresis;
	/**
	 * Hysteresis below the disable-at-speed threshold before the fan is allowed back on. Prevents rapid on/off cycling at the threshold speed.
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 519
	 */
	int8_t disableFan2AtSpeedHysteresis;
	/**
	 * Inhibit operation of this fan while the engine is not running.
	offset 520 bit 0 */
	bool disableFan1WhenStopped : 1 {};
	/**
	 * Inhibit operation of this fan while the engine is not running.
	offset 520 bit 1 */
	bool disableFan2WhenStopped : 1 {};
	/**
	 * Enable PWM mode for Fan 1. When enabled, the fan output is driven by the PWM curve instead of on/off relay logic.
	offset 520 bit 2 */
	bool fan1PwmEnabled : 1 {};
	/**
	 * Enable PWM mode for Fan 2. When enabled, the fan output is driven by the PWM curve instead of on/off relay logic.
	offset 520 bit 3 */
	bool fan2PwmEnabled : 1 {};
	/**
	offset 520 bit 4 */
	bool unusedBit_173_4 : 1 {};
	/**
	offset 520 bit 5 */
	bool unusedBit_173_5 : 1 {};
	/**
	offset 520 bit 6 */
	bool unusedBit_173_6 : 1 {};
	/**
	offset 520 bit 7 */
	bool unusedBit_173_7 : 1 {};
	/**
	offset 520 bit 8 */
	bool unusedBit_173_8 : 1 {};
	/**
	offset 520 bit 9 */
	bool unusedBit_173_9 : 1 {};
	/**
	offset 520 bit 10 */
	bool unusedBit_173_10 : 1 {};
	/**
	offset 520 bit 11 */
	bool unusedBit_173_11 : 1 {};
	/**
	offset 520 bit 12 */
	bool unusedBit_173_12 : 1 {};
	/**
	offset 520 bit 13 */
	bool unusedBit_173_13 : 1 {};
	/**
	offset 520 bit 14 */
	bool unusedBit_173_14 : 1 {};
	/**
	offset 520 bit 15 */
	bool unusedBit_173_15 : 1 {};
	/**
	offset 520 bit 16 */
	bool unusedBit_173_16 : 1 {};
	/**
	offset 520 bit 17 */
	bool unusedBit_173_17 : 1 {};
	/**
	offset 520 bit 18 */
	bool unusedBit_173_18 : 1 {};
	/**
	offset 520 bit 19 */
	bool unusedBit_173_19 : 1 {};
	/**
	offset 520 bit 20 */
	bool unusedBit_173_20 : 1 {};
	/**
	offset 520 bit 21 */
	bool unusedBit_173_21 : 1 {};
	/**
	offset 520 bit 22 */
	bool unusedBit_173_22 : 1 {};
	/**
	offset 520 bit 23 */
	bool unusedBit_173_23 : 1 {};
	/**
	offset 520 bit 24 */
	bool unusedBit_173_24 : 1 {};
	/**
	offset 520 bit 25 */
	bool unusedBit_173_25 : 1 {};
	/**
	offset 520 bit 26 */
	bool unusedBit_173_26 : 1 {};
	/**
	offset 520 bit 27 */
	bool unusedBit_173_27 : 1 {};
	/**
	offset 520 bit 28 */
	bool unusedBit_173_28 : 1 {};
	/**
	offset 520 bit 29 */
	bool unusedBit_173_29 : 1 {};
	/**
	offset 520 bit 30 */
	bool unusedBit_173_30 : 1 {};
	/**
	offset 520 bit 31 */
	bool unusedBit_173_31 : 1 {};
	/**
	 * Fan 1 PWM frequency
	 * units: Hz
	 * offset 524
	 */
	uint16_t fan1PwmFrequency;
	/**
	 * Fan 2 PWM frequency
	 * units: Hz
	 * offset 526
	 */
	uint16_t fan2PwmFrequency;
	/**
	 * Fan 1 PWM curve temperature bins
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 528
	 */
	int16_t fan1TempBins[FAN_PWM_CURVE_SIZE] = {};
	/**
	 * Fan 1 speed demand (0% off, 100% full speed)
	 * units: %
	 * offset 544
	 */
	uint8_t fan1PwmValues[FAN_PWM_CURVE_SIZE] = {};
	/**
	 * Fan 2 PWM curve temperature bins
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 552
	 */
	int16_t fan2TempBins[FAN_PWM_CURVE_SIZE] = {};
	/**
	 * Fan 2 speed demand (0% off, 100% full speed)
	 * units: %
	 * offset 568
	 */
	uint8_t fan2PwmValues[FAN_PWM_CURVE_SIZE] = {};
	/**
	 * PWM duty cycle meaning "fan off" (0% demand). May be greater than the full-speed duty to describe hardware that drives the fan with an inverted PWM signal (e.g. NPN transistor + pull-up: high duty = off, low duty = full speed) (Fan 1)
	 * units: %
	 * offset 576
	 */
	uint8_t fan1MinPwm;
	/**
	 * PWM duty cycle meaning "fan full speed" (100% demand) (Fan 1)
	 * units: %
	 * offset 577
	 */
	uint8_t fan1MaxPwm;
	/**
	 * PWM duty cycle meaning "fan off" (0% demand). May be greater than the full-speed duty to describe hardware that drives the fan with an inverted PWM signal (e.g. NPN transistor + pull-up: high duty = off, low duty = full speed) (Fan 2)
	 * units: %
	 * offset 578
	 */
	uint8_t fan2MinPwm;
	/**
	 * PWM duty cycle meaning "fan full speed" (100% demand) (Fan 2)
	 * units: %
	 * offset 579
	 */
	uint8_t fan2MaxPwm;
	/**
	 * Time to ramp speed demand from 0 to 100% (Fan 1)
	 * units: s
	 * offset 580
	 */
	float fan1SoftStartSec;
	/**
	 * Time to ramp speed demand from 0 to 100% (Fan 2)
	 * units: s
	 * offset 584
	 */
	float fan2SoftStartSec;
	/**
	 * A/C assistance: Disabled, compressor Relay, or high-side Pressure independent of compressor state. Pressure mode requires an A/C pressure sensor.
	 * offset 588
	 */
	fan_ac_mode_e fan1AcMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 589
	 */
	uint8_t alignmentFill_at_589[1] = {};
	/**
	 * Pressure for relay fan turn-on or 100% PWM demand. Must exceed the off threshold.
	 * units: kPa
	 * offset 590
	 */
	uint16_t fan1AcPressureOn;
	/**
	 * Pressure below which relay assistance turns off, or at which PWM pressure demand reaches zero.
	 * units: kPa
	 * offset 592
	 */
	uint16_t fan1AcPressureOff;
	/**
	 * A/C assistance: Disabled, compressor Relay, or high-side Pressure independent of compressor state. Pressure mode requires an A/C pressure sensor.
	 * offset 594
	 */
	fan_ac_mode_e fan2AcMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 595
	 */
	uint8_t alignmentFill_at_595[1] = {};
	/**
	 * Pressure for relay fan turn-on or 100% PWM demand. Must exceed the off threshold.
	 * units: kPa
	 * offset 596
	 */
	uint16_t fan2AcPressureOn;
	/**
	 * Pressure below which relay assistance turns off, or at which PWM pressure demand reaches zero.
	 * units: kPa
	 * offset 598
	 */
	uint16_t fan2AcPressureOff;
	/**
	 * offset 600
	 */
	int wizardPanelToShow;
	/**
	 * offset 604
	 */
	output_pin_e acrPin;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 606
	 */
	uint8_t alignmentFill_at_606[2] = {};
	/**
	 * Number of revolutions per kilometer for the wheels your vehicle speed sensor is connected to. Use an online calculator to determine this based on your tire size.
	 * units: revs/km
	 * offset 608
	 */
	float driveWheelRevPerKm;
	/**
	 * CANbus thread period in ms
	 * units: ms
	 * offset 612
	 */
	int canSleepPeriodMs;
	/**
	 * units: index
	 * offset 616
	 */
	int byFirmwareVersion;
	/**
	 * First analog throttle body, first sensor. See also pedalPositionAdcChannel
	 * Analog TPS inputs have 200Hz low-pass cutoff.
	 * offset 620
	 */
	adc_channel_e tps1_1AdcChannel;
	/**
	 * This is the processor input pin that the battery voltage circuit is connected to, if you are unsure of what pin to use, check the schematic that corresponds to your PCB.
	 * offset 621
	 */
	adc_channel_e vbattAdcChannel;
	/**
	 * This is the processor pin that your fuel level sensor in connected to. This is a non standard input so will need to be user defined.
	 * offset 622
	 */
	adc_channel_e fuelLevelSensor;
	/**
	 * Second throttle body position sensor, single channel so far
	 * offset 623
	 */
	adc_channel_e tps2_1AdcChannel;
	/**
	 * 0.1 is a good default value
	 * units: x
	 * offset 624
	 */
	float idle_derivativeFilterLoss;
	/**
	 * offset 628
	 */
	trigger_config_s trigger;
	/**
	 * Extra air taper amount
	 * units: %
	 * offset 640
	 */
	float airByRpmTaper;
	/**
	 * Fallback solenoid duty or @#EWG_ABBREVIATION#@ opening on sensor failure or below the RPM, TPS or MAP limits. For minimum boost with @#EWG_ABBREVIATION#@, 100% requests fully open.
	 * units: %
	 * offset 644
	 */
	uint8_t boostControlSafeDutyCycle;
	/**
	 * offset 645
	 */
	adc_channel_e mafAdcChannel;
	/**
	 * offset 646
	 */
	uint8_t acrRevolutions;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 647
	 */
	uint8_t alignmentFill_at_647[1] = {};
	/**
	 * offset 648
	 */
	int calibrationBirthday;
	/**
	 * units: volts
	 * offset 652
	 */
	float adcVcc;
	/**
	 * Magic engine phase: we compare instant MAP at X to instant MAP at x+360 angle in one complete cycle
	 * units: Deg
	 * offset 656
	 */
	float mapCamDetectionAnglePosition;
	/**
	 * Camshaft input could be used either just for engine phase detection if your trigger shape does not include cam sensor as 'primary' channel, or it could be used for Variable Valve timing on one of the camshafts.
	 * offset 660
	 */
	brain_input_pin_e camInputs[CAM_INPUTS_COUNT] = {};
	/**
	 * offset 668
	 */
	afr_sensor_s afr;
	/**
	 * Electronic throttle pedal position first channel
	 * See throttlePedalPositionSecondAdcChannel for second channel
	 * See also tps1_1AdcChannel
	 * See throttlePedalUpVoltage and throttlePedalWOTVoltage
	 * offset 688
	 */
	adc_channel_e throttlePedalPositionAdcChannel;
	/**
	 * TPS/PPS error threshold
	 * units: %
	 * offset 689
	 */
	scaled_channel<uint8_t, 10, 1> etbSplit;
	/**
	 * offset 690
	 */
	Gpio tle6240_cs;
	/**
	 * offset 692
	 */
	pin_output_mode_e tle6240_csPinMode;
	/**
	 * offset 693
	 */
	pin_output_mode_e mc33810_csPinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 694
	 */
	uint8_t alignmentFill_at_694[2] = {};
	/**
	 * @see hasBaroSensor
	 * offset 696
	 */
	air_pressure_sensor_config_s baroSensor;
	/**
	 * offset 708
	 */
	idle_hardware_s idle;
	/**
	 * Ignition timing to remove when a knock event occurs. Advice: 5% (mild), 10% (turbo/high comp.), 15% (high knock, e.g. GDI), 20% (spicy lump),
	 * units: %
	 * offset 720
	 */
	scaled_channel<uint8_t, 10, 1> knockRetardAggression;
	/**
	 * After a knock event, reapply timing at this rate.
	 * units: deg/s
	 * offset 721
	 */
	scaled_channel<uint8_t, 10, 1> knockRetardReapplyRate;
	/**
	 * Select which cam is used for engine sync. Other cams will be used only for VVT measurement, but not engine sync.
	 * offset 722
	 */
	engineSyncCam_e engineSyncCam;
	/**
	 * offset 723
	 */
	pin_output_mode_e sdCardCsPinMode;
	/**
	 * Number of turns of your vehicle speed sensor per turn of the wheels. For example if your sensor is on the transmission output, enter your axle/differential ratio. If you are using a hub-mounted sensor, enter a value of 1.0.
	 * units: ratio
	 * offset 724
	 */
	scaled_channel<uint16_t, 1000, 1> vssGearRatio;
	/**
	 * Set this so your vehicle speed signal is responsive, but not noisy. Larger value give smoother but slower response.
	 * offset 726
	 */
	uint8_t vssFilterReciprocal;
	/**
	 * Number of pulses output per revolution of the shaft where your VSS is mounted. For example, GM applications of the T56 output 17 pulses per revolution of the transmission output shaft.
	 * units: count
	 * offset 727
	 */
	uint8_t vssToothCount;
	/**
	 * Allows you to change the default load axis used for the VE table, which is typically MAP (manifold absolute pressure).
	 * offset 728
	 */
	ve_override_e idleVeOverrideMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 729
	 */
	uint8_t alignmentFill_at_729[1] = {};
	/**
	 * offset 730
	 */
	Gpio l9779_cs;
	/**
	 * offset 732
	 */
	output_pin_e injectionPins[MAX_CYLINDER_COUNT] = {};
	/**
	 * offset 756
	 */
	output_pin_e ignitionPins[MAX_CYLINDER_COUNT] = {};
	/**
	 * offset 780
	 */
	pin_output_mode_e injectionPinMode;
	/**
	 * offset 781
	 */
	pin_output_mode_e ignitionPinMode;
	/**
	 * offset 782
	 */
	output_pin_e fuelPumpPin;
	/**
	 * offset 784
	 */
	pin_output_mode_e fuelPumpPinMode;
	/**
	 * How many consecutive VVT gap rations have to match expected ranges for sync to happen
	 * units: count
	 * offset 785
	 */
	int8_t gapVvtTrackingLengthOverride;
	/**
	 * Check engine light, also malfunction indicator light. Solid while ignition is on and the engine is stopped (see malfunctionIndicatorKeyOnDisabled), blinks active error codes.
	 * offset 786
	 */
	output_pin_e malfunctionIndicatorPin;
	/**
	 * offset 788
	 */
	pin_output_mode_e malfunctionIndicatorPinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 789
	 */
	uint8_t alignmentFill_at_789[1] = {};
	/**
	 * Some cars have a switch to indicate that clutch pedal is all the way down
	 * offset 790
	 */
	switch_input_pin_e clutchDownPin;
	/**
	 * offset 792
	 */
	output_pin_e alternatorControlPin;
	/**
	 * offset 794
	 */
	pin_output_mode_e alternatorControlPinMode;
	/**
	 * offset 795
	 */
	pin_input_mode_e clutchDownPinMode;
	/**
	 * offset 796
	 */
	Gpio digitalPotentiometerChipSelect[DIGIPOT_COUNT] = {};
	/**
	 * offset 804
	 */
	pin_output_mode_e electronicThrottlePin1Mode;
	/**
	 * offset 805
	 */
	spi_device_e max31855spiDevice;
	/**
	 * offset 806
	 */
	Gpio debugTriggerSync;
	/**
	 * offset 808
	 */
	Gpio debugTriggerState;
	/**
	 * Digital Potentiometer is used by stock ECU stimulation code
	 * offset 810
	 */
	spi_device_e digitalPotentiometerSpiDevice;
	/**
	 * offset 811
	 */
	pin_input_mode_e brakePedalPinMode;
	/**
	 * offset 812
	 */
	Gpio mc33972_cs;
	/**
	 * offset 814
	 */
	pin_output_mode_e mc33972_csPinMode;
	/**
	 * Useful in Research&Development phase
	 * offset 815
	 */
	adc_channel_e auxFastSensor1_adcChannel;
	/**
	 * First throttle body, second sensor.
	 * offset 816
	 */
	adc_channel_e tps1_2AdcChannel;
	/**
	 * Second throttle body, second sensor.
	 * offset 817
	 */
	adc_channel_e tps2_2AdcChannel;
	/**
	 * Electronic throttle pedal position input
	 * Second channel
	 * See also tps1_1AdcChannel
	 * See throttlePedalSecondaryUpVoltage and throttlePedalSecondaryWOTVoltage
	 * offset 818
	 */
	adc_channel_e throttlePedalPositionSecondAdcChannel;
	/**
	 * AFR, WBO, EGO - whatever you like to call it
	 * offset 819
	 */
	ego_sensor_e afr_type;
	/**
	 * offset 820
	 */
	Gpio mc33810_cs[C_MC33810_COUNT] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 822
	 */
	uint8_t alignmentFill_at_822[2] = {};
	/**
	 * 0.1 is a good default value
	 * units: x
	 * offset 824
	 */
	float idle_antiwindupFreq;
	/**
	 * offset 828
	 */
	brain_input_pin_e triggerInputPins[TRIGGER_INPUT_PIN_COUNT] = {};
	/**
	 * Minimum allowed time for the boost phase. If the boost target current is reached before this time elapses, it is assumed that the injector has failed short circuit.
	 * units: us
	 * offset 832
	 */
	uint16_t mc33_t_min_boost;
	/**
	 * Ratio between the wheels and your transmission output.
	 * units: ratio
	 * offset 834
	 */
	scaled_channel<uint16_t, 100, 1> finalGearRatio;
	/**
	 * offset 836
	 */
	brain_input_pin_e tcuInputSpeedSensorPin;
	/**
	 * offset 838
	 */
	uint8_t tcuInputSpeedSensorTeeth;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 839
	 */
	uint8_t alignmentFill_at_839[1] = {};
	/**
	 * Each rusEFI piece can provide synthetic trigger signal for external ECU. Sometimes these wires are routed back into trigger inputs of the same rusEFI board.
	 * See also directSelfStimulation which is different.
	 * offset 840
	 */
	Gpio triggerSimulatorPins[TRIGGER_SIMULATOR_PIN_COUNT] = {};
	/**
	 * units: g/s
	 * offset 844
	 */
	scaled_channel<uint16_t, 1000, 1> fordInjectorSmallPulseSlope;
	/**
	 * offset 846
	 */
	pin_output_mode_e triggerSimulatorPinModes[TRIGGER_SIMULATOR_PIN_COUNT] = {};
	/**
	 * offset 848
	 */
	adc_channel_e maf2AdcChannel;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 849
	 */
	uint8_t alignmentFill_at_849[1] = {};
	/**
	 * On-off O2 sensor heater control. 'ON' if engine is running, 'OFF' if stopped or cranking.
	 * offset 850
	 */
	output_pin_e o2heaterPin;
	/**
	 * offset 852
	 */
	pin_output_mode_e o2heaterPinModeTodO;
	/**
	 * units: RPM
	 * offset 853
	 */
	scaled_channel<uint8_t, 1, 100> lambdaProtectionMinRpm;
	/**
	 * units: %
	 * offset 854
	 */
	scaled_channel<uint8_t, 1, 10> lambdaProtectionMinLoad;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 855
	 */
	uint8_t alignmentFill_at_855[1] = {};
	/**
	offset 856 bit 0 */
	bool is_enabled_spi_1 : 1 {};
	/**
	offset 856 bit 1 */
	bool is_enabled_spi_2 : 1 {};
	/**
	offset 856 bit 2 */
	bool is_enabled_spi_3 : 1 {};
	/**
	offset 856 bit 3 */
	bool isSdCardEnabled : 1 {};
	/**
	 * Use 11 bit (standard) or 29 bit (extended) IDs for rusEFI verbose CAN format.
	offset 856 bit 4 */
	bool rusefiVerbose29b : 1 {};
	/**
	offset 856 bit 5 */
	bool rethrowHardFault : 1 {};
	/**
	offset 856 bit 6 */
	bool verboseQuad : 1 {};
	/**
	 * This setting should only be used if you have a stepper motor idle valve and a stepper motor driver installed.
	offset 856 bit 7 */
	bool useStepperIdle : 1 {};
	/**
	offset 856 bit 8 */
	bool lambdaProtectionEnable : 1 {};
	/**
	offset 856 bit 9 */
	bool verboseTLE8888 : 1 {};
	/**
	 * CAN broadcast using custom rusEFI protocol
	offset 856 bit 10 */
	bool enableVerboseCanTx : 1 {};
	/**
	offset 856 bit 11 */
	bool externalRusEfiGdiModule : 1 {};
	/**
	 * Sample MAP during only one cylinder's intake per engine cycle instead of every cylinder.
	 * Enable for individual throttle bodies, where the MAP sensor reads a single runner with its own pressure pulses. Leave disabled for a shared plenum or single throttle so every intake event is averaged together for a smoother reading.
	offset 856 bit 12 */
	bool measureMapOnlyInOneCylinder : 1 {};
	/**
	offset 856 bit 13 */
	bool stepperForceParkingEveryRestart : 1 {};
	/**
	 * If enabled, RPM is estimated from ~90 degrees of rotation using tooth timestamps collected even before trigger sync, and fuel/ignition scheduling starts as soon as the trigger syncs (sequential ignition temporarily runs as wasted spark until full phase sync). As soon as the trigger syncs plus 90 degrees rotation, fuel and ignition events will occur. If disabled, worst case may require up to 4 full crank rotations before any events are scheduled.
	offset 856 bit 14 */
	bool isFasterEngineSpinUpEnabled : 1 {};
	/**
	 * Enable fuel cutoff in the selected Overrun, Decel or Both mode. Coolant, MAP, tuning and Lua guards apply to every mode.
	offset 856 bit 15 */
	bool coastingFuelCutEnabled : 1 {};
	/**
	 * Override the IAC position during overrun conditions to help reduce engine breaking, this can be helpful for large engines in light weight cars or engines that have trouble returning to idle.
	offset 856 bit 16 */
	bool useIacTableForCoasting : 1 {};
	/**
	offset 856 bit 17 */
	bool useNoiselessTriggerDecoder : 1 {};
	/**
	offset 856 bit 18 */
	bool useIdleTimingPidControl : 1 {};
	/**
	 * Allows disabling the ETB when the engine is stopped. You may not like the power draw or PWM noise from the motor, so this lets you turn it off until it's necessary.
	offset 856 bit 19 */
	bool disableEtbWhenEngineStopped : 1 {};
	/**
	offset 856 bit 20 */
	bool is_enabled_spi_4 : 1 {};
	/**
	 * Disable the electronic throttle motor and DC idle motor for testing.
	 * This mode is for testing ETB/DC idle position sensors, etc without actually driving the throttle.
	offset 856 bit 21 */
	bool pauseEtbControl : 1 {};
	/**
	offset 856 bit 22 */
	bool verboseKLine : 1 {};
	/**
	offset 856 bit 23 */
	bool idleIncrementalPidCic : 1 {};
	/**
	 * AEM X-Series or rusEFI Wideband
	offset 856 bit 24 */
	bool enableAemXSeries : 1 {};
	/**
	offset 856 bit 25 */
	bool modeledFlowIdle : 1 {};
	/**
	offset 856 bit 26 */
	bool isTuningDetectorEnabled : 1 {};
	/**
	offset 856 bit 27 */
	bool useAbsolutePressureForLagTime : 1 {};
	/**
	 * When returning to idle from coasting, start the closed-loop RPM target at the RPM the engine has on entering idle (no higher than normal target + 'RPM upper limit'), then ramp it down to the normal target over the 'Ramp target duration'. Helps prevent RPM from dipping below the idle target on return to idle.
	offset 856 bit 28 */
	bool idleReturnTargetRamp : 1 {};
	/**
	offset 856 bit 29 */
	bool useInjectorFlowLinearizationTable : 1 {};
	/**
	 * If enabled we use two H-bridges to drive stepper idle air valve
	offset 856 bit 30 */
	bool useHbridgesToDriveIdleStepper : 1 {};
	/**
	offset 856 bit 31 */
	bool multisparkEnable : 1 {};
	/**
	 * Enables absolute ignition timing control during launch (sets timing to the "Absolute Timing at Launch" value).
	offset 860 bit 0 */
	bool enableLaunchRetard : 1 {};
	/**
	offset 860 bit 1 */
	bool canInputBCM : 1 {};
	/**
	 * This property is useful if using rusEFI as TCM or BCM only
	offset 860 bit 2 */
	bool consumeObdSensors : 1 {};
	/**
	 * Read VSS from OEM CAN bus according to selected CAN vehicle configuration.
	offset 860 bit 3 */
	bool enableCanVss : 1 {};
	/**
	 * If enabled, adjust at a constant rate instead of a rate proportional to the current lambda error. This mode may be easier to tune, and more tolerant of sensor noise.
	offset 860 bit 4 */
	bool stftIgnoreErrorMagnitude : 1 {};
	/**
	offset 860 bit 5 */
	bool vvtBooleanForVerySpecialCases : 1 {};
	/**
	offset 860 bit 6 */
	bool enableSoftwareKnock : 1 {};
	/**
	 * Verbose info in console below engineSnifferRpmThreshold
	offset 860 bit 7 */
	bool verboseVVTDecoding : 1 {};
	/**
	offset 860 bit 8 */
	bool invertCamVVTSignal : 1 {};
	/**
	 * When set to yes, it enables intake air temperature-based corrections for Alpha-N tuning strategies.
	offset 860 bit 9 */
	bool alphaNUseIat : 1 {};
	/**
	offset 860 bit 10 */
	bool knockBankCyl1 : 1 {};
	/**
	offset 860 bit 11 */
	bool knockBankCyl2 : 1 {};
	/**
	offset 860 bit 12 */
	bool knockBankCyl3 : 1 {};
	/**
	offset 860 bit 13 */
	bool knockBankCyl4 : 1 {};
	/**
	offset 860 bit 14 */
	bool knockBankCyl5 : 1 {};
	/**
	offset 860 bit 15 */
	bool knockBankCyl6 : 1 {};
	/**
	offset 860 bit 16 */
	bool knockBankCyl7 : 1 {};
	/**
	offset 860 bit 17 */
	bool knockBankCyl8 : 1 {};
	/**
	offset 860 bit 18 */
	bool knockBankCyl9 : 1 {};
	/**
	offset 860 bit 19 */
	bool knockBankCyl10 : 1 {};
	/**
	offset 860 bit 20 */
	bool knockBankCyl11 : 1 {};
	/**
	offset 860 bit 21 */
	bool knockBankCyl12 : 1 {};
	/**
	offset 860 bit 22 */
	bool tcuEnabled : 1 {};
	/**
	 * If enabled we use four Push-Pull outputs to directly drive stepper idle air valve coils
	offset 860 bit 23 */
	bool useRawOutputToDriveIdleStepper : 1 {};
	/**
	 * Print incoming and outgoing second bus CAN messages in rusEFI console
	offset 860 bit 24 */
	bool verboseCan2 : 1 {};
	/**
	 * De-energize the @#WG_IN_SENTENCE#@ motor when the engine stops. Position calibration can still drive the motor with the engine stopped.
	offset 860 bit 25 */
	bool disableEwgWhenEngineStopped : 1 {};
	/**
	offset 860 bit 26 */
	bool unusedBit_366_26 : 1 {};
	/**
	offset 860 bit 27 */
	bool unusedBit_366_27 : 1 {};
	/**
	offset 860 bit 28 */
	bool unusedBit_366_28 : 1 {};
	/**
	offset 860 bit 29 */
	bool unusedBit_366_29 : 1 {};
	/**
	offset 860 bit 30 */
	bool unusedBit_366_30 : 1 {};
	/**
	offset 860 bit 31 */
	bool unusedBit_366_31 : 1 {};
	/**
	 * offset 864
	 */
	brain_input_pin_e logicAnalyzerPins[LOGIC_ANALYZER_CHANNEL_COUNT] = {};
	/**
	 * offset 872
	 */
	pin_output_mode_e mainRelayPinMode;
	/**
	 * Time after ignition turn-off before the main relay is disabled.
	 * units: s
	 * offset 873
	 */
	uint8_t mainRelayDisableTime;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 874
	 */
	uint8_t alignmentFill_at_874[2] = {};
	/**
	 * offset 876
	 */
	uint32_t verboseCanBaseAddress;
	/**
	 * Boost Voltage
	 * units: v
	 * offset 880
	 */
	uint8_t mc33_hvolt;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 881
	 */
	uint8_t alignmentFill_at_881[1] = {};
	/**
	 * Minimum MAP before closed loop boost is enabled. Use to prevent misbehavior upon entering boost.
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 882
	 */
	uint16_t minimumBoostClosedLoopMap;
	/**
	 * The percentage of ignition events to cut when entering the launch control window (e.g., at Launch RPM minus Launch Control Window).
	 * units: %
	 * offset 884
	 */
	int8_t initialIgnitionCutPercent;
	/**
	 * The percentage of ignition events to cut when the engine speed reaches the end of the corrections RPM (Launch RPM minus Launch Corrections End RPM). Between the start of the window and the end of corrections RPM, the cut percentage interpolates linearly from initial to final cut percentage.
	 * units: %
	 * offset 885
	 */
	int8_t finalIgnitionCutPercentBeforeLaunch;
	/**
	 * offset 886
	 */
	gppwm_channel_e boostOpenLoopYAxis;
	/**
	 * offset 887
	 */
	spi_device_e l9779spiDevice;
	/**
	 * offset 888
	 */
	imu_type_e imuType;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 889
	 */
	uint8_t alignmentFill_at_889[1] = {};
	/**
	 * How far above idle speed do we consider idling, i.e. coasting detection threshold.
	 * For example, if target = 800, this param = 200, then anything below 1000 RPM is considered idle.
	 * units: RPM
	 * offset 890
	 */
	int16_t idlePidRpmUpperLimit;
	/**
	 * Apply nonlinearity correction below a pulse of this duration. Pulses longer than this duration will receive no adjustment.
	 * units: ms
	 * offset 892
	 */
	scaled_channel<uint16_t, 1000, 1> applyNonlinearBelowPulse;
	/**
	 * offset 894
	 */
	Gpio lps25BaroSensorScl;
	/**
	 * offset 896
	 */
	Gpio lps25BaroSensorSda;
	/**
	 * offset 898
	 */
	brain_input_pin_e vehicleSpeedSensorInputPin;
	/**
	 * Some vehicles have a switch to indicate that clutch pedal is all the way up
	 * offset 900
	 */
	switch_input_pin_e clutchUpPin;
	/**
	 * offset 902
	 */
	InjectorNonlinearMode injectorNonlinearMode;
	/**
	 * offset 903
	 */
	pin_input_mode_e clutchUpPinMode;
	/**
	 * offset 904
	 */
	Gpio max31855_cs[EGT_CHANNEL_COUNT] = {};
	/**
	 * Continental/GM flex fuel sensor, 50-150hz type
	 * offset 920
	 */
	brain_input_pin_e flexSensorPin;
	/**
	 * Since torque reduction pin is usually shared with launch control, most people have an RPM where behavior under that is Launch Control, over that is Flat Shift/Torque Reduction
	 * units: rpm
	 * offset 922
	 */
	uint16_t torqueReductionArmingRpm;
	/**
	 * offset 924
	 */
	pin_output_mode_e stepperDirectionPinMode;
	/**
	 * offset 925
	 */
	spi_device_e mc33972spiDevice;
	/**
	 * Stoichiometric ratio for your secondary fuel. This value is used when the Flex Fuel sensor indicates E100, typically 9.0
	 * units: :1
	 * offset 926
	 */
	scaled_channel<uint8_t, 10, 1> stoichRatioSecondary;
	/**
	 * Maximum allowed ETB position. Some throttles go past fully open, so this allows you to limit it to fully open.
	 * units: %
	 * offset 927
	 */
	uint8_t etbMaximumPosition;
	/**
	 * Rate the ECU will log to the SD card, in hz (log lines per second).
	 * units: hz
	 * offset 928
	 */
	uint16_t sdCardLogFrequency;
	/**
	 * offset 930
	 */
	adc_channel_e idlePositionChannel;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 931
	 */
	uint8_t alignmentFill_at_931[1] = {};
	/**
	 * The RPM difference below the Launch RPM at which corrections (timing retard interpolation and/or ignition cut ramp) reach their final/maximum target. For example, if Launch RPM is 4000, and this is 50, corrections reach their final target at 3950 RPM.
	 * units: RPM
	 * offset 932
	 */
	uint16_t launchCorrectionsEndRpm;
	/**
	 * offset 934
	 */
	output_pin_e starterRelayDisablePin;
	/**
	 * On some vehicles we can disable starter once engine is already running
	 * offset 936
	 */
	pin_output_mode_e starterRelayDisablePinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 937
	 */
	uint8_t alignmentFill_at_937[1] = {};
	/**
	 * Some Subaru and some Mazda use double-solenoid idle air valve
	 * offset 938
	 */
	output_pin_e secondSolenoidPin;
	/**
	 * See also starterControlPin
	 * offset 940
	 */
	switch_input_pin_e startStopButtonPin;
	/**
	 * units: RPM
	 * offset 942
	 */
	scaled_channel<uint8_t, 1, 100> lambdaProtectionRestoreRpm;
	/**
	 * offset 943
	 */
	pin_output_mode_e acRelayPinMode;
	/**
	 * This many MAP samples are used to estimate the current MAP. This many samples are considered, and the minimum taken. Recommended value is 1 for single-throttle engines, and your number of cylinders for individual throttle bodies.
	 * units: count
	 * offset 944
	 */
	int mapMinBufferLength;
	/**
	 * Below this throttle position, the engine is considered idling. If you have an electronic throttle, this checks accelerator pedal position instead of throttle position, and should be set to 1-2%.
	 * units: %
	 * offset 948
	 */
	int16_t idlePidDeactivationTpsThreshold;
	/**
	 * units: %
	 * offset 950
	 */
	int16_t stepperParkingExtraSteps;
	/**
	 * Closed voltage for secondary throttle position sensor
	 * offset 952
	 */
	tps_limit_t tps1SecondaryMin;
	/**
	 * Fully opened voltage for secondary throttle position sensor
	 * offset 954
	 */
	tps_limit_t tps1SecondaryMax;
	/**
	 * Maximum time to crank starter when start/stop button is pressed
	 * units: Seconds
	 * offset 956
	 */
	uint16_t startCrankingDuration;
	/**
	 * This pin is used for debugging - snap a logic analyzer on it and see if it's ever high
	 * offset 958
	 */
	Gpio triggerErrorPin;
	/**
	 * offset 960
	 */
	pin_output_mode_e triggerErrorPinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 961
	 */
	uint8_t alignmentFill_at_961[1] = {};
	/**
	 * offset 962
	 */
	output_pin_e acRelayPin;
	/**
	 * units: %
	 * offset 964
	 */
	uint8_t lambdaProtectionMinTps;
	/**
	 * Only respond once lambda is out of range for this period of time. Use to avoid transients triggering lambda protection when not needed
	 * units: s
	 * offset 965
	 */
	scaled_channel<uint8_t, 10, 1> lambdaProtectionTimeout;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 966
	 */
	uint8_t alignmentFill_at_966[2] = {};
	/**
	 * offset 968
	 */
	script_setting_t scriptSetting[SCRIPT_SETTING_COUNT] = {};
	/**
	 * offset 1000
	 */
	Gpio spi1mosiPin;
	/**
	 * offset 1002
	 */
	Gpio spi1misoPin;
	/**
	 * offset 1004
	 */
	Gpio spi1sckPin;
	/**
	 * offset 1006
	 */
	Gpio spi2mosiPin;
	/**
	 * offset 1008
	 */
	Gpio spi2misoPin;
	/**
	 * offset 1010
	 */
	Gpio spi2sckPin;
	/**
	 * offset 1012
	 */
	Gpio spi3mosiPin;
	/**
	 * offset 1014
	 */
	Gpio spi3misoPin;
	/**
	 * offset 1016
	 */
	Gpio spi3sckPin;
	/**
	 * UNUSED
	 * Will remove in 2026 for sure
	 * Saab Combustion Detection Module knock signal input pin
	 * also known as Saab Ion Sensing Module
	 * offset 1018
	 */
	Gpio cdmInputPin;
	/**
	 * offset 1020
	 */
	uart_device_e consoleUartDevice;
	/**
	 * offset 1021
	 */
	can_broadcast_channel_e canBroadcastUseChannel;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1022
	 */
	uint8_t alignmentFill_at_1022[2] = {};
	/**
	 * offset 1024
	 */
	dc_io etbIo[ETB_COUNT] = {};
	/**
	 * offset 1040
	 */
	switch_input_pin_e ALSActivatePin;
	/**
	 * offset 1042
	 */
	switch_input_pin_e launchActivatePin;
	/**
	 * offset 1044
	 */
	pid_s boostPid;
	/**
	 * offset 1064
	 */
	boostType_e boostType;
	/**
	 * offset 1065
	 */
	pin_input_mode_e ignitionKeyDigitalPinMode;
	/**
	 * offset 1066
	 */
	switch_input_pin_e ignitionKeyDigitalPin;
	/**
	 * units: Hz
	 * offset 1068
	 */
	int boostPwmFrequency;
	/**
	 * offset 1072
	 */
	launchActivationMode_e launchActivationMode;
	/**
	 * offset 1073
	 */
	antiLagActivationMode_e antiLagActivationMode;
	/**
	 * offset 1074
	 */
	cranking_condition_e crankingCondition;
	/**
	 * TPS history window for additive AE. The detector selects an adjacent-sample step within this window. A longer window keeps an older step eligible longer. Zero disables additive AE. MAP Prediction derives its history from the duration curve. Lua ignores this setting.
	 * units: sec
	 * offset 1075
	 */
	scaled_channel<uint8_t, 20, 1> tpsAccelLookback;
	/**
	 * Deceleration is detected when the largest signed TPS change between adjacent samples in the history is below the negative of this threshold. Units are TPS percentage points per sample (50 ms). A zero or positive change elsewhere in the history can mask a throttle-closing step.
	 * units: %/sample
	 * offset 1076
	 */
	float tpsDecelEnleanmentThreshold;
	/**
	 * Scale fuel reduction from the selected TPS closing step in additive modes. Larger values increase reduction. RPM and flex multipliers also apply. Fractional-pump processing can suppress the reduction. This setting is independent of DFCO and ignored by MAP Prediction and Lua.
	 * units: coeff
	 * offset 1080
	 */
	float tpsDecelEnleanmentMultiplier;
	/**
	 * Select transient enrichment strategy. MS Adder uses milliseconds. Percent Adder uses fractions. MAP Prediction corrects Speed Density MAP. Lua supplies extra g/cylinder/cycle with setAccelEnrichment(grams), refreshed before 200 ms. Wall wetting is independent.
	 * offset 1084
	 */
	accel_enrichment_mode_e accelEnrichmentMode;
	/**
	 * Pause closed loop fueling after deceleration fuel cut occurs. Set this to a little longer than however long is required for normal fueling behavior to resume after fuel cut.
	 * units: sec
	 * offset 1085
	 */
	scaled_channel<uint8_t, 10, 1> noFuelTrimAfterDfcoTime;
	/**
	 * Pause closed loop fueling after acceleration fuel occurs. Set this to a little longer than however long is required for normal fueling behavior to resume after fuel accel.
	 * units: sec
	 * offset 1086
	 */
	scaled_channel<uint8_t, 10, 1> noFuelTrimAfterAccelTime;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1087
	 */
	uint8_t alignmentFill_at_1087[1] = {};
	/**
	 * Launch disabled above this speed if setting is above zero
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 1088
	 */
	int launchSpeedThreshold;
	/**
	 * The RPM window before the Launch RPM where launch control strategies (like retard/cut) begin to activate. For example, if Launch RPM is 4000 and Window is 500, activation starts at 3500 RPM.
	 * units: RPM
	 * offset 1092
	 */
	int launchRpmWindow;
	/**
	 * units: ms
	 * offset 1096
	 */
	float triggerEventsTimeoutMs;
	/**
	 * A higher alpha (closer to 1) means the EMA reacts more quickly to changes in the data.
	 * '100%' means no filtering, 98% would be some filtering.
	 * units: percent
	 * offset 1100
	 */
	float ppsExpAverageAlpha;
	/**
	 * A higher alpha (closer to 1) means the EMA reacts more quickly to changes in the data.
	 * '1' means no filtering, 0.98 would be some filtering.
	 * offset 1104
	 */
	float mapExpAverageAlpha;
	/**
	 * offset 1108
	 */
	float magicNumberAvailableForDevTricks;
	/**
	 * offset 1112
	 */
	float turbochargerFilter;
	/**
	 * offset 1116
	 */
	int launchTpsThreshold;
	/**
	 * offset 1120
	 */
	float launchActivateDelay;
	/**
	 * offset 1124
	 */
	stft_s stft;
	/**
	 * offset 1152
	 */
	ltft_s ltft;
	/**
	 * offset 1168
	 */
	dc_io stepperDcIo[DC_PER_STEPPER] = {};
	/**
	 * For example, BMW, GM or Chevrolet
	 * REQUIRED for rusEFI Online
	 * offset 1184
	 */
	vehicle_info_t engineMake;
	/**
	 * For example, LS1 or NB2
	 * REQUIRED for rusEFI Online
	 * offset 1216
	 */
	vehicle_info_t engineCode;
	/**
	 * For example, Hunchback or Orange Miata
	 * Vehicle name has to be unique between your vehicles.
	 * REQUIRED for rusEFI Online
	 * offset 1248
	 */
	vehicle_info_t vehicleName;
	/**
	 * offset 1280
	 */
	output_pin_e tcu_solenoid[TCU_SOLENOID_COUNT] = {};
	/**
	 * offset 1292
	 */
	dc_function_e etbFunctions[ETB_COUNT] = {};
	/**
	 * offset 1294
	 */
	spi_device_e drv8860spiDevice;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1295
	 */
	uint8_t alignmentFill_at_1295[1] = {};
	/**
	 * offset 1296
	 */
	Gpio drv8860_cs;
	/**
	 * offset 1298
	 */
	pin_output_mode_e drv8860_csPinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1299
	 */
	uint8_t alignmentFill_at_1299[1] = {};
	/**
	 * offset 1300
	 */
	Gpio drv8860_miso;
	/**
	 * offset 1302
	 */
	output_pin_e luaOutputPins[LUA_PWM_COUNT] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1318
	 */
	uint8_t alignmentFill_at_1318[2] = {};
	/**
	 * Angle between cam sensor and VVT zero position
	 * units: value
	 * offset 1320
	 */
	float vvtOffsets[CAM_INPUTS_COUNT] = {};
	/**
	 * offset 1336
	 */
	vr_threshold_s vrThreshold[VR_THRESHOLD_COUNT] = {};
	/**
	 * Closed voltage for secondary throttle position sensor
	 * offset 1368
	 */
	tps_limit_t tps2SecondaryMin;
	/**
	 * Fully opened voltage for secondary throttle position sensor
	 * offset 1370
	 */
	tps_limit_t tps2SecondaryMax;
	/**
	 * Select which bus the wideband controller is attached to.
	offset 1372 bit 0 */
	bool widebandOnSecondBus : 1 {};
	/**
	 * Enables lambda sensor closed loop feedback for fuelling.
	offset 1372 bit 1 */
	bool fuelClosedLoopCorrectionEnabled : 1 {};
	/**
	 * Write SD card log even when powered by USB
	offset 1372 bit 2 */
	bool alwaysWriteSdCard : 1 {};
	/**
	 * Second harmonic (aka double) is usually quieter background noise
	offset 1372 bit 3 */
	bool knockDetectionUseDoubleFrequency : 1 {};
	/**
	 * Unlocking only via rusEFI console. Use 'reset to default firmware' if pincode is lost.
	offset 1372 bit 4 */
	bool yesUnderstandLocking : 1 {};
	/**
	 * Sometimes we have a performance issue while printing error
	offset 1372 bit 5 */
	bool silentTriggerError : 1 {};
	/**
	offset 1372 bit 6 */
	bool useLinearCltSensor : 1 {};
	/**
	offset 1372 bit 7 */
	bool canReadEnabled : 1 {};
	/**
	 * See also can1ListenMode
	offset 1372 bit 8 */
	bool canWriteEnabled : 1 {};
	/**
	offset 1372 bit 9 */
	bool useLinearIatSensor : 1 {};
	/**
	offset 1372 bit 10 */
	bool enableOilPressureProtect : 1 {};
	/**
	 * Treat milliseconds value as duty cycle value, i.e. 0.5ms would become 50%
	offset 1372 bit 11 */
	bool tachPulseDurationAsDutyCycle : 1 {};
	/**
	 * This enables smart alternator control and activates the extra alternator settings.
	offset 1372 bit 12 */
	bool isAlternatorControlEnabled : 1 {};
	/**
	 * https://wiki.rusefi.com/Trigger-Configuration-Guide
	 * This setting flips the signal from the primary engine speed sensor.
	offset 1372 bit 13 */
	bool invertPrimaryTriggerSignal : 1 {};
	/**
	 * https://wiki.rusefi.com/Trigger-Configuration-Guide
	 * This setting flips the signal from the secondary engine speed sensor.
	offset 1372 bit 14 */
	bool invertSecondaryTriggerSignal : 1 {};
	/**
	 * When enabled, this option cuts the fuel supply when the RPM limit is reached. Cutting fuel provides a smoother limiting action; however, it may lead to slightly higher combustion chamber temperatures since unburned fuel is not present to cool the combustion process.
	offset 1372 bit 15 */
	bool cutFuelOnHardLimit : 1 {};
	/**
	 * When selected, this option cuts the spark to limit RPM. Cutting spark can produce flames from the exhaust due to unburned fuel igniting in the exhaust system. Additionally, this unburned fuel can help cool the combustion chamber, which may be beneficial in high-performance applications.
	 * Be careful enabling this: some engines are known to self-disassemble their valvetrain with a spark cut. Fuel cut is much safer.
	offset 1372 bit 16 */
	bool cutSparkOnHardLimit : 1 {};
	/**
	offset 1372 bit 17 */
	bool launchFuelCutEnable : 1 {};
	/**
	 * Enables or disables ignition/spark cut during launch control.
	offset 1372 bit 18 */
	bool launchSparkCutEnable : 1 {};
	/**
	offset 1372 bit 19 */
	bool torqueReductionEnabled : 1 {};
	/**
	 * When we sync cam sensor is that first or second full engine revolution of the four stroke cycle?
	offset 1372 bit 20 */
	bool camSyncOnSecondCrankRevolution : 1 {};
	/**
	offset 1372 bit 21 */
	bool limitTorqueReductionTime : 1 {};
	/**
	 * Are you a developer troubleshooting TS over CAN ISO/TP?
	offset 1372 bit 22 */
	bool verboseIsoTp : 1 {};
	/**
	 * In this mode only trigger events go into engine sniffer and not coils/injectors etc
	offset 1372 bit 23 */
	bool engineSnifferFocusOnInputs : 1 {};
	/**
	offset 1372 bit 24 */
	bool twoStroke : 1 {};
	/**
	 * Where is your primary skipped wheel located?
	offset 1372 bit 25 */
	bool skippedWheelOnCam : 1 {};
	/**
	 * Manual uses the configured shift trigger. Automatic uses torque reduction requests from the Purple 8HP gateway and the spark efficiency curves.
	offset 1372 bit 26 */
	bool torqueReductionAutomatic : 1 {};
	/**
	offset 1372 bit 27 */
	bool unusedBit_513_27 : 1 {};
	/**
	offset 1372 bit 28 */
	bool unusedBit_513_28 : 1 {};
	/**
	offset 1372 bit 29 */
	bool unusedBit_513_29 : 1 {};
	/**
	offset 1372 bit 30 */
	bool unusedBit_513_30 : 1 {};
	/**
	offset 1372 bit 31 */
	bool unusedBit_513_31 : 1 {};
	/**
	 * A/C button input
	 * offset 1376
	 */
	switch_input_pin_e acSwitch;
	/**
	 * offset 1378
	 */
	adc_channel_e vRefAdcChannel;
	/**
	 * Expected neutral position
	 * units: %
	 * offset 1379
	 */
	uint8_t etbNeutralPosition;
	/**
	 * See also idleRpmPid
	 * offset 1380
	 */
	idle_mode_e idleMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1381
	 */
	uint8_t alignmentFill_at_1381[3] = {};
	/**
	offset 1384 bit 0 */
	bool isInjectionEnabled : 1 {};
	/**
	offset 1384 bit 1 */
	bool isIgnitionEnabled : 1 {};
	/**
	 * When enabled if TPS is held above 95% no fuel is injected while cranking to clear excess fuel from the cylinders.
	offset 1384 bit 2 */
	bool isCylinderCleanupEnabled : 1 {};
	/**
	 * Should we use tables to vary tau/beta based on CLT/MAP, or just with fixed values?
	offset 1384 bit 3 */
	bool complexWallModel : 1 {};
	/**
	 * RPM is measured based on last 720 degrees while instant RPM is measured based on the last 90 degrees of crank revolution
	offset 1384 bit 4 */
	bool alwaysInstantRpm : 1 {};
	/**
	offset 1384 bit 5 */
	bool isMapAveragingEnabled : 1 {};
	/**
	 * This activates a separate ignition timing table for idle conditions, this can help idle stability by using ignition retard and advance either side of the desired idle speed. Extra advance at low idle speeds will prevent stalling and extra retard at high idle speeds can help reduce engine power and slow the idle speed.
	offset 1384 bit 6 */
	bool useSeparateAdvanceForIdle : 1 {};
	/**
	offset 1384 bit 7 */
	bool isWaveAnalyzerEnabled : 1 {};
	/**
	 * This activates a separate fuel table for Idle, this allows fine tuning of the idle fuelling.
	offset 1384 bit 8 */
	bool useSeparateVeForIdle : 1 {};
	/**
	 * Verbose info in console below engineSnifferRpmThreshold
	offset 1384 bit 9 */
	bool verboseTriggerSynchDetails : 1 {};
	/**
	offset 1384 bit 10 */
	bool hondaK : 1 {};
	/**
	 * This is needed if your coils are individually wired (COP) and you wish to use batch ignition (Wasted Spark).
	offset 1384 bit 11 */
	bool twoWireBatchIgnition : 1 {};
	/**
	 * Read MAP sensor on ECU start-up to use as baro value.
	offset 1384 bit 12 */
	bool useFixedBaroCorrFromMap : 1 {};
	/**
	 * In Constant mode, timing is automatically tapered to running as RPM increases.
	 * In Table mode, the "Cranking ignition advance" table is used directly.
	offset 1384 bit 13 */
	bool useSeparateAdvanceForCranking : 1 {};
	/**
	 * This enables the various ignition corrections during cranking (IAT, CLT and PID idle).
	 * You probably don't need this.
	offset 1384 bit 14 */
	bool useAdvanceCorrectionsForCranking : 1 {};
	/**
	 * Enable flex-fuel compensation for engine start. When on (and a flex fuel sensor is present) the cranking coolant multiplier and the priming pulse mass each come from a 2D table over coolant and ethanol % (crankingFuelFlexTable / primeFlexTable, 4-row ethanol axis) instead of their 1D coolant curves. When off, the 1D curves (crankingFuelCoef / primeValues) are used.
	offset 1384 bit 15 */
	bool flexCranking : 1 {};
	/**
	 * Shared CLT/ethanol compensation for additive TPS AE and wall-film tau/beta. AE multiplier applies only to MS/Percent Adder. tau/beta apply in every AE strategy and Basic/Advanced. Requires a registered ethanol sensor. Does not control base stoichiometry, cranking or priming.
	offset 1384 bit 16 */
	bool flexFuelTransientComp : 1 {};
	/**
	 * This flag allows to use a special 'PID Multiplier' table (0.0-1.0) to compensate for nonlinear nature of IAC-RPM controller
	offset 1384 bit 17 */
	bool useIacPidMultTable : 1 {};
	/**
	offset 1384 bit 18 */
	bool isBoostControlEnabled : 1 {};
	/**
	 * Gradually interpolates the ignition timing from the base timing table value down to the target "Absolute Timing at Launch" value, starting from the beginning of the launch window.
	offset 1384 bit 19 */
	bool launchSmoothRetard : 1 {};
	/**
	 * Some engines are OK running semi-random sequential while other engine require phase synchronization
	offset 1384 bit 20 */
	bool isPhaseSyncRequiredForIgnition : 1 {};
	/**
	 * If enabled, use a curve for RPM limit (based on coolant temperature) instead of a constant value.
	offset 1384 bit 21 */
	bool useCltBasedRpmLimit : 1 {};
	/**
	 * If enabled, don't wait for engine start to heat O2 sensors.
	 * WARNING: this will reduce the life of your sensor, as condensation in the exhaust from a cold start can crack the sensing element.
	offset 1384 bit 22 */
	bool forceO2Heating : 1 {};
	/**
	 * If increased VVT duty cycle increases the indicated VVT angle, set this to 'advance'. If it decreases, set this to 'retard'. Most intake cams use 'advance', and most exhaust cams use 'retard'.
	offset 1384 bit 23 */
	bool invertVvtControlIntake : 1 {};
	/**
	 * If increased VVT duty cycle increases the indicated VVT angle, set this to 'advance'. If it decreases, set this to 'retard'. Most intake cams use 'advance', and most exhaust cams use 'retard'.
	offset 1384 bit 24 */
	bool invertVvtControlExhaust : 1 {};
	/**
	offset 1384 bit 25 */
	bool useBiQuadOnAuxSpeedSensors : 1 {};
	/**
	offset 1384 bit 26 */
	bool stepper_dc_use_two_wires : 1 {};
	/**
	offset 1384 bit 27 */
	bool watchOutForLinearTime : 1 {};
	/**
	 * Only write the SD log while trigger conditions are met (start/stop). Off = always log, the current behavior.
	offset 1384 bit 28 */
	bool sdCardConditionalLogging : 1 {};
	/**
	 * Compensated MAP: in Speed Density mode, normalize MAP by barometric pressure before it is used as a table load axis.
	 * MAP_ref = MAP / (baro / 101.325 kPa) feeds the VE lookup and the fuel/spark load axes, so the same table cells are hit regardless of altitude (WOT reads ~100 kPa at any elevation).
	 * The physical air mass calculation still uses actual MAP. Requires a barometric pressure sensor; without a valid baro reading no compensation is applied.
	 * Works together with the Barometric pressure correction table, which serves a different goal: this setting keeps table lookups stable across altitude, while the baro table multiplies fueling for exhaust-side scavenging effects. Either or both can be used.
	offset 1384 bit 29 */
	bool useCompensatedMap : 1 {};
	/**
	offset 1384 bit 30 */
	bool unusedBit_553_30 : 1 {};
	/**
	offset 1384 bit 31 */
	bool unusedBit_553_31 : 1 {};
	/**
	 * Start logging at/above this RPM
	 * units: rpm
	 * offset 1388
	 */
	uint16_t sdLogStartRpm;
	/**
	 * Stop logging below this RPM. Set below 'start' for hysteresis
	 * units: rpm
	 * offset 1390
	 */
	uint16_t sdLogStopRpm;
	/**
	 * Keep logging this many seconds after RPM drops below the stop threshold
	 * units: sec
	 * offset 1392
	 */
	uint8_t sdLogStopDelay;
	/**
	 * Also require TPS at/above this to start logging (0 = ignore)
	 * units: %
	 * offset 1393
	 */
	uint8_t sdLogMinTps;
	/**
	 * Also require MAP at/above this to start logging (0 = ignore)
	 * units: kPa
	 * offset 1394
	 */
	uint16_t sdLogMinMap;
	/**
	 * Also require vehicle speed at/above this to start logging (0 = ignore)
	 * units: kph
	 * offset 1396
	 */
	uint8_t sdLogMinVss;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1397
	 */
	uint8_t alignmentFill_at_1397[1] = {};
	/**
	 * Optional toggle button to start/stop logging (press on, press off)
	 * offset 1398
	 */
	switch_input_pin_e sdLogTriggerPin;
	/**
	 * offset 1400
	 */
	pin_input_mode_e sdLogTriggerPinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1401
	 */
	uint8_t alignmentFill_at_1401[3] = {};
	/**
	 * units: count
	 * offset 1404
	 */
	uint32_t engineChartSize;
	/**
	 * units: mult
	 * offset 1408
	 */
	float turboSpeedSensorMultiplier;
	/**
	 * Idle target speed when A/C is enabled. Some cars need the extra speed to keep the AC efficient while idling.
	 * units: RPM
	 * offset 1412
	 */
	int16_t acIdleRpmTarget;
	/**
	 * units: seconds
	 * offset 1414
	 */
	int16_t warningPeriod;
	/**
	 * units: angle
	 * offset 1416
	 */
	float knockDetectionWindowStart;
	/**
	 * units: ms
	 * offset 1420
	 */
	float idleStepperReactionTime;
	/**
	 * units: count
	 * offset 1424
	 */
	int idleStepperTotalSteps;
	/**
	 * Pedal position to realize that we need to reduce torque when the trigger pin is triggered
	 * offset 1428
	 */
	int torqueReductionArmingApp;
	/**
	 * Reference Torque value
	 * units: Nm
	 * offset 1432
	 */
	float referenceTorqueForGenerator;
	/**
	 * kPa/psi value at which Reference Torque is archived
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 1436
	 */
	float referenceMapForGenerator;
	/**
	 * offset 1440
	 */
	float referenceVeForGenerator;
	/**
	 * Duration in ms or duty cycle depending on selected mode
	 * offset 1444
	 */
	float tachPulseDuractionMs;
	/**
	 * Evaporation time constant for the Basic fuel-film model, in seconds. Higher values make the film respond more slowly. This is an exponential time constant, not the time for all deposited fuel to evaporate. Effective values below 0.01 bypass compensation.
	 * units: Seconds
	 * offset 1448
	 */
	float wwaeTau;
	/**
	 * offset 1452
	 */
	pid_s alternatorControl;
	/**
	 * offset 1472
	 */
	pid_s etb;
	/**
	 * RPM range above upper limit for extra air taper
	 * units: RPM
	 * offset 1492
	 */
	int16_t airTaperRpmRange;
	/**
	 * offset 1494
	 */
	brain_input_pin_e turboSpeedSensorInputPin;
	/**
	 * Closed voltage for primary throttle position sensor
	 * offset 1496
	 */
	tps_limit_t tps2Min;
	/**
	 * Fully opened voltage for primary throttle position sensor
	 * offset 1498
	 */
	tps_limit_t tps2Max;
	/**
	 * See also startStopButtonPin
	 * offset 1500
	 */
	output_pin_e starterControlPin;
	/**
	 * offset 1502
	 */
	pin_input_mode_e startStopButtonMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1503
	 */
	uint8_t alignmentFill_at_1503[1] = {};
	/**
	 * offset 1504
	 */
	Gpio mc33816_flag0;
	/**
	 * offset 1506
	 */
	scaled_channel<uint16_t, 1000, 1> tachPulsePerRev;
	/**
	 * kPa/psi value which is too low to be true
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 1508
	 */
	float mapErrorDetectionTooLow;
	/**
	 * kPa/psi value which is too high to be true
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 1512
	 */
	float mapErrorDetectionTooHigh;
	/**
	 * How long to wait for the spark to fire before recharging the coil for another spark.
	 * units: ms
	 * offset 1516
	 */
	scaled_channel<uint16_t, 1000, 1> multisparkSparkDuration;
	/**
	 * This sets the dwell time for subsequent sparks. The main spark's dwell is set by the dwell table.
	 * units: ms
	 * offset 1518
	 */
	scaled_channel<uint16_t, 1000, 1> multisparkDwell;
	/**
	 * See cltIdleRpmBins
	 * offset 1520
	 */
	pid_s idleRpmPid;
	/**
	 * Fraction of injected fuel deposited on the wall in the Basic model. 0.20 represents 20%. Larger values increase modeled deposition. Effective values below 0.01 bypass compensation. Downstream controller limits still apply.
	 * units: Fraction
	 * offset 1540
	 */
	float wwaeBeta;
	/**
	 * See also EFI_CONSOLE_RX_BRAIN_PIN
	 * offset 1544
	 */
	Gpio binarySerialTxPin;
	/**
	 * offset 1546
	 */
	Gpio binarySerialRxPin;
	/**
	 * offset 1548
	 */
	Gpio auxValves[AUX_DIGITAL_VALVE_COUNT] = {};
	/**
	 * offset 1552
	 */
	switch_input_pin_e tcuUpshiftButtonPin;
	/**
	 * offset 1554
	 */
	switch_input_pin_e tcuDownshiftButtonPin;
	/**
	 * units: volts
	 * offset 1556
	 */
	float throttlePedalUpVoltage;
	/**
	 * Pedal in the floor
	 * units: volts
	 * offset 1560
	 */
	float throttlePedalWOTVoltage;
	/**
	 * on IGN voltage detection turn fuel pump on to build fuel pressure
	 * units: seconds
	 * offset 1564
	 */
	int16_t startUpFuelPumpDuration;
	/**
	 * larger value = larger intake manifold volume
	 * offset 1566
	 */
	uint16_t mafFilterParameter;
	/**
	 * If the RPM closer to target than this value, disable closed loop idle correction to prevent oscillation
	 * units: RPM
	 * offset 1568
	 */
	int16_t idlePidRpmDeadZone;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1570
	 */
	uint8_t alignmentFill_at_1570[2] = {};
	/**
	 * See Over/Undervoltage Shutdown/Retry bit in documentation
	offset 1572 bit 0 */
	bool mc33810DisableRecoveryMode : 1 {};
	/**
	offset 1572 bit 1 */
	bool mc33810Gpgd0Mode : 1 {};
	/**
	offset 1572 bit 2 */
	bool mc33810Gpgd1Mode : 1 {};
	/**
	offset 1572 bit 3 */
	bool mc33810Gpgd2Mode : 1 {};
	/**
	offset 1572 bit 4 */
	bool mc33810Gpgd3Mode : 1 {};
	/**
	 * Send out board verbose statistics. Base CANID 0x770000
	offset 1572 bit 5 */
	bool enableExtendedCanBroadcast : 1 {};
	/**
	 * global_can_data performance hack
	offset 1572 bit 6 */
	bool luaCanRxWorkaround : 1 {};
	/**
	offset 1572 bit 7 */
	bool flexSensorInverted : 1 {};
	/**
	offset 1572 bit 8 */
	bool useHardSkipInTraction : 1 {};
	/**
	 * Use Aux Speed 1 as one of speeds for wheel slip ratio?
	offset 1572 bit 9 */
	bool useAuxSpeedForSlipRatio : 1 {};
	/**
	 * VSS and Aux Speed 1 or Aux Speed 1 with Aux Speed 2?
	offset 1572 bit 10 */
	bool useVssAsSecondWheelSpeed : 1 {};
	/**
	offset 1572 bit 11 */
	bool is_enabled_spi_5 : 1 {};
	/**
	offset 1572 bit 12 */
	bool is_enabled_spi_6 : 1 {};
	/**
	 * AEM X-Series EGT gauge kit or rusEFI EGT sensor from Wideband controller
	offset 1572 bit 13 */
	bool enableAemXSeriesEgt : 1 {};
	/**
	offset 1572 bit 14 */
	bool startRequestPinInverted : 1 {};
	/**
	offset 1572 bit 15 */
	bool tcu_rangeSensorPulldown : 1 {};
	/**
	offset 1572 bit 16 */
	bool devBit01 : 1 {};
	/**
	offset 1572 bit 17 */
	bool devBit0 : 1 {};
	/**
	offset 1572 bit 18 */
	bool devBit1 : 1 {};
	/**
	offset 1572 bit 19 */
	bool devBit2 : 1 {};
	/**
	offset 1572 bit 20 */
	bool devBit3 : 1 {};
	/**
	offset 1572 bit 21 */
	bool devBit4 : 1 {};
	/**
	offset 1572 bit 22 */
	bool devBit5 : 1 {};
	/**
	offset 1572 bit 23 */
	bool devBit6 : 1 {};
	/**
	offset 1572 bit 24 */
	bool devBit7 : 1 {};
	/**
	offset 1572 bit 25 */
	bool invertExhaustCamVVTSignal : 1 {};
	/**
	 * "Available via TS Plugin see https://rusefi.com/s/knock"
	offset 1572 bit 26 */
	bool enableKnockSpectrogram : 1 {};
	/**
	offset 1572 bit 27 */
	bool enableKnockSpectrogramFilter : 1 {};
	/**
	offset 1572 bit 28 */
	bool unusedBit_634_28 : 1 {};
	/**
	offset 1572 bit 29 */
	bool unusedBit_634_29 : 1 {};
	/**
	offset 1572 bit 30 */
	bool unusedBit_634_30 : 1 {};
	/**
	offset 1572 bit 31 */
	bool unusedBit_634_31 : 1 {};
	/**
	 * This value is an added for base idle value. Idle Value added when coasting and transitioning into idle.
	 * units: percent
	 * offset 1576
	 */
	int16_t iacByTpsTaper;
	/**
	 * offset 1578
	 */
	Gpio accelerometerCsPin;
	/**
	 * Below this speed, disable DFCO. Use this to prevent jerkiness from fuel enable/disable in low gears.
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 1580
	 */
	uint8_t coastingFuelCutVssLow;
	/**
	 * Above this speed, allow DFCO. Use this to prevent jerkiness from fuel enable/disable in low gears.
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 1581
	 */
	uint8_t coastingFuelCutVssHigh;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1582
	 */
	uint8_t alignmentFill_at_1582[2] = {};
	/**
	 * Acceleration is detected when the largest signed TPS change between adjacent samples in the history exceeds this threshold. Units are TPS percentage points per sample (50 ms), not percent per second or total change over the lookback window. A change from 10% to 20% is 10 percentage points.
	 * units: %/sample
	 * offset 1584
	 */
	float tpsAccelEnrichmentThreshold;
	/**
	 * offset 1588
	 */
	brain_input_pin_e auxSpeedSensorInputPin[AUX_SPEED_SENSOR_COUNT] = {};
	/**
	 * offset 1592
	 */
	uint8_t totalGearsCount;
	/**
	 * Selects which point of the nominal injector pulse follows the Injection Timing table: End, Start, or Center.
	 * Table angles are crank degrees relative to each cylinder's compression TDC. Negative = before TDC, positive = after TDC.
	 * End/Center modes advance the start by the full/half pulse duration. See Injection Timing table help for examples.
	 * offset 1593
	 */
	InjectionTimingMode injectionTimingMode;
	/**
	 * See http://rusefi.com/s/debugmode
	 * offset 1594
	 */
	debug_mode_e debugMode;
	/**
	 * Additional idle % when fan #1 is active
	 * units: %
	 * offset 1595
	 */
	uint8_t fan1ExtraIdle;
	/**
	 * Band rate for primary TTL
	 * units: BPs
	 * offset 1596
	 */
	uint32_t uartConsoleSerialSpeed;
	/**
	 * units: volts
	 * offset 1600
	 */
	float throttlePedalSecondaryUpVoltage;
	/**
	 * Pedal in the floor
	 * units: volts
	 * offset 1604
	 */
	float throttlePedalSecondaryWOTVoltage;
	/**
	 * offset 1608
	 */
	can_baudrate_e canBaudRate;
	/**
	 * Override the Y axis (load) value used for the VE table.
	 * Advanced users only: If you aren't sure you need this, you probably don't need this.
	 * offset 1609
	 */
	ve_override_e veOverrideMode;
	/**
	 * offset 1610
	 */
	can_baudrate_e can2BaudRate;
	/**
	 * Override the Y axis (load) value used for the AFR table.
	 * Advanced users only: If you aren't sure you need this, you probably don't need this.
	 * offset 1611
	 */
	load_override_e afrOverrideMode;
	/**
	 * units: A
	 * offset 1612
	 */
	scaled_channel<uint8_t, 10, 1> mc33_hpfp_i_peak;
	/**
	 * units: A
	 * offset 1613
	 */
	scaled_channel<uint8_t, 10, 1> mc33_hpfp_i_hold;
	/**
	 * How long to deactivate power when hold current is reached before applying power again
	 * units: us
	 * offset 1614
	 */
	uint8_t mc33_hpfp_i_hold_off;
	/**
	 * Maximum amount of time the solenoid can be active before assuming a programming error
	 * units: ms
	 * offset 1615
	 */
	uint8_t mc33_hpfp_max_hold;
	/**
	 * Enable if DC-motor driver (H-bridge) inverts the signals (eg. RZ7899 on Hellen boards)
	offset 1616 bit 0 */
	bool stepperDcInvertedPins : 1 {};
	/**
	 * Select whether to configure injector flow in volumetric flow (default, cc/min) or mass flow (g/s).
	offset 1616 bit 1 */
	bool injectorFlowAsMassFlow : 1 {};
	/**
	offset 1616 bit 2 */
	bool kLineDoHondaSend : 1 {};
	/**
	 * ListenMode is about acknowledging CAN traffic on the protocol level. Different from canWriteEnabled
	offset 1616 bit 3 */
	bool can1ListenMode : 1 {};
	/**
	offset 1616 bit 4 */
	bool can2ListenMode : 1 {};
	/**
	offset 1616 bit 5 */
	bool unusedBit_665_5 : 1 {};
	/**
	offset 1616 bit 6 */
	bool unusedBit_665_6 : 1 {};
	/**
	offset 1616 bit 7 */
	bool unusedBit_665_7 : 1 {};
	/**
	offset 1616 bit 8 */
	bool unusedBit_665_8 : 1 {};
	/**
	offset 1616 bit 9 */
	bool unusedBit_665_9 : 1 {};
	/**
	offset 1616 bit 10 */
	bool unusedBit_665_10 : 1 {};
	/**
	offset 1616 bit 11 */
	bool unusedBit_665_11 : 1 {};
	/**
	offset 1616 bit 12 */
	bool unusedBit_665_12 : 1 {};
	/**
	offset 1616 bit 13 */
	bool unusedBit_665_13 : 1 {};
	/**
	offset 1616 bit 14 */
	bool unusedBit_665_14 : 1 {};
	/**
	offset 1616 bit 15 */
	bool unusedBit_665_15 : 1 {};
	/**
	offset 1616 bit 16 */
	bool unusedBit_665_16 : 1 {};
	/**
	offset 1616 bit 17 */
	bool unusedBit_665_17 : 1 {};
	/**
	offset 1616 bit 18 */
	bool unusedBit_665_18 : 1 {};
	/**
	offset 1616 bit 19 */
	bool unusedBit_665_19 : 1 {};
	/**
	offset 1616 bit 20 */
	bool unusedBit_665_20 : 1 {};
	/**
	offset 1616 bit 21 */
	bool unusedBit_665_21 : 1 {};
	/**
	offset 1616 bit 22 */
	bool unusedBit_665_22 : 1 {};
	/**
	offset 1616 bit 23 */
	bool unusedBit_665_23 : 1 {};
	/**
	offset 1616 bit 24 */
	bool unusedBit_665_24 : 1 {};
	/**
	offset 1616 bit 25 */
	bool unusedBit_665_25 : 1 {};
	/**
	offset 1616 bit 26 */
	bool unusedBit_665_26 : 1 {};
	/**
	offset 1616 bit 27 */
	bool unusedBit_665_27 : 1 {};
	/**
	offset 1616 bit 28 */
	bool unusedBit_665_28 : 1 {};
	/**
	offset 1616 bit 29 */
	bool unusedBit_665_29 : 1 {};
	/**
	offset 1616 bit 30 */
	bool unusedBit_665_30 : 1 {};
	/**
	offset 1616 bit 31 */
	bool unusedBit_665_31 : 1 {};
	/**
	 * Angle of tooth detection within engine phase cycle
	 * units: angle
	 * offset 1620
	 */
	uint16_t camDecoder2jzPosition;
	/**
	 * offset 1622
	 */
	mc33810maxDwellTimer_e mc33810maxDwellTimer;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1623
	 */
	uint8_t alignmentFill_at_1623[1] = {};
	/**
	 * Duration of each test pulse
	 * units: ms
	 * offset 1624
	 */
	scaled_channel<uint16_t, 100, 1> benchTestOnTime;
	/**
	 * units: %
	 * offset 1626
	 */
	uint8_t lambdaProtectionRestoreTps;
	/**
	 * units: %
	 * offset 1627
	 */
	scaled_channel<uint8_t, 1, 10> lambdaProtectionRestoreLoad;
	/**
	 * offset 1628
	 */
	pin_input_mode_e launchActivatePinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1629
	 */
	uint8_t alignmentFill_at_1629[1] = {};
	/**
	 * offset 1630
	 */
	Gpio can2TxPin;
	/**
	 * offset 1632
	 */
	Gpio can2RxPin;
	/**
	 * offset 1634
	 */
	pin_output_mode_e starterControlPinMode;
	/**
	 * offset 1635
	 */
	adc_channel_e wastegatePositionSensor;
	/**
	 * Override the Y axis (load) value used for the ignition table.
	 * Advanced users only: If you aren't sure you need this, you probably don't need this.
	 * offset 1636
	 */
	load_override_e ignOverrideMode;
	/**
	 * Select which fuel pressure sensor measures the pressure of the fuel at your injectors.
	 * offset 1637
	 */
	injector_pressure_type_e injectorPressureType;
	/**
	 * offset 1638
	 */
	output_pin_e hpfpValvePin;
	/**
	 * offset 1640
	 */
	pin_output_mode_e hpfpValvePinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1641
	 */
	uint8_t alignmentFill_at_1641[3] = {};
	/**
	 * Specifies the boost pressure allowed before triggering a cut. Setting this to 0 will DISABLE overboost cut.
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 1644
	 */
	float boostCutPressure;
	/**
	 * units: kg/h
	 * offset 1648
	 */
	scaled_channel<uint8_t, 1, 5> tchargeBins[16] = {};
	/**
	 * units: ratio
	 * offset 1664
	 */
	scaled_channel<uint8_t, 100, 1> tchargeValues[16] = {};
	/**
	 * Fixed timing, useful for TDC testing
	 * units: deg
	 * offset 1680
	 */
	float fixedTiming;
	/**
	 * MAP voltage for low point
	 * units: v
	 * offset 1684
	 */
	float mapLowValueVoltage;
	/**
	 * MAP voltage for low point
	 * units: v
	 * offset 1688
	 */
	float mapHighValueVoltage;
	/**
	 * EGO value correction
	 * units: value
	 * offset 1692
	 */
	float egoValueShift;
	/**
	 * VVT output solenoid pin for this cam
	 * offset 1696
	 */
	output_pin_e vvtPins[CAM_INPUTS_COUNT] = {};
	/**
	 * offset 1704
	 */
	scaled_channel<uint8_t, 200, 1> tChargeMinRpmMinTps;
	/**
	 * offset 1705
	 */
	scaled_channel<uint8_t, 200, 1> tChargeMinRpmMaxTps;
	/**
	 * offset 1706
	 */
	scaled_channel<uint8_t, 200, 1> tChargeMaxRpmMinTps;
	/**
	 * offset 1707
	 */
	scaled_channel<uint8_t, 200, 1> tChargeMaxRpmMaxTps;
	/**
	 * offset 1708
	 */
	pwm_freq_t vvtOutputFrequency;
	/**
	 * Minimim timing advance allowed. No spark on any cylinder will ever fire after this angle BTDC. For example, setting -10 here means no spark ever fires later than 10 deg ATDC. Note that this only concerns the primary spark: any trailing sparks or multispark may violate this constraint.
	 * units: deg BTDC
	 * offset 1710
	 */
	int8_t minimumIgnitionTiming;
	/**
	 * Maximum timing advance allowed. No spark on any cylinder will ever fire before this angle BTDC. For example, setting 45 here means no spark ever fires earlier than 45 deg BTDC
	 * units: deg BTDC
	 * offset 1711
	 */
	int8_t maximumIgnitionTiming;
	/**
	 * units: Hz
	 * offset 1712
	 */
	int alternatorPwmFrequency;
	/**
	 * offset 1716
	 */
	vvt_mode_e vvtMode[CAMS_PER_BANK] = {};
	/**
	 * Additional idle % when fan #2 is active
	 * units: %
	 * offset 1718
	 */
	uint8_t fan2ExtraIdle;
	/**
	 * Delay to allow fuel pressure to build before firing the priming pulse.
	 * units: sec
	 * offset 1719
	 */
	scaled_channel<uint8_t, 100, 1> primingDelay;
	/**
	 * offset 1720
	 */
	adc_channel_e auxAnalogInputs[LUA_ANALOG_INPUT_COUNT] = {};
	/**
	 * offset 1728
	 */
	output_pin_e trailingCoilPins[MAX_CYLINDER_COUNT] = {};
	/**
	 * offset 1752
	 */
	tle8888_mode_e tle8888mode;
	/**
	 * offset 1753
	 */
	pin_output_mode_e accelerometerCsPinMode;
	/**
	 * None = I have a MAP-referenced fuel pressure regulator
	 * Fixed rail pressure = I have an atmosphere-referenced fuel pressure regulator (returnless, typically)
	 * Sensed rail pressure = I have a fuel pressure sensor
	 *  HPFP fuel mass compensation = manual mode for GDI engines
	 * offset 1754
	 */
	injector_compensation_mode_e injectorCompensationMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1755
	 */
	uint8_t alignmentFill_at_1755[1] = {};
	/**
	 * This is the pressure at which your injector flow is known.
	 * For example if your injectors flow 400cc/min at 3.5 bar, enter 350kpa/50.7psi here.
	 * This is gauge pressure/in reference to atmospheric.
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 1756
	 */
	float fuelReferencePressure;
	/**
	 * offset 1760
	 */
	ThermistorConf auxTempSensor1;
	/**
	 * offset 1792
	 */
	ThermistorConf auxTempSensor2;
	/**
	 * units: Deg
	 * offset 1824
	 */
	int16_t knockSamplingDuration;
	/**
	 * units: Hz
	 * offset 1826
	 */
	int16_t etbFreq;
	/**
	 * offset 1828
	 */
	pid_s etbWastegatePid;
	/**
	 * For micro-stepping, make sure that PWM frequency (etbFreq) is high enough
	 * offset 1848
	 */
	stepper_num_micro_steps_e stepperNumMicroSteps;
	/**
	 * Use to limit the current when the stepper motor is idle, not moving (100% = no limit)
	 * units: %
	 * offset 1849
	 */
	uint8_t stepperMinDutyCycle;
	/**
	 * Use to limit the max.current through the stepper motor (100% = no limit)
	 * units: %
	 * offset 1850
	 */
	uint8_t stepperMaxDutyCycle;
	/**
	 * offset 1851
	 */
	spi_device_e sdCardSpiDevice;
	/**
	 * per-cylinder ignition and fueling timing correction for uneven engines
	 * units: deg
	 * offset 1852
	 */
	angle_t timing_offset_cylinder[MAX_CYLINDER_COUNT] = {};
	/**
	 * units: seconds
	 * offset 1900
	 */
	float idlePidActivationTime;
	/**
	 * Minimum coolant temperature to activate VVT
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 1904
	 */
	int16_t vvtControlMinClt;
	/**
	 * offset 1906
	 */
	pin_mode_e spi1SckMode;
	/**
	 * Modes count be used for 3v<>5v integration using pull-ups/pull-downs etc.
	 * offset 1907
	 */
	pin_mode_e spi1MosiMode;
	/**
	 * offset 1908
	 */
	pin_mode_e spi1MisoMode;
	/**
	 * offset 1909
	 */
	pin_mode_e spi2SckMode;
	/**
	 * offset 1910
	 */
	pin_mode_e spi2MosiMode;
	/**
	 * offset 1911
	 */
	pin_mode_e spi2MisoMode;
	/**
	 * offset 1912
	 */
	pin_mode_e spi3SckMode;
	/**
	 * offset 1913
	 */
	pin_mode_e spi3MosiMode;
	/**
	 * offset 1914
	 */
	pin_mode_e spi3MisoMode;
	/**
	 * offset 1915
	 */
	pin_output_mode_e stepperEnablePinMode;
	/**
	 * ResetB
	 * offset 1916
	 */
	Gpio mc33816_rstb;
	/**
	 * offset 1918
	 */
	Gpio mc33816_driven;
	/**
	 * Brake pedal switch
	 * offset 1920
	 */
	switch_input_pin_e brakePedalPin;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 1922
	 */
	uint8_t alignmentFill_at_1922[2] = {};
	/**
	 * VVT output PID
	 * TODO: rename to vvtPid
	 * offset 1924
	 */
	pid_s auxPid[CAMS_PER_BANK] = {};
	/**
	 * offset 1964
	 */
	float injectorCorrectionPolynomial[8] = {};
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 1996
	 */
	scaled_channel<int16_t, 1, 1> primeBins[PRIME_CURVE_COUNT] = {};
	/**
	 * offset 2012
	 */
	linear_sensor_s oilPressure;
	/**
	 * offset 2032
	 */
	spi_device_e accelerometerSpiDevice;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 2033
	 */
	uint8_t alignmentFill_at_2033[1] = {};
	/**
	 * offset 2034
	 */
	Gpio stepperEnablePin;
	/**
	 * offset 2036
	 */
	Gpio tle8888_cs;
	/**
	 * offset 2038
	 */
	pin_output_mode_e tle8888_csPinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 2039
	 */
	uint8_t alignmentFill_at_2039[1] = {};
	/**
	 * offset 2040
	 */
	Gpio mc33816_cs;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 2042
	 */
	uint8_t alignmentFill_at_2042[2] = {};
	/**
	 * units: hz
	 * offset 2044
	 */
	float auxFrequencyFilter;
	/**
	 * offset 2048
	 */
	sent_input_pin_e sentInputPins[SENT_INPUT_COUNT] = {};
	/**
	 * This sets the RPM above which fuel cut is active.
	 * units: rpm
	 * offset 2050
	 */
	int16_t coastingFuelCutRpmHigh;
	/**
	 * This sets the RPM below which fuel cut is deactivated, this prevents jerking or issues transitioning to idle
	 * units: rpm
	 * offset 2052
	 */
	int16_t coastingFuelCutRpmLow;
	/**
	 * Throttle position below which fuel cut is active. With an electronic throttle enabled, this checks against pedal position.
	 * units: %
	 * offset 2054
	 */
	int16_t coastingFuelCutTps;
	/**
	 * Fuel cutoff is disabled when the engine is cold.
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 2056
	 */
	int16_t coastingFuelCutClt;
	/**
	 * Increases PID reaction for RPM<target by adding extra percent to PID-error
	 * units: %
	 * offset 2058
	 */
	int16_t pidExtraForLowRpm;
	/**
	 * MAP value above which fuel injection is re-enabled.
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 2060
	 */
	int16_t coastingFuelCutMap;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 2062
	 */
	uint8_t alignmentFill_at_2062[2] = {};
	/**
	 * offset 2064
	 */
	linear_sensor_s highPressureFuel;
	/**
	 * offset 2084
	 */
	linear_sensor_s lowPressureFuel;
	/**
	 * Heat transfer coefficient at zero flow.
	 * 0 means the air charge is fully heated to the same temperature as CLT.
	 * 1 means the air charge gains no heat, and enters the cylinder at the temperature measured by IAT.
	 * offset 2104
	 */
	float tChargeAirCoefMin;
	/**
	 * Heat transfer coefficient at high flow, as defined by "max air flow".
	 * 0 means the air charge is fully heated to the same temperature as CLT.
	 * 1 means the air charge gains no heat, and enters the cylinder at the temperature measured by IAT.
	 * offset 2108
	 */
	float tChargeAirCoefMax;
	/**
	 * High flow point for heat transfer estimation.
	 * Set this to perhaps 50-75% of your maximum airflow at wide open throttle.
	 * units: kg/h
	 * offset 2112
	 */
	float tChargeAirFlowMax;
	/**
	 * Maximum allowed rate of increase allowed for the estimated charge temperature
	 * units: deg/sec
	 * offset 2116
	 */
	float tChargeAirIncrLimit;
	/**
	 * Maximum allowed rate of decrease allowed for the estimated charge temperature
	 * units: deg/sec
	 * offset 2120
	 */
	float tChargeAirDecrLimit;
	/**
	 * iTerm min value
	 * offset 2124
	 */
	int16_t etb_iTermMin;
	/**
	 * iTerm max value
	 * offset 2126
	 */
	int16_t etb_iTermMax;
	/**
	 * See useIdleTimingPidControl
	 * offset 2128
	 */
	pid_s idleTimingPid;
	/**
	 * When entering idle, and the PID settings are aggressive, it's good to make a soft entry upon entering closed loop
	 * offset 2148
	 */
	float idleTimingSoftEntryTime;
	/**
	 * offset 2152
	 */
	pin_input_mode_e torqueReductionTriggerPinMode;
	/**
	 * offset 2153
	 */
	torqueReductionActivationMode_e torqueReductionActivationMode;
	/**
	 * Spread each additive enrichment portion evenly across this number of engine cycles. Higher values reduce delivery per cycle and spread it longer. Period 1 and divisor 1 disable fractional spreading. Ignored by MAP Prediction and Lua.
	 * units: cycles
	 * offset 2154
	 */
	int16_t tpsAccelFractionPeriod;
	/**
	 * Divide accumulated additive enrichment into diminishing portions. 1 delivers a full portion. Larger values reduce the initial delivery and extend the tail. With period 1 and divisor 2: 1/2, 1/4, 1/8. Ignored by MAP Prediction and Lua.
	 * units: coef
	 * offset 2156
	 */
	float tpsAccelFractionDivisor;
	/**
	 * offset 2160
	 */
	spi_device_e tle8888spiDevice;
	/**
	 * offset 2161
	 */
	spi_device_e mc33816spiDevice;
	/**
	 * iTerm min value
	 * offset 2162
	 */
	int16_t idlerpmpid_iTermMin;
	/**
	 * offset 2164
	 */
	spi_device_e tle6240spiDevice;
	/**
	 * Stoichiometric ratio for your primary fuel. When Flex Fuel is enabled, this value is used when the Flex Fuel sensor indicates E0.
	 * E0 = 14.7
	 * E10 = 14.1
	 * E85 = 9.9
	 * E100 = 9.0
	 * units: :1
	 * offset 2165
	 */
	scaled_channel<uint8_t, 10, 1> stoichRatioPrimary;
	/**
	 * iTerm max value
	 * offset 2166
	 */
	int16_t idlerpmpid_iTermMax;
	/**
	 * This sets the range of the idle control on the ETB. At 100% idle position, the value specified here sets the base ETB position. Can also be interpreted as the maximum allowed TPS% Opening for Idle Control.
	 * units: %
	 * offset 2168
	 */
	float etbIdleThrottleRange;
	/**
	 * Select which fuel correction bank this cylinder belongs to. Group cylinders that share the same O2 sensor
	 * offset 2172
	 */
	uint8_t cylinderBankSelect[MAX_CYLINDER_COUNT] = {};
	/**
	 * units: mg
	 * offset 2184
	 */
	scaled_channel<uint8_t, 1, 5> primeValues[PRIME_CURVE_COUNT] = {};
	/**
	 * Ethanol % axis (Y) for primeFlexTable.
	 * units: %
	 * offset 2192
	 */
	uint8_t primeFlexBins[PRIME_FLEX_SIZE] = {};
	/**
	 * Priming pulse fuel mass as a function of coolant (X axis, shared primeBins) and ethanol % (Y axis, primeFlexBins). Used instead of primeValues when flexCranking is enabled and a flex sensor is present.
	 * units: mg
	 * offset 2196
	 */
	scaled_channel<uint8_t, 1, 5> primeFlexTable[PRIME_FLEX_SIZE][PRIME_CURVE_COUNT] = {};
	/**
	 * Trigger comparator center point voltage
	 * units: V
	 * offset 2228
	 */
	scaled_channel<uint8_t, 50, 1> triggerCompCenterVolt;
	/**
	 * Trigger comparator hysteresis voltage (Min)
	 * units: V
	 * offset 2229
	 */
	scaled_channel<uint8_t, 50, 1> triggerCompHystMin;
	/**
	 * Trigger comparator hysteresis voltage (Max)
	 * units: V
	 * offset 2230
	 */
	scaled_channel<uint8_t, 50, 1> triggerCompHystMax;
	/**
	 * VR-sensor saturation RPM
	 * units: RPM
	 * offset 2231
	 */
	scaled_channel<uint8_t, 1, 50> triggerCompSensorSatRpm;
	/**
	 * units: ratio
	 * offset 2232
	 */
	scaled_channel<uint16_t, 100, 1> tractionControlSlipBins[TRACTION_CONTROL_ETB_DROP_SLIP_SIZE] = {};
	/**
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 2244
	 */
	uint8_t tractionControlSpeedBins[TRACTION_CONTROL_ETB_DROP_SPEED_SIZE] = {};
	/**
	 * offset 2250
	 */
	can_vss_nbc_e canVssNbcType;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 2251
	 */
	uint8_t alignmentFill_at_2251[1] = {};
	/**
	 * offset 2252
	 */
	gppwm_channel gppwm[GPPWM_CHANNELS] = {};
	/**
	 * Boost Current
	 * units: mA
	 * offset 2684
	 */
	uint16_t mc33_i_boost;
	/**
	 * Peak Current
	 * units: mA
	 * offset 2686
	 */
	uint16_t mc33_i_peak;
	/**
	 * Hold Current
	 * units: mA
	 * offset 2688
	 */
	uint16_t mc33_i_hold;
	/**
	 * Maximum allowed boost phase time. If the injector current doesn't reach the threshold before this time elapses, it is assumed that the injector is missing or has failed open circuit.
	 * units: us
	 * offset 2690
	 */
	uint16_t mc33_t_max_boost;
	/**
	 * units: us
	 * offset 2692
	 */
	uint16_t mc33_t_peak_off;
	/**
	 * Peak phase duration
	 * units: us
	 * offset 2694
	 */
	uint16_t mc33_t_peak_tot;
	/**
	 * units: us
	 * offset 2696
	 */
	uint16_t mc33_t_bypass;
	/**
	 * units: us
	 * offset 2698
	 */
	uint16_t mc33_t_hold_off;
	/**
	 * Hold phase duration
	 * units: us
	 * offset 2700
	 */
	uint16_t mc33_t_hold_tot;
	/**
	 * offset 2702
	 */
	pin_input_mode_e tcuUpshiftButtonPinMode;
	/**
	 * offset 2703
	 */
	pin_input_mode_e tcuDownshiftButtonPinMode;
	/**
	 * offset 2704
	 */
	pin_input_mode_e acSwitchMode;
	/**
	 * offset 2705
	 */
	pin_output_mode_e tcu_solenoid_mode[TCU_SOLENOID_COUNT] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 2711
	 */
	uint8_t alignmentFill_at_2711[1] = {};
	/**
	 * units: ratio
	 * offset 2712
	 */
	float triggerGapOverrideFrom[GAP_TRACKING_LENGTH] = {};
	/**
	 * units: ratio
	 * offset 2784
	 */
	float triggerGapOverrideTo[GAP_TRACKING_LENGTH] = {};
	/**
	 * Below this RPM, use camshaft information to synchronize the crank's position for full sequential operation. Use this if your cam sensor does weird things at high RPM. Set to 0 to disable, and always use cam to help sync crank.
	 * units: rpm
	 * offset 2856
	 */
	scaled_channel<uint8_t, 1, 50> maxCamPhaseResolveRpm;
	/**
	 * Delay before cutting fuel. Set to 0 to cut immediately with no delay. May cause rumbles and pops out of your exhaust...
	 * units: sec
	 * offset 2857
	 */
	scaled_channel<uint8_t, 10, 1> dfcoDelay;
	/**
	 * Delay before engaging the AC compressor. Set to 0 to engage immediately with no delay. Use this to prevent bogging at idle when AC engages.
	 * units: sec
	 * offset 2858
	 */
	scaled_channel<uint8_t, 10, 1> acDelay;
	/**
	 * offset 2859
	 */
	tChargeMode_e tChargeMode;
	/**
	 * units: mg
	 * offset 2860
	 */
	scaled_channel<uint16_t, 1000, 1> fordInjectorSmallPulseBreakPoint;
	/**
	 * Threshold in ETB error (target vs. actual) above which the jam timer is started. If the timer reaches the time specified in the jam detection timeout period, the throttle is considered jammed, and engine operation limited.
	 * units: %
	 * offset 2862
	 */
	uint8_t etbJamDetectThreshold;
	/**
	 * units: lobes/cam
	 * offset 2863
	 */
	uint8_t hpfpCamLobes;
	/**
	 * offset 2864
	 */
	hpfp_cam_e hpfpCam;
	/**
	 * Low engine speed for A/C. Larger engines can survive lower values
	 * units: RPM
	 * offset 2865
	 */
	scaled_channel<int8_t, 1, 10> acLowRpmLimit;
	/**
	 * If the requested activation time is below this angle, don't bother running the pump
	 * units: deg
	 * offset 2866
	 */
	uint8_t hpfpMinAngle;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 2867
	 */
	uint8_t alignmentFill_at_2867[1] = {};
	/**
	 * Size of the pump chamber in cc. Typical Bosch HDP5 has a 9.0mm diameter, typical BMW N* stroke is 4.4mm.
	 * units: cc
	 * offset 2868
	 */
	scaled_channel<uint16_t, 1000, 1> hpfpPumpVolume;
	/**
	 * How long to keep the valve activated (in order to allow the pump to build pressure and keep the valve open on its own)
	 * https://rusefi.com/forum/viewtopic.php?t=2192
	 * units: deg
	 * offset 2870
	 */
	uint8_t hpfpActivationAngle;
	/**
	 * offset 2871
	 */
	uint8_t issFilterReciprocal;
	/**
	 * units: %/kPa
	 * offset 2872
	 */
	scaled_channel<uint16_t, 1000, 1> hpfpPidP;
	/**
	 * units: %/kPa/lobe
	 * offset 2874
	 */
	scaled_channel<uint16_t, 100000, 1> hpfpPidI;
	/**
	 * iTerm min value
	 * offset 2876
	 */
	int16_t hpfpPid_iTermMin;
	/**
	 * iTerm max value
	 * offset 2878
	 */
	int16_t hpfpPid_iTermMax;
	/**
	 * The fastest rate the target pressure can be reduced by. This is because HPFP have no way to bleed off pressure other than injecting fuel.
	 * units: kPa/s
	 * offset 2880
	 */
	uint16_t hpfpTargetDecay;
	/**
	 * offset 2882
	 */
	output_pin_e stepper_raw_output[4] = {};
	/**
	 * units: ratio
	 * offset 2890
	 */
	scaled_channel<uint16_t, 100, 1> gearRatio[TCU_GEAR_COUNT] = {};
	/**
	 * We need to give engine time to build oil pressure without diverting it to VVT
	 * units: ms
	 * offset 2910
	 */
	uint16_t vvtActivationDelayMs;
	/**
	 * offset 2912
	 */
	GearControllerMode gearControllerMode;
	/**
	 * offset 2913
	 */
	TransmissionControllerMode transmissionControllerMode;
	/**
	 * During revolution where ACR should be disabled at what specific angle to disengage
	 * units: deg
	 * offset 2914
	 */
	uint16_t acrDisablePhase;
	/**
	 * offset 2916
	 */
	linear_sensor_s auxLinear1;
	/**
	 * offset 2936
	 */
	linear_sensor_s auxLinear2;
	/**
	 * offset 2956
	 */
	output_pin_e tcu_tcc_onoff_solenoid;
	/**
	 * offset 2958
	 */
	pin_output_mode_e tcu_tcc_onoff_solenoid_mode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 2959
	 */
	uint8_t alignmentFill_at_2959[1] = {};
	/**
	 * offset 2960
	 */
	output_pin_e tcu_tcc_pwm_solenoid;
	/**
	 * offset 2962
	 */
	pin_output_mode_e tcu_tcc_pwm_solenoid_mode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 2963
	 */
	uint8_t alignmentFill_at_2963[1] = {};
	/**
	 * offset 2964
	 */
	pwm_freq_t tcu_tcc_pwm_solenoid_freq;
	/**
	 * offset 2966
	 */
	output_pin_e tcu_pc_solenoid_pin;
	/**
	 * offset 2968
	 */
	pin_output_mode_e tcu_pc_solenoid_pin_mode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 2969
	 */
	uint8_t alignmentFill_at_2969[1] = {};
	/**
	 * offset 2970
	 */
	pwm_freq_t tcu_pc_solenoid_freq;
	/**
	 * offset 2972
	 */
	output_pin_e tcu_32_solenoid_pin;
	/**
	 * offset 2974
	 */
	pin_output_mode_e tcu_32_solenoid_pin_mode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 2975
	 */
	uint8_t alignmentFill_at_2975[1] = {};
	/**
	 * offset 2976
	 */
	pwm_freq_t tcu_32_solenoid_freq;
	/**
	 * offset 2978
	 */
	output_pin_e acrPin2;
	/**
	 * Set a minimum allowed target position to avoid slamming/driving against the hard mechanical stop in the throttle.
	 * units: %
	 * offset 2980
	 */
	scaled_channel<uint8_t, 10, 1> etbMinimumPosition;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 2981
	 */
	uint8_t alignmentFill_at_2981[1] = {};
	/**
	 * offset 2982
	 */
	uint16_t tuneHidingKey;
	/**
	 * Individual characters are accessible using vin(index) Lua function
	 * offset 2984
	 */
	vin_number_t vinNumber;
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 3001
	 */
	int8_t torqueReductionActivationTemperature;
	/**
	 * Absolute: Sensor reads ~100 kPa (14.7 psi) with engine off and no fuel pressure.
	 * Gauge: Sensor reads 0 with engine off and no fuel pressure (most common standard 0-10 bar / 0-150 psi sensors).
	 * Differential: Sensor is connected to intake manifold vacuum and measures pressure difference directly.
	 * offset 3002
	 */
	fuel_pressure_sensor_mode_e fuelPressureSensorMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3003
	 */
	uint8_t alignmentFill_at_3003[1] = {};
	/**
	 * offset 3004
	 */
	switch_input_pin_e luaDigitalInputPins[LUA_DIGITAL_INPUT_COUNT] = {};
	/**
	 * units: rpm
	 * offset 3020
	 */
	int16_t ALSMinRPM;
	/**
	 * units: rpm
	 * offset 3022
	 */
	int16_t ALSMaxRPM;
	/**
	 * Longest single anti-lag activation, counted from the moment all activation conditions are met. Releasing any condition re-arms it. 0 = no limit
	 * units: sec
	 * offset 3024
	 */
	int16_t ALSMaxDuration;
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 3026
	 */
	int8_t ALSMinCLT;
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 3027
	 */
	int8_t ALSMaxCLT;
	/**
	 * offset 3028
	 */
	uint8_t alsMinTimeBetween;
	/**
	 * offset 3029
	 */
	uint8_t alsEtbPosition;
	/**
	 * units: %
	 * offset 3030
	 */
	uint8_t acRelayAlternatorDutyAdder;
	/**
	 * If you have digital SENT TPS sensor please select type. For analog TPS leave None
	 * offset 3031
	 */
	SentEtbType sentEtbType;
	/**
	 * offset 3032
	 */
	uint16_t customSentTpsMin;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3034
	 */
	uint8_t alignmentFill_at_3034[2] = {};
	/**
	 * units: %
	 * offset 3036
	 */
	int ALSIdleAdd;
	/**
	 * units: %
	 * offset 3040
	 */
	int ALSEtbAdd;
	/**
	 * offset 3044
	 */
	float ALSSkipRatio;
	/**
	 * Hysterisis: if Pressure High Disable is 240kpa, and acPressureEnableHyst is 20, when the ECU sees 240kpa, A/C will be disabled, and stay disabled until 240-20=220kpa is reached
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 3048
	 */
	scaled_channel<uint16_t, 2, 1> acPressureEnableHyst;
	/**
	 * offset 3050
	 */
	pin_input_mode_e ALSActivatePinMode;
	/**
	 * For Ford TPS, use 53%. For Toyota ETCS-i, use ~65%
	 * units: %
	 * offset 3051
	 */
	scaled_channel<uint8_t, 2, 1> tpsSecondaryMaximum;
	/**
	 * For Toyota ETCS-i, use ~69%
	 * units: %
	 * offset 3052
	 */
	scaled_channel<uint8_t, 2, 1> ppsSecondaryMaximum;
	/**
	 * offset 3053
	 */
	pin_input_mode_e luaDigitalInputPinModes[LUA_DIGITAL_INPUT_COUNT] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3061
	 */
	uint8_t alignmentFill_at_3061[1] = {};
	/**
	 * offset 3062
	 */
	uint16_t customSentTpsMax;
	/**
	 * offset 3064
	 */
	uint16_t kLineBaudRate;
	/**
	 * offset 3066
	 */
	CanGpioType canGpioType;
	/**
	 * offset 3067
	 */
	UiMode uiMode;
	/**
	 * Crank angle ATDC of first lobe peak
	 * units: deg
	 * offset 3068
	 */
	int16_t hpfpPeakPos;
	/**
	 * units: us
	 * offset 3070
	 */
	int16_t kLinePeriodUs;
	/**
	 * Degrees of timing REMOVED from actual timing during soft RPM limit window
	 * units: deg
	 * offset 3072
	 */
	scaled_channel<uint8_t, 5, 1> rpmSoftLimitTimingRetard;
	/**
	 * % of fuel ADDED during window
	 * units: %
	 * offset 3073
	 */
	scaled_channel<uint8_t, 5, 1> rpmSoftLimitFuelAdded;
	/**
	 * Sets a buffer below the RPM hard limit, helping avoid rapid cycling of cut actions by defining a range within which RPM must drop before cut actions are re-enabled.
	 * Hysterisis: if the hard limit is 7200rpm and rpmHardLimitHyst is 200rpm, then when the ECU sees 7200rpm, fuel/ign will cut, and stay cut until 7000rpm (7200-200) is reached
	 * units: RPM
	 * offset 3074
	 */
	scaled_channel<uint8_t, 1, 10> rpmHardLimitHyst;
	/**
	 * How far below the RPM hard limit the soft limit timing retard and added fuel start. They reach their full value at the hard limit. 0 = start at the RPM where the hard limit cut releases, see RPM limit hysteresis.
	 * units: RPM
	 * offset 3075
	 */
	scaled_channel<uint8_t, 1, 10> rpmSoftLimitRange;
	/**
	 * Time between bench test pulses
	 * units: ms
	 * offset 3076
	 */
	scaled_channel<uint16_t, 10, 1> benchTestOffTime;
	/**
	 * Defines a pressure range below the cut limit at which boost can resume, providing smoother control over boost cut actions.
	 * For example: if hard cut is 240kpa, and boost cut hysteresis is 20, when the ECU sees 240kpa, fuel/ign will cut, and stay cut until 240-20=220kpa is reached
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 3078
	 */
	scaled_channel<uint8_t, 2, 1> boostCutPressureHyst;
	/**
	 * Boost duty cycle modified by gear
	 * units: %
	 * offset 3079
	 */
	scaled_channel<int8_t, 2, 1> gearBasedOpenLoopBoostAdder[TCU_GEAR_COUNT] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3089
	 */
	uint8_t alignmentFill_at_3089[3] = {};
	/**
	 * How many test bench pulses do you want
	 * offset 3092
	 */
	uint32_t benchTestCount;
	/**
	 * How long initial idle adder is held before starting to decay.
	 * units: seconds
	 * offset 3096
	 */
	scaled_channel<uint8_t, 10, 1> iacByTpsHoldTime;
	/**
	 * How long it takes to remove initial IAC adder to return to normal idle.
	 * units: seconds
	 * offset 3097
	 */
	scaled_channel<uint8_t, 10, 1> iacByTpsDecayTime;
	/**
	 * offset 3098
	 */
	switch_input_pin_e tcu_rangeInput[RANGE_INPUT_COUNT] = {};
	/**
	 * offset 3110
	 */
	pin_input_mode_e tcu_rangeInputMode[RANGE_INPUT_COUNT] = {};
	/**
	 * Scale the reported vehicle speed value from CAN. Example: Parameter set to 1.1, CAN VSS reports 50kph, ECU will report 55kph instead.
	 * units: ratio
	 * offset 3116
	 */
	scaled_channel<uint16_t, 10000, 1> canVssScaling;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3118
	 */
	uint8_t alignmentFill_at_3118[2] = {};
	/**
	 * offset 3120
	 */
	ThermistorConf oilTempSensor;
	/**
	 * offset 3152
	 */
	ThermistorConf fuelTempSensor;
	/**
	 * offset 3184
	 */
	ThermistorConf ambientTempSensor;
	/**
	 * offset 3216
	 */
	ThermistorConf compressorDischargeTemperature;
	/**
	 * Place the sensor before the throttle, but after any turbocharger/supercharger and intercoolers if fitted. Uses the same calibration as the MAP sensor.
	 * offset 3248
	 */
	adc_channel_e throttleInletPressureChannel;
	/**
	 * Place the sensor after the turbocharger/supercharger, but before any intercoolers if fitted. Uses the same calibration as the MAP sensor.
	 * offset 3249
	 */
	adc_channel_e compressorDischargePressureChannel;
	/**
	 * offset 3250
	 */
	Gpio dacOutputPins[DAC_OUTPUT_COUNT] = {};
	/**
	 * offset 3254
	 */
	output_pin_e speedometerOutputPin;
	/**
	 * Number of speedometer pulses per kilometer travelled.
	 * offset 3256
	 */
	uint16_t speedometerPulsePerKm;
	/**
	 * Frequency used by the "Test Speedo" bench test button, pulsed for a fixed duration.
	 * units: Hz
	 * offset 3258
	 */
	uint16_t speedometerBenchTestFrequency;
	/**
	 * offset 3260
	 */
	uint8_t simulatorCamPosition[CAM_INPUTS_COUNT] = {};
	/**
	 * offset 3264
	 */
	adc_channel_e ignKeyAdcChannel;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3265
	 */
	uint8_t alignmentFill_at_3265[3] = {};
	/**
	 * This is the ratio of the resistors for the Ingition key input, measure the voltage at the terminal and then adjust this number until the gauge matches the reading.
	 * units: coef
	 * offset 3268
	 */
	float ignKeyAdcDivider;
	/**
	 * offset 3272
	 */
	pin_mode_e spi6MisoMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3273
	 */
	uint8_t alignmentFill_at_3273[3] = {};
	/**
	 * units: ratio
	 * offset 3276
	 */
	float triggerVVTGapOverrideFrom[VVT_TRACKING_LENGTH] = {};
	/**
	 * units: ratio
	 * offset 3292
	 */
	float triggerVVTGapOverrideTo[VVT_TRACKING_LENGTH] = {};
	/**
	 * units: %
	 * offset 3308
	 */
	int8_t tractionControlEtbDrop[TRACTION_CONTROL_ETB_DROP_SLIP_SIZE][TRACTION_CONTROL_ETB_DROP_SPEED_SIZE] = {};
	/**
	 * This sets an immediate limit on injector duty cycle. If this threshold is reached, the system will immediately cut the injectors.
	 * units: %
	 * offset 3344
	 */
	uint8_t maxInjectorDutyInstant;
	/**
	 * This limit allows injectors to operate up to the specified duty cycle percentage for a short period (as defined by the delay). After this delay, if the duty cycle remains above the limit, it will trigger a cut.
	 * units: %
	 * offset 3345
	 */
	uint8_t maxInjectorDutySustained;
	/**
	 * Timeout period for duty cycle over the sustained limit to trigger duty cycle protection.
	 * units: sec
	 * offset 3346
	 */
	scaled_channel<uint8_t, 10, 1> maxInjectorDutySustainedTimeout;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3347
	 */
	uint8_t alignmentFill_at_3347[1] = {};
	/**
	 * offset 3348
	 */
	output_pin_e injectionPinsStage2[MAX_CYLINDER_COUNT] = {};
	/**
	 * units: Deg
	 * offset 3372
	 */
	int8_t tractionControlTimingDrop[TRACTION_CONTROL_ETB_DROP_SLIP_SIZE][TRACTION_CONTROL_ETB_DROP_SPEED_SIZE] = {};
	/**
	 * units: %
	 * offset 3408
	 */
	int8_t tractionControlIgnitionSkip[TRACTION_CONTROL_ETB_DROP_SLIP_SIZE][TRACTION_CONTROL_ETB_DROP_SPEED_SIZE] = {};
	/**
	 * offset 3444
	 */
	float auxSpeed1Multiplier;
	/**
	 * offset 3448
	 */
	float brakeMeanEffectivePressureDifferential;
	/**
	 * offset 3452
	 */
	Gpio spi4mosiPin;
	/**
	 * offset 3454
	 */
	Gpio spi4misoPin;
	/**
	 * offset 3456
	 */
	Gpio spi4sckPin;
	/**
	 * offset 3458
	 */
	Gpio spi5mosiPin;
	/**
	 * offset 3460
	 */
	Gpio spi5misoPin;
	/**
	 * offset 3462
	 */
	Gpio spi5sckPin;
	/**
	 * offset 3464
	 */
	Gpio spi6mosiPin;
	/**
	 * offset 3466
	 */
	Gpio spi6misoPin;
	/**
	 * offset 3468
	 */
	Gpio spi6sckPin;
	/**
	 * offset 3470
	 */
	pin_mode_e spi4SckMode;
	/**
	 * offset 3471
	 */
	pin_mode_e spi4MosiMode;
	/**
	 * offset 3472
	 */
	pin_mode_e spi4MisoMode;
	/**
	 * offset 3473
	 */
	pin_mode_e spi5SckMode;
	/**
	 * offset 3474
	 */
	pin_mode_e spi5MosiMode;
	/**
	 * offset 3475
	 */
	pin_mode_e spi5MisoMode;
	/**
	 * offset 3476
	 */
	pin_mode_e spi6SckMode;
	/**
	 * offset 3477
	 */
	pin_mode_e spi6MosiMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3478
	 */
	uint8_t alignmentFill_at_3478[2] = {};
	/**
	 * Secondary TTL channel baud rate
	 * units: BPs
	 * offset 3480
	 */
	uint32_t tunerStudioSerialSpeed;
	/**
	 * offset 3484
	 */
	Gpio camSimulatorPin;
	/**
	 * offset 3486
	 */
	pin_output_mode_e camSimulatorPinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3487
	 */
	uint8_t alignmentFill_at_3487[1] = {};
	/**
	 * offset 3488
	 */
	uint32_t device_uid[MCU_UID_WORDS] = {};
	/**
	 * offset 3500
	 */
	adc_channel_e tcu_rangeAnalogInput[RANGE_INPUT_COUNT] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3506
	 */
	uint8_t alignmentFill_at_3506[2] = {};
	/**
	 * units: Ohm
	 * offset 3508
	 */
	float tcu_rangeSensorBiasResistor;
	/**
	 * offset 3512
	 */
	MsIoBox_config_s msIoBox0;
	/**
	 * Nominal coil charge current, 0.25A step
	 * units: A
	 * offset 3516
	 */
	scaled_channel<uint8_t, 4, 1> mc33810Nomi;
	/**
	 * Maximum coil charge current, 1A step
	 * units: A
	 * offset 3517
	 */
	uint8_t mc33810Maxi;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3518
	 */
	uint8_t alignmentFill_at_3518[2] = {};
	/**
	 * offset 3520
	 */
	linear_sensor_s acPressure;
	/**
	 * value of A/C pressure in kPa/psi before that compressor is disengaged
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 3540
	 */
	uint16_t minAcPressure;
	/**
	 * value of A/C pressure in kPa/psi after that compressor is disengaged
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 3542
	 */
	uint16_t maxAcPressure;
	/**
	 * Delay before cutting fuel due to low oil pressure. Use this to ignore short pressure blips and sensor noise.
	 * units: sec
	 * offset 3544
	 */
	scaled_channel<uint8_t, 10, 1> minimumOilPressureTimeout;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3545
	 */
	uint8_t alignmentFill_at_3545[3] = {};
	/**
	 * offset 3548
	 */
	linear_sensor_s auxLinear3;
	/**
	 * offset 3568
	 */
	linear_sensor_s auxLinear4;
	/**
	 * offset 3588
	 */
	float engineShutDownPeriod;
	/**
	 * offset 3592
	 */
	can_baudrate_e can3BaudRate;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3593
	 */
	uint8_t alignmentFill_at_3593[1] = {};
	/**
	 * offset 3594
	 */
	Gpio can3TxPin;
	/**
	 * offset 3596
	 */
	Gpio can3RxPin;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3598
	 */
	uint8_t alignmentFill_at_3598[2] = {};
	/**
	offset 3600 bit 0 */
	bool can3ListenMode : 1 {};
	/**
	offset 3600 bit 1 */
	bool verboseCan3 : 1 {};
	/**
	offset 3600 bit 2 */
	bool unusedBit_998_2 : 1 {};
	/**
	offset 3600 bit 3 */
	bool unusedBit_998_3 : 1 {};
	/**
	offset 3600 bit 4 */
	bool unusedBit_998_4 : 1 {};
	/**
	offset 3600 bit 5 */
	bool unusedBit_998_5 : 1 {};
	/**
	offset 3600 bit 6 */
	bool unusedBit_998_6 : 1 {};
	/**
	offset 3600 bit 7 */
	bool unusedBit_998_7 : 1 {};
	/**
	offset 3600 bit 8 */
	bool unusedBit_998_8 : 1 {};
	/**
	offset 3600 bit 9 */
	bool unusedBit_998_9 : 1 {};
	/**
	offset 3600 bit 10 */
	bool unusedBit_998_10 : 1 {};
	/**
	offset 3600 bit 11 */
	bool unusedBit_998_11 : 1 {};
	/**
	offset 3600 bit 12 */
	bool unusedBit_998_12 : 1 {};
	/**
	offset 3600 bit 13 */
	bool unusedBit_998_13 : 1 {};
	/**
	offset 3600 bit 14 */
	bool unusedBit_998_14 : 1 {};
	/**
	offset 3600 bit 15 */
	bool unusedBit_998_15 : 1 {};
	/**
	offset 3600 bit 16 */
	bool unusedBit_998_16 : 1 {};
	/**
	offset 3600 bit 17 */
	bool unusedBit_998_17 : 1 {};
	/**
	offset 3600 bit 18 */
	bool unusedBit_998_18 : 1 {};
	/**
	offset 3600 bit 19 */
	bool unusedBit_998_19 : 1 {};
	/**
	offset 3600 bit 20 */
	bool unusedBit_998_20 : 1 {};
	/**
	offset 3600 bit 21 */
	bool unusedBit_998_21 : 1 {};
	/**
	offset 3600 bit 22 */
	bool unusedBit_998_22 : 1 {};
	/**
	offset 3600 bit 23 */
	bool unusedBit_998_23 : 1 {};
	/**
	offset 3600 bit 24 */
	bool unusedBit_998_24 : 1 {};
	/**
	offset 3600 bit 25 */
	bool unusedBit_998_25 : 1 {};
	/**
	offset 3600 bit 26 */
	bool unusedBit_998_26 : 1 {};
	/**
	offset 3600 bit 27 */
	bool unusedBit_998_27 : 1 {};
	/**
	offset 3600 bit 28 */
	bool unusedBit_998_28 : 1 {};
	/**
	offset 3600 bit 29 */
	bool unusedBit_998_29 : 1 {};
	/**
	offset 3600 bit 30 */
	bool unusedBit_998_30 : 1 {};
	/**
	offset 3600 bit 31 */
	bool unusedBit_998_31 : 1 {};
	/**
	 * Below TPS value all knock suppression will be disabled.
	 * units: %
	 * offset 3604
	 */
	scaled_channel<uint8_t, 1, 1> knockSuppressMinTps;
	/**
	 * Fuel to odd when a knock event occurs. Advice: 5% (mild), 10% (turbo/high comp.), 15% (high knock, e.g. GDI), 20% (spicy lump),
	 * units: %
	 * offset 3605
	 */
	scaled_channel<uint8_t, 10, 1> knockFuelTrimAggression;
	/**
	 * After a knock event, reapply fuel at this rate.
	 * units: 1%/s
	 * offset 3606
	 */
	scaled_channel<uint8_t, 10, 1> knockFuelTrimReapplyRate;
	/**
	 * Maximum Amount of Fuel trim when knock
	 * units: %
	 * offset 3607
	 */
	scaled_channel<uint8_t, 1, 1> knockFuelTrim;
	/**
	 * units: sense
	 * offset 3608
	 */
	float knockSpectrumSensitivity;
	/**
	 * "Estimated knock frequency, ignore cylinderBore if this one > 0"
	 * units: Hz
	 * offset 3612
	 */
	float knockFrequency;
	/**
	 * None = I have a MAP-referenced fuel pressure regulator
	 * Fixed rail pressure = I have an atmosphere-referenced fuel pressure regulator (returnless, typically)
	 * Sensed rail pressure = I have a fuel pressure sensor
	 * offset 3616
	 */
	injector_compensation_mode_e secondaryInjectorCompensationMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3617
	 */
	uint8_t alignmentFill_at_3617[3] = {};
	/**
	 * This is the pressure at which your injector flow is known.
	 * For example if your injectors flow 400cc/min at 3.5 bar, enter 350kpa here.
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 3620
	 */
	float secondaryInjectorFuelReferencePressure;
	/**
	 * SENT input connected to ETB
	 * offset 3624
	 */
	SentInput EtbSentInput;
	/**
	 * SENT input used for high pressure fuel sensor
	 * offset 3625
	 */
	SentInput FuelHighPressureSentInput;
	/**
	 * If you have SENT High Pressure Fuel Sensor please select type. For analog TPS leave None
	 * offset 3626
	 */
	SentFuelHighPressureType FuelHighPressureSentType;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3627
	 */
	uint8_t alignmentFill_at_3627[1] = {};
	/**
	offset 3628 bit 0 */
	bool nitrousControlEnabled : 1 {};
	/**
	offset 3628 bit 1 */
	bool vvlControlEnabled : 1 {};
	/**
	 * By default the idle solenoid is switched off whenever the engine is not turning, to be quieter and save power. Enable this to keep driving it to the position the idle controller asks for, which at zero RPM is the cranking curve for the current coolant temperature - for valves which need to rest somewhere other than de-energized. The valve is only driven for a minute after the engine stops turning, then switched off anyway to protect the coil and the battery.
	offset 3628 bit 2 */
	bool keepIdleSolenoidWhenStopped : 1 {};
	/**
	 * Include CAN bus in trace using Elmue SLCAN prefixes (CAN1: none, CAN2: &, CAN3: $). Disable for standard SLCAN clients such as SavvyCAN or slcand. Reconnect the sniffer after changing this setting.
	offset 3628 bit 3 */
	bool canSnifferIncludeBus : 1 {};
	/**
	offset 3628 bit 4 */
	bool useCustomSdLoggingProfile : 1 {};
	/**
	 * Stepper idle: which end of travel the valve parks at. Normal: step 0 (the parking end) is 0% idle position. Flipped: step 0 is 100% idle position, so the valve parks fully open. Set the direction pin mode so that parking moves toward the end that is safe to push against.
	offset 3628 bit 5 */
	bool stepperFlipDirection : 1 {};
	/**
	 * Estimate engine torque from MAP, RPM, ignition timing and friction losses. Required for automatic TCU torque reduction. Manual shift reduction and brake torque reporting work independently.
	offset 3628 bit 6 */
	bool enableTorqueEstimator : 1 {};
	/**
	 * Check engine light with the key on and the engine stopped. On: lit, to show that the light works. Off: stays dark. Active error codes are shown either way.
	offset 3628 bit 7 */
	bool malfunctionIndicatorKeyOnDisabled : 1 {};
	/**
	offset 3628 bit 8 */
	bool unusedBit_Fancy9 : 1 {};
	/**
	offset 3628 bit 9 */
	bool unusedBit_Fancy10 : 1 {};
	/**
	offset 3628 bit 10 */
	bool unusedBit_Fancy11 : 1 {};
	/**
	offset 3628 bit 11 */
	bool unusedBit_Fancy12 : 1 {};
	/**
	offset 3628 bit 12 */
	bool unusedBit_Fancy13 : 1 {};
	/**
	offset 3628 bit 13 */
	bool unusedBit_Fancy14 : 1 {};
	/**
	offset 3628 bit 14 */
	bool unusedBit_Fancy15 : 1 {};
	/**
	offset 3628 bit 15 */
	bool unusedBit_Fancy16 : 1 {};
	/**
	 * Driveshaft reference for gear detection. Main Vehicle Speed uses wheel revolutions/km and final drive ratio. Output Shaft Speed reads shaft RPM directly and requires an OSS provider.
	offset 3628 bit 16 */
	bool gearDetectionUseOutputShaftSpeed : 1 {};
	/**
	 * RPM source when Speed Source is Output Shaft Speed. Main Vehicle Speed retains automatic input-shaft selection when that sensor is registered.
	offset 3628 bit 17 */
	bool gearDetectionRpmSourceIsInputShaftSpeed : 1 {};
	/**
	offset 3628 bit 18 */
	bool unusedBit_Fancy19 : 1 {};
	/**
	 * How much idle air to add while the A/C is on: a fixed amount, or a curve by A/C pressure.
	offset 3628 bit 19 */
	bool useAcIdlePressureCurve : 1 {};
	/**
	offset 3628 bit 20 */
	bool unusedBit_Fancy21 : 1 {};
	/**
	 * Compare the selected Slip RPM Source with expected RPM for the detected gear. Requires Speed Source = Output Shaft Speed, a valid gear and the minimum vehicle speed. Wheel-based references cannot identify transmission slip.
	offset 3628 bit 21 */
	bool transmissionSlipDetectionEnabled : 1 {};
	/**
	 * Input Shaft Speed measures internal gearbox slip. Engine RPM also includes clutch or torque-converter slip. Accurate gear ratios are required.
	offset 3628 bit 22 */
	bool transmissionSlipRpmSourceIsInputShaftSpeed : 1 {};
	/**
	 * Use the Purple 8HP gateway on the rusEFI CAN data bus. Requires rusEFI CAN broadcast and CAN read. Replaces both local shaft speed inputs.
	offset 3628 bit 23 */
	bool purple8hpEnabled : 1 {};
	/**
	offset 3628 bit 24 */
	bool unusedBit_Fancy25 : 1 {};
	/**
	offset 3628 bit 25 */
	bool unusedBit_Fancy26 : 1 {};
	/**
	offset 3628 bit 26 */
	bool unusedBit_Fancy27 : 1 {};
	/**
	offset 3628 bit 27 */
	bool unusedBit_Fancy28 : 1 {};
	/**
	offset 3628 bit 28 */
	bool unusedBit_Fancy29 : 1 {};
	/**
	offset 3628 bit 29 */
	bool unusedBit_Fancy30 : 1 {};
	/**
	offset 3628 bit 30 */
	bool unusedBit_Fancy31 : 1 {};
	/**
	offset 3628 bit 31 */
	bool unusedBit_Fancy32 : 1 {};
	/**
	 * offset 3632
	 */
	nitrous_arming_method_e nitrousControlArmingMethod;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3633
	 */
	uint8_t alignmentFill_at_3633[1] = {};
	/**
	 * Pin that activates nitrous control
	 * offset 3634
	 */
	switch_input_pin_e nitrousControlTriggerPin;
	/**
	 * offset 3636
	 */
	pin_input_mode_e nitrousControlTriggerPinMode;
	/**
	 * offset 3637
	 */
	lua_gauge_e nitrousLuaGauge;
	/**
	 * offset 3638
	 */
	lua_gauge_meaning_e nitrousLuaGaugeMeaning;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3639
	 */
	uint8_t alignmentFill_at_3639[1] = {};
	/**
	 * offset 3640
	 */
	float nitrousLuaGaugeArmingValue;
	/**
	 * offset 3644
	 */
	int nitrousMinimumTps;
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 3648
	 */
	int16_t nitrousMinimumClt;
	/**
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 3650
	 */
	int16_t nitrousMaximumMap;
	/**
	 * units: afr
	 * offset 3652
	 */
	scaled_channel<uint8_t, 10, 1> nitrousMaximumAfr;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3653
	 */
	uint8_t alignmentFill_at_3653[1] = {};
	/**
	 * units: rpm
	 * offset 3654
	 */
	uint16_t nitrousActivationRpm;
	/**
	 * units: rpm
	 * offset 3656
	 */
	uint16_t nitrousDeactivationRpm;
	/**
	 * units: rpm
	 * offset 3658
	 */
	uint16_t nitrousDeactivationRpmWindow;
	/**
	 * Retard timing by this amount during DFCO. Smooths the transition back from fuel cut. After fuel is restored, ramp timing back in over the period specified.
	 * units: deg
	 * offset 3660
	 */
	uint8_t dfcoRetardDeg;
	/**
	 * Smooths the transition back from fuel cut. After fuel is restored, ramp timing back in over the period specified.
	 * units: s
	 * offset 3661
	 */
	scaled_channel<uint8_t, 10, 1> dfcoRetardRampInTime;
	/**
	 * offset 3662
	 */
	output_pin_e nitrousRelayPin;
	/**
	 * offset 3664
	 */
	pin_output_mode_e nitrousRelayPinMode;
	/**
	 * units: %
	 * offset 3665
	 */
	int8_t nitrousFuelAdderPercent;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3666
	 */
	uint8_t alignmentFill_at_3666[2] = {};
	/**
	 * Retard timing to remove from actual final timing (after all corrections) due to additional air.
	 * units: deg
	 * offset 3668
	 */
	float nitrousIgnitionRetard;
	/**
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 3672
	 */
	uint16_t nitrousMinimumVehicleSpeed;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3674
	 */
	uint8_t alignmentFill_at_3674[2] = {};
	/**
	 * Exponential Average Alpha filtering parameter
	 * offset 3676
	 */
	float fuelLevelAveragingAlpha;
	/**
	 * How often do we update fuel level gauge
	 * units: seconds
	 * offset 3680
	 */
	float fuelLevelUpdatePeriodSec;
	/**
	 * Error below specified value
	 * units: v
	 * offset 3684
	 */
	float fuelLevelLowThresholdVoltage;
	/**
	 * Error above specified value
	 * units: v
	 * offset 3688
	 */
	float fuelLevelHighThresholdVoltage;
	/**
	 * A higher alpha (closer to 1) means the EMA reacts more quickly to changes in the data.
	 * '1' means no filtering, 0.98 would be some filtering.
	 * offset 3692
	 */
	float afrExpAverageAlpha;
	/**
	 * Compensates for trigger delay due to belt stretch, or other electromechanical issues. beware that raising this value advances ignition timing!
	 * units: uS
	 * offset 3696
	 */
	scaled_channel<uint8_t, 1, 1> sparkHardwareLatencyCorrection;
	/**
	 * Delay before cutting fuel due to extra high oil pressure. Use this to ignore short pressure blips and sensor noise.
	 * units: sec
	 * offset 3697
	 */
	scaled_channel<uint8_t, 10, 1> maxOilPressureTimeout;
	/**
	 * units: kg/h
	 * offset 3698
	 */
	scaled_channel<uint16_t, 100, 1> idleFlowEstimateFlow[8] = {};
	/**
	 * units: %
	 * offset 3714
	 */
	scaled_channel<uint8_t, 2, 1> idleFlowEstimatePosition[8] = {};
	/**
	 * units: mg
	 * offset 3722
	 */
	int8_t airmassToTimingBins[8] = {};
	/**
	 * units: deg
	 * offset 3730
	 */
	int8_t airmassToTimingValues[8] = {};
	/**
	 * Time for the idle RPM target to ramp down from the elevated return-to-idle value (the RPM on entering idle, at most normal target + 'RPM upper limit') to the normal target. Longer duration gives a gentler, slower settle to idle. Only used when 'Ramp target on return to idle' is enabled.
	 * units: seconds
	 * offset 3738
	 */
	scaled_channel<uint8_t, 10, 1> idleReturnTargetRampDuration;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3739
	 */
	uint8_t alignmentFill_at_3739[1] = {};
	/**
	 * Voltage when the @#WG_IN_SENTENCE#@ is fully open
	 * units: v
	 * offset 3740
	 */
	float wastegatePositionOpenedVoltage;
	/**
	 * Voltage when the @#WG_IN_SENTENCE#@ is closed
	 * units: v
	 * offset 3744
	 */
	float wastegatePositionClosedVoltage;
	/**
	 * offset 3748
	 */
	wbo_s canWbo[CAN_WBO_COUNT] = {};
	/**
	 * offset 3764
	 */
	output_pin_e vvlRelayPin;
	/**
	 * offset 3766
	 */
	pin_output_mode_e vvlRelayPinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3767
	 */
	uint8_t alignmentFill_at_3767[1] = {};
	/**
	 * offset 3768
	 */
	vvl_s vvlController;
	/**
	 * offset 3792
	 */
	rotational_idle_s rotationalIdleController;
	/**
	 * Launch RPM Threshold: when above 0, launch only engages if the activation switch (button/clutch) is pressed at or below this RPM, and stays latched while held - even past this RPM. This lets a standing launch (switch pressed low, revved up) coexist with flat shift / torque reduction (switch blipped high during an upshift). 0 disables the gate (legacy behavior).
	 * units: rpm
	 * offset 3828
	 */
	uint16_t launchRpmThreshold;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3830
	 */
	uint8_t alignmentFill_at_3830[2] = {};
	/**
	 * Misfire Detection: master enable. Active at idle only. Latches check-engine light (P0300) once the count threshold is reached.
	offset 3832 bit 0 */
	bool misfireDetectionEnabled : 1 {};
	/**
	offset 3832 bit 1 */
	bool unusedBit_1122_1 : 1 {};
	/**
	offset 3832 bit 2 */
	bool unusedBit_1122_2 : 1 {};
	/**
	offset 3832 bit 3 */
	bool unusedBit_1122_3 : 1 {};
	/**
	offset 3832 bit 4 */
	bool unusedBit_1122_4 : 1 {};
	/**
	offset 3832 bit 5 */
	bool unusedBit_1122_5 : 1 {};
	/**
	offset 3832 bit 6 */
	bool unusedBit_1122_6 : 1 {};
	/**
	offset 3832 bit 7 */
	bool unusedBit_1122_7 : 1 {};
	/**
	offset 3832 bit 8 */
	bool unusedBit_1122_8 : 1 {};
	/**
	offset 3832 bit 9 */
	bool unusedBit_1122_9 : 1 {};
	/**
	offset 3832 bit 10 */
	bool unusedBit_1122_10 : 1 {};
	/**
	offset 3832 bit 11 */
	bool unusedBit_1122_11 : 1 {};
	/**
	offset 3832 bit 12 */
	bool unusedBit_1122_12 : 1 {};
	/**
	offset 3832 bit 13 */
	bool unusedBit_1122_13 : 1 {};
	/**
	offset 3832 bit 14 */
	bool unusedBit_1122_14 : 1 {};
	/**
	offset 3832 bit 15 */
	bool unusedBit_1122_15 : 1 {};
	/**
	offset 3832 bit 16 */
	bool unusedBit_1122_16 : 1 {};
	/**
	offset 3832 bit 17 */
	bool unusedBit_1122_17 : 1 {};
	/**
	offset 3832 bit 18 */
	bool unusedBit_1122_18 : 1 {};
	/**
	offset 3832 bit 19 */
	bool unusedBit_1122_19 : 1 {};
	/**
	offset 3832 bit 20 */
	bool unusedBit_1122_20 : 1 {};
	/**
	offset 3832 bit 21 */
	bool unusedBit_1122_21 : 1 {};
	/**
	offset 3832 bit 22 */
	bool unusedBit_1122_22 : 1 {};
	/**
	offset 3832 bit 23 */
	bool unusedBit_1122_23 : 1 {};
	/**
	offset 3832 bit 24 */
	bool unusedBit_1122_24 : 1 {};
	/**
	offset 3832 bit 25 */
	bool unusedBit_1122_25 : 1 {};
	/**
	offset 3832 bit 26 */
	bool unusedBit_1122_26 : 1 {};
	/**
	offset 3832 bit 27 */
	bool unusedBit_1122_27 : 1 {};
	/**
	offset 3832 bit 28 */
	bool unusedBit_1122_28 : 1 {};
	/**
	offset 3832 bit 29 */
	bool unusedBit_1122_29 : 1 {};
	/**
	offset 3832 bit 30 */
	bool unusedBit_1122_30 : 1 {};
	/**
	offset 3832 bit 31 */
	bool unusedBit_1122_31 : 1 {};
	/**
	 * Misfire Detection: minimum flagged firings within the recent-firings window before a misfire is counted.
	 * units: events
	 * offset 3836
	 */
	uint8_t misfireConsecutiveCount;
	/**
	 * Misfire Detection: sliding window size in firings across all cylinders.
	 * units: firings
	 * offset 3837
	 */
	uint8_t misfireWindowFirings;
	/**
	 * Misfire Detection: total counted misfires before the MIL latches. 0 = monitor-only.
	 * units: events
	 * offset 3838
	 */
	uint16_t misfireCountThreshold;
	/**
	 * Misfire Detection: threshold multiplier (baseline + K * wobble). Default 3.0.
	 * offset 3840
	 */
	float misfireK;
	/**
	 * Misfire Detection: window start, degrees after each cylinder's TDC.
	 * units: deg
	 * offset 3844
	 */
	float misfireWindowStart;
	/**
	 * Misfire Detection: window end, degrees after each cylinder's TDC.
	 * units: deg
	 * offset 3848
	 */
	float misfireWindowEnd;
	/**
	 * Misfire Detection: EMA alpha when segment is slowing (above baseline).
	 * offset 3852
	 */
	float misfireEmaAlphaDecel;
	/**
	 * Misfire Detection: EMA alpha when segment is recovering (below baseline).
	 * offset 3856
	 */
	float misfireEmaAlphaAccel;
	/**
	 * Misfire Detection: wobble EMA alpha when spread is increasing.
	 * offset 3860
	 */
	float misfireWobbleAlphaRise;
	/**
	 * Misfire Detection: wobble EMA alpha when spread is decreasing.
	 * offset 3864
	 */
	float misfireWobbleAlphaFall;
	/**
	 * Misfire Detection: firings to wait after entering idle before flagging starts. 0 = immediate.
	 * units: cycles
	 * offset 3868
	 */
	uint16_t misfireSettleCycles;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3870
	 */
	uint8_t alignmentFill_at_3870[2] = {};
	/**
	 * offset 3872
	 */
	i2c_config_s i2c[I2C_BUS_TOTAL_COUNT] = {};
	/**
	 * offset 3920
	 */
	pca9685_config_s pca9685[PCA9685_COUNT] = {};
	/**
	 * offset 3928
	 */
	can_sniffer_channel_s canSniffer[EFI_CAN_BUS_COUNT] = {};
	/**
	 * Bus for Tx
	 * offset 3936
	 */
	can_bus_channel_e canSnifferTxBus;
	/**
	 * 'Trigger' mode will write a high speed log of trigger events (warning: uses lots of space!). 'Full MLG' mode will write a standard MLG of sensors, engine function, etc. similar to the one captured in TunerStudio. 'DTC Freeze Frame' will write one frame MLG log and short CSV trigger log on every DTC
	 * offset 3937
	 */
	SDLoggerMode sdLoggerMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3938
	 */
	uint8_t alignmentFill_at_3938[2] = {};
	/**
	 * Dwell Duty Mode: when enabled, ignores the RPM/voltage dwell tables and computes dwell as a fixed percentage of the time between consecutive ignition pulses. Required for Ford TFI modules that expect a 50% duty cycle square wave.
	offset 3940 bit 0 */
	bool dwellDutyModeEnabled : 1 {};
	/**
	offset 3940 bit 1 */
	bool unusedBit_1172_1 : 1 {};
	/**
	offset 3940 bit 2 */
	bool unusedBit_1172_2 : 1 {};
	/**
	offset 3940 bit 3 */
	bool unusedBit_1172_3 : 1 {};
	/**
	offset 3940 bit 4 */
	bool unusedBit_1172_4 : 1 {};
	/**
	offset 3940 bit 5 */
	bool unusedBit_1172_5 : 1 {};
	/**
	offset 3940 bit 6 */
	bool unusedBit_1172_6 : 1 {};
	/**
	offset 3940 bit 7 */
	bool unusedBit_1172_7 : 1 {};
	/**
	offset 3940 bit 8 */
	bool unusedBit_1172_8 : 1 {};
	/**
	offset 3940 bit 9 */
	bool unusedBit_1172_9 : 1 {};
	/**
	offset 3940 bit 10 */
	bool unusedBit_1172_10 : 1 {};
	/**
	offset 3940 bit 11 */
	bool unusedBit_1172_11 : 1 {};
	/**
	offset 3940 bit 12 */
	bool unusedBit_1172_12 : 1 {};
	/**
	offset 3940 bit 13 */
	bool unusedBit_1172_13 : 1 {};
	/**
	offset 3940 bit 14 */
	bool unusedBit_1172_14 : 1 {};
	/**
	offset 3940 bit 15 */
	bool unusedBit_1172_15 : 1 {};
	/**
	offset 3940 bit 16 */
	bool unusedBit_1172_16 : 1 {};
	/**
	offset 3940 bit 17 */
	bool unusedBit_1172_17 : 1 {};
	/**
	offset 3940 bit 18 */
	bool unusedBit_1172_18 : 1 {};
	/**
	offset 3940 bit 19 */
	bool unusedBit_1172_19 : 1 {};
	/**
	offset 3940 bit 20 */
	bool unusedBit_1172_20 : 1 {};
	/**
	offset 3940 bit 21 */
	bool unusedBit_1172_21 : 1 {};
	/**
	offset 3940 bit 22 */
	bool unusedBit_1172_22 : 1 {};
	/**
	offset 3940 bit 23 */
	bool unusedBit_1172_23 : 1 {};
	/**
	offset 3940 bit 24 */
	bool unusedBit_1172_24 : 1 {};
	/**
	offset 3940 bit 25 */
	bool unusedBit_1172_25 : 1 {};
	/**
	offset 3940 bit 26 */
	bool unusedBit_1172_26 : 1 {};
	/**
	offset 3940 bit 27 */
	bool unusedBit_1172_27 : 1 {};
	/**
	offset 3940 bit 28 */
	bool unusedBit_1172_28 : 1 {};
	/**
	offset 3940 bit 29 */
	bool unusedBit_1172_29 : 1 {};
	/**
	offset 3940 bit 30 */
	bool unusedBit_1172_30 : 1 {};
	/**
	offset 3940 bit 31 */
	bool unusedBit_1172_31 : 1 {};
	/**
	 * Dwell Duty Mode: percentage of the inter-spark interval used as coil dwell time. 50 = half the interval between pulses (standard TFI target).
	 * units: %
	 * offset 3944
	 */
	uint8_t dwellDutyPercent;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3945
	 */
	uint8_t alignmentFill_at_3945[1] = {};
	/**
	 * Match Purple's rusEfiOutputBaseAddress. The next ID carries shaft speeds, oil temperature and converter status. IDs above 2047 use extended frames.
	 * offset 3946
	 */
	uint16_t purple8hpBaseAddress;
	/**
	 * Signed idle position offset when Lua reports Park or Neutral via setParkNeutral(boolean). Negative values reduce opening, positive values increase it. Added to running open-loop idle, not target RPM. Zero disables the correction.
	 * units: %
	 * offset 3948
	 */
	float idleParkNeutralOffset;
	/**
	 * Below this vehicle speed, transmission slip is invalid. Zero is reset to the 5 km/h default.
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 3952
	 */
	uint8_t transmissionSlipMinVss;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3953
	 */
	uint8_t alignmentFill_at_3953[1] = {};
	/**
	 * Output-shaft pulse input. Leave unassigned for a Lua/CAN provider using Sensor.new("OutputShaftSpeed") in RPM. Use a separate input from the main vehicle speed sensor.
	 * offset 3954
	 */
	brain_input_pin_e outputShaftSpeedSensorPin;
	/**
	 * Pulses per output-shaft revolution.
	 * units: count
	 * offset 3956
	 */
	uint8_t outputShaftSpeedSensorTeeth;
	/**
	 * Output-shaft low-pass filter reciprocal. Higher values average more teeth.
	 * offset 3957
	 */
	uint8_t ossFilterReciprocal;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3958
	 */
	uint8_t alignmentFill_at_3958[2] = {};
	/**
	 * Hold a captured RPM window while moving with the activation switch or Lua trigger held.
	offset 3960 bit 0 */
	bool rollingLaunchEnabled : 1 {};
	/**
	offset 3960 bit 1 */
	bool unusedBit_1214_1 : 1 {};
	/**
	offset 3960 bit 2 */
	bool unusedBit_1214_2 : 1 {};
	/**
	offset 3960 bit 3 */
	bool unusedBit_1214_3 : 1 {};
	/**
	offset 3960 bit 4 */
	bool unusedBit_1214_4 : 1 {};
	/**
	offset 3960 bit 5 */
	bool unusedBit_1214_5 : 1 {};
	/**
	offset 3960 bit 6 */
	bool unusedBit_1214_6 : 1 {};
	/**
	offset 3960 bit 7 */
	bool unusedBit_1214_7 : 1 {};
	/**
	offset 3960 bit 8 */
	bool unusedBit_1214_8 : 1 {};
	/**
	offset 3960 bit 9 */
	bool unusedBit_1214_9 : 1 {};
	/**
	offset 3960 bit 10 */
	bool unusedBit_1214_10 : 1 {};
	/**
	offset 3960 bit 11 */
	bool unusedBit_1214_11 : 1 {};
	/**
	offset 3960 bit 12 */
	bool unusedBit_1214_12 : 1 {};
	/**
	offset 3960 bit 13 */
	bool unusedBit_1214_13 : 1 {};
	/**
	offset 3960 bit 14 */
	bool unusedBit_1214_14 : 1 {};
	/**
	offset 3960 bit 15 */
	bool unusedBit_1214_15 : 1 {};
	/**
	offset 3960 bit 16 */
	bool unusedBit_1214_16 : 1 {};
	/**
	offset 3960 bit 17 */
	bool unusedBit_1214_17 : 1 {};
	/**
	offset 3960 bit 18 */
	bool unusedBit_1214_18 : 1 {};
	/**
	offset 3960 bit 19 */
	bool unusedBit_1214_19 : 1 {};
	/**
	offset 3960 bit 20 */
	bool unusedBit_1214_20 : 1 {};
	/**
	offset 3960 bit 21 */
	bool unusedBit_1214_21 : 1 {};
	/**
	offset 3960 bit 22 */
	bool unusedBit_1214_22 : 1 {};
	/**
	offset 3960 bit 23 */
	bool unusedBit_1214_23 : 1 {};
	/**
	offset 3960 bit 24 */
	bool unusedBit_1214_24 : 1 {};
	/**
	offset 3960 bit 25 */
	bool unusedBit_1214_25 : 1 {};
	/**
	offset 3960 bit 26 */
	bool unusedBit_1214_26 : 1 {};
	/**
	offset 3960 bit 27 */
	bool unusedBit_1214_27 : 1 {};
	/**
	offset 3960 bit 28 */
	bool unusedBit_1214_28 : 1 {};
	/**
	offset 3960 bit 29 */
	bool unusedBit_1214_29 : 1 {};
	/**
	offset 3960 bit 30 */
	bool unusedBit_1214_30 : 1 {};
	/**
	offset 3960 bit 31 */
	bool unusedBit_1214_31 : 1 {};
	/**
	 * Hardware activation switch, OR-ed with setRollingLaunchTrigger(1). Unassigned allows Lua-only activation.
	 * offset 3964
	 */
	switch_input_pin_e rollingLaunchActivatePin;
	/**
	 * offset 3966
	 */
	pin_input_mode_e rollingLaunchActivatePinMode;
	/**
	 * Ignition timing removed while armed. This is relative retard, not an absolute timing target.
	 * units: deg
	 * offset 3967
	 */
	uint8_t rollingLaunchTimingRetard;
	/**
	 * Additional fuel while armed. Removed immediately when disarmed.
	 * units: %
	 * offset 3968
	 */
	uint8_t rollingLaunchFuelAdderPercent;
	/**
	 * Time for the timing retard to decay to zero after release or loss of an arming gate. Zero removes retard immediately.
	 * units: s
	 * offset 3969
	 */
	scaled_channel<uint8_t, 10, 1> rollingLaunchRampOutTime;
	/**
	 * RPM above the captured arming RPM where spark skip reaches 100%. Zero requests a hard cut at the captured RPM.
	 * units: rpm
	 * offset 3970
	 */
	uint16_t rollingLaunchRpmWindow;
	/**
	 * Minimum RPM while the trigger is held. Crossing this gate can arm without another button press.
	 * units: rpm
	 * offset 3972
	 */
	uint16_t rollingLaunchMinArmRpm;
	/**
	 * Maximum captured target RPM. The normal rev limiter remains independent.
	 * units: rpm
	 * offset 3974
	 */
	uint16_t rollingLaunchMaxRpm;
	/**
	 * Minimum vehicle speed while the trigger is held. Requires valid vehicle speed.
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 3976
	 */
	uint16_t rollingLaunchMinVss;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3978
	 */
	uint8_t alignmentFill_at_3978[2] = {};
	/**
	 * Exponential smoothing applied independently to TPS1 and TPS2 on each resolved sensor read.
	 * 1 passes readings through. Lower values add smoothing and feedback delay. This is not a fixed-rate filter.
	 * offset 3980
	 */
	float tpsExpAverageAlpha;
	/**
	 * If TPS changes by at least this much within tpsExpAverageResetTimeMs, the ExpAverage filter resets and jumps straight to the new raw value instead of smoothing into it. Set to 0 to disable.
	 * units: %
	 * offset 3984
	 */
	float tpsExpAverageResetThreshold;
	/**
	 * Time window for tpsExpAverageResetThreshold - a change of that size within this many milliseconds triggers an immediate ExpAverage reset. Set to 0 to disable.
	 * units: ms
	 * offset 3988
	 */
	float tpsExpAverageResetTimeMs;
	/**
	 * Pull ignition timing while the TPS acceleration-enrichment threshold is exceeded, then decay the retard to zero. This uses the TPS delta and lookback, not acoustic knock detection.
	offset 3992 bit 0 */
	bool burstKnockEnabled : 1 {};
	/**
	offset 3992 bit 1 */
	bool unusedBit_1259_1 : 1 {};
	/**
	offset 3992 bit 2 */
	bool unusedBit_1259_2 : 1 {};
	/**
	offset 3992 bit 3 */
	bool unusedBit_1259_3 : 1 {};
	/**
	offset 3992 bit 4 */
	bool unusedBit_1259_4 : 1 {};
	/**
	offset 3992 bit 5 */
	bool unusedBit_1259_5 : 1 {};
	/**
	offset 3992 bit 6 */
	bool unusedBit_1259_6 : 1 {};
	/**
	offset 3992 bit 7 */
	bool unusedBit_1259_7 : 1 {};
	/**
	offset 3992 bit 8 */
	bool unusedBit_1259_8 : 1 {};
	/**
	offset 3992 bit 9 */
	bool unusedBit_1259_9 : 1 {};
	/**
	offset 3992 bit 10 */
	bool unusedBit_1259_10 : 1 {};
	/**
	offset 3992 bit 11 */
	bool unusedBit_1259_11 : 1 {};
	/**
	offset 3992 bit 12 */
	bool unusedBit_1259_12 : 1 {};
	/**
	offset 3992 bit 13 */
	bool unusedBit_1259_13 : 1 {};
	/**
	offset 3992 bit 14 */
	bool unusedBit_1259_14 : 1 {};
	/**
	offset 3992 bit 15 */
	bool unusedBit_1259_15 : 1 {};
	/**
	offset 3992 bit 16 */
	bool unusedBit_1259_16 : 1 {};
	/**
	offset 3992 bit 17 */
	bool unusedBit_1259_17 : 1 {};
	/**
	offset 3992 bit 18 */
	bool unusedBit_1259_18 : 1 {};
	/**
	offset 3992 bit 19 */
	bool unusedBit_1259_19 : 1 {};
	/**
	offset 3992 bit 20 */
	bool unusedBit_1259_20 : 1 {};
	/**
	offset 3992 bit 21 */
	bool unusedBit_1259_21 : 1 {};
	/**
	offset 3992 bit 22 */
	bool unusedBit_1259_22 : 1 {};
	/**
	offset 3992 bit 23 */
	bool unusedBit_1259_23 : 1 {};
	/**
	offset 3992 bit 24 */
	bool unusedBit_1259_24 : 1 {};
	/**
	offset 3992 bit 25 */
	bool unusedBit_1259_25 : 1 {};
	/**
	offset 3992 bit 26 */
	bool unusedBit_1259_26 : 1 {};
	/**
	offset 3992 bit 27 */
	bool unusedBit_1259_27 : 1 {};
	/**
	offset 3992 bit 28 */
	bool unusedBit_1259_28 : 1 {};
	/**
	offset 3992 bit 29 */
	bool unusedBit_1259_29 : 1 {};
	/**
	offset 3992 bit 30 */
	bool unusedBit_1259_30 : 1 {};
	/**
	offset 3992 bit 31 */
	bool unusedBit_1259_31 : 1 {};
	/**
	 * Linear decay time measured from the last above-threshold TPS sample. Zero removes retard as soon as the transient ends.
	 * units: s
	 * offset 3996
	 */
	scaled_channel<uint8_t, 10, 1> burstKnockDecayTime;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 3997
	 */
	uint8_t alignmentFill_at_3997[3] = {};
	/**
	 * Ghost Cam: master enable. Requires the Engine State Machine.
	offset 4000 bit 0 */
	bool ghostCamEnabled : 1 {};
	/**
	offset 4000 bit 1 */
	bool unusedBit_1293_1 : 1 {};
	/**
	offset 4000 bit 2 */
	bool unusedBit_1293_2 : 1 {};
	/**
	offset 4000 bit 3 */
	bool unusedBit_1293_3 : 1 {};
	/**
	offset 4000 bit 4 */
	bool unusedBit_1293_4 : 1 {};
	/**
	offset 4000 bit 5 */
	bool unusedBit_1293_5 : 1 {};
	/**
	offset 4000 bit 6 */
	bool unusedBit_1293_6 : 1 {};
	/**
	offset 4000 bit 7 */
	bool unusedBit_1293_7 : 1 {};
	/**
	offset 4000 bit 8 */
	bool unusedBit_1293_8 : 1 {};
	/**
	offset 4000 bit 9 */
	bool unusedBit_1293_9 : 1 {};
	/**
	offset 4000 bit 10 */
	bool unusedBit_1293_10 : 1 {};
	/**
	offset 4000 bit 11 */
	bool unusedBit_1293_11 : 1 {};
	/**
	offset 4000 bit 12 */
	bool unusedBit_1293_12 : 1 {};
	/**
	offset 4000 bit 13 */
	bool unusedBit_1293_13 : 1 {};
	/**
	offset 4000 bit 14 */
	bool unusedBit_1293_14 : 1 {};
	/**
	offset 4000 bit 15 */
	bool unusedBit_1293_15 : 1 {};
	/**
	offset 4000 bit 16 */
	bool unusedBit_1293_16 : 1 {};
	/**
	offset 4000 bit 17 */
	bool unusedBit_1293_17 : 1 {};
	/**
	offset 4000 bit 18 */
	bool unusedBit_1293_18 : 1 {};
	/**
	offset 4000 bit 19 */
	bool unusedBit_1293_19 : 1 {};
	/**
	offset 4000 bit 20 */
	bool unusedBit_1293_20 : 1 {};
	/**
	offset 4000 bit 21 */
	bool unusedBit_1293_21 : 1 {};
	/**
	offset 4000 bit 22 */
	bool unusedBit_1293_22 : 1 {};
	/**
	offset 4000 bit 23 */
	bool unusedBit_1293_23 : 1 {};
	/**
	offset 4000 bit 24 */
	bool unusedBit_1293_24 : 1 {};
	/**
	offset 4000 bit 25 */
	bool unusedBit_1293_25 : 1 {};
	/**
	offset 4000 bit 26 */
	bool unusedBit_1293_26 : 1 {};
	/**
	offset 4000 bit 27 */
	bool unusedBit_1293_27 : 1 {};
	/**
	offset 4000 bit 28 */
	bool unusedBit_1293_28 : 1 {};
	/**
	offset 4000 bit 29 */
	bool unusedBit_1293_29 : 1 {};
	/**
	offset 4000 bit 30 */
	bool unusedBit_1293_30 : 1 {};
	/**
	offset 4000 bit 31 */
	bool unusedBit_1293_31 : 1 {};
	/**
	 * Ghost Cam: hardware activation switch, OR-ed with setGhostCamTrigger(1). Asserting either while the engine is idling engages Ghost Cam. Unassigned allows Lua-only activation.
	 * offset 4004
	 */
	switch_input_pin_e ghostCamActivatePin;
	/**
	 * offset 4006
	 */
	pin_input_mode_e ghostCamActivatePinMode;
	/**
	 * Ghost Cam: minimum coolant temperature required to engage. Below this the mode cannot activate.
	 * units: deg C
	 * offset 4007
	 */
	int8_t ghostCamCltMin;
	/**
	 * Ghost Cam: open-loop idle valve base duty override. Replaces the CLT-table idle position while active (closed-loop idle correction still adds on top).
	 * units: %
	 * offset 4008
	 */
	scaled_channel<uint8_t, 1, 1> ghostCamIdleBaseDuty;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 4009
	 */
	uint8_t alignmentFill_at_4009[1] = {};
	/**
	 * Ghost Cam: idle RPM target override. Used as the closed-loop idle RPM setpoint while active.
	 * units: rpm
	 * offset 4010
	 */
	uint16_t ghostCamIdleRpm;
	/**
	 * Ghost Cam: AFR target override. Short term trim stays active and chases this target.
	 * units: AFR
	 * offset 4012
	 */
	float ghostCamTargetAfr;
	/**
	 * Ghost Cam: VVT intake cam target override. Cam overlap is the primary lope mechanism on VVT engines.
	 * units: deg
	 * offset 4016
	 */
	float ghostCamIntakeCamAngle;
	/**
	 * Ghost Cam: VVT exhaust cam target override.
	 * units: deg
	 * offset 4020
	 */
	float ghostCamExhaustCamAngle;
	/**
	 * Ghost Cam: idle ignition timing PID used in place of the normal idle timing PID while active. Output is degrees of advance per rpm of error.
	 * offset 4024
	 */
	pid_s ghostCamTimingPid;
	/**
	 * Engine SM: TPS threshold above which the engine is at Wide Open Throttle.
	 * units: %
	 * offset 4044
	 */
	uint8_t smWotTpsThreshold;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 4045
	 */
	uint8_t alignmentFill_at_4045[3] = {};
	/**
	 * Engine SM: drive STFT region selection from the live SM state (Idle/Overrun/WOT/Cruise) instead of the RPM/load region thresholds. The per-region STFT settings (time constant, max add/remove) are reused unchanged.
	offset 4048 bit 0 */
	bool stateBasedStft : 1 {};
	/**
	 * Engine SM: a second clutch switch is also wired (e.g. both Clutch-Up and Clutch-Down, not just whichever is selected below). Lets shift detection open the window on the earliest available press edge and close it on the earliest available release edge, instead of relying solely on the configured switch's own edges.
	offset 4048 bit 1 */
	bool smSecondClutchSwitchAvailable : 1 {};
	/**
	 * Engine SM: while the shift latch (smShiftLatchTimeMs) is active, a fresh Clutch-Down full-press resets it back to the full duration instead of letting it expire -- keeps Upshifting/Downshifting asserted through a flurry of quick consecutive shifts. Requires smSecondClutchSwitchAvailable (both Clutch-Up and Clutch-Down wired).
	offset 4048 bit 2 */
	bool smRelatchOnClutchDown : 1 {};
	/**
	offset 4048 bit 3 */
	bool unusedBit_1339_3 : 1 {};
	/**
	offset 4048 bit 4 */
	bool unusedBit_1339_4 : 1 {};
	/**
	offset 4048 bit 5 */
	bool unusedBit_1339_5 : 1 {};
	/**
	offset 4048 bit 6 */
	bool unusedBit_1339_6 : 1 {};
	/**
	offset 4048 bit 7 */
	bool unusedBit_1339_7 : 1 {};
	/**
	offset 4048 bit 8 */
	bool unusedBit_1339_8 : 1 {};
	/**
	offset 4048 bit 9 */
	bool unusedBit_1339_9 : 1 {};
	/**
	offset 4048 bit 10 */
	bool unusedBit_1339_10 : 1 {};
	/**
	offset 4048 bit 11 */
	bool unusedBit_1339_11 : 1 {};
	/**
	offset 4048 bit 12 */
	bool unusedBit_1339_12 : 1 {};
	/**
	offset 4048 bit 13 */
	bool unusedBit_1339_13 : 1 {};
	/**
	offset 4048 bit 14 */
	bool unusedBit_1339_14 : 1 {};
	/**
	offset 4048 bit 15 */
	bool unusedBit_1339_15 : 1 {};
	/**
	offset 4048 bit 16 */
	bool unusedBit_1339_16 : 1 {};
	/**
	offset 4048 bit 17 */
	bool unusedBit_1339_17 : 1 {};
	/**
	offset 4048 bit 18 */
	bool unusedBit_1339_18 : 1 {};
	/**
	offset 4048 bit 19 */
	bool unusedBit_1339_19 : 1 {};
	/**
	offset 4048 bit 20 */
	bool unusedBit_1339_20 : 1 {};
	/**
	offset 4048 bit 21 */
	bool unusedBit_1339_21 : 1 {};
	/**
	offset 4048 bit 22 */
	bool unusedBit_1339_22 : 1 {};
	/**
	offset 4048 bit 23 */
	bool unusedBit_1339_23 : 1 {};
	/**
	offset 4048 bit 24 */
	bool unusedBit_1339_24 : 1 {};
	/**
	offset 4048 bit 25 */
	bool unusedBit_1339_25 : 1 {};
	/**
	offset 4048 bit 26 */
	bool unusedBit_1339_26 : 1 {};
	/**
	offset 4048 bit 27 */
	bool unusedBit_1339_27 : 1 {};
	/**
	offset 4048 bit 28 */
	bool unusedBit_1339_28 : 1 {};
	/**
	offset 4048 bit 29 */
	bool unusedBit_1339_29 : 1 {};
	/**
	offset 4048 bit 30 */
	bool unusedBit_1339_30 : 1 {};
	/**
	offset 4048 bit 31 */
	bool unusedBit_1339_31 : 1 {};
	/**
	 * Engine SM: Clutch switch that signals an upshift. 'Clutch Up' opens the shift window when the pedal leaves rest (falling edge, drivetrain still locked) and closes it when the pedal returns to rest
	 * units: 'Clutch Down' opens the window on full press and closes it on release. Flat-shift torque reduction always overrides this.
	 * offset 4052
	 */
	sm_clutch_switch_e smUpshiftClutchSwitch;
	/**
	 * Engine SM: Clutch switch that signals a downshift.
	 * offset 4053
	 */
	sm_clutch_switch_e smDownshiftClutchSwitch;
	/**
	 * Engine SM: Signal source for the shift-direction accumulator. RPM Rate: accumulates positive/negative based on engine RPM rate of change. VSS Rate: accumulates based on vehicle speed rate of change (needs VSS sensor).
	 * offset 4054
	 */
	sm_shift_detection_mode_e smShiftDetectionMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 4055
	 */
	uint8_t alignmentFill_at_4055[1] = {};
	/**
	 * Engine SM: RPM/s rate threshold to enter the Accelerating state. Also the accumulator gain normalizer while accelerating -- at exactly this rate the accumulator climbs at smAccumulatorGain pct/s, faster rates climb proportionally faster. 0 disables the Accelerating state. In VSS Rate mode this numeric value also normalizes the accumulator signal in km/h/s.
	 * units: RPM/s
	 * offset 4056
	 */
	int16_t smAccelRateThreshold;
	/**
	 * Engine SM: RPM/s rate threshold to enter the Decelerating state (RPM falling faster than this). Also the accumulator normalizer in Overrun. 0 disables the Decelerating state. In VSS Rate mode this numeric value also normalizes the accumulator signal in km/h/s.
	 * units: RPM/s
	 * offset 4058
	 */
	int16_t smDecelRateThreshold;
	/**
	 * Engine SM: Time window used to compute RPM rate of change (RPM/s, "RPM/t") for Accelerating/Decelerating state detection and the RPM-rate shift-accumulator signal. Larger values smooth out sensor/tooth noise at the cost of slower response, smaller values track faster but are noisier. Internally floored to one slow-callback tick (50 ms). smAccelRateThreshold/smDecelRateThreshold stay in RPM/s regardless of this setting and do not need re-tuning when it changes.
	 * units: ms
	 * offset 4060
	 */
	uint16_t smRpmRateWindowMs;
	/**
	 * Engine SM: once shift direction is confirmed, hold Upshifting/Downshifting true for at least this long. 0 = no latch.
	 * units: ms
	 * offset 4062
	 */
	uint16_t smShiftLatchTimeMs;
	/**
	 * Engine SM: time to hold the Transient state after the accel-enrichment threshold drops. 0 = no hold.
	 * units: ms
	 * offset 4064
	 */
	uint16_t smTransientHoldTimeMs;
	/**
	 * Engine SM: VSS Rate mode only -- minimum vehicle speed. Below this the accumulator decays instead of accumulating. 0 = no minimum.
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 4066
	 */
	uint16_t smShiftMinVss;
	/**
	 * Engine SM: Accumulator must reach or exceed this value (0..100) to confirm an upshift. The accumulator runs from -100 to +100.
	 * offset 4068
	 */
	int8_t smAccumulatorUpshiftThreshold;
	/**
	 * Engine SM: Accumulator must reach or fall below the negative of this value (0..100) to confirm a downshift.
	 * offset 4069
	 */
	int8_t smAccumulatorDownshiftThreshold;
	/**
	 * Engine SM: once the Accelerating rate threshold is met, hold the Accelerating state for at least this long after the rate drops back below threshold. A fresh threshold crossing during the hold resets it back to the full duration. Broken immediately by a lift into the Coasting/Overrun phase, so a stale hold can never mask Overrun/DFCO. 0 = no hold (raw signal, legacy behavior).
	 * units: ms
	 * offset 4070
	 */
	uint16_t smAccelHoldMs;
	/**
	 * Engine SM: Accumulator climb rate in %/s per 1x threshold ratio. At exactly the threshold rate, the accumulator changes by this many %/s. Larger = faster response.
	 * units: %/s
	 * offset 4072
	 */
	float smAccumulatorGain;
	/**
	 * Engine SM: Rate at which the accumulator decays toward 0 (%/s) when the signal is within the �threshold dead-band. Larger = faster decay.
	 * units: %/s
	 * offset 4076
	 */
	float smAccumulatorDecayRate;
	/**
	 * Engine SM: once continuously in the Accelerating state for this long, a still-negative accumulator (left over from a prior decel run) is forced to 0 instead of waiting for it to decay/climb across zero on its own. Symmetrically, once continuously in Decelerating or Overrun for this long, a still-positive accumulator is forced to 0. Lets a same-gear direction reversal (e.g. a long overrun immediately followed by acceleration) shed a large stale opposite-sign accumulator quickly, rather than needing an equally long run the other way to null it out and risking a stale shift-direction call (e.g. a spurious downshift blip on clutch-in right after tipping back into the throttle). 0 = disabled (legacy decay/cross-only behavior).
	 * units: ms
	 * offset 4080
	 */
	uint16_t smAccumulatorSnapTimeMs;
	/**
	 * Engine Temperature Overlay: CLT below this is Cold engine. Between this and smHotTempThreshold is Operating temperature.
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 4082
	 */
	int16_t smColdTempThreshold;
	/**
	 * Engine Temperature Overlay: CLT above this is Hot engine. Below smColdTempThreshold is Cold, between both is Operating temperature.
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 4084
	 */
	int16_t smHotTempThreshold;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 4086
	 */
	uint8_t alignmentFill_at_4086[2] = {};
	/**
	 * Add an AFR offset according to continuous time in the Engine State Machine WOT state. Requires Enable Engine State Machine. Negative values richen; positive values lean. Leaving WOT resets the timer and offset.
	offset 4088 bit 0 */
	bool wotEnrichmentEnabled : 1 {};
	/**
	offset 4088 bit 1 */
	bool unusedBit_1388_1 : 1 {};
	/**
	offset 4088 bit 2 */
	bool unusedBit_1388_2 : 1 {};
	/**
	offset 4088 bit 3 */
	bool unusedBit_1388_3 : 1 {};
	/**
	offset 4088 bit 4 */
	bool unusedBit_1388_4 : 1 {};
	/**
	offset 4088 bit 5 */
	bool unusedBit_1388_5 : 1 {};
	/**
	offset 4088 bit 6 */
	bool unusedBit_1388_6 : 1 {};
	/**
	offset 4088 bit 7 */
	bool unusedBit_1388_7 : 1 {};
	/**
	offset 4088 bit 8 */
	bool unusedBit_1388_8 : 1 {};
	/**
	offset 4088 bit 9 */
	bool unusedBit_1388_9 : 1 {};
	/**
	offset 4088 bit 10 */
	bool unusedBit_1388_10 : 1 {};
	/**
	offset 4088 bit 11 */
	bool unusedBit_1388_11 : 1 {};
	/**
	offset 4088 bit 12 */
	bool unusedBit_1388_12 : 1 {};
	/**
	offset 4088 bit 13 */
	bool unusedBit_1388_13 : 1 {};
	/**
	offset 4088 bit 14 */
	bool unusedBit_1388_14 : 1 {};
	/**
	offset 4088 bit 15 */
	bool unusedBit_1388_15 : 1 {};
	/**
	offset 4088 bit 16 */
	bool unusedBit_1388_16 : 1 {};
	/**
	offset 4088 bit 17 */
	bool unusedBit_1388_17 : 1 {};
	/**
	offset 4088 bit 18 */
	bool unusedBit_1388_18 : 1 {};
	/**
	offset 4088 bit 19 */
	bool unusedBit_1388_19 : 1 {};
	/**
	offset 4088 bit 20 */
	bool unusedBit_1388_20 : 1 {};
	/**
	offset 4088 bit 21 */
	bool unusedBit_1388_21 : 1 {};
	/**
	offset 4088 bit 22 */
	bool unusedBit_1388_22 : 1 {};
	/**
	offset 4088 bit 23 */
	bool unusedBit_1388_23 : 1 {};
	/**
	offset 4088 bit 24 */
	bool unusedBit_1388_24 : 1 {};
	/**
	offset 4088 bit 25 */
	bool unusedBit_1388_25 : 1 {};
	/**
	offset 4088 bit 26 */
	bool unusedBit_1388_26 : 1 {};
	/**
	offset 4088 bit 27 */
	bool unusedBit_1388_27 : 1 {};
	/**
	offset 4088 bit 28 */
	bool unusedBit_1388_28 : 1 {};
	/**
	offset 4088 bit 29 */
	bool unusedBit_1388_29 : 1 {};
	/**
	offset 4088 bit 30 */
	bool unusedBit_1388_30 : 1 {};
	/**
	offset 4088 bit 31 */
	bool unusedBit_1388_31 : 1 {};
	/**
	 * Continuous time in WOT, capped at 30 seconds.
	 * units: s
	 * offset 4092
	 */
	float wotEnrichmentTimeBins[WOT_ENRICHMENT_SIZE] = {};
	/**
	 * Offset added to the target AFR after the fuel-dependent stoichiometric conversion. This is an AFR change, not a fuel percentage.
	 * units: afr
	 * offset 4124
	 */
	float wotEnrichmentAfrAdder[WOT_ENRICHMENT_SIZE] = {};
	/**
	 * VVT Advanced Mode: master enable. Replaces the fixed PID offset (Hold Duty) with an oil-pressure-based base duty curve, and the fixed PID P factor with a distance-from-target P factor curve.
	offset 4156 bit 0 */
	bool vvtAdvancedModeEnabled : 1 {};
	/**
	offset 4156 bit 1 */
	bool unusedBit_1422_1 : 1 {};
	/**
	offset 4156 bit 2 */
	bool unusedBit_1422_2 : 1 {};
	/**
	offset 4156 bit 3 */
	bool unusedBit_1422_3 : 1 {};
	/**
	offset 4156 bit 4 */
	bool unusedBit_1422_4 : 1 {};
	/**
	offset 4156 bit 5 */
	bool unusedBit_1422_5 : 1 {};
	/**
	offset 4156 bit 6 */
	bool unusedBit_1422_6 : 1 {};
	/**
	offset 4156 bit 7 */
	bool unusedBit_1422_7 : 1 {};
	/**
	offset 4156 bit 8 */
	bool unusedBit_1422_8 : 1 {};
	/**
	offset 4156 bit 9 */
	bool unusedBit_1422_9 : 1 {};
	/**
	offset 4156 bit 10 */
	bool unusedBit_1422_10 : 1 {};
	/**
	offset 4156 bit 11 */
	bool unusedBit_1422_11 : 1 {};
	/**
	offset 4156 bit 12 */
	bool unusedBit_1422_12 : 1 {};
	/**
	offset 4156 bit 13 */
	bool unusedBit_1422_13 : 1 {};
	/**
	offset 4156 bit 14 */
	bool unusedBit_1422_14 : 1 {};
	/**
	offset 4156 bit 15 */
	bool unusedBit_1422_15 : 1 {};
	/**
	offset 4156 bit 16 */
	bool unusedBit_1422_16 : 1 {};
	/**
	offset 4156 bit 17 */
	bool unusedBit_1422_17 : 1 {};
	/**
	offset 4156 bit 18 */
	bool unusedBit_1422_18 : 1 {};
	/**
	offset 4156 bit 19 */
	bool unusedBit_1422_19 : 1 {};
	/**
	offset 4156 bit 20 */
	bool unusedBit_1422_20 : 1 {};
	/**
	offset 4156 bit 21 */
	bool unusedBit_1422_21 : 1 {};
	/**
	offset 4156 bit 22 */
	bool unusedBit_1422_22 : 1 {};
	/**
	offset 4156 bit 23 */
	bool unusedBit_1422_23 : 1 {};
	/**
	offset 4156 bit 24 */
	bool unusedBit_1422_24 : 1 {};
	/**
	offset 4156 bit 25 */
	bool unusedBit_1422_25 : 1 {};
	/**
	offset 4156 bit 26 */
	bool unusedBit_1422_26 : 1 {};
	/**
	offset 4156 bit 27 */
	bool unusedBit_1422_27 : 1 {};
	/**
	offset 4156 bit 28 */
	bool unusedBit_1422_28 : 1 {};
	/**
	offset 4156 bit 29 */
	bool unusedBit_1422_29 : 1 {};
	/**
	offset 4156 bit 30 */
	bool unusedBit_1422_30 : 1 {};
	/**
	offset 4156 bit 31 */
	bool unusedBit_1422_31 : 1 {};
	/**
	 * Intake VVT integral minimum. Applies in both basic and advanced modes.
	 * units: %
	 * offset 4160
	 */
	int16_t vvtIntake_iTermMin;
	/**
	 * Intake VVT integral maximum. Applies in both basic and advanced modes.
	 * units: %
	 * offset 4162
	 */
	int16_t vvtIntake_iTermMax;
	/**
	 * Exhaust VVT integral minimum. Applies in both basic and advanced modes.
	 * units: %
	 * offset 4164
	 */
	int16_t vvtExhaust_iTermMin;
	/**
	 * Exhaust VVT integral maximum. Applies in both basic and advanced modes.
	 * units: %
	 * offset 4166
	 */
	int16_t vvtExhaust_iTermMax;
	/**
	 * Overrun uses the TPS, RPM and vehicle-speed thresholds below. Decel requires the engine state machine Decelerating state, or RPM falling faster than the Decel RPM rate threshold when no vehicle-speed sensor is configured. Decel does not use the overrun TPS/RPM/speed/gear gates. Both accepts either path. Coolant, MAP, tuning and Lua guards apply in all modes. Active state-machine shifts suppress fuel cut.
	 * offset 4168
	 */
	dfco_fuel_cut_mode_e dfcoFuelCutMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 4169
	 */
	uint8_t alignmentFill_at_4169[3] = {};
	/**
	 * Require a valid DetectedGear greater than zero for the Overrun path. Neutral, unknown or invalid gear prevents overrun fuel cut. Configure gear detection before enabling. Does not restrict the Decel path.
	offset 4172 bit 0 */
	bool coastingFuelCutRequiresGear : 1 {};
	/**
	offset 4172 bit 1 */
	bool unusedBit_1460_1 : 1 {};
	/**
	offset 4172 bit 2 */
	bool unusedBit_1460_2 : 1 {};
	/**
	offset 4172 bit 3 */
	bool unusedBit_1460_3 : 1 {};
	/**
	offset 4172 bit 4 */
	bool unusedBit_1460_4 : 1 {};
	/**
	offset 4172 bit 5 */
	bool unusedBit_1460_5 : 1 {};
	/**
	offset 4172 bit 6 */
	bool unusedBit_1460_6 : 1 {};
	/**
	offset 4172 bit 7 */
	bool unusedBit_1460_7 : 1 {};
	/**
	offset 4172 bit 8 */
	bool unusedBit_1460_8 : 1 {};
	/**
	offset 4172 bit 9 */
	bool unusedBit_1460_9 : 1 {};
	/**
	offset 4172 bit 10 */
	bool unusedBit_1460_10 : 1 {};
	/**
	offset 4172 bit 11 */
	bool unusedBit_1460_11 : 1 {};
	/**
	offset 4172 bit 12 */
	bool unusedBit_1460_12 : 1 {};
	/**
	offset 4172 bit 13 */
	bool unusedBit_1460_13 : 1 {};
	/**
	offset 4172 bit 14 */
	bool unusedBit_1460_14 : 1 {};
	/**
	offset 4172 bit 15 */
	bool unusedBit_1460_15 : 1 {};
	/**
	offset 4172 bit 16 */
	bool unusedBit_1460_16 : 1 {};
	/**
	offset 4172 bit 17 */
	bool unusedBit_1460_17 : 1 {};
	/**
	offset 4172 bit 18 */
	bool unusedBit_1460_18 : 1 {};
	/**
	offset 4172 bit 19 */
	bool unusedBit_1460_19 : 1 {};
	/**
	offset 4172 bit 20 */
	bool unusedBit_1460_20 : 1 {};
	/**
	offset 4172 bit 21 */
	bool unusedBit_1460_21 : 1 {};
	/**
	offset 4172 bit 22 */
	bool unusedBit_1460_22 : 1 {};
	/**
	offset 4172 bit 23 */
	bool unusedBit_1460_23 : 1 {};
	/**
	offset 4172 bit 24 */
	bool unusedBit_1460_24 : 1 {};
	/**
	offset 4172 bit 25 */
	bool unusedBit_1460_25 : 1 {};
	/**
	offset 4172 bit 26 */
	bool unusedBit_1460_26 : 1 {};
	/**
	offset 4172 bit 27 */
	bool unusedBit_1460_27 : 1 {};
	/**
	offset 4172 bit 28 */
	bool unusedBit_1460_28 : 1 {};
	/**
	offset 4172 bit 29 */
	bool unusedBit_1460_29 : 1 {};
	/**
	offset 4172 bit 30 */
	bool unusedBit_1460_30 : 1 {};
	/**
	offset 4172 bit 31 */
	bool unusedBit_1460_31 : 1 {};
	/**
	 * Single relay preserves normal priming and engine-motion control. Dual stages a second relay. PWM regulates low fuel pressure. Burn changes to mode, pins or PWM frequency before use.
	 * offset 4176
	 */
	fuel_pump_mode_e fuelPumpMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 4177
	 */
	uint8_t alignmentFill_at_4177[1] = {};
	/**
	 * Secondary pump relay output, used in Dual relay mode.
	 * offset 4178
	 */
	output_pin_e fuelPump2Pin;
	/**
	 * Secondary pump output polarity.
	 * offset 4180
	 */
	pin_output_mode_e fuelPump2PinMode;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 4181
	 */
	uint8_t alignmentFill_at_4181[1] = {};
	/**
	 * Secondary pump engages only when RPM, fueling load and TPS all exceed their thresholds.
	 * units: rpm
	 * offset 4182
	 */
	uint16_t secondaryFpActivationRpm;
	/**
	 * Fueling-load threshold for the secondary pump. Speed Density uses MAP in kPa, other fueling algorithms use their own load scale.
	 * units: load
	 * offset 4184
	 */
	uint16_t secondaryFpActivationLoad;
	/**
	 * TPS threshold for the secondary pump.
	 * units: %
	 * offset 4186
	 */
	uint8_t secondaryFpActivationTps;
	/**
	 * Secondary pump releases when any input falls below its activation threshold minus hysteresis.
	 * units: %
	 * offset 4187
	 */
	uint8_t secondaryFpTpsHysteresis;
	/**
	 * RPM release hysteresis for the secondary pump.
	 * units: rpm
	 * offset 4188
	 */
	uint16_t secondaryFpRpmHysteresis;
	/**
	 * Fueling-load release hysteresis for the secondary pump.
	 * units: load
	 * offset 4190
	 */
	uint16_t secondaryFpLoadHysteresis;
	/**
	 * PWM command frequency. Use a compatible pump controller or power driver and its specified frequency. Burn frequency changes.
	 * units: Hz
	 * offset 4192
	 */
	uint16_t fuelPumpPwmFrequency;
	/**
	 * Minimum duty while pressure control is active, including relief or an invalid control result. An inactive pump always receives zero duty.
	 * units: %
	 * offset 4194
	 */
	uint8_t fuelPumpMinDuty;
	/**
	 * Maximum running duty and key-on prime duty.
	 * units: %
	 * offset 4195
	 */
	uint8_t fuelPumpMaxDuty;
	/**
	 * Fuel-pressure PID correction added to the base-duty map. Output limits are signed duty corrections, not total pump duty.
	 * offset 4196
	 */
	pid_s fuelPumpControl;
	/**
	 * Minimum integral correction.
	 * units: %
	 * offset 4216
	 */
	int16_t fuelPump_iTermMin;
	/**
	 * Maximum integral correction.
	 * units: %
	 * offset 4218
	 */
	int16_t fuelPump_iTermMax;
	/**
	 * Hold minimum active duty during low-demand overpressure. Intended for returnless systems. Feedback resumes below the recovery threshold or when fuel demand increases.
	offset 4220 bit 0 */
	bool fuelPumpAggressiveRelief : 1 {};
	/**
	offset 4220 bit 1 */
	bool unusedBit_1509_1 : 1 {};
	/**
	offset 4220 bit 2 */
	bool unusedBit_1509_2 : 1 {};
	/**
	offset 4220 bit 3 */
	bool unusedBit_1509_3 : 1 {};
	/**
	offset 4220 bit 4 */
	bool unusedBit_1509_4 : 1 {};
	/**
	offset 4220 bit 5 */
	bool unusedBit_1509_5 : 1 {};
	/**
	offset 4220 bit 6 */
	bool unusedBit_1509_6 : 1 {};
	/**
	offset 4220 bit 7 */
	bool unusedBit_1509_7 : 1 {};
	/**
	offset 4220 bit 8 */
	bool unusedBit_1509_8 : 1 {};
	/**
	offset 4220 bit 9 */
	bool unusedBit_1509_9 : 1 {};
	/**
	offset 4220 bit 10 */
	bool unusedBit_1509_10 : 1 {};
	/**
	offset 4220 bit 11 */
	bool unusedBit_1509_11 : 1 {};
	/**
	offset 4220 bit 12 */
	bool unusedBit_1509_12 : 1 {};
	/**
	offset 4220 bit 13 */
	bool unusedBit_1509_13 : 1 {};
	/**
	offset 4220 bit 14 */
	bool unusedBit_1509_14 : 1 {};
	/**
	offset 4220 bit 15 */
	bool unusedBit_1509_15 : 1 {};
	/**
	offset 4220 bit 16 */
	bool unusedBit_1509_16 : 1 {};
	/**
	offset 4220 bit 17 */
	bool unusedBit_1509_17 : 1 {};
	/**
	offset 4220 bit 18 */
	bool unusedBit_1509_18 : 1 {};
	/**
	offset 4220 bit 19 */
	bool unusedBit_1509_19 : 1 {};
	/**
	offset 4220 bit 20 */
	bool unusedBit_1509_20 : 1 {};
	/**
	offset 4220 bit 21 */
	bool unusedBit_1509_21 : 1 {};
	/**
	offset 4220 bit 22 */
	bool unusedBit_1509_22 : 1 {};
	/**
	offset 4220 bit 23 */
	bool unusedBit_1509_23 : 1 {};
	/**
	offset 4220 bit 24 */
	bool unusedBit_1509_24 : 1 {};
	/**
	offset 4220 bit 25 */
	bool unusedBit_1509_25 : 1 {};
	/**
	offset 4220 bit 26 */
	bool unusedBit_1509_26 : 1 {};
	/**
	offset 4220 bit 27 */
	bool unusedBit_1509_27 : 1 {};
	/**
	offset 4220 bit 28 */
	bool unusedBit_1509_28 : 1 {};
	/**
	offset 4220 bit 29 */
	bool unusedBit_1509_29 : 1 {};
	/**
	offset 4220 bit 30 */
	bool unusedBit_1509_30 : 1 {};
	/**
	offset 4220 bit 31 */
	bool unusedBit_1509_31 : 1 {};
	/**
	 * Relief is eligible below this injected mass per cycle.
	 * units: mg
	 * offset 4224
	 */
	uint16_t fuelPumpReliefMaxInjectedMass;
	/**
	 * Engage relief above target pressure plus this value.
	 * units: kPa
	 * offset 4226
	 */
	uint16_t fuelPumpReliefEngageOverpressure;
	/**
	 * Release relief at or below target plus this value. Set below the engagement threshold.
	 * units: kPa
	 * offset 4228
	 */
	uint16_t fuelPumpReliefRecoverOverpressure;
	/**
	 * Maximum open-loop command before PID correction
	 * units: %
	 * offset 4230
	 */
	scaled_channel<uint8_t, 2, 1> gearBasedOpenLoopBoostLimiter[TCU_GEAR_COUNT] = {};
	/**
	 * Pressure added to the corrected boost target
	 * units: kPa
	 * offset 4240
	 */
	scaled_channel<int8_t, 1, 5> gearBasedClosedLoopBoostAdder[TCU_GEAR_COUNT] = {};
	/**
	 * Maximum absolute boost target
	 * units: kPa
	 * offset 4250
	 */
	scaled_channel<uint8_t, 1, 5> gearBasedClosedLoopBoostLimiter[TCU_GEAR_COUNT] = {};
};
static_assert(sizeof(engine_configuration_s) == 4260);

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
	 * offset 4260
	 */
	float tmfTable[TMF_RATIO_SIZE][TMF_SIZE] = {};
	/**
	 * offset 4276
	 */
	float tmfRatioBins[TMF_RATIO_SIZE] = {};
	/**
	 * offset 4284
	 */
	float tmfOpeningBins[TMF_SIZE] = {};
	/**
	 * units: mult
	 * offset 4292
	 */
	float postCrankingFactor[CRANKING_ENRICH_CLT_COUNT][CRANKING_ENRICH_COUNT] = {};
	/**
	 * units: count
	 * offset 4436
	 */
	uint16_t postCrankingDurationBins[CRANKING_ENRICH_COUNT] = {};
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 4448
	 */
	int16_t postCrankingCLTBins[CRANKING_ENRICH_CLT_COUNT] = {};
	/**
	 * target TPS value, 0 to 100%
	 * TODO: use int8 data date once we template interpolation method
	 * units: target TPS position
	 * offset 4460
	 */
	float etbBiasBins[ETB_BIAS_CURVE_LENGTH] = {};
	/**
	 * PWM bias, open loop component of PID closed loop control
	 * units: ETB duty cycle bias
	 * offset 4492
	 */
	float etbBiasValues[ETB_BIAS_CURVE_LENGTH] = {};
	/**
	 * target @#WG_NAME#@ value, 0 to 100%
	 * units: target DC position
	 * offset 4524
	 */
	int8_t dcWastegateBiasBins[ETB_BIAS_CURVE_LENGTH] = {};
	/**
	 * PWM bias, open loop component of PID closed loop control
	 * units: DC wastegate duty cycle bias
	 * offset 4532
	 */
	scaled_channel<int16_t, 100, 1> dcWastegateBiasValues[ETB_BIAS_CURVE_LENGTH] = {};
	/**
	 * units: %
	 * offset 4548
	 */
	scaled_channel<uint8_t, 20, 1> iacPidMultTable[IAC_PID_MULT_SIZE][IAC_PID_MULT_SIZE] = {};
	/**
	 * units: Load
	 * offset 4612
	 */
	uint8_t iacPidMultLoadBins[IAC_PID_MULT_SIZE] = {};
	/**
	 * units: RPM
	 * offset 4620
	 */
	scaled_channel<uint8_t, 1, 10> iacPidMultRpmBins[IAC_PID_MULT_RPM_SIZE] = {};
	/**
	 * On Single Coil or Wasted Spark setups you have to lower dwell at high RPM
	 * units: RPM
	 * offset 4628
	 */
	uint16_t sparkDwellRpmBins[DWELL_CURVE_SIZE] = {};
	/**
	 * units: ms
	 * offset 4644
	 */
	scaled_channel<uint16_t, 100, 1> sparkDwellValues[DWELL_CURVE_SIZE] = {};
	/**
	 * CLT-based target RPM for automatic idle controller
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 4660
	 */
	scaled_channel<int16_t, 1, 1> cltIdleRpmBins[CLT_CURVE_SIZE] = {};
	/**
	 * See idleRpmPid
	 * units: RPM
	 * offset 4692
	 */
	scaled_channel<uint8_t, 1, 20> cltIdleRpm[CLT_CURVE_SIZE] = {};
	/**
	 * units: deg
	 * offset 4708
	 */
	scaled_channel<int16_t, 10, 1> ignitionCltCorrTable[CLT_TIMING_LOAD_AXIS_SIZE][CLT_TIMING_TEMP_AXIS_SIZE] = {};
	/**
	 * CLT-based timing correction
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 4758
	 */
	scaled_channel<int16_t, 1, 1> ignitionCltCorrTempBins[CLT_TIMING_TEMP_AXIS_SIZE] = {};
	/**
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 4768
	 */
	scaled_channel<uint8_t, 1, 5> ignitionCltCorrLoadBins[CLT_TIMING_LOAD_AXIS_SIZE] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 4773
	 */
	uint8_t alignmentFill_at_4773[3] = {};
	/**
	 * units: x
	 * offset 4776
	 */
	float scriptCurve1Bins[SCRIPT_CURVE_16] = {};
	/**
	 * units: y
	 * offset 4840
	 */
	float scriptCurve1[SCRIPT_CURVE_16] = {};
	/**
	 * units: x
	 * offset 4904
	 */
	float scriptCurve2Bins[SCRIPT_CURVE_16] = {};
	/**
	 * units: y
	 * offset 4968
	 */
	float scriptCurve2[SCRIPT_CURVE_16] = {};
	/**
	 * units: x
	 * offset 5032
	 */
	float scriptCurve3Bins[SCRIPT_CURVE_8] = {};
	/**
	 * units: y
	 * offset 5064
	 */
	float scriptCurve3[SCRIPT_CURVE_8] = {};
	/**
	 * units: x
	 * offset 5096
	 */
	float scriptCurve4Bins[SCRIPT_CURVE_8] = {};
	/**
	 * units: y
	 * offset 5128
	 */
	float scriptCurve4[SCRIPT_CURVE_8] = {};
	/**
	 * units: x
	 * offset 5160
	 */
	float scriptCurve5Bins[SCRIPT_CURVE_8] = {};
	/**
	 * units: y
	 * offset 5192
	 */
	float scriptCurve5[SCRIPT_CURVE_8] = {};
	/**
	 * units: x
	 * offset 5224
	 */
	float scriptCurve6Bins[SCRIPT_CURVE_8] = {};
	/**
	 * units: y
	 * offset 5256
	 */
	float scriptCurve6[SCRIPT_CURVE_8] = {};
	/**
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 5288
	 */
	float baroCorrPressureBins[BARO_CORR_SIZE] = {};
	/**
	 * units: RPM
	 * offset 5304
	 */
	float baroCorrRpmBins[BARO_CORR_SIZE] = {};
	/**
	 * units: ratio
	 * offset 5320
	 */
	float baroCorrTable[BARO_CORR_SIZE][BARO_CORR_SIZE] = {};
	/**
	 * Cranking fuel correction coefficient based on TPS
	 * units: Ratio
	 * offset 5384
	 */
	float crankingTpsCoef[CRANKING_CURVE_SIZE] = {};
	/**
	 * units: %
	 * offset 5416
	 */
	float crankingTpsBins[CRANKING_CURVE_SIZE] = {};
	/**
	 * Optional timing advance table for Cranking (see useSeparateAdvanceForCranking)
	 * units: RPM
	 * offset 5448
	 */
	uint16_t crankingAdvanceBins[CRANKING_ADVANCE_CURVE_SIZE] = {};
	/**
	 * Optional timing advance table for Cranking (see useSeparateAdvanceForCranking)
	 * units: deg
	 * offset 5456
	 */
	scaled_channel<int16_t, 100, 1> crankingAdvance[CRANKING_ADVANCE_CURVE_SIZE] = {};
	/**
	 * RPM-based idle position for coasting
	 * units: RPM
	 * offset 5464
	 */
	scaled_channel<uint8_t, 1, 100> iacCoastingRpmBins[CLT_CURVE_SIZE] = {};
	/**
	 * RPM-based idle position for coasting
	 * units: %
	 * offset 5480
	 */
	scaled_channel<uint8_t, 2, 1> iacCoasting[CLT_CURVE_SIZE] = {};
	/**
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 5496
	 */
	uint16_t acIdlePressureBins[AC_IDLE_PRESSURE_CURVE_SIZE] = {};
	/**
	 * Idle air added while the A/C is on. Without a working A/C pressure sensor the first value is used.
	 * units: %
	 * offset 5512
	 */
	scaled_channel<uint8_t, 2, 1> acIdlePressureAdder[AC_IDLE_PRESSURE_CURVE_SIZE] = {};
	/**
	 * offset 5520
	 */
	scaled_channel<uint8_t, 2, 1> boostTableOpenLoop[BOOST_LOAD_COUNT][BOOST_RPM_COUNT] = {};
	/**
	 * units: RPM
	 * offset 5584
	 */
	scaled_channel<uint8_t, 1, 100> boostRpmBins[BOOST_RPM_COUNT] = {};
	/**
	 * offset 5592
	 */
	uint16_t boostOpenLoopLoadBins[BOOST_LOAD_COUNT] = {};
	/**
	 * offset 5608
	 */
	scaled_channel<uint8_t, 1, 2> boostTableClosedLoop[BOOST_LOAD_COUNT][BOOST_RPM_COUNT] = {};
	/**
	 * offset 5672
	 */
	uint16_t boostClosedLoopLoadBins[BOOST_LOAD_COUNT] = {};
	/**
	 * units: %
	 * offset 5688
	 */
	uint8_t pedalToTpsTable[PEDAL_TO_TPS_SIZE][PEDAL_TO_TPS_RPM_SIZE] = {};
	/**
	 * units: %
	 * offset 5752
	 */
	uint8_t pedalToTpsPedalBins[PEDAL_TO_TPS_SIZE] = {};
	/**
	 * units: RPM
	 * offset 5760
	 */
	scaled_channel<uint8_t, 1, 100> pedalToTpsRpmBins[PEDAL_TO_TPS_RPM_SIZE] = {};
	/**
	 * CLT-based cranking position %. The values in this curve represent a percentage of the ETB Maximum angle. e.g. If "ETB Idle Maximum Angle" is 10, a value of 70 means 7% ETB Position.
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 5768
	 */
	float cltCrankingCorrBins[CLT_CRANKING_CURVE_SIZE] = {};
	/**
	 * CLT-based cranking position %. The values in this curve represent a percentage of the ETB Maximum angle. e.g. If "ETB Idle Maximum Angle" is 10, a value of 70 means 7% ETB Position.
	 * units: percent
	 * offset 5800
	 */
	float cltCrankingCorr[CLT_CRANKING_CURVE_SIZE] = {};
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 5832
	 */
	float afterCrankingIACtaperDurationBins[CLT_CRANKING_TAPER_CURVE_SIZE] = {};
	/**
	 * This is the duration in cycles that the IAC will take to reach its normal idle position, it can be used to hold the idle higher for a few seconds after cranking to improve startup.
	 * Should be 100 once tune is better
	 * units: cycles
	 * offset 5856
	 */
	uint16_t afterCrankingIACtaperDuration[CLT_CRANKING_TAPER_CURVE_SIZE] = {};
	/**
	 * How many cycles to hold the cranking idle position before the taper to the normal idle position begins, by the same coolant temperatures as the taper duration. The taper duration is added after the hold. 0 = start the taper immediately.
	 * units: cycles
	 * offset 5868
	 */
	uint16_t afterCrankingIACtaperHoldDuration[CLT_CRANKING_TAPER_CURVE_SIZE] = {};
	/**
	 * Optional timing advance table for Idle (see useSeparateAdvanceForIdle)
	 * units: RPM
	 * offset 5880
	 */
	scaled_channel<uint8_t, 1, 50> idleAdvanceBins[IDLE_ADVANCE_CURVE_SIZE] = {};
	/**
	 * Optional timing advance table for Idle (see useSeparateAdvanceForIdle)
	 * units: deg
	 * offset 5888
	 */
	float idleAdvance[IDLE_ADVANCE_CURVE_SIZE] = {};
	/**
	 * units: RPM
	 * offset 5920
	 */
	scaled_channel<uint8_t, 1, 10> idleVeRpmBins[IDLE_VE_SIZE_RPM] = {};
	/**
	 * units: load
	 * offset 5924
	 */
	uint8_t idleVeLoadBins[IDLE_VE_SIZE] = {};
	/**
	 * units: %
	 * offset 5928
	 */
	scaled_channel<uint16_t, 10, 1> idleVeTable[IDLE_VE_SIZE][IDLE_VE_SIZE_RPM] = {};
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 5960
	 */
	float cltFuelCorrBins[CLT_FUEL_CURVE_SIZE] = {};
	/**
	 * units: ratio
	 * offset 6024
	 */
	float cltFuelCorr[CLT_FUEL_CURVE_SIZE] = {};
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 6088
	 */
	float iatFuelCorrBins[IAT_CURVE_SIZE] = {};
	/**
	 * units: ratio
	 * offset 6152
	 */
	float iatFuelCorr[IAT_CURVE_SIZE] = {};
	/**
	 * units: ratio
	 * offset 6216
	 */
	float crankingFuelCoef[CRANKING_CURVE_SIZE] = {};
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 6248
	 */
	float crankingFuelBins[CRANKING_CURVE_SIZE] = {};
	/**
	 * units: counter
	 * offset 6280
	 */
	float crankingCycleBins[CRANKING_CURVE_SIZE] = {};
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 6312
	 */
	int16_t crankingCycleFuelCltBins[CRANKING_CYCLE_CLT_SIZE] = {};
	/**
	 * Base mass of the per-cylinder fuel injected during cranking. This is then modified by the multipliers for IAT, TPS ect, to give the final cranking pulse width.
	 * A reasonable starting point is 60mg per liter per cylinder.
	 * ex: 2 liter 4 cyl = 500cc/cyl, so 30mg cranking fuel.
	 * units: mg
	 * offset 6320
	 */
	float crankingCycleBaseFuel[CRANKING_CYCLE_CLT_SIZE][CRANKING_CURVE_SIZE] = {};
	/**
	 * CLT-based idle position for simple manual idle controller
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 6448
	 */
	float cltIdleCorrBins[CLT_IDLE_TABLE_CLT_SIZE] = {};
	/**
	 * CLT-based idle position for simple manual idle controller
	 * units: %
	 * offset 6480
	 */
	float cltIdleCorrTable[CLT_IDLE_TABLE_RPM_SIZE][CLT_IDLE_TABLE_CLT_SIZE] = {};
	/**
	 * units: Target RPM
	 * offset 6544
	 */
	scaled_channel<uint8_t, 1, 100> rpmIdleCorrBins[CLT_IDLE_TABLE_RPM_SIZE] = {};
	/**
	 * Long Term Idle Trim (LTIT) multiplicativo para idle open loop
	 * units: %
	 * offset 6546
	 */
	scaled_channel<uint16_t, 10, 1> ltitTable[CLT_IDLE_TABLE_CLT_SIZE] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 6562
	 */
	uint8_t alignmentFill_at_6562[2] = {};
	/**
	 * Also known as MAF transfer function.
	 * kg/hour value.
	 * By the way 2.081989116 kg/h = 1 ft3/m
	 * units: kg/hour
	 * offset 6564
	 */
	float mafDecoding[MAF_DECODING_COUNT] = {};
	/**
	 * units: V
	 * offset 6692
	 */
	float mafDecodingBins[MAF_DECODING_COUNT] = {};
	/**
	 * units: deg
	 * offset 6820
	 */
	scaled_channel<int16_t, 10, 1> ignitionIatCorrTable[IAT_IGN_CORR_LOAD_COUNT][IAT_IGN_CORR_TEMP_COUNT] = {};
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 6948
	 */
	int8_t ignitionIatCorrTempBins[IAT_IGN_CORR_TEMP_COUNT] = {};
	/**
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 6956
	 */
	scaled_channel<uint8_t, 1, 5> ignitionIatCorrLoadBins[IAT_IGN_CORR_LOAD_COUNT] = {};
	/**
	 * Crank degrees relative to each cylinder's compression TDC: 0 = TDC, negative = before, positive = after.
	 * Injection timing control mode selects End, Start, or Center of the nominal pulse.
	 * On a four-stroke engine angles wrap every 720 degrees: -400 = +320, -250 = +470, +400 = -320. Valve timing depends on the camshaft and VVT.
	 * units: deg
	 * offset 6964
	 */
	int16_t injectionPhase[INJ_PHASE_LOAD_COUNT][INJ_PHASE_RPM_COUNT] = {};
	/**
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 7476
	 */
	uint16_t injPhaseLoadBins[INJ_PHASE_LOAD_COUNT] = {};
	/**
	 * units: RPM
	 * offset 7508
	 */
	uint16_t injPhaseRpmBins[INJ_PHASE_RPM_COUNT] = {};
	/**
	 * units: onoff
	 * offset 7540
	 */
	uint8_t tcuSolenoidTable[TCU_SOLENOID_COUNT][TCU_GEAR_COUNT] = {};
	/**
	 * This table represents MAP at a given TPS vs RPM, which we use if our MAP sensor has failed, or if we are using MAP Prediciton. 
	 *  This table should be a direct representation of MAP, you can tune it manually by disconnecting MAP sensor, and filling out the table with values that match an external gauge that shows MAP.
	 * Additionally, you can also use MLV to get the map values and/or generate the table for you
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 7600
	 */
	scaled_channel<uint16_t, 100, 1> mapEstimateTable[MAP_EST_LOAD_COUNT][MAP_EST_RPM_COUNT] = {};
	/**
	 * units: % TPS
	 * offset 8112
	 */
	scaled_channel<uint16_t, 100, 1> mapEstimateTpsBins[MAP_EST_LOAD_COUNT] = {};
	/**
	 * units: RPM
	 * offset 8144
	 */
	uint16_t mapEstimateRpmBins[MAP_EST_RPM_COUNT] = {};
	/**
	 * units: value
	 * offset 8176
	 */
	int8_t vvtTable1[VVT_TABLE_SIZE][VVT_TABLE_RPM_SIZE] = {};
	/**
	 * units: L
	 * offset 8240
	 */
	uint16_t vvtTable1LoadBins[VVT_TABLE_SIZE] = {};
	/**
	 * units: RPM
	 * offset 8256
	 */
	uint16_t vvtTable1RpmBins[VVT_TABLE_RPM_SIZE] = {};
	/**
	 * units: value
	 * offset 8272
	 */
	int8_t vvtTable2[VVT_TABLE_SIZE][VVT_TABLE_RPM_SIZE] = {};
	/**
	 * units: L
	 * offset 8336
	 */
	uint16_t vvtTable2LoadBins[VVT_TABLE_SIZE] = {};
	/**
	 * units: RPM
	 * offset 8352
	 */
	uint16_t vvtTable2RpmBins[VVT_TABLE_RPM_SIZE] = {};
	/**
	 * units: deg
	 * offset 8368
	 */
	scaled_channel<int16_t, 10, 1> ignitionTable[IGN_LOAD_COUNT][IGN_RPM_COUNT] = {};
	/**
	 * units: {bitStringValue(ignLoadUnitLabels, ignLoadUnitIdx)}
	 * offset 8880
	 */
	uint16_t ignitionLoadBins[IGN_LOAD_COUNT] = {};
	/**
	 * units: RPM
	 * offset 8912
	 */
	uint16_t ignitionRpmBins[IGN_RPM_COUNT] = {};
	/**
	 * units: %
	 * offset 8944
	 */
	scaled_channel<uint16_t, 10, 1> veTable[VE_LOAD_COUNT][VE_RPM_COUNT] = {};
	/**
	 * units: {bitStringValue(veLoadUnitLabels, veLoadUnitIdx)}
	 * offset 9456
	 */
	uint16_t veLoadBins[VE_LOAD_COUNT] = {};
	/**
	 * units: RPM
	 * offset 9488
	 */
	uint16_t veRpmBins[VE_RPM_COUNT] = {};
	/**
	 * units: {useLambdaOnInterface ? "lambda" : "afr"}
	 * offset 9520
	 */
	scaled_channel<uint8_t, 147, 1> lambdaTable[FUEL_LOAD_COUNT][FUEL_RPM_COUNT] = {};
	/**
	 * units: {bitStringValue(afrLoadUnitLabels, afrLoadUnitIdx)}
	 * offset 9776
	 */
	uint16_t lambdaLoadBins[FUEL_LOAD_COUNT] = {};
	/**
	 * units: RPM
	 * offset 9808
	 */
	uint16_t lambdaRpmBins[FUEL_RPM_COUNT] = {};
	/**
	 * X: previous TPS. Y: new TPS. MS Adder values are milliseconds. Percent Adder values are fractions: 0.20 adds 20% in sequential injection with neutral corrections. Injection-mode scaling also applies. MAP Prediction and Lua ignore this table. Changing modes reinterprets existing values.
	 * units: ms/frac
	 * offset 9840
	 */
	float tpsTpsAccelTable[TPS_TPS_ACCEL_TABLE][TPS_TPS_ACCEL_TABLE] = {};
	/**
	 * units: %
	 * offset 10096
	 */
	float tpsTpsAccelFromRpmBins[TPS_TPS_ACCEL_TABLE] = {};
	/**
	 * units: %
	 * offset 10128
	 */
	float tpsTpsAccelToRpmBins[TPS_TPS_ACCEL_TABLE] = {};
	/**
	 * units: value
	 * offset 10160
	 */
	float scriptTable1[SCRIPT_TABLE_8][SCRIPT_TABLE_8] = {};
	/**
	 * units: L
	 * offset 10416
	 */
	int16_t scriptTable1LoadBins[SCRIPT_TABLE_8] = {};
	/**
	 * units: RPM
	 * offset 10432
	 */
	int16_t scriptTable1RpmBins[SCRIPT_TABLE_8] = {};
	/**
	 * units: value
	 * offset 10448
	 */
	float scriptTable2[TABLE_2_LOAD_SIZE][TABLE_2_RPM_SIZE] = {};
	/**
	 * units: L
	 * offset 10704
	 */
	int16_t scriptTable2LoadBins[TABLE_2_LOAD_SIZE] = {};
	/**
	 * units: RPM
	 * offset 10720
	 */
	int16_t scriptTable2RpmBins[TABLE_2_RPM_SIZE] = {};
	/**
	 * units: value
	 * offset 10736
	 */
	uint8_t scriptTable3[TABLE_3_LOAD_SIZE][TABLE_3_RPM_SIZE] = {};
	/**
	 * units: L
	 * offset 10800
	 */
	int16_t scriptTable3LoadBins[TABLE_3_LOAD_SIZE] = {};
	/**
	 * units: RPM
	 * offset 10816
	 */
	int16_t scriptTable3RpmBins[TABLE_3_RPM_SIZE] = {};
	/**
	 * units: value
	 * offset 10832
	 */
	uint8_t scriptTable4[TABLE_4_LOAD_SIZE][TABLE_4_RPM_SIZE] = {};
	/**
	 * units: L
	 * offset 10912
	 */
	int16_t scriptTable4LoadBins[TABLE_4_LOAD_SIZE] = {};
	/**
	 * units: RPM
	 * offset 10928
	 */
	int16_t scriptTable4RpmBins[TABLE_4_RPM_SIZE] = {};
	/**
	 * units: {bitStringValue(ignLoadUnitLabels, ignLoadUnitIdx)}
	 * offset 10948
	 */
	uint16_t ignTrimLoadBins[IGN_TRIM_SIZE] = {};
	/**
	 * units: rpm
	 * offset 10956
	 */
	uint16_t ignTrimRpmBins[IGN_TRIM_SIZE] = {};
	/**
	 * offset 10964
	 */
	ign_cyl_trim_s ignTrims[MAX_CYLINDER_COUNT] = {};
	/**
	 * units: {bitStringValue(veLoadUnitLabels, veLoadUnitIdx)}
	 * offset 11156
	 */
	uint16_t fuelTrimLoadBins[FUEL_TRIM_SIZE] = {};
	/**
	 * units: rpm
	 * offset 11164
	 */
	uint16_t fuelTrimRpmBins[FUEL_TRIM_SIZE] = {};
	/**
	 * offset 11172
	 */
	fuel_cyl_trim_s fuelTrims[MAX_CYLINDER_COUNT] = {};
	/**
	 * units: ratio
	 * offset 11364
	 */
	scaled_channel<uint16_t, 100, 1> unusedCrankingFuelCoefE100[CRANKING_CURVE_SIZE] = {};
	/**
	 * Ethanol % axis (Y) for crankingFuelFlexTable.
	 * units: %
	 * offset 11380
	 */
	uint8_t crankingFuelFlexBins[CRANKING_FLEX_SIZE] = {};
	/**
	 * Cranking coolant multiplier as a function of coolant (X axis, shared crankingFuelBins) and ethanol % (Y axis, crankingFuelFlexBins). Used instead of crankingFuelCoef when flexCranking is enabled and a flex sensor is present.
	 * units: mult
	 * offset 11384
	 */
	scaled_channel<uint8_t, 50, 1> crankingFuelFlexTable[CRANKING_FLEX_SIZE][CRANKING_CURVE_SIZE] = {};
	/**
	 * units: Airmass
	 * offset 11416
	 */
	scaled_channel<uint8_t, 1, 5> tcu_pcAirmassBins[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11424
	 */
	uint8_t tcu_pcValsR[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11432
	 */
	uint8_t tcu_pcValsN[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11440
	 */
	uint8_t tcu_pcVals1[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11448
	 */
	uint8_t tcu_pcVals2[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11456
	 */
	uint8_t tcu_pcVals3[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11464
	 */
	uint8_t tcu_pcVals4[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11472
	 */
	uint8_t tcu_pcVals12[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11480
	 */
	uint8_t tcu_pcVals23[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11488
	 */
	uint8_t tcu_pcVals34[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11496
	 */
	uint8_t tcu_pcVals21[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11504
	 */
	uint8_t tcu_pcVals32[TCU_TABLE_WIDTH] = {};
	/**
	 * units: %
	 * offset 11512
	 */
	uint8_t tcu_pcVals43[TCU_TABLE_WIDTH] = {};
	/**
	 * units: TPS
	 * offset 11520
	 */
	uint8_t tcu_tccTpsBins[8] = {};
	/**
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 11528
	 */
	uint8_t tcu_tccLockSpeed[8] = {};
	/**
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 11536
	 */
	uint8_t tcu_tccUnlockSpeed[8] = {};
	/**
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 11544
	 */
	uint8_t tcu_32SpeedBins[8] = {};
	/**
	 * units: %
	 * offset 11552
	 */
	uint8_t tcu_32Vals[8] = {};
	/**
	 * units: %
	 * offset 11560
	 */
	scaled_channel<int8_t, 10, 1> throttle2TrimTable[ETB2_TRIM_SIZE][ETB2_TRIM_RPM_SIZE] = {};
	/**
	 * units: %
	 * offset 11596
	 */
	uint8_t throttle2TrimTpsBins[ETB2_TRIM_SIZE] = {};
	/**
	 * units: RPM
	 * offset 11602
	 */
	scaled_channel<uint8_t, 1, 100> throttle2TrimRpmBins[ETB2_TRIM_RPM_SIZE] = {};
	/**
	 * units: deg
	 * offset 11608
	 */
	scaled_channel<uint8_t, 4, 1> maxKnockRetardTable[KNOCK_TABLE_SIZE][KNOCK_TABLE_RPM_SIZE] = {};
	/**
	 * units: %
	 * offset 11644
	 */
	uint8_t maxKnockRetardLoadBins[KNOCK_TABLE_SIZE] = {};
	/**
	 * units: RPM
	 * offset 11650
	 */
	scaled_channel<uint8_t, 1, 100> maxKnockRetardRpmBins[KNOCK_TABLE_RPM_SIZE] = {};
	/**
	 * units: deg
	 * offset 11656
	 */
	scaled_channel<int16_t, 10, 1> ALSTimingRetardTable[ALS_SIZE][ALS_RPM_SIZE] = {};
	/**
	 * units: TPS
	 * offset 11688
	 */
	uint16_t alsIgnRetardLoadBins[ALS_SIZE] = {};
	/**
	 * units: RPM
	 * offset 11696
	 */
	uint16_t alsIgnRetardrpmBins[ALS_RPM_SIZE] = {};
	/**
	 * units: percent
	 * offset 11704
	 */
	scaled_channel<int16_t, 10, 1> ALSFuelAdjustment[ALS_SIZE][ALS_RPM_SIZE] = {};
	/**
	 * units: TPS
	 * offset 11736
	 */
	uint16_t alsFuelAdjustmentLoadBins[ALS_SIZE] = {};
	/**
	 * units: RPM
	 * offset 11744
	 */
	uint16_t alsFuelAdjustmentrpmBins[ALS_RPM_SIZE] = {};
	/**
	 * units: ratio
	 * offset 11752
	 */
	scaled_channel<int16_t, 1, 10> ALSIgnSkipTable[ALS_SIZE][ALS_RPM_SIZE] = {};
	/**
	 * units: TPS
	 * offset 11784
	 */
	uint16_t alsIgnSkipLoadBins[ALS_SIZE] = {};
	/**
	 * units: RPM
	 * offset 11792
	 */
	uint16_t alsIgnSkiprpmBins[ALS_RPM_SIZE] = {};
	/**
	 * offset 11800
	 */
	blend_table_s_BLEND_PRECISION ignBlends[IGN_BLEND_COUNT] = {};
	/**
	 * offset 12552
	 */
	blend_table_s_BLEND_PRECISION veBlends[VE_BLEND_COUNT] = {};
	/**
	 * units: %
	 * offset 13304
	 */
	scaled_channel<uint16_t, 10, 1> throttleEstimateEffectiveAreaBins[THR_EST_SIZE] = {};
	/**
	 * In units of g/s normalized to choked flow conditions
	 * units: g/s
	 * offset 13328
	 */
	scaled_channel<uint16_t, 10, 1> throttleEstimateEffectiveAreaValues[THR_EST_SIZE] = {};
	/**
	 * offset 13352
	 */
	blend_table_s_BLEND_PRECISION boostOpenLoopBlends[BOOST_BLEND_COUNT] = {};
	/**
	 * offset 13728
	 */
	blend_table_s_BLEND_PRECISION boostClosedLoopBlends[BOOST_BLEND_COUNT] = {};
	/**
	 * units: level
	 * offset 14104
	 */
	float tcu_rangeP[RANGE_INPUT_COUNT] = {};
	/**
	 * units: level
	 * offset 14128
	 */
	float tcu_rangeR[RANGE_INPUT_COUNT] = {};
	/**
	 * units: level
	 * offset 14152
	 */
	float tcu_rangeN[RANGE_INPUT_COUNT] = {};
	/**
	 * units: level
	 * offset 14176
	 */
	float tcu_rangeD[RANGE_INPUT_COUNT] = {};
	/**
	 * units: level
	 * offset 14200
	 */
	float tcu_rangeM[RANGE_INPUT_COUNT] = {};
	/**
	 * units: level
	 * offset 14224
	 */
	float tcu_rangeM3[RANGE_INPUT_COUNT] = {};
	/**
	 * units: level
	 * offset 14248
	 */
	float tcu_rangeM2[RANGE_INPUT_COUNT] = {};
	/**
	 * units: level
	 * offset 14272
	 */
	float tcu_rangeM1[RANGE_INPUT_COUNT] = {};
	/**
	 * units: level
	 * offset 14296
	 */
	float tcu_rangePlus[RANGE_INPUT_COUNT] = {};
	/**
	 * units: level
	 * offset 14320
	 */
	float tcu_rangeMinus[RANGE_INPUT_COUNT] = {};
	/**
	 * units: level
	 * offset 14344
	 */
	float tcu_rangeLow[RANGE_INPUT_COUNT] = {};
	/**
	 * units: lambda
	 * offset 14368
	 */
	scaled_channel<uint8_t, 100, 1> lambdaMaxDeviationTable[LAM_SIZE][LAM_RPM_SIZE] = {};
	/**
	 * units: {bitStringValue(afrLoadUnitLabels, afrLoadUnitIdx)}
	 * offset 14384
	 */
	uint16_t lambdaMaxDeviationLoadBins[LAM_SIZE] = {};
	/**
	 * units: RPM
	 * offset 14392
	 */
	uint16_t lambdaMaxDeviationRpmBins[LAM_RPM_SIZE] = {};
	/**
	 * units: %
	 * offset 14400
	 */
	uint8_t injectorStagingTable[INJ_STAGING_COUNT][INJ_STAGING_RPM_SIZE] = {};
	/**
	 * units: {bitStringValue(afrLoadUnitLabels, afrLoadUnitIdx)}
	 * offset 14436
	 */
	uint16_t injectorStagingLoadBins[INJ_STAGING_COUNT] = {};
	/**
	 * units: RPM
	 * offset 14448
	 */
	uint16_t injectorStagingRpmBins[INJ_STAGING_RPM_SIZE] = {};
	/**
	 * Injector open time before the correction, without dead time. No correction is applied from the last value up.
	 * units: ms
	 * offset 14460
	 */
	scaled_channel<uint16_t, 1000, 1> injectorSmallPulseCurveBins[INJECTOR_SMALL_PULSE_CURVE_SIZE] = {};
	/**
	 * Change to the injector open time. For example 40 turns 0.25 ms into 0.35 ms, before dead time is added.
	 * units: %
	 * offset 14484
	 */
	scaled_channel<int16_t, 10, 1> injectorSmallPulseCurve[INJECTOR_SMALL_PULSE_CURVE_SIZE] = {};
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 14508
	 */
	int16_t wwCltBins[WWAE_TABLE_SIZE] = {};
	/**
	 * offset 14524
	 */
	scaled_channel<uint8_t, 100, 1> wwTauCltValues[WWAE_TABLE_SIZE] = {};
	/**
	 * offset 14532
	 */
	scaled_channel<uint8_t, 100, 1> wwBetaCltValues[WWAE_TABLE_SIZE] = {};
	/**
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 14540
	 */
	uint8_t wwMapBins[WWAE_TABLE_SIZE] = {};
	/**
	 * offset 14548
	 */
	scaled_channel<uint8_t, 100, 1> wwTauMapValues[WWAE_TABLE_SIZE] = {};
	/**
	 * offset 14556
	 */
	scaled_channel<uint8_t, 100, 1> wwBetaMapValues[WWAE_TABLE_SIZE] = {};
	/**
	 * units: %
	 * offset 14564
	 */
	scaled_channel<uint8_t, 2, 1> hpfpLobeProfileQuantityBins[HPFP_LOBE_PROFILE_SIZE] = {};
	/**
	 * units: deg
	 * offset 14580
	 */
	scaled_channel<uint8_t, 2, 1> hpfpLobeProfileAngle[HPFP_LOBE_PROFILE_SIZE] = {};
	/**
	 * units: volts
	 * offset 14596
	 */
	uint8_t hpfpDeadtimeVoltsBins[HPFP_DEADTIME_SIZE] = {};
	/**
	 * units: ms
	 * offset 14604
	 */
	scaled_channel<uint16_t, 1000, 1> hpfpDeadtimeMS[HPFP_DEADTIME_SIZE] = {};
	/**
	 * units: kPa
	 * offset 14620
	 */
	uint16_t hpfpTarget[HPFP_TARGET_SIZE][HPFP_TARGET_SIZE] = {};
	/**
	 * units: load
	 * offset 14820
	 */
	scaled_channel<uint16_t, 10, 1> hpfpTargetLoadBins[HPFP_TARGET_SIZE] = {};
	/**
	 * units: RPM
	 * offset 14840
	 */
	scaled_channel<uint8_t, 1, 50> hpfpTargetRpmBins[HPFP_TARGET_SIZE] = {};
	/**
	 * units: %
	 * offset 14850
	 */
	int8_t hpfpCompensation[HPFP_COMPENSATION_SIZE][HPFP_COMPENSATION_RPM_SIZE] = {};
	/**
	 * units: cc/lobe
	 * offset 14950
	 */
	scaled_channel<uint16_t, 1000, 1> hpfpCompensationLoadBins[HPFP_COMPENSATION_SIZE] = {};
	/**
	 * units: RPM
	 * offset 14970
	 */
	scaled_channel<uint8_t, 1, 50> hpfpCompensationRpmBins[HPFP_COMPENSATION_RPM_SIZE] = {};
	/**
	 * units: %
	 * offset 14980
	 */
	scaled_channel<uint16_t, 100, 1> hpfpFuelMassCompensation[HPFP_FUEL_MASS_COMPENSATION_SIZE][HPFP_FUEL_MASS_COMPENSATION_SIZE] = {};
	/**
	 * units: fuel mass/mg
	 * offset 15108
	 */
	scaled_channel<uint16_t, 100, 1> hpfpFuelMassCompensationFuelMass[HPFP_FUEL_MASS_COMPENSATION_SIZE] = {};
	/**
	 * units: bar
	 * offset 15124
	 */
	scaled_channel<uint16_t, 10, 1> hpfpFuelMassCompensationFuelPressure[HPFP_FUEL_MASS_COMPENSATION_SIZE] = {};
	/**
	 * units: ms
	 * offset 15140
	 */
	scaled_channel<uint16_t, 100, 1> injectorFlowLinearization[FLOW_LINEARIZATION_PRESSURE_SIZE][FLOW_LINEARIZATION_MASS_SIZE] = {};
	/**
	 * units: fuel mass/mg
	 * offset 15148
	 */
	scaled_channel<uint16_t, 100, 1> injectorFlowLinearizationFuelMassBins[FLOW_LINEARIZATION_MASS_SIZE] = {};
	/**
	 * units: bar
	 * offset 15152
	 */
	scaled_channel<uint16_t, 10, 1> injectorFlowLinearizationPressureBins[FLOW_LINEARIZATION_PRESSURE_SIZE] = {};
	/**
	 * units: RPM
	 * offset 15156
	 */
	uint16_t knockNoiseRpmBins[ENGINE_NOISE_CURVE_SIZE] = {};
	/**
	 * Knock sensor output knock detection threshold depending on current RPM.
	 * units: dB
	 * offset 15188
	 */
	scaled_channel<int8_t, 2, 1> knockBaseNoise[ENGINE_NOISE_CURVE_SIZE] = {};
	/**
	 * units: RPM
	 * offset 15204
	 */
	scaled_channel<uint8_t, 1, 50> tpsTspCorrValuesBins[TPS_TPS_ACCEL_CLT_CORR_TABLE] = {};
	/**
	 * Multiplier applied to additive TPS enrichment at each RPM. 1.00 is neutral, 0.50 halves and 2.00 doubles. Ignored by MAP Prediction and Lua.
	 * units: multiplier
	 * offset 15208
	 */
	scaled_channel<uint8_t, 50, 1> tpsTspCorrValues[TPS_TPS_ACCEL_CLT_CORR_TABLE] = {};
	/**
	 * units: RPM
	 * offset 15212
	 */
	scaled_channel<uint8_t, 1, 50> predictiveMapBlendDurationBins[TPS_TPS_ACCEL_CLT_CORR_TABLE] = {};
	/**
	 * Transition duration and total event time limit from estimated MAP toward current measured MAP, interpolated at current RPM. Rising estimated MAP restarts blending without extending the event time limit. Prediction may exit earlier. The largest duration in this curve also sizes TPS history. Used only by MAP Prediction.
	 * units: second
	 * offset 15216
	 */
	scaled_channel<uint8_t, 50, 1> predictiveMapBlendDurationValues[TPS_TPS_ACCEL_CLT_CORR_TABLE] = {};
	/**
	 * Coolant temperature axis for the flex-fuel transient compensation tables
	 * units: C
	 * offset 15220
	 */
	int16_t flexTransientCltBins[FLEX_TRANSIENT_CLT_SIZE] = {};
	/**
	 * Ethanol percentage axis for the flex-fuel transient compensation tables
	 * units: %
	 * offset 15236
	 */
	uint8_t flexTransientEthanolBins[FLEX_TRANSIENT_ETH_SIZE] = {};
	/**
	 * Additive TPS AE multiplier over CLT (X) and ethanol (Y), enabled by Flex fuel transient compensation. 1.00 is neutral. Ignored by MAP Prediction and Lua. CLT/ethanol bins are shared with both wall-film flex tables.
	 * units: mult
	 * offset 15244
	 */
	scaled_channel<uint8_t, 50, 1> flexAeMult[FLEX_TRANSIENT_ETH_SIZE][FLEX_TRANSIENT_CLT_SIZE] = {};
	/**
	 * Multiplier of wall-film evaporation time constant over CLT (X) and ethanol (Y). Above 1 makes evaporation slower. Applies with every AE strategy and Basic/Advanced. CLT/ethanol bins are shared with the other flex transient tables.
	 * units: mult
	 * offset 15308
	 */
	scaled_channel<uint8_t, 50, 1> flexWwTauMult[FLEX_TRANSIENT_ETH_SIZE][FLEX_TRANSIENT_CLT_SIZE] = {};
	/**
	 * Multiplier of wall-film deposition fraction over CLT (X) and ethanol (Y). Above 1 increases modeled deposition. Applies with every AE strategy and Basic/Advanced. CLT/ethanol bins are shared with the other flex transient tables.
	 * units: mult
	 * offset 15372
	 */
	scaled_channel<uint8_t, 50, 1> flexWwBetaMult[FLEX_TRANSIENT_ETH_SIZE][FLEX_TRANSIENT_CLT_SIZE] = {};
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 15436
	 */
	scaled_channel<int16_t, 1, 1> cltRevLimitRpmBins[CLT_LIMITER_CURVE_SIZE] = {};
	/**
	 * units: RPM
	 * offset 15444
	 */
	uint16_t cltRevLimitRpm[CLT_LIMITER_CURVE_SIZE] = {};
	/**
	 * units: volt
	 * offset 15452
	 */
	scaled_channel<uint16_t, 1000, 1> fuelLevelBins[FUEL_LEVEL_TABLE_COUNT] = {};
	/**
	 * units: %
	 * offset 15468
	 */
	uint8_t fuelLevelValues[FUEL_LEVEL_TABLE_COUNT] = {};
	/**
	 * units: volts
	 * offset 15476
	 */
	scaled_channel<uint8_t, 10, 1> dwellVoltageCorrVoltBins[DWELL_CURVE_SIZE] = {};
	/**
	 * units: multiplier
	 * offset 15484
	 */
	scaled_channel<uint8_t, 50, 1> dwellVoltageCorrValues[DWELL_CURVE_SIZE] = {};
	/**
	 * units: %
	 * offset 15492
	 */
	scaled_channel<uint8_t, 1, 1> tcu_shiftTpsBins[TCU_TABLE_WIDTH] = {};
	/**
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 15500
	 */
	uint8_t tcu_shiftSpeed12[TCU_TABLE_WIDTH] = {};
	/**
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 15508
	 */
	uint8_t tcu_shiftSpeed23[TCU_TABLE_WIDTH] = {};
	/**
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 15516
	 */
	uint8_t tcu_shiftSpeed34[TCU_TABLE_WIDTH] = {};
	/**
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 15524
	 */
	uint8_t tcu_shiftSpeed21[TCU_TABLE_WIDTH] = {};
	/**
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 15532
	 */
	uint8_t tcu_shiftSpeed32[TCU_TABLE_WIDTH] = {};
	/**
	 * units: {bitStringValue(velocityUnitsLabels, useMetricOnInterface)}
	 * offset 15540
	 */
	uint8_t tcu_shiftSpeed43[TCU_TABLE_WIDTH] = {};
	/**
	 * units: ms
	 * offset 15548
	 */
	float tcu_shiftTime;
	/**
	 * units: volts
	 * offset 15552
	 */
	scaled_channel<int16_t, 10, 1> alternatorVoltageTargetTable[ALTERNATOR_VOLTAGE_TARGET_SIZE][ALTERNATOR_VOLTAGE_RPM_SIZE] = {};
	/**
	 * units: Load
	 * offset 15584
	 */
	uint16_t alternatorVoltageTargetLoadBins[ALTERNATOR_VOLTAGE_TARGET_SIZE] = {};
	/**
	 * units: RPM
	 * offset 15592
	 */
	uint16_t alternatorVoltageTargetRpmBins[ALTERNATOR_VOLTAGE_RPM_SIZE] = {};
	/**
	 * units: C
	 * offset 15600
	 */
	float cltBoostCorrBins[BOOST_CURVE_SIZE] = {};
	/**
	 * units: ratio
	 * offset 15620
	 */
	float cltBoostCorr[BOOST_CURVE_SIZE] = {};
	/**
	 * units: C
	 * offset 15640
	 */
	float iatBoostCorrBins[BOOST_CURVE_SIZE] = {};
	/**
	 * units: ratio
	 * offset 15660
	 */
	float iatBoostCorr[BOOST_CURVE_SIZE] = {};
	/**
	 * units: C
	 * offset 15680
	 */
	float cltBoostAdderBins[BOOST_CURVE_SIZE] = {};
	/**
	 * offset 15700
	 */
	float cltBoostAdder[BOOST_CURVE_SIZE] = {};
	/**
	 * units: C
	 * offset 15720
	 */
	float iatBoostAdderBins[BOOST_CURVE_SIZE] = {};
	/**
	 * offset 15740
	 */
	float iatBoostAdder[BOOST_CURVE_SIZE] = {};
	/**
	 * "Minimum Battery Voltage"
	 * units: V
	 * offset 15760
	 */
	scaled_channel<uint8_t, 10, 1> cel_battery_min_v;
	/**
	 * "Maximum Battery Voltage"
	 * units: V
	 * offset 15761
	 */
	scaled_channel<uint8_t, 10, 1> cel_battery_max_v;
	/**
	 * "Minimum MAP V"
	 * units: V
	 * offset 15762
	 */
	scaled_channel<uint8_t, 50, 1> cel_map_min_v;
	/**
	 * "Maximum MAP V"
	 * units: V
	 * offset 15763
	 */
	scaled_channel<uint8_t, 50, 1> cel_map_max_v;
	/**
	 * "Minimum IAT V"
	 * units: V
	 * offset 15764
	 */
	scaled_channel<uint8_t, 50, 1> cel_iat_min_v;
	/**
	 * "Maximum IAT V"
	 * units: V
	 * offset 15765
	 */
	scaled_channel<uint8_t, 50, 1> cel_iat_max_v;
	/**
	 * "Minimum TPS V"
	 * units: V
	 * offset 15766
	 */
	scaled_channel<uint8_t, 50, 1> cel_tps_min_v;
	/**
	 * "Maximum TPS V"
	 * units: V
	 * offset 15767
	 */
	scaled_channel<uint8_t, 50, 1> cel_tps_max_v;
	/**
	 * units: RPM
	 * offset 15768
	 */
	scaled_channel<uint8_t, 1, 100> minimumOilPressureBins[8] = {};
	/**
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 15776
	 */
	scaled_channel<uint8_t, 1, 10> minimumOilPressureValues[8] = {};
	/**
	 * offset 15784
	 */
	blend_table_s_TARGET_AFR_BLEND_PRECISION targetAfrBlends[TARGET_AFR_BLEND_COUNT] = {};
	/**
	 * @@DYNO_RPM_STEP_TOOLTIP@@
	 * units: Rpm
	 * offset 16160
	 */
	scaled_channel<uint8_t, 1, 1> dynoRpmStep;
	/**
	 * @@DYNO_SAE_TEMPERATURE_C_TOOLTIP@@
	 * units: C
	 * offset 16161
	 */
	scaled_channel<int8_t, 1, 1> dynoSaeTemperatureC;
	/**
	 * @@DYNO_SAE_RELATIVE_HUMIDITY_TOOLTIP@@
	 * units: %
	 * offset 16162
	 */
	scaled_channel<uint8_t, 1, 1> dynoSaeRelativeHumidity;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 16163
	 */
	uint8_t alignmentFill_at_16163[1] = {};
	/**
	 * @@DYNO_SAE_BARO_TOOLTIP@@
	 * units: KPa
	 * offset 16164
	 */
	scaled_channel<float, 1, 1> dynoSaeBaro;
	/**
	 * @@DYNO_CAR_WHEEL_DIA_INCH_TOOLTIP@@
	 * units: Inch
	 * offset 16168
	 */
	scaled_channel<int8_t, 1, 1> dynoCarWheelDiaInch;
	/**
	 * @@DYNO_CAR_WHEEL_ASPECT_RATIO_TOOLTIP@@
	 * units: Aspect Ratio (height)
	 * offset 16169
	 */
	scaled_channel<int8_t, 1, 1> dynoCarWheelAspectRatio;
	/**
	 * @@DYNO_CAR_WHEEL_TIRE_WIDTH_TOOLTIP@@
	 * units: Width mm
	 * offset 16170
	 */
	scaled_channel<int16_t, 1, 1> dynoCarWheelTireWidthMm;
	/**
	 * @@DYNO_CAR_GEAR_PRIMARY_REDUCTION_TOOLTIP@@
	 * units: Units
	 * offset 16172
	 */
	scaled_channel<float, 1, 1> dynoCarGearPrimaryReduction;
	/**
	 * @@DYNO_CAR_GEAR_RATIO_TOOLTIP@@
	 * units: Units
	 * offset 16176
	 */
	scaled_channel<float, 1, 1> dynoCarGearRatio;
	/**
	 * @@DYNO_CAR_GEAR_FINAL_DRIVE_TOOLTIP@@
	 * units: Units
	 * offset 16180
	 */
	scaled_channel<float, 1, 1> dynoCarGearFinalDrive;
	/**
	 * @@DYNO_CAR_CAR_MASS_TOOLTIP@@
	 * units: Kg
	 * offset 16184
	 */
	scaled_channel<int16_t, 1, 1> dynoCarCarMassKg;
	/**
	 * @@DYNO_CAR_CARGO_MASS_TOOLTIP@@
	 * units: Kg
	 * offset 16186
	 */
	scaled_channel<int16_t, 1, 1> dynoCarCargoMassKg;
	/**
	 * @@DYNO_CAR_COEFF_OF_DRAG_TOOLTIP@@
	 * units: Coeff
	 * offset 16188
	 */
	scaled_channel<float, 1, 1> dynoCarCoeffOfDrag;
	/**
	 * @@DYNO_CAR_FRONTAL_AREA_TOOLTIP@@
	 * units: m2
	 * offset 16192
	 */
	scaled_channel<float, 1, 1> dynoCarFrontalAreaM2;
	/**
	 * units: deg
	 * offset 16196
	 */
	scaled_channel<uint8_t, 10, 1> trailingSparkTable[TRAILING_SPARK_SIZE][TRAILING_SPARK_RPM_SIZE] = {};
	/**
	 * units: rpm
	 * offset 16212
	 */
	scaled_channel<uint8_t, 1, 50> trailingSparkRpmBins[TRAILING_SPARK_RPM_SIZE] = {};
	/**
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 16216
	 */
	scaled_channel<uint8_t, 1, 5> trailingSparkLoadBins[TRAILING_SPARK_SIZE] = {};
	/**
	 * units: RPM
	 * offset 16220
	 */
	scaled_channel<uint8_t, 1, 100> maximumOilPressureBins[4] = {};
	/**
	 * units: {bitStringValue(pressureUnitsLabels, useMetricOnInterface)}
	 * offset 16224
	 */
	scaled_channel<uint8_t, 1, 10> maximumOilPressureValues[4] = {};
	/**
	 * Selects the X axis to use for the table.
	 * offset 16228
	 */
	gppwm_channel_e torqueReductionCutXaxis;
	/**
	 * How many % of ignition events will be cut
	 * units: %
	 * offset 16229
	 */
	int8_t torqueReductionIgnitionCutTable[TORQUE_TABLE_Y_SIZE][TORQUE_TABLE_X_SIZE] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 16241
	 */
	uint8_t alignmentFill_at_16241[1] = {};
	/**
	 * offset 16242
	 */
	int16_t torqueReductionCutXBins[TORQUE_TABLE_X_SIZE] = {};
	/**
	 * units: gear N°
	 * offset 16254
	 */
	int8_t torqueReductionCutGearBins[TORQUE_TABLE_Y_SIZE] = {};
	/**
	 * Selects the X axis to use for the table.
	 * offset 16256
	 */
	gppwm_channel_e torqueReductionTimeXaxis;
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 16257
	 */
	uint8_t alignmentFill_at_16257[3] = {};
	/**
	 * For how long after the pin has been triggered will the cut/reduction stay active. After that, even if the pin is still triggered, torque is re-introduced
	 * units: ms
	 * offset 16260
	 */
	float torqueReductionTimeTable[TORQUE_TABLE_Y_SIZE][TORQUE_TABLE_X_SIZE] = {};
	/**
	 * offset 16308
	 */
	int16_t torqueReductionTimeXBins[TORQUE_TABLE_X_SIZE] = {};
	/**
	 * units: gear N°
	 * offset 16320
	 */
	int8_t torqueReductionTimeGearBins[TORQUE_TABLE_Y_SIZE] = {};
	/**
	 * Selects the X axis to use for the table.
	 * offset 16322
	 */
	gppwm_channel_e torqueReductionIgnitionRetardXaxis;
	/**
	 * Fixed Advance and Retard share a table in degrees. Target Spark Efficiency uses a separate percentage table with the same axes.
	 * offset 16323
	 */
	TorqueReductionIgnitionMode torqueReductionIgnitionMode;
	/**
	 * Fixed advance in degrees BTDC or retard from base advance in degrees.
	 * units: deg
	 * offset 16324
	 */
	float torqueReductionIgnitionRetardTable[TORQUE_TABLE_Y_SIZE][TORQUE_TABLE_X_SIZE] = {};
	/**
	 * offset 16372
	 */
	int16_t torqueReductionIgnitionRetardXBins[TORQUE_TABLE_X_SIZE] = {};
	/**
	 * units: gear N°
	 * offset 16384
	 */
	int8_t torqueReductionIgnitionRetardGearBins[TORQUE_TABLE_Y_SIZE] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 16386
	 */
	uint8_t alignmentFill_at_16386[2] = {};
	/**
	offset 16388 bit 0 */
	bool wizardNumberOfCylinders : 1 {};
	/**
	offset 16388 bit 1 */
	bool wizardFiringOrder : 1 {};
	/**
	offset 16388 bit 2 */
	bool wizardMapSensorType : 1 {};
	/**
	offset 16388 bit 3 */
	bool wizardCrankTrigger : 1 {};
	/**
	offset 16388 bit 4 */
	bool wizardCamTrigger : 1 {};
	/**
	offset 16388 bit 5 */
	bool wizardInjectorFlow : 1 {};
	/**
	offset 16388 bit 6 */
	bool wizardDisplacement : 1 {};
	/**
	offset 16388 bit 7 */
	bool wizardCltSensor : 1 {};
	/**
	offset 16388 bit 8 */
	bool wizardTps : 1 {};
	/**
	offset 16388 bit 9 */
	bool wizardIgnitionOutputs : 1 {};
	/**
	offset 16388 bit 10 */
	bool wizardInjectorOutputs : 1 {};
	/**
	offset 16388 bit 11 */
	bool wizardVeTable : 1 {};
	/**
	offset 16388 bit 12 */
	bool cyl8certification : 1 {};
	/**
	offset 16388 bit 13 */
	bool unusedBit_304_13 : 1 {};
	/**
	offset 16388 bit 14 */
	bool unusedBit_304_14 : 1 {};
	/**
	offset 16388 bit 15 */
	bool unusedBit_304_15 : 1 {};
	/**
	offset 16388 bit 16 */
	bool unusedBit_304_16 : 1 {};
	/**
	offset 16388 bit 17 */
	bool unusedBit_304_17 : 1 {};
	/**
	offset 16388 bit 18 */
	bool unusedBit_304_18 : 1 {};
	/**
	offset 16388 bit 19 */
	bool unusedBit_304_19 : 1 {};
	/**
	offset 16388 bit 20 */
	bool unusedBit_304_20 : 1 {};
	/**
	offset 16388 bit 21 */
	bool unusedBit_304_21 : 1 {};
	/**
	offset 16388 bit 22 */
	bool unusedBit_304_22 : 1 {};
	/**
	offset 16388 bit 23 */
	bool unusedBit_304_23 : 1 {};
	/**
	offset 16388 bit 24 */
	bool unusedBit_304_24 : 1 {};
	/**
	offset 16388 bit 25 */
	bool unusedBit_304_25 : 1 {};
	/**
	offset 16388 bit 26 */
	bool unusedBit_304_26 : 1 {};
	/**
	offset 16388 bit 27 */
	bool unusedBit_304_27 : 1 {};
	/**
	offset 16388 bit 28 */
	bool unusedBit_304_28 : 1 {};
	/**
	offset 16388 bit 29 */
	bool unusedBit_304_29 : 1 {};
	/**
	offset 16388 bit 30 */
	bool unusedBit_304_30 : 1 {};
	/**
	offset 16388 bit 31 */
	bool unusedBit_304_31 : 1 {};
	/**
	 * offset 16392
	 */
	uint8_t rainTimingAdjustment[TIMING_ADJUSTMENT_SIZE][TIMING_ADJUSTMENT_SIZE] = {};
	/**
	 * units: RPM
	 * offset 16408
	 */
	uint16_t rainTimingRpmBins[TIMING_ADJUSTMENT_SIZE] = {};
	/**
	 * units: C
	 * offset 16416
	 */
	float rainTimingPpsBins[TIMING_ADJUSTMENT_SIZE] = {};
	/**
	 * offset 16432
	 */
	scaled_channel<uint8_t, 1, 10> knockGainLoadBins[6] = {};
	/**
	 * units: RPM
	 * offset 16438
	 */
	scaled_channel<uint8_t, 1, 100> knockGainRpmBins[6] = {};
	/**
	 * offset 16444
	 */
	KnockGain knockGains[MAX_CYLINDER_COUNT] = {};
	/**
	 * Low fuel pressure target using the same pressure reference as the low-pressure sensor.
	 * units: kPa
	 * offset 16876
	 */
	scaled_channel<uint16_t, 10, 1> fuelPressureTargetTable[FP_PRESSURE_TABLE_SIZE][FP_PRESSURE_RPM_SIZE] = {};
	/**
	 * Fueling-load axis. Speed Density uses MAP in kPa.
	 * units: load
	 * offset 16908
	 */
	uint16_t fuelPressureTargetLoadBins[FP_PRESSURE_TABLE_SIZE] = {};
	/**
	 * units: rpm
	 * offset 16916
	 */
	uint16_t fuelPressureTargetRpmBins[FP_PRESSURE_RPM_SIZE] = {};
	/**
	 * Base duty before PID correction. Also used without pressure feedback when the sensor is absent or invalid.
	 * units: %
	 * offset 16924
	 */
	scaled_channel<uint16_t, 10, 1> fuelPumpBaseDutyTable[FP_DUTY_TABLE_SIZE][FP_DUTY_RPM_SIZE] = {};
	/**
	 * Target-pressure axis for the base-duty map.
	 * units: kPa
	 * offset 16956
	 */
	uint16_t fuelPumpBaseDutyFpBins[FP_DUTY_TABLE_SIZE] = {};
	/**
	 * units: rpm
	 * offset 16964
	 */
	uint16_t fuelPumpBaseDutyRpmBins[FP_DUTY_RPM_SIZE] = {};
	/**
	 * offset 16972
	 */
	gppwm_note_t gpPwmNote[GPPWM_CHANNELS] = {};
	/**
	 * offset 17036
	 */
	gppwm_note_t scriptCurveName[SCRIPT_CURVE_COUNT] = {};
	/**
	 * offset 17132
	 */
	gppwm_note_t scriptTableName[SCRIPT_TABLE_COUNT] = {};
	/**
	 * offset 17196
	 */
	gppwm_note_t scriptSettingName[SCRIPT_SETTING_COUNT] = {};
	/**
	 * units: rpm
	 * offset 17324
	 */
	float burstKnockRpmBins[BURST_KNOCK_RPM_SIZE] = {};
	/**
	 * TPS acceleration-enrichment delta divided by its configured lookback (minimum 0.001 seconds).
	 * units: %/s
	 * offset 17356
	 */
	float burstKnockTpsRateBins[BURST_KNOCK_TPS_RATE_SIZE] = {};
	/**
	 * Ignition timing to remove during the transient. Zero disables retard for that cell.
	 * units: deg
	 * offset 17388
	 */
	float burstKnockRetardTable[BURST_KNOCK_TPS_RATE_SIZE][BURST_KNOCK_RPM_SIZE] = {};
	/**
	 * VVT Advanced Mode: intake signed target-minus-position axis after control-direction inversion, shared by the P factor curve below.
	 * units: deg
	 * offset 17644
	 */
	float vvtAdvDistanceBinsIntake[VVT_ADV_DISTANCE_SIZE] = {};
	/**
	 * VVT Advanced Mode: intake PID P factor at each distance from target (curve Y). Replaces the fixed Intake PID "P factor" field. Entered/displayed x100 for friendlier decimal precision (e.g. 100 = 1.000 actual P factor, 0.1 = 0.001 actual).
	 * units: x100
	 * offset 17680
	 */
	float vvtAdvPFactorIntake[VVT_ADV_DISTANCE_SIZE] = {};
	/**
	 * VVT Advanced Mode: intake oil pressure axis (curve X), shared by the base duty curve below.
	 * units: kPa
	 * offset 17716
	 */
	float vvtAdvOilPressureBinsIntake[VVT_ADV_OILP_SIZE] = {};
	/**
	 * VVT Advanced Mode: intake base duty cycle at each oil pressure (curve Y). Evaluated at 0 kPa if oil pressure is unavailable.
	 * units: %
	 * offset 17740
	 */
	float vvtAdvDutyIntake[VVT_ADV_OILP_SIZE] = {};
	/**
	 * VVT Advanced Mode: exhaust signed target-minus-position axis after control-direction inversion, shared by the P factor curve below.
	 * units: deg
	 * offset 17764
	 */
	float vvtAdvDistanceBinsExhaust[VVT_ADV_DISTANCE_SIZE] = {};
	/**
	 * VVT Advanced Mode: exhaust PID P factor at each distance from target (curve Y). Replaces the fixed Exhaust PID "P factor" field. Entered/displayed x100 for friendlier decimal precision (e.g. 100 = 1.000 actual P factor, 0.1 = 0.001 actual).
	 * units: x100
	 * offset 17800
	 */
	float vvtAdvPFactorExhaust[VVT_ADV_DISTANCE_SIZE] = {};
	/**
	 * VVT Advanced Mode: exhaust oil pressure axis (curve X), shared by the base duty curve below.
	 * units: kPa
	 * offset 17836
	 */
	float vvtAdvOilPressureBinsExhaust[VVT_ADV_OILP_SIZE] = {};
	/**
	 * VVT Advanced Mode: exhaust base duty cycle at each oil pressure (curve Y). Evaluated at 0 kPa if oil pressure is unavailable.
	 * units: %
	 * offset 17860
	 */
	float vvtAdvDutyExhaust[VVT_ADV_OILP_SIZE] = {};
	/**
	 * offset 17884
	 */
	uint8_t sdLoggingFieldMask[SD_LOGGING_FIELD_MASK_SIZE] = {};
	/**
	 * offset 18140
	 */
	uint32_t sdLoggingSchemaId;
	/**
	 * units: kPa
	 * offset 18144
	 */
	uint16_t dwellMapBins[DWELL_CURVE_SIZE] = {};
	/**
	 * Percentage of voltage-corrected dwell in 5% steps
	 * units: %
	 * offset 18160
	 */
	scaled_channel<uint8_t, 1, 5> dwellMapValues[DWELL_CURVE_SIZE] = {};
	/**
	 * Target spark efficiency during a shift, converted to retard by the Target Spark Efficiency curve.
	 * units: %
	 * offset 18168
	 */
	scaled_channel<uint8_t, 2, 1> torqueReductionTargetEfficiencyTable[TORQUE_TABLE_Y_SIZE][TORQUE_TABLE_X_SIZE] = {};
	/**
	 * units: %
	 * offset 18180
	 */
	scaled_channel<uint8_t, 2, 1> targetSparkEfficiencyBins[SPARK_EFFICIENCY_CURVE_SIZE] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 18187
	 */
	uint8_t alignmentFill_at_18187[1] = {};
	/**
	 * Retard from base ignition advance for each target spark efficiency.
	 * units: deg
	 * offset 18188
	 */
	scaled_channel<uint16_t, 10, 1> targetSparkEfficiencyRetard[SPARK_EFFICIENCY_CURVE_SIZE] = {};
	/**
	 * units: RPM
	 * offset 18202
	 */
	uint16_t shiftMinAdvanceRpmBins[SHIFT_MIN_ADVANCE_CURVE_SIZE] = {};
	/**
	 * Minimum advance during shifts in Target Spark Efficiency mode, applied after timing corrections.
	 * units: deg
	 * offset 18210
	 */
	scaled_channel<int16_t, 10, 1> shiftMinAdvance[SHIFT_MIN_ADVANCE_CURVE_SIZE] = {};
	/**
	 * need 4 byte alignment
	 * units: units
	 * offset 18218
	 */
	uint8_t alignmentFill_at_18218[2] = {};
	/**
	 * offset 18220
	 */
	linear_sensor_s brakePressure;
	/**
	 * Brake line pressure in ascending order.
	 * units: kPa
	 * offset 18240
	 */
	uint16_t brakePressureBins[BRAKE_TORQUE_CURVE_SIZE] = {};
	/**
	 * Positive magnitude of the requested braking torque for the rusEFI CAN broadcast.
	 * units: Nm
	 * offset 18248
	 */
	scaled_channel<uint16_t, 10, 1> requestedBrakeTorque[BRAKE_TORQUE_CURVE_SIZE] = {};
	/**
	 * units: RPM
	 * offset 18256
	 */
	uint16_t torqueLossRpmBins[TORQUE_LOSS_CURVE_SIZE] = {};
	/**
	 * Torque loss at normal operating temperature.
	 * units: Nm
	 * offset 18272
	 */
	scaled_channel<uint16_t, 10, 1> torqueLossValues[TORQUE_LOSS_CURVE_SIZE] = {};
	/**
	 * units: {bitStringValue(unitsLabels, useMetricOnInterface)}
	 * offset 18288
	 */
	int16_t coldFrictionCltBins[TORQUE_LOSS_CURVE_SIZE] = {};
	/**
	 * Additional torque loss due to cold engine friction.
	 * units: Nm
	 * offset 18304
	 */
	scaled_channel<uint16_t, 10, 1> coldFrictionLossAdder[TORQUE_LOSS_CURVE_SIZE] = {};
	/**
	 * units: RPM
	 * offset 18320
	 */
	uint16_t minimumTorqueRpmBins[TORQUE_LOSS_CURVE_SIZE] = {};
	/**
	 * Minimum available net crankshaft torque at this RPM.
	 * units: Nm
	 * offset 18336
	 */
	scaled_channel<int16_t, 10, 1> minimumTorqueValues[TORQUE_LOSS_CURVE_SIZE] = {};
};
static_assert(sizeof(persistent_config_s) == 18352);

// end
// this section was generated automatically by rusEFI tool config_definition-all.jar based on (unknown script) integration/rusefi_config.txt
