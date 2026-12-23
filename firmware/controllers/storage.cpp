/**
 * @file    storage.cpp
 * @brief   adapter for unify access to MFS and legacy 'internal flash' storage drivers
 *
 * @date Jan 4, 2025
 * @author Andrey Gusakov
 */

#include "pch.h"

#include "storage.h"
#include "extra_flash_pages.h"
#include "flash_main.h"
#include "board_overrides.h"
#include "tracked_save.h"

static TrackedTuneSave trackedTuneSave;

TuneSaveStatus storageTuneSaveStatus(uint64_t nonce, uint64_t request) {
#if EFI_PROD_CODE || EFI_SIMULATOR
	chibios_rt::CriticalSectionLocker lock;
#endif
	return trackedTuneSave.status(nonce, request);
}

TuneSaveStatus storageBeginTuneSave(uint64_t boot, uint64_t request, uint32_t previous, uint32_t page, uint32_t crc) {
#if EFI_PROD_CODE || EFI_SIMULATOR
	chibios_rt::CriticalSectionLocker lock;
#endif
	return trackedTuneSave.begin(boot, request, previous, page, crc);
}

void storageUpdateTuneSave(uint32_t generation, TuneSaveState state, TuneSaveResult result, uint32_t crc, bool refresh) {
#if EFI_PROD_CODE || EFI_SIMULATOR
	chibios_rt::CriticalSectionLocker lock;
#endif
	trackedTuneSave.update(generation, state, result, crc, refresh);
}

bool storageTuneSaveBusy() {
#if EFI_PROD_CODE || EFI_SIMULATOR
	chibios_rt::CriticalSectionLocker lock;
#endif
	return trackedTuneSave.busy();
}

#if EFI_UNIT_TEST
void resetTrackedTuneSaveForUnitTest() { trackedTuneSave = {}; }
#endif

#if EFI_CONFIGURATION_STORAGE
#include "mpu_util.h"
#endif

/* If any setting storage is exist or we are in unit test */
#if EFI_CONFIGURATION_STORAGE || defined(EFI_UNIT_TEST)

bool boardAllowFlashNow() {
  // placeholder, remove Oct 2026
  return true;
}

std::optional<setup_custom_bool_type> custom_board_allowFlashNow;
std::optional<setup_custom_bool_type> custom_board_toothProfileStorageWrite;
std::optional<setup_custom_bool_type> custom_board_toothProfileStorageRead;
std::optional<setup_custom_bool_type> custom_board_vrModelStorageWrite;
std::optional<setup_custom_bool_type> custom_board_vrModelStorageRead;

bool storageAllowWriteID(StorageItemId id)
{
#if (EFI_STORAGE_INT_FLASH == TRUE) || defined(EFI_UNIT_TEST)
	if ((id == EFI_SETTINGS_RECORD_ID) ||
		(id == EFI_SETTINGS_BACKUP_RECORD_ID)) {
		// special case, settings can be stored in internal flash

		// writing internal flash can cause cpu freeze
		// check if HW support flash writing while executing
		if (mcuCanFlashWhileRunning()) {
			return true;
		}

		if (!get_board_override_result(custom_board_allowFlashNow, true)) {
			return false;
		}

#if EFI_SHAFT_POSITION_INPUT
		// MCU does not support write while executing, check if engine is stopped
		if (engine->triggerCentral.directSelfStimulation || engine->rpmCalculator.isStopped()) {
			return true;
		} else {
			// rusEfi usually runs on hardware which halts execution while writing to internal flash, so we
			// postpone writes to until engine is stopped. Writes in case of self-stimulation are fine.
			return false;
		}
#endif // EFI_SHAFT_POSITION_INPUT
	}
#endif // EFI_STORAGE_INT_FLASH

#if EFI_SHAFT_POSITION_INPUT
	// MFS can also live on internal flash: the board gate applies to all IDs,
	// including periodic LTFT writes that may trigger a garbage collection.
	if (!get_board_override_result(custom_board_allowFlashNow, true)) {
		return false;
	}
#endif

	// Other boards retain their existing external-storage behavior.
	return true;
}
#endif // EFI_CONFIGURATION_STORAGE || defined(EFI_UNIT_TEST)

/* If any setting storage is exist */
#if EFI_CONFIGURATION_STORAGE

#if EFI_STORAGE_INT_FLASH == TRUE
#include "storage_flash.h"
#endif

