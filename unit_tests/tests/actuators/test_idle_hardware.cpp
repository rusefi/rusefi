/**
 * @file test_idle_hardware.cpp
 *
 * Coverage for applyIACposition(): single solenoid vs double solenoid
 * (Subaru/BMW style "three wire") idle valve duty split, plus initIdleHardware()
 * stepper branches: step/dir driver, dual H-bridge and raw-output stepper - the
 * latter two claim DC motor pool slots ETB_COUNT+0/1, see
 * https://github.com/rusefi/rusefi/pull/9466 for the planned pool split.
 */

#include "pch.h"

#include "idle_hardware.h"
#include "dc_motors.h"
#include "stepper.h"

TEST(Actuators, IdleSingleSolenoid) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	engineConfiguration->isDoubleSolenoidIdle = false;
	// pretend a bench test is in progress so the valve is driven even while the engine is stopped
	engine->timeToStopIdleTest = getTimeNowUs() + MS2US(3000);

	applyIACposition(30);
	EXPECT_NEAR(0.30f, getIdleSolenoidOpenDutyForUnitTest(), EPS4D);

	applyIACposition(75);
	EXPECT_NEAR(0.75f, getIdleSolenoidOpenDutyForUnitTest(), EPS4D);
}

TEST(Actuators, IdleDoubleSolenoid) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	engineConfiguration->isDoubleSolenoidIdle = true;
	engine->timeToStopIdleTest = getTimeNowUs() + MS2US(3000);

	// duty is mapped into the 0.01..0.99 range: open = 0.01 + 0.98 * duty, close is complementary
	applyIACposition(30);
	EXPECT_NEAR(0.304f, getIdleSolenoidOpenDutyForUnitTest(), EPS4D);
	EXPECT_NEAR(0.696f, getIdleSolenoidCloseDutyForUnitTest(), EPS4D);

	// near the extremes both coils keep switching - neither goes to DC on/off
	applyIACposition(1);
	EXPECT_NEAR(0.0198f, getIdleSolenoidOpenDutyForUnitTest(), EPS4D);
	EXPECT_NEAR(0.9802f, getIdleSolenoidCloseDutyForUnitTest(), EPS4D);

	// at EXACTLY 0%/100% the nominal 0.01/0.99 endpoints land on
	// ZERO_PWM_THRESHOLD/FULL_PWM_THRESHOLD, which are inclusive, so the coils degrade to plain digital on/off
	applyIACposition(0);
	EXPECT_EQ(0, getIdleSolenoidOpenDutyForUnitTest());
	EXPECT_EQ(1, getIdleSolenoidCloseDutyForUnitTest());

	applyIACposition(100);
	EXPECT_EQ(1, getIdleSolenoidOpenDutyForUnitTest());
	EXPECT_EQ(0, getIdleSolenoidCloseDutyForUnitTest());
}

TEST(Actuators, IdleSingleSolenoidInit) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	engineConfiguration->useStepperIdle = false;
	engineConfiguration->isDoubleSolenoidIdle = false;
	engineConfiguration->idle.solenoidPin = Gpio::A7;
	engineConfiguration->idle.solenoidFrequency = 200;

	EXPECT_NO_FATAL_ERROR(initIdleHardware());

	engine->timeToStopIdleTest = getTimeNowUs() + MS2US(3000);
	applyIACposition(30);
	EXPECT_NEAR(0.30f, getIdleSolenoidOpenDutyForUnitTest(), EPS4D);
}

TEST(Actuators, IdleDoubleSolenoidRequiresSecondPin) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	engineConfiguration->useStepperIdle = false;
	engineConfiguration->isDoubleSolenoidIdle = true;
	engineConfiguration->idle.solenoidPin = Gpio::A7;
	engineConfiguration->idle.solenoidFrequency = 200;
	engineConfiguration->secondSolenoidPin = Gpio::Unassigned;

	EXPECT_FATAL_ERROR(initIdleHardware());
}

