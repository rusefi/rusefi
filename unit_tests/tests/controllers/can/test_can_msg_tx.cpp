#include "pch.h"
#include "can_msg_tx.h"
#include "can_purple_8hp.h"
#include "can_startup.h"
#include "gmock/gmock.h"
#include "isotp.h"
#include "rusefi_lua.h"
#include "second_tables.h"
#include "torque_estimator.h"
#include <vector>

namespace {

CANDriver primaryCan;
CANDriver unacknowledgedSecondaryCan;
uint32_t simulatedTimeMs;
uint32_t primaryTransmitTimeMs;
uint32_t primaryTransmitCount;
uint32_t secondaryTransmitCount;
CANTxFrame lastPrimaryFrame;
CANTxFrame lastSecondaryFrame;
std::vector<uint32_t> primaryFrameIds;
bool secondaryMailboxAvailable;
bool drainWaitHook;
bool resetWaitHook;
bool reenterWaitHook;
bool disableWaitHook;
bool cancelAfterFailedWaitHook;
msg_t reenterResult;
bool servicingFromReschedule;

void serviceWorkerFromReschedule() {
	if (!servicingFromReschedule) {
		servicingFromReschedule = true;
		CanTxMessage::serviceOne(0);
		servicingFromReschedule = false;
	}
}

msg_t simulatedCanTransmit(CANDriver* device, canmbx_t, CANTxFrame* frame, can_sysinterval_t) {
	if (device == &unacknowledgedSecondaryCan) {
		secondaryTransmitCount++;
		lastSecondaryFrame = *frame;
		return secondaryMailboxAvailable ? MSG_OK : MSG_TIMEOUT;
	}

	if (device == &primaryCan) {
		primaryTransmitCount++;
		primaryTransmitTimeMs = simulatedTimeMs;
		lastPrimaryFrame = *frame;
		primaryFrameIds.push_back(CAN_ID(*frame));
	}

	return MSG_OK;
}

void sendSyntheticPrimaryCanFrame() {
	{
		CanTxMessage announcement(CanCategory::SERIAL, 0x770017, 8, /* bus */ 0, /* extended */ true);
	}
	// Run the CAN1 worker here because host tests do not start real worker threads.
	CanTxMessage::serviceOne(0);
}

// Simulate what happens while a sender waits: run the worker, reset the bus,
// disable transmission, or start another send, depending on the test.
void serviceWaitHook(size_t bus) {
	if (disableWaitHook) {
		engine->allowCanTx = false;
	}
	if (resetWaitHook) {
		CanTxMessage::stopBus(bus);
		return;
	}
	if (cancelAfterFailedWaitHook) {
		CanTxMessage::serviceOne(bus);
		CanTxMessage::setWaitHookForUnitTest(nullptr);
		return;
	}
	if (drainWaitHook) {
		CanTxMessage::serviceOne(bus);
	}
	if (reenterWaitHook) {
		reenterWaitHook = false;
		CanTxMessage nested(CanCategory::SERIAL, 0x456, 8, bus);
		reenterResult = nested.submitAndWait(TIME_IMMEDIATE);
	}
}

class DualCanWithDisconnectedSecondaryTest : public ::testing::Test {
protected:
	void SetUp() override {
		if (EFI_CAN_BUS_COUNT < 2) {
			GTEST_SKIP() << "Requires two physical CAN buses";
		}
		canTransmitMock = simulatedCanTransmit;
		CanTxMessage::setDevice(0, &primaryCan);
		CanTxMessage::setDevice(1, &unacknowledgedSecondaryCan);
		CanTxMessage::stopBus(0);
		CanTxMessage::stopBus(1);
		simulatedTimeMs = 0;
		primaryTransmitTimeMs = 0;
		primaryTransmitCount = 0;
		secondaryTransmitCount = 0;
		secondaryMailboxAvailable = false;
		lastPrimaryFrame = {};
		lastSecondaryFrame = {};
		primaryFrameIds.clear();
		drainWaitHook = false;
		resetWaitHook = false;
		reenterWaitHook = false;
		disableWaitHook = false;
		cancelAfterFailedWaitHook = false;
		reenterResult = MSG_OK;
		servicingFromReschedule = false;
		CanTxMessage::setWaitHookForUnitTest(serviceWaitHook);
		CanTxMessage::setRescheduleHookForUnitTest(nullptr);
	}

	void TearDown() override {
		CanTxMessage::removeDevice(0);
		CanTxMessage::removeDevice(1);
		canTransmitMock = nullptr;
		CanTxMessage::setWaitHookForUnitTest(nullptr);
		CanTxMessage::setRescheduleHookForUnitTest(nullptr);
	}
};

} // namespace

namespace {

class CanStartupTest : public ::testing::Test {
protected:
	struct StartupOperations {
		MOCK_METHOD(CANDriver*, getDevice, (size_t));
		MOCK_METHOD(void, duplicateDevice, (size_t, size_t));
		MOCK_METHOD(void, configureDevice, (size_t, CANDriver*));
		MOCK_METHOD(void, startWriter, ());
		MOCK_METHOD(void, startReader, (size_t, CANDriver*));
		MOCK_METHOD(void, startSniffer, ());
	};

