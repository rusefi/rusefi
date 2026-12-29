#include "pch.h"
#include "adc_inputs.h"
#include "adc_subscription.h"
#include "init.h"
#include "injector_model.h"

using ::testing::_;
using ::testing::StrictMock;

#if (VBAT_INJECTOR_CURVE_PRESSURE_SIZE == 2) && (VBAT_INJECTOR_CURVE_SIZE == 8)
// #9540: one possible source of the width step on a USB-powered bench.
// Feed only nonnegative samples through the real VBatt filter and converter.
TEST(InjectorModel, nearZeroBatteryChangesDeadtime9540) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->vbattAdcChannel = EFI_ADC_4;
	engineConfiguration->vbattDividerCoeff = (33.0f + 6.8f) / 6.8f;
	initVbatt();

	// uaEFI fixed rail pressure and a 0 V MPX4250 MAP input (10 kPa).
	engineConfiguration->injectorCompensationMode = ICM_FixedRailPressure;
	Sensor::setMockValue(SensorType::Map, 10);
	Sensor::setMockValue(SensorType::BarometricPressure, 101.325f);
	auto& injector = engine->module<InjectorModelPrimary>().unmock();
	injector.updateState();

	// Start at one ADC count, then drop to zero.
	constexpr float oneCount = 3.3f / 4095;
	setMockAdcVoltage(EFI_ADC_4, oneCount);
	AdcSubscription::UpdateSubscribers(getTimeNowNt());
	ASSERT_TRUE(Sensor::get(SensorType::BatteryVoltage).Valid);
	injector.prepare();
	ASSERT_NEAR(3.21f, injector.getDeadtime(), 0.005f);
	// Pick the fuel mass for the observed 3.92 ms pulse and hold it fixed.
	const float mass = injector.getFuelMassForDuration(3.92f - injector.getDeadtime());
	ASSERT_NEAR(3.92f, injector.getInjectionDuration(mass), 0.001f);

	setMockAdcVoltage(EFI_ADC_4, 0);
	for (int i = 0; i < 50; i++) {
		eth.moveTimeForwardUs(1000000 / SLOW_ADC_RATE);
		AdcSubscription::UpdateSubscribers(getTimeNowNt());
		if (!Sensor::get(SensorType::BatteryVoltage).Valid) {
			break;
		}
	}
	// A slight filter undershoot invalidates the reading, selecting 12 V.
	ASSERT_LT(Sensor::getRaw(SensorType::BatteryVoltage), 0);
	ASSERT_EQ(UnexpectedCode::Low, Sensor::get(SensorType::BatteryVoltage).Code);
	injector.prepare();
	EXPECT_NEAR(1.025f, injector.getDeadtime(), 0.005f);
	EXPECT_NEAR(1.74f, injector.getInjectionDuration(mass), 0.005f);

	setMockAdcVoltage(EFI_ADC_4, oneCount);
	eth.moveTimeForwardUs(1000000 / SLOW_ADC_RATE);
	AdcSubscription::UpdateSubscribers(getTimeNowNt());
	ASSERT_TRUE(Sensor::get(SensorType::BatteryVoltage).Valid);
	injector.prepare();
	EXPECT_NEAR(3.92f, injector.getInjectionDuration(mass), 0.001f);
}
#endif

class MockInjectorModel : public InjectorModelBase {
public:
	MOCK_METHOD(floatms_t, getDeadtime, (), (const, override));
	MOCK_METHOD(float, getBaseFlowRate, (), (const, override));
	MOCK_METHOD(float, getInjectorFlowRatio, (), (override));
	MOCK_METHOD(void, updateState, (), (override));
	MOCK_METHOD(expected<float>, getFuelDifferentialPressure, (), (const, override));
	MOCK_METHOD(expected<float>, getFuelPressure, (), (const, override));
	MOCK_METHOD(float, getSmallPulseFlowRate, (), (const, override));
	MOCK_METHOD(float, getSmallPulseBreakPoint, (), (const, override));
	MOCK_METHOD(InjectorNonlinearMode, getNonlinearMode, (), (const, override));
};

