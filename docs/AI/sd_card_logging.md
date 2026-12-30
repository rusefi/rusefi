# SD Card Logging

How rusEFI writes engine logs to the SD card: the SD thread and its mode state
machine, the log formats (.mlg, .teeth and .teethbin), the write/buffering path, and the
f_expand pre-allocation strategy that protects the filesystem from power loss.

Everything below is gated by `EFI_FILE_LOGGING`.

## Key files

| File | Role |
|------|------|
| `firmware/hw_layer/mmc_card.cpp` | SD thread: card init, mount, mode state machine, log file lifecycle |
| `firmware/hw_layer/mmc_card_util.cpp` | Persistent log file index (`rusefi.ind`), `incLogFileName()` |
| `firmware/hw_layer/past_codes_storage.cpp` | Load and persist the eight-entry diagnostic history (`past-codes.csv`) |
| `firmware/console/binary_mlg_log/binary_mlg_logging.cpp` | MLG binary format writer (header + data records) |
| `firmware/console/binary/tooth_logger.cpp` | Trigger tooth ("composite") logger: RAM buffers + .teeth (CSV) / .teethbin (binary) file output |
| `firmware/controllers/system/file_writer.h` | `FileBufferedWriter`: 512-byte buffered writer on top of FatFS `f_write` |
| `firmware/controllers/modules/sd_log_trigger/` | Conditional logging: start/stop based on RPM/TPS/MAP/VSS or a button |
| `firmware/ext/FatFS/` | FatFS library, project config in `ffconf.h` (`FF_USE_EXPAND 1`) |

## Hardware paths

Two mutually exclusive block-device backends, selected at build time per board:

- **SPI** (`HAL_USE_MMC_SPI`): MMC-over-SPI via ChibiOS `MMCD1`. CS pin and SPI
  device come from `engineConfiguration->sdCardCsPin` / `sdCardSpiDevice`.
  On successful `blkConnect()` the SPI bus is locked *permanently* - the SD card
  takes exclusive ownership of that SPI device.
- **SDIO/SDMMC** (`EFI_SDC_DEVICE`): 4-bit native interface, faster.

## The SD thread and mode state machine

A single thread (`MMCmonThread`, "SD Card Logger") owns the card, the FatFS mount
and the shared `resources` union (one `FIL` descriptor / format buffer / MSD block
buffer - the modes are exclusive so the memory is unioned). Other threads must not
touch these; `sdTestWrite1Mb()` shows how to do independent file I/O with its own
static `FIL`.

Boot sequence: wait for `boardSdCardEnable()`, check backup RAM state from the
previous boot (counts "unsafe unmount" power-offs while mounted), init the card
(give up until next reboot on failure), then briefly mount once to drop/scan crash
report files (`errorHandlerWriteReportFile`). After that it loops forever:

1. `sdModeSelector()` picks the desired mode: a user request (`sdmode` console
   command or TS) always wins and sticks until power-off; otherwise USB connected
   -> `PC` (mass storage), no USB and no ignition voltage -> `UNMOUNT` (power-off
   imminent), else -> `ECU` (logging). `alwaysWriteSdCard` forces ECU mode even
   with USB present.
2. `sdModeSwitcher()` transitions: every switch first passes through `IDLE`
   (`sdModeSwitchToIdle()` stops the logger + unmounts, or detaches MSD), then
   enters the target mode (mount + start logger, attach MSD, or format).
3. `sdModeExecuter()` does one iteration of the current mode's work; only ECU
   mode has real work - everything else sleeps 100ms.

Modes: `IDLE`, `ECU` (logging), `PC` (card exposed to host as USB mass storage),
`UNMOUNT`, `FORMAT`. Current mode/status are persisted to battery-backed RAM
(`SdBackupState`) on every change so the next boot can detect unclean shutdown.

Note the CDC console + MSD composite-USB caveat in CLAUDE.md: switching PC -> ECU
yanks the medium from the host and usually drops the USB console connection.

## ECU (logging) mode

### Persistent diagnostic history

`past-codes.csv` holds up to eight unique numeric `ObdCode` values, oldest
first. Each headerless line is `code,unix_timestamp`; the timestamp field is
empty when the RTC is unavailable or fails the SD filename date-validity policy.
Order follows first occurrence, including when timestamps are unavailable or
the RTC changes. Repeated retained codes keep their original timestamp and
position. A ninth distinct code evicts the oldest; an evicted code can be
recorded again if it recurs.

`WarningCodeState::pastCodes` captures codes independently of active warning
capacity, expiry and clearing. During the initial SD mount, disk entries are
merged ahead of warnings already raised this boot, preserving disk timestamps
for duplicates. Missing files are treated as empty history. Malformed or
unreadable files are left untouched and retried during automatic loading.
An explicit `clear_dtc` replaces the retained history with an empty snapshot
and supersedes any SD load still pending. An earlier in-flight write can only
acknowledge its own snapshot, so the clear remains pending until saved.

