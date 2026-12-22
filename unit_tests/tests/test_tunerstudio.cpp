#include "pch.h"
#include <initializer_list>
#include "tunerstudio.h"
#include "tunerstudio_io.h"
#include "tunerstudio_impl.h"
#include "binary_mlg_logging.h"
#include "mlg_field.h"
#include "basic_configuration.h"
#include "board_overrides.h"
#include "flash_main.h"
#include "second_tables.h"
#include "tracked_save.h"

TEST(TrackedTuneSave, RequiresDiscoveryAndChecksBootSession) {
	TrackedTuneSave save;
	EXPECT_EQ(TuneSaveResult::SessionChanged, save.begin(10, 1, 0, 0, 123).record.result);
	EXPECT_EQ(10u, save.status(10, 0).bootId);
	EXPECT_EQ(10u, save.status(20, 0).bootId);
	EXPECT_EQ(TuneSaveResult::SessionChanged, save.begin(20, 1, 0, 0, 123).record.result);
}

TEST(TrackedTuneSave, AckOnlyQueuesAndDuplicateDoesNotStartAnotherSave) {
	TrackedTuneSave save;
	save.status(10, 0);
	auto accepted = save.begin(10, 1, 0, 0, 123).record;
	EXPECT_TRUE(accepted.created);
	EXPECT_EQ(TuneSaveState::Queued, accepted.state);
	EXPECT_TRUE(save.busy());
	auto duplicate = save.begin(10, 1, 0, 0, 123).record;
	EXPECT_FALSE(duplicate.created);
	EXPECT_EQ(accepted.generation, duplicate.generation);
	EXPECT_EQ(TuneSaveResult::RequestConflict, save.begin(10, 1, 0, 1, 123).record.result);
	EXPECT_EQ(TuneSaveResult::RequestConflict, save.begin(10, 1, 0, 0, 124).record.result);
	EXPECT_EQ(TuneSaveResult::Busy, save.begin(10, 2, 1, 0, 123).record.result);
}

TEST(TrackedTuneSave, CompletionComesFromWorkerAndResultsAreRetained) {
	TrackedTuneSave save;
	save.status(10, 0);
	const auto generation = save.begin(10, 1, 0, 0, 123).record.generation;
	save.update(generation, TuneSaveState::Queued, TuneSaveResult::Deferred, 124, true);
	EXPECT_TRUE(save.busy());
	save.update(generation, TuneSaveState::Writing, TuneSaveResult::None, 124, true);
	EXPECT_EQ(TuneSaveState::Writing, save.status(10, 1).record.state);
	save.update(generation, TuneSaveState::Saved, TuneSaveResult::None, 124, true);
	EXPECT_FALSE(save.busy());
	EXPECT_EQ(TuneSaveState::Saved, save.status(10, 1).record.state);
	EXPECT_EQ(124u, save.status(10, 1).record.savedCrc);
	EXPECT_TRUE(save.status(10, 1).record.refreshRequired);
	save.update(generation, TuneSaveState::Failed, TuneSaveResult::WriteFailed, 124);
	EXPECT_EQ(TuneSaveState::Saved, save.status(10, 1).record.state);
	EXPECT_FALSE(save.begin(10, 1, 0, 0, 123).record.created);
}

TEST(TrackedTuneSave, FailedAndCancelledSavesAreTerminal) {
	for (auto result : {TuneSaveResult::WriteFailed, TuneSaveResult::QueueFull,
		TuneSaveResult::ValidationRejected, TuneSaveResult::NoStorage, TuneSaveResult::TuneChanged}) {
		TrackedTuneSave save;
		save.status(10, 0);
		save.begin(10, 1, 0, 0, 123);
		const auto state = result == TuneSaveResult::TuneChanged ? TuneSaveState::Cancelled : TuneSaveState::Failed;
		save.update(1, state, result, 123);
		EXPECT_FALSE(save.busy());
		EXPECT_EQ(state, save.begin(10, 1, 0, 0, 123).record.state);
		EXPECT_EQ(result, save.status(10, 1).record.result);
	}
}

TEST(TrackedTuneSave, EvictedRequestCannotBeReplayed) {
	TrackedTuneSave save;
	save.status(10, 0);
	for (uint32_t i = 1; i <= 10; i++) {
		ASSERT_TRUE(save.begin(10, i, i - 1, 0, 123).record.created);
		save.update(i, TuneSaveState::Saved, TuneSaveResult::None, 123);
	}
	EXPECT_EQ(TuneSaveResult::UnknownRequest, save.status(10, 1).record.result);
	EXPECT_EQ(TuneSaveResult::StaleGeneration, save.begin(10, 1, 0, 0, 123).record.result);
	EXPECT_EQ(TuneSaveState::Saved, save.status(10, 10).record.state);
}

TEST(TrackedTuneSave, RebootDoesNotRecreateAnOldSessionFromAStatusQuery) {
	TrackedTuneSave rebooted;
	EXPECT_EQ(0u, rebooted.status(10, 1).bootId);
	EXPECT_EQ(20u, rebooted.status(20, 0).bootId);
	EXPECT_EQ(TuneSaveResult::SessionChanged, rebooted.status(10, 1).record.result);
}

TEST(TrackedTuneSave, WorkerDoesNotPublishSavedUntilBackendReturnsAndFailureIsNotRetried) {
	for (const bool succeeds : {false, true}) {
		TrackedTuneSave save;
		save.status(10, 0);
		save.begin(10, 1, 0, 0, 123);
		int writes = 0;
		auto write = [&]() {
			writes++;
			EXPECT_EQ(TuneSaveState::Writing, save.status(10, 1).record.state);
			EXPECT_TRUE(save.busy());
			return succeeds;
		};
		auto publish = [&](TuneSaveState state, TuneSaveResult result, bool refresh) {
			save.update(1, state, result, 123, refresh);
		};
		EXPECT_TRUE(runTrackedTuneSave(save.latest(), true, true, write, publish));
		EXPECT_EQ(succeeds ? TuneSaveState::Saved : TuneSaveState::Failed, save.latest().state);
		EXPECT_EQ(succeeds ? TuneSaveResult::None : TuneSaveResult::WriteFailed, save.latest().result);
		EXPECT_TRUE(runTrackedTuneSave(save.latest(), true, true, write, publish));
		EXPECT_EQ(1, writes);
	}
}

