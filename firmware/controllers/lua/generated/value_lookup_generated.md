### startButtonSuppressOnStartUpMs
null

### launchRpm
The target engine speed (RPM) to maintain during launch.

### rpmHardLimit


### engineSnifferRpmThreshold
Engine sniffer would be disabled above this rpm

### ltitEnabled
Enable LTIT (Long Term Idle Trim) learning

### useMetricOnInterface


### useLambdaOnInterface


### multisparkMaxRpm
Disable multispark above this engine speed.

### maxAcRpm
Above this RPM, disable AC. Set to 0 to disable check.

### maxAcTps
Above this TPS, disable AC. Set to 0 to disable check.

### maxAcClt
Above this CLT, disable AC to prevent overheating the engine. Set to 0 to disable check.

### compressionRatio
Just for reference really, not taken into account by any logic at this point

### idlePositionMin
Voltage when the idle valve is closed.\nYou probably don't have one of these!

### idlePositionMax
Voltage when the idle valve is open.\nYou probably don't have one of these!\n1 volt = 1000 units

### ltitEmaAlpha
EMA filter constant for LTIT (0-255)

### ltitStableRpmThreshold
RPM range to consider stable idle

### ltitStableTime
Minimum time of stable idle before learning

### ltitCorrectionRate
LTIT learning rate

### ltitIgnitionOnDelay
Delay after ignition ON before LTIT learning/application

### ltitIgnitionOffSaveDelay
Delay after ignition OFF before LTIT save

### ltitClampMin
Minimum LTIT multiplicative correction value

### ltitClampMax
Maximum LTIT multiplicative correction value

### ltitSmoothingIntensity
LTIT table regional smoothing intensity (0=no smoothing)

### ltitIntegratorThreshold
Minimum threshold of PID integrator for LTIT correction

### launchFuelAdderPercent
Fuel enrichment adder percentage.

### etbJamTimeout
Time after which the throttle is considered jammed.

### acIdleExtraOffset
Additional idle % while A/C is active

### multisparkMaxSparkingAngle
This parameter sets the latest that the last multispark can occur after the main ignition event. For example, if the ignition timing is 30 degrees BTDC, and this parameter is set to 45, no multispark will ever be fired after 15 degrees ATDC.

### multisparkMaxExtraSparkCount
Configures the maximum number of extra sparks to fire (does not include main spark)

### vvtControlMinRpm


### injector.flow
This is your injector flow at the fuel pressure used in the vehicle\nSee units setting below

### injectorSecondary.flow
This is your injector flow at the fuel pressure used in the vehicle\nSee units setting below

### isForcedInduction
Does the vehicle have a turbo or supercharger?

### useFordRedundantTps
On some Ford and Toyota vehicles one of the throttle sensors is not linear on the full range, i.e. in the specific range of the positions we effectively have only one sensor.

### enableKline


### overrideTriggerGaps


### enableTrailingSparks
Enable secondary spark outputs that fire after the primary (rotaries, twin plug engines).

### etb_use_two_wires
TLE7209 and L6205 use two-wire mode. TLE9201 and VNH2SP30 do NOT use two wire mode.

### isDoubleSolenoidIdle
Subaru/BMW style where default valve position is somewhere in the middle. First solenoid opens it more while second can close it more than default position.

### useEeprom


### useCicPidForIdle
Switch between Industrial and Cic PID implementation

### useTLE8888_cranking_hack


### kickStartCranking
Kick-start cranking mode: below 800 RPM both coils are charged right at the trigger mark and fired a dwell-time later, normal spark scheduling is suppressed.

### useSeparateIdleTablesForCrankingTaper
This uses separate ignition timing and VE tables not only for idle conditions, also during the postcranking-to-idle taper transition (See also afterCrankingIACtaperDuration).

### launchControlEnabled


### antiLagEnabled


### useRunningMathForCranking
For cranking either use the specified fixed base fuel mass, or use the normal running math (VE table). Note: in 'Fuel Map' (running math) mode the base mass already reflects the flex-adjusted stoich ratio, so the cranking flex multipliers act as ADDITIONAL enrichment on top of that - do not re-apply the full ethanol correction there.

### displayLogicLevelsInEngineSniffer
Shall we display real life signal or just the part consumed by trigger decoder.\nApplies to both trigger and cam/vvt input.

### useTLE8888_stepper


### usescriptTableForCanSniffingFiltering


### verboseCan
Print incoming and outgoing first bus CAN messages in rusEFI console

### artificialTestMisfire
Experimental setting that will cause a misfire\nDO NOT ENABLE.

### useFordRedundantPps
On some Ford and Toyota vehicles one of the pedal sensors is not linear on the full range, i.e. in the specific range of the positions we effectively have only one sensor.

### cltSensorPulldown


### iatSensorPulldown


### allowIdenticalPps


### overrideVvtTriggerGaps


### useSpiImu
If enabled - use onboard SPI Accelerometer, otherwise listen for CAN messages

### enableStagedInjection


### useIdleAdvanceWhileCoasting


### tpsErrorDetectionTooLow
TPS error detection: what throttle % is unrealistically low?\nAlso used for accelerator pedal error detection if so equipped.

### tpsErrorDetectionTooHigh
TPS error detection: what throttle % is unrealistically high?\nAlso used for accelerator pedal error detection if so equipped.

### cranking.rpm
This sets the RPM limit below which the ECU will use cranking fuel and ignition logic, typically this is around 350-450rpm.

### ignitionDwellForCrankingMs
Dwell duration while cranking

### etbRevLimitStart
Once engine speed passes this value, start reducing ETB angle.

### etbRevLimitRange
This far above 'Soft limiter start', fully close the throttle. At the bottom of the range, throttle control is normal. At the top of the range, the throttle is fully closed.

### map.sensor.lowValue
kPa/psi value at low volts

### map.sensor.highValue
kPa/psi value at high volts

### clt.config.tempC_1


### clt.config.tempC_2


### clt.config.tempC_3


### clt.config.resistance_1


### clt.config.resistance_2


### clt.config.resistance_3


### clt.config.bias_resistor
Pull-up resistor value on your board

### iat.config.tempC_1


### iat.config.tempC_2


### iat.config.tempC_3


### iat.config.resistance_1


### iat.config.resistance_2


### iat.config.resistance_3


### iat.config.bias_resistor
Pull-up resistor value on your board

### launchTimingRetard
The target absolute ignition timing value (e.g., -10 means -10 degrees, not 10 degrees of retard relative to base timing).

### idleMaximumAirmass
Maximum commanded airmass for the idle controller.

### alternator_iTermMin
iTerm min value

### alternator_iTermMax
iTerm max value

### displacement
@@DISPLACEMENT_TOOLTIP@@

### triggerSimulatorRpm


### cylindersCount
Number of cylinder the engine has.

### justATempTest
null

### mapSyncThreshold
Delta kPa/psi for MAP sync

### cylinderBore
@@CYLINDER_BORE_TOOLTIP@@

### ALSMaxTPS


### boostControlMinRpm
Minimum RPM to enable boost control. Use this to avoid solenoid noise at idle, and help spool in some cases.

### boostControlMinTps
Minimum TPS to enable boost control. Use this to avoid solenoid noise at idle, and help spool in some cases.

### boostControlMinMap
Minimum MAP to enable boost control. Use this to avoid solenoid noise at idle, and help spool in some cases.

### crankingTimingAngle
Ignition advance angle used during engine cranking, 5-10 degrees will work as a base setting for most engines.\nThere is tapering towards running timing advance

### gapTrackingLengthOverride
How many consecutive gap rations have to match expected ranges for sync to happen

### maxIdleVss
Above this speed, disable closed loop idle control. Set to 0 to disable (allow closed loop idle at any speed).

### camDecoder2jzPrecision
Allowed range around detection position

### minOilPressureAfterStart
Expected oil pressure after starting the engine. If oil pressure does not reach this level within 5 seconds of engine start, fuel will be cut. Set to 0 to disable and always allow starting.

### fixedModeTiming
This value is the ignition timing used when in 'fixed timing' mode, i.e. constant timing\nThis mode is useful when adjusting distributor location.

### globalTriggerAngleOffset
Angle between Top Dead Center (TDC) and the first trigger event.\nPositive value in case of synchronization point before TDC and negative in case of synchronization point after TDC\n.Knowing this angle allows us to control timing and other angles in reference to TDC.\nHOWTO:\n1: Switch to fixed timing mode on 'ignition setting' dialog\n2: use an actual timing light to calibrate\n3: add/subtract until timing light confirms desired fixed timing value!'

### analogInputDividerCoefficient
Ratio/coefficient of input voltage dividers on your PCB. For example, use '2' if your board divides 5v into 2.5v. Use '1.66' if your board divides 5v into 3v.

### vbattDividerCoeff
This is the ratio of the resistors for the battery voltage, measure the voltage at the battery and then adjust this number until the gauge matches the reading.

### fanOnTemperature
Cooling fan turn-on temperature threshold, in Celsius. Only used by the on/off relay path - ignored when PWM mode is enabled, which uses the PWM curve's own bins instead.

### fanOffTemperature
Cooling fan turn-off temperature threshold, in Celsius. Only used by the on/off relay path - ignored when PWM mode is enabled, which uses the PWM curve's own bins instead.

### fan2OnTemperature
Cooling fan turn-on temperature threshold, in Celsius. Only used by the on/off relay path - ignored when PWM mode is enabled, which uses the PWM curve's own bins instead.

