/**
 * @file    storage.h
 * @brief
 *
 * @date Jan 4, 2025
 * @author Andrey Gusakov
 */

#pragma once

// Storage status
enum class StorageStatus {
	Ok,
	CrcFailed,
	IncompatibleVersion,
	NotSupported,
	// all is well, but we're on a fresh chip with blank memory
	NotFound,
	// SD card is not mounted
	NotAvailable,
	// Write failed
	Failed
};

class SettingStorageBase {
public:
	/* is storage ready? */
	virtual bool isReady() = 0;
	/* does storage able to srore given ID? */
	virtual bool isIdSupported(size_t id) = 0;
	/* store given ID */
	virtual StorageStatus store(size_t id, const uint8_t *ptr, size_t size) = 0;
	/* read given ID */
	virtual StorageStatus read(size_t id, uint8_t *ptr, size_t size) = 0;
	/* format/esare storage */
	virtual StorageStatus format() = 0;
};

enum StorageType {
	STORAGE_INT_FLASH = 0,
	STORAGE_MFS_INT_FLASH = 1,
	STORAGE_MFS_EXT_FLASH = 2,
	STORAGE_SD_CARD = 3,

	STORAGE_TOTAL
};

// IDs used as MFS record ids and internal RusEFI ids
enum StorageItemId {
	/* 0 is reserved due to MFS limitation */
	EFI_SETTINGS_RECORD_ID = 1,
	EFI_SETTINGS_BACKUP_RECORD_ID = 2,
	EFI_LTFT_RECORD_ID = 3,
	EFI_SECOND_TABLES_RECORD_ID = 4,
	EFI_LUA_PAGE_RECORD_ID = 5,
	EFI_TOOTH_PROFILE_RECORD_ID = 6,
	EFI_VR_MODEL_RECORD_ID = 7,

	EFI_STORAGE_TOTAL_ITEMS
};

// exported for unit tests only
bool storageAllowWriteID(StorageItemId id);

enum class StorageAccess { Read, StandaloneWrite, FullBurn };

// Only boards with synchronous MFS startup can rely on it for standalone saves.
constexpr bool storageSupportsAccess(size_t backend, StorageItemId id, StorageAccess access, bool earlyMfs) {
	return !earlyMfs || backend != STORAGE_INT_FLASH || access != StorageAccess::StandaloneWrite ||
		(id != EFI_SECOND_TABLES_RECORD_ID && id != EFI_LUA_PAGE_RECORD_ID);
}

// Read and write in the caller's context.
StorageStatus storageWrite(StorageItemId id, const uint8_t *ptr, size_t size,
	StorageAccess access = StorageAccess::StandaloneWrite);
StorageStatus storageRead(StorageItemId id, uint8_t *ptr, size_t size);

// true if at least one registered storage is ready (e.g. SD card mounted) and supports given ID
bool storageIsIdAvailableForId(StorageItemId id, StorageAccess access = StorageAccess::Read);

// request storage manager to read or write given ID from its own context when storage is ready
bool storageRequestWriteID(StorageItemId id, bool forced);
bool storageReqestReadID(StorageItemId id);

#if EFI_CONFIGURATION_STORAGE && !EFI_UNIT_TEST
// Serialize protocol tune edits with the flash write. Hold this lock when
// enqueueing a validated tune or invalidating it before a protocol edit.
extern chibios_rt::Mutex tuneSaveMutex;
bool storageRequestValidatedTuneWrite(StorageItemId id);
bool storageRequestTrackedTuneWrite(StorageItemId id);
void storageInvalidateValidatedTuneWrite(StorageItemId id);
#endif

bool storageRegisterStorage(StorageType type, SettingStorageBase *storage);
bool storageUnregisterStorage(StorageType type);

bool storageIsStorageRegistered(StorageType type);

// request storage manager to attach or deattach storage from its own context
bool storagRequestRegisterStorage(StorageType id);
bool storagRequestUnregisterStorage(StorageType id);

/**
 * @return true if an persistentState write is pending
 */
bool getNeedToWriteConfiguration();

/**
 * @return true if any storage write is queued or currently executing
 */
bool storageIsBusy();

/**
 * Wait for queued and in-flight storage writes to complete, up to timeoutMs.
 * Note that deferred writes only execute once the engine stops, so this can
 * time out while the engine is running.
 * @return true if storage is idle, false on timeout
 */
bool storageWaitIdle(unsigned int timeoutMs);

// Bound for storageWaitIdle() before a reboot: covers a full double-copy
// settings write plus MFS worst case garbage collection
#define STORAGE_WAIT_IDLE_TIMEOUT_MS 10000

void initStorage();
