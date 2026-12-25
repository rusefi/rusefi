# Crank-no-start log fields

Use this checklist to select channels for an engine that turns over but does
not start. The channel IDs and display names match the
[Proteus F7 TunerStudio datalog definition](../../firmware/tunerstudio/generated/rusefi_proteus_f7.ini).
Availability depends on the ECU, firmware build and installed sensors.
Command channels report ECU intent. Physical spark and fuel delivery require
independent confirmation.

## Power and cranking state

| Channel ID | Log display name | What it captures |
| --- | --- | --- |
| `time` | Time | Align events on the log timeline. |
| `seconds` | Uptime | ECU uptime. |
| `ignitionOnTime` | ignitionOnTime | Elapsed time since ignition-on. |
| `VBatt` | VBatt | ECU supply voltage during starter load. |
| `mainRelayState` | Main relay: On | Main relay state reported by the ECU. |
| `starterState` | starterState | Starter state reported by the ECU. |
| `RPMValue` | RPM | Engine speed. |
| `instantRpm` | sync: instant RPM | Short-term speed changes during rotation. |
| `engineSmIsCranking` | Engine SM: Cranking | Cranking flag when the engine state machine is enabled. |
| `engineRunTime` | engineRunTime | Elapsed engine running time. |

## Crank and cam sync

| Channel ID | Log display name | What it captures |
| --- | --- | --- |
| `m_hasSynchronizedCrank` | Sync: We have sync | Whether the ECU has crank sync. |
| `m_hasSynchronizedPhase` | Sync: We Know Engine Phase | Whether the ECU knows engine cycle phase. |
| `triggerPrimaryRise` | triggerPrimaryRise | Primary trigger rising-edge count. |
| `triggerPrimaryFall` | triggerPrimaryFall | Primary trigger falling-edge count. |
| `triggerSecondaryRise` | triggerSecondaryRise | Secondary trigger rising-edge count. |
| `triggerSecondaryFall` | triggerSecondaryFall | Secondary trigger falling-edge count. |
| `vvtCamCounter` | Sync: total cams front counter | Total cam edges counted by the decoder. |
| `totalTriggerErrorCounter` | Trigger Error Counter | Accumulated trigger errors. |
| `phaseResyncCounter` | Sync: Phase Re-Sync Counter | Engine phase resynchronizations. |

## Fuel supply and injection

| Channel ID | Log display name | What it captures |
| --- | --- | --- |
| `fuelCutReason` | Fuel: Cut Code | ECU fuel cut reason. |
| `actualLastInjection` | Fuel: Last inj pulse width | Last calculated primary injector pulse width. |
| `currentInjectionMode` | Fuel: Injection mode | Active injection mode. |
| `injectionOffset` | Fuel: Injection timing SOI | Start-of-injection timing. |
| `m_deadtime` | Fuel: injector lag | Injector opening-time compensation. |
| `m_isPriming` | Fuel: Prime: IsFuelPriming | Ignition-on injector priming flag. |
| `isFuelPumpOn` | Fuel pump: isFuelPumpOn | Fuel pump command state. |
| `fuelPumpDuty` | Fuel pump: pump PWM duty | Fuel pump command duty for PWM setups. |
| `lowFuelPressure` | Fuel pressure (low) | Measured low-side fuel pressure, if equipped. |
| `highFuelPressure` | Fuel pressure (high) | Measured high-side fuel pressure on GDI setups. |
| `m_pressureTarget_kPa` | GDI: target pressure | Requested high-side pressure on GDI setups. |
| `crankingFuel_baseFuel` | Fuel: Cranking cycle base mass | Base cranking cycle fuel mass. |
| `crankingFuel_coolantTemperatureCoefficient` | Fuel: cranking CLT mult | Coolant multiplier for cranking fuel. |
| `crankingFuel_tpsCoefficient` | Fuel: cranking TPS mult | Throttle multiplier for cranking fuel. |
| `crankingFuel_fuel` | Fuel: Cranking cycle mass | Cranking cycle fuel mass after the multipliers. |

## Ignition

| Channel ID | Log display name | What it captures |
| --- | --- | --- |
| `sparkCutReason` | Ign: Cut Code | ECU spark cut reason. |
| `correctedIgnitionAdvance` | Ignition: Timing: ignition | Calculated ignition timing after corrections. |
| `sparkDwell` | Ignition: coil charge time | Calculated coil charge time. |
| `currentIgnitionMode` | Ignition: Mode | Active ignition mode. |
| `ignitionAdvanceCyl1` | Ign: Timing Cyl 1 | Calculated ignition timing for cylinder 1. |

## Air, temperature and faults

| Channel ID | Log display name | What it captures |
| --- | --- | --- |
| `coolant` | CLT | Coolant temperature. |
| `intake` | Intake Air IAT | Intake air temperature. |
| `MAPValue` | MAP | Manifold absolute pressure. |
| `TPSValue` | TPS | Measured throttle opening. |
| `throttlePedalPosition` | Throttle pedal position | Pedal position on electronic throttle setups. |
| `currentIdlePosition` | Idle: Position | Idle actuator position command. |
| `etb1m_adjustedTarget` | ETB1: final target | Final electronic throttle target. |
| `injectorFault` | Injector Fault | ECU injector fault flag. |
| `ignitionFault` | Ignition Fault | ECU ignition fault flag. |
| `hasCriticalError` | Error: Active | ECU critical error flag. |
| `lastErrorCode` | Warning: last | Most recent warning code. |

See [cold-start logic](cold_start.md) for start-up behavior.
