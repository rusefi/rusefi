/**
 * @file qc_dynamic_outputs.h
 */

#pragma once

#define QC_DYNAMIC_OUTPUTS_MAX 8

// false until a console command builds a dynamic list: the board's hard-coded
// HW QC outputs (custom_board_getMetaOutputs) stay in effect.
bool qcDynamicOutputsActive();
int qcDynamicOutputsCount();
int qcDynamicLowSideOutputsCount();
Gpio* qcDynamicOutputs();

// Append one output and switch to the dynamic list. False once the list is full.
bool qcDynamicOutputsAdd(Gpio pin);
// Outputs [0, count) are low side, the rest high side. False if out of range.
bool qcDynamicOutputsSetLowSideCount(int count);
// Back to the board's hard-coded list.
void qcDynamicOutputsReset();

void initQcDynamicOutputs();
