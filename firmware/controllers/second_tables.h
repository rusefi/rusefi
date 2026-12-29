// file second_tables.h

#pragma once

#include "page_4_generated.h"

page4_s* secondTablesGetState();

void loadSecondTables();

// Copy primary tables and initialize the torque axes.
void secondTablesSetDefaults();

// Restore only invalid torque axes, preserving custom RPM and MAP ranges.
void ensureTorqueTableAxes(page4_s& page);

// Returns true if the in-RAM container has a valid version + CRC.
bool secondTablesIsValid();

// TunerStudio interface — returns the raw page4_s data (no container wrapper).
void* secondTablesGetTsPage();
size_t secondTablesGetTsPageSize();

// Storage interface — returns the CRC-wrapped container for persistence.
// Call secondTablesPrepareForStorage() first to compute the CRC before writes.
void secondTablesPrepareForStorage();
uint8_t* secondTablesGetStoragePtr();
size_t secondTablesGetStorageSize();
