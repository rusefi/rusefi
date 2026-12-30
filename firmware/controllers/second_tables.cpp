/**
 * @file second_tables.cpp
 * @brief Alternative VE and ignition tables: RAM copy, defaults and storage for TunerStudio page 4.
 *
 * An engine sometimes needs a second fuel/spark calibration next to the primary one, for example
 * another fuel, flex fuel, or a "race" map. For VE and for ignition timing, independently, this page has
 * a full second table with its own load/RPM axes and two ways to bring it in:
 *  - hard switch: while the configured input pin is active, the second table replaces the primary one
 *  - blend: otherwise a selected input channel drives a curve giving the 0-100% weight of the second table
 *
 * This file only owns the data. The switch/blend logic is in AirmassVeModelBase::getVe() (airmass.cpp)
 * and in ignition_state.cpp.
 *
 * Despite the file name, page4_s also holds the engine torque table, see torque_estimator.cpp.
 *
 * Fields are defined in integration/config_page_4.txt. They live outside the main configuration page, in a
 * separate version + CRC protected record. If that record is missing or invalid, defaults are used: the
 * second tables start as copies of the primary ones. See extra_flash_pages.h for page storage.
 */

#include "pch.h"
#include "second_tables.h"
#include "extra_flash_pages.h"

static constexpr uint32_t PAGE4_DATA_VERSION = 1;

using page4_container_s = ExtraPageContainer<page4_s, PAGE4_DATA_VERSION>;

static_assert(sizeof(page4_container_s) % 32 == 0,
	"page4_container_s must be 32-byte aligned for STM32H7 flash writes");

// Page 4 must not grow past its fixed flash slot into the Lua page that sits just above it.
// config_page_4.txt is actively edited (second VE/ignition/torque tables), so this guards
// against silently corrupting the Lua page when new fields are added — bump LUA_PAGE_SECTOR_OFFSET.
#if (EFI_STORAGE_INT_FLASH == TRUE) && (EFI_STORAGE_MFS != TRUE) && !EFI_SIMULATOR
static_assert(PAGE4_SECTOR_OFFSET + sizeof(page4_container_s) <= LUA_PAGE_SECTOR_OFFSET,
	"page4 grew into the Lua page region — bump LUA_PAGE_SECTOR_OFFSET");
#endif

// On MFS boards page 4 is its own MFS record; mfsWriteRecord() panics above MFS_CFG_MAX_RECORD_SIZE.
#if (EFI_STORAGE_MFS == TRUE) && !EFI_SIMULATOR
#include "hal_mfs.h"
static_assert(sizeof(page4_container_s) <= MFS_CFG_MAX_RECORD_SIZE,
	"page4 exceeds MFS_CFG_MAX_RECORD_SIZE — raise it for this board");
#endif

static page4_container_s secondTablesContainer;

void ensureTorqueTableAxes(page4_s& page) {
	if (!ensureArrayIsAscending("Torque RPM", page.torqueRpmBins, /* reportError */ false)) {
		setRpmTableBin(page.torqueRpmBins);
	}
	if (!ensureArrayIsAscending("Torque MAP", page.torqueLoadBins, /* reportError */ false)) {
		setLinearCurve(page.torqueLoadBins, 0, 100, 1);
	}
}

void secondTablesSetDefaults() {
	ZERO_STRUCT(secondTablesContainer.data);
	ensureTorqueTableAxes(secondTablesContainer.data);

	// Start with the primary tables/bins as defaults
	copyTable(secondTablesContainer.data.secondVeTable, config->veTable);
	copyArray(secondTablesContainer.data.secondVeLoadBins, config->veLoadBins);
	copyArray(secondTablesContainer.data.secondVeRpmBins, config->veRpmBins);

	setLinearCurve(secondTablesContainer.data.secondVeBlendBins, 0, 100);
	setLinearCurve(secondTablesContainer.data.secondVeBlendValues, 0, 100);

	copyTable(secondTablesContainer.data.secondIgnitionTable, config->ignitionTable);
	copyArray(secondTablesContainer.data.secondIgnitionLoadBins, config->ignitionLoadBins);
	copyArray(secondTablesContainer.data.secondIgnitionRpmBins, config->ignitionRpmBins);

	setLinearCurve(secondTablesContainer.data.secondIgnitionBlendBins, 0, 100);
	setLinearCurve(secondTablesContainer.data.secondIgnitionBlendValues, 0, 100);

	// Torque estimator axes live on page 4, so page 4 owns their defaults
	setRpmTableBin(secondTablesContainer.data.torqueRpmBins);
	setLinearCurve(secondTablesContainer.data.torqueLoadBins, 0, 100, 1);
}

void loadSecondTables() {
#if EFI_CONFIGURATION_STORAGE
	if (storageRead(EFI_SECOND_TABLES_RECORD_ID,
			secondTablesGetStoragePtr(),
			secondTablesGetStorageSize()) == StorageStatus::Ok
		&& secondTablesIsValid()) {
		return;
		}
#endif
	secondTablesSetDefaults();
}

bool secondTablesIsValid() {
	return secondTablesContainer.isValid();
}

page4_s* secondTablesGetState() {
	return &secondTablesContainer.data;
}

void* secondTablesGetTsPage() {
	return (void*)&secondTablesContainer.data;
}

size_t secondTablesGetTsPageSize() {
	return sizeof(page4_s);
}

void secondTablesPrepareForStorage() {
	secondTablesContainer.prepareForStorage();
}

uint8_t* secondTablesGetStoragePtr() {
	return (uint8_t*)&secondTablesContainer;
}

size_t secondTablesGetStorageSize() {
	return sizeof(secondTablesContainer);
}
