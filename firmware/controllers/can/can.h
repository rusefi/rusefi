/**
 * @file	can.h
 *
 * @date Mar 19, 2020
 * @author Matthew Kennedy, (c) 2020
 */

#pragma once

#define HAS_CAN_FRAME (EFI_SIMULATOR || HAL_USE_CAN || EFI_UNIT_TEST)

#if EFI_UNIT_TEST || !EFI_CAN_SUPPORT
#include "can_mocks.h"
#endif // EFI_PROD_CODE

#if !EFI_UNIT_TEST
#include "hal.h"
#endif // EFI_UNIT_TEST

#if EFI_SIMULATOR || EFI_UNIT_TEST
// todo: smarter typedef declaration?
#define TEST_CAN_BUFFER_SIZE 4096
#endif // EFI_SIMULATOR

#include "periodic_thread_controller.h"

// Try to recover CAN after following timeout
#define CAN_RX_TIMEOUT	TIME_MS2I(100)

//can tx periodic task cycle time in frequency, 200hz -> 5ms period
#define CAN_CYCLE_FREQ		(200.0f)
//can tx periodic task cycle time in ms
#define CAN_CYCLE_PERIOD    (CH_CFG_ST_FREQUENCY / CAN_CYCLE_FREQ)

enum class CanInterval : uint16_t {
	None    = 0,
	_5ms    = 1 << 0,
	_10ms   = 1 << 1,
	_20ms   = 1 << 2,
	_50ms   = 1 << 3,
	_100ms  = 1 << 4,
	_200ms  = 1 << 5,
	_250ms  = 1 << 6,
	_500ms  = 1 << 7,
	_1000ms = 1 << 8,
	_MAX_Cycle = _1000ms,
};

void resetCanWriteCycle();

#if EFI_CAN_SUPPORT || EFI_UNIT_TEST
void sendCanVerbose();
#if EFI_ENGINE_CONTROL
void sendCanVerboseTorque();
#endif
#endif

// 11 bit (CAN 2.0A)
#define IS_EXT_RANGE_ID(id) ((id) >= 2048)

class CanListener;
class CanSensorBase;

#if EFI_CAN_SUPPORT
void processCanRxMessage(const size_t busIndex, const CANRxFrame& msg, efitick_t nowNt);
#endif // EFI_CAN_SUPPORT

void registerCanListener(CanListener& listener);
void unregisterCanListener(CanListener& listener);

void registerCanSensor(CanSensorBase& sensor);
// TODO: unregisterCanSensor()?

class CanCycle;

// Only diagnostic polls share a response window. Periodic listeners run on every tick.
class CanRequestScheduler {
public:
	void dispatch(CanListener* head, CanCycle cycle, efitimems_t nowMs);

private:
	CanListener* m_nextPoll = nullptr;
	efitimems_t m_lastPollTime = 0;
	efitimems_t m_pollDelay = 0;
};

#define CAN_WRITE_THREAD_STACK_SIZE 1536

class CanWrite final : public ThreadController<CAN_WRITE_THREAD_STACK_SIZE> {
public:
	CanWrite();
	void PeriodicTask(efitick_t nowNt);
	void ThreadTask() override;

private:
	CanRequestScheduler m_requests;
};

// allow using shorthand CI
using CI = CanInterval;

// logical and/or operators so we can use our enum like an int
constexpr CI operator |(CI lhs, CI rhs) {
    using T = std::underlying_type_t<CI>;
    return static_cast<CI>(static_cast<T>(lhs) | static_cast<T>(rhs));
}

constexpr CI operator &(CI lhs, CI rhs) {
    using T = std::underlying_type_t<CI>;
    return static_cast<CI>(static_cast<T>(lhs) & static_cast<T>(rhs));
}

constexpr CI& operator |=(CI& lhs, CI rhs) {
    lhs = lhs | rhs;
    return lhs;
}

class CanCycle {
public:
	explicit CanCycle(uint32_t cycleCounter200hz)
		: m_cycleFlags(computeFlags(cycleCounter200hz))
	{
	}

	bool isInterval(CanInterval interval) {
		return CanInterval::None != (m_cycleFlags & interval);
	}

private:
	static CanInterval computeFlags(uint32_t cycleCount);

	const CanInterval m_cycleFlags;
};

// We need these helpers because the frame layout is different on STM32H7
#ifdef STM32H7XX
#define CAN_SID(f) ((f).std.SID)
#define CAN_EID(f) ((f).ext.EID)
#define CAN_ISX(f) ((f).common.XTD)
#define CAN_ISRTR(f) ((f).common.RTR)
#else
#define CAN_SID(f) ((f).SID)
#define CAN_EID(f) ((f).EID)
#define CAN_ISX(f) ((f).IDE)
#define CAN_ISRTR(f) ((f).RTR)
#endif

#define CAN_ID(f) (CAN_ISX(f) ? CAN_EID(f) : CAN_SID(f))
