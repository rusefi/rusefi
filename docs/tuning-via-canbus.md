# Tuning via CAN bus

The rusEFI tuner (console) can connect, monitor, read and burn calibrations over CAN
instead of USB. The ECU carries the same binary tuning protocol it uses on USB, wrapped
in ISO-TP (ISO 15765-2) frames. This page explains how to set up the ECU, which PC
adapters work, and how the tuner picks the port.

## What you need

- An ECU running firmware with CAN support. Tuning over CAN is built into every such
  firmware; there is no separate option to turn it on.
- A CAN adapter on the PC: PEAK PCAN-USB, candleLight on Windows x64, a Linux
  SocketCAN interface, or a serial SLCAN (Lawicel) adapter such as CANable or WeAct.
- Correct bus wiring: CAN-H to CAN-H, CAN-L to CAN-L, common ground, and 120 Ohm
  termination at both ends of the bus.

## ECU configuration

A fresh rusEFI tune is ready for CAN tuning. If the tune was modified, check these
settings (TunerStudio/tuner dialog names in quotes):

| Setting | Recommended value | Notes |
|---|---|---|
| "CAN read enabled" (`canReadEnabled`) | enable | Required to receive tuning requests. Change needs a power cycle. |
| "CAN write enabled" (`canWriteEnabled`) | enable | Disabling this setting stops periodic broadcasts and causes a startup warning, but ISO-TP replies still work. |
| Primary CAN "Bitrate" (`canBaudRate`) | 500kbps | Default. The tuner uses 500 kbit/s on PCAN, Windows candleLight and SLCAN. |
| CAN "RX pin" / "TX pin" | board default | Only shown on boards with configurable CAN pins. |
| Listen mode (`can1ListenMode`) | no | A listen-only ECU cannot answer. |

If CAN reception is disabled, the ECU is listen-only, or the adapter cannot match
the ECU bitrate, use USB to correct the settings first.

### Bus and CAN IDs

The IDs are fixed in firmware; they are not tune settings.

| Direction | Standard firmware | `small-can-board` |
|---|---|---|
| Tuner to ECU | `0x710` | `0x300100` |
| ECU to tuner | `0x720` | `0x300102` |

- The ECU accepts tuning requests from any of its CAN buses, but always replies on one
  bus. That is the first CAN bus unless the board firmware is built with
  `EFI_SERIAL_CAN_BUS` set to another bus number. Connect the adapter to that bus.
- Only one ECU with the same tuning IDs may be on the bus: the tuner cannot address
  ECUs individually.
- Other devices on the bus must not use these two IDs.
- With "Board state broadcast" (`enableExtendedCanBroadcast`) enabled, the ECU also
  announces its two tuning IDs every 250 ms on extended ID `0x770017`. The tuner
  checks this frame against its own IDs and logs a warning on mismatch; it never
  switches to the announced IDs. See Troubleshooting.

## How the tuner decides which port to use

The tuner scans for hardware continuously in the background. Each candidate is opened
and sent a "hello" request; a port is listed as an ECU only when a rusEFI ECU answers
with its signature. A CAN adapter with nothing answering is not offered as an ECU.

Which CAN transports are scanned:

