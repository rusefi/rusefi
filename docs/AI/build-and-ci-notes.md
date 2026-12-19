# Build and CI Notes

Build-system, CI and simulator details moved out of CLAUDE.md.

### Dependency caches

The shared Java setup action uses `gradle/actions/setup-gradle` as the sole
Gradle cache owner, including downloaded distributions and dependencies.
Pull-request and pull-request-target runs restore caches read-only; other
events can populate their branch-scoped caches. Do not add overlapping
`setup-java` or manual Gradle-home caching.

Linux firmware and universal-bundle jobs persist only the pinned Windows
dependency archives under `~/.cache/rusefi/7za` and `~/.cache/rusefi/jre`.
The archive preparation helpers verify checksums even after cache restoration.
Extracted runtimes, generated files and firmware build outputs are not part of
these dependency caches.

Cache keys track the 7za preparation script or JRE manifest, not board names or
commit IDs. GitHub cache entries are immutable: if a stored entry is corrupt,
delete that entry or bump the corresponding cache-key version to replace it.
Cold or evicted caches still require upstream downloads; concurrent jobs can
download the same dependency before the first successful job saves its cache.
Bounded retries handle transient failures without accepting unverified files.
The JRE downloader honors numeric `Retry-After` delays up to 30 seconds;
unsupported header forms fall back to exponential delays. A longer requested
delay is capped rather than extending the CI wait indefinitely.
Explicit offline archive inputs remain fail-closed and are never repaired or
modified automatically.

Firmware and unit-test builds keep dependency files in `firmware/.dep/` and `unit_tests/.dep/` (separate from the object dirs). After a source file is moved or deleted (e.g. a controller promoted into `controllers/modules/`), incremental builds fail with `No rule to make target '<old path>.cpp'` until the stale `.dep` is removed - `make clean` or `rm -rf .dep` fixes it; wiping only `build/obj` does not. Also note the first build after such a wipe can measure several KB larger than an identical follow-up build - for flash-size comparisons, compare consecutive rebuilds of each variant, never a single post-wipe build. `firmware/bin/compile.sh` has been observed to exit 0 even when the underlying `make` failed - check the log (or that `build/rusefi.elf` got a new timestamp), not just the exit code.

After ChibiOS build-rule changes, validate generated-header dependencies with an empty `DEPDIR` (a fresh directory under `/tmp` is sufficient). Existing compiler-generated `.dep` files can hide missing explicit Makefile prerequisites: an incremental build generates the RAM disk correctly while a clean CI build compiles against its checked-in placeholder header.

Firmware and host builds share `firmware/controllers/generated/page_*_generated.h`.
After building a target with a different page layout, regenerate the default
host configuration with
`bash gen_config_board.sh config/boards/f407-discovery f407-discovery` from
`firmware/` before building unit tests. A fresh per-board signature does not
guarantee that these shared headers match the selected board.

On STM32F4, a linker error at `.heap_ccm` saying `cannot move location counter
backwards` from an address above `0x10010000` means static data exceeds the
64 KiB CCM RAM region, not flash. Inspect both SRAM and CCM before removing
features. `PERSISTENT_LOCATION=` places the settings container in main SRAM;
the Lua configuration page stays in CCM and Lua can allocate from both heaps.

F4 can overflow both SRAM and CCM in the same build. The linker stops at the
first backwards heap assignment, so fixing main SRAM can expose a second CCM
failure. After linking, inspect `__heap_base__`/`__heap_end__` and
`__heap_ccm_base__`/`__heap_ccm_end__`: the memory-usage table counts the heaps
as allocated and reports 100% even when space remains. Firmware CI samples
boards using their metadata `SKIP_RATE`; a green master run is not evidence
that a particular board was built.

### Hardware CI settings-write timing

Trigger geometry updates require zero measured RPM (`[tag:trigger_update_zero_rpm]`),
and a rejected update is not retried on engine stop, so the autotest helpers wait for
the reported RPM instead of sleeping:

- `EcuTestHelper.setEngineType()` disables self-stimulation and waits for a fresh zero
  RPM sample before `set engine_type`. A fixed two-second sleep is not enough: the
  firmware no-events timeout (`NO_RPM_EVENTS_TIMEOUT_SECS`) is also two seconds.
- `EcuTestHelper.sendTriggerConfigurationCommand()` wraps a direct trigger command
  (`set trigger_type`, `set_toothed_wheel`) in stop stimulation / wait for zero /
  command / resume self-stimulation. `stopStimulationAndAwaitZeroRpm()` is the first
  half, for tests which continue with external stimulation.