### fan2OffTemperature
Cooling fan turn-off temperature threshold, in Celsius. Only used by the on/off relay path - ignored when PWM mode is enabled, which uses the PWM curve's own bins instead.

### disableFan1AtSpeed
Inhibit the fan above this vehicle speed. Zero disables the check.

### disableFan2AtSpeed
Inhibit the fan above this vehicle speed. Zero disables the check.

### disableFan1AtSpeedHysteresis
Hysteresis below the disable-at-speed threshold before the fan is allowed back on. Prevents rapid on/off cycling at the threshold speed.

### disableFan2AtSpeedHysteresis
Hysteresis below the disable-at-speed threshold before the fan is allowed back on. Prevents rapid on/off cycling at the threshold speed.

### disableFan1WhenStopped
Inhibit operation of this fan while the engine is not running.

### disableFan2WhenStopped
Inhibit operation of this fan while the engine is not running.

### fan1PwmEnabled
Enable PWM mode for Fan 1. When enabled, the fan output is driven by the PWM curve instead of on/off relay logic.

### fan2PwmEnabled
Enable PWM mode for Fan 2. When enabled, the fan output is driven by the PWM curve instead of on/off relay logic.

### fan1PwmFrequency
Fan 1 PWM frequency

### fan2PwmFrequency
Fan 2 PWM frequency

### fan1MinPwm
PWM duty cycle meaning "fan off" (0% demand). May be greater than the full-speed duty to describe hardware that drives the fan with an inverted PWM signal (e.g. NPN transistor + pull-up: high duty = off, low duty = full speed) (Fan 1)

### fan1MaxPwm
PWM duty cycle meaning "fan full speed" (100% demand) (Fan 1)

### fan2MinPwm
PWM duty cycle meaning "fan off" (0% demand). May be greater than the full-speed duty to describe hardware that drives the fan with an inverted PWM signal (e.g. NPN transistor + pull-up: high duty = off, low duty = full speed) (Fan 2)

### fan2MaxPwm
PWM duty cycle meaning "fan full speed" (100% demand) (Fan 2)

### fan1SoftStartSec
Time to ramp speed demand from 0 to 100% (Fan 1)

### fan2SoftStartSec
Time to ramp speed demand from 0 to 100% (Fan 2)

### fan1AcPressureOn
Pressure for relay fan turn-on or 100% PWM demand. Must exceed the off threshold.

### fan1AcPressureOff
Pressure below which relay assistance turns off, or at which PWM pressure demand reaches zero.

### fan2AcPressureOn
Pressure for relay fan turn-on or 100% PWM demand. Must exceed the off threshold.

### fan2AcPressureOff
Pressure below which relay assistance turns off, or at which PWM pressure demand reaches zero.

### wizardPanelToShow


### driveWheelRevPerKm
Number of revolutions per kilometer for the wheels your vehicle speed sensor is connected to. Use an online calculator to determine this based on your tire size.

### canSleepPeriodMs
CANbus thread period in ms

### byFirmwareVersion


### idle_derivativeFilterLoss
0.1 is a good default value

### trigger.customTotalToothCount


### trigger.customSkippedToothCount


### airByRpmTaper
Extra air taper amount

### boostControlSafeDutyCycle
Fallback solenoid duty or @#EWG_ABBREVIATION#@ opening on sensor failure or below the RPM, TPS or MAP limits. For minimum boost with @#EWG_ABBREVIATION#@, 100% requests fully open.

### acrRevolutions


### calibrationBirthday
null

### adcVcc


### mapCamDetectionAnglePosition
Magic engine phase: we compare instant MAP at X to instant MAP at x+360 angle in one complete cycle

### afr.v1


### afr.value1


### afr.v2


### afr.value2


### etbSplit
TPS/PPS error threshold

### baroSensor.lowValue
kPa/psi value at low volts

### baroSensor.highValue
kPa/psi value at high volts

### idle.solenoidFrequency


### knockRetardAggression
Ignition timing to remove when a knock event occurs. Advice: 5% (mild), 10% (turbo/high comp.), 15% (high knock, e.g. GDI), 20% (spicy lump),

### knockRetardReapplyRate
After a knock event, reapply timing at this rate.

### vssGearRatio
Number of turns of your vehicle speed sensor per turn of the wheels. For example if your sensor is on the transmission output, enter your axle/differential ratio. If you are using a hub-mounted sensor, enter a value of 1.0.

### vssFilterReciprocal
Set this so your vehicle speed signal is responsive, but not noisy. Larger value give smoother but slower response.

### vssToothCount
Number of pulses output per revolution of the shaft where your VSS is mounted. For example, GM applications of the T56 output 17 pulses per revolution of the transmission output shaft.

### gapVvtTrackingLengthOverride
How many consecutive VVT gap rations have to match expected ranges for sync to happen

### idle_antiwindupFreq
0.1 is a good default value

### mc33_t_min_boost
Minimum allowed time for the boost phase. If the boost target current is reached before this time elapses, it is assumed that the injector has failed short circuit.

### finalGearRatio
Ratio between the wheels and your transmission output.

### tcuInputSpeedSensorTeeth
null

### fordInjectorSmallPulseSlope


### lambdaProtectionMinRpm


### lambdaProtectionMinLoad


### is_enabled_spi_1


### is_enabled_spi_2


### is_enabled_spi_3


### isSdCardEnabled


### rusefiVerbose29b
Use 11 bit (standard) or 29 bit (extended) IDs for rusEFI verbose CAN format.

### rethrowHardFault


### verboseQuad


### useStepperIdle
This setting should only be used if you have a stepper motor idle valve and a stepper motor driver installed.

### lambdaProtectionEnable


### verboseTLE8888


### enableVerboseCanTx
CAN broadcast using custom rusEFI protocol

### externalRusEfiGdiModule


### measureMapOnlyInOneCylinder
Sample MAP during only one cylinder's intake per engine cycle instead of every cylinder.\nEnable for individual throttle bodies, where the MAP sensor reads a single runner with its own pressure pulses. Leave disabled for a shared plenum or single throttle so every intake event is averaged together for a smoother reading.

### stepperForceParkingEveryRestart


### isFasterEngineSpinUpEnabled
If enabled, RPM is estimated from ~90 degrees of rotation using tooth timestamps collected even before trigger sync, and fuel/ignition scheduling starts as soon as the trigger syncs (sequential ignition temporarily runs as wasted spark until full phase sync). As soon as the trigger syncs plus 90 degrees rotation, fuel and ignition events will occur. If disabled, worst case may require up to 4 full crank rotations before any events are scheduled.

### coastingFuelCutEnabled
Enable fuel cutoff in the selected Overrun, Decel or Both mode. Coolant, MAP, tuning and Lua guards apply to every mode.

### useIacTableForCoasting
Override the IAC position during overrun conditions to help reduce engine breaking, this can be helpful for large engines in light weight cars or engines that have trouble returning to idle.

### useNoiselessTriggerDecoder


### useIdleTimingPidControl


### disableEtbWhenEngineStopped
Allows disabling the ETB when the engine is stopped. You may not like the power draw or PWM noise from the motor, so this lets you turn it off until it's necessary.

### is_enabled_spi_4


### pauseEtbControl
Disable the electronic throttle motor and DC idle motor for testing.\nThis mode is for testing ETB/DC idle position sensors, etc without actually driving the throttle.

### verboseKLine


### idleIncrementalPidCic


### enableAemXSeries
AEM X-Series or rusEFI Wideband

### modeledFlowIdle


### isTuningDetectorEnabled


### useAbsolutePressureForLagTime


### idleReturnTargetRamp
When returning to idle from coasting, start the closed-loop RPM target at the RPM the engine has on entering idle (no higher than normal target + 'RPM upper limit'), then ramp it down to the normal target over the 'Ramp target duration'. Helps prevent RPM from dipping below the idle target on return to idle.

### useInjectorFlowLinearizationTable


### useHbridgesToDriveIdleStepper
If enabled we use two H-bridges to drive stepper idle air valve

### multisparkEnable


### enableLaunchRetard
Enables absolute ignition timing control during launch (sets timing to the "Absolute Timing at Launch" value).

### canInputBCM


### consumeObdSensors
This property is useful if using rusEFI as TCM or BCM only

### enableCanVss
Read VSS from OEM CAN bus according to selected CAN vehicle configuration.

### stftIgnoreErrorMagnitude
If enabled, adjust at a constant rate instead of a rate proportional to the current lambda error. This mode may be easier to tune, and more tolerant of sensor noise.

### vvtBooleanForVerySpecialCases


### enableSoftwareKnock


### verboseVVTDecoding
Verbose info in console below engineSnifferRpmThreshold

### invertCamVVTSignal


### alphaNUseIat
When set to yes, it enables intake air temperature-based corrections for Alpha-N tuning strategies.

### knockBankCyl1


### knockBankCyl2


### knockBankCyl3


### knockBankCyl4


### knockBankCyl5


### knockBankCyl6


### knockBankCyl7


### knockBankCyl8


### knockBankCyl9


### knockBankCyl10


### knockBankCyl11


### knockBankCyl12


### tcuEnabled


### useRawOutputToDriveIdleStepper
If enabled we use four Push-Pull outputs to directly drive stepper idle air valve coils

### verboseCan2
Print incoming and outgoing second bus CAN messages in rusEFI console

### disableEwgWhenEngineStopped
De-energize the @#WG_IN_SENTENCE#@ motor when the engine stops. Position calibration can still drive the motor with the engine stopped.

