#pragma once

void estimateTorqueTable();

/**
 * Interpolate indicated torque in Nm from the configured page 4 table.
 * torqueLoadBins must contain MAP in kPa; torqueRpmBins contain RPM.
 * Inputs outside the axes use the nearest table edge.
 */
float getIndicatedTorque(float map, float rpm);

// Zero if the engine is stopped, a sensor is unavailable or the table has no torque.
float getCurrentIndicatedTorque();

// Total mechanical torque loss in Nm at the given RPM and coolant temperature (degrees C).
float getTorqueLoss(float rpm, float clt);

// Inverse of the target spark efficiency curve, as a fraction of indicated torque.
float getSparkEfficiencyForRetard(float retard);
