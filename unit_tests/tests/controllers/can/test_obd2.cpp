#include "pch.h"

#include "can_msg_tx.h"
#include "can.h"
#include "can_listener.h"
#include "obd2.h"

static CANRxFrame dtcRequest(uint8_t mode) {
    CANRxFrame request{};
    request.SID = OBD_TEST_REQUEST;
    request.DLC = 8;
    request.data8[0] = 1;
    request.data8[1] = mode;
    return request;
}

TEST(CanObd2, StoredHistoryRespondsOnCan)
{
    EngineTestHelper eth(engine_type_e::TEST_ENGINE);
    auto& history = engine->engineState.warnings.pastCodes;
    history.add(ObdCode::OBD_Crankshaft_Position_Sensor_A_Circuit_Malfunction, 0);
    history.add(static_cast<ObdCode>(6707), 0);
    const auto request = dtcRequest(OBD_STORED_DIAGNOSTIC_TROUBLE_CODES);

    obdOnCanPacketRx(request, 0);
    ASSERT_EQ(txCanBuffer.getCount(), 1u);
    auto frame = txCanBuffer.get();
    EXPECT_EQ(CAN_SID(frame), OBD_TEST_RESPONSE);
    const uint8_t expected[] = {4, 0x43, 1, 0x03, 0x35, 0, 0, 0};
    EXPECT_EQ(memcmp(frame.data8, expected, sizeof(expected)), 0);

    history.markSaved(history.snapshot());
    auto clear = dtcRequest(OBD_CLEAR_DIAGNOSTIC_TROUBLE_CODES);
    clear.SID = OBD_PHYSICAL_REQUEST;
    obdOnCanPacketRx(clear, 0);
    ASSERT_EQ(txCanBuffer.getCount(), 1u);
    frame = txCanBuffer.get();
    const uint8_t clearResponse[] = {1, 0x44, 0, 0, 0, 0, 0, 0};
    EXPECT_EQ(CAN_SID(frame), OBD_TEST_RESPONSE);
    EXPECT_EQ(memcmp(frame.data8, clearResponse, sizeof(clearResponse)), 0);
    EXPECT_TRUE(history.snapshot().pending);

    obdOnCanPacketRx(request, 0);
    ASSERT_EQ(txCanBuffer.getCount(), 1u);
    frame = txCanBuffer.get();
    EXPECT_EQ(frame.data8[0], 2);
    EXPECT_EQ(frame.data8[1], 0x43);
    EXPECT_EQ(frame.data8[2], 0);
}

TEST(CanObd2, PendingCodesUseActiveWarnings)
{
    EngineTestHelper eth(engine_type_e::TEST_ENGINE);
    auto& warnings = engine->engineState.warnings;
    warnings.addWarningCode(ObdCode::OBD_Random_Misfire);
    obdOnCanPacketRx(dtcRequest(OBD_CLEAR_DIAGNOSTIC_TROUBLE_CODES), 0);
    ASSERT_EQ(txCanBuffer.getCount(), 1u);
    EXPECT_EQ(txCanBuffer.get().data8[1], 0x44);
    auto request = dtcRequest(OBD_PENDING_DIAGNOSTIC_TROUBLE_CODES);
    request.SID = OBD_PHYSICAL_REQUEST;

    request.DLC = 1;
    obdOnCanPacketRx(request, 0);
    EXPECT_EQ(txCanBuffer.getCount(), 0u);
    request.DLC = 8;
    request.IDE = 1;
    obdOnCanPacketRx(request, 0);
    EXPECT_EQ(txCanBuffer.getCount(), 0u);
    request.IDE = 0;
    obdOnCanPacketRx(request, 0);
    ASSERT_EQ(txCanBuffer.getCount(), 1u);
    const auto frame = txCanBuffer.get();
    const uint8_t expected[] = {4, 0x47, 1, 0x03, 0x00, 0, 0, 0};
    EXPECT_EQ(memcmp(frame.data8, expected, sizeof(expected)), 0);
}

