# Java sandboxes

A "sandbox" is a small stand-alone class with a `main()` method used as a manual dev harness:
to poke at hardware, exercise a protocol, render a single UI widget, or run a code generator in
isolation. Sandboxes are **not** part of the automated test suite — you launch them by hand
(`Run 'main()'` in the IDE).

This file lists every sandbox in `java_console` and `java_tools`, grouped by category. Each
sandbox class also carries a brief comment on top describing what it does.

## Connectivity & protocol

| Sandbox | Purpose |
| --- | --- |
| `BinaryProtocolServerSandbox` | Java ECU simulator (`EcuSimulator`, pages and output channels shaped by the generated `.ini`) on the default TCP proxy port 2390. |
| `SerialSandbox` | Basic binary-protocol client over a serial port. |
| `SerialWriteTuneBurnCrcSandbox` | Real-ECU round-trip: write a tune field -> burn -> read back page CRC and assert it matches the sent tune. |
| `TcpClientSandbox` | Connects to a (fake or real) ECU over TCP and pulls its configuration. |
| `TcpServerSandbox` | Same Java ECU simulator on port 29001, where rusEFI console looks for a simulator. Point TunerStudio or the console at `localhost`. |
| `Elm327Sandbox` | Talks to an ECU over an ELM327 adapter (body currently disabled). |
| `SandboxCommon` | Shared helpers used by the binaryprotocol sandboxes (no `main`). |
| `InspectPortSandbox` | Continuously polls all serial ports and prints their detected type. |
| `PortDetectorSandbox` | Continuously polls and prints detected serial ports and ECU signatures. |
| `ReconnectSandbox` | Exercises ECU auto-reconnect logic against real hardware. |
| `HeadlessConnectivitySandbox` | Headless serial auto-scan + auto-reconnect harness printing INI/gauge presence, refresh rate, and ECU messages. |
| `PlainSerialPortScannerSandbox` | Scans serial ports for an ECU and resolves its update URL. |

## CAN / UDS

| Sandbox | Purpose |
| --- | --- |
| `PCanSandbox` | Reads an ECU signature over a PCAN (Peak CAN) adapter. |
| `SLCANConnectorSandbox` | Uses a standalone SLCAN adapter to verify 17 ECU signatures, read configuration and output channels over CAN/ISO-TP. Run `gradlew :ecu_io:slcanConnectorSandbox -PslcanPort=COM112`; optional `-PslcanBitrate=6` (500 kbit/s) and `"-PslcanExpectedSignature=<full ECU signature>"`. Explicit adapter port required; does not write/burn the tune. Shares the PCAN ISO-TP implementation, so some logs say PCAN. |
| `SlcanPortScanner` | Continuously scans serial ports and classifies each as SLCAN sniffer VCP / TS console VCP / other. |
| `SocketCANSandbox` | Reads an ECU signature over Linux SocketCAN. |
| `CanBusToTcpSandbox` | CAN ECU to TCP/IP TunerStudio bridge with adapter auto-detection: scans SocketCAN interfaces (Linux, including PEAK adapters), PCANBasic (Windows/macOS) and SLCAN serial adapters until a rusEFI ECU answers, fills the console and TunerStudio `.ini` caches when either lacks the ECU's `.ini` (other cache, rusefi.com, then the ECU image over CAN), then proxies on port 29001. Run `gradlew :ecu_io:canBusToTcpSandbox`; optional `-DCAN_DEVICE_NAME=can1` pins the SocketCAN interface. |
| `ObdCodeReaderSandbox` | Auto-selects a CAN adapter and reads stored OBD-II codes (service `03`) from `0x7E8`. Run `gradlew :ecu_io:obdCodeReaderSandbox`. Add `-PobdMode=pending` for service `07` or `-PobdMode=history` for the rusEFI history with timestamps and SD persistence status. |
| `PCanIoProxySandbox` | Bridges a PCAN stream through the CAN connector startup. |
| `M74_9_UdsSandbox` | Exercises UDS communication (incl. security access) with a BMW M74.9 ECU. |

## Flashing & bootloader

| Sandbox | Purpose |
| --- | --- |
| `DfuFlasherSandbox` | Probes for DFU/ST-Link flashing hardware. |
| `OpenBltSandbox` | Clears flash memory over OpenBLT XCP-on-Ethernet. |
| `OpenBltSerialSandbox` | Flashes/erases firmware over OpenBLT via a serial transport. |
| `BltSwitchSandbox` | Switches an ECU into the OpenBLT bootloader and reboots it. |

## Auto-update & firmware bundle

