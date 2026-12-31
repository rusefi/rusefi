/**
 * @file torque_estimator.cpp
 * @brief Engine torque estimation and base torque table generation.
 */

#include "pch.h"
#include "second_tables.h"
#include "torque_estimator.h"

#if EFI_ENGINE_CONTROL && EFI_TORQUE_ESTIMATOR
TorqueEstimator::TorqueEstimator() {
  reset();
}

void TorqueEstimator::setDefaultConfiguration() {
  engineConfiguration->enableTorqueEstimator = true;
}

void TorqueEstimator::onEngineStop() {
  reset();
}

void TorqueEstimator::reset() {
  indicatedTorque = 0;
  adjustedTorque = NAN;
  mechanicalTorqueLoss = NAN;
  minimumAvailableTorque = NAN;
  maximumAvailableTorque = NAN;
  maximumTorqueMap = NAN;
  maximumTorqueExtrapolated = false;
  driverDemandPercent = NAN;
  sparkEfficiency = NAN;
  cutEfficiency = 1.0f;
}

bool TorqueEstimator::updateBeforeIgnition(float rpm) {
  if (!engineConfiguration->enableTorqueEstimator) {
    reset();
    cutEfficiency = NAN;
    return false;
  }

  indicatedTorque = calcCurrentIndicatedTorque(rpm);
  // A missing MAP reading does not prevent estimating mechanical loss.
  mechanicalTorqueLoss = NAN;
  const auto clt = Sensor::get(SensorType::Clt);
  if (rpm > 0 && clt) {
    const float loss = calcTorqueLoss(rpm, clt.Value);
    // Each curve can span the whole unsigned 0.1 Nm signal range.
    if (loss >= 0 && loss <= 6553.5f) {
      mechanicalTorqueLoss = loss;
    }
  }

  minimumAvailableTorque = rpm > 0 && ensureArrayIsAscending("Minimum torque", config->minimumTorqueRpmBins, false)
      ? interpolate2d(rpm, config->minimumTorqueRpmBins, config->minimumTorqueValues) : NAN;
  updateMaximumTorque(rpm);

  const auto driver = Sensor::get(SensorType::DriverThrottleIntent);
  driverDemandPercent = rpm > 0 && driver ? clampF(0, driver.Value, 100) : NAN;
  return true;
}

static float fullLoadMap(float rpm) {
#if EFI_BOOST_CONTROL
  if (engineConfiguration->isBoostControlEnabled && engineConfiguration->boostType == CLOSED_LOOP) {
    // Use the calibrated absolute target at full demand, independent of the current pedal.
    return interpolate3d(config->boostTableClosedLoop, config->boostClosedLoopLoadBins, 100,
                         config->boostRpmBins, rpm);
  }
#endif
  return engineConfiguration->referenceMapForGenerator;
}

void TorqueEstimator::updateMaximumTorque(float rpm) {
  maximumAvailableTorque = NAN;
  maximumTorqueExtrapolated = false;
  maximumTorqueMap = rpm > 0 ? fullLoadMap(rpm) : NAN;
  if (!(maximumTorqueMap > 0) || !std::isfinite(maximumTorqueMap) || !(mechanicalTorqueLoss >= 0)) {
    return;
  }

  const auto& page = *secondTablesGetState();
  const auto& bins = page.torqueLoadBins;
  if (!ensureArrayIsAscending("Torque MAP", bins, false)) {
    return;
  }

  constexpr size_t last = TORQUE_CURVE_SIZE - 1;
  float fullLoad;
  if (maximumTorqueMap < bins[0] || maximumTorqueMap > bins[last]) {
    // Extend only the MAP axis. Both edge rows still clamp RPM to the calibrated range.
    const size_t row = maximumTorqueMap < bins[0] ? 0 : last - 1;
    const float lower = interpolate2d(rpm, page.torqueRpmBins, page.torqueTable[row]);
    const float upper = interpolate2d(rpm, page.torqueRpmBins, page.torqueTable[row + 1]);
    fullLoad = interpolateMsg("Maximum torque", bins[row], lower, bins[row + 1], upper, maximumTorqueMap);
    maximumTorqueExtrapolated = true;
  } else {
    fullLoad = getIndicatedTorque(maximumTorqueMap, rpm);
  }

  if (fullLoad > 0) {
    // Keep an extrapolated result within the BASE12 maximum torque range.
    maximumAvailableTorque = clampF(0, fullLoad - mechanicalTorqueLoss, 2550);
  }
}

float TorqueEstimator::calcCurrentIndicatedTorque(float rpm) {
  const float map = Sensor::getOrZero(SensorType::Map);
  return rpm > 0 && map > 0 ? getIndicatedTorque(map, rpm) : 0;
}

float TorqueEstimator::calcTorqueLoss(float rpm, float clt) {
  const float warmLoss = interpolate2d(rpm, config->torqueLossRpmBins, config->torqueLossValues);
  const float coldAdder = interpolate2d(clt, config->coldFrictionCltBins, config->coldFrictionLossAdder);
  return warmLoss + coldAdder;
}

void TorqueEstimator::updateAdjustedTorque(float meanSparkEfficiency, float cutFractionRemaining) {
  sparkEfficiency = meanSparkEfficiency;
  cutEfficiency = cutFractionRemaining;
  adjustedTorque = NAN;
  if (indicatedTorque > 0 && mechanicalTorqueLoss >= 0
      && sparkEfficiency >= 0 && sparkEfficiency <= 1 && cutEfficiency >= 0 && cutEfficiency <= 1) {
    // Mechanical friction remains even when no cylinders are firing.
    adjustedTorque = indicatedTorque * sparkEfficiency * cutEfficiency - mechanicalTorqueLoss;
  }
}

float TorqueEstimator::getSparkEfficiencyForRetard(float retard) {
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

#endif // EFI_ENGINE_CONTROL && EFI_TORQUE_ESTIMATOR

// Lua and the table generator can use the calibration without the running estimator.
float TorqueEstimator::getIndicatedTorque(float map, float rpm) {
  const page4_s* page4 = secondTablesGetState();
  return interpolate3d(
      page4->torqueTable,
      page4->torqueLoadBins, map,
      page4->torqueRpmBins, rpm);
}

void TorqueEstimator::estimateTorqueTable() {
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
