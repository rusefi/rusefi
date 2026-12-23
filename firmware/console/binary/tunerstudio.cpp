/**
 * @file	tunerstudio.cpp
 * @brief	Binary protocol implementation
 *
 * This implementation would not happen without the documentation
 * provided by Jon Zeeff (jon@zeeff.com)
 *
 *
 * @brief Integration with EFI Analytics Tuner Studio software
 *
 * Tuner Studio has a really simple protocol, a minimal implementation
 * capable of displaying current engine state on the gauges would
 * require only two commands: queryCommand and ochGetCommand (output channels get)
 *
 * queryCommand:
 * 		Communication initialization command. TunerStudio sends a single byte H
 * 		ECU response:
 * 			One of the known ECU id strings.
 *
 * ochGetCommand:
 * 		Request for output channels state.TunerStudio sends a single byte O
 * 		ECU response:
 * 			A snapshot of output channels as described in [OutputChannels] section of the .ini file
 * 			The length of this block is 'ochBlockSize' property of the .ini file
 *
 * These two commands are enough to get working gauges. In order to start configuring the ECU using
 * tuner studio, three more commands should be implemented:
 *
 * See also https://www.efianalytics.com/TunerStudio/docs/EFI%20Analytics%20ECU%20Definition%20files.pdf
 * (repository copy: "docs/EFI Analytics ECU Definition files.pdf", section 3 "Command Set")
 *
 *
 * Slightly longer explanation:
 *
 * we start by one or two commands to establish communication and get controller signature
 * controller signature is a key to identify proper .ini metadata file
 * once connection is established and .ini is available
 * due to packet size limitation, large range operations are broken into multiple 'chunks' meaning we ready from specific offset with specific size around 1-2Kb
 * we have two kinds of 'read' commands
 * 'get output channels' to read gauges (dynamic, read only access)
 * 'read chunks' meaning read of ECU persistent calibration which is organized as a few 'pages' limited to 64K
 * tuning software also uses 'write chunks' to write calibration data, followed by 'burn' to apply all written chunks. Like 'commit'
 *
 * other commands are less important like 'get CRC32' to validate data integrity between ECU and local software snapshot
 *
 *
 * @date Oct 22, 2013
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
 *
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
 *
 */

#include "pch.h"


#include "tunerstudio.h"
#include "tunerstudio_impl.h"

#include "main_trigger_callback.h"
#include "flash_main.h"
#include "extra_flash_pages.h"
#include "storage.h"
#include "tracked_save.h"

#include "tunerstudio_io.h"
#include "malfunction_central.h"
#include "console_io.h"
#include "bluetooth.h"
#include "tunerstudio_io.h"
#include "trigger_scope.h"
#include "electronic_throttle.h"
#include "live_data.h"
#include "efi_quote.h"

#if (EFI_PROD_CODE || EFI_SIMULATOR)
#include "mass_storage_init.h"
#endif // (EFI_PROD_CODE || EFI_SIMULATOR)

#include <string.h>
#include "bench_test.h"
#include "status_loop.h"
#include "mmc_card.h"

#if EFI_SIMULATOR
#include "rusEfiFunctionalTest.h"
#endif /* EFI_SIMULATOR */

#include "board_overrides.h"

#if EFI_TUNER_STUDIO

// We have TS protocol limitation: offset within one settings page is uin16_t type.
static_assert(sizeof(*config) <= 65536);

static void printErrorCounters() {
	efiPrintf("TunerStudio size=%d / total=%d / errors=%d / H=%d / O=%d / P=%d / B=%d / 9=%d",
			sizeof(engine->outputChannels), tsState.totalCounter, tsState.errorCounter, tsState.queryCommandCounter,
			tsState.outputChannelsCommandCounter, tsState.readPageCommandsCounter, tsState.burnCommandCounter,
			tsState.readScatterCommandsCounter);
	efiPrintf("TunerStudio C=%d",
			tsState.writeChunkCommandCounter);
	efiPrintf("TunerStudio errors: underrun=%d / overrun=%d / crc=%d / unrecognized=%d / outofrange=%d / other=%d",
			tsState.errorUnderrunCounter, tsState.errorOverrunCounter, tsState.errorCrcCounter,
			tsState.errorUnrecognizedCommand, tsState.errorOutOfRange, tsState.errorOther);
}

namespace {
	Timer calibrationsVeWriteTimer;
}

/* 1S */
#define TS_COMMUNICATION_TIMEOUT	TIME_MS2I(1000)
/* 10mS when receiving byte by byte */
#define TS_COMMUNICATION_TIMEOUT_SHORT	TIME_MS2I(10)

static void resetTs() {
	memset(&tsState, 0, sizeof(tsState));
}

static void printTsStats(void) {
#ifdef EFI_CONSOLE_RX_BRAIN_PIN
	efiPrintf("Primary UART RX %s", hwPortname(EFI_CONSOLE_RX_BRAIN_PIN));
	efiPrintf("Primary UART TX %s", hwPortname(EFI_CONSOLE_TX_BRAIN_PIN));
#endif /* EFI_CONSOLE_RX_BRAIN_PIN */

#if EFI_USB_SERIAL
	printUsbConnectorStats();
#endif // EFI_USB_SERIAL

	printErrorCounters();

	// TODO: find way to get all tsChannel
	//printScatterList();
}

static void setTsSpeed(int value) {
	engineConfiguration->tunerStudioSerialSpeed = value;
	printTsStats();
}

void tunerStudioDebug(TsChannelBase* tsChannel, const char *msg) {
#if EFI_TUNER_STUDIO_VERBOSE
	efiPrintf("%s: %s", tsChannel->name, msg);
#else
  UNUSED(tsChannel);UNUSED(msg);
#endif /* EFI_TUNER_STUDIO_VERBOSE */
}

// use this array for any disabled pages on TS
uint8_t ts_blank_page_placeholder[256];

static uint8_t* getWorkingPageAddr(TsChannelBase* tsChannel, size_t page, size_t offset, bool write = true) {
	// TODO: validate offset?
	switch (page) {
	case TS_PAGE_SETTINGS:
		// TODO: why engineConfiguration, not config
		// TS has access to whole persistent_config_s
		return (uint8_t*)engineConfiguration + offset;
#if EFI_TS_SCATTER
	case TS_PAGE_SCATTER_OFFSETS:
		return (uint8_t *)tsChannel->page2.highSpeedOffsets + offset;
#else
	case TS_PAGE_SCATTER_OFFSETS:
		return (uint8_t *)&ts_blank_page_placeholder;
#endif
#if EFI_LTFT_CONTROL
	case TS_PAGE_LTFT_TRIMS:
		return (uint8_t *)ltftGetTsPage() + offset;
#endif
	case TS_PAGE_SECOND_TABLES:
		return static_cast<uint8_t*>(getExtraPageAddr(EFI_SECOND_TABLES_RECORD_ID)) + offset;
	case TS_PAGE_LUA:
		return static_cast<uint8_t*>(getExtraPageAddr(EFI_LUA_PAGE_RECORD_ID)) + offset;
	}

	if (write) {
		tunerStudioError(tsChannel, "ERROR: page address out of range or readonly");
		return nullptr;
	}

	// Now check for read-only pages
	switch (page) {
#if (EFI_PROD_CODE || EFI_SIMULATOR)
	case TS_PAGE_FS_IMAGE_SIZE:
		{
			uint32_t* data32 = reinterpret_cast<uint32_t*>(tsChannel->scratchBuffer + TS_PACKET_HEADER_SIZE);
			// READ32 filesystem metadata uses little-endian on every MCU.
			uint32_t length = getStorageImageSize();
			uint8_t* bytes = reinterpret_cast<uint8_t*>(data32);
			for (unsigned i = 0; i < 4; i++) bytes[i] = length >> (8 * i);
			return (uint8_t *)tsChannel->scratchBuffer + TS_PACKET_HEADER_SIZE;
		}
	case TS_PAGE_FS_IMAGE_DATA:
		// drop const...
		return (uint8_t *)getStorageImage() + offset;
#endif
	default:
		// throw error below
		break;
	}

	tunerStudioError(tsChannel, "ERROR: page address out of range");
	return nullptr;
}

