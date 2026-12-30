# Connectivity Notes

MCP servers, serial, SLCAN, USB MSD/CDC and WeAct adapter behaviour.

## MCP Servers

rusEFI provides two MCP (Model Context Protocol) servers for LLM-driven tooling over stdio JSON-RPC:

- **`:mcp_ecu`** (`java_console/mcp_ecu`) — `EcuMcpServer`: connect to an ECU, upload/download Lua scripts, send commands, and capture ECU messages. Entry point: `com.rusefi.mcp.EcuMcpServer`.
- **`:mcp_can`** (`java_console/mcp_can`) — `CanSnifferMcp`: read-only CAN bus sniffing via PCAN (default) or built-in SLCAN (`--backend slcan`, optional `--port`), with connect, read packets, wait for packet, and status tools. Entry point: `com.rusefi.mcp.CanSnifferMcp`.

`:ui` depends on `:mcp_ecu`, so `rusefi_console.jar` in every bundle contains `EcuMcpServer`; `:mcp_can`
is not packaged. The server is a stdio process started by the MCP client and needs the ECU port for
itself. Tools > Switch to MCP mode (`McpMode`, `[tag:mcp_mode]`, offered for any connected ECU) follows
the CAN proxy mode: `LinkManager.disconnect()`, suspended port scanner, `McpModePanel` through the
full-screen host, and `LinkManager.reconnect(port)` on return. The panel shows the `mcpServers` entry
from `McpClientConfig`: the running JVM's `java`, `-cp <console jar> com.rusefi.mcp.EcuMcpServer --port
<port>`, with `java.library.path` set to the jar's folder for the PCAN libraries. The entry bypasses
`Launcher`, which prints to stdout and would corrupt the JSON-RPC stream.

Standalone board tools use `McpToolProvider` service discovery; see
[the provider API](../../java_console/mcp_ecu/README.md#board-provided-tools).
Capture one `McpEcuConnection` per operation, check its board signature and reuse
it for all chunks. It serializes exchanges on the owner link and rejects stale
connections. Do not expose extension tools through the separate read-only
`ConsoleEcuSession` catalog. Provider constructors and catalog discovery must
remain free of ECU access, since clients list tools before choosing a connection.

## Serial Connectivity

`LinkManager.close()` disconnects but is also used before reconnecting the same
manager; it is not terminal disposal. Discovery creates disposable managers
through `BinaryProtocolExecutor`, so per-manager workers must release idle
threads without shutting down the reusable communication executor. A daemon
thread still consumes native resources and can exhaust macOS's thread limit.
See `LinkManagerThreadLifecycleTest` for repeated-probe and worker-restart coverage.

After a cable unplug, the console reconnects only through `ConnectionWatchdog`,
which restarts the link after `CONNECTION_RESTART_DELAY` (10 s) without a
`HeartBeatListeners` beat. `HeartBeatListeners` is global, and
`SerialPortScanner` caches a detected ECU for only 3 s, so while the console is
disconnected it re-probes the ECU every few seconds through its own
`LinkManager`. Probe links (`setNotifyGlobalStatusOnClose(false)`) must
therefore never beat the heartbeat or call `ConnectionStatusLogic.markConnected()`.
If they do, the watchdog never fires and the console stays at "Connecting…".
The rule is marked `[tag:probe_heartbeat_isolation]`.

An I/O exception on an established Console CAN stream can close the native
handle during a command. Queue a reconnect on the communication executor
after the stream closes and verify it still belongs to the active link before
restarting. The watchdog interval still covers silent stalls and failed
reconnect handshakes. Firmware operations pause both reconnect paths.

After an in-session flash, the application can return on the same serial port
with a different firmware signature. The live handshake can reuse the scanner’s
bootloader classification only for that port and the exact returned signature.
The session needs the matching detection even when port name and type did not
change and the scanner emitted no inventory change.

### CAN adapter discovery

SocketCAN, candleLight and PCAN availability means the corresponding `IoStream` opened
successfully, not merely that the OS exposes a CAN interface. `EcuHardwareProbes`
publishes that open before sending HELLO and waiting for an ECU signature, since
the protocol response can time out long after the adapter is usable. A failed
open stays unavailable; an open without a rusEFI response is an adapter with no
detected ECU. `SerialPortScanner` validates the callback against the probe's
endpoint state and the scan's invalidation generation before notifying adapter listeners.
The availability flags summarize each transport. Connection, pinning, invalidation,
and flashing use the individual endpoint name, including its interface or channel
suffix. The startup chooser counts responding endpoints just as it does for serial.
`StartupFrame` schedules those listener updates on Swing's EDT.

Post-flash recovery treats `SocketCAN` as an alias for `CAN_DEVICE_NAME` (default
`can0`), using the same resolution as opening the connection. An explicit name
matches that alias only for the same interface. Recovery caches the discovered
spelling before reconnecting so the scanner does not reopen the active endpoint.

On Windows, keep PCAN detection local to the PEAK backend. candleLight uses
the firmware's WinUSB device interface GUID and interface 0, not a COM port.
The device instance suffix keeps the probe, live connection and TCP proxy
on the same endpoint. Automatic OpenBLT handoff requires the full
`candleLight:<device>` name and an exact match with the live connection.
The manual PCAN action targets PEAK hardware and stays hidden when candleLight
is selected. Check `isAutomaticOpenBltCanPort` for programming eligibility.

On candleLight, closing and reopening a WinUSB handle can leave old CAN frames
queued. Drain USB IN with a bounded timeout while channel zero is stopped, before
starting CAN. A live bus may never go quiet. The tuning reader in `PCanIoStream`
withholds each ISO-TP message until complete so a lost segment cannot splice a
partial response into the next binary packet. Orphan tails are ignored. A gap
during reassembly wakes the pending request and leaves the adapter open.

Stopping the adapter during a request can leave a reply on the bus until another
node acknowledges it. A stale CRC footer or underrun can reach the reader after
the USB drain and the HELLO buffer clear. The CAN tuning firmware fills a
76-byte FIFO before sending a partial chunk at flush, so a nonempty signature
starts with a multi-frame ISO-TP message. `PCanIoStream` ignores single frames
only until that first message arrives. Short final chunks remain valid.
On the ECU, `streamFlushTx` marks the end of a TS response even when an
earlier write times out. Keep calling it on failure so the next response
can start. A receive-side reset does not end the transmit response.

The watchdog is the fallback. When the scanner sees the lost port disappear and
then identifies an ECU on it again, `ConsoleUI.shouldReconnectReturnedPort`
reconnects at once. While `LinkManager.isAutoReconnectPending()` (the user did
not disconnect and the watchdog is running), the status badge shows an amber
"Connecting…" instead of "Disconnected". Reconnects normally skip the "Loading"
state: the tune comes from the local configuration cache when its CRC matches,
so the status goes straight from NOT_CONNECTED to CONNECTED.

Console output channels are polled selectively: only names subscribed through
`SensorCentral.addListener` (active tokens) are requested. Subscribe with the
output channel name (`GaugeModel.getChannel()`), never the gauge name; a
gauge-name subscription requests nothing and the widget only appears to work
while another widget polls the same channel. `GaugesPanelLayoutTest.hasDemand`
checks the requested set.

All rusEFI serial connections use the USB CDC (Communications Device Class) profile. Baud rate is irrelevant and never a concern — the USB serial profile handles throughput natively regardless of any baud rate setting in host software or code.

### SLCAN CAN sniffer on the second VCP

Boards built with `HAL_USE_USB_CDC_2` (uaefi pro, purple-gateway) expose an SLCAN (Lawicel ASCII) CAN sniffer on the **second** USB VCP (`CanSniffer` on `SDU[1]`) — full doc: `firmware/controllers/can/can_sniffer.md`. Non-obvious traps (each verified on hardware 2026-08-23):
- Both VCPs share one composite USB identity — identify the sniffer port by probing (`V` command), like the console's `SlcanTab` does; do not trust `/dev/ttyACM*` ordering.
- `O` (open) is refused with BELL unless an `S0`..`S8` was accepted since the last close, and `C` clears that state — the (re)open sequence is always `C`/`S6`/`O`.
- Defaults stream **only the ECU's own TX** (`canSnifferN_listenOurs` on, `canSnifferN_read` off, `canSnifferTxBus` None): a live bus shows zero foreign frames until `canSnifferN_read` is enabled in the tune. An ID inventory identical to the ECU's own TX schedule means the `read` flag is off, not that the bus is dead.

### USB Mass Storage SCSI (known Wireshark false-positive)

When sniffing the ECU's USB link, Wireshark flags the SCSI `Mode Sense(6)` (opcode 0x1a) replies as *"Malformed Packet: SCSI: length of contained item exceeds length of containing item."* This is **not** bad wire data. The reply is a valid but *short* Caching mode page (page code 0x08, `PageLength = 0x0a`) instead of the SBC-2 mandated 0x12; Wireshark's dissector decodes the full 20-byte caching-page layout, overruns the buffer, and raises the exception. Windows accepts the reply and the device works. The response is hardcoded in the ChibiOS-Contrib USB-MSD SCSI target (`os/hal/src/hal_usb_msd.c`, a submodule usually not checked out), used by `firmware/hw_layer/mass_storage/mass_storage_device.cpp`. Treat it as cosmetic unless a host actually rejects it.

### CDC console and MSD share ONE composite USB device — SD mode switch can drop the console link

The USB serial console (CDC) and the SD-card USB mass storage are **interfaces on a single composite `USBD1` device**, not separate devices. The config descriptor is fixed at 3 interfaces — MSD IF0 + CDC-control IF1 + CDC-data IF2 (`firmware/hw_layer/ports/stm32/serial_over_usb/usbcfg.cpp`, `NUM_INTERFACES`/`DESCRIPTOR_SIZE`); MSD is always enumerated whenever `HAL_USE_USB_MSD` is built in. Switching the SD card between PC/MSD and ECU/logging does **not** re-enumerate USB — `attachMsdSdCard`/`deattachMsdSdCard` (`mass_storage_init.cpp`) only hot-swap LUN1's backing block device (real SD card ↔ null device `ND1`) on the already-running MSD controller.

Consequence (observed, `SdEcuPcCycleSandbox`): switching **PC/MSD → ECU** yanks the mounted mass-storage medium out from under the host. Windows' usbstor stack recovers by resetting/re-enumerating the whole composite device; the firmware then takes `USB_EVENT_RESET`/`SUSPEND`, whose handler calls `sduSuspendHookI(&SDU1)` (`usbcfg.cpp`), tearing down the CDC channel. The console link drops host-side (`write failed: wrote 0 but expected 11`, port closes) even though the SD switch itself succeeded firmware-side. So a console-driven SD-mode soak cannot span multiple cycles over one connection — either address it firmware-side (return SCSI "medium not present"/unit-attention for an orderly host eject instead of swapping to a dead LUN) or reconnect the host link after each switch.

**MSD thread wedge → periodic CDC disconnects (confirmed on hardware + USBPcap, 2026-07)**: if the host abandons a mass-storage command mid-data-phase (cancels its IN URB without sending a Bulk-Only Mass Storage Reset — Windows usbstor does exactly this), the MSD thread blocks forever: `lib_scsi` `data_read10` → `scsi_transport_transmit(_wait)` → `usbTransmit`/`usbTransmitWait`, which is `osalThreadSuspendS` with **no timeout** (`firmware/ChibiOS/os/hal/src/hal_usb.c`). The existing `m_botResetPending`/`transportAbandoned()` escape hatch only fires on the class-specific BOT reset request, which Windows does not send in this scenario. A wedged MSD thread never re-arms the bulk-OUT endpoint, so every subsequent CBW NAKs forever; usbstor then resets the whole composite device on a ~20 s timeout cycle, cancelling the CDC IRPs each time — the user-visible symptom is *recurring CDC console/TS disconnects*, with MSD as the hidden culprit. Diagnose with console `sdinfo`: `MSD: executing opcode 0x28 for <huge> ms` = wedged (diagnostics from `MassStorageController::printDiagnostics`). Wire-level signature (USBPcap): all-endpoint `USBD_STATUS_CANCELED` storms, a CBW submit whose IRP survives ~20 s then cancels, no CSW/STALL ever returned.

On Windows, Explorer's Eject action for the uaEFI SD drive can eject the
entire composite device. Reconnect the USB cable or use an elevated
`IOCTL_USB_HUB_CYCLE_PORT` on the verified downstream hub port to recover the
serial connection. PnPUtil can report that a system restart is required even
when the targeted port cycle recovers the device. To hand off the card while
keeping CDC connected, lock and dismount just the SD volume with
`FSCTL_LOCK_VOLUME` and `FSCTL_DISMOUNT_VOLUME`. Keep its handle open until the
ECU takes ownership.

### SLCAN tuning and OpenBLT

Keep the serial port in the scanner cache as `SLCAN:<port>` from discovery through
handoff. CANable2 USB ID `16d0:117e` selects this path even in a mixed serial bundle.
Check the adapter version before CAN setup. Use the same non-rebooting OpenBLT
probe and ISO-TP HELLO as native CAN, mapping an idle adapter to `Unknown` for
serial scanner retries. Only the exact live port can start an automatic update.

For a CANable still owned by Windows, run Java CAN sandboxes with a Windows JVM
so jSerialComm can enumerate its COM port. A Linux JVM in WSL sees the adapter
only after USB passthrough. Sharing an unshared device with usbipd-win requires
Windows administrator privileges.

### WeAct SLCAN discovery after binary HELLO

Live WeAct V1.0.0.6_4fa52575 can discard the V query when CR/V/CR follows
binary TS HELLO in a single write, returning only BELL. Separate the CR
and V writes with a bounded separator-response read; this restored live
detection in 8/8 scans versus 0/8 for the combined write.

### WeAct console ISO-TP arbitration retries

WeAct USB2CANFDV1 defaults to one-shot CAN TX. On a live M74.9 bus, a
request or flow-control frame could disappear despite a complete USB write;
the console then received only four TS body bytes and timed out. Configure
`A1` while CAN is closed, before `O`, for a recognized WeAct version. Keep
this vendor command out of generic Lawicel setup. A fixed 20 ms host delay
improved but did not eliminate failures. Do not replay whole tune-write or
burn requests to compensate: controller arbitration retries address the
unsent CAN frame. WeAct can acknowledge setup commands even though CANable
2 omits them; both support the existing V-response setup barrier.

## Java ECU simulator

`com.rusefi.io.tcp.EcuSimulator` (`:ecu_io`) is the ECU side of the TunerStudio binary protocol in pure
Java. It answers the command set of `TunerStudio::handleCrcCommand` / `handlePlainCommand`
(`firmware/console/binary/tunerstudio.cpp`) from in-memory pages and an output channel frame; no engine
logic runs, that is what the C++ simulator is for. Use it wherever a test needs something to connect to.

- Host it with `BinaryProtocolServer.start(EcuSimulator, port, ...)`; port 0 is ephemeral. A detached
  `LinkManager` (`getBinaryProtocol() == null`) passed to `BinaryProtocolServer.start(LinkManager, ...)`
  gets a simulator on top of its `BinaryProtocolState`. Tests use `TestHelper.createVirtualController`.
- Adding a firmware command means adding it to `EcuSimulator.handleCrcCommand` and `EcuSimulatorTest`.
  Keep quirks: test command (`t`/`T`) is answered without size and CRC even when the request was framed;
  `TS_IO_TEST_COMMAND` arguments are big-endian; CRC value is big-endian; hello and version carry the
  terminating zero.
- Deliberate deviations from firmware: malformed requests which firmware leaves unanswered (short
  `TS_READ32_COMMAND` / `TS_CRC32_CHECK_COMMAND`, unknown `TS_SET_LOGGER_SWITCH` mode) get an error code,
  and a framing error does not desynchronize the session. Legacy offset+count forms of read, write and
  CRC are accepted besides page+offset+count.
- In `TcpServerSandbox`, writes update simulated RAM and burns snapshot the requested page in memory.
  Reads and CRCs still describe RAM; `EcuSimulator.getBurnedPage` observes the separate snapshot.
  The snapshots do not survive a server restart.
- `setMaxResponseSize` emulates the firmware transmit buffer (oversized read is `TS_RESPONSE_OUT_OF_RANGE`),
  `setFsImage` the read-only filesystem image pages, `setPage` the pages besides settings. Tooth logger,
  trigger scope and performance trace buffers are synthetic.

## Remote tuning proxy

The opt-in `LocalSupportRelayTunnel` can lose the owner's WebSocket when an
operator disconnects during GUI polling: the relay closes a peer with an
outstanding binary ACK rather than leaving an ambiguous in-flight ECU request.
`LocalSupportRelayOwner` reconnects the owner WebSocket with a fresh local TCP
stream, once per operator attach, without reopening the Console's ECU connection.
It queries peer status on connection so an operator already attached during
recovery is counted. An operator should wait for the owner relay to report
reconnected before reattaching; a rapid reattach can race that rotation.
The local read-only endpoint briefly waits for a just-closed client handler to
release its single-client slot before accepting the replacement. The Console
Actions menu creates and revokes support pairing credentials when
`show_remote_connection=true` in `shared_io.properties`. Both Consoles use
`support_relay_url` from that file. `-Drusefi.supportRelayUrl=…` can override it
at launch; a blank override leaves the relay unconfigured. The visibility flag
does not secure the relay. `LocalSupportTwoGuiSmoke`
exercises detach/reattach with separate GUI JVMs, a simulated ECU, local
Wrangler, and a device-masked virtual display. Ordinary Console startup also
scans serial devices and checks for firmware updates, so local smoke runs must
isolate `/dev` and block outbound update requests.
The owner tunnel opens its local TCP stream before the operator attaches. Its
read-only endpoint waits through idle packet timeouts without disconnecting;
otherwise an idle owner relay can end before a second machine joins, while the
operator WebSocket still reports its own connection as successful.
For loopback HTTP, use `http://localhost:<port>` for the relay URL:
`LocalSupportRelaySession` accepts HTTP only when the URI host is exactly
`localhost`, even if Wrangler binds to `127.0.0.1`; the latter as a URI host
fails pairing with an HTTPS-required message.
The owner GUI normally sends `set date` in UTC on connection; it skips that command
when a support relay URL is configured.
Support-mode Console also disables automatic composite logging: the get-composite
request implicitly enables ECU logging and is deliberately rejected by the
read-only endpoint. Ordinary output, text and configuration reads remain allowed.
The ordinary `rusefi.localSupportPort` listener stays read-only. **Actions →
Share ECU for Remote Tuning** is the owner's approval to share read and tuning
access. Pending local ECU edits must be burned or discarded before sharing.
The owner does not need to save a separate `.msq` file. The pairing card stays
open while the operator's main-page CRC check triggers automatic verification of
the owner workspace and ECU RAM; only then does the owner request a grant. The
grant matches the owner tunnel, ECU connection, and request ID echoed by the
relay. The owner banner replaces the card and offers **End Session**. The
relay caps the session at five hours
from creation. Closing the paired connection also ends its tuning access.
The session allows page-zero writes and burns only. The owner verifies writes with
the ECU's RAM CRC, uses the normal burn acknowledgment, and sends each mutation
once. A burn acknowledgment does not verify flash persistence.

