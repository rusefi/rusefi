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

## HD81 binary recordings

To include the two board recordings, pass the directory containing `free-rev.mlg`
and `july-5/2026-07-05_10.49.15.mlg` alongside the generated files.

```sh
bash gradlew :autotune-replay:test -Phd81Generated=../fw-iws/generated -Phd81Recordings=../fw-iws/tests/resources
```

Use `hd81-binary-labels.properties` for these MLGs. They log Gego and VBatt by
channel name and use a longer TPS acceleration label than the MSL.

Each replay writes `filters.csv` with independent counts for every distinct INI
filter. Counts cover raw input rows, including duplicate timestamps, before
alignment and rejection priority. One row can fail several filters. Missing
values are counted separately. Use `samples.csv` for the verdict per judged
point and bank.

Both recordings fail the simulator INI's 60 °C coolant threshold on every
input row (4,467 free-rev and 4,711 July). July also has 403 rows below 12 V.
These runs check that the gates prevent corrections on both banks. The
simulator calibration is a substitute and some gate channels are missing.