#if EFI_STORAGE_MFS == TRUE
#include "storage_mfs.h"
#endif

#if EFI_STORAGE_SD == TRUE
#include "storage_sd.h"
#endif

#define STORAGE_MANAGER_POLL_INTERVAL_MS	100

static constexpr size_t storagesCount = STORAGE_TOTAL;

static SettingStorageBase *storages[storagesCount];

chibios_rt::Mailbox<msg_t, 16> storageManagerMb;

#define MSG_CMD_WRITE		(0)
// force settings save independently of mcuCanFlashWhileRunning()
#define MSG_CMD_WRITE_NOW	(1)
#define MSG_CMD_READ		(2)
#define MSG_CMD_PING		(3)
#define MSG_CMD_REG			(4)
#define MSG_CMD_UNREG		(5)

#define MSG_CMD_WRITE_VALIDATED_TUNE (6)
#define MSG_CMD_WRITE_TRACKED_TUNE (7)
#define MSG_ID_MASK		0x1f

chibios_rt::Mutex tuneSaveMutex;
// Protected by tuneSaveMutex. A record ID in the mailbox carries no tune bytes.
static uint32_t validatedTuneWrites = 0;
static uint32_t pendingTrackedWrites = 0;
static uint32_t trackedMainCrc;
static uint32_t trackedSecondCrc;
static uint32_t trackedLuaCrc;

static uint32_t extraPageCrc(StorageItemId id) {
	const auto size = getExtraPageSize(id);
	return size ? crc32(getExtraPageAddr(id), size) : 0;
}

static uint32_t getTuneWriteMask(StorageItemId id) {
#if EFI_STORAGE_INT_FLASH == TRUE
	// A full internal-flash write piggybacks both extra pages.
	if (id == EFI_SETTINGS_RECORD_ID) {
		return BIT(id) | BIT(EFI_SECOND_TABLES_RECORD_ID) | BIT(EFI_LUA_PAGE_RECORD_ID);
	}
#endif
	return BIT(id);
}

static bool storageWriteID(uint32_t id) {
	// Do the actual flash write operation for given ID
	if (id == EFI_SETTINGS_RECORD_ID) {
		return writeToFlashNowImpl();
#if EFI_LTFT_CONTROL
	} else if (id == EFI_LTFT_RECORD_ID) {
		// false keeps the request pending so it is retried, see storageTryWriteID()
		return engine->module<LongTermFuelTrim>()->store();
#endif
	} else if (id == EFI_SECOND_TABLES_RECORD_ID) {
		return burnExtraFlashPage(EFI_SECOND_TABLES_RECORD_ID);
	} else if (id == EFI_LUA_PAGE_RECORD_ID) {
		return burnExtraFlashPage(EFI_LUA_PAGE_RECORD_ID);
	} else if (id == EFI_TOOTH_PROFILE_RECORD_ID) {
		return get_board_override_result(custom_board_toothProfileStorageWrite, true);
	} else if (id == EFI_VR_MODEL_RECORD_ID) {
		return get_board_override_result(custom_board_vrModelStorageWrite, true);
	} else {
		efiPrintf("Requested to write unknown record id %ld", id);
		// to clear pending bit
		return true;
	}
	return true;
}

static bool storageReadID(uint32_t id) {
	// Do actual read and call consumers callback

	if (id == EFI_SETTINGS_RECORD_ID) {
		/* TODO */
		return true;
#if EFI_LTFT_CONTROL
	} else if (id == EFI_LTFT_RECORD_ID) {
		engine->module<LongTermFuelTrim>()->load();
		return true;
#endif
	} else if (id == EFI_SECOND_TABLES_RECORD_ID) {
		loadExtraPage(EFI_SECOND_TABLES_RECORD_ID);
		return true;
	} else if (id == EFI_LUA_PAGE_RECORD_ID) {
		loadExtraPage(EFI_LUA_PAGE_RECORD_ID);
		return true;
	} else if (id == EFI_TOOTH_PROFILE_RECORD_ID) {
		return get_board_override_result(custom_board_toothProfileStorageRead, true);
	} else if (id == EFI_VR_MODEL_RECORD_ID) {
		return get_board_override_result(custom_board_vrModelStorageRead, true);
	} else {
		efiPrintf("Requested to read unknown record id %ld", id);
		// to clear pending bit
		return true;
	}
	return true;
}

