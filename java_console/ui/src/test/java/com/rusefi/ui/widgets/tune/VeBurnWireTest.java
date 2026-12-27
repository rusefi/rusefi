package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageMetaVersion0_0;
import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.opensr5.io.DataListener;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.BinaryProtocolLocalCache;
import com.rusefi.binaryprotocol.IncomingDataBuffer;
import com.rusefi.binaryprotocol.IoHelper;
import com.rusefi.config.generated.Integration;
import com.rusefi.core.SensorCentral;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.ConnectionStatusValue;
import com.rusefi.io.serial.AbstractIoStream;
import com.rusefi.ui.TuningPane;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * [tag:ve_burn] The tab, Tuning with its toolbar and the console's own {@link BinaryProtocol} against an ECU that is
 * only a wire with a RAM and a flash: "Burned" stands on the tab only when the ECU took a burn packet after the last
 * write, also on a connection that has seen no write.
 */
class VeBurnWireTest {
    private static final boolean METRIC = true;
    private static final String BURNED = "Burned";

    /** What outlives a connection: the ECU itself. */
    private static final class Ecu {
        final byte[] ram;
        final byte[] flash;
        /** Burn packets that came in, and those the ECU took. */
        volatile int burnsAsked;
        volatile int burnsTaken;
        /** The next burn packets the ECU refuses. */
        volatile int refuse;
        /** Holds the burn packets that come in from now on until it is opened; null for none. */
        volatile CountDownLatch burnGate;
        /** The same for reads of the main page. */
        volatile CountDownLatch readGate;
        /** Holds the answers to writes the RAM took from now on until it is opened; null for none. */
        volatile CountDownLatch writeAnswerGate;
        /** Writes at or above this offset land in the RAM, but their answer is lost. */
        volatile int unansweredFrom = Integer.MAX_VALUE;
        volatile int writes;
        /** The console read the whole main page: it asks for its checksum then. */
        volatile int pagesRead;

        Ecu(byte[] image) {
            ram = image.clone();
            flash = image.clone();
        }

        synchronized boolean flashIsRam() {
            return Arrays.equals(ram, flash);
        }

        /** Another ECU, or this one with another tune: RAM and flash hold it. */
        synchronized void reset(byte[] image) {
            System.arraycopy(image, 0, ram, 0, ram.length);
            System.arraycopy(image, 0, flash, 0, flash.length);
        }

        /** The ECU's answer to one request; null for none. */
        synchronized byte[] answer(byte[] request) {
            char opcode = (char) request[2];
            if (opcode == Integration.TS_BURN_COMMAND) {
                burnsAsked++;
                assertEquals(0, word(request, 3), "the main page");
                if (refuse > 0) {
                    refuse--;
                    return new byte[]{(byte) Integration.TS_RESPONSE_UNRECOGNIZED_COMMAND};
                }
                System.arraycopy(ram, 0, flash, 0, ram.length);
                burnsTaken++;
                return new byte[]{(byte) Integration.TS_RESPONSE_BURN_OK};
            }
            if (opcode == Integration.TS_CRC_CHECK_COMMAND) {
                pagesRead++;
                return ByteBuffer.allocate(5).put((byte) Integration.TS_RESPONSE_OK).putInt(IoHelper.getCrc32(ram))
                    .array();
            }
            // page, offset and count, two bytes each, after the opcode
            int offset = word(request, 5);
            int count = word(request, 7);
            if (opcode == Integration.TS_CHUNK_WRITE_COMMAND) {
                System.arraycopy(request, 9, ram, offset, count);
                writes++;
                return offset >= unansweredFrom ? null : new byte[]{(byte) Integration.TS_RESPONSE_OK};
            }
            byte[] data = new byte[count + 1];
            data[0] = (byte) Integration.TS_RESPONSE_OK;
            if (readsMainPage(request)) {
                System.arraycopy(ram, offset, data, 1, count);
            }
            return data;
        }

        static boolean readsMainPage(byte[] request) {
            return (char) request[2] == Integration.TS_READ_COMMAND && word(request, 3) == 0;
        }

        private static int word(byte[] bytes, int at) {
            return (bytes[at] & 0xFF) | (bytes[at + 1] & 0xFF) << 8;
        }
    }

    private static final class Wire extends AbstractIoStream {
        private final Ecu ecu;
        private final IncomingDataBuffer buffer = createDataBuffer();
        private final ExecutorService replies = Executors.newSingleThreadExecutor();
        private DataListener listener;

        Wire(Ecu ecu) {
            this.ecu = ecu;
        }

        @Override
        public void setInputListener(DataListener listener) {
            this.listener = listener;
        }

        @Override
        public IncomingDataBuffer getDataBuffer() {
            return buffer;
        }

        @Override
        public void write(byte[] bytes) throws java.io.IOException {
            super.write(bytes);
            byte[] request = bytes.clone();
            replies.execute(() -> {
                CountDownLatch gate = (char) request[2] == Integration.TS_BURN_COMMAND ? ecu.burnGate
                    : Ecu.readsMainPage(request) ? ecu.readGate : null;
                if (gate != null) {
                    try {
                        gate.await();
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                byte[] answer = ecu.answer(request);
                CountDownLatch answerGate = (char) request[2] == Integration.TS_CHUNK_WRITE_COMMAND
                    ? ecu.writeAnswerGate : null;
                if (answerGate != null) {
                    try {
                        assertTrue(answerGate.await(30, TimeUnit.SECONDS), "the answer to the write is let through");
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                if (answer != null && !isClosed()) {
                    listener.onDataArrived(IoHelper.makeCrc32Packet(answer));
                }
            });
        }
    }

    private final UIContext context = new UIContext();
    private final List<String> log = Collections.synchronizedList(new ArrayList<>());
    private final List<String> loud = Collections.synchronizedList(new ArrayList<>());
    private IniFileModel ini;
    private Ecu ecu;
    private Wire wire;
    private BinaryProtocol link;
    private TuningPane tuning;
    private VeAutotunePane pane;
    private double time;
    /** {@link #tick} looks whether "Burned" is true. */
    private boolean wordWatched = true;

    private interface Step {
        void run() throws Throwable;
    }

    private static void onEdt(Step step) throws Exception {
        Throwable[] thrown = new Throwable[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                step.run();
            } catch (Throwable e) {
                thrown[0] = e;
            }
        });
        if (thrown[0] != null) {
            throw new AssertionError(thrown[0]);
        }
    }

    private void connect() {
        connect(true);
    }

    /** @param read the console has the ECU's tune at once; else {@link #linkIsBackUnread} reads it */
    private void connect(boolean read) {
        wire = new Wire(ecu);
        link = new BinaryProtocol(context.getLinkManager(), wire) {
            /** A controller with pages, as the rusEFI INIs have it; the made-up INI says nothing of it. */
            @Override
            public boolean isSinglePageController() {
                return false;
            }
        };
        link.setIniFileForUnitTest(ini);
        if (read) {
            link.setConfigurationImage(ConfigurationImageTestHelper.newLittleEndian(ecu.ram.clone()));
        }
        context.getLinkManager().setBinaryProtocolForTests(link);
    }

    @BeforeEach
    void open() throws Throwable {
        ini = VeAutotuneTestModel.pageRefreshIni();
        ecu = new Ecu(VeAutotuneTestModel.image(METRIC).getContent());
        onEdt(() -> {
            context.getLinkManager().setNotifyGlobalStatusOnClose(false);
            context.iniFileState.setIniFileModelForTest(ini);
            connect();
            tuning = new TuningPane(context);
            tuning.setErrorHandler(loud::add);
            burnThrough(() -> tuning, () -> tuning);
            context.setTuneEditor(tuning::applyEdit);
            context.fireConfigImageChanged(link.getControllerConfiguration().clone());
            pane = new VeAutotunePane(context, VeOldLimits.node());
            pane.liveClock = () -> time;
            pane.wallClock = () -> Math.round(time * 1000);
            pane.messageLog = log::add;
            pane.liveChooser = (parent, tables, initial, text) -> new boolean[]{true, true};
            pane.restoreConfirm = (parent, text) -> true;
            pane.refresh();
        });
    }

    @AfterEach
    void close() throws Exception {
        if (ecu.readGate != null) {
            ecu.readGate.countDown();
        }
        onEdt(() -> {
            pane.displayabilityLost(false);
            tuning.destroy();
            ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.NOT_CONNECTED);
            context.getLinkManager().close();
        });
        wire.close();
        wire.replies.shutdownNow();
    }

    /** One tick of the tab; whatever happens, "Burned" is only there when the flash holds the ECU's RAM. */
    private void tick(Map<String, Double> frame) throws Exception {
        onEdt(() -> {
            time += VeAutotunePane.TEST_FRAME_SECONDS;
            if (frame != null) {
                pane.showFrame(frame);
            }
            pane.refresh();
            pane.tickApply(time);
            if (wordWatched && BURNED.equals(line())) {
                assertTrue(ecu.burnsTaken > 0 && ecu.flashIsRam(), "\"Burned\", but the ECU took " + ecu.burnsTaken
                    + " burns, and its flash holds " + (ecu.flashIsRam() ? "" : "not ") + "what it runs");
            }
        });
        Thread.sleep(10);
    }

    private void ticks(Map<String, Double> frame, double seconds) throws Exception {
        for (double t = 0; t < seconds; t += VeAutotunePane.TEST_FRAME_SECONDS) {
            tick(frame);
        }
    }