Owner binary requests use `LinkManager`'s communication executor, and queued
text commands have a separate worker; executor identity alone does not grant
write access. The owner's **Tuning** tab mirrors verified remote edits as they
happen, and an acknowledged burn updates the pending-change markers. The owner
retains its local editing lock through the final tune handoff. An unconfirmed
ECU result or a workspace that cannot safely accept the image keeps ECU changes
paused until the owner explicitly reviews the tune read from RAM. Review does
not burn it.

The operator can use **Attach to Remote ECU** at startup. The Console shows a
remote-session banner with the local end time and a **Disconnect** button. It disables
automatic ECU time sync and firmware operations for that connection. The
terminal `support_operator` adapter is also available.

When the relay and both Consoles advertise gauge streaming, the operator
subscribes to the visible output ranges. Every 50 ms the owner can service
both views with one set of ECU reads. The owner reads across gaps within
one ECU block to save transactions, but sends only the operator's selected
bytes. Text and tune commands use the ordinary request/reply connection.
The stream allows up to 12 unacknowledged snapshots; a busy owner skips a
tick and a slow operator keeps only the newest pending snapshot. Sequence
numbers are scoped to a subscription and increase even if the gauge values
have not changed. The sample timestamp is
the owner clock at the **start** of acquisition; computing display age from
it requires synchronized clocks. Gauge cadence alone does not measure age.
Fewer ECU reads can mean more bytes on the local link; 20 Hz is the
requested cadence, not a guarantee on a slower ECU transport.

