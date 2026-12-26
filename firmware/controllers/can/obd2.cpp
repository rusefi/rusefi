/*
 * @file obd2.cpp
 *
 * ISO 15765-4
 * http://en.wikipedia.org/wiki/OBD-II_PIDs
 *
 * @date Jun 9, 2015
 * @author Andrey Belomutskiy, (c) 2012-2020
 *
 * This file is part of rusEfi - see http://rusefi.com
 *
 * rusEfi is free software; you can redistribute it and/or modify it under the terms of
 * the GNU General Public License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 *
 * rusEfi is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without
 * even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with this program.
 * If not, see <http://www.gnu.org/licenses/>.
 */

#include "pch.h"

#if EFI_CAN_SUPPORT || EFI_UNIT_TEST

#include "obd2.h"
#include "can.h"
#include "can_msg_tx.h"
#include "fuel_math.h"
#include "malfunction_central.h"

static const int16_t supportedPids0120[] = {
	PID_MONITOR_STATUS,
	PID_FUEL_SYSTEM_STATUS,
	PID_ENGINE_LOAD,
	PID_COOLANT_TEMP,
	PID_STFT_BANK1,
	PID_STFT_BANK2,
	PID_INTAKE_MAP,
	PID_RPM,
	PID_SPEED,
	PID_TIMING_ADVANCE,
	PID_INTAKE_TEMP,
	PID_THROTTLE,
	-1
};

static const int16_t supportedPids2140[] = {
	PID_FUEL_AIR_RATIO_1,
	-1
};

static const int16_t supportedPids4160[] = {
	PID_CONTROL_UNIT_VOLTAGE,
	PID_ETHANOL,
	PID_FUEL_RATE,
	PID_OIL_TEMPERATURE,
	-1
};

void obdSendPacket(int mode, int PID, int numBytes, uint32_t iValue, size_t busIndex) {
	CanTxMessage resp(CanCategory::OBD, OBD_TEST_RESPONSE, 8, DEFAULT_BUS_INDEX);

	// Respond on the same bus we got the request from
	resp.busIndex = busIndex;

	// write number of bytes
	resp[0] = (uint8_t)(2 + numBytes);
	// write 2 bytes of header
	resp[1] = (uint8_t)(0x40 + mode);
	resp[2] = (uint8_t)PID;
	// write N data bytes
	for (int i = 8 * (numBytes - 1), j = 3; i >= 0; i -= 8, j++) {
		resp[j] = (uint8_t)((iValue >> i) & 0xff);
	}
}

#define _1_MODE 1

static void obdSendValue(int mode, int PID, int numBytes, float value, size_t busIndex) {
	efiAssertVoid(ObdCode::CUSTOM_ERR_6662, numBytes <= 2, "invalid numBytes");
	int iValue = (int)efiRound(value, 1.0f);
	// clamp to uint8_t (0..255) or uint16_t (0..65535)
	iValue = maxI(minI(iValue, (numBytes == 1) ? 255 : 65535), 0);
	obdSendPacket(mode, PID, numBytes, iValue, busIndex);
}


// #define MOCK_SUPPORTED_PIDS 0xffffffff

void obdWriteSupportedPids(int PID, int bitOffset, const int16_t *supportedPids, size_t busIndex) {
	uint32_t value = 0;
	// gather all 32 bit fields
	for (int i = 0; i < 32 && supportedPids[i] > 0; i++)
		value |= 1 << (31 + bitOffset - supportedPids[i]);

#ifdef MOCK_SUPPORTED_PIDS
	// for OBD debug
	value = MOCK_SUPPORTED_PIDS;
#endif

	obdSendPacket(1, PID, 4, value, busIndex);
}

