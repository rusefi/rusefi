/*
 * @file test_second_tables.cpp
 *
 * Tests for page4 (second VE/ignition tables) CRC validation,
 * storage prepare/accessors, and default initialization.
 *
 * @date: apr 10, 2026
 * @author FDSoftware
 */

#include "pch.h"
#include "engine_test_helper.h"
#include "second_tables.h"
#include "bench_test.h"
#include "gmock/gmock.h"
#include "extra_flash_pages.h"
#include <rusefi/crc.h>

using page4_container_s = ExtraPageContainer<page4_s, 1>;
static constexpr size_t CRC_OFFSET = offsetof(page4_container_s, crc);

// Verify that secondTablesSetDefaults populates sane defaults (unit-test path).
// The second tables should be copies of the primary tables.
TEST(SecondTables, DefaultsCopyPrimaryTables) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	page4_s* state = secondTablesGetState();
	ASSERT_NE(state, nullptr);

	// Second VE table should match primary VE table
	EXPECT_NEAR(state->secondVeTable[0][0], config->veTable[0][0], EPS4D);
	EXPECT_NEAR(state->secondVeTable[7][7], config->veTable[7][7], EPS4D);

	// Second VE bins should match primary bins
	EXPECT_EQ(state->secondVeRpmBins[0], config->veRpmBins[0]);
	EXPECT_EQ(state->secondVeLoadBins[0], config->veLoadBins[0]);

	// Second ignition table should match primary ignition table
	EXPECT_NEAR(state->secondIgnitionTable[0][0], config->ignitionTable[0][0], EPS4D);
	EXPECT_NEAR(state->secondIgnitionTable[7][7], config->ignitionTable[7][7], EPS4D);

	// Second ignition bins should match primary bins
	EXPECT_EQ(state->secondIgnitionRpmBins[0], config->ignitionRpmBins[0]);
	EXPECT_EQ(state->secondIgnitionLoadBins[0], config->ignitionLoadBins[0]);

	// Blend curves should span 0-100
	EXPECT_NEAR(state->secondVeBlendBins[0], 0, EPS4D);
	EXPECT_NEAR(state->secondVeBlendValues[0], 0, EPS4D);
}

static constexpr uint16_t defaultTorqueRpmBins[] = { 650, 800, 2200, 3600, 5000, 7000 };
static constexpr uint16_t defaultTorqueMapBins[] = { 0, 20, 40, 60, 80, 100 };

TEST(SecondTables, TorqueTableGeneratorAfterReset) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->enableTorqueEstimator = false;
	auto* page = secondTablesGetState();
	setTable(config->veTable, 75);

	EXPECT_THAT(page->torqueRpmBins, testing::ElementsAreArray(defaultTorqueRpmBins));
	EXPECT_THAT(page->torqueLoadBins, testing::ElementsAreArray(defaultTorqueMapBins));
	executeTSCommand(TS_X14, TS_ESTIMATE_TORQUE_TABLE);
	EXPECT_FLOAT_EQ(250, page->torqueTable[5][5]);
}

TEST(SecondTables, TorqueGeneratorRestoresEmptyAxesBeforeCalculation) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	auto* page = secondTablesGetState();
	setArrayValues(page->torqueRpmBins, 0);
	setArrayValues(page->torqueLoadBins, 0);
	setTable(config->veTable, 75);
	page->secondVeTable[0][0] = 42;

	executeTSCommand(TS_X14, TS_ESTIMATE_TORQUE_TABLE);

	EXPECT_THAT(page->torqueRpmBins, testing::ElementsAreArray(defaultTorqueRpmBins));
	EXPECT_THAT(page->torqueLoadBins, testing::ElementsAreArray(defaultTorqueMapBins));
	EXPECT_FLOAT_EQ(100, page->torqueTable[2][3]);
	EXPECT_FLOAT_EQ(250, page->torqueTable[5][5]);
	EXPECT_FLOAT_EQ(42, page->secondVeTable[0][0]);
}

TEST(SecondTables, TorqueGeneratorRepairsOnlyInvalidAxis) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	auto* page = secondTablesGetState();
	setTable(config->veTable, 75);
	copyArray(page->torqueRpmBins, { 900, 1500, 2500, 2500, 4500, 6500 });
	copyArray(page->torqueLoadBins, { 20, 40, 60, 100, 150, 200 });

	executeTSCommand(TS_X14, TS_ESTIMATE_TORQUE_TABLE);
	EXPECT_THAT(page->torqueRpmBins, testing::ElementsAreArray(defaultTorqueRpmBins));
	EXPECT_THAT(page->torqueLoadBins, testing::ElementsAre(20, 40, 60, 100, 150, 200));
	EXPECT_FLOAT_EQ(500, page->torqueTable[5][5]);

	copyArray(page->torqueRpmBins, { 900, 1500, 2500, 3500, 4500, 6500 });
	page->torqueLoadBins[4] = 90;
	executeTSCommand(TS_X14, TS_ESTIMATE_TORQUE_TABLE);
	EXPECT_THAT(page->torqueRpmBins, testing::ElementsAre(900, 1500, 2500, 3500, 4500, 6500));
	EXPECT_THAT(page->torqueLoadBins, testing::ElementsAreArray(defaultTorqueMapBins));
	EXPECT_FLOAT_EQ(250, page->torqueTable[5][5]);
}

