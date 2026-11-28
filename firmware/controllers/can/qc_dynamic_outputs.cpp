/**
 * @file qc_dynamic_outputs.cpp
 *
 * HW QC outputs list built at run time from the console, as an alternative to
 * the hard-coded per-board OUTPUTS[] array behind custom_board_getMetaOutputs.
 *
 * The hard-coded list stays in effect until the first qc_outputs_add. From then
 * on getBoardMetaOutputs() and the two counts report this list, so the stim rig
 * and qc_output address the dynamic ordinals. DC outputs are not affected.
 *
 *   qc_outputs_add <pin>         append an output, e.g. qc_outputs_add PD3
 *   qc_outputs_low_side <count>  first <count> outputs are low side, others high side
 *   qc_outputs_reset             back to the hard-coded list
 *   qc_outputs                   print the list in effect
 */

#include "pch.h"

#include "qc_dynamic_outputs.h"

static Gpio dynamicOutputs[QC_DYNAMIC_OUTPUTS_MAX];
static int dynamicCount = 0;
// negative: not set, every dynamic output is low side
static int dynamicLowSideCount = -1;
static bool dynamicActive = false;

bool qcDynamicOutputsActive() {
	return dynamicActive;
}

int qcDynamicOutputsCount() {
	return dynamicCount;
}

int qcDynamicLowSideOutputsCount() {
	if (dynamicLowSideCount < 0 || dynamicLowSideCount > dynamicCount) {
		return dynamicCount;
	}
	return dynamicLowSideCount;
}

Gpio* qcDynamicOutputs() {
	return dynamicOutputs;
}

bool qcDynamicOutputsAdd(Gpio pin) {
	if (dynamicCount >= QC_DYNAMIC_OUTPUTS_MAX) {
		return false;
	}
	// readers run on the CAN thread: publish the element before the count
	dynamicOutputs[dynamicCount] = pin;
	dynamicCount = dynamicCount + 1;
	dynamicActive = true;
	return true;
}

bool qcDynamicOutputsSetLowSideCount(int count) {
	if (count < 0 || count > dynamicCount) {
		return false;
	}
	dynamicLowSideCount = count;
	return true;
}

void qcDynamicOutputsReset() {
	dynamicActive = false;
	dynamicCount = 0;
	dynamicLowSideCount = -1;
}

#if EFI_PROD_CODE
static void printQcOutputs() {
	int count = getBoardMetaOutputsCount();
	int lowSideCount = getBoardMetaLowSideOutputsCount();
	Gpio* outputs = getBoardMetaOutputs();
	efiPrintf("QC outputs: %s, count=%d lowSide=%d", dynamicActive ? "dynamic" : "hard-coded", count, lowSideCount);
	for (int i = 0; outputs != nullptr && i < count; i++) {
		efiPrintf(" %d: %s %s side", i, hwPortname(outputs[i]), i < lowSideCount ? "low" : "high");
	}
}
#endif // EFI_PROD_CODE

void initQcDynamicOutputs() {
#if EFI_PROD_CODE
	addConsoleActionS("qc_outputs_add", [](const char *pinName) {
		Gpio pin = parseBrainPin(pinName);
		if (pin == Gpio::Invalid || !isBrainPinValid(pin)) {
			efiPrintf("qc_outputs_add: invalid pin [%s]", pinName);
			return;
		}
		if (!qcDynamicOutputsAdd(pin)) {
			efiPrintf("qc_outputs_add: list is full, %d outputs", QC_DYNAMIC_OUTPUTS_MAX);
			return;
		}
		printQcOutputs();
	});

	addConsoleActionI("qc_outputs_low_side", [](int count) {
		if (!qcDynamicOutputsSetLowSideCount(count)) {
			efiPrintf("qc_outputs_low_side: %d out of range, %d dynamic outputs", count, qcDynamicOutputsCount());
			return;
		}
		printQcOutputs();
	});

	addConsoleAction("qc_outputs_reset", []() {
		qcDynamicOutputsReset();
		printQcOutputs();
	});

	addConsoleAction("qc_outputs", printQcOutputs);
#endif // EFI_PROD_CODE
}
