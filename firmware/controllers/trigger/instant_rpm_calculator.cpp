
#include "pch.h"
#include "arrays_util.h"

/**
 * sensorChartMode
 */
#include "engine_state.h"

#if EFI_UNIT_TEST
extern bool printTriggerDebug;
#endif

#if EFI_SHAFT_POSITION_INPUT

InstantRpmCalculator::InstantRpmCalculator() :
			//https://en.cppreference.com/w/cpp/language/zero_initialization
			timeOfLastEvent()
			, instantRpmValue()
	{
}

// The 90-degree lookback fits in one revolution of a 360-degree crank
// waveform. Shorter symmetrical waveforms may repeat within that lookback.
static size_t rpmHistoryLength(const TriggerWaveform& shape) {
	return shape.getWheelOperationMode() == FOUR_STROKE_CRANK_SENSOR ? shape.getSize() : shape.getLength();
}

void InstantRpmCalculator::movePreSynchTimestamps() {
	// here we take timestamps of events which happened prior to synchronization and place them
	// at appropriate locations
	auto triggerSize = rpmHistoryLength(getTriggerCentral()->triggerShape);

	size_t eventsToCopy = minI(spinningEventIndex, triggerSize);

	size_t firstSrc;
	size_t firstDst;

	if (eventsToCopy >= triggerSize) {
		// Only copy one trigger length worth of events, filling the whole buffer
		firstSrc = spinningEventIndex - triggerSize;
		firstDst = 0;
	} else {
		// There is less than one full cycle, copy to the end of the buffer
		firstSrc = 0;
		firstDst = triggerSize - spinningEventIndex;
	}

	memcpy(timeOfLastEvent + firstDst, spinningEvents + firstSrc, eventsToCopy * sizeof(timeOfLastEvent[0]));
}


void InstantRpmCalculator::offsetIndices(int indexOffset) {
	const size_t historyLength = rpmHistoryLength(getTriggerCentral()->triggerShape);
	rotateArray(timeOfLastEvent, historyLength, indexOffset);
	rotateArray(instantRpmValue, historyLength, indexOffset);
}