static const char *storageTypeToName(StorageType type) {
	switch (type) {
	case STORAGE_INT_FLASH:
		return "INT_FLASH";
	case STORAGE_MFS_INT_FLASH:
		return "MFS_INT_FLASH";
	case STORAGE_MFS_EXT_FLASH:
		return "MFS_EXT_FLASH";
	case STORAGE_SD_CARD:
		return "SD_CARD";
	default:
		break;
	}

	return "UNK";
}

#define for_all_storages	SettingStorageBase* storage = nullptr; \
	for (size_t i = 0; i < storagesCount; i++) \
		if ((storage = storages[i]) != nullptr)

// Set before the manager starts. A later asynchronous mount doesn't guarantee
// that loadExtraPages() will see MFS on the next boot.
static bool earlyMfs;

bool storageIsIdAvailableForId(StorageItemId id, StorageAccess access) {
	for_all_storages {
		if (storageSupportsAccess(i, id, access, earlyMfs) && storage->isReady() && storage->isIdSupported(id)) {
			return true;
		}
	}

	return false;
}

StorageStatus storageWrite(StorageItemId id, const uint8_t *ptr, size_t size, StorageAccess access) {
	bool success = false;
	StorageStatus status = StorageStatus::NotSupported;

	for_all_storages {
		if (!storageSupportsAccess(i, id, access, earlyMfs) || !storage->isReady() || !storage->isIdSupported(id)) {
			continue;
		}

		status = storage->store(id, ptr, size);
		if (status == StorageStatus::Ok) {
			success = true;
		}
	}

	return (success ? StorageStatus::Ok : status);
}

StorageStatus storageRead(StorageItemId id, uint8_t *ptr, size_t size) {
	bool success = false;
	StorageStatus status = StorageStatus::NotSupported;

	for_all_storages {
		if ((!storage->isReady()) || (!storage->isIdSupported(id))) {
			continue;
		}

		status = storage->read(id, ptr, size);
		if (status == StorageStatus::Ok) {
			success = true;
		}
	}

	return (success ? StorageStatus::Ok : status);
}

static bool storageManagerSendCmd(uint32_t cmd, uint32_t arg)
{
	msg_t msg = ((cmd & 0xff) << 24) | (arg & 0x00ffffff);
	// Note: we are not sure about caller context and using universal (but not optimal) chSysGetStatusAndLockX()
	chibios_rt::CriticalSectionLocker csl;
	return (storageManagerMb.postI(msg) == MSG_OK);
}

bool storageRequestWriteID(StorageItemId id, bool forced) {
	return storageManagerSendCmd(forced ? MSG_CMD_WRITE_NOW : MSG_CMD_WRITE, (uint32_t)id);
}

bool storageRequestValidatedTuneWrite(StorageItemId id) {
	if (!storageManagerSendCmd(MSG_CMD_WRITE_VALIDATED_TUNE, (uint32_t)id)) {
		return false;
	}
	validatedTuneWrites |= getTuneWriteMask(id);
	return true;
}

// Caller holds tuneSaveMutex. Capture all pages: an internal-flash save can
// persist extra pages as part of the same sector erase, regardless of page ID.
bool storageRequestTrackedTuneWrite(StorageItemId id) {
	trackedMainCrc = crc32(engineConfiguration, sizeof(persistent_config_s));
	trackedSecondCrc = extraPageCrc(EFI_SECOND_TABLES_RECORD_ID);
	trackedLuaCrc = extraPageCrc(EFI_LUA_PAGE_RECORD_ID);
	return storageManagerSendCmd(MSG_CMD_WRITE_TRACKED_TUNE, (uint32_t)id);
}

void storageInvalidateValidatedTuneWrite(StorageItemId id) {
	validatedTuneWrites &= ~BIT(id);
}

bool storageReqestReadID(StorageItemId id) {
	return storageManagerSendCmd(MSG_CMD_READ, (uint32_t)id);
}

bool storageRegisterStorage(StorageType type, SettingStorageBase *storage) {
	if (type >= STORAGE_TOTAL) {
		return false;
	}

	if (storageIsStorageRegistered(type)) {
		/* already registered */
		efiPrintf("Trying to register already exist storage %s", storageTypeToName(type));
		return false;
	}

	storages[type] = storage;
	efiPrintf("Storage %s registered", storageTypeToName(type));

	storageManagerSendCmd(MSG_CMD_PING, 0);

	return true;
}

