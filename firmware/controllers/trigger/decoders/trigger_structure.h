/**
 * @file	trigger_structure.h
 *
 * rusEFI defines trigger shape programmatically in C code
 * For integration we have exportAllTriggers export
 *
 * @date Dec 22, 2013
 * @author Andrey Belomutskiy, (c) 2012-2020
 */

#pragma once

#include "state_sequence.h"
#include <cstring>

#define FOUR_STROKE_ENGINE_CYCLE 720

#define TRIGGER_GAP_DEVIATION 0.25f
#define TRIGGER_GAP_DEVIATION_LOW (1.0f - TRIGGER_GAP_DEVIATION)
#define TRIGGER_GAP_DEVIATION_HIGH (1.0f + TRIGGER_GAP_DEVIATION)

#if EFI_ENABLE_ASSERTS
inline void assertAngleRange(angle_t& angle, const char* msg, ObdCode code) {
	if (angle > 10000000 || angle < -10000000) {
		// The failing value can overflow int. Preserve the exact float bits, including infinity.
		unsigned bits;
		static_assert(sizeof(bits) == sizeof(angle));
		std::memcpy(&bits, &angle, sizeof(bits));
		firmwareError(code, "angle range %s bits=0x%08X", msg, bits);
		angle = 0;
	}
}
#else
#define assertAngleRange(angle, msg, code) {UNUSED(code);}
#endif

// Shifts angle into the [0..720) range for four stroke and [0..360) for two stroke
// See also wrapVvt
void wrapAngle(angle_t& angle, const char* msg, ObdCode code);

// proper method avoids un-wrapped state of variables
inline angle_t wrapAngleMethod(angle_t param, const char *msg, ObdCode code = ObdCode::OBD_PCM_Processor_Fault) {
	wrapAngle(param, msg, code);
	return param;
}

class TriggerDecoderBase;
class TriggerFormDetails;
class TriggerConfiguration;

#include "sync_edge.h"

#ifndef VVT_TRIGGER_PHASE_MAX_COUNT
#define VVT_TRIGGER_PHASE_MAX_COUNT 32
#endif
static_assert(VVT_TRIGGER_PHASE_MAX_COUNT <= PWM_PHASE_MAX_COUNT, "Cam waveform exceeds the trigger stimulator limit");

template<unsigned Capacity>
struct TriggerWaveformStorage {
	static_assert(Capacity > 0 && Capacity <= UINT16_MAX);
	MultiChannelStateSequenceWithData<Capacity> sequence;
	bool rises[Capacity];
#if EFI_UNIT_TEST
	TriggerWheel wheels[Capacity];
	TriggerValue states[Capacity];
#endif
};

/**
 * @brief Trigger shape has all the fields needed to describe and decode trigger signal.
 * @see TriggerState for trigger decoder state which works based on this trigger shape model
 */
class TriggerWaveform {
protected:
	template<unsigned Capacity>
	explicit TriggerWaveform(TriggerWaveformStorage<Capacity>& storage)
		:
#if EFI_UNIT_TEST
		triggerSignalIndeces(storage.wheels), triggerSignalStates(storage.states),
#endif
		wave(storage.sequence), isRiseEvent(storage.rises), capacity(Capacity) {
		initialize(OM_NONE, SyncEdge::Rise);
	}

public:
	TriggerWaveform(const TriggerWaveform&) = delete;
	TriggerWaveform& operator=(const TriggerWaveform&) = delete;
	void initializeTriggerWaveform(operation_mode_e triggerOperationMode, const trigger_config_s &triggerType, bool isCrankWheel = true);
	void setShapeDefinitionError(bool value);

	/**
	 * Simplest trigger shape does not require any synchronization - for example if there is only
	 * one primary channel tooth each raising (or falling depending on configuration) front would synchronize
	 */
	bool isSynchronizationNeeded;

	/**
	 * trigger meta information: is second wheel mounted on crank shaft ('false') or cam shaft ('true')
	 */
	bool isSecondWheelCam;
	/**
	 * number of consecutive trigger gaps needed to synchronize
	 */
	int gapTrackingLength = 1;
	/**
	 * special case for triggers which do not provide exact TDC location
	 * For example pick-up in distributor with mechanical ignition firing order control.
	 */
	bool shapeWithoutTdc = false;
	/**
	 * this flag tells us if we should ignore events on second input channel
	 * that's the way to ignore noise from the disconnected wire
	 */
	bool needSecondTriggerInput = false;
	/**
	 * true value here means that we do not have a valid trigger configuration
	 */
	bool shapeDefinitionError = false;

	/**
	 * this variable is incremented after each trigger shape redefinition
	 */
	int version = 0;

	/**
	 * Depending on trigger shape, we use between one and three previous gap ranges to detect synchronization.
	 *
	 * Usually second or third gap is not needed, but some crazy triggers like 36-2-2-2 require two consecutive
	 * gaps ratios to sync
	 */