- `rpm 0` is not a way to reach zero RPM under self-stimulation: the paused stimulator
  PWM still invokes its state callback every `NAN_FREQUENCY_SLEEP_PERIOD_MS`, which
  feeds one trigger edge each time, so measured RPM settles at a low non-zero value.
- `IoUtil.awaitRpm()` listens for value changes and waits its full timeout when RPM
  already has the target value; `EcuTestHelper.assertSensorEventually()` accepts an
  unchanged fresh sample.

A skipped rebuild shows up as `Skipping trigger configuration update: RPM > 0` in the
test log. The stimulator and decoder then keep the previous engine's shape while the RPM
multiplier follows the new configuration, typically as `rpm change did not happen` with
a 2x or 0.5x RPM. Commands which change `globalTriggerAngleOffset` at speed are skipped
the same way.

Hardware CI's F407 `HighRevTest` is sensitive to asynchronous settings burns: `setEngineType()` queues a forced save, while the Java helper resumes configuration changes after a fixed sleep. Passing master runs can already contain `Flash: validation failed`; do not treat that message alone as a new regression. In PR #10186, adding a 5 s settings retry backoff moved the next erase from the RPM settling period into the 40 s assertion window, producing `engine stopped`, ~1200 ms coil-overcharge warnings, and 6000 -> 0 RPM failures. Self-stimulation explicitly permits settings writes even on F4, where flash erase stalls execution. Check flash-write timing against the assertion window before investigating trigger decoding. The cause of the original validation mismatches was not established by those logs (concurrent mutation of the live configuration is a candidate).

### Hardware CI ST-LINK diagnostics

With st-flash 1.8.0, `Mass erase completed successfully` followed by `Failed to reset device` can still return exit 0: the erase result remains in `err` when reset failure jumps to cleanup (upstream `src/st-flash/flash.c`). An exit-code-only wrapper therefore cannot establish successful reset. Repeated `0 KiB flash` plus reset timeouts indicates invalid target discovery, even if the probe serial and chip ID are readable; check target power, NRST and SWD connections before blaming the firmware image. The zero size also makes the normal flash base fail st-flash's write-region bounds check (`Unknown memory region`).

### GHA apt sources

Workflows install apt packages only through `sudo bash misc/actions/apt-install.sh <package>...`
(or `ubuntu-install-tools.sh --ci` for the firmware tool set, which calls it).
The script skips packages that are already installed without touching the
network, and otherwise delegates acquisition to
`add-ubuntu-latest-apt-mirrors.sh` and installs with `apt-get --no-download`.
Do not add a bare `apt-get install` or `apt-get update` to a workflow: it has
no index check, no download timeout and no mirror fallback. `sudo` drops the
environment, so pass overrides inline, for example
`sudo APT_DOWNLOAD_TIMEOUT=15m bash misc/actions/apt-install.sh kicad`. A PPA
is added with `add-apt-repository --no-update` before the call.

`misc/actions/add-ubuntu-latest-apt-mirrors.sh` owns `apt-get update` for CI.
A hosted runner can come up with an empty `/etc/apt/sources.list.d/ubuntu.sources`:
`apt-get update` then exits 0 after reading only third-party indexes, and
installs fail with `has no installation candidate`. An exit code alone
therefore does not prove the index is usable. Each attempt checks that every
requested package has an install candidate (or, without packages, that an
Ubuntu archive is loaded) and prints the source files and `apt-cache policy`
on the first failure.

The check captures `apt-cache policy` output into a variable before matching.
Piping it straight into `grep -q` under `set -o pipefail` fails every time for
the per-package form: grep exits on the `Candidate:` line, apt-cache dies of
SIGPIPE while printing the version table, and the pipeline reports failure even
though the candidate exists. The same applies to any `producer | grep -q` test
in a `pipefail` script.

When the update works but the index is unusable, the script writes
`rusefi-ubuntu-fallback.sources` before trying other mirror hosts. That file
must reproduce a healthy runner's layout: the runner's own
`mirror+file:/etc/apt/apt-mirrors.txt`, the release, `-updates`, `-backports`
and `-security` suites, and no `Architectures:` field. Ubuntu 26.04 runner
images are installed from the `amd64v3` architecture variant; a source limited
to `amd64` makes apt resolve an install by downgrading the installed toolchain,
which `apt-get -y` refuses (`Packages were downgraded and -y was used without
--allow-downgrades`).

### Gradle dependency downloads