void handleGetDataRequest(const CANRxFrame& rx, size_t busIndex) {
	int pid = rx.data8[2];
	switch (pid) {
	case PID_SUPPORTED_PIDS_REQUEST_01_20:
		obdWriteSupportedPids(pid, 1, supportedPids0120, busIndex);
		break;
	case PID_SUPPORTED_PIDS_REQUEST_21_40:
		obdWriteSupportedPids(pid, 0x21, supportedPids2140, busIndex);
		break;
	case PID_SUPPORTED_PIDS_REQUEST_41_60:
		obdWriteSupportedPids(pid, 0x41, supportedPids4160, busIndex);
		break;
	case PID_MONITOR_STATUS:
		obdSendPacket(1, pid, 4, 0, busIndex);	// todo: add statuses
		break;
	case PID_FUEL_SYSTEM_STATUS:
		// todo: add statuses
		obdSendValue(_1_MODE, pid, 2, (2<<8)|(0), busIndex);	// 2 = "Closed loop, using oxygen sensor feedback to determine fuel mix"
		break;
	case PID_ENGINE_LOAD:
		obdSendValue(_1_MODE, pid, 1, getFuelingLoad() * ODB_TPS_BYTE_PERCENT, busIndex);
		break;
	case PID_COOLANT_TEMP:
		obdSendValue(_1_MODE, pid, 1, Sensor::getOrZero(SensorType::Clt) + ODB_TEMP_EXTRA, busIndex);
		break;
	case PID_STFT_BANK1:
		obdSendValue(_1_MODE, pid, 1, 128 * engine->engineState.stftCorrection[0], busIndex);
		break;
	case PID_STFT_BANK2:
		obdSendValue(_1_MODE, pid, 1, 128 * engine->engineState.stftCorrection[1], busIndex);
		break;
	case PID_INTAKE_MAP:
		obdSendValue(_1_MODE, pid, 1, Sensor::getOrZero(SensorType::Map), busIndex);
		break;
	case PID_RPM:
		obdSendValue(_1_MODE, pid, 2, Sensor::getOrZero(SensorType::Rpm) * ODB_RPM_MULT, busIndex);	//	rotation/min.	(A*256+B)/4
		break;
	case PID_SPEED:
		obdSendValue(_1_MODE, pid, 1, Sensor::getOrZero(SensorType::VehicleSpeed), busIndex);
		break;
	case PID_TIMING_ADVANCE: {
		float timing = engine->engineState.timingAdvance[0];
		timing = (timing > 360.0f) ? (timing - 720.0f) : timing;
		obdSendValue(_1_MODE, pid, 1, (timing + 64.0f) * 2.0f, busIndex);		// angle before TDC.	(A/2)-64
		break;
		}
	case PID_INTAKE_TEMP:
		obdSendValue(_1_MODE, pid, 1, Sensor::getOrZero(SensorType::Iat) + ODB_TEMP_EXTRA, busIndex);
		break;
	case PID_INTAKE_MAF:
		obdSendValue(_1_MODE, pid, 2, Sensor::getOrZero(SensorType::Maf) * 100.0f, busIndex);	// grams/sec	(A*256+B)/100
		break;
	case PID_THROTTLE:
		obdSendValue(_1_MODE, pid, 1, Sensor::getOrZero(SensorType::Tps1) * ODB_TPS_BYTE_PERCENT, busIndex);	// (A*100/255)
		break;
	case PID_FUEL_AIR_RATIO_1: {
		float lambda = clampF(0, Sensor::getOrZero(SensorType::Lambda1), 1.99f);

		uint16_t scaled = static_cast<uint16_t>(lambda * 32768);

		obdSendPacket(1, pid, 4, scaled << 16, busIndex);
		break;
	} case PID_FUEL_RATE: {

#ifdef MODULE_ODOMETER
		float gPerSecond = engine->module<TripOdometer>()->getConsumptionGramPerSecond();
#else
		float gPerSecond = 0;
#endif // MODULE_ODOMETER

		float gPerHour = gPerSecond * 3600;
		float literPerHour = gPerHour * 0.00139f;
		obdSendValue(_1_MODE, pid, 2, literPerHour * 20.0f, busIndex);	//	L/h.	(A*256+B)/20
		break;
	} case PID_CONTROL_UNIT_VOLTAGE: {
		obdSendValue(_1_MODE, pid, 2, 1000 * Sensor::getOrZero(SensorType::BatteryVoltage), busIndex);
		break;
	} case PID_ETHANOL: {
		obdSendValue(_1_MODE, pid, 1, (255.0f / 100) * Sensor::getOrZero(SensorType::FuelEthanolPercent), busIndex);
		break;
	} case PID_OIL_TEMPERATURE: {
		obdSendValue(_1_MODE, pid, 1, Sensor::getOrZero(SensorType::OilTemperature) + ODB_TEMP_EXTRA, busIndex);
		break;
	} default:
		// ignore unhandled PIDs
		break;
	}
}

