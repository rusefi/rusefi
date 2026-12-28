#pragma once

#include "purple_8hp_state_generated.h"

#if EFI_CAN_SUPPORT || EFI_UNIT_TEST
#include "can.h"
#include "stored_value_sensor.h"

class Purple8hpGateway : public purple_8hp_state_s, public EngineModule {
public:
	using interface_t = Purple8hpGateway;

	void setDefaultConfiguration() override;
	void onSlowCallback() override;

	// [tag:purple_8hp] Called during sensor reconfiguration, before the shaft pin providers start.
	bool startSensors();
	void stopSensors();
	void processFrame(size_t busIndex, const CANRxFrame& frame, efitick_t nowNt);

private:
	void clearGear();
	void clearTransmission();
	void decodeGear(const CANRxFrame& frame);
	void decodeTransmission(const CANRxFrame& frame, efitick_t nowNt);

	// Purple sends each frame every 100 ms. Expire the two IDs independently.
	static constexpr auto Timeout = MS2NT(300);
	StoredValueSensor m_inputRpm{SensorType::InputShaftSpeed, Timeout};
	StoredValueSensor m_outputRpm{SensorType::OutputShaftSpeed, Timeout};
	StoredValueSensor m_oilTemperature{SensorType::TransmissionOilTemperature, Timeout};
	efitick_t m_gearDeadline = 0;
	efitick_t m_transmissionDeadline = 0;
	bool m_active = false;
};
#endif
