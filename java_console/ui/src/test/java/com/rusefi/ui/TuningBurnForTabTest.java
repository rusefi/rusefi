package com.rusefi.ui;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.IniFileMetaInfoImpl;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.RawIniFile;
import com.opensr5.io.DataListener;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.IncomingDataBuffer;
import com.rusefi.io.serial.AbstractIoStream;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.ConnectionStatusValue;
import com.rusefi.util.RestorePointStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.JButton;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_burn] A Burn another tab asks for runs the toolbar's Burn, but always sends the packet; when it fails the
 * reason goes to that tab only. A Burn from the toolbar goes the way it always went, and reports its failure as before.
 */
class TuningBurnForTabTest {
    private static final String INI = "[Constants]\nsignature = \"burn-test\"\nnPages = 1\npageSize = 1\n"
        + "pageReadCommand = \"r\"\nochBlockSize = 0\npage = 1\n"
        + "value = scalar, U08, 0, \"\", 1, 0, 0, 255, 0\n"
        + "[Menu]\nmenu = \"Test\"\nsubMenu = page, \"Page\"\n"
        + "[UserDefined]\ndialog = page, \"Page\"\nfield = \"Value\", value\n";

    private static final class Ecu extends BinaryProtocol {
        /** Calls of {@link BinaryProtocol#burn}, the toolbar's own way. */
        int burns;
        /** Burn packets for the main page that go out in any case, the tab's way. */
        volatile int packets;
        /** Uploads that changed the RAM. */
        volatile int writes;
        volatile int exactUploads;
        volatile String failure;
        volatile byte burned;
        private volatile ConfigurationImage ram;

        Ecu(UIContext context) {
            this(context, 10);
        }

        /** @param value the only value of this ECU's tune, in its RAM and flash; negative while it is not read yet */
        Ecu(UIContext context, int value) {
            super(context.getLinkManager(), new AbstractIoStream() {
                @Override
                public void setInputListener(DataListener listener) {
                }

                @Override
                public IncomingDataBuffer getDataBuffer() {
                    return createDataBuffer();
                }
            });
            burned = (byte) value;
            ram = value < 0 ? null : tune(value);
        }

        @Override
        public ConfigurationImage getControllerConfiguration() {
            return ram;
        }

        @Override
        public void uploadChangesWithoutBurn(ConfigurationImage image) {
            if (ram.getContent()[0] != image.getContent()[0]) {
                writes++;
            }
            ram = image.clone();
        }

        @Override
        public void uploadChangesWithoutBurn(ConfigurationImage image, boolean exactRanges) {
            if (exactRanges) {
                exactUploads++;
            }
            uploadChangesWithoutBurn(image);
        }

        @Override
        public void setConfigurationImage(ConfigurationImage image) {
            ram = image;
        }

        @Override
        public void burn() {
            burns++;
            land();
        }

        @Override
        public boolean burnPage(int page) {
            assertEquals(0, page);
            packets++;
            land();
            return true;
        }

        private void land() {
            if (failure != null) {
                throw new IllegalStateException(failure);
            }
            burned = ram.getContent()[0];
        }
    }

    private static ConfigurationImage tune(int value) {
        return ConfigurationImageTestHelper.newLittleEndian(new byte[]{(byte) value});
    }

    private interface Step {
        void run() throws Exception;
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

    private static void await(BooleanSupplier done, String what) throws Exception {
        long until = System.currentTimeMillis() + 10_000;
        boolean[] is = new boolean[1];
        while (!is[0]) {
            assertTrue(System.currentTimeMillis() < until, what);
            SwingUtilities.invokeAndWait(() -> is[0] = done.getAsBoolean());
            Thread.sleep(5);
        }
    }

    /** The toolbar's button. */
    private static JButton burnButton(Container container) {
        for (Component child : container.getComponents()) {
            if (child instanceof JButton && "Burn to ECU".equals(
                    child.getAccessibleContext().getAccessibleName())) {
                return (JButton) child;
            }
            JButton inside = child instanceof Container ? burnButton((Container) child) : null;
            if (inside != null) {
                return inside;
            }
        }
        return null;
    }

