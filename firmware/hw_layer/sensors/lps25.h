/**
 * @file        lps25.h
 * @brief       Driver for the ST LPS22HB, LPS22HH and LPS25HB pressure sensor
 *
 * @date February 6, 2020
 * @author Matthew Kennedy, (c) 2020
 */

#pragma once

#include "i2c.h"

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

class Lps25 : public StoredValueSensor {
public:
	explicit Lps25(i2cBus* i2c = nullptr)
		: StoredValueSensor(SensorType::BarometricPressure, MS2NT(1000)),
		m_i2c(i2c) {}

	void showInfo(const char* sensorName) const override;

	// Returns true if the sensor was initialized successfully.
	bool init(brain_pin_e scl, brain_pin_e sda);

	expected<float> readPressureKpa();
	bool hasInit() const {
		return m_hasInit;
	}

	// chip temperature from the latest read which had temperature data, degrees C
	float getTemperatureC() const {
		return temperature;
	}

#if WITH_BARO_INFO
	void showDiagnostics();
#endif // WITH_BARO_INFO

private:
	i2cBus *m_i2c;

	uint8_t readRegister(uint8_t reg);
	void writeRegister(uint8_t reg, uint8_t val);

	enum class Type {
		Lps22,
		Lps25,
	};

	Type m_type;

	bool m_hasInit = false;
	// identity register as read by init(), zero if never read or the transfer failed
	uint8_t m_whoAmI = 0;
#if WITH_BARO_INFO
	// result of the most recent single-register read
	msg_t m_lastStatus = MSG_OK;
#endif // WITH_BARO_INFO

	float temperature = 0;

	uint8_t regCr1() const;
};

#if EFI_PROD_CODE
#include "periodic_thread_controller.h"

class Lps25Thread : public PeriodicController<UTILITY_THREAD_STACK_SIZE> {
public:
	Lps25Thread(Lps25 &driver) :
		PeriodicController("LPS25"),
		m_driver(driver) { }

	// Returns true if the sensor was initialized successfully.
	bool init();

	void PeriodicTask(efitick_t nowNt) override;
private:
	Lps25 &m_driver;
};
#endif /* EFI_PROD_CODE */
