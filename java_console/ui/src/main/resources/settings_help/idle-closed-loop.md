<!--
  Extra help for the rusEFI tuner (TEMPLATE / TEST FILE).
  Format: see README.md in this folder.
  Source of the explanations and diagrams: https://wiki.rusefi.com/Open-And-Closed-Loop/
-->

# idlePidSettings

Closed loop idle measures the actual RPM, compares it with the idle target and corrects the
open-loop idle position by the difference. The open-loop table gives the base position;
the PID only adds or removes a correction on top of it.

`output = open-loop position + closed-loop correction`

For example: the open-loop table gives 30%, the PID adds 4%, so the valve is opened to 34%.

Closed loop is active only when **Idle control mode** is *Open Loop + Closed Loop*, the TPS or
pedal reading is valid, and the engine is idling. When the engine leaves idle, the correction is
set to zero and the stored I and D values are cleared.

![Inside the ECU an open-loop table gives a base output and a PID adds a correction from the error between target and measured value.](img/closed-loop-light.svg)

To see it working, add the gauges *Idle PID error*, *Idle PID iTerm* and *Idle PID dTerm*.

[Open and closed loop explained](https://wiki.rusefi.com/Open-And-Closed-Loop/)

## idleRpmPid_pFactor

Proportional gain: reacts to how far the RPM is from the target right now.

`error = target RPM - measured RPM`, and `P = P-factor × error`.

With P-factor 0.05 and the engine at 700 RPM against an 800 RPM target, the error is 100 RPM and
P adds 5%. As the RPM approaches the target, P falls to zero. P alone usually leaves the RPM a
little short of the target; I removes that remaining offset.

Too high: the idle hunts (RPM swings up and down). Too low: slow recovery after a load is added.

![As RPM climbs from 700 to the 800 RPM target, P falls from 5% to 0, D goes from -1% to 0, and I grows to about 2% and holds.](img/pid-terms-light.svg)

[P, I and D factors](https://wiki.rusefi.com/Open-And-Closed-Loop/#p-i-and-d-factors)

## idleRpmPid_iFactor

Integral gain: adds up the error over time and slowly pushes the RPM all the way to the target.

With I-factor 0.02, the I term keeps growing while the RPM stays below the target and then holds
its value once the target is reached. That held value is what keeps the idle on target when
conditions differ from the open-loop table.

Too high: slow oscillation and overshoot. Too low: the RPM settles below or above the target.
Limit how far I can grow with **iTerm Min** and **iTerm Max**.

[P, I and D factors](https://wiki.rusefi.com/Open-And-Closed-Loop/#p-i-and-d-factors)

## idleRpmPid_dFactor

Derivative gain: reacts to how fast the error is changing and damps quick swings.

With D-factor 0.01, D briefly works against a fast RPM rise and fades to zero once the RPM is
steady. Most idle setups need little or no D; start at 0.

[P, I and D factors](https://wiki.rusefi.com/Open-And-Closed-Loop/#p-i-and-d-factors)

## idleRpmPid_minValue

Lowest correction the PID may apply, in %. The PID result is clamped between **Min** and **Max**;
the final valve position always stays within 0-100%.

[Output limits](https://wiki.rusefi.com/Open-And-Closed-Loop/#output-limits-min-and-max)

## idleRpmPid_maxValue

Highest correction the PID may apply, in %. For example, with Max 10% a PID result of 14% is
clamped to 10%.

[Output limits](https://wiki.rusefi.com/Open-And-Closed-Loop/#output-limits-min-and-max)

## idlerpmpid_iTermMin

Lower limit of the I term. See **iTerm Max**.

[Integral windup and iTerm limits](https://wiki.rusefi.com/Open-And-Closed-Loop/#integral-windup-and-iterm-limits)

## idlerpmpid_iTermMax

Upper limit of the I term. Prevents *integral windup*.

When the output is held at its **Max** for a while, I keeps growing even though the valve cannot
open further. Once the RPM finally passes the target, that oversized I keeps the valve open and
the RPM overshoots. With iTerm Max 6, I stops at 6% and the output drops as soon as the RPM passes
the target.

![Without an iTerm limit, I winds up to 20% and the output stays at Max until 17.5 s; with iTerm Max 6, I stops at 6% and the output drops as soon as RPM passes the target.](img/integral-windup-light.svg)

[Integral windup and iTerm limits](https://wiki.rusefi.com/Open-And-Closed-Loop/#integral-windup-and-iterm-limits)

## pidExtraForLowRpm

Makes closed loop react harder when the RPM is **below** the target, by adding this percentage
to the error. Helps the engine recover from a dip before it stalls.

After a restart, closed loop fades the error in over one second.

## idlePidRpmDeadZone

No correction while the RPM is within this many RPM of the target; the last correction is held.
Prevents the idle from hunting around the target.

For example, with 50 RPM at an 800 RPM target, nothing changes between 750 and 850 RPM.
The dead zone is ignored for half a second after the A/C switches on or off.

[Dead zone](https://wiki.rusefi.com/Open-And-Closed-Loop/#dead-zone)
