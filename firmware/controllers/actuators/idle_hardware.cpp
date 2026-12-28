/**
 * @file    idle_hardware.cpp
 * @brief   Idle Air Control valve hardware
 *
 * @date November 3, 2020
 *
 * This is just the hardware interface - deciding where to put the valve happens in idle_thread.cpp
 */

#include "pch.h"

#if EFI_IDLE_CONTROL
#include "idle_hardware.h"

#include "electronic_throttle.h"

#include "dc_motors.h"
#include "stepper.h"

#if EFI_STEPPER_MOTOR
/* Storing two following structs in CCM memory cause HardFault (at least on F4)
 * This need deep debuging. Until it is moved out of CMM. */
static StepDirectionStepper iacStepperHw /*CCM_OPTIONAL*/;
static DualHBridgeStepper iacHbridgeHw /*CCM_OPTIONAL*/;
StepperMotor iacMotor CCM_OPTIONAL;
#endif // EFI_STEPPER_MOTOR

static ConfigurablePwm idleSolenoidOpen("idle open");
static ConfigurablePwm idleSolenoidClose("idle close");

#if EFI_UNIT_TEST
static float getEffectiveDuty(const SimplePwm& pwm) {
	// near-zero and near-full duty do not update the state sequence, they only switch the mode
	if (pwm.mode == PM_ZERO) {
		return 0;
	}
	if (pwm.mode == PM_FULL) {
		return 1;
	}
	return pwm.seq.getSwitchTime(0);
}

float getIdleSolenoidOpenDutyForUnitTest() {
	return getEffectiveDuty(idleSolenoidOpen);
}

float getIdleSolenoidCloseDutyForUnitTest() {
	return getEffectiveDuty(idleSolenoidClose);
}
#endif // EFI_UNIT_TEST

void applyIACposition(percent_t position) {
	/**
	 * currently idle level is an percent value (0-100 range), and PWM takes a float in the 0..1 range
	 * todo: unify?
	 */
	float duty = PERCENT_TO_DUTY(position);

#if EFI_ELECTRONIC_THROTTLE_BODY
	setEtbIdlePosition(position);
#endif // EFI_ELECTRONIC_THROTTLE_BODY

	if (engineConfiguration->useStepperIdle) {
#if EFI_STEPPER_MOTOR
		// Step 0 is always the parking end. When flipped, that end is fully open: a higher idle
		// position still means more air, only the end the valve parks at changes.
		float stepperDuty = engineConfiguration->stepperFlipDirection ? 1 - duty : duty;
		iacMotor.setTargetPosition(stepperDuty * engineConfiguration->idleStepperTotalSteps);
#endif // EFI_STEPPER_MOTOR
	} else {
		// if not spinning or running a bench test, turn off the idle valve(s) to be quieter and save power
#if EFI_SHAFT_POSITION_INPUT
		if (!engine->triggerCentral.engineMovedRecently() && engine->timeToStopIdleTest == 0) {
			// #9123: optionally keep driving the valve for a bounded time after the engine stops,
			// for valves which need to rest somewhere other than de-energized. The position is
			// whatever the idle controller already computed: at 0 rpm the phase is Cranking, so
			// closed loop is 0 and the open loop is the cranking CLT curve - an existing
			// calibration, not a new one.
			// hasElapsedSec (not a comparison against getSecondsSinceTriggerEvent, which saturates
			// at 2^32 ticks - under 26 seconds on some ports), so a freshly booted ECU which has
			// never seen the engine turn holds nothing.
			if (!engineConfiguration->keepIdleSolenoidWhenStopped
					|| engine->triggerCentral.m_lastEventTimer.hasElapsedSec(IDLE_SOLENOID_HOLD_TIMEOUT_SEC)) {
				idleSolenoidOpen.setSimplePwmDutyCycle(0);
				idleSolenoidClose.setSimplePwmDutyCycle(0);
				return;
			}
		}
#endif // EFI_SHAFT_POSITION_INPUT

		if (!engineConfiguration->isDoubleSolenoidIdle) {
			idleSolenoidOpen.setSimplePwmDutyCycle(duty);
		} else {
			// use 0.01..0.99 range
			float idle_range = 0.98f; // move to config?

			float idle_open = 0.01f + idle_range * duty;
			float idle_close = 0.01f + idle_range * (1.0f - duty);

			idleSolenoidOpen.setSimplePwmDutyCycle(idle_open);
			idleSolenoidClose.setSimplePwmDutyCycle(idle_close);
		}
	}
}

bool isIdleHardwareRestartNeeded() {
	if (isConfigurationChanged(etbFunctions[0]) || isConfigurationChanged(etbFunctions[1])) {
		// ETB ownership is boot-only, so its pins are not available to idle hardware until restart.
		return false;
	}

	// stepper hardware only: solenoid settings are applied by startIdleSolenoidPwm() on every burn
	return  isConfigurationChanged(stepperEnablePin) ||
			isConfigurationChanged(stepperEnablePinMode) ||
			isConfigurationChanged(idle.stepperStepPin) ||
			isConfigurationChanged(useStepperIdle) ||
			isConfigurationChanged(useRawOutputToDriveIdleStepper) ||
			isConfigurationChanged(stepper_raw_output[0])  ||
			isConfigurationChanged(stepper_raw_output[1])  ||
			isConfigurationChanged(stepper_raw_output[2])  ||
			isConfigurationChanged(stepper_raw_output[3]);
}