### mainRelayDisableTime
Time after ignition turn-off before the main relay is disabled.

### verboseCanBaseAddress


### mc33_hvolt
Boost Voltage

### minimumBoostClosedLoopMap
Minimum MAP before closed loop boost is enabled. Use to prevent misbehavior upon entering boost.

### initialIgnitionCutPercent
The percentage of ignition events to cut when entering the launch control window (e.g., at Launch RPM minus Launch Control Window).

### finalIgnitionCutPercentBeforeLaunch
The percentage of ignition events to cut when the engine speed reaches the end of the corrections RPM (Launch RPM minus Launch Corrections End RPM). Between the start of the window and the end of corrections RPM, the cut percentage interpolates linearly from initial to final cut percentage.

### idlePidRpmUpperLimit
How far above idle speed do we consider idling, i.e. coasting detection threshold.\nFor example, if target = 800, this param = 200, then anything below 1000 RPM is considered idle.

### applyNonlinearBelowPulse
Apply nonlinearity correction below a pulse of this duration. Pulses longer than this duration will receive no adjustment.

### torqueReductionArmingRpm
Since torque reduction pin is usually shared with launch control, most people have an RPM where behavior under that is Launch Control, over that is Flat Shift/Torque Reduction

### stoichRatioSecondary
Stoichiometric ratio for your secondary fuel. This value is used when the Flex Fuel sensor indicates E100, typically 9.0

### etbMaximumPosition
Maximum allowed ETB position. Some throttles go past fully open, so this allows you to limit it to fully open.

### sdCardLogFrequency
Rate the ECU will log to the SD card, in hz (log lines per second).

### launchCorrectionsEndRpm
The RPM difference below the Launch RPM at which corrections (timing retard interpolation and/or ignition cut ramp) reach their final/maximum target. For example, if Launch RPM is 4000, and this is 50, corrections reach their final target at 3950 RPM.

### lambdaProtectionRestoreRpm


### mapMinBufferLength
This many MAP samples are used to estimate the current MAP. This many samples are considered, and the minimum taken. Recommended value is 1 for single-throttle engines, and your number of cylinders for individual throttle bodies.

### idlePidDeactivationTpsThreshold
Below this throttle position, the engine is considered idling. If you have an electronic throttle, this checks accelerator pedal position instead of throttle position, and should be set to 1-2%.

### stepperParkingExtraSteps


### startCrankingDuration
Maximum time to crank starter when start/stop button is pressed

### lambdaProtectionMinTps


### lambdaProtectionTimeout
Only respond once lambda is out of range for this period of time. Use to avoid transients triggering lambda protection when not needed

### boostPid.pFactor


### boostPid.iFactor


### boostPid.dFactor


### boostPid.offset
Linear addition to PID logic\nAlso known as feedforward.

### boostPid.periodMs
PID dTime

### boostPid.minValue
Output Min Duty Cycle

### boostPid.maxValue
Output Max Duty Cycle

### boostPwmFrequency


### tpsAccelLookback
TPS history window for additive AE. The detector selects an adjacent-sample step within this window. A longer window keeps an older step eligible longer. Zero disables additive AE. MAP Prediction derives its history from the duration curve. Lua ignores this setting.

### tpsDecelEnleanmentThreshold
Deceleration is detected when the largest signed TPS change between adjacent samples in the history is below the negative of this threshold. Units are TPS percentage points per sample (50 ms). A zero or positive change elsewhere in the history can mask a throttle-closing step.

### tpsDecelEnleanmentMultiplier
Scale fuel reduction from the selected TPS closing step in additive modes. Larger values increase reduction. RPM and flex multipliers also apply. Fractional-pump processing can suppress the reduction. This setting is independent of DFCO and ignored by MAP Prediction and Lua.

### noFuelTrimAfterDfcoTime
Pause closed loop fueling after deceleration fuel cut occurs. Set this to a little longer than however long is required for normal fueling behavior to resume after fuel cut.

### noFuelTrimAfterAccelTime
Pause closed loop fueling after acceleration fuel occurs. Set this to a little longer than however long is required for normal fueling behavior to resume after fuel accel.

### launchSpeedThreshold
Launch disabled above this speed if setting is above zero

### launchRpmWindow
The RPM window before the Launch RPM where launch control strategies (like retard/cut) begin to activate. For example, if Launch RPM is 4000 and Window is 500, activation starts at 3500 RPM.

### triggerEventsTimeoutMs


### ppsExpAverageAlpha
A higher alpha (closer to 1) means the EMA reacts more quickly to changes in the data.\n'100%' means no filtering, 98% would be some filtering.

### mapExpAverageAlpha
A higher alpha (closer to 1) means the EMA reacts more quickly to changes in the data.\n'1' means no filtering, 0.98 would be some filtering.

### magicNumberAvailableForDevTricks
null

### turbochargerFilter
null

### launchTpsThreshold


### launchActivateDelay


### stft.maxIdleRegionRpm
Below this RPM, the idle region is active, idle+300 would be a good value

### stft.maxOverrunLoad
Below this engine load, the overrun region is active\nWhen tuning by MAP the units are kPa/psi, e.g. 30 would mean 30kPa. When tuning TPS, 30 would be 30%

### stft.minPowerLoad
Above this engine load, the power region is active\nWhen tuning by MAP the units are kPa/psi

### stft.deadband
When close to correct AFR, pause correction. This can improve stability by not changing the adjustment if the error is extremely small, but is not required.

### stft.minClt
Minimum coolant temperature before closed loop operation is allowed.

### stft.minAfr
Below this AFR, correction is paused

### stft.maxAfr
Above this AFR, correction is paused

### stft.startupDelay
Time after startup before closed loop operation is allowed.

### ltft.enabled
Enables lambda sensor long term fuel corrections data gathering into LTFT trim tables

### ltft.correctionEnabled
Apply LTFT trims into fuel calculation on top of VE table.\nWe do not adjust VE table automatically, please click 'Apply to VE' if you want to adjust your VE tables and reset trims.

### ltft.deadband
When close to correct AFR, pause correction. This can improve stability by not changing the adjustment if the error is extremely small, but is not required.

### ltft.maxAdd
Maximum % that the long term fuel trim can add

### ltft.maxRemove
Maximum % that the long term fuel trim can remove

### widebandOnSecondBus
Select which bus the wideband controller is attached to.

### fuelClosedLoopCorrectionEnabled
Enables lambda sensor closed loop feedback for fuelling.

### alwaysWriteSdCard
Write SD card log even when powered by USB

### knockDetectionUseDoubleFrequency
Second harmonic (aka double) is usually quieter background noise

### yesUnderstandLocking
Unlocking only via rusEFI console. Use 'reset to default firmware' if pincode is lost.

### silentTriggerError
Sometimes we have a performance issue while printing error

### useLinearCltSensor


### canReadEnabled


### canWriteEnabled
See also can1ListenMode

### useLinearIatSensor


### enableOilPressureProtect


### tachPulseDurationAsDutyCycle
Treat milliseconds value as duty cycle value, i.e. 0.5ms would become 50%

### isAlternatorControlEnabled
This enables smart alternator control and activates the extra alternator settings.

### invertPrimaryTriggerSignal
https://wiki.rusefi.com/Trigger-Configuration-Guide\nThis setting flips the signal from the primary engine speed sensor.

### invertSecondaryTriggerSignal
https://wiki.rusefi.com/Trigger-Configuration-Guide\nThis setting flips the signal from the secondary engine speed sensor.

### cutFuelOnHardLimit
When enabled, this option cuts the fuel supply when the RPM limit is reached. Cutting fuel provides a smoother limiting action; however, it may lead to slightly higher combustion chamber temperatures since unburned fuel is not present to cool the combustion process.

### cutSparkOnHardLimit
When selected, this option cuts the spark to limit RPM. Cutting spark can produce flames from the exhaust due to unburned fuel igniting in the exhaust system. Additionally, this unburned fuel can help cool the combustion chamber, which may be beneficial in high-performance applications.\nBe careful enabling this: some engines are known to self-disassemble their valvetrain with a spark cut. Fuel cut is much safer.

### launchFuelCutEnable


### launchSparkCutEnable
Enables or disables ignition/spark cut during launch control.

### torqueReductionEnabled


### camSyncOnSecondCrankRevolution
When we sync cam sensor is that first or second full engine revolution of the four stroke cycle?

### limitTorqueReductionTime


### verboseIsoTp
Are you a developer troubleshooting TS over CAN ISO/TP?

### engineSnifferFocusOnInputs
In this mode only trigger events go into engine sniffer and not coils/injectors etc

### twoStroke


### skippedWheelOnCam
Where is your primary skipped wheel located?

### torqueReductionAutomatic
Manual uses the configured shift trigger. Automatic uses torque reduction requests from the Purple 8HP gateway and the spark efficiency curves.

### etbNeutralPosition
Expected neutral position

### isInjectionEnabled


### isIgnitionEnabled


### isCylinderCleanupEnabled
When enabled if TPS is held above 95% no fuel is injected while cranking to clear excess fuel from the cylinders.

### complexWallModel
Should we use tables to vary tau/beta based on CLT/MAP, or just with fixed values?

### alwaysInstantRpm
RPM is measured based on last 720 degrees while instant RPM is measured based on the last 90 degrees of crank revolution

### isMapAveragingEnabled


