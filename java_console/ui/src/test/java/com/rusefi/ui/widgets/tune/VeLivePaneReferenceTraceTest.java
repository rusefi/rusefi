package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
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

class VeLivePaneReferenceTraceTest {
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
        ride(Ride::secondStart);
    }

    private void ride(java.util.function.Consumer<Ride> scenario) throws Exception, IniParsingException {
        IniFileModel model = ini();
        SwingUtilities.invokeAndWait(() -> {
            Ride ride = new Ride(model);
            try {
                scenario.accept(ride);
            } finally {
                ride.pane.pauseFeed();
            }
        });
    }

    private static final class Ride {
        final UIContext context = new UIContext();
        final BinaryProtocol ecu = mock(BinaryProtocol.class);
        final ConfigurationImage start = shapedVe(image(true));
        final Random random = new Random(207);
        final VeAutotunePane pane;
        ConfigurationImage ram = start;
        long millis;
        long editedAt;
        int burns;
        final java.util.List<ConfigurationImage> copies = new java.util.ArrayList<>();

        Ride(IniFileModel model) {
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
            pane = new VeAutotunePane(context, () -> millis);
            pane.startCopy = new VeStartCopy((pages, ini) -> copies.add(pages.get(0)), Runnable::run, Runnable::run);
            pane.refresh();
        }

        void secondStart() {
            hold(2000, 50, 2);
            pane.startLive(pane.session, new boolean[]{true, true});
            hold(2000, 50, 5);
            pane.runLive.doClick(0);
            hold(3000, 50, 1);
            pane.burn.confirm(ecu, ram);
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
            assertEquals(1, burns);
            pane.burn.confirm(ecu, ram);
            assertEquals(2, burns);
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
            // Endpoints from ve-autotune's pane-start-stop-burn traces.
            assertEquals(55, ve(ram, 0, 2000, 50), .11);
            assertEquals(55.2, ve(ram, 1, 2000, 50), .11);
            assertEquals(59.3, ve(ram, 0, 4000, 50), .11);
            assertEquals(59, ve(ram, 1, 4000, 50), .11);
            assertEquals(band == 2 ? 55.8 : 58.1, ve(ram, 1, 3000, 50), .11);
            assertEquals(band == 2 ? 63.7 : 63, ve(ram, 0, 3000, 70), .11);
            assertEquals(74.7, ve(ram, 0, 3000, 90), .11);
            assertEquals(71.8, ve(ram, 1, 3000, 90), .11);
            assertEquals(0, burns);
            pane.burn.confirm(ecu, ram);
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
        }

        void hold(double rpm, double load, int seconds) {
            long end = millis + seconds * 1000L;
            while (millis < end) {
                for (int i = 0; i < 3; i++) {
                    millis += 40;
                    double rear = ve(ram, 0, rpm, load);
                    double front = ve(ram, 1, rpm, load);
                    Map<String, Double> values = frame(true, rpm, load,
                        1.10 * ve(start, 0, rpm, load) / rear * (1 + .004 * random.nextGaussian()),
                        .92 * ve(start, 1, rpm, load) / front * (1 + .004 * random.nextGaussian()));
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
