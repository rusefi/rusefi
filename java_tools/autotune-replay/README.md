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

### Feature audit against `ve-autotune`

The reference data covers 87 model traces and 20 Swing scenarios including
both 2% and 5% deadbands. Sixteen scenarios compare all 40 final RAM cells
within one stored increment (0.1 VE). These are the walk, second Start, hand
edit, alternate load, keep-armed, unread trims, Restore and trim-free Restore.
Only the initial grouped edit is compared for the other four scenarios.
End values alone do not establish identical timing or intermediate writes.

| Feature | Current behavior and evidence | Comparison limits |
| --- | --- | --- |
| Acquisition and display | `VeAutotuneTest` covers per-poll collection, pause, stale feeds, layout and readout smoothing. `VeFrameRateTest` covers rate feedback. | The pane stops tuning on hide. The reference can continue polling while hidden. No pixel comparison. |
| Filtering and delay | `DelayParityTest`, `DelayPerTableTest`, `ReversionGateTest` and `LugFilterTest` exercise delayed attribution, table selection and rejection rules. | Recorded channel availability and units still matter. |
| Cell estimates and limits | `CellStatisticsTest`, `LeaveAloneBandTest`, `HighLoadAdditionPaceTest` and `VeLimitsPanelTest` cover weighting, deadbands, high load and editable limits. | Only the listed reference scenarios compare final pane tables. |
| Preview and Apply | `ApplyReviewTest`, `ApplySequenceTest` and `VeAutotuneTest` cover selected tables, grouped edits, RAM confirmation and trim clear. | Apply requires confirmation. No physical ECU verification. |
| Live writes | `LiveReferenceTraceTest`, `LiveWriterTest` and `VeLivePaneReferenceTraceTest` cover periodic edits, pending writes and RAM timeouts. | The operator selects banks explicitly. The reference can start all learnable tables in one press. |
| Detector and rescue | `KeepArmedDynoTest`, `VeKeepArmedLinkTest` and `LeanRescueDynoTest` cover detector traffic, late replies, cancellation and rescue. | Rescue requires separate consent. Serial tests use simulated replies. |
| Setting change | A structural edit ends authorization even during upload. Restart selects banks again and Restore returns to the reloaded image. | Reference keeps the writer active and restores an earlier baseline. First edit only. |
| Changed LTFT on reconnect | Link replacement drops the previous run. A new Start can add fuel while waiting for proof. A subsequent run with fresh pages can remove fuel. | Reference continues the old session with removals blocked. First edit only. |
| Restore and hand edits | Both Restore comparisons use explicit Stop. The trim-free case reads a persisted transfer, preserves hand-edited fuel and waits for verified returned trims. | The confirmation tests also reject expired proof, changed RAM and restarts. No physical power cycle. |
| Burn and recovery | `VeBurnWireTest`, `VeLivePaneReferenceTraceTest` and `TrimRecoveryTest` cover refused commands, acknowledged flash, reconnect, record reload and failed saves. | Stop leaves edits in RAM. Burn requires a separate decision. Simulated storage faults do not prove power-loss durability. |
| Offline replay | `LiveOfflineParityTest` compares successive fixed-tune reports to one live run at four RPM/load points. `OfflineReplayTest` exercises real and synthetic logs. | A warm matched two-bank ride with positive corrections remains unverified. |

The outstanding validation is a matched capture, then a controlled ECU bench
check of RAM readback, explicit Burn, power cycle and LTFT persistence. The
reference comparisons cannot establish hardware behavior or cover every
combination of tune settings.

### Console CI

Console CI checks the extracted fixtures in a shallow checkout with
`python3 java_tools/autotune-replay/compare_reference.py --pinned`. To refresh
the pin, first verify the fixtures against the intended Git revision with the
full comparison above. Then update the revision comment and PIN using the
digest printed by the pinned check. Review the fixture changes with the pin.

After `bash gradlew test`, run `python3 java_tools/autotune-replay/parity_report.py`
to summarize the six required suites. Only the four replay cases that depend
on external HD81 files may be skipped.

## Simulator, convergence and polling checks

See the [operator guide](../../docs/ve-autotune.md) for session exports and the
separate physical ECU checklist.

Build the default f407-discovery simulator with the firmware submodules
initialized. Run it in a dedicated directory with port 29001 available.

```sh
make -C simulator -j12
simulator/build/rusefi_simulator
```

From another terminal in the repository root, run the read-only protocol test.

```sh
bash gradlew :ui:test --tests '*VeSimulatorTest' -PveSimulatorIni=firmware/tunerstudio/generated/rusefi_f407-discovery.ini
```

The INI must match the running firmware signature. The test reads the main
page over TCP, checks the cached page against the ECU and compares the preview
to the stored table cells. It issues no edits or Burn. Stop the simulator
afterward. Without the property the test is skipped.

The feedback and polling tests use synthetic sensors and simulated RAM.
They run without a TCP connection.

```sh
bash gradlew :models:test --tests '*LiveConvergenceTest' --tests '*LiveInputSafetyTest'
bash gradlew :ui:veSoak
```

- The feedback test reverses the two banks' 12% errors, computes each new
  lambda from acknowledged VE and checks the final 20 seconds for drift or
  extra edits within the 2% band.
- Input tests exercise missing readiness, invalid RPM and wideband values,
  extreme finite readings and the live versus offline readiness policy.
  The correction limits apply even when a reading is far outside the band.
- The regular UI suite runs one simulated minute. `:ui:veSoak` runs five
  simulated minutes (7,500 polls plus setup and shutdown) under a 128 MB heap.
  The event queue must complete each five-refresh batch within ten seconds.
  This detects stalls and gross memory exhaustion. It does not measure
  interactive latency or establish a long-term memory growth rate.