/**
 * Runs on ECU start and on every configuration change, after output pins are registered.
 * Both PWM drivers start the first time they are needed and are never restarted; a solenoid which
 * is not in use (stepper idle, single solenoid mode, no pin) is held off.
 */
void startIdleSolenoidPwm() {
	bool useSolenoid = !engineConfiguration->useStepperIdle && isBrainPinValid(engineConfiguration->idle.solenoidPin);
	bool useSecondSolenoid = useSolenoid && engineConfiguration->isDoubleSolenoidIdle;

	if (useSecondSolenoid && !isBrainPinValid(engineConfiguration->secondSolenoidPin)) {
		criticalError("Second idle pin should be configured for double solenoid mode.");
		return;
	}

	float frequency = engineConfiguration->idle.solenoidFrequency;
	// the idle controller is about to take over, meanwhile this is where a just started valve rests
	float initialDuty = PERCENT_TO_DUTY(config->cltIdleCorrTable[0][0]);

	// todo: even for double-solenoid mode we can probably use same single SimplePWM
	bool wasStarted = idleSolenoidOpen.isStarted();
	idleSolenoidOpen.startOrUpdate("Idle Valve Open",
		&engine->scheduler,
		&enginePins.idleSolenoidPin,
		useSolenoid ? engineConfiguration->idle.solenoidPin : Gpio::Unassigned,
		frequency);
	if (!wasStarted && idleSolenoidOpen.isStarted()) {
		idleSolenoidOpen.setSimplePwmDutyCycle(initialDuty);
	}

	wasStarted = idleSolenoidClose.isStarted();
	idleSolenoidClose.startOrUpdate("Idle Valve Close",
		&engine->scheduler,
		&enginePins.secondIdleSolenoidPin,
		useSecondSolenoid ? engineConfiguration->secondSolenoidPin : Gpio::Unassigned,
		frequency);
	if (!wasStarted && idleSolenoidClose.isStarted()) {
		idleSolenoidClose.setSimplePwmDutyCycle(initialDuty);
	}
}

bool isIdleMotorBusy() {
	if (!engineConfiguration->useStepperIdle) {
		// todo: check other motor types?
		return false;
	}
#if EFI_STEPPER_MOTOR
	return iacMotor.isBusy();
#else
	return false;
#endif // EFI_STEPPER_MOTOR
}

void initIdleHardware() {
	if (engineConfiguration->useStepperIdle) {
#if EFI_STEPPER_MOTOR
		StepperHw* hw;

		if (engineConfiguration->useRawOutputToDriveIdleStepper) {
		  // four Push-Pull outputs to directly drive stepper idle air valve coils
			auto motorA = initDcMotor(engineConfiguration->stepper_raw_output[0],
				engineConfiguration->stepper_raw_output[1], ETB_COUNT + 0);
			auto motorB = initDcMotor(engineConfiguration->stepper_raw_output[2],
				engineConfiguration->stepper_raw_output[3], ETB_COUNT + 1);

			iacHbridgeHw.initialize(
				motorA,
				motorB,
				engineConfiguration->idleStepperReactionTime
			);

			hw = &iacHbridgeHw;
		} else if (engineConfiguration->useHbridgesToDriveIdleStepper) {
			auto motorA = initDcMotor("DC dis-1", engineConfiguration->stepperDcIo[0],
				ETB_COUNT + 0, engineConfiguration->stepper_dc_use_two_wires);
			auto motorB = initDcMotor("DC dis-2", engineConfiguration->stepperDcIo[1],
				ETB_COUNT + 1, engineConfiguration->stepper_dc_use_two_wires);

			iacHbridgeHw.initialize(
				motorA,
				motorB,
				engineConfiguration->idleStepperReactionTime
			);

			hw = &iacHbridgeHw;
		} else {
			// like DRV8825?
			iacStepperHw.initialize(
				engineConfiguration->idle.stepperStepPin,
				engineConfiguration->idle.stepperDirectionPin,
				engineConfiguration->stepperDirectionPinMode,
				engineConfiguration->idleStepperReactionTime,
				engineConfiguration->stepperEnablePin,
				engineConfiguration->stepperEnablePinMode
			);

			hw = &iacStepperHw;
		}

		iacMotor.initialize(hw, engineConfiguration->idleStepperTotalSteps);
#else
		configError("Stepper idle is not supported by this firmware");
#endif // EFI_STEPPER_MOTOR
	}

	startIdleSolenoidPwm();
}

#if EFI_UNIT_TEST
#include <new>

StepperMotorBase& getIacMotorForUnitTest() {
	return iacMotor;
}

ConfigurablePwm& getIdleSolenoidOpenPwmForUnitTest() {
	return idleSolenoidOpen;
}

ConfigurablePwm& getIdleSolenoidClosePwmForUnitTest() {
	return idleSolenoidClose;
}

void resetIdleHardwareForUnitTest() {
	idleSolenoidOpen.resetForUnitTest();
	idleSolenoidClose.resetForUnitTest();
	// these objects are file-scope statics: reconstruct them so every test starts from scratch
	new (&iacStepperHw) StepDirectionStepper();
	new (&iacHbridgeHw) DualHBridgeStepper();
	new (&iacMotor) StepperMotor();
}
#endif // EFI_UNIT_TEST

#endif // EFI_IDLE_CONTROL