TEST(TrackedTuneSave, WorkerDefersWithoutWritingAndCancelsChangedTunes) {
	TrackedTuneSave save;
	save.status(10, 0);
	save.begin(10, 1, 0, 0, 123);
	int writes = 0;
	auto write = [&]() { writes++; return true; };
	auto publish = [&](TuneSaveState state, TuneSaveResult result, bool refresh) {
		save.update(1, state, result, 123, refresh);
	};
	EXPECT_FALSE(runTrackedTuneSave(save.latest(), true, false, write, publish));
	EXPECT_EQ(TuneSaveState::Queued, save.latest().state);
	EXPECT_EQ(TuneSaveResult::Deferred, save.latest().result);
	EXPECT_TRUE(runTrackedTuneSave(save.latest(), false, true, write, publish));
	EXPECT_EQ(TuneSaveState::Cancelled, save.latest().state);
	EXPECT_EQ(TuneSaveResult::TuneChanged, save.latest().result);
	EXPECT_EQ(0, writes);
}

TEST(TunerStudioState, EngineStateLogField) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engine->outputChannels.engine = 0x3f;
	int matches = 0;
	MLG::forEachField([&](const MLG::Entries::Field& field) {
		if (strcmp(field.getName(), "Engine") == 0) {
			matches++;
			EXPECT_EQ(1u, field.getSize());
			EXPECT_STREQ("", field.getUnits());
			EXPECT_DOUBLE_EQ(0x3f, field.readValueAsDouble());
		}
	});
	EXPECT_EQ(1, matches);
}

class TunerStudioEngineState : public ::testing::Test {
protected:
	EngineTestHelper eth{engine_type_e::TEST_ENGINE};

	void SetUp() override {
		engineConfiguration->cranking.rpm = 400;
		engine->rpmCalculator.setRpmValue(1000);
		engine->fuelComputer.running.postCrankingFuelCorrection = 1;
		engine->fuelComputer.running.coolantTemperatureCoefficient = 1;
		engine->engineState.tpsAccelEnrich = 0;
		engineConfiguration->accelEnrichmentMode = AE_MODE_MS_ADDER;
		engineConfiguration->coastingFuelCutEnabled = false;
		engine->module<TpsAccelEnrichment>()->isAboveAccelThreshold = false;
		engine->module<TpsAccelEnrichment>()->isBelowDecelThreshold = false;
	}

	uint8_t readState() {
		updateTunerStudioState();
		return engine->outputChannels.engine;
	}
};

TEST_F(TunerStudioEngineState, RunningCrankingAndStopped) {
	EXPECT_EQ(0x01, readState());
	engine->rpmCalculator.setRpmValue(0);
	EXPECT_EQ(0x00, readState());
	engine->rpmCalculator.setRpmValue(200);
	EXPECT_EQ(0x02, readState() & 0x03);
	engine->rpmCalculator.setRpmValue(1000);
	EXPECT_EQ(0x01, readState() & 0x03);
}

TEST_F(TunerStudioEngineState, AfterStartAndWarmup) {
	engine->fuelComputer.running.postCrankingFuelCorrection = 1.2f;
	EXPECT_EQ(0x05, readState());
	engine->fuelComputer.running.coolantTemperatureCoefficient = 1.3f;
	EXPECT_EQ(0x0d, readState());
	engine->fuelComputer.running.postCrankingFuelCorrection = 1;
	EXPECT_EQ(0x09, readState());
	engine->fuelComputer.running.coolantTemperatureCoefficient = 1;
	EXPECT_EQ(0x01, readState());
}

TEST_F(TunerStudioEngineState, TpsThresholdsAndAdderDecay) {
	auto& ae = engine->module<TpsAccelEnrichment>();
	for (auto mode : {AE_MODE_MS_ADDER, AE_MODE_PERCENT_ADDER}) {
		engineConfiguration->accelEnrichmentMode = mode;
		ae->isAboveAccelThreshold = true;
		EXPECT_EQ(0x11, readState());
		ae->isAboveAccelThreshold = false;
		engine->engineState.tpsAccelEnrich = 0.2f;
		EXPECT_EQ(0x11, readState());
		engine->engineState.tpsAccelEnrich = -0.2f;
		EXPECT_EQ(0x21, readState());
		engine->engineState.tpsAccelEnrich = 0;
		ae->isBelowDecelThreshold = true;
		EXPECT_EQ(0x21, readState());
		ae->isBelowDecelThreshold = false;
		// Internal diagnostics alone do not mean the adder was applied.
		ae->extraFuel = 10;
		EXPECT_EQ(0x01, readState());
	}
}

TEST_F(TunerStudioEngineState, PredictiveMapIgnoresStaleAdderState) {
	engineConfiguration->accelEnrichmentMode = AE_MODE_PREDICTIVE_MAP;
	auto& ae = engine->module<TpsAccelEnrichment>();
	ae->extraFuel = 10;
	ae->isAboveAccelThreshold = true;
	ae->isBelowDecelThreshold = true;
	engine->engineState.tpsAccelEnrich = 10;
	EXPECT_EQ(0x01, readState());
	ae->isAboveAccelThreshold = false;
	engine->outputChannels.isMapPredictionActive = true;
	EXPECT_EQ(0x11, readState());
	engine->outputChannels.isMapPredictionActive = false;
	EXPECT_EQ(0x01, readState());
}