Gradle retries a transient repository error (HTTP 429, 408, 5xx, timeouts)
3 times with 1 s and 2 s of back-off by default, so a Maven Central rate limit
fails the build within seconds (`Received status code 429 from server: Too Many
Requests`). `gradle.properties` and `android/gradle.properties` raise this to
6 attempts with a 2 s doubling back-off through
`systemProp.org.gradle.internal.repository.max.tentatives` and
`systemProp.org.gradle.internal.repository.initial.backoff`. They are internal
Gradle properties read by `ErrorHandlingModuleComponentRepository`; the
similarly named `org.gradle.internal.network.retry.*` pair only affects
publishing. Verify them after a Gradle upgrade by resolving a dependency from a
local HTTP server that always answers 429 and counting the requests.

### Simulator build feature flags

The simulator Makefile does not track changes to board-derived
`TS_PAGE_GUARD_DEFS` as object dependencies. When switching between board
configurations with different feature flags (for example, `EFI_LUA=FALSE` and
Lua enabled), run `make clean` in `simulator/` before validating the new build;
otherwise stale objects can make it appear to pass without compiling the new
configuration.

### Simulator Functional Test (local WSL quirks)

`./gradlew simulatorFunctionalTestLauncherWithSimulator` (repo root; also CI `build-simulator.yaml`, Linux-only) launches `simulator/build/rusefi_simulator` and talks TS protocol over TCP :29001. Two local traps, both hit 2026-08-25:

- **Anything already listening/connecting on :29001 corrupts the run.** Windows-side apps (e.g. `rusefi_dash.exe`) reach the WSL simulator via WSL2 localhost forwarding and auto-connect to every simulator the test launches; the launcher then fails with "No response from simulator". Check `tasklist.exe` for dash/console processes before debugging "mystery" connection failures.
- **Bench-pin timing asserts (`testPwmPin`, `testOutputPin`) are wall-clock based and flaky under WSL2 load** — a loaded machine fails a *different* pin test each run with duration mismatches. The FS-image / CAN / trigger asserts are deterministic; treat lone pin-duration failures locally as environmental and let CI arbitrate.

```bash
# Generate configs for a specific board
firmware/gen_config_board.sh <board>

# Generate all board configs
firmware/gen_config.sh

# Generate enum-to-string conversions
firmware/gen_enum_to_string.sh
```

### Compiler warnings

- Warnings-as-errors differ per compiler: unit tests build under both GCC (Linux/Windows CI) and clang (macOS CI, or `make CC=clang` locally), and each catches things the other silently accepts (e.g. clang's `-Wunused-but-set-variable`/`-Wdynamic-class-memaccess`; GCC 13 and clang 18 both *suppress* `-Wtype-limits`-style tautological-comparison warnings inside template bodies, so a finding reported by one CI compiler may be unreproducible locally). Before declaring a warning fix complete, build unit tests with both: `make -j12` and `make clean && make CC=clang -j12`. GCC-only flags in `firmware/rusefi_rules.mk` must stay behind its `USE_CLANG` guard; `unit_tests/unit_test_rules.mk` sets `USE_CLANG` from clang auto-detection *before* including the shared rules — keep that ordering.

#### Adding feature flags used by shared code

The firmware, simulator, and unit tests have independent feature definitions.
Adding a default to `firmware/config/stm32f4ems/efifeatures.h` covers its F7/H7
inheritors, but does **not** cover `simulator/simulator/efifeatures.h` or
`unit_tests/efifeatures.h`. When adding a flag used in shared `#if` expressions,
give it an explicit value in each applicable feature header, including `FALSE`
for unsupported hardware. Check other standalone port headers when applicable.
Do not suppress `-Wundef` or replace the guards with `#ifdef` to hide a missing
definition.

- MinGW/COFF weak fallback definitions must be visible in the calling
  translation unit. A separate weak definition does not resolve an ordinary
  external reference; weakening only the caller can produce a successful
  link with a call to address zero. On Windows, the trigger central caller
  includes the `boardTriggerCallback` fallback locally. On ELF/ARM,
  `trigger_board_hooks.cpp` supplies it separately so LTO can resolve a
  strong board implementation. Keep the public declaration strong and
  validate both default and override targets with
  `python3 simulator/tests/test_board_hook_linkage.py`; linking alone is
  insufficient evidence for the Windows fallback path.
- Application boards register trigger, storage, low-power and starter
  callbacks in `setup_custom_board_overrides()` before HAL initialization.
  The OpenBLT USB callback belongs to the separate bootloader image. Its
  board can register it from `OpenBLT__early_init()` with
  `OPENBLT_BOARD_EARLY_INIT` enabled.
- Retired weak hooks have temporary strong stubs in their original source
  files. A linked strong board definition with the same signature produces a
  duplicate-symbol error.
