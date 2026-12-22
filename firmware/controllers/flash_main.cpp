/**
 * @file    flash_main.cpp
 * @brief	Higher-level logic of saving data into internal flash memory
 *
 *
 * @date Sep 19, 2013
 * @author Andrey Belomutskiy, (c) 2012-2020
 */

#include "pch.h"

#include "flash_main.h"

#if EFI_CONFIGURATION_STORAGE || defined(EFI_UNIT_TEST)
#include "storage.h"

#if defined(EFI_FLASH_SERVICE)
#include "board.h"
// Own the board's flash service for the entire settings transaction. The
// lower-level erase/program guards nest under this owner.
struct SettingsFlashServiceGuard {
    bool ready = boardFlashServiceBegin();
    ~SettingsFlashServiceGuard() {
        if (ready) {
            boardFlashServiceEnd();
        }
    }
};
#endif

// A failed settings write stays pending and is retried by the storage manager thread;
// once retries have kept failing for this long, checkSettingsWriteFailure() escalates to
// configError so the TS user learns their changes are not persisted
static constexpr float SETTINGS_WRITE_FAIL_ALERT_SEC = 10.0f;

// started by the first failed attempt of a streak
static Timer settingsWriteFailTimer;
static bool settingsWriteFailing = false;
// [tag:settings_write_keeps_failing] Latched by a failed attempt, never by elapsed time: the
// storage manager makes no attempts while settings writes are deferred (engine running, see
// storageAllowWriteID()), and none after it drops a request, so time passing since one failure
// does not mean that anything keeps failing (#10711).
static bool settingsWriteKeepsFailing = false;

void trackSettingsWriteResult(bool success) {
	if (success) {
		resetSettingsWriteFailure();
	} else if (!settingsWriteFailing) {
		settingsWriteFailing = true;
		settingsWriteFailTimer.reset();
	} else if (settingsWriteFailTimer.hasElapsedSec(SETTINGS_WRITE_FAIL_ALERT_SEC)) {
		settingsWriteKeepsFailing = true;
	}
}

void resetSettingsWriteFailure() {
	settingsWriteFailing = false;
	settingsWriteKeepsFailing = false;
}

// level-triggered producer evaluated from refreshConfigErrorState(); the auto-clear
// once the condition goes away (e.g. a later retry succeeded) happens there.
// Scope: persistence only, that is "the tune in RAM did not reach flash". A problem with the
// content of the tune is a different condition with its own state and its own producer in
// refreshConfigErrorState(); it does not belong here. Without settings storage there is
// nothing to fail, hence the stub below.
bool checkSettingsWriteFailure() {
	if (settingsWriteKeepsFailing) {
		configError("Settings write keeps failing - your changes are NOT saved to flash");
		return true;
	}
	return false;
}
#else
bool checkSettingsWriteFailure() {
	return false;
}
#endif

/* If any setting storage is exist */
#if EFI_CONFIGURATION_STORAGE

#include "mpu_util.h"
#include "flash_main.h"
#include "eficonsole.h"

#include "flash_int.h"

#if EFI_TUNER_STUDIO
#include "tunerstudio.h"
#endif

#include "extra_flash_pages.h"


#include "runtime_state.h"

#endif // EFI_CONFIGURATION_STORAGE

#if EFI_UNIT_TEST
static int configurationWriteRequestCountForUnitTest;

void resetConfigurationWriteRequestCountForUnitTest() {
	configurationWriteRequestCountForUnitTest = 0;
}

int getConfigurationWriteRequestCountForUnitTest() {
	return configurationWriteRequestCountForUnitTest;
}
#endif

/* If any setting storage is exist */
#if EFI_CONFIGURATION_STORAGE

void writeToFlashNow() {
	efiPrintf("Scheduling FORCED write");

	storageRequestWriteID(EFI_SETTINGS_RECORD_ID, true);
}

void setNeedToWriteConfiguration() {
#if EFI_UNIT_TEST
	configurationWriteRequestCountForUnitTest++;
#else
	efiPrintf("Scheduling write");
	storageRequestWriteID(EFI_SETTINGS_RECORD_ID, false);
#endif
}

bool settingsLtftRequestWriteToFlash() {
	return storageRequestWriteID(EFI_LTFT_RECORD_ID, false);
}

void suspendLinearTimeWatcher() {
  engine->configBurnTimer.reset();
}

/* TODO: extract to persistentState method */
bool writeToFlashNowImpl() {
	// Include primary settings, extra-page storage/GC, and the backup write.
	const efitick_t burnStartNt = getTimeNowNt();
	suspendLinearTimeWatcher();

	// Set up the container
	persistentState.size = sizeof(persistentState);
	persistentState.version = FLASH_DATA_VERSION;
	persistentState.crc = persistentState.getCrc();

#if defined(EFI_FLASH_SERVICE)
	SettingsFlashServiceGuard flashGuard;
	if (!flashGuard.ready) {
		// No flash write has started. Returning false leaves this settings request
		// pending in the storage manager, which retries it on its 100 ms loop.
		// Repeated failures surface through checkSettingsWriteFailure().
		trackSettingsWriteResult(false);
		return false;
	}
#endif

	// Do actual write
	auto result1 = storageWrite(EFI_SETTINGS_RECORD_ID, (uint8_t *)&persistentState, sizeof(persistentState));
	bool extraPagesSaved = true;
#if EFI_STORAGE_INT_FLASH == TRUE
	// The sector was just erased above — write all extra pages into the
	// now-blank shared region. This also applies to hybrid INT_FLASH+MFS
	// builds: the external backend may not be available at runtime.
	if (result1 == StorageStatus::Ok) {
		extraPagesSaved = burnExtraFlashPages();
	}
#endif
	auto result2 = storageWrite(EFI_SETTINGS_BACKUP_RECORD_ID, (uint8_t *)&persistentState, sizeof(persistentState));

	resetMaxValues();

	// Some MCU have no enough flash to store two copies. First one is mandatory.
	bool success = (extraPagesSaved && (result1 == StorageStatus::Ok) &&
			((result2 == StorageStatus::Ok) || (result2 == StorageStatus::NotSupported)));

	trackSettingsWriteResult(success);

	const int burnDurationMs = US2MS(NT2US(getTimeNowNt() - burnStartNt));
	if (burnDurationMs > 5000) {
		efiPrintf("BURN TOOK %dms", burnDurationMs);
	}

	return success;
}

