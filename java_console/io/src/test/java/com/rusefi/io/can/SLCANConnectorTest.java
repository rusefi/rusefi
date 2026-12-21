package com.rusefi.io.can;

import org.junit.jupiter.api.Test;
import com.opensr5.io.DataListener;
import com.rusefi.libopenblt.transport.XcpCan;
import com.rusefi.binaryprotocol.IncomingDataBuffer;
import com.rusefi.io.serial.AbstractIoStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class SLCANConnectorTest {
    @Test
    void deliberateCloseDuringReceiveDoesNotReportAdapterFailure() throws Exception {
        FakeSerial serial = new FakeSerial(true);
        SLCANConnector connector = new SLCANConnector("fake", 6, () -> serial);
        connector.open(new CanAddress(0x720, false));
        serial.onBufferAccess = connector::close;
        serial.reply("t");
        assertFalse(connector.receive(100).isPresent());
    }

    @Test
    void openBltConnectFiltersTunerTrafficAndReadsExtendedReply() throws Exception {
        FakeSerial serial = new FakeSerial(true);
        SLCANConnector connector = new SLCANConnector("fake", 6, () -> serial);
        XcpCan xcp = new XcpCan(
            connector, new CanAddress(0x10667, true), new CanAddress(0x107e1, true));
        xcp.connect();
        try {
            serial.reply("t720201AA\rT000107E18FF10010800080101\r");
            assertArrayEquals(new byte[]{-1, 16, 1, 8, 0, 8, 1, 1},
                xcp.sendPacket(new byte[]{-1, 0}, 100, 8));
            assertTrue(serial.commands.contains("T000106672FF00"));
        } finally {
            xcp.disconnect();
        }
        assertTrue(serial.isClosed());
    }

    @Test
    void canableSetupUsesVersionBarriersAndCloseIsIdempotent() throws Exception {
        FakeSerial serial = new FakeSerial(true);
        SLCANConnector connector = new SLCANConnector("fake", 6, () -> serial);
        connector.open(new CanAddress(0x720, false));
        connector.close();
        connector.close();
        assertEquals(Arrays.asList("C", "V", "S6", "V", "O", "V", "C"), serial.commands);
        assertTrue(serial.isClosed());
    }

    @Test
    void weActSetupUsesCanableVersionBarriers() throws Exception {
        FakeSerial serial = new FakeSerial(true);
        serial.banner = "WeAct Studio V1.0.0.3_bb264e71";
        try (SLCANConnector connector = new SLCANConnector("fake", 6, () -> serial)) {
            connector.open(new CanAddress(0x720, false));
            assertEquals(Arrays.asList("C", "V", "S6", "V", "A1", "V", "O", "V"), serial.commands);
            serial.reply("t7202AABB\r");
            assertEquals(new ClassicCanFrame(new CanAddress(0x720, false), new byte[]{(byte) 0xaa, (byte) 0xbb}),
                connector.receive(100).get());
        }
    }

    @Test
    void acknowledgedWeActStillUsesVersionBarriersAndEnablesRetransmission() throws Exception {
        FakeSerial serial = new FakeSerial(true);
        serial.banner = "WeAct Studio V1.0.0.6_4fa52575";
        serial.acknowledgeSetup = true;
        try (SLCANConnector connector = new SLCANConnector("fake", 6, () -> serial)) {
            connector.open(new CanAddress(0x720, false));
            assertEquals(Arrays.asList("C", "V", "S6", "V", "A1", "V", "O", "V"), serial.commands);
            assertTrue(serial.automaticRetransmission);
        }
    }

    @Test
    void weActEnablesArbitrationRetriesBeforeSendingOnContendedBus() throws Exception {
        FakeSerial serial = new FakeSerial(true);
        serial.banner = "WeAct Studio V1.0.0.6_4fa52575";
        serial.contended = true;
        try (SLCANConnector connector = new SLCANConnector("fake", 6, () -> serial)) {
            connector.open(new CanAddress(0x720, false));
            connector.send(new ClassicCanFrame(new CanAddress(0x710, false),
                new byte[]{0x30, 0, 0}));
            assertTrue(serial.automaticRetransmission);
            assertTrue(serial.commands.indexOf("A1") < serial.commands.indexOf("O"));
            assertEquals(new ClassicCanFrame(new CanAddress(0x720, false), new byte[]{1, (byte) 0xaa}),
                connector.receive(100).get());
        }
    }

    @Test
    void rejectedWeActRetransmissionSetupStopsBeforeOpeningCan() {
        FakeSerial serial = new FakeSerial(true);
        serial.banner = "WeAct Studio V1.0.0.6_4fa52575";
        serial.rejectAutomaticRetransmission = true;
        SLCANConnector connector = new SLCANConnector("fake", 6, () -> serial);
        IOException failure = assertThrows(IOException.class,
            () -> connector.open(new CanAddress(0x720, false)));
        assertTrue(failure.getMessage().contains("A1"));
        assertFalse(serial.commands.contains("O"));
        assertTrue(serial.isClosed());
    }

    @Test
    void lawicelSetupAndReceivePreservePartialLinesAndFilterBusTraffic() throws Exception {
        FakeSerial serial = new FakeSerial(false);
        try (SLCANConnector connector = new SLCANConnector("fake", 6, () -> serial)) {
            connector.open(new CanAddress(0x720, false));
            assertEquals(Arrays.asList("C", "V", "S6", "O"), serial.commands);
            serial.reply("z\rT00000720201AA\rr7208\rt123201AA\rt7202");
            assertFalse(connector.receive(10).isPresent());
            serial.reply("01AA\r");
            assertEquals(new ClassicCanFrame(new CanAddress(0x720, false), new byte[]{1, (byte) 0xaa}),
                connector.receive(100).get());
            serial.reply("\u0007");
            assertThrows(IOException.class, () -> connector.receive(100));
        }
    }

    @Test
    void failedSetupReleasesSerialPort() {
        FakeSerial serial = new FakeSerial(false);
        serial.rejectOpen = true;
        SLCANConnector connector = new SLCANConnector("fake", 6, () -> serial);
        assertThrows(IOException.class, () -> connector.open(new CanAddress(0x720, false)));
        assertTrue(serial.isClosed());
    }

    private static final class FakeSerial extends AbstractIoStream {
        final IncomingDataBuffer buffer = new IncomingDataBuffer("SLCAN test", getStreamStats());
        final List<String> commands = new ArrayList<>();
        final boolean canable;
        String banner = "16e7497-dirty github.com/normaldotcom/canable2.git";
        boolean rejectOpen;
        boolean contended;
        boolean automaticRetransmission;
        boolean rejectAutomaticRetransmission;
        boolean acknowledgeSetup;
        Runnable onBufferAccess = () -> {};

        FakeSerial(boolean canable) {
            this.canable = canable;
        }

        @Override
        public IncomingDataBuffer getDataBuffer() {
            onBufferAccess.run();
            return buffer;
        }

        @Override
        public void setInputListener(DataListener listener) {
        }

        void reply(String text) {
            buffer.addData(text.getBytes(StandardCharsets.US_ASCII));
        }

        @Override
        public void write(byte[] bytes) {
            String command = new String(bytes, StandardCharsets.US_ASCII).trim();
            commands.add(command);
            if (command.equals("A1")) {
                if (rejectAutomaticRetransmission) {
                    reply("\u0007");
                } else {
                    automaticRetransmission = true;
                    reply("\r");
                }
            } else if (command.startsWith("t") && contended) {
                if (automaticRetransmission) reply("\rt720201AA\r");
            } else if (command.equals("V")) {
                reply(canable ? banner + "\r" : "V1220\r");
            } else if (rejectOpen && command.equals("O")) {
                reply("\u0007");
            } else if (!canable || acknowledgeSetup) {
                reply("\r");
            }
        }
    }

    @Test
    void encodesIsoTpHelloAndExtendedFrames() {
        assertEquals("t1238070001532060EFC3", SLCANConnector.encode(new ClassicCanFrame(
            new CanAddress(0x123, false), new byte[]{7, 0, 1, 0x53, 0x20, 0x60, (byte) 0xef, (byte) 0xc3})));
        assertEquals("T001ABCDE201FF", SLCANConnector.encode(new ClassicCanFrame(
            new CanAddress(0x1abcde, true), new byte[]{1, (byte) 0xff})));
    }

    @Test
    void decodesClassicFramesWithOptionalTimestamp() {
        ClassicCanFrame expected = new ClassicCanFrame(new CanAddress(0x123, false), new byte[]{0x30, 0, 0});
        assertEquals(expected, SLCANConnector.decode("t1233300000").get());
        assertEquals(expected, SLCANConnector.decode("t1233300000ABCD").get());
        assertEquals(new CanAddress(0x1abcde, true), SLCANConnector.decode("T001ABCDE0").get().getAddress());
    }

    @Test
    void ignoresAcksRtrFdAndMalformedFrames() {
        for (String value : new String[]{"", "z", "Z", "r1238", "d1230", "tFFF0", "TFFFFFFFF0",
                "t1239", "t1232AA", "t1231GG", "t123100123", "t123100ZZZZ",
                "&t1230", "$t1230"}) {
            assertFalse(SLCANConnector.decode(value).isPresent(), value);
        }
    }

    @Test
    void recognizesLawicelAndActualCanableBanner() {
        assertTrue(SLCANConnector.isVersion("V1220"));
        assertTrue(SLCANConnector.isVersion("16e7497-dirty github.com/normaldotcom/canable2.git"));
        assertTrue(SLCANConnector.isVersion("WeAct Studio V1.0.0.3_bb264e71"));
        assertFalse(SLCANConnector.isVersion("V"));
        assertFalse(SLCANConnector.isVersion("rusEFI master"));
    }
}