An unsupported view, an older peer, or a stream that does not deliver a
sample for two seconds uses the existing polling path. A new ECU connection
negotiates its own stream. No ECU firmware change is required.

When both Consoles support output batching, the operator sends the active
output ranges in one request. The owner reads those ranges using ordinary ECU
commands, then returns the packed bytes in one relay reply. On the owner, nearby
ranges can share an ECU read when they fit in one ECU block; gap bytes are
discarded locally. This trades a few extra bytes on the ECU link for fewer
transactions without increasing the relay payload. The capability
uses the relay's existing owner control message and stays negotiated through
ECU pause/resume on the same WebSocket. A mixed-version pair falls back to
ordinary polling, using a full block if it takes fewer relay round trips.
An incomplete batch falls back to ordinary polling for that ECU connection.
A transport close wakes any incomplete packet read so the old poll releases
the communication executor for reconnect.

The remote operator polls ECU text at most once per second in the background.
Selecting **Tools → Messages** (read-only for the remote operator) or
**Lua Scripting** restores the normal text cadence. Direct ECU connections
use their normal cadence throughout.

When both Consoles support combined polling, a due text read
travels with the scheduled telemetry request. The owner reads the outputs first,
then drains ECU text once and includes it in the same reply. Older peers and
output plans that cannot be batched still poll text separately. If drained text
would overflow the combined packet, the owner returns the text intact and the
operator fetches telemetry separately. No relay or ECU firmware upgrade is needed.

