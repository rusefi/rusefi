// Keep the weak boardTriggerCallback default separate from its caller on ELF
// so LTO can resolve a strong board definition. The Windows caller includes
// the same fallback locally for COFF weak external resolution.
#include "pch.h"

#include "trigger_central.h"

#if !IS_WINDOWS_COMPILER
#include "trigger_central_hooks.inc"
#endif

#include "trigger_decoder_hooks.inc"