TEST(CanObd2, ClearHistoryRequiresStoppedEngine)
{
    EngineTestHelper eth(engine_type_e::TEST_ENGINE);
    auto& history = engine->engineState.warnings.pastCodes;
    history.add(ObdCode::OBD_Random_Misfire, 0);
    history.markSaved(history.snapshot());
    engine->rpmCalculator.setRpmValue(1500);

    obdOnCanPacketRx(dtcRequest(OBD_CLEAR_DIAGNOSTIC_TROUBLE_CODES), 0);

    ASSERT_EQ(txCanBuffer.getCount(), 1u);
    const auto frame = txCanBuffer.get();
    const uint8_t expected[] = {3, 0x7f, 0x04, 0x22, 0, 0, 0, 0};
    EXPECT_EQ(CAN_SID(frame), OBD_TEST_RESPONSE);
    EXPECT_EQ(memcmp(frame.data8, expected, sizeof(expected)), 0);
    EXPECT_TRUE(history.contains(ObdCode::OBD_Random_Misfire));
    EXPECT_FALSE(history.snapshot().pending);
}

TEST(CanObd2, StoredHistoryWaitsForFlowControlOnTheRequestBus)
{
    EngineTestHelper eth(engine_type_e::TEST_ENGINE);
    const size_t bus = EFI_CAN_BUS_COUNT - 1;
    auto& history = engine->engineState.warnings.pastCodes;
    for (int code = 101; code <= 108; code++) {
        history.add(static_cast<ObdCode>(code), 0);
    }

    obdOnCanPacketRx(dtcRequest(OBD_STORED_DIAGNOSTIC_TROUBLE_CODES), bus);
    ASSERT_EQ(txCanBuffer.getCount(), 1u);
    const auto first = txCanBuffer.get();
    const uint8_t expectedFirst[] = {0x10, 18, 0x43, 8, 0x01, 0x01, 0x01, 0x02};
    EXPECT_EQ(memcmp(first.data8, expectedFirst, sizeof(expectedFirst)), 0);
    obdServiceDtcResponse(bus, getTimeNowNt());
    EXPECT_EQ(txCanBuffer.getCount(), 0u);

    CANRxFrame flowControl{};
    flowControl.SID = OBD_PHYSICAL_REQUEST;
    flowControl.DLC = 8;
    flowControl.data8[0] = 0x30;
    flowControl.data8[1] = 1;
    flowControl.data8[2] = 10;
    if (bus != 0) {
        obdOnCanPacketRx(flowControl, 0);
        obdServiceDtcResponse(bus, getTimeNowNt());
        EXPECT_EQ(txCanBuffer.getCount(), 0u);
    }

    obdOnCanPacketRx(flowControl, bus);
    obdServiceDtcResponse(bus, getTimeNowNt());
    ASSERT_EQ(txCanBuffer.getCount(), 1u);
    const auto second = txCanBuffer.get();
    const uint8_t expectedSecond[] = {0x21, 0x01, 0x03, 0x01, 0x04, 0x01, 0x05, 0x01};
    EXPECT_EQ(memcmp(second.data8, expectedSecond, sizeof(expectedSecond)), 0);

    const auto sentAt = getTimeNowNt();
    obdOnDtcFrameTransmitted(bus, second, true);
    obdServiceDtcResponse(bus, sentAt + MS2NT(10));
    EXPECT_EQ(txCanBuffer.getCount(), 0u);
    obdOnCanPacketRx(flowControl, bus);
    obdServiceDtcResponse(bus, sentAt + MS2NT(9));
    EXPECT_EQ(txCanBuffer.getCount(), 0u);
    obdServiceDtcResponse(bus, sentAt + MS2NT(11));
    ASSERT_EQ(txCanBuffer.getCount(), 1u);
    const auto third = txCanBuffer.get();
    const uint8_t expectedThird[] = {0x22, 0x06, 0x01, 0x07, 0x01, 0x08, 0, 0};
    EXPECT_EQ(memcmp(third.data8, expectedThird, sizeof(expectedThird)), 0);
    obdOnDtcFrameTransmitted(bus, third, true);
}

TEST(CanObd2, obdSendPacket)
{
    EngineTestHelper eth(engine_type_e::TEST_ENGINE);

    obdSendPacket(0, PID_RPM, 1, 0xff, 0);
    EXPECT_TRUE(txCanBuffer.getCount());

    CANTxFrame frame = txCanBuffer.get();

    EXPECT_EQ(frame.data8[0], 3);		// correct data size
    EXPECT_EQ(frame.data8[1], 0X40);	// correct header
    EXPECT_EQ(frame.data8[2], PID_RPM); // correct PID

    // clear shared buffer
    txCanBuffer.clear();
    EXPECT_FALSE(txCanBuffer.getCount());
}

