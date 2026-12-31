/**
 * @file	can_verbose.cpp
 *
 * TODO: change 'verbose' into 'broadcast'?
 *
 * If you edit this file, please update rusEFI_CAN_verbose.dbc!
 * Kvaser Database Editor works well for this task, and is free.
 *
 * @author Matthew Kennedy, (c) 2020
 */

#include "pch.h"
#if EFI_CAN_SUPPORT || EFI_UNIT_TEST

#include "efi_scaled_channel.h"
#include "can_msg_tx.h"
#include "can.h"
#include "can_purple_8hp.h"
#include "fuel_math.h"
#include "spark_logic.h"

#ifdef HW_HELLEN
#include "hellen_meta.h"
#endif // HW_HELLEN

#define CAN_PEDAL_TPS_OFFSET 2
#define CAN_SENSOR_1_OFFSET 3

struct Status {
	uint16_t warningCounter;
	uint16_t lastErrorCode;

	uint8_t revLimit : 1;
	uint8_t mainRelay : 1;
	uint8_t fuelPump : 1;
	uint8_t checkEngine : 1;
	uint8_t o2Heater : 1;
	uint8_t lambdaProtectActive : 1;

	uint8_t fan : 1;
	uint8_t fan2 : 1;

	uint8_t gear;

	uint16_t distanceTraveled;
};

void populateFrame(Status& msg) {
	msg.warningCounter = engine->engineState.warnings.warningCounter;
	msg.lastErrorCode = static_cast<uint16_t>(engine->engineState.warnings.lastErrorCode);

#if EFI_ENGINE_CONTROL
	msg.revLimit = !engine->module<LimpManager>()->allowInjection() || !engine->module<LimpManager>()->allowIgnition();
#endif // EFI_ENGINE_CONTROL

	msg.mainRelay = enginePins.mainRelay.getLogicValue();
	msg.fuelPump = enginePins.fuelPumpRelay.getLogicValue();
	msg.checkEngine = enginePins.checkEnginePin.getLogicValue();
	msg.o2Heater = enginePins.o2heater.getLogicValue();
#if EFI_SHAFT_POSITION_INPUT && EFI_ENGINE_CONTROL
	msg.lambdaProtectActive = engine->lambdaMonitor.isCut();
#endif // EFI_SHAFT_POSITION_INPUT && EFI_ENGINE_CONTROL
	msg.fan = enginePins.fanRelay.getLogicValue();
	msg.fan2 = enginePins.fanRelay2.getLogicValue();

	msg.gear = static_cast<uint8_t>(Sensor::getOrZero(SensorType::DetectedGear));

#ifdef MODULE_ODOMETER
	// scale to units of 0.1km
	msg.distanceTraveled = engine->module<TripOdometer>()->getDistanceMeters() / 100;
#endif // MODULE_ODOMETER
}

#if EFI_ENGINE_CONTROL
struct Status11 {
	uint8_t brakePedal : 1;
	uint8_t : 7;
	uint8_t indicatedTorqueValid : 1;
	uint8_t adjustedTorqueValid : 1;
	uint8_t requestedBrakeTorqueValid : 1;
	uint8_t : 5;
	scaled_channel<uint16_t, 10> indicatedTorque;
	scaled_channel<int16_t, 10> adjustedTorque;
	scaled_channel<uint16_t, 10> requestedBrakeTorque;
};

static_assert(sizeof(Status11) == 8);

static void populateFrame(Status11& msg, const torque_estimator_state_s& torque) {
	msg.brakePedal = engine->engineState.brakePedalState;
	if (torque.indicatedTorque > 0) {
		msg.indicatedTorque = torque.indicatedTorque;
		msg.indicatedTorqueValid = true;
	}
	if (std::isfinite(torque.adjustedTorque)) {
		// BASE12 loss can exceed the negative range of the signed BASE11 field.
		msg.adjustedTorque = std::max(INT16_MIN / 10.0f, torque.adjustedTorque);
		msg.adjustedTorqueValid = true;
	}

	msg.requestedBrakeTorque = engine->engineState.brakeTorqueRequest;
	msg.requestedBrakeTorqueValid = engine->engineState.brakeTorqueRequestValid;
}