TEST(InjectorModel, Prepare) {
	StrictMock<MockInjectorModel> dut;

	EXPECT_CALL(dut, getDeadtime());
	EXPECT_CALL(dut, getBaseFlowRate());
	EXPECT_CALL(dut, getNonlinearMode());
	EXPECT_CALL(dut, getInjectorFlowRatio());

	dut.prepare();
}

TEST(InjectorModel, getInjectionDuration) {
	StrictMock<MockInjectorModel> dut;

	EXPECT_CALL(dut, getDeadtime())
		.WillOnce(Return(2.0f));
	EXPECT_CALL(dut, getInjectorFlowRatio())
		.WillOnce(Return(1.0f));
	EXPECT_CALL(dut, getBaseFlowRate())
		.WillOnce(Return(4.8f)); // 400cc/min
	EXPECT_CALL(dut, getNonlinearMode())
		.WillRepeatedly(Return(INJ_None));

	dut.prepare();

	EXPECT_NEAR(dut.getInjectionDuration(0.01f), 10 / 4.8f + 2.0f, EPS4D);
	EXPECT_NEAR(dut.getInjectionDuration(0.02f), 20 / 4.8f + 2.0f, EPS4D);
}

TEST(InjectorModel, getInjectionDurationWithFlowRatio) {
	StrictMock<MockInjectorModel> dut;

	EXPECT_CALL(dut, getDeadtime())
		.WillOnce(Return(2.0f));
	EXPECT_CALL(dut, getInjectorFlowRatio())
		.WillOnce(Return(1.1f));
	EXPECT_CALL(dut, getBaseFlowRate())
		.WillOnce(Return(4.8f)); // 400cc/min
	EXPECT_CALL(dut, getNonlinearMode())
		.WillRepeatedly(Return(INJ_None));

	dut.prepare();

	EXPECT_NEAR(dut.getInjectionDuration(0.01f), 10 / (4.8f * 1.1f) + 2.0f, EPS4D);
	EXPECT_NEAR(dut.getInjectionDuration(0.02f), 20 / (4.8f * 1.1f) + 2.0f, EPS4D);
}

TEST(InjectorModel, getInjectionDurationWithHPFPManualCompensation) {
#if (VBAT_INJECTOR_CURVE_PRESSURE_SIZE == 2) && (VBAT_INJECTOR_CURVE_SIZE == 8)
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	InjectorModelPrimary dut;
	static const auto HPFPMockedMassCompensation = 2;

	setTable(config->hpfpFuelMassCompensation, HPFPMockedMassCompensation);
	engineConfiguration->injectorCompensationMode = ICM_HPFP_Manual_Compensation;

	dut.prepare();

	EXPECT_NEAR(dut.getInjectionDuration(0.01f), (10 * HPFPMockedMassCompensation) / (4.8f * 1.1 ) + 2.0f, EPS0D);
	EXPECT_NEAR(dut.getInjectionDuration(0.02f), (20 * HPFPMockedMassCompensation) / (4.8f * 1.1 ) + 2.0f, EPS0D);
#endif // (VBAT_INJECTOR_CURVE_PRESSURE_SIZE == 2) && (VBAT_INJECTOR_CURVE_SIZE == 8)
}

TEST(InjectorModel, InvalidFuelPressureUsesReferenceLinearizationDuration) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	InjectorModelPrimary dut;

	engineConfiguration->useInjectorFlowLinearizationTable = true;
	engineConfiguration->fuelReferencePressure = 10000; // 100 bar
	setLinearCurve(config->injectorFlowLinearizationPressureBins, 10, 100);
	setLinearCurve(config->injectorFlowLinearizationFuelMassBins, 10, 20);
	setTable(config->injectorFlowLinearization, 0.5f);
	for (auto& duration : config->injectorFlowLinearization[1]) {
		duration = 3.0f;
	}

	Sensor::setMockValue(SensorType::FuelPressureInjector, 10000); // 100 bar
	EXPECT_FLOAT_EQ(3.0f, dut.getInjectionDuration(0.01f));

	Sensor::setInvalidMockValue(SensorType::FuelPressureInjector);
	ASSERT_FALSE(Sensor::get(SensorType::FuelPressureInjector));
	EXPECT_FLOAT_EQ(3.0f, dut.getInjectionDuration(0.01f));
}