| Transport | Scanned when | Port name in the Device list | Bitrate |
|---|---|---|---|
| PCAN | Windows with the PEAK driver installed, or macOS with the PCBUSB library. Each attached USB channel. | `PCAN` for channel 1, otherwise e.g. `PCAN:PCAN_USBBUS2` | 500 kbit/s, fixed |
| candleLight | Windows x64 with one WinUSB adapter. Supports tuning, the [TunerStudio proxy](#tunerstudio-through-the-can-proxy) and OpenBLT updates on compatible bundles. | `candleLight:<device>` | 500 kbit/s, fixed |
| SocketCAN | Linux. All CAN interfaces, or only the one named by `-DCAN_DEVICE_NAME=can1`. | `SocketCAN` for the default or explicitly configured interface, otherwise e.g. `SocketCAN:can1` | Whatever the interface is configured for |
| SLCAN | CANable2 (`16d0:117e`) automatically, other adapters with `use_canbus_connector=true` in `shared_io.properties`. | `SLCAN:<serial port>` | 500 kbit/s, fixed |

With `use_canbus_connector=true`, every serial port is probed as an SLCAN adapter instead of as a
direct USB ECU, so a tuner in this mode does not discover ECUs plugged in over USB.
It is meant for bundles whose ECUs are tuned only through a CAN adapter.

Choosing among the detected ports:

1. **Exactly one ECU found**: the tuner connects to it automatically, whether it is on
   USB or CAN.
2. **Several ECUs found**: nothing is connected automatically. This is the normal case
   when the same ECU is plugged in over USB and is also visible through a CAN adapter:
   it shows up twice. Pick the port in the Device list and press Connect.
3. **Remembered port**: with "Remember last used port" ticked, the Device list pre-selects the
   port used last time (for example `PCAN`). It only pre-selects; it does not change
   rule 1 or 2.

If the connection is lost, the tuner keeps retrying the same port, so a CAN session
resumes on CAN after the ECU is power cycled.

### Gauge update rate

With a matching ECU definition, the tuner checks the live `supportsFreshScatter`
bit before it configures packed gauge reads on direct CAN. A set bit means that
command `9` refreshes the output data on each request. An ECU can expose the
`highSpeedOffsets` table without providing that guarantee.

For an eligible gauge layout, a successful packed read selects a 10 ms minimum
interval between poll starts. If the previous poll takes longer, the tuner can
start the next one as soon as the communication queue is free. Only one gauge
poll runs at a time. No per-board tuner property is required. Older firmware
and firmware with the bit clear continue to use ordinary `O` reads. These default to 50 ms
for selected ranges and 100 ms for the full output block. The displayed rate
depends on how long a complete set of replies takes.

## Step by step

### Windows with candleLight

1. Plug in one candleLight adapter. Windows normally loads WinUSB automatically.
2. Close other CAN tools and connect the adapter to the ECU's 500 kbit/s CAN bus.
3. Power the ECU and start the tuner. If prompted, select `candleLight:<device>`
   and click **Connect**.
4. For bundles with CAN OpenBLT enabled, use **Actions → Compare ECU with Downloaded Firmware…**.
   When an update is available, choose **Update ECU Firmware**. Leave the same
   adapter connected through the reboot and calibration restore.

### Windows with PCAN-USB

1. Install the PEAK driver and plug in the adapter.
2. Close other software using the adapter (PCAN-View and similar).
3. Power the ECU and start the tuner. `PCAN` appears in the Device list once the ECU
   answers; with USB unplugged it connects by itself.

### Switch a CANable from PCAN firmware to candleLight

These steps are for CANable adapters running PCAN-compatible firmware, not
genuine PEAK PCAN-USB devices.

1. Open the [CANable Updater](https://canable.io/updater/) in Chrome. Select
   your exact board. If it isn't listed, stop.
2. Unplug the adapter, set its **BOOT** jumper or hold its **BOOT** button,
   then plug it back in to enter DFU mode.
3. Select **candlelight**, click **Connect and Update**, and choose
   **STM32 BOOTLOADER**. Wait for the update to finish.
4. Unplug the adapter, return **BOOT** to normal and reconnect it. Follow
   [Windows with candleLight](#windows-with-candlelight).

### Linux with SocketCAN

For candleLight the kernel's `gs_usb` driver provides a CAN interface directly,
without `slcand`. Bring the interface up at the ECU bitrate before starting the tuner:

```bash
sudo ip link set can0 down
sudo ip link set can0 type can bitrate 500000 restart-ms 100
sudo ip link set can0 up
```

To restrict discovery to one interface: `java -DCAN_DEVICE_NAME=can1 -jar rusefi_console.jar`.

A serial SLCAN adapter can also be used this way by attaching it with `slcand` first,
without the SLCAN mode above.

### SLCAN adapter (CANable, WeAct)

Keep the adapter on its USB serial driver. Close any serial terminal or CAN monitor
using it. Power the ECU and select the connected port, for example `SLCAN:COM5`.
CANable2 devices with USB ID `16d0:117e` appear alongside regular USB ECUs. For
other SLCAN adapters use a bundle with `use_canbus_connector=true`.

With CAN OpenBLT enabled in the bundle, choose **Actions → Compare ECU with
Downloaded Firmware…** on the live connection and use **Update ECU Firmware**
when offered. If the ECU already responds in OpenBLT, select its SLCAN port
and use **Install Firmware**. Keep the same port connected throughout the update.

## TunerStudio through the CAN proxy

TunerStudio has no CAN transport. The tuner can relay it: once connected to the ECU over
CAN, choose **Tools > TunerStudio via CAN Proxy**. The tuner disconnects from the ECU, the
tabs are replaced by a "Running proxy" page, and TunerStudio connects to `localhost`
port 29001 (TCP/IP). The page shows bytes per second and total bytes in each direction.
**Stop proxy and return to tuning** closes the TCP port and reconnects the tuner, which
reads the tune again. Burn changes before starting the proxy; the item is offered only
while the ECU is connected through a CAN adapter.

## Troubleshooting

- **"CAN connected, but no ECU replied"** (Linux): the interface is up but nothing
  answered. Check ECU power, matching bitrate, swapped CAN-H/CAN-L, termination, and
  that the adapter is on the bus the ECU replies on.
- **`Cannot find device "can0"` / `Network is down`**: the SocketCAN interface does not
  exist or is not `UP`; see the commands above.
- **PCAN never appears**: check the PEAK driver and whether another program holds the channel.
- **candleLight never appears on Windows**: use 64-bit Java and a single-channel
  [candleLight](https://github.com/candle-usb/candleLight_fw) adapter with a 48 MHz CAN clock.
  In Device Manager, check that `VID_1D50&PID_606F&MI_00` uses `WinUSB.sys`.
- **Detected candleLight: scanning for ECU**: the adapter opened but the ECU hasn't
  replied. Check ECU power, CAN wiring, termination and bitrate.
- **Connects, then times out while reading or burning the tune**: frames are being lost
  on long multi-frame transfers. Bundles can pace the transfer in
  `shared_io.properties`:
  - `isotp_consecutive_frame_delay_ms` slows tuner-to-ECU frames,
  - `isotp_flow_control_separation_time_ms` and `isotp_flow_control_block_size` slow
    ECU-to-tuner frames. On Windows candleLight the tuner requests eight frames
    per block when the bundle specifies zero. An explicit JVM option
    `-Disotp_flow_control_block_size=0` permits unlimited bursts,
  - `isotp_flow_control_timeout_ms` is how long the tuner waits for the ECU's
    go-ahead on a multi-frame request (default 200 ms).
  - `calibration_upload_timeout_seconds` limits the whole tune upload, including
    verification and flash writes (default 300 s). Pacing makes uploads slower, so
    raise it if a restore stops with `not finished ... closing the connection`.
- **Check what the tuner opened**: every time a CAN adapter is opened, the tuner log
  has a line naming the transport and the IDs in use, for example
  `CAN tuning stream opened on PCAN PCAN_USBBUS1 at 500 kbit/s: tuner TX (to ECU) SID 0x710, tuner RX (from ECU) SID 0x720`.
  candleLight, SLCAN and SocketCAN report their device or interface name the same way. If the
  adapter cannot be opened the log has `Error initializing <transport>: <reason>`.
- **Not sure the ECU is alive on the bus, or which tuning IDs it uses**: turn on
  "Board state broadcast" (`enableExtendedCanBroadcast`) over USB and watch the bus
  with a CAN sniffer. The ECU then sends extended (29-bit) ID `0x770017` every 250 ms
  on the bus it replies to tuning on. The 8-byte payload is two little-endian 32-bit
  values: first the ECU-to-tuner ID, then the tuner-to-ECU ID. With standard firmware
  that is `20 07 00 00 10 07 00 00` (`0x720`, `0x710`).
  - Frame seen with the expected IDs: ECU CAN transmit, bitrate and wiring are good;
    look at the adapter or the tuner side.
  - No frame: check "CAN write enabled", bitrate, wiring, termination, and that the
    sniffer is on the right ECU bus.
  - The payload does not say whether the tuning IDs are standard or extended.
  - The tuner watches for the same frame while a CAN adapter is open. Its log has
    `ECU announces the expected tuning CAN IDs: ...` when they match, or a warning
    `ECU announces tuning CAN IDs ... but this console uses ... Announced IDs are not applied.`
    when the ECU firmware uses different IDs than this tuner build. Each distinct
    announcement is logged once per connection.
- **Slow gauges with "Enable rusEFI CAN broadcast" on**: the ECU deliberately slows its
  broadcast while a CAN tuning session is active to leave room for tuning traffic.
- **Developer diagnostics**: "TS over CAN debug" (`verboseIsoTp`) prints ISO-TP frame
  handling in the ECU log. Capture `0x710` and `0x720` together when analysing a
  timeout. More detail: [Connectivity Notes](AI/connectivity-notes.md).
