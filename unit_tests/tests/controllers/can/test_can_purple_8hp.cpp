#include "pch.h"
#include "can_purple_8hp.h"
#include "can_rx.h"
#include "init.h"
#include "live_data.h"
#include "tunerstudio.h"

namespace {

CANRxFrame purpleFrame(uint32_t id, const uint8_t (&data)[8]) {
	CANRxFrame frame{};
	if (IS_EXT_RANGE_ID(id)) {
		frame.IDE = CAN_IDE_EXT;
		frame.EID = id;
	} else {
		frame.SID = id;
	}
	frame.DLC = 8;
	std::copy(data, data + 8, frame.data8);
	return frame;
}

struct Purple8hp : testing::Test {
	EngineTestHelper eth{engine_type_e::TEST_ENGINE};

	Purple8hpGateway& gateway = engine->module<Purple8hpGateway>().unmock();

	void SetUp() override {
		engineConfiguration->canReadEnabled = true;
		engineConfiguration->enableVerboseCanTx = true;
		engineConfiguration->canBroadcastUseChannel = CAN_BUS_FIRST;
		engineConfiguration->purple8hpEnabled = true;
		engineConfiguration->purple8hpBaseAddress = 0x720;
		ASSERT_TRUE(gateway.startSensors());
	}

	void TearDown() override {
		gateway.stopSensors();
	}

	void receive(CANRxFrame frame, size_t bus = 0) {
		serviceCanSubscribers(bus, frame, getTimeNowNt());
	}
};

} // namespace

TEST_F(Purple8hp, GearShiftAndTorque) {
	receive(purpleFrame(0x720, {6, 4, 3, 1, 0xFF, 1, 0xCE, 0xFF}));
	const auto* live = getLiveData<purple_8hp_state_s>(0);
	ASSERT_EQ(static_cast<const purple_8hp_state_s*>(&gateway), live);
	EXPECT_EQ(6, live->transmissionGear);
	EXPECT_EQ(4, live->transmissionTargetGear);
	EXPECT_EQ(3, live->transmissionSelector);
	EXPECT_EQ(1, live->transmissionShiftActive);
	EXPECT_EQ(-1, live->transmissionShiftDirection);
	EXPECT_EQ(1, live->transmissionTorqueMode);
	EXPECT_EQ(-50, live->transmissionTorqueRequest);

	for (int gear : {-1, -2, -3, 1, 8, 0, 9, 15}) {
		const auto code = static_cast<uint8_t>(gear);
		receive(purpleFrame(0x720, {code, code, 0xFF, 0, 0, 0, 0x0B, 6}));
		EXPECT_EQ(gear <= 8 ? gear : 0, live->transmissionGear);
		EXPECT_EQ(live->transmissionGear, live->transmissionTargetGear);
		EXPECT_EQ(-1, live->transmissionSelector);
		EXPECT_EQ(0, live->transmissionTorqueRequest);
	}
}