An active tuner can request the normal serial OpenBLT application update
over a separate relay control message. Sharing the session authorizes that
request. The owner Console ends remote tuning, adopts the tune, and starts
the local Device job on the same live ECU. The owner downloads and validates
the firmware; relay traffic carries neither a firmware file nor a file path.
The local job does not depend on the support connection.
During firmware updates and temporary ECU disconnects, the existing WebSockets
stay open while ECU forwarding and new attachments are blocked. The operator
banner shows local firmware progress; losing that connection does not cancel
the job. An update result does not verify the installed firmware version.

With reconnect-capable Consoles and relay, the owner waits for the ECU to
return and load its tune before both Consoles open fresh ECU streams. The
relay clears queued frame acknowledgements and the old lease; an operator who
previously had write access gets a new lease only after CRC verification and
the owner's local-edit and tune-review checks. The tuner’s diff compares
pending edits from the previous connection with the freshly read RAM. It can
re-send selected changes to RAM after the fresh grant. Closing the diff keeps
it available from **Review Pending Changes**; reconnect never replays edits.

The legacy proxy below is separate from the opt-in, loopback-only
`LocalReadOnlyEcuServer` described in [Java Frontend App](frontend-app.md).
Its live `BinaryProtocolServer` path can acknowledge a burn without burning
the ECU; neither it nor `NetworkConnector` is the read-only support transport.
Do not expose it as a replacement for owner-serialized support reads.

