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

## Positive correction check for a matched ride

Use an externally supplied directory containing the ride's actual
`firmware.ini`, `tune.msq` and `ride.mlg`. Add `labels.properties` if the
default HD81 binary labels differ. Choose a warm recording with supported
positive adjustments on both banks.

```sh
bash gradlew :autotune-replay:test -Phd81Ride=/path/to/capture --tests '*OfflineReplayTest.warmHd81Ride'
```

The replay checks INI and MSQ signatures. The test rejects reported unit
or ECU VE mismatches and requires accepted samples and a positive, time-supported
VE change on each bank. These checks cannot prove the tune came from the ride.
Keep the original log and calibration together. The available MSL with the
simulator calibration yields decreases on both banks (56.4 to 42.9 and
56.9 to 42.2) and reports mismatches. Neither it nor the cold MLGs validates
positive corrections from a matched capture.

## Compare against VE Autotune reference traces

Run these checks from the repository root with the local reference branch available.

```sh
python3 java_tools/autotune-replay/compare_reference.py ve-autotune
bash gradlew :models:test --tests 'com.rusefi.autotune.*' :ui:test --tests '*VeLivePaneReferenceTraceTest'
```

The script checks the 87 model trace files byte for byte and verifies the
extracted Swing expectations against the Git tree. The Java tests run against
the checked-in expectations without needing that branch. To deliberately update
the Swing data, add `--update-endpoints` and review the resulting diff.

At both 2% and 5%, the Swing tests compare all 40 VE cells for the walk, second
Start, Restore, hand edit, alternate load, keep-armed and unread trim cases
within one stored increment (0.1 VE). Restore compares the returned VE after
an explicit Stop. Setting changes, trim-free Restore and changed trims compare
only the initial grouped edit against the branch. Separate tests exercise
the current reconnect, Restore and setting-change policies.

Console CI checks the extracted fixtures in a shallow checkout with
`python3 java_tools/autotune-replay/compare_reference.py --pinned`. To refresh
the pin, first verify the fixtures against the intended Git revision with the
full comparison above. Then update the revision comment and PIN using the
digest printed by the pinned check. Review the fixture changes with the pin.

After `bash gradlew test`, run `python3 java_tools/autotune-replay/parity_report.py`
to summarize the six required suites. Only the four replay cases that depend
on external HD81 files may be skipped.
