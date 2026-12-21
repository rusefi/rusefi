# Java frontend app (rusEFI Console)

The rusEFI Console is the Java/Swing desktop frontend built as
`console/rusefi_console.jar`. It discovers an ECU, establishes a protocol
session, shows live data, edits and saves calibrations, records and views logs,
and performs device maintenance. The app lives primarily in `java_console/`.
ECU firmware runs on the controller; TunerStudio is a separate desktop
application that can use the same generated firmware definitions.

This page describes the Console's current functional paths and the classes
that own them. The most useful model is a chain of responsibilities:

```text
Launcher / StartupFrame / ConsoleUI
    -> SerialPortScanner + DeviceSessionManager (which device and state?)
    -> LinkManager + BinaryProtocol (transport and ECU commands)
    -> matching INI + ConfigurationImage (how bytes become settings)
    -> SensorCentral (how output bytes become live values)
    -> tabs, tune editor, host logger, and maintenance jobs
```

The INI is a runtime contract with the firmware. It describes configuration
pages and fields, output-channel offsets and conversions, gauges, menus,
dialogs, tables, and curves. A tune file or an ECU byte image cannot be
interpreted safely with an arbitrary INI. The Console selects one by the
firmware or tune signature before exposing the corresponding settings.

## Startup and device discovery

### Process entry and the first window

1. [`Launcher`](../../java_console/ui/src/main/java/com/rusefi/Launcher.java)
   requires Java 11 or newer, initializes file logging and persistent
   preferences, registers the manual INI picker, and finishes any pending
   Console JAR replacement from the software updater. It dispatches command
   line tools when requested, otherwise starts the Swing UI. Its silent
   Console software update check runs in the background.
2. [`ConsoleUI.startUi`](../../java_console/ui/src/main/java/com/rusefi/ConsoleUI.java)
   sets the look and feel and constructs the UI on the Swing event thread.
   An explicit port argument can go directly to the main Console. Normal
   interactive startup opens [`StartupFrame`](../../java_console/ui/src/main/java/com/rusefi/StartupFrame.java).
3. The startup window shows a scanning card, then connection controls if
   discovery does not lead to automatic connection. Its tabs provide
   connection, firmware update, and tune management actions. The user can
   select a discovered port, let a single candidate connect automatically,
   choose an explicit port, or open an `.msq` tune without hardware.
4. Opening the main Console reuses the startup window and its session context.
   The scanner continues running across that handoff. A tune opened offline
   can therefore move into a live session when a compatible ECU appears,
   instead of requiring another Console instance.

Startup also offers an external TunerStudio launch path. It closes the
Console connection before starting TunerStudio so both programs do not
contend for the same serial port. The Java Console is not the TunerStudio
plugin; that integration has its own project and lifecycle.

### What discovery sees

[`ProductionConnectivity`](../../java_console/ui/src/main/java/com/rusefi/ProductionConnectivity.java)
creates the shared [`ConnectivityContext`](../../java_console/connectivity/src/main/java/com/rusefi/ConnectivityContext.java).
The context owns a [`SerialPortScanner`](../../java_console/connectivity/src/main/java/com/rusefi/SerialPortScanner.java)
and the connected ECU target. Hardware probes classify ordinary ECU serial
ports, supported CAN adapters, TCP/simulator endpoints, DFU devices, and
ST-Link probes. The scan results drive the port selector and firmware
choices; they are more than a one-time startup list.

The scanner caches the currently connected serial port so an ongoing probe
does not reopen a port that BinaryProtocol is reading. It keeps scanning for
disappearance, replug, and bootloader devices. Slow probe classes are
throttled. Firmware operations can suspend the scanner entirely while a
job needs exclusive access to a port or USB transition.

The [`DeviceSessionManager`](../../java_console/connectivity/src/main/java/com/rusefi/DeviceSessionManager.java)
combines the link status, latest hardware snapshot, and job executor into
these UI-facing states:

| State | Meaning to the Console |
|---|---|
| `DISCONNECTED` | No live protocol connection or active firmware job. |
| `CONNECTING` | A protocol connection is loading. |
| `CONNECTED` | The ECU protocol and configuration are ready for live views. |
| `FLASHING` | A firmware or related exclusive job owns the transition. |
| `DEVICE_IN_DFU` | A DFU device is visible without a live ECU session. |
| `DEVICE_IN_BLT` | An OpenBLT bootloader is visible without a live ECU session. |

Session notifications may originate on a scanner or connection thread.
Swing subscribers marshal rendering back to the event thread. The state
manager keeps the live port cached, pauses the connection watchdog before an
exclusive job, suspends scanning when that job starts work, and resumes both
after it finishes. This avoids competing reads during flashing and still
lets the window follow the board through USB re-enumeration.

## Establishing an ECU session

### Transport and connection ownership

[`LinkManager`](../../java_console/io/src/main/java/com/rusefi/io/LinkManager.java)
owns the connection executor and the current [`BinaryProtocol`](../../java_console/io/src/main/java/com/rusefi/binaryprotocol/BinaryProtocol.java).
It selects a connector for serial, TCP, PCAN, SLCAN, or SocketCAN as
appropriate. The connection watchdog can restart a lost connection to the
selected port unless the user has disconnected intentionally. A reconnect
is a new protocol negotiation and configuration read, not simply a repaint
of cached values.