	float synchronizationRatioFrom[GAP_TRACKING_LENGTH];
	float synchronizationRatioTo[GAP_TRACKING_LENGTH];


	/**
	 * used by NoiselessTriggerDecoder (See TriggerCentral::handleShaftSignal())
	 */
	int syncRatioAvg;


	/**
	 * Trigger indexes within trigger cycle are counted from synchronization point, and all
	 * engine processes are defined in angles from TDC.
	 *
	 * That's the angle distance from trigger event #0 and actual engine TDC
	 *
	 * see also globalTriggerAngleOffset
	 */
	angle_t tdcPosition;

	/**
	 * In case of a multi-channel trigger, do we want to sync based on primary channel only?
	 * See also gapBothDirections
	 */
	bool useOnlyPrimaryForSync;

	// Which edge(s) to consider for finding the sync point: rise, fall, or both
	SyncEdge syncEdge;

	// If true, falling edges should be fully ignored on this trigger shape.
	bool useOnlyRisingEdges;

	void calculateExpectedEventCounts();

	size_t getExpectedEventCount(TriggerWheel channelIndex) const;

	/**
	 * This is used for signal validation
	 */
	size_t expectedEventCount[PWM_PHASE_MAX_WAVE_PER_PWM];

#if EFI_UNIT_TEST
	/**
	 * These signals are used for trigger export only
	 */
	TriggerWheel* const triggerSignalIndeces;
	TriggerValue* const triggerSignalStates;
	// see also 'doesTriggerImplyOperationMode'
	// todo: reuse doesTriggerImplyOperationMode instead of separate field only which is only used for metadata anyway?
	bool knownOperationMode = true;
#endif

	/**
	 * wave.phaseCount is total count of shaft events per CAM or CRANK shaft revolution.
	 * TODO this should be migrated to CRANKshaft revolution, this would go together
	 * this variable is public for performance reasons (I want to avoid costs of method if it's not inlined)
	 * but name is supposed to hint at the fact that decoders should not be assigning to it
	 * Please use "getSize()" function to read this value
	 */
	MutableMultiChannelStateSequence& wave;

	bool* const isRiseEvent;

	/**
	 * @param angle (0..1]
	 */
	void addEvent(angle_t angle, TriggerValue const state, TriggerWheel const channelIndex = TriggerWheel::T_PRIMARY);
	/* (0..720] angle range
	 * Deprecated! many usages should be replaced by addEvent360
	 */
	void addEvent720(angle_t angle, TriggerValue const state, TriggerWheel const channelIndex = TriggerWheel::T_PRIMARY);

	/**
	 * this method helps us use real world 360 degrees shape for FOUR_STROKE_CAM_SENSOR and FOUR_STROKE_CRANK_SENSOR
	 */
	void addEvent360(angle_t angle, TriggerValue const state, TriggerWheel const channelIndex = TriggerWheel::T_PRIMARY);

	void addToothRiseFall(angle_t angle, angle_t width = 10, TriggerWheel const channelIndex = TriggerWheel::T_PRIMARY);
	// fun: yet another inconsistency, right?!
	void addToothFallRise(angle_t angle, angle_t width = 10, TriggerWheel const channelIndex = TriggerWheel::T_PRIMARY);

	/**
	 * This version of the method is best when same wheel could be mounted either on crank or cam
	 *
	 * This version of 'addEvent...' family considers the angle duration of operationMode in this trigger.
	 * Angles should be specified in the range [0, CycleDuration).
	 *
	 * Cycle durations for common operation modes:
	 * - FOUR_STROKE_CAM_SENSOR: 720 degrees
	 * - FOUR_STROKE_CRANK_SENSOR: 360 degrees
	 * - FOUR_STROKE_SYMMETRICAL_CRANK_SENSOR: 180 degrees
	 * - FOUR_STROKE_THREE_TIMES_CRANK_SENSOR: 120 degrees
	 * - FOUR_STROKE_SIX_TIMES_CRANK_SENSOR: 60 degrees
	 * - FOUR_STROKE_TWELVE_TIMES_CRANK_SENSOR: 30 degrees
	 *
	 * @param angle Normalized angle within the trigger cycle.
	 */
	void addEventAngle(angle_t angle, TriggerValue const state, TriggerWheel const channelIndex = TriggerWheel::T_PRIMARY);

	/* (0..720] angle range
	 * Deprecated?
	 */
	void addEventClamped(angle_t angle, TriggerValue const state, TriggerWheel const channelIndex, float filterLeft, float filterRight);
	operation_mode_e getWheelOperationMode() const;

