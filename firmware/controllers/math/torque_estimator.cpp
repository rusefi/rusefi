/**
 * @file torque_estimator.cpp
 * @brief Engine torque estimation table builder.
 *
 * Populates the estimated-torque curve used for reporting and torque-based features
 * by deriving relative torque across the RPM range from the engine's load/airflow model.
 */

#include "pch.h"
#include "second_tables.h"
#include "torque_estimator.h"

float getIndicatedTorque(float map, float rpm) {
  const page4_s* page4 = secondTablesGetState();
  return interpolate3d(
      page4->torqueTable,
      page4->torqueLoadBins, map,
      page4->torqueRpmBins, rpm);
}

float getCurrentIndicatedTorque() {
  const auto map = Sensor::get(SensorType::Map);
  const auto rpm = Sensor::get(SensorType::Rpm);
  if (!map || !rpm || !(map.Value > 0) || !(rpm.Value > 0)) {
    return 0;
  }

  return getIndicatedTorque(map.Value, rpm.Value);
}

float getTorqueLoss(float rpm, float clt) {
  const float warmLoss = interpolate2d(rpm, config->torqueLossRpmBins, config->torqueLossValues);
  const float coldAdder = interpolate2d(clt, config->coldFrictionCltBins, config->coldFrictionLossAdder);
  return warmLoss + coldAdder;
}

float getSparkEfficiencyForRetard(float retard) {
  const auto& degrees = config->targetSparkEfficiencyRetard;
  const auto& percent = config->targetSparkEfficiencyBins;
  // Retard decreases as efficiency increases. Locate the segment while
  // checking that the entire curve has a unique inverse.
  int segment = 1;
  for (int i = 1; i < SPARK_EFFICIENCY_CURVE_SIZE; ++i) {
    if (degrees[i] >= degrees[i - 1] || percent[i] <= percent[i - 1]) {
      return NAN;
    }
    if (retard < degrees[i - 1]) {
      segment = i;
    }
  }

  return interpolateClamped(degrees[segment], percent[segment],
                            degrees[segment - 1], percent[segment - 1], retard) / 100.0f;
}

void estimateTorqueTable() {
  page4_s* page4 = secondTablesGetState();
  // Older tunes can have empty axes even with a valid page 4 CRC.
  ensureTorqueTableAxes(*page4);

  for (int rpmIndex = 0;rpmIndex<TORQUE_CURVE_RPM_SIZE;rpmIndex++) {
    for (int loadIndex = 0;loadIndex<TORQUE_CURVE_SIZE;loadIndex++) {
      float rpmValue = page4->torqueRpmBins[rpmIndex];
      float mapValue = page4->torqueLoadBins[loadIndex];

      percent_t veValue = interpolate3d(
            			config->veTable,
            			config->veLoadBins, mapValue,
            			config->veRpmBins, rpmValue
            		);
      float estimated = engineConfiguration->referenceTorqueForGenerator
       * veValue / engineConfiguration->referenceVeForGenerator
       * mapValue / engineConfiguration->referenceMapForGenerator;

      page4->torqueTable[loadIndex][rpmIndex] = estimated;
      if (loadIndex == 0 && rpmIndex == 0) {
        efiPrintf("estimateTorqueTable [%f] %f", veValue, estimated);
      }

    }
  }

}