For a local two-Console read-only session, starting the USB-owning Console with
`-Drusefi.localSupportPort=2391` exposes its ECU on `127.0.0.1:2391` for one
second Console. [`LocalReadOnlyEcuServer`](../../java_console/io/src/main/java/com/rusefi/io/tcp/LocalReadOnlyEcuServer.java)
forwards supported read requests on the owning LinkManager's communication
executor, without reopening USB. The second Console can connect to that
address through its normal TCP connector. Writes, burns, and unknown commands
close the support connection rather than reporting a false success. This
loopback-only path is not the legacy state-backed proxy at port 2390 and is
not an internet relay or a firmware-update transport.

The live connection proceeds in this order:

1. Open a transport stream and exchange a HELLO command to obtain the
   firmware signature.
2. Parse the ECU target in that signature and check it against the Console
   bundle's board compatibility rules. A known incompatible bundle stops
   before configuration is read; an unknown bundle target, such as a local
   simulator build, skips that check.
3. Ask [`RealIniFileProvider`](../../java_console/io/src/main/java/com/rusefi/binaryprotocol/RealIniFileProvider.java)
   for the INI matching that signature. Without one, the Console cannot
   decode the configuration and does not complete the connection.
4. Read configuration page 0 into a `ConfigurationImage` of the INI's declared
   size. The protocol can validate a local cache or read the image in full.
5. Start the output and text pull loop, protocol logger, and UI listeners.
   Only then is the session ready for live tabs and tune operations.

INI lookup checks the bundle's INI location, then the current directory,
then a local cache or download, then TunerStudio's ECU definition cache.
As a last resort the UI can ask the user to pick an INI; a successful choice
is imported into the local cache. The picker is registered in the UI module,
so the protocol and INI provider remain free of Swing dependencies.
Repeated scanner probes for the same missing signature do not repeatedly
open that picker.

When the startup frame is reused for `ConsoleUI`, its startup-host registration
continues to route lookup progress and recovery ownership, but the startup tabs
are no longer visible. The handoff switches the manual picker to the frame's
glass pane before replacing that content, and recovery ownership follows
`LinkManager.getLastTriedPort()` so USB port renumbering does not pin recovery
to the original splash port.

The [`UIContext`](../../java_console/ui/src/main/java/com/rusefi/ui/UIContext.java)
is the main window's access point for its LinkManager, INI, working tune,
offline status, and [`SensorLogger`](../../java_console/ecu_shared/src/main/java/com/rusefi/sensor_logs/SensorLogger.java).
It also broadcasts changes to the current configuration image. That is how
views such as Pinout can reflect an edit before the user burns it.

### Live output data and ECU text

BinaryProtocol polls the output block described by the connected INI.
[`SensorCentral`](../../java_console/io/src/main/java/com/rusefi/core/SensorCentral.java)
collects named channel subscriptions and full-output leases from consumers.
[`OutputChannelPollPlan`](../../java_console/io/src/main/java/com/rusefi/binaryprotocol/OutputChannelPollPlan.java)
resolves direct fields, gauges, and expression dependencies into byte ranges,
coalesces nearby ranges, and falls back to a full block when it cannot
resolve a demand. Protocol reads are split into chunks bounded by the INI's
blocking factor.

Each read publishes an [`OutputChannelSnapshot`](../../java_console/io/src/main/java/com/rusefi/core/OutputChannelSnapshot.java)
with valid-byte information and a demand generation. Consumers can tell a
partial poll from a complete output image. SensorCentral decodes values for
subscribers and clears stale values after disconnection. The protocol loop
also retrieves ECU text and configuration-error information, which feed the
Messages view and status indicators.

ConsoleUI changes subscriptions with the selected tab. Gauges and Tuning
declare the channels they use; other tabs currently hold a full-output
lease. Recording a binary log also holds a full-output lease. The selective
poll plan reduces reads when the active consumers have known channel needs,
while a logger still receives complete samples. A tab's visual presence
does not imply that every output byte is always fetched.

## Editing a tune

### How the UI is built from the INI

The [`TuningPane`](../../java_console/ui/src/main/java/com/rusefi/ui/TuningPane.java)
creates the left-hand settings tree from INI menu definitions, including
expression-controlled enablement and visibility. Dialog, table, curve, and
gauge widgets render fields from the same model. The editor maintains a
session `ConfigurationImage`; field widgets read and write values through
the INI's offsets, types, scales, and units. Sections can be detached into
separate windows and restored with the window layout.

Enable and visibility conditions of dialog rows, including `commandButton`
rows, are evaluated in `CalibrationDialogWidget` against the working image
and the latest output-channel values (`ExpressionEvaluator.resolveLiveVariables`).
The widget subscribes to the output channels its shown conditions use, so a
row follows live state such as `hasIgnitionVoltage` while its page is active.
Named conditions declared under `[OutputChannels]`, such as `isPpsPrimary`,
resolve to 1 or 0. A condition that cannot be evaluated, for example before
any output data arrives, leaves the row enabled and visible.

Calibration commands return their result through output channels
(`[tag:maintained_ecu_constant]`). The firmware publishes `calibrationMode`
with `calibrationValue`/`calibrationValue2` for a short time, and the INI's
`[ConstantsExtensions]` `maintainConstantValue = setting, { expression }`
entries say which setting takes the value. `IniFileModel.getMaintainedConstantExpressions`
holds the entries for ECU settings; entries for `[PcVariables]` stay in
`getMaintainedPcVariableExpressions`. An active `CalibrationDialogWidget`
evaluates them when their output channels change, writes changed main-page
scalar settings into its working image, redraws the page and reports one
ordinary edit, which reaches undo and the ECU like a typed value. Nothing is
applied while no Tuning page is active, so a result reported during that
time is not captured.

The tune image has several distinct meanings:

| Image or state | What it represents |
|---|---|
| ECU configuration image | The bytes read from the connected ECU and tracked by BinaryProtocol. |
| Working image | The editable snapshot shown by Tuning and other tune-aware views. |
| Load/burn baseline | The point used by Discard and the pending-change indicator. |
| `.msq` file | A portable tune representation written or read using an INI. |

The [`TuningToolbarWidget`](../../java_console/ui/src/main/java/com/rusefi/ui/widgets/tune/TuningToolbarWidget.java)
owns Undo, Redo, Discard, Load, Save, and Burn controls. Edits are grouped
into undo steps after a short idle period (`IDLE_TIMEOUT_MS`). One-shot edits
end the current step before and after themselves (`flushBeforeNavigate`,
`[tag:undo_boundary]`), so each one is its own step even when it follows
another quickly. Undo commits an open step before taking it back.
A setting's text field writes nothing while it is typed in
(`[tag:setting_entry_accept]`). Enter or leaving the field accepts the value as
one step, through the same undo boundary. Text that doesn't fit the setting
gets a red outline and is put back on accept, and Esc puts the shown value
back. Burn, Save, Save As, restore points, page navigation and the exit
prompt accept the value first (`TuningToolbarWidget.acceptTypedSetting`),
because a menu or a click on the tree can act before the field's focus-lost
event. The INI's min and max are not enforced on accept. Ctrl+Z / Ctrl+Y and
Edit › Undo / Redo press the same buttons (`[tag:tune_undo_keys]`): the keys are
bound on the Tuning toolbar, its Gauges copy and each detached page window, so
they act only where the tune is on screen, and the Edit menu only shows them.
While a setting, cell or axis value is being typed, Ctrl+Z cancels that typing
first.
The keys follow one order for the whole console (`UndoTimeline`,
`[tag:undo_timeline]`): each history (the tune, the Tuning gauge strip, and
the Gauges tab's right-click changes) stamps its steps from a shared counter, and Ctrl+Z goes to the history whose
newest step is most recent, Ctrl+Y to the most recently undone step. A new
change anywhere ends what can be redone. The state line then says what was
undone ("Undid: tune change"). The toolbar's Undo / Redo buttons and the Edit
menu still act on the tune alone. The gauge strip (`TextGaugeStrip`) keeps
whole copies of its settings node as steps (a drag is one step, taken at the
press) and rebuilds its cards from the copy it restores; its steps count only
while the strip is on screen. The Gauges tab (`GaugeEditHistory`) keeps a copy
of one gauge slot per step (which gauge, Display as, Scale…, live graph period
and scale), found again by the slot's name, and rebuilds only that gauge.
Anything that renumbers or replaces the slots (arranging, a grid size, a mode
switch, a loaded or reset layout) clears it; arranging keeps its own layout
undo. Both copy and compare nodes with `NodeSnapshots`.
A separate short debounce sends
a snapshot of the working image to the ECU while connected.
`BinaryProtocol.uploadChangesWithoutBurn` compares it with the ECU image and
writes only changed byte ranges to ECU RAM. The engine can respond to those
live values, but RAM upload does not persist the tune.

**Burn to ECU** sends the burn command to persist pending changes, then
updates the protocol's cached configuration and the editor's baseline.
Discard restores the last loaded or burned baseline in the editor. The
toolbar's pending-change state is about that baseline, not whether a separate
`.msq` file has been saved. A lost connection before a burn can therefore
leave local edits that have not been persisted on the ECU.

Autosave (`[tag:tune_autosave]`) keeps those edits as a restore point with
reason `AUTOSAVE`. It writes one `AUTOSAVE_DELAY_MS` after the last edit
(also after undo, redo and secondary-page edits), when the ECU disconnects, and
when the exit prompt's discard choice closes the console. That last write
happens synchronously, before exit. It writes only for changes at risk
(`TuningToolbarWidget.hasChangesAtRisk`): changes that differ from the burned or
loaded baseline. A burned tune that is not in a tune file is already kept by the
ECU, so it is not autosaved, shows no autosave label and gets no "Kept as an
autosave" note in the exit prompt. It skips writing while
a tune loads or firmware updates. It never burns and never writes the tune file.
The car folder is the burned (offline: loaded) tune's Vehicle Name
(`TuningToolbarWidget.openVehicleName`), not a name being edited: the next
session opens the ECU's burned tune and looks in that car's folder, so an
unburned rename is offered back with the other changes. The exit prompt's note
and the recovery banner name that car too.
`RestorePointStore.saveAutosave` keeps one autosave per car folder, replaces the
older one, and skips the write when the newest autosave already holds the tune.
Other points' "same as newest" check ignores autosaves, so a Before Burn point
is never skipped because an autosave that will later be replaced holds the same
tune. Background writes use a single-thread executor so an older snapshot cannot
land after a newer one.

Recovery lives in `ConsoleUI`, not `TuningPane`, because the Tuning tab is built
lazily and the ECU can connect before it exists. On every connect, the check
waits two EDT hops so it runs after `TuningPane` has adopted the ECU's tune.
For an offline startup, it runs once after the tune is seeded.
`AutosaveRecovery.find` compares the car's newest autosave with the open tune
(`ConsoleUI.openTunePages`: the Tuning tab's pages when built, else the ECU's,
else the offline tune) off the EDT. `RestorePointStore.changedSettings` counts
only pages and settings both tunes have, so pages not read yet and settings a
firmware update added or dropped do not cause an offer. MainFrame's
`showAutosaveBanner` sits above all tabs. Restore Changes builds Tuning and
loads the point through the normal tune review (`reviewRestorePoint`), so the
changes are listed before anything is applied.

The exit prompt writes the autosave before it is shown
(`TuningToolbarWidget.autosaveBeforeExit` returns whether the car's autosave holds
the changes). Its words come from `TuningPane.exitWording`, which says why the
changes are not safe yet. Only when the autosave holds them does it show the
"Kept as an autosave" note and label the exit button "Exit, Keep Changes for
Next Time". A failed or empty autosave keeps "Exit Without Saving". With no
tune file, the save button reads "Save Tune As… and Exit".

The prompt and the burn wait are small windows (`TuneExitDialog`, shown by
`MainFrame.showUnsavedTuneChangesDialog` and `showBurnWaitDialog`), laid out like
the rusEFI Tuner window and document-modal, so the console and its detached
windows cannot change under the question. Esc and the close box are Cancel; the
save or burn button is the default. They are shown after the call returns, so the
burn wait hands back its closer before it blocks. "Burn to ECU and Exit" starts
the burn and asks again at once, which shows the burn wait. Full-window overlays
stay for states that block the whole console: the firmware check and a failed
connection.

When nothing would be lost, exit still asks "Close rusEFI Tuner?"
(`[tag:exit_confirm]`, `MainFrame.showCloseConfirmDialog`, words from
`TuningPane.closeWording`) unless it was turned off. The status line says
everything is burned with the last successful burn's time
(`TuningToolbarWidget.getLastBurnTime`, this session only), that nothing changed
since the tune was read from the ECU, or, offline, which file holds the tune.
When no tune file holds the connected tune, it says the ECU keeps it and offers
"Save Tune As… and Exit"; Exit is the default button. Its "Don't ask again when
nothing would be lost" box, applied on Exit or save, clears
`ExitConfirmSettings` (preference node `exit_confirm`, on by default), and File ›
Ask Before Closing switches it either way. It shows only when the Tuning tab
holds a tune, and not when the user already chose to close: after Burn to ECU and
Exit, after the burn wait, and for Restart tuner (`MainFrame.requestExit`'s
`askToClose`). The prompt for changes at risk is never turned off.

Whether exit asks at all is `TuningPane.exitPrompt`. Connected to the ECU, it
asks only to burn: changes not burned, or not written in Manual mode. A tune the
ECU has burned exits without asking, even when no tune file holds it, because
the ECU keeps it and Before Burn restore points keep what each burn replaced.
Offline, or after the ECU went away, it asks to save when the tune differs from
its file or has none. Exit during a burn waits for it
(`TuningToolbarWidget.whenBurnDone`) behind a "Burning the tune to the ECU…"
message with Cancel, then decides again, so a failed burn still asks. A Burn
requested while one runs (`burnToEcuAndThen`) also waits, then burns only what is
left.

The toolbar's autosave label follows the state label, on Tuning and on its Gauges
copy. It reads "Autosave in a moment…" while the timer runs, then "Autosaved
HH:mm" or "Autosave failed" (the reason is in the tooltip). It is empty when
there are no changes to keep. A click opens Restore Points. That window lists
the autosave first, whatever its time (`RestorePointsWindow.pinAutosave`), with
its Why in bold, so it is the row selected when the window opens.

File › Auto-save Offline Tune to Its File (`TuneAutosaveSettings`, preference
node `tune_autosave`, off by default) makes each autosave of an offline tune that
has a tune file write that file too. `TuningToolbarWidget.writeTuneFile` is the
same temporary-file-then-move write Save uses. The restore point autosave is
still written. After a file write, `savedPages` holds the written pages, so the
exit prompt has nothing to ask about the file, and the label reads "Saved to
street.msq HH:mm". A connected tune is never auto-saved to a file. The exit
prompt runs the autosave before it decides whether to ask, so with this setting
on, an offline tune whose file write succeeds exits without a prompt.

Dismiss records the autosave's
path in the console setting `autosave_dismissed` (newest 20), so it is not
offered again; the point stays in Restore Points.

Discard cannot be undone (it clears the undo history), so before it resets the
tune, `TuningToolbarWidget.keepDiscardedChanges` writes the edits being dropped
as the car's autosave. It never writes the tune file, even with the offline
file setting on. It then dismisses that autosave through the same
`AutosaveRecovery.dismiss` the banner uses (wired by `ConsoleUI` via
`TuningPane.setDismissAutosave`), so the edits are not offered back but can
still be restored from Restore Points. The toolbar note "Changes discarded. Kept
in Restore Points · Restore Points" stays through refreshes that have nothing
pending (`noteShowing`), such as the one after the ECU's RAM is restored. Other
notes still give way to the next refresh.

### Reviewing local edits on reconnect

The editor keeps the old baseline, working pages, and source INI while the
ECU reconnects. The tune review compares **ECU RAM** with **With local
edits**: it overlays local changes on a snapshot of ECU RAM for the preview.
The compact view is keyed to one selectable change, not one changed value.
Linked table cells, curve points and their axes share one checkbox.
Only edited cells and bits are overlaid. A conflicting value or a changed
table axis leaves the group unchecked. A known device mismatch prevents
applying the old tune. On different firmware the comparison uses the
destination layout, leaves migrated groups unchecked, and reports settings
that cannot be carried over. Applying a partial migration requires a restore
point of the source tune when settings could not be transferred.

**Apply selected to ECU RAM** writes the checked changes and leaves Burn as a
separate action. **Use ECU Tune** replaces the local working copy without an ECU
write. **Keep Local** and Esc leave it open for saving or for **Review local
edits** on the Tuning toolbar. The working copy stays offline with its source
INI until the review is resolved, so a file save cannot mix pages from two
ECUs. Reopening reads fresh RAM after a failed or interrupted transfer.

Matching RAM is not proof of persistence. The comparison uses both the last
acknowledged RAM values and the local edits to retain the earlier burn
baseline for matching cells, even after a lost write acknowledgement. After
RAM verification `BinaryProtocol.adoptReviewedTune` marks a surviving main
page edit pending on the new connection so a later Burn sends a command.

### Re-binning table axes

The table editor's **Rebin…** button
([`RebinPanel`](../../java_console/ui/src/main/java/com/rusefi/ui/widgets/tune/RebinPanel.java),
`TuningTableView.applyRebin`) moves a table's axis breakpoints and recalculates
every value. The new values come from a lookup into the old table, so the engine
sees the same value at every operating point. Points to keep in mind:

- **Breakpoint count is fixed** by the INI array size. A re-bin moves breakpoints;
  it cannot add them.
- **Firmware parity** ([`TableRebin`](../../java_console/ui/src/main/java/com/rusefi/ui/widgets/tune/TableRebin.java),
  `[tag:rebin_firmware_lookup]`): the lookup follows `priv::getBin` and
  `interpolate2d`/`interpolate3d` in `rusefi/interpolation.h`. Off-scale points take
  the edge value, and the bin search is the same linear search. Change both
  together.
- **Stored breakpoints**: new breakpoints are first rounded to the axis storage
  and then checked again, because rounding can merge neighbours. Values are
  resampled at those stored breakpoints. The dialog lists axes low to high as
  stored, whatever the flip/invert display options.
- **One edit**: axes and values are written together, as one `onEdit` and one undo
  step. Invalid input writes nothing. Axes fixed in the INI (PC variables) and
  read-only views cannot be re-binned.
- **Shared axes** (`[tag:rebin_shared_axes]`): axis arrays are shared, for example
  by the 12 ignition/fuel trim cylinders, and VE with both LTFT banks. Other
  tables using a changed axis are re-binned in the same edit when their values are
  in the same tune page and their axes fit. The others are listed in the dialog as
  no longer lining up: learned LTFT on another page, and curves using the axis as
  X. Other table views on the same page reload through
  `setOnSharedTablesEdit`/`reloadFromImage`; other windows refresh on any edit.

### Editing tables from the keyboard

The table editor
([`TuningTableView`](../../java_console/ui/src/main/java/com/rusefi/ui/widgets/tune/TuningTableView.java))
is built so a tuner selects cells with the mouse and does everything else with
keys. The user-facing key list is `ShortcutsDialog`. The rules behind it:

- **Δ operations.** The Δ field drives `+ − × ÷ =` (`DeltaOperation`). The
  keys are bound as typed characters, with and without Shift, so the main
  keyboard and the numpad work on any layout. While a cell is being typed into,
  `+`/`-` are the number's sign and `* / =` are ignored. Δ defaults to 1 and is
  stored per table as `delta` in the same preferences node as the flip/invert
  options. D focuses Δ; Enter or Esc there returns to the grid. Field, buttons
  and keys live in `DeltaControls`, shared with the curve editor (`CurveWidget`),
  where they change the selected Y values only, within the field limits; the
  curve's Δ is stored under its curve id.
  The curve grid keeps JTable's start-editing-on-any-key so typing replaces a
  value, but not for the Δ keys and D (`DeltaControls.isDeltaKey`,
  `[tag:delta_keys_no_cell_edit]`): their key press would open the editor before
  the typed character reaches its binding. The table grid has autostart off.
- **Letter shortcuts work only with grid focus.** H, V, I, S and D are bound in
  the table's `WHEN_FOCUSED` map, not on the panel, so typing in Δ or an axis
  editor never triggers them.
- **One-shot operations end the undo step.** Δ operations, interpolate,
  smooth and paste commit through `commitDiscreteEdit`. It runs the
  `setOnUndoBoundary` hook before and after the edit. The hook reaches
  `TuningPane` through `CalibrationDialogWidget` and
  `CalibrationPanelWorkspace`, for detached panels too. A new one-shot table
  action must use it. Wheel steps must not: their idle grouping keeps a
  scroll as one step.
- **A number typed into several selected cells stays pending**
  (`[tag:pending_selection_entry]`). Each digit only changes what the
  selected cells show, in italics. Enter, Tab, an arrow, a selection move
  through `JTable.changeSelection` (clicks included), focus loss, Δ,
  paste, the wheel and letter shortcuts accept it through
  `finishCellEdit` or `commitPendingEntry`, as one `commitDiscreteEdit`
  step. Esc and Ctrl+Z drop it, and so does a selection change made another
  way (Ctrl+A, reload, code), so the number never lands in cells it wasn't
  typed for. A single cell uses the JTable editor, which has the same accept
  and cancel keys. Nothing reaches the ECU or Undo before acceptance.

### Loading, saving, and compatibility

Save Tune serializes the working image into an `.msq` using the current
INI; file writing runs in the background. Load Tune reads an `.msq` and
resolves the file's firmware signature. Its fields are mapped into an image
for the connected ECU, with partial-failure reporting when a field cannot
be transferred. On a live ECU, a successful load uploads the resulting
image and burns it. Loading a file is therefore different from merely
opening it for offline editing.

[`OfflineTuneLoader`](../../java_console/ui/src/main/java/com/rusefi/maintenance/OfflineTuneLoader.java)
opens an `.msq` without hardware. It requires a signature in the file,
resolves the matching INI with the same local/download/manual lookup path,
and materializes a configuration image. The Console then marks the session
offline and allows Tuning without live telemetry. A tune with no signature
or no matching INI cannot be interpreted by this path.

When an ECU later connects, the Console reconciles offline work rather than
silently replacing it:

- With the same signature, it can offer to keep and burn local edits or use
  the ECU's tune.
- With a different signature,
  [`OfflineEditMigration`](../../java_console/ui/src/main/java/com/rusefi/maintenance/OfflineEditMigration.java)
  compares the edited image with the original offline baseline. It carries
  only fields that actually changed and also exist in the target INI onto
  a clone of the target ECU image. Fields absent from the target are reported
  as incompatible. Fields that fail conversion are skipped and logged.

This field-level migration limits accidental replacement of unrelated
settings when an offline tune was made for another firmware definition.
The compatibility decision remains visible to the user before writing to
the newly connected ECU.

## Watching, diagnosing, and scripting

| Surface | Functional role and data source |
|---|---|
| [Gauges](../../java_console/ui/src/main/java/com/rusefi/ui/GaugesPanel.java) | Live dashboard values decoded from output channels by SensorCentral. |
| [Messages](../../java_console/ui/src/main/java/com/rusefi/ui/MessagesPane.java) | ECU text and Console messages, plus a command entry and recent commands. |
| [OBD Codes](../../java_console/ui/src/main/java/com/rusefi/ui/obd/ObdCodesPane.java) | Optional online tab for recent and last error-code output channels. Set `show_obd_codes_tab=true` in the bundled `shared_io.properties` to show it; it is hidden by default. Its visible history is for this Console session; clearing the view does not erase ECU codes. |
| Engine Sniffer | Composite trigger/output events acquired on a separate path from ordinary scalar output polling. See [Engine Sniffer](engine_sniffer.md) for acquisition and display limits. |
| [Lua Scripting](../../java_console/ui/src/main/java/com/rusefi/ui/lua/LuaScriptPanel.java) | Editor and controls for ECU Lua scripts; built lazily when its tab is first used. |
| [Knock Analyzer](../../java_console/ui/src/main/java/com/rusefi/ui/KnockPane.java) | Shown when the Console's `UiProperties` feature flag enables it. |
| [CAN/SLCAN](../../java_console/ui/src/main/java/com/rusefi/ui/SlcanTab.java) | Conditional CAN tool whose availability depends on the connection and INI. |
| [AI Troubleshooting](../../java_console/ui/src/main/java/com/rusefi/ui/llm/LLMTab.java) | Online-session tab for its optional troubleshooting workflow, built when opened. Completed conversations and retained tool evidence are saved privately by account in local session files; recent sessions can be resumed or deleted. |

The Messages view is useful when a connection is technically alive but a
feature is failing: protocol text and configuration errors are separate
from gauge values. Pinout serves a different kind of diagnosis. Its
[`PinoutPane`](../../java_console/ui/src/main/java/com/rusefi/ui/PinoutPane.java)
selects board connector metadata by ECU or offline tune target, verifies
the downloaded archive, and renders connector images and pin tables. It
combines those physical pins with current tune assignments. Selecting a
tune field can highlight its pin; double-clicking an assigned pin can open
the corresponding Tuning field. It listens to the working image, so this
navigation also reflects unburned edits.
See [Console Pinout tab](pinout-tab.md) for the connector data,
cache, and matching rules behind that tab.

The [setup wizard](frontend-app-wizard.md) configures a connected ECU and
burns each completed step with an ECU-backed progress flag. It can launch
automatically when supported steps are incomplete, or from **Launch Wizard**.
The wizard guide covers launch settings, step order, sensor calibration,
output tests, and the standalone VIN prompt used during startup.

Lua Scripting has a separate write path from ordinary tune edits. Its
[`LuaScriptPanel`](../../java_console/ui/src/main/java/com/rusefi/ui/lua/LuaScriptPanel.java)
finds the `luaScript` string field in the active INI. On older layouts it
can read the script from the page-0 image already loaded for Tuning; when
the field is on a secondary page it reads that page directly from the ECU.
Returning to an open Lua tab requests a fresh read on the communication worker.
Clean text updates from the ECU; unsaved edits are preserved. Responses are
accepted only for the active live connection and an unchanged document revision,
so an older read cannot replace text after an edit, acknowledged write or session
change. Offline and tune-review sessions do not trigger ECU reads. Read/write
failures appear in the Lua messages panel.
**Write to ECU** writes the padded script bytes to the field's page in
ECU RAM and sends a Lua reset command so the running VM reloads the script.
That action does not issue a settings burn. This matters when diagnosing
why a script ran immediately but did not survive an ECU power cycle.

## Recording and viewing data logs

The main window's Logging menu owns Start, Stop, Save tune, and View Last
Log. [`BinaryLoggingMenu`](../../java_console/ui/src/main/java/com/rusefi/ui/console/BinaryLoggingMenu.java)
allows a live-connected user to choose an `.mlg` destination and prevents
an unfinished recording from being opened as the last log. Ctrl+S toggles
the available Start or Stop action.

When Save tune is selected, the menu first reads a tune snapshot, saves
a dated `.msq` beside the log, and includes the tune bytes in the binary
log. Recording begins only if the same live connection is still present
after that step: same `BinaryProtocol`, status `CONNECTED`, and its stream
not closed (the status can lag a link that has already closed). If the
link is still up but the tune read failed or its `.msq` could not be
written, recording starts without the tune. If the link is gone, nothing
is recorded. Either outcome is reported with a non-modal warning above
`RecordButton` (headline plus a hint on what to do), never an error
dialog; the technical cause goes to the console log. Turning off Save tune
starts logging without that preparatory tune read.

The tune read shares the single link thread with gauge polling, so on a
slow link it can wait in that queue. While it is pending the logging
button reads "Reading tune…" and the menu's Start becomes Skip Tune and
Start. A click, Ctrl+S or that item records at once without the tune,
while Stop cancels the whole start. If the read is still pending after 3 s
(`RecordButton.SKIP_HINT_MILLIS`), a hint popup above the button offers
"Start without tune". It closes once the read ends or recording starts. Start gives the read 15 s
(`TUNE_READ_TIMEOUT_SECONDS`) before falling back to recording without
it. Skipping, stopping or a timeout interrupts the worker.
`TuneSnapshot.read` then requests no further pages, so the link is free
for the recording after the page in flight.

SensorLogger uses the INI's datalog labels where available and includes
other raw scalar or enum output fields so incomplete INI datalog sections
still produce useful logs. Computed or host-only channels, bit fields,
and strings are excluded from this raw recorder. It acquires a full-output
lease and writes a row only from a complete output snapshot of the current
poll generation. Stop closes the file and releases the lease.

`BinarySensorLog` puts a float `Time` field (seconds since the first row)
ahead of the recorded channels in every profile (`[tag:mlg_time_field]`).
rusEFI Online (msqur, `src/mlg.format.php`) finds fields by normalized
name and refuses a log lacking any of `time`, `rpm`, `clt`, `tps`,
`throttle_pedal_position`, `air_fuel_ratio`, `fuel_target_afr`, `fuel_ve`,
`vehicle_speed`, `etb_duty` or a trigger error counter. The block
timestamps do not count as time there. The Full profile records all of
them; a reduced logging profile is accepted only if it keeps those channels.

When the INI supports [SD profiles](sd_card_logging.md#tuner-logging-profiles-and-sd-fields),
the logging profile editor can apply the highlighted profile to the working
tune through `UIContext.applyTuneEdit`. The tune stores a snapshot, so later
profile edits require applying it again. The laptop recording selection stays
independent. Use **Burn** to save the selection on compatible firmware.

The [`LogViewerHost`](../../java_console/ui/src/main/java/com/rusefi/ui/logview/LogViewerHost.java)
opens `.mlg` and `.msl` files through its button, Ctrl+O, file drop, or
View Last Log. Loading runs in the background. If opening a replacement
log fails, the previous chart remains visible; chart colors, grid, and
cursor settings carry over between logs. The viewer is useful without
opening a live ECU connection.

Host binary logging, the Log Viewer, and the Engine Sniffer are distinct:
the first records regular output-channel samples, the second reads saved
data logs, and the third displays ECU composite events.

## Device maintenance and software updates

Both windows show ECU firmware under one tab title, **ECU Firmware**, and one
card built by
[`EcuFirmwareTab.createCard`](../../java_console/ui/src/main/java/com/rusefi/ui/basic/EcuFirmwareTab.java)
(`[tag:ecu_firmware_card]`): the startup window from `StartupFrame`, the main
window from [`DevicePane`](../../java_console/ui/src/main/java/com/rusefi/DevicePane.java).
Change the card layout there, not in either window. Saved tab selections and
tab orders written under the old titles ("Device", "Update ECU firmware") map
to the new title through `EcuFirmwareTab.currentTitle`. In the main window,
`DevicePane` renders the shared session state and available hardware. Its
[`ProgramSelector`](../../java_console/ui/src/main/java/com/rusefi/maintenance/ProgramSelector.java)
offers firmware actions appropriate to the detected live ECU, DFU device,
or OpenBLT bootloader. The exact flash route depends on the board, bundle,
and connected hardware. Shared
[`FirmwareOperations`](../../java_console/ecu_shared/src/main/java/com/rusefi/maintenance/FirmwareOperations.java)
and related flashers execute those operations. A firmware rollback picker
is available for bundles that provide suitable LTS rollback candidates.

Each window serializes its firmware and tune jobs through a
[`SingleAsyncJobExecutor`](../../java_console/ui/src/main/java/com/rusefi/ui/basic/SingleAsyncJobExecutor.java),
which supplies progress and ensures exclusive job ownership. Before a
startup-window job opens the ECU port, the splash connection is released.
During a main-window firmware job, the session becomes `FLASHING`, the
watchdog is paused, the scanner is suspended, and live tabs are disabled.
When a device is seen only in DFU or OpenBLT, the Console keeps ECU Firmware and
other offline-capable tabs available while avoiding frozen live views.
After the job, scanning and connection recovery resume.

A bootloader round trip can change the serial port name. The Console can
follow the newly visible ECU when the former port has disappeared and the
new hardware snapshot identifies a single candidate. It does not guess
among multiple candidate ECUs. See
[hardware reinitialization and power-cycle behavior](../hardware-reinit-and-power-cycle.md)
for related device transition details.

[`Autoupdate`](../../java_console/autoupdate/src/main/java/com/rusefi/autoupdate/Autoupdate.java)
updates the **rusEFI Tuner** (the Console program) itself. It checks in the
background when enabled; a downloaded replacement JAR is finalized on the next
launch. That path is separate from flashing ECU firmware through the ECU
Firmware tab: the `TunerUpdateButton` (the product name in the title bar),
**Help → About rusEFI Tuner…**, and the main window's **Actions → Update Software**
open the `TunerUpdateWindow`, which holds the update action and auto-update
setting (`[tag:tuner_vs_ecu_update_wording]`).

### Console channel and ECU firmware branch

The Console software channel is independent of the connected ECU's firmware
branch. A development Console stays on its software channel when managing a
Lima or Lima-Dev ECU. Ordinary ECU updates resolve firmware for the live ECU's
board and branch, not the firmware shipped with the Console. Downloads are
isolated from the installed Console and checked against their release metadata
before use. Unknown identities and mismatched artifacts block automatic updates.
The firmware card names the LTS branch when it confirms a newer build or a
current build. A catalog can identify a build by its SHA without publishing
its build date; the missing date does not invalidate that comparison. In the
connected Device tab, the normal firmware check can supply the date from the
downloaded application filename when its release metadata and SHA match the
unique latest catalog build. The archive directory timestamp is not a build date.
If the ECU reports no build SHA, an exact match to the firmware signature in
that build’s bundled INI can also confirm it is current. Matching dates alone
cannot establish that, and a conflicting ECU SHA takes precedence.

A board integration can offer **Upgrade to Lima (stable)** on a connected Kansas
ECU. This is a separate confirmed migration; **Update firmware** on Kansas
still selects Kansas. The board policy checks the source before handoff.
A connected Lima ECU offers separate **Switch to Lima-dev** and
**Switch to dev** actions. A Lima-Dev ECU offers only **Switch to dev**.
All branch switches require a warning confirmation; cancelling does not start
a firmware job. Switching back to Lima or from Dev to Lima-Dev is not offered.
After a successful switch, ordinary updates
follow the newly installed ECU branch. Existing tune backup and migration rules
still apply; review the update report and settings before using the ECU.

The main title bar distinguishes the Console channel from the ECU firmware
label. Two clown-face markers identify a connected Dev or Lima-Dev ECU, not a
development Console installation. Stable Lima and Kansas, disconnected or
offline sessions, and bootloader states do not show those markers.

## Main-window composition and availability

[`ConsoleUI`](../../java_console/ui/src/main/java/com/rusefi/ConsoleUI.java)
assembles the window from panels rather than implementing each feature
inside one class. Gauges, Log Viewer, Messages, Lua Scripting, Engine
Sniffer, Tuning, Pinout, Manage Tunes, Device, OBD Codes, and other
conditional tabs are added according to connection mode, INI, bundle
metadata, and `UiProperties` flags. Tuning and Lua are constructed lazily
unless a saved tab selection needs them immediately. The Console restores
the last selected tab and detached calibration windows.

This has several consequences when reading the source:

- Offline mode exposes tune and other offline-capable work, but no live
  sensor values or ECU commands.
- The ECU Firmware tab (`DevicePane`) changes controls with `CONNECTED`, `FLASHING`, and
  bootloader states. It does not own the link watchdog or hardware scanner.
- Manage Tunes depends on bundle tune-management metadata being available.
- Some tabs are supplied by `ServiceLoader` providers, so they may not be
  found in the central list of built-in tab constructors.
- The Live Data tab line is commented out due to its current breakage; Logs
  Manager is guarded by a false condition; the Online tab is commented out.
  Their source classes are not evidence that those tabs are active.

The menu bar provides file load/save and log opening, ECU and Console
update actions, logging controls, and shortcuts. Window overlays and
status indicators surface connection changes, configuration errors and update
progress; the exit prompt about unburned tune edits is a small window. The main window coordinates
those surfaces; transport state comes from LinkManager and
DeviceSessionManager, while tune and log state comes from their owners.

## Code map and generated inputs

| Gradle project | Main responsibility |
|---|---|
| `:ui` (`java_console/ui`) | Launcher, startup and main Swing windows, tabs, tuning widgets, user actions, maintenance presentation. |
| `:connectivity` (`java_console/connectivity`) | Hardware discovery, connected target, and device session state without Swing dependencies. |
| `:ecu_io` (`java_console/io`) | Transports, LinkManager, binary protocol, INI selection, output polling and publication. |
| `:ecu_shared` (`java_console/ecu_shared`) | Reusable firmware maintenance, host logging, and ECU services. |
| `:inifile` | INI parsing and models used to interpret firmware definitions. |
| `:models` and `:shared_io` | Shared configuration/output models, utilities, and preferences. |
| `:autoupdate` | Console software update checks and staged JAR replacement. |

The [configuration fields](../../firmware/integration/rusefi_config.txt),
[live-data definition](../../firmware/integration/LiveData.yaml), and
[TunerStudio INI template](../../firmware/tunerstudio/tunerstudio.template.ini)
feed the generators in `java_tools/configuration_definition`. They produce
matching C, Java, and INI artifacts. When a field layout or output channel
changes, the firmware and frontend need the regenerated definition together.
The signature selects the right definition; its page sizes and field offsets
determine how the frontend reads and writes ECU bytes.

For an unfamiliar frontend change, these are productive entry points:

| Question | Start at |
|---|---|
| Why is a device absent or misclassified? | `SerialPortScanner` and the hardware probes used by `ProductionConnectivity`. |
| Why does the app reject or fail to decode an ECU? | `BinaryProtocol.connectAndReadConfiguration`, board compatibility, and `RealIniFileProvider`. |
| Why is a live value stale or too slow? | `SensorCentral` demand, `OutputChannelPollPlan`, and the active tab's subscriptions. |
| Why did a tune change disappear or persist? | `TuningToolbarWidget`, the working image baseline, `uploadChangesWithoutBurn`, and `burn`. |
| Why is a tab unavailable while updating? | `DeviceSessionManager` state and `DevicePane` tab gating. |
| Why does a log omit a channel? | `SensorLogger.getOutputChannels` and the INI's raw output-field definitions. |

The [Java Gradle structure review](../java-gradle-structure-review.md)
explains project placement. The
[connectivity and UI testing guide](../java-connectivity-ui-unit-testing.md)
describes test seams and headless Swing constraints.

Build the Console JAR from the repository root with
`./gradlew :ui:shadowJar`; its configured output is
`console/rusefi_console.jar`. Run UI module tests with
`./gradlew :ui:test`.