`sdServicePastCodes()` in `past_codes_storage.cpp` runs at the initial mount and in ECU mode before logging
suppression/trigger checks, under the board SD lease. It uses its own static
`NO_CACHE` FatFS descriptor and buffer. Clean histories cause no writes; adding
or replacing an entry makes a snapshot dirty. A complete write and successful
close acknowledge only that snapshot, so codes arriving during I/O remain
pending. Failed writes retain dirty state and retry at most once per second;
failed closes return their FatFS error to `mmc_card.cpp`, which stops SD work
to avoid reusing/unmounting a live descriptor.
PC/MSD mode defers persistence until the ECU owns the card again. As with other
SD files, power loss during a rewrite can leave incomplete contents.

OBD-II service `03` reads representable P-codes from the same retained history
as MCP `read_dtc`, in the same order. On builds with SD logging, service `04`
clears that retained history when the engine is stopped and queues the same
SD update as MCP `clear_dtc`. Service `07` continues to report active warnings,
and previously saved freeze-frame log files remain available. An active warning
can enter history again after it expires and recurs. Internal rusEFI codes and
first-seen timestamps are available through `read_dtc` and the sandbox's
`history` mode. For a segmented response to a functional request on `0x7DF`,
send flow control to `0x7E0` on the request bus. The ECU responds on `0x7E8`.

### Log iteration

Each executer iteration first checks the `SdLogTrigger` module (`shouldLog()`):
conditional logging closes the current file when trigger conditions stop being met,
so each logging session lands in its own file. When logging is allowed, one of two
loggers runs, chosen by `engineConfiguration->sdTriggerLog`:

### Regular .mlg log (`sdLoggerMlg` -> `MLG::writeSdLogLine`)