	// Fail if startup makes a call the test did not expect, such as starting
	// a worker when no CAN device is configured.
	testing::StrictMock<StartupOperations> ops;
	CANDriver primary;
	CANDriver secondary;
};

TEST_F(CanStartupTest, SinglePhysicalBusStartsOnlyPrimary) {
	testing::InSequence sequence;
	EXPECT_CALL(ops, getDevice(0)).WillOnce(testing::Return(&primary));
	EXPECT_CALL(ops, configureDevice(0, &primary));
	EXPECT_CALL(ops, startWriter());
	EXPECT_CALL(ops, startReader(0, &primary));
	EXPECT_CALL(ops, startSniffer());
	EXPECT_TRUE(startCan<1>(true, true, ops));
}

TEST_F(CanStartupTest, ReadEnabledWithPeriodicWriterDisabled) {
	testing::InSequence sequence;
	EXPECT_CALL(ops, getDevice(0)).WillOnce(testing::Return(&primary));
	EXPECT_CALL(ops, getDevice(1)).WillOnce(testing::Return(nullptr));
	EXPECT_CALL(ops, configureDevice(0, &primary));
	// Lua/ISO-TP still need the TX worker when periodic broadcasts are disabled.
	EXPECT_CALL(ops, startWriter()).Times(1);
	EXPECT_CALL(ops, startReader(0, &primary));
	EXPECT_CALL(ops, startReader(1, nullptr));
	EXPECT_CALL(ops, startSniffer());
	EXPECT_TRUE(startCan<2>(true, false, ops));
}

TEST_F(CanStartupTest, WriteOnlyStartsWriterAfterAllDevicesAreConfigured) {
	testing::InSequence sequence;
	EXPECT_CALL(ops, getDevice(0)).WillOnce(testing::Return(&primary));
	EXPECT_CALL(ops, getDevice(1)).WillOnce(testing::Return(&secondary));
	EXPECT_CALL(ops, configureDevice(0, &primary));
	EXPECT_CALL(ops, configureDevice(1, &secondary));
	EXPECT_CALL(ops, startWriter());
	EXPECT_TRUE(startCan<2>(false, true, ops));
}

TEST_F(CanStartupTest, BothFeaturesEnabledStartsWriterBeforeReaders) {
	testing::InSequence sequence;
	EXPECT_CALL(ops, getDevice(0)).WillOnce(testing::Return(nullptr));
	EXPECT_CALL(ops, getDevice(1)).WillOnce(testing::Return(&secondary));
	EXPECT_CALL(ops, configureDevice(1, &secondary));
	EXPECT_CALL(ops, startWriter());
	EXPECT_CALL(ops, startReader(0, nullptr));
	EXPECT_CALL(ops, startReader(1, &secondary));
	EXPECT_CALL(ops, startSniffer());
	EXPECT_TRUE(startCan<2>(true, true, ops));
}

TEST_F(CanStartupTest, BothFeaturesDisabledDoesNotDiscoverOrStartDevices) {
	EXPECT_FALSE(startCan<2>(false, false, ops));
}

TEST_F(CanStartupTest, MissingDevicesDoNotStartWorkers) {
	testing::InSequence sequence;
	EXPECT_CALL(ops, getDevice(0)).WillOnce(testing::Return(nullptr));
	EXPECT_CALL(ops, getDevice(1)).WillOnce(testing::Return(nullptr));
	EXPECT_FALSE(startCan<2>(true, true, ops));
}

TEST_F(CanStartupTest, DuplicateDevicesFailBeforeStartingAnyPeripheral) {
	testing::InSequence sequence;
	EXPECT_CALL(ops, getDevice(0)).WillOnce(testing::Return(&primary));
	EXPECT_CALL(ops, getDevice(1)).WillOnce(testing::Return(&primary));
	EXPECT_CALL(ops, duplicateDevice(1, 0));
	EXPECT_FALSE(startCan<2>(true, true, ops));
}

} // namespace

TEST(CanTxMessage, SetIntValueLsb) {
    // We need some setup because CanTxMessage destructor tries to send the message.
    // In unit tests, txCanBuffer is used.

    // Create a message
    CanTxMessage msg(CanCategory::NBC, 0x123, 8, /*bus*/0);

    uint32_t value = 0x12345678;
    msg.setIntValueLsb(value, 0);

    EXPECT_EQ(msg[0], 0x78);
    EXPECT_EQ(msg[1], 0x56);
    EXPECT_EQ(msg[2], 0x34);
    EXPECT_EQ(msg[3], 0x12);

    value = 0xAABBCCDD;
    msg.setIntValueLsb(value, 4);

    EXPECT_EQ(msg[4], 0xDD);
    EXPECT_EQ(msg[5], 0xCC);
    EXPECT_EQ(msg[6], 0xBB);
    EXPECT_EQ(msg[7], 0xAA);
}

TEST_F(DualCanWithDisconnectedSecondaryTest, DisconnectedSecondaryDelaysHealthyPrimaryTransmission) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	// Healthy baseline: a CAN1 frame sends immediately when no secondary frames precede it.
	sendSyntheticPrimaryCanFrame();
	EXPECT_EQ(0u, primaryTransmitTimeMs);
	EXPECT_EQ(1u, primaryTransmitCount);
	EXPECT_EQ(0x770017u, CAN_ID(lastPrimaryFrame));
	EXPECT_EQ(CAN_IDE_EXT, lastPrimaryFrame.IDE);

	// Queue 13 frames on disconnected CAN2. CAN1 must send immediately,
	// without waiting for CAN2's 100 ms timeout on each frame.
	simulatedTimeMs = 0;
	engineConfiguration->canBroadcastUseChannel = static_cast<can_broadcast_channel_e>(1);
	sendCanVerbose();
	sendSyntheticPrimaryCanFrame();

	EXPECT_EQ(2u, primaryTransmitCount);
	EXPECT_EQ(0u, primaryTransmitTimeMs);
	EXPECT_EQ(0u, secondaryTransmitCount);
	for (int i = 0; i < 13; i++) {
		EXPECT_FALSE(CanTxMessage::serviceOne(1));
		advanceTimeUs(MS2US(100));
		simulatedTimeMs += 100;
		ASSERT_TRUE(CanTxMessage::serviceOne(1));
	}
	EXPECT_EQ(13u, secondaryTransmitCount);
	EXPECT_EQ(1300u, simulatedTimeMs);
}

TEST_F(DualCanWithDisconnectedSecondaryTest, QueueCopiesFrameAndExplicitSubmissionDoesNotDoubleSend) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	{
		CanTxMessage message(CanCategory::SERIAL, 0x123, 8, 0);
		message[0] = 0x5a;
		ASSERT_TRUE(message.submit());
		message[0] = 0;
	}

	ASSERT_TRUE(CanTxMessage::serviceOne(0));
	EXPECT_EQ(1u, primaryTransmitCount);
	EXPECT_EQ(0x5au, lastPrimaryFrame.data8[0]);
	EXPECT_FALSE(CanTxMessage::serviceOne(0));
}