#if EFI_PROD_CODE
// [tag:ts_page_table] The .ini generator only reads the board's prepend.txt, so that file is
// the single place a TS page guard flag is declared; the Makefile lifts it into DDEFS from
// there. If the compile flag diverges anyway (e.g. via EXTRA_PARAMS or a board.mk override),
// the firmware would answer reads of a page the .ini still lists with out_of_range and
// TunerStudio would retry that page until it drops the connection - fail the build instead.
static_assert(EFI_LTFT_CONTROL == LTFT_PAGE_ENABLED,
		"EFI_LTFT_CONTROL must match generated LTFT_PAGE_ENABLED - declare the flag in the board prepend.txt only");
#endif // EFI_PROD_CODE

static constexpr size_t getTunerStudioPageSize(size_t page) {
	// [tag:ts_page_table] per-page sizes here must match the sizes the generator emits into the .ini
	switch (page) {
	case TS_PAGE_SETTINGS:
		return TOTAL_CONFIG_SIZE;
#if EFI_TS_SCATTER
	case TS_PAGE_SCATTER_OFFSETS:
		return PAGE_SIZE_2;
#else
	case TS_PAGE_SCATTER_OFFSETS:
		// min read from TS seems to be 256b?
		return 256;
#endif
#if EFI_LTFT_CONTROL
	case TS_PAGE_LTFT_TRIMS:
		return ltftGetTsPageSize();
#endif
	case TS_PAGE_SECOND_TABLES:
		return getExtraPageSize(EFI_SECOND_TABLES_RECORD_ID);
	case TS_PAGE_LUA:
		return getExtraPageSize(EFI_LUA_PAGE_RECORD_ID);
#if (EFI_PROD_CODE || EFI_SIMULATOR)
	case TS_PAGE_FS_IMAGE_SIZE:
		// page contains only 4 bytes of size of next page
		return sizeof(uint32_t);
	case TS_PAGE_FS_IMAGE_DATA:
		return getStorageImageSize();
#endif
	default:
		return 0;
	}
}

// Validate whether the specified offset and count would cause an overrun in the tune.
// Returns true if an overrun would occur. Callers are responsible for sending the error code.
static bool validateOffsetCount(size_t page, size_t offset, size_t count) {
	size_t allowedSize = getTunerStudioPageSize(page);
	if (offset + count > allowedSize) {
		efiPrintf("TS: Project mismatch? Too much configuration requested %d+%d>%d", offset, count, allowedSize);
		return true;
	}

	return false;
}

static void sendOkResponse(TsChannelBase *tsChannel) {
	tsChannel->sendResponse(TS_CRC, nullptr, 0);
}

#if EFI_UNIT_TEST
static bool settingsFlashBusyForUnitTest = false;
void setSettingsFlashBusyForUnitTest(bool busy) {
	settingsFlashBusyForUnitTest = busy;
}
#endif

bool shouldRejectTsCommandDuringSettingsFlash(char command, uint32_t page) {
	if (command == TS_SAVE_BEGIN_V1 || command == TS_SAVE_STATUS_V1) return false;
	if ((command == TS_READ_COMMAND || command == TS_READ32_COMMAND) &&
		(page == TS_PAGE_SETTINGS || page == TS_PAGE_SCATTER_OFFSETS ||
			page == TS_PAGE_LTFT_TRIMS || page == TS_PAGE_SECOND_TABLES || page == TS_PAGE_LUA)) {
		return false;
	}

	return command != TS_OUTPUT_COMMAND && command != TS_OUTPUT_ALL_COMMAND &&
		command != TS_GET_SCATTERED_GET_COMMAND && command != TS_HELLO_COMMAND &&
		command != TS_GET_CONFIG_ERROR && command != TS_GET_TEXT;
}

void sendErrorCode(TsChannelBase *tsChannel, uint8_t code, const char *msg) {
	//TODO uncomment once I have test it myself
	UNUSED(msg);
	//if (msg != DO_NOT_LOG) {
	//	efiPrintf("TS <- Err: %d [%s]", code, msg);
	//}

	switch (code) {
	case TS_RESPONSE_UNDERRUN:
		tsState.errorUnderrunCounter++;
		break;
	case TS_RESPONSE_OVERRUN:
		tsState.errorOverrunCounter++;
		break;
	case TS_RESPONSE_CRC_FAILURE:
		tsState.errorCrcCounter++;
		break;
	case TS_RESPONSE_UNRECOGNIZED_COMMAND:
		tsState.errorUnrecognizedCommand++;
		break;
	case TS_RESPONSE_OUT_OF_RANGE:
		tsState.errorOutOfRange++;
		break;
	default:
		tsState.errorOther++;
		break;
	}

	tsChannel->writeCrcResponse(code);
}

void TunerStudio::sendErrorCode(TsChannelBase* tsChannel, uint8_t code, const char *msg) {
	::sendErrorCode(tsChannel, code, msg);
}

PUBLIC_API_WEAK bool isBoardAskingTriggerTsRefresh() {
	return false;
}

bool needToTriggerTsRefresh() {
	return !engine->engineTypeChangeTimer.hasElapsedSec(1);
}

void onApplyPreset() {
	engine->engineTypeChangeTimer.reset();
}

PUBLIC_API_WEAK bool isTouchingVe(uint16_t offset, uint16_t count) {
  return isTouchingArea(offset, count, offsetof(persistent_config_s, veTable), sizeof(config->veTable));
}

static void onCalibrationWrite(uint16_t page, uint16_t offset, uint16_t count) {
	if ((page == TS_PAGE_SETTINGS) && isTouchingVe(offset, count)) {
		calibrationsVeWriteTimer.reset();
	}
}

bool isTouchingArea(uint16_t offset, uint16_t count, int areaStart, int areaSize) {
  if (offset + count < areaStart) {
    // we are touching below for instance VE table
    return false;
  }
  if (offset > areaStart + areaSize) {
    // we are touching after for instance VE table
    return false;
  }
  // else - we are touching it!
  return true;
}

/**
 * This command is needed to make the whole transfer a bit faster
 */
void TunerStudio::handleWriteChunkCommand(TsChannelBase* tsChannel, uint16_t page, uint16_t offset, uint16_t count,
		void *content) {
	if (storageTuneSaveBusy()) {
		tsChannel->writeCrcResponse(TS_RESPONSE_OVERRUN);
		return;
	}
	tsState.writeChunkCommandCounter++;

	efiPrintf("TS -> Page %d write chunk offset %d count %d (output_count=%d)",
		page, offset, count, tsState.outputChannelsCommandCounter);


	if (validateOffsetCount(page, offset, count)) {
		tunerStudioError(tsChannel, "ERROR: WR out of range");
		sendErrorCode(tsChannel, TS_RESPONSE_OUT_OF_RANGE);
		return;
	}

	uint8_t * addr = getWorkingPageAddr(tsChannel, page, offset);
	if (addr == nullptr) {
		sendErrorCode(tsChannel, TS_RESPONSE_OUT_OF_RANGE, "ERROR: WR invalid page");
		return;
	}

	onCalibrationWrite(page, offset, count);

#if EFI_CONFIGURATION_STORAGE && !EFI_UNIT_TEST
	chibios_rt::MutexLocker lock(tuneSaveMutex);
#endif
	// A save may have reserved the tune after the check before taking the mutex.
	if (storageTuneSaveBusy()) {
		tsChannel->writeCrcResponse(TS_RESPONSE_OVERRUN);
		return;
	}
	// Special case
	if (page == TS_PAGE_SETTINGS) {
		if (isLockedFromUser()) {
			sendErrorCode(tsChannel, TS_RESPONSE_UNRECOGNIZED_COMMAND, "locked");
			return;
		}

		// Skip the write if a preset was just loaded - we don't want to overwrite it
		// [tag:popular_vehicle]
		if (!needToTriggerTsRefresh()) {
#if EFI_CONFIGURATION_STORAGE && !EFI_UNIT_TEST
			if (memcmp(addr, content, count) != 0) {
				storageInvalidateValidatedTuneWrite(EFI_SETTINGS_RECORD_ID);
			}
#endif
			memcpy(addr, content, count);
		} else {
			efiPrintf("Ignoring TS -> Page %d write chunk offset %d count %d (output_count=%d)",
				page,
				offset,
				count,
				tsState.outputChannelsCommandCounter
			);
		}
		// Force any board configuration options that humans shouldn't be able to change
		// huh, why is this NOT within above 'needToTriggerTsRefresh()' condition?
		call_board_override(custom_board_ConfigOverrides);
	} else {
#if EFI_CONFIGURATION_STORAGE && !EFI_UNIT_TEST
		if ((page == TS_PAGE_SECOND_TABLES || page == TS_PAGE_LUA) && memcmp(addr, content, count) != 0) {
			storageInvalidateValidatedTuneWrite(page == TS_PAGE_SECOND_TABLES ? EFI_SECOND_TABLES_RECORD_ID : EFI_LUA_PAGE_RECORD_ID);
		}
#endif
		memcpy(addr, content, count);
	}

	sendOkResponse(tsChannel);
}

