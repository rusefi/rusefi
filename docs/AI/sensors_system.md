# Sensor Framework Architecture

The sensor framework decouples sensor *producers* (ADC, CAN, frequency inputs, Lua) from *consumers* (fueling, ignition, ETB, logging). Every sensor is registered under a `SensorType` key and read through a uniform static API — consumers never know where a value comes from.

## The Sensor Pipeline

1.  **Acquisition**: Raw input arrives — slow ADC scan, fast (crank-synchronous) ADC, CAN frame, EXTI edge, or Lua script.
2.  **Conversion**: A `SensorConverter` turns the raw value into engineering units (linear, thermistor, table lookup, or a `FuncChain` composing several).
3.  **Storage**: `StoredValueSensor::setValidValue()` / `invalidate()` stores the result with a timestamp; a per-sensor timeout invalidates stale values.
4.  **Composition**: Optional wrappers combine sensors — `RedundantSensor` (two channels must agree, returns average), `FallbackSensor` (primary else fallback), `ProxySensor` (re-expose/filter under another type).
5.  **Consumption**: Control code calls `Sensor::get(type)` (returns `SensorResult`) or `Sensor::getOrZero(type)`; `status_loop.cpp` copies values into output channels for TunerStudio/logs.

## Core API (`firmware/controllers/sensors/core/sensor.h`)

- `Sensor::get(SensorType)` returns `SensorResult` = `expected<float>` — valid value or an `UnexpectedCode` (`Timeout`, `High`, `Low`, `Inconsistent`, `Configuration`).
- `Sensor::getOrZero(type)` is the dominant consumer call; `getOrDefault(type, low, def, high)` maps High/Low codes to clamp values (used for Lambda).
- `Register()` installs a sensor instance into the registry; double registration is a `firmwareError`.
- `Sensor::hasSensor(type)` / `isRedundant(type)` gate optional features and ETB safety logic.

## Key Files
- `firmware/controllers/sensors/core/`: `sensor.{h,cpp}` (registry + static API), `stored_value_sensor.h` (timestamped async storage + timeout), `functional_sensor.h` (raw→converted workhorse), `proxy_sensor.h`, `fallback_sensor.h`.
- `firmware/controllers/sensors/converters/`: `linear_func`, `resistance_func` + `thermistor_func` (Steinhart-Hart), `table_func` (MAF), `func_chain.h` (composition).
- `firmware/controllers/sensors/sensor_type.h`: the `SensorType` enum — registry key for everything.
- `firmware/hw_layer/adc/adc_subscription.cpp`: `AdcSubscription::SubscribeSensor()` binds an analog channel to a `FunctionalSensor` with a per-sensor lowpass `Biquad`.
- `firmware/controllers/modules/map_averaging/map_averaging.cpp`: crank-synchronous MAP sampling (`MapAverager`).
- `firmware/controllers/sensors/frequency_sensor.cpp`, `flex_sensor.cpp`, `can_sensor.h`, `impl/AemXSeriesLambda.cpp`: frequency, flex fuel, and CAN (incl. wideband) producers.
- `firmware/init/sensor/init_sensors.cpp`: master init — `initNewSensors()` at boot, `reconfigureSensors()` on settings change, plus per-category `init_tps.cpp`, `init_thermistors.cpp`, `init_map.cpp`, etc.
- `firmware/controllers/sensors/sensor_checker.cpp`: periodic health checks mapping failures to OBD codes.
- `firmware/libfirmware/util/include/rusefi/expected.h`: the `expected<float>` type underlying `SensorResult`.

The global ADC channel enum can describe more inputs than a port samples.
The slow ADC getter bounds-checks against the actual sample buffer and returns
signed -1 for an unsupported channel. `adcGetRawVoltage()` rejects that result,
so a subscription does not refresh its sensor from unrelated memory. Pin mapping
alone does not establish ADC acquisition support. Thermistor conversion also
requires the board's pull-up supply and voltage scaling to agree with the
converter; initialization defaults to 5 V and supports the per-channel
`custom_board_getThermistorSupplyVoltage` callback.

On ADCv2, boards may opt into `EFI_ADC3_SLOW` and provide an
`adc3_slow_config.h` with `ADC3_SLOW_CHANNELS` listing ADC3-only logical inputs
(EFI_ADC_32 through EFI_ADC_39). `stm32_adc_v2_adc3.cpp` collects eight samples
per input in a separate linear DMA buffer. The slow-sensor thread requests a
batch only when ADC3 is ready. Software knock preempts an active slow batch;
temperature sampling never aborts a knock batch. Completed averages expire at
6 ms, DMA errors invalidate them, and stalled slow batches are retried after
2 ms. Invalid raw reads do not refresh the existing sensor timeout.