// PR #10225: blocking mailbox waits require extra worker stacks on F407,
// leaving too little memory for Lua. Sharing a worker requires nonblocking
// service of each bus. Nonblocking service leaves CAN2's failed head pending,
// so a healthy CAN1 frame can still be sent by the shared worker.
TEST_F(DualCanWithDisconnectedSecondaryTest, MailboxWaitPreventsSharingTransmitWorker) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	{
		CanTxMessage message(CanCategory::SERIAL, 0x123, 8, 1);
		ASSERT_TRUE(message.submit());
	}
	CanTxMessage::serviceOne(1);
	sendSyntheticPrimaryCanFrame();
	EXPECT_EQ(1u, secondaryTransmitCount);
	EXPECT_EQ(1u, primaryTransmitCount);
	EXPECT_EQ(0u, primaryTransmitTimeMs);
}

TEST_F(DualCanWithDisconnectedSecondaryTest, MailboxRetriesKeepFifoHeadUntilSuccessOrDeadline) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	{
		CanTxMessage first(CanCategory::SERIAL, 0x123, 8, 1);
		CanTxMessage second(CanCategory::SERIAL, 0x124, 8, 1);
		ASSERT_TRUE(first.submit());
		ASSERT_TRUE(second.submit());
	}
	EXPECT_FALSE(CanTxMessage::serviceOne(1));
	advanceTimeUs(MS2US(99));
	EXPECT_FALSE(CanTxMessage::serviceOne(1));
	EXPECT_EQ(0x123u, CAN_ID(lastSecondaryFrame));
	secondaryMailboxAvailable = true;
	EXPECT_TRUE(CanTxMessage::serviceOne(1));
	EXPECT_EQ(0x123u, CAN_ID(lastSecondaryFrame));
	EXPECT_TRUE(CanTxMessage::serviceOne(1));
	EXPECT_EQ(0x124u, CAN_ID(lastSecondaryFrame));
	EXPECT_EQ(4u, secondaryTransmitCount);

	secondaryMailboxAvailable = false;
	{
		CanTxMessage expired(CanCategory::SERIAL, 0x125, 8, 1);
		ASSERT_TRUE(expired.submit());
	}
	EXPECT_FALSE(CanTxMessage::serviceOne(1));
	advanceTimeUs(MS2US(100));
	EXPECT_TRUE(CanTxMessage::serviceOne(1));
	EXPECT_EQ(5u, secondaryTransmitCount); // Deadline discards without another transmit.
}

TEST_F(DualCanWithDisconnectedSecondaryTest, MailboxDeadlineHandlesMillisecondClockWrap) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	// The microsecond setter takes int; use the wide native-tick setter here.
	setTimeNowNt(USF2NT(static_cast<efitick_t>(UINT32_MAX - 50) * 1000));
	{
		CanTxMessage message(CanCategory::SERIAL, 0x126, 8, 1);
		ASSERT_TRUE(message.submit());
	}
	EXPECT_FALSE(CanTxMessage::serviceOne(1));
	advanceTimeUs(MS2US(99));
	EXPECT_FALSE(CanTxMessage::serviceOne(1));
	advanceTimeUs(MS2US(1));
	EXPECT_TRUE(CanTxMessage::serviceOne(1));
	EXPECT_EQ(2u, secondaryTransmitCount);
}

TEST_F(DualCanWithDisconnectedSecondaryTest, FullQueueDropsNewestAndResetDiscardsTraffic) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	// the drop count is a lifetime diagnostic that no reset clears: compare with where it started
	int dropsBefore = CanTxMessage::getQueueDropCount(1);
	for (int i = 0; i < CAN_TX_QUEUE_CAPACITY; i++) {
		CanTxMessage message(CanCategory::SERIAL, i, 8, 1);
		ASSERT_TRUE(message.submit());
	}
	{
		CanTxMessage newest(CanCategory::SERIAL, 0x7ff, 8, 1);
		EXPECT_FALSE(newest.submit());
	}
	EXPECT_EQ(dropsBefore + 1, CanTxMessage::getQueueDropCount(1));

	CanTxMessage::stopBus(1);
	EXPECT_FALSE(CanTxMessage::serviceOne(1));
	EXPECT_EQ(0u, secondaryTransmitCount);
}

