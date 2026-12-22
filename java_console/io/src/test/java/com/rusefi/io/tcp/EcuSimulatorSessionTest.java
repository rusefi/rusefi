package com.rusefi.io.tcp;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.Listener;
import com.rusefi.TestHelper;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.BinaryProtocolLocalCache;
import com.rusefi.binaryprotocol.FsImageReader;
import com.rusefi.binaryprotocol.IniFileProvider;
import com.rusefi.binaryprotocol.IniNotFoundException;
import com.rusefi.config.generated.Integration;
import com.rusefi.config.generated.VariableRegistryValues;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.LinkManager;
import com.rusefi.io.commands.PTraceHelper;
import com.rusefi.proxy.MockIniFileProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static com.rusefi.TestHelper.assertLatch;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Java ECU behind a TCP socket: packet framing, and the real console protocol client talking to it
 *
 * @see EcuSimulatorTest command by command coverage
 */
public class EcuSimulatorSessionTest {
    private IniFileProvider previousProvider;
    private boolean previousCacheFlag;
    private ConfigurationImage image;
    private TestHelper.VirtualController controller;

    @BeforeEach
    public void setUp() throws IOException {
        previousProvider = BinaryProtocol.iniFileProvider;
        previousCacheFlag = BinaryProtocolLocalCache.DISABLE_LOCAL_CONFIGURATION_CACHE;
        MockIniFileProvider.install();
        BinaryProtocolLocalCache.DISABLE_LOCAL_CONFIGURATION_CACHE = true;

        image = TestHelper.prepareImage(0);
        for (int i = 0; i < image.getSize(); i++) {
            image.getContent()[i] = (byte) (i * 7);
        }
        controller = TestHelper.createVirtualController(image, 0, Listener.empty(), new BinaryProtocolServer.Context());
    }

    @AfterEach
    public void tearDown() {
        controller.close();
        BinaryProtocol.iniFileProvider = previousProvider;
        BinaryProtocolLocalCache.DISABLE_LOCAL_CONFIGURATION_CACHE = previousCacheFlag;
    }

    private TcpIoStream connect() throws IOException {
        return new TcpIoStream("[test] ", new Socket(TcpConnector.LOCALHOST, controller.getPort()));
    }

    private static byte[] readRaw(TcpIoStream stream, int count) throws IOException {
        byte[] bytes = new byte[count];
        stream.getDataBuffer().read(bytes);
        return bytes;
    }

    @Test
    public void framingErrorsDoNotBreakSession() throws IOException {
        TcpIoStream stream = connect();
        try {
            // size zero
            stream.write(new byte[]{0, 0});
            stream.flush();
            assertArrayEquals(new byte[]{(byte) Integration.TS_RESPONSE_OUT_OF_RANGE}, stream.getDataBuffer().getPacket("size"));

            // valid size and command, CRC is wrong
            stream.write(new byte[]{0, 1, Integration.TS_HELLO_COMMAND, 1, 2, 3, 4});
            stream.flush();
            assertArrayEquals(new byte[]{(byte) Integration.TS_RESPONSE_CRC_FAILURE}, stream.getDataBuffer().getPacket("crc"));

            stream.sendPacket(new byte[]{'#'});
            assertArrayEquals(new byte[]{(byte) Integration.TS_RESPONSE_UNRECOGNIZED_COMMAND}, stream.getDataBuffer().getPacket("unknown"));
            assertEquals(1, controller.getSimulator().getUnknownCommandsCount());

            assertEquals(VariableRegistryValues.TS_SIGNATURE, BinaryProtocol.getSignature(stream));
        } finally {
            stream.close();
        }
    }

    @Test
    public void commandsWithoutFraming() throws IOException {
        TcpIoStream stream = connect();
        try {
            stream.write(new byte[]{Integration.TS_COMMAND_F});
            stream.flush();
            assertEquals(Integration.TS_PROTOCOL, new String(readRaw(stream, Integration.TS_PROTOCOL.length()), StandardCharsets.US_ASCII));

            stream.write(new byte[]{Integration.TS_QUERY_COMMAND});
            stream.flush();
            String signature = VariableRegistryValues.TS_SIGNATURE + "\0";
            assertEquals(signature, new String(readRaw(stream, signature.length()), StandardCharsets.US_ASCII));

            // framed test command is answered without a frame as well
            stream.sendPacket(new byte[]{Integration.TS_TEST_COMMAND});
            String hash = EcuSimulator.SIGNATURE_HASH + "\0";
            assertEquals(hash, new String(readRaw(stream, hash.length()), StandardCharsets.US_ASCII));
        } finally {
            stream.close();
        }
    }

