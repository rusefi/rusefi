/**
 * binary_mlg_logging.cpp
 *
 * Writes engine state in the MegaLogViewer MLG binary format (version 2).
 * This is the payload generator for SD card logging - the file lifecycle
 * (create/rotate/close, f_expand pre-allocation) lives in
 * firmware/hw_layer/mmc_card.cpp; the simulator uses the same code to write
 * rusefi_simulator_log.mlg. Overview: docs/AI/sd_card_logging.md
 *
 * File layout: one header ("MLVLG", format 02) + one descriptor per logged
 * field, then a stream of fixed-size data records. The field list is the
 * generated log_fields_generated.h.
 *
 * See also BinarySensorLog.java
 * See also mlq_file_format.txt
 *
 * https://www.efianalytics.com/TunerStudio/docs/MLG_Binary_LogFormat_1.0.pdf
 * https://www.efianalytics.com/TunerStudio/docs/MLG_Binary_LogFormat_2.0.pdf
 *
 * for opposite see mlg_reader.cpp
 */

#include "pch.h"

#include "binary_mlg_logging.h"
#include "mlg_field.h"
#include "rtc_helper.h"
#include "tunerstudio.h"
#include "board_lookup.h"

#if EFI_FILE_LOGGING || EFI_UNIT_TEST

#define TIME_PRECISION 1000

#if EFI_PROD_CODE
extern bool main_loop_started;
#endif

// floating number of seconds with millisecond precision
static scaled_channel<uint32_t, TIME_PRECISION> packedTime;

struct SdLoggingRange {
	uint16_t firstId;
	uint16_t count;
};

// The list of logged fields lives in a separate file so it can eventually be tool-generated
// We use angle brackets instead of quotes because for some boards we want to use header different from the one in this
// directory
#include <log_fields_generated.h>

namespace MLG
{

// [tag:sd_logging_profile] Publish on startup/Burn so a sequence of tune writes
// cannot change the schema partway through an upload or an open MLG file.
static_assert(efi::size(fields) == [] {
	size_t count = 0;
	for (const auto& range : sdLoggingRanges) {
		count += range.count;
	}
	return count;
}());

// Each pass over fields starts at Time. IDs can jump backwards between guards.
class SdLoggingIds {
public:
	uint16_t next() {
		const uint16_t id = range->firstId + offset;
		if (++offset == range->count) {
			++range;
			offset = 0;
		}
		return id;
	}

private:
	const SdLoggingRange* range = sdLoggingRanges;
	uint16_t offset = 0;
};

struct Profile {
	uint8_t mask[sizeof(config->sdLoggingFieldMask)] = {};
	bool custom = false;
	bool schemaMismatch = false;

