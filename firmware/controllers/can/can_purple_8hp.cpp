#include "pch.h"
#include "can_purple_8hp.h"

#if EFI_ENGINE_CONTROL && (EFI_CAN_SUPPORT || EFI_UNIT_TEST)
#include "can_rx.h"

void Purple8hpGateway::setDefaultConfiguration() {
	engineConfiguration->purple8hpEnabled = false;
	engineConfiguration->purple8hpBaseAddress = 0x720;
}

void Purple8hpGateway::clearGear() {
	m_gearDeadline = 0;
	transmissionGear = 0;
	transmissionTargetGear = 0;
	transmissionSelector = -1;
	transmissionShiftActive = -1;
	transmissionShiftDirection = -2;
	clearTorque();
}

void Purple8hpGateway::clearTorque() {
	m_torqueDeadline = 0;
	m_reductionDeadline = 0;
	transmissionTorqueMode = -1;
	transmissionTorqueRequest = 0;
}

void Purple8hpGateway::clearTransmission() {
	m_transmissionDeadline = 0;
	transmissionInputRpm = INT16_MIN;
	transmissionOutputRpm = INT16_MIN;
	transmissionOilTemperature = -41;
	transmissionConverterLock = -1;
	transmissionFanRequest = -1;
}

bool Purple8hpGateway::startSensors() {
	clearGear();
	clearTransmission();
	if (!engineConfiguration->purple8hpEnabled
		|| !engineConfiguration->enableVerboseCanTx /* because RusEFI CAN broadcast depend on this */
		|| !engineConfiguration->canReadEnabled || engineConfiguration->canBroadcastUseChannel >= EFI_CAN_BUS_COUNT) {
		return false;
	}

	for (auto sensor : {&m_inputRpm, &m_outputRpm, &m_oilTemperature}) {
		sensor->invalidate();
		sensor->Register();
	}
	chibios_rt::CriticalSectionLocker lock;
	m_active = true;
	registerCanListener(*this);
	return true;
}

void Purple8hpGateway::stopSensors() {
	if (!m_active) {
		return;
	}

	{
		chibios_rt::CriticalSectionLocker lock;
		m_active = false;
		unregisterCanListener(*this);
		clearGear();
		clearTransmission();
	}
	for (auto sensor : {&m_inputRpm, &m_outputRpm, &m_oilTemperature}) {
		sensor->unregister();
		sensor->invalidate();
	}
}

bool Purple8hpGateway::sendsTorque() const {
	return m_active && engineConfiguration->purple8hpEnabled
		&& engineConfiguration->enableVerboseCanTx && engineConfiguration->canReadEnabled;
}

CanListener* Purple8hpGateway::request(CanCycle cycle) {
	if (cycle.isInterval(CI::_10ms) && sendsTorque()) {
		sendCanVerboseTorque();
	}
	return CanListener::request(cycle);
}

void Purple8hpGateway::onSlowCallback() {
	if (!m_active) {
		return;
	}

	// Do not clear a newly arrived frame while expiring the previous one.
	chibios_rt::CriticalSectionLocker lock;
	const auto nowNt = getTimeNowNt();
	if (m_gearDeadline && nowNt > m_gearDeadline) {
		clearGear();
	} else if (m_torqueDeadline && nowNt >= m_torqueDeadline) {
		clearTorque();
	}
	if (m_transmissionDeadline && nowNt > m_transmissionDeadline) {
		clearTransmission();
	}
}

expected<float> Purple8hpGateway::getTargetSparkEfficiency() const {
#if EFI_TORQUE_ESTIMATOR
	if (!engineConfiguration->enableTorqueEstimator) {
		return unexpected;
	}

	int16_t requestedTorque;
	{
		// Read the request and its deadline from the same CAN frame.
		chibios_rt::CriticalSectionLocker lock;
		const auto nowNt = getTimeNowNt();
		if (!sendsTorque() || transmissionTorqueMode != DecreaseFast
			|| nowNt >= m_torqueDeadline || nowNt >= m_reductionDeadline) {
			return unexpected;
		}
		requestedTorque = transmissionTorqueRequest;
	}

	const auto& torque = *engine->module<TorqueEstimator>();
	const float indicatedTorque = torque.indicatedTorque;
	if (!(indicatedTorque > 0)) {
		return unexpected;
	}

	// Invert the net torque calculation. Missing CLT leaves only indicated torque available.
	const float loss = torque.mechanicalTorqueLoss >= 0 ? torque.mechanicalTorqueLoss : 0;
	return clampF(50, 100.0f * (requestedTorque + loss) / indicatedTorque, 100);
#else
	return unexpected;
#endif
}

