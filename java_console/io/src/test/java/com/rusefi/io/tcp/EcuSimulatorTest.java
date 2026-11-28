package com.rusefi.io.tcp;

import com.rusefi.binaryprotocol.FsImageReader;
import com.rusefi.binaryprotocol.IoHelper;
import com.rusefi.composite.CompositeEvent;
import com.rusefi.composite.CompositeParser;
import com.rusefi.config.generated.Integration;
import com.rusefi.config.generated.VariableRegistryValues;
import com.rusefi.tracing.Entry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Every command of the TunerStudio protocol, one request at a time and without any transport
 *
 * @see EcuSimulatorSessionTest same simulator behind a TCP socket
 */
public class EcuSimulatorTest {
    private static final int SETTINGS_SIZE = 600;
    private static final int OUTPUTS_SIZE = 300;

    private byte[] outputs;
    private EcuSimulator simulator;

    @BeforeEach
    public void setUp() {
        byte[] settings = new byte[SETTINGS_SIZE];
        for (int i = 0; i < settings.length; i++) {
            settings[i] = (byte) i;
        }
        outputs = new byte[OUTPUTS_SIZE];
        for (int i = 0; i < outputs.length; i++) {
            outputs[i] = (byte) (255 - i);
        }
        simulator = new EcuSimulator(settings, outputs);
    }

    private static byte[] request(char command, int... arguments) {
        byte[] packet = new byte[1 + arguments.length];
        packet[0] = (byte) command;
        for (int i = 0; i < arguments.length; i++) {
            packet[1 + i] = (byte) arguments[i];
        }
        return packet;
    }

    /**
     * @return command followed by little-endian 16 bit arguments and optional raw content
     */
    private static byte[] request16(char command, byte[] content, int... arguments) {
        ByteArrayOutputStream packet = new ByteArrayOutputStream();
        packet.write(command);
        for (int argument : arguments) {
            packet.write(argument);
            packet.write(argument >> 8);
        }
        packet.write(content, 0, content.length);
        return packet.toByteArray();
    }

    private static byte[] request32(char command, long... arguments) {
        ByteArrayOutputStream packet = new ByteArrayOutputStream();
        packet.write(command);
        for (long argument : arguments) {
            for (int i = 0; i < 4; i++) {
                packet.write((int) (argument >> (8 * i)));
            }
        }
        return packet.toByteArray();
    }

    private static final byte[] NONE = new byte[0];

    private byte[] data(byte[] request) {
        EcuSimulator.Response response = simulator.handleCrcCommand(request);
        assertTrue(response.isFramed());
        assertEquals(Integration.TS_RESPONSE_OK, response.getCode());
        return Arrays.copyOfRange(response.getBytes(), 1, response.getBytes().length);
    }