static StorageStatus validatePersistentState() {
	auto flashCrc = persistentState.getCrc();

	if (flashCrc != persistentState.crc) {
		// If the stored crc is all 1s, that probably means the flash is actually blank, not that the crc failed.
		if (persistentState.crc == ((decltype(persistentState.crc))-1)) {
			return StorageStatus::NotFound;
		} else {
			return StorageStatus::CrcFailed;
		}
	} else if (persistentState.version != FLASH_DATA_VERSION || persistentState.size != sizeof(persistentState)) {
		return StorageStatus::IncompatibleVersion;
	} else {
        return StorageStatus::Ok;
    }
}

/**
 * this method could and should be executed before we have any
 * connectivity so no console output here
 *
 * in this method we read first copy of configuration in flash. if that first copy has CRC or other issues we read second copy.
 */
static StorageStatus readConfiguration() {
	auto firstCopy = storageRead(EFI_SETTINGS_RECORD_ID, (uint8_t *)&persistentState, sizeof(persistentState));
	if (firstCopy == StorageStatus::Ok) {
		firstCopy = validatePersistentState();
		if (firstCopy == StorageStatus::Ok) {
			return StorageStatus::Ok;
		}
	}

	auto secondCopy = storageRead(EFI_SETTINGS_BACKUP_RECORD_ID, (uint8_t *)&persistentState, sizeof(persistentState));
	if (secondCopy == StorageStatus::Ok) {
		secondCopy = validatePersistentState();
		if (secondCopy == StorageStatus::Ok) {
			return StorageStatus::Ok;
		}
	}

	return firstCopy;
}

void readFromFlash() {
	StorageStatus result = readConfiguration();

	switch (result) {
		case StorageStatus::CrcFailed:
			warning(ObdCode::CUSTOM_ERR_FLASH_CRC_FAILED, "flash CRC failed");
			efiPrintf("Need to reset flash to default due to CRC mismatch");
			[[fallthrough]];
		case StorageStatus::NotFound:
		case StorageStatus::Failed:
		case StorageStatus::NotSupported:
		default:
			resetConfigurationExt(DEFAULT_ENGINE_TYPE);
			break;
		case StorageStatus::IncompatibleVersion:
			// Preserve engine type from old config
			efiPrintf("Resetting due to version mismatch but preserving engine type [%d]", (int)engineConfiguration->engineType);
			resetConfigurationExt(engineConfiguration->engineType);
			break;
		case StorageStatus::Ok:
			// At this point we know that CRC and version number is what we expect. Safe to assume it's a valid configuration.
			applyNonPersistentConfiguration();
			efiPrintf("Read valid configuration from flash!");
			break;
	}

	// we can only change the state after the CRC check
	engineConfiguration->byFirmwareVersion = getRusEfiVersion();
	engine->preCalculate();
}

static void doWriteConfigurationToFlash() {
	// force settings write to storage
	writeToFlashNow();
}

static void doResetConfiguration() {
	resetConfigurationExt(engineConfiguration->engineType);
}

static void doRewriteConfig() {
	doResetConfiguration();
	// force settings write to storage
	writeToFlashNow();
}

static void doWriteLTFT() {
	if (!settingsLtftRequestWriteToFlash()) {
		efiPrintf("LTFT: failed to queue write request, storage manager mailbox is full");
		return;
	}
	if (storageIsIdAvailableForId(EFI_LTFT_RECORD_ID)) {
		efiPrintf("LTFT: write requested");
	} else {
		// storage manager keeps the request pending until a storage that supports LTFT becomes ready
		efiPrintf("LTFT: no storage ready for LTFT (SD card not mounted / in PC mode?), request stays pending until one is");
	}
}

void initFlash() {
	// Init storage(s) if any
	// Note: may take some time
	initStorage();

	addConsoleAction("readconfig", readFromFlash);
	/**
	 * This would write NOW (you should not be doing this while connected to real engine)
	 */
	addConsoleAction(CMD_WRITECONFIG, doWriteConfigurationToFlash);

	addConsoleAction("ltftwrite", doWriteLTFT);
#if EFI_TUNER_STUDIO
	/**
	 * This would schedule write to flash once the engine is stopped
	 */
	addConsoleAction(CMD_BURNCONFIG, requestBurn);
#endif
	addConsoleAction("resetconfig", doResetConfiguration);
	addConsoleAction("rewriteconfig", doRewriteConfig);
}

#endif /* EFI_CONFIGURATION_STORAGE */

#if EFI_UNIT_TEST && !(EFI_CONFIGURATION_STORAGE)
void setNeedToWriteConfiguration() {
	configurationWriteRequestCountForUnitTest++;
}
#endif