TEST_F(TunerStudioEngineState, DfcoSetsDecelerationInEveryMode) {
	engineConfiguration->coastingFuelCutEnabled = true;
	engineConfiguration->coastingFuelCutRpmHigh = 1500;
	engineConfiguration->coastingFuelCutRpmLow = 1300;
	engineConfiguration->coastingFuelCutTps = 2;
	engineConfiguration->coastingFuelCutClt = 30;
	engineConfiguration->coastingFuelCutMap = 100;
	engineConfiguration->coastingFuelCutVssHigh = 0;
	engineConfiguration->coastingFuelCutVssLow = 0;
	engineConfiguration->dfcoDelay = 0;
	Sensor::setMockValue(SensorType::Rpm, 2000);
	Sensor::setMockValue(SensorType::Clt, 90);
	Sensor::setMockValue(SensorType::Map, 20);
	for (auto mode : {AE_MODE_MS_ADDER, AE_MODE_PERCENT_ADDER, AE_MODE_PREDICTIVE_MAP, AE_MODE_LUA}) {
		engineConfiguration->accelEnrichmentMode = mode;
		Sensor::setMockValue(SensorType::DriverThrottleIntent, 0);
		engine->module<DfcoController>()->update();
		ASSERT_TRUE(engine->module<DfcoController>()->cutFuel());
		EXPECT_EQ(0x21, readState());
		Sensor::setMockValue(SensorType::DriverThrottleIntent, 10);
		engine->module<DfcoController>()->update();
		ASSERT_FALSE(engine->module<DfcoController>()->cutFuel());
		EXPECT_EQ(0x01, readState());
	}
}

TEST_F(TunerStudioEngineState, LuaUsesAppliedMassInsteadOfTpsHistory) {
	engineConfiguration->accelEnrichmentMode = AE_MODE_LUA;
	auto& ae = engine->module<TpsAccelEnrichment>();
	ae->isAboveAccelThreshold = true;
	ae->isBelowDecelThreshold = true;
	engine->engineState.tpsAccelEnrich = 10;
	EXPECT_EQ(0x01, readState());
	ae->setLuaEnrichment(0.001f);
	ae->getLuaEnrichment();
	EXPECT_EQ(0x11, readState());
	advanceTimeUs(201000);
	ae->getLuaEnrichment();
	EXPECT_EQ(0x01, readState());
}

static uint8_t st5TestBuffer[16000];

class BufferTsChannel : public TsChannelBase {
public:
	BufferTsChannel() : TsChannelBase("Test") { }

	void write(const uint8_t* buffer, size_t size, bool /*isLastWriteInTransaction*/) override {
		memcpy(&st5TestBuffer[writeIdx], buffer, size);
		writeIdx += size;
	}

	size_t readTimeout(uint8_t* buffer, size_t size, int timeout) override {
		// nothing to do here
		return size;
	}

	void reset() {
		writeIdx = 0;
	}

	size_t writeIdx = 0;
};

class SettingsFlashCommandTest : public ::testing::Test {
protected:
	EngineTestHelper eth{engine_type_e::TEST_ENGINE};
	BufferTsChannel channel;
	TunerStudio ts;

	void SetUp() override { setSettingsFlashBusyForUnitTest(true); }
	void TearDown() override { setSettingsFlashBusyForUnitTest(false); }

	void readPage(char command, uint32_t page, int packetSize = -1) {
		char packet[13]{};
		packet[0] = command;
		if (command == TS_READ_COMMAND) {
			uint16_t args[] = {static_cast<uint16_t>(page), 0, 1};
			memcpy(packet + 1, args, sizeof(args));
			ts.handleCrcCommand(&channel, packet, packetSize < 0 ? 7 : packetSize);
		} else {
			uint32_t args[] = {page, 0, 1};
			for (unsigned i = 0; i < 3; i++) {
				for (unsigned byte = 0; byte < 4; byte++) {
					packet[1 + i * 4 + byte] = args[i] >> (8 * byte);
				}
			}
			ts.handleCrcCommand(&channel, packet, packetSize < 0 ? 13 : packetSize);
		}
	}
};

class TrackedSaveCommandTest : public ::testing::Test {
protected:
	EngineTestHelper eth{engine_type_e::TEST_ENGINE};
	BufferTsChannel channel;
	TunerStudio ts;
	static constexpr uint64_t boot = 0x0102030405060708ULL;
	static constexpr uint64_t request = 0x1112131415161718ULL;
	void SetUp() override {
		resetTrackedTuneSaveForUnitTest();
		resetConfigurationWriteRequestCountForUnitTest();
		storageTuneSaveStatus(boot, 0);
	}
	void TearDown() override {
		resetTrackedTuneSaveForUnitTest();
		setSettingsFlashBusyForUnitTest(false);
	}
	static void put(uint8_t* bytes, uint64_t value, size_t size) {
		for (size_t i = size; i; i--, value >>= 8) bytes[i - 1] = value;
	}
	void begin(uint32_t crc, int size = 29) {
		uint8_t packet[29]{};
		packet[0] = TS_SAVE_BEGIN_V1;
		put(packet + 1, boot, 8);
		put(packet + 9, request, 8);
		put(packet + 21, TS_PAGE_SETTINGS, 4);
		put(packet + 25, crc, 4);
		channel.reset();
		ts.handleCrcCommand(&channel, reinterpret_cast<char*>(packet), size);
	}
	uint32_t crc() { return crc32(engineConfiguration, sizeof(persistent_config_s)); }
};

TEST_F(TrackedSaveCommandTest, WireIsExplicitBigEndianAndAckDoesNotMeanSaved) {
	const auto expected = crc();
	begin(expected);
	ASSERT_EQ(39u, channel.writeIdx);
	EXPECT_EQ(TS_RESPONSE_OK, st5TestBuffer[2]);
	EXPECT_EQ(1, st5TestBuffer[3]);
	EXPECT_EQ(static_cast<uint8_t>(TuneSaveState::Queued), st5TestBuffer[4]);
	for (unsigned i = 0; i < 8; i++) {
		EXPECT_EQ(i + 1, st5TestBuffer[7 + i]);
		EXPECT_EQ(0x11 + i, st5TestBuffer[15 + i]);
	}
	EXPECT_EQ(1, st5TestBuffer[26]); // generation 1, big endian
	EXPECT_EQ(1, getConfigurationWriteRequestCountForUnitTest());
	EXPECT_TRUE(storageTuneSaveBusy());
	begin(expected); // The retry cannot enqueue or validate a second time.
	EXPECT_EQ(1, getConfigurationWriteRequestCountForUnitTest());
	EXPECT_EQ(TuneSaveState::Queued, storageTuneSaveStatus(boot, request).record.state);
}