TEST_F(DualCanWithDisconnectedSecondaryTest, PurpleTorqueRunsEvery10msDuringDiagnosticPolls) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->verboseCanBaseAddress = 0x300;
	engineConfiguration->canBroadcastUseChannel = CAN_BUS_FIRST;
	engineConfiguration->rusefiVerbose29b = true;
	engineConfiguration->enableVerboseCanTx = true;
	engineConfiguration->canReadEnabled = true;
	engineConfiguration->purple8hpEnabled = true;
	engine->allowCanTx = true;
	auto& gateway = engine->module<Purple8hpGateway>().unmock();
	ASSERT_TRUE(gateway.startSensors());

	struct Poll final : CanListener {
		Poll() : CanListener(0) {}
		void decodeFrame(const CANRxFrame&, efitick_t) override {}
		uint32_t requestDelayMs() const override { return 300; }
		CanListener* request(CanCycle cycle) override {
			++count;
			return CanListener::request(cycle);
		}
		int count = 0;
	} first, second;
	first.setNext(&second);
	second.setNext(&gateway);
	CanRequestScheduler scheduler;
	for (unsigned tick = 0; tick <= 120; tick++) {
		CanCycle cycle(tick);
		primaryFrameIds.clear();
		if (cycle.isInterval(CI::_50ms)) {
			sendCanVerbose();
		}
		scheduler.dispatch(&first, cycle, tick * 5);
		while (CanTxMessage::serviceOne(0)) {}
		EXPECT_EQ(tick % 10 == 0 ? 11u : 0u,
			std::count_if(primaryFrameIds.begin(), primaryFrameIds.end(), [](auto id) { return id != 0x30b && id != 0x30c; }));
		EXPECT_EQ(tick % 2 == 0 ? 1 : 0, std::count(primaryFrameIds.begin(), primaryFrameIds.end(), 0x30bu));
		EXPECT_EQ(tick % 2 == 0 ? 1 : 0, std::count(primaryFrameIds.begin(), primaryFrameIds.end(), 0x30cu));
		if (tick % 2 == 0) {
			EXPECT_EQ(CAN_IDE_EXT, lastPrimaryFrame.IDE);
		}
		EXPECT_EQ(tick < 120 ? 1 : 2, first.count);
		EXPECT_EQ(tick < 60 ? 0 : 1, second.count);
	}

	engineConfiguration->enableVerboseCanTx = false;
	gateway.request(CanCycle(0));
	EXPECT_FALSE(CanTxMessage::serviceOne(0));
	gateway.stopSensors();
	engineConfiguration->enableVerboseCanTx = true;
	gateway.request(CanCycle(0));
	EXPECT_FALSE(CanTxMessage::serviceOne(0));
	primaryFrameIds.clear();
	sendCanVerbose();
	while (CanTxMessage::serviceOne(0)) {}
	ASSERT_EQ(13u, primaryFrameIds.size());
	EXPECT_EQ(0x30bu, primaryFrameIds[11]);
	EXPECT_EQ(0x30cu, primaryFrameIds.back());
}

static CANTxFrame broadcastTorqueFrame(uint32_t id) {
	sendCanVerbose();
	CANTxFrame result{};
	while (CanTxMessage::serviceOne(0)) {
		if (CAN_ID(lastPrimaryFrame) == id) {
			result = lastPrimaryFrame;
		}
	}
	EXPECT_EQ(id, CAN_ID(result));
	EXPECT_EQ(8u, result.DLC);
	return result;
}

TEST_F(DualCanWithDisconnectedSecondaryTest, DisabledEstimatorKeepsBrakeTorqueOnly) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->verboseCanBaseAddress = 0x200;
	engineConfiguration->canBroadcastUseChannel = CAN_BUS_FIRST;
	engineConfiguration->rusefiVerbose29b = false;
	engine->allowCanTx = true;
	engine->engineState.brakePedalState = true;
	copyArray(config->requestedBrakeTorque, { 0, 50, 200, 400 });
	Sensor::setMockValue(SensorType::BrakePressure, 7500);
	Sensor::setMockValue(SensorType::Rpm, 3000);
	Sensor::setMockValue(SensorType::Map, 100);
	Sensor::setMockValue(SensorType::Clt, 80);
	setTable(secondTablesGetState()->torqueTable, 200);
	Sensor::setInvalidMockValue(SensorType::DriverThrottleIntent);
	engineConfiguration->enableTorqueEstimator = true;
	engine->engineState.periodicFastCallback();
	auto expectBrakeOnly = [] {
		EXPECT_THAT(broadcastTorqueFrame(0x20b).data8, testing::ElementsAre(1, 4, 0, 0, 0, 0, 0xe2, 4));
		EXPECT_THAT(broadcastTorqueFrame(0x20c).data8, testing::Each(0));
	};
#if EFI_TORQUE_ESTIMATOR
	ASSERT_EQ(7, broadcastTorqueFrame(0x20b).data8[1]);
	ASSERT_EQ(7, broadcastTorqueFrame(0x20c).data8[1]);
#else
	expectBrakeOnly();
#endif
	engineConfiguration->enableTorqueEstimator = false;
	expectBrakeOnly(); // CAN can run before the next fast callback.
	engine->engineState.periodicFastCallback();
	expectBrakeOnly();
}

#if EFI_TORQUE_ESTIMATOR
TEST_F(DualCanWithDisconnectedSecondaryTest, BroadcastAvailableTorqueAndDemand) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->verboseCanBaseAddress = 0x200;
	engineConfiguration->canBroadcastUseChannel = CAN_BUS_FIRST;
	engineConfiguration->rusefiVerbose29b = false;
	engine->allowCanTx = true;
	config->minimumTorqueValues[2] = -36.5f;
	setTable(secondTablesGetState()->torqueTable, 200);
	Sensor::setMockValue(SensorType::DriverThrottleIntent, 50.5f);
	Sensor::setMockValue(SensorType::Rpm, 2500);
	Sensor::setMockValue(SensorType::Clt, 0);
	engine->engineState.periodicFastCallback();
	EXPECT_FLOAT_EQ(50.5f, engine->module<TorqueEstimator>()->driverDemandPercent);
	Sensor::setMockValue(SensorType::DriverThrottleIntent, 0);
	// Shared with Purple Base12AvailabilityAndDemand. Use the cached demand.
	EXPECT_THAT(broadcastTorqueFrame(0x20c).data8, testing::ElementsAre(101, 15, 0x44, 2, 0x93, 0xfe, 0x8c, 5));
	Sensor::setInvalidMockValue(SensorType::Clt);
	engine->engineState.periodicFastCallback();
	EXPECT_THAT(broadcastTorqueFrame(0x20c).data8, testing::ElementsAre(0, 10, 0, 0, 0x93, 0xfe, 0, 0));
	Sensor::setMockValue(SensorType::DriverThrottleIntent, 102);
	engine->engineState.periodicFastCallback();
	EXPECT_EQ(200, broadcastTorqueFrame(0x20c).data8[0]);
}