TEST(InjectorModel, InvalidFuelPressureSkipsHPFPMassCorrection) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	InjectorModelPrimary dut;

	engineConfiguration->injectorCompensationMode = ICM_HPFP_Manual_Compensation;
	engineConfiguration->injectorFlowAsMassFlow = true;
	engineConfiguration->injector.flow = 10.0f; // 10 mg/ms
	setTable(engineConfiguration->injector.battLagCorrTable, 0.0f);
	setLinearCurve(config->hpfpFuelMassCompensationFuelPressure, 10, 100);
	setLinearCurve(config->hpfpFuelMassCompensationFuelMass, 10, 20);
	setTable(config->hpfpFuelMassCompensation, 0.5f);
	for (auto& correction : config->hpfpFuelMassCompensation[HPFP_FUEL_MASS_COMPENSATION_SIZE - 1]) {
		correction = 2.0f;
	}
	dut.prepare();

	Sensor::setMockValue(SensorType::FuelPressureHigh, 10000); // 100 bar
	EXPECT_FLOAT_EQ(2.0f, dut.getInjectionDuration(0.01f));

	Sensor::setInvalidMockValue(SensorType::FuelPressureHigh);
	ASSERT_FALSE(Sensor::get(SensorType::FuelPressureHigh));
	EXPECT_FLOAT_EQ(1.0f, dut.getInjectionDuration(0.01f));
}

TEST(InjectorModel, InvalidFuelPressureUsesReferenceDeadtime) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	InjectorModelPrimary dut;

	engineConfiguration->injectorCompensationMode = ICM_SensedRailPressure;
	engineConfiguration->fuelPressureSensorMode = FPM_Differential;
	engineConfiguration->fuelReferencePressure = 400;
	engineConfiguration->useAbsolutePressureForLagTime = false;
	setLinearCurve(engineConfiguration->injector.battLagCorrPressBins, 200, 400);
	setTable(engineConfiguration->injector.battLagCorrTable, 1.0f);
	for (auto& deadtime : engineConfiguration->injector.battLagCorrTable[1]) {
		deadtime = 2.0f;
	}

	Sensor::setMockValue(SensorType::FuelPressureInjector, 200);
	dut.updateState();
	EXPECT_FLOAT_EQ(1.0f, dut.getDeadtime());

	Sensor::setInvalidMockValue(SensorType::FuelPressureInjector);
	ASSERT_FALSE(dut.getFuelDifferentialPressure());
	dut.updateState();
	EXPECT_FLOAT_EQ(2.0f, dut.getDeadtime());

	// The legacy absolute-pressure lookup uses the same nominal differential
	// pressure plus MAP when the measured pressure becomes invalid.
	engineConfiguration->useAbsolutePressureForLagTime = true;
	setLinearCurve(engineConfiguration->injector.battLagCorrPressBins, 300, 500);
	Sensor::setMockValue(SensorType::Map, 100);
	Sensor::setMockValue(SensorType::FuelPressureInjector, 200);
	dut.updateState();
	EXPECT_FLOAT_EQ(1.0f, dut.getDeadtime());

	Sensor::setInvalidMockValue(SensorType::FuelPressureInjector);
	dut.updateState();
	EXPECT_FLOAT_EQ(2.0f, dut.getDeadtime());
}

