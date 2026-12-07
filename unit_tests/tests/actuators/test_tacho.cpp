#include "pch.h"

extern float getTachFreq(void);
extern float getTachDuty(void);

TEST(Actuators, Tachometer) {
    // This engine has a tach pin set - we need that
    EngineTestHelper eth(engine_type_e::MAZDA_MIATA_NB2, [](engine_configuration_s* cfg) {
                                                       		cfg->tachOutputPin = Gpio::E8; // arbitrary tachometer
                                                       	});

    // We don't actually care about ign/inj at all, just tach
    engineConfiguration->isInjectionEnabled = false;
    engineConfiguration->isIgnitionEnabled = false;

    // Configure tach pulse count
    // 5 PPR, 25% duty
    engineConfiguration->tachPulsePerRev = 4;
    engineConfiguration->tachPulseDuractionMs = 0.5f;
    engineConfiguration->tachPulseDurationAsDutyCycle = true;

    // Set predictable trigger settings
	engineConfiguration->trigger.type = trigger_type_e::TT_TOOTHED_WHEEL;
    engineConfiguration->trigger.customTotalToothCount = 8;
    engineConfiguration->trigger.customSkippedToothCount = 0;
    setCamOperationMode();
	eth.applyTriggerWaveform();

    // get the engine running - 6 revolutions
    eth.fireTriggerEvents(48);

    // ensure engine speed
	ASSERT_EQ(1500,  Sensor::getOrZero(SensorType::Rpm)) << "RPM";
    ASSERT_EQ(engine->triggerCentral.triggerState.getShaftSynchronized(), true);

	// Poke the fast callback to update the tach
	engine->periodicFastCallback();

    ASSERT_EQ(100, getTachFreq());
    ASSERT_EQ(0.5, getTachDuty());
}

// Same order as a burn: pins are re-registered first, then modules see the configuration change
static void burnTachConfiguration() {
	enginePins.unregisterPins();
	enginePins.tachOut.init();
	engine->module<TachometerModule>()->onConfigurationChange(&activeConfiguration);
	activeConfiguration = *engineConfiguration;
}

TEST(Actuators, TachometerPinAppliesWithoutRestart) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->tachPulsePerRev = 1;
	engineConfiguration->tachPulseDuractionMs = 1;
	engineConfiguration->tachPulseDurationAsDutyCycle = true;
	Sensor::setMockValue(SensorType::Rpm, 3000);
	EXPECT_FALSE(engine->module<TachometerModule>()->isPwmStarted());

	// first assignment after boot: 100% duty shows up on the pin
	engineConfiguration->tachOutputPin = Gpio::A0;
	burnTachConfiguration();
	ASSERT_TRUE(engine->module<TachometerModule>()->isPwmStarted());
	engine->module<TachometerModule>()->onFastCallback();
	EXPECT_EQ(50, getTachFreq());
	EXPECT_TRUE(efiReadPin(Gpio::A0));

	// move
	engineConfiguration->tachOutputPin = Gpio::B0;
	burnTachConfiguration();
	engine->module<TachometerModule>()->onFastCallback();
	EXPECT_TRUE(efiReadPin(Gpio::B0));

	// remove and assign again
	engineConfiguration->tachOutputPin = Gpio::Unassigned;
	burnTachConfiguration();
	engine->module<TachometerModule>()->onFastCallback();
	engineConfiguration->tachOutputPin = Gpio::A0;
	burnTachConfiguration();
	EXPECT_FALSE(efiReadPin(Gpio::A0));
	engine->module<TachometerModule>()->onFastCallback();
	EXPECT_TRUE(efiReadPin(Gpio::A0));
}