TEST_F(DualCanWithDisconnectedSecondaryTest, BroadcastMechanicalTorqueLoss) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->verboseCanBaseAddress = 0x200;
	engineConfiguration->canBroadcastUseChannel = CAN_BUS_FIRST;
	engineConfiguration->rusefiVerbose29b = false;
	engine->allowCanTx = true;
	Sensor::setInvalidMockValue(SensorType::DriverThrottleIntent);
	setTable(secondTablesGetState()->torqueTable, 0);
	const auto updateAndBroadcastLoss = [] {
		engine->engineState.periodicFastCallback();
		return broadcastTorqueFrame(0x20c);
	};
	Sensor::setInvalidMockValue(SensorType::Map);
	Sensor::setMockValue(SensorType::Rpm, 2500);
	Sensor::setMockValue(SensorType::Clt, 0);
	// 36 Nm warm loss plus 22 Nm cold friction, independent of BASE11 or MAP validity.
	EXPECT_THAT(updateAndBroadcastLoss().data8, testing::ElementsAre(0, 3, 0x44, 2, 0x98, 0xfe, 0, 0));
	Sensor::setMockValue(SensorType::Clt, 80);
	EXPECT_THAT(updateAndBroadcastLoss().data8, testing::ElementsAre(0, 3, 0x68, 1, 0x98, 0xfe, 0, 0));
	config->torqueLossValues[2] = 0;
	EXPECT_THAT(updateAndBroadcastLoss().data8, testing::ElementsAre(0, 3, 0, 0, 0x98, 0xfe, 0, 0));
	config->torqueLossValues[2] = 6500;
	config->coldFrictionLossAdder[7] = 100;
	EXPECT_THAT(updateAndBroadcastLoss().data8, testing::ElementsAre(0, 2, 0, 0, 0x98, 0xfe, 0, 0));
	Sensor::setInvalidMockValue(SensorType::Clt);
	EXPECT_THAT(updateAndBroadcastLoss().data8, testing::ElementsAre(0, 2, 0, 0, 0x98, 0xfe, 0, 0));
	Sensor::setMockValue(SensorType::Clt, 20);
	Sensor::setMockValue(SensorType::Rpm, 0);
	EXPECT_THAT(updateAndBroadcastLoss().data8, testing::Each(0));
	Sensor::setInvalidMockValue(SensorType::Rpm);
	EXPECT_THAT(updateAndBroadcastLoss().data8, testing::Each(0));
}

TEST_F(DualCanWithDisconnectedSecondaryTest, BroadcastIndicatedAndAdjustedTorque) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->verboseCanBaseAddress = 0x200;
	engineConfiguration->canBroadcastUseChannel = CAN_BUS_FIRST;
	engineConfiguration->rusefiVerbose29b = false;
	engineConfiguration->enableVerboseCanTx = true;
	engine->allowCanTx = true;

	Sensor::setInvalidMockValue(SensorType::DriverThrottleIntent);
	auto* page = secondTablesGetState();
	setLinearCurve(page->torqueLoadBins, 0, 250, 1);
	setLinearCurve(page->torqueRpmBins, 1000, 6000, 1);
	setTable(page->torqueTable, 0);
	page->torqueTable[2][2] = 200;
	Sensor::setMockValue(SensorType::Map, 100);
	Sensor::setMockValue(SensorType::Rpm, 3000);
	Sensor::setMockValue(SensorType::Iat, 30);
	Sensor::setMockValue(SensorType::Clt, 80);
	setTable(config->ignitionTable, 20);
	setTable(config->ignitionIatCorrTable, -24);
	engine->engineState.periodicFastCallback();
	engine->engineState.brakePedalState = true;

	// 24 degrees of retard gives 75% efficiency. 200 * 0.75 - 40 = 110 Nm.
	EXPECT_THAT(broadcastTorqueFrame(0x20b).data8, testing::ElementsAre(1, 3, 0xd0, 7, 0x4c, 4, 0, 0));

	// TX uses the last fast callback for both frames, even if sensor inputs change.
	Sensor::setInvalidMockValue(SensorType::Map);
	Sensor::setInvalidMockValue(SensorType::Clt);
	EXPECT_THAT(broadcastTorqueFrame(0x20b).data8, testing::ElementsAre(1, 3, 0xd0, 7, 0x4c, 4, 0, 0));
	EXPECT_THAT(broadcastTorqueFrame(0x20c).data8, testing::ElementsAre(0, 7, 0x90, 1, 0x70, 0xfe, 0x40, 6));
	Sensor::setMockValue(SensorType::Map, 100);
	engine->engineState.periodicFastCallback();
	EXPECT_THAT(broadcastTorqueFrame(0x20b).data8, testing::ElementsAre(1, 1, 0xd0, 7, 0, 0, 0, 0));
	EXPECT_THAT(broadcastTorqueFrame(0x20c).data8, testing::ElementsAre(0, 2, 0, 0, 0x70, 0xfe, 0, 0));
	Sensor::setMockValue(SensorType::Clt, 80);

	// The brake request occupies the last two bytes even with both engine torques present.
	copyArray(config->brakePressureBins, { 0, 1000, 3000, 6000 });
	copyArray(config->requestedBrakeTorque, { 0, 100, 400, 900 });
	Sensor::setMockValue(SensorType::BrakePressure, 2000);
	engine->engineState.periodicFastCallback();
	EXPECT_THAT(broadcastTorqueFrame(0x20b).data8, testing::ElementsAre(1, 7, 0xd0, 7, 0x4c, 4, 0xc4, 9));
	Sensor::setInvalidMockValue(SensorType::BrakePressure);

	// 150 Nm produced minus 207 Nm loss matches the Purple -57 Nm receiver fixture.
	config->torqueLossValues[2] = config->torqueLossValues[3] = 207;
	engine->engineState.periodicFastCallback();
	EXPECT_THAT(broadcastTorqueFrame(0x20b).data8, testing::ElementsAre(1, 3, 0xd0, 7, 0xc6, 0xfd, 0, 0));

	// An extreme loss must not wrap into positive torque. Zero is also valid.
	config->torqueLossValues[2] = config->torqueLossValues[3] = 4000;
	engine->engineState.periodicFastCallback();
	EXPECT_THAT(broadcastTorqueFrame(0x20b).data8, testing::ElementsAre(1, 3, 0xd0, 7, 0, 0x80, 0, 0));
	config->torqueLossValues[2] = config->torqueLossValues[3] = 150;
	engine->engineState.periodicFastCallback();
	EXPECT_THAT(broadcastTorqueFrame(0x20b).data8, testing::ElementsAre(1, 3, 0xd0, 7, 0, 0, 0, 0));

	// Without a running timing reference only indicated torque is available.
	engineConfiguration->timingMode = TM_FIXED;
	engine->engineState.periodicFastCallback();
	EXPECT_THAT(broadcastTorqueFrame(0x20b).data8, testing::ElementsAre(1, 1, 0xd0, 7, 0, 0, 0, 0));

	Sensor::setInvalidMockValue(SensorType::Map);
	engine->engineState.periodicFastCallback();
	EXPECT_THAT(broadcastTorqueFrame(0x20b).data8, testing::ElementsAre(1, 0, 0, 0, 0, 0, 0, 0));
}