### useSeparateAdvanceForIdle
This activates a separate ignition timing table for idle conditions, this can help idle stability by using ignition retard and advance either side of the desired idle speed. Extra advance at low idle speeds will prevent stalling and extra retard at high idle speeds can help reduce engine power and slow the idle speed.

### isWaveAnalyzerEnabled


### useSeparateVeForIdle
This activates a separate fuel table for Idle, this allows fine tuning of the idle fuelling.

### verboseTriggerSynchDetails
Verbose info in console below engineSnifferRpmThreshold

### hondaK


### twoWireBatchIgnition
This is needed if your coils are individually wired (COP) and you wish to use batch ignition (Wasted Spark).

### useFixedBaroCorrFromMap
Read MAP sensor on ECU start-up to use as baro value.

### useSeparateAdvanceForCranking
In Constant mode, timing is automatically tapered to running as RPM increases.\nIn Table mode, the "Cranking ignition advance" table is used directly.

### useAdvanceCorrectionsForCranking
This enables the various ignition corrections during cranking (IAT, CLT and PID idle).\nYou probably don't need this.

### flexCranking
Enable flex-fuel compensation for engine start. When on (and a flex fuel sensor is present) the cranking coolant multiplier and the priming pulse mass each come from a 2D table over coolant and ethanol % (crankingFuelFlexTable / primeFlexTable, 4-row ethanol axis) instead of their 1D coolant curves. When off, the 1D curves (crankingFuelCoef / primeValues) are used.

### flexFuelTransientComp
Shared CLT/ethanol compensation for additive TPS AE and wall-film tau/beta. AE multiplier applies only to MS/Percent Adder. tau/beta apply in every AE strategy and Basic/Advanced. Requires a registered ethanol sensor. Does not control base stoichiometry, cranking or priming.

### useIacPidMultTable
This flag allows to use a special 'PID Multiplier' table (0.0-1.0) to compensate for nonlinear nature of IAC-RPM controller

### isBoostControlEnabled


### launchSmoothRetard
Gradually interpolates the ignition timing from the base timing table value down to the target "Absolute Timing at Launch" value, starting from the beginning of the launch window.

### isPhaseSyncRequiredForIgnition
Some engines are OK running semi-random sequential while other engine require phase synchronization

### useCltBasedRpmLimit
If enabled, use a curve for RPM limit (based on coolant temperature) instead of a constant value.

### forceO2Heating
If enabled, don't wait for engine start to heat O2 sensors.\nWARNING: this will reduce the life of your sensor, as condensation in the exhaust from a cold start can crack the sensing element.

### invertVvtControlIntake
If increased VVT duty cycle increases the indicated VVT angle, set this to 'advance'. If it decreases, set this to 'retard'. Most intake cams use 'advance', and most exhaust cams use 'retard'.

### invertVvtControlExhaust
If increased VVT duty cycle increases the indicated VVT angle, set this to 'advance'. If it decreases, set this to 'retard'. Most intake cams use 'advance', and most exhaust cams use 'retard'.

### useBiQuadOnAuxSpeedSensors


### stepper_dc_use_two_wires


### watchOutForLinearTime


### sdCardConditionalLogging
Only write the SD log while trigger conditions are met (start/stop). Off = always log, the current behavior.

### useCompensatedMap
Compensated MAP: in Speed Density mode, normalize MAP by barometric pressure before it is used as a table load axis.\nMAP_ref = MAP / (baro / 101.325 kPa) feeds the VE lookup and the fuel/spark load axes, so the same table cells are hit regardless of altitude (WOT reads ~100 kPa at any elevation).\nThe physical air mass calculation still uses actual MAP. Requires a barometric pressure sensor; without a valid baro reading no compensation is applied.\nWorks together with the Barometric pressure correction table, which serves a different goal: this setting keeps table lookups stable across altitude, while the baro table multiplies fueling for exhaust-side scavenging effects. Either or both can be used.

### sdLogStartRpm
Start logging at/above this RPM

### sdLogStopRpm
Stop logging below this RPM. Set below 'start' for hysteresis

### sdLogStopDelay
Keep logging this many seconds after RPM drops below the stop threshold

### sdLogMinTps
Also require TPS at/above this to start logging (0 = ignore)

### sdLogMinMap
Also require MAP at/above this to start logging (0 = ignore)

### sdLogMinVss
Also require vehicle speed at/above this to start logging (0 = ignore)

### engineChartSize


### turboSpeedSensorMultiplier


### acIdleRpmTarget
Idle target speed when A/C is enabled. Some cars need the extra speed to keep the AC efficient while idling.

### warningPeriod


### knockDetectionWindowStart


### idleStepperReactionTime


### idleStepperTotalSteps


### torqueReductionArmingApp
Pedal position to realize that we need to reduce torque when the trigger pin is triggered

### referenceTorqueForGenerator
Reference Torque value

### referenceMapForGenerator
kPa/psi value at which Reference Torque is archived

### referenceVeForGenerator
null

### tachPulseDuractionMs
Duration in ms or duty cycle depending on selected mode

### wwaeTau
Evaporation time constant for the Basic fuel-film model, in seconds. Higher values make the film respond more slowly. This is an exponential time constant, not the time for all deposited fuel to evaporate. Effective values below 0.01 bypass compensation.

### alternatorControl.pFactor


### alternatorControl.iFactor


### alternatorControl.dFactor


### alternatorControl.offset
Linear addition to PID logic\nAlso known as feedforward.

### alternatorControl.periodMs
PID dTime

### alternatorControl.minValue
Output Min Duty Cycle

### alternatorControl.maxValue
Output Max Duty Cycle

### etb.pFactor


### etb.iFactor


### etb.dFactor


### etb.offset
Linear addition to PID logic\nAlso known as feedforward.

### etb.periodMs
PID dTime

### etb.minValue
Output Min Duty Cycle

### etb.maxValue
Output Max Duty Cycle

### airTaperRpmRange
RPM range above upper limit for extra air taper

### tachPulsePerRev


### mapErrorDetectionTooLow
kPa/psi value which is too low to be true

### mapErrorDetectionTooHigh
kPa/psi value which is too high to be true

### multisparkSparkDuration
How long to wait for the spark to fire before recharging the coil for another spark.

### multisparkDwell
This sets the dwell time for subsequent sparks. The main spark's dwell is set by the dwell table.

### idleRpmPid.pFactor


### idleRpmPid.iFactor


### idleRpmPid.dFactor


### idleRpmPid.offset
Linear addition to PID logic\nAlso known as feedforward.

### idleRpmPid.periodMs
PID dTime

### idleRpmPid.minValue
Output Min Duty Cycle

### idleRpmPid.maxValue
Output Max Duty Cycle

### wwaeBeta
Fraction of injected fuel deposited on the wall in the Basic model. 0.20 represents 20%. Larger values increase modeled deposition. Effective values below 0.01 bypass compensation. Downstream controller limits still apply.

### throttlePedalUpVoltage


### throttlePedalWOTVoltage
Pedal in the floor

### startUpFuelPumpDuration
on IGN voltage detection turn fuel pump on to build fuel pressure

### mafFilterParameter
larger value = larger intake manifold volume

### idlePidRpmDeadZone
If the RPM closer to target than this value, disable closed loop idle correction to prevent oscillation

### mc33810DisableRecoveryMode
See Over/Undervoltage Shutdown/Retry bit in documentation

### mc33810Gpgd0Mode


### mc33810Gpgd1Mode


### mc33810Gpgd2Mode


### mc33810Gpgd3Mode


### enableExtendedCanBroadcast
Send out board verbose statistics. Base CANID 0x770000

### luaCanRxWorkaround
global_can_data performance hack

### flexSensorInverted


### useHardSkipInTraction


### useAuxSpeedForSlipRatio
Use Aux Speed 1 as one of speeds for wheel slip ratio?

### useVssAsSecondWheelSpeed
VSS and Aux Speed 1 or Aux Speed 1 with Aux Speed 2?

### is_enabled_spi_5


### is_enabled_spi_6


### enableAemXSeriesEgt
AEM X-Series EGT gauge kit or rusEFI EGT sensor from Wideband controller

### startRequestPinInverted


### tcu_rangeSensorPulldown


### devBit01


### devBit0


### devBit1


### devBit2


### devBit3


### devBit4


### devBit5


### devBit6


### devBit7


### invertExhaustCamVVTSignal


### enableKnockSpectrogram
"Available via TS Plugin see https://rusefi.com/s/knock"

### enableKnockSpectrogramFilter


### iacByTpsTaper
This value is an added for base idle value. Idle Value added when coasting and transitioning into idle.

### coastingFuelCutVssLow
Below this speed, disable DFCO. Use this to prevent jerkiness from fuel enable/disable in low gears.

### coastingFuelCutVssHigh
Above this speed, allow DFCO. Use this to prevent jerkiness from fuel enable/disable in low gears.

### tpsAccelEnrichmentThreshold
Acceleration is detected when the largest signed TPS change between adjacent samples in the history exceeds this threshold. Units are TPS percentage points per sample (50 ms), not percent per second or total change over the lookback window. A change from 10% to 20% is 10 percentage points.

### totalGearsCount


### fan1ExtraIdle
Additional idle % when fan #1 is active

### uartConsoleSerialSpeed
Band rate for primary TTL

### throttlePedalSecondaryUpVoltage


### throttlePedalSecondaryWOTVoltage
Pedal in the floor

### mc33_hpfp_i_peak


### mc33_hpfp_i_hold


### mc33_hpfp_i_hold_off
How long to deactivate power when hold current is reached before applying power again