- File format: MegaLogViewer binary MLG version 2
  (https://www.efianalytics.com/TunerStudio/docs/MLG_Binary_LogFormat_2.0.pdf).
  First call writes the file header (`MLVLG`, format 02) plus one descriptor per
  field; every later call appends one fixed-size data record: 4-byte prefix
  (block type, rolling counter, 16-bit timestamp at 10us) + all field values +
  1-byte additive checksum.
- The available fields come from `log_fields_generated.h`. The applied profile
  determines which fields appear in each file (see below).
- Enum fields in mapped live-data fragments are logged as numeric values using
  their underlying integer width and signedness. The MLG file does not include
  enum value names.
- `[tag:live_data_sd_mapping]` `LiveData.yaml` uses `engineModule` to expose a
  module's generated state to SD and Lua. SD descriptors remain constant:
  firmware stores direct addresses, while simulator/tests resolve the current
  engine and active mock on each read. Bit offsets are relative to the generated
  state subobject. Explicit `constexpr` expressions cover other sources and are
  also evaluated lazily on hosts. Feature guards still control field availability;
  a mock interface must expose the state to support logging its replacement.
- `[tag:live_data_output_scale]` Every exported numeric field automatically
  uses its constant INI scale/offset in the descriptor: `(raw + offset) * scale`.
  STFT bank 1/2 and dwell deviation therefore display `0.95`, `1.00`, `1.05`
  as approximately `-5`, `0`, `5` percent. Payloads retain raw storage values,
  and packed channels keep their existing packing scale. This does not add
  missing fields or change the metadata stored in older log files.
- Write rate: `sdCardLogFrequency` Hz, clamped to 1..250, paced with
  `chThdSleepUntilWindowed()` in `mlgLogger()`.
- `f_sync` runs only every `F_SYNC_FREQUENCY` (10) lines, not per line.
- Rollover: when the buffered size would cross `LOGGER_MAX_FILE_SIZE` (32MB) the
  file is closed and a new one started.
- `MLG::resetFileLogging()` must be called per new file so the header is written
  again and the rolling counter restarts.

### Tuner logging profiles and SD fields

[tag:sd_logging_profile] In Tuner's logging profile editor, highlight a profile,
choose **Apply to SD logging**, then **Burn** in Tuning. Select **Full** and
**Restore full SD logging** to clear the selection. Each action edits the working
tune through `UIContext.applyTuneEdit`, including offline editing, undo and MSQ
save. The laptop recording profile is independent. The tune stores a snapshot,
so later edits to a local profile require another apply and Burn.

- `SdLoggingProfile` resolves `LoggingProfile.channels(ini)` using the current
  firmware definition. It matches INI keys case-insensitively (`RPMValue` has
  MLG label `RPM`). The preview reports missing keys and estimates record size
  from the INI widths plus four bytes of Time and five bytes of framing.
  Compile-time guards can remove fields on the ECU. The actual byte count is
  the MLG header's `recordLength + 5` per sample.
- `SdCardFieldsContent` assigns IDs in traversal order before grouping fields
  by C++ feature guard. It emits the INI lists `sdLogChannels0`,
  `sdLogChannels32`, etc. and C++ `sdLoggingRanges[]` in descriptor order.
  Each range stores a first ID and count. Split ranges at ID gaps and guard
  boundaries even when IDs are consecutive, since either guard can be disabled.
  Disabled fields retain their IDs and count toward mask capacity. Time and RPM
  always log via singleton `UINT16_MAX` ranges. Each custom profile pass starts
  a fresh cursor and consumes one ID per descriptor, including skipped fields.
- `SD_LOGGING_FIELD_MASK_SIZE` in `rusefi_config.txt` sets the mask size in bytes.
  Firmware checks the ID range at compile time. Tuner reads the array size from
  the ECU definition. The outer `persistent_config_s` holds `sdLoggingFieldMask` (ID `i` uses
  bit `i % 8` of byte `i / 8`) and `sdLoggingSchemaId`. The enable flag
  `useCustomSdLoggingProfile` shares an existing bit group in
  `engine_configuration_s`. The schema ID is the low 31 bits of CRC32 over
  the ordered UTF-8 channel names joined by LF without a trailing LF. This
  fits the signed integer range used by tune tools. A disabled profile or a
  mismatched schema selects full logging. `sdinfo` reports the applied field
  count and flags mismatches. Reapply and Burn after a mapping change.
- `rememberCurrentConfiguration()` publishes the profile at startup and on Burn.
  The SD writer copies it under a mutex before writing a new header, including
  rollover. A single selection governs count, offset, record length, descriptors
  and values for that entire file. A Burn during logging affects the next file.
  Direct MLG freeze frames and `forEachField` use the full catalog. The Trigger
  profile selects regular MLG channels. Tooth capture uses its separate writer.

The ECU MCP tools `get_sd_logging_profile` and `set_sd_logging_profile` use
the same schema and mask as Tuner. `sdLoggerMode` selects the writer separately.
When migrating from an INI with `sdTriggerLog`, verify that `sdLoggerMode` is
**Full MLG** before testing regular MLG profiles. `sd_logging_internal` can
be set with the writer Off because the trigger gate runs before the writer
switch. Confirm a growing file via `sdinfo`. Its field count describes the
applied selection while the open file can still use its previous header.

For a bench test, use direct self-stimulation with ignition and injection
disabled and verify both RPM plateaus in the resulting file. Stop stimulation
and restore volatile tune settings before burning a new selection. On uaEFI
F4, burns can introduce roughly one-second gaps even with continuous record
counters. To close and reopen logs without exposing the card to the PC, use
`unmount_sd` then `mount_to_ecu`.

### Validating .mlg data

Use the file's descriptors, not fixed field counts, offsets, or TunerStudio channel
names. MLG labels are display names (for example `Time`), and vary with generated
fields and board configuration. `mlg_types.h` and `mlg_field.h` define the 24-byte
header, 89-byte field descriptors, big-endian numeric encoding, and the value
conversion `(raw + transform) * scale`.

Check that field widths sum to `recordLength`, and that each data record has
`recordLength + 5` bytes. Its checksum is the sum modulo 256 of payload bytes only;
the four-byte prefix is excluded. Check the rolling counter separately (modulo
256). A valid checksum alone does not establish a complete, correctly timed log.

The 16-bit prefix timestamp wraps every 655.36 ms. Summing modulo deltas loses
whole wraps when a write stalls longer than that, even with a continuous rolling
counter. This writer also logs `packedTime` as `Time` in seconds with millisecond
units; use that field to assess long gaps. Each new file, including a rotated
file, stores the RTC time at header creation in bytes 8–11 as big-endian Unix
seconds. Zero means unknown (no RTC, invalid calendar or outside the SD
2016–2030 date window). This clock is independent of ECU uptime.

The console synchronizes the RTC in UTC. Reconnect with the updated console or
set the RTC manually in UTC if it previously held local time: the stored date
has no timezone marker. RTC-derived filenames and consumers of the calendar
such as the E90 cluster clock will also reflect UTC after synchronization.

`MslToCsv` in `:mcp_ecu` validates descriptor lengths and
checksums and preserves logged fields; it skips the prefix counter/timestamp and
does not validate their continuity.

### Trigger tooth log (`sdLoggerTooth`)

Used when `sdTriggerLog` is enabled; records every trigger/cam edge, coil,
injector, sync, TDC event as a packed `composite_logger_s`. The tooth logger
double-buffers in the shared BigBuffer region between interrupt-context producers
and the SD thread. `ToothLoggerWriter()` waits up to 3 seconds for a filled
buffer; on timeout it flushes and closes the file, and the next tooth event opens
a fresh file. `sdLoggerMode` selects the format, latched at file creation (no
on-the-fly switch): `Trigger CSV` writes a `.teeth` file, `Trigger bin` writes
raw binary records to a `.teethbin` file for `misc/tooth_log_converter`. The
extensions differ so a file identifies its format (`[tag:tooth_log_extension]`,
`getSdLogFileExtension()` in `firmware/hw_layer/sd_log_file_extension.h`). No
32MB rollover check applies to trigger tooth files.

### File naming

`prepareLogFileName()`: `re_<date-time>` plus the mode's extension when the RTC has a valid
date, otherwise `re_<index>` where the index is persisted in `rusefi.ind` on the
card (`incLogFileName()` in `mmc_card_util.cpp`).

## Write path and the f_expand pre-allocation logic

All log writes go through `FileBufferedWriter` (`file_writer.h`), a 512-byte
`BufferedWriter` over `f_write()`. On any FatFS write error it latches
`failed = true` and the logger closes the file and stops.

The important power-loss defense is in `sdLoggerCreateFile()` /
`sdLoggerCloseFile()` (`mmc_card.cpp`):

- On file create, `f_expand(fd, LOGGER_MAX_FILE_SIZE, 1)` pre-allocates the full
  32MB as a *contiguous* cluster chain (opt=1 = allocate now, not just find;
  requires `FF_USE_EXPAND 1` in `ffconf.h`, plus `FF_FS_READONLY 0` and
  `FF_FS_MINIMIZE 0`).
- All FAT/allocation-table updates therefore happen once, up-front. Subsequent
  `f_write()` calls inside the pre-allocated area only write data sectors and
  never touch FAT structures, so a sudden power cut mid-logging can lose
  buffered/unsynced data but should not corrupt the filesystem itself.
- `f_expand()` failure (e.g. fragmented card with no 32MB contiguous run, or
  card smaller than the request) is deliberately non-fatal: logging proceeds and
  FatFS falls back to normal cluster-at-a-time allocation on write - functional,
  but without the corruption protection.
- On close, `f_truncate()` shrinks the file back to the actually-written size,
  returning the unused tail of the pre-allocation to free space. A file that was
  never closed cleanly can remain 32MB with an unwritten tail. Do not assume a
  reader or checksum detects its boundary: an all-zero record passes the additive
  checksum. Use counter/time continuity and the recorded fields as additional
  evidence; an all-zero payload by itself is not proof of end-of-log.
- Both loggers pre-allocate (they share `sdLoggerCreateFile()`), but only the
  .mlg logger enforces the 32MB size cap/rollover; a trigger tooth file that outgrows
  the pre-allocation silently degrades to normal allocation.

## Status reporting and console commands

Output channels: `sd_present`, `sd_error` (last FRESULT), `sd_formating`,
`sdLoggingState` (SdLogTrigger state), `sd_logging_internal` (logger active),
`sd_active_wr`/`sd_active_rd` (block device busy).

`sdCardMode` is the one-byte `SD_MODE` value: 0 IDLE, 1 ECU, 2 PC,
3 UNMOUNT, 4 FORMAT. It reports ownership independently of logging activity;
ECU mode remains valid while logging is suppressed or waiting for a trigger.
Check `sd_present` too. The ECU MCP tools `mount_to_ecu` and `mount_to_pc`
send the TS SD mount command and wait for a fresh mode/presence report;
see `java_console/mcp_ecu/README.md` for timeout and USB-disconnect behavior.

MCP `sd_status` and `wait_for_sd_status` read the nine SD channels from one
fresh poll, including `sd_msd` (USB mass-storage attachment). `data_logging_status`
describes the host recorder. `sd_auto` checks the override via `sdinfo` because
automatic selection can leave the current mode unchanged.

`unmount_sd` checks mode 3 and `sd_error` since `unmountMmc()` reports a
FatFS failure without blocking the mode change. Presence can stay set.
`format_sd` rejects an existing mode 4 because repeated requests in that mode
are ignored. `sdModeSwitcher()` returns FORMAT even on failure, so check
`sd_formating` for activity and `sd_error` for the result.

Console: `sdinfo` (status, pinout, SPI clocks, current file), `sdmode
<pc|ecu|off|unmount|auto|format>`, `sdsuppresslogging`, `sd_test_write1mb`
(throughput test), `del <file>`, `delreports`.

## Simulator

The simulator variant of `FileBufferedWriter` writes `rusefi_simulator_log.mlg`
in the working directory; `initMmc()`/`mountMmc()` are stubbed to succeed.