#if HAS_CAN_FRAME
namespace {
constexpr size_t MaxDtcCount = MAX_ERROR_CODES_COUNT;
static_assert(MaxDtcCount >= PastCodeHistory::Capacity);
constexpr auto FlowControlTimeout = MS2NT(1000);

// The CAN RX thread accepts flow control while the TX worker sends paced frames.
// The per-bus transfer state is shared between those threads.
struct DtcResponse {
	uint8_t payload[2 + MaxDtcCount * 2]{};
	size_t length = 0;
	size_t offset = 0;
	uint8_t sequence = 0;
	uint8_t inFlight = 0;
	uint8_t framesInBlock = 0;
	uint8_t waitFrames = 0;
	efitick_t expiresAt = 0;
	efitick_t nextAt = 0;
	efitick_t separation = 0;
};

DtcResponse dtcResponses[EFI_CAN_BUS_COUNT];

bool isObdPowertrainCode(ObdCode code) {
	// rusEFI numbers P-codes in decimal and reserves higher values for internal codes.
	const auto value = static_cast<unsigned>(code);
	return value > 0 && value < 4000;
}

void appendDtc(DtcResponse& response, ObdCode code) {
	const auto value = static_cast<unsigned>(code);
	response.payload[response.length++] = ((value / 1000) << 4) | (value / 100 % 10);
	response.payload[response.length++] = ((value / 10 % 10) << 4) | (value % 10);
	response.payload[1]++;
}

DtcResponse makeDtcResponse(uint8_t mode) {
	DtcResponse response;
	response.payload[0] = 0x40 + mode;
	response.length = 2;
	if (mode == OBD_STORED_DIAGNOSTIC_TROUBLE_CODES) {
#if EFI_FILE_LOGGING || EFI_UNIT_TEST
		const auto history = engine->engineState.warnings.pastCodes.snapshot();
		for (size_t i = 0; i < history.count; i++) {
			if (isObdPowertrainCode(history.entries[i].code)) {
				appendDtc(response, history.entries[i].code);
			}
		}
#endif
	} else {
		error_codes_set_s codes;
		getErrorCodes(&codes, isObdPowertrainCode);
		for (size_t i = 0; i < codes.count; i++) {
			appendDtc(response, codes.error_codes[i]);
		}
	}
	return response;
}

void handleDtcRequest(uint8_t mode, size_t busIndex) {
	auto response = makeDtcResponse(mode);
	uint8_t frame[8]{};
	if (response.length <= 7) {
		frame[0] = response.length;
		memcpy(frame + 1, response.payload, response.length);
	} else {
		frame[0] = 0x10; // The longest DTC response fits in the low byte of the ISO-TP length.
		frame[1] = response.length;
		memcpy(frame + 2, response.payload, 6);
		response.offset = 6;
		response.sequence = 1;
	}
	const auto now = getTimeNowNt();
	auto& active = dtcResponses[busIndex];
	{
		chibios_rt::CriticalSectionLocker lock;
		if (active.length && now < active.expiresAt) {
			return;
		}
		active.length = 0;
		if (response.offset) {
			response.expiresAt = now + FlowControlTimeout;
			active = response;
		}
	}

	CanTxMessage tx(CanCategory::OBD, OBD_TEST_RESPONSE, sizeof(frame), busIndex);
	tx.setArray(frame);
	if (!tx.submit() && response.offset) {
		chibios_rt::CriticalSectionLocker lock;
		active.length = 0;
	}
}

void handleDtcFlowControl(const CANRxFrame& rx, size_t busIndex) {
	const auto now = getTimeNowNt();
	chibios_rt::CriticalSectionLocker lock;
	auto& response = dtcResponses[busIndex];
	if (!response.length || response.framesInBlock || now >= response.expiresAt) {
		return;
	}
	const auto status = rx.data8[0] & 0x0f;
	if (status == 1 && ++response.waitFrames <= 3) {
		response.expiresAt = now + FlowControlTimeout;
		return;
	}
	if (status != 0) {
		response.length = 0;
		return;
	}
	response.waitFrames = 0;
	response.framesInBlock = rx.data8[1] ? rx.data8[1] : UINT8_MAX;
	const auto separation = rx.data8[2];
	// ISO-TP reserves the remaining values and treats them as 127 ms.
	response.separation = separation >= 0xf1 && separation <= 0xf9
		? US2NT((separation - 0xf0) * 100) : MS2NT(std::min<int>(separation, 0x7f));
	response.expiresAt = now + FlowControlTimeout;
}
}