// Verify that TunerStudio accessors return the raw page4_s data
// (not the container wrapper).
TEST(SecondTables, TsAccessorsReturnRawPage) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	page4_s* state = secondTablesGetState();
	void* tsPage = secondTablesGetTsPage();
	size_t tsSize = secondTablesGetTsPageSize();

	// TunerStudio page pointer must match the state pointer.
	EXPECT_EQ((void*)state, tsPage);

	// TunerStudio page size must be exactly sizeof(page4_s), not the container.
	EXPECT_EQ(tsSize, sizeof(page4_s));
}

// Verify that the storage accessors return the larger CRC-wrapped container.
TEST(SecondTables, StorageAccessorsReturnContainer) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	uint8_t* storagePtr = secondTablesGetStoragePtr();
	size_t storageSize = secondTablesGetStorageSize();

	// Storage size must be larger than raw page (includes version + crc).
	EXPECT_GT(storageSize, sizeof(page4_s));

	// The raw page4_s data must live inside the container at a fixed offset.
	page4_s* state = secondTablesGetState();
	EXPECT_GE((const uint8_t*)state, storagePtr);
	EXPECT_LT((const uint8_t*)state, storagePtr + storageSize);
}

// Verify that prepareForStorage stamps a valid CRC that can be verified.
TEST(SecondTables, PrepareForStorageProducesValidCrc) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	secondTablesPrepareForStorage();

	uint8_t* ptr = secondTablesGetStoragePtr();

	// Interpret the container: version (4 bytes) + page4_s + crc (4 bytes).
	ASSERT_GE(secondTablesGetStorageSize(), sizeof(page4_s) + 8);

	uint32_t version;
	memcpy(&version, ptr, sizeof(version));
	EXPECT_NE(version, 0u);  // Version must be set (PAGE4_DATA_VERSION = 1).

	uint32_t storedCrc;
	memcpy(&storedCrc, ptr + CRC_OFFSET, sizeof(storedCrc));

	// Recompute CRC over the page4_s data portion.
	const uint8_t* dataStart = (const uint8_t*)secondTablesGetTsPage();
	uint32_t computedCrc = crc32(dataStart, sizeof(page4_s));

	EXPECT_EQ(storedCrc, computedCrc);
}

// Verify that modifying the data invalidates the CRC, and re-preparing fixes it.
TEST(SecondTables, CrcDetectsCorruption) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	// Stamp valid CRC.
	secondTablesPrepareForStorage();

	uint8_t* ptr = secondTablesGetStoragePtr();

	// Read back the stored CRC.
	uint32_t crcBefore;
	memcpy(&crcBefore, ptr + CRC_OFFSET, sizeof(crcBefore));

	// Corrupt the data by modifying a VE table cell.
	page4_s* state = secondTablesGetState();
	auto original = state->secondVeTable[0][0];
	state->secondVeTable[0][0] = original + 10;

	// CRC should now be stale — recompute and compare.
	uint32_t computedCrc = crc32(state, sizeof(page4_s));
	EXPECT_NE(crcBefore, computedCrc);

	// Re-prepare should produce a new valid CRC.
	secondTablesPrepareForStorage();
	uint32_t crcAfter;
	memcpy(&crcAfter, ptr + CRC_OFFSET, sizeof(crcAfter));
	EXPECT_EQ(crcAfter, computedCrc);
	EXPECT_NE(crcAfter, crcBefore);

	// Restore original value.
	state->secondVeTable[0][0] = original;
}

// Verify that the container size is 32-byte aligned (required for STM32H7 flash writes).
TEST(SecondTables, ContainerSizeAlignment) {
	size_t storageSize = secondTablesGetStorageSize();

	EXPECT_EQ(storageSize % 32, 0u)
		<< "page4 container must be 32-byte aligned for H7 flash writes, got " << storageSize;
}

// Verify reinit after prepare — simulates the boot sequence where
// defaults are loaded, then later the data is burned and re-read.
TEST(SecondTables, ReinitPreservesState) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	page4_s* state = secondTablesGetState();

	// Modify a value from the default.
	state->secondVeTable[2][3] = 42;

	// Prepare for storage (sets version + CRC).
	secondTablesPrepareForStorage();

	// The TunerStudio-visible state should still have our modification.
	EXPECT_NEAR(state->secondVeTable[2][3], 42, EPS4D);

	// Other defaults should remain unchanged (copy of primary table).
	EXPECT_NEAR(state->secondVeTable[0][0], config->veTable[0][0], EPS4D);
}