// [tag:ts_chunk_write_payload_bound] validateOffsetCount() only bounds the destination; `count`
// must also fit in the received content, otherwise memcpy reads past it (stale frames, or memory
// beyond scratchBuffer) into the live calibration. See TunerstudioCommands.writeChunkCountBeyondPayload.
void TunerStudio::handleWriteChunkFrame(TsChannelBase* tsChannel, char *data, int payloadSize) {
	const uint16_t* data16 = reinterpret_cast<uint16_t*>(data);
	/* command with page argument */
	uint16_t page = data16[0];
	uint16_t offset = data16[1];
	uint16_t count = data16[2];
	if (count > payloadSize - (int)sizeof(TunerStudioPageRWChunkRequest)) {
		sendErrorCode(tsChannel, TS_RESPONSE_UNDERRUN, "ERROR: WR count exceeds content");
		return;
	}
	handleWriteChunkCommand(tsChannel, page, offset, count, data + sizeof(TunerStudioPageRWChunkRequest));
}

void TunerStudio::handleCrc32Check(TsChannelBase *tsChannel, uint32_t page, uint32_t offset, uint32_t count) {
	tsState.crc32CheckCommandCounter++;

	// Ensure we are reading from in bounds
	if (validateOffsetCount(page, offset, count)) {
		tunerStudioError(tsChannel, "ERROR: CRC out of range");
		sendErrorCode(tsChannel, TS_RESPONSE_OUT_OF_RANGE);
		return;
	}

	const uint8_t* start = getWorkingPageAddr(tsChannel, page, offset, false);
	if (start == nullptr) {
		sendErrorCode(tsChannel, TS_RESPONSE_OUT_OF_RANGE, "ERROR: CRC invalid page");
		return;
	}

	uint32_t crc = wireBe32(crc32(start, count));
	tsChannel->sendResponse(TS_CRC, (const uint8_t *) &crc, 4);
	if (page == TS_PAGE_SETTINGS && offset == 0 && count == sizeof(persistent_config_s)) {
		finishPendingBurn(tsChannel);
	}
	if (!tsChannel->settingsBurnPending) {
#if EFI_CONFIGURATION_STORAGE && !EFI_UNIT_TEST
		chibios_rt::MutexLocker lock(tuneSaveMutex);
#endif
		// todo: rename to onConfigCrc?
		ConfigurationWizard::onConfigOnStartUpOrBurn(false);
	}
}

#if EFI_TS_SCATTER
// Each page-2 entry packs a 3-bit type in the top bits: 0 = unused, 1..4 = 1/2/4/8 byte field.
// Types 5..7 have no meaning in the TS protocol and would decode to 16/32/64 bytes.
static constexpr uint16_t TS_SCATTER_MAX_TYPE = 4;
static constexpr size_t TS_SCATTER_MAX_FIELD_SIZE = 1 << (TS_SCATTER_MAX_TYPE - 1);

void TunerStudio::handleScatteredReadCommand(TsChannelBase* tsChannel) {
	tsState.readScatterCommandsCounter++;

	int totalResponseSize = 0;
	for (size_t i = 0; i < TS_SCATTER_OFFSETS_COUNT; i++) {
		uint16_t packed = tsChannel->page2.highSpeedOffsets[i];
		uint16_t type = packed >> 13;

		// Page 2 is host-writable and its contents are never validated on write, so reject
		// malformed entries here, before any part of the response goes out (#10155)
		if (type > TS_SCATTER_MAX_TYPE) {
			tunerStudioError(tsChannel, "ERROR: scatter entry type out of range");
			sendErrorCode(tsChannel, TS_RESPONSE_OUT_OF_RANGE);
			return;
		}

		size_t size = type == 0 ? 0 : 1 << (type - 1);
#if EFI_SIMULATOR
//		printf("handleScatteredReadCommand 0x%x %d %d\n", packed, size, offset);
#endif /* EFI_SIMULATOR */
		totalResponseSize += size;
	}
#if EFI_SIMULATOR
//	printf("totalResponseSize %d\n", totalResponseSize);
#endif /* EFI_SIMULATOR */

	updateTunerStudioState();

	// Command part of CRC
	uint32_t crc = tsChannel->writePacketHeader(TS_RESPONSE_OK, totalResponseSize);

	uint8_t dataBuffer[TS_SCATTER_MAX_FIELD_SIZE];
	for (size_t i = 0; i < TS_SCATTER_OFFSETS_COUNT; i++) {
		uint16_t packed = tsChannel->page2.highSpeedOffsets[i];
		uint16_t type = packed >> 13;
		uint16_t offset = packed & 0x1FFF;

		if (type == 0) {
			continue;
		}
		size_t size = 1 << (type - 1);
		// validated by the loop above; keep the invariant visible next to the copy
		criticalAssertVoid(size <= sizeof(dataBuffer), "scatter field size");

		// write each data point and CRC incrementally
		copyRange(dataBuffer, getLiveDataFragments(), offset, size);
		tsChannel->write(dataBuffer, size, false);
		crc = crc32inc((void*)dataBuffer, crc, size);
	}
#if EFI_SIMULATOR
//	printf("CRC %x\n", crc);
#endif /* EFI_SIMULATOR */
	// now write total CRC
	*(uint32_t*)dataBuffer = wireBe32(crc);
	tsChannel->write(dataBuffer, 4, true);
	tsChannel->flush();
}
#endif // EFI_TS_SCATTER

void TunerStudio::handlePageReadCommand(TsChannelBase* tsChannel, uint32_t page, uint32_t offset, uint32_t count) {
	tsState.readPageCommandsCounter++;

	// TS packet limit is 64K - 1 bytes
	if (validateOffsetCount(page, offset, count) ||
		(count > 65535)) {
		tunerStudioError(tsChannel, "ERROR: RD out of range");
		sendErrorCode(tsChannel, TS_RESPONSE_OUT_OF_RANGE);
		return;
	}

	uint8_t* addr = getWorkingPageAddr(tsChannel, page, offset, false);
	if (page == TS_PAGE_SETTINGS) {
		if (isLockedFromUser()) {
			// do not overrun temporary buffer!
			if (count + TS_PACKET_HEADER_SIZE > sizeof(tsChannel->scratchBuffer)) {
				sendErrorCode(tsChannel, TS_RESPONSE_OUT_OF_RANGE, "ERROR: RD no space for dummy reply");
				return;
			}
			// to have rusEFI console happy just send all zeros within a valid packet
			addr = (uint8_t*)(tsChannel->scratchBuffer + TS_PACKET_HEADER_SIZE);
			memset(addr, 0, count);
		}
	}

	if (addr == nullptr) {
		sendErrorCode(tsChannel, TS_RESPONSE_OUT_OF_RANGE, "ERROR: RD invalid page");
		return;
	}

  // todo: do we need this in PROD code?
#if EFI_SIMULATOR
	// An oversized request is a client bug (clients must chunk by blockingFactor) - answer
	// with a protocol error so the client can fall back to smaller chunks; remote input
	// must never criticalError() the ECU like sendResponse would for a too-long response.
	if (tsChannel->isBigPacket(count)) {
		sendErrorCode(tsChannel, TS_RESPONSE_OUT_OF_RANGE, "ERROR: RD chunk too large");
		return;
	}
#endif

	tsChannel->sendResponse(TS_CRC, addr, count);
#if EFI_TUNER_STUDIO_VERBOSE
//	efiPrintf("Sending %d done", count);
#endif
}
#endif // EFI_TUNER_STUDIO

void requestBurn() {
#if !EFI_UNIT_TEST
	onBurnRequest();
#if EFI_CONFIGURATION_STORAGE
	setNeedToWriteConfiguration();
#endif /* EFI_CONFIGURATION_STORAGE */
#endif // !EFI_UNIT_TEST
}

