# rusEFI ECU MCP server

An [MCP (Model Context Protocol)](https://modelcontextprotocol.io/) server that lets an
LLM client (Claude Desktop, JetBrains AI, Cursor, etc.) iterate on rusEFI Lua scripts:
write a candidate script, upload it to the ECU, reset Lua, and observe the resulting
`print(...)` / `efiPrintf` output. It also reads live ECU values and records operating
data to host-side `.mlg` files using the Java frontend's binary log format. It captures
Console Digital Sniffer charts as structured crank/cam and output events. It can
also read and write complete TunerStudio-compatible tunes, and convert existing
binary MLG and text TunerStudio MSL logs to CSV offline. The `update_firmware` tool
updates firmware via OpenBLT while backing up and migrating the ECU configuration.
`download_bundle` fetches fresh board or universal autoupdate bundles and returns
the extracted firmware paths.

## Embedded Console use

The Console's **Troubleshooting** tab uses `ConsoleEcuSession` in process. This
adapter exposes only `ecu_info`, `list_output_channels`, `read_output_channel`,
`read_live_values`, `diagnostic_snapshot`, `read_tune_fields`, `get_lua`,
`capture_live_log`, `capture_engine_sniffer` and `read_messages` through the
Console-owned connection. It validates arguments
and rejects changed connections; closing it releases its subscriptions without
closing the port. There is no second stdio process or port discovery. See
[Console troubleshooting assistant](../../docs/llm-troubleshooting.md).

The embedded adapters bound results more tightly than the standalone catalog:
`get_lua` returns paged fresh RAM source with line citations and a hash;
`capture_live_log` returns an in-memory trend (up to 16 channels, 20 samples,
10 seconds); and `capture_engine_sniffer` returns up to 128 events and 32 channel
summaries from the next chart, without raw chart text. It uses an EngineState
observer alongside existing UI actions. Cancellation and connection changes
stop these operations without closing the borrowed port or replacing UI listeners.
The assistant does not write/reset Lua, configure acquisition, record arbitrary
paths, or enable the standalone server's write tools.

`list_output_channels` includes INI gauge-title/datalog descriptions and units,
with source and availability metadata. Output-channel units take precedence
over gauge units. Missing, dynamic or conflicting units are explicit; discovery
does not evaluate expressions or read the tune. Its filter also matches returned
descriptions and known units, and results remain bounded to at most 100 entries.

The Console-only batch tools read at most 32 requested channel names from one
recent completed full poll. `diagnostic_snapshot` adds raw warning/error channels
from that same poll. They return a shared sample ID, timestamp and age; missing
channels are explicit. Last/recent codes and counters can be historical, and a
host poll is not an atomic ECU measurement. These tools do not send commands,
clear faults, or alter the standalone stdio tool catalog below.

The Console-only `read_tune_fields` reads fresh selected calibration ranges on
the existing communication thread. Supply 1-32 INI calibration names; scalars,
enums/bitfields and arrays of up to 64 elements are supported, with at most 512
values per request. String/Lua fields and larger arrays are excluded. Results
identify pages, offsets, per-field failures and read timestamps. Reads are
sequential ECU RAM observations, not an atomic snapshot or a flash-persistence
check. Cancellation prevents remaining chunks and queued work without
interrupting an in-flight wire transaction. It does not use the editable tune
cache or download the entire tune.

## Architecture

```
LLM client  <-- stdio JSON-RPC (MCP) -->  EcuMcpServer
                                              |
                                              +-- LuaService (in :ecu_io)
                                              |       |
                                              |       +-- LinkManager / BinaryProtocol
                                              |       +-- BurnCommand
                                              |       +-- StringIniField (LUASCRIPT)
                                              |
                                              +-- CalibrationsHelper / CalibrationsUpdater
                                              |       +-- MSQ compatibility migration
                                              |       +-- page-aware write, burn, readback
                                              |
                                              +-- MessagesCentral listener
                                                      (same hook as Swing MessagesView,
                                                       captures Lua print() + efiPrintf)
```

`LuaService` (in `:ecu_io`) is the headless reusable core that `SetLuaTool` and
`EcuMcpServer` both depend on. It owns connecting to the ECU, locating the `LUASCRIPT`
ini field, writing/burning, and `luareset`.

`:mcp_ecu` and `:ui` both depend on `:ecu_shared` for calibration backup/migration,
firmware operations, hardware probes, binary logging, and Lua include expansion.
MCP no longer depends on `:ui`, and UI does not yet depend on MCP. The shared
module retains the existing `:autoupdate`/`:core_ui` helpers and optional maintenance
dialogs; it does not include the console widgets, editors, or visualization modules.

## Prerequisite: a matching .ini file

Connecting requires a TunerStudio `.ini` file matching the ECU's signature hash. For
released firmware it is downloaded automatically from rusefi.com and cached under
`~/.rusEFI/ini_database/`. For custom/dev boards you must supply it yourself — see
[README-mcp.md](../../README-mcp.md) at the repo root for the full resolution chain and
troubleshooting of `Connection failed: Failed to located .ini`.

## Board-provided tools

The standalone server discovers `com.rusefi.mcp.McpToolProvider` implementations
using Java `ServiceLoader`. A board can add tools without editing the shared
catalog or dispatch switch. Providers have a public no-argument constructor and
return a fixed collection of `McpTool` definitions and handlers. Discovery happens
once per server, without connecting to an ECU; the catalog remains stable across
connections. Tool names must be unique across providers and built-in tools.
Duplicate names or invalid providers stop server construction.

For example, a board module depending on `project(':mcp_ecu')` can define:

```java
package example;

import com.rusefi.mcp.*;
import org.json.simple.JSONObject;
import java.util.Collection;
import java.util.Collections;

public final class BoardTools implements McpToolProvider {
    @Override
    public Collection<McpTool> getTools() {
        JSONObject schema = new JSONObject();
        schema.put("type", "object");
        schema.put("properties", new JSONObject());
        schema.put("additionalProperties", false);
        JSONObject definition = new JSONObject();
        definition.put("name", "example_identity");
        definition.put("description", "Read the connected ECU identity.");
        definition.put("inputSchema", schema);
        return Collections.singletonList(new McpTool(definition, (context, args) -> {
            if (!args.isEmpty()) {
                throw new IllegalArgumentException("No arguments expected");
            }
            McpEcuConnection ecu = context.connect();
            JSONObject result = new JSONObject();
            result.put("signature", ecu.getSignature());
            return result;
        }));
    }
}
```

Register its fully qualified class name in
`src/main/resources/META-INF/services/com.rusefi.mcp.McpToolProvider`:

```text
example.BoardTools
```

The provider classes, dependencies and service descriptor must be on the server
classpath. A board's existing `:custom-java-ui` output is included in the Console
bundle; it can contain this provider as well as its Console tab providers. For a
separate provider JAR, launch with
`java -cp 'mcp_ecu-all.jar:board-tools.jar' com.rusefi.mcp.EcuMcpServer --port SocketCAN:can0`
(use `;` as the classpath separator on Windows). The standalone `:mcp_ecu:fatJar`
does not automatically include `:custom-java-ui`. When combining multiple provider
JARs into one archive, merge their service descriptors instead of discarding duplicate
resource paths. A separate JAR on the classpath needs no resource merging.

Handlers execute on the MCP request thread. They validate their own arguments;
the declared JSON Schema describes the tool but is not automatically enforced.
Return a JSON result body; the server adds `content`, `structuredContent` and
`isError` as for built-in tools. Exceptions become tool error results. Optional
definition fields such as MCP `annotations` are preserved. Log through the normal
logging API or stderr, never stdout, which carries JSON-RPC.

For board protocol operations, call `context.connect()` once and retain the
returned `McpEcuConnection` throughout the operation. Verify `getSignature()`
matches the intended board before sending board commands. Use
`exchange(request, timeoutMs)` for a TS command byte followed by its payload; the
returned CRC-checked bytes include the response code, which the handler checks.
Each request runs through the server's communication queue, yielding to telemetry
between chunks. Do not call `exchange` from that communication thread. The handle
rejects disconnects, replacement connections and closed servers before dispatch
and after the reply. It never silently switches a multi-chunk operation to another
ECU. Queue wait is bounded to the wire timeout plus five seconds; cancellation
does not interrupt an in-flight transaction, retry a command or prove a write
did not happen. Keep handlers synchronous and do not retain connections or start
background workers after a call returns.

Board tools are available in standalone MCP mode, including a Console bundle
launched in MCP mode. The in-process `ConsoleEcuSession` troubleshooting assistant
keeps its explicit read-only catalog and does not discover board providers.

## Tools exposed over MCP

Behavior common to all tools:

- Every result is returned twice: as a JSON string in the text content part, and as
  `structuredContent` for clients that prefer it.
- Failures carry `success: false` plus an `error` string.
- Any tool that touches the ECU connects implicitly first (autodetect, 60 s connect
  timeout) — calling `connect` explicitly is optional.
- Integer arguments also accept numeric strings (`"5000"`); a non-numeric value silently
  falls back to the default.

| Tool | Purpose |
|---|---|
| `connect` | Connect to the ECU (autodetect or explicit port). |
| `ecu_info` | Signature + `LUASCRIPT` offset / size budget. |
| `set_lua` | Upload Lua: write `LUASCRIPT` + burn + `luareset`. |
| `get_lua` | Read currently-flashed Lua. |
| `lua_reset` | Restart the Lua VM. |
| `send_command`, `command` | Queue any text command. |
| `read_output_channel` | Latest gauge value by name. |
| `capture_engine_sniffer` | Next Digital Sniffer chart as parsed events, channel summaries, and raw text. |
| `mount_to_ecu`, `mount_to_pc` | Switch SD-card ownership and confirm the reported mount mode. |
| `get_sd_logging_profile`, `set_sd_logging_profile` | Read, preview or burn the ECU's SD logging field selection and writer mode. |
| `sd_status`, `wait_for_sd_status` | Read one fresh SD snapshot or wait for matching channel values. |
| `unmount_sd`, `sd_auto` | Release the card or restore automatic ownership selection. |
| `format_sd` | Erase the card with explicit confirmation and check the filesystem result. |
| `start_data_logging` | Record ECU operating data to a new `.mlg` file. |
| `stop_data_logging` | Stop recording and close the file. |
| `data_logging_status` | Recording state, file path, sample count, and errors. |
| `convert_log_to_csv` | Convert a host-side MLG/MSL log to CSV without connecting to an ECU. |
| `extract_tune_from_log` | Extract the starting MSQ tune embedded in a host-side MLG log without connecting to an ECU. |
| `import_ini_to_cache` | Import a host-side `.ini` into the console's local `.ini` cache keyed by the firmware signature hash. |
| `read_messages` | Pull recent ECU messages (Lua `print` included). |
| `wait_for_message` | Block until a message matches a regex. |
| `read_dtc` | Read the ECU's retained diagnostic history and SD persistence status. |
| `clear_dtc` | Clear the retained diagnostic history. |
| `raise_dtc` | Record a selected test code while the engine is stopped. |
| `read_tune` | Save the complete ECU tune as a `.msq` file. |
| `write_tune` | Merge, burn, and verify a host-side `.msq` tune on the ECU. |
| `download_bundle` | Download a fresh board or universal autoupdate bundle, optionally combining the universal console with board firmware. |
| `update_firmware` | Update via OpenBLT, back up and migrate the configuration, then reconnect. |
| `reboot` | Reboot the ECU. |
| `reboot_to_blt` | Reboot the ECU into the OpenBLT bootloader. |

### Diagnostic code history

`read_dtc` returns up to eight unique codes from the history backed by
`past-codes.csv`, oldest first. Each entry contains a numeric `code` and
`firstSeenUnixSeconds`, which is null when the ECU has no valid RTC time.
`historyReady` indicates that the ECU has loaded the history or explicitly
cleared it. `persistencePending` indicates that the current history still needs
to be written to the card.

`clear_dtc` takes no arguments and clears the retained history in RAM. Use
`read_dtc` to check that the SD write completed. Active warnings can recur,
and the write waits until the ECU owns the SD card.

`raise_dtc` takes an integer `code` from 1 to 65535. The developer console
equivalent is `dtc_raise 6707 0`, where `6707` is the test code and `0` is the
response tag. Firmware accepts test codes only with the engine stopped.

### `extract_tune_from_log`

| Argument | Type | Required | Description |
|---|---|---|---|
| `inputPath` | string | yes | Existing TunerStudio or rusEFI MLVLG v2 `.mlg` file on the MCP server host. |
| `outputPath` | string | no | New MSQ file; defaults to the input path with its extension replaced by `.msq`. Parent directory must exist. |

Extracts `LogStart_MAIN_TUNE` from the log's information section, preserving the
original XML bytes, encoding, comments and all tune pages. No ECU connection or
INI file is needed. Relative paths resolve against the server's working directory.
Returns `success`, absolute `path` and `byteCount`.

```json
{"name":"extract_tune_from_log","arguments":{"inputPath":"/tmp/engine-run.mlg"}}
```

Existing output files are never overwritten. Missing tunes, unsupported formats,
invalid offsets/provider lengths and malformed MSQ XML return errors without
publishing a partial file. Information sections are limited to 32 MiB; XML DTDs
and external entities are not supported. This extracts the tune at logging start,
not subsequent tune edits. Text MSL logs and logs without embedded tunes are not
supported by this tool.

### `convert_log_to_csv`

| Argument | Type | Required | Description |
|---|---|---|---|
| `inputPath` | string | yes | Existing binary MLVLG v2 or text TunerStudio MSL file on the MCP server host. |
| `outputPath` | string | no | New CSV file; defaults to the input path with its extension replaced by `.csv`. Parent directory must exist. |

Relative paths resolve against the server's working directory. No ECU connection
or INI file is needed. Stop recording before converting the log. Existing output
files are never overwritten. Conversion errors do not publish a partial CSV.

Returns `success`, absolute `path`, `inputFormat` (`mlg` or `msl`), `recordCount`,
and `fieldCount`. Example tool call:

```json
{"name":"convert_log_to_csv","arguments":{"inputPath":"/tmp/engine-run.mlg"}}
```

CSV columns follow the C++ `msl2csv` helper: one column per logged field, with
units appended to the column name. Binary values use `(raw + transform) * scale`
and the field's declared decimal precision (clamped to 0..12); NaN becomes an
empty cell. No timestamp column is synthesized from the wrapping record header;
a logged `Time` field is exported like any other field. Text MSL input must have
a tab-separated field-name row, units row, and data rows with matching widths.
Binary checksum mismatches, truncated records, unsupported scalar/block types,
and inconsistent headers fail conversion. Marker blocks are not supported.

The converter lives in `:mcp_ecu` as `com.rusefi.mcp.MslToCsv`, adapted from
`misc/mlg2csv/MlgToCsv.java` on `at32-vovansss`. It streams records and can also run
as a CLI after building `./gradlew :mcp_ecu:fatJar` (substitute the built jar path):

```bash
java -cp /path/to/mcp_ecu-all.jar com.rusefi.mcp.MslToCsv input.mlg output.csv
```

The output argument is optional. The existing C++ converter remains available
for unit-test tooling.

### `import_ini_to_cache`

| Argument | Type | Required | Default | Description |
|---|---|---|---|---|
| `path` | string | yes | — | Existing `.ini` file on the MCP server host (not the client). |
| `signature` | string | no | read from file | Firmware signature override (e.g. `rusEFI master.2026.07.02.uaefi.2367417284`). By default the server extracts the signature from the file's `signature=` line. |

Copies the file into the console's local `.ini` cache at
`~/.rusEFI/ini_database/<hash>.ini`, where `<hash>` is the last token of the
firmware signature. Subsequent connects for that signature resolve the `.ini`
locally without any network download or user prompt — the same path the Swing
manual-picker uses for custom boards or offline installs
(`SignatureHelper.importIntoCache`). An existing cached entry for the same hash
is overwritten. No ECU connection or network access is required.

Returns `success`, absolute `path` (the cached file) and `signature`. Errors
when the input is missing, unreadable, lacks a `signature=` line (and no
override is supplied), or has an unparseable signature.

```json
{"name":"import_ini_to_cache","arguments":{"path":"/tmp/rusefi_my_board.ini"}}
```

### `connect`

| Argument | Type | Required | Default | Description |
|---|---|---|---|---|
| `port` | string | no | autodetect | Serial port name (e.g. `/dev/ttyACM0`, `COM5`). Overrides startup `--port`. Ignored if a connection is already active. |

Returns `connected` (boolean) and, once the binary protocol is up, `signature`.

### `ecu_info`

No arguments. Returns `ready` (false if the binary protocol is not established yet —
other fields are then absent), `signature`, and `luascript` with `offset` and `maxSize`.
`maxSize` is the script size budget in bytes; `set_lua` fails beyond it. The `luascript`
object is absent if the connected `.ini` has no `LUASCRIPT` field (Lua-less firmware).

### `set_lua`

| Argument | Type | Required | Default | Description |
|---|---|---|---|---|
| `script` | string | one of `script`/`path` | — | Inline Lua source. ASCII only. Takes precedence if `path` is also given. |
| `path` | string | one of `script`/`path` | — | Path to a `.lua` file **on the MCP-server host** (not the client). `--include <file>` directives are expanded relative to the file's directory; a missing include fails the call. |
| `timeoutMs` | integer | no | 120000 | Write, burn and reset timeout in milliseconds. |

Returns `success`, `bytesWritten`, `fieldSize` (same as `ecu_info`'s `maxSize`),
`burnSucceeded`, `resetConfirmed`, and `error` on failure. Success requires both
burn and binary acknowledgement of `luareset`. A failed reset retains the
completed write and burn details, so do not assume that failure left the ECU
unchanged. A missing reset reply is not automatically replayed. Verify a script
execution marker separately: the acknowledgement confirms dispatch, not that
the new Lua program loaded or ran successfully.

### `get_lua`

No arguments. Returns `script` and `length`. Old firmware (script on the main config
page): reads the cached controller image — what was last written/fetched over this
connection. New firmware (script on the dedicated Lua page): fetched live from the ECU
on every call.

### `lua_reset`

No arguments. Returns `queued: true` — the `luareset` command was accepted into the
queue, not proof the ECU executed it.

### `send_command` (alias: `command`)

| Argument | Type | Required | Default | Description |
|---|---|---|---|---|
| `command` | string | yes | — | Command text, e.g. `lua 1+2`, `rpm`, `help`. |

Returns `queued: true` and echoes `command`. Fire-and-forget: any output arrives as ECU
messages — read it back with `read_messages` / `wait_for_message`.

### `read_output_channel`

| Argument | Type | Required | Default | Description |
|---|---|---|---|---|
| `name` | string | yes | — | Output-channel (gauge) name, case-insensitive, e.g. `RPMValue`. |

Returns `found` plus `value` when found; `found: false` means the channel does not
exist **or** no data has arrived yet — retry after a moment before concluding the name
is wrong. The console's output-channel polling is subscription based (it fetches only
the byte ranges of channels somebody subscribed to), so the server holds a full-frame
lease for the lifetime of the ECU connection: every channel of the `.ini` is polled,
like before that change.

### `capture_engine_sniffer`

Waits for the next nonempty Console Digital Sniffer (`wave_chart`) packet received
after subscribing. Connects if necessary. Optional `timeoutMs` defaults to 10000
and must be 1..120000; connection has its own timeout.

```json
{"name":"capture_engine_sniffer","arguments":{"timeoutMs":20000}}
```

Returns `success`, firmware `signature`, `source: "wave_chart"`, `receivedAt`
(host Unix milliseconds), `resolutionUs` (10), `eventCount`, `durationUs`
(maximum minus minimum event time), `events`, `channels`, and `raw`.

- Each event has `channel`, original `signal`, and `timeUs` relative to the
  chart's origin. Digital transitions also have `edge` (`rising`/`falling`);
  indexed crank transitions have `triggerIndex`. TDC (`r`) events have `rpm`.
- Channel summaries contain `channel`, `eventCount`, `risingEdges`,
  `fallingEdges`, `firstTimeUs`, and `lastTimeUs`. Names are the firmware's logical
  channel names, not physical pin mappings. Events remain in producer order.
- `raw` preserves the chart triplets for independent analysis. Unknown signal
  tokens are retained. Malformed or oversized charts fail instead of returning
  partial data.

This is one bounded snapshot, not continuous logging or the binary composite
logger. No previous MCP capture is replayed, but a newly received chart can contain
events collected before the call. The tool does not reset the chart, change the
tune, or start/stop firmware acquisition. It uses the current `engineChartSize`,
`engineSnifferRpmThreshold`, input focus, and logic-level settings. Use
`send_command` separately for intentional changes such as `chartsize 180` or
`reset_engine_chart` (the latter skips three revolutions).

Timeout or disconnect returns `success: false` and an explanation. An empty
capture can mean no engine activity, RPM above the sniffer threshold, a chart not
yet ready to publish, or firmware without sniffer/text support. Listener ownership
is released after every call, including failures. Output edges describe firmware
commands and do not measure electrical current or mechanical timing. See
[Engine Sniffer](../../docs/AI/engine_sniffer.md) for capture semantics.

### `mount_to_ecu` and `mount_to_pc`

Switch the SD card to ECU ownership (logging and ECU-side file access) or PC
ownership (USB mass storage). The request uses the same binary command as the
TunerStudio SD Card dialog. The selection lasts until power-off or `sdmode auto`.

Optional `timeoutMs` defaults to 20000 and must be 1..120000. It covers command
acknowledgement and mount confirmation; implicit connection has its separate timeout.
These tools require firmware and a matching `.ini` exposing `sdCardMode` and
`sd_present`. Older firmware returns an error before sending a mount command.

Success requires a fresh output poll after acknowledgement reporting a present card
in the requested mode. Logging may be paused or suppressed in ECU mode; its activity
bit is not used to determine ownership. Results include `success`, `mounted`,
`requestedMode`, and, when a fresh status arrived, `sdCardMode`, `mode`, `sd_present`.
Timeouts and disconnects return an error with completion unconfirmed.

Safely eject the PC drive before calling `mount_to_ecu`. Switching ownership can
drop the shared USB console connection. Reconnect and use `read_output_channel`
with `name: "sdCardMode"` to check the result before retrying. Mode values are
0 idle, 1 ECU, 2 PC, 3 unmounted, 4 formatting. `sd_present` must also be set for
the card to be usable. A PC-mode report confirms firmware ownership, not that
the host OS has mounted a drive letter.

```json
{"name":"mount_to_ecu","arguments":{"timeoutMs":20000}}
{"name":"mount_to_pc","arguments":{}}
```

### `get_sd_logging_profile` and `set_sd_logging_profile`

`get_sd_logging_profile` reads the ECU tune. It reports the writer's INI label
(`loggerMode`), `enabled` for the custom mask, the INI and stored schema IDs,
`schemaMismatch`, `effectiveProfile` and the selected INI channel keys.
Disabled or incompatible masks give `effectiveProfile: "full"` and an empty
selection. The tune stores a mask, so a preset name cannot be recovered.
An open file retains its original descriptors until the next file.

`set_sd_logging_profile` requires `profile` of `full`, `idle`, `trigger` or `custom`.
Idle and Trigger use Tuner's built-in recommendations without local edits.
Trigger selects regular MLG channels. Tooth logging is a separate writer.
Custom requires a nonempty `channels` array of case-insensitive INI keys.
Time and RPM always log. Preview reports unavailable fields and an estimated
size. Compiled board features determine the actual MLG header. An unknown
custom key blocks a write.

Profile operations read only the main tune page and check its CRC. The default
operation burns changed settings and reports `verified: true` after a matching
readback. If the profile already matches RAM, no burn is sent and `verified`
is false. If the connection still has an unconfirmed main-page write, the
apply request returns an error. Review the tune before burning: the ECU
saves the entire page. Set `preview: true` to inspect the result without writing.
The optional `loggerMode` is `mlg` or `off`. Omit it to preserve the writer.
The INI label `Full MLG` selects the MLG writer even with a reduced field mask.
Check this setting after firmware migration, as `Off` produces no MLG files.
These tools leave host logging preferences and card ownership unchanged.

```json
{"name":"get_sd_logging_profile","arguments":{}}
{"name":"set_sd_logging_profile","arguments":{"profile":"custom","channels":["MAPValue","VBatt"],"loggerMode":"mlg","preview":true}}
{"name":"set_sd_logging_profile","arguments":{"profile":"idle","loggerMode":"mlg"}}
{"name":"set_sd_logging_profile","arguments":{"profile":"full"}}
```

### `sd_status` and `wait_for_sd_status`

These tools and the three SD controls below require a matching firmware and
`.ini` with all nine SD channels. Optional `timeoutMs` defaults to 20000
(range 1..120000) for the entire operation after connection.

`sd_status` returns one fresh ECU sample. `wait_for_sd_status` requires at least
one filter and waits for all supplied values to match in the same sample.
Use any raw channel below as an integer filter, or substitute `mode` for
`sdCardMode`. A timeout returns `success: false` and the last complete sample
if one arrived. A successful read can still report a card error.

| Raw channel | Meaning |
|---|---|
| `sdCardMode` | `mode` is 0 `idle`, 1 `ecu`, 2 `pc`, 3 `unmounted`, or 4 `formatting` |
| `sd_present` | Firmware has an initialized card (0/1) |
| `sd_msd` | Attached to USB mass storage (0/1) |
| `sd_error` | Last FatFS result, decoded as `errorName` (0 is `FR_OK`) |
| `sd_formating` | Format currently running (0/1, firmware spelling) |
| `sdLoggingState` | Logger state code, decoded as `loggingState` |
| `sd_logging_internal` | ECU logger active (0/1) |
| `sd_active_wr`, `sd_active_rd` | Writing or reading at sample time (0/1) |

```json
{"name":"sd_status","arguments":{}}
{"name":"wait_for_sd_status","arguments":{"mode":"ecu","sd_logging_internal":1,"timeoutMs":10000}}
```

### `unmount_sd`, `sd_auto` and `format_sd`

Safely eject the host drive before switching away from PC ownership. After
a timeout or USB disconnect, reconnect and check `sd_status` before taking
further action. A command may have completed even if confirmation was lost.

- `unmount_sd` waits for mode 3 with the card present and checks `sd_error`.
  A previous filesystem error can persist when detaching from USB.
- `sd_auto` clears the manual override, checks for a fresh `sdinfo` message
  reporting automatic selection and returns `automatic: true` with a fresh
  snapshot. Ownership can stay the same or change later.
- **`format_sd` erases all card data.** It requires boolean `confirm: true`.
  It refuses an absent card, active format or existing mode 4. It waits for
  mode 4, inactive `sd_formating` and a zero filesystem result. Mode 4
  persists after completion. Select a mount mode or `sd_auto` to resume use.
  Never automatically retry a format.

### `start_data_logging`

| Argument | Type | Required | Default | Description |
|---|---|---|---|---|
| `path` | string | no | Temporary `rusefi_data_*.mlg` file | New file on the MCP server host; parent directory must exist. Relative paths resolve against the server's working directory. |
| `saveTune` | boolean | no | `true` | Embed the starting tune in the log and save an MSQ snapshot in the same folder. |

Connects if necessary, creates the file and writes its header before returning.
Existing files are never overwritten. Starting while already recording fails and
leaves the active recording intact. Records all supported numeric and enum output
channels from the connected ECU's `.ini`, using the same field selection and binary
MLG format as the frontend. Computed expression channels are not included.
Fields use the INI's `[Datalog]` display labels and declaration order, matching
TunerStudio names such as `RPM`, `CLT`, and `Ign: Timing Cyl 1`. Recordable channels
without a datalog entry are appended using their original INI identifiers.

By default, start reads the ECU's configuration pages afresh on the communication
thread and saves a TunerStudio `.msq` tune beside the data log before recording
begins. The filename uses the server's local date: `YYYY-MM-DD.msq`. An identical
existing tune is reused; a changed tune uses `YYYY-MM-DD_1.msq`, then `_2`, etc.
Existing files are preserved, including invalid MSQ files. Comparison includes
firmware signature and calibration constants on each page, ignoring comments and
writer metadata. Unchanged numbered snapshots are reused too.

The saved MSQ is also embedded in the MLG information section using TunerStudio's
`NEW_INFO_PROVIDER,LogStart_MAIN_TUNE,Type:msqVisible:falseLength:...` format.
Sharing the log alone therefore includes its starting tune. Use
`extract_tune_from_log` to recover it; `convert_log_to_csv` skips this metadata
and continues to export the recorded samples.

Set `"saveTune": false` to disable both embedded and separate tune snapshots and
record only data. If the required tune read/save fails,
start fails without activating recording; any newly created data log is removed.
The snapshot describes the tune at logging start; edits during a recording do not
create further tune snapshots.

Each complete poll supplies one row; the sampling rate is the connection's polling
rate, not a separate high-speed ECU or SD-card logger. Recording continues between
MCP requests. Partial polls and snapshots predating the recording's full-output
subscription are excluded. Zero samples means no qualifying poll has arrived yet.

### `stop_data_logging` and `data_logging_status`

Neither takes arguments or requires an ECU connection. Stop closes the file and
releases recording resources; repeated stops are safe. Both return the same status
fields as start:

| Field | Meaning |
|---|---|
| `success` | False if recording encountered an encoding, write, or close error. |
| `logging` | Whether the recorder is active. |
| `path` | Absolute file path, or null before the first successful start. |
| `format` | `mlg`. |
| `tunePath` | Absolute path of the saved/reused tune, or null when tune saving is disabled or no recording has started. |
| `tuneEmbedded` | Whether the log includes that MSQ in its information section. |
| `sampleCount` | Rows successfully written in this recording. |
| `channelCount` | Fields in the log, including the frontend's MAP compatibility alias. |
| `error` | Failure description, when present. |

After stopping, status retains the last recording's details. A write/encoding error
stops recording and remains visible until another recording starts successfully;
a partially written file may remain. A disconnected ECU supplies no new samples.
Reconnecting through an ECU tool stops the old recording to avoid mixing channel
layouts; start a new recording afterwards. Normal server shutdown or stdin failure
also closes the file. An abrupt process kill may leave an incomplete file.

Example tool calls:

```json
{"name":"start_data_logging","arguments":{"path":"/tmp/engine-run.mlg"}}
{"name":"data_logging_status","arguments":{}}
{"name":"stop_data_logging","arguments":{}}
```

### `read_messages`

| Argument | Type | Required | Default | Description |
|---|---|---|---|---|
| `sinceSeq` | integer | no | -1 (all) | Only return messages with `seq` strictly greater than this. |
| `maxLines` | integer | no | 200 | Maximum number of messages to return. |
| `sourceFilter` | string | no | — | Substring filter on the source class name (e.g. `Lua`). |

Returns `messages` — each with `seq`, `timestamp` (ms epoch), `source`, `message` — and
`latestSeq`, the newest captured sequence number. Messages come **oldest-first** from a
10 000-entry ring buffer, and when more than `maxLines` match, the **newest are cut
off**: page forward by passing the `seq` of the last returned message as `sinceSeq`
(when truncated, `latestSeq` is further ahead than the last message returned).

### `wait_for_message`

| Argument | Type | Required | Default | Description |
|---|---|---|---|---|
| `regex` | string | yes | — | Java regex, matched with `find()` semantics — succeeds if it matches **anywhere inside** the message text. Only the message text is matched, not `source`. |
| `timeoutMs` | integer | no | 10000 | Wait timeout in milliseconds. |
| `sinceSeq` | integer | no | -1 (all) | Only consider messages with `seq` strictly greater than this. |

Returns `success: true` with `match` (same shape as a `read_messages` entry), or
`success: false` with `error: "timeout"` and `latestSeq`. Already-buffered messages are
checked first, so without `sinceSeq` a stale message from minutes ago can satisfy the
wait — pass `sinceSeq` captured before triggering the action you're waiting on.

### `read_tune`

| Argument | Type | Required | Default | Description |
|---|---|---|---|---|
| `path` | string | no | temp file | Output `.msq` file path **on the MCP-server host** (not the client). Default: a temp file named `rusefi_tune_*.msq` in the system temp directory. |

Reads the complete tune (every calibration constant defined by the matching `.ini`) and
writes it as a TunerStudio-compatible `.msq` XML file — the same format the rusEFI
console and TunerStudio use for tune save/load. Every page declared by the matching
`.ini` is freshly read from the ECU when the tool is called, including secondary
calibration pages such as the dedicated Lua page on newer firmware.

Returns `path` (absolute), `constantCount`, `fileSize` (bytes) and `signature`. The XML
can easily run to hundreds of kilobytes — read the file with your own file tools
(ideally selectively) instead of trying to pull it through an MCP response.

### `write_tune`

| Argument | Type | Required | Description |
|---|---|---|---|
| `path` | string | yes | Existing input `.msq` path **on the MCP-server host** (not the client). |

Loads the MSQ and resolves the `.ini` named by its firmware signature. It freshly reads
all tune pages from the connected ECU, compatibility-migrates fields from the input tune
onto that current image, writes and burns only changed pages, then freshly reads all
pages again and requires an exact byte-for-byte match with the intended merged result.
The ECU's `vinNumber` is deliberately preserved, matching the console tune-import path.
Fields incompatible with the connected firmware are skipped and reported rather than
causing compatible fields to be discarded.

Returns `success`, absolute `path`, `constantCount`, `fileSize`, `sourceSignature`,
`ecuSignature`, `changed`, `verified`, `failedFields`, and `warnings`. `changed: false`
is a successful no-op when the ECU already contains the requested calibration. A write,
burn, or readback mismatch returns `success: false` and `verified: false`.

```json
{"name":"write_tune","arguments":{"path":"/tmp/edited-tune.msq"}}
```

### `download_bundle`

Downloads a fresh autoupdate ZIP and extracts it into a new directory on the MCP
server host. No ECU connection is required. This downloads files; flashing is a
separate `update_firmware` call.

| Argument | Type | Required | Description |
|---|---|---|---|
| `board` | string | unless `universal` is true | Board target such as `proteus_f7` or `uaefi`. |
| `universal` | boolean | no | Default `false`. Download the universal updater bundle. Also supply `board` to add that board's SREC files to the extracted universal bundle. |
| `branch` | string | no | `development` (default), `master` (alias for development), or an LTS release name such as `lts-26`. |
| `destination` | string | no | New host directory; must not exist and its parent must exist. Defaults to a new temporary directory. |

Board-specific bundle:

```json
{"name":"download_bundle","arguments":{"board":"proteus_f7"}}
```

Universal updater with a board's firmware:

```json
{"name":"download_bundle","arguments":{"universal":true,"board":"uaefi","branch":"lts-26"}}
```

Universal updater alone:

```json
{"name":"download_bundle","arguments":{"universal":true}}
```

The universal archive ships no firmware. When `board` is also supplied, its
S-records are added to the extracted bundle while the universal console and
`release.txt` remain intact. The original ZIP archives are retained separately.
These are autoupdate archives, not the full installer/driver distribution.

The result contains `directory`, `bundleDirectory`, `archives` (target, source URL,
local ZIP path, and size), `srecPaths`, and `firmwareIncluded`. When exactly one SREC
is present, `firmwarePath` is returned for direct use with `update_firmware`.
Universal-only downloads normally return an empty `srecPaths` list. Board downloads
fail if no SREC is present or its contents are invalid.

Each call fetches fresh content using the updater's configured download server
(`RE_UPDATE_URL` override supported), with the public-to-obfuscated archive fallback
when a board's public ZIP is absent. Existing directories are never overwritten;
failed downloads/extractions remove their newly created destination. The current
MCP installation is not replaced or restarted. Allow several minutes for large bundles.

### `update_firmware`

Runs the Console's automatic OpenBLT update with configuration migration. Start with a
live ECU connection over serial, PCAN, or SocketCAN; do not call `reboot_to_blt` first, since
running firmware is needed to back up the tune. SLCAN, TCP, and simulator connections are
unsupported (automatic OpenBLT flashing over SLCAN is not available).

| Argument | Type | Required | Description |
|---|---|---|---|
| `firmwarePath` | string | no | Existing S-record firmware file on the MCP server host. Omit to select the bundle firmware for the connected board (including its normal download behavior). |

For an explicit source build, use the bundle filename
`rusefi_<branch>_<YYYY-MM-DD>_<board>_<signatureHash>_<gitSha>_update.srec`.
The updater reads the board and branch from this name. Import the matching
generated INI with `import_ini_to_cache` before updating.

```json
{"name":"update_firmware","arguments":{"firmwarePath":"/path/to/rusefi_update.srec"}}
```

The call blocks for several minutes while it backs up the current tune and INI,
flashes firmware, reads the new configuration, migrates compatible settings, writes
and burns the migrated tune, and reconnects. Allow a sufficiently long MCP client
request timeout. Data logging stops when the update job takes over the connection.
Explicit firmware files are parsed before connecting; known board mismatches and
firmware eligibility failures are rejected without dialogs.

The result includes `success`, `handoffStarted`, `connected`, `port`, firmware
`previousSignature`/`signature`, `warnings`, and `messages` (including backup paths).
Fields that cannot be migrated remain at firmware defaults and are reported in the
warnings/messages. A backup failure aborts before flashing. A later failure can leave
new firmware installed without the restored tune: inspect `messages` and the saved
backup before retrying. `connected` reports the connection separately from update
success; reconnect manually if the ECU did not reappear.

### `reboot`

No arguments. Queues the `reboot` command. Returns `queued: true`. The serial link
drops while the ECU restarts; the next ECU-touching tool call reconnects implicitly
(give the ECU a few seconds to re-enumerate).

### `reboot_to_blt`

No arguments. Queues the `reboot_openblt` command, rebooting the ECU into the OpenBLT
bootloader for firmware update. Returns `queued: true`. The firmware stops and the
device re-enumerates as an OpenBLT device — normal tools will not work again until the
ECU is power-cycled or new firmware is flashed.

### Reading output incrementally with `sinceSeq`

Every captured message gets a monotonically increasing `seq`. To avoid re-reading (or
matching stale) output, thread `latestSeq` through the loop:

1. `read_messages {}` → note `latestSeq` (call it `N`).
2. `set_lua { script: "..." }` (or `send_command`).
3. `wait_for_message { regex: "MY_MARKER:", sinceSeq: N }` — only matches messages
   produced *after* step 1.
4. `read_messages { sinceSeq: N }` to collect everything new. Iterate.

A typical LLM session:
1. `ecu_info` to confirm signature and script size budget.
2. `set_lua { script: "..." }` to upload.
3. `wait_for_message { regex: "MY_MARKER:" }` or `read_messages` to observe output.
4. Iterate.

## Run

```
./gradlew :mcp_ecu:runMcp          # run on stdio
./gradlew :mcp_ecu:fatJar          # produce build/libs/mcp_ecu-*-all.jar
java -jar build/libs/mcp_ecu-all.jar [--port /dev/ttyACM0]
```

Always target a real ECU over serial; the simulator is not reliable for MCP workflows.
Serial is USB CDC, so baud rate is irrelevant.

### Example client config (Claude Desktop)

```json
{
  "mcpServers": {
    "rusefi-lua": {
      "command": "java",
      "args": ["-jar", "/abs/path/to/mcp_ecu-all.jar"]
    }
  }
}
```

### From a rusEFI bundle

The server is packaged in `console/rusefi_console.jar`. Connect the Console to the ECU and
choose **Tools > Switch to MCP mode**: the Console releases the ECU and shows the client
config for that jar and port, ready to copy. The equivalent command is:

```
java -cp console/rusefi_console.jar com.rusefi.mcp.EcuMcpServer [--port COM7]
```

A Python client (`McpClient` in `java_console/mcp_python/`) is also available for
scripted/CI use — see [README-mcp.md](../../README-mcp.md).

## Gotchas

- **stdio is the transport.** All logging must go to file (`Logging`) or stderr, never
  stdout.
- **One ECU connection at a time.** Don't run this alongside the rusEFI console
  pointed at the same port. All ECU access is serialized via `LinkManager#submit(...)`.
- **ASCII Lua only.** The controller's `LUASCRIPT` field is ASCII; non-ASCII characters
  are not transmitted.
- **`send_command` / `lua_reset` only queue.** A `queued: true` reply means the command
  was accepted into the queue, not that the ECU executed it — confirm effects via
  `read_messages` / `wait_for_message`.
- **`MessagesCentral` runs on the AWT EDT.** A headless JRE is fine, but you can pass
  `-Djava.awt.headless=true` to be explicit.


## Field notes from real usage (2026-07)

### Client-side

- `read_messages` returns the **oldest** `maxLines` entries from the ring buffer,
  not the newest. Page with `sinceSeq` (using the returned `latestSeq`) or request
  a large `maxLines`; otherwise you'll re-read stale history and miss new output.
- `send_command` only queues the command; the result is observable solely through
  the message stream (`read_messages` / `wait_for_message`). The queue echoes
  `confirmation_<cmd>:<n>` when the ECU accepts it.
- A fresh `connect` spends up to ~60 s fetching the controller image, and every
  queued command waits behind that. Send a cheap marker command
  (e.g. `lua print('warm')`) and wait for it before trusting short timeouts.
- MCP servers registered with an LLM client are typically only picked up by
  sessions started afterwards. The server also speaks plain newline-delimited
  JSON-RPC on stdio, so a ~50-line script can drive it directly.

### ECU-side Lua

- The interactive `lua <snippet>` console command runs inside the RUNNING script
  VM but is capped at ~99 chars (`interactiveCmd[100]`), does not tolerate
  spaces reliably, and allows only one pending snippet at a time — expose work
  as no-arg global functions (`myHelper()`) and call those.
- **The VM is heavily trimmed: there is no Lua base library.** `string`, `table`,
  `type`, `tostring` are all nil (`string.format`, `table.concat` included) — an
  error like `attempt to index a nil value (global 'string')` aborts the whole
  calling snippet/function mid-way, leaving globals partially updated. Stick to
  core syntax (`..`, `#`, tables) plus rusEFI builtins: `print`, `math.floor`,
  `toHexString`, `byteToHex`, `arrayToString`, ...
- `print()` requires a string (numbers coerce fine): `print(nil)` and
  `print(true)` fail with "bad argument #1 to 'print' (string expected)" — and
  with no `tostring`, the fix is concatenation onto a literal or `x and'y'or'z'`.
- The ECU Lua number parser rejected `1e9` ("malformed number") — use plain
  integer literals (`1000000000`).
- `LUASCRIPT` is ASCII-only: non-ASCII characters (em-dashes in comments, etc.)
  are silently mangled to `???` on the controller. Sanitize before upload.
- Budget check: the field is 20-50K depending on controller; stripping
  full-line comments/indentation from a commented source tree is often enough
  to fit.

### Paging (new firmware)

- New firmware stores the script as ini field `luaScript` on a dedicated TS page
  (identifier 0x0400) instead of the main config page. `LuaService` therefore
  uses `findIniField` (searches secondary pages), page-aware
  `writeInBlocks`/`readFromPage`, and a page-aware burn — the firmware routes a
  Lua-page burn to `burnExtraFlashPage`, which is what makes scripts survive
  power cycles (`Flash: Writing storage ID 5` in the messages confirms it).
- Any live page read must run on the LinkManager thread
  (`linkManager.submit(...)`), or you get "Communication on wrong thread".
