#include "pch.h"

#include "alternator_controller.h"

using ::testing::StrictMock;
using ::testing::Return;

TEST(Alternator, observePlant) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	AlternatorController dut;

	Sensor::setMockValue(SensorType::BatteryVoltage, 13);
	EXPECT_EQ(13, dut.observePlant().value_or(0));
}

TEST(Alternator, openLoop) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	AlternatorController dut;
	engineConfiguration->acRelayAlternatorDutyAdder = 15;

	EXPECT_EQ(dut.getOpenLoop(10).value_or(-1), 0);

	// turn on AC!
	engine->module<AcController>()->acButtonState = true;
	EXPECT_EQ(dut.getOpenLoop(10).value_or(-1), 15);
}

TEST(Alternator, ClosedLoop) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	AlternatorController dut;

	engineConfiguration->alternatorControl.pFactor = 1.5f;
	engineConfiguration->alternatorControl.iFactor = 0;
	engineConfiguration->alternatorControl.dFactor = 0;
	engineConfiguration->alternatorControl.offset = 0;	
	// apply PID settings
	dut.update();

	// Target of 30 with position 20 should yield positive duty, P=1.5 means 15% duty for 10% error
	EXPECT_EQ(dut.getClosedLoop(30, 20).value_or(0), 15);
}

// Same order as a burn: pins are re-registered first, then modules see the configuration change
static void burnAlternatorConfiguration() {
	enginePins.unregisterPins();
	enginePins.alternatorPin.init();
	engine->module<AlternatorController>()->onConfigurationChange(&activeConfiguration);
	activeConfiguration = *engineConfiguration;
}

static void requestAlternatorDuty(float percent) {
	engine->module<AlternatorController>()->setOutput(percent);
}

TEST(Alternator, pwmNotStartedWithoutPin) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	EXPECT_FALSE(engine->module<AlternatorController>()->isPwmStarted());
}

TEST(Alternator, pinAssignedAfterBootStartsPwm) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->alternatorPwmFrequency = 300;

	engineConfiguration->alternatorControlPin = Gpio::A0;
	burnAlternatorConfiguration();

	ASSERT_TRUE(engine->module<AlternatorController>()->isPwmStarted());
	EXPECT_NEAR(300, engine->module<AlternatorController>()->getPwmFrequencyHz(), 0.5f);
	EXPECT_FALSE(efiReadPin(Gpio::A0));

	requestAlternatorDuty(100);
	EXPECT_TRUE(efiReadPin(Gpio::A0));
}

TEST(Alternator, pwmFollowsPinMovedAndRemoved) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->alternatorPwmFrequency = 300;
	engineConfiguration->alternatorControlPin = Gpio::A0;
	burnAlternatorConfiguration();
	requestAlternatorDuty(100);
	ASSERT_TRUE(efiReadPin(Gpio::A0));

	engineConfiguration->alternatorControlPin = Gpio::B0;
	burnAlternatorConfiguration();
	requestAlternatorDuty(100);
	EXPECT_TRUE(efiReadPin(Gpio::B0));

	engineConfiguration->alternatorControlPin = Gpio::Unassigned;
	burnAlternatorConfiguration();
	EXPECT_TRUE(engine->module<AlternatorController>()->isPwmStarted());

	// and back again: the driver started on the first assignment is reused
	engineConfiguration->alternatorControlPin = Gpio::A0;
	burnAlternatorConfiguration();
	EXPECT_FALSE(efiReadPin(Gpio::A0));
	requestAlternatorDuty(100);
	EXPECT_TRUE(efiReadPin(Gpio::A0));
}

TEST(Alternator, frequencyChangeAppliesToRunningPwm) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->alternatorPwmFrequency = 300;
	engineConfiguration->alternatorControlPin = Gpio::A0;
	burnAlternatorConfiguration();

	engineConfiguration->alternatorPwmFrequency = 150;
	burnAlternatorConfiguration();
	EXPECT_NEAR(150, engine->module<AlternatorController>()->getPwmFrequencyHz(), 0.5f);

	// below 1 Hz pauses the output instead of tripping the PWM period assert
	engineConfiguration->alternatorPwmFrequency = 0;
	burnAlternatorConfiguration();
	EXPECT_EQ(0, engine->module<AlternatorController>()->getPwmFrequencyHz());

	engineConfiguration->alternatorPwmFrequency = 200;
	burnAlternatorConfiguration();
	EXPECT_NEAR(200, engine->module<AlternatorController>()->getPwmFrequencyHz(), 0.5f);
}

TEST(Alternator, pwmStartsOnceFrequencyBecomesUsable) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->alternatorPwmFrequency = 0;
	engineConfiguration->alternatorControlPin = Gpio::A0;
	burnAlternatorConfiguration();
	EXPECT_FALSE(engine->module<AlternatorController>()->isPwmStarted());

	engineConfiguration->alternatorPwmFrequency = 300;
	burnAlternatorConfiguration();
	EXPECT_TRUE(engine->module<AlternatorController>()->isPwmStarted());
}