struct Status12 {
	scaled_channel<uint8_t, 2> driverDemandPercent;
	uint8_t mechanicalTorqueLossValid : 1;
	uint8_t minimumAvailableTorqueValid : 1;
	uint8_t maximumAvailableTorqueValid : 1;
	uint8_t driverDemandValid : 1;
	uint8_t : 4;
	scaled_channel<uint16_t, 10> mechanicalTorqueLoss;
	scaled_channel<int16_t, 10> minimumAvailableTorque;
	scaled_channel<uint16_t, 10> maximumAvailableTorque;
};

static_assert(sizeof(Status12) == 8);

static void populateFrame(Status12& msg, const torque_estimator_state_s& torque) {
	if (torque.mechanicalTorqueLoss >= 0) {
		msg.mechanicalTorqueLoss = torque.mechanicalTorqueLoss;
		msg.mechanicalTorqueLossValid = true;
	}
	if (std::isfinite(torque.minimumAvailableTorque)) {
		msg.minimumAvailableTorque = torque.minimumAvailableTorque;
		msg.minimumAvailableTorqueValid = true;
	}
	if (torque.maximumAvailableTorque >= 0) {
		msg.maximumAvailableTorque = torque.maximumAvailableTorque;
		msg.maximumAvailableTorqueValid = true;
	}
	if (torque.driverDemandPercent >= 0) {
		msg.driverDemandPercent = torque.driverDemandPercent;
		msg.driverDemandValid = true;
	}
}
#endif

struct Speeds {
	uint16_t rpm;
	scaled_angle timing;
	scaled_channel<uint8_t, 2> injDuty;
	scaled_channel<uint8_t, 2> coilDuty;
	scaled_channel<uint8_t> vssKph;
	uint8_t EthanolPercent;
};

void populateFrame(Speeds& msg) {
	auto rpm = Sensor::getOrZero(SensorType::Rpm);
	msg.rpm = static_cast<uint16_t>(rpm);

	auto timing = engine->engineState.timingAdvance[0];
	msg.timing = timing > 360 ? timing - 720 : timing;
#if EFI_ENGINE_CONTROL
	msg.injDuty = getInjectorDutyCycle(rpm);
	msg.coilDuty = getCoilDutyCycle(rpm);
#endif // EFI_ENGINE_CONTROL
	msg.vssKph = static_cast<uint8_t>(Sensor::getOrZero(SensorType::VehicleSpeed));

	msg.EthanolPercent = static_cast<uint8_t>(Sensor::getOrZero(SensorType::FuelEthanolPercent));
}

struct PedalAndTps {
	scaled_percent pedal;
	scaled_percent tps1;
	scaled_percent tps2;
	scaled_percent wastegate;
};

void populateFrame(PedalAndTps& msg)
{
	msg.pedal = Sensor::get(SensorType::AcceleratorPedal).value_or(-1);
	msg.tps1 = Sensor::get(SensorType::Tps1).value_or(-1);
	msg.tps2 = Sensor::get(SensorType::Tps2).value_or(-1);
	msg.wastegate = Sensor::get(SensorType::WastegatePosition).value_or(-1);
}

struct Sensors1 {
	scaled_pressure map;
	scaled_channel<uint8_t> clt;
	scaled_channel<uint8_t> iat;
	scaled_channel<uint8_t> aux1;
	scaled_channel<uint8_t> aux2;
	scaled_channel<uint8_t> mcuTemp;
	scaled_channel<uint8_t, 2> fuelLevel;
};

void populateFrame(Sensors1& msg) {
	msg.map = Sensor::getOrZero(SensorType::Map);

	msg.clt = static_cast<uint8_t>(Sensor::getOrZero(SensorType::Clt) + PACK_ADD_TEMPERATURE);
	msg.iat = static_cast<uint8_t>(Sensor::getOrZero(SensorType::Iat) + PACK_ADD_TEMPERATURE);

	msg.aux1 = static_cast<uint8_t>(Sensor::getOrZero(SensorType::AuxTemp1) + PACK_ADD_TEMPERATURE);
	msg.aux2 = static_cast<uint8_t>(Sensor::getOrZero(SensorType::AuxTemp2) + PACK_ADD_TEMPERATURE);

#if	HAL_USE_ADC
	msg.mcuTemp = static_cast<uint8_t>(getMCUInternalTemperature() + PACK_ADD_TEMPERATURE);
#endif

	msg.fuelLevel = Sensor::getOrZero(SensorType::FuelLevel);
}