TEST(Actuators, StepDirStepperIdle) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	Sensor::setMockValue(SensorType::BatteryVoltage, 12);

	engineConfiguration->useStepperIdle = true;
	engineConfiguration->useHbridgesToDriveIdleStepper = false;
	engineConfiguration->useRawOutputToDriveIdleStepper = false;
	engineConfiguration->idleStepperTotalSteps = 200;
	engineConfiguration->idle.stepperStepPin = Gpio::C13;
	engineConfiguration->idle.stepperDirectionPin = Gpio::C14;

	EXPECT_NO_FATAL_ERROR(initIdleHardware());

	auto& iac = getIacMotorForUnitTest();

	// first iteration latches the initial (saved = 0) position, no parking needed
	iac.doIteration();
	EXPECT_EQ(0, iac.m_currentPosition);

	// 25% of 200 steps
	applyIACposition(25);
	EXPECT_FLOAT_EQ(50, iac.getTargetPosition());

	// the motor works its way toward the target one step per iteration
	iac.doIteration();
	iac.doIteration();
	iac.doIteration();
	EXPECT_EQ(3, iac.m_currentPosition);
	EXPECT_TRUE(isIdleMotorBusy());
}

static void initStepDirStepper(int totalSteps) {
	Sensor::setMockValue(SensorType::BatteryVoltage, 12);

	engineConfiguration->useStepperIdle = true;
	engineConfiguration->useHbridgesToDriveIdleStepper = false;
	engineConfiguration->useRawOutputToDriveIdleStepper = false;
	engineConfiguration->idleStepperTotalSteps = totalSteps;
	engineConfiguration->stepperForceParkingEveryRestart = true;
	engineConfiguration->idle.stepperStepPin = Gpio::C13;
	engineConfiguration->idle.stepperDirectionPin = Gpio::C14;

	EXPECT_NO_FATAL_ERROR(initIdleHardware());
}

TEST(Actuators, StepperFlipDirectionOffByDefault) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	EXPECT_FALSE(engineConfiguration->stepperFlipDirection);
	initStepDirStepper(200);
	auto& iac = getIacMotorForUnitTest();

	applyIACposition(0);
	EXPECT_FLOAT_EQ(0, iac.getTargetPosition());
	applyIACposition(25);
	EXPECT_FLOAT_EQ(50, iac.getTargetPosition());
	applyIACposition(100);
	EXPECT_FLOAT_EQ(200, iac.getTargetPosition());
}

TEST(Actuators, StepperFlipDirectionParksFullyOpen) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->stepperFlipDirection = true;
	initStepDirStepper(200);
	auto& iac = getIacMotorForUnitTest();

	// parking still ends at step 0...
	iac.doIteration();
	EXPECT_EQ(0, iac.m_currentPosition);

	// ...which is now the fully open end, so the valve is already there
	applyIACposition(100);
	EXPECT_FLOAT_EQ(0, iac.getTargetPosition());
	iac.doIteration();
	EXPECT_EQ(0, iac.m_currentPosition);
	EXPECT_FALSE(isIdleMotorBusy());

	// less air moves away from the parking end, and never past the total steps
	applyIACposition(75);
	EXPECT_FLOAT_EQ(50, iac.getTargetPosition());
	iac.doIteration();
	EXPECT_EQ(1, iac.m_currentPosition);
	applyIACposition(0);
	EXPECT_FLOAT_EQ(200, iac.getTargetPosition());
}

// full-step "two phase on" quadrature sequence of DualHBridgeStepper, see stepper_dual_hbridge.cpp
static void expectHbridgePhase(int phase) {
	static const float phaseA[] = { 1, 1, -1, -1 };
	static const float phaseB[] = { -1, 1, 1, -1 };

	// legacy invariant of the shared DC pool: the idle stepper is wired to the two
	// slots right after the ETBs
	DcMotor* motorA = getDcMotorForUnitTest(ETB_COUNT + 0);
	DcMotor* motorB = getDcMotorForUnitTest(ETB_COUNT + 1);

	EXPECT_FLOAT_EQ(phaseA[phase & 3], motorA->get()) << "phase A at step " << phase;
	EXPECT_FLOAT_EQ(phaseB[phase & 3], motorB->get()) << "phase B at step " << phase;
}