bool storageUnregisterStorage(StorageType type) {
	if (type >= STORAGE_TOTAL) {
		return false;
	}

	if (!storageIsStorageRegistered(type)) {
		/* already unregistered */
		efiPrintf("Trying to unregister non-exist storage %s", storageTypeToName(type));
		return false;
	}

	storages[type] = nullptr;
	efiPrintf("Storage %s unregistered", storageTypeToName(type));

	return true;
}

bool storageIsStorageRegistered(StorageType type) {
	if (type >= STORAGE_TOTAL) {
		return false;
	}

	return (storages[type] != nullptr);
}

bool storagRequestRegisterStorage(StorageType id)
{
	return storageManagerSendCmd(MSG_CMD_REG, (uint32_t)id);
}

bool storagRequestUnregisterStorage(StorageType id)
{
	return storageManagerSendCmd(MSG_CMD_UNREG, (uint32_t)id);
}

// bitmap of flags per pageId. Reminder that page numbers start from 1, see StorageItemId
static uint32_t pendingWrites = 0;
static uint32_t pendingReads = 0;
static uint32_t pendingTuneValidation = 0;

// A failed LTFT write stays pending and is retried, but not on every poll: a card or flash that
// keeps failing would otherwise be hammered every STORAGE_MANAGER_POLL_INTERVAL_MS and flood the log.
// After STORAGE_WRITE_MAX_ATTEMPTS the LTFT request is dropped with a message, so a dead medium
// cannot keep storageIsBusy() / storageWaitIdle() stuck on that request forever.
#define STORAGE_WRITE_RETRY_MS		5000
#define STORAGE_WRITE_MAX_ATTEMPTS	5
static uint8_t writeFailCount[EFI_STORAGE_TOTAL_ITEMS] = {};
static Timer writeRetryTimer[EFI_STORAGE_TOTAL_ITEMS];

// returns true when the request is finished (written, or given up on) and its pending bit can be cleared
static bool storageTryWriteID(StorageItemId id) {
	// Preserve the existing settings retry behavior: retry without backoff and keep failures pending.
	// In HW CI, self-stimulation permits F407 settings burns even while RPM is nonzero. A 5 s
	// backoff moved retries past HighRevTest's settling period into its assertion window, where
	// flash erase stalls execution and drops RPM to zero (#10186). Validation failures also occur
	// on master; delaying settings retries exposed this timing issue. Limit the new policy to LTFT.
	if (id != EFI_LTFT_RECORD_ID) {
		return storageWriteID(id);
	}

	if (storageWriteID(id)) {
		writeFailCount[id] = 0;
		return true;
	}

	writeFailCount[id]++;
	writeRetryTimer[id].reset();
	if (writeFailCount[id] >= STORAGE_WRITE_MAX_ATTEMPTS) {
		efiPrintf("Storage: giving up on record id %d after %d failed write attempts", (int)id, (int)writeFailCount[id]);
		writeFailCount[id] = 0;
		return true;
	}
	efiPrintf("Storage: write of record id %d failed (attempt %d), retry in %d ms", (int)id, (int)writeFailCount[id], STORAGE_WRITE_RETRY_MS);
	return false;
}

static bool storageWriteBackoffActive(StorageItemId id) {
	return (id == EFI_LTFT_RECORD_ID) && (writeFailCount[id] != 0) && (!writeRetryTimer[id].hasElapsedMs(STORAGE_WRITE_RETRY_MS));
}

static bool tryWriteValidatedTune(StorageItemId id) {
	chibios_rt::MutexLocker lock(tuneSaveMutex);
	if (storageTuneSaveBusy()) return false;
	const auto mask = getTuneWriteMask(id);
	if ((validatedTuneWrites & mask) != mask) {
		efiPrintf("Tune edited after Burn; not saved. Burn again to save the new tune.");
		if (id == EFI_SETTINGS_RECORD_ID) {
			// [tag:settings_write_keeps_failing] no attempt will follow an earlier failure
			resetSettingsWriteFailure();
		}
		return true; // The next Burn must validate the edited tune.
	}
	// Recheck after waiting for the mutex: the engine could have started.
	return storageAllowWriteID(id) && storageTryWriteID(id);
}