### mc33_hpfp_max_hold
Maximum amount of time the solenoid can be active before assuming a programming error

### stepperDcInvertedPins
Enable if DC-motor driver (H-bridge) inverts the signals (eg. RZ7899 on Hellen boards)

### injectorFlowAsMassFlow
Select whether to configure injector flow in volumetric flow (default, cc/min) or mass flow (g/s).

### kLineDoHondaSend


### can1ListenMode
ListenMode is about acknowledging CAN traffic on the protocol level. Different from canWriteEnabled

### can2ListenMode


### camDecoder2jzPosition
Angle of tooth detection within engine phase cycle

### benchTestOnTime
Duration of each test pulse

### lambdaProtectionRestoreTps


### lambdaProtectionRestoreLoad


### boostCutPressure
Specifies the boost pressure allowed before triggering a cut. Setting this to 0 will DISABLE overboost cut.

### fixedTiming
Fixed timing, useful for TDC testing

### mapLowValueVoltage
MAP voltage for low point

### mapHighValueVoltage
MAP voltage for low point

### egoValueShift
EGO value correction

### tChargeMinRpmMinTps


### tChargeMinRpmMaxTps


### tChargeMaxRpmMinTps


### tChargeMaxRpmMaxTps


### minimumIgnitionTiming
Minimim timing advance allowed. No spark on any cylinder will ever fire after this angle BTDC. For example, setting -10 here means no spark ever fires later than 10 deg ATDC. Note that this only concerns the primary spark: any trailing sparks or multispark may violate this constraint.

### maximumIgnitionTiming
Maximum timing advance allowed. No spark on any cylinder will ever fire before this angle BTDC. For example, setting 45 here means no spark ever fires earlier than 45 deg BTDC

### alternatorPwmFrequency


### fan2ExtraIdle
Additional idle % when fan #2 is active

### primingDelay
Delay to allow fuel pressure to build before firing the priming pulse.

### fuelReferencePressure
This is the pressure at which your injector flow is known.\nFor example if your injectors flow 400cc/min at 3.5 bar, enter 350kpa/50.7psi here.\nThis is gauge pressure/in reference to atmospheric.

### auxTempSensor1.config.tempC_1


### auxTempSensor1.config.tempC_2


### auxTempSensor1.config.tempC_3


### auxTempSensor1.config.resistance_1


### auxTempSensor1.config.resistance_2


### auxTempSensor1.config.resistance_3


### auxTempSensor1.config.bias_resistor
Pull-up resistor value on your board

### auxTempSensor2.config.tempC_1


### auxTempSensor2.config.tempC_2


### auxTempSensor2.config.tempC_3


### auxTempSensor2.config.resistance_1


### auxTempSensor2.config.resistance_2


### auxTempSensor2.config.resistance_3


### auxTempSensor2.config.bias_resistor
Pull-up resistor value on your board

### knockSamplingDuration


### etbFreq


### etbWastegatePid.pFactor


### etbWastegatePid.iFactor


### etbWastegatePid.dFactor


### etbWastegatePid.offset
Linear addition to PID logic\nAlso known as feedforward.

### etbWastegatePid.periodMs
PID dTime

### etbWastegatePid.minValue
Output Min Duty Cycle

### etbWastegatePid.maxValue
Output Max Duty Cycle

### stepperMinDutyCycle
Use to limit the current when the stepper motor is idle, not moving (100% = no limit)

### stepperMaxDutyCycle
Use to limit the max.current through the stepper motor (100% = no limit)

### idlePidActivationTime


### vvtControlMinClt
Minimum coolant temperature to activate VVT

### oilPressure.v1


### oilPressure.value1


### oilPressure.v2


### oilPressure.value2


### auxFrequencyFilter


### coastingFuelCutRpmHigh
This sets the RPM above which fuel cut is active.

### coastingFuelCutRpmLow
This sets the RPM below which fuel cut is deactivated, this prevents jerking or issues transitioning to idle

### coastingFuelCutTps
Throttle position below which fuel cut is active. With an electronic throttle enabled, this checks against pedal position.

### coastingFuelCutClt
Fuel cutoff is disabled when the engine is cold.

### pidExtraForLowRpm
Increases PID reaction for RPM<target by adding extra percent to PID-error

### coastingFuelCutMap
MAP value above which fuel injection is re-enabled.

### highPressureFuel.v1


### highPressureFuel.value1


### highPressureFuel.v2


### highPressureFuel.value2


### lowPressureFuel.v1


### lowPressureFuel.value1


### lowPressureFuel.v2


### lowPressureFuel.value2


### tChargeAirCoefMin
Heat transfer coefficient at zero flow.\n0 means the air charge is fully heated to the same temperature as CLT.\n1 means the air charge gains no heat, and enters the cylinder at the temperature measured by IAT.

### tChargeAirCoefMax
Heat transfer coefficient at high flow, as defined by "max air flow".\n0 means the air charge is fully heated to the same temperature as CLT.\n1 means the air charge gains no heat, and enters the cylinder at the temperature measured by IAT.

### tChargeAirFlowMax
High flow point for heat transfer estimation.\nSet this to perhaps 50-75% of your maximum airflow at wide open throttle.

### tChargeAirIncrLimit
Maximum allowed rate of increase allowed for the estimated charge temperature

### tChargeAirDecrLimit
Maximum allowed rate of decrease allowed for the estimated charge temperature

### etb_iTermMin
iTerm min value

### etb_iTermMax
iTerm max value

### idleTimingPid.pFactor


### idleTimingPid.iFactor


### idleTimingPid.dFactor


### idleTimingPid.offset
Linear addition to PID logic\nAlso known as feedforward.

### idleTimingPid.periodMs
PID dTime

### idleTimingPid.minValue
Output Min Duty Cycle

### idleTimingPid.maxValue
Output Max Duty Cycle

### idleTimingSoftEntryTime
When entering idle, and the PID settings are aggressive, it's good to make a soft entry upon entering closed loop

### tpsAccelFractionPeriod
Spread each additive enrichment portion evenly across this number of engine cycles. Higher values reduce delivery per cycle and spread it longer. Period 1 and divisor 1 disable fractional spreading. Ignored by MAP Prediction and Lua.

### tpsAccelFractionDivisor
Divide accumulated additive enrichment into diminishing portions. 1 delivers a full portion. Larger values reduce the initial delivery and extend the tail. With period 1 and divisor 2: 1/2, 1/4, 1/8. Ignored by MAP Prediction and Lua.

### idlerpmpid_iTermMin
iTerm min value

### stoichRatioPrimary
Stoichiometric ratio for your primary fuel. When Flex Fuel is enabled, this value is used when the Flex Fuel sensor indicates E0.\nE0 = 14.7\nE10 = 14.1\nE85 = 9.9\nE100 = 9.0

### idlerpmpid_iTermMax
iTerm max value

### etbIdleThrottleRange
This sets the range of the idle control on the ETB. At 100% idle position, the value specified here sets the base ETB position. Can also be interpreted as the maximum allowed TPS% Opening for Idle Control.

### triggerCompCenterVolt
Trigger comparator center point voltage

### triggerCompHystMin
Trigger comparator hysteresis voltage (Min)

### triggerCompHystMax
Trigger comparator hysteresis voltage (Max)

### triggerCompSensorSatRpm
VR-sensor saturation RPM

### mc33_i_boost
Boost Current

### mc33_i_peak
Peak Current

### mc33_i_hold
Hold Current

### mc33_t_max_boost
Maximum allowed boost phase time. If the injector current doesn't reach the threshold before this time elapses, it is assumed that the injector is missing or has failed open circuit.

### mc33_t_peak_off


### mc33_t_peak_tot
Peak phase duration

### mc33_t_bypass


### mc33_t_hold_off


### mc33_t_hold_tot
Hold phase duration

### maxCamPhaseResolveRpm
Below this RPM, use camshaft information to synchronize the crank's position for full sequential operation. Use this if your cam sensor does weird things at high RPM. Set to 0 to disable, and always use cam to help sync crank.

### dfcoDelay
Delay before cutting fuel. Set to 0 to cut immediately with no delay. May cause rumbles and pops out of your exhaust...

### acDelay
Delay before engaging the AC compressor. Set to 0 to engage immediately with no delay. Use this to prevent bogging at idle when AC engages.

### fordInjectorSmallPulseBreakPoint


### etbJamDetectThreshold
Threshold in ETB error (target vs. actual) above which the jam timer is started. If the timer reaches the time specified in the jam detection timeout period, the throttle is considered jammed, and engine operation limited.

### hpfpCamLobes


### acLowRpmLimit
Low engine speed for A/C. Larger engines can survive lower values

### hpfpMinAngle
If the requested activation time is below this angle, don't bother running the pump

### hpfpPumpVolume
Size of the pump chamber in cc. Typical Bosch HDP5 has a 9.0mm diameter, typical BMW N* stroke is 4.4mm.

### hpfpActivationAngle
How long to keep the valve activated (in order to allow the pump to build pressure and keep the valve open on its own)\nhttps://rusefi.com/forum/viewtopic.php?t=2192

### issFilterReciprocal


### hpfpPidP


### hpfpPidI


### hpfpPid_iTermMin
iTerm min value

### hpfpPid_iTermMax
iTerm max value

### hpfpTargetDecay
The fastest rate the target pressure can be reduced by. This is because HPFP have no way to bleed off pressure other than injecting fuel.