    private static <T> T onCommunicationThread(LinkManager linkManager, Callable<T> action) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Exception> failure = new AtomicReference<>();
        linkManager.submit(() -> {
            try {
                result.set(action.call());
            } catch (Exception e) {
                failure.set(e);
            }
        }).get(1, TimeUnit.MINUTES);
        if (failure.get() != null) {
            throw failure.get();
        }
        return result.get();
    }

    @Test
    public void reviewedRamSurvivesReconnectAndExplicitBurnPersistsWithoutAnotherWrite() throws Exception, IniNotFoundException {
        EcuSimulator ecu = controller.getSimulator();
        IniFileModel ini = BinaryProtocol.iniFileProvider.provide(VariableRegistryValues.TS_SIGNATURE);
        ConfigurationImage edited = image.clone();
        edited.getContent()[100] = 55;
        try (LinkManager link = new LinkManager().setNeedPullData(false); TcpIoStream stream = connect()) {
            BinaryProtocol first = new BinaryProtocol(link, stream);
            first.setIniFileForUnitTest(ini);
            first.setConfigurationImage(image);
            onCommunicationThread(link, () -> {
                first.uploadChangesWithoutBurn(edited);
                return null;
            });
        }
        assertArrayEquals(edited.getContent(), ecu.getPage(EcuSimulator.PAGE_SETTINGS));
        assertNull(ecu.getBurnedPage(EcuSimulator.PAGE_SETTINGS));
        try (LinkManager link = new LinkManager().setNeedPullData(false); TcpIoStream stream = connect()) {
            BinaryProtocol replacement = new BinaryProtocol(link, stream);
            replacement.setIniFileForUnitTest(ini);
            onCommunicationThread(link, () -> {
                assertTrue(replacement.matchesEcuRam(edited));
                replacement.adoptReviewedTune(edited);
                assertEquals(0, ecu.getBurnCount());
                replacement.burn();
                return null;
            });
        }
        assertEquals(1, ecu.getBurnCount());
        assertArrayEquals(edited.getContent(), ecu.getBurnedPage(EcuSimulator.PAGE_SETTINGS));
    }

    @Test
    public void consoleClient() throws Exception {
        EcuSimulator simulator = controller.getSimulator();
        byte[] luaPage = new byte[10000];
        Arrays.fill(luaPage, (byte) 0x33);
        simulator.setPage(EcuSimulator.PAGE_LUA, luaPage);
        byte[] fsImage = new byte[9000];
        for (int i = 0; i < fsImage.length; i++) {
            fsImage[i] = (byte) (i / 3);
        }
        simulator.setFsImage(fsImage);
        simulator.appendText("hello from ECU");

        CountDownLatch connected = new CountDownLatch(1);
        LinkManager linkManager = new LinkManager().setNeedPullData(false);
        try {
            linkManager.startAndConnect(TcpConnector.LOCALHOST + ":" + controller.getPort(), new ConnectionStatusLogic.Listener() {
                @Override
                public void onConnectionStatus(boolean isConnected) {
                }

                @Override
                public void onConnectionEstablished() {
                    connected.countDown();
                }

                @Override
                public void onConnectionFailed(String s) {
                }
            });
            assertLatch("Connection established", connected);
            BinaryProtocol bp = linkManager.getBinaryProtocol();

            // image read is chunked and validated against the CRC which the ECU reports
            assertArrayEquals(image.getContent(), bp.getControllerConfiguration().getContent());

            // more than one chunk of a page besides the settings page
            assertArrayEquals(luaPage, onCommunicationThread(linkManager, () -> bp.readFromPage(EcuSimulator.PAGE_LUA, 0, luaPage.length)));

            byte[] patch = {1, 2, 3, 4};
            onCommunicationThread(linkManager, () -> {
                bp.writeInBlocks(patch, 0, 100, patch.length);
                bp.burn();
                return null;
            });
            assertArrayEquals(patch, Arrays.copyOfRange(simulator.getPage(EcuSimulator.PAGE_SETTINGS), 100, 104));
            assertEquals(1, simulator.getBurnCount());
            assertEquals((Integer) com.rusefi.binaryprotocol.IoHelper.getCrc32(simulator.getPage(EcuSimulator.PAGE_SETTINGS)),
                onCommunicationThread(linkManager, () -> bp.getCrcFromController(image.getSize())));

            assertEquals("hello from ECU", onCommunicationThread(linkManager, bp::requestPendingTextMessages));

            // client first asks for more than the ECU can send in one response, then falls back to smaller chunks
            simulator.setMaxResponseSize(1024);
            assertArrayEquals(fsImage, onCommunicationThread(linkManager, () -> FsImageReader.readImage(bp)));

            assertFalse(onCommunicationThread(linkManager, () -> PTraceHelper.requestWaitAndGetPTrace(bp)).isEmpty());

            assertEquals(1, simulator.getUnknownCommandsCount(),
                "The legacy ECU rejects the optional save-status probe before the client falls back to Burn");
        } finally {
            linkManager.close();
        }
    }
}