static int8_t decodeGearCode(int8_t gear) {
	// Purple uses -1/-2/-3 for P/R/N and 0 for unknown. DetectedGear stays independent.
	return gear >= -3 && gear <= 8 ? gear : 0;
}

void Purple8hpGateway::decodeGear(const CANRxFrame& frame) {
	const auto& data = frame.data8;
	transmissionGear = decodeGearCode(static_cast<int8_t>(data[0]));
	transmissionTargetGear = decodeGearCode(static_cast<int8_t>(data[1]));
	transmissionSelector = data[2] <= 4 ? data[2] : -1;
	transmissionShiftActive = data[3] & 1;
	const auto direction = static_cast<int8_t>(data[4]);
	transmissionShiftDirection = direction >= -1 && direction <= 1 ? direction : -2;
	transmissionTorqueMode = data[5] <= 2 ? data[5] : -1;
	// Inactive requests can contain the FCA no-request sentinel (1547 Nm).
	transmissionTorqueRequest = data[5] == 1 || data[5] == 2 ? static_cast<int16_t>(getTwoBytesLsb(frame, 6)) : 0;
}

static void publish(StoredValueSensor& sensor, int value, bool valid, efitick_t nowNt) {
	if (valid) {
		sensor.setValidValue(static_cast<float>(value), nowNt);
	} else {
		sensor.invalidate(UnexpectedCode::Inconsistent);
	}
}

void Purple8hpGateway::decodeTransmission(const CANRxFrame& frame, efitick_t nowNt) {
	const auto& data = frame.data8;
	transmissionInputRpm = static_cast<int16_t>(getTwoBytesLsb(frame, 0));
	transmissionOutputRpm = static_cast<int16_t>(getTwoBytesLsb(frame, 2));
	const bool oilValid = data[4] != 0xFF;
	const int oilCelsius = oilValid ? data[4] - PACK_ADD_TEMPERATURE : -41;
	transmissionOilTemperature = oilCelsius;
	transmissionConverterLock = data[5] <= 2 ? data[5] : -1;
	transmissionFanRequest = data[6] <= 2 ? data[6] : -1;

	publish(m_inputRpm, transmissionInputRpm, transmissionInputRpm != INT16_MIN, nowNt);
	publish(m_outputRpm, transmissionOutputRpm, transmissionOutputRpm != INT16_MIN, nowNt);
	publish(m_oilTemperature, oilCelsius, oilValid, nowNt);
}

bool Purple8hpGateway::acceptFrame(size_t busIndex, const CANRxFrame& frame) const {
	if (busIndex != engineConfiguration->canBroadcastUseChannel || frame.DLC != 8 || CAN_ISRTR(frame)) {
		return false;
	}

	const uint32_t id = CAN_ID(frame);
	const uint32_t baseId = engineConfiguration->purple8hpBaseAddress;
	return (id == baseId || id == baseId + 1) && bool(CAN_ISX(frame)) == IS_EXT_RANGE_ID(id);
}

void Purple8hpGateway::decodeFrame(const CANRxFrame& frame, efitick_t nowNt) {
	chibios_rt::CriticalSectionLocker lock;
	// Sensor shutdown can unregister this listener after acceptFrame.
	if (!m_active) {
		return;
	}

	const uint32_t id = CAN_ID(frame);
	const uint32_t baseId = engineConfiguration->purple8hpBaseAddress;
	if (id == baseId) {
		// A stream of fresh requests must not extend one continuous intervention.
		const bool continuing = transmissionTorqueMode == DecreaseFast && nowNt < m_torqueDeadline;
		decodeGear(frame);
		if (transmissionTorqueMode == DecreaseFast && !continuing) {
			m_reductionDeadline = nowNt + MaxReductionDuration;
		}
		m_gearDeadline = nowNt + Timeout;
		m_torqueDeadline = nowNt + TorqueTimeout;
	} else if (id == baseId + 1) {
		decodeTransmission(frame, nowNt);
		m_transmissionDeadline = nowNt + Timeout;
	}
}
#endif