### vvtActivationDelayMs
We need to give engine time to build oil pressure without diverting it to VVT

### acrDisablePhase
During revolution where ACR should be disabled at what specific angle to disengage

### auxLinear1.v1


### auxLinear1.value1


### auxLinear1.v2


### auxLinear1.value2


### auxLinear2.v1


### auxLinear2.value1


### auxLinear2.v2


### auxLinear2.value2


### etbMinimumPosition
Set a minimum allowed target position to avoid slamming/driving against the hard mechanical stop in the throttle.

### tuneHidingKey


### torqueReductionActivationTemperature


### ALSMinRPM


### ALSMaxRPM


### ALSMaxDuration
Longest single anti-lag activation, counted from the moment all activation conditions are met. Releasing any condition re-arms it. 0 = no limit

### ALSMinCLT


### ALSMaxCLT


### alsMinTimeBetween


### alsEtbPosition


### acRelayAlternatorDutyAdder


### customSentTpsMin
null

### ALSIdleAdd


### ALSEtbAdd


### ALSSkipRatio


### acPressureEnableHyst
Hysterisis: if Pressure High Disable is 240kpa, and acPressureEnableHyst is 20, when the ECU sees 240kpa, A/C will be disabled, and stay disabled until 240-20=220kpa is reached

### tpsSecondaryMaximum
For Ford TPS, use 53%. For Toyota ETCS-i, use ~65%

### ppsSecondaryMaximum
For Toyota ETCS-i, use ~69%

### customSentTpsMax
null

### kLineBaudRate
null

### hpfpPeakPos
Crank angle ATDC of first lobe peak

### kLinePeriodUs


### rpmSoftLimitTimingRetard
Degrees of timing REMOVED from actual timing during soft RPM limit window

### rpmSoftLimitFuelAdded
% of fuel ADDED during window

### rpmHardLimitHyst
Sets a buffer below the RPM hard limit, helping avoid rapid cycling of cut actions by defining a range within which RPM must drop before cut actions are re-enabled.\nHysterisis: if the hard limit is 7200rpm and rpmHardLimitHyst is 200rpm, then when the ECU sees 7200rpm, fuel/ign will cut, and stay cut until 7000rpm (7200-200) is reached

### rpmSoftLimitRange
How far below the RPM hard limit the soft limit timing retard and added fuel start. They reach their full value at the hard limit. 0 = start at the RPM where the hard limit cut releases, see RPM limit hysteresis.

### benchTestOffTime
Time between bench test pulses

### boostCutPressureHyst
Defines a pressure range below the cut limit at which boost can resume, providing smoother control over boost cut actions.\nFor example: if hard cut is 240kpa, and boost cut hysteresis is 20, when the ECU sees 240kpa, fuel/ign will cut, and stay cut until 240-20=220kpa is reached

### benchTestCount
How many test bench pulses do you want

### iacByTpsHoldTime
How long initial idle adder is held before starting to decay.

### iacByTpsDecayTime
How long it takes to remove initial IAC adder to return to normal idle.

### canVssScaling
Scale the reported vehicle speed value from CAN. Example: Parameter set to 1.1, CAN VSS reports 50kph, ECU will report 55kph instead.

### oilTempSensor.config.tempC_1


### oilTempSensor.config.tempC_2


### oilTempSensor.config.tempC_3


### oilTempSensor.config.resistance_1


### oilTempSensor.config.resistance_2


### oilTempSensor.config.resistance_3


### oilTempSensor.config.bias_resistor
Pull-up resistor value on your board

### fuelTempSensor.config.tempC_1


### fuelTempSensor.config.tempC_2


### fuelTempSensor.config.tempC_3


### fuelTempSensor.config.resistance_1


### fuelTempSensor.config.resistance_2


### fuelTempSensor.config.resistance_3


### fuelTempSensor.config.bias_resistor
Pull-up resistor value on your board

### ambientTempSensor.config.tempC_1


### ambientTempSensor.config.tempC_2


### ambientTempSensor.config.tempC_3


### ambientTempSensor.config.resistance_1


### ambientTempSensor.config.resistance_2


### ambientTempSensor.config.resistance_3


### ambientTempSensor.config.bias_resistor
Pull-up resistor value on your board

### compressorDischargeTemperature.config.tempC_1


### compressorDischargeTemperature.config.tempC_2


### compressorDischargeTemperature.config.tempC_3


### compressorDischargeTemperature.config.resistance_1


### compressorDischargeTemperature.config.resistance_2


### compressorDischargeTemperature.config.resistance_3


### compressorDischargeTemperature.config.bias_resistor
Pull-up resistor value on your board

### speedometerPulsePerKm
Number of speedometer pulses per kilometer travelled.

### speedometerBenchTestFrequency
Frequency used by the "Test Speedo" bench test button, pulsed for a fixed duration.

### ignKeyAdcDivider
This is the ratio of the resistors for the Ingition key input, measure the voltage at the terminal and then adjust this number until the gauge matches the reading.

### maxInjectorDutyInstant
This sets an immediate limit on injector duty cycle. If this threshold is reached, the system will immediately cut the injectors.

### maxInjectorDutySustained
This limit allows injectors to operate up to the specified duty cycle percentage for a short period (as defined by the delay). After this delay, if the duty cycle remains above the limit, it will trigger a cut.

### maxInjectorDutySustainedTimeout
Timeout period for duty cycle over the sustained limit to trigger duty cycle protection.

### auxSpeed1Multiplier
null

### brakeMeanEffectivePressureDifferential
null

### tunerStudioSerialSpeed
Secondary TTL channel baud rate

### tcu_rangeSensorBiasResistor


### mc33810Nomi
Nominal coil charge current, 0.25A step

### mc33810Maxi
Maximum coil charge current, 1A step

### acPressure.v1


### acPressure.value1


### acPressure.v2


### acPressure.value2


### minAcPressure
value of A/C pressure in kPa/psi before that compressor is disengaged

### maxAcPressure
value of A/C pressure in kPa/psi after that compressor is disengaged

### minimumOilPressureTimeout
Delay before cutting fuel due to low oil pressure. Use this to ignore short pressure blips and sensor noise.

### auxLinear3.v1


### auxLinear3.value1


### auxLinear3.v2


### auxLinear3.value2


### auxLinear4.v1


### auxLinear4.value1


### auxLinear4.v2


### auxLinear4.value2


### engineShutDownPeriod


### knockSuppressMinTps
Below TPS value all knock suppression will be disabled.

### knockFuelTrimAggression
Fuel to odd when a knock event occurs. Advice: 5% (mild), 10% (turbo/high comp.), 15% (high knock, e.g. GDI), 20% (spicy lump),

### knockFuelTrimReapplyRate
After a knock event, reapply fuel at this rate.

### knockFuelTrim
Maximum Amount of Fuel trim when knock

### knockSpectrumSensitivity


### knockFrequency
"Estimated knock frequency, ignore cylinderBore if this one > 0"

### secondaryInjectorFuelReferencePressure
This is the pressure at which your injector flow is known.\nFor example if your injectors flow 400cc/min at 3.5 bar, enter 350kpa here.

### nitrousControlEnabled


### vvlControlEnabled


### keepIdleSolenoidWhenStopped
By default the idle solenoid is switched off whenever the engine is not turning, to be quieter and save power. Enable this to keep driving it to the position the idle controller asks for, which at zero RPM is the cranking curve for the current coolant temperature - for valves which need to rest somewhere other than de-energized. The valve is only driven for a minute after the engine stops turning, then switched off anyway to protect the coil and the battery.

### canSnifferIncludeBus
Include CAN bus in trace using Elmue SLCAN prefixes (CAN1: none, CAN2: &, CAN3: $). Disable for standard SLCAN clients such as SavvyCAN or slcand. Reconnect the sniffer after changing this setting.

### useCustomSdLoggingProfile


### stepperFlipDirection
Stepper idle: which end of travel the valve parks at. Normal: step 0 (the parking end) is 0% idle position. Flipped: step 0 is 100% idle position, so the valve parks fully open. Set the direction pin mode so that parking moves toward the end that is safe to push against.

### enableTorqueEstimator
Estimate engine torque from MAP, RPM, ignition timing and friction losses. Required for automatic TCU torque reduction. Manual shift reduction and brake torque reporting work independently.

### malfunctionIndicatorKeyOnDisabled
Check engine light with the key on and the engine stopped. On: lit, to show that the light works. Off: stays dark. Active error codes are shown either way.

### gearDetectionUseOutputShaftSpeed
Driveshaft reference for gear detection. Main Vehicle Speed uses wheel revolutions/km and final drive ratio. Output Shaft Speed reads shaft RPM directly and requires an OSS provider.

### gearDetectionRpmSourceIsInputShaftSpeed
RPM source when Speed Source is Output Shaft Speed. Main Vehicle Speed retains automatic input-shaft selection when that sensor is registered.

### useAcIdlePressureCurve
How much idle air to add while the A/C is on: a fixed amount, or a curve by A/C pressure.

### transmissionSlipDetectionEnabled
Compare the selected Slip RPM Source with expected RPM for the detected gear. Requires Speed Source = Output Shaft Speed, a valid gear and the minimum vehicle speed. Wheel-based references cannot identify transmission slip.

### transmissionSlipRpmSourceIsInputShaftSpeed
Input Shaft Speed measures internal gearbox slip. Engine RPM also includes clutch or torque-converter slip. Accurate gear ratios are required.