TEST(InjectorModel, UnavailablePressureInterpolatesDeadtimeAfterRepeatedUpdates) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	InjectorModelPrimary dut;

	engineConfiguration->fuelReferencePressure = 300;
	engineConfiguration->fuelPressureSensorMode = FPM_Differential;
	engineConfiguration->useAbsolutePressureForLagTime = false;
	engineConfiguration->injectorFlowAsMassFlow = true;
	engineConfiguration->injector.flow = 10.0f; // 10 mg/ms
	engineConfiguration->injectorNonlinearMode = INJ_None;
	engineConfiguration->useInjectorFlowLinearizationTable = false;
	Sensor::setMockValue(SensorType::BatteryVoltage, 14);
	setLinearCurve(engineConfiguration->injector.battLagCorrBattBins, 6, 16);

	// 200 kPa -> 1 ms, 400 kPa -> 2 ms, so the 300 kPa reference needs
	// interpolation. Identical rows would hide the first-row lookup in #10463.
	for (size_t row = 0; row < efi::size(engineConfiguration->injector.battLagCorrPressBins); row++) {
		engineConfiguration->injector.battLagCorrPressBins[row] = 200.0f * (row + 1);
		for (auto& deadtime : engineConfiguration->injector.battLagCorrTable[row]) {
			deadtime = 1.0f + row;
		}
	}

	// Start with a valid reading to establish that the model has already run.
	engineConfiguration->injectorCompensationMode = ICM_SensedRailPressure;
	Sensor::setMockValue(SensorType::FuelPressureInjector, 200);
	dut.updateState();
	EXPECT_FLOAT_EQ(200.0f, dut.pressureCorrectionReference);
	EXPECT_FLOAT_EQ(1.0f, dut.getDeadtime());

	auto checkReferencePressure = [&](const char* scenario) {
		SCOPED_TRACE(scenario);
		for (int update = 0; update < 3; update++) {
			SCOPED_TRACE(update);
			// Exercise the normal update/prepare path, including subsequent updates.
			dut.updateState();
			dut.prepare();
			EXPECT_FLOAT_EQ(300.0f, dut.pressureCorrectionReference);
			EXPECT_FLOAT_EQ(1.5f, dut.getDeadtime());
			// 10 mg at 10 mg/ms plus the interpolated deadtime.
			EXPECT_FLOAT_EQ(2.5f, dut.getInjectionDuration(0.01f));
		}
	};

	engineConfiguration->injectorCompensationMode = ICM_None;
	checkReferencePressure("None mode ignores the measured pressure");

	engineConfiguration->injectorCompensationMode = ICM_SensedRailPressure;
	Sensor::resetMockValue(SensorType::FuelPressureInjector);
	ASSERT_FALSE(Sensor::hasSensor(SensorType::FuelPressureInjector));
	checkReferencePressure("Sensed rail pressure with no sensor");

	Sensor::setInvalidMockValue(SensorType::FuelPressureInjector);
	ASSERT_TRUE(Sensor::hasSensor(SensorType::FuelPressureInjector));
	ASSERT_FALSE(Sensor::get(SensorType::FuelPressureInjector));
	checkReferencePressure("Sensed rail pressure with an invalid sensor");
}

TEST(InjectorModel, UnavailablePressureUsesReferenceBeforeStateUpdate) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	engineConfiguration->fuelReferencePressure = 400;
	engineConfiguration->useAbsolutePressureForLagTime = false;
	setLinearCurve(engineConfiguration->injector.battLagCorrPressBins, 200, 400);
	setTable(engineConfiguration->injector.battLagCorrTable, 1.0f);
	for (auto& deadtime : engineConfiguration->injector.battLagCorrTable[1]) {
		deadtime = 2.0f;
	}

	auto checkDeadtime = [](float expectedPressure) {
		InjectorModelPrimary dut;

		// Before the first pressure-state update, deadtime still uses the
		// configured reference rather than the zero-initialized live readout.
		EXPECT_FLOAT_EQ(0.0f, dut.pressureCorrectionReference);
		EXPECT_FLOAT_EQ(2.0f, dut.getDeadtime());

		dut.updateState();
		EXPECT_FLOAT_EQ(expectedPressure, dut.pressureCorrectionReference);
		EXPECT_FLOAT_EQ(2.0f, dut.getDeadtime());
	};

	engineConfiguration->injectorCompensationMode = ICM_None;
	checkDeadtime(400.0f);

	engineConfiguration->injectorCompensationMode = ICM_SensedRailPressure;
	Sensor::resetMockValue(SensorType::FuelPressureInjector);
	EXPECT_FALSE(Sensor::hasSensor(SensorType::FuelPressureInjector));
	checkDeadtime(400.0f);

	Sensor::setInvalidMockValue(SensorType::FuelPressureInjector);
	EXPECT_TRUE(Sensor::hasSensor(SensorType::FuelPressureInjector));
	EXPECT_FALSE(Sensor::get(SensorType::FuelPressureInjector));
	checkDeadtime(400.0f);

	// Legacy absolute-pressure lookup adds MAP to the reference pressure.
	engineConfiguration->injectorCompensationMode = ICM_None;
	engineConfiguration->useAbsolutePressureForLagTime = true;
	setLinearCurve(engineConfiguration->injector.battLagCorrPressBins, 300, 500);
	Sensor::setMockValue(SensorType::Map, 100);
	checkDeadtime(500.0f);
}