    private static IniFileModel ini() throws Throwable {
        RawIniFile raw = IniFileReaderUtil.read(new ByteArrayInputStream(INI.getBytes(StandardCharsets.UTF_8)));
        return IniFileReaderUtil.readIniFile(raw, "burn-test.ini", new IniFileMetaInfoImpl(raw));
    }

    @Test
    void groupedVeEditsAutomaticallyUploadExactRangesWithoutBurn(@TempDir Path points) throws Throwable {
        try (Rig rig = new Rig(points)) {
            Ecu ecu = new Ecu(rig.context);
            Object group = new Object();
            onEdt(() -> {
                rig.link(ecu);
                rig.build();
                rig.context.setGroupedTuneEditor(rig.tuning::applyEdit);
            });
            rig.connected();
            for (byte value : new byte[]{42, 43}) {
                onEdt(() -> assertTrue(rig.context.applyTuneEdit(image -> image.getContent()[0] = value, group)));
                await(() -> ecu.ram.getContent()[0] == value, "automatic RAM upload");
            }
            assertEquals(2, ecu.exactUploads);
            assertEquals(0, ecu.packets);
            assertEquals(0, ecu.burns);
        }
    }

    @Test
    void aTabsBurnIsTheToolbarsAndFailsQuietly() throws Throwable {
        IniFileModel ini = ini();
        UIContext context = new UIContext();
        context.getLinkManager().setNotifyGlobalStatusOnClose(false);
        List<String> loud = new ArrayList<>();
        List<String> quiet = new ArrayList<>();
        List<Byte> burned = new ArrayList<>();
        TuningPane[] tuning = new TuningPane[1];
        Ecu[] ecu = new Ecu[1];
        int[] packets = new int[1];
        try {
            onEdt(() -> {
                context.burnTune(quiet::add);
                assertEquals(1, quiet.size(), "no Tuning yet: the caller hears why");
                quiet.clear();
                context.iniFileState.setIniFileModelForTest(ini);
                ecu[0] = new Ecu(context);
                context.getLinkManager().setBinaryProtocolForTests(ecu[0]);
                tuning[0] = new TuningPane(context);
                tuning[0].setErrorHandler(loud::add);
                context.setTuneBurner(tuning[0]::burnToEcu, tuning[0]::isBurnInProgress,
                    tuning[0]::holdsConnectedTune);
                context.addTuneBurnListener(image -> burned.add(image.getContent()[0]));
                assertTrue(tuning[0].applyEdit(image -> image.getContent()[0] = 42));
                context.burnTune(quiet::add);
            });
            await(() -> !burned.isEmpty(), "the Burn is reported");
            onEdt(() -> {
                assertEquals(42, ecu[0].burned);
                assertEquals("1 packets, 0 burns", ecu[0].packets + " packets, " + ecu[0].burns + " burns");
                assertTrue(quiet.isEmpty() && loud.isEmpty(), quiet + " " + loud);
                ecu[0].failure = "made up";
                assertTrue(tuning[0].applyEdit(image -> image.getContent()[0] = 43));
                assertFalse(context.isTuneBurnRunning());
                context.burnTune(quiet::add);
                assertTrue(context.isTuneBurnRunning());
                // A second one while the first runs is not sent: the caller hears it.
                context.burnTune(quiet::add);
                assertEquals(1, quiet.size(), quiet.toString());
            });
            await(() -> quiet.size() == 2, "the failure reaches the tab");
            onEdt(() -> {
                assertTrue(quiet.get(1).contains("made up"), quiet.toString());
                assertTrue(loud.isEmpty(), "nothing loud: " + loud);
                assertEquals(1, burned.size());
                // The toolbar's own Burn, also after a tab's Burn that worked, says its failure as before.
                ecu[0].failure = null;
                context.burnTune(quiet::add);
            });
            await(() -> burned.size() == 2, "the next Burn works");
            onEdt(() -> {
                assertEquals(43, ecu[0].burned);
                ecu[0].failure = "made up again";
                assertTrue(tuning[0].applyEdit(image -> image.getContent()[0] = 44));
                assertEquals(0, ecu[0].burns, "a tab's Burn goes its own way");
                packets[0] = ecu[0].packets;
                burnButton(tuning[0].getContent()).doClick();
                assertTrue(context.isTuneBurnRunning());
            });
            await(() -> !loud.isEmpty(), "loud as before");
            onEdt(() -> {
                assertTrue(loud.get(0).contains("made up again"), loud.toString());
                assertEquals(2, quiet.size(), quiet.toString());
                assertEquals(1, ecu[0].burns, "the toolbar's own Burn is BinaryProtocol.burn(), once");
                assertEquals(packets[0], ecu[0].packets, "and nothing else");
                // Not connected: nothing is sent, the caller hears it.
                context.getLinkManager().setBinaryProtocolForTests(null);
                context.burnTune(quiet::add);
                assertEquals(3, quiet.size(), quiet.toString());
                assertEquals(packets[0], ecu[0].packets);
            });
        } finally {
            onEdt(() -> {
                if (tuning[0] != null) {
                    tuning[0].destroy();
                }
                context.getLinkManager().close();
            });
        }
    }

