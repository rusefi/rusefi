/**
 * @file start_stop.cpp
 * @brief Shared starter control and Start/Stop button engine control.
 *
 * Provides shared starter engagement/release operations and push-button behavior.
 * A button press cranks the engine (or stops a running engine), honoring the
 * relevant safety conditions.
 *
 * See test_start_stop.cpp
 */

#include "pch.h"

#include "start_stop.h"
#include "ignition_controller.h"
#include "board_overrides.h"

// The block must be refreshed at least this often, so a dead script cannot prevent starting
#define LUA_START_DISABLED_TIMEOUT_SEC 1.0f
// How long a button press waits for Lua to allow the start
#define START_REQUEST_LATCH_SEC 1.0f

#if EFI_SHAFT_POSITION_INPUT
void setStartDisabledByLua(bool isDisabled) {
	engine->startStopState.startDisabledByLua = isDisabled;
	engine->startStopState.startDisabledByLuaTimer.reset();
}

bool isStartDisabledByLua() {
	return engine->startStopState.startDisabledByLua
		&& !engine->startStopState.startDisabledByLuaTimer.hasElapsedSec(LUA_START_DISABLED_TIMEOUT_SEC);
}

void initStartStopButton() {
	/* startCrankingDuration is efitimesec_t, so we need to multiply it by 1000 to get milliseconds*/
	engine->startStopState.startStopButtonDebounce.init((engineConfiguration->startCrankingDuration*1000),
	  engineConfiguration->startStopButtonPin,
	  engineConfiguration->startStopButtonMode,
	  engineConfiguration->startRequestPinInverted);
}

void doStartCranking() {
		bool wasStarterEngaged = enginePins.starterControl.getAndSet(1);
		if (!wasStarterEngaged) {
#if EFI_ENGINE_CONTROL
		    getLimpManager()->shutdownController.cancelStop();
#endif // EFI_ENGINE_CONTROL
		    engine->startStopState.startStopStateLastPush.reset();
		    efiPrintf("Let's crank this engine for up to %d seconds via %s!",
		    		engineConfiguration->startCrankingDuration,
					hwPortname(engineConfiguration->starterControlPin));
		}
}

bool isStarterEngaged() {
	return enginePins.starterControl.getLogicValue();
}

bool doStopCranking() {
	const bool wasStarterEngaged = isStarterEngaged();
	enginePins.starterControl.setValue(0);
	// The write is dropped while the pin is owned by a bench test or HW QC mode,
	// see OutputPin::setValue. Report a release only if the starter really turned off.
	return wasStarterEngaged && !isStarterEngaged();
}

void startStopButtonToggle() {
	engine->engineState.startStopStateToggleCounter++;

	if (engine->rpmCalculator.isStopped()) {
	  doStartCranking();
	} else if (engine->rpmCalculator.isRunning()) {
		doScheduleStopEngine(StopRequestedReason::StartButton);
	}
}

static void disengageStarterIfNeeded() {
	if (engine->rpmCalculator.isRunning()) {
		// turn starter off once engine is now running!
		bool wasStarterEngaged = doStopCranking();
		if (wasStarterEngaged) {
			efiPrintf("Engine runs we can disengage the starter");
		}
	} else {
    	if (engine->startStopState.startStopStateLastPush.hasElapsedSec(engineConfiguration->startCrankingDuration)) {
    		bool wasStarterEngaged = doStopCranking();
    		if (wasStarterEngaged) {
    			efiPrintf("Cranking timeout %d seconds", engineConfiguration->startCrankingDuration);
    		}
    	}
    }
}

std::optional<setup_custom_bool_type> custom_board_isCrankingSuppressed;

// remove in July 2027
bool isCrankingSuppressed() {
	return {};
}

void slowStartStopButtonCallback() {
	// Always service an active starter before checks that can reject a new start.
	if (isStarterEngaged()) {
		disengageStarterIfNeeded();
	}

  if (!isIgnVoltage()) {
    // nothing to crank if we are powered only via USB
    engine->startStopState.timeSinceIgnitionPower.reset();
    return;
  } else if (engine->startStopState.isFirstTime) {
    // initialize when first time with proper power
    engine->startStopState.timeSinceIgnitionPower.reset();
    engine->startStopState.isFirstTime = false;
  }

    if (engine->startStopState.timeSinceIgnitionPower.getElapsedUs() < MS2US(engineConfiguration->startButtonSuppressOnStartUpMs)) {
        // where are odd cases of start button combined with ECU power source button we do not want to crank right on start
        return;
    }

  if (engine->rpmCalculator.isStopped()) {
    if (engineConfiguration->crankingCondition == CC_BRAKE && !engine->engineState.brakePedalState) {
      return;
    }
    if (engineConfiguration->crankingCondition == CC_CLUTCH && !engine->engineState.clutchUpState) {
      return;
    }
    if (engineConfiguration->crankingCondition == CC_CLUTCH_DOWN && !engine->engineState.clutchDownState) {
      return;
    }

    if (get_board_override_result(custom_board_isCrankingSuppressed, false)) {
      return;
    }
  }

	bool startStopState = engine->startStopState.startStopButtonDebounce.readPinEvent();

	if (startStopState && !engine->engineState.startStopState) {
		// we are here on transition from 0 to 1
		if (engine->rpmCalculator.isStopped() && isStartDisabledByLua()) {
			engine->startStopState.hasPendingStartRequest = true;
			engine->startStopState.pendingStartRequestTimer.reset();
		} else {
			startStopButtonToggle();
		}
	}
	// todo: we shall extract start_stop.txt from engine_state.txt
	engine->engineState.startStopState = startStopState;
	engine->engineState.startStopPhysicalState = engine->startStopState.startStopButtonDebounce.getPhysicalState();

	if (engine->startStopState.hasPendingStartRequest) {
		if (!engine->rpmCalculator.isStopped()) {
			engine->startStopState.hasPendingStartRequest = false;
		} else if (engine->startStopState.pendingStartRequestTimer.hasElapsedSec(START_REQUEST_LATCH_SEC)) {
			engine->startStopState.dropPendingStartRequest();
		} else if (!isStartDisabledByLua()) {
			engine->startStopState.hasPendingStartRequest = false;
			doStartCranking();
		}
	}
}
#endif // EFI_SHAFT_POSITION_INPUT