TEST(CanObd2, handleGetDataRequest_SUPPORTED_PIDS_01_20)
{
    EngineTestHelper eth(engine_type_e::TEST_ENGINE);

    CANRxFrame frame;
    frame.data8[2] = PID_SUPPORTED_PIDS_REQUEST_01_20;

    handleGetDataRequest(frame, 0);
    CANTxFrame rxFrame = txCanBuffer.get();

    EXPECT_EQ(rxFrame.data8[0], 6);		// correct data size
    EXPECT_EQ(rxFrame.data8[1], 0X41);	// correct header
    EXPECT_EQ(rxFrame.data8[2], PID_SUPPORTED_PIDS_REQUEST_01_20); // correct PID

    // clear shared buffer
    txCanBuffer.clear();
    EXPECT_FALSE(txCanBuffer.getCount());
}

TEST(CanObd2, handleGetDataRequest_SUPPORTED_PIDS_21_40)
{
    EngineTestHelper eth(engine_type_e::TEST_ENGINE);

    CANRxFrame frame;
    frame.data8[2] = PID_SUPPORTED_PIDS_REQUEST_21_40;

    handleGetDataRequest(frame, 0);
    CANTxFrame rxFrame = txCanBuffer.get();

    EXPECT_EQ(rxFrame.data8[0], 6);		// correct data size
    EXPECT_EQ(rxFrame.data8[1], 0x41);	// correct header
    EXPECT_EQ(rxFrame.data8[2], PID_SUPPORTED_PIDS_REQUEST_21_40); // correct PID

    // clear shared buffer
    txCanBuffer.clear();
    EXPECT_FALSE(txCanBuffer.getCount());
}

TEST(CanObd2, handleGetDataRequest_SUPPORTED_PIDS_41_60)
{
    EngineTestHelper eth(engine_type_e::TEST_ENGINE);

    CANRxFrame frame;
    frame.data8[2] = PID_SUPPORTED_PIDS_REQUEST_41_60;

    handleGetDataRequest(frame, 0);
    CANTxFrame rxFrame = txCanBuffer.get();

    EXPECT_EQ(rxFrame.data8[0], 6);		// correct data size
    EXPECT_EQ(rxFrame.data8[1], 0x41);	// correct header
    EXPECT_EQ(rxFrame.data8[2], PID_SUPPORTED_PIDS_REQUEST_41_60); // correct PID

    // clear shared buffer
    txCanBuffer.clear();
    EXPECT_FALSE(txCanBuffer.getCount());
}


TEST(CanObd2, handleGetDataRequest_SUPPORTED_PID_ENGINE_LOAD)
{
    EngineTestHelper eth(engine_type_e::TEST_ENGINE);

    CANRxFrame frame;
    frame.data8[2] = PID_ENGINE_LOAD;

    handleGetDataRequest(frame, 0);
    CANTxFrame rxFrame = txCanBuffer.get();

    EXPECT_EQ(rxFrame.data8[0], 3);		// correct data size
    EXPECT_EQ(rxFrame.data8[1], 0x41);	// correct header
    EXPECT_EQ(rxFrame.data8[2], PID_ENGINE_LOAD); // correct PID
    EXPECT_EQ(rxFrame.data8[3], getFuelingLoad() * ODB_TPS_BYTE_PERCENT); // correct value

    // clear shared buffer
    txCanBuffer.clear();
    EXPECT_FALSE(txCanBuffer.getCount());
}


TEST(CanObd2, handleGetDataRequest_PID_COOLANT_TEMP)
{
    EngineTestHelper eth(engine_type_e::TEST_ENGINE);

    CANRxFrame frame;
    frame.data8[2] = PID_COOLANT_TEMP;

    handleGetDataRequest(frame, 0);
    CANTxFrame rxFrame = txCanBuffer.get();

    EXPECT_EQ(rxFrame.data8[0], 3);		// correct data size
    EXPECT_EQ(rxFrame.data8[1], 0x41);	// correct header
    EXPECT_EQ(rxFrame.data8[2], PID_COOLANT_TEMP); // correct PID
    EXPECT_EQ(rxFrame.data8[3], Sensor::getOrZero(SensorType::Clt) + ODB_TEMP_EXTRA); // correct value

    // clear shared buffer
    txCanBuffer.clear();
    EXPECT_FALSE(txCanBuffer.getCount());
}

