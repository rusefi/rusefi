/**
 * @file        lps25.cpp
 * @brief       Driver for the ST LPS25HB pressure sensor
 *
 * At the moment uses bit-banged I2C driver
 *
 * @date February 6, 2020
 * @author Matthew Kennedy, (c) 2020
 */

#include "pch.h"

#include "lps25.h"

static constexpr uint8_t addr = 0x5C;
static constexpr uint8_t expectedWhoAmILps22 = 0xB1;
// LPS22HH (LCSC C2827824 LPS22HHTR): same register map as LPS22HB for everything this driver uses:
// CTRL_REG1 at 0x10, STATUS at 0x27, PRESS_OUT at 0x28..0x2A, 4096 LSB/hPa
static constexpr uint8_t expectedWhoAmILps22hh = 0xB3;
static constexpr uint8_t expectedWhoAmILps25 = 0xBD;

// Control register 1
#define LPS_CR1_PD (1 << 7)
#define LPS_CR1_ODR_7hz (2 << 4)
#define LPS_CR1_ODR_25hz (4 << 4)
#define LPS_CR1_BDU (1 << 2)
#define LPS_CR1_RESET_AZ (1 << 1)

// Status register flags
#define LPS_SR_P_DA (1 << 1)	// Pressure data available
#define LPS_SR_T_DA (1 << 0)	// Temperature data available

#define REG_WhoAmI 0x0F

// register address different on LPS22 vs LPS25
#define REG_Cr1_Lps22 0x10
#define REG_Cr1_Lps25 0x20
#define REG_Status 0x27
#define REG_PressureOutXl 0x28
#define REG_PressureOutL 0x29
#define REG_PressureOutH 0x2A

bool Lps25::init(brain_pin_e scl, brain_pin_e sda) {
	if (m_i2c == nullptr) {
		m_i2c = getI2cBus(scl, sda);
		if (m_i2c == nullptr) {
			return false;
		}
	}

	// Read ident register
	auto whoAmI = readRegister(REG_WhoAmI);
	m_whoAmI = whoAmI;

	switch (whoAmI)
	{
	case expectedWhoAmILps22:
	case expectedWhoAmILps22hh:
		m_type = Type::Lps22;
		break;
	case expectedWhoAmILps25:
		m_type = Type::Lps25;
		break;
	default:
		// chip not detected, or a variant we do not know: say which, 'baroinfo' (WITH_BARO_INFO) repeats this later
		efiPrintf("LPS2x baro: unexpected WHO_AM_I 0x%02x at 0x%02x", whoAmI, addr);
		return false;
	}

	uint8_t cr1 =
		LPS_CR1_ODR_7hz |	// 7hz update rate, why faster for ambient pressure?
		// TODO: should bdu be set?
		LPS_CR1_BDU |		// Output registers update only when read
		LPS_CR1_RESET_AZ;

	if (m_type == Type::Lps25) {
		// Set to active mode
		// this bit must be 0 on LPS22
		cr1 |= LPS_CR1_PD;
	}

	// Set the control registers
	writeRegister(regCr1(), cr1);

	m_hasInit = true;

	// StoredValueSensor
	Register();

	return true;
}

expected<float> Lps25::readPressureKpa() {
	if (!m_hasInit) {
		return unexpected;
	}

	uint8_t buffer[6];
	// Sequential multi-byte reads need to set the high bit of the
	// register address to enable multi-byte read
	constexpr uint8_t readAddr = REG_Status | 0x80;
	if (m_i2c->writeRead(addr, &readAddr, 1, buffer, sizeof(buffer)) != MSG_OK) {
		return unexpected;
	}

	// First check the status reg to check if there are data available
	bool hasPressure = buffer[0] & LPS_SR_P_DA;
	bool hasTemp = buffer[0] & LPS_SR_T_DA;

	if (hasTemp) {
		int16_t raw_temp = (int16_t)((buffer[5] << 8) | buffer[4]);

		if (m_type == Type::Lps25) {
			// LPS25HB: 480 LSB/degC, offset 42.5 degC
			temperature = 42.5f + ((float)raw_temp / 480.0f);
		} else {
			// LPS22HB, LPS22HH: 100 LSB/degC, no offset
			temperature = (float)raw_temp / 100.0f;
		}
	}

	if (!hasPressure) {
		invalidate();
		return unexpected;
	}

	// Glue the 3 bytes back in to a 24 bit integer
	uint32_t counts =
		((uint32_t)buffer[3] << 16) |
		((uint32_t)buffer[2] << 8) |
		buffer[1];

	// 4096 counts per hectopascal
	// = 40960 counts per kilopascal
	constexpr float ratio = 1 / 40960.0f;

	float kilopascal = counts * ratio;

	// Sensor limits are 26-126 kPa
	// The highest ever barometric pressure measured was only 108.3 kPa
	// The pressure at the highest altitude road (Khardung La, India/Tibet) is at 5600 meters,
	// which should have a nominal barometric pressure of around 50 kPa
	// Anything outside that range is not a place we expect your engine to run, so we assume
	// some sensing problem (sealed ECU case and high temperature?)
	if (kilopascal > 120 || kilopascal < 50) {
		invalidate();
		return unexpected;
	}

	setValidValue(kilopascal, getTimeNowNt());

	return kilopascal;
}

#if WITH_BARO_INFO
void Lps25::showDiagnostics() {
	if (m_i2c == nullptr) {
		efiPrintf("LPS2x baro: no I2C bus on configured pins");
		return;
	}
	efiPrintf("LPS2x baro: init=%d WHO_AM_I at init=0x%02x (LPS22HB=0x%02x LPS22HH=0x%02x LPS25HB=0x%02x)",
		m_hasInit, m_whoAmI, expectedWhoAmILps22, expectedWhoAmILps22hh, expectedWhoAmILps25);
	// fresh look at the registers this driver touches
	static const uint8_t regs[] = { REG_WhoAmI, REG_Cr1_Lps22, 0x11, REG_Cr1_Lps25, REG_Status,
		REG_PressureOutXl, REG_PressureOutL, REG_PressureOutH, 0x2B, 0x2C };
	for (size_t i = 0; i < efi::size(regs); i++) {
		uint8_t value = readRegister(regs[i]);
		efiPrintf("LPS2x baro: reg 0x%02x = 0x%02x status=%d", regs[i], value, (int)m_lastStatus);
	}
}
#endif // WITH_BARO_INFO

uint8_t Lps25::regCr1() const {
	switch (m_type)
	{
	case Type::Lps22:
		return REG_Cr1_Lps22;
	case Type::Lps25:
	default:
		return REG_Cr1_Lps25;
	}
}


uint8_t Lps25::readRegister(uint8_t reg) {
	// zero is not a valid WHO_AM_I: a failed transfer must not look like a known chip
	uint8_t retval = 0;

	msg_t status = m_i2c->writeRead(addr, &reg, 1, &retval, 1);
#if WITH_BARO_INFO
	m_lastStatus = status;
#else
	UNUSED(status);
#endif // WITH_BARO_INFO

	return retval;
}

void Lps25::writeRegister(uint8_t reg, uint8_t val) {
	uint8_t buf[2];
	buf[0] = reg;
	buf[1] = val;

	m_i2c->write(addr, buf, 2);
}

#if EFI_PROD_CODE
void Lps25Thread::PeriodicTask(efitick_t nowNt) {
	m_driver.readPressureKpa();
}

bool Lps25Thread::init() {
	setPeriod(250 /*ms*/);	// sensor is configured for 25Hz refresh
	start();
	return true;
}

#endif /* EFI_PROD_CODE */
