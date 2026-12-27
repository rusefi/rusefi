package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * [tag:ve_removal_waits_for_since_write] The rule outside live tuning: after Stop, in a pane that has data and no
 * session, and in Apply, a warning-row removal from a cell that keeps data from before its last write waits for the
 * cell's readings since that write to read rich, as it does while live tuning runs. The cell is the one of
 * {@link VeKeptDataRemovalTest#theScreenOffersNoRemovalWhileTheReadingsSinceTheChangeDoNotReadRich}: it read right,
 * got 6 % more fuel, and its readings since read 5 % lean (they do not answer the fuel), while the data it kept,
 * rescaled by the change, ask for fuel out. The owner's default limits.
 */
class VeStoppedRemovalRuleTest {
    private static final boolean METRIC = true;
    private static final int COL = 1;
    private static final double LEAN_SINCE = 1.05;

    /** A pane with the owner's default limits. */
    private static VeAutotuneLivePaneTest.Rig rig(IniFileModel ini) {
        Node settings = new Node();
        VeLimits.DEFAULTS.save(settings);
        VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC), null,
            settings);
        rig.pane.resetConfirm = (parent, text) -> true;
        return rig;
    }

    /** Started and stopped: the session is there and writes no more. */
    private static void startAndStop(VeAutotuneLivePaneTest.Rig rig) {
        rig.frames(frame(METRIC, 2000, 50, 1.0, 1.0), 0.05);
        rig.pane.start.doClick();
        assertTrue(rig.pane.liveActive(), "started");
        rig.pane.start.doClick();
        assertFalse(rig.pane.liveActive(), "stopped");
    }

    /**
     * The cell of {@code row}: right readings, a 6 % richer write, then {@code since} readings 5 % lean. Returns the VE
     * written; {@code working} holds it.
     */
    private static double written(VeAutotune tune, ConfigurationImage working, int row, int since, double[] time) {
        return written(tune, working, row, since, LEAN_SINCE, time);
    }

    /** {@link #written(VeAutotune, ConfigurationImage, int, int, double[])} with readings since {@code lean} lean. */
    private static double written(VeAutotune tune, ConfigurationImage working, int row, int since, double lean,
                                  double[] time) {
        double right = tune.ve.values[row][COL];
        VeKeptDataRemovalTest.feed(tune, row, COL, right, 40, true, time);
        double added = Math.round(right * 1.06 * 10) / 10.0;
        tune.writeVe(working, row, COL, added);
        assertEquals(1, tune.reloadVe(working, time[0]).size());
        VeKeptDataRemovalTest.feed(tune, row, COL, added * lean, since, true, time);
        return added;
    }

    /** Per bank the ECU's trims for the plan: {@code trim} in the rear table's cell {@code row}/{@link #COL}. */
    private static double[][][] trims(VeAutotune rear, int row, double trim) {
        double[][][] trims = new double[2][rear.ve.y.length][rear.ve.x.length];
        trims[rear.trimBank - 1][row][COL] = trim;
        return trims;
    }

    /** The Apply plan after Stop with {@code trim} in the waiting cell: its proposal, the VE planned and the fuel. */
    private static final class Planned {
        final VeCellProposal cell;
        final double planned;
        final double fuelBefore;
        final String what;

        Planned(VeAutotuneLivePaneTest.Rig rig, ConfigurationImage working, int row, double added, double trim,
                boolean fold) {
            List<VeAutotune> tunes = rig.pane.tunesForUnitTest();
            VeAutotune tune = tunes.get(0);
            VeApplyPlan plan = new VeApplyPlan(working, tunes, trims(tune, row, trim), new boolean[]{true, true},
                tune.limits(), fold, VeApplyPlan.FIRMWARE_REMOVE_LIMIT);
            VeApplyPlan.Table table = plan.tables.get(0);
            cell = table.cells[row][COL];
            planned = table.newValues[row][COL];
            fuelBefore = added * (1 + trim);
            what = String.format(Locale.ROOT, "trim %+.0f %%%s: %s new %.3f, trim-only %.3f, planned %.3f, fuel %.3f "
                + "-> %.3f (%+.2f %%), since %.2f, learned %d, refusal %s", trim * 100, fold ? " folded" : "",
                cell.status, cell.newVe, cell.trimOnlyVe, planned, fuelBefore, planned,
                (planned / fuelBefore - 1) * 100, tune.measuredSinceWritePercent(row, COL, trim), table.learned,
                plan.refusal);
        }
    }

    /**
     * REV11H rule-1: the cell's readings since its write (eight, 5 % lean, at trim 0), then a +8 % trim learned after
     * them. Against today's trim the readings read rich; the plan must still hold the removal, as live tuning does,
     * and the cell keeps its fuel through the trim reset.
     */
    @Test
    void aTrimLearnedAfterTheReadingsSinceDoesNotReleaseTheRemoval() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        int row = VeReversionHighLoadTest.HIGH_ROW;
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            startAndStop(rig);
            VeAutotune tune = rig.pane.tunesForUnitTest().get(0);
            ConfigurationImage working = rig.ecu.working.clone();
            double added = written(tune, working, row, 8, new double[]{100});
            Planned p = new Planned(rig, working, row, added, 0.08, false);
            System.out.println("rule-1, 8 since 5 % lean: " + p.what);
            assertTrue(tune.measuredSinceWritePercent(row, COL, 0) > 0, "the readings since read lean: " + p.what);
            assertFalse(p.cell.learned(), p.what);
            assertEquals(p.cell.trimOnlyVe, p.planned, 1e-9, p.what);
            assertEquals(1, p.planned / p.fuelBefore, 0.001, "the cell keeps its fuel: " + p.what);
        });
    }

    /**
     * REV11H rule-2: the plan on the waiting cell (one reading since, too few to judge) with a trim. At +8 % the
     * proposal lies between the VE and the fuel the cell gets now: a removal, held, the fuel kept. At -8 %, and folded
     * at -12 %, it lies above today's fuel: an addition to a lean high-load cell, written.
     */
    @Test
    void theRemovalIsJudgedAgainstTheFuelTheCellGetsNow() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        int row = VeReversionHighLoadTest.HIGH_ROW;
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            startAndStop(rig);
            VeAutotune tune = rig.pane.tunesForUnitTest().get(0);
            ConfigurationImage working = rig.ecu.working.clone();
            double added = written(tune, working, row, 1, new double[]{100});

            Planned richer = new Planned(rig, working, row, added, 0.08, false);
            System.out.println("rule-2: " + richer.what);
            assertTrue(richer.cell.oldVe < richer.cell.trimOnlyVe, richer.what);
            assertFalse(richer.cell.learned(), richer.what);
            assertEquals(richer.cell.trimOnlyVe, richer.planned, 1e-9, richer.what);
            assertEquals(1, richer.planned / richer.fuelBefore, 0.001, "the cell keeps its fuel: " + richer.what);

            for (Object[] c : new Object[][]{{-0.08, false}, {-0.12, true}}) {
                Planned leaner = new Planned(rig, working, row, added, (Double) c[0], (Boolean) c[1]);
                System.out.println("rule-2: " + leaner.what);
                assertTrue(leaner.cell.learned(), leaner.what);
                assertTrue(leaner.planned < leaner.cell.oldVe, "below the VE: " + leaner.what);
                assertTrue(leaner.planned > leaner.cell.trimOnlyVe * 1.01, "an addition: " + leaner.what);
                assertTrue(leaner.planned > leaner.fuelBefore * 1.01, "more fuel: " + leaner.what);
            }
        });
    }

    /**
     * REV11H check, rule-1: readings since 3 % lean at trim 0 (eight of them), and a +8 % trim read into the tune. The
     * plan holds the cell at its trim-only VE, and Apply is not offered: live tuning holds the cell.
     */
    @Test
    void withATrimReadAfterTheReadingsSinceApplyIsNotOffered() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        int row = VeReversionHighLoadTest.HIGH_ROW;
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            startAndStop(rig);
            VeAutotune tune = rig.pane.tunesForUnitTest().get(0);
            ConfigurationImage working = rig.ecu.working.clone();
            double added = written(tune, working, row, 8, 1.03, new double[]{100});
            Planned p = new Planned(rig, working, row, added, 0.08, false);
            tune.setTrims(trims(tune, row, 0.08)[tune.trimBank - 1]);
            String what = p.what + ", ready " + tune.ready() + ", shown " + tune.shownProposal(row, COL).status;
            System.out.println("rule-1 check, 8 since 3 % lean: " + what);
            assertTrue(tune.measuredSinceWritePercent(row, COL, 0) > 0, what);
            assertFalse(p.cell.learned(), what);
            assertEquals(p.cell.trimOnlyVe, p.planned, 1e-9, what);
            assertFalse(tune.ready(), what);
        });
    }

    /** The same cell in a table of its own while live tuning runs, as the screen shows it then. */
    private static final class Live {
        final VeAutotune tune;
        final VeLiveSession session;
        final VeTableCells cells;
        final double now;

        Live(IniFileModel ini, int row, int since) {
            ConfigurationImage working = VeAutotuneTestModel.image(METRIC);
            tune = new VeAutotune(ini, working, ini.getVeAnalyzeMaps().get(0));
            tune.setLimits(VeLimits.DEFAULTS);
            double[] time = {100};
            double right = tune.ve.values[row][COL];
            VeKeptDataRemovalTest.feed(tune, row, COL, right, 40, true, time);
            double added = Math.round(right * 1.06 * 10) / 10.0;
            tune.writeVe(working, row, COL, added);
            assertEquals(1, tune.reloadVe(working, time[0]).size());
            session = new VeLiveSession(Collections.singletonList(tune), new boolean[]{true}, working,
                VeLimits.DEFAULTS);
            VeKeptDataRemovalTest.feed(tune, row, COL, added * LEAN_SINCE, since, true, time);
            now = time[0] - VeAutotune.NOMINAL_FRAME_SECONDS;
            cells = VeTestCells.of(session, VeLimits.DEFAULTS);
        }
    }

    /** What the screen says of the cell. */
    private static String shown(VeTableCells cells, int row) {
        VeTableCells.Source source = cells.source();
        return String.format(Locale.ROOT, "box '%s', status '%s', fill %.2f, sentence '%s', numbers '%s'",
            VeCockpit.detail(source, 0, row, COL, VeTableCells.View.CHANGE),
            VeCockpit.cellStatus(source, 0, row, COL).text,
            VeTableCells.fill(source, 0, row, COL, source.proposal(0, row, COL)), cells.sentence(0, row, COL),
            cells.numbers(0, row, COL));
    }

    /** The "Now:" line's counts of the rear table after Stop: {want a change, done, checking, collecting}. */
    private static int[] nowCounts(String text) {
        Matcher m = Pattern.compile("Rear: (\\d+) wants? a change, (\\d+) done, (\\d+) checking, (\\d+) collecting")
            .matcher(text);
        assertTrue(text.startsWith(VeAutotunePane.NOW) && m.find(), text);
        return new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)),
            Integer.parseInt(m.group(4))};
    }

    /** The sentence up to what the readings since measure: the session's "so far" follows. */
    private static String waitsPart(String sentence) {
        int end = sentence.indexOf(VeTableCells.WAITS_SINCE_WRITE_FEW);
        if (end < 0) {
            end = sentence.indexOf("; they measure ");
        }
        return end < 0 ? sentence : sentence.substring(0, end);
    }

    /**
     * After Stop the box, the status, the tooltip, the mark, the counts and the "Now:" line show the cell exactly as
     * while live tuning runs: being checked, under "checking", and nothing says Start would change it. One reading
     * since the write, too few to judge (2.5 samples: a 0.1 s reading at high load counts the time it covers,
     * [tag:ve_high_load_real_time]); from two on the cell no longer offers a removal.
     */
    @Test
    void afterStopAWaitingRemovalShowsAsWhileLiveTuningRuns() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        int row = VeReversionHighLoadTest.HIGH_ROW;
        for (int since : new int[]{1}) {
            Live live = new Live(ini, row, since);
            VeCellProposal liveCell = live.session.proposal(0, row, COL);
            assertTrue(liveCell.newVe < liveCell.oldVe, "kept data take fuel out");
            assertFalse(live.session.due(0, row, COL, live.now), "live tuning holds the removal");
            String liveShown = shown(live.cells, row);
            SwingUtilities.invokeAndWait(() -> {
                VeAutotuneLivePaneTest.Rig rig = rig(ini);
                startAndStop(rig);
                VeAutotune tune = rig.pane.tunesForUnitTest().get(0);
                assertTrue(tune.guardedRows(tune.limits())[row], "90 kPa is a warning row");
                ConfigurationImage working = rig.ecu.working.clone();
                written(tune, working, row, since, new double[]{100});
                VeTableCells cells = rig.pane.tableView.cells();
                VeTableCells.Source source = cells.source();
                String stoppedShown = shown(cells, row);
                String now = rig.pane.sessionText();
                String what = "since " + since + ": live " + liveShown + "; stopped " + stoppedShown + "; " + now;
                System.out.println(what);
                String box = VeCockpit.detail(source, 0, row, COL, VeTableCells.View.CHANGE);
                assertEquals(VeCockpit.detail(live.cells.source(), 0, row, COL, VeTableCells.View.CHANGE), box, what);
                assertTrue(box.equals(VeCockpit.CHECKING) || box.startsWith(VeCockpit.MEASURED), what);
                String status = VeCockpit.cellStatus(source, 0, row, COL).text;
                assertEquals(VeCockpit.cellStatus(live.cells.source(), 0, row, COL).text, status, what);
                assertFalse(status.equals(VeCockpit.CHANGING_WITH_START), what);
                assertEquals(0, VeTableCells.fill(source, 0, row, COL, source.proposal(0, row, COL)), 1e-12, what);
                String sentence = cells.sentence(0, row, COL);
                assertEquals(waitsPart(live.cells.sentence(0, row, COL)), waitsPart(sentence), what);
                assertFalse(sentence.contains("Start would") || sentence.contains("takes out"), what);
                assertFalse(cells.numbers(0, row, COL).contains("Start would"), what);
                int[] counts = nowCounts(now);
                assertEquals(0, counts[0], "no cell wants a change: " + what);
                assertEquals(1, counts[2], "the cell is counted under checking: " + what);
            });
        }
    }

    /** In a pane that has data and no session the cell shows as being checked too: Apply would not change it. */
    @Test
    void withoutASessionAWaitingRemovalShowsAsChecking() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        int row = VeReversionHighLoadTest.HIGH_ROW;
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            VeAutotune tune = rig.pane.tunesForUnitTest().get(0);
            ConfigurationImage working = rig.ecu.working.clone();
            written(tune, working, row, 1, new double[]{100});
            VeTableCells cells = rig.pane.tableView.cells();
            VeTableCells.Source source = cells.source();
            String now = rig.pane.sessionText();
            String what = shown(cells, row) + "; " + now;
            System.out.println("no session: " + what);
            String box = VeCockpit.detail(source, 0, row, COL, VeTableCells.View.CHANGE);
            assertTrue(box.equals(VeCockpit.CHECKING) || box.startsWith(VeCockpit.MEASURED), what);
            String status = VeCockpit.cellStatus(source, 0, row, COL).text;
            assertFalse(status.equals(VeCockpit.CHANGING_WITH_APPLY), what);
            assertEquals(VeCockpit.COLLECTING, status, what);
            assertFalse(cells.sentence(0, row, COL).contains("Apply"), what);
            assertTrue(now.contains("Rear: 0 would change"), what);
        });
    }

    /** Apply after Stop in that state: the plan holds no change for the cell; it keeps its VE. */
    @Test
    void applyAfterStopTakesNoWaitingRemovalOut() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        int row = VeReversionHighLoadTest.HIGH_ROW;
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            startAndStop(rig);
            List<VeAutotune> tunes = rig.pane.tunesForUnitTest();
            VeAutotune tune = tunes.get(0);
            ConfigurationImage working = rig.ecu.working.clone();
            double added = written(tune, working, row, 1, new double[]{100});
            VeApplyPlan plan = new VeApplyPlan(working, tunes, null, new boolean[]{true, true}, tune.limits());
            VeApplyPlan.Table table = plan.tables.get(0);
            VeCellProposal cell = table.cells[row][COL];
            String what = String.format(Locale.ROOT, "%s new %.2f, planned %.2f, learned %d", cell.status, cell.newVe,
                table.newValues[row][COL], table.learned);
            System.out.println("apply after Stop: " + what);
            assertFalse(cell.learned(), what);
            assertEquals(added, table.newValues[row][COL], 1e-9, what);
            assertEquals(0, table.learned, what);
            assertFalse(plan.learnsAnything(), what);
        });
    }

    /**
     * Below the warning rows (70 kPa) nothing changes after Stop: the rich kept data ask for fuel out, the box says
     * "Wants -x %", and Apply takes it out.
     */
    @Test
    void belowTheWarningRowsAfterStopTheRemovalIsShownAndApplied() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        int row = 2;
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            startAndStop(rig);
            List<VeAutotune> tunes = rig.pane.tunesForUnitTest();
            VeAutotune tune = tunes.get(0);
            assertFalse(tune.guardedRows(tune.limits())[row], "70 kPa is below the warning rows");
            ConfigurationImage working = rig.ecu.working.clone();
            double added = written(tune, working, row, 1, new double[]{100});
            VeTableCells cells = rig.pane.tableView.cells();
            String what = shown(cells, row) + "; " + rig.pane.sessionText();
            System.out.println("70 kPa after Stop: " + what);
            assertTrue(VeCockpit.detail(cells.source(), 0, row, COL, VeTableCells.View.CHANGE).startsWith("Wants -"),
                what);
            assertEquals(VeCockpit.CHANGING_WITH_START, VeCockpit.cellStatus(cells.source(), 0, row, COL).text, what);
            assertEquals(1, nowCounts(rig.pane.sessionText())[0], what);
            VeApplyPlan plan = new VeApplyPlan(working, tunes, null, new boolean[]{true, true}, tune.limits());
            VeApplyPlan.Table table = plan.tables.get(0);
            assertTrue(table.cells[row][COL].learned(), what);
            assertTrue(table.newValues[row][COL] < added, what);
        });
    }

    /**
     * FIX11H "Worse": Apply is offered exactly when its plan holds a change. A preview that found nothing to change, then
     * the waiting cell as its only change: no table is ready, the Apply plan learns nothing, and Apply says there is
     * nothing to change yet. The 70 kPa cell, whose removal does not wait, is ready and Apply is offered.
     */
    @Test
    void applyIsOfferedOnlyWhereItsPlanHoldsAChange() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        for (int row : new int[]{VeReversionHighLoadTest.HIGH_ROW, 2}) {
            SwingUtilities.invokeAndWait(() -> {
                VeAutotuneLivePaneTest.Rig rig = rig(ini);
                // A preview on target elsewhere: data, nothing to change.
                java.util.Map<String, Double> onTarget = frame(METRIC, 3000, 30, 1.0, 1.0);
                VeAutotuneTestModel.collect(rig.pane, onTarget, VeAutotuneTestModel.FULL_FRAMES);
                rig.pane.collect.setSelected(false);
                for (int i = 0; i < 10; i++) {
                    rig.pane.showFrame(onTarget);
                }
                List<VeAutotune> tunes = rig.pane.tunesForUnitTest();
                boolean nothingYet = tunes.stream().noneMatch(VeAutotune::ready);
                ConfigurationImage working = rig.ecu.working.clone();
                written(tunes.get(0), working, row, 1, new double[]{100});
                rig.pane.refresh();
                VeApplyPlan plan = new VeApplyPlan(working, tunes, null, new boolean[]{true, true},
                    tunes.get(0).limits());
                boolean ready = tunes.stream().anyMatch(VeAutotune::ready);
                String why = rig.pane.applyBlocked();
                String what = (int) VeAutotuneTestModel.LOAD_BINS_KPA[row] + " kPa: ready " + ready + ", plan learns "
                    + plan.learnedCells() + ", Apply " + (why == null ? "offered" : "'" + why + "'") + "; "
                    + shown(rig.pane.tableView.cells(), row);
                System.out.println("apply offered: " + what);
                assertTrue(nothingYet, "the preview alone changes nothing: " + what);
                assertEquals(plan.learnsAnything(), ready, what);
                // The button is enabled exactly where this is null (updateApply).
                assertEquals(plan.learnsAnything(), why == null, what);
                if (row == VeReversionHighLoadTest.HIGH_ROW) {
                    assertFalse(plan.learnsAnything(), what);
                    assertEquals("No cell has enough data to change yet. Go on with the preview.", why, what);
                    assertTrue(rig.pane.sessionText().contains("Rear: 0 would change"), what);
                } else {
                    assertTrue(plan.learnsAnything(), what);
                }
            });
        }
    }

    /**
     * FIX11H audit: where the stopped session took no more fuel out of the table, after Stop the screen shows the
     * waiting cell as the Apply plan holds it: being checked, no change, nothing says Start would change it.
     */
    @Test
    void afterStopWhereTheSessionTookNoFuelOutTheScreenShowsTheCellAsThePlanHoldsIt() throws Exception,
        IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        int row = VeReversionHighLoadTest.HIGH_ROW;
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            startAndStop(rig);
            rig.pane.writer.session.stopTakingOut(0, VeAutotunePane.TRIMS_CHANGED, VeAutotunePane.TRIMS_CHANGED_ADVICE);
            assertTrue(rig.pane.writer.session.removalStop(0) != null);
            List<VeAutotune> tunes = rig.pane.tunesForUnitTest();
            VeAutotune tune = tunes.get(0);
            ConfigurationImage working = rig.ecu.working.clone();
            double added = written(tune, working, row, 1, new double[]{100});
            VeApplyPlan plan = new VeApplyPlan(working, tunes, null, new boolean[]{true, true}, tune.limits());
            VeCellProposal planned = plan.tables.get(0).cells[row][COL];
            VeTableCells cells = rig.pane.tableView.cells();
            VeTableCells.Source source = cells.source();
            VeCellProposal shownCell = source.proposal(0, row, COL);
            String what = shown(cells, row) + "; plan " + planned.status + " new " + planned.newVe + " learned "
                + planned.learned() + "; shown " + shownCell.status + " new " + shownCell.newVe + "; "
                + rig.pane.sessionText();
            System.out.println("removal stopped, after Stop: " + what);
            assertFalse(planned.learned(), what);
            assertEquals(added, plan.tables.get(0).newValues[row][COL], 1e-9, what);
            assertEquals(planned.status, shownCell.status, what);
            assertEquals(planned.checking, shownCell.checking, what);
            assertEquals(planned.newVe, shownCell.newVe, 1e-9, what);
            String box = VeCockpit.detail(source, 0, row, COL, VeTableCells.View.CHANGE);
            assertTrue(box.equals(VeCockpit.CHECKING) || box.startsWith(VeCockpit.MEASURED), what);
            assertFalse(VeCockpit.cellStatus(source, 0, row, COL).text.equals(VeCockpit.CHANGING_WITH_START), what);
            assertFalse(cells.sentence(0, row, COL).contains("Start would"), what);
            assertFalse(cells.numbers(0, row, COL).contains("after Start"), what);
            assertEquals(0, nowCounts(rig.pane.sessionText())[0], what);
        });
    }

    /**
     * Arrival runs of {@link VeKeptDataRemovalTest} at 25 readings a second, readings that answer the fuel: per row
     * (70 and 90 kPa), 10 % rich and 5 % lean, three seeds, stopped after each of these seconds of the hold.
     */
    private static final int[] ROWS = {2, 3};
    private static final double[][] SIZES = {{0, 0.10}, {1, 0.05}};
    private static final long[] SEEDS = {894001, 894004, 893001};
    private static final double[] HOLDS = {1, 2, 3, 5, 8, 12, 20};

    /**
     * The Apply plans after Stop of these sessions, in which no cell's removal waits for its readings since a write,
     * recorded on the tree before the rule held outside live tuning: every cell's status, offer and planned VE. At
     * 90 kPa a reading of these 25-a-second runs that covers more than 0.04 s counts the time it covers
     * ([tag:ve_high_load_real_time]): the 5 % lean run of seed 893001 stopped after 8 s plans no cell.
     */
    static final int PLAN_DIGEST = -1627977395;

    /** A guard: where no cell waits, the Apply plan after Stop is what it was before the rule held in Apply. */
    @Test
    void whereNoCellWaitsTheApplyPlanAfterStopIsUnchanged() throws IniParsingException {
        StringBuilder text = new StringBuilder();
        int[] digest = {17};
        int learned = 0;
        for (int row : ROWS) {
            for (double[] size : SIZES) {
                for (long seed : SEEDS) {
                    for (double hold : HOLDS) {
                        learned += plan(row, size[0] > 0, size[1], seed, hold, digest, text);
                    }
                }
            }
        }
        System.out.println("plan digest " + digest[0] + ", learned " + learned + text);
        assertTrue(learned > 0, text::toString);
        assertEquals(PLAN_DIGEST, digest[0], text::toString);
    }

    /**
     * One arrival, stopped after {@code hold} s of it, and the Apply plan then, folded into {@code digest}; no cell of it
     * waits. Returns the cells the plan changes.
     */
    private static int plan(int row, boolean lean, double size, long seed, double hold, int[] digest,
                            StringBuilder text) throws IniParsingException {
        VeKeptDataRemovalTest.Run run = VeKeptDataRemovalTest.arrive(25, row, lean, size, seed, false, hold);
        VeLiveDyno dyno = run.dyno;
        dyno.writer.stop("Stop.");
        VeApplyPlan plan = new VeApplyPlan(dyno.ecu.working, dyno.tunes, null, new boolean[]{true, true},
            dyno.limits);
        int waiting = 0;
        int written = 0;
        int learned = 0;
        for (int t = 0; t < plan.tables.size(); t++) {
            VeAutotune tune = dyno.tunes.get(t);
            VeApplyPlan.Table table = plan.tables.get(t);
            for (int y = 0; y < table.cells.length; y++) {
                for (int x = 0; x < table.cells[y].length; x++) {
                    VeCellProposal cell = table.cells[y][x];
                    written += tune.stats.keepsWrittenData(y, x) ? 1 : 0;
                    // The rule, as live tuning has it, on the plan's proposal of the cell.
                    if (cell.learned() && cell.newVe < cell.trimOnlyVe && tune.guardedRows(dyno.limits)[y]
                            && tune.stats.keepsWrittenData(y, x)
                            && !(tune.measuredSinceWritePercent(y, x, cell.trim) < 0)) {
                        waiting++;
                    }
                    digest[0] = 31 * digest[0] + cell.status.ordinal();
                    digest[0] = 31 * digest[0] + Double.hashCode(cell.newVe);
                    digest[0] = 31 * digest[0] + Double.hashCode(table.newValues[y][x]);
                }
            }
            digest[0] = 31 * digest[0] + table.learned;
            learned += table.learned;
        }
        text.append(String.format(Locale.ROOT, "%n%d kPa %s %.0f %% %d, %.0f s: written cells %d, waiting %d, "
            + "learned %d/%d", (int) VeAutotuneTestModel.LOAD_BINS_KPA[row], lean ? "lean" : "rich", size * 100, seed,
            hold, written, waiting, plan.tables.get(0).learned, plan.tables.get(1).learned));
        assertEquals(0, waiting, text::toString);
        return learned;
    }
}