float InstantRpmCalculator::calculateInstantRpm(
	TriggerWaveform const & triggerShape, TriggerFormDetails *triggerFormDetails,
	uint32_t current_index, efitick_t nowNt) {

	// It's OK to truncate from 64b to 32b, ARM with single precision FPU uses an expensive
	// software function to convert 64b int -> float, while 32b int -> float is very cheap hardware conversion
	// The difference is guaranteed to be short (it's 90 degrees of engine rotation!), so it won't overflow.
	uint32_t nowNt32 = nowNt;

	// Determine where we currently are in the revolution
	angle_t currentAngle = triggerFormDetails->eventAngles[current_index];
	efiAssert(ObdCode::OBD_PCM_Processor_Fault, !std::isnan(currentAngle), "eventAngles", 0);

	// Hunt for a tooth ~90 degrees ago to compare to the current time
	angle_t previousAngle = currentAngle - 90;
	wrapAngle(previousAngle, "prevAngle", ObdCode::CUSTOM_ERR_TRIGGER_ANGLE_RANGE);
	const size_t prevIndex = triggerShape.findAngleIndex(triggerFormDetails, previousAngle);

	// now let's get precise angle for that event
	angle_t prevIndexAngle = triggerFormDetails->eventAngles[prevIndex];
	// Keep the full indices for angle and range calculations. Timestamp and
	// RPM history on a crank wheel share slots between the two revolutions.
	const size_t phases = triggerShape.getSize();
	const bool crank = triggerShape.getWheelOperationMode() == FOUR_STROKE_CRANK_SENSOR;
	const size_t currentSlot = crank && current_index >= phases ? current_index - phases : current_index;
	const size_t previousSlot = crank && prevIndex >= phases ? prevIndex - phases : prevIndex;
	assertIsInBoundsWithResult(currentSlot, timeOfLastEvent, "calc timeOfLastEvent", 0);
	assertIsInBoundsWithResult(previousSlot, timeOfLastEvent, "previous timeOfLastEvent", 0);
	// Sparse wheels can select the same physical slot one revolution ago.
	const auto time90ago = timeOfLastEvent[previousSlot];
	timeOfLastEvent[currentSlot] = nowNt32;
	angle_t angleDiff = currentAngle - prevIndexAngle;

	// Wrap the angle in to the correct range (ie, could be -630 when we want +90)
	wrapAngle(angleDiff, "angleDiff", ObdCode::CUSTOM_ERR_6561);

	// On a single-event engine cycle, measuring the same logical event twice
	// spans the whole cycle. A shared physical slot alone does not imply this.
	if (prevIndex == current_index) {
		angleDiff = getEngineState()->engineCycle;
	}

	// No previous timestamp, instant RPM isn't ready yet
	if (time90ago == 0) {
		return prevInstantRpmValue;
	}

	uint32_t time = nowNt32 - time90ago;

	// just for safety, avoid divide-by-0
	if (time == 0) {
		return prevInstantRpmValue;
	}

	float instantRpm = (60000000.0f / 360 * US_TO_NT_MULTIPLIER) * angleDiff / time;
	const float previousRpm = prevIndex == current_index ? instantRpm : instantRpmValue[previousSlot];
	instantRpmValue[currentSlot] = instantRpm;

	// This fixes early RPM instability based on incomplete data
	if (instantRpm < RPM_LOW_THRESHOLD) {
		return prevInstantRpmValue;
	}

	prevInstantRpmValue = instantRpm;

	// Track min/max within the engine cycle; publish the range once per cycle.
	// An index at or below the previous one means the trigger wrapped: a new engine cycle started.
	// '<=' also covers single-tooth triggers where every event lands on the same index.
	if (current_index <= m_lastRangeIndex) {
		m_rpmRangeLastCycle = m_cycleMinRpm > 0 ? m_cycleMaxRpm - m_cycleMinRpm : 0;
		m_cycleMinRpm = m_cycleMaxRpm = instantRpm;
	} else {
		m_cycleMinRpm = m_cycleMinRpm == 0 ? instantRpm : std::min(m_cycleMinRpm, instantRpm);
		m_cycleMaxRpm = std::max(m_cycleMaxRpm, instantRpm);
	}
	m_lastRangeIndex = current_index;

	m_instantRpmRatio = instantRpm / previousRpm;

	return instantRpm;
}

void InstantRpmCalculator::setLastEventTimeForInstantRpm(efitick_t nowNt) {
	// here we remember tooth timestamps which happen prior to synchronization
	if (spinningEventIndex >= efi::size(spinningEvents)) {
		// too many events while trying to find synchronization point
		// todo: better implementation would be to shift here or use cyclic buffer so that we keep last
		// 'PRE_SYNC_EVENTS' events
		return;
	}

	uint32_t nowNt32 = nowNt;
	spinningEvents[spinningEventIndex] = nowNt32;

	// If we are using only rising edges, we never write in to the odd-index slots that
	// would be used by falling edges
	// TODO: don't reach across to trigger central to get this info
	spinningEventIndex += getTriggerCentral()->triggerShape.useOnlyRisingEdges ? 2 : 1;
}

void InstantRpmCalculator::updateInstantRpm(
		uint32_t current_index,
		TriggerWaveform const & triggerShape, TriggerFormDetails *triggerFormDetails,
		uint32_t index, efitick_t nowNt) {
	UNUSED(current_index);

	m_instantRpm = calculateInstantRpm(triggerShape, triggerFormDetails, index,
					   nowNt);
#if EFI_UNIT_TEST
	if (printTriggerDebug) {
		printf("instantRpm = %f\n", m_instantRpm);
	}
#endif

}

#endif // EFI_SHAFT_POSITION_INPUT
