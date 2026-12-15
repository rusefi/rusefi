/**
 * @file    storage_flash.cpp
 * @brief   Storage interface to internal MCU flash
 *
 * @date Sep 19, 2013
 * @author Andrey Belomutskiy, (c) 2012-2025
 */

#include "pch.h"

#include "storage.h"
#include "flash_main.h"

#if EFI_STORAGE_INT_FLASH == TRUE

#include "mpu_util.h"
#include "flash_int.h"
#include "extra_flash_pages.h"

// Compute the flash address for an extra page from its sector offset.
// Returns 0 (unsupported) on platforms where piggybacking doesn't work.
static flashaddr_t getExtraPageFlashAddr(StorageItemId id) {
	size_t offset = getExtraPageFlashOffset(id);
	if (offset == 0) {
		return 0;
	}

#if defined(STM32F7XX) && !defined(EFI_FLASH_USE_1500_OF_2MB)
#if (EFI_STORAGE_MFS != TRUE) && (EFI_STORAGE_SD != TRUE)
#error "STM32F7 requires the 2 MB flash layout (include 2mb_flash.mk) or MFS/SD storage for persistent extra pages"
#endif

	// The usual unflagged F7 layout cannot safely piggyback extra pages. MFS or
	// SD stores them instead.
	(void)offset;
	return 0;
#else
	const uintptr_t first = getFlashAddrFirstCopy();
	return first ? (first + offset) : 0;
#endif
}

class SettingStorageFlash : public SettingStorageBase {
public:
	bool isReady() override;
	bool isIdSupported(size_t id) override;
	StorageStatus store(size_t id, const uint8_t *ptr, size_t size) override;
	StorageStatus read(size_t id, uint8_t *ptr, size_t size) override;
	StorageStatus format() override;

private:
	flashaddr_t getIdAddress(size_t id);
};

flashaddr_t SettingStorageFlash::getIdAddress(size_t id) {
	if (id == EFI_SETTINGS_RECORD_ID) {
		return getFlashAddrFirstCopy();
	} else if (id == EFI_SETTINGS_BACKUP_RECORD_ID) {
		return getFlashAddrSecondCopy();
	}

	// Extra pages — address computed from their sector offset
	flashaddr_t extraAddr = getExtraPageFlashAddr(static_cast<StorageItemId>(id));
	if (extraAddr != 0) {
		return extraAddr;
	}

	return 0;
}

bool SettingStorageFlash::isReady() {
	return true;
}

bool SettingStorageFlash::isIdSupported(size_t id) {
	return (getIdAddress(id) != 0);
}

StorageStatus SettingStorageFlash::store(size_t id, const uint8_t *ptr, size_t size) {
	flashaddr_t addr = getIdAddress(id);

	if (addr == 0) {
		return StorageStatus::NotSupported;
	}

	efiPrintf("Flash: Writing storage ID %d  @0x%x... %d bytes", id, addr, size);
	efitick_t startNt = getTimeNowNt();

	// Erasing/programming internal flash can stall execution long enough to trip the
	// linear time check. Settings writes already suspend it in writeToFlashNowImpl(),
	// but other records (LTFT, extra pages) are stored through here directly.
	// problem: this line seems to be useful for single bank flash, probably not needed for some other layouts like dual or external?
	suspendLinearTimeWatcher();

	if (!mcuCanFlashWhileRunning()) {
		// there's no wdgStop() for STM32, so we cannot disable it.
		// we just set a long timeout of 5 secs to wait until flash is done.
		startWatchdog(WATCHDOG_FLASH_TIMEOUT_MS);
	}

	StorageStatus status = StorageStatus::Ok;

	if (getExtraPageFlashOffset(static_cast<StorageItemId>(id)) == 0) {
		const auto err = intFlashErase(addr, size);
		if (FLASH_RETURN_SUCCESS != err) {
			efiPrintf("Flash: failed to erase flash: %d", err);
			if (FLASH_RETURN_LOWVOLTAGEERROR == err) {
				criticalError("Could not save settings. Low voltage detected - please check your USB cable.");
			}
			status = StorageStatus::Failed;
		}
	} else {
		// Extra pages share their sector with the main config. They must only be
		// written immediately after a main config write has erased the sector.
		// If the area is not blank, the caller must trigger a full config burn instead.
	}

	// Always check if area is erased. Even it was JUST erased
	if (status == StorageStatus::Ok) {
		if (!intFlashIsErased(addr, size)) {
			efiPrintf("Flash: flash is not erased");
			status = StorageStatus::Failed;
		}
	}

	if (status == StorageStatus::Ok) {
		const auto err = intFlashWrite(addr, reinterpret_cast<const char*>(ptr), size);
		if (FLASH_RETURN_SUCCESS != err) {
			efiPrintf("Flash: failed to write flash: %d", err);
			if (FLASH_RETURN_LOWVOLTAGEERROR == err) {
				criticalError("Could not save settings. Low voltage detected - please check your USB cable.");
			}
			status = StorageStatus::Failed;
		}
	}

	if (status == StorageStatus::Ok) {
		if (intFlashCompare(addr, reinterpret_cast<const char*>(ptr), size) != TRUE) {
			efiPrintf("Flash: validation failed");
			status = StorageStatus::Failed;
		}
	}

	efitick_t endNt = getTimeNowNt();
	int elapsed_Ms = US2MS(NT2US(endNt - startNt));

	if (!mcuCanFlashWhileRunning()) {
		// restart the watchdog with the default timeout
		startWatchdog();
	}

	efiPrintf("Flash: Write done %s after %d mS",
		(status != StorageStatus::Ok) ? "with error(s)" : "Ok", elapsed_Ms);

	return status;
}

StorageStatus SettingStorageFlash::read(size_t id, uint8_t *ptr, size_t size) {
	flashaddr_t addr = getIdAddress(id);

	if (addr == 0) {
		return StorageStatus::NotSupported;
	}

	if (getExtraPageFlashOffset(static_cast<StorageItemId>(id)) > 0) {
		// If the area is still blank, the extra page has never been saved — signal to use defaults.
		if (intFlashIsErased(addr, size)) {
			return StorageStatus::NotFound;
		}
	}

	efiPrintf("Flash: Reading storage ID %d @0x%x ... %d bytes", id, addr, size);

	intFlashRead(addr, (char *)ptr, size);

	efiPrintf("Flash: Reading done");

	return StorageStatus::Ok;
}

StorageStatus SettingStorageFlash::format() {
	/* TODO: actually erase settings erea(s)? */

	return StorageStatus::NotSupported;
}

static SettingStorageFlash storageFlash;

bool initStorageFlash() {
	return storageRegisterStorage(STORAGE_INT_FLASH, &storageFlash);
}

#endif //EFI_STORAGE_SD
