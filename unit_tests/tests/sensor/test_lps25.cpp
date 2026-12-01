#include "pch.h"
#include "lps25.h"

class Lps25TestBus : public i2cBus {
public:
	explicit Lps25TestBus(uint8_t whoAmI = 0xbd) : m_whoAmI(whoAmI) { }
	uint8_t m_whoAmI;
	int m_singleRegisterReads = 0;

	bool init(brain_pin_e scl, brain_pin_e sda, i2c_speed_e) override { return true; }

	void deinit() override { }
	msg_t __write(uint8_t, const uint8_t*, size_t) override { return MSG_OK; }
	msg_t __read(uint8_t, uint8_t*, size_t) override { return MSG_RESET; }
	msg_t __writeRead(uint8_t address, const uint8_t* writeData, size_t writeSize,
		uint8_t* readData, size_t readSize) override {
		if (address == 0x5c && writeSize == 1 && readSize == 1) {
			m_singleRegisterReads++;
			if (writeData[0] != 0x0f) {
				// only the identity register is modelled
				return MSG_RESET;
			}
			readData[0] = m_whoAmI;
			return MSG_OK;
		}
		if (address == 0x5c && writeSize == 1 && readSize == 6 && writeData[0] == 0xa7) {
			readData[0] = 0x03; // Pressure and temperature data available
			readData[1] = 0x00;
			readData[2] = 0x80;
			readData[3] = 0x3e; // 100 kPa at 40960 counts/kPa
			readData[4] = 0;
			readData[5] = 0;
			return MSG_OK;
		}
		return MSG_RESET;
	}
	msg_t lock() override { return MSG_OK; }
	msg_t unlock() override { return MSG_OK; }
};

TEST(Lps25, LegacyPinsWorkWithoutSharedBus) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	Lps25TestBus fallback;
	Lps25 baro(&fallback);

	// Saved uaEFI tunes contain the barometer pins but no enabled shared I2C bus.
	// getI2cBus should fallback and start one of I2C_BUS_LEGACY_COUNT bus in BB mode
	ASSERT_NE(nullptr, getI2cBus(Gpio::B10, Gpio::B11));

	ASSERT_TRUE(baro.init(Gpio::B10, Gpio::B11));
	ASSERT_TRUE(Sensor::hasSensor(SensorType::BarometricPressure));
	auto pressure = baro.readPressureKpa();
	ASSERT_TRUE(pressure);
	EXPECT_NEAR(100, pressure.Value, 0.01f);
	EXPECT_NEAR(100, Sensor::getOrZero(SensorType::BarometricPressure), 0.01f);
	Sensor::resetRegistry();
}

// hd81 rev E/E2 BOM calls for LPS22HHTR which reports 0xB3, not the 0xB1 of LPS22HB
TEST(Lps25, Lps22hhIsAccepted) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	Lps25TestBus bus(0xb3);
	Lps25 baro(&bus);

	ASSERT_TRUE(baro.init(Gpio::B10, Gpio::B11));
	ASSERT_TRUE(Sensor::hasSensor(SensorType::BarometricPressure));
	auto pressure = baro.readPressureKpa();
	ASSERT_TRUE(pressure);
	EXPECT_NEAR(100, pressure.Value, 0.01f);
	Sensor::resetRegistry();
}

TEST(Lps25, UnknownChipIsRejected) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	Lps25TestBus bus(0xb4);
	Lps25 baro(&bus);

	ASSERT_FALSE(baro.init(Gpio::B10, Gpio::B11));
	ASSERT_FALSE(baro.hasInit());
	ASSERT_FALSE(Sensor::hasSensor(SensorType::BarometricPressure));
	ASSERT_FALSE(baro.readPressureKpa());
	Sensor::resetRegistry();
}

#if WITH_BARO_INFO
// 'baroinfo' has to work exactly when the chip is NOT recognized, and without a bus
TEST(Lps25, DiagnosticsWorkForUnknownChipAndMissingBus) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	Lps25TestBus bus(0xb4);
	Lps25 baro(&bus);
	ASSERT_FALSE(baro.init(Gpio::B10, Gpio::B11));

	int readsAfterInit = bus.m_singleRegisterReads;
	baro.showDiagnostics();
	// identity + CTRL_REG1 (LPS22) + CTRL_REG2 + CTRL_REG1 (LPS25) + STATUS + 3 pressure + 2 temperature
	EXPECT_EQ(readsAfterInit + 10, bus.m_singleRegisterReads);
	ASSERT_FALSE(baro.hasInit());

	Lps25 noBus;
	noBus.showDiagnostics();
	Sensor::resetRegistry();
}
#endif // WITH_BARO_INFO