#if EFI_TUNER_STUDIO
// TS normally waits 500ms; 2s keeps clients without a CRC check from blocking forever the write.
static constexpr float SETTINGS_BURN_TIMEOUT_MS = 2000;

static bool queueValidatedSettingsBurn() {
#if EFI_UNIT_TEST
	setNeedToWriteConfiguration();
#elif EFI_CONFIGURATION_STORAGE
	return storageRequestValidatedTuneWrite(EFI_SETTINGS_RECORD_ID);
#endif
	return true;
}

void TunerStudio::finishPendingBurn(TsChannelBase* tsChannel) {
	if (!tsChannel->settingsBurnPending) {
		return;
	}

	if (storageTuneSaveBusy()) return;
	tsChannel->settingsBurnPending = false;
#if EFI_CONFIGURATION_STORAGE && !EFI_UNIT_TEST
	chibios_rt::MutexLocker lock(tuneSaveMutex);
#endif
	const uint32_t crcBefore = crc32(engineConfiguration, sizeof(persistent_config_s));
	Timer t;
	t.reset();

	efiPrintf("Finishing pending TS burn");
	const bool valid = validateConfigOnStartUpOrBurn(true);

		// problem: 'popular vehicles' dialog has 'Burn' which is very NOT helpful on that dialog
		// since users often click both buttons producing a conflict between ECU desire to change settings
		// and TS desire to send TS calibration snapshot into ECU
		// Skip the burn if a preset was just loaded - we don't want to overwrite it
		// [tag:popular_vehicle]
	if (valid && !needToTriggerTsRefresh()) {
		// The tune can be repaired over USB after a critical fault, but do not
		// reconfigure partially initialized or shut-down hardware. Reboot to apply.
#if !EFI_UNIT_TEST
		if (!hasFirmwareError() && hasRememberedConfiguration) {
			onBurnRequest();
			if (hasFirmwareError()) {
				return;
			}
		}
#endif
		if (!queueValidatedSettingsBurn()) {
			efiPrintf("TS -> Burn not queued: storage mailbox full");
		}
	} else if (!valid) {
		efiPrintf("TS -> Burn rejected by tune validation");
	}

	if (crcBefore != crc32(engineConfiguration, sizeof(persistent_config_s))) {
		onApplyPreset();
	}

	efiPrintf("Burned in %.1fms", t.getElapsedSeconds() * 1e3);
}

void TunerStudio::handlePendingBurnTimeout(TsChannelBase* tsChannel) {
	if (tsChannel->settingsBurnPending && tsChannel->settingsBurnTimer.hasElapsedMs(SETTINGS_BURN_TIMEOUT_MS)) {
		efiPrintf("TS burn CRC timeout");
		finishPendingBurn(tsChannel);
	}
}

/**
 * 'Burn' command is a command to commit the changes
 *
 * Legacy track of [tag:legacy_burn_vs_tracked_save], sent by TunerStudio: saves the current RAM.
 * The reply means accepted, not written to flash. See BinaryProtocol.savePage() for both tracks.
 */
void TunerStudio::handleBurnCommand(TsChannelBase* tsChannel, uint16_t page) {
	if (storageTuneSaveBusy()) {
		tsChannel->writeCrcResponse(TS_RESPONSE_OVERRUN);
		return;
	}
	if (page == TS_PAGE_SETTINGS) {
		tsState.burnCommandCounter++;
		// Page 0 fixes must wait until after the client's CRC check (see #9938).
		efiPrintf("TS -> Burn, waiting for CRC");
		tsChannel->settingsBurnPending = true;
	} else if (page == TS_PAGE_SCATTER_OFFSETS) {
		/* do nothing */
	} else if (page == TS_PAGE_SECOND_TABLES || page == TS_PAGE_LUA) {
#if EFI_CONFIGURATION_STORAGE && !EFI_UNIT_TEST
		chibios_rt::MutexLocker lock(tuneSaveMutex);
#endif
		const auto id = page == TS_PAGE_SECOND_TABLES ? EFI_SECOND_TABLES_RECORD_ID : EFI_LUA_PAGE_RECORD_ID;
		if (getExtraPageSize(id) == 0 || !validateConfigForSave()) {
			sendErrorCode(tsChannel, TS_RESPONSE_OUT_OF_RANGE, "Burn rejected by tune validation");
			return;
		}
#if (EFI_STORAGE_INT_FLASH == TRUE) && (EFI_STORAGE_MFS != TRUE) && !EFI_SIMULATOR
		// These pages share the settings erase sector. Queue a normal full save.
		const bool queued = queueValidatedSettingsBurn();
#elif EFI_CONFIGURATION_STORAGE && !EFI_UNIT_TEST
		const bool queued = storageRequestValidatedTuneWrite(id);
#else
		const bool queued = true;
#endif
		if (!queued) {
			sendErrorCode(tsChannel, TS_RESPONSE_OVERRUN, "Burn not queued: storage mailbox full");
			return;
		}
	} else {
		sendErrorCode(tsChannel, TS_RESPONSE_OUT_OF_RANGE, "ERROR: Burn invalid page");
		return;
	}

	tsChannel->writeCrcResponse(TS_RESPONSE_BURN_OK);
	if (page == TS_PAGE_SETTINGS) {
		tsChannel->settingsBurnTimer.reset();
	}
}

static uint64_t readSaveBe(const uint8_t* data, size_t size) {
	uint64_t result = 0;
	for (size_t i = 0; i < size; i++) result = (result << 8) | data[i];
	return result;
}

static void writeSaveBe(uint8_t* data, uint64_t value, size_t size) {
	for (size_t i = size; i > 0; i--) {
		data[i - 1] = value;
		value >>= 8;
	}
}

static void replyTuneSave(TsChannelBase* channel, const TuneSaveStatus& status) {
	uint8_t reply[32]{};
	reply[0] = 1;
	reply[1] = static_cast<uint8_t>(status.record.state);
	reply[2] = static_cast<uint8_t>(status.record.result);
	reply[3] = status.record.refreshRequired ? 1 : 0;
	writeSaveBe(reply + 4, status.bootId, 8);
	writeSaveBe(reply + 12, status.record.requestId, 8);
	writeSaveBe(reply + 20, status.record.generation, 4);
	writeSaveBe(reply + 24, status.record.page, 4);
	writeSaveBe(reply + 28, status.record.savedCrc, 4);
	channel->sendResponse(TS_CRC, reply, sizeof(reply));
}

/**
 * Tracked track of [tag:legacy_burn_vs_tracked_save], sent by the rusEFI console: BEGIN rejects RAM
 * which differs from the CRC the client expects, STATUS reports when the flash write finished.
 * Wire format: docs/AI/configuration_storage.md
 */