    private void until(Map<String, Double> frame, BooleanSupplier done, String what) throws Exception {
        long end = System.currentTimeMillis() + 30_000;
        boolean[] is = new boolean[1];
        while (true) {
            onEdt(() -> is[0] = done.getAsBoolean());
            if (is[0]) {
                return;
            }
            assertTrue(System.currentTimeMillis() < end, () -> what + ": line \"" + line() + "\", live \""
                + pane.liveState.getText() + "\", log " + log + ", burns " + ecu.burnsAsked + "/" + ecu.burnsTaken);
            tick(frame);
        }
    }

    private String line() {
        return pane.burnArea.text();
    }

    private static Map<String, Double> lean() {
        return frame(METRIC, 2000, 50, 1.08, 1.08);
    }

    private static Map<String, Double> right() {
        return frame(METRIC, 2000, 50, 1.0, 1.0);
    }

    private void press(JButton button) throws Exception {
        onEdt(() -> {
            assertTrue(button.isEnabled());
            button.doClick();
        });
    }

    /**
     * Live tuning wrote to the ECU's RAM, all of it acknowledged, none of it burned. What the readings so far made due
     * went out as well, so nothing more is written until frames come again.
     */
    private void wroteLive() throws Exception {
        ticks(lean(), 1);
        press(pane.start);
        until(lean(), () -> ecu.writes > 0, "a live write");
        everyWriteIsTakenIn();
        assertUnburned();
    }

    /** No frames come until nothing more is due. */
    private void everyWriteIsTakenIn() throws Exception {
        double[] quietFrom = {time};
        until(null, () -> {
            if (pane.writer.inFlight()) {
                quietFrom[0] = time;
            }
            return time - quietFrom[0] > 3 * VeLiveWriter.WRITE_INTERVAL;
        }, "every write is taken in");
    }

    private static Map<String, Double> elsewhere() {
        return frame(METRIC, 3000, 70, 1.08, 1.08);
    }

    /** Live tuning wrote to other cells than those of {@link #wroteLive} as well. */
    private void wroteElsewhere() throws Exception {
        int before = ecu.writes;
        until(elsewhere(), () -> ecu.writes > before && !pane.writer.inFlight(), "a write to other cells");
        everyWriteIsTakenIn();
        assertUnburned();
    }

    /** Live tuning wrote, the tab's button burned it, and the session goes on. */
    private void burnedLive() throws Exception {
        wroteLive();
        press(pane.burn);
        until(null, () -> BURNED.equals(line()), "burned");
        assertTrue(pane.liveActive() && ecu.flashIsRam());
    }

    private boolean editASetting() {
        return tuning.applyEdit(image -> image.getContent()[VeAutotuneTestModel.SPARE_OFFSET] ^= 1);
    }

    private void assertUnburned() throws Exception {
        onEdt(() -> {
            assertFalse(ecu.flashIsRam());
            assertTrue(line().contains("not burned yet"), line());
            assertTrue(pane.burn.isEnabled());
        });
    }

    private void loseLink() throws Exception {
        onEdt(() -> {
            wire.close();
            context.getLinkManager().setBinaryProtocolForTests(null);
            ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.NOT_CONNECTED);
            pane.refresh();
        });
    }