TEST(InjectorModel, nonLinearFordMode) {
	StrictMock<MockInjectorModel> dut;

	EXPECT_CALL(dut, getDeadtime())
		.WillOnce(Return(0));
	EXPECT_CALL(dut, getInjectorFlowRatio())
		.WillOnce(Return(1.0f));

	// 2005 F150 injectors
	EXPECT_CALL(dut, getBaseFlowRate())
		.WillRepeatedly(Return(2.979f));
	EXPECT_CALL(dut, getSmallPulseFlowRate())
		.WillRepeatedly(Return(3.562f));
	EXPECT_CALL(dut, getSmallPulseBreakPoint())
		.WillRepeatedly(Return(0.00627f));
	EXPECT_CALL(dut, getNonlinearMode())
		.WillRepeatedly(Return(INJ_FordModel));

	dut.prepare();

	EXPECT_NEAR(dut.getBaseDurationImpl(0.000f), 0.344f, 1e-3);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.001f), 0.625f, 1e-3);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.002f), 0.906f, 1e-3);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.003f), 1.187f, 1e-3);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.004f), 1.467f, 1e-3);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.005f), 1.748f, 1e-3);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.006f), 2.029f, 1e-3);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.007f), 2.350f, 1e-3);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.008f), 2.685f, 1e-3);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.009f), 3.021f, 1e-3);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.010f), 3.357f, 1e-3);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.011f), 3.693f, 1e-3);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.012f), 4.028f, 1e-3);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.013f), 4.364f, 1e-3);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.014f), 4.700f, 1e-3);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.015f), 5.035f, 1e-3);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.016f), 5.371f, 1e-3);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.017f), 5.707f, 1e-3);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.018f), 6.042f, 1e-3);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.019f), 6.378f, 1e-3);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.020f), 6.714f, 1e-3);
}

TEST(InjectorModel, nonlinearPolynomial) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	InjectorModelPrimary dut;

	engineConfiguration->applyNonlinearBelowPulse = 10;

	for (int i = 0; i < 8; i++) {
		engineConfiguration->injectorCorrectionPolynomial[i] = i + 1;
	}

	// expect return of the original value, plus polynomial f(x)
	EXPECT_NEAR(dut.correctInjectionPolynomial(-3), -3 + -13532, EPS4D);
	EXPECT_NEAR(dut.correctInjectionPolynomial(-2), -2 +   -711, EPS4D);
	EXPECT_NEAR(dut.correctInjectionPolynomial(-1), -1 +     -4, EPS4D);
	EXPECT_NEAR(dut.correctInjectionPolynomial(0),   0 +      1, EPS4D);
	EXPECT_NEAR(dut.correctInjectionPolynomial(1),   1 +     36, EPS4D);
	EXPECT_NEAR(dut.correctInjectionPolynomial(2),   2 +   1793, EPS4D);
	EXPECT_NEAR(dut.correctInjectionPolynomial(3),   3 +  24604, EPS4D);

	// Check that the disable threshold works
	EXPECT_NE(dut.correctInjectionPolynomial(9.9f), 9.9f);
	EXPECT_EQ(dut.correctInjectionPolynomial(10.1f), 10.1f);
}