#endif

TEST_F(DualCanWithDisconnectedSecondaryTest, BrakeTorqueWithoutEngineTorqueOrSwitch) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->verboseCanBaseAddress = 0x200;
	engineConfiguration->canBroadcastUseChannel = CAN_BUS_FIRST;
	engineConfiguration->rusefiVerbose29b = false;
	engine->allowCanTx = true;
	engine->engineState.brakePedalState = false;
	Sensor::setInvalidMockValue(SensorType::Map);
	auto checkBrakeRequest = [](float kPa, int flags, int low, int high) {
		Sensor::setMockValue(SensorType::BrakePressure, kPa);
		engine->engineState.updateBrakePressure();
		EXPECT_THAT(broadcastTorqueFrame(0x20b).data8, testing::ElementsAre(0, flags, 0, 0, 0, 0, low, high));
	};

	// Pressure is valid, but the default calibration requests no braking torque.
	checkBrakeRequest(10000, 4, 0, 0);
	copyArray(config->requestedBrakeTorque, { 0, 50, 200, 400 });
	checkBrakeRequest(7500, 4, 0xe2, 4); // 125 Nm
	checkBrakeRequest(30000, 4, 0xa0, 15); // clamp to 400 Nm
	checkBrakeRequest(NAN, 0, 0, 0);

	config->brakePressureBins[2] = config->brakePressureBins[1];
	checkBrakeRequest(7500, 0, 0, 0);
	config->brakePressureBins[2] = config->brakePressureBins[1] - 1;
	checkBrakeRequest(7500, 0, 0, 0);
}

#if EFI_TORQUE_ESTIMATOR
TEST(TorqueEstimator, InverseUsesCalibratedSparkEfficiencyCurve) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	EXPECT_FLOAT_EQ(1, TorqueEstimator::getSparkEfficiencyForRetard(-5));
	EXPECT_FLOAT_EQ(0.6f, TorqueEstimator::getSparkEfficiencyForRetard(50));
	EXPECT_FLOAT_EQ(0.9f, TorqueEstimator::getSparkEfficiencyForRetard(14));
	config->targetSparkEfficiencyBins[3] = 88.5f;
	config->targetSparkEfficiencyRetard[3] = 15;
	EXPECT_FLOAT_EQ(0.885f, TorqueEstimator::getSparkEfficiencyForRetard(15));
	EXPECT_FLOAT_EQ(0.8425f, TorqueEstimator::getSparkEfficiencyForRetard(18));
	config->targetSparkEfficiencyRetard[3] = 21;
	EXPECT_TRUE(std::isnan(TorqueEstimator::getSparkEfficiencyForRetard(18)));
}

#endif

TEST_F(DualCanWithDisconnectedSecondaryTest, PeriodicBurstWithLuaAndIsoTpKeepsAnnouncement) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->verboseCanBaseAddress = 0x200;
	engineConfiguration->canBroadcastUseChannel = static_cast<can_broadcast_channel_e>(0);
	engineConfiguration->rusefiVerbose29b = false;
	engine->allowCanTx = true;

	// A disconnected secondary bus must not stop the primary burst being sent.
	{
		CanTxMessage secondary(CanCategory::SERIAL, 0x123, 8, 1);
	}
	EXPECT_FALSE(CanTxMessage::serviceOne(1));

	void sendCanVerbose();
	sendCanVerbose();
	const uint32_t qcIds[] = {
		0x770000, 0x770001, 0x770006, 0x770013,
		0x770003, 0x770005, 0x770004, 0x770008
	};
	for (auto id : qcIds) {
		CanTxMessage qc(CanCategory::BENCH_TEST, id, 8, 0, true);
	}
	{
		CanTxMessage announcement(CanCategory::SERIAL, 0x770017, 8, 0, true);
		announcement.setIntValueLsb(0x720, 0);
		announcement.setIntValueLsb(0x710, 4);
	}
	{
		CanTxMessage wideband(CanCategory::WBO_SERVICE, 0xef50000, 8, 0, true);
	}
	EXPECT_EQ(1, testLuaReturnsInteger(R"(
		function testFunc()
			txCan(1, 0x6ab, 0, {0xa5, 0x55})
			return 1
		end
	)"));
	EXPECT_EQ(0u, primaryTransmitCount);

	// ISO-TP queues its reply after the burst. Only now let the worker run.
	drainWaitHook = true;
	IsoTpRxTx isoTp(0, 0x7e0, 0x720);
	const uint8_t reply[] = {0x62, 0xf1, 0x90};
	EXPECT_EQ(3, isoTp.writeTimeout(reply, sizeof(reply), TIME_MS2I(10)));

	// Keep every frame, including the late announcement and concurrent senders.
	EXPECT_EQ(0, CanTxMessage::getQueueDropCount(0));
	EXPECT_THAT(primaryFrameIds, testing::ElementsAre(
		0x200, 0x201, 0x202, 0x203, 0x204, 0x205,
		0x206, 0x207, 0x208, 0x209, 0x20a, 0x20b, 0x20c,
		0x770000, 0x770001, 0x770006, 0x770013,
		0x770003, 0x770005, 0x770004, 0x770008,
		0x770017, 0xef50000, 0x6ab, 0x720));
	EXPECT_EQ(0u, primaryTransmitTimeMs);
	EXPECT_EQ(1u, secondaryTransmitCount);
}

