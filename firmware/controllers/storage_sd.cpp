/**
 * @file    storage_sd.cpp
 * @brief   Storage interface to FatFS
 *
 * @date Jul 16, 2025
 * @author Andrey Gusakov
 */

#include "pch.h"

#include "storage.h"

/* if we use ChibiOS MFS for settings */
#if EFI_STORAGE_SD == TRUE

#if EFI_SUPPORT_FATFS == FALSE
	#error EFI_SUPPORT_FATFS should be enabled for EFI_STORAGE_SD
#endif

#include "ff.h"
#include "mmc_card.h"
#include "mmc_card_util.h"

class SettingStorageSD : public SettingStorageBase {
public:
	bool isReady() override;
	bool isIdSupported(size_t id) override;
	StorageStatus store(size_t id, const uint8_t *ptr, size_t size) override;
	StorageStatus read(size_t id, uint8_t *ptr, size_t size) override;
	StorageStatus format() override;

	SettingStorageSD(FIL *fd) {
		m_fd = fd;
	}

private:
	const char *getIdFileName(size_t id);
	FIL *m_fd;
};

const char *SettingStorageSD::getIdFileName(size_t id) {
	switch (id) {
	case EFI_LTFT_RECORD_ID:
		return "ltft.bin";
#if 0
	case EFI_SECOND_TABLES_RECORD_ID:
		return "second_tables.bin";
	case EFI_LUA_PAGE_RECORD_ID:
		return "lua_script.bin";
#endif
	default:
		return nullptr;
	}
}

bool SettingStorageSD::isReady() {
	return (sdCardGetCurrentMode() == SD_MODE_ECU);
}

bool SettingStorageSD::isIdSupported(size_t id) {
	return (getIdFileName(id) != nullptr);
}

StorageStatus SettingStorageSD::store(size_t id, const uint8_t *ptr, size_t size) {
	const char *fileName = getIdFileName(id);

	if (fileName == nullptr) {
		return StorageStatus::NotSupported;
	}

	FsGuard guard;
	if (!guard.isLocked()) {
		efiPrintf("SD: write: failed to lock FS");
		return StorageStatus::NotAvailable;

	}

	efiPrintf("SD: Writing storage ID %d  %s... %d bytes", id, fileName, size);
	efitick_t startNt = getTimeNowNt();

	/* Create new or truncate file. */
	FRESULT err = f_open(m_fd, fileName, FA_CREATE_ALWAYS | FA_WRITE);
	if (err != FR_OK) {
		printFatFsError("SD: failed to create file", err);
		return StorageStatus::Failed;
	}

	StorageStatus status = StorageStatus::Ok;
	size_t bytesWritten = 0;
	err = f_write(m_fd, ptr, size, &bytesWritten);
	if (err != FR_OK) {
		printFatFsError("SD: failed to write", err);
		status = StorageStatus::Failed;
	}

	if (bytesWritten != size) {
		efiPrintf("SD: failed to write whole file %d != %d", bytesWritten, size);
		status = StorageStatus::Failed;
	}

	// f_close() also does f_sync(): that is where the directory entry and FAT of a freshly
	// created file reach the card, so a failure here means the data is NOT persisted
	err = f_close(m_fd);
	if (err != FR_OK) {
		printFatFsError("SD: failed to close file", err);
		status = StorageStatus::Failed;
	}

	efitick_t endNt = getTimeNowNt();
	int elapsed_Ms = US2MS(NT2US(endNt - startNt));

	efiPrintf("SD: Write %s after %d mS", (status == StorageStatus::Ok) ? "done" : "FAILED", elapsed_Ms);

	return status;
}

StorageStatus SettingStorageSD::read(size_t id, uint8_t *ptr, size_t size) {
	const char *fileName = getIdFileName(id);

	if (fileName == nullptr) {
		return StorageStatus::NotSupported;
	}

	FsGuard guard;
	if (!guard.isLocked()) {
		efiPrintf("SD: read: failed to lock FS");
		return StorageStatus::NotAvailable;

	}

	efiPrintf("SD: Reading storage ID %d %s ... %d bytes", id, fileName, size);

	/* Create new or truncate file. */
	FRESULT err = f_open(m_fd, fileName, FA_READ);
	if (err != FR_OK) {
		printFatFsError("SD: failed to open file", err);
		return StorageStatus::NotFound;
	}

	StorageStatus status = StorageStatus::Ok;
	size_t bytesRead = 0;
	err = f_read(m_fd, ptr, size, &bytesRead);
	if (err != FR_OK) {
		printFatFsError("SD: failed to read", err);
		status = StorageStatus::Failed;
	}

	if (bytesRead != size) {
		efiPrintf("SD: failed to read whole file %d != %d", bytesRead, size);
		status = StorageStatus::Failed;
	}

	f_close(m_fd);

	efiPrintf("SD: Reading done");

	return status;
}

StorageStatus SettingStorageSD::format() {
	/* TODO: actually format sd? */

	return StorageStatus::NotSupported;
}

static NO_CACHE FIL fd;

static SettingStorageSD storageSD(&fd);

bool initStorageSD() {
	return storageRegisterStorage(STORAGE_SD_CARD, &storageSD);
}

bool deinitStorageSD() {
	return storageUnregisterStorage(STORAGE_SD_CARD);
}

#endif //EFI_STORAGE_SD