Three processes, all testable inside one JVM (`FullServerTest` in `:proxy_server`):

- `NetworkConnector` (`:ecu_io`) sits next to the ECU, connects out to the backend and relays packets
  to the ECU stream. `TS_ONLINE_PROTOCOL` packets are for the connector itself (update requests,
  `NetworkConnectorContext` turns them into process exit codes for the wrapper script).
- `Backend` (`:proxy_server`, `BackendLauncher`) accepts controllers on one port and tuning applications
  on another, plus a JSON API over http (`ProxyClient` paths). `TwoKindSemaphore` gives one tuner
  exclusive use of a controller; the backend itself only borrows idle controllers for a moment to poke
  them.
- `LocalApplicationProxy` (`:ecu_io`) runs on the tuner side: authenticates against the backend and
  opens a local TCP port for TunerStudio.

`CanTcpProxy` (`:ecu_io`, `[tag:can_tcp_proxy]`) is the local variant for a CAN ECU: it owns a CAN
`IoStream` and exposes it on TCP port `TcpConnector.DEFAULT_PORT` through `BinaryProtocolProxy`,
counting relayed request and response payload bytes. The Console starts it from Tools >
TunerStudio via CAN Proxy (`CanProxyMode`, offered when `LinkManager.isCanPort` holds for the
connected port). The adapter has one owner at a time, so the mode calls `LinkManager.disconnect()`,
suspends the port scanner (it would probe the adapter and list the proxy's own TCP port as a
simulator), shows `CanProxyPanel` through the full-screen host, and on stop resumes scanning and calls
`LinkManager.reconnect(port)`. `CanBusToTcpSandbox` is the command-line harness with adapter
auto-detection and `.ini` cache priming.