    /** The ECU kept its power, so its RAM: a new connection reads it. */
    private void linkIsBack() throws Exception {
        onEdt(this::connect);
        onEdt(() -> ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.CONNECTED));
        onEdt(() -> { });
        onEdt(() -> pane.refresh());
    }

    /** Tuning's own button. */
    private static JButton toolbarBurn(Container container) {
        return toolbarButton(container, "Burn to ECU");
    }

    private static JButton toolbarButton(Container container, String name) {
        for (Component child : container.getComponents()) {
            if (child instanceof JButton && name.equals(child.getAccessibleContext().getAccessibleName())) {
                return (JButton) child;
            }
            JButton inside = child instanceof Container ? toolbarButton((Container) child, name) : null;
            if (inside != null) {
                return inside;
            }
        }
        return null;
    }

    @Test
    void stopBurnsWithOnePacket() throws Exception {
        wroteLive();
        press(pane.start);
        until(null, () -> BURNED.equals(line()), "burned");
        assertEquals(1, ecu.burnsAsked);
        assertTrue(ecu.flashIsRam());
        assertTrue(log.isEmpty() && loud.isEmpty(), log + " " + loud);
    }

    /** Live tuning wrote, the link dropped and came back, nothing was written since: Stop. */
    @Test
    void stopAfterAReconnectBurnsWhatWasWrittenBefore() throws Exception {
        wroteLive();
        loseLink();
        ticks(null, 0.5);
        linkIsBack();
        until(null, () -> pane.liveActive() && pane.burn.isEnabled(), "live again");
        assertUnburned();
        press(pane.start);
        until(null, () -> BURNED.equals(line()), "the burn is through");
        assertEquals(1, ecu.burnsAsked, "burn packets on the wire; line \"" + line() + "\"");
        assertEquals(1, ecu.burnsTaken);
        assertTrue(ecu.flashIsRam());
        assertEquals(BURNED, line());
        assertTrue(log.isEmpty() && loud.isEmpty(), log + " " + loud);
    }

    /** Stop's burn fails, the link closes and comes back: the button burns. */
    @Test
    void theButtonAfterAFailedBurnAndAReconnectBurns() throws Exception {
        wroteLive();
        ecu.refuse = Integer.MAX_VALUE;
        press(pane.start);
        until(null, () -> !log.isEmpty(), "the burn fails");
        assertTrue(loud.isEmpty(), loud.toString());
        ecu.refuse = 0;
        loseLink();
        ticks(null, 0.5);
        linkIsBack();
        ticks(right(), 0.5);
        assertUnburned();
        int before = ecu.burnsAsked;
        press(pane.burn);
        until(null, () -> BURNED.equals(line()), "the burn is through");
        assertEquals(before + 1, ecu.burnsAsked, "burn packets on the wire; line \"" + line() + "\"");
        assertEquals(1, ecu.burnsTaken);
        assertTrue(ecu.flashIsRam());
        assertEquals(BURNED, line());
    }

    /**
     * The ECU kept its power and is back while Tuning holds an edit it has not got: it still runs the cells its flash
     * lacks. The line says so, and one press of the button burns them.
     */
    private void backWithTheCellsUnburned(byte[] ran) throws Exception {
        ticks(null, 0.5);
        linkIsBack();
        ticks(right(), 0.5);
        onEdt(() -> assertFalse(pane.liveActive()));
        assertArrayEquals(ran, ecu.ram, "the ECU still runs the cells");
        assertUnburned();
        onEdt(() -> assertTrue(line().matches("\\d+ cells not burned yet\\. Press Burn to ECU to keep them\\."), line()));
        int before = ecu.burnsAsked;
        press(pane.burn);
        until(null, () -> BURNED.equals(line()), "the burn is through");
        assertEquals(before + 1, ecu.burnsAsked);
        assertTrue(ecu.flashIsRam());
        assertEquals(BURNED, line());
    }

    @Test
    void aSettingEditedWhileTheLinkIsAwayDoesNotForgetTheUnburnedCells() throws Exception {
        wroteLive();
        wroteElsewhere();
        byte[] ran = ecu.ram.clone();
        loseLink();
        onEdt(() -> assertTrue(editASetting()));
        backWithTheCellsUnburned(ran);
    }

    @Test
    void undoWhileTheLinkIsAwayDoesNotForgetTheUnburnedCells() throws Exception {
        wroteLive();
        wroteElsewhere();
        byte[] ran = ecu.ram.clone();
        loseLink();
        press(toolbarButton(tuning.getContent(), "Undo"));
        backWithTheCellsUnburned(ran);
    }

    /** Edited just before the link goes, so Tuning never sent it. */
    @Test
    void aSettingEditedAsTheLinkGoesDoesNotForgetTheUnburnedCells() throws Exception {
        wroteLive();
        wroteElsewhere();
        byte[] ran = ecu.ram.clone();
        onEdt(() -> {
            assertTrue(editASetting());
            wire.close();
            context.getLinkManager().setBinaryProtocolForTests(null);
            ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.NOT_CONNECTED);
            pane.refresh();
        });
        backWithTheCellsUnburned(ran);
    }

    @Test
    void aSettingEditedAfterARefusedBurnDoesNotForgetTheUnburnedCells() throws Exception {
        wroteLive();
        wroteElsewhere();
        ecu.refuse = 2;
        press(pane.start);
        until(null, () -> !log.isEmpty(), "the burn fails");
        byte[] ran = ecu.ram.clone();
        loseLink();
        onEdt(() -> assertTrue(editASetting()));
        backWithTheCellsUnburned(ran);
    }

    /** The same edit, but the ECU lost its power: it runs what its flash holds. */
    @Test
    void anEcuThatRestartedWhileASettingWasEditedHasNoUnburnedCells() throws Exception {
        wroteLive();
        wroteElsewhere();
        loseLink();
        onEdt(() -> assertTrue(editASetting()));
        System.arraycopy(ecu.flash, 0, ecu.ram, 0, ecu.ram.length);
        ticks(null, 0.5);
        linkIsBack();
        ticks(right(), 0.5);
        onEdt(() -> {
            assertEquals("", line());
            assertTrue(pane.burn.isEnabled());
            assertFalse(pane.liveActive());
        });
        assertEquals(0, ecu.burnsAsked);
    }

    /** Burned, written on, then Undo in Manual write mode: the ECU runs the undone cells until Tuning may write. */
    private void undoneInManual() throws Exception {
        burnedLive();
        // One write, so that Undo goes back to the burned VE.
        int before = ecu.writes;
        until(elsewhere(), () -> ecu.writes > before && !pane.writer.inFlight(), "a write to other cells");
        onEdt(() -> context.tuneWriteSettings.setManual(true));
        ticks(null, 0.5);
        press(toolbarButton(tuning.getContent(), "Undo"));
        ticks(null, 0.5);
        assertUnburned();
    }

    @Test
    void undoInManualWriteModeIsNotCalledBurned() throws Exception {
        try {
            undoneInManual();
            press(pane.burn);
            until(null, () -> BURNED.equals(line()), "the burn is through");
            assertEquals(2, ecu.burnsTaken);
            assertTrue(ecu.flashIsRam());
            assertEquals(BURNED, line());
        } finally {
            onEdt(() -> context.tuneWriteSettings.setManual(false));
        }
    }

    /** The link goes and comes back: the word stays away until the ECU runs the burned VE again. */
    @Test
    void undoInManualWriteModeIsNotCalledBurnedWhileTheLinkIsAway() throws Exception {
        try {
            undoneInManual();
            loseLink();
            ticks(null, 0.5);
            onEdt(() -> assertTrue(line().contains("not burned yet"), line()));
        } finally {
            onEdt(() -> context.tuneWriteSettings.setManual(false));
        }
    }

    /** Tuning may write again and sends the undo: the ECU runs the burned VE, without another burn. */
    @Test
    void undoIsBurnedOnceTheEcuRunsTheBurnedVeAgain() throws Exception {
        try {
            undoneInManual();
            press(toolbarButton(tuning.getContent(), TuningToolbarWidget.WRITE));
            until(null, () -> BURNED.equals(line()), "the undo is written");
            assertEquals(1, ecu.burnsAsked);
            onEdt(() -> assertTrue(pane.burn.isEnabled()));
        } finally {
            onEdt(() -> context.tuneWriteSettings.setManual(false));
        }
    }

    /**
     * Burned, then a live write the ECU took but whose answer is out, and Undo in Tuning.
     * @param live the session goes on, and may write the cells again; else Reset data ended it before Undo
     */
    private void undoneOverAWriteOnItsWay(boolean live) throws Exception {
        burnedLive();
        ecu.writeAnswerGate = new CountDownLatch(1);
        int before = ecu.writes;
        until(elsewhere(), () -> ecu.writes > before, "a write");
        if (!live) {
            press(pane.reset);
        }
        onEdt(() -> assertTrue(pane.writer.inFlight()));
        press(toolbarButton(tuning.getContent(), "Undo"));
        ticks(null, 0.5);
        assertUnburned();
    }

    @Test
    void undoOverAWriteOnItsWayIsNotCalledBurnedUntilTheEcuTookTheUndo() throws Exception {
        undoneOverAWriteOnItsWay(false);
        ecu.writeAnswerGate.countDown();
        until(null, () -> BURNED.equals(line()), "the undo is taken");
        assertEquals(1, ecu.burnsAsked);
        onEdt(() -> assertTrue(pane.burn.isEnabled()));
    }

    /** The answer never comes and the link goes: what the ECU holds is not known until it is back. */
    @Test
    void undoOverAWriteWhoseAnswerIsLostWithTheLinkIsNotCalledBurned() throws Exception {
        undoneOverAWriteOnItsWay(true);
        loseLink();
        ticks(null, 0.5);
        onEdt(() -> assertTrue(line().contains("not burned yet"), line()));
        ecu.writeAnswerGate = null;
        linkIsBack();
        ticks(right(), 0.5);
        assertUnburned();
        press(pane.burn);
        until(null, () -> BURNED.equals(line()), "the burn is through");
        assertTrue(ecu.flashIsRam());
        assertEquals(BURNED, line());
    }

    /** Undone before Tuning sent it: the ECU never ran it, so the burn before it still counts. */
    @Test
    void undoOfAWriteThatNeverWentOutLeavesTheBurn() throws Exception {
        burnedLive();
        int before = ecu.writes;
        onEdt(() -> {
            for (int i = 0; i < 200 && !pane.writer.inFlight(); i++) {
                time += VeAutotunePane.TEST_FRAME_SECONDS;
                pane.showFrame(elsewhere());
                pane.refresh();
            }
            assertTrue(pane.writer.inFlight());
            pane.refresh();
            toolbarButton(tuning.getContent(), "Undo").doClick();
            pane.refresh();
        });
        until(null, () -> BURNED.equals(line()), "burned as before");
        assertEquals(before, ecu.writes);
        assertEquals(1, ecu.burnsAsked);
    }

    /** The word comes with the burn's report, not some looks later: Stop's, the button's and Tuning's own. */
    @Test
    void aTakenBurnIsCalledBurnedAtOnce() throws Exception {
        List<String> said = new ArrayList<>();
        onEdt(() -> context.addTuneBurnTakenListener(image -> said.add(line())));
        burnedLive();
        wroteElsewhere();
        press(toolbarBurn(tuning.getContent()));
        until(null, () -> said.size() == 2, "Tuning's burn is reported");
        int before = ecu.writes;
        until(frame(METRIC, 3000, 50, 1.08, 1.08), () -> ecu.writes > before && !pane.writer.inFlight(), "a third cell");
        everyWriteIsTakenIn();
        press(pane.start);
        until(null, () -> said.size() == 3, "Stop's burn is reported");
        assertEquals(Arrays.asList(BURNED, BURNED, BURNED), said);
        // It stays: tick() looks at the line, and at the flash behind it.
        ticks(right(), 2);
        assertEquals(BURNED, line());
        assertEquals(3, ecu.burnsAsked);
        onEdt(() -> assertTrue(pane.burn.isEnabled()));
    }

    /** Stop with a write out that the ECU took but whose answer was lost with the link; it is back 30 s later. */
    @Test
    void stopWithAWriteOutWhenTheLinkGoesBurnsOnceItIsBack() throws Exception {
        // One edit writes a cell of each table: the answer to the second one, the front's, is the one that is lost.
        ecu.unansweredFrom = ini.getAllIniFields().get("ve2Table").getOffset();
        ticks(lean(), 1);
        press(pane.start);
        until(lean(), () -> ecu.writes == 2, "a live write to each table");
        onEdt(() -> assertTrue(pane.writer.inFlight()));
        press(pane.start);
        loseLink();
        ecu.unansweredFrom = Integer.MAX_VALUE;
        ticks(null, 30);
        assertEquals(0, ecu.burnsAsked);
        linkIsBack();
        until(right(), () -> BURNED.equals(line()), "the burn is through");
        assertEquals(1, ecu.burnsAsked, "burn packets on the wire; line \"" + line() + "\"");
        assertEquals(1, ecu.burnsTaken);
        assertTrue(ecu.flashIsRam());
        assertEquals(BURNED, line());
    }

    /** The ECU asks for its page to be read again, as after an engine preset; the read waits at the gate. */
    private void askForAPageRefresh() throws Throwable {
        onEdt(() -> tuning.setActive(true));
        IniFileModel flag = IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(new ByteArrayInputStream(
            ("signature = \"flag\"\n[OutputChannels]\n" + VeAutotuneTestModel.PAGE_REFRESH_CHANNEL
                + " = bits, U08, 0, [0:0]\n").getBytes(StandardCharsets.UTF_8))), "", mock(IniFileMetaInfo.class));
        ecu.readGate = new CountDownLatch(1);
        for (byte up = 0; up <= 1; up++) {
            SensorCentral.getInstance().grabSensorValues(new byte[]{0, up, 0, 0}, flag, null);
        }
    }

    /** Pressed while the console reads the page again: the ECU takes the burn after that, and the tab hears of it. */
    @Test
    void aBurnPressedWhileThePageIsReadAgainIsHeardOf() throws Throwable {
        wroteLive();
        askForAPageRefresh();
        onEdt(() -> {
            pane.burn.doClick();
            assertEquals(0, ecu.burnsAsked, "the page is still being read");
            ecu.readGate.countDown();
            // This thread takes in the page only once the ECU took the burn.
            long end = System.currentTimeMillis() + 10_000;
            while (ecu.burnsTaken == 0) {
                assertTrue(System.currentTimeMillis() < end, "the burn is taken");
                Thread.sleep(1);
            }
        });
        until(null, () -> !tuning.isBurnInProgress(), "the burn is through");
        assertEquals(1, ecu.pagesRead);
        assertEquals(1, ecu.burnsAsked);
        assertTrue(ecu.flashIsRam());
        onEdt(() -> assertEquals(BURNED, line()));
        onEdt(() -> assertTrue(pane.burn.isEnabled()));
        assertTrue(log.isEmpty() && loud.isEmpty(), log + " " + loud);
    }

    /** The page came in before the burn could go out, so Tuning sends none: the tab hears that and can burn again. */
    @Test
    void aBurnThatAPageReadKeepsFromGoingOutIsHeardOf() throws Throwable {
        wroteLive();
        askForAPageRefresh();
        CountDownLatch read = new CountDownLatch(1);
        CountDownLatch taken = new CountDownLatch(1);
        context.getLinkManager().submit(() -> {
            read.countDown();
            try {
                assertTrue(taken.await(10, TimeUnit.SECONDS), "Tuning took in the page");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        press(pane.start);
        ecu.readGate.countDown();
        assertTrue(read.await(10, TimeUnit.SECONDS));
        assertEquals(1, ecu.pagesRead);
        // Tuning takes in the page.
        onEdt(() -> { });
        taken.countDown();
        until(null, () -> !tuning.isBurnInProgress(), "the burn is through");
        assertEquals(0, ecu.burnsAsked);
        assertUnburned();
        assertEquals(1, log.size(), log.toString());
        assertTrue(log.get(0).startsWith("VE Autotune: not burned. "), log.toString());
        assertTrue(loud.isEmpty(), loud.toString());
        press(pane.burn);
        until(null, () -> BURNED.equals(line()), "the next burn is through");
        assertEquals(1, ecu.burnsAsked);
        assertTrue(ecu.flashIsRam());
        assertEquals(BURNED, line());
    }

    /** One refusal is tried once more, as the console's own burn does. */
    @Test
    void aRefusedBurnIsSentOnceMore() throws Exception {
        wroteLive();
        ecu.refuse = 1;
        press(pane.start);
        until(null, () -> BURNED.equals(line()) || !log.isEmpty(), "the burn is through");
        assertEquals(2, ecu.burnsAsked);
        assertEquals(BURNED, line());
        assertTrue(log.isEmpty() && loud.isEmpty(), log + " " + loud);
    }

    /** No second try where the console's own burn makes none: in a remote session, and once its time is up. */
    @Test
    void theSecondTryKeepsToTheRulesOfTheConsolesOwnBurn() {
        int[] packets = new int[1];
        long[] millis = new long[1];
        BinaryProtocol refusing = new BinaryProtocol(context.getLinkManager(), new Wire(ecu)) {
            @Override
            public boolean burnPage(int page) {
                assertEquals(0, page);
                packets[0]++;
                millis[0] += 4_000;
                return false;
            }
        };
        assertThrows(IllegalStateException.class, () -> TuningToolbarWidget.sendBurn(refusing, true, () -> millis[0]));
        assertEquals(2, packets[0]);
        packets[0] = 0;
        assertThrows(IllegalStateException.class, () -> TuningToolbarWidget.sendBurn(refusing, false, () -> millis[0]));
        assertEquals(1, packets[0], "a remote session");
        packets[0] = 0;
        assertThrows(IllegalStateException.class,
            () -> TuningToolbarWidget.sendBurn(refusing, true, () -> millis[0] * 3));
        assertEquals(1, packets[0], "12 s went by");
        refusing.close();
        packets[0] = 0;
        assertThrows(IllegalStateException.class, () -> TuningToolbarWidget.sendBurn(refusing, true, () -> millis[0]));
        assertEquals(0, packets[0], "a closed link");
    }

    /** A burn the ECU does not take leaves the line, the button and the connection as they are. */
    @Test
    void aBurnTheEcuDoesNotTakeFailsQuietlyAndKeepsTheLink() throws Exception {
        wroteLive();
        ecu.refuse = Integer.MAX_VALUE;
        press(pane.start);
        until(null, () -> !log.isEmpty(), "the burn fails");
        ticks(null, 1);
        assertEquals(2, ecu.burnsAsked, "one more try, no third");
        assertFalse(wire.isClosed(), "the tab does not close the link");
        assertUnburned();
        assertEquals(1, log.size(), log.toString());
        assertTrue(log.get(0).startsWith("VE Autotune: not burned. "), log.toString());
        assertTrue(loud.isEmpty(), loud.toString());
        ecu.refuse = 0;
        press(pane.burn);
        until(null, () -> BURNED.equals(line()), "the burn is through");
        assertEquals(3, ecu.burnsAsked);
        assertEquals(BURNED, line());
    }

    /** Tuning's own button sends nothing on a connection without a write, as ever: the tab does not call it burned. */
    @Test
    void aBurnInTuningThatSendsNothingIsNotBurnedHere() throws Exception {
        press(toolbarBurn(tuning.getContent()));
        until(right(), () -> !tuning.isBurnInProgress(), "the burn is reported");
        assertEquals(0, ecu.burnsAsked, "Tuning's own button is as it was");
        assertEquals("", line(), "nothing was ever burned here: no word");
        wroteLive();
        loseLink();
        ticks(null, 0.5);
        linkIsBack();
        until(null, () -> pane.liveActive() && pane.burn.isEnabled(), "live again");
        press(toolbarBurn(tuning.getContent()));
        until(null, () -> !tuning.isBurnInProgress(), "the burn is reported");
        assertEquals(0, ecu.burnsAsked, "Tuning's own button is as it was");
        tick(null);
        assertUnburned();
        press(pane.start);
        until(null, () -> BURNED.equals(line()), "the burn is through");
        assertEquals(1, ecu.burnsAsked);
        assertEquals(BURNED, line());
    }

    /** Written live, Stop's burn refused, a new connection: 2 cells not burned, and nothing writes by itself. */
    private void unburnedOnANewLink() throws Exception {
        wroteLive();
        ecu.refuse = Integer.MAX_VALUE;
        press(pane.start);
        until(null, () -> !log.isEmpty(), "the burn fails");
        ecu.refuse = 0;
        ecu.burnsAsked = 0;
        loseLink();
        ticks(null, 0.5);
        linkIsBack();
        ticks(null, 0.5);
        assertUnburned();
    }

    /**
     * Tuning's own burn sends nothing; an edit made there meanwhile reaches the ECU before the tab hears of that burn.
     * The edit is no sign that the burn was sent: the flash still lacks the tab's cells.
     */
    @Test
    void anEditTheEcuTookAfterABurnThatSentNothingIsNoBurn() throws Exception {
        unburnedOnANewLink();
        onEdt(() -> {
            toolbarBurn(tuning.getContent()).doClick();
            assertTrue(tuning.applyEdit(image -> image.getContent()[VeAutotuneTestModel.SPARE_OFFSET] ^= 1));
            // What Tuning's upload timer does; this thread hears of the burn only once the upload is through.
            ConfigurationImage edited = context.getCurrentConfigurationImage().clone();
            CountDownLatch uploaded = new CountDownLatch(1);
            context.getLinkManager().submit(() -> {
                link.uploadChangesWithoutBurn(edited);
                uploaded.countDown();
            });
            assertTrue(uploaded.await(10, TimeUnit.SECONDS));
            assertTrue(tuning.isBurnInProgress(), "not heard of yet");
        });
        until(null, () -> !tuning.isBurnInProgress(), "the burn is reported");
        assertEquals(0, ecu.burnsAsked);
        tick(null);
        assertUnburned();
        press(pane.burn);
        until(null, () -> BURNED.equals(line()), "the burn is through");
        assertEquals(1, ecu.burnsAsked);
        assertEquals(BURNED, line());
    }

    /** The console reads the ECU's tune again, which the ECU changed itself: no write, so Tuning's burn sends nothing. */
    @Test
    void aTuneReadAgainIsNoSignOfABurn() throws Exception {
        unburnedOnANewLink();
        onEdt(() -> {
            ecu.ram[VeAutotuneTestModel.SPARE_OFFSET] ^= 1;
            link.setConfigurationImage(ConfigurationImageTestHelper.newLittleEndian(ecu.ram.clone()));
            assertTrue(tuning.applyEdit(image -> image.getContent()[VeAutotuneTestModel.SPARE_OFFSET] ^= 1));
            toolbarBurn(tuning.getContent()).doClick();
        });
        until(null, () -> !tuning.isBurnInProgress(), "the burn is reported");
        assertEquals(0, ecu.burnsAsked);
        tick(null);
        assertUnburned();
    }

    /** The edit went out by itself before Tuning's own burn; another press with nothing new finds the flash as it is. */
    @Test
    void aBurnInTuningAfterAnEditTheEcuAlreadyTookIsBurnedHereToo() throws Exception {
        unburnedOnANewLink();
        int[] taken = new int[1];
        onEdt(() -> context.addTuneBurnTakenListener(image -> taken[0]++));
        int before = ecu.writes;
        onEdt(() -> assertTrue(tuning.applyEdit(image -> image.getContent()[VeAutotuneTestModel.SPARE_OFFSET] ^= 1)));
        until(null, () -> ecu.writes > before, "Tuning sends the edit");
        for (int press = 1; press <= 2; press++) {
            press(toolbarBurn(tuning.getContent()));
            until(null, () -> !tuning.isBurnInProgress(), "the burn is reported");
            assertEquals(1, ecu.burnsAsked, "nothing was written since the first one");
            assertEquals(press, taken[0], "the flash holds this tune");
            assertEquals(BURNED, line());
        }
    }

    /** Tuning's own burn after an edit there does send: then the older cells of the tab are burned with it. */
    @Test
    void aBurnInTuningAfterAnEditThereIsBurnedHereToo() throws Exception {
        wroteLive();
        loseLink();
        ticks(null, 0.5);
        linkIsBack();
        until(null, () -> pane.liveActive() && pane.burn.isEnabled(), "live again");
        onEdt(() -> assertTrue(tuning.applyEdit(image -> image.getContent()[VeAutotuneTestModel.SPARE_OFFSET] ^= 1)));
        press(toolbarBurn(tuning.getContent()));
        until(null, () -> BURNED.equals(line()), "the burn is through");
        assertEquals(1, ecu.burnsAsked);
        assertEquals(BURNED, line());
        // Live tuning goes on: its next writes, on their way or taken, are not in the flash.
        int before = ecu.writes;
        until(frame(METRIC, 3000, 70, 1.08, 1.08), () -> ecu.writes > before && !pane.writer.inFlight(), "a write");
        assertUnburned();
        press(pane.start);
        until(null, () -> BURNED.equals(line()), "Stop's burn is through");
        assertEquals(2, ecu.burnsAsked);
        assertEquals(BURNED, line());
    }

    /** Stop while Tuning's own burn runs, with nothing written since: Stop burns after it all the same. */
    @Test
    void stopWhileTuningBurnsWaitsForThatBurn() throws Exception {
        wroteLive();
        ecu.burnGate = new CountDownLatch(1);
        press(toolbarBurn(tuning.getContent()));
        press(pane.start);
        onEdt(() -> assertTrue(line().contains("not burned yet"), line()));
        ecu.burnGate.countDown();
        until(null, () -> ecu.burnsTaken == 2 && !tuning.isBurnInProgress(), "Stop's own burn is through");
        ticks(null, 1);
        assertEquals(2, ecu.burnsAsked, "Tuning's and Stop's");
        assertEquals(BURNED, line());
        assertTrue(log.isEmpty() && loud.isEmpty(), log + " " + loud);
    }

    /** The same after a reconnect, where Tuning's own burn sends nothing: the tab burns itself once that is over. */
    @Test
    void stopWhileABurnInTuningSendsNothingBurnsAfterIt() throws Exception {
        wroteLive();
        loseLink();
        ticks(null, 0.5);
        linkIsBack();
        until(null, () -> pane.liveActive() && pane.burn.isEnabled(), "live again");
        onEdt(() -> {
            toolbarBurn(tuning.getContent()).doClick();
            pane.start.doClick();
        });
        until(null, () -> BURNED.equals(line()), "the burn is through");
        assertEquals(1, ecu.burnsAsked);
        assertEquals(BURNED, line());
        assertTrue(log.isEmpty() && loud.isEmpty(), log + " " + loud);
    }

    /** A cell written while Tuning's own burn runs, then Stop: a second burn takes it. */
    @Test
    void aWriteDuringABurnInTuningIsBurnedByStop() throws Exception {
        wroteLive();
        ecu.burnGate = new CountDownLatch(1);
        int before = ecu.writes;
        press(toolbarBurn(tuning.getContent()));
        until(frame(METRIC, 3000, 70, 1.08, 1.08), () -> pane.writer.inFlight() || ecu.writes > before, "a write");
        press(pane.start);
        ecu.burnGate.countDown();
        until(null, () -> ecu.burnsTaken == 2 && BURNED.equals(line()), "the burn is through");
        assertEquals(2, ecu.burnsAsked);
        assertEquals(BURNED, line());
        assertTrue(log.isEmpty() && loud.isEmpty(), log + " " + loud);
    }

    /** Nothing was tuned or burned on this connection: one press is one packet, and the line says it. */
    @Test
    void theButtonIsOnWithNothingUnburned() throws Exception {
        ticks(right(), 1);
        for (int press = 1; press <= 2; press++) {
            press(pane.burn);
            int packets = press;
            until(right(), () -> ecu.burnsTaken == packets && !tuning.isBurnInProgress(), "the burn is through");
            assertEquals(press, ecu.burnsAsked);
            onEdt(() -> assertTrue(pane.burn.isEnabled()));
            assertEquals(BURNED, line());
        }
        assertEquals(0, ecu.writes);
        assertTrue(log.isEmpty() && loud.isEmpty(), log + " " + loud);
    }

    /** While a burn runs, the tab's or Tuning's, the button is off; a second press sends no second packet. */
    @Test
    void whileABurnRunsTheButtonIsOff() throws Exception {
        for (boolean own : new boolean[]{true, false}) {
            wroteLiveOrElsewhere(own);
            int before = ecu.burnsAsked;
            ecu.burnGate = new CountDownLatch(1);
            onEdt(() -> {
                (own ? pane.burn : toolbarBurn(tuning.getContent())).doClick();
                if (!own) {
                    pane.refresh();
                }
                assertFalse(pane.burn.isEnabled(), "off at once");
                pane.burn.doClick();
            });
            ticks(null, 0.5);
            onEdt(() -> assertFalse(pane.burn.isEnabled()));
            ecu.burnGate.countDown();
            until(null, () -> BURNED.equals(line()), "burned");
            ticks(null, 1);
            assertEquals(before + 1, ecu.burnsAsked);
            onEdt(() -> assertTrue(pane.burn.isEnabled()));
        }
    }

    private void wroteLiveOrElsewhere(boolean first) throws Exception {
        if (first) {
            wroteLive();
        } else {
            wroteElsewhere();
        }
    }

    @Test
    void stopBurnsAfterASessionThatChangedNoCell() throws Exception {
        ticks(right(), 1);
        press(pane.start);
        ticks(right(), 1);
        onEdt(() -> assertTrue(pane.liveActive()));
        press(pane.start);
        until(right(), () -> BURNED.equals(line()), "burned");
        ticks(right(), 1);
        assertEquals(1, ecu.burnsAsked);
        assertEquals(0, ecu.writes);
    }

    /** Stop without the link burns nothing, also once the ECU is back; the log says so and the button is on then. */
    @Test
    void stopWithoutTheLinkSendsNothing() throws Exception {
        wroteLive();
        loseLink();
        ticks(null, 0.5);
        onEdt(() -> assertFalse(pane.burn.isEnabled()));
        press(pane.start);
        ticks(null, 0.5);
        assertEquals(1, log.size(), log.toString());
        assertTrue(log.get(0).startsWith("VE Autotune: not burned. "), log.toString());
        linkIsBack();
        ticks(right(), 1);
        assertEquals(0, ecu.burnsAsked);
        assertUnburned();
    }

    /** Another change of the working tune's VE than the tab's own. */
    private enum Change { UNDO, EDIT, LOAD }

    private void change(Change change) throws Exception {
        if (change == Change.UNDO) {
            press(toolbarButton(tuning.getContent(), "Undo"));
            return;
        }
        byte[] other = otherTune();
        int cell = ini.getAllIniFields().get("veTable").getOffset();
        onEdt(() -> assertTrue(tuning.applyEdit(image -> {
            if (change == Change.LOAD) {
                System.arraycopy(other, 0, image.getContent(), 0, other.length);
            } else {
                image.getContent()[cell] += 3;
            }
        })));
    }

    /** Stop with a write on its way that the ECU has not answered, then the tune changes: the owed burn goes with it. */
    private void theOwedBurnGoesWithAChange(Change change) throws Exception {
        wroteLive();
        ecu.writeAnswerGate = new CountDownLatch(1);
        int before = ecu.writes;
        until(elsewhere(), () -> ecu.writes > before, "a write");
        onEdt(() -> assertTrue(pane.writer.inFlight()));
        press(pane.start);
        change(change);
        ticks(null, 0.5);
        ecu.writeAnswerGate.countDown();
        until(null, () -> Arrays.equals(ecu.ram, context.getCurrentConfigurationImage().getContent())
            && Arrays.equals(ecu.ram, link.getControllerConfiguration().getContent()), "the change is in the RAM");
        ticks(null, 2);
        assertEquals(0, ecu.burnsAsked);
        assertUnburned();
        press(pane.burn);
        until(null, () -> BURNED.equals(line()), "burned");
        assertEquals(1, ecu.burnsAsked);
    }

    @Test
    void undoDoesNotSendTheBurnThatStopOwes() throws Exception {
        theOwedBurnGoesWithAChange(Change.UNDO);
    }

    @Test
    void anEditDoesNotSendTheBurnThatStopOwes() throws Exception {
        theOwedBurnGoesWithAChange(Change.EDIT);
    }

    @Test
    void aLoadedTuneDoesNotSendTheBurnThatStopOwes() throws Exception {
        theOwedBurnGoesWithAChange(Change.LOAD);
    }

    /** A live write is in the tune and waits for Tuning to send it; {@code then} runs before that. */
    private void aWriteWaits(Step then) throws Exception {
        onEdt(() -> {
            for (int i = 0; i < 200 && !pane.writer.inFlight(); i++) {
                time += VeAutotunePane.TEST_FRAME_SECONDS;
                pane.showFrame(elsewhere());
                pane.refresh();
            }
            assertTrue(pane.writer.inFlight());
            then.run();
        });
    }

    /**
     * Manual write mode is switched on while a live write waits, then Stop: its burn goes out at once, with that write,
     * and nothing is owed, so no later change sends anything.
     */
    private void stopInManualWriteModeOwesNothing(Change later) throws Exception {
        burnedLive();
        int burns = ecu.burnsAsked;
        int writes = ecu.writes;
        try {
            aWriteWaits(() -> context.tuneWriteSettings.setManual(true));
            ticks(null, 0.5);
            assertEquals(writes, ecu.writes, "Manual write mode holds it back");
            byte[] working = context.getCurrentConfigurationImage().getContent().clone();
            press(pane.start);
            ticks(null, 20);
            int burnsAtStop = ecu.burnsAsked;
            int writesAtStop = ecu.writes;
            boolean kept = Arrays.equals(working, ecu.ram) && ecu.flashIsRam();
            String line = line();
            change(later);
            ticks(null, 3);
            assertEquals(burnsAtStop, ecu.burnsAsked, "burns sent by the later change");
            assertEquals(writesAtStop, ecu.writes, "writes sent by the later change");
            assertEquals(burns + 1, burnsAtStop, "Stop's burn");
            assertTrue(writesAtStop > writes, "the write that waited");
            assertTrue(kept, "RAM and flash hold the session's tune");
            assertEquals(BURNED, line);
        } finally {
            onEdt(() -> context.tuneWriteSettings.setManual(false));
        }
    }

    @Test
    void undoAfterStopInManualWriteModeSendsNothing() throws Exception {
        stopInManualWriteModeOwesNothing(Change.UNDO);
    }

    @Test
    void anEditAfterStopInManualWriteModeSendsNothing() throws Exception {
        stopInManualWriteModeOwesNothing(Change.EDIT);
    }

    @Test
    void aLoadedTuneAfterStopInManualWriteModeSendsNothing() throws Exception {
        stopInManualWriteModeOwesNothing(Change.LOAD);
    }

    /** Restore owes its burn until its write went out: in Manual write mode neither goes before Auto is back. */
    @Test
    void restoreInManualWriteModeSendsNothing() throws Exception {
        wroteLive();
        press(pane.start);
        until(null, () -> BURNED.equals(line()), "burned");
        int writes = ecu.writes;
        try {
            onEdt(() -> context.tuneWriteSettings.setManual(true));
            press(pane.restore);
            ticks(null, 20);
            assertEquals(1, ecu.burnsAsked);
            assertEquals(writes, ecu.writes);
        } finally {
            onEdt(() -> context.tuneWriteSettings.setManual(false));
        }
        until(null, () -> ecu.burnsTaken == 2 && BURNED.equals(line()), "Restore's burn");
        assertTrue(ecu.writes > writes);
        assertEquals(2, ecu.burnsAsked);
    }

    /** Stop while a tune review holds a write back; the review ends with another tune, 40 s later. */
    @Test
    void theTuneOfAReviewDoesNotSendTheBurnThatStopOwes() throws Exception {
        burnedLive();
        try {
            ecu.writeAnswerGate = new CountDownLatch(1);
            int before = ecu.writes;
            until(elsewhere(), () -> ecu.writes > before, "a write");
            onEdt(() -> context.setTuneReviewInProgress(true));
            press(pane.start);
            ticks(null, 40);
            onEdt(() -> context.setTuneReviewInProgress(false));
            change(Change.LOAD);
            ecu.writeAnswerGate.countDown();
            ticks(null, 3);
            assertEquals(1, ecu.burnsAsked, "only the one before Stop");
        } finally {
            onEdt(() -> context.setTuneReviewInProgress(false));
        }
    }

    /**
     * A new link is up, as from the moment the port opens, and the console reads the ECU's tune on the link's thread:
     * the read waits at {@link Ecu#readGate}.
     */
    private void linkIsBackUnread() throws Exception {
        BinaryProtocolLocalCache.DISABLE_LOCAL_CONFIGURATION_CACHE = true;
        ecu.readGate = new CountDownLatch(1);
        onEdt(() -> {
            context.getLinkManager().setNotifyGlobalStatusOnClose(true);
            connect(false);
            BinaryProtocol fresh = link;
            context.getLinkManager().execute(() -> fresh.readImage(new BinaryProtocol.Arguments(true, false),
                new ConfigurationImageMetaVersion0_0(ecu.ram.length, "made up")));
        });
        ticks(null, 0.5);
        assertNull(link.getControllerConfiguration(), "still being read");
    }

    /**
     * The read goes on and ends. This thread takes nothing in before the link's thread is through with all it was given
     * until now: what the tab sent meanwhile goes out before Tuning knows the ECU's tune.
     */
    private void theTuneIsRead() throws Exception {
        onEdt(() -> {
            CountDownLatch through = new CountDownLatch(1);
            ecu.readGate.countDown();
            context.getLinkManager().execute(through::countDown);
            assertTrue(through.await(20, TimeUnit.SECONDS), "the link's thread is through");
        });
        assertNotNull(link.getControllerConfiguration(), "read");
        wordWatched = true;
        ticks(null, 2);
    }

    /** Another ECU takes the place of this one: from now on it counts what comes in. */
    private byte[] anotherEcu() {
        byte[] other = otherTune();
        ecu.reset(other);
        ecu.unansweredFrom = Integer.MAX_VALUE;
        ecu.writes = 0;
        ecu.burnsAsked = 0;
        ecu.burnsTaken = 0;
        // The line speaks of the ECU before until this one's tune is read.
        wordWatched = false;
        return other;
    }

    private void theOtherEcuKeptItsTune(byte[] other) throws Exception {
        assertEquals(0, ecu.burnsAsked, "burns");
        assertEquals(0, ecu.writes, "writes");
        assertArrayEquals(other, ecu.ram);
        assertArrayEquals(other, ecu.flash);
        onEdt(() -> {
            assertNotEquals(BURNED, line());
            assertTrue(pane.burn.isEnabled(), "its tune is read");
        });
    }

    /** rev19 a: everything burned, no session, the button pressed while another ECU's tune is read. */
    @Test
    void theButtonSendsNothingToAnEcuWhoseTuneIsNotRead() throws Exception {
        wroteLive();
        press(pane.start);
        until(null, () -> BURNED.equals(line()), "burned");
        loseLink();
        byte[] other = anotherEcu();
        linkIsBackUnread();
        boolean[] on = new boolean[1];
        onEdt(() -> {
            on[0] = pane.burn.isEnabled();
            pane.burn.doClick();
        });
        theTuneIsRead();
        theOtherEcuKeptItsTune(other);
        assertFalse(on[0], "the button while the tune is not read");
        press(pane.burn);
        until(null, () -> ecu.burnsTaken == 1 && !tuning.isBurnInProgress(), "the button burns its own tune");
        assertEquals(0, ecu.writes);
        assertArrayEquals(other, ecu.flash);
    }

    /** The press lands before the tab looked at the new link: its button is still on. */
    @Test
    void aPressBeforeTheTabSawTheNewLinkSendsNothing() throws Exception {
        burnedLive();
        byte[] other = anotherEcu();
        ecu.readGate = new CountDownLatch(1);
        BinaryProtocolLocalCache.DISABLE_LOCAL_CONFIGURATION_CACHE = true;
        onEdt(() -> {
            wire.close();
            context.getLinkManager().setNotifyGlobalStatusOnClose(true);
            connect(false);
            BinaryProtocol fresh = link;
            context.getLinkManager().execute(() -> fresh.readImage(new BinaryProtocol.Arguments(true, false),
                new ConfigurationImageMetaVersion0_0(ecu.ram.length, "made up")));
            assertTrue(pane.burn.isEnabled());
            pane.burn.doClick();
        });
        theTuneIsRead();
        theOtherEcuKeptItsTune(other);
    }

    /** rev19 b: everything burned, live tuning on, Stop pressed while another ECU's tune is read. */
    @Test
    void stopSendsNothingToAnEcuWhoseTuneIsNotRead() throws Exception {
        burnedLive();
        loseLink();
        byte[] other = anotherEcu();
        linkIsBackUnread();
        press(pane.start);
        ticks(null, 0.5);
        theTuneIsRead();
        theOtherEcuKeptItsTune(other);
    }

    /** Stop lands after the read, but before the tab and Tuning took the tune in. */
    @Test
    void stopSendsNothingToAnEcuWhoseTuneTheTabHasNotSeen() throws Exception {
        burnedLive();
        loseLink();
        byte[] other = anotherEcu();
        linkIsBackUnread();
        onEdt(() -> {
            CountDownLatch read = new CountDownLatch(1);
            ecu.readGate.countDown();
            context.getLinkManager().execute(read::countDown);
            assertTrue(read.await(20, TimeUnit.SECONDS));
            pane.start.doClick();
            CountDownLatch through = new CountDownLatch(1);
            context.getLinkManager().execute(through::countDown);
            assertTrue(through.await(20, TimeUnit.SECONDS));
        });
        wordWatched = true;
        ticks(null, 2);
        theOtherEcuKeptItsTune(other);
    }

    /** Live tuning wrote, and the link goes with the answer to the last write, which the ECU took. */
    private void stoppedWithAWriteOut() throws Exception {
        ecu.unansweredFrom = ini.getAllIniFields().get("ve2Table").getOffset();
        ticks(lean(), 1);
        press(pane.start);
        until(lean(), () -> ecu.writes == 2, "a live write to each table");
        onEdt(() -> assertTrue(pane.writer.inFlight()));
        press(pane.start);
        loseLink();
        // Longer than the ECU has to take a write.
        ticks(null, 12);
    }

    /** rev19 c: Stop's burn is owed, and nothing more is pressed. */
    @Test
    void theBurnStopOwesDoesNotGoToAnEcuWhoseTuneIsNotRead() throws Exception {
        stoppedWithAWriteOut();
        byte[] other = anotherEcu();
        linkIsBackUnread();
        ticks(null, 2);
        theTuneIsRead();
        theOtherEcuKeptItsTune(other);
        assertTrue(log.isEmpty(), log.toString());
    }

    private void theOwedBurnComesOnceTheTuneIsRead(int writes) throws Exception {
        ticks(null, 2);
        onEdt(() -> {
            assertFalse(tuning.isBurnInProgress(), "no burn is asked for while the tune is read");
            assertFalse(pane.burn.isEnabled());
        });
        theTuneIsRead();
        until(null, () -> BURNED.equals(line()), "the owed burn is through");
        ticks(null, 1);
        assertEquals(1, ecu.burnsAsked);
        assertEquals(writes, ecu.writes);
        assertTrue(ecu.flashIsRam());
        assertTrue(log.isEmpty(), log.toString());
    }

    @Test
    void theBurnStopOwesWaitsUntilTheSameEcusTuneIsRead() throws Exception {
        stoppedWithAWriteOut();
        ecu.unansweredFrom = Integer.MAX_VALUE;
        linkIsBackUnread();
        theOwedBurnComesOnceTheTuneIsRead(2);
    }

    /** Stop pressed while the same ECU's tune is read: its burn waits for that. */
    @Test
    void stopWhileTheSameEcusTuneIsReadBurnsAfterIt() throws Exception {
        wroteLive();
        loseLink();
        ticks(null, 0.5);
        linkIsBackUnread();
        int writes = ecu.writes;
        press(pane.start);
        theOwedBurnComesOnceTheTuneIsRead(writes);
    }

    /** The link closes again before the tune was read: no packet, and the owed burn waits on. */
    @Test
    void theBurnStopOwesWaitsOverALinkThatClosesBeforeItsTuneIsRead() throws Exception {
        stoppedWithAWriteOut();
        ecu.unansweredFrom = Integer.MAX_VALUE;
        linkIsBackUnread();
        ticks(null, 1);
        CountDownLatch first = ecu.readGate;
        loseLink();
        ticks(null, 1);
        assertEquals(0, ecu.burnsAsked);
        assertEquals(2, ecu.writes);
        first.countDown();
        linkIsBackUnread();
        theOwedBurnComesOnceTheTuneIsRead(2);
    }

    /** Burned, tuned on and stopped; Restore's write went out, and the link goes with its answer. */
    private void restoredWithTheWriteOut() throws Exception {
        wroteLive();
        press(pane.start);
        until(null, () -> BURNED.equals(line()), "burned");
        ecu.unansweredFrom = ini.getAllIniFields().get("ve2Table").getOffset();
        int before = ecu.writes;
        press(pane.restore);
        until(null, () -> ecu.writes >= before + 2, "Restore's write to each table");
        ticks(null, 0.5);
        onEdt(() -> assertTrue(pane.writer.inFlight()));
        loseLink();
        ticks(null, 12);
        ecu.unansweredFrom = Integer.MAX_VALUE;
        ecu.burnsAsked = 0;
        ecu.burnsTaken = 0;
    }

    @Test
    void theBurnRestoreOwesDoesNotGoToAnEcuWhoseTuneIsNotRead() throws Exception {
        restoredWithTheWriteOut();
        byte[] other = anotherEcu();
        linkIsBackUnread();
        ticks(null, 2);
        theTuneIsRead();
        theOtherEcuKeptItsTune(other);
    }

    @Test
    void theBurnRestoreOwesWaitsUntilTheSameEcusTuneIsRead() throws Exception {
        restoredWithTheWriteOut();
        int writes = ecu.writes;
        linkIsBackUnread();
        theOwedBurnComesOnceTheTuneIsRead(writes);
    }

    /** Restore pressed while another ECU's tune is read writes nothing there. */
    @Test
    void restoreSendsNothingToAnEcuWhoseTuneIsNotRead() throws Exception {
        wroteLive();
        press(pane.start);
        until(null, () -> BURNED.equals(line()), "burned");
        loseLink();
        byte[] other = anotherEcu();
        linkIsBackUnread();
        boolean[] on = new boolean[1];
        onEdt(() -> {
            on[0] = pane.restore.isEnabled();
            pane.restore.doClick();
        });
        ticks(null, 2);
        theTuneIsRead();
        theOtherEcuKeptItsTune(other);
        assertFalse(on[0], "Restore while the tune is not read");
    }

    /** Stop owes its burn to the ECU of the session: another one that connects meanwhile gets none. */
    @Test
    void theBurnStopOwesDoesNotGoToAnotherEcu() throws Exception {
        ecu.unansweredFrom = ini.getAllIniFields().get("ve2Table").getOffset();
        ticks(lean(), 1);
        press(pane.start);
        until(lean(), () -> ecu.writes == 2, "a live write to each table");
        onEdt(() -> assertTrue(pane.writer.inFlight()));
        press(pane.start);
        loseLink();
        ecu.unansweredFrom = Integer.MAX_VALUE;
        ticks(null, 0.5);
        ecu.reset(otherTune());
        linkIsBack();
        ticks(right(), 2);
        assertEquals(0, ecu.burnsAsked);
        onEdt(() -> assertTrue(pane.burn.isEnabled()));
    }

    /**
     * The read ends while the screen thread is held; in the same event the tab looks at the new link, {@code then}
     * runs, and the link's thread gets through with what that sent. Tuning's connection event waits behind all of it.
     */
    private void theTabLooksBeforeTuning(Step then) throws Exception {
        onEdt(() -> {
            CountDownLatch read = new CountDownLatch(1);
            ecu.readGate.countDown();
            context.getLinkManager().execute(read::countDown);
            assertTrue(read.await(20, TimeUnit.SECONDS), "the tune is read");
            assertNotNull(link.getControllerConfiguration());
            for (int i = 0; i < 3; i++) {
                time += VeAutotunePane.TEST_FRAME_SECONDS;
                pane.refresh();
                pane.tickApply(time);
            }
            then.run();
            CountDownLatch through = new CountDownLatch(1);
            context.getLinkManager().execute(through::countDown);
            assertTrue(through.await(20, TimeUnit.SECONDS), "the link's thread is through");
        });
        wordWatched = true;
    }

    /** rev20 Z1: the button pressed after the tab saw another ECU's tune, before Tuning took it in. */
    private void theButtonBeforeTuningTookTheTuneIn() throws Exception {
        loseLink();
        byte[] other = anotherEcu();
        linkIsBackUnread();
        boolean[] on = new boolean[2];
        theTabLooksBeforeTuning(() -> {
            on[0] = pane.burn.isEnabled();
            on[1] = pane.restore.isEnabled();
            pane.burn.doClick();
        });
        ticks(null, 2);
        assertTrue(log.stream().noneMatch(text -> text.contains("connection changed during the burn")), log.toString());
        theOtherEcuKeptItsTune(other);
        assertFalse(on[0], "the button before Tuning has the tune");
        assertFalse(on[1], "Restore before Tuning has the tune");
        assertTrue(log.isEmpty(), log.toString());
        press(pane.burn);
        until(null, () -> ecu.burnsTaken == 1 && !tuning.isBurnInProgress(), "the button burns its own tune");
        assertEquals(0, ecu.writes);
        assertArrayEquals(other, ecu.flash);
    }

    @Test
    void theButtonBeforeTuningTookTheTuneInSendsNothingWithAllBurned() throws Exception {
        burnedLive();
        theButtonBeforeTuningTookTheTuneIn();
    }

    @Test
    void theButtonBeforeTuningTookTheTuneInSendsNothingWithCellsUnburned() throws Exception {
        wroteLive();
        theButtonBeforeTuningTookTheTuneIn();
    }

    /** The same ECU is back, Stop's burn is owed, and the tab looks first: the burn waits for Tuning. */
    private void theOwedBurnWaitsForTuning(boolean hide) throws Exception {
        stoppedWithAWriteOut();
        ecu.unansweredFrom = Integer.MAX_VALUE;
        if (hide) {
            onEdt(() -> {
                pane.showingChanged(true);
                pane.showingChanged(false);
                assertTrue(pane.timer.isRunning(), "hidden, with a burn owed, the tab goes on looking");
            });
        }
        linkIsBackUnread();
        theTabLooksBeforeTuning(() -> {
            assertFalse(tuning.isBurnInProgress(), "no burn is asked for yet");
            assertFalse(pane.burn.isEnabled());
            assertEquals(hide, pane.timer.isRunning(), "nothing but this timer brings the next look");
        });
        assertEquals(0, ecu.burnsAsked, "before Tuning has the tune");
        until(null, () -> BURNED.equals(line()), "the owed burn is through");
        ticks(null, 1);
        assertEquals(1, ecu.burnsAsked);
        assertEquals(2, ecu.writes, "both from the session");
        assertTrue(ecu.flashIsRam());
        assertTrue(log.isEmpty(), log.toString());
        onEdt(() -> {
            assertTrue(pane.burn.isEnabled());
            assertFalse(pane.timer.isRunning(), "a hidden tab rests once nothing is owed");
        });
    }

    @Test
    void theBurnStopOwesWaitsUntilTuningTookTheTuneIn() throws Exception {
        theOwedBurnWaitsForTuning(false);
    }

    @Test
    void theBurnStopOwesWaitsUntilTuningTookTheTuneInAlsoHidden() throws Exception {
        theOwedBurnWaitsForTuning(true);
    }

    /** Another ECU instead: the owed burn is dropped, before and after Tuning's event. */
    @Test
    void theBurnStopOwesIsDroppedWhenTheTabSeesAnotherTuneFirst() throws Exception {
        stoppedWithAWriteOut();
        byte[] other = anotherEcu();
        linkIsBackUnread();
        theTabLooksBeforeTuning(() -> assertFalse(tuning.isBurnInProgress()));
        ticks(null, 2);
        theOtherEcuKeptItsTune(other);
        assertTrue(log.isEmpty(), log.toString());
    }

    /** rev20's price of another fix: another ECU came while the tab was hidden, then a setting was edited in Manual. */
    @Test
    void theButtonIsOnAfterAnEditInManualWhileTheTabWasHidden() throws Exception {
        wroteLive();
        press(pane.start);
        until(null, () -> BURNED.equals(line()), "burned");
        onEdt(() -> {
            pane.showingChanged(true);
            pane.showingChanged(false);
            assertFalse(pane.timer.isRunning());
            wire.close();
            context.getLinkManager().setBinaryProtocolForTests(null);
            ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.NOT_CONNECTED);
        });
        anotherEcu();
        onEdt(this::connect);
        onEdt(() -> ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.CONNECTED));
        onEdt(() -> { });
        try {
            onEdt(() -> {
                context.tuneWriteSettings.setManual(true);
                assertTrue(editASetting());
                pane.showingChanged(true);
                assertTrue(pane.burn.isEnabled());
            });
        } finally {
            onEdt(() -> context.tuneWriteSettings.setManual(false));
        }
    }

    /** Tuning is built only by the tab's press, on a connected ECU, and later the ECU comes back twice. */
    @Test
    void theButtonIsOnOnceConnectedAlsoWithTuningBuiltByThePress() throws Exception {
        TuningPane[] built = new TuningPane[1];
        onEdt(() -> {
            tuning.destroy();
            burnThrough(() -> {
                if (built[0] == null) {
                    built[0] = new TuningPane(context);
                    built[0].setErrorHandler(loud::add);
                    tuning = built[0];
                }
                return built[0];
            }, () -> built[0]);
            pane.refresh();
            pane.tickApply(time);
            assertTrue(pane.burn.isEnabled(), "Tuning is not built yet");
        });
        for (int i = 1; i <= 3; i++) {
            int burns = i;
            press(pane.burn);
            until(null, () -> ecu.burnsTaken == burns && !tuning.isBurnInProgress(), "burned");
            assertEquals(0, ecu.writes);
            loseLink();
            ticks(null, 0.5);
            linkIsBack();
            onEdt(() -> assertTrue(pane.burn.isEnabled(), "back"));
        }
        assertTrue(log.isEmpty() && loud.isEmpty(), log + " " + loud);
    }

    /** Wires the tab's burn as the console does. */
    private void burnThrough(java.util.function.Supplier<TuningPane> build,
                             java.util.function.Supplier<TuningPane> built) {
        context.setTuneBurner(failed -> build.get().burnToEcu(failed),
            () -> built.get() != null && built.get().isBurnInProgress(),
            () -> built.get() == null || built.get().holdsConnectedTune());
    }

    /**
     * The console reads the page of the link before again, and it comes in only after another ECU's tune was taken in:
     * Tuning ends with a tune that is not the connected ECU's. Nothing of it is sent there; a reconnect mends it.
     */
    @Test
    void aPageOfTheLinkBeforeIsNotBurnedIntoAnotherEcu() throws Throwable {
        burnedLive();
        press(pane.start);
        until(null, () -> !tuning.isBurnInProgress() && BURNED.equals(line()), "burned");
        askForAPageRefresh();
        Ecu before = ecu;
        Wire oldWire = wire;
        onEdt(() -> {
            ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.NOT_CONNECTED);
            ecu = new Ecu(otherTune());
            wordWatched = false;
            connect();
            ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.CONNECTED);
        });
        byte[] other = ecu.ram.clone();
        ticks(null, 0.5);
        onEdt(() -> assertTrue(pane.burn.isEnabled(), "its tune is taken in"));
        CountDownLatch read = new CountDownLatch(1);
        context.getLinkManager().execute(read::countDown);
        before.readGate.countDown();
        assertTrue(read.await(20, TimeUnit.SECONDS));
        onEdt(() -> { });
        onEdt(() -> assertArrayEquals(before.ram, tuning.getTuneImage().getContent(), "the page came in late"));
        boolean[] on = new boolean[1];
        onEdt(() -> {
            pane.refresh();
            on[0] = pane.burn.isEnabled();
            context.burnTune(log::add);
        });
        ticks(null, 0.5);
        assertEquals("0 0", ecu.writes + " " + ecu.burnsAsked);
        assertArrayEquals(other, ecu.flash);
        assertFalse(on[0], "the tune in Tuning is not this ECU's");
        assertEquals(1, log.size(), log.toString());
        oldWire.close();
        oldWire.replies.shutdownNow();
        loseLink();
        linkIsBack();
        ticks(null, 0.5);
        onEdt(() -> assertTrue(pane.burn.isEnabled(), "a reconnect mends it"));
    }

    /** Every VE cell and a setting differ from what {@link #open} gave the ECU. */
    private byte[] otherTune() {
        byte[] other = VeAutotuneTestModel.image(METRIC).getContent().clone();
        for (String table : new String[]{"veTable", "ve2Table"}) {
            com.opensr5.ini.field.IniField field = ini.getAllIniFields().get(table);
            for (int i = 0; i < field.getSize(); i += 2) {
                other[field.getOffset() + i] += 5;
            }
        }
        other[VeAutotuneTestModel.SPARE_OFFSET] ^= 1;
        return other;
    }

    /** Tuned and burned; then an ECU with this tune, same INI, in its RAM and flash connects in the same run. */
    private void anotherEcuAfterABurn(byte[] tune) throws Exception {
        press(pane.start);
        until(null, () -> BURNED.equals(line()), "burned");
        byte[] tuned = ecu.ram.clone();
        loseLink();
        ticks(null, 0.5);
        ecu.reset(tune);
        linkIsBack();
        ticks(right(), 0.5);
        int before = ecu.writes;
        onEdt(() -> assertTrue(tuning.applyEdit(
            image -> System.arraycopy(tuned, 0, image.getContent(), 0, tuned.length))));
        until(right(), () -> Arrays.equals(tuned, ecu.ram), "the tuned file is in the RAM");
        assertTrue(ecu.writes > before);
        assertFalse(ecu.flashIsRam());
        ticks(right(), 0.5);
        ecu.burnsAsked = 0;
        ecu.burnsTaken = 0;
        ecu.writes = 0;
    }

    private void oneBurnAndNoWrite() throws Exception {
        until(right(), () -> BURNED.equals(line()) && ecu.burnsTaken > 0, "burned");
        ticks(right(), 0.5);
        assertEquals(1, ecu.burnsAsked);
        assertEquals(0, ecu.writes);
        assertTrue(ecu.flashIsRam());
    }

    @Test
    void theTunedFilePutIntoAnotherEcuIsBurnedByTheButton() throws Exception {
        wroteLive();
        anotherEcuAfterABurn(otherTune());
        press(pane.burn);
        oneBurnAndNoWrite();
    }

    @Test
    void theTunedFilePutIntoAnotherEcuIsBurnedByStop() throws Exception {
        wroteLive();
        anotherEcuAfterABurn(otherTune());
        press(pane.start);
        ticks(right(), 0.5);
        onEdt(() -> assertTrue(pane.liveActive()));
        press(pane.start);
        oneBurnAndNoWrite();
    }

    /**
     * The ECU comes back with exactly the tune from before the only live write, so the tab takes it for the ECU it
     * burned and its line is wrong; the button and Stop do not go by the line.
     */
    @Test
    void theTunedFilePutIntoAnEcuWithTheTuneFromStartIsBurned() throws Exception {
        ticks(lean(), 1);
        press(pane.start);
        until(lean(), () -> pane.writer.session.writes == 1, "one live write");
        wordWatched = false;
        anotherEcuAfterABurn(VeAutotuneTestModel.image(METRIC).getContent());
        onEdt(() -> assertTrue(pane.burn.isEnabled()));
        press(pane.start);
        ticks(right(), 0.5);
        press(pane.start);
        oneBurnAndNoWrite();
    }

    /** Burned, a new session wrote, another ECU: Restore there brings the burned VE back, which this flash lacks. */
    @Test
    void restoreOnAnotherEcuBurns() throws Exception {
        wroteLive();
        press(pane.start);
        until(null, () -> BURNED.equals(line()), "burned");
        ticks(right(), 1);
        press(pane.start);
        wroteElsewhere();
        loseLink();
        ticks(null, 0.5);
        ecu.reset(otherTune());
        linkIsBack();
        ticks(right(), 0.5);
        ecu.burnsAsked = 0;
        ecu.burnsTaken = 0;
        press(pane.restore);
        until(right(), () -> ecu.burnsTaken > 0 && BURNED.equals(line()), "burned");
        ticks(right(), 0.5);
        assertEquals(1, ecu.burnsAsked);
        assertTrue(ecu.flashIsRam());
    }

    /** Never burned here, Undo held back by Manual write mode: the ECU runs the undone cells, the button burns. */
    @Test
    void undoInManualWriteModeBeforeAnyBurnLeavesTheButtonOn() throws Exception {
        ticks(lean(), 1);
        press(pane.start);
        until(lean(), () -> pane.writer.session.writes == 1, "one live write");
        try {
            onEdt(() -> context.tuneWriteSettings.setManual(true));
            ticks(null, 0.5);
            press(toolbarButton(tuning.getContent(), "Undo"));
            ticks(null, 0.5);
            assertFalse(ecu.flashIsRam());
            press(pane.burn);
            until(null, () -> BURNED.equals(line()), "burned");
            assertEquals(1, ecu.burnsAsked);
            assertTrue(ecu.flashIsRam());
        } finally {
            onEdt(() -> context.tuneWriteSettings.setManual(false));
        }
    }
}