    /** Tuning, the links it meets, and what a tab hears of the burns it asks for. */
    private static final class Rig implements AutoCloseable {
        final UIContext context = new UIContext();
        final List<String> quiet = new ArrayList<>();
        final List<String> loud = new ArrayList<>();
        final List<Byte> burned = new ArrayList<>();
        final RestorePointStore store;
        TuningPane tuning;

        Rig(Path restorePoints) throws Throwable {
            store = new RestorePointStore(restorePoints, 50, Clock.systemUTC());
            IniFileModel ini = ini();
            onEdt(() -> {
                context.getLinkManager().setNotifyGlobalStatusOnClose(false);
                context.iniFileState.setIniFileModelForTest(ini);
                context.addTuneBurnListener(image -> burned.add(image.getContent()[0]));
                link(null);
            });
        }

        /** From this moment on the console's link is this one; nobody is told. */
        Ecu link(Ecu ecu) {
            context.getLinkManager().setBinaryProtocolForTests(ecu);
            return ecu;
        }

        void build() {
            tuning = new TuningPane(context);
            tuning.setRestorePointStoreForTests(store);
            tuning.setErrorHandler(loud::add);
            context.setTuneBurner(tuning::burnToEcu, tuning::isBurnInProgress, tuning::holdsConnectedTune);
        }

        /** The connection event, as the end of a tune read sends it; Tuning has taken it in on return. */
        void connected() throws Exception {
            onEdt(() -> ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.CONNECTED));
            onEdt(() -> { });
        }

        void disconnected() throws Exception {
            onEdt(() -> {
                link(null);
                ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.NOT_CONNECTED);
            });
            onEdt(() -> { });
        }

        /** On the EDT: the link's thread is through with everything it was given. */
        void linkIsThrough() throws Exception {
            CountDownLatch through = new CountDownLatch(1);
            context.getLinkManager().execute(through::countDown);
            assertTrue(through.await(20, TimeUnit.SECONDS), "the link's thread is through");
        }

        /** A tab's Burn on this link: one packet, nothing written, nothing said. */
        void burns(Ecu ecu, int value) throws Exception {
            int packets = ecu.packets;
            int before = burned.size();
            onEdt(() -> {
                assertTrue(context.isTuneTakenIn(), "the tab need not wait");
                context.burnTune(quiet::add);
            });
            await(() -> burned.size() > before || !quiet.isEmpty(), "the Burn is through");
            onEdt(() -> {
                assertTrue(quiet.isEmpty() && loud.isEmpty(), quiet + " " + loud);
                assertEquals(packets + 1, ecu.packets);
                assertEquals(0, ecu.writes);
                assertEquals(value, ecu.burned);
            });
        }