TEST(CanObd2, handleGetDataRequest_PID_STFT_BANK1_2)
{
    EngineTestHelper eth(engine_type_e::TEST_ENGINE);

    CANRxFrame frame;
    frame.data8[2] = PID_STFT_BANK1;

    handleGetDataRequest(frame, 0);
    CANTxFrame rxFrame = txCanBuffer.get();

    EXPECT_EQ(rxFrame.data8[0], 3);		// correct data size
    EXPECT_EQ(rxFrame.data8[1], 0x41);	// correct header
    EXPECT_EQ(rxFrame.data8[2], PID_STFT_BANK1); // correct PID
    EXPECT_EQ(rxFrame.data8[3], 128 * engine->engineState.stftCorrection[0]); // correct value

    frame.data8[2] = PID_STFT_BANK2;

    handleGetDataRequest(frame, 0);
    rxFrame = txCanBuffer.get();

    EXPECT_EQ(rxFrame.data8[0], 3);		// correct data size
    EXPECT_EQ(rxFrame.data8[1], 0x41);	// correct header
    EXPECT_EQ(rxFrame.data8[2], PID_STFT_BANK2); // correct PID
    EXPECT_EQ(rxFrame.data8[3], 128 * engine->engineState.stftCorrection[0]); // correct value

    // clear shared buffer
    txCanBuffer.clear();
    EXPECT_FALSE(txCanBuffer.getCount());
}

TEST(CanObd2, handleGetDataRequest_PID_INTAKE_MAP)
{
    EngineTestHelper eth(engine_type_e::TEST_ENGINE);

    CANRxFrame frame;
    frame.data8[2] = PID_INTAKE_MAP;

    handleGetDataRequest(frame, 0);
    CANTxFrame rxFrame = txCanBuffer.get();

    EXPECT_EQ(rxFrame.data8[0], 3);		// correct data size
    EXPECT_EQ(rxFrame.data8[1], 0x41);	// correct header
    EXPECT_EQ(rxFrame.data8[2], PID_INTAKE_MAP); // correct PID
    EXPECT_EQ(rxFrame.data8[3], Sensor::getOrZero(SensorType::Map)); // correct value

    // clear shared buffer
    txCanBuffer.clear();
    EXPECT_FALSE(txCanBuffer.getCount());
}

TEST(CanObd2, handleGetDataRequest_PID_RPM)
{
    EngineTestHelper eth(engine_type_e::TEST_ENGINE);

    CANRxFrame frame;
    frame.data8[2] = PID_RPM;

    handleGetDataRequest(frame, 0);
    CANTxFrame rxFrame = txCanBuffer.get();

    EXPECT_EQ(rxFrame.data8[0], 4);		// correct data size
    EXPECT_EQ(rxFrame.data8[1], 0x41);	// correct header
    EXPECT_EQ(rxFrame.data8[2], PID_RPM); // correct PID

    int rpm = static_cast<int>(Sensor::getOrZero(SensorType::Rpm) * ODB_RPM_MULT);

    EXPECT_EQ(rxFrame.data8[3], (rpm >> 0) & 0xff); // correct value
    EXPECT_EQ(rxFrame.data8[4], (rpm >> 8) & 0xff); // correct value

    // clear shared buffer
    txCanBuffer.clear();
    EXPECT_FALSE(txCanBuffer.getCount());
}

TEST(CanObd2, handleGetDataRequest_PID_SPEED)
{
    EngineTestHelper eth(engine_type_e::TEST_ENGINE);

    CANRxFrame frame;
    frame.data8[2] = PID_SPEED;

    handleGetDataRequest(frame, 0);
    CANTxFrame rxFrame = txCanBuffer.get();

    EXPECT_EQ(rxFrame.data8[0], 3);		// correct data size
    EXPECT_EQ(rxFrame.data8[1], 0x41);	// correct header
    EXPECT_EQ(rxFrame.data8[2], PID_SPEED); // correct PID
    EXPECT_EQ(rxFrame.data8[3], Sensor::getOrZero(SensorType::VehicleSpeed)); // correct value

    // clear shared buffer
    txCanBuffer.clear();
    EXPECT_FALSE(txCanBuffer.getCount());
}