TEST_F(Purple8hp, TransmissionAndUnavailableSignals) {
	static_assert(std::is_same_v<decltype(gateway.transmissionOilTemperature), decltype(engine->outputChannels.coolant)>);
	// Golden payload from Purple's RusEfiEcuOutput.BmwTransmissionStatus.
	receive(purpleFrame(0x721, {0xDC, 5, 0xD4, 0xFE, 180, 2, 2, 0}));
	EXPECT_EQ(1500, Sensor::get(SensorType::InputShaftSpeed).Value);
	EXPECT_EQ(-300, Sensor::get(SensorType::OutputShaftSpeed).Value);
	EXPECT_EQ(140, Sensor::get(SensorType::TransmissionOilTemperature).Value);
	EXPECT_EQ(1500, gateway.transmissionInputRpm);
	EXPECT_EQ(-300, gateway.transmissionOutputRpm);
	EXPECT_EQ(2, gateway.transmissionConverterLock);
	EXPECT_EQ(2, gateway.transmissionFanRequest);
	updateTunerStudioState();
	EXPECT_EQ(140, gateway.transmissionOilTemperature);
	EXPECT_EQ(-300, engine->outputChannels.outputShaftSpeed);
	EXPECT_TRUE(engine->outputChannels.ISSValueValid);
	EXPECT_TRUE(engine->outputChannels.outputShaftSpeedValid);

	receive(purpleFrame(0x721, {0, 0x80, 0, 0, 0xFF, 0xFF, 0xFF, 0}));
	EXPECT_FALSE(Sensor::get(SensorType::InputShaftSpeed).Valid);
	EXPECT_EQ(0, Sensor::get(SensorType::OutputShaftSpeed).Value);
	EXPECT_FALSE(Sensor::get(SensorType::TransmissionOilTemperature).Valid);
	EXPECT_EQ(INT16_MIN, gateway.transmissionInputRpm);
	EXPECT_EQ(0, gateway.transmissionOutputRpm);
	EXPECT_EQ(-41, gateway.transmissionOilTemperature);
	EXPECT_EQ(-1, gateway.transmissionConverterLock);
	EXPECT_EQ(-1, gateway.transmissionFanRequest);
	updateTunerStudioState();
	EXPECT_FALSE(engine->outputChannels.ISSValueValid);
	EXPECT_TRUE(engine->outputChannels.outputShaftSpeedValid);
	receive(purpleFrame(0x721, {0xFF, 0xFF, 0, 0x80, 0, 0, 0, 0}));
	updateTunerStudioState();
	EXPECT_EQ(-1, engine->outputChannels.ISSValue);
	EXPECT_FALSE(engine->outputChannels.outputShaftSpeedValid);
	EXPECT_EQ(-40, gateway.transmissionOilTemperature);
	EXPECT_EQ(0, gateway.transmissionConverterLock);
	EXPECT_EQ(0, gateway.transmissionFanRequest);
}

TEST_F(Purple8hp, IndependentTimeoutsAndRecovery) {
	auto gear = purpleFrame(0x720, {3, 4, 3, 1, 1, 2, 120, 0});
	auto speeds = purpleFrame(0x721, {0x3E, 7, 0x7A, 3, 180, 0xFF, 0xFF, 0});
	receive(gear);
	eth.moveTimeForwardMs(200);
	receive(speeds);
	eth.moveTimeForwardMs(101);
	gateway.onSlowCallback();
	EXPECT_EQ(0, gateway.transmissionGear);
	EXPECT_EQ(-1, gateway.transmissionTorqueMode);
	EXPECT_EQ(0, gateway.transmissionTorqueRequest);
	EXPECT_EQ(1854, gateway.transmissionInputRpm);
	EXPECT_EQ(1854, Sensor::get(SensorType::InputShaftSpeed).Value);
	receive(gear);
	eth.moveTimeForwardMs(200);
	gateway.onSlowCallback();
	EXPECT_EQ(3, gateway.transmissionGear);
	EXPECT_EQ(INT16_MIN, gateway.transmissionOutputRpm);
	EXPECT_EQ(-41, gateway.transmissionOilTemperature);
	EXPECT_FALSE(Sensor::get(SensorType::InputShaftSpeed).Valid);
	EXPECT_FALSE(Sensor::get(SensorType::TransmissionOilTemperature).Valid);
	receive(speeds);
	EXPECT_EQ(890, Sensor::get(SensorType::OutputShaftSpeed).Value);
}

TEST_F(Purple8hp, AddressFormatBusAndLength) {
	gateway.stopSensors();
	engineConfiguration->canBroadcastUseChannel = CAN_BUS_SECOND;
	engineConfiguration->purple8hpBaseAddress = 0x7FF;
	ASSERT_TRUE(gateway.startSensors());
	auto gear = purpleFrame(0x7FF, {3, 4, 3, 1, 1, 2, 120, 0});
	receive(gear);
	auto invalid = gear;
	invalid.DLC = 7;
	receive(invalid, 1);
	invalid = gear;
	invalid.RTR = 1;
	receive(invalid, 1);
	invalid = gear;
	invalid.IDE = CAN_IDE_EXT;
	invalid.EID = 0x7FF;
	receive(invalid, 1);
	receive(purpleFrame(0x720, {4, 4, 3, 0, 0, 0, 0, 0}), 1);
	EXPECT_EQ(0, gateway.transmissionGear);
	receive(gear, 1);
	EXPECT_EQ(3, gateway.transmissionGear);
	receive(purpleFrame(0x800, {0xDC, 5, 0, 0, 40, 0, 0, 0}), 1);
	EXPECT_EQ(1500, Sensor::get(SensorType::InputShaftSpeed).Value);
}

