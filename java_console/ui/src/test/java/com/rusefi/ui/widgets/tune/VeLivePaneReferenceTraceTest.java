package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.autotune.AutotuneSession;
import com.rusefi.autotune.TableRebin;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.ini.reader.IniParsingException;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Map;
import java.util.Random;

import static com.rusefi.autotune.AutotuneTestModel.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Drives the Swing pane against a simulated link to compare live edits with reference traces and exercise Stop,
 * Restore and connection changes.
 */
class VeLivePaneReferenceTraceTest {
    private static void onLink(UIContext context, Runnable task) {
        try {
            context.getLinkManager().submit(task).get(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }

    private static BinaryProtocol connect(Ride ride, VeBurnWireTest.Wire wire) {
        BinaryProtocol link = new BinaryProtocol(ride.context.getLinkManager(), wire) {
            @Override
            public boolean isSinglePageController() {
                return false;
            }
        };
        link.setIniFileForUnitTest(ride.context.iniFileState.getIniFileModel());
        ride.context.getLinkManager().setBinaryProtocolForTests(link);
        onLink(ride.context, () -> link.setConfigurationImage(new ConfigurationImage(
            link.readFromPage(0, 0, wire.ram.length), ByteOrder.LITTLE_ENDIAN)));
        ride.ram = link.getControllerConfiguration();
        ride.context.fireConfigImageChanged(ride.ram);
        ride.pane.refresh();
        return link;
    }

    private static void pump(Ride ride, int ticks, double rpm, double load) throws Exception {
        for (int i = 0; i < ticks; i++) {
            SwingUtilities.invokeAndWait(() -> ride.tick(rpm, load));
            onLink(ride.context, () -> {});
        }
        SwingUtilities.invokeAndWait(() -> {});
    }

    private static Ride trimmedRide(int band, double rear, double front) throws Exception, IniParsingException {
        Ride[] holder = new Ride[1];
        IniFileModel model = ini();
        SwingUtilities.invokeAndWait(() -> {
            Ride r = new Ride(model, ltftCorrecting(shapedVe(image(true))));
            holder[0] = r;
            r.rearTrim = rear;
            r.frontTrim = front;
            r.pane.limits.band.setText(Integer.toString(band));
            r.pane.limits.use.doClick(0);
        });
        return holder[0];
    }

    @Test
    void stopWaitsForLastRamUploadBeforeBurn() throws Exception, IniParsingException {
        ride(r -> {
            r.pauseAtEdit = true;
            r.begin();
            assertTrue(r.editedAt > 0);
            assertSame(r.start, r.ram);
            r.pane.runLive.doClick(0);
            assertEquals(0, r.burns);
            r.ram = r.context.getCurrentConfigurationImage();
            r.pane.refresh();
            assertTrue(r.pane.burn.liveDue());
            assertEquals(1, r.burns);
            r.context.publishTuneBurn(r.ram, true);
            r.pane.refresh();
            assertFalse(r.pane.burn.liveDue());
            assertEquals(1, r.burns);
        });
    }

    @Test
    void manualBurnDuringLiveRunDoesNotRepeatOnStop() throws Exception, IniParsingException {
        ride(r -> {
            boolean[] busy = {false};
            r.context.setTuneBurner(failure -> {
                r.burns++;
                busy[0] = true;
            }, () -> busy[0], () -> true);
            r.begin();
            r.onTarget = true;
            r.hold(2000, 50, 3);
            assertEquals(0, r.burns);
            assertTrue(r.pane.burn.button.isEnabled());
            r.pane.burn.confirm(r.ecu, r.ram);
            r.tick(2000, 50);
            assertEquals("Stop live tuning", r.pane.runLive.getText());
            assertEquals(1, r.burns);
            busy[0] = false;
            r.context.publishTuneBurn(r.ram, true);
            r.pane.runLive.doClick(0);
            assertFalse(r.pane.burn.liveDue());
            assertEquals(1, r.burns);
        });
    }

    @Test
    void noBurnForUnchangedRunOrClosedPane() throws Exception, IniParsingException {
        ride(r -> {
            r.onTarget = true;
            r.begin();
            r.pane.runLive.doClick(0);
            assertEquals(0, r.burns);
        });
        ride(r -> {
            r.begin();
            r.hold(2000, 50, 4);
            assertTrue(r.editedAt > 0);
            r.pane.pauseFeed();
            assertEquals(0, r.burns);
        });
    }

    @Test
    void lockedFitAfterAnEditIsLabelledAndNeverReusedAsData() throws Exception, IniParsingException {
        ride(r -> {
            r.pane.collect.setSelected(true);
            r.pane.session.setLocked(0, 1, 1, true);
            r.hold(2000, 50, 5);
            AutotuneSession session = r.pane.session;
            double fit = session.snapshot().tables.get(0).cell(1, 1).lockedFitVe;
            ConfigurationImage edit = r.ram.clone();
            ByteBuffer.wrap(edit.getContent()).order(ByteOrder.LITTLE_ENDIAN).putShort(30, (short) 510);
            assertTrue(session.acceptEdit(r.ram, edit));
            AutotuneSession.Cell cell = session.snapshot().tables.get(0).cell(1, 1);
            assertEquals(fit, cell.lockedFitVe);
            assertTrue(VeCellExplanation.reason(cell, false).contains("before edit"));
            assertEquals(0, cell.hits);
            session.setLocked(0, 1, 1, false);
            session.setLocked(0, 1, 1, true);
            assertTrue(Double.isNaN(session.snapshot().tables.get(0).cell(1, 1).lockedFitVe));
        });
    }

    @Test
    void lockedFitWaitsForRequiredTrimPage() throws Exception, IniParsingException {
        ride(ltftCorrecting(shapedVe(image(true))), r -> {
            r.pane.collect.setSelected(true);
            r.pane.session.setLocked(0, 1, 1, true);
            r.hold(2000, 50, 5);
            AutotuneSession.Cell cell = r.pane.session.snapshot().tables.get(0).cell(1, 1);
            assertTrue(cell.hits > 0);
            assertTrue(Double.isNaN(cell.lockedFitVe));
        });
    }

    @Test
    void restoreFuelAfterConfirmedApply(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
            throws Exception, IniParsingException {
        Ride r = trimmedRide(3, .08, .08);
        try {
            com.rusefi.io.serial.SerialIoStream stream = mock(com.rusefi.io.serial.SerialIoStream.class);
            when(stream.getUsbSerialNumber()).thenReturn("restore-after-apply");
            when(r.ecu.getStream()).thenReturn(stream);
            r.pane.recoveryDirectory = directory;
            java.util.concurrent.atomic.AtomicBoolean cleared = new java.util.concurrent.atomic.AtomicBoolean();
            when(r.ecu.readFromPage(anyInt(), anyInt(), anyInt())).thenAnswer(call -> {
                double trim = cleared.get() ? 0 : .08;
                return ltftPage(trims(trim), trims(trim));
            });
            when(r.ecu.executeCommand('Z', new byte[]{0, 22, 0, 30}, "cmd_ltft_reset")).thenAnswer(call -> {
                cleared.set(true);
                return new byte[]{(byte) com.rusefi.config.generated.Integration.TS_RESPONSE_OK};
            });
            pump(r, 20, 2000, 50);
            SwingUtilities.invokeAndWait(() -> r.pane.startLive(r.pane.session, new boolean[]{true, true}));
            pump(r, 55, 2000, 50);
            SwingUtilities.invokeAndWait(() -> r.pane.runLive.doClick(0));
            pump(r, 10, 3000, 50);
            SwingUtilities.invokeAndWait(() -> r.pane.collect.doClick(0));
            pump(r, 50, 3000, 50);
            SwingUtilities.invokeAndWait(() -> r.pane.collect.doClick(0));
            pump(r, 20, 0, 50);
            SwingUtilities.invokeAndWait(() -> {
                assertNotNull(r.pane.previousRun);
                boolean[] both = {true, true};
                com.rusefi.autotune.ApplyReview plan = r.pane.session.selectedReview(both);
                assertNull(plan.refusal);
                assertNull(r.pane.applyProblem(r.pane.session, plan));
                r.pane.apply(r.pane.session, plan, both);
            });
            for (int i = 0; i < 15; i++) {
                pump(r, 1, 0, 50);
                SwingUtilities.invokeAndWait(r.pane::pollApply);
            }
            assertTrue(cleared.get());
            r.rearTrim = r.frontTrim = 0;
            pump(r, 20, 0, 50);
            SwingUtilities.invokeAndWait(() -> {
                assertTrue(r.pane.restore.isEnabled());
                r.pane.restoreStart(r.pane.previousRun, message -> message.contains("starting fuel"));
            });
            pump(r, 10, 0, 50);
            assertEquals(54, Ride.ve(r.ram, 0, 2000, 50), .01);
            assertEquals(64.8, Ride.ve(r.ram, 1, 2000, 50), .01);
            assertEquals(1, r.burns);
        } finally {
            SwingUtilities.invokeAndWait(r.pane::pauseFeed);
        }
    }

    @Test
    void stopKeepsDoneWithEightPercentLearnedTrim() throws Exception, IniParsingException {
        Ride r = trimmedRide(3, .08, .08);
        try {
            r.onTarget = true;
            when(r.ecu.readFromPage(anyInt(), anyInt(), anyInt())).thenReturn(ltftPage(trims(.08), trims(.08)));
            pump(r, 18, 2000, 50);
            SwingUtilities.invokeAndWait(() -> r.pane.startLive(r.pane.session, new boolean[]{true, true}));
            pump(r, 45, 2000, 50);
            SwingUtilities.invokeAndWait(() -> {
                VeCellGrid grid = (VeCellGrid) VeAutotuneTest.grid(r.pane, 0).getModel();
                assertEquals(1, grid.view.counts[0]);
                r.pane.runLive.doClick(0);
            });
            pump(r, 10, 2000, 50);
            SwingUtilities.invokeAndWait(() -> {
                VeCellGrid grid = (VeCellGrid) VeAutotuneTest.grid(r.pane, 0).getModel();
                assertNotNull(grid.view.stopped);
                assertEquals(1, grid.view.counts[0]);
                assertEquals(0, grid.tune.cell(1, 1).hits);
            });
        } finally {
            SwingUtilities.invokeAndWait(r.pane::pauseFeed);
        }
    }

    @Test
    void typedBackAfterStopUsesCurrentRamWithoutRevivingRestore() throws Exception, IniParsingException {
        ride(r -> {
            r.begin();
            r.pane.runLive.doClick(0);
            r.hold(2000, 50, 1);
            ConfigurationImage end = r.ram.clone();
            double written = Ride.ve(end, 0, 2000, 50);
            assertTrue(written > 50);
            assertNotNull(r.pane.previousRun);
            for (double edit : new double[]{60, written}) {
                r.ram = end.clone();
                ByteBuffer.wrap(r.ram.getContent()).order(ByteOrder.LITTLE_ENDIAN).putShort(30, (short) Math.round(10 * edit));
                r.context.fireConfigImageChanged(r.ram);
                r.hold(2000, 50, 1);
                assertNull(r.pane.previousRun);
                assertNull(r.pane.memory.at("veTable", 1, 1, edit));
                assertEquals(edit, r.pane.session.snapshot().tables.get(0).cell(1, 1).proposal.oldVe, .01);
            }
            r.onTarget = true;
            r.pane.startLive(r.pane.session, new boolean[]{true, true});
            r.hold(2000, 50, 3);
            assertEquals(written, Ride.ve(r.ram, 0, 2000, 50), .01);
        });
    }

    @Test
    void bothShowsEachPositionOnceWithoutCreatingAWritableBank() throws Exception, IniParsingException {
        ride(r -> {
            r.pane.collect.setSelected(true);
            r.hold(2000, 50, 5);
            VeJointGrid joint = r.pane.joint;
            assertNotNull(joint);
            r.pane.tables.setSelectedComponent(joint.panel);
            assertEquals(2, r.pane.session.snapshot().tables.size());
            assertEquals(joint.getRowCount() * (joint.getColumnCount() - 1), java.util.Arrays.stream(joint.counts).sum());
            assertEquals("R F", joint.getValueAt(joint.getRowCount() - 2, 2));
            assertFalse(joint.grid.isCellEditable(0, 1));
            assertEquals(0, joint.targetBank());
            r.pane.session.setLocked(0, 1, 1, true);
            r.hold(2000, 50, 2);
            assertEquals("F", joint.getValueAt(joint.getRowCount() - 2, 2));
            assertEquals(1, joint.targetBank());
            int row = joint.getRowCount() - 2;
            String name = joint.grid.prepareRenderer(joint.grid.getCellRenderer(row, 2), row, 2)
                .getAccessibleContext().getAccessibleName();
            assertTrue(name.contains("Front needs work"), name);
        });
    }

    @Test
    void barelyBrushedCellIsNotARideMoreRequest() throws Exception, IniParsingException {
        ride(r -> {
            r.onTarget = true;
            r.pane.collect.setSelected(true);
            AutotuneSession.Cell brushed;
            do {
                r.tick(2000, 50);
                brushed = r.pane.session.snapshot().tables.get(0).cell(1, 1);
            } while (brushed.proposal.weight <= 0 && r.millis < 5000);
            assertTrue(brushed.proposal.weight > 0);
            assertFalse(VeCellNeed.enough(brushed));
            assertEquals(VeCellNeed.NONE, VeCellNeed.of(brushed, false, false, false));
            VeCellGrid grid = (VeCellGrid) VeAutotuneTest.grid(r.pane, 0).getModel();
            assertEquals(VeCellNeed.Look.NO_DATA, grid.view.look(brushed));
            r.pane.memory.wrote(grid.tune.name, 1, 1, brushed.proposal.oldVe, System.currentTimeMillis());
            assertEquals(VeCellNeed.Look.RIDE_MORE, grid.view.look(brushed));
        });
    }

    @Test
    void runningAxesClearOnStaleData() throws Exception, IniParsingException {
        ride(r -> {
            r.hold(2000, 50, 3);
            javax.swing.JTable grid = VeAutotuneTest.grid(r.pane, 0);
            VeCellGrid model = (VeCellGrid) grid.getModel();
            int row = grid.getRowCount() - 2;
            javax.swing.table.TableCellRenderer header = grid.getTableHeader().getDefaultRenderer();
            for (boolean fresh : new boolean[]{true, false}) {
                model.update(model.tune, fresh);
                assertEquals(fresh, grid.prepareRenderer(grid.getCellRenderer(row, 0), row, 0)
                    .getAccessibleContext().getAccessibleName().contains("current"));
                assertEquals(fresh, header.getTableCellRendererComponent(grid, "2000", false, false, -1, 2)
                    .getAccessibleContext().getAccessibleName().contains("current"));
            }
        });
    }

    @Test
    void lockedFitIsAdviceOnly() throws Exception, IniParsingException {
        ride(r -> {
            r.pane.collect.setSelected(true);
            r.hold(2000, 50, 1);
            r.pane.session.setLocked(0, 1, 1, true);
            r.hold(2000, 50, 5);
            AutotuneSession.Cell cell = r.pane.session.snapshot().tables.get(0).cell(1, 1);
            assertTrue(cell.lockedFitVe > cell.proposal.oldVe, cell.proposal.status + " " + cell.hits + " " + cell.lockedErrorPercent);
            assertTrue(VeCellExplanation.reason(cell, false).contains("fits"));
            assertEquals(cell.proposal.oldVe, cell.proposal.newVe);
        });
    }

    @Test
    void greenRequiresSustainedOnTargetReadings() throws Exception, IniParsingException {
        ride(r -> {
            r.hold(2000, 50, 5);
            VeCellGrid rear = (VeCellGrid) VeAutotuneTest.grid(r.pane, 0).getModel();
            VeCellGrid front = (VeCellGrid) VeAutotuneTest.grid(r.pane, 1).getModel();
            assertEquals(VeStatus.Level.OFF_TARGET, rear.view.line.level);
            assertTrue(rear.view.line.text.contains("lean"), rear.view.line.text);
            assertTrue(front.view.line.text.contains("rich"), front.view.line.text);
            r.onTarget = true;
            r.hold(2000, 50, 5);
            assertEquals(VeStatus.Level.WORKING, rear.view.line.level);
            assertTrue(rear.view.line.text.contains("on target"));
            r.onTarget = false;
            r.hold(2000, 50, 3);
            assertEquals(VeStatus.Level.OFF_TARGET, rear.view.line.level);
        });
    }

    @Test
    void spaceDoesNotTriggerToolbarActionsButEnterRemainsAvailable() throws Exception, IniParsingException {
        ride(r -> {
            for (javax.swing.AbstractButton button : new javax.swing.AbstractButton[]{
                    r.pane.collect, r.pane.review, r.pane.runLive, r.pane.restore, r.pane.burn.button, r.pane.recover}) {
                assertFalse(button.isRequestFocusEnabled());
                for (boolean released : new boolean[]{false, true}) {
                    assertEquals("none", button.getInputMap().get(javax.swing.KeyStroke.getKeyStroke(
                        java.awt.event.KeyEvent.VK_SPACE, 0, released)));
                }
                assertNotNull(button.getActionMap().get(button.getInputMap().get(javax.swing.KeyStroke.getKeyStroke("ENTER"))));
            }
            r.hold(2000, 50, 2);
            r.pane.collect.getActionMap().get("activateVeAction").actionPerformed(null);
            assertTrue(r.pane.collect.isSelected());
            assertEquals(0, r.editedAt);
        });
    }

    @Test
    void keyboardLockTracksTheSelectedStorageCellAcrossPolls() throws Exception, IniParsingException {
        ride(r -> {
            javax.swing.JTable grid = VeAutotuneTest.grid(r.pane, 0);
            assertTrue(grid.isFocusable());
            int row = grid.getRowCount() - 2;
            grid.changeSelection(row, 2, false, false);
            r.hold(3000, 70, 2);
            assertEquals(row, grid.getSelectedRow());
            assertEquals(2, grid.getSelectedColumn());
            Object key = grid.getInputMap().get(javax.swing.KeyStroke.getKeyStroke("ctrl L"));
            javax.swing.Action lock = grid.getActionMap().get(key);
            assertNotNull(lock);
            lock.actionPerformed(null);
            assertTrue(r.pane.session.snapshot().tables.get(0).cell(1, 1).locked);
            java.awt.Component renderer = grid.prepareRenderer(grid.getCellRenderer(row, 2), row, 2);
            String description = renderer.getAccessibleContext().getAccessibleName();
            assertTrue(description.contains("2000 RPM"), description);
            assertTrue(description.contains("Locked"), description);
            grid.changeSelection(row, 0, false, false);
            lock.actionPerformed(null);
            assertTrue(r.pane.session.snapshot().tables.get(0).cell(1, 1).locked);
            grid.changeSelection(row, 2, false, false);
            lock.actionPerformed(null);
            assertFalse(r.pane.session.snapshot().tables.get(0).cell(1, 1).locked);
            assertEquals(0, r.editedAt);
        });
    }

    @Test
    void csvFreezesSelectedRamCellsAtStop(@org.junit.jupiter.api.io.TempDir java.nio.file.Path folder)
            throws Exception, IniParsingException {
        VeSessionCsv[] report = new VeSessionCsv[1];
        double[] confirmed = new double[1];
        ride(r -> {
            assertFalse(r.pane.report.save.isVisible());
            r.hold(2000, 50, 2);
            r.pane.startLive(r.pane.session, new boolean[]{true, false});
            r.hold(2000, 50, 6);
            r.pane.runLive.doClick(0);
            r.hold(2000, 50, 1);
            assertTrue(r.pane.report.save.isVisible());
            report[0] = r.pane.report.export;
            confirmed[0] = Ride.ve(r.ram, 0, 2000, 50);
            assertTrue(confirmed[0] > 50);
            r.pane.restoreStart(r.pane.previousRun, message -> true);
            r.hold(2000, 50, 1);
            assertNull(r.pane.report.export);
            assertEquals(50, Ride.ve(r.ram, 0, 2000, 50), .01);
            assertEquals(1, r.burns);
        });
        java.nio.file.Path file = folder.resolve("run.csv");
        report[0].write(file);
        assertThrows(java.nio.file.FileAlreadyExistsException.class, () -> report[0].write(file));
        java.util.List<String> lines = java.nio.file.Files.readAllLines(file);
        assertEquals(21, lines.size());
        assertTrue(lines.stream().skip(1).allMatch(line -> line.startsWith("veTable,")));
        String[] row = lines.get(7).split(",", -1);
        assertEquals(11, row.length);
        assertEquals(50, Double.parseDouble(row[5]), .01);
        assertEquals(confirmed[0], Double.parseDouble(row[6]), .01);
        assertEquals(2 * (confirmed[0] - 50), Double.parseDouble(row[7]), .001);
    }

    @Test
    void sustainedPollingKeepsThePaneResponsive() throws Exception, IniParsingException {
        int minutes = Integer.getInteger("veSoakMinutes", 1);
        assertTrue(minutes > 0);
        IniFileModel model = ini();
        Ride[] holder = new Ride[1];
        SwingUtilities.invokeAndWait(() -> {
            holder[0] = new Ride(model, shapedVe(image(true)));
            holder[0].begin();
        });
        Ride r = holder[0];
        long started = r.millis;
        try {
            // 25 polls/s, three polls per refresh. Let other EDT work run between bursts.
            for (int burst = 0; burst < minutes * 100; burst++) {
                int rpm = 2000 + (burst / 20 % 3) * 1000;
                int load = burst / 60 % 2 == 0 ? 50 : 70;
                java.util.concurrent.FutureTask<Void> refresh = new java.util.concurrent.FutureTask<>(() -> {
                    for (int tick = 0; tick < 5; tick++) {
                        r.tick(rpm, load);
                    }
                    assertEquals("Stop live tuning", r.pane.runLive.getText());
                    assertNotNull(r.pane.pending);
                    return null;
                });
                SwingUtilities.invokeLater(refresh);
                refresh.get(10, java.util.concurrent.TimeUnit.SECONDS);
                if (burst % 100 == 99) {
                    // Mockito retains invocation arguments independently of the application.
                    clearInvocations(r.ecu);
                }
            }
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(minutes * 60_000L, r.millis - started);
                assertTrue(r.editedAt > started);
                r.pane.runLive.doClick(0);
                r.hold(2000, 50, 1);
                assertNotNull(r.pane.previousRun);
                assertEquals(1, r.burns);
            });
        } finally {
            SwingUtilities.invokeAndWait(r.pane::pauseFeed);
        }
    }

    @Test
    void serialWriteNeedsAnAcknowledgementAndCannotSurviveDisconnect() throws Exception, IniParsingException {
        for (boolean disconnect : new boolean[]{false, true}) {
            ride(r -> {
                VeBurnWireTest.Wire wire = new VeBurnWireTest.Wire();
                try {
                    wire.ram = r.start.getContent().clone();
                    wire.flash = wire.ram.clone();
                    wire.rejectFirstWrite = true;
                    wire.disconnectOnRejection = disconnect;
                    wire.delayWrite = !disconnect;
                    BinaryProtocol link = connect(r, wire);
                    ConfigurationImage next = r.ram.clone();
                    next.getContent()[30]++;
                    java.util.concurrent.Future<?> upload = r.context.getLinkManager().submit(
                        () -> link.uploadChangesWithoutBurn(next));
                    if (disconnect) {
                        java.util.concurrent.ExecutionException failure = assertThrows(java.util.concurrent.ExecutionException.class,
                            () -> upload.get(5, java.util.concurrent.TimeUnit.SECONDS));
                        assertTrue(failure.getCause() instanceof IllegalStateException, failure.toString());
                        assertEquals(1, wire.writes);
                        assertTrue(link.isClosed());
                        assertArrayEquals(wire.flash, wire.ram);
                        r.pane.refresh();
                        assertFalse(r.pane.burn.button.isEnabled());
                        assertNull(r.pane.previousRun);
                    } else {
                        assertTrue(wire.awaitingAck.await(5, java.util.concurrent.TimeUnit.SECONDS));
                        assertEquals(2, wire.writes);
                        assertArrayEquals(next.getContent(), wire.ram);
                        assertArrayEquals(wire.flash, link.getControllerConfiguration().getContent());
                        assertFalse(upload.isDone());
                        wire.releaseAck.countDown();
                        upload.get(5, java.util.concurrent.TimeUnit.SECONDS);
                        assertArrayEquals(wire.ram, link.getControllerConfiguration().getContent());
                    }
                    assertArrayEquals(r.start.getContent(), wire.flash);
                    assertEquals(0, wire.packets);
                } catch (Exception failure) {
                    throw new AssertionError(failure);
                } finally {
                    wire.releaseAck.countDown();
                    wire.close();
                    wire.replies.shutdownNow();
                }
            });
        }
    }

    @Test
    void restoreConfirmationCannotOutliveRamOrEngineRestart() throws Exception, IniParsingException {
        for (boolean restart : new boolean[]{false, true}) {
            ride(r -> {
                r.begin();
                r.pane.runLive.doClick(0);
                r.hold(2000, 50, 1);
                long edit = r.editedAt;
                ConfigurationImage before = r.ram.clone();
                Map<String, Double> stopped = frame(true, 0, 50, 1, 1);
                stopped.put("seconds", 120.0);
                r.pane.pending.offer(1000 + r.millis, System.nanoTime(), stopped);
                boolean[] prompted = {false};
                r.pane.restoreStart(r.pane.previousRun, message -> {
                    prompted[0] = true;
                    assertFalse(message.contains("engine may be running"));
                    if (restart) {
                        Map<String, Double> running = frame(true, 2000, 50, 1, 1);
                        running.put("seconds", 1.0);
                        r.pane.pending.offer(1040 + r.millis, System.nanoTime(), running);
                    } else {
                        r.ram = before.clone();
                        r.ram.getContent()[30]++;
                    }
                    return true;
                });
                assertTrue(prompted[0]);
                assertEquals(edit, r.editedAt);
                assertArrayEquals(before.getContent(), r.context.getCurrentConfigurationImage().getContent());
                assertEquals(1, r.burns);
            });
        }
    }

    @Test
    void returnedTrimsRestoreHandEditedFuel(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
            throws Exception, IniParsingException {
        for (int band : new int[]{2, 5}) {
            Ride r = trimmedRide(band, 0, 0);
            try {
                String id = "trim-restore-" + band;
                recordedMove(directory, id, r.context.iniFileState.getIniFileModel().getSignature(),
                    r.start, new double[][][]{trims(.04), trims(.02)});
                com.rusefi.io.serial.SerialIoStream stream = mock(com.rusefi.io.serial.SerialIoStream.class);
                when(stream.getUsbSerialNumber()).thenReturn(id);
                when(r.ecu.getStream()).thenReturn(stream);
                r.pane.recoveryDirectory = directory;
                when(r.ecu.readFromPage(anyInt(), anyInt(), anyInt())).thenReturn(ltftPage(trims(0), trims(0)));
                pump(r, 18, 2000, 50);
                SwingUtilities.invokeAndWait(() -> r.pane.startLive(r.pane.session, new boolean[]{true, true}));
                pump(r, 42, 2000, 50);
                pump(r, 34, 3000, 50);
                SwingUtilities.invokeAndWait(() -> {
                    assertTrue(r.editedAt > 0);
                    r.ram = r.ram.clone();
                    ByteBuffer.wrap(r.ram.getContent()).order(ByteOrder.LITTLE_ENDIAN).putShort(56, (short) 700);
                    r.context.fireConfigImageChanged(r.ram);
                });
                pump(r, 17, 3000, 50);
                SwingUtilities.invokeAndWait(() -> r.pane.runLive.doClick(0));
                pump(r, 10, 3000, 50);
                SwingUtilities.invokeAndWait(() -> {
                    assertNotNull(r.pane.previousRun);
                    assertEquals(1, r.burns);
                    r.context.publishTuneBurn(r.ram, true);
                    r.rearTrim = .04;
                    r.frontTrim = .02;
                });
                when(r.ecu.readFromPage(anyInt(), anyInt(), anyInt())).thenReturn(ltftPage(trims(.04), trims(.02)));
                pump(r, 35, 3000, 50);
                SwingUtilities.invokeAndWait(() -> {
                    assertTrue(r.pane.restore.isEnabled());
                    ConfigurationImage reviewed = r.ram.clone();
                    long edit = r.editedAt;
                    r.pane.restoreStart(r.pane.previousRun, message -> {
                        assertTrue(message.contains("without those trims"));
                        // A modal confirmation can outlive the LTFT proof while RPM stays fresh.
                        r.hold(3000, 50, 6);
                        return true;
                    });
                    assertEquals(edit, r.editedAt);
                    assertArrayEquals(reviewed.getContent(), r.context.getCurrentConfigurationImage().getContent());
                    assertNotNull(r.pane.previousRun);
                });
                pump(r, 20, 3000, 50);
                SwingUtilities.invokeAndWait(() -> {
                    r.pane.restoreStart(r.pane.previousRun, message -> {
                        assertTrue(message.contains("without those trims"));
                        return true;
                    });
                });
                pump(r, 17, 3000, 50);
                r.checkEndpoint("restore-trim-free", band);
                assertEquals(67.3, Ride.ve(r.ram, 0, 5000, 90), .01);
                assertTrue(r.pane.burn.liveDue());
                assertEquals(1, r.burns);
            } finally {
                SwingUtilities.invokeAndWait(r.pane::pauseFeed);
            }
        }
    }

    @Test
    void delayedMissingAndShortTrimPagesHoldRemovalsUntilVerified() throws Exception, IniParsingException {
        for (int band : new int[]{2, 5}) {
            Ride r = trimmedRide(band, .01, .02);
            try {
                byte[] valid = ltftPage(trims(.01), trims(.02));
                java.util.concurrent.atomic.AtomicReference<byte[]> reply = new java.util.concurrent.atomic.AtomicReference<>(valid);
                when(r.ecu.readFromPage(anyInt(), anyInt(), anyInt())).thenAnswer(call -> reply.get());
                pump(r, 17, 2000, 50);
                SwingUtilities.invokeAndWait(() -> r.pane.startLive(r.pane.session, new boolean[]{true, true}));
                // Delay a good page on the EDT. Switch to missing pages before the pending read expires
                // so a retry near the end of the hold cannot return a fresh page.
                SwingUtilities.invokeAndWait(() -> {
                    r.hold(2000, 70, 4);
                    onLink(r.context, () -> {});
                    reply.set(null);
                    r.hold(2000, 70, 4);
                });
                onLink(r.context, () -> {});
                SwingUtilities.invokeAndWait(() -> {});
                assertArrayEquals(r.start.getRange(58, 40), r.ram.getRange(58, 40), "late");
                assertTrue(Ride.ve(r.ram, 0, 2000, 70) > Ride.ve(r.start, 0, 2000, 70));
                for (byte[] bad : new byte[][]{null, java.util.Arrays.copyOf(valid, valid.length / 2)}) {
                    reply.set(bad);
                    pump(r, bad == null ? 42 : 50, 2000, 70);
                    assertArrayEquals(r.start.getRange(58, 40), r.ram.getRange(58, 40), bad == null ? "missing" : "short");
                }
                reply.set(valid);
                pump(r, 67, 2000, 70);
                SwingUtilities.invokeAndWait(() -> {
                    assertTrue(Ride.ve(r.ram, 1, 2000, 70) < Ride.ve(r.start, 1, 2000, 70));
                    r.pane.runLive.doClick(0);
                    r.hold(2000, 70, 1);
                    r.checkEndpoint("trims-unread", band);
                });
            } finally {
                SwingUtilities.invokeAndWait(r.pane::pauseFeed);
            }
        }
    }

    @Test
    void changedTrimsOnReplacementLinkRequireFreshConsentAndFreshProof() throws Exception, IniParsingException {
        for (int band : new int[]{2, 5}) {
            Ride r = trimmedRide(band, .02, .03);
            try {
                when(r.ecu.readFromPage(anyInt(), anyInt(), anyInt())).thenReturn(ltftPage(trims(.02), trims(.03)));
                pump(r, 17, 2000, 50);
                SwingUtilities.invokeAndWait(() -> r.pane.startLive(r.pane.session, new boolean[]{true, true}));
                pump(r, 50, 2000, 50);
                pump(r, 50, 3000, 50);
                assertTrue(Ride.ve(r.ram, 1, 3000, 50) < Ride.ve(r.start, 1, 3000, 50));
                ConfigurationImage before = r.ram.clone();
                BinaryProtocol replacement = mock(BinaryProtocol.class);
                when(replacement.getControllerConfiguration()).thenAnswer(call -> r.ram);
                when(replacement.readFromPage(anyInt(), anyInt(), anyInt())).thenReturn(ltftPage(trims(-.04), trims(.09)));
                SwingUtilities.invokeAndWait(() -> {
                    r.rearTrim = -.04;
                    r.frontTrim = .09;
                    r.context.getLinkManager().setBinaryProtocolForTests(replacement);
                    r.pane.refresh();
                });
                pump(r, 30, 3000, 70);
                assertArrayEquals(before.getContent(), r.ram.getContent());
                verify(replacement, atLeastOnce()).readFromPage(anyInt(), anyInt(), anyInt());
                SwingUtilities.invokeAndWait(() -> {
                    assertNull(r.pane.previousRun);
                    assertFalse(r.pane.collect.isSelected());
                    // After a new Start the preview page alone cannot authorize a removal.
                    r.pane.startLive(r.pane.session, new boolean[]{true, true});
                    r.hold(3000, 70, 6);
                    assertTrue(Ride.ve(r.ram, 0, 3000, 70) > Ride.ve(before, 0, 3000, 70));
                    assertArrayEquals(before.getRange(58, 40), r.ram.getRange(58, 40));
                    r.pane.runLive.doClick(0);
                });
                pump(r, 12, 3000, 70);
                SwingUtilities.invokeAndWait(() -> {
                    assertNotNull(r.pane.previousRun);
                    r.pane.restoreStart(r.pane.previousRun, message -> true);
                });
                pump(r, 12, 3000, 70);
                assertArrayEquals(before.getContent(), r.ram.getContent());
                // Fresh pages from the new controller can now support a new run on the changed trims.
                SwingUtilities.invokeAndWait(() -> r.pane.startLive(r.pane.session, new boolean[]{true, true}));
                pump(r, 75, 3000, 70);
                assertTrue(Ride.ve(r.ram, 1, 3000, 70) < Ride.ve(before, 1, 3000, 70));
                SwingUtilities.invokeAndWait(() -> r.pane.runLive.doClick(0));
                pump(r, 12, 3000, 70);
                SwingUtilities.invokeAndWait(() -> {
                    r.pane.restoreStart(r.pane.previousRun, message -> true);
                });
                pump(r, 12, 3000, 70);
                assertArrayEquals(before.getContent(), r.ram.getContent());
                assertEquals(2, r.burns);
            } finally {
                SwingUtilities.invokeAndWait(r.pane::pauseFeed);
            }
        }
    }

    @Test
    void structuralEditEndsConsentEvenDuringUpload() throws Exception, IniParsingException {
        for (int band : new int[]{2, 5}) {
            for (boolean awaitingRam : new boolean[]{false, true}) {
                ride(r -> {
                    r.pane.limits.band.setText(Integer.toString(band));
                    r.pane.limits.use.doClick(0);
                    r.pauseAtEdit = awaitingRam;
                    r.begin();
                    assertTrue(r.editedAt > 0);
                    long lastWrite = r.editedAt;
                    ConfigurationImage edited = r.context.getCurrentConfigurationImage().clone();
                    edited.getContent()[139] ^= 1;
                    r.context.fireConfigImageChanged(edited);
                    if (!awaitingRam) {
                        r.ram = edited;
                    }
                    r.pane.refresh();
                    r.pauseAtEdit = false;
                    r.hold(4000, 70, 6);
                    assertEquals(lastWrite, r.editedAt);
                    assertEquals("Live tuning…", r.pane.runLive.getText());
                    assertFalse(r.pane.collect.isSelected());
                    assertNull(r.pane.previousRun);
                    assertEquals(0, r.burns);
                    assertArrayEquals(edited.getContent(), r.ram.getContent());
                    // Consent for the reloaded tables starts at the edited RAM, even after a late upload.
                    r.pane.startLive(r.pane.session, new boolean[]{true, false});
                    r.hold(4000, 70, 7);
                    assertTrue(r.editedAt > lastWrite);
                    assertTrue(Ride.ve(r.ram, 0, 4000, 70) > Ride.ve(edited, 0, 4000, 70));
                    assertArrayEquals(edited.getRange(58, 40), r.ram.getRange(58, 40));
                    r.pane.runLive.doClick(0);
                    r.hold(4000, 70, 1);
                    assertNotNull(r.pane.previousRun);
                    r.pane.restoreStart(r.pane.previousRun, message -> true);
                    r.hold(4000, 70, 1);
                    assertArrayEquals(edited.getContent(), r.ram.getContent());
                    assertEquals(1, r.burns);
                });
            }
        }
    }

    @Test
    void detectorStaysArmedForTheWholeHoldAndStopsWithTheRun() throws Exception, IniParsingException {
        IniFileModel model = tuningNowIni();
        for (int band : new int[]{2, 5}) {
            Ride[] holder = new Ride[1];
            SwingUtilities.invokeAndWait(() -> {
                Ride r = new Ride(model, suspendSettings(shapedVe(image(true)), true, true, true, 0, false));
                holder[0] = r;
                r.pane.limits.band.setText(Integer.toString(band));
                r.pane.limits.use.doClick(0);
                when(r.ecu.smartPacketPrefix(0, 18, 2)).thenReturn(new byte[6]);
                when(r.ecu.executeCommand(anyChar(), any(byte[].class), eq("keep tuning detector armed"), anyInt()))
                    .thenReturn(new byte[]{0});
                r.hold(2000, 50, 2);
                r.pane.startLive(r.pane.session, new boolean[]{true, true});
            });
            Ride r = holder[0];
            try {
                // Drain serial work between ticks so acknowledgements reach the EDT before the next poll.
                for (int tick = 0; tick < 209; tick++) {
                    SwingUtilities.invokeAndWait(() -> r.tick(2000, 50));
                    onLink(r.context, () -> {});
                }
                SwingUtilities.invokeAndWait(() -> {
                    assertTrue(r.pane.detailsText().contains("ECU tuning detector active"));
                    r.pane.runLive.doClick(0);
                    r.hold(2000, 50, 6);
                    r.checkEndpoint("keep-armed", band);
                    assertEquals(1, r.burns);
                });
                onLink(r.context, () -> {});
                org.mockito.ArgumentCaptor<byte[]> sent = org.mockito.ArgumentCaptor.forClass(byte[].class);
                verify(r.ecu, times(5)).executeCommand(anyChar(), sent.capture(), eq("keep tuning detector armed"), anyInt());
                for (byte[] packet : sent.getAllValues()) {
                    assertArrayEquals(r.ram.getRange(18, 2), java.util.Arrays.copyOfRange(packet, 6, 8));
                }
            } finally {
                SwingUtilities.invokeAndWait(r.pane::pauseFeed);
            }
        }
    }

    @Test
    void secondStartWideBand() throws Exception, IniParsingException {
        ride(r -> r.secondStart(5));
    }

    @Test
    void alternateLoadEndpointsMatchBothReferenceBands() throws Exception, IniParsingException {
        for (int band : new int[]{2, 5}) {
            ConfigurationImage base = ltftCorrecting(shapedVe(image(true)));
            base.getContent()[138] = 2;
            ride(base, r -> {
                r.override = true;
                r.pane.limits.band.setText(Integer.toString(band));
                r.pane.limits.use.doClick(0);
                r.hold(2000, 50, 2);
                r.pane.startLive(r.pane.session, new boolean[]{true, true});
                r.hold(2000, 50, 6);
                r.hold(3000, 70, 6);
                r.pane.runLive.doClick(0);
                r.hold(3000, 70, 1);
                r.checkEndpoint("trims-other-load", band);
                verify(r.ecu, never()).readFromPage(anyInt(), anyInt(), anyInt());
            });
        }
    }

    @Test
    void handEditEndpointsMatchBothReferenceBands() throws Exception, IniParsingException {
        for (int band : new int[]{2, 5}) {
            ride(r -> {
                r.pane.limits.band.setText(Integer.toString(band));
                r.pane.limits.use.doClick(0);
                r.begin();
                r.hold(3000, 50, 5);
                ConfigurationImage edited = r.ram.clone();
                ByteBuffer bytes = ByteBuffer.wrap(edited.getContent()).order(ByteOrder.LITTLE_ENDIAN);
                bytes.putShort(32, (short) (bytes.getShort(32) - 40));
                bytes.putShort(84, (short) (bytes.getShort(84) + 40));
                r.context.fireConfigImageChanged(edited);
                r.editedAt = r.millis;
                r.hold(3000, 50, 7);
                r.hold(4000, 70, 5);
                r.checkEndpoint("hand-edit", band);
            });
        }
    }

    @Test
    void firstEditsMatchBeforeControllerAndTrimLifecycleDifferences() throws Exception, IniParsingException {
        firstEdit("setting-change", 0, 0);
        firstEdit("trims-changed", .02, .03);
    }

    private void firstEdit(String scenario, double rear, double front) throws Exception, IniParsingException {
        java.util.Properties references = new java.util.Properties();
        try (java.io.InputStream in = getClass().getResourceAsStream("pane-ve.properties")) {
            references.load(in);
        }
        boolean armed = scenario.equals("keep-armed");
        IniFileModel model = armed ? suspendSettingsIni() : ini();
        ConfigurationImage base = shapedVe(image(true));
        ConfigurationImage start = armed ? suspendSettings(base, true, true, true, 0, false)
            : rear != 0 ? ltftCorrecting(base) : base;
        for (int band : new int[]{2, 5}) {
            SwingUtilities.invokeAndWait(() -> {
                Ride r = new Ride(model, start);
                try {
                    r.rearTrim = rear;
                    r.frontTrim = front;
                    r.pane.limits.band.setText(Integer.toString(band));
                    r.pane.limits.use.doClick(0);
                    r.hold(2000, 50, 2);
                    r.pane.startLive(r.pane.session, new boolean[]{true, true});
                    r.pauseAtEdit = true;
                    r.hold(2000, scenario.equals("trims-unread") ? 70 : 50, 6);
                    String key = "pane-" + scenario + "-band-" + band + "-first";
                    assertTrue(r.editedAt > 0, key);
                    ConfigurationImage expected = start.clone();
                    ByteBuffer bytes = ByteBuffer.wrap(expected.getContent()).order(ByteOrder.LITTLE_ENDIAN);
                    for (String edit : references.getProperty(key).split(",")) {
                        String[] pair = edit.split(":");
                        bytes.putShort(18 + 2 * Integer.parseInt(pair[0]), Short.parseShort(pair[1]));
                    }
                    assertArrayEquals(expected.getContent(), r.context.getCurrentConfigurationImage().getContent(), key);
                    r.pauseAtEdit = false;
                    r.hold(2000, 50, 1);
                } finally {
                    r.pane.pauseFeed();
                }
            });
        }
    }

    @Test
    void cappedCellsExplainOppositeResidualErrorsThroughStop() throws Exception, IniParsingException {
        ride(r -> {
            r.hold(2000, 50, 2);
            r.pane.limits.fields.values().forEach(field -> field.setText("5"));
            r.pane.limits.use.doClick(0);
            r.pane.startLive(r.pane.session, new boolean[]{true, true});
            r.hold(2000, 50, 30);
            AutotuneSession.Result result = r.pane.session.snapshot();
            for (int bank = 0; bank < 2; bank++) {
                AutotuneSession.Cell cell = result.tables.get(bank).cell(1, 1);
                String guidance = VeCellExplanation.reason(cell);
                assertEquals(VeCellNeed.SESSION_LIMIT, VeCellNeed.of(cell, false, false, true), guidance);
                assertFalse(VeCellExplanation.progresses(cell));
                assertTrue(guidance.contains(bank == 0 ? "lean" : "rich"), guidance);
                assertEquals(bank == 0, guidance.contains("exhaust leak"));
                assertEquals(bank == 0 ? 5 : -5, cell.changePercent, .2);
            }
            r.pane.runLive.doClick(0);
            r.hold(2000, 50, 1);
            String report = r.pane.report.textForUnitTest();
            assertTrue(report.contains("still lean"), report);
            assertTrue(report.contains("still rich"), report);
        });
    }

    @Test
    void highLoadRemovalBlockStillAllowsOtherBankToAddFuel() throws Exception, IniParsingException {
        ride(r -> {
            r.hold(2000, 50, 2);
            r.pane.limits.leaner.setText("0");
            r.pane.limits.load.setText("80");
            r.pane.limits.use.doClick(0);
            r.pane.startLive(r.pane.session, new boolean[]{true, true});
            r.hold(3000, 90, 16);
            assertTrue(Ride.ve(r.ram, 0, 3000, 90) > Ride.ve(r.start, 0, 3000, 90));
            assertEquals(Ride.ve(r.start, 1, 3000, 90), Ride.ve(r.ram, 1, 3000, 90));
            AutotuneSession.Cell held = r.pane.session.snapshot().tables.get(1).cell(3, 2);
            assertFalse(VeCellExplanation.progresses(held));
            assertTrue(VeCellExplanation.detail(held).contains("removal"), VeCellExplanation.detail(held));
        });
    }

    private static void useSerialWrites(Ride r, BinaryProtocol link) {
        r.context.setGroupedTuneEditor((edit, group) -> {
            ConfigurationImage next = r.context.getCurrentConfigurationImage().clone();
            edit.accept(next);
            onLink(r.context, () -> link.uploadChangesWithoutBurn(next, true));
            r.context.fireConfigImageChanged(next);
            return true;
        });
        r.context.setTuneBurner(failed -> {
            onLink(r.context, () -> TuningToolbarWidget.sendBurn(link, true, System::currentTimeMillis));
            r.context.publishTuneBurn(link.getControllerConfiguration(), true);
        }, () -> false, () -> true);
    }

    @Test
    void liveWritesReachSerialRamAndStopBurnSurvivesReconnect() throws Exception, IniParsingException {
        ride(r -> {
            VeBurnWireTest.Wire first = new VeBurnWireTest.Wire();
            VeBurnWireTest.Wire second = new VeBurnWireTest.Wire();
            try {
                first.ram = r.start.getContent().clone();
                first.flash = first.ram.clone();
                BinaryProtocol link = connect(r, first);
                useSerialWrites(r, link);
                r.hold(2000, 50, 2);
                r.pane.startLive(r.pane.session, new boolean[]{true, false});
                r.hold(2000, 50, 6);
                assertEquals(0, first.packets);
                assertEquals(0, first.unchangedBytes);
                assertArrayEquals(r.start.getContent(), first.flash);
                assertFalse(java.util.Arrays.equals(first.ram, first.flash));
                assertArrayEquals(r.start.getRange(58, 40), java.util.Arrays.copyOfRange(first.ram, 58, 98));
                r.pane.runLive.doClick(0);
                r.hold(2000, 50, 1);
                assertEquals(1, first.accepted);
                assertArrayEquals(first.ram, first.flash);
                first.close();
                second.ram = first.flash.clone();
                second.flash = first.flash.clone();
                BinaryProtocol next = connect(r, second);
                useSerialWrites(r, next);
                assertArrayEquals(first.flash, r.ram.getContent());
                assertNull(r.pane.previousRun);
                assertFalse(r.pane.burn.liveDue());
                assertEquals(0, second.packets);
                r.hold(3000, 70, 2);
                r.pane.startLive(r.pane.session, new boolean[]{false, true});
                r.hold(3000, 70, 8);
                r.pane.runLive.doClick(0);
                r.hold(3000, 70, 1);
                assertNotNull(r.pane.previousRun);
                assertFalse(java.util.Arrays.equals(first.flash, second.flash));
                assertArrayEquals(second.flash, second.ram);
                assertEquals(0, second.unchangedBytes);
                assertArrayEquals(java.util.Arrays.copyOfRange(first.flash, 18, 58), r.ram.getRange(18, 40));
                r.pane.restoreStart(r.pane.previousRun, message -> true);
                r.hold(3000, 70, 1);
                assertArrayEquals(first.flash, second.ram);
                assertArrayEquals(first.flash, next.getControllerConfiguration().getContent());
                assertArrayEquals(first.flash, r.context.getCurrentConfigurationImage().getContent());
                assertEquals(1, second.accepted);
                assertTrue(r.pane.burn.liveDue(), "Restore needs an explicit Burn");
            } finally {
                first.close();
                second.close();
                first.replies.shutdownNow();
                second.replies.shutdownNow();
            }
        });
    }

    @Test
    void startCapturesAllPagesBeforeEditsAndReportsBackupFailure() throws Exception, IniParsingException {
        ride(r -> {
            ConfigurationImage secondary = r.start.clone();
            r.context.setWorkingSecondaryTunePages(java.util.Collections.singletonMap(7, secondary));
            java.util.List<Runnable> delayed = new java.util.ArrayList<>();
            java.util.List<Map<Integer, ConfigurationImage>> copies = new java.util.ArrayList<>();
            r.pane.startCopy = new VeStartCopy((pages, ini) -> copies.add(pages), delayed::add, Runnable::run);
            r.begin();
            assertTrue(r.editedAt > 0);
            secondary.getContent()[0]++;
            assertEquals(1, delayed.size());
            delayed.remove(0).run();
            assertArrayEquals(r.start.getContent(), copies.get(0).get(0).getContent());
            assertArrayEquals(r.start.getContent(), copies.get(0).get(7).getContent());
            r.pane.runLive.doClick(0);
            r.hold(2000, 50, 1);
            r.pane.startCopy = new VeStartCopy((pages, ini) -> {
                throw new java.io.IOException("No space for the restore point");
            }, Runnable::run, Runnable::run);
            r.pane.startLive(r.pane.session, new boolean[]{true, false});
            assertEquals(VeStartCopy.FAILED, r.pane.copyState.getText());
            assertEquals("Stop live tuning", r.pane.runLive.getText());
            assertEquals(1, r.burns, "only the first Stop burns");
        });
    }

    @Test
    void monitorBankKeepsDoneCellsButIsExcludedFromStoppedReport() throws Exception, IniParsingException {
        ride(r -> {
            r.onTarget = true;
            r.hold(2000, 50, 2);
            r.pane.startLive(r.pane.session, new boolean[]{true, false});
            r.hold(2000, 50, 5);
            VeCellGrid selected = (VeCellGrid) VeAutotuneTest.grid(r.pane, 0).getModel();
            VeCellGrid monitor = (VeCellGrid) VeAutotuneTest.grid(r.pane, 1).getModel();
            assertTrue(monitor.view.monitor);
            assertEquals(0, monitor.view.empty);
            assertEquals("Monitor", monitor.view.label(monitor.tune.cell(0, 0)));
            assertEquals(1, selected.view.counts[0]);
            assertFalse(VeCellExplanation.progresses(selected.tune.cell(1, 1)));
            assertEquals("Within the target band", VeCellExplanation.detail(selected.tune.cell(1, 1)));
            assertEquals(1, monitor.view.counts[0]);
            assertEquals(VeCockpit.countsText(new int[]{2, 0, 0}, selected.view.empty),
                r.pane.cockpit.countsForUnitTest());
            r.pane.runLive.doClick(0);
            r.hold(2000, 50, 1);
            String report = r.pane.report.textForUnitTest();
            assertTrue(report.contains(selected.tune.title), report);
            assertFalse(report.contains(monitor.tune.title), report);
            assertFalse(((VeCellGrid) VeAutotuneTest.grid(r.pane, 1).getModel()).view.monitor);
        });
    }

    @Test
    void demandFollowsIniAndExpiredPreviewCannotStart() throws Exception, IniParsingException {
        for (IniFileModel model : new IniFileModel[]{tuningNowIni(), suspendSettingsIni()}) {
            SwingUtilities.invokeAndWait(() -> {
                Ride r = new Ride(model, image(true));
                try {
                    boolean declares = model.getAllOutputChannels().containsKey("isTuningNow");
                    assertEquals(declares, com.rusefi.core.SensorCentral.getInstance()
                        .getOutputChannelDemand().getChannels().contains("istuningnow"));
                    assertEquals(declares, r.pane.detailsText().contains("isTuningNow"));
                    r.pane.pending.offer(1000, System.nanoTime() - 4_000_000_000L, frame(true, 2000, 50, 1, 1));
                    r.pane.refresh();
                    assertFalse(r.pane.runLive.isEnabled());
                    assertFalse(r.pane.collect.isEnabled());
                    r.hold(2000, 50, 1);
                    assertTrue(r.pane.collect.isEnabled());
                } finally {
                    r.pane.pauseFeed();
                }
                assertFalse(com.rusefi.core.SensorCentral.getInstance()
                    .getOutputChannelDemand().getChannels().contains("istuningnow"));
            });
        }
    }

    @Test
    void lateRamAfterStopCannotAuthorizeRestoreOrBurn() throws Exception, IniParsingException {
        ride(r -> {
            r.pauseAtEdit = true;
            r.begin();
            assertTrue(r.editedAt > 0);
            r.millis += 9000;
            r.pane.runLive.doClick(0);
            r.millis += 2000;
            r.ram = r.context.getCurrentConfigurationImage();
            r.pane.pollFinalUpload(r.millis);
            r.pane.refresh();
            assertNull(r.pane.previousRun);
            assertFalse(r.pane.burn.liveDue());
            assertFalse(r.pane.restore.isEnabled());
            assertEquals(0, r.burns);
        });
    }

    @Test
    void losingTheLinkDuringRestoreConfirmationCancelsTheEdit() throws Exception, IniParsingException {
        ride(r -> {
            r.begin();
            r.pane.runLive.doClick(0);
            r.hold(2000, 50, 1);
            assertNotNull(r.pane.previousRun);
            long lastEdit = r.editedAt;
            r.pane.restoreStart(r.pane.previousRun, message -> {
                when(r.ecu.isClosed()).thenReturn(true);
                return true;
            });
            assertTrue(r.ecu.isClosed());
            assertEquals(lastEdit, r.editedAt);
            assertNull(r.pane.previousRun);
            assertFalse(r.pane.burn.button.isEnabled());
        });
    }

    @Test
    void hidingDrainsRestartBeforeDiscardingSubscription() throws Exception, IniParsingException {
        ride(r -> {
            r.begin();
            r.pane.runLive.doClick(0);
            r.hold(2000, 50, 1);
            assertTrue(r.pane.burn.liveDue());
            VeSampleQueue queue = r.pane.pending;
            Map<String, Double> readings = frame(true, 2000, 50, 1, 1);
            readings.put("seconds", 120.0);
            queue.offer(1000 + r.millis, System.nanoTime(), readings);
            readings.put("seconds", 1.0);
            queue.offer(1040 + r.millis, System.nanoTime(), readings);
            r.pane.pauseFeed();
            assertNull(r.pane.pending);
            assertFalse(r.pane.burn.liveDue());
            assertFalse(r.pane.burn.button.isEnabled());
            r.pane.refresh();
            assertNotSame(queue, r.pane.pending);
            assertFalse(r.pane.restore.isEnabled());
        });
    }

    @Test
    void burnRequiresTheReviewedLinkAndAnAcknowledgedMatchingPage() throws Exception, IniParsingException {
        ride(r -> {
            VeBurn burn = r.pane.burn;
            burn.bind(r.ecu, null, null);
            burn.trackLive(r.ram);
            burn.update(true);
            assertTrue(burn.button.isEnabled());
            ConfigurationImage other = r.ram.clone();
            other.getContent()[30]++;
            burn.confirm(r.ecu, other);
            assertEquals(0, r.burns);
            burn.confirm(r.ecu, r.ram);
            assertEquals(1, r.burns);
            r.context.publishTuneBurn(r.ram, false);
            r.context.publishTuneBurn(other, true);
            assertTrue(burn.liveDue());
            BinaryProtocol replacement = mock(BinaryProtocol.class);
            when(replacement.getControllerConfiguration()).thenReturn(r.ram);
            r.context.getLinkManager().setBinaryProtocolForTests(replacement);
            r.context.publishTuneBurn(r.ram, true);
            assertTrue(burn.liveDue());
            burn.bind(replacement, null, null);
            assertFalse(burn.liveDue());
            burn.trackLive(r.ram);
            burn.update(true);
            burn.confirm(r.ecu, r.ram);
            assertEquals(1, r.burns);
            burn.confirm(replacement, r.ram);
            assertEquals(2, r.burns);
            r.context.publishTuneBurn(r.ram, true);
            assertFalse(burn.liveDue());
        });
    }

    @Test
    void lateHandEditConfirmationCannotResumeLiveWrites() throws Exception, IniParsingException {
        ride(r -> {
            r.begin();
            ConfigurationImage edit = r.ram.clone();
            edit.getContent()[30]++;
            r.context.fireConfigImageChanged(edit);
            r.pane.refresh();
            assertEquals("Stop live tuning", r.pane.runLive.getText());
            r.millis += 11000;
            r.ram = edit;
            r.pane.refresh();
            assertEquals("Live tuning…", r.pane.runLive.getText());
            assertEquals(0, r.burns);
        });
    }

    @Test
    void manualModeInterruptsAnUploadAndRequiresAnotherStart() throws Exception, IniParsingException {
        ride(r -> {
            r.pauseAtEdit = true;
            r.begin();
            long sent = r.editedAt;
            assertTrue(sent > 0);
            r.context.tuneWriteSettings.setManual(true);
            r.pane.refresh();
            r.context.tuneWriteSettings.setManual(false);
            r.pauseAtEdit = false;
            r.hold(2000, 50, 5);
            assertEquals("Live tuning…", r.pane.runLive.getText());
            assertEquals(sent, r.editedAt);
            assertEquals(0, r.burns);
        });
    }

    @Test
    void waitsForWidebandsAcrossEngineStop() throws Exception, IniParsingException {
        ride(r -> {
            r.invalidSensors = true;
            r.begin();
            assertTrue(r.pane.detailsText().contains("Latest delayed sample · Wideband not ready"));
            assertEquals(0, r.editedAt);
            r.hold(0, 50, 2);
            r.hold(2000, 50, 2);
            assertEquals(0, r.editedAt);
            r.invalidSensors = false;
            r.hold(2000, 50, 6);
            assertTrue(r.editedAt > 0);
            assertEquals(0, r.burns);
        });
    }

    @Test
    void pendingUploadIsShownOnlyOnTheSentCellUntilRamConfirmation() throws Exception, IniParsingException {
        ride(r -> {
            r.hold(2000, 50, 2);
            r.pane.startLive(r.pane.session, new boolean[]{true, false});
            r.pauseAtEdit = true;
            r.hold(2000, 50, 10);
            assertTrue(r.editedAt > 0);
            AutotuneSession.Result sent = r.pane.session.snapshot();
            AutotuneSession.Cell pending = sent.tables.get(0).cell(1, 1);
            assertEquals(0, pending.changePercent);
            assertEquals(Ride.ve(r.context.getCurrentConfigurationImage(), 0, 2000, 50), pending.displayedVe(), .001);
            assertTrue(pending.displayedChangePercent() > 0);
            assertTrue(VeCellExplanation.detail(pending).startsWith("Sending VE"), VeCellExplanation.detail(pending));
            assertFalse(VeCellExplanation.progresses(pending));
            assertFalse(VeCellExplanation.detail(sent.tables.get(0).cell(1, 2)).startsWith("Sending VE"));
            assertFalse(VeCellExplanation.detail(sent.tables.get(1).cell(1, 1)).startsWith("Sending VE"));
            r.pauseAtEdit = false;
            r.hold(2000, 50, 1);
            AutotuneSession.Cell confirmed = r.pane.session.snapshot().tables.get(0).cell(1, 1);
            assertTrue(confirmed.changePercent > 0);
            assertFalse(VeCellExplanation.detail(confirmed).startsWith("Sending VE"));
        });
    }

    @Test
    void stoppedReadingsFollowLocksAndStayOutOfTheNextPreview() throws Exception, IniParsingException {
        ride(r -> {
            r.onTarget = true;
            r.begin();
            r.pane.runLive.doClick(0);
            r.hold(2000, 50, 1);
            VeCellGrid grid = (VeCellGrid) VeAutotuneTest.grid(r.pane, 0).getModel();
            assertEquals(1, grid.view.counts[0]);
            assertTrue(r.pane.report.textForUnitTest().contains("Done: " + grid.tune.title + " 1,"), r.pane.report.textForUnitTest());
            assertEquals(0, grid.tune.cell(1, 1).steadySeconds);
            r.pane.toggleLock(0, grid.tune.cell(1, 1));
            assertEquals(0, grid.view.counts[0]);
            assertTrue(r.pane.report.textForUnitTest().contains("Done: " + grid.tune.title + " 0,"));
            r.pane.toggleLock(0, grid.tune.cell(1, 1));
            assertEquals(1, grid.view.counts[0]);
            r.pane.collect.setSelected(true);
            assertEquals(0, grid.view.counts[0]);
            assertTrue(r.pane.report.textForUnitTest().contains("Done: none yet"));
            r.hold(2000, 50, 4);
            assertEquals(1, grid.view.counts[0]);
            assertTrue(r.pane.report.textForUnitTest().contains("Done: " + grid.tune.title + " 1,"));
        });
    }

    @Test
    void leanWarningUsesLockedShareAtLastLeanPointInThisBank() throws Exception, IniParsingException {
        ride(r -> {
            r.begin();
            r.leanPull = true;
            r.pane.session.setLocked(1, 3, 2, true);
            r.hold(2400, 90, 1);
            assertNull(r.pane.leanWarning(0).detail);
            r.pane.session.setLocked(0, 3, 2, true);
            r.hold(2250, 90, 1);
            assertNull(r.pane.leanWarning(0).detail);
            r.hold(2400, 90, 1);
            assertTrue(r.pane.leanWarning(0).detail.contains("locked cells"));
            assertEquals(VeStatus.Level.DANGER, r.pane.leanWarning(0).level);
            r.hold(3000, 90, 1);
            assertTrue(r.pane.leanWarning(0).detail.contains("cell is locked"));
        });
    }

    @Test
    void dataViewDistinguishesClearedNeighborsFromUntouchedCells() throws Exception, IniParsingException {
        ride(r -> {
            r.pane.collect.setSelected(true);
            r.hold(2000, 50, 4);
            AutotuneSession.Table table = r.pane.session.snapshot().tables.get(0);
            VeTableView view = new VeTableView(table, () -> {});
            view.mode = VeTableCells.View.DATA;
            assertTrue(view.text(table.cell(1, 1)).endsWith(" s"));
            assertTrue(VeCellExplanation.measurement(table.cell(1, 1)).contains("measured error"));
            r.ram = r.ram.clone();
            ByteBuffer.wrap(r.ram.getContent()).order(ByteOrder.LITTLE_ENDIAN).putShort(18 + 2 * 11, (short) 650);
            r.context.fireConfigImageChanged(r.ram);
            r.pane.refresh();
            table = r.pane.session.snapshot().tables.get(0);
            assertEquals("0.0 s", view.text(table.cell(1, 1)));
            assertEquals("0.0 s", view.text(table.cell(2, 1)));
            assertEquals("", view.text(table.cell(3, 1)));
            assertTrue(VeCellExplanation.measurement(table.cell(1, 1)).contains("since last change"));
            view.mode = VeTableCells.View.ERROR;
            assertEquals("", view.text(table.cell(1, 1)));
        });
    }

    @Test
    void targetUsesEachPollButGridKeepsTheLatestPosition() throws Exception, IniParsingException {
        ride(r -> {
            for (int i = 0; i < 100; i++) {
                double rpm = i == 99 ? 2510 : 2480;
                r.pane.pending.offer(1000 + 40 * i, System.nanoTime(), frame(true, rpm, 50, 1, 1));
            }
            r.pane.refresh();
            VeCellTarget.Target target = r.pane.cockpit.target.targets().get(0);
            assertNotNull(target.drawn);
            assertEquals(1, target.aim.column());
            assertEquals("50.0", target.value);
            assertEquals(2, r.pane.session.snapshot().tables.get(0).liveColumn);
            r.pane.pending.offer(5000, System.nanoTime(), frame(true, 0, 50, 1, 1));
            r.pane.refresh();
            assertSame(VeCellAim.STOPPED, r.pane.cockpit.target.targets().get(0).aim);
            r.pane.pending.offer(5040, System.nanoTime(), frame(true, 4000, 50, 1, 1));
            r.pane.refresh();
            assertEquals(3, r.pane.cockpit.target.targets().get(0).aim.column());
            r.pane.pauseFeed();
            assertFalse(r.pane.cockpit.target.glidesForUnitTest());
            assertNull(r.pane.cockpit.target.targets().get(0).drawn);
        });
    }

    @Test
    void narrowBand() throws Exception, IniParsingException {
        ride(r -> r.walk(2));
    }

    @Test
    void wideBand() throws Exception, IniParsingException {
        ride(r -> r.walk(5));
    }

    @Test
    void secondStart() throws Exception, IniParsingException {
        ride(r -> r.secondStart(2));
    }

    @Test
    void handEditsToBothBanksSurviveRestore() throws Exception, IniParsingException {
        ride(r -> {
            r.begin();
            r.ram = r.ram.clone();
            ByteBuffer data = ByteBuffer.wrap(r.ram.getContent()).order(ByteOrder.LITTLE_ENDIAN);
            data.putShort(18 + 2 * 7, (short) 480);
            data.putShort(58 + 2 * 13, (short) 760);
            r.context.fireConfigImageChanged(r.ram);
            r.hold(3000, 50, 7);
            r.hold(4000, 70, 5);
            assertEquals("Stop live tuning", r.pane.runLive.getText());
            r.pane.runLive.doClick(0);
            r.hold(4000, 70, 1);
            r.pane.restoreStart(r.pane.previousRun, message -> true);
            r.hold(4000, 70, 1);
            assertEquals(48, Ride.ve(r.ram, 0, 3000, 50), .01);
            assertEquals(76, Ride.ve(r.ram, 1, 4000, 70), .01);
            assertEquals(50, Ride.ve(r.ram, 0, 2000, 50), .01);
        });
    }

    @Test
    void changedTargetLoadEndsConsent() throws Exception, IniParsingException {
        ride(r -> {
            r.begin();
            r.ram = r.ram.clone();
            r.ram.getContent()[139] = (byte) ((r.ram.getContent()[139] & ~3) | 1);
            r.context.fireConfigImageChanged(r.ram);
            ConfigurationImage changed = r.ram.clone();
            r.hold(4000, 70, 6);
            assertEquals("Live tuning…", r.pane.runLive.getText());
            assertArrayEquals(changed.getContent(), r.ram.getContent());
            assertNull(r.pane.previousRun);
        });
    }

    @Test
    void replacementLinkCannotInheritLiveWritesOrRestore() throws Exception, IniParsingException {
        ride(r -> {
            r.begin();
            ConfigurationImage first = r.ram.clone();
            BinaryProtocol next = mock(BinaryProtocol.class);
            when(next.getControllerConfiguration()).thenReturn(first);
            r.context.getLinkManager().setBinaryProtocolForTests(next);
            r.hold(4000, 70, 6);
            assertEquals("Live tuning…", r.pane.runLive.getText());
            assertNull(r.pane.previousRun);
            assertArrayEquals(first.getContent(), r.ram.getContent());
            assertEquals(0, r.burns);
        });
    }

    @Test
    void unansweredTrimReadBlocksOnlyFuelRemoval() throws Exception, IniParsingException {
        ride(ltftCorrecting(shapedVe(image(true))), r -> {
            // The EDT runs this entire ride before any queued trim reply can land.
            r.begin();
            assertTrue(Ride.ve(r.ram, 0, 2000, 50) > 50);
            assertEquals(60, Ride.ve(r.ram, 1, 2000, 50), .01);
            r.pane.settings.setSelectedIndex(2);
            assertTrue(r.pane.diagnostics.getText().contains("Waiting for fresh LTFT"), r.pane.diagnostics.getText());
        });
    }

    @Test
    void alternateLoadUsesAppliedTrims() throws Exception, IniParsingException {
        ConfigurationImage base = ltftCorrecting(shapedVe(image(true)));
        base.getContent()[138] = 2;
        ride(base, r -> {
            r.override = true;
            r.begin();
            r.pane.settings.setSelectedIndex(2);
            assertTrue(r.pane.diagnostics.getText().contains("using applied LTFT"), r.pane.diagnostics.getText());
            assertTrue(Ride.ve(r.ram, 0, 2000, 50) > 50);
            verify(r.ecu, never()).readFromPage(anyInt(), anyInt(), anyInt());
        });
    }

    private void ride(java.util.function.Consumer<Ride> scenario) throws Exception, IniParsingException {
        ride(shapedVe(image(true)), scenario);
    }

    private void ride(ConfigurationImage start, java.util.function.Consumer<Ride> scenario) throws Exception, IniParsingException {
        IniFileModel model = ini();
        SwingUtilities.invokeAndWait(() -> {
            Ride ride = new Ride(model, start);
            try {
                scenario.accept(ride);
            } finally {
                ride.pane.pauseFeed();
            }
        });
    }

    private static final class Ride {
        final UIContext context = new UIContext();
        final com.rusefi.core.preferences.storage.Node settings = new com.rusefi.core.preferences.storage.Node();
        final BinaryProtocol ecu = mock(BinaryProtocol.class);
        final ConfigurationImage start;
        final Random random = new Random(207);
        final VeAutotunePane pane;
        ConfigurationImage ram;
        long millis;
        long editedAt;
        int burns;
        final java.util.List<ConfigurationImage> copies = new java.util.ArrayList<>();

        Ride(IniFileModel model, ConfigurationImage start) {
            this.start = start;
            ram = start;
            when(ecu.getControllerConfiguration()).thenAnswer(call -> ram);
            context.iniFileState.setIniFileModelForTest(model);
            context.getLinkManager().setBinaryProtocolForTests(ecu);
            context.fireConfigImageChanged(start);
            context.setGroupedTuneEditor((edit, group) -> {
                ConfigurationImage next = context.getCurrentConfigurationImage().clone();
                edit.accept(next);
                editedAt = millis;
                context.fireConfigImageChanged(next);
                return true;
            });
            context.setTuneBurner(failed -> burns++, () -> false, () -> true);
            pane = new VeAutotunePane(context, () -> millis, settings, () -> {});
            pane.startCopy = new VeStartCopy((pages, ini) -> copies.add(pages.get(0)), Runnable::run, Runnable::run);
            pane.refresh();
        }

        boolean override;
        double rearTrim;
        double frontTrim;
        boolean leanPull;
        boolean onTarget;
        boolean pauseAtEdit;
        boolean invalidSensors;

        void begin() {
            hold(2000, 50, 2);
            pane.startLive(pane.session, new boolean[]{true, true});
            hold(2000, 50, 5);
        }

        void checkEndpoint(String scenario, int band) {
            String key = "pane-" + scenario + "-band-" + band;
            java.util.Properties references = new java.util.Properties();
            try (java.io.InputStream in = getClass().getResourceAsStream("pane-ve.properties")) {
                assertNotNull(in);
                references.load(in);
            } catch (java.io.IOException failure) {
                throw new AssertionError(failure);
            }
            String[] expected = references.getProperty(key).split(",");
            assertEquals(40, expected.length);
            ByteBuffer data = ByteBuffer.wrap(ram.getContent()).order(ByteOrder.LITTLE_ENDIAN);
            for (int cell = 0; cell < expected.length; cell++) {
                // The pane samples on EDT ticks. Allow one stored increment of VE.
                assertEquals(Integer.parseInt(expected[cell]), data.getShort(18 + 2 * cell), 1,
                    key + " cell " + cell);
            }
        }

        void secondStart(int band) {
            pane.limits.band.setText(Integer.toString(band));
            pane.limits.use.doClick(0);
            hold(2000, 50, 2);
            pane.startLive(pane.session, new boolean[]{true, true});
            hold(2000, 50, 5);
            pane.runLive.doClick(0);
            hold(3000, 50, 1);
            assertEquals(1, burns);
            context.publishTuneBurn(ram, true);
            hold(3000, 50, 3);
            ConfigurationImage first = ram.clone();
            pane.startLive(pane.session, new boolean[]{true, true});
            hold(3000, 50, 5);
            hold(3000, 70, 5);
            pane.runLive.doClick(0);
            hold(3000, 70, 1);
            assertTrue(ve(ram, 0, 3000, 70) > ve(first, 0, 3000, 70));
            assertTrue(ve(ram, 1, 3000, 70) < ve(first, 1, 3000, 70));
            assertEquals(2, burns);
            checkEndpoint("second-start", band);
            assertEquals(2, copies.size());
            assertArrayEquals(start.getContent(), copies.get(0).getContent());
            assertArrayEquals(first.getContent(), copies.get(1).getContent());
            context.publishTuneBurn(ram, true);
            pane.restoreStart(pane.previousRun, message -> true);
            hold(3000, 70, 1);
            assertArrayEquals(first.getContent(), ram.getContent());
        }

        void walk(int band) {
            pane.limits.band.setText(Integer.toString(band));
            pane.limits.use.doClick(0);
            hold(2000, 50, 2);
            pane.startLive(pane.session, new boolean[]{true, true});
            hold(2000, 50, 5);
            hold(4000, 50, 5);
            hold(3400, 58, 5);
            hold(3000, 90, 5);
            pane.runLive.doClick(0);
            hold(3000, 90, 1);
            checkEndpoint("start-stop-burn", band);
            assertEquals(55, ve(ram, 0, 2000, 50), .11);
            String field = pane.session.snapshot().tables.get(0).name;
            double confirmed = ve(ram, 0, 2000, 50);
            assertNotNull(pane.memory.at(field, 1, 1, confirmed));
            VeAutotunePane reopened = new VeAutotunePane(context, () -> millis, settings, () -> {});
            try {
                reopened.refresh();
                assertNotNull(reopened.memory.at(field, 1, 1, confirmed));
            } finally {
                reopened.pauseFeed();
            }
            assertEquals(55.2, ve(ram, 1, 2000, 50), .11);
            assertEquals(59.3, ve(ram, 0, 4000, 50), .11);
            assertEquals(59, ve(ram, 1, 4000, 50), .11);
            assertEquals(band == 2 ? 55.8 : 58.1, ve(ram, 1, 3000, 50), .11);
            assertEquals(band == 2 ? 63.7 : 63, ve(ram, 0, 3000, 70), .11);
            assertEquals(74.7, ve(ram, 0, 3000, 90), .11);
            assertEquals(71.8, ve(ram, 1, 3000, 90), .11);
            assertEquals(1, burns);
            context.publishTuneBurn(ram, true);
            pane.restoreStart(pane.previousRun, message -> {
                assertTrue(message.contains("reduces VE"));
                assertTrue(message.contains("engine may be running"));
                return false;
            });
            assertNotNull(pane.previousRun);
            pane.pending.offer(1000 + millis, System.nanoTime(), frame(true, 0, 50, 1, 1));
            pane.restoreStart(pane.previousRun, message -> {
                assertFalse(message.contains("engine may be running"));
                pane.pending.offer(1040 + millis, System.nanoTime(), frame(true, 2000, 50, 1, 1));
                return true;
            });
            assertNotNull(pane.previousRun);
            assertTrue(pane.applyState.getText().contains("Engine state changed"));
            pane.restoreStart(pane.previousRun, message -> true);
            hold(3000, 90, 1);
            assertArrayEquals(start.getContent(), ram.getContent());
            checkEndpoint("restore", band);
            assertNull(pane.memory.at(field, 1, 1, confirmed));
        }

        void hold(double rpm, double load, int seconds) {
            long end = millis + seconds * 1000L;
            while (millis < end) {
                tick(rpm, load);
                if (pauseAtEdit && editedAt > 0) {
                    return;
                }
            }
        }

        void tick(double rpm, double load) {
            for (int i = 0; i < 3; i++) {
                millis += 40;
                double rear = ve(ram, 0, rpm, load);
                double front = ve(ram, 1, rpm, load);
                Map<String, Double> values = frame(true, rpm, load, leanPull ? 1.25 :
                    (1.10 / (1 + (override ? .02 : rearTrim))) * ve(start, 0, rpm, load) / rear * (1 + .004 * random.nextGaussian()),
                    (.92 / (1 + (override ? -.03 : frontTrim))) * ve(start, 1, rpm, load) / front * (1 + .004 * random.nextGaussian()));
                if (onTarget) {
                    values = frame(true, rpm, load, 1 / (1 + rearTrim), 1 / (1 + frontTrim));
                }
                values.put("ltftLoadPending", 0.0);
                values.put("ltftLoadError", 0.0);
                if (override || rearTrim != 0 || frontTrim != 0) {
                    values.put("ltftCorrecting", 1.0);
                    values.put("ltftCorrection1", override ? 2.0 : 100 * rearTrim);
                    values.put("ltftCorrection2", override ? -3.0 : 100 * frontTrim);
                }
                if (invalidSensors) {
                    values.put("wb1isValid", 0.0);
                    values.put("wb2isValid", 0.0);
                }
                values.put("isTuningNow", 1.0);
                values.put("currentVe", rear);
                values.put("ve2value", front);
                if (pane.pending != null) {
                    pane.pending.offer(1000 + millis, System.nanoTime(), values);
                }
            }
            if (millis - editedAt >= 300) {
                ram = context.getCurrentConfigurationImage();
            }
            pane.refresh();
        }

        static double ve(ConfigurationImage image, int bank, double rpm, double load) {
            ByteBuffer data = ByteBuffer.wrap(image.getContent()).order(ByteOrder.LITTLE_ENDIAN);
            Double[][] grid = new Double[4][5];
            for (int i = 0; i < 20; i++) {
                grid[i / 5][i % 5] = data.getShort(18 + bank * 40 + 2 * i) * .1;
            }
            return TableRebin.lookup(new Double[]{1000., 2000., 3000., 4000., 5000.},
                new Double[]{30., 50., 70., 90.}, grid, rpm, load);
        }
    }
}