TEST_F(TrackedSaveCommandTest, RejectsCrcMismatchAndTruncatedRequests) {
	begin(crc(), 28);
	EXPECT_EQ(TS_RESPONSE_UNDERRUN, st5TestBuffer[2]);
	EXPECT_FALSE(storageTuneSaveBusy());
	begin(crc() ^ 1);
	EXPECT_EQ(TuneSaveResult::CrcMismatch, storageTuneSaveStatus(boot, request).record.result);
	EXPECT_EQ(0, getConfigurationWriteRequestCountForUnitTest());
	EXPECT_FALSE(storageTuneSaveBusy());
}

TEST_F(TrackedSaveCommandTest, StatusWorksWhileFlashBusyAndMutationsAreRejected) {
	begin(crc());
	storageUpdateTuneSave(1, TuneSaveState::Writing, TuneSaveResult::None, crc());
	setSettingsFlashBusyForUnitTest(true);
	uint8_t packet[17]{};
	packet[0] = TS_SAVE_STATUS_V1;
	put(packet + 1, boot, 8);
	put(packet + 9, request, 8);
	channel.reset();
	ts.handleCrcCommand(&channel, reinterpret_cast<char*>(packet), sizeof(packet));
	EXPECT_EQ(static_cast<uint8_t>(TuneSaveState::Writing), st5TestBuffer[4]);
	EXPECT_FALSE(shouldRejectTsCommandDuringSettingsFlash(TS_SAVE_STATUS_V1, UINT32_MAX));
	channel.reset();
	ts.handleBurnCommand(&channel, TS_PAGE_SETTINGS);
	EXPECT_EQ(TS_RESPONSE_OVERRUN, st5TestBuffer[2]);
	uint8_t byte = 0;
	channel.reset();
	ts.handleWriteChunkCommand(&channel, TS_PAGE_SETTINGS, 0, 1, &byte);
	EXPECT_EQ(TS_RESPONSE_OVERRUN, st5TestBuffer[2]);
	storageUpdateTuneSave(1, TuneSaveState::Saved, TuneSaveResult::None, crc());
	channel.reset();
	ts.handleCrcCommand(&channel, reinterpret_cast<char*>(packet), sizeof(packet));
	EXPECT_EQ(static_cast<uint8_t>(TuneSaveState::Saved), st5TestBuffer[4]);
}

TEST_F(TrackedSaveCommandTest, ValidationRepairIsReportedInTheSavedCrc) {
	engineConfiguration->mapExpAverageAlpha = 0;
	const auto before = crc();
	begin(before);
	const auto record = storageTuneSaveStatus(boot, request).record;
	EXPECT_EQ(TuneSaveState::Queued, record.state);
	EXPECT_TRUE(record.refreshRequired);
	EXPECT_NE(before, record.savedCrc);
	EXPECT_EQ(crc(), record.savedCrc);
}

TEST_F(TrackedSaveCommandTest, LegacyBurnOnAnotherChannelWaitsForTheTrackedSave) {
	BufferTsChannel legacy;
	ts.handleBurnCommand(&legacy, TS_PAGE_SETTINGS);
	ASSERT_TRUE(legacy.settingsBurnPending);
	begin(crc());
	advanceTimeUs(2100000);
	ts.handlePendingBurnTimeout(&legacy);
	EXPECT_TRUE(legacy.settingsBurnPending);
	EXPECT_EQ(1, getConfigurationWriteRequestCountForUnitTest());
	storageUpdateTuneSave(1, TuneSaveState::Saved, TuneSaveResult::None, crc());
	ts.handlePendingBurnTimeout(&legacy);
	EXPECT_FALSE(legacy.settingsBurnPending);
	EXPECT_EQ(2, getConfigurationWriteRequestCountForUnitTest());
}

TEST_F(SettingsFlashCommandTest, writeWhileBusy) {
	auto* target = reinterpret_cast<uint8_t*>(&engineConfiguration->cranking.rpm);
	const auto before = *target;
	const auto offset = static_cast<uint16_t>(target - reinterpret_cast<uint8_t*>(config));
	char packet[8]{};
	packet[0] = TS_CHUNK_WRITE_COMMAND;
	uint16_t args[] = {TS_PAGE_SETTINGS, offset, 1};
	memcpy(packet + 1, args, sizeof(args));
	packet[7] = before ^ 1;
	ts.handleCrcCommand(&channel, packet, sizeof(packet));
	ASSERT_GE(channel.writeIdx, 7u);
	EXPECT_EQ(TS_RESPONSE_OVERRUN, st5TestBuffer[2]);
	EXPECT_EQ(before, *target);

	setSettingsFlashBusyForUnitTest(false);
	channel.reset();
	ts.handleCrcCommand(&channel, packet, sizeof(packet));
	ASSERT_GE(channel.writeIdx, 7u);
	EXPECT_EQ(TS_RESPONSE_OK, st5TestBuffer[2]);
	EXPECT_EQ(before ^ 1, *target);
}

TEST(TunerstudioCommands, settingsFlashBusyReadPolicy) {
	for (const uint32_t page : {TS_PAGE_SETTINGS, TS_PAGE_SCATTER_OFFSETS, TS_PAGE_LTFT_TRIMS,
		TS_PAGE_SECOND_TABLES, TS_PAGE_LUA}) {
		EXPECT_FALSE(shouldRejectTsCommandDuringSettingsFlash(TS_READ_COMMAND, page));
		EXPECT_FALSE(shouldRejectTsCommandDuringSettingsFlash(TS_READ32_COMMAND, page));
	}
	for (char command : {TS_OUTPUT_COMMAND, TS_OUTPUT_ALL_COMMAND, TS_GET_SCATTERED_GET_COMMAND,
		TS_HELLO_COMMAND, TS_GET_CONFIG_ERROR, TS_GET_TEXT}) {
		EXPECT_FALSE(shouldRejectTsCommandDuringSettingsFlash(command, UINT32_MAX));
	}
}