TEST(InjectorModel, nonlinearPercentCurve) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	StrictMock<MockInjectorModel> dut;

	EXPECT_CALL(dut, getDeadtime())
		.WillOnce(Return(1.0f));
	EXPECT_CALL(dut, getInjectorFlowRatio())
		.WillOnce(Return(1.0f));
	EXPECT_CALL(dut, getBaseFlowRate())
		.WillOnce(Return(10.0f)); // 0.01 gram is 1 ms
	EXPECT_CALL(dut, getNonlinearMode())
		.WillRepeatedly(Return(INJ_PercentCurve));

	dut.prepare();

	// the default curve changes nothing
	EXPECT_NEAR(dut.getBaseDurationImpl(0), 0, EPS4D);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.0025f), 0.25f, EPS4D);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.1f), 10, EPS4D);

	// 0.25 ms steps
	for (size_t i = 0; i < INJECTOR_SMALL_PULSE_CURVE_SIZE; i++) {
		config->injectorSmallPulseCurveBins[i] = 0.25f * (i + 1);
	}
	setArrayValues(config->injectorSmallPulseCurve, 5);
	config->injectorSmallPulseCurve[0] = 40;
	config->injectorSmallPulseCurve[1] = 20;
	config->injectorSmallPulseCurve[2] = -10;

	EXPECT_NEAR(dut.getBaseDurationImpl(0), 0, EPS4D);
	// first value is used below the first point
	EXPECT_NEAR(dut.getBaseDurationImpl(0.001f), 0.1f * 1.4f, EPS4D);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.0025f), 0.25f * 1.4f, EPS4D);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.00375f), 0.375f * 1.3f, EPS4D);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.005f), 0.5f * 1.2f, EPS4D);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.0075f), 0.75f * 0.9f, EPS4D);

	// the last point is where the correction ends
	EXPECT_NEAR(dut.getBaseDurationImpl(0.0299f), 2.99f * 1.05f, EPS4D);
	EXPECT_NEAR(dut.getBaseDurationImpl(0.0301f), 3.01f, EPS4D);

	// dead time is added after the correction
	EXPECT_NEAR(dut.getInjectionDuration(0.0025f), 0.25f * 1.4f + 1, EPS4D);
}


#if (VBAT_INJECTOR_CURVE_PRESSURE_SIZE == 2) && (VBAT_INJECTOR_CURVE_SIZE == 8)
TEST(InjectorModel, Deadtime) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	// Some test data in the injector correction table
	static const float injectorLagPressureBins[VBAT_INJECTOR_CURVE_PRESSURE_SIZE] = { 300, 600 };
	static const float injectorLagVbattBins[VBAT_INJECTOR_CURVE_SIZE] = { 6.0, 8.0, 10.0, 11.0, 12.0, 13.0, 14.0, 15.0 };
	static const float injectorLagCorrection[VBAT_INJECTOR_CURVE_PRESSURE_SIZE][VBAT_INJECTOR_CURVE_SIZE] = {
		{ 3.371f, 1.974f, 1.383f, 1.194f, 1.040f, 0.914f, 0.767f, 0.726f },
		{ 3.371f, 1.974f, 1.383f, 1.194f, 1.040f, 0.914f, 0.767f, 0.726f },
	};

	copyArray(engineConfiguration->injector.battLagCorrBattBins, injectorLagVbattBins);
	copyArray(engineConfiguration->injector.battLagCorrPressBins, injectorLagPressureBins);
	copyTable(engineConfiguration->injector.battLagCorrTable, injectorLagCorrection);

	InjectorModelPrimary dut;
    dut.pressureCorrectionReference = 300;

	Sensor::setMockValue(SensorType::BatteryVoltage, 11);
	EXPECT_NEAR(dut.getDeadtime(), 1.18, EPS2D);

	Sensor::setMockValue(SensorType::BatteryVoltage, 15);
	EXPECT_NEAR(dut.getDeadtime(), 0.72, EPS2D);
}
#endif //(VBAT_INJECTOR_CURVE_PRESSURE_SIZE == 2) && (VBAT_INJECTOR_CURVE_SIZE == 8)

