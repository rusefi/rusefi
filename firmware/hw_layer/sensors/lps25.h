/**
 * @file        lps25.h
 * @brief       Driver for the ST LPS22HB, LPS22HH and LPS25HB pressure sensor
 *
 * @date February 6, 2020
 * @author Matthew Kennedy, (c) 2020
 */

#pragma once

#include "i2c_bb.h"

// 'baroinfo' console command: chip identity and raw registers, also for an unrecognized chip.
// Opt-in per board (DDEFS += -DWITH_BARO_INFO=TRUE) to spare flash on small targets;
// always built for unit tests so the code stays covered.
#ifndef WITH_BARO_INFO
#if EFI_UNIT_TEST
#define WITH_BARO_INFO TRUE
#else
#define WITH_BARO_INFO FALSE
#endif
#endif

class Lps25 {
public:
	// Returns true if the sensor was initialized successfully.
	bool init(brain_pin_e scl, brain_pin_e sda);

	expected<float> readPressureKpa();
	bool hasInit() const {
		return m_hasInit;
	}

#if WITH_BARO_INFO
	void showDiagnostics();
#endif // WITH_BARO_INFO

private:
	BitbangI2c m_i2c;

	enum class Type {
		Lps22,
		Lps25,
	};

	Type m_type;

	bool m_hasInit = false;
	// identity register as read by init(), zero if never read or the transfer failed
	uint8_t m_whoAmI = 0;

	uint8_t regCr1() const;
};