	bool includesNext(SdLoggingIds& ids) const {
		if (!custom) {
			return true;
		}
		const uint16_t id = ids.next();
		return id == UINT16_MAX || (mask[id / 8] & (1u << (id % 8)));
	}
};

static Profile appliedProfile;
static Profile fileProfile;
#if !EFI_UNIT_TEST
static chibios_rt::Mutex profileMutex;
#endif

#if EFI_UNIT_TEST
uint16_t getSdLoggingIdForTest(const char* label) {
	SdLoggingIds ids;
	for (const auto& field : fields) {
		const auto id = ids.next();
		if (strcmp(label, field.getName()) == 0) {
			return id;
		}
	}
	return UINT16_MAX;
}

uint32_t getSdLoggingSchemaId() {
	return sdLoggingSchemaId;
}
#endif

bool sdLoggingSchemaMismatch() {
#if !EFI_UNIT_TEST
	chibios_rt::MutexLocker lock(profileMutex);
#endif
	return appliedProfile.schemaMismatch;
}

void applySdLoggingProfile() {
#if !EFI_UNIT_TEST
	chibios_rt::MutexLocker lock(profileMutex);
#endif
	appliedProfile.schemaMismatch = engineConfiguration->useCustomSdLoggingProfile && config->sdLoggingSchemaId != sdLoggingSchemaId;
	appliedProfile.custom = engineConfiguration->useCustomSdLoggingProfile && !appliedProfile.schemaMismatch;
	memcpy(appliedProfile.mask, config->sdLoggingFieldMask, sizeof(appliedProfile.mask));
}

int getSdCardFieldsCount() {
#if !EFI_UNIT_TEST
	chibios_rt::MutexLocker lock(profileMutex);
#endif
	int count = 0;
	SdLoggingIds ids;
	for (size_t i = 0; i < efi::size(fields); i++) {
		count += appliedProfile.includesNext(ids);
	}
	return count;
}

static uint64_t binaryLogCount = 0;

// MLG file header + one descriptor per field. Must land at file offset zero,
// which is why mmc_card.cpp opens log files with FA_CREATE_ALWAYS (truncate).
static size_t writeFileHeader(Writer& outBuffer, const Profile& profile) {
	size_t writen = 0;
	// Binary header bytes must represent the full 0..255 range, independent of char signedness.
	uint8_t buffer[Types::Header::Size];
	// File format: MLVLG\0
	memcpy(buffer, "MLVLG", 6);

	// Format version = 02
	buffer[6] = 0;
	buffer[7] = 2;

	// MLG v2: Unix seconds at file creation, zero when unknown.
	const uint32_t epoch = getSdCaptureEpoch();
	buffer[8] = epoch >> 24;
	buffer[9] = (epoch >> 16) & 0xff;
	buffer[10] = (epoch >> 8) & 0xff;
	buffer[11] = epoch & 0xff;

	// Info data start
	buffer[12] = 0;
	buffer[13] = 0;
	buffer[14] = 0;
	buffer[15] = 0;

	uint16_t recordLength = 0;
	uint16_t fieldsCount = 0;
	SdLoggingIds lengthIds;
	for (const auto& field : fields) {
		if (profile.includesNext(lengthIds)) {
			fieldsCount++;
			recordLength += field.getSize();
		}
	}
	size_t headerSize = Types::Header::Size + fieldsCount * Types::Field::DescriptorSize;

	// Data begin index: begins immediately after the header
	buffer[16] = (headerSize >> 24) & 0xFF;
	buffer[17] = (headerSize >> 16) & 0xFF;
	buffer[18] = (headerSize >> 8) & 0xFF;
	buffer[19] = headerSize & 0xFF;

	// Record length - length of a single data record: sum size of all fields
	buffer[20] = recordLength >> 8;
	buffer[21] = recordLength & 0xFF;

	// Number of logger fields
	buffer[22] = fieldsCount >> 8;
	buffer[23] = fieldsCount;

	outBuffer.write(reinterpret_cast<const char*>(buffer), Types::Header::Size);
	writen += Types::Header::Size;

	// Write the actual logger fields, offset by header size (24)
	SdLoggingIds headerIds;
	for (const auto& field : fields) {
		if (profile.includesNext(headerIds)) {
			writen += field.writeHeader(outBuffer);
		}
	}

	return writen;
}

static uint8_t blockRollCounter = 0;

// One fixed-size MLG data record: 4-byte prefix (block type 0, rolling counter,
// 16-bit timestamp at 10us resolution), then every field's current value,
// then a 1-byte checksum (plain sum of all payload bytes).
static size_t writeSdBlock(Writer& outBuffer, const Profile& profile, uint8_t& counter) {
#if EFI_UNIT_TEST
	if (engine == nullptr) {
		throw std::runtime_error{"Engine pointer is nullptr in writeSdBlock"};
	}
#endif
	size_t writen = 0;
	static char buffer[16];

	// Offset 0 = Block type, standard data block in this case
	buffer[0] = 0;

	// Offset 1 = rolling counter sequence number
	buffer[1] = counter++;

	// Offset 2, size 2 = Timestamp at 10us resolution
	efitimeus_t nowUs = getTimeNowUs();
	uint16_t timestamp = nowUs / 10;
	buffer[2] = timestamp >> 8;
	buffer[3] = timestamp & 0xFF;

	// TODO: check ret value!
	outBuffer.write(buffer, 4);
	writen += 4;

	// todo: add a log field for SD card period
	// revSdCardLineTime = nowUs;

	packedTime = getTimeNowMs() * 1.0f / TIME_PRECISION;

	uint8_t sum = 0;
	SdLoggingIds ids;
	for (const auto& field : fields) {
		if (!profile.includesNext(ids)) {
			continue;
		}
		size_t entrySize = field.writeData(buffer);

		for (size_t byteIndex = 0; byteIndex < entrySize; byteIndex++) {
			// "CRC" at the end is just the sum of all bytes
			sum += buffer[byteIndex];
		}
		// TODO: check ret value!
		outBuffer.write(buffer, entrySize);
		writen += entrySize;
	}

	buffer[0] = sum;
	// 1 byte checksum footer
	outBuffer.write(buffer, 1);
	writen += 1;

	return writen;
}

// Standalone diagnostic freeze frames always include every channel.
static constexpr Profile fullProfile{};
static uint8_t standaloneCounter = 0;

size_t writeFileHeader(Writer& outBuffer) {
	standaloneCounter = 0;
	return writeFileHeader(outBuffer, fullProfile);
}

size_t writeSdBlock(Writer& outBuffer) {
	return writeSdBlock(outBuffer, fullProfile, standaloneCounter);
}

// Append one "line" to the log: the header on the first call after
// resetFileLogging(), one data record on every later call. Called by the SD
// thread at sdCardLogFrequency Hz (see mlgLogger() in mmc_card.cpp).
size_t writeSdLogLine(Writer& bufferedWriter) {
#if EFI_PROD_CODE
	if (!main_loop_started)
		return 0;
#endif //EFI_PROD_CODE

	if (binaryLogCount == 0) {
		binaryLogCount++;

		{
#if !EFI_UNIT_TEST
			chibios_rt::MutexLocker lock(profileMutex);
#endif
			fileProfile = appliedProfile;
		}
		return writeFileHeader(bufferedWriter, fileProfile);
	} else {
		binaryLogCount++;

		updateTunerStudioState();
		return writeSdBlock(bufferedWriter, fileProfile, blockRollCounter);
	}
}

// Must be called for every new file (including 32Mb rollover) so the next
// writeSdLogLine() emits a fresh header and the rolling counter restarts.
void resetFileLogging() {
	binaryLogCount = 0;
	blockRollCounter = 0;
}

void forEachField(const std::function<void(const Entries::Field&)>& callback) {
	for (size_t i = 0; i < efi::size(fields); i++) {
		callback(fields[i]);
	}
}

} /* namespace MLG */

#endif /* EFI_FILE_LOGGING */