The feature requires matching scheduler, ADC error and ADC DMA IRQ priorities,
enforced with static assertions. ADCv2 shares an error IRQ across ADC1/2/3;
changing ADC3's priority alone is insufficient to serialize HAL state changes.
The AT32 port selects matching priorities when the feature is enabled. This
changes interrupt latency and requires physical timing validation on the board.
Controller mapping also rejects a logical input absent from the chosen ADC;
fast ADC setup validates membership before inserting a channel in its sequence.

## Sensor Categories
- **Thermistors** (CLT/IAT/oil/fuel temp): resistance divider → Steinhart-Hart via `FuncChain`, or linear mode.

- **Pressure** (MAP/oil/fuel/baro): `LinearFunc` with built-in calibrations for common part numbers; `SensorType::Map` is a `FallbackSensor` preferring `MapFast` (crank-synced average) over `MapSlow` (async analog).
- **TPS/Pedal** (`init/sensor/init_tps.cpp`): redundant primary+secondary pairs with agreement checking (`RedundantSensor`, split-range `RedundantFordTps`); `DriverThrottleIntent` proxies pedal-if-present-else-TPS1.
- **Lambda**: analog AFR curve or CAN wideband (`AemXSeriesWideband`); configuring both is a `criticalError`.
- **Frequency-based** (VSS, flex fuel, turbo/input-shaft speed): EXTI edge timing → Hz → converter; rely on `StoredValueSensor` timeouts to fault when edges stop.
- **CAN/OBD**: `consumeObdSensors` reroutes CLT/IAT/TPS/RPM to OBD PID polling and skips analog init.
- **Lua**: `LuaSensor` lets scripts publish any `SensorType`; `AuxAnalog1..8` expose raw voltages to Lua.

## Purple 8HP gateway

`[tag:purple_8hp]` The Purple 8HP EngineModule receives both frames on
`canBroadcastUseChannel` (zero-based, like CAN RX) when the 8HP checkbox,
rusEFI CAN broadcast and CAN read are enabled. Its base ID defaults to
0x720. The gear and torque request frame uses the base ID every 10 ms.
The transmission frame uses the next ID every 100 ms. Gear and
transmission data expire independently after 300 ms. Sensor startup
registers one `CanListener` for both IDs. Shutdown removes it before
releasing the sensors. The host tests dispatch frames through
`serviceCanSubscribers` because the full CAN RX task is disabled there.

The module publishes only `TransmissionOilTemperature`, `InputShaftSpeed`
and `OutputShaftSpeed` to the sensor registry. It takes both shaft slots
before pin initialization and releases them on sensor shutdown. Both pin
providers must unregister on deinit. The ratio detector retains
`DetectedGear` and can use the shaft sensors as usual.

The module live data preserves Purple gear codes (-1 Park, -2 Reverse,
-3 Neutral, 0 unknown). Missing speeds use -32768 RPM, missing oil
temperature uses -41 C, and unavailable status codes use -1 (-2 for
shift direction). A torque request is meaningful only in raise or cut
mode. Automatic shift reduction uses only cut requests. It checks the
50 ms deadline at the point of use, independently of live data cleanup
in the slow callback. A continuous decrease expires after 600 ms even
with fresh frames. Only a mode change or a gap of at least 50 ms rearms
reduction. The fan request is informational.

The active gateway sends BASE11 and BASE12 every 10 ms from `request(CanCycle)`.
The normal broadcast includes both only while the gateway is inactive.
`EngineState::periodicFastCallback()` updates `TorqueEstimator` in two
stages. Automatic reduction adds the current mechanical loss to the net
TCU request before dividing by indicated torque. Missing loss falls back
to the indicated-only ratio. The generic module `onFastCallback()` runs
too late for this lookup. After cylinder timing trims, the estimator applies
spark and cut efficiencies and subtracts the full mechanical loss. The minimum
comes from its own RPM curve. Maximum torque uses the closed-loop boost
target table at 100% driver demand and current RPM, or Reference MAP when
closed-loop boost control is disabled. Read the base target directly to
avoid current pedal input and boost controller side effects. Only the
maximum lookup extends the nearest two MAP rows outside the torque table
and sets `maximumTorqueExtrapolated`. RPM, live indicated torque and Lua
lookups still clamp at the edges. Subtract the same mechanical loss and
limit maximum torque to 0-2550 Nm before BASE12 encoding.
All channels update independently of CAN transmission.

