# VE replay regression recordings

The standard replay tests use the console's recorded MLG and MSL with the January
INI and MSQ. The MLG checks filtered samples. The HD81 MSL exercises delay,
transients and VE mismatch detection against a substitute single-table tune.

For a two-bank baseline, use HD81 generated files with signature
`rusEFI master.2026.12.27.hd81.249027580`. From the repository root run

```sh
bash gradlew :autotune-replay:test -Phd81Generated=../fw-iws/generated
```

To inspect the same run outside the test, choose a fresh report directory.

```sh
board=../fw-iws/generated
bash gradlew -q :autotune-replay:replay --args="$board/tunerstudio/generated/rusefi_hd81.ini $board/simulator_tune_HARLEY_2021.msq java_console/ui/src/test/resources/logview/test-log-1.msl hd81-report java_tools/autotune-replay/src/test/resources/hd81-labels.properties"
```

The optional fifth argument is a UTF-8 Java properties file mapping INI output
channels to exact log labels. Raw channel names have first priority, followed by
explicit mappings and INI datalog labels. Mappings do no unit conversion.

The recorded ride used a different calibration and firmware. The simulator tune
exercises both banks but produces unit and VE mismatches and lacks some recorded
gate inputs. The two numerical proposals are regression expectations only.
Do not use these results to calibrate the bike.
