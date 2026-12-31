#pragma once

#include "purple_8hp_state_generated.h"

// The ECU receives Purple status. The gateway itself sends it and owns its shaft sensors.
#if EFI_ENGINE_CONTROL && (EFI_CAN_SUPPORT || EFI_UNIT_TEST)
#include "can_listener.h"
#include "stored_value_sensor.h"

class Purple8hpGateway : public purple_8hp_state_s, public EngineModule, public CanListener {
public:
	using interface_t = Purple8hpGateway;

	// Both IDs are configurable, so acceptFrame supplies the filter.
	Purple8hpGateway() : CanListener(0) {}

	void setDefaultConfiguration() override;
	void onSlowCallback() override;
	CanListener* request(CanCycle cycle) override;
	bool sendsTorque() const;

	// Percent of indicated torque requested by an active fast torque decrease.
	expected<float> getTargetSparkEfficiency() const;

	// [tag:purple_8hp] Called during sensor reconfiguration, before the shaft pin providers start.
	bool startSensors();
	void stopSensors();

private:
	bool acceptFrame(size_t busIndex, const CANRxFrame& frame) const override;
	void decodeFrame(const CANRxFrame& frame, efitick_t nowNt) override;
	void clearGear();
	void clearTorque();
	void clearTransmission();
	void decodeGear(const CANRxFrame& frame);
	void decodeTransmission(const CANRxFrame& frame, efitick_t nowNt);

	// Five missed 10 ms requests end intervention independently of gear and shaft telemetry.
	static constexpr int8_t DecreaseFast = 2;
	static constexpr auto MaxReductionDuration = MS2NT(600);
	static constexpr auto TorqueTimeout = MS2NT(50);
	static constexpr auto Timeout = MS2NT(300);
	StoredValueSensor m_inputRpm{SensorType::InputShaftSpeed, Timeout};
	StoredValueSensor m_outputRpm{SensorType::OutputShaftSpeed, Timeout};
	StoredValueSensor m_oilTemperature{SensorType::TransmissionOilTemperature, Timeout};
	efitick_t m_gearDeadline = 0;
	efitick_t m_torqueDeadline = 0;
	efitick_t m_reductionDeadline = 0;
	efitick_t m_transmissionDeadline = 0;
	bool m_active = false;
};
#endif