### purple8hpEnabled
Use the Purple 8HP gateway on the rusEFI CAN data bus. Requires rusEFI CAN broadcast and CAN read. Replaces both local shaft speed inputs.

### nitrousLuaGaugeArmingValue


### nitrousMinimumTps


### nitrousMinimumClt


### nitrousMaximumMap


### nitrousMaximumAfr


### nitrousActivationRpm


### nitrousDeactivationRpm


### nitrousDeactivationRpmWindow


### dfcoRetardDeg
Retard timing by this amount during DFCO. Smooths the transition back from fuel cut. After fuel is restored, ramp timing back in over the period specified.

### dfcoRetardRampInTime
Smooths the transition back from fuel cut. After fuel is restored, ramp timing back in over the period specified.

### nitrousFuelAdderPercent


### nitrousIgnitionRetard
Retard timing to remove from actual final timing (after all corrections) due to additional air.

### nitrousMinimumVehicleSpeed


### fuelLevelAveragingAlpha
Exponential Average Alpha filtering parameter

### fuelLevelUpdatePeriodSec
How often do we update fuel level gauge

### fuelLevelLowThresholdVoltage
Error below specified value

### fuelLevelHighThresholdVoltage
Error above specified value

### afrExpAverageAlpha
A higher alpha (closer to 1) means the EMA reacts more quickly to changes in the data.\n'1' means no filtering, 0.98 would be some filtering.

### sparkHardwareLatencyCorrection
Compensates for trigger delay due to belt stretch, or other electromechanical issues. beware that raising this value advances ignition timing!

### maxOilPressureTimeout
Delay before cutting fuel due to extra high oil pressure. Use this to ignore short pressure blips and sensor noise.

### idleReturnTargetRampDuration
Time for the idle RPM target to ramp down from the elevated return-to-idle value (the RPM on entering idle, at most normal target + 'RPM upper limit') to the normal target. Longer duration gives a gentler, slower settle to idle. Only used when 'Ramp target on return to idle' is enabled.

### wastegatePositionOpenedVoltage
Voltage when the @#WG_IN_SENTENCE#@ is fully open

### wastegatePositionClosedVoltage
Voltage when the @#WG_IN_SENTENCE#@ is closed

### vvlController.fuelAdderPercent


### vvlController.ignitionRetard
Retard timing to remove from actual final timing (after all corrections) due to additional air.

### vvlController.minimumTps


### vvlController.minimumClt


### vvlController.maximumMap


### vvlController.maximumAfr


### vvlController.activationRpm


### vvlController.deactivationRpm


### vvlController.deactivationRpmWindow


### rotationalIdleController.enabled
rotational idle enable feature

### rotationalIdleController.auto_engage
Automatic engagement of rotational idle

### rotationalIdleController.max_tps
Engage rotational idle under this Driver Intent.

### rotationalIdleController.auto_engage_clt_enable
Rotational Idle Auto engage CLT

### rotationalIdleController.auto_engage_clt
Rotational Idle Auto engage CLT.

### launchRpmThreshold
Launch RPM Threshold: when above 0, launch only engages if the activation switch (button/clutch) is pressed at or below this RPM, and stays latched while held - even past this RPM. This lets a standing launch (switch pressed low, revved up) coexist with flat shift / torque reduction (switch blipped high during an upshift). 0 disables the gate (legacy behavior).

### misfireDetectionEnabled
Misfire Detection: master enable. Active at idle only. Latches check-engine light (P0300) once the count threshold is reached.

### misfireConsecutiveCount
Misfire Detection: minimum flagged firings within the recent-firings window before a misfire is counted.

### misfireWindowFirings
Misfire Detection: sliding window size in firings across all cylinders.

### misfireCountThreshold
Misfire Detection: total counted misfires before the MIL latches. 0 = monitor-only.

### misfireK
Misfire Detection: threshold multiplier (baseline + K * wobble). Default 3.0.

### misfireWindowStart
Misfire Detection: window start, degrees after each cylinder's TDC.

### misfireWindowEnd
Misfire Detection: window end, degrees after each cylinder's TDC.

### misfireEmaAlphaDecel
Misfire Detection: EMA alpha when segment is slowing (above baseline).

### misfireEmaAlphaAccel
Misfire Detection: EMA alpha when segment is recovering (below baseline).

### misfireWobbleAlphaRise
Misfire Detection: wobble EMA alpha when spread is increasing.

### misfireWobbleAlphaFall
Misfire Detection: wobble EMA alpha when spread is decreasing.

### misfireSettleCycles
Misfire Detection: firings to wait after entering idle before flagging starts. 0 = immediate.

### dwellDutyModeEnabled
Dwell Duty Mode: when enabled, ignores the RPM/voltage dwell tables and computes dwell as a fixed percentage of the time between consecutive ignition pulses. Required for Ford TFI modules that expect a 50% duty cycle square wave.

### dwellDutyPercent
Dwell Duty Mode: percentage of the inter-spark interval used as coil dwell time. 50 = half the interval between pulses (standard TFI target).

### purple8hpBaseAddress
Match Purple's rusEfiOutputBaseAddress. The next ID carries shaft speeds, oil temperature and converter status. IDs above 2047 use extended frames.

### idleParkNeutralOffset
Signed idle position offset when Lua reports Park or Neutral via setParkNeutral(boolean). Negative values reduce opening, positive values increase it. Added to running open-loop idle, not target RPM. Zero disables the correction.

### transmissionSlipMinVss
Below this vehicle speed, transmission slip is invalid. Zero is reset to the 5 km/h default.

### outputShaftSpeedSensorTeeth
Pulses per output-shaft revolution.

### ossFilterReciprocal
Output-shaft low-pass filter reciprocal. Higher values average more teeth.

### rollingLaunchEnabled
Hold a captured RPM window while moving with the activation switch or Lua trigger held.

### rollingLaunchTimingRetard
Ignition timing removed while armed. This is relative retard, not an absolute timing target.

### rollingLaunchFuelAdderPercent
Additional fuel while armed. Removed immediately when disarmed.

### rollingLaunchRampOutTime
Time for the timing retard to decay to zero after release or loss of an arming gate. Zero removes retard immediately.

### rollingLaunchRpmWindow
RPM above the captured arming RPM where spark skip reaches 100%. Zero requests a hard cut at the captured RPM.

### rollingLaunchMinArmRpm
Minimum RPM while the trigger is held. Crossing this gate can arm without another button press.

### rollingLaunchMaxRpm
Maximum captured target RPM. The normal rev limiter remains independent.

### rollingLaunchMinVss
Minimum vehicle speed while the trigger is held. Requires valid vehicle speed.

### tpsExpAverageAlpha
Exponential smoothing applied independently to TPS1 and TPS2 on each resolved sensor read.\n1 passes readings through. Lower values add smoothing and feedback delay. This is not a fixed-rate filter.

### tpsExpAverageResetThreshold
If TPS changes by at least this much within tpsExpAverageResetTimeMs, the ExpAverage filter resets and jumps straight to the new raw value instead of smoothing into it. Set to 0 to disable.

### tpsExpAverageResetTimeMs
Time window for tpsExpAverageResetThreshold - a change of that size within this many milliseconds triggers an immediate ExpAverage reset. Set to 0 to disable.

### burstKnockEnabled
Pull ignition timing while the TPS acceleration-enrichment threshold is exceeded, then decay the retard to zero. This uses the TPS delta and lookback, not acoustic knock detection.

### burstKnockDecayTime
Linear decay time measured from the last above-threshold TPS sample. Zero removes retard as soon as the transient ends.

### ghostCamEnabled
Ghost Cam: master enable. Requires the Engine State Machine.

### ghostCamCltMin
Ghost Cam: minimum coolant temperature required to engage. Below this the mode cannot activate.

### ghostCamIdleBaseDuty
Ghost Cam: open-loop idle valve base duty override. Replaces the CLT-table idle position while active (closed-loop idle correction still adds on top).

### ghostCamIdleRpm
Ghost Cam: idle RPM target override. Used as the closed-loop idle RPM setpoint while active.

### ghostCamTargetAfr
Ghost Cam: AFR target override. Short term trim stays active and chases this target.

### ghostCamIntakeCamAngle
Ghost Cam: VVT intake cam target override. Cam overlap is the primary lope mechanism on VVT engines.

### ghostCamExhaustCamAngle
Ghost Cam: VVT exhaust cam target override.

### ghostCamTimingPid.pFactor


### ghostCamTimingPid.iFactor


### ghostCamTimingPid.dFactor


### ghostCamTimingPid.offset
Linear addition to PID logic\nAlso known as feedforward.

### ghostCamTimingPid.periodMs
PID dTime

### ghostCamTimingPid.minValue
Output Min Duty Cycle

### ghostCamTimingPid.maxValue
Output Max Duty Cycle

### smWotTpsThreshold
Engine SM: TPS threshold above which the engine is at Wide Open Throttle.

### stateBasedStft
Engine SM: drive STFT region selection from the live SM state (Idle/Overrun/WOT/Cruise) instead of the RPM/load region thresholds. The per-region STFT settings (time constant, max add/remove) are reused unchanged.

### smSecondClutchSwitchAvailable
Engine SM: a second clutch switch is also wired (e.g. both Clutch-Up and Clutch-Down, not just whichever is selected below). Lets shift detection open the window on the earliest available press edge and close it on the earliest available release edge, instead of relying solely on the configured switch's own edges.