struct TesterGetFlowRate : public InjectorModelPrimary {
	MOCK_METHOD(float, getInjectorFlowRatio, (), (override));
};

struct TesterGetRailPressure : public InjectorModelPrimary {
	MOCK_METHOD(expected<float>, getFuelDifferentialPressure, (), (const, override));
};

class FlowRateFixture : public ::testing::TestWithParam<float> {
};

INSTANTIATE_TEST_SUITE_P(
	InjectorModel,
	FlowRateFixture,
	::testing::Values(0.1f, 0.5f, 1.0f, 2.0f, 10.0f)
);

TEST_P(FlowRateFixture, PressureRatio) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	float pressureRatio = GetParam();
	// Flow ratio should be the sqrt of pressure ratio
	float expectedFlowRatio = sqrtf(pressureRatio);

	StrictMock<TesterGetRailPressure> dut;
	EXPECT_CALL(dut, getFuelDifferentialPressure()).WillOnce(Return(400 * pressureRatio));

	// Use injector compensation
	engineConfiguration->injectorCompensationMode = ICM_SensedRailPressure;

	// Reference pressure is 400kPa
	engineConfiguration->fuelReferencePressure = 400.0f;

	// Should return the expected ratio
	EXPECT_FLOAT_EQ(expectedFlowRatio, dut.getInjectorFlowRatio());
}

TEST(InjectorModel, NegativePressureDelta) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	StrictMock<TesterGetRailPressure> dut;

	// Use injector compensation
	engineConfiguration->injectorCompensationMode = ICM_SensedRailPressure;

	// Reference pressure is 400kPa
	engineConfiguration->fuelReferencePressure = 400.0f;

	EXPECT_CALL(dut, getFuelDifferentialPressure()).WillOnce(Return(-50));

	// Flow ratio defaults to 1.0 in this case
	EXPECT_FLOAT_EQ(1.0f, dut.getInjectorFlowRatio());
}

TEST(InjectorModel, VariableInjectorFlowModeNone) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	StrictMock<TesterGetRailPressure> dut;

	engineConfiguration->injectorCompensationMode = ICM_None;

	// This shoudn't call getFuelDifferentialPressure, it should just return 1.0
	EXPECT_FLOAT_EQ(1, dut.getInjectorFlowRatio());
}

TEST(InjectorModel, HPFPManualCompensation) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	InjectorModelPrimary dut;

	// Use injector compensation
	engineConfiguration->injectorCompensationMode = ICM_HPFP_Manual_Compensation;

	// Reference pressure is 400kPa
	engineConfiguration->fuelReferencePressure = 400.0f;

	// Flow ratio defaults to 1.0 in this case
	EXPECT_FLOAT_EQ(1.0f, dut.getInjectorFlowRatio());
}

TEST(InjectorModel, RailPressureFixed) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	InjectorModelPrimary dut;

	// Reference pressure is 350kpa
	engineConfiguration->fuelReferencePressure = 350;
	engineConfiguration->injectorCompensationMode = ICM_FixedRailPressure;

	// MAP is 75kPa
	Sensor::setMockValue(SensorType::Map, 75);

	// Baro is 100kpa
	Sensor::setMockValue(SensorType::BarometricPressure, 100);

	// Should be reference pressure + 1 atm - 75kpa -> 375kPa
	EXPECT_FLOAT_EQ(375.0f, dut.getFuelDifferentialPressure().value_or(0));
}

