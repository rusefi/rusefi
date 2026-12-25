/**
 * @file	trigger_input_exti.cpp
 * @brief	Position sensor hardware layer - PAL version
 *
 * see digital_input_icu.cp
 *
 * @date Dec 30, 2012
 * @author Andrey Belomutskiy, (c) 2012-2021
 */

#include "pch.h"

#if EFI_SHAFT_POSITION_INPUT && (HAL_TRIGGER_USE_PAL || EFI_UNIT_TEST)

#include "trigger_input.h"
#include "digital_input_exti.h"
#include "board_overrides.h"

#if EFI_UNIT_TEST
#include "exti_host_adapter.h"
#include "io_pins.h"
#define EFI_EXTI_HAS_CAPTURED_STATE
static bool efiExtiReadPin(brain_pin_e pin) {
	return efiReadPin(pin);
}
#elif (PAL_USE_CALLBACKS == FALSE)
	#error "PAL_USE_CALLBACKS should be enabled to use HAL_TRIGGER_USE_PAL"
#endif

#ifndef EFI_EXTI_HAS_CAPTURED_STATE
static ioline_t shaftLines[TRIGGER_INPUT_PIN_COUNT];
static ioline_t camLines[CAM_INPUTS_COUNT];
#endif

template<bool IsShaft, TriggerInputEdge Edge>
static void triggerCallback(void *arg, efitick_t stamp) {
	const int index = static_cast<int>(reinterpret_cast<uintptr_t>(arg));
	// Single-edge interrupts already identify the polarity. The pulse may
	// have ended by the time we service the interrupt.
	bool rise = Edge == TriggerInputEdge::Rising;
	if constexpr (Edge == TriggerInputEdge::Both) {
#ifdef EFI_EXTI_HAS_CAPTURED_STATE
		rise = efiExtiReadPin(IsShaft ? engineConfiguration->triggerInputPins[index] : engineConfiguration->camInputs[index]);
#else
		rise = palReadLine(IsShaft ? shaftLines[index] : camLines[index]) == PAL_HIGH;
#endif
	}

	if constexpr (IsShaft) {
		hwHandleShaftSignal(index, rise, stamp);
	} else {
		hwHandleVvtCamSignal(rise, stamp, index);
	}
}

template<TriggerInputEdge Edge>
static int enableTrigger(const char *msg, brain_pin_e pin, int index, bool isTriggerShaft) {
	constexpr uint32_t mode = Edge == TriggerInputEdge::Both ? PAL_EVENT_MODE_BOTH_EDGES :
		Edge == TriggerInputEdge::Rising ? PAL_EVENT_MODE_RISING_EDGE : PAL_EVENT_MODE_FALLING_EDGE;
	return efiExtiEnablePin(msg, pin, mode,
		isTriggerShaft ? triggerCallback<true, Edge> : triggerCallback<false, Edge>,
		reinterpret_cast<void *>(static_cast<uintptr_t>(index)));
}

/*==========================================================================*/
/* Exported functions.														*/
/*==========================================================================*/

TriggerInputEdge getPrimaryTriggerInputEdge() {
	if (!get_board_override_result(custom_board_useOneFrontCrank, false)) {
		return TriggerInputEdge::Both;
	}

	return engineConfiguration->invertPrimaryTriggerSignal ? TriggerInputEdge::Falling : TriggerInputEdge::Rising;
}

int extiTriggerTurnOnInputPin(const char *msg, int index, bool isTriggerShaft) {
	const auto edge = isTriggerShaft && index == 0
		? getPrimaryTriggerInputEdge() : TriggerInputEdge::Both;
	return extiTriggerTurnOnInputPin(msg, index, isTriggerShaft, edge);
}

int extiTriggerTurnOnInputPin(const char *msg, int index, bool isTriggerShaft, TriggerInputEdge edge) {
	brain_pin_e brainPin = isTriggerShaft ? engineConfiguration->triggerInputPins[index] : engineConfiguration->camInputs[index];

	efiPrintf("extiTriggerTurnOnInputPin %s %s", msg, hwPortname(brainPin));

	switch (edge) {
	case TriggerInputEdge::Rising:
		return enableTrigger<TriggerInputEdge::Rising>(msg, brainPin, index, isTriggerShaft);
	case TriggerInputEdge::Falling:
		return enableTrigger<TriggerInputEdge::Falling>(msg, brainPin, index, isTriggerShaft);
	case TriggerInputEdge::Both:
#ifndef EFI_EXTI_HAS_CAPTURED_STATE
		// Initialize the line before enabling interrupts.
		(isTriggerShaft ? shaftLines[index] : camLines[index]) =
			PAL_LINE(getHwPort("trg", brainPin), getHwPin("trg", brainPin));
#endif
		return enableTrigger<TriggerInputEdge::Both>(msg, brainPin, index, isTriggerShaft);
	}
	return -1;
}

void extiTriggerTurnOffInputPin(brain_pin_e brainPin) {
	efiExtiDisablePin(brainPin);
}

#endif /* (EFI_SHAFT_POSITION_INPUT && (HAL_TRIGGER_USE_PAL || EFI_UNIT_TEST)) */