### smRelatchOnClutchDown
Engine SM: while the shift latch (smShiftLatchTimeMs) is active, a fresh Clutch-Down full-press resets it back to the full duration instead of letting it expire -- keeps Upshifting/Downshifting asserted through a flurry of quick consecutive shifts. Requires smSecondClutchSwitchAvailable (both Clutch-Up and Clutch-Down wired).

### smAccelRateThreshold
Engine SM: RPM/s rate threshold to enter the Accelerating state. Also the accumulator gain normalizer while accelerating -- at exactly this rate the accumulator climbs at smAccumulatorGain pct/s, faster rates climb proportionally faster. 0 disables the Accelerating state. In VSS Rate mode this numeric value also normalizes the accumulator signal in km/h/s.

### smDecelRateThreshold
Engine SM: RPM/s rate threshold to enter the Decelerating state (RPM falling faster than this). Also the accumulator normalizer in Overrun. 0 disables the Decelerating state. In VSS Rate mode this numeric value also normalizes the accumulator signal in km/h/s.

### smRpmRateWindowMs
Engine SM: Time window used to compute RPM rate of change (RPM/s, "RPM/t") for Accelerating/Decelerating state detection and the RPM-rate shift-accumulator signal. Larger values smooth out sensor/tooth noise at the cost of slower response, smaller values track faster but are noisier. Internally floored to one slow-callback tick (50 ms). smAccelRateThreshold/smDecelRateThreshold stay in RPM/s regardless of this setting and do not need re-tuning when it changes.

### smShiftLatchTimeMs
Engine SM: once shift direction is confirmed, hold Upshifting/Downshifting true for at least this long. 0 = no latch.

### smTransientHoldTimeMs
Engine SM: time to hold the Transient state after the accel-enrichment threshold drops. 0 = no hold.

### smShiftMinVss
Engine SM: VSS Rate mode only -- minimum vehicle speed. Below this the accumulator decays instead of accumulating. 0 = no minimum.

### smAccumulatorUpshiftThreshold
Engine SM: Accumulator must reach or exceed this value (0..100) to confirm an upshift. The accumulator runs from -100 to +100.

### smAccumulatorDownshiftThreshold
Engine SM: Accumulator must reach or fall below the negative of this value (0..100) to confirm a downshift.

### smAccelHoldMs
Engine SM: once the Accelerating rate threshold is met, hold the Accelerating state for at least this long after the rate drops back below threshold. A fresh threshold crossing during the hold resets it back to the full duration. Broken immediately by a lift into the Coasting/Overrun phase, so a stale hold can never mask Overrun/DFCO. 0 = no hold (raw signal, legacy behavior).

### smAccumulatorGain
Engine SM: Accumulator climb rate in %/s per 1x threshold ratio. At exactly the threshold rate, the accumulator changes by this many %/s. Larger = faster response.

### smAccumulatorDecayRate
Engine SM: Rate at which the accumulator decays toward 0 (%/s) when the signal is within the ±threshold dead-band. Larger = faster decay.

### smAccumulatorSnapTimeMs
Engine SM: once continuously in the Accelerating state for this long, a still-negative accumulator (left over from a prior decel run) is forced to 0 instead of waiting for it to decay/climb across zero on its own. Symmetrically, once continuously in Decelerating or Overrun for this long, a still-positive accumulator is forced to 0. Lets a same-gear direction reversal (e.g. a long overrun immediately followed by acceleration) shed a large stale opposite-sign accumulator quickly, rather than needing an equally long run the other way to null it out and risking a stale shift-direction call (e.g. a spurious downshift blip on clutch-in right after tipping back into the throttle). 0 = disabled (legacy decay/cross-only behavior).

### smColdTempThreshold
Engine Temperature Overlay: CLT below this is Cold engine. Between this and smHotTempThreshold is Operating temperature.

### smHotTempThreshold
Engine Temperature Overlay: CLT above this is Hot engine. Below smColdTempThreshold is Cold, between both is Operating temperature.

### wotEnrichmentEnabled
Add an AFR offset according to continuous time in the Engine State Machine WOT state. Requires Enable Engine State Machine. Negative values richen; positive values lean. Leaving WOT resets the timer and offset.

### vvtAdvancedModeEnabled
VVT Advanced Mode: master enable. Replaces the fixed PID offset (Hold Duty) with an oil-pressure-based base duty curve, and the fixed PID P factor with a distance-from-target P factor curve.

### vvtIntake_iTermMin
Intake VVT integral minimum. Applies in both basic and advanced modes.

### vvtIntake_iTermMax
Intake VVT integral maximum. Applies in both basic and advanced modes.

### vvtExhaust_iTermMin
Exhaust VVT integral minimum. Applies in both basic and advanced modes.

### vvtExhaust_iTermMax
Exhaust VVT integral maximum. Applies in both basic and advanced modes.

### coastingFuelCutRequiresGear
Require a valid DetectedGear greater than zero for the Overrun path. Neutral, unknown or invalid gear prevents overrun fuel cut. Configure gear detection before enabling. Does not restrict the Decel path.

### secondaryFpActivationRpm
Secondary pump engages only when RPM, fueling load and TPS all exceed their thresholds.

### secondaryFpActivationLoad
Fueling-load threshold for the secondary pump. Speed Density uses MAP in kPa, other fueling algorithms use their own load scale.

### secondaryFpActivationTps
TPS threshold for the secondary pump.

### secondaryFpTpsHysteresis
Secondary pump releases when any input falls below its activation threshold minus hysteresis.

### secondaryFpRpmHysteresis
RPM release hysteresis for the secondary pump.

### secondaryFpLoadHysteresis
Fueling-load release hysteresis for the secondary pump.

### fuelPumpPwmFrequency
PWM command frequency. Use a compatible pump controller or power driver and its specified frequency. Burn frequency changes.

### fuelPumpMinDuty
Minimum duty while pressure control is active, including relief or an invalid control result. An inactive pump always receives zero duty.

### fuelPumpMaxDuty
Maximum running duty and key-on prime duty.

### fuelPumpControl.pFactor


### fuelPumpControl.iFactor


### fuelPumpControl.dFactor


### fuelPumpControl.offset
Linear addition to PID logic\nAlso known as feedforward.

### fuelPumpControl.periodMs
PID dTime

### fuelPumpControl.minValue
Output Min Duty Cycle

### fuelPumpControl.maxValue
Output Max Duty Cycle

### fuelPump_iTermMin
Minimum integral correction.

### fuelPump_iTermMax
Maximum integral correction.

### fuelPumpAggressiveRelief
Hold minimum active duty during low-demand overpressure. Intended for returnless systems. Feedback resumes below the recovery threshold or when fuel demand increases.

### fuelPumpReliefMaxInjectedMass
Relief is eligible below this injected mass per cycle.

### fuelPumpReliefEngageOverpressure
Engage relief above target pressure plus this value.

### fuelPumpReliefRecoverOverpressure
Release relief at or below target plus this value. Set below the engagement threshold.

### tcu_shiftTime


### cel_battery_min_v
"Minimum Battery Voltage"

### cel_battery_max_v
"Maximum Battery Voltage"

### cel_map_min_v
"Minimum MAP V"

### cel_map_max_v
"Maximum MAP V"

### cel_iat_min_v
"Minimum IAT V"

### cel_iat_max_v
"Maximum IAT V"

### cel_tps_min_v
"Minimum TPS V"

### cel_tps_max_v
"Maximum TPS V"

### dynoRpmStep
@@DYNO_RPM_STEP_TOOLTIP@@

### dynoSaeTemperatureC
@@DYNO_SAE_TEMPERATURE_C_TOOLTIP@@

### dynoSaeRelativeHumidity
@@DYNO_SAE_RELATIVE_HUMIDITY_TOOLTIP@@

### dynoSaeBaro
@@DYNO_SAE_BARO_TOOLTIP@@

### dynoCarWheelDiaInch
@@DYNO_CAR_WHEEL_DIA_INCH_TOOLTIP@@

### dynoCarWheelAspectRatio
@@DYNO_CAR_WHEEL_ASPECT_RATIO_TOOLTIP@@

### dynoCarWheelTireWidthMm
@@DYNO_CAR_WHEEL_TIRE_WIDTH_TOOLTIP@@

### dynoCarGearPrimaryReduction
@@DYNO_CAR_GEAR_PRIMARY_REDUCTION_TOOLTIP@@

### dynoCarGearRatio
@@DYNO_CAR_GEAR_RATIO_TOOLTIP@@

### dynoCarGearFinalDrive
@@DYNO_CAR_GEAR_FINAL_DRIVE_TOOLTIP@@

### dynoCarCarMassKg
@@DYNO_CAR_CAR_MASS_TOOLTIP@@

### dynoCarCargoMassKg
@@DYNO_CAR_CARGO_MASS_TOOLTIP@@

### dynoCarCoeffOfDrag
@@DYNO_CAR_COEFF_OF_DRAG_TOOLTIP@@

### dynoCarFrontalAreaM2
@@DYNO_CAR_FRONTAL_AREA_TOOLTIP@@

### wizardNumberOfCylinders


### wizardFiringOrder


### wizardMapSensorType


### wizardCrankTrigger


### wizardCamTrigger


### wizardInjectorFlow


### wizardDisplacement


### wizardCltSensor


### wizardTps


### wizardIgnitionOutputs


### wizardInjectorOutputs


### wizardVeTable


### sdLoggingSchemaId


### brakePressure.v1


### brakePressure.value1


### brakePressure.v2


### brakePressure.value2


