# Engine state machine and shift recognition

`EngineStateMachine` in `controllers/modules/engine_state_machine` classifies
operating state at the slow-callback cadence. It always runs: there is no enable
setting, and features consuming its output have their own.
Settings live on the main configuration page. The module uses the launch and
idle controllers, reports operating-state and shift flags, and optionally
selects STFT regions. Actuator behavior belongs to the features consuming those
flags.

## Primary state and display overlays

The priority order is Off, Cranking, WOT, AE-driven Transient, RPM-rate
Accelerating/Decelerating, then IdleController phase. WOT uses
`DriverThrottleIntent > smWotTpsThreshold` (default 90%). Driver throttle intent
comes from the pedal on electronic-throttle setups and TPS on cable-throttle
setups. AE's acceleration or deceleration threshold requests Transient, held for
`smTransientHoldTimeMs` after the last qualifying sample.

IdleController phase maps CrankToIdleTaper to Afterstart and Idling to Idle.
Coasting maps to Overrun only with throttle below `coastingFuelCutTps`, RPM above
`coastingFuelCutRpmHigh`, and an engaged transmission. Otherwise it stays
Coasting. Running with closed throttle above a nonzero `maxIdleVss` also maps to
Coasting; the remaining case is Cruising. Without idle control, the phase
fallback is Running.

`[tag:rpm_rate]` The state machine and instant RPM use `RpmRateCalculator`
with separate histories. The state machine samples cached RPM at the slow
callback and computes `engineSmRpmRate` over `smRpmRateWindowMs` (100 ms by
default, 50 ms minimum). It holds the rate between updates. Classification
uses the previous callback's value. Sampling continues without clutch switches
and during flat-shift torque reduction.

With `alwaysInstantRpm`, `RpmCalculator::onSlowCallback()` computes
`rpmAcceleration` from the latest RPM and trigger timestamp on each callback,
even with the state machine disabled. Using trigger timestamps accounts for
uneven tooth spacing and callback delays. The first sample after a stop and
callbacks without a new tooth report zero. Cycle RPM uses its own per-cycle
calculation. Only the TunerStudio `rpmAcceleration` output is limited to the
signed 16-bit range.

Zero acceleration/deceleration thresholds disable those respective states.
Acceleration can be held for `smAccelHoldMs`; a coasting phase breaks that hold.
Decelerating requires valid vehicle speed and a valid neutral/unknown
DetectedGear value of zero. Overrun checks configured clutch pins independently
of shift-direction selections. Selections also identify virtual switches, and
the second-switch option includes the complementary input. Either available
switch indicating disengagement prevents Overrun; with no inputs it defaults
to engaged.

`getCurrentState()` returns the primary state. `engineSmCurrentState` is the
display state: Upshifting overrides Downshifting, which overrides LaunchControl,
which overrides the primary state. Primary bits remain available during those
overlays. Flat-shift torque reduction provides an authoritative upshift and
torque-reduction flag. Temperature flags classify CLT below the cold threshold,
above the hot threshold, or in between; invalid CLT falls back to Operating.

## Shift recognition

Clutch Up is true with the pedal at rest; its falling edge opens a shift window.
Clutch Down is true at full press; its rising edge opens a window. Each
direction can select either switch or None. A single configured direction trusts
its switch; two configured directions require accumulated rate evidence. When
both share a switch, the accumulator sign selects the candidate direction.

The accumulator is bounded to -100..100. RPM mode builds positive evidence in
Accelerating and negative evidence while RPM falls. VSS mode integrates signed
vehicle-speed changes and requires valid VSS. In VSS mode, the numeric
acceleration/deceleration thresholds also serve as km/h/s normalization values;
primary-state classification continues to interpret them as RPM/s. Idle, launch
and flat-shift torque reduction do not build new evidence. The first sample
establishes an anchor. Invalid VSS clears evidence and requires a new anchor
when valid speed returns, avoiding artificial acceleration/deceleration.

Gain and decay use elapsed seconds. `smAccumulatorSnapTimeMs` optionally clears
opposite-sign evidence after sustained Accelerating or Decelerating/Overrun.
Evidence freezes during an open clutch window. Release closes the window and
clears its accumulator; a window also expires after more than 3000 ms.

With `smSecondClutchSwitchAvailable`, the complementary switch can open the
window early; Clutch Down release can close a Clutch Up window early. Confirmed
direction can be held by `smShiftLatchTimeMs`, with optional extension on a new
full Clutch Down press. Clutch Up at rest always cancels the shift overlay.
Losing valid VSS cancels VSS-mode windows and latches. The first usable clutch
sample after reset, sensor loss or a detection gap establishes switch history
without synthesizing a press edge. A held pedal must be released and pressed
again to open a new window.

Known limitation: with Clutch Up selected for upshifts and Clutch Down for
downshifts, a pedal press opens the window on the Clutch Up edge as an upshift
candidate and the following Clutch Down edge is ignored, so downshifts are not
recognized. Selecting the same switch for both directions avoids this.

Engine stop and configuration changes clear flags, windows, latches,
accumulators, RPM samples and hold timers. The reset reports Off until the next
callback classifies current inputs. Off and Cranking callbacks clear history and do not
publish launch or shift overlays.

## STFT integration

Enabling `stateBasedStft` replaces RPM/load region selection. Idle, Afterstart and Coasting select the idle cell;
Overrun selects overrun; WOT selects power; all remaining primary states select
cruise. Existing per-region gains, limits and learning gates are unchanged.
The fast fuel loop observes the latest completed slow-callback state.

## DFCO integration

[State-aware DFCO](fueling_system.md#overrun-and-deceleration-fuel-cut) consumes
the latest Decelerating and up/downshift flags in the fast loop. Decel fuel cut
also permits a raw RPM-rate fallback when no vehicle-speed sensor is configured;
that fallback does not change primary-state classification. Overrun fuel-cut
eligibility is evaluated independently of the SM's physical Overrun state.

Flat shift reports an upshift without any shift-direction switch selected, so it
also suppresses fuel cut. With `torqueReductionArmingApp` at zero this includes a
clutch press with the throttle closed.

## Regression coverage

`unit_tests/tests/engine_state_machine/test_engine_state_machine.cpp` covers
history reset/rearming after stop and burn; independent RPM sampling;
launch-time evidence suppression; initial and recovered VSS samples; VSS loss
during a latched shift; both physical clutch inputs and Overrun classification;
and suppression of overlays while stopped or cranking.
`HeldClutchDoesNotCreateFreshShiftAfterBurn` checks that burning settings with
the pedal held does not invent a press edge or revive an expired shift.

The suite also covers state priority, transient hold, rate cadence, clutch
edges, accumulator direction, latches, stale-window timeout and temperature
overlays.
`unit_tests/tests/test_stft.cpp` covers region mapping, threshold fallback,
learning in the cell of the state, and the cruise cell used between a burn and
the next slow callback.

`DefaultConsumersIgnoreEngineState` in
`unit_tests/tests/ignition_injection/test_fuelCut.cpp` drives through every
fueling region and checks that the state does not affect fuel trim region, fuel
cut or target lambda while its consumers are at their defaults.

## Tune migration

[tag:engine_state_machine_migration] Tunes can come from firmware with a
`useEngineStateMachine` setting. When it was disabled, `EngineStateMachineMigrator`
in the Java console turns off state-based STFT and WOT enrichment, changes fuel
cut mode Both to Overrun, and disables fuel cut when the mode was Decel, since none
of those had any effect. Loading such a tune directly in TunerStudio bypasses this.