`EFI_TORQUE_ESTIMATOR=FALSE` omits the running module, its SD fields and
its Lua output lookups. The shared calibration pages stay in place for the
table generator, the Lua `getTorque()` lookup and manual shift control.
The UI uses `torqueEstimatorUnavailable` to distinguish a build without
the estimator from a tune with `enableTorqueEstimator` switched off.
CAN TX and Purple check the enable bit directly because a tune change
can precede the next fast callback. Keep brake data independent of both
switches.

BASE11 adjusted torque is signed in tenths of Nm. Preserve negative
overrun torque and use its valid bit even for -1 Nm. The other BASE11
torques, BASE12 loss and maximum are unsigned. BASE12 minimum is signed.
Byte 0 carries driver throttle intent in half-percent steps. Byte 1 bits
0 through 3 indicate loss, minimum, maximum and demand independently.
Both frames share one snapshot. Invalid MAP or spark timing leaves BASE12
available. Missing CLT invalidates loss, maximum and adjusted torque
while leaving indicated torque, minimum and demand available.
Only listeners with a nonzero `requestDelayMs()` share the diagnostic
polling delay. Delaying the entire list stalls periodic torque frames.

## MAP Sensor Presets: INI Metadata and C++ Calibration

MAP preset names/IDs are represented in both the generated INI and C++, but the
built-in voltage-to-pressure calibration values live only in C++. Selecting a
"Sensor model" writes `map_sensor_type`; it does not copy preset calibration
points into the tune's custom calibration fields.

| Source | Responsibility |
|---|---|
| [`firmware/integration/rusefi_config.txt`](../../firmware/integration/rusefi_config.txt), `custom air_pressure_sensor_type_e` | Ordered display labels used to generate the INI choices for `map_sensor_type` and `baroSensor_type`. Each label's zero-based position is its stored numeric ID. |
| [`firmware/controllers/algo/rusefi_enums.h`](../../firmware/controllers/algo/rusefi_enums.h), `air_pressure_sensor_type_e` | Explicit C++ IDs (`MT_CUSTOM = 0` through `MT_BOSCH_3_BAR = 16`). These must match the label positions above. |
| [`firmware/init/sensor/init_map.cpp`](../../firmware/init/sensor/init_map.cpp), `getMapCfg()` | Built-in calibration lookup: `{voltage1, pressure1_kPa, voltage2, pressure2_kPa}`. `configureMapFunction()` uses these points to configure a `LinearFunc`. |
| [`firmware/tunerstudio/tunerstudio.template.ini`](../../firmware/tunerstudio/tunerstudio.template.ini), `mapSensorAnalog` / `mapCustomCal` | Dialog layout: displays the model selector and shows custom calibration fields only for ID 0. It does not define a second table of MAP calibration values. |
| `firmware/tunerstudio/generated/rusefi_*.ini` | Generated per-board copies of the labels and dialog layout; edit the inputs above, not these outputs. |

For example, selecting "Bosch 3 Bar" stores ID 16, which maps to
`MT_BOSCH_3_BAR`. Firmware uses 11 kPa at 0.39 V and 310 kPa at 4.65 V.
The conversion is linear between the two points; the separate
`mapErrorDetectionTooLow` / `mapErrorDetectionTooHigh` settings determine
accepted pressure limits.

For `MT_CUSTOM`, firmware instead reads `mapLowValueVoltage`,
`map.sensor.lowValue`, `mapHighValueVoltage`, and `map.sensor.highValue` from
the tune. Named presets ignore those four values. Fast and slow MAP share
the same converter, as do throttle-inlet and compressor-discharge pressure.
Analog baro selects its own model through `baroSensor.type` using the same
lookup. One current caveat: the custom branch always reads the MAP calibration
fields, even for baro; it does not read `baroSensor.lowValue/highValue`.

When adding a preset, append a stable numeric ID to the C++ enum, add the
matching label at that ID's position in `rusefi_config.txt`, and implement its
calibration in `getMapCfg()`. Preserve existing IDs/order for saved-tune
compatibility. The current INI field uses bits `[0:4]`; adding IDs beyond 31
also requires reviewing that encoding. Normal builds regenerate the INI.
When correcting an existing preset's calibration, edit the C++ lookup and
check any descriptive enum comments. In particular, `MT_MPX4250` and
`MT_MPX4250A` currently share the same C++ calibration despite the older
comment describing a distinct MPX4250A curve.