TEST_F(DualCanWithDisconnectedSecondaryTest, SubmitAndWaitUsesQueuedWorkerAndCanCompleteRepeatedly) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	drainWaitHook = true;

	for (int i = 0; i < 4; i++) {
		CanTxMessage message(CanCategory::SERIAL, 0x500 + i, 8, 0);
		EXPECT_EQ(MSG_OK, message.submitAndWait(TIME_MS2I(10)));
	}
	EXPECT_EQ(4u, primaryTransmitCount);
}

// let the higher-priority worker finish the send as soon as it is
// woken, before submitAndWait starts waiting for the result.
TEST_F(DualCanWithDisconnectedSecondaryTest, SubmitAndWaitRunsWorkerFromSchedulerHandoff) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	CanTxMessage::setWaitHookForUnitTest(nullptr);
	CanTxMessage::setRescheduleHookForUnitTest(serviceWorkerFromReschedule);
	CanTxMessage message(CanCategory::SERIAL, 0x510, 8, 0);
	EXPECT_EQ(MSG_OK, message.submitAndWait(TIME_MS2I(10)));
	EXPECT_EQ(1u, primaryTransmitCount);
}

TEST_F(DualCanWithDisconnectedSecondaryTest, DoneSlotIsNotReusedBeforeItsOwnerConsumesIt) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	drainWaitHook = true;
	// Finish the first send, then start a second send before the first caller
	// reads its result. The second send times out, but must not overwrite the
	// first send's successful result.
	reenterWaitHook = true;
	CanTxMessage message(CanCategory::SERIAL, 0x501, 8, 0);
	EXPECT_EQ(MSG_OK, message.submitAndWait(TIME_MS2I(10)));
	EXPECT_EQ(MSG_TIMEOUT, reenterResult);
}

TEST_F(DualCanWithDisconnectedSecondaryTest, TimedOutQueuedFrameIsCancelledBeforeTransmit) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	CanTxMessage::setWaitHookForUnitTest(nullptr);
	CanTxMessage message(CanCategory::SERIAL, 0x502, 8, 0);
	EXPECT_EQ(MSG_TIMEOUT, message.submitAndWait(TIME_MS2I(10)));
	EXPECT_TRUE(CanTxMessage::serviceOne(0));
	EXPECT_EQ(0u, primaryTransmitCount);

	// The worker discarded the timed-out frame and freed its slot for a new send.
	drainWaitHook = true;
	CanTxMessage::setWaitHookForUnitTest(serviceWaitHook);
	CanTxMessage retry(CanCategory::SERIAL, 0x503, 8, 0);
	EXPECT_EQ(MSG_OK, retry.submitAndWait(TIME_MS2I(10)));
}

TEST_F(DualCanWithDisconnectedSecondaryTest, TimedOutInFlightFrameIsDiscardedBeforeLaterMailboxRecovery) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	cancelAfterFailedWaitHook = true;
	CanTxMessage message(CanCategory::SERIAL, 0x502, 8, 1);
	EXPECT_EQ(MSG_TIMEOUT, message.submitAndWait(TIME_MS2I(10)));
	EXPECT_EQ(1u, secondaryTransmitCount);

	secondaryMailboxAvailable = true;
	EXPECT_TRUE(CanTxMessage::serviceOne(1));
	EXPECT_EQ(1u, secondaryTransmitCount);
}

TEST_F(DualCanWithDisconnectedSecondaryTest, ResetDiscardsInFlightMailboxWaitWithoutADeadlineFailure) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	{
		CanTxMessage message(CanCategory::SERIAL, 0x503, 8, 1);
		ASSERT_TRUE(message.submit());
	}
	EXPECT_FALSE(CanTxMessage::serviceOne(1));
	CanTxMessage::stopBus(1);
	advanceTimeUs(MS2US(100));
	secondaryMailboxAvailable = true;
	EXPECT_FALSE(CanTxMessage::serviceOne(1));
	EXPECT_EQ(1u, secondaryTransmitCount);
}

TEST_F(DualCanWithDisconnectedSecondaryTest, RemovedDeviceRejectsPeriodicTrafficAndResumesAfterRestore) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	// M74.9 diagnostics temporarily remove CAN1 while checking physical TX
	// completion. The periodic worker can submit an RPM frame during that gap.
	CanTxMessage::removeDevice(0);
	{
		CanTxMessage periodic(CanCategory::NBC, 0x186, 7, 0);
		EXPECT_FALSE(periodic.submit());
	}
	EXPECT_FALSE(CanTxMessage::serviceOne(0));
	EXPECT_EQ(0u, primaryTransmitCount);
	CanTxMessage synchronous(CanCategory::SERIAL, 0x710, 8, 0);
	EXPECT_EQ(MSG_RESET, synchronous.submitAndWait(TIME_MS2I(10)));
	EXPECT_FALSE(hasFirmwareError());

	// Suspending CAN1 must not stop traffic on the other bus.
	secondaryMailboxAvailable = true;
	{
		CanTxMessage otherBus(CanCategory::NBC, 0x189, 8, 1);
		EXPECT_TRUE(otherBus.submit());
	}
	EXPECT_TRUE(CanTxMessage::serviceOne(1));
	EXPECT_EQ(1u, secondaryTransmitCount);

	CanTxMessage::setDevice(0, &primaryCan);
	{
		CanTxMessage resumed(CanCategory::NBC, 0x186, 7, 0);
		EXPECT_TRUE(resumed.submit());
	}
	EXPECT_TRUE(CanTxMessage::serviceOne(0));
	EXPECT_EQ(1u, primaryTransmitCount);
}