Keep-alive is `TS_OUTPUT_COMMAND` without offset and size (`LocalApplicationProxy.KEEP_ALIVE_REQUEST`):
firmware answers with the whole frame, so the request does not depend on the output channel layout of
the connected controller. The backend decodes gauges for the controllers list only when
`BinaryProtocol.iniFileProvider` knows the `.ini` of that signature.

`rusEFISSLContext` creates plain sockets: nothing on those ports is encrypted.

Coverage: `:ecu_io` and `:proxy_server` apply JaCoCo, `gradlew :proxy_server:test` writes
`build/reports/jacoco/test/html/index.html` including the `:ecu_io` proxy, server and tcp packages.

### Diagnosing SocketCAN flow control

During internal stimulation the ECU heartbeat can continue through a Console timeout.
Capture both tuning IDs and the heartbeat together. A segmented request on 0x710
must wait for the ECU's clear-to-send on 0x720 before sending its first consecutive
frame. Some receivers advertise zero separation time and still drop closely spaced
frames under load. Their bundles can set `isotp_consecutive_frame_delay_ms` to pace
Console-to-ECU consecutive frames.

The reverse direction is negotiated independently. Console advertises
`isotp_flow_control_separation_time_ms` (STmin) and
`isotp_flow_control_block_size` (BS) when an ECU-to-Console response starts. A
nonzero BS makes Console send another clear-to-send after each complete block;
firmware honors both that limit and standard millisecond or 100-microsecond STmin
encodings. Windows candleLight uses BS 8 when the bundled BS is zero to limit
the number of frames queued during WinUSB reads. Explicit JVM overrides take
precedence, including zero. Other transports default to BS 0 and STmin 0. `isotp_flow_control_timeout_ms` controls
how long Console waits for the first ECU clear-to-send on segmented requests and is
independent of the overall binary-protocol timeout.

Exercise a long text command as well as output reads when checking pacing. A typical
output read needs only one consecutive request frame, so it does not exercise block
renewal or sustained pacing.

## Tune snapshots reuse confirmed pages

`TuneSnapshot.read` (the tune saved with a data log, and the MCP tune export) calls
`BinaryProtocol.readCurrentPage`. A page the console already has is confirmed by the ECU's CRC of that
page instead of being transferred again; without a match or a CRC reply it is read in full. The CRC covers
ECU RAM, so unwritten edits in the console never reach the snapshot. LTFT trims change while the engine
runs, so their page is often read again.
