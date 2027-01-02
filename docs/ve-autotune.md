# VE Autotune in rusEFI Console

VE Autotune uses wideband oxygen readings to estimate how much fuel each
cell in a volumetric efficiency (VE) table needs to reach the ECU's target.
Use **Preview** to collect evidence without changing the tune. Choose **Live tuning…**
only when you want the Console to adjust VE in ECU RAM during the run.
**Stop live tuning** automatically burns the whole working tune after confirmed live changes.

Open **VE Autotune** with the working tune synchronized to the ECU. Check
**Before you start** for the active tables, wideband readings and limits.
Fix exhaust leaks first. They can make the mixture appear lean.
Save a copy of the original tune. Keep the firmware INI, tune and log from the
same session together for [offline replay](../java_tools/autotune-replay/README.md).

## Choose how to collect corrections

- **Preview** collects samples for preview. **Pause** stops collection. Allow delayed
  readings to settle, then use **Review plan** to inspect proposed changes before
  applying them. Collection alone leaves the tune unchanged.
- **Live tuning…** opens a separate confirmation. Select the banks to change,
  review the limits and choose **Start live tuning**. Unselected banks are
  monitored. Automatic writes require Auto write mode in Tuning. The console attempts to
  save a **Before VE Autotune** restore point. Check for a backup warning.
- **Lean rescue** requires separate consent. It can clear negative long-term
  fuel trim (LTFT) cells and save the trim page independently of VE Burn.
  Restoring VE cannot undo saved trim changes.

The checklist folds after two seconds of readiness. A green cylinder card
requires sustained readings within the target band. An off-target card shows
the rich or lean error. The current RPM and load headings follow the live
cursor. Space cannot trigger a toolbar action. Use Enter on a focused button.

## Live writes

With **Live tuning…**, Tuning uploads changed VE bytes to RAM automatically.
Only one upload runs at a time. Normal corrections are spaced at least one
second apart. High-load additions can go on the next free tick. The Console
checks its copy of RAM after the ECU accepts the upload. It stops live tuning
if confirmation takes more than ten seconds.

The learner skips a reading if reported VE differs from the table lookup
by both more than 2% and more than 0.5 VE. When LTFT is enabled, fuel removal
waits for verified trims so it cannot compound a negative trim. Additions
can proceed while trims are pending.

With **Suspend corrections after VE edits** enabled, the Console resends
one unchanged rear VE cell after five seconds without a rear-table write
to maintain the ECU's 20-second suspension. Corrections can resume after Stop.

## How a reading becomes a proposal

1. The Console matches each wideband reading to the earlier RPM and load
   that produced it. The cursor can move on before that point is judged.
   Display smoothing has no effect on the samples used for learning.
2. The analysis checks each bank's inputs and filters. It skips points outside
   the table and conditions such as fuel cuts that make the reading unreliable.
3. For an accepted point, the Console compares measured lambda with the ECU's
   target and accounts for closed-loop correction, active trims and temperature
   enrichment. A lean reading alone does not determine the VE change.
4. The point contributes to up to four surrounding cells using the ECU's
   interpolation weights. Halfway between two RPM bins on a load row, each
   cell gets half the weight. A hit count alone cannot tell you whether a
   cell has enough evidence.
5. Each cell filters outliers and combines the remaining evidence. Step limits
   bound a single adjustment. Session limits bound cumulative changes from
   the starting tune.

The green cylinder card describes recent operation. **Done** in the **To do**
grid describes the evidence for a particular cell. They can change at different
times.

## Review and apply a preview

Pause collection and keep the data feed connected until the last readings
are judged. Open **Review plan**, select the banks whose ride data you want
to use and inspect the changed cells. If the connection or tune changes,
review the plan again.

**Check both banks when moving long-term fuel trims (LTFT) into VE.**
The ECU reset affects both banks, so a bank excluded from ride corrections
can still have trim-only changes. The Console verifies the trim page before
the move. Stop the engine and enable Auto write. Recovery requires a local
ECU with a USB serial number and a known firmware signature.

Confirm Apply and wait for ECU RAM to match the working tune. For VE-only
edits in manual upload mode, use **Write to ECU** in Tuning. If a trim move
is interrupted, reconnect to the same ECU and review the recovery prompt.
Undo restores VE alone and cannot reverse a trim reset.

## Inspect a cell

Use the arrow keys in the table. Right-click a cell for lock options, or use
**Ctrl+L** to toggle the selected cell's lock when editing is available.
The bank tab and selected cell stay when you edit the tune in Tuning. If the
edit is not in ECU RAM right away, sample collection stops and a message below
the table says so. Press **Preview** to continue once the tune matches ECU RAM.
A locked cell is excluded from automatic corrections. The first column is
the load axis. **Tab** and **Shift+Tab** leave the table.