TEST_F(DualCanWithDisconnectedSecondaryTest, UnconfiguredDeviceStillRaisesCriticalError) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	// Explicitly install no device, without an intentional removeDevice pause.
	CanTxMessage::setDevice(0, nullptr);
	CanTxMessage periodic(CanCategory::NBC, 0x186, 7, 0);
	EXPECT_THROW(periodic.submit(), std::logic_error);
}

TEST_F(DualCanWithDisconnectedSecondaryTest, ResetReleasesSynchronousWaiterAndFullQueueCanProgress) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	resetWaitHook = true;
	CanTxMessage resetMessage(CanCategory::SERIAL, 0x504, 8, 0);
	EXPECT_EQ(MSG_RESET, resetMessage.submitAndWait(TIME_MS2I(10)));

	CanTxMessage::setDevice(0, &primaryCan);
	for (int i = 0; i < CAN_TX_QUEUE_CAPACITY; i++) {
		CanTxMessage message(CanCategory::SERIAL, i, 8, 0);
		ASSERT_TRUE(message.submit());
	}
	resetWaitHook = false;
	drainWaitHook = true;
	CanTxMessage waiting(CanCategory::SERIAL, 0x505, 8, 0);
	EXPECT_EQ(MSG_OK, waiting.submitAndWait(TIME_MS2I(10)));
}

TEST_F(DualCanWithDisconnectedSecondaryTest, ImmediateBadBusAndDisabledTxDoNotQueueOrDoubleSubmit) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	CanTxMessage immediate(CanCategory::SERIAL, 0x506, 8, 0);
	EXPECT_EQ(MSG_TIMEOUT, immediate.submitAndWait(TIME_IMMEDIATE));
	EXPECT_TRUE(CanTxMessage::serviceOne(0));
	EXPECT_EQ(0u, primaryTransmitCount);

	CanTxMessage badBus(CanCategory::SERIAL, 0x507, 8, 0);
	badBus.busIndex = EFI_CAN_BUS_COUNT;
	EXPECT_EQ(MSG_RESET, badBus.submitAndWait(TIME_MS2I(1)));

	engine->allowCanTx = false;
	CanTxMessage disabled(CanCategory::SERIAL, 0x508, 8, 0);
	EXPECT_EQ(MSG_RESET, disabled.submitAndWait(TIME_MS2I(1)));
	EXPECT_EQ(0u, primaryTransmitCount);
}

// disabling CAN transmission must also stop frames already queued,
// including periodic messages and messages whose callers are waiting for a result.
TEST_F(DualCanWithDisconnectedSecondaryTest, DisableTxAfterAdmissionResetsQueuedTraffic) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	{
		CanTxMessage periodic(CanCategory::VERBOSE, 0x200, 8, 0);
		ASSERT_TRUE(periodic.submit());
	}
	drainWaitHook = true;
	disableWaitHook = true;
	CanTxMessage synchronous(CanCategory::SERIAL, 0x710, 8, 0);
	EXPECT_EQ(MSG_RESET, synchronous.submitAndWait(TIME_MS2I(10)));
	EXPECT_EQ(0u, primaryTransmitCount);
	EXPECT_FALSE(CanTxMessage::serviceOne(0));
}

TEST_F(DualCanWithDisconnectedSecondaryTest, LuaTransmitsWithPeriodicWriterDisabled) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->canReadEnabled = true;
	engineConfiguration->canWriteEnabled = false;
	engine->allowCanTx = true;
	// Host tests do not run real threads, so simulate the TX worker here.
	// CanStartupTest separately checks that startup actually requests this worker.
	CanTxMessage::setRescheduleHookForUnitTest(serviceWorkerFromReschedule);

	EXPECT_EQ(1, testLuaReturnsInteger(R"(
		function testFunc()
			txCan(1, 0x123, 0, {0x12, 0x34, 0x56})
			return 1
		end
	)"));

	// Check the HAL call
	ASSERT_EQ(1u, primaryTransmitCount);
	EXPECT_EQ(0u, secondaryTransmitCount);
	EXPECT_EQ(0x123u, CAN_ID(lastPrimaryFrame));
	EXPECT_EQ(CAN_IDE_STD, lastPrimaryFrame.IDE);
	EXPECT_EQ(3u, lastPrimaryFrame.DLC);
	EXPECT_EQ(0x12u, lastPrimaryFrame.data8[0]);
	EXPECT_EQ(0x34u, lastPrimaryFrame.data8[1]);
	EXPECT_EQ(0x56u, lastPrimaryFrame.data8[2]);
}

TEST_F(DualCanWithDisconnectedSecondaryTest, IsoTpTransmitsWithPeriodicWriterDisabled) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->canReadEnabled = true;
	engineConfiguration->canWriteEnabled = false;
	engine->allowCanTx = true;
	// Simulate the TX worker when the scheduler runs. Remove the fixture's
	// wait hook so a missing send completion times out instead of hanging.
	CanTxMessage::setWaitHookForUnitTest(nullptr);
	CanTxMessage::setRescheduleHookForUnitTest(serviceWorkerFromReschedule);

	IsoTpRxTx isoTp(0, 0x7e0, 0x7e8);
	const uint8_t reply[] = {0x62, 0xf1, 0x90};
	EXPECT_EQ(3, isoTp.writeTimeout(reply, sizeof(reply), TIME_MS2I(10)));

	ASSERT_EQ(1u, primaryTransmitCount);
	EXPECT_EQ(0u, secondaryTransmitCount);
	EXPECT_EQ(0x7e8u, CAN_ID(lastPrimaryFrame));
	EXPECT_EQ(CAN_IDE_STD, lastPrimaryFrame.IDE);
	EXPECT_EQ(8u, lastPrimaryFrame.DLC);
	EXPECT_EQ(3u, lastPrimaryFrame.data8[0]); // Single-frame payload length.
	EXPECT_EQ(0x62u, lastPrimaryFrame.data8[1]);
	EXPECT_EQ(0xf1u, lastPrimaryFrame.data8[2]);
	EXPECT_EQ(0x90u, lastPrimaryFrame.data8[3]);
}