struct Sensors2 {
	uint8_t pad[2];

	scaled_pressure oilPressure;
	uint8_t oilTemp;
	uint8_t fuelTemp;
	scaled_voltage vbatt;
};

void populateFrame(Sensors2& msg) {
	msg.oilPressure = Sensor::get(SensorType::OilPressure).value_or(-1);
	msg.oilTemp = static_cast<uint8_t>(Sensor::getOrZero(SensorType::OilTemperature) + PACK_ADD_TEMPERATURE);
	msg.fuelTemp = static_cast<uint8_t>(Sensor::getOrZero(SensorType::FuelTemperature) + PACK_ADD_TEMPERATURE);
	msg.vbatt = Sensor::getOrZero(SensorType::BatteryVoltage);
}

struct Fueling {
	scaled_channel<uint16_t, 1000> cylAirmass;
	scaled_channel<uint16_t, 100> estAirflow;
	scaled_ms fuel_pulse;
	uint16_t knockCount;
};

void populateFrame(Fueling& msg) {
#if EFI_ENGINE_CONTROL
	msg.cylAirmass = engine->fuelComputer.sdAirMassInOneCylinder;
	msg.estAirflow = engine->engineState.airflowEstimate;
	msg.fuel_pulse = (float)engine->outputChannels.actualLastInjection;
	msg.knockCount = engine->module<KnockController>()->getKnockCount();
#endif // EFI_ENGINE_CONTROL
}

struct Fueling2 {
	scaled_channel<uint16_t> fuelConsumedGram;
	scaled_channel<uint16_t, PACK_MULT_FUEL_FLOW> fuelFlowRate;
	scaled_percent fuelTrim[2];
};

void populateFrame(Fueling2& msg) {
#ifdef MODULE_ODOMETER
	msg.fuelConsumedGram = engine->module<TripOdometer>()->getConsumedGrams();
	msg.fuelFlowRate = engine->module<TripOdometer>()->getConsumptionGramPerSecond();
#endif // MODULE_ODOMETER

	for (size_t i = 0; i < FT_BANK_COUNT; i++) {
		msg.fuelTrim[i] = 100.0f * (engine->engineState.stftCorrection[i] - 1.0f);
	}
}

struct Fueling3 {
	scaled_channel<uint16_t, 10000> Lambda;
	scaled_channel<uint16_t, 10000> Lambda2;
	scaled_channel<uint16_t, 30> FuelPressureLow;
	scaled_channel<uint16_t, 10> FuelPressureHigh;
};

void populateFrame(Fueling3& msg) {
	msg.Lambda = Sensor::getOrZero(SensorType::Lambda1);
	msg.Lambda2 = Sensor::getOrZero(SensorType::Lambda2);
	msg.FuelPressureLow = Sensor::getOrZero(SensorType::FuelPressureLow);
	msg.FuelPressureHigh = KPA2BAR(Sensor::getOrZero(SensorType::FuelPressureHigh));
}

struct PerCylinderKnock {
  int8_t knock[8];
};

void populateFrame(PerCylinderKnock& msg) {
  for (int index = 0; index<std::min(8, MAX_CYLINDER_COUNT); index++) {
	  msg.knock[index] = engine->module<KnockController>()->m_knockCyl[index];
  }
}

struct Cams {
	int8_t Bank1IntakeActual;
	int8_t Bank1IntakeTarget;
	int8_t Bank1ExhaustActual;
	int8_t Bank1ExhaustTarget;
	int8_t Bank2IntakeActual;
	int8_t Bank2IntakeTarget;
	int8_t Bank2ExhaustActual;
	int8_t Bank2ExhaustTarget;
};

void populateFrame(Cams& msg) {
#if EFI_SHAFT_POSITION_INPUT
	msg.Bank1IntakeActual  = static_cast<int8_t>(engine->triggerCentral.getVVTPosition(0, 0));
	msg.Bank1ExhaustActual = static_cast<int8_t>(engine->triggerCentral.getVVTPosition(0, 1));
	msg.Bank2IntakeActual  = static_cast<int8_t>(engine->triggerCentral.getVVTPosition(1, 0));
	msg.Bank2ExhaustActual = static_cast<int8_t>(engine->triggerCentral.getVVTPosition(1, 1));
#endif // EFI_SHAFT_POSITION_INPUT

	// TODO: maybe don't rely on outputChannels here
	msg.Bank1IntakeTarget = engine->outputChannels.vvtTargets[0];
	msg.Bank1ExhaustTarget = engine->outputChannels.vvtTargets[1];
	msg.Bank2IntakeTarget = engine->outputChannels.vvtTargets[2];
	msg.Bank2ExhaustTarget = engine->outputChannels.vvtTargets[3];
}

