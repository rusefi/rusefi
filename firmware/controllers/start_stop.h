// file start_stop.h

#pragma once

struct StartStopState {
  ButtonDebounce startStopButtonDebounce{"start_button"};
  Timer timeSinceIgnitionPower;
 	Timer startStopStateLastPush;

  bool isFirstTime = true;

  // Lua startDisabled(true). Expires unless the script keeps calling it, see isStartDisabledByLua()
  bool startDisabledByLua = false;
  Timer startDisabledByLuaTimer;

  // A button press rejected only by Lua is remembered for a short time: permission
  // from a CAN security module often arrives just after the press.
  bool hasPendingStartRequest = false;
  Timer pendingStartRequestTimer;

  // The rejected press must not make the button ignore the next one
  void dropPendingStartRequest() {
    if (hasPendingStartRequest) {
      hasPendingStartRequest = false;
      startStopButtonDebounce.clearTimeout();
    }
  }

  void resetLua() {
    startDisabledByLua = false;
    dropPendingStartRequest();
  }
};

void doStartCranking();
// Release the starter without changing the start timestamp or engine-stop window.
// Returns whether this call released an engaged starter; repeated calls are safe.
// A bench test or HW QC mode owning the pin keeps the starter engaged and returns false.
bool doStopCranking();
bool isStarterEngaged();
void startStopButtonToggle();
void setStartDisabledByLua(bool isDisabled);
bool isStartDisabledByLua();
void initStartStopButton();