| Sandbox | Purpose |
| --- | --- |
| `AutoupdateSandbox` | Downloads and unzips the autoupdate bundle. |
| `ScanAndUpdateBoardSandbox` | Full scan-and-update cycle: auto-detects an ECU on serial, and if its board is on the board_compatibility allowlist downloads that board's bundle, reboots the ECU to OpenBLT and flashes the fresh .srec. |
| `TsPluginInstallerSandbox` | Installs the TunerStudio plugin. |
| `FirmwareUpdateTabSandbox` | Visual sandbox for the firmware update tab. |
| `HwSandbox` | Runs hardware-in-the-loop tests against a real ECU. |

## TunerStudio: .ini, tunes & projects

| Sandbox | Purpose |
| --- | --- |
| `IniFileModelSandbox` | Parses an `.ini` file into an `IniFileModel` and prints gauge metadata. |
| `MsqSandbox` | Reads a TunerStudio `.msq` tune file and prints its signature. |
| `PrimeTunerStudioCacheSandbox` | Primes the local TunerStudio cache from a generated `.ini` file. |
| `TsCreateProjectSandbox` | Scans for an ECU and creates a TunerStudio project on disk. |
| `TsProjectUpdaterSandbox` | Exercises TunerStudio tune migration. |
| `RetrieveMsqSandbox` | Rebuilds an `.msq` tune from a stored calibrations image + `.ini`. |
| `TuneManifestSandbox` | Downloads the online tunes manifest. |
| `TsTuneReaderSandbox` | Reads a TunerStudio tune for a given ECU project. |

## UI: gauges, tables & panels

| Sandbox | Purpose |
| --- | --- |
| `TopLevelMenuSandbox` | Top-level calibration menu tree. |
| `WizardSandbox` | The real console setup wizard (`WizardContainer`) offline: generated `.ini` + blank config image behind a mocked `BinaryProtocol`. |
| `GaugesPanelSandbox` | Gauges panel driven by an `.ini` file and simulated sensors. |
| `GaugesPanelMockedSandbox` (`ui`) | Gauges panel using mocked ini/sensor data. |
| `GaugesPanelMocked2Sandbox` (`mocked`) | Gauges panel using fully mocked data. |
| `TableTracerSandbox` | Table-tracer overlay fed from a live ECU. |
| `TableTracerSandboxMocked` | Table-tracer overlay using fully mocked data. |
| `CurveTracerSandbox` | Curve-tracer overlay over a calibration table fed from a live ECU. |
| `LiveDataPaneSandbox` | Live-data pane. |
| `VeAutotunePaneSandbox` | VE Autotune pane against a mocked `BinaryProtocol` and a simulated engine: every sample filter passes, the VE table starts up to 12% off the engine's true VE, and each Apply moves it closer. Run `./gradlew :ui:runVeAutotunePaneSandbox`. |
| `LiveDataParserSandbox` | Live-data parser panel using mocked variable values. |
| `MsgPanelSandbox` | Messages pane. |
| `WavePanelSandbox` | Engine-sniffer wave panel. |
| `UpDownSandbox` | Engine-sniffer up/down scaling control. |
| `JSplitButtonSandbox` | The `JSplitButton` widget. |
| `LafSandbox` | Custom Swing look-and-feel. |
| `ProgressViewSandbox` | The `ProgressView` dialog. |
| `KnockCanvasSandbox` | The `KnockCanvas` with simulated spectrogram data. |
| `RemoteTabSandbox` | The TS plugin "remote" tab. |
| `LogUploadSelectorSandbox` | Log-upload selector with a mocked `ControllerAccess`. |
| `LogViewerSandbox` | Opens a bundled time-series log in a standalone chart viewer. Run `./gradlew :ui:runLogViewerSandbox`. |

## Logging & sensor data

| Sandbox | Purpose |
| --- | --- |
| `BinarySensorLogSandbox` | Writes a sample binary sensor log. |
| `LogicdataStreamFileSandbox` | Generates a synthetic Saleae Logic `.logicdata` file. |
| `LogicdataStreamFileCsvSandbox` | Converts a CSV composite-log into a Saleae Logic `.logicdata` file. |

## Code generators & build tooling

| Sandbox | Purpose |
| --- | --- |
| `PageToolSandbox` | Runs the config page generator (PageTool). |
| `FieldsApiGeneratorSandbox` | Runs the fields-API header generator. |
| `FindFileHelperSandbox` | Exercises `FindFileHelper` `.srec` lookup. |

## Online services & plugin host

| Sandbox | Purpose |
| --- | --- |
| `PanamaSandbox` | Uploads a file to the rusEFI Panama files API. |
| `JsonUserDetailsResolverSandbox` | Exercises the JSON user-details resolver. |
| `TakesServerSandbox` | Starts a small Takes HTTP server. |
| `PluginBodySandbox` | TS plugin body. |
| `PluginLauncherSandbox` | TS plugin auto-update launcher. |
