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
// Returns whether this call released an engaged starter; repeated calls are safe.
// A bench test or HW QC mode owning the pin keeps the starter engaged and returns false.
bool doStopCranking();
bool isStarterEngaged();
void startStopButtonToggle();
void initStartStopButton();
