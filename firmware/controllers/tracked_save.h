#pragma once

#include <array>
#include <cstdint>

// SAVE_BEGIN_V1 / SAVE_STATUS_V1 use explicit big-endian fields, never this ABI.
enum class TuneSaveState : uint8_t { Unknown, Queued, Writing, Saved, Failed, Cancelled };
enum class TuneSaveResult : uint8_t {
	None, CrcMismatch, ValidationRejected, Busy, UnsupportedPage, NoStorage,
	QueueFull, WriteFailed, TuneChanged, UnknownRequest, SessionChanged,
	RequestConflict, StaleGeneration, Deferred
};

struct TuneSaveRecord {
	uint64_t requestId = 0;
	uint32_t generation = 0;
	uint32_t previousGeneration = 0;
	uint32_t page = 0;
	uint32_t expectedCrc = 0;
	uint32_t savedCrc = 0;
	TuneSaveState state = TuneSaveState::Unknown;
	TuneSaveResult result = TuneSaveResult::None;
	bool refreshRequired = false;
	bool created = false; // internal only: duplicate requests must not enqueue work
};

struct TuneSaveStatus {
	uint64_t bootId = 0;
	TuneSaveRecord record;
};

// Callers serialize access. The boot token is seeded by the first discovery's
// nonzero client nonce, then stays immutable until RAM is reset. This works on
// boards without RTC, backup RAM or RNG; a new discovery after reboot seeds a
// fresh token. It is an operation identity, not an authentication mechanism.
class TrackedTuneSave {
public:
	TuneSaveStatus status(uint64_t discoveryNonce, uint64_t requestId) {
		if (!bootId && !requestId && discoveryNonce) bootId = discoveryNonce;
		if (!requestId) return {bootId, latest()};
		if (!bootId || discoveryNonce != bootId)
			return {bootId, rejected(requestId, TuneSaveResult::SessionChanged)};
		for (const auto& record : history) {
			if (record.requestId == requestId) return {bootId, record};
		}
		auto record = rejected(requestId, TuneSaveResult::UnknownRequest);
		return {bootId, record};
	}

	TuneSaveStatus begin(uint64_t boot, uint64_t request, uint32_t previous, uint32_t page, uint32_t crc) {
		if (!bootId || boot != bootId) return {bootId, rejected(request, TuneSaveResult::SessionChanged)};
		if (!request) return {bootId, rejected(request, TuneSaveResult::RequestConflict)};
		for (const auto& record : history) {
			if (record.requestId != request) continue;
			if (record.previousGeneration == previous && record.page == page && record.expectedCrc == crc)
				return {bootId, record};
			return {bootId, rejected(request, TuneSaveResult::RequestConflict)};
		}
		// Even an evicted request cannot run again with its original generation.
		if (previous != generation || generation == UINT32_MAX)
			return {bootId, rejected(request, TuneSaveResult::StaleGeneration)};
		if (busy()) return {bootId, rejected(request, TuneSaveResult::Busy)};
		auto& record = history[generation % history.size()];
		record = {};
		record.requestId = request;
		record.previousGeneration = previous;
		record.generation = ++generation;
		record.page = page;
		record.expectedCrc = crc;
		record.savedCrc = crc;
		record.state = TuneSaveState::Queued;
		auto result = record;
		result.created = true;
		return {bootId, result};
	}

	bool busy() const {
		return latest().state == TuneSaveState::Queued || latest().state == TuneSaveState::Writing;
	}
	TuneSaveRecord latest() const { return generation ? history[(generation - 1) % history.size()] : TuneSaveRecord{}; }
	void update(uint32_t id, TuneSaveState state, TuneSaveResult result, uint32_t crc, bool refresh = false) {
		if (!busy() || id != generation) return;
		auto& record = history[(generation - 1) % history.size()];
		record.state = state;
		record.result = result;
		record.savedCrc = crc;
		record.refreshRequired = refresh;
	}

private:
	TuneSaveRecord rejected(uint64_t request, TuneSaveResult result) const {
		TuneSaveRecord record;
		record.requestId = request;
		record.generation = generation;
		record.state = TuneSaveState::Failed;
		record.result = result;
		return record;
	}
	uint64_t bootId = 0;
	uint32_t generation = 0;
	std::array<TuneSaveRecord, 8> history{};
};

// The storage worker holds the tune mutex throughout this operation, but each
// publication takes only the short status lock. Status remains readable while
// the backend blocks. Kept independent of HAL/storage implementations for tests.
template <typename Write, typename Publish>
bool runTrackedTuneSave(const TuneSaveRecord& record, bool unchanged, bool allowed, Write write, Publish publish) {
	if (record.state != TuneSaveState::Queued) return true;
	if (!unchanged) {
		publish(TuneSaveState::Cancelled, TuneSaveResult::TuneChanged, true);
		return true;
	}
	if (!allowed) {
		publish(TuneSaveState::Queued, TuneSaveResult::Deferred, record.refreshRequired);
		return false;
	}
	publish(TuneSaveState::Writing, TuneSaveResult::None, record.refreshRequired);
	const bool success = write();
	publish(success ? TuneSaveState::Saved : TuneSaveState::Failed,
		success ? TuneSaveResult::None : TuneSaveResult::WriteFailed, record.refreshRequired);
	return true;
}

TuneSaveStatus storageTuneSaveStatus(uint64_t discoveryNonce, uint64_t requestId);
TuneSaveStatus storageBeginTuneSave(uint64_t boot, uint64_t request, uint32_t previous, uint32_t page, uint32_t crc);
void storageUpdateTuneSave(uint32_t generation, TuneSaveState state, TuneSaveResult result, uint32_t crc, bool refresh = false);
bool storageTuneSaveBusy();

#if EFI_UNIT_TEST
void resetTrackedTuneSaveForUnitTest();
#endif