TEST_F(Purple8hp, ListenerFollowsSensorLifecycle) {
	const auto frame = purpleFrame(0x720, {5, 5, 3, 0, 0, 0, 0, 0});
	for (int i = 0; i < 2; i++) {
		EXPECT_NE(nullptr, gateway.getNext());
		receive(frame);
		EXPECT_EQ(5, gateway.transmissionGear);

		gateway.stopSensors();
		EXPECT_EQ(nullptr, gateway.getNext());
		receive(frame);
		EXPECT_EQ(0, gateway.transmissionGear);
		ASSERT_TRUE(gateway.startSensors());
	}
}

TEST_F(Purple8hp, RequiresBroadcastAndCanRead) {
	gateway.stopSensors();
	engineConfiguration->enableVerboseCanTx = false;
	EXPECT_FALSE(gateway.startSensors());
	engineConfiguration->enableVerboseCanTx = true;
	engineConfiguration->canReadEnabled = false;
	EXPECT_FALSE(gateway.startSensors());
	engineConfiguration->canReadEnabled = true;
	engineConfiguration->canBroadcastUseChannel = static_cast<can_broadcast_channel_e>(EFI_CAN_BUS_COUNT);
	EXPECT_FALSE(gateway.startSensors());
	EXPECT_FALSE(Sensor::hasSensor(SensorType::TransmissionOilTemperature));
}

TEST(Purple8hpConfig, ReconfigurePinsAndKeepGearSource) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	ASSERT_FALSE(engineConfiguration->purple8hpEnabled);
	EXPECT_EQ(0x720, engineConfiguration->purple8hpBaseAddress);
	engineConfiguration->totalGearsCount = 1;
	engineConfiguration->gearRatio[0] = 1;
	auto& detector = engine->module<GearDetector>().unmock();
	detector.onConfigurationChange(nullptr);
	engineConfiguration->tcuInputSpeedSensorPin = Gpio::A2;
	engineConfiguration->outputShaftSpeedSensorPin = Gpio::A3;
	initNewSensors();
	auto inputPin = Sensor::getSensorOfType(SensorType::InputShaftSpeed);
	auto outputPin = Sensor::getSensorOfType(SensorType::OutputShaftSpeed);
	ASSERT_NE(nullptr, inputPin);
	ASSERT_NE(nullptr, outputPin);
	EXPECT_EQ(&detector, Sensor::getSensorOfType(SensorType::DetectedGear));

	stopSensors();
	engineConfiguration->canReadEnabled = true;
	engineConfiguration->enableVerboseCanTx = true;
	engineConfiguration->canBroadcastUseChannel = CAN_BUS_FIRST;
	engineConfiguration->purple8hpEnabled = true;
	reconfigureSensors();
	detector.onConfigurationChange(nullptr);
	EXPECT_NE(inputPin, Sensor::getSensorOfType(SensorType::InputShaftSpeed));
	EXPECT_NE(outputPin, Sensor::getSensorOfType(SensorType::OutputShaftSpeed));
	auto frame = purpleFrame(0x720, {5, 5, 3, 0, 0, 0, 0, 0});
	auto& gateway = engine->module<Purple8hpGateway>().unmock();
	serviceCanSubscribers(0, frame, getTimeNowNt());
	EXPECT_EQ(5, gateway.transmissionGear);
	EXPECT_EQ(&detector, Sensor::getSensorOfType(SensorType::DetectedGear));
	EXPECT_TRUE(Sensor::hasSensor(SensorType::TransmissionOilTemperature));

	stopSensors();
	engineConfiguration->enableVerboseCanTx = false;
	reconfigureSensors();
	detector.onConfigurationChange(nullptr);
	serviceCanSubscribers(0, frame, getTimeNowNt());
	EXPECT_EQ(inputPin, Sensor::getSensorOfType(SensorType::InputShaftSpeed));
	EXPECT_EQ(outputPin, Sensor::getSensorOfType(SensorType::OutputShaftSpeed));
	EXPECT_EQ(&detector, Sensor::getSensorOfType(SensorType::DetectedGear));
	EXPECT_EQ(0, gateway.transmissionGear);
	EXPECT_FALSE(Sensor::hasSensor(SensorType::TransmissionOilTemperature));
	stopSensors();
}
