/**
 * @file	mpu_util.cpp
 *
 * @date Nov 3, 2023
 * @author Andrey Gusakov, (c) 2023
 */
#include "pch.h"
#include "board_overrides.h"
#include "flash_int.h"

std::optional<setup_custom_board_overrides_type> custom_board_prepareForStandby;

bool mcuCanFlashWhileRunning() {
	// AT32F43x bank-2 programming/erase can stall execution from bank 1.
	return false;
}

/* TODO: fix name! */
void stm32_standby() {
    // Don't get bothered by interrupts
    __disable_irq();

    /* TODO: validate! */
#if 0
    SysTick->CTRL = 0;
    SCB->SCR |= SCB_SCR_SLEEPDEEP_Msk;
    PWR->CR |= PWR_CR_PDDS; // PDDS = use standby mode (not stop mode)
    PWR->CR |= PWR_CR_CSBF; // Clear standby flag
#endif

    // Do anything the board wants to prepare for standby mode - enabling wakeup sources!
    call_board_override(custom_board_prepareForStandby);

    __WFI();
}