static bool tryWriteLegacy(StorageItemId id) {
	if (id == EFI_SETTINGS_RECORD_ID || id == EFI_SETTINGS_BACKUP_RECORD_ID ||
		id == EFI_SECOND_TABLES_RECORD_ID || id == EFI_LUA_PAGE_RECORD_ID) {
		chibios_rt::MutexLocker lock(tuneSaveMutex);
		if (storageTuneSaveBusy()) return false;
		return storageTryWriteID(id);
	}
	return storageTryWriteID(id);
}

static bool tryWriteTrackedTune(StorageItemId id) {
	chibios_rt::MutexLocker lock(tuneSaveMutex);
	const auto record = storageTuneSaveStatus(0, 0).record;
	const bool unchanged = trackedMainCrc == crc32(engineConfiguration, sizeof(persistent_config_s)) &&
		trackedSecondCrc == extraPageCrc(EFI_SECOND_TABLES_RECORD_ID) &&
		trackedLuaCrc == extraPageCrc(EFI_LUA_PAGE_RECORD_ID);
	return runTrackedTuneSave(record, unchanged, storageAllowWriteID(id), [&]() {
		// A tracked request has one physical attempt, unlike legacy retrying writes.
		const bool success = storageWriteID(id);
		if (!success && id == EFI_SETTINGS_RECORD_ID) resetSettingsWriteFailure();
		return success;
	}, [&](TuneSaveState state, TuneSaveResult result, bool refresh) {
		storageUpdateTuneSave(record.generation, state, result, record.savedCrc, refresh);
	});
}

/* in case of MFS or SD card we need more stack */
static constexpr int storageManagerThreadStackSize = STORAGE_MANAGER_THREAD_STACK_SIZE;
static THD_WORKING_AREA(storageManagerThreadStack, storageManagerThreadStackSize);

static void storageManagerThread(void*) {
	chRegSetThreadName("storage manger");

	while (true) {
		msg_t ret;
		msg_t msg;

		// Wait for a request to come in or timeout
		ret = storageManagerMb.fetch(&msg, TIME_MS2I(STORAGE_MANAGER_POLL_INTERVAL_MS));
		if (ret == MSG_OK) {
			uint8_t cmd = (msg >> 24) & 0xff;
			uint32_t id = msg & MSG_ID_MASK;

			switch (cmd) {
			case MSG_CMD_READ:
				pendingReads |= BIT(id);
				break;
			case MSG_CMD_WRITE:
				// Latest request wins when legacy and validated requests share an ID.
				pendingTuneValidation &= ~BIT(id);
				pendingWrites |= BIT(id);
				break;
			case MSG_CMD_WRITE_VALIDATED_TUNE:
				pendingTuneValidation |= BIT(id);
				pendingWrites |= BIT(id);
				break;
			case MSG_CMD_WRITE_TRACKED_TUNE:
				pendingTrackedWrites |= BIT(id);
				pendingWrites |= BIT(id);
				break;
			case MSG_CMD_WRITE_NOW:
				pendingWrites |= BIT(id);
				pendingTuneValidation &= ~BIT(id);
				// skip storageAllowWriteID() check
				if (tryWriteLegacy((StorageItemId)id)) {
					pendingWrites &= ~BIT(id);
				}
				break;
			case MSG_CMD_PING:
				/* nop */
				break;
			case MSG_CMD_REG:
#if EFI_STORAGE_INT_FLASH == TRUE
				if ((StorageType)id == STORAGE_INT_FLASH) {
					initStorageFlash();
				}
#endif // EFI_STORAGE_INT_FLASH
#if EFI_STORAGE_MFS == TRUE
				if ((StorageType)id == STORAGE_MFS_EXT_FLASH) {
					initStorageMfs();
				}
#endif // EFI_STORAGE_MFS
#if EFI_STORAGE_SD == TRUE
				if ((StorageType)id == STORAGE_SD_CARD) {
					initStorageSD();
				}
#endif // EFI_STORAGE_SD
				break;
			case MSG_CMD_UNREG:
				storageUnregisterStorage((StorageType)id);
				break;
			default:
				/* ignore */
				break;
			}
		}

		// check if we can read some of pending IDs...
		for (size_t i = 0; (i < EFI_STORAGE_TOTAL_ITEMS) && pendingReads; i++) {
			if ((pendingReads & BIT(i)) == 0) {
				continue;
			}

			StorageItemId id = (StorageItemId)i;

			if (!storageIsIdAvailableForId(id)) {
				continue;
			}

			if (storageReadID(id)) {
				pendingReads &= ~BIT(id);
			}
		}

		// check if we can write some of pending IDs...
		for (size_t i = 0; (i < EFI_STORAGE_TOTAL_ITEMS) && pendingWrites; i++) {
			if ((pendingWrites & BIT(i)) == 0) {
			  // not for this page
				continue;
			}

			StorageItemId id = (StorageItemId)i;
			if (pendingTrackedWrites & BIT(id)) {
				if (!storageIsIdAvailableForId(id, StorageAccess::StandaloneWrite)) {
					const auto record = storageTuneSaveStatus(0, 0).record;
					storageUpdateTuneSave(record.generation, TuneSaveState::Failed, TuneSaveResult::NoStorage,
						record.savedCrc, record.refreshRequired);
				} else if (!tryWriteTrackedTune(id)) {
					continue;
				}
				pendingTrackedWrites &= ~BIT(id);
				pendingWrites &= ~BIT(id);
				pendingTuneValidation &= ~BIT(id);
				continue;
			}
			if (!storageIsIdAvailableForId(id, StorageAccess::StandaloneWrite)) {
				continue;
			}

			if (!storageAllowWriteID(id)) {
				continue;
			}

			if (storageWriteBackoffActive(id)) {
				// previous attempt failed, wait before hitting the medium again
				continue;
			}

			const bool finished = (pendingTuneValidation & BIT(id)) ? tryWriteValidatedTune(id) : tryWriteLegacy(id);
			if (finished) {
				pendingWrites &= ~BIT(id);
				pendingTuneValidation &= ~BIT(id);
			}
		}
	}
}