static void runHbridgeStepperIdleScenario() {
	Sensor::setMockValue(SensorType::BatteryVoltage, 12);

	engineConfiguration->useStepperIdle = true;
	engineConfiguration->idleStepperTotalSteps = 4;
	engineConfiguration->stepperNumMicroSteps = STEPPER_FULL;
	// force deterministic parking so the test does not depend on saved position
	engineConfiguration->stepperForceParkingEveryRestart = true;
	engineConfiguration->stepperParkingExtraSteps = 0;

	EXPECT_NO_FATAL_ERROR(initIdleHardware());

	auto& iac = getIacMotorForUnitTest();

	// motors untouched until the first iteration
	EXPECT_FLOAT_EQ(0, getDcMotorForUnitTest(ETB_COUNT + 0)->get());
	EXPECT_FLOAT_EQ(0, getDcMotorForUnitTest(ETB_COUNT + 1)->get());

	// first iteration parks the valve: idleStepperTotalSteps reverse steps back to phase 0
	iac.doIteration();
	EXPECT_EQ(0, iac.m_currentPosition);
	expectHbridgePhase(0);

	// 100% -> target is idleStepperTotalSteps
	applyIACposition(100);
	EXPECT_FLOAT_EQ(4, iac.getTargetPosition());

	// each iteration advances the quadrature sequence by exactly one step
	for (int step = 1; step <= 4; step++) {
		iac.doIteration();
		EXPECT_EQ(step, iac.m_currentPosition);
		expectHbridgePhase(step);
		EXPECT_TRUE(isIdleMotorBusy());
	}

	// once on target the motor goes to sleep and reports not busy
	iac.doIteration();
	EXPECT_EQ(4, iac.m_currentPosition);
	EXPECT_FALSE(isIdleMotorBusy());
}

TEST(Actuators, HbridgeStepperIdleDrivesDcPoolSlots) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	engineConfiguration->useHbridgesToDriveIdleStepper = true;

	runHbridgeStepperIdleScenario();
}

TEST(Actuators, RawOutputStepperIdleDrivesDcPoolSlots) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	// four push-pull outputs directly driving the stepper coils
	engineConfiguration->useRawOutputToDriveIdleStepper = true;
	engineConfiguration->stepper_raw_output[0] = Gpio::D0;
	engineConfiguration->stepper_raw_output[1] = Gpio::D1;
	engineConfiguration->stepper_raw_output[2] = Gpio::D2;
	engineConfiguration->stepper_raw_output[3] = Gpio::D3;

	runHbridgeStepperIdleScenario();
}

TEST(Actuators, IdleSolenoidsOffWhileEngineStopped) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	engineConfiguration->isDoubleSolenoidIdle = true;

	// while a bench test is active the valves are driven despite the engine being stopped
	engine->timeToStopIdleTest = getTimeNowUs() + MS2US(3000);
	applyIACposition(50);
	EXPECT_NEAR(0.50f, getIdleSolenoidOpenDutyForUnitTest(), EPS4D);
	EXPECT_NEAR(0.50f, getIdleSolenoidCloseDutyForUnitTest(), EPS4D);

	// engine stopped and no bench test -> both solenoids off to be quieter and save power
	engine->timeToStopIdleTest = 0;
	applyIACposition(50);
	EXPECT_EQ(0, getIdleSolenoidOpenDutyForUnitTest());
	EXPECT_EQ(0, getIdleSolenoidCloseDutyForUnitTest());
}

/**
 * #9123: some valves need to rest at a position rather than de-energized while the engine is
 * stopped. Off-while-stopped stays the default; opting in keeps driving the valve to the position
 * the idle controller already computed, and only for a bounded time - holding a solenoid
 * energized with the engine off drains the battery and can overheat the coil.
 */
TEST(Actuators, IdleSolenoidHeldWhileEngineStopped) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	engineConfiguration->isDoubleSolenoidIdle = true;
	engine->timeToStopIdleTest = 0;

	// default: engine stopped means both solenoids off, unchanged from before
	engineConfiguration->keepIdleSolenoidWhenStopped = false;
	applyIACposition(50);
	EXPECT_EQ(0, getIdleSolenoidOpenDutyForUnitTest());
	EXPECT_EQ(0, getIdleSolenoidCloseDutyForUnitTest());

	// opted in, but this ECU has never seen the engine turn: nothing to hold after, stay off
	engineConfiguration->keepIdleSolenoidWhenStopped = true;
	applyIACposition(50);
	EXPECT_EQ(0, getIdleSolenoidOpenDutyForUnitTest());
	EXPECT_EQ(0, getIdleSolenoidCloseDutyForUnitTest());

	// the engine turned and stopped 5 seconds ago: still driven to the requested position
	engine->triggerCentral.m_lastEventTimer.reset();
	eth.moveTimeForwardSec(5);
	ASSERT_FALSE(engine->triggerCentral.engineMovedRecently());
	applyIACposition(50);
	EXPECT_NEAR(0.50f, getIdleSolenoidOpenDutyForUnitTest(), EPS4D);
	EXPECT_NEAR(0.50f, getIdleSolenoidCloseDutyForUnitTest(), EPS4D);

	// past the timeout: switched off despite the option, to protect the coil and the battery
	eth.moveTimeForwardSec(IDLE_SOLENOID_HOLD_TIMEOUT_SEC);
	applyIACposition(50);
	EXPECT_EQ(0, getIdleSolenoidOpenDutyForUnitTest());
	EXPECT_EQ(0, getIdleSolenoidCloseDutyForUnitTest());
}