TEST(TunerstudioCommands, settingsFlashBusyRejectsStorageAndMutations) {
	for (char command : {TS_CHUNK_WRITE_COMMAND, TS_BURN_COMMAND, TS_EXECUTE,
		TS_CRC_CHECK_COMMAND, TS_CRC32_CHECK_COMMAND, TS_BOARD_COMMAND, TS_TEST_COMMAND, TS_IO_TEST_COMMAND}) {
		EXPECT_TRUE(shouldRejectTsCommandDuringSettingsFlash(command, TS_PAGE_SETTINGS));
	}
	for (const uint32_t page : std::initializer_list<uint32_t>{TS_PAGE_FS_IMAGE_SIZE, TS_PAGE_FS_IMAGE_DATA, UINT32_MAX, 0x0500}) {
		EXPECT_TRUE(shouldRejectTsCommandDuringSettingsFlash(TS_READ_COMMAND, page));
		EXPECT_TRUE(shouldRejectTsCommandDuringSettingsFlash(TS_READ32_COMMAND, page));
	}
	EXPECT_TRUE(shouldRejectTsCommandDuringSettingsFlash('?', TS_PAGE_SETTINGS));
}

TEST_F(SettingsFlashCommandTest, readsSettingsFromRamWhileBusy) {
	for (char command : {TS_READ_COMMAND, TS_READ32_COMMAND}) {
		channel.reset();
		readPage(command, TS_PAGE_SETTINGS);
		ASSERT_EQ(8u, channel.writeIdx);
		EXPECT_EQ(TS_RESPONSE_OK, st5TestBuffer[2]);
		EXPECT_EQ(*reinterpret_cast<uint8_t*>(config), st5TestBuffer[3]);
	}
}

TEST_F(SettingsFlashCommandTest, telemetryRemainsAvailableWhileBusy) {
	char packet[5]{};
	packet[0] = TS_OUTPUT_COMMAND;
	uint16_t args[] = {0, 2};
	memcpy(packet + 1, args, sizeof(args));
	ts.handleCrcCommand(&channel, packet, sizeof(packet));
	ASSERT_EQ(9u, channel.writeIdx);
	EXPECT_EQ(TS_RESPONSE_OK, st5TestBuffer[2]);
}

TEST_F(SettingsFlashCommandTest, protectsCommandsAtDispatchWhileBusy) {
	for (char command : {TS_CHUNK_WRITE_COMMAND, TS_BURN_COMMAND, TS_EXECUTE,
		TS_CRC_CHECK_COMMAND, TS_CRC32_CHECK_COMMAND, TS_BOARD_COMMAND, TS_TEST_COMMAND, TS_IO_TEST_COMMAND}) {
		channel.reset();
		char packet[16]{};
		packet[0] = command;
		ts.handleCrcCommand(&channel, packet, sizeof(packet));
		ASSERT_EQ(7u, channel.writeIdx);
		EXPECT_EQ(TS_RESPONSE_OVERRUN, st5TestBuffer[2]);
		EXPECT_FALSE(channel.settingsBurnPending);
	}
}

TEST_F(SettingsFlashCommandTest, rejectsStorageUnknownAndTruncatedReadsWhileBusy) {
	for (uint32_t page : std::initializer_list<uint32_t>{TS_PAGE_FS_IMAGE_SIZE, TS_PAGE_FS_IMAGE_DATA, UINT32_MAX}) {
		channel.reset();
		readPage(TS_READ32_COMMAND, page);
		ASSERT_EQ(7u, channel.writeIdx);
		EXPECT_EQ(TS_RESPONSE_OVERRUN, st5TestBuffer[2]);
	}
	for (char command : {TS_READ_COMMAND, TS_READ32_COMMAND}) {
		channel.reset();
		readPage(command, TS_PAGE_SETTINGS, 1);
		ASSERT_EQ(7u, channel.writeIdx);
		EXPECT_EQ(TS_RESPONSE_OVERRUN, st5TestBuffer[2]);
	}
}

#define CODE 2
#define PAYLOAD "123"
#define SIZE strlen(PAYLOAD)

static void assertCrcPacket(BufferTsChannel& dut) {
	ASSERT_EQ(dut.writeIdx, SIZE + 7);

	// todo: proper uint16 comparison
	ASSERT_EQ(st5TestBuffer[0], 0);
	ASSERT_EQ(st5TestBuffer[1], SIZE + 1);

	ASSERT_EQ(st5TestBuffer[2], CODE);

	ASSERT_EQ(memcmp(&st5TestBuffer[3], PAYLOAD, SIZE), 0);


	// todo: proper uint32 comparison
	ASSERT_EQ(st5TestBuffer[6], 252);
	ASSERT_EQ(st5TestBuffer[7], 68);
	ASSERT_EQ(st5TestBuffer[8], 173);
	ASSERT_EQ(st5TestBuffer[9], 87);
}

TEST(binary, testIsTouching) {
  EngineTestHelper eth(engine_type_e::TEST_ENGINE);
  ASSERT_FALSE(isTouchingArea(0, 0, offsetof(persistent_config_s, veTable), sizeof(config->veTable)));
  ASSERT_TRUE(isTouchingArea(offsetof(persistent_config_s, veTable), 5, offsetof(persistent_config_s, veTable), sizeof(config->veTable)));
}

TEST(binary, testWriteCrc) {
	BufferTsChannel test;

	// Let it pick which impl (small vs large) to use
	test.reset();
	test.writeCrcPacket(CODE, (const uint8_t*)PAYLOAD, SIZE);
	assertCrcPacket(test);

	// Force the large impl
	test.reset();
	test.writeCrcPacket(CODE, (const uint8_t*)PAYLOAD, SIZE);
	assertCrcPacket(test);

	// Force the small impl
	test.reset();
	test.writeCrcPacket(CODE, (const uint8_t*)PAYLOAD, SIZE);
	assertCrcPacket(test);
}