void TunerStudio::handleTrackedSaveCommand(TsChannelBase* channel, char command, const uint8_t* data, size_t size) {
#if !(EFI_CONFIGURATION_STORAGE) && !EFI_UNIT_TEST
	channel->writeCrcResponse(TS_RESPONSE_UNRECOGNIZED_COMMAND);
	return;
#else
	const bool begin = command == TS_SAVE_BEGIN_V1;
	if (size != (begin ? 28u : 16u)) {
		channel->writeCrcResponse(TS_RESPONSE_UNDERRUN);
		return;
	}
	const uint64_t boot = readSaveBe(data, 8);
	const uint64_t request = readSaveBe(data + 8, 8);
	if (!begin) {
		replyTuneSave(channel, storageTuneSaveStatus(boot, request));
		return;
	}
	const auto previous = static_cast<uint32_t>(readSaveBe(data + 16, 4));
	const auto page = static_cast<uint32_t>(readSaveBe(data + 20, 4));
	const auto expectedCrc = static_cast<uint32_t>(readSaveBe(data + 24, 4));
	auto status = storageBeginTuneSave(boot, request, previous, page, expectedCrc);
	if (!status.record.created) {
		replyTuneSave(channel, status);
		return;
	}
	const auto generation = status.record.generation;
	auto reject = [&](TuneSaveResult reason) {
		storageUpdateTuneSave(generation, TuneSaveState::Failed, reason, expectedCrc);
		replyTuneSave(channel, storageTuneSaveStatus(boot, request));
	};
	if (page != TS_PAGE_SETTINGS && page != TS_PAGE_SECOND_TABLES && page != TS_PAGE_LUA) {
		reject(TuneSaveResult::UnsupportedPage);
		return;
	}
#if EFI_CONFIGURATION_STORAGE && !EFI_UNIT_TEST
	// Do not wait on a legacy flash job's mutex just to acknowledge a new save.
	if (storageIsBusy()) {
		reject(TuneSaveResult::Busy);
		return;
	}
	chibios_rt::MutexLocker lock(tuneSaveMutex);
#endif
	if (channel->settingsBurnPending) {
		reject(TuneSaveResult::Busy);
		return;
	}
	const auto sizeOfPage = getTunerStudioPageSize(page);
	const auto addr = getWorkingPageAddr(channel, page, 0, false);
	if (!addr || !sizeOfPage) {
		reject(TuneSaveResult::UnsupportedPage);
		return;
	}
	if (crc32(addr, sizeOfPage) != expectedCrc) {
		reject(TuneSaveResult::CrcMismatch);
		return;
	}
	if (isLockedFromUser() || needToTriggerTsRefresh() ||
		!(page == TS_PAGE_SETTINGS ? validateConfigOnStartUpOrBurn(true) : validateConfigForSave())) {
		reject(TuneSaveResult::ValidationRejected);
		return;
	}
#if !EFI_UNIT_TEST
	if (page == TS_PAGE_SETTINGS && !hasFirmwareError() && hasRememberedConfiguration) {
		onBurnRequest();
		if (hasFirmwareError()) {
			reject(TuneSaveResult::ValidationRejected);
			return;
		}
	}
#endif
	const uint32_t savedCrc = crc32(addr, sizeOfPage);
	storageUpdateTuneSave(generation, TuneSaveState::Queued, TuneSaveResult::None,
		savedCrc, savedCrc != expectedCrc);
#if EFI_UNIT_TEST
	setNeedToWriteConfiguration();
#else
	StorageItemId id = page == TS_PAGE_SETTINGS ? EFI_SETTINGS_RECORD_ID :
		(page == TS_PAGE_LUA ? EFI_LUA_PAGE_RECORD_ID : EFI_SECOND_TABLES_RECORD_ID);
#if (EFI_STORAGE_INT_FLASH == TRUE) && (EFI_STORAGE_MFS != TRUE) && !EFI_SIMULATOR
	// Every page shares the main erase sector on these boards.
	id = EFI_SETTINGS_RECORD_ID;
#endif
	if (!storageIsIdAvailableForId(id, StorageAccess::StandaloneWrite)) {
		reject(TuneSaveResult::NoStorage);
		return;
	}
	if (!storageRequestTrackedTuneWrite(id)) {
		reject(TuneSaveResult::QueueFull);
		return;
	}
#endif
	replyTuneSave(channel, storageTuneSaveStatus(boot, request));
#endif
}

#if EFI_PROD_CODE || EFI_SIMULATOR || EFI_UNIT_TEST

#if EFI_PROD_CODE || EFI_SIMULATOR
static bool isKnownCommand(char command) {
	return command == TS_HELLO_COMMAND || command == TS_READ_COMMAND || command == TS_READ32_COMMAND || command == TS_OUTPUT_COMMAND
			|| command == TS_OUTPUT_ALL_COMMAND || command == TS_BURN_COMMAND
			|| command == TS_SAVE_BEGIN_V1 || command == TS_SAVE_STATUS_V1
			|| command == TS_CHUNK_WRITE_COMMAND || command == TS_EXECUTE
			|| command == TS_IO_TEST_COMMAND
#if EFI_SIMULATOR
			|| command == TS_SIMULATE_CAN
#endif // EFI_SIMULATOR
#if EFI_TS_SCATTER
			|| command == TS_GET_SCATTERED_GET_COMMAND
#endif
			|| command == TS_SET_LOGGER_SWITCH
			|| command == TS_GET_COMPOSITE_BUFFER_DONE_DIFFERENTLY
			|| command == TS_GET_TEXT
			|| command == TS_CRC_CHECK_COMMAND || command == TS_CRC32_CHECK_COMMAND
			|| command == TS_GET_FIRMWARE_VERSION
			|| command == TS_PERF_TRACE_BEGIN
			|| command == TS_PERF_TRACE_GET_BUFFER
			|| command == TS_GET_CONFIG_ERROR
			|| command == TS_QUERY_BOOTLOADER
			// board-specific binary command, handled by custom_board_ts_binary_command
			|| command == TS_BOARD_COMMAND;
}

#endif // Transport framing is not used by host tests.

/**
 * rusEfi own test command
 */
static void handleTestCommand(TsChannelBase* tsChannel) {
	tsState.testCommandCounter++;
	char testOutputBuffer[64];
	/**
	 * this is NOT a standard TunerStudio command, this is my own
	 * extension of the protocol to simplify troubleshooting
	 */
	tunerStudioDebug(tsChannel, "got T (Test)");
	tsChannel->write((const uint8_t*)QUOTE(SIGNATURE_HASH), sizeof(QUOTE(SIGNATURE_HASH)));

	chsnprintf(testOutputBuffer, sizeof(testOutputBuffer), " %d %d", static_cast<int>(engine->engineState.warnings.lastErrorCode), tsState.testCommandCounter);
	tsChannel->write((const uint8_t*)testOutputBuffer, strlen(testOutputBuffer));

	chsnprintf(testOutputBuffer, sizeof(testOutputBuffer), " uptime=%ds ", (int)getTimeNowS());
	tsChannel->write((const uint8_t*)testOutputBuffer, strlen(testOutputBuffer));

	chsnprintf(testOutputBuffer, sizeof(testOutputBuffer), __DATE__ " %s\r\n", PROTOCOL_TEST_RESPONSE_TAG);
	tsChannel->write((const uint8_t*)testOutputBuffer, strlen(testOutputBuffer));

	if (hasFirmwareError()) {
		const char* error = getCriticalErrorMessage();
		chsnprintf(testOutputBuffer, sizeof(testOutputBuffer), "error=%s\r\n", error);
		tsChannel->write((const uint8_t*)testOutputBuffer, strlen(testOutputBuffer));
	}
	tsChannel->flush();
}

static void handleGetConfigErorr(TsChannelBase* tsChannel) {
	const char* errorMessage = hasFirmwareError() ? getCriticalErrorMessage() : getConfigErrorMessage();
	if (strlen(errorMessage) == 0) {
		// Check for engine's warning code
		errorMessage = engine->engineState.warnings.getWarningMessage();
	}
	tsChannel->sendResponse(TS_CRC, reinterpret_cast<const uint8_t*>(errorMessage), strlen(errorMessage), true);
}

/**
 * this command is part of protocol initialization
 *
 * Query with CRC takes place while re-establishing connection
 * Query without CRC takes place on TunerStudio startup
 */
void TunerStudio::handleQueryCommand(TsChannelBase* tsChannel, ts_response_format_e mode) {
	tsState.queryCommandCounter++;
	const char *signature = getTsSignature();

	tsChannel->sendResponse(mode, (const uint8_t *)signature, strlen(signature) + 1);
}

/**
 * handle non CRC wrapped command
 *
 * @return true if legacy command was processed, false otherwise
 */
bool TunerStudio::handlePlainCommand(TsChannelBase* tsChannel, uint8_t command) {
	// Bail fast if guaranteed not to be a plain command
	if (command == 0) {
		return false;
	} else if (command == TS_HELLO_COMMAND || command == TS_QUERY_COMMAND) {
		// We interpret 'Q' as TS_HELLO_COMMAND, since TS uses hardcoded 'Q' during ECU detection (scan all serial ports)
		efiPrintf("Got naked Query command");
		handleQueryCommand(tsChannel, TS_PLAIN);
		return true;
	} else if (command == TS_TEST_COMMAND || command == 'T') {
		handleTestCommand(tsChannel);
		return true;
	} else if (command == TS_COMMAND_F) {
		/**
		 * http://www.msextra.com/forums/viewtopic.php?f=122&t=48327
		 * Response from TS support: This is an optional command		 *
		 * "The F command is used to find what ini. file needs to be loaded in TunerStudio to match the controller.
		 * If you are able to just make your firmware ignore the command that would work.
		 * Currently on some firmware versions the F command is not used and is just ignored by the firmware as a unknown command."
		 */

		tunerStudioDebug(tsChannel, "not ignoring F");
		tsChannel->write((const uint8_t *)TS_PROTOCOL, strlen(TS_PROTOCOL));
		tsChannel->flush();
		return true;
	} else {
		// This wasn't a valid command
		return false;
	}
}