struct Egts {
	uint8_t egt[8];
};

void populateFrame(Egts& msg) {
	msg.egt[0] = static_cast<uint8_t>(Sensor::getOrZero(SensorType::EGT1) / 5);
	msg.egt[1] = static_cast<uint8_t>(Sensor::getOrZero(SensorType::EGT2) / 5);
	// DBC Defines signals Egt3 through Egt8 but we do not have the code
}

static bool boardAllowsVerboseCan() {
#if HW_HELLEN && EFI_PROD_CODE
	return getHellenBoardEnabled();
#else
	return true;
#endif
}

#if EFI_ENGINE_CONTROL
void sendCanVerboseTorque() {
	if (boardAllowsVerboseCan()) {
		const auto base = engineConfiguration->verboseCanBaseAddress;
		const auto isExt = engineConfiguration->rusefiVerbose29b;
		const auto channel = (int)engineConfiguration->canBroadcastUseChannel;
		// The fast callback can interrupt CAN TX. Use one sample for both frames.
		torque_estimator_state_s torque;
		torque.adjustedTorque = NAN;
		torque.mechanicalTorqueLoss = NAN;
		torque.minimumAvailableTorque = NAN;
		torque.maximumAvailableTorque = NAN;
		torque.driverDemandPercent = NAN;
#if EFI_TORQUE_ESTIMATOR
		if (engineConfiguration->enableTorqueEstimator) {
			chibios_rt::CriticalSectionLocker lock;
			torque = *engine->module<TorqueEstimator>();
		}
#endif
		{
			CanTxTyped<Status11> frame(CanCategory::VERBOSE, base + 11, isExt, channel);
			populateFrame(frame.get(), torque);
		}
		{
			CanTxTyped<Status12> frame(CanCategory::VERBOSE, base + 12, isExt, channel);
			populateFrame(frame.get(), torque);
		}
	}
}
#endif

void sendCanVerbose() {
	if (!boardAllowsVerboseCan()) {
		return;
	}
	auto base = engineConfiguration->verboseCanBaseAddress;
	auto isExt = engineConfiguration->rusefiVerbose29b;
	auto canChannel = (int)engineConfiguration->canBroadcastUseChannel;

	transmitStruct<Status>		(CanCategory::VERBOSE, base + 0, isExt, canChannel);
	transmitStruct<Speeds>		(CanCategory::VERBOSE, base + 1, isExt, canChannel);
	transmitStruct<PedalAndTps>	(CanCategory::VERBOSE, base + CAN_PEDAL_TPS_OFFSET, isExt, canChannel);
	transmitStruct<Sensors1>	(CanCategory::VERBOSE, base + CAN_SENSOR_1_OFFSET, isExt, canChannel);
	transmitStruct<Sensors2>	(CanCategory::VERBOSE, base + 4, isExt, canChannel);
	transmitStruct<Fueling>		(CanCategory::VERBOSE, base + 5, isExt, canChannel);
	transmitStruct<Fueling2>	(CanCategory::VERBOSE, base + 6, isExt, canChannel);
	transmitStruct<Fueling3>	(CanCategory::VERBOSE, base + 7, isExt, canChannel);
	transmitStruct<Cams>		(CanCategory::VERBOSE, base + 8, isExt, canChannel);

	transmitStruct<Egts>	(CanCategory::VERBOSE, base + 9, isExt, canChannel);
	transmitStruct<PerCylinderKnock>	(CanCategory::VERBOSE, base + 10, isExt, canChannel);

#if EFI_ENGINE_CONTROL
	// An active Purple listener owns BASE11 and BASE12 even on ticks shared with the verbose burst.
	if (!engine->module<Purple8hpGateway>()->sendsTorque()) {
		sendCanVerboseTorque();
	}
#endif
}

#endif // EFI_CAN_SUPPORT || EFI_UNIT_TEST