TEST(TunerStudioState, SmoothedAfrBank1) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	engine->fuelComputer.stoichiometricRatio = 9.0f;
	Sensor::setMockValue(SensorType::SmoothedLambda1, 0.8f);

	updateTunerStudioState();

	EXPECT_FLOAT_EQ(7.2f, engine->outputChannels.SmoothedAFRValue);
}

TEST(TunerStudioState, SmoothedAfrBank2) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	engine->fuelComputer.stoichiometricRatio = 12.0f;
	Sensor::setMockValue(SensorType::SmoothedLambda2, 1.2f);

	updateTunerStudioState();

	EXPECT_FLOAT_EQ(14.4f, engine->outputChannels.SmoothedAFRValue2);
}

TEST(TunerstudioCommands, writeChunkEngineConfig) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	::testing::NiceMock<MockTsChannel> channel;

	uint8_t* configBytes = reinterpret_cast<uint8_t*>(config);

	// Contains zero before the write
	configBytes[100] = 0;
	EXPECT_EQ(configBytes[100], 0);

	// two step - writes to the engineConfiguration section require a burn
	uint8_t val = 50;
	TunerStudio instance;
	instance.handleWriteChunkCommand(&channel, 0, 100, 1, &val);

	EXPECT_EQ(configBytes[100], 50);
}

TEST(TunerstudioCommands, burnFixRunsAfterCrc) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	BufferTsChannel channel;
	TunerStudio ts;

	engineConfiguration->mapExpAverageAlpha = 0;
	const uint32_t expectedCrc = SWAP_UINT32(crc32(engineConfiguration, sizeof(persistent_config_s)));

	ts.handleBurnCommand(&channel, TS_PAGE_SETTINGS);
	EXPECT_TRUE(channel.settingsBurnPending);
	EXPECT_EQ(engineConfiguration->mapExpAverageAlpha, 0);
	ts.handleBurnCommand(&channel, TS_PAGE_SETTINGS);
	EXPECT_TRUE(channel.settingsBurnPending);
	EXPECT_EQ(engineConfiguration->mapExpAverageAlpha, 0);
	uint8_t zero = 0;
	ts.handleWriteChunkCommand(&channel, TS_PAGE_SETTINGS,
		offsetof(engine_configuration_s, mapExpAverageAlpha), sizeof(zero), &zero);
	EXPECT_TRUE(channel.settingsBurnPending);
	EXPECT_EQ(engineConfiguration->mapExpAverageAlpha, 0);

	channel.reset();
	ts.handleCrc32Check(&channel, TS_PAGE_SETTINGS, 0, sizeof(persistent_config_s));

	uint32_t actualCrc;
	memcpy(&actualCrc, &st5TestBuffer[3], sizeof(actualCrc));
	EXPECT_EQ(actualCrc, expectedCrc);
	EXPECT_FALSE(channel.settingsBurnPending);
	EXPECT_EQ(engineConfiguration->mapExpAverageAlpha, 1);
}

TEST(TunerstudioCommands, SettingsBurnWithRejectedConfiguration) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	BufferTsChannel channel;
	TunerStudio ts;
	resetConfigurationWriteRequestCountForUnitTest();

	// A false result must stop Burn even when the board validator does not throw.
	const auto savedValidator = custom_board_validateConfig;
	custom_board_validateConfig = +[](const engine_configuration_s*) { return false; };
	ts.handleBurnCommand(&channel, TS_PAGE_SETTINGS);
	EXPECT_TRUE(channel.settingsBurnPending);
	EXPECT_EQ(0, getConfigurationWriteRequestCountForUnitTest());
	ts.handleCrc32Check(&channel, TS_PAGE_SETTINGS, 0, sizeof(persistent_config_s));
	custom_board_validateConfig = savedValidator;

	EXPECT_FALSE(channel.settingsBurnPending);
	EXPECT_EQ(0, getConfigurationWriteRequestCountForUnitTest());
}

TEST(TunerstudioCommands, ValidSettingsBurnQueuesWhileRunning) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	BufferTsChannel channel;
	TunerStudio ts;
	resetConfigurationWriteRequestCountForUnitTest();
	engine->rpmCalculator.setRpmValue(1000);

	ts.handleBurnCommand(&channel, TS_PAGE_SETTINGS);
	EXPECT_EQ(0, getConfigurationWriteRequestCountForUnitTest());
	ts.handleCrc32Check(&channel, TS_PAGE_SETTINGS, 0, sizeof(persistent_config_s));

	EXPECT_TRUE(engine->rpmCalculator.isRunning());
	EXPECT_EQ(1, getConfigurationWriteRequestCountForUnitTest());
}

TEST(TunerstudioCommands, SecondTablesBurnWithBrokenAxis) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	BufferTsChannel channel;
	TunerStudio ts;
	setArrayValues(secondTablesGetState()->secondIgnitionLoadBins, 0);

	EXPECT_FATAL_ERROR(ts.handleBurnCommand(&channel, TS_PAGE_SECOND_TABLES));
	EXPECT_EQ(0u, channel.writeIdx);
}