TunerStudio tsInstance;

#if EFI_PROD_CODE || EFI_SIMULATOR
static int tsProcessOne(TsChannelBase* tsChannel) {
	assertStack("communication", ObdCode::STACK_USAGE_COMMUNICATION, EXPECTED_REMAINING_STACK, -1);
	tsInstance.handlePendingBurnTimeout(tsChannel);

	if (!tsChannel->isReady()) {
		chThdSleepMilliseconds(10);
		return -1;
	}

	tsState.totalCounter++;

	uint8_t firstByte;
	size_t received = tsChannel->readTimeout(&firstByte, 1, TS_COMMUNICATION_TIMEOUT);
#if EFI_SIMULATOR
	logMsg("received %d\r\n", received);
#endif // EFI_SIMULATOR

	if (received != 1) {
		//tunerStudioError("ERROR: no command");
#if EFI_BLUETOOTH_SETUP
		if (tsChannel == getBluetoothChannel()) {
			// no data in a whole second means time to disconnect BT
			// assume there's connection loss and notify the bluetooth init code
			bluetoothSoftwareDisconnectNotify(getBluetoothChannel());
		}
#endif /* EFI_BLUETOOTH_SETUP */
		tsChannel->in_sync = false;
		return -1;
	}

	if (tsInstance.handlePlainCommand(tsChannel, firstByte)) {
		return 0;
	}

	uint8_t secondByte;
	/* second byte should be received within minimal delay */
	received = tsChannel->readTimeout(&secondByte, 1, TS_COMMUNICATION_TIMEOUT_SHORT);
	if (received != 1) {
		tunerStudioError(tsChannel, "TS: ERROR: no second byte");
		tsChannel->in_sync = false;
		return -1;
	}

	uint16_t incomingPacketSize = firstByte << 8 | secondByte;
	size_t expectedSize = incomingPacketSize + TS_PACKET_TAIL_SIZE;

	if ((incomingPacketSize == 0) || (expectedSize > sizeof(tsChannel->scratchBuffer))) {
		if (tsChannel->in_sync) {
			efiPrintf("process_ts: channel=%s invalid size: %d", tsChannel->name, incomingPacketSize);
			tunerStudioError(tsChannel, "process_ts: ERROR: packet size");
			/* send error only if previously we were in sync */
			sendErrorCode(tsChannel, TS_RESPONSE_OUT_OF_RANGE, "invalid size");
		}
		tsChannel->in_sync = false;
		return -1;
	}

	char command;
	if (tsChannel->in_sync) {
		/* we are in sync state, packet size should be correct so lets receive full packet and then check if command is supported
		 * otherwise (if abort reception in middle of packet) it will break synchronization and cause error on next packet */
		received = tsChannel->readTimeout((uint8_t*)(tsChannel->scratchBuffer), expectedSize, TS_COMMUNICATION_TIMEOUT);
		command = tsChannel->scratchBuffer[0];

		if (received != expectedSize) {
			/* print and send error as we were in sync */
			efiPrintf("Got only %d bytes while expecting %d for command 0x%02x", received,
					expectedSize, command);
			tunerStudioError(tsChannel, "ERROR: not enough bytes in stream");
			// MS serial protocol spec: There was a timeout before all data was received. (25ms per character.)
			sendErrorCode(tsChannel, TS_RESPONSE_UNDERRUN, "underrun");
			tsChannel->in_sync = false;
			return -1;
		}

		if (!isKnownCommand(command)) {
			/* print and send error as we were in sync */
			efiPrintf("unexpected command %x", command);
			sendErrorCode(tsChannel, TS_RESPONSE_UNRECOGNIZED_COMMAND, "unknown");
			tsChannel->in_sync = false;
			return -1;
		}
	} else {
		/* receive only command byte to check if it is supported */
		received = tsChannel->readTimeout((uint8_t*)(tsChannel->scratchBuffer), 1, TS_COMMUNICATION_TIMEOUT_SHORT);
		command = tsChannel->scratchBuffer[0];

		if (!isKnownCommand(command)) {
			/* do not report any error as we are not in sync */
			return -1;
		}

		received = tsChannel->readTimeout((uint8_t*)(tsChannel->scratchBuffer) + 1, expectedSize - 1, TS_COMMUNICATION_TIMEOUT);
		if (received != expectedSize - 1) {
			/* do not report any error as we are not in sync */
			return -1;
		}
	}

#if EFI_SIMULATOR
	logMsg("command %c\r\n", command);
#endif

	uint32_t expectedCrc = *(uint32_t*) (tsChannel->scratchBuffer + incomingPacketSize);

	expectedCrc = wireBe32(expectedCrc);

	uint32_t actualCrc = crc32(tsChannel->scratchBuffer, incomingPacketSize);
	if (actualCrc != expectedCrc) {
		/* send error only if previously we were in sync */
		if (tsChannel->in_sync) {
			efiPrintf("TunerStudio: command %c actual CRC %x/expected %x", tsChannel->scratchBuffer[0],
					(unsigned int)actualCrc, (unsigned int)expectedCrc);
			tunerStudioError(tsChannel, "ERROR: CRC issue");
			sendErrorCode(tsChannel, TS_RESPONSE_CRC_FAILURE, "crc_issue");
			tsChannel->in_sync = false;
		}
		return -1;
	}

	/* we were able to receive known command with correct crc and size! */
	tsChannel->in_sync = true;

	int success = tsInstance.handleCrcCommand(tsChannel, tsChannel->scratchBuffer, incomingPacketSize);

	if (!success) {
		efiPrintf("got unexpected TunerStudio command %x:%c", command, command);
		return -1;
	}

	return 0;
}

bool TunerstudioThread::isAnyConsoleActive(void) {
	return (consoleActiveMask != 0);
}

void TunerstudioThread::onDataArrived(int instance, bool valid) {
	if (valid) {
		consoleActiveMask |= (1 << instance);
	} else {
		consoleActiveMask &= ~(1 << instance);
	}
}

RUSEFI_STACK_ROOT(TunerstudioThread, ThreadTask);
void TunerstudioThread::ThreadTask() {
	auto channel = setupChannel();

	// No channel configured for this thread, cancel.
	if (!channel || !channel->isConfigured()) {
		return;
	}

	// get our instance...
	int instance = getInstanceCounter();

	// Until the end of time, process incoming messages.
	while (true) {
		if (tsProcessOne(channel) == 0) {
			onDataArrived(instance, true);
		} else {
			onDataArrived(instance, false);
		}
	}
}

#endif // EFI_PROD_CODE || EFI_SIMULATOR
#endif // Dispatcher helpers also compile in unit tests.
tunerstudio_counters_s tsState;

void tunerStudioError(TsChannelBase* tsChannel, const char *msg) {
	tunerStudioDebug(tsChannel, msg);
	printErrorCounters();
	tsState.errorCounter++;
}

#if EFI_PROD_CODE || EFI_SIMULATOR || EFI_UNIT_TEST

extern CommandHandler console_line_callback;

// see also handleQueryCommand
// see also printVersionForConsole
static void handleGetVersion(TsChannelBase* tsChannel) {
	char versionBuffer[32];
	chsnprintf(versionBuffer, sizeof(versionBuffer), "%s v%d@%u", FRONTEND_TITLE_BAR_NAME, getRusEfiVersion(), static_cast<uint32_t>(SIGNATURE_HASH));
	tsChannel->sendResponse(TS_CRC, (const uint8_t *) versionBuffer, strlen(versionBuffer) + 1);
}

#if EFI_TEXT_LOGGING
static void handleGetText(TsChannelBase* tsChannel) {
	tsState.textCommandCounter++;

	printOverallStatus();
#if EFI_SIMULATOR
	size_t outputSize =
#endif // EFI_SIMULATOR
		loggingSendOutputData(tsChannel);
#if EFI_SIMULATOR
	logMsg("sent [%d]\r\n", outputSize);
#endif // EFI_SIMULATOR
}
#endif // EFI_TEXT_LOGGING

