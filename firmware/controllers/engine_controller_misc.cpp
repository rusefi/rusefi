/*
 * @file engine_controller_misc.cpp
 *
 * @date Mar 22, 2020
 * @author Andrey Belomutskiy, (c) 2012-2020
 */

#include "pch.h"

static uint8_t nextThreadId = 0;
void threadInitHook(void* vtp) {
	// No lock required, this is already under lock
	auto tp = reinterpret_cast<thread_t*>(vtp);
	tp->threadId = ++nextThreadId;
}

#if EFI_CPU_LOAD
namespace {
uint32_t irqStart;
volatile uint32_t irqTotal;
uint32_t idleStart;
uint32_t idleTotal;

// The scheduler holds its lock, so no measured IRQ can update irqTotal here.
uint32_t nonIrqTicks() {
	return getTimeNowLowerNt() - irqTotal;
}
}

void cpuIdleEnter() {
	idleStart = nonIrqTicks();
}

void cpuIdleLeave() {
	idleTotal += nonIrqTicks() - idleStart;
}

void updateCpuLoad() {
	static efitick_t previousTime;
	static uint32_t previousIdle;
	static uint32_t previousIrq;

	// Thread context guarantees that both the idle and IRQ intervals are closed.
	chSysLock();
	const efitick_t now = getTimeNowNt();
	const uint32_t idle = idleTotal;
	const uint32_t irq = irqTotal;
	chSysUnlock();

	const efitick_t elapsed = now - previousTime;
	// Unsigned deltas survive rollover. Rebaseline if an entire wrap was missed.
	if (elapsed > 0 && elapsed <= UINT32_MAX) {
		const uint32_t ticks = static_cast<uint32_t>(elapsed);
		const float percentPerTick = 100.0f / ticks;
		engine->outputChannels.cpuLoad = (ticks - (idle - previousIdle)) * percentPerTick;
		engine->outputChannels.irqLoad = (irq - previousIrq) * percentPerTick;
	}
	previousTime = now;
	previousIdle = idle;
	previousIrq = irq;
}
#endif

void irqEnterHook() {
#if EFI_CPU_LOAD
	// RETTOBASE is set only for the outermost handler. Its duration already
	// includes preempting IRQs, and only that handler writes the counters.
	if (SCB->ICSR & SCB_ICSR_RETTOBASE_Msk) {
		irqStart = getTimeNowLowerNt();
	}
#endif
#if ENABLE_PERF_TRACE
	perfEventBegin(PE::ISR);
#endif
}

void irqExitHook() {
#if ENABLE_PERF_TRACE
	perfEventEnd(PE::ISR);
#endif
#if EFI_CPU_LOAD
	if (SCB->ICSR & SCB_ICSR_RETTOBASE_Msk) {
		irqTotal = irqTotal + (getTimeNowLowerNt() - irqStart);
	}
#endif
}

void contextSwitchHook() {
#if ENABLE_PERF_TRACE
	perfEventInstantGlobal(PE::ContextSwitch);
#endif
}
