// file start_stop.h

#pragma once

struct StartStopState {
  ButtonDebounce startStopButtonDebounce{"start_button"};
  Timer timeSinceIgnitionPower;
 	Timer startStopStateLastPush;

  bool isFirstTime = true;

};

void doStartCranking();
// Release the starter without changing the start timestamp or engine-stop window.
// Returns whether the starter was engaged; repeated calls are safe.
bool doStopCranking();
bool isStarterEngaged();
void startStopButtonToggle();
void initStartStopButton();