void TunerStudio::handleExecuteCommand(TsChannelBase* tsChannel, char *data, int incomingPacketSize) {
	data[incomingPacketSize] = 0;
	char *trimmed = efiTrim(data);
#if EFI_SIMULATOR
	logMsg("execute [%s]\r\n", trimmed);
#endif // EFI_SIMULATOR
	(console_line_callback)(trimmed);

	tsChannel->writeCrcResponse(TS_RESPONSE_OK);
}

int TunerStudio::handleCrcCommand(TsChannelBase* tsChannel, char *data, int incomingPacketSize) {
	ScopePerf perf(PE::TunerStudioHandleCrcCommand);

	char command = data[0];
	data++;
	if (command == TS_SAVE_BEGIN_V1 || command == TS_SAVE_STATUS_V1) {
		handleTrackedSaveCommand(tsChannel, command, reinterpret_cast<const uint8_t*>(data), incomingPacketSize - 1);
		return true;
	}
	if (storageTuneSaveBusy() && shouldRejectTsCommandDuringSettingsFlash(command, UINT32_MAX)) {
		// RAM reads are checked with their decoded page below.
		if (command != TS_READ_COMMAND && command != TS_READ32_COMMAND) {
			tsChannel->writeCrcResponse(TS_RESPONSE_OVERRUN);
			return true;
		}
	}

	// Use memcpy to safely read potentially unaligned data from the receive buffer.
	// The scratchBuffer is only byte-aligned, and after data++ the pointer is
	// misaligned for 16/32-bit access. Cortex-M7 does not support unaligned
	// access for all instructions (e.g., ldmia), causing a UsageFault.
	// [tag:ts_page_identifier_endianness] data16 page/offset/count are read native-endian; the
	// .ini generator emits pageIdentifier byte strings in controller byte order to match.
	const uint16_t* data16 = reinterpret_cast<uint16_t*>(data);
	uint32_t data32[3];
	if (incomingPacketSize >= 13) {
		// READ32 and CRC32 wire arguments are little-endian, including on PPC.
		for (unsigned i = 0; i < 3; i++) {
			const uint8_t* bytes = reinterpret_cast<const uint8_t*>(data) + 4 * i;
			data32[i] = uint32_t(bytes[0]) | (uint32_t(bytes[1]) << 8)
				| (uint32_t(bytes[2]) << 16) | (uint32_t(bytes[3]) << 24);
		}
	}

#if EFI_UNIT_TEST
	const bool flashBusy = settingsFlashBusyForUnitTest;
#elif defined(EFI_FLASH_SERVICE)
	const bool flashBusy = boardSettingsFlashBusy();
#else
	const bool flashBusy = false;
#endif
	uint32_t readPage = UINT32_MAX;
	if (command == TS_READ_COMMAND && incomingPacketSize >= 7) {
		uint16_t page16;
		memcpy(&page16, data, sizeof(page16));
		readPage = page16;
	} else if (command == TS_READ32_COMMAND && incomingPacketSize >= 13) {
		readPage = data32[0];
	}

	// Only known RAM-backed calibration reads and live telemetry may proceed.
	// Storage reads and mutations must not wait on the flash worker's mutex.
	if ((flashBusy || storageTuneSaveBusy()) && shouldRejectTsCommandDuringSettingsFlash(command, readPage)) {
		tsChannel->writeCrcResponse(TS_RESPONSE_OVERRUN);
		return true;
	}

	// only few commands have page argument, default page is 0
	uint16_t page = 0;
	uint16_t offset = 0;
	uint16_t count = 0;

	// command may not have offset field - keep safe default value
	// not used by .ini at the moment TODO actually use that version of the command in the .ini
	if (incomingPacketSize >= 3) {
		offset = data16[0];
	}
	// command may not have count/size filed - keep safe default value
	if (incomingPacketSize >= 5) {
		count = data16[1];
	}

	switch(command)
	{
	case TS_OUTPUT_COMMAND:
		if (incomingPacketSize == 1) {
			// Read command with no offset and size - read whole livedata
			count = TS_TOTAL_OUTPUT_SIZE;
		}
		cmdOutputChannels(tsChannel, offset, count);
		break;
	case TS_OUTPUT_ALL_COMMAND:
		offset = 0;
		count = TS_TOTAL_OUTPUT_SIZE;
		// TS will not use this command until ochBlockSize is bigger than blockingFactor and prefer ochGetCommand :(
		cmdOutputChannels(tsChannel, offset, count);
		break;
	case TS_GET_SCATTERED_GET_COMMAND:
#if EFI_TS_SCATTER
		handleScatteredReadCommand(tsChannel);
#else
		criticalError("Slow/wireless mode not supported");
#endif // EFI_TS_SCATTER
		break;
	case TS_HELLO_COMMAND:
		handleQueryCommand(tsChannel, TS_CRC);
		break;
	case TS_GET_FIRMWARE_VERSION:
		handleGetVersion(tsChannel);
		break;
#if EFI_TEXT_LOGGING
	case TS_GET_TEXT:
		handleGetText(tsChannel);
		break;
#endif // EFI_TEXT_LOGGING
	case TS_EXECUTE:
		handleExecuteCommand(tsChannel, data, incomingPacketSize - 1);
		break;
	case TS_CHUNK_WRITE_COMMAND:
		handleWriteChunkFrame(tsChannel, data, incomingPacketSize - 1);
		break;
	case TS_CRC_CHECK_COMMAND:
		/* command with page argument */
		page = data16[0];
		offset = data16[1];
		count = data16[2];
		handleCrc32Check(tsChannel, page, offset, count);
		break;
	case TS_CRC32_CHECK_COMMAND:
		if (incomingPacketSize >= 13) {
			uint32_t page32 = data32[0];
			uint32_t offset32 = data32[1];
			uint32_t count32 = data32[2];
			handleCrc32Check(tsChannel, page32, offset32, count32);
		}
		break;
	case TS_BURN_COMMAND:
		/* command with page argument */
		page = data16[0];
		handleBurnCommand(tsChannel, page);
		break;
	case TS_READ_COMMAND:
		/* command with page argument */
		page = data16[0];
		offset = data16[1];
		count = data16[2];
		handlePageReadCommand(tsChannel, page, offset, count);
		break;
	case TS_READ32_COMMAND:
		if (incomingPacketSize >= 13) {
			uint32_t page32 = data32[0];
			uint32_t offset32 = data32[1];
			uint32_t count32 = data32[2];
			handlePageReadCommand(tsChannel, page32, offset32, count32);
		}
		break;
	case TS_TEST_COMMAND:
		[[fallthrough]];
	case 'T':
		handleTestCommand(tsChannel);
		break;
	case TS_GET_CONFIG_ERROR:
		handleGetConfigErorr(tsChannel);
		break;
#if EFI_SIMULATOR
	case TS_SIMULATE_CAN:
		void handleWrapCan(TsChannelBase* tsChannel, char *data, int incomingPacketSize);
		handleWrapCan(tsChannel, data, incomingPacketSize - 1);
		break;
#endif // EFI_SIMULATOR
	case TS_IO_TEST_COMMAND:
#if EFI_SIMULATOR || EFI_PROD_CODE
		//TODO: Why did we process `TS_IO_TEST_COMMAND` only in prod code? I've just turned it on for simulator as well, because
		//	I need test this functionality with simulator as well. We need to review the cases when we really need to turn off
		//	`TS_IO_TEST_COMMAND` processing. Do we really need guards below?
		{
			uint16_t subsystem = wireBe16(data16[0]);
			uint16_t index = wireBe16(data16[1]);

#if EFI_CONFIGURATION_STORAGE
			const bool editsSettings = (subsystem == TS_BENCH_CATEGORY && index == LTFT_APPLY_TO_VE)
				|| (subsystem == TS_X14 && (index == TS_SET_STEPPER_IDLE || index == TS_GRAB_PEDAL_UP
					|| index == TS_GRAB_PEDAL_WOT || index == TS_GRAB_TPS_CLOSED || index == TS_GRAB_TPS_OPEN
					|| index == TS_ESTIMATE_TORQUE_TABLE));
			if (editsSettings) {
				chibios_rt::MutexLocker lock(tuneSaveMutex);
				storageInvalidateValidatedTuneWrite(EFI_SETTINGS_RECORD_ID);
				executeTSCommand(subsystem, index);
				sendOkResponse(tsChannel);
				break;
			}
#endif
			executeTSCommand(subsystem, index);
		}
#endif /* EFI_SIMULATOR || EFI_PROD_CODE */
		sendOkResponse(tsChannel);
		break;
#if EFI_TOOTH_LOGGER
	case TS_SET_LOGGER_SWITCH:
		switch(data[0]) {
		case TS_COMPOSITE_ENABLE:
			EnableToothLogger();
			sendOkResponse(tsChannel);
			break;
		case TS_COMPOSITE_PRI_ENABLE:
			EnableToothLogger(TLmode::PrimaryTooth);
			sendOkResponse(tsChannel);
			break;
		case TS_COMPOSITE_DISABLE:
			DisableToothLogger();
			sendOkResponse(tsChannel);
			break;
		case TS_COMPOSITE_READ:
			{
				auto toothBuffer = GetToothLoggerBufferNonblocking();

				if (toothBuffer) {
					tsChannel->sendResponse(TS_CRC, reinterpret_cast<const uint8_t*>(toothBuffer->buffer), toothBuffer->nextIdx * sizeof(composite_logger_s), true);

					ReturnToothLoggerBuffer(toothBuffer);
				} else {
					// TS asked for a tooth logger buffer, but we don't have one to give it.
					sendErrorCode(tsChannel, TS_RESPONSE_OUT_OF_RANGE, DO_NOT_LOG);
				}
			}
			break;
#ifdef TRIGGER_SCOPE
		case TS_TRIGGER_SCOPE_ENABLE:
			triggerScopeEnable();
			sendOkResponse(tsChannel);
			break;
		case TS_TRIGGER_SCOPE_DISABLE:
			triggerScopeDisable();
			sendOkResponse(tsChannel);
			break;
		case TS_TRIGGER_SCOPE_READ:
			{
				const auto& buffer = triggerScopeGetBuffer();

				if (buffer) {
					tsChannel->sendResponse(TS_CRC, buffer.get<uint8_t>(), buffer.size(), true);
				} else {
					// TS asked for a tooth logger buffer, but we don't have one to give it.
					sendErrorCode(tsChannel, TS_RESPONSE_OUT_OF_RANGE, DO_NOT_LOG);
				}
			}
			break;
#endif // TRIGGER_SCOPE
		default:
			// dunno what that was, send NAK
			return false;
		}
		break;
	case TS_GET_COMPOSITE_BUFFER_DONE_DIFFERENTLY:
		{
			if (EnableToothLoggerIfNotEnabled()) {
				auto toothBuffer = GetToothLoggerBufferNonblocking();

				if (toothBuffer) {
					tsChannel->sendResponse(TS_CRC, reinterpret_cast<const uint8_t*>(toothBuffer->buffer), toothBuffer->nextIdx * sizeof(composite_logger_s), true);

					ReturnToothLoggerBuffer(toothBuffer);
				} else {
					// TS asked for a tooth logger buffer, but we don't have one to give it.
					sendErrorCode(tsChannel, TS_RESPONSE_OUT_OF_RANGE, DO_NOT_LOG);
				}
			} else {
				// TS asked for a tooth logger buffer, but tooth logger is busy
				sendErrorCode(tsChannel, TS_RESPONSE_OUT_OF_RANGE, DO_NOT_LOG);
			}
		}

		break;
#else // EFI_TOOTH_LOGGER
	case TS_GET_COMPOSITE_BUFFER_DONE_DIFFERENTLY:
		sendErrorCode(tsChannel, TS_RESPONSE_OUT_OF_RANGE, DO_NOT_LOG);
		break;
#endif /* EFI_TOOTH_LOGGER */
#if ENABLE_PERF_TRACE
	case TS_PERF_TRACE_BEGIN:
		perfTraceEnable();
		sendOkResponse(tsChannel);
		break;
	case TS_PERF_TRACE_GET_BUFFER:
		{
			auto trace = perfTraceGetBuffer();
			tsChannel->sendResponse(TS_CRC, trace.get<uint8_t>(), trace.size(), true);
		}

		break;
#else
	case TS_PERF_TRACE_BEGIN:
		criticalError("TS_PERF_TRACE not supported");
		break;
	case TS_PERF_TRACE_GET_BUFFER:
		criticalError("TS_PERF_TRACE_GET_BUFFER not supported");
		break;
#endif /* ENABLE_PERF_TRACE */
	case TS_QUERY_BOOTLOADER: {
		uint8_t bldata = TS_QUERY_BOOTLOADER_NONE;
#if EFI_USE_OPENBLT
		bldata = TS_QUERY_BOOTLOADER_OPENBLT;
#endif

		tsChannel->sendResponse(TS_CRC, &bldata, 1, false);
		break;
	}
	default:
		// Give a custom board a chance to handle its own binary command (e.g. SD file
		// transfer). `data` was advanced past the command byte, so it points at the payload
		// and (incomingPacketSize - 1) is the payload length.
		if (get_board_override_result(custom_board_ts_binary_command, false,
				tsChannel, command, reinterpret_cast<uint8_t*>(data), (uint16_t)(incomingPacketSize - 1))) {
			break;
		}
		sendErrorCode(tsChannel, TS_RESPONSE_UNRECOGNIZED_COMMAND, "unknown_command");
static char tsErrorBuff[80];
		chsnprintf(tsErrorBuff, sizeof(tsErrorBuff), "ERROR: ignoring unexpected command %d [%c]", command, command);
		tunerStudioError(tsChannel, tsErrorBuff);
		return false;
	}

	return true;
}