TEST(Actuators, IdleSingleSolenoidHeldWhileEngineStopped) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	engineConfiguration->isDoubleSolenoidIdle = false;
	engine->timeToStopIdleTest = 0;

	engineConfiguration->keepIdleSolenoidWhenStopped = false;
	applyIACposition(70);
	EXPECT_EQ(0, getIdleSolenoidOpenDutyForUnitTest());

	engineConfiguration->keepIdleSolenoidWhenStopped = true;
	engine->triggerCentral.m_lastEventTimer.reset();
	eth.moveTimeForwardSec(5);
	applyIACposition(70);
	EXPECT_NEAR(0.70f, getIdleSolenoidOpenDutyForUnitTest(), EPS4D);

	eth.moveTimeForwardSec(IDLE_SOLENOID_HOLD_TIMEOUT_SEC);
	applyIACposition(70);
	EXPECT_EQ(0, getIdleSolenoidOpenDutyForUnitTest());
}

// Same order as a burn: pins are re-registered first, then applyNewHardwareSettings() reaches idle hardware
static void burnIdleSolenoidConfiguration() {
	enginePins.unregisterPins();
	enginePins.idleSolenoidPin.init();
	enginePins.secondIdleSolenoidPin.init();
	startIdleSolenoidPwm();
	activeConfiguration = *engineConfiguration;
}

TEST(Actuators, IdleSolenoidSettingsApplyWithoutRestart) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->useStepperIdle = false;
	engineConfiguration->isDoubleSolenoidIdle = false;
	engineConfiguration->idle.solenoidFrequency = 200;
	engine->timeToStopIdleTest = getTimeNowUs() + MS2US(3000);
	auto& open = getIdleSolenoidOpenPwmForUnitTest();
	auto& close = getIdleSolenoidClosePwmForUnitTest();

	// ECU start without an idle pin
	initIdleHardware();
	EXPECT_FALSE(open.isStarted());

	// first assignment
	engineConfiguration->idle.solenoidPin = Gpio::A7;
	burnIdleSolenoidConfiguration();
	ASSERT_TRUE(open.isStarted());
	EXPECT_FALSE(close.isStarted());
	EXPECT_NEAR(200, open.getFrequencyHz(), 0.5f);
	applyIACposition(100);
	EXPECT_TRUE(efiReadPin(Gpio::A7));

	// frequency change does not restart the PWM cycle
	int iteration = open.safe.iteration;
	engineConfiguration->idle.solenoidFrequency = 300;
	burnIdleSolenoidConfiguration();
	EXPECT_NEAR(300, open.getFrequencyHz(), 0.5f);
	EXPECT_EQ(iteration, open.safe.iteration);

	// double solenoid enabled later
	engineConfiguration->isDoubleSolenoidIdle = true;
	engineConfiguration->secondSolenoidPin = Gpio::B0;
	burnIdleSolenoidConfiguration();
	ASSERT_TRUE(close.isStarted());
	applyIACposition(0);
	EXPECT_FALSE(efiReadPin(Gpio::A7));
	EXPECT_TRUE(efiReadPin(Gpio::B0));

	// back to single: second coil goes off and stays off
	engineConfiguration->isDoubleSolenoidIdle = false;
	burnIdleSolenoidConfiguration();
	EXPECT_FALSE(efiReadPin(Gpio::B0));
	EXPECT_TRUE(close.isHeldOff());
	applyIACposition(100);
	EXPECT_TRUE(efiReadPin(Gpio::A7));

	// pin move
	engineConfiguration->idle.solenoidPin = Gpio::A6;
	burnIdleSolenoidConfiguration();
	applyIACposition(100);
	EXPECT_TRUE(efiReadPin(Gpio::A6));
}

TEST(Actuators, StepperTargetPositionAbove255Steps) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);

	getIacMotorForUnitTest().setTargetPosition(410);
	engine->module<IdleController>()->getIdlePosition(0);

	// FIXME: the output channel is 8 bits wide while idleStepperTotalSteps allows up to 3000 steps
	EXPECT_EQ(410 - 256, engine->outputChannels.idleStepperTargetPosition);

	resetIdleHardwareForUnitTest();
}