RUSEFI_STACK_ROOT_EXPLICIT(storageManagerThread, storageManagerThreadStackSize);

/* misc helpers */
bool getNeedToWriteConfiguration() {
	return (pendingWrites & (BIT(EFI_SETTINGS_RECORD_ID) | BIT(EFI_SECOND_TABLES_RECORD_ID) | BIT(EFI_LUA_PAGE_RECORD_ID))) != 0;
}

bool storageIsBusy() {
	bool requestQueued;
	{
		// a request that was posted but not yet fetched by the manager thread
		// is not reflected in pendingWrites yet
		chibios_rt::CriticalSectionLocker csl;
		requestQueued = storageManagerMb.getUsedCountI() > 0;
	}
	// a pendingWrites bit stays set while storageWriteID() is executing, so
	// this also covers a write that is currently in flight
	return requestQueued || (pendingWrites != 0);
}

bool storageWaitIdle(unsigned int timeoutMs) {
	while (storageIsBusy()) {
		if (timeoutMs < 10) {
			// writes are deferred while the engine is running - give up
			return false;
		}
		chThdSleepMilliseconds(10);
		timeoutMs -= 10;
	}
	return true;
}

void initStorage() {
	bool settingsStorageReady = false;
	// may be unused
	(void)settingsStorageReady;

#if EFI_STORAGE_INT_FLASH == TRUE
	settingsStorageReady = initStorageFlash();
#endif // EFI_STORAGE_INT_FLASH

#if EFI_STORAGE_MFS == TRUE
	if (settingsStorageReady) {
#if EFI_STORAGE_INT_FLASH && !EFI_SIMULATOR
		earlyMfs = storageIsStorageRegistered(STORAGE_MFS_EXT_FLASH);
#endif
		if (!earlyMfs) {
			// Defer slow mounts unless the board already mounted MFS synchronously.
			storagRequestRegisterStorage(STORAGE_MFS_EXT_FLASH);
		}
	} else {
		// Set long timeout to watchdog as this code is called before any thread is started
		// and no one is feeding watchdog
		startWatchdog(WATCHDOG_MFS_START_TIMEOUT_MS);

		initStorageMfs();

		// restart the watchdog with the default timeout
		startWatchdog();
	}
#endif // EFI_STORAGE_MFS

	chThdCreateStatic(storageManagerThreadStack, sizeof(storageManagerThreadStack), PRIO_STORAGE_MANAGER, storageManagerThread, nullptr);
}

#else // !EFI_CONFIGURATION_STORAGE

/* stubs so that reboot paths link on builds without configuration storage */
bool storageIsBusy() {
	return false;
}

bool storageWaitIdle(unsigned int /*timeoutMs*/) {
	return true;
}

#endif // EFI_CONFIGURATION_STORAGE