#endif // EFI_PROD_CODE || EFI_SIMULATOR || EFI_UNIT_TEST

bool isTuningVeNow() {
	// When tuning detection is enabled, suspend STFT/LTFT for 20 s after each VE table write.
	const int tuningDetector = engineConfiguration->isTuningDetectorEnabled ? 20 : 0;
	return !calibrationsVeWriteTimer.hasElapsedSec(tuningDetector);
}

#if EFI_UNIT_TEST
// Reset the VE-write timer to its initial "always elapsed" state so that tests do not
// leak state across test cases (EngineTestHelper resets the mock clock to 0 in its
// constructor, which would make a timer reset at T=0 appear freshly reset again).
void resetCalibrationTimerForTest() {
	calibrationsVeWriteTimer.init();
}
#endif

void startTunerStudioConnectivity() {
	// Assert tune & output channel struct sizes
	static_assert(sizeof(persistent_config_s) == TOTAL_CONFIG_SIZE, "TS datapage size mismatch");
	// useful trick if you need to know how far off is the static_assert
	//char (*__kaboom)[sizeof(persistent_config_s)] = 1;
	// another useful trick
	//static_assert(offsetof (engine_configuration_s,HD44780_e) == 700);

	memset(&tsState, 0, sizeof(tsState));

	addConsoleAction("tsinfo", printTsStats);
	addConsoleAction("reset_ts", resetTs);
	addConsoleActionI("set_ts_speed", setTsSpeed);

#if EFI_BLUETOOTH_SETUP
	// module initialization start (it waits for disconnect and then communicates to the module)
	// Usage:   "bluetooth_hc06 <baud> <name> <pincode>"
	// Example: "bluetooth_hc06 38400 rusefi 1234"
	// bluetooth_jdy 115200 alphax 1234
	addConsoleActionSSS("bluetooth_hc05", [](const char *baudRate, const char *name, const char *pinCode) {
		bluetoothStart(BLUETOOTH_HC_05, baudRate, name, pinCode);
	});
	addConsoleActionSSS("bluetooth_hc06", [](const char *baudRate, const char *name, const char *pinCode) {
		bluetoothStart(BLUETOOTH_HC_06, baudRate, name, pinCode);
	});
	addConsoleActionSSS("bluetooth_bk", [](const char *baudRate, const char *name, const char *pinCode) {
		bluetoothStart(BLUETOOTH_BK3231, baudRate, name, pinCode);
	});
	addConsoleActionSSS("bluetooth_jdy", [](const char *baudRate, const char *name, const char *pinCode) {
		bluetoothStart(BLUETOOTH_JDY_3x, baudRate, name, pinCode);
	});
	addConsoleActionSSS("bluetooth_jdy31", [](const char *baudRate, const char *name, const char *pinCode) {
		bluetoothStart(BLUETOOTH_JDY_31, baudRate, name, pinCode);
	});
#endif /* EFI_BLUETOOTH_SETUP */
}

#endif // EFI_TUNER_STUDIO
