#pragma once

#include "engine_module.h"
#include "torque_estimator_state_generated.h"

class TorqueEstimator : public torque_estimator_state_s, public EngineModule {
public:
  using interface_t = TorqueEstimator;

  TorqueEstimator();
  void setDefaultConfiguration() override;
  void onEngineStop() override;

  // Shift reduction needs indicated torque and mechanical loss before timing.
  bool updateBeforeIgnition(float rpm);
  // Treat fuel and spark cuts as 100% efficient until their effect is modeled.
  void updateAdjustedTorque(float meanSparkEfficiency, float cutFractionRemaining = 1.0f);

  // Zero if the engine is stopped, a sensor is unavailable or the table has no torque.
  static float calcCurrentIndicatedTorque(float rpm);

  // Total mechanical torque loss in Nm at the given RPM and coolant temperature (degrees C).
  static float calcTorqueLoss(float rpm, float clt);

  // Inverse of the target spark efficiency curve, as a fraction of indicated torque.
  static float getSparkEfficiencyForRetard(float retard);

  // Interpolate page 4 torque in Nm from MAP (kPa) and RPM, clamping to the table edges.
  static float getIndicatedTorque(float map, float rpm);
  static void estimateTorqueTable();

private:
  void reset();
  void updateMaximumTorque(float rpm);
};