void obdServiceDtcResponse(size_t busIndex, efitick_t now) {
	auto& response = dtcResponses[busIndex];
	uint8_t frame[8]{};
	{
		chibios_rt::CriticalSectionLocker lock;
		if (now >= response.expiresAt) {
			response.length = 0;
		}
		if (!response.length || !response.framesInBlock || response.inFlight || now < response.nextAt) {
			return;
		}
		frame[0] = 0x20 | response.sequence++;
		const auto count = std::min<size_t>(7, response.length - response.offset);
		memcpy(frame + 1, response.payload + response.offset, count);
		response.offset += count;
		response.framesInBlock--;
		response.inFlight = frame[0];
	}

	CanTxMessage tx(CanCategory::OBD, OBD_TEST_RESPONSE, sizeof(frame), busIndex);
	tx.setArray(frame);
	if (!tx.submit()) {
		chibios_rt::CriticalSectionLocker lock;
		response.length = 0;
	}
}

void obdOnDtcFrameTransmitted(size_t busIndex, const CANTxFrame& frame, bool success) {
	if (CAN_ISX(frame) || CAN_SID(frame) != OBD_TEST_RESPONSE || (frame.data8[0] & 0xf0) != 0x20) {
		return;
	}
	const auto now = getTimeNowNt();
	chibios_rt::CriticalSectionLocker lock;
	auto& response = dtcResponses[busIndex];
	if (!response.length || response.inFlight != frame.data8[0]) {
		return;
	}
	response.inFlight = 0;
	if (!success || response.offset == response.length) {
		response.length = 0;
		return;
	}
	// Start separation from controller acceptance, rather than queue submission.
	response.nextAt = now + response.separation;
	response.expiresAt = now + FlowControlTimeout;
}

void obdOnCanPacketRx(const CANRxFrame& rx, size_t busIndex) {
	if (busIndex >= EFI_CAN_BUS_COUNT || CAN_ISX(rx) || CAN_ISRTR(rx) || rx.DLC < 2 || rx.DLC > 8) {
		return;
	}

	const auto id = CAN_SID(rx);
	if (id == OBD_PHYSICAL_REQUEST && rx.DLC >= 3 && (rx.data8[0] & 0xf0) == 0x30) {
		handleDtcFlowControl(rx, busIndex);
		return;
	}
	if (id != OBD_TEST_REQUEST && id != OBD_PHYSICAL_REQUEST) {
		return;
	}

	if (rx.DLC >= 3 && rx.data8[0] == _OBD_2 && rx.data8[1] == OBD_CURRENT_DATA) {
		handleGetDataRequest(rx, busIndex);
	} else if (rx.data8[0] == 1 && (rx.data8[1] == OBD_STORED_DIAGNOSTIC_TROUBLE_CODES
		|| rx.data8[1] == OBD_PENDING_DIAGNOSTIC_TROUBLE_CODES)) {
		handleDtcRequest(rx.data8[1], busIndex);
#if EFI_FILE_LOGGING || EFI_UNIT_TEST
	} else if (rx.data8[0] == 1 && rx.data8[1] == OBD_CLEAR_DIAGNOSTIC_TROUBLE_CODES) {
		uint8_t response[8]{};
		if (engine->rpmCalculator.isStopped()) {
			engine->engineState.warnings.pastCodes.clear();
			response[0] = 1;
			response[1] = 0x40 + OBD_CLEAR_DIAGNOSTIC_TROUBLE_CODES;
		} else {
			response[0] = 3;
			response[1] = 0x7f;
			response[2] = OBD_CLEAR_DIAGNOSTIC_TROUBLE_CODES;
			response[3] = 0x22; // Conditions not correct.
		}

		CanTxMessage tx(CanCategory::OBD, OBD_TEST_RESPONSE, sizeof(response), busIndex);
		tx.setArray(response);
		tx.submit();
#endif
	}
}
#endif /* HAS_CAN_FRAME */

#endif /* EFI_CAN_SUPPORT */