When two tables share axes and have distinct initials, **Both** shows
one read-only **To do** grid. Each position counts once. R and F indicate
which cylinder still needs work. Select a bank tab to inspect or change locks.
**Ride more** normally requires at least a quarter of the required sample
weight. Previously changed cells and guarded rows can appear sooner.

Hover over a cell for its VE, evidence, limits and reason for waiting.
A locked cell may show the VE that fits its readings. This is an estimate.
A fit labelled **before edit** uses earlier readings. When LTFT is required,
the estimate waits for a verified trim page.
**Details…** lists rejection times by bank. The latest judged sample follows
the wideband delay and can belong to an earlier RPM and load than the cursor.

| What you see | What to check |
| --- | --- |
| No accepted samples | Inspect filter verdicts, RPM, load units and wideband readiness. |
| Waiting for verified LTFT | Check the connection and trim page status. Removal waits for a usable read. |
| Sending VE | Wait for RAM confirmation. A displayed proposal can still be pending. |
| Session limit | Review the measured error, target, sensor readings and tune before deciding whether to continue. |

## Stop, save and restore

Switching tabs keeps live tuning running. **Burn to ECU** lets you save
confirmed edits during a run. **Stop live tuning** waits for the last upload
and automatically burns outstanding live changes, including other pending
edits in the working tune. Check the whole tune before starting and wait for
the ECU to acknowledge Burn before powering off.

Closing the pane or an interruption such as a disconnect ends the run without
an automatic Burn. A replacement link or structural tune change requires a new
review and Start. If the final upload is unconfirmed, compare the working tune
with ECU RAM before proceeding.

After a confirmed Stop, use **Session result → Save CSV** before starting another
run or restoring. Choose a new filename. The report contains every cell of each
selected bank in zero-based storage order. It records RPM, load, starting and
confirmed ending VE, net percentage change, hits, steady seconds and error at
Stop. Blank percentages mean unavailable. Net change includes hand edits.
The CSV is a report. Keep an MSQ for tune recovery.

**Restore starting VE** previews reductions and returns the session baseline
to RAM while accounting for accepted hand edits. If previously moved trims
have returned, review the trim-free Restore prompt. Unverified trim state can
block Restore.

If Apply moves learned trims after Stop, Restore can offer **starting fuel**
for one confirmed move on the same connection. It includes the trims verified
at Start and requires a fresh read showing zero trims after Apply. Negative
trims excluded from the move stay excluded. An intervening hand edit, a second
move, a run with lean rescue enabled or missing proof can make this unavailable.

**Burn to ECU** saves the working tune, including other pending
changes. Check the full tune before confirming.

## Verification

[Offline replay](../java_tools/autotune-replay/README.md) checks analysis
against a fixed tune. The read-only `VeSimulatorTest` checks the firmware
signature and compares preview tables with the simulator's calibration.
Neither verifies physical writes or persistence. See the
[Console implementation notes](AI/console-java-notes.md#ve-autotune) for
session ownership, trim verification and recovery.

### Physical ECU bench checklist

Use a dedicated test ECU on an isolated bench with simulated inputs. Record
the ECU identity, firmware signature, starting MSQ, initial trim pages and
expected writable bank. Keep the original files separate from test results.

- [ ] Connect and read back the calibration. Verify bank order, axes and VE
      against the saved tune. Collect preview samples and verify unchanged RAM.
- [ ] Select one bank. Compare the first confirmed write with an independent
      RAM read. Verify the monitored bank and unrelated bytes are unchanged.
- [ ] Stop and export the CSV. Check the recorded start and stop values against
      the two reads. Confirm the first automatic Burn occurs only on Stop.
- [ ] Test Restore after Stop. Burn separately to persist Restore. Check hand edits and locked cells. Verify the
      restored image by reading RAM again.
- [ ] In a separate run, explicitly Burn a known test change. Wait for completion,
      power cycle the bench ECU and compare the reloaded page with the saved
      image. Verify that automatic tuning did not restart.
- [ ] Replace the connection between runs. Check that the old Restore action
      cannot write to the replacement and that fresh trim data is required.
- [ ] On a trim-capable test configuration, verify main and trim pages separately
      after a restart. Record any recovery prompt and verify that reconnect alone
      does not issue a trim reset.
- [ ] Restore the original bench calibration and verify both pages. Retain the
      readbacks, report and log with the outcome of each check.

A simulator pass leaves these hardware checks open. Record any unexpected
change and stop the test before issuing further writes.