        @Override
        public void close() throws Exception {
            onEdt(() -> {
                if (tuning != null) {
                    tuning.destroy();
                }
                ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.NOT_CONNECTED);
                context.getLinkManager().close();
            });
        }
    }

    private static final String NOT_TAKEN_IN = "The connected ECU's tune is not taken in yet.";

    /**
     * Another ECU is connected and its tune read, but Tuning, which still holds the tune before, has not heard of it:
     * nothing goes to that ECU, and the tab hears why. Once Tuning took its tune in, the Burn goes out.
     */
    @Test
    void theTuneOfTheLinkBeforeIsNotBurnedIntoAnotherEcu(@TempDir Path points) throws Throwable {
        try (Rig rig = new Rig(points)) {
            Ecu[] ecu = new Ecu[2];
            onEdt(() -> {
                ecu[0] = rig.link(new Ecu(rig.context, 10));
                rig.build();
            });
            rig.connected();
            onEdt(() -> {
                ecu[1] = rig.link(new Ecu(rig.context, 20));
                JButton own = burnButton(rig.tuning.getContent());
                assertTrue(own.isEnabled());
                assertFalse(rig.context.isTuneTakenIn());
                rig.context.burnTune(rig.quiet::add);
                boolean running = rig.context.isTuneBurnRunning();
                List<String> said = new ArrayList<>(rig.quiet);
                rig.linkIsThrough();
                assertEquals(0, ecu[1].writes, "writes");
                assertEquals(0, ecu[1].packets, "packets");
                assertEquals(20, ecu[1].burned);
                assertEquals(0, ecu[0].packets, "nor to the link before");
                assertEquals(0, RestorePointStore.allPoints(points).size(), "restore points");
                assertFalse(running, "nothing is out");
                assertEquals(java.util.Collections.singletonList(NOT_TAKEN_IN), said);
                assertTrue(own.isEnabled(), "Tuning's own button is as it was");
            });
            onEdt(() -> { });
            assertEquals(1, rig.quiet.size(), rig.quiet.toString());
            assertTrue(rig.loud.isEmpty(), rig.loud.toString());
            rig.quiet.clear();
            onEdt(() -> ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.NOT_CONNECTED));
            rig.connected();
            rig.burns(ecu[1], 20);
        }
    }

    /** The link changes after the Burn was asked for, before the link's thread gets to it: it goes to neither. */
    @Test
    void aLinkThatChangesBeforeTheBurnGoesOutGetsNothing(@TempDir Path points) throws Throwable {
        try (Rig rig = new Rig(points)) {
            Ecu[] ecu = new Ecu[2];
            CountDownLatch busy = new CountDownLatch(1);
            onEdt(() -> {
                ecu[0] = rig.link(new Ecu(rig.context, 10));
                rig.build();
            });
            rig.connected();
            onEdt(() -> {
                rig.context.getLinkManager().execute(() -> {
                    try {
                        busy.await(20, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
                rig.context.burnTune(rig.quiet::add);
                assertTrue(rig.context.isTuneBurnRunning());
                ecu[1] = rig.link(new Ecu(rig.context, 20));
                busy.countDown();
                rig.linkIsThrough();
            });
            await(() -> !rig.quiet.isEmpty(), "the tab hears why");
            assertEquals(1, rig.quiet.size(), rig.quiet.toString());
            assertTrue(rig.quiet.get(0).contains("The ECU session changed."), rig.quiet.toString());
            assertEquals("0 0 0 0", ecu[0].writes + " " + ecu[0].packets + " " + ecu[1].writes + " " + ecu[1].packets);
        }
    }

    /** No link, a link that closed and an offline tune keep the words they had. */
    @Test
    void theOtherRefusalsKeepTheirWords(@TempDir Path points) throws Throwable {
        try (Rig rig = new Rig(points)) {
            Ecu[] ecu = new Ecu[1];
            onEdt(() -> {
                ecu[0] = rig.link(new Ecu(rig.context, 10));
                rig.build();
                rig.link(null);
                assertTrue(rig.context.isTuneTakenIn(), "no link");
                rig.context.burnTune(rig.quiet::add);
                rig.link(ecu[0]);
                rig.context.setOfflineMode(true);
                assertTrue(rig.context.isTuneTakenIn(), "offline");
                rig.context.burnTune(rig.quiet::add);
                rig.context.setOfflineMode(false);
                assertEquals(2, rig.quiet.size());
                for (String why : rig.quiet) {
                    assertEquals("Tuning takes no burn now: not connected, a tune review, a firmware update, or a "
                        + "remote session without editing.", why);
                }
                rig.quiet.clear();
                ecu[0].close();
                assertTrue(rig.context.isTuneTakenIn(), "a closed link");
                rig.context.burnTune(rig.quiet::add);
            });
            await(() -> !rig.quiet.isEmpty(), "the closed link");
            assertEquals("Failed to burn tune (some pages may already be persisted): The ECU session changed.",
                rig.quiet.get(0));
            assertEquals(0, ecu[0].packets);
        }
    }

    @Test
    void burnsAfterTuningIsBuiltOnAConnectedEcu(@TempDir Path points) throws Throwable {
        try (Rig rig = new Rig(points)) {
            Ecu[] ecu = new Ecu[1];
            onEdt(() -> {
                ecu[0] = rig.link(new Ecu(rig.context, 10));
                rig.build();
            });
            rig.burns(ecu[0], 10);
        }
    }

    @Test
    void burnsAfterTheFirstConnectAndAfterAReconnect(@TempDir Path points) throws Throwable {
        try (Rig rig = new Rig(points)) {
            Ecu[] ecu = new Ecu[1];
            onEdt(rig::build);
            for (int i = 0; i < 3; i++) {
                onEdt(() -> ecu[0] = rig.link(new Ecu(rig.context, 10)));
                rig.connected();
                rig.burns(ecu[0], 10);
                rig.disconnected();
            }
        }
    }

    /** Tuning was built while the tune was being read, and an edit from another tab is the first to use it. */
    @Test
    void burnsAfterAnEditTookTheLinksTune(@TempDir Path points) throws Throwable {
        try (Rig rig = new Rig(points)) {
            Ecu[] ecu = new Ecu[1];
            onEdt(() -> {
                ecu[0] = rig.link(new Ecu(rig.context, -1));
                rig.build();
                assertFalse(rig.tuning.applyEdit(image -> { }));
                ecu[0].ram = tune(10);
                assertTrue(rig.tuning.applyEdit(image -> { }));
            });
            rig.burns(ecu[0], 10);
        }
    }

    /** The same, and a page of the menu is the first to use it. */
    @Test
    void burnsAfterAPageTookTheLinksTune(@TempDir Path points) throws Throwable {
        try (Rig rig = new Rig(points)) {
            Ecu[] ecu = new Ecu[1];
            onEdt(() -> {
                ecu[0] = rig.link(new Ecu(rig.context, -1));
                rig.build();
                assertNull(rig.tuning.getTuneImage());
                ecu[0].ram = tune(10);
                rig.tuning.navigateToField("page", "value");
            });
            onEdt(() -> assertNotNull(rig.tuning.getTuneImage(), "the page is shown"));
            rig.burns(ecu[0], 10);
        }
    }

    /** A tune loaded from a file with no ECU, then an ECU: Tuning takes its tune, nothing was edited. */
    @Test
    void burnsAfterAnEcuReplacedAnOfflineTune(@TempDir Path points) throws Throwable {
        try (Rig rig = new Rig(points)) {
            Ecu[] ecu = new Ecu[1];
            onEdt(() -> {
                rig.context.setOfflineMode(true);
                rig.build();
                rig.tuning.seedOfflineImage(tune(30), null);
                ecu[0] = rig.link(new Ecu(rig.context, 10));
            });
            rig.connected();
            assertFalse(rig.context.isOfflineMode());
            rig.burns(ecu[0], 10);
        }
    }

    /** The tune of a remote session, which the ECU of this link already runs, is adopted as the working tune. */
    @Test
    void burnsAfterARemoteTuneWasAdopted(@TempDir Path points) throws Throwable {
        try (Rig rig = new Rig(points)) {
            Ecu[] ecu = new Ecu[1];
            onEdt(() -> {
                rig.link(new Ecu(rig.context, 10));
                rig.build();
            });
            rig.connected();
            onEdt(() -> {
                ecu[0] = rig.link(new Ecu(rig.context, 20));
                assertTrue(rig.tuning.adoptRemoteTune(ecu[0], tune(20), tune(20), true, null));
            });
            rig.burns(ecu[0], 20);
        }
    }
}