TEST(CanObd2, handleGetDataRequest_PID_INTAKE_TEMP)
{
    EngineTestHelper eth(engine_type_e::TEST_ENGINE);

    CANRxFrame frame;
    frame.data8[2] = PID_INTAKE_TEMP;

    handleGetDataRequest(frame, 0);
    CANTxFrame rxFrame = txCanBuffer.get();

    EXPECT_EQ(rxFrame.data8[0], 3);		// correct data size
    EXPECT_EQ(rxFrame.data8[1], 0x41);	// correct header
    EXPECT_EQ(rxFrame.data8[2], PID_INTAKE_TEMP); // correct PID
    EXPECT_EQ(rxFrame.data8[3], Sensor::getOrZero(SensorType::Iat) + ODB_TEMP_EXTRA); // correct value

    // clear shared buffer
    txCanBuffer.clear();
    EXPECT_FALSE(txCanBuffer.getCount());
}

TEST(CanObd2, handleGetDataRequest_PID_INTAKE_MAF)
{
    EngineTestHelper eth(engine_type_e::TEST_ENGINE);

    CANRxFrame frame;
    frame.data8[2] = PID_INTAKE_MAF;

    handleGetDataRequest(frame, 0);
    CANTxFrame rxFrame = txCanBuffer.get();

    EXPECT_EQ(rxFrame.data8[0], 4);		// correct data size
    EXPECT_EQ(rxFrame.data8[1], 0x41);	// correct header
    EXPECT_EQ(rxFrame.data8[2], PID_INTAKE_MAF); // correct PID

    int maf = static_cast<int>(Sensor::getOrZero(SensorType::Maf) * 100.0f);

    EXPECT_EQ(rxFrame.data8[3], (maf >> 0) & 0xff); // correct value
    EXPECT_EQ(rxFrame.data8[4], (maf >> 8) & 0xff); // correct value

    // clear shared buffer
    txCanBuffer.clear();
    EXPECT_FALSE(txCanBuffer.getCount());
}

TEST(CanObd2, handleGetDataRequest_PID_THROTTLE)
{
    EngineTestHelper eth(engine_type_e::TEST_ENGINE);

    CANRxFrame frame;
    frame.data8[2] = PID_THROTTLE;

    handleGetDataRequest(frame, 0);
    CANTxFrame rxFrame = txCanBuffer.get();

    EXPECT_EQ(rxFrame.data8[0], 3);		// correct data size
    EXPECT_EQ(rxFrame.data8[1], 0x41);	// correct header
    EXPECT_EQ(rxFrame.data8[2], PID_THROTTLE); // correct PID
    EXPECT_EQ(rxFrame.data8[3], Sensor::getOrZero(SensorType::Tps1) * ODB_TPS_BYTE_PERCENT); // correct value

    // clear shared buffer
    txCanBuffer.clear();
    EXPECT_FALSE(txCanBuffer.getCount());
}


TEST(CanObd2, handleGetDataRequest_PID_FUEL_AIR_RATIO_1)
{
    EngineTestHelper eth(engine_type_e::TEST_ENGINE);

    CANRxFrame frame;
    frame.data8[2] = PID_FUEL_AIR_RATIO_1;

    handleGetDataRequest(frame, 0);
    CANTxFrame rxFrame = txCanBuffer.get();

    EXPECT_EQ(rxFrame.data8[0], 6);		// correct data size
    EXPECT_EQ(rxFrame.data8[1], 0x41);	// correct header
    EXPECT_EQ(rxFrame.data8[2], PID_FUEL_AIR_RATIO_1); // correct PID

    float lambda = clampF(0, Sensor::getOrZero(SensorType::Lambda1), 1.99f);
    uint16_t scaled = static_cast<uint16_t>((lambda * 32768));

    EXPECT_EQ(rxFrame.data8[3], ((scaled << 16) >> 0) & 0xff); // correct value
    EXPECT_EQ(rxFrame.data8[4], ((scaled << 16) >> 8) & 0xff); // correct value


    // clear shared buffer
    txCanBuffer.clear();
    EXPECT_FALSE(txCanBuffer.getCount());
}