## Implementation Notes
- **Redundancy is not fallback**: `RedundantSensor` returns the *average* of two agreeing channels; disagreement beyond `maxDifference` yields `UnexpectedCode::Inconsistent`, not a switch to one channel.
- **MAP min-buffer**: per-cycle averages go through a circular buffer and the *minimum* is used, rejecting intake pulsation spikes.
- **Timeouts** are enforced inside `StoredValueSensor::get()`; timeout 0 means "never expires" (OBD CAN). `Sensor::inhibitTimeouts(true)` suppresses timeouts during flash-erase stalls.
- **Calibration guards** raise firmware errors early: TPS open/closed points too close, primary/secondary calibrations nearly identical (double-wired sensor), non-monotonic thermistor points.
- **Reconfiguration**: `reconfigureSensors()` re-runs category inits; deinit uses `activeConfiguration` (previous settings) so ADC channels move cleanly. `SubscribeSensor`/`Register` are re-entry safe.

## Rate of Change
There is no general-purpose rate-of-change / derivative helper in the sensor framework — `Sensor::get()` returns instantaneous values only.
- **TPS**: the closest existing machinery is `TpsAccelEnrichment` (`firmware/controllers/algo/accel_enrichment.cpp`). It receives `Tps1` from `Engine::periodicSlowCallback()` (20 Hz) via `onNewValue()`, keeps a `cyclic_buffer<float>` history, and publishes the largest adjacent-sample delta as `tpsFrom`/`tpsTo`/`deltaTps` plus `isAboveAccelThreshold`/`isBelowDecelThreshold` (see `tps_accel_state.txt`). Caveats: the delta is *per sample step, not per second* (units depend on callback rate and buffer length), and it is hardwired to TPS1 and fuel-AE semantics.
- **PPS (pedal)**: no rate is computed anywhere; the pedal path only gets `ExpAverage` smoothing (`ppsExpAverageAlpha`, `init_tps.cpp`).
- **Not measurers**: `limitRateOfChange()` (`firmware/util/efilib.cpp`) is a slew-rate *limiter* (used for tCharge); ETB/idle PID derivative terms differentiate their own error internally and are not exposed.
- A true %/sec rate would require a new time-aware differentiator (value + `Timer`, like the `edgeTimer` pattern in `frequency_sensor.cpp`) or a time-normalized generalization of the `TpsAccelEnrichment` buffer.

## TPS Smoothing

Analog redundant pairs (including Ford split-range sensors) and SENT TPS publish
calibrated percentages as `Tps1Unfiltered` / `Tps2Unfiltered`. `init_tps.cpp`
registers `Tps1` / `Tps2` proxies only when an underlying source exists.
`SmartExpAverage` in `tps_smoothing.h` keeps independent histories with shared
`tpsExpAverageAlpha` and fast-change reset settings. Alpha defaults to 1, and
zero reset settings disable transient reset. A change at least as large as the
threshold resets the average when elapsed time is strictly below the window.

Like PPS smoothing, each resolved read advances the average, including repeated
reads of the same acquired sample. This is not a fixed-rate filter: adding a
consumer can change its effective response. Redundancy checks precede smoothing;
invalid results and timeouts propagate immediately and clear filter history.
Sensor reinitialization also clears history. Analog primary/secondary values and
raw voltages remain available before smoothing.

`consumeObdSensors` retains its direct TPS provider. A Lua/CAN provider can still
register `Tps1` / `Tps2` directly when no native source is configured; such a
provider bypasses this filter. An unfiltered external provider must exist before
`initTps()` to acquire a filtering proxy. This port does not add the AlphaX
external CAN ETB protocol.

## Unit Testing

An external shaft-speed provider can publish NaN through `StoredValueSensor`.
Gear classification rejects nonfinite ratios, reporting neutral/unknown (zero)
and invalid slip measurement. `GearDetector.NonfiniteShaftRatioReportsNeutral`
in `unit_tests/tests/test_gear_detector.cpp` covers both shaft providers and
recovery to valid readings; it also checks NaN and infinite ratios directly.

- `Sensor::setMockValue(type, value)` / `setInvalidMockValue(type)` override any sensor; mocks take precedence over real sensors in the registry. `Sensor::resetRegistry()` runs between tests.
- Framework tests live in `unit_tests/tests/sensor/`; control-logic tests throughout the suite use `setMockValue` to stand up engine state.
- Console equivalents for live debugging: `set_sensor_mock <name> <value>`, `reset_sensor_mocks`, `show_sensors`.