	void initialize(operation_mode_e operationMode, SyncEdge syncEdge);
	void setTriggerSynchronizationGap(float syncRatio);
	/**
	 * note that index is in reverse order comparing with chronological order on the documentation images
	 * https://wiki.rusefi.com/All-Supported-Triggers
	 */
	void setTriggerSynchronizationGap3(int index, float syncRatioFrom, float syncRatioTo);
	void setTriggerSynchronizationGap4(int index, float syncRatio) {
	  setTriggerSynchronizationGap3(index, syncRatio * TRIGGER_GAP_DEVIATION_LOW, syncRatio * TRIGGER_GAP_DEVIATION_HIGH);
	}
	void setTriggerSynchronizationGap2(float syncRatioFrom, float syncRatioTo);
	void setSecondTriggerSynchronizationGap(float syncRatio);
	void setSecondTriggerSynchronizationGap2(float syncRatioFrom, float syncRatioTo);
	void setThirdTriggerSynchronizationGap(float syncRatio);
	/**
	 * this one is per CRANKshaft revolution
	 */
	size_t getLength() const;
	size_t getSize() const;

	int getTriggerWaveformSynchPointIndex() const;

	/**
	 * This private method should only be used to prepare the array of pre-calculated values
	 * See eventAngles array
	 */
	angle_t getAngle(int phaseIndex) const;

	angle_t getCycleDuration() const;

	// Returns true if this trigger alone can fully sync the current engine for sequential mode.
	bool needsDisambiguation() const;

	/**
	 * index of synchronization event within TriggerWaveform
	 * See findTriggerZeroEventIndex()
	 */
	int triggerShapeSynchPointIndex;

	void initializeSyncPoint(
			TriggerDecoderBase& state,
			const TriggerConfiguration& triggerConfiguration
		);

	uint16_t findAngleIndex(TriggerFormDetails *details, angle_t angle) const;

	TriggerWheel getWheel(size_t index);

	/**
	 * These angles are in trigger DESCRIPTION coordinates - i.e. the way you add events while declaring trigger shape
	 */
	angle_t getSwitchAngle(int index) const;
private:
	const uint16_t capacity;

	/**
	 * This variable is used to confirm that events are added in the right order.
	 * todo: this variable is probably not needed, could be reimplemented by accessing by index
	 */
	angle_t previousAngle;
	/**
	 * this is part of performance optimization
	 */
	operation_mode_e operationMode;
};

// Construct the owned storage before binding and initializing the waveform.
template<unsigned Capacity>
class StoredTriggerWaveform final : private TriggerWaveformStorage<Capacity>, public TriggerWaveform {
public:
	StoredTriggerWaveform() : TriggerWaveform(static_cast<TriggerWaveformStorage<Capacity>&>(*this)) {}
};

using PrimaryTriggerWaveform = StoredTriggerWaveform<PWM_PHASE_MAX_COUNT>;
using VvtTriggerWaveform = StoredTriggerWaveform<VVT_TRIGGER_PHASE_MAX_COUNT>;

/**
 * Misc values calculated from TriggerWaveform
 */
class TriggerFormDetails {
public:
	void prepareEventAngles(TriggerWaveform *shape);

	// Indexed in engine-cycle coordinates, with the sync edge at zero.
	class EventAngles {
	public:
		angle_t operator[](size_t index) const {
			if (periodCount == 1) {
				return switchAngles[index];
			}
			if (index < phaseCount) {
				return angleInPeriod(index, 0);
			}
			if (index < 2 * phaseCount) {
				return angleInPeriod(index - phaseCount, 1);
			}
			return angleInPeriod(index % phaseCount, index / phaseCount);
		}

	private:
		friend class TriggerFormDetails;
		angle_t angleInPeriod(size_t phase, int period) const {
			const int sourcePeriod = period + periodOffsets[phase];
			// Preserve the order of float operations in getAngle() followed by
			// sync subtraction: findAngleIndex() compares exact edge angles.
			if (sourcePeriod == periodCount) {
				return (switchAngles[phase] - syncAngle) + periodCount * duration;
			}
			const angle_t angle = (sourcePeriod * duration + switchAngles[phase]) - syncAngle;
			return angle < 0 ? 0 : angle; // No previous rise since sync on this channel.
		}

		angle_t switchAngles[PWM_PHASE_MAX_COUNT] = {};
		// Source waveform relative to the requested repetition (-1, 0 or 1).
		int8_t periodOffsets[PWM_PHASE_MAX_COUNT] = {};
		size_t phaseCount = 0;
		int periodCount = 1;
		angle_t duration = 0;
		angle_t syncAngle = 0;
	} eventAngles;
};

void initializeRiseOnlyTrigger(TriggerWaveform *s, float w, const angle_t angles[], size_t count, operation_mode_e mode = FOUR_STROKE_CAM_SENSOR);
void initializeRiseOnlyTrigger(TriggerWaveform *s, const float w[], const angle_t angles[], size_t count, operation_mode_e mode = FOUR_STROKE_CAM_SENSOR);