TEST(TunerstudioCommands, UnassignOutputsImmediateBurnPersistenceBehavior) {
	// [tag:unassign_outputs] Persist independently of the preset refresh's suppressed TS Burn.
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	BufferTsChannel channel;
	TunerStudio ts;
	auto assignedOutput = static_cast<output_pin_e>(Gpio::A0);
	engineConfiguration->fanPin = assignedOutput;
	engineConfiguration->injectionPins[0] = assignedOutput;
	const auto configurationVersion = engine->globalConfigurationVersion;
	resetConfigurationWriteRequestCountForUnitTest();

	ASSERT_TRUE(handleBasicConfigurationAction(static_cast<uint16_t>(BasicConfigurationAction::UnassignOutputs)));
	EXPECT_EQ(static_cast<output_pin_e>(0), engineConfiguration->fanPin);
	EXPECT_EQ(static_cast<output_pin_e>(0), engineConfiguration->injectionPins[0]);
	EXPECT_EQ(configurationVersion, engine->globalConfigurationVersion);
	EXPECT_EQ(1, getConfigurationWriteRequestCountForUnitTest());

	// TunerStudio's preset flow may immediately send Burn and then the settings CRC.
	// The refresh timer suppresses the TS Burn, so the action must queue its own
	// non-forced persistence request while leaving hardware activation to reboot.
	ts.handleWriteChunkCommand(&channel, TS_PAGE_SETTINGS,
		offsetof(engine_configuration_s, fanPin), sizeof(assignedOutput), &assignedOutput);
	EXPECT_EQ(static_cast<output_pin_e>(0), engineConfiguration->fanPin);
	ts.handleBurnCommand(&channel, TS_PAGE_SETTINGS);
	ts.handleCrc32Check(&channel, TS_PAGE_SETTINGS, 0, sizeof(persistent_config_s));

	EXPECT_FALSE(channel.settingsBurnPending);
	EXPECT_EQ(configurationVersion, engine->globalConfigurationVersion);
	EXPECT_EQ(static_cast<output_pin_e>(0), engineConfiguration->fanPin);
	EXPECT_EQ(static_cast<output_pin_e>(0), engineConfiguration->injectionPins[0]);
	EXPECT_EQ(1, getConfigurationWriteRequestCountForUnitTest());
}

TEST(TunerstudioCommands, burnFixRunsAfterTimeout) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	BufferTsChannel channel;
	TunerStudio ts;

	engineConfiguration->mapExpAverageAlpha = 0;
	ts.handleBurnCommand(&channel, TS_PAGE_SETTINGS);

	advanceTimeUs(1900000);
	ts.handlePendingBurnTimeout(&channel);
	EXPECT_TRUE(channel.settingsBurnPending);
	EXPECT_EQ(engineConfiguration->mapExpAverageAlpha, 0);

	advanceTimeUs(200000);
	ts.handlePendingBurnTimeout(&channel);
	EXPECT_FALSE(channel.settingsBurnPending);
	EXPECT_EQ(engineConfiguration->mapExpAverageAlpha, 1);
}

static constexpr size_t TS_ERROR_PACKET_SIZE = 7;
static constexpr uint16_t OVERSIZED_COUNT = 0xFFFF;

TEST(TunerstudioCommands, outOfRangePageReadSendsExactlyOneError) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	BufferTsChannel channel;
	int prevErrors = tsState.errorOutOfRange;

	TunerStudio ts;
	ts.handlePageReadCommand(&channel, TS_PAGE_SETTINGS, 0, OVERSIZED_COUNT);

	EXPECT_EQ(channel.writeIdx, TS_ERROR_PACKET_SIZE);
	EXPECT_EQ(st5TestBuffer[2], TS_RESPONSE_OUT_OF_RANGE);

	EXPECT_EQ(tsState.errorOutOfRange - prevErrors, 1);
}

TEST(TunerstudioCommands, outOfRangeCrc32CheckSendsExactlyOneError) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	BufferTsChannel channel;
	int prevErrors = tsState.errorOutOfRange;

	TunerStudio ts;
	ts.handleCrc32Check(&channel, TS_PAGE_SETTINGS, 0, OVERSIZED_COUNT);

	EXPECT_EQ(channel.writeIdx, TS_ERROR_PACKET_SIZE);
	EXPECT_EQ(st5TestBuffer[2], TS_RESPONSE_OUT_OF_RANGE);

	EXPECT_EQ(tsState.errorOutOfRange - prevErrors, 1);
}

TEST(TunerstudioCommands, outOfRangeWriteChunkSendsExactlyOneError) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	BufferTsChannel channel;
	int prevErrors = tsState.errorOutOfRange;

	uint8_t dummy[1] = {};
	TunerStudio ts;
	ts.handleWriteChunkCommand(&channel, TS_PAGE_SETTINGS, 0, OVERSIZED_COUNT, dummy);

	EXPECT_EQ(channel.writeIdx, TS_ERROR_PACKET_SIZE);
	EXPECT_EQ(st5TestBuffer[2], TS_RESPONSE_OUT_OF_RANGE);

	EXPECT_EQ(tsState.errorOutOfRange - prevErrors, 1);
}

#if EFI_TS_SCATTER
// Page 2 entries pack a 3-bit type in bits 15..13 (0 = unused, 1..4 = 1/2/4/8 bytes)
// and a 13-bit live-data offset in the low bits.
static constexpr uint16_t packScatterEntry(uint16_t type, uint16_t offset) {
	return static_cast<uint16_t>((type << 13) | (offset & 0x1FFF));
}

TEST(TunerstudioCommands, scatteredReadRefreshesUptime) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	BufferTsChannel channel;
	channel.page2 = page2_s{};
	channel.page2.highSpeedOffsets[0] = packScatterEntry(3, offsetof(output_channels_s, seconds));

	updateTunerStudioState();
	uint32_t previousSeconds = engine->outputChannels.seconds;
	advanceTimeUs(2000000);

	TunerStudio ts;
	ts.handleScatteredReadCommand(&channel);
	EXPECT_TRUE(engine->outputChannels.supportsFreshScatter);
	uint32_t receivedSeconds;
	ASSERT_EQ(channel.writeIdx, 2 + 1 + sizeof(receivedSeconds) + 4);
	ASSERT_EQ(st5TestBuffer[2], TS_RESPONSE_OK);
	memcpy(&receivedSeconds, &st5TestBuffer[3], sizeof(receivedSeconds));
	EXPECT_EQ(previousSeconds + 2, receivedSeconds);
}

// #10155: a host-writable type 5..7 entry used to decode to 16/32/64 bytes and
// overflow the 8-byte stack buffer in handleScatteredReadCommand()
TEST(TunerstudioCommands, scatteredReadRejectsOversizedEntryType) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	BufferTsChannel channel;
	int prevErrors = tsState.errorOutOfRange;

	channel.page2 = page2_s{};
	channel.page2.highSpeedOffsets[0] = packScatterEntry(4, 0);
	// entry in the middle of the list, so the loop must not stop early on the first valid one
	channel.page2.highSpeedOffsets[5] = packScatterEntry(7, 0);

	TunerStudio ts;
	ts.handleScatteredReadCommand(&channel);

	EXPECT_EQ(channel.writeIdx, TS_ERROR_PACKET_SIZE);
	EXPECT_EQ(st5TestBuffer[2], TS_RESPONSE_OUT_OF_RANGE);
	EXPECT_EQ(tsState.errorOutOfRange - prevErrors, 1);
}

