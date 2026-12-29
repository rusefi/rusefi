#pragma once

#include "ignition_state_generated.h"

struct IgnitionReference {
	// Selected/blended running table before any spark corrections.
	angle_t tableAdvance = NAN;
	bool allowShiftRetard = false;
};

class IgnitionState : public ignition_state_s {
public:
	void updateDwell(float rpm, bool isCranking);
	void updateAdvanceCorrections(float engineLoad);

  floatms_t getDwell() const;
  angle_t getWrappedAdvance(float rpm, float engineLoad, IgnitionReference* reference = nullptr);
  angle_t getTrailingSparkAngle(const float rpm, const float engineLoad);
	angle_t getSparkHardwareLatencyCorrection();

	static angle_t getInterpolatedIgnitionAngle(float rpm, float ignitionLoad);
	static angle_t getInterpolatedIgnitionTrim(size_t cylinderNumber, float rpm, float ignitionLoad);

private:
  angle_t getAdvance(float rpm, float engineLoad, IgnitionReference* reference);
	floatms_t getSparkDwell(float rpm, bool isCranking);
};