    private void assertError(int code, byte[] request) {
        EcuSimulator.Response response = simulator.handleCrcCommand(request);
        assertTrue(response.isFramed());
        assertEquals(code, response.getCode());
        assertEquals(1, response.getBytes().length);
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.US_ASCII);
    }

    @Test
    public void signature() {
        String expected = VariableRegistryValues.TS_SIGNATURE + "\0";
        assertEquals(expected, text(data(request(Integration.TS_HELLO_COMMAND))));

        // TunerStudio port scan: no size, no CRC and no response code
        for (char command : new char[]{Integration.TS_HELLO_COMMAND, Integration.TS_QUERY_COMMAND}) {
            EcuSimulator.Response plain = simulator.handlePlainCommand((byte) command);
            assertFalse(plain.isFramed());
            assertEquals(expected, text(plain.getBytes()));
        }

        simulator.setSignature("rusEFI test");
        assertEquals("rusEFI test\0", text(data(request(Integration.TS_HELLO_COMMAND))));
    }

    @Test
    public void protocolVersion() {
        EcuSimulator.Response response = simulator.handlePlainCommand((byte) Integration.TS_COMMAND_F);
        assertFalse(response.isFramed());
        assertEquals(Integration.TS_PROTOCOL, text(response.getBytes()));
    }

    @Test
    public void firstByteOfPacketSizeIsNotPlainCommand() {
        assertNull(simulator.handlePlainCommand((byte) 0));
        assertNull(simulator.handlePlainCommand((byte) 1));
    }

    @Test
    public void firmwareVersion() {
        simulator.setFirmwareVersion("rusEFI v20261128@1");
        assertEquals("rusEFI v20261128@1\0", text(data(request(Integration.TS_GET_FIRMWARE_VERSION))));
    }

    @Test
    public void testCommandIsNeverFramed() {
        for (EcuSimulator.Response response : Arrays.asList(
            simulator.handlePlainCommand((byte) Integration.TS_TEST_COMMAND),
            simulator.handlePlainCommand((byte) 'T'),
            simulator.handleCrcCommand(request(Integration.TS_TEST_COMMAND)),
            simulator.handleCrcCommand(request('T')))) {
            assertFalse(response.isFramed());
            String text = text(response.getBytes());
            assertTrue(text.startsWith(VariableRegistryValues.SIGNATURE_HASH + "\0"), text);
            assertTrue(text.endsWith(Integration.PROTOCOL_TEST_RESPONSE_TAG + "\r\n"), text);
        }
    }

    @Test
    public void outputChannels() {
        assertArrayEquals(Arrays.copyOfRange(outputs, 10, 30), data(request16(Integration.TS_OUTPUT_COMMAND, NONE, 10, 20)));
        // without offset and size: the whole frame
        assertArrayEquals(outputs, data(request(Integration.TS_OUTPUT_COMMAND)));
        assertArrayEquals(outputs, data(request(Integration.TS_OUTPUT_ALL_COMMAND)));

        assertError(Integration.TS_RESPONSE_OUT_OF_RANGE, request16(Integration.TS_OUTPUT_COMMAND, NONE, OUTPUTS_SIZE - 1, 2));
        assertError(Integration.TS_RESPONSE_UNDERRUN, request(Integration.TS_OUTPUT_COMMAND, 0, 0));
    }

    @Test
    public void outputChannelsUpdater() {
        simulator.setOutputsUpdater((frame, uptimeMs) -> frame[0] = 42);
        assertArrayEquals(new byte[]{42}, data(request16(Integration.TS_OUTPUT_COMMAND, NONE, 0, 1)));
    }

    @Test
    public void scatteredRead() {
        // nothing is selected until the offsets page is written
        assertEquals(0, data(request(Integration.TS_GET_SCATTERED_GET_COMMAND)).length);

        // type 1 = one byte at offset 3, type 2 = two bytes at offset 100, type 3 = four bytes past the end
        byte[] offsets = request16((char) 0, NONE, (1 << 13) | 3, (2 << 13) | 100, (3 << 13) | (OUTPUTS_SIZE - 1));
        offsets = Arrays.copyOfRange(offsets, 1, offsets.length);
        assertEquals(0, data(request16(Integration.TS_CHUNK_WRITE_COMMAND, offsets,
            EcuSimulator.PAGE_SCATTER_OFFSETS, 0, offsets.length)).length);

        assertArrayEquals(new byte[]{outputs[3], outputs[100], outputs[101], outputs[OUTPUTS_SIZE - 1], 0, 0, 0},
            data(request(Integration.TS_GET_SCATTERED_GET_COMMAND)));

        // types above 4 have no meaning: nothing of the response goes out
        byte[] malformed = {0, (byte) (5 << 5)};
        data(request16(Integration.TS_CHUNK_WRITE_COMMAND, malformed, EcuSimulator.PAGE_SCATTER_OFFSETS, 6, malformed.length));
        assertError(Integration.TS_RESPONSE_OUT_OF_RANGE, request(Integration.TS_GET_SCATTERED_GET_COMMAND));
    }

    @Test
    public void readSettings() {
        assertArrayEquals(new byte[]{5, 6, 7}, data(request16(Integration.TS_READ_COMMAND, NONE, EcuSimulator.PAGE_SETTINGS, 5, 3)));
        // older single-page firmware: no page argument
        assertArrayEquals(new byte[]{5, 6, 7}, data(request16(Integration.TS_READ_COMMAND, NONE, 5, 3)));
        assertArrayEquals(new byte[]{5, 6, 7}, data(request32(Integration.TS_READ32_COMMAND, EcuSimulator.PAGE_SETTINGS, 5, 3)));

        assertError(Integration.TS_RESPONSE_OUT_OF_RANGE, request16(Integration.TS_READ_COMMAND, NONE, EcuSimulator.PAGE_SETTINGS, SETTINGS_SIZE - 1, 2));
        assertError(Integration.TS_RESPONSE_OUT_OF_RANGE, request16(Integration.TS_READ_COMMAND, NONE, EcuSimulator.PAGE_LUA, 0, 1));
        assertError(Integration.TS_RESPONSE_OUT_OF_RANGE, request16(Integration.TS_READ_COMMAND, NONE, 0x7700, 0, 0));
        assertError(Integration.TS_RESPONSE_UNDERRUN, request(Integration.TS_READ_COMMAND, 0, 0));
        assertError(Integration.TS_RESPONSE_UNDERRUN, request(Integration.TS_READ32_COMMAND, 0, 0, 0, 0));
    }

    @Test
    public void responseBufferLimit() {
        simulator.setMaxResponseSize(100);
        assertEquals(100, data(request16(Integration.TS_READ_COMMAND, NONE, EcuSimulator.PAGE_SETTINGS, 0, 100)).length);
        assertError(Integration.TS_RESPONSE_OUT_OF_RANGE, request16(Integration.TS_READ_COMMAND, NONE, EcuSimulator.PAGE_SETTINGS, 0, 101));
    }

    @Test
    public void writeSettings() {
        byte[] content = {9, 8, 7};
        assertEquals(0, data(request16(Integration.TS_CHUNK_WRITE_COMMAND, content, EcuSimulator.PAGE_SETTINGS, 20, 3)).length);
        assertArrayEquals(content, data(request16(Integration.TS_READ_COMMAND, NONE, EcuSimulator.PAGE_SETTINGS, 20, 3)));
        assertArrayEquals(content, Arrays.copyOfRange(simulator.getPage(EcuSimulator.PAGE_SETTINGS), 20, 23));

        // older single-page firmware: no page argument
        data(request16(Integration.TS_CHUNK_WRITE_COMMAND, new byte[]{1, 2}, 40, 2));
        assertArrayEquals(new byte[]{1, 2}, data(request16(Integration.TS_READ_COMMAND, NONE, EcuSimulator.PAGE_SETTINGS, 40, 2)));

        // count which goes beyond the received content must not reach the page
        assertError(Integration.TS_RESPONSE_UNDERRUN, request16(Integration.TS_CHUNK_WRITE_COMMAND, content, EcuSimulator.PAGE_SETTINGS, 20, 200));
        assertError(Integration.TS_RESPONSE_OUT_OF_RANGE, request16(Integration.TS_CHUNK_WRITE_COMMAND, content, EcuSimulator.PAGE_SETTINGS, SETTINGS_SIZE - 2, 3));
        assertError(Integration.TS_RESPONSE_OUT_OF_RANGE, request16(Integration.TS_CHUNK_WRITE_COMMAND, content, EcuSimulator.PAGE_LUA, 0, 3));
    }

    @Test
    public void extraPage() {
        simulator.setPage(EcuSimulator.PAGE_LUA, new byte[16]);
        byte[] script = "x=1".getBytes(StandardCharsets.US_ASCII);
        data(request16(Integration.TS_CHUNK_WRITE_COMMAND, script, EcuSimulator.PAGE_LUA, 2, script.length));

        assertArrayEquals(script, data(request16(Integration.TS_READ_COMMAND, NONE, EcuSimulator.PAGE_LUA, 2, script.length)));
        assertArrayEquals(script, Arrays.copyOfRange(simulator.getPage(EcuSimulator.PAGE_LUA), 2, 2 + script.length));
        assertThrows(IllegalArgumentException.class, () -> simulator.setPage(EcuSimulator.PAGE_SETTINGS, new byte[1]));
    }

    private static byte[] crcBytes(byte[] content) {
        byte[] expected = new byte[4];
        IoHelper.putInt(expected, 0, IoHelper.getCrc32(content));
        return expected;
    }

    @Test
    public void crc() {
        byte[] settings = simulator.getPage(EcuSimulator.PAGE_SETTINGS);
        byte[] whole = crcBytes(settings);
        assertArrayEquals(whole, data(request16(Integration.TS_CRC_CHECK_COMMAND, NONE, EcuSimulator.PAGE_SETTINGS, 0, SETTINGS_SIZE)));
        assertArrayEquals(whole, data(request(Integration.TS_CRC_CHECK_COMMAND)));
        assertArrayEquals(whole, data(request16(Integration.TS_CRC_CHECK_COMMAND, NONE, 0, SETTINGS_SIZE)));
        assertArrayEquals(whole, data(request32(Integration.TS_CRC32_CHECK_COMMAND, EcuSimulator.PAGE_SETTINGS, 0, SETTINGS_SIZE)));

        byte[] part = crcBytes(Arrays.copyOfRange(settings, 100, 150));
        assertArrayEquals(part, data(request16(Integration.TS_CRC_CHECK_COMMAND, NONE, EcuSimulator.PAGE_SETTINGS, 100, 50)));

        assertError(Integration.TS_RESPONSE_OUT_OF_RANGE, request16(Integration.TS_CRC_CHECK_COMMAND, NONE, EcuSimulator.PAGE_SETTINGS, 1, SETTINGS_SIZE));
        assertError(Integration.TS_RESPONSE_OUT_OF_RANGE, request16(Integration.TS_CRC_CHECK_COMMAND, NONE, 0x7700, 0, 0));
        assertError(Integration.TS_RESPONSE_UNDERRUN, request(Integration.TS_CRC_CHECK_COMMAND, 0, 0));
        assertError(Integration.TS_RESPONSE_UNDERRUN, request(Integration.TS_CRC32_CHECK_COMMAND, 0, 0));
    }

    @Test
    public void filesystemImage() {
        long sizePage = FsImageReader.TS_PAGE_FS_IMAGE_SIZE & 0xFFFFFFFFL;
        long dataPage = FsImageReader.TS_PAGE_FS_IMAGE_DATA & 0xFFFFFFFFL;
        assertError(Integration.TS_RESPONSE_OUT_OF_RANGE, request32(Integration.TS_READ32_COMMAND, sizePage, 0, 4));

        byte[] image = new byte[0x1234];
        Arrays.fill(image, (byte) 0x5A);
        simulator.setFsImage(image);

        assertArrayEquals(new byte[]{0x34, 0x12, 0, 0}, data(request32(Integration.TS_READ32_COMMAND, sizePage, 0, 4)));
        assertArrayEquals(Arrays.copyOfRange(image, 0x1000, 0x1234), data(request32(Integration.TS_READ32_COMMAND, dataPage, 0x1000, 0x234)));
        assertArrayEquals(crcBytes(image), data(request32(Integration.TS_CRC32_CHECK_COMMAND, dataPage, 0, image.length)));

        assertError(Integration.TS_RESPONSE_OUT_OF_RANGE, request32(Integration.TS_READ32_COMMAND, dataPage, 0x1000, 0x235));
        // read-only pages
        assertError(Integration.TS_RESPONSE_OUT_OF_RANGE, request16(Integration.TS_CHUNK_WRITE_COMMAND, new byte[1], 0x0001, 0, 1));
    }

    @Test
    public void burn() {
        byte[] burnOk = {Integration.TS_RESPONSE_BURN_OK};
        assertArrayEquals(burnOk, simulator.handleCrcCommand(request16(Integration.TS_BURN_COMMAND, NONE, EcuSimulator.PAGE_SETTINGS)).getBytes());
        // older single-page firmware: no page argument
        assertArrayEquals(burnOk, simulator.handleCrcCommand(request(Integration.TS_BURN_COMMAND)).getBytes());
        assertArrayEquals(burnOk, simulator.handleCrcCommand(request16(Integration.TS_BURN_COMMAND, NONE, EcuSimulator.PAGE_SCATTER_OFFSETS)).getBytes());
        assertEquals(3, simulator.getBurnCount());

        assertError(Integration.TS_RESPONSE_OUT_OF_RANGE, request16(Integration.TS_BURN_COMMAND, NONE, EcuSimulator.PAGE_LUA));
        assertError(Integration.TS_RESPONSE_OUT_OF_RANGE, request16(Integration.TS_BURN_COMMAND, NONE, EcuSimulator.PAGE_LTFT_TRIMS));
        simulator.setPage(EcuSimulator.PAGE_LUA, new byte[16]);
        simulator.setPage(EcuSimulator.PAGE_SECOND_TABLES, new byte[16]);
        assertArrayEquals(burnOk, simulator.handleCrcCommand(request16(Integration.TS_BURN_COMMAND, NONE, EcuSimulator.PAGE_LUA)).getBytes());
        assertArrayEquals(burnOk, simulator.handleCrcCommand(request16(Integration.TS_BURN_COMMAND, NONE, EcuSimulator.PAGE_SECOND_TABLES)).getBytes());
        assertEquals(5, simulator.getBurnCount());
    }

    @Test
    public void consoleCommandsAndText() {
        assertEquals(0, data(request(Integration.TS_GET_TEXT)).length);

        byte[] command = (Integration.TS_EXECUTE + " set rpm 1200 ").getBytes(StandardCharsets.US_ASCII);
        assertEquals(0, data(command).length);
        assertEquals(Arrays.asList("set rpm 1200"), simulator.getExecutedCommands());

        simulator.appendText("hello\r\n");
        simulator.appendText("world\r\n");
        assertEquals("hello\r\nworld\r\n", text(data(request(Integration.TS_GET_TEXT))));
        // the buffer is handed out only once
        assertEquals(0, data(request(Integration.TS_GET_TEXT)).length);
    }

    @Test
    public void configError() {
        assertEquals(0, data(request(Integration.TS_GET_CONFIG_ERROR)).length);
        simulator.setConfigError("Bad trigger");
        assertEquals("Bad trigger", text(data(request(Integration.TS_GET_CONFIG_ERROR))));
    }

    @Test
    public void ioTest() {
        // subsystem and index are big-endian
        assertEquals(0, data(request(Integration.TS_IO_TEST_COMMAND, 0, 0x14, 0, 3)).length);
        // arguments are optional for the response
        assertEquals(0, data(request(Integration.TS_IO_TEST_COMMAND)).length);

        List<int[]> commands = simulator.getIoTestCommands();
        assertEquals(1, commands.size());
        assertArrayEquals(new int[]{0x14, 3}, commands.get(0));
    }

    @Test
    public void simulateCan() {
        // number of response frames: there is no CAN bus
        assertArrayEquals(new byte[2], data(request(Integration.TS_SIMULATE_CAN, 0, 0)));
    }

    @Test
    public void toothLogger() {
        byte[] read = request(Integration.TS_SET_LOGGER_SWITCH, Integration.TS_COMPOSITE_READ);
        assertError(Integration.TS_RESPONSE_OUT_OF_RANGE, read);

        for (int enable : new int[]{Integration.TS_COMPOSITE_ENABLE, Integration.TS_COMPOSITE_PRI_ENABLE}) {
            assertEquals(0, data(request(Integration.TS_SET_LOGGER_SWITCH, enable)).length);
            assertTrue(simulator.isToothLoggerEnabled());

            EcuSimulator.Response response = simulator.handleCrcCommand(read);
            List<CompositeEvent> events = CompositeParser.parse(response.getBytes());
            assertEquals((response.getBytes().length - 1) / Integration.COMPOSITE_PACKET_SIZE, events.size());
            assertFalse(events.isEmpty());

            assertEquals(0, data(request(Integration.TS_SET_LOGGER_SWITCH, Integration.TS_COMPOSITE_DISABLE)).length);
            assertFalse(simulator.isToothLoggerEnabled());
            assertError(Integration.TS_RESPONSE_OUT_OF_RANGE, read);
        }

        assertError(Integration.TS_RESPONSE_UNDERRUN, request(Integration.TS_SET_LOGGER_SWITCH));
        assertError(Integration.TS_RESPONSE_UNRECOGNIZED_COMMAND, request(Integration.TS_SET_LOGGER_SWITCH, 99));
    }

    @Test
    public void compositeBufferEnablesToothLogger() {
        byte[] events = data(request(Integration.TS_GET_COMPOSITE_BUFFER_DONE_DIFFERENTLY));
        assertTrue(events.length > 0);
        assertEquals(0, events.length % Integration.COMPOSITE_PACKET_SIZE);
        assertTrue(simulator.isToothLoggerEnabled());
    }

    @Test
    public void triggerScope() {
        byte[] read = request(Integration.TS_SET_LOGGER_SWITCH, Integration.TS_TRIGGER_SCOPE_READ);
        assertError(Integration.TS_RESPONSE_OUT_OF_RANGE, read);
        assertEquals(0, data(request(Integration.TS_SET_LOGGER_SWITCH, Integration.TS_TRIGGER_SCOPE_ENABLE)).length);
        assertTrue(data(read).length > 0);
        assertEquals(0, data(request(Integration.TS_SET_LOGGER_SWITCH, Integration.TS_TRIGGER_SCOPE_DISABLE)).length);
        assertError(Integration.TS_RESPONSE_OUT_OF_RANGE, read);
    }

    @Test
    public void perfTrace() {
        // nothing was captured yet
        assertEquals(0, data(request(Integration.TS_PERF_TRACE_GET_BUFFER)).length);

        assertEquals(0, data(request(Integration.TS_PERF_TRACE_BEGIN)).length);
        EcuSimulator.Response response = simulator.handleCrcCommand(request(Integration.TS_PERF_TRACE_GET_BUFFER));
        List<Entry> entries = Entry.parseBuffer(response.getBytes());
        assertEquals((response.getBytes().length - 1) / 8, entries.size());
        assertFalse(entries.isEmpty());
    }

    @Test
    public void bootloader() {
        assertArrayEquals(new byte[]{Integration.TS_QUERY_BOOTLOADER_NONE}, data(request(Integration.TS_QUERY_BOOTLOADER)));
        simulator.setBootloader(Integration.TS_QUERY_BOOTLOADER_OPENBLT);
        assertArrayEquals(new byte[]{Integration.TS_QUERY_BOOTLOADER_OPENBLT}, data(request(Integration.TS_QUERY_BOOTLOADER)));
    }

    @Test
    public void boardCommand() {
        assertError(Integration.TS_RESPONSE_UNRECOGNIZED_COMMAND, request(Integration.TS_BOARD_COMMAND, 1, 2));
        assertEquals(1, simulator.getUnknownCommandsCount());

        simulator.setBoardCommandHandler(payload -> payload.length == 2 ? new byte[]{(byte) (payload[0] + payload[1])} : null);
        assertArrayEquals(new byte[]{3}, data(request(Integration.TS_BOARD_COMMAND, 1, 2)));
        // this board does not know that one
        assertError(Integration.TS_RESPONSE_UNRECOGNIZED_COMMAND, request(Integration.TS_BOARD_COMMAND, 1));
        assertEquals(2, simulator.getUnknownCommandsCount());
    }

    @Test
    public void commandsWhichFirmwareDoesNotHave() {
        assertError(Integration.TS_RESPONSE_UNRECOGNIZED_COMMAND, request(Integration.TS_GET_OUTPUTS_SIZE));
        assertError(Integration.TS_RESPONSE_UNRECOGNIZED_COMMAND, request(Integration.TS_ONLINE_PROTOCOL, 14));
        assertError(Integration.TS_RESPONSE_UNRECOGNIZED_COMMAND, request('#'));
        assertEquals(3, simulator.getUnknownCommandsCount());
        assertError(Integration.TS_RESPONSE_OUT_OF_RANGE, NONE);
    }

    @Test
    public void noOutputsAndNoSettings() {
        EcuSimulator empty = new EcuSimulator(new com.rusefi.binaryprotocol.BinaryProtocolState());
        assertEquals(1, empty.handleCrcCommand(request(Integration.TS_OUTPUT_COMMAND)).getBytes().length);
        assertNull(empty.getPage(EcuSimulator.PAGE_SETTINGS));
        assertEquals(Integration.TS_RESPONSE_OUT_OF_RANGE,
            empty.handleCrcCommand(request16(Integration.TS_READ_COMMAND, NONE, EcuSimulator.PAGE_SETTINGS, 0, 1)).getCode());
    }
}
