# Ignition System Architecture

The ignition (spark) system determines when to charge (dwell) and fire (discharge) ignition coils based on engine position, RPM, and load.

## The Spark Pipeline

1.  **Timing Advance Calculation**: Core engine math in `algo/` determines the target advance (e.g., 20° BTDC) based on RPM and Load (MAP or TPS).
2.  **Dwell Calculation**: Normal running dwell is the RPM-based time multiplied by the battery voltage correction and the Dwell MAP adjustment percentage. Each stored byte represents 5 percentage points per count (5–1275%). Missing MAP uses 100%. Cranking and fixed-duty mode bypass both corrections. On startup or burn, a zero final MAP bin restores the eight-point 30–150 kPa axis and 100% values.
3.  **Angle Translation**: `engine_cycle/` translates the timing advance into a specific crank angle.
4.  **Event Generation**: Ignition events are created for each cylinder. An event consists of two actions: `START` (start dwelling) and `END` (fire spark).
5.  **Scheduling**: The `EventQueue` handles the execution of these actions at the precise crank angle or time.
6.  **Limp Management**: `LimpManager` can inhibit spark for RPM limiting, protection, or sync requirements.
7.  **Output Driver**: Coils are fired via digital outputs or specialized ignition drivers.

## Ignition Modes
- **Individual Coils (Sequential)**: One output per cylinder, fired every 720°.
- **Wasted Spark**: Outputs shared between companion cylinders, fired every 360°.
- **One Coil (Distributor)**: A single output fired for every cylinder.

## Key Files
- `firmware/controllers/engine_cycle/spark_logic.cpp`: Core scheduling and event generation.
- `firmware/controllers/algo/ignition/ignition_state.cpp`: Calculation of base timing and corrections (IAT, CLT, Knock).
- `firmware/controllers/engine_cycle/event_queue.cpp`: The high-precision scheduler.

## Rev-limit timing and ignition cuts

The [main rev limiter](rev_limiters.md) subtracts a relative timing retard
across the RPM hysteresis window when Cut spark on RPM limit is enabled and
timing mode is dynamic. It reaches maximum retard at the selected hard limit;
the separate full spark cut starts strictly above that limit. Fixed timing
bypasses this retard but does not bypass the hard cut. The guide covers
coolant-based limits, recovery boundaries and cut diagnostics.

## Launch timing and ignition cuts

[Launch control](launch_control.md) can replace running advance with an absolute
angle, optionally interpolated across the pre-launch RPM window. This value is
still subject to downstream timing corrections; fixed timing bypasses the
running-advance override. Launch spark skipping uses the hard limiter, reaching
100% at Launch RPM, while the separate `LimpManager` launch cut requires RPM
strictly above that target. See the launch guide for configuration, shared-input
flat-shift behavior and diagnostic boundaries.

## Burst knock retard

`BurstKnock` in `controllers/modules/burst_knock` uses the shared TPS AE detector
to request feed-forward retard without an acoustic knock event. The module runs
after `TpsAccelEnrichment::onNewValue()` in `Engine::periodicSlowCallback()`.
Its rate proxy is AE's largest adjacent TPS jump divided by
`max(tpsAccelLookback, 0.001)`, rather than an instantaneous derivative.
The selected AE fuel mode does not gate this timing correction.

While `isAboveAccelThreshold` is true, the module interpolates the 8×8 RPM/rate
table, clamps negative retard to zero, and resets the decay timer. Once false,
the last table value decays linearly from the last above-threshold sample.
Disabling clears the state on the next slow callback. Defaults are disabled,
zero table, one-second decay. Settings use the main configuration page.

`getAdvanceCorrections()` subtracts the result, preserving the existing fixed
timing bypass and cranking-correction switch. Telemetry is `isBurstKnockActive`,
`burstKnockRetard`, and `burstKnockTpsRate`. Tests in
`unit_tests/tests/ignition_injection/test_burst_knock.cpp` exercise the detector,
table, decay and ignition integration.

## Implementation Notes
- **BTDC vs ATDC**: Advance is typically measured in degrees Before Top Dead Center (BTDC). Internal math may use 0-720° cycle coordinates.
- **Coil duty limit** `[tag:coil_duty_limit]`: `checkCoilDutyCycle()` in `spark_logic.cpp` is a config-error producer run by `refreshConfigErrorState()`. Kept small on purpose (flash is tight): it judges the points of the dwell curve below `rpmHardLimit`, then the limit itself, and reports the lowest of those where dwell times sparks per coil reaches 100% of the engine cycle - so the reported RPM is a curve point or the rev limit, not the exact onset. Dwell uses the voltage correction at a fixed 12 V; the Dwell MAP adjustment, the CLT rev limit curve and the live battery voltage are not considered. Dwell duty mode is exempt. Past that point each spark ends the charge which the next spark has already started, so a shared coil only charges for dwell minus the gap between sparks (0.5 ms for 10.5 ms dwell in a 10 ms gap): the spark collapses just above 100%, while 95% still delivers full dwell. The runtime `CUSTOM_DWELL_TOO_LONG` warning in `prepareIgnitionSchedule()` only warns, nothing cuts spark. Tests: `ConfigErrorRefresh.distributorDwell*`.
- **Dwell Overlap**: rusEFI supports overlapping dwell events (where one coil starts charging before another finishes firing).
- **Wasted Spark on Odd Fire**: Specialized logic in `spark_logic.cpp` handles uneven firing intervals.

Use coilState1 coilState2 etc in logs (see unit_tests/test_results/readme.md for unit tests output) to
assert actual logic state.
