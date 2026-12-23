#include <stddef.h>
#include <stdint.h>

#define EFI_CONFIGURATION_STORAGE 0
#include "../../firmware/controllers/storage.h"

// Only a full burn has erased the sector shared by settings and extra pages.
constexpr bool checkExtraPage(StorageItemId id) {
	return storageSupportsAccess(STORAGE_INT_FLASH, id, StorageAccess::Read, true)
		&& storageSupportsAccess(STORAGE_INT_FLASH, id, StorageAccess::FullBurn, true)
		&& !storageSupportsAccess(STORAGE_INT_FLASH, id, StorageAccess::StandaloneWrite, true)
		&& storageSupportsAccess(STORAGE_INT_FLASH, id, StorageAccess::StandaloneWrite, false)
		&& storageSupportsAccess(STORAGE_MFS_EXT_FLASH, id, StorageAccess::StandaloneWrite, true)
		&& storageSupportsAccess(STORAGE_MFS_INT_FLASH, id, StorageAccess::StandaloneWrite, true);
}

static_assert(checkExtraPage(EFI_SECOND_TABLES_RECORD_ID));
static_assert(checkExtraPage(EFI_LUA_PAGE_RECORD_ID));
static_assert(storageSupportsAccess(STORAGE_INT_FLASH, EFI_SETTINGS_RECORD_ID, StorageAccess::StandaloneWrite, true));
static_assert(storageSupportsAccess(STORAGE_INT_FLASH, EFI_SETTINGS_BACKUP_RECORD_ID, StorageAccess::StandaloneWrite, true));

int main() {}