TEST(TunerstudioCommands, scatteredReadAcceptsAllValidEntryTypes) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	BufferTsChannel channel;
	int prevErrors = tsState.errorOutOfRange;

	channel.page2 = page2_s{};
	// one entry of each valid size: 1 + 2 + 4 + 8 bytes
	channel.page2.highSpeedOffsets[0] = packScatterEntry(1, 0);
	channel.page2.highSpeedOffsets[1] = packScatterEntry(2, 0);
	channel.page2.highSpeedOffsets[2] = packScatterEntry(3, 0);
	channel.page2.highSpeedOffsets[3] = packScatterEntry(4, 0);
	static constexpr size_t expectedPayload = 1 + 2 + 4 + 8;

	TunerStudio ts;
	ts.handleScatteredReadCommand(&channel);

	// 2-byte length + 1-byte response code + payload + 4-byte CRC
	EXPECT_EQ(channel.writeIdx, 2 + 1 + expectedPayload + 4);
	EXPECT_EQ(st5TestBuffer[0], 0);
	EXPECT_EQ(st5TestBuffer[1], 1 + expectedPayload);
	EXPECT_EQ(st5TestBuffer[2], TS_RESPONSE_OK);
	EXPECT_EQ(tsState.errorOutOfRange - prevErrors, 0);
}
#endif // EFI_TS_SCATTER

// ---------------------------------------------------------------------------
// isTuningVeNow — detect tuning and suspend STFT/LTFT
// ---------------------------------------------------------------------------

// Verify that writing to the VE table region triggers tuning detection when the
// detector is enabled, and does NOT when disabled.
TEST(TunerstudioCommands, tuningDetectorEnabledSuspendsAfterVeWrite) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	::testing::NiceMock<MockTsChannel> channel;

	engineConfiguration->isTuningDetectorEnabled = true;

	// Write 1 byte to the start of the VE table to reset calibrationsVeWriteTimer
	const uint16_t veOffset = static_cast<uint16_t>(offsetof(persistent_config_s, veTable));
	uint8_t dummy = 0;
	TunerStudio ts;
	ts.handleWriteChunkCommand(&channel, TS_PAGE_SETTINGS, veOffset, 1, &dummy);

	// With enabled=true and timer just reset, isTuningVeNow() must return true
	EXPECT_TRUE(isTuningVeNow());

	resetCalibrationTimerForTest();
}

TEST(TunerstudioCommands, tuningDetectorDisabledDoesNotSuspendAfterVeWrite) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	::testing::NiceMock<MockTsChannel> channel;

	engineConfiguration->isTuningDetectorEnabled = false;

	const uint16_t veOffset = static_cast<uint16_t>(offsetof(persistent_config_s, veTable));
	uint8_t dummy = 0;
	TunerStudio ts;
	ts.handleWriteChunkCommand(&channel, TS_PAGE_SETTINGS, veOffset, 1, &dummy);

	// With enabled=false, tuning detection uses 0 s threshold — always elapsed → not tuning
	EXPECT_FALSE(isTuningVeNow());

	resetCalibrationTimerForTest();
}

// [tag:ts_chunk_write_payload_bound] TS_CHUNK_WRITE_COMMAND used to copy `count` bytes
// from the receive buffer without comparing `count` with the received payload length.
// A header-only frame then copied whatever followed the header in scratchBuffer (stale
// data from earlier frames or, for larger counts, memory past the buffer) into the live
// calibration, where a normal page read returns it. This test stays within scratchBuffer.
TEST(TunerstudioCommands, writeChunkCountBeyondPayload) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	BufferTsChannel channel;

	static constexpr uint16_t chunkOffset = 100;
	static constexpr uint16_t chunkCount = 16;
	static constexpr uint8_t staleByte = 0xA5;

	uint8_t* configBytes = reinterpret_cast<uint8_t*>(config);
	memset(configBytes + chunkOffset, 0, chunkCount);

	// leftover bytes from an earlier, longer frame
	memset(channel.scratchBuffer, staleByte, sizeof(channel.scratchBuffer));

	// command byte + page/offset/count header, no content
	const TunerStudioPageRWChunkRequest request{ TS_PAGE_SETTINGS, chunkOffset, chunkCount };
	channel.scratchBuffer[0] = TS_CHUNK_WRITE_COMMAND;
	memcpy(channel.scratchBuffer + 1, &request, sizeof(request));
	const int incomingPacketSize = 1 + sizeof(request);

	TunerStudio ts;
	ts.handleWriteChunkFrame(&channel, channel.scratchBuffer + 1, incomingPacketSize - 1);

	// rejected, and nothing the peer did not send reaches the calibration
	EXPECT_EQ(channel.writeIdx, TS_ERROR_PACKET_SIZE);
	EXPECT_EQ(st5TestBuffer[2], TS_RESPONSE_UNDERRUN);
	for (size_t i = 0; i < chunkCount; i++) {
		EXPECT_EQ(configBytes[chunkOffset + i], 0) << "index " << i;
	}

	// a frame carrying exactly `count` content bytes is still written
	channel.reset();
	uint8_t frame[1 + sizeof(request) + chunkCount];
	frame[0] = TS_CHUNK_WRITE_COMMAND;
	memcpy(frame + 1, &request, sizeof(request));
	memset(frame + 1 + sizeof(request), 0x5A, chunkCount);
	ts.handleWriteChunkFrame(&channel, reinterpret_cast<char*>(frame + 1), sizeof(request) + chunkCount);
	EXPECT_EQ(st5TestBuffer[2], TS_RESPONSE_OK);
	for (size_t i = 0; i < chunkCount; i++) {
		EXPECT_EQ(configBytes[chunkOffset + i], 0x5A) << "index " << i;
	}
}