TEST(InjectorModel, RailPressureSensedAbsolute) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	InjectorModelPrimary dut;

	// Reference pressure is 350kpa
	engineConfiguration->injectorCompensationMode = ICM_SensedRailPressure;
	engineConfiguration->fuelPressureSensorMode = FPM_Absolute;

	Sensor::setMockValue(SensorType::Map, 50);

	// Should just return rail sensor value - MAP
	Sensor::setMockValue(SensorType::FuelPressureInjector, 100);
	EXPECT_FLOAT_EQ(100 - 50, dut.getFuelDifferentialPressure().value_or(-1));
	Sensor::setMockValue(SensorType::FuelPressureInjector, 200);
	EXPECT_FLOAT_EQ(200 - 50, dut.getFuelDifferentialPressure().value_or(-1));
	Sensor::setMockValue(SensorType::FuelPressureInjector, 300);
	EXPECT_FLOAT_EQ(300 - 50, dut.getFuelDifferentialPressure().value_or(-1));
}

TEST(InjectorModel, RailPressureSensedGauge) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	InjectorModelPrimary dut;

	// Reference pressure is 350kpa
	engineConfiguration->injectorCompensationMode = ICM_SensedRailPressure;
	engineConfiguration->fuelPressureSensorMode = FPM_Gauge;

	Sensor::setMockValue(SensorType::BarometricPressure, 110);
	Sensor::setMockValue(SensorType::Map, 50);

	// Should just return rail sensor value + baro - MAP
	Sensor::setMockValue(SensorType::FuelPressureInjector, 100);
	EXPECT_FLOAT_EQ(100 + 110 - 50, dut.getFuelDifferentialPressure().value_or(-1));
	Sensor::setMockValue(SensorType::FuelPressureInjector, 200);
	EXPECT_FLOAT_EQ(200 + 110 - 50, dut.getFuelDifferentialPressure().value_or(-1));
	Sensor::setMockValue(SensorType::FuelPressureInjector, 300);
	EXPECT_FLOAT_EQ(300 + 110 - 50, dut.getFuelDifferentialPressure().value_or(-1));
}

TEST(InjectorModel, RailPressureSensedDifferential) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	InjectorModelPrimary dut;

	// Reference pressure is 350kpa
	engineConfiguration->injectorCompensationMode = ICM_SensedRailPressure;
	engineConfiguration->fuelPressureSensorMode = FPM_Differential;

	// Should just return rail sensor value
	Sensor::setMockValue(SensorType::FuelPressureInjector, 100);
	EXPECT_FLOAT_EQ(100, dut.getFuelDifferentialPressure().value_or(-1));
	Sensor::setMockValue(SensorType::FuelPressureInjector, 200);
	EXPECT_FLOAT_EQ(200, dut.getFuelDifferentialPressure().value_or(-1));
	Sensor::setMockValue(SensorType::FuelPressureInjector, 300);
	EXPECT_FLOAT_EQ(300, dut.getFuelDifferentialPressure().value_or(-1));
}

TEST(InjectorModel, FailedPressureSensor) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	InjectorModelPrimary dut;

	// Reference pressure is 350kpa
	engineConfiguration->injectorCompensationMode = ICM_SensedRailPressure;

	// Sensor is broken!
	// We have to register a broken sensor because the fuel pressure comp system
	// has different logic for missing sensor
	MockSensor ms(SensorType::FuelPressureInjector);
	ms.invalidate();
	ms.Register();

	EXPECT_EQ(1.0f, dut.getInjectorFlowRatio());
}

TEST(InjectorModel, MissingPressureSensor) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	InjectorModelPrimary dut;

	// Reference pressure is 350kpa
	engineConfiguration->injectorCompensationMode = ICM_SensedRailPressure;

	// Sensor is missing!
	Sensor::resetMockValue(SensorType::FuelPressureInjector);

	int warningsBefore = eth.recentWarnings()->getCount();
	dut.getInjectorFlowRatio();
	int warningsAfter = eth.recentWarnings()->getCount();
	ASSERT_EQ(1, warningsAfter - warningsBefore);
	EXPECT_EQ(ObdCode::OBD_Fuel_Pressure_Sensor_Missing, getRecentWarnings()->get(0).Code);

	// Missing sensor should trigger a fatal as it's a misconfiguration
	//EXPECT_FATAL_ERROR(dut.getInjectorFlowRatio());
}

