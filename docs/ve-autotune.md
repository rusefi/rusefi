# VE Autotune in rusEFI Console

Open **VE Autotune** with the working tune synchronized to the ECU. Check
**Before you start** for the active tables, wideband readings and limits.
Save a copy of the original tune. Keep the firmware INI, tune and log from the
same session together for [offline replay](../java_tools/autotune-replay/README.md).

## Choose how to collect corrections

- **Start** collects samples for preview. **Pause** stops collection. Allow delayed
  readings to settle, then use **Review plan** to inspect proposed changes before
  applying them. Collection alone leaves the tune unchanged.
- **Live tuning…** opens a separate confirmation. Select the banks to change,
  review the limits and choose **Start live tuning**. Unselected banks are
  monitored. Automatic writes require Auto write mode. The console attempts to
  save a **Before VE Autotune** restore point. Check for a backup warning.
- **Lean rescue** requires separate consent. It can clear negative long-term
  fuel trim (LTFT) cells and save the trim page independently of VE Burn.
  Restoring VE cannot undo saved trim changes.

The checklist folds after two seconds of readiness. A green cylinder card
requires sustained readings within the target band. An off-target card shows
the rich or lean error. The current RPM and load headings follow the live
cursor. Space cannot trigger a toolbar action. Use Enter on a focused button.

## Inspect a cell

Use the arrow keys in the table. Right-click a cell for lock options, or use
**Ctrl+L** to toggle the selected cell's lock when editing is available.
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

**Stop live tuning** ends automatic writes. Hiding the tab also stops live
tuning. A replacement link or structural tune change requires a new review and
Start. If the final upload is unconfirmed, compare the working tune with ECU
RAM before proceeding.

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
Undo in Tuning restores VE alone and cannot undo the LTFT reset.

**Burn to ECU** saves the working tune, including other pending
changes. Check the full tune before confirming.

## Physical ECU bench checklist

Use a dedicated test ECU on an isolated bench with simulated inputs. Record
the ECU identity, firmware signature, starting MSQ, initial trim pages and
expected writable bank. Keep the original files separate from test results.

- [ ] Connect and read back the calibration. Verify bank order, axes and VE
      against the saved tune. Collect preview samples and verify unchanged RAM.
- [ ] Select one bank. Compare the first confirmed write with an independent
      RAM read. Verify the monitored bank and unrelated bytes are unchanged.
- [ ] Stop and export the CSV. Check the recorded start and stop values against
      the two reads. Confirm no automatic Burn occurred.
- [ ] Test Restore before Burn. Check hand edits and locked cells. Verify the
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
