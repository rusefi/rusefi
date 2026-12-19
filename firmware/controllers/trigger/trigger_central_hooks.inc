// Shared fallback bodies. Include in the Windows caller or the ELF defaults TU.
PUBLIC_API_WEAK __attribute__((noinline)) void boardTriggerCallback(efitick_t timestamp, float currentPhase) {
	UNUSED(timestamp);
	UNUSED(currentPhase);
}

// remove in July 2027
void boardRawTriggerEdge(int, bool, efitick_t) {}
