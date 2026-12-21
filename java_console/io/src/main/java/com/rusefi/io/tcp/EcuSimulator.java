package com.rusefi.io.tcp;

import com.devexperts.logging.Logging;
import com.opensr5.ConfigurationImage;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.BinaryProtocolState;
import com.rusefi.binaryprotocol.FsImageReader;
import com.rusefi.binaryprotocol.IncomingDataBuffer;
import com.rusefi.binaryprotocol.IoHelper;
import com.rusefi.config.generated.Integration;
import com.rusefi.config.generated.VariableRegistryValues;
import com.rusefi.io.IoStream;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static com.devexperts.logging.Logging.getLogging;

/**
 * Pure Java ECU side of the TunerStudio binary protocol: the same command set as
 * {@code TunerStudio::handleCrcCommand} and {@code TunerStudio::handlePlainCommand} in
 * firmware/console/binary/tunerstudio.cpp, answered from in-memory pages and an output channel frame.
 * No engine logic runs here; for that there is the C++ simulator. This class exists so that console,
 * proxy and backend code can be exercised without firmware.
 * <p>
 * Wire arguments are little-endian like rusEFI firmware. Three request forms are accepted where older
 * single-page firmware differs: reads, writes and CRC also take the legacy offset+count header.
 * <p>
 * Where firmware stays silent on a malformed request (short TS_READ32_COMMAND/TS_CRC32_CHECK_COMMAND,
 * unknown TS_SET_LOGGER_SWITCH mode) the simulator answers with an error code instead, so that a
 * client does not have to wait for its timeout.
 *
 * @see BinaryProtocolServer#start(EcuSimulator, int, com.rusefi.Listener, BinaryProtocolServer.Context)
 */
public class EcuSimulator {
    private static final Logging log = getLogging(EcuSimulator.class);

    // [tag:ts_page_table] page identifiers match firmware/console/binary/tunerstudio.h
    public static final int PAGE_SETTINGS = 0x0000;
    public static final int PAGE_SCATTER_OFFSETS = 0x0100;
    public static final int PAGE_LTFT_TRIMS = 0x0200;
    public static final int PAGE_SECOND_TABLES = 0x0300;
    public static final int PAGE_LUA = 0x0400;

    /**
     * Each scatter entry packs a 3-bit type in the top bits: 0 = unused, 1..4 = 1/2/4/8 byte field
     */
    private static final int SCATTER_MAX_TYPE = 4;
    private static final int MAX_PACKET_SIZE = 0xFFFF;
    private static final int PERF_TRACE_ENTRY_SIZE = 8;
    private static final int SYNTHETIC_EVENT_COUNT = 32;

    private final BinaryProtocolState state;
    private final Map<Integer, byte[]> extraPages = new HashMap<>();
    private final Map<Integer, byte[]> burnedPages = new HashMap<>();
    private final long startTime = System.currentTimeMillis();
    private final StringBuilder pendingText = new StringBuilder();
    private final List<String> executedCommands = new ArrayList<>();
    private final List<int[]> ioTestCommands = new ArrayList<>();
    private final AtomicInteger unknownCommands;

    /**
     * Hash suffix of TS_SIGNATURE. The generated SIGNATURE_HASH constant is not usable here: the code generator
     * emits it as a Java int, so it is missing whenever the unsigned CRC32 exceeds Integer.MAX_VALUE.
     */
    static final String SIGNATURE_HASH = VariableRegistryValues.TS_SIGNATURE.substring(VariableRegistryValues.TS_SIGNATURE.lastIndexOf('.') + 1);

    private String signature = VariableRegistryValues.TS_SIGNATURE;
    private String firmwareVersion = "rusEFI Java simulator v0@" + SIGNATURE_HASH;
    private String configError = "";
    private byte[] fsImage;
    private int bootloader = Integration.TS_QUERY_BOOTLOADER_NONE;
    private int maxResponseSize = MAX_PACKET_SIZE;
    private BoardCommandHandler boardCommandHandler;
    private OutputsUpdater outputsUpdater;

    private boolean toothLoggerEnabled;
    private boolean triggerScopeEnabled;
    private boolean perfTraceEnabled;
    private int syntheticTimestamp;
    private int testCommandCounter;
    private int burnCount;

    /**
     * @param state page zero and the output channel frame; shared with the caller, which may keep changing it
     */
    public EcuSimulator(BinaryProtocolState state) {
        this(state, new AtomicInteger());
    }

    EcuSimulator(BinaryProtocolState state, AtomicInteger unknownCommands) {
        this.state = state;
        this.unknownCommands = unknownCommands;
        extraPages.put(PAGE_SCATTER_OFFSETS, new byte[VariableRegistryValues.PAGE_SIZE_2]);
    }

    public EcuSimulator(byte[] settingsPage, byte[] outputs) {
        this(createState(settingsPage, outputs));
    }

    private static BinaryProtocolState createState(byte[] settingsPage, byte[] outputs) {
        BinaryProtocolState state = new BinaryProtocolState();
        state.setConfigurationImage(new ConfigurationImage(settingsPage, ByteOrder.LITTLE_ENDIAN));
        state.setCurrentOutputs(outputs);
        return state;
    }

    /**
     * Board specific binary command, see {@code custom_board_ts_binary_command} in firmware
     */
    public interface BoardCommandHandler {
        /**
         * @param payload request without the command byte
         * @return response data which follows the OK code, null if this board does not know the command
         */
        @Nullable
        byte[] handle(byte[] payload);
    }

    /**
     * Invoked before each command which reads output channels, so a host can animate the frame
     */
    public interface OutputsUpdater {
        void update(byte[] outputs, long uptimeMs);
    }

    public static final class Response {
        private final byte[] bytes;
        private final boolean framed;

        private Response(byte[] bytes, boolean framed) {
            this.bytes = bytes;
            this.framed = framed;
        }

        /**
         * @return response code followed by data for a framed response, raw bytes for an unframed one
         */
        public byte[] getBytes() {
            return bytes;
        }

        /**
         * @return false for the legacy responses which go out without size and CRC
         */
        public boolean isFramed() {
            return framed;
        }

        public int getCode() {
            return bytes[0] & 0xFF;
        }

        public void send(IoStream stream) throws IOException {
            if (framed) {
                stream.sendPacket(bytes);
            } else {
                stream.write(bytes);
                stream.flush();
            }
        }
    }

    public synchronized EcuSimulator setSignature(String signature) {
        this.signature = signature;
        return this;
    }

    public synchronized EcuSimulator setFirmwareVersion(String firmwareVersion) {
        this.firmwareVersion = firmwareVersion;
        return this;
    }

    public synchronized EcuSimulator setConfigError(String configError) {
        this.configError = configError;
        return this;
    }

    /**
     * @param fsImage content of the read-only filesystem image pages, null if this ECU has no image
     */
    public synchronized EcuSimulator setFsImage(byte[] fsImage) {
        this.fsImage = fsImage;
        return this;
    }

    public synchronized EcuSimulator setBootloader(int bootloader) {
        this.bootloader = bootloader;
        return this;
    }

    /**
     * Emulates the firmware transmit buffer: a read which asks for more is rejected with
     * TS_RESPONSE_OUT_OF_RANGE and the client is expected to retry with smaller chunks.
     */
    public synchronized EcuSimulator setMaxResponseSize(int maxResponseSize) {
        this.maxResponseSize = maxResponseSize;
        return this;
    }

    public synchronized EcuSimulator setBoardCommandHandler(BoardCommandHandler boardCommandHandler) {
        this.boardCommandHandler = boardCommandHandler;
        return this;
    }

    public synchronized EcuSimulator setOutputsUpdater(OutputsUpdater outputsUpdater) {
        this.outputsUpdater = outputsUpdater;
        return this;
    }

    /**
     * Adds a writable page besides the settings page, for instance {@link #PAGE_LUA}.
     *
     * @param page identifier as it travels in requests, see {@code pageIdentifier} of the TunerStudio .ini
     */
    public synchronized EcuSimulator setPage(int page, byte[] content) {
        if (page == PAGE_SETTINGS) {
            throw new IllegalArgumentException("Settings page belongs to BinaryProtocolState");
        }
        extraPages.put(page, content);
        return this;
    }

    /**
     * @return content of the page, null if this ECU has no such writable page.
     * A copy in case of the settings page, live content otherwise.
     */
    @Nullable
    public synchronized byte[] getPage(int page) {
        if (page == PAGE_SETTINGS) {
            ConfigurationImage image = state.getConfigurationImage();
            return image == null ? null : image.getContent();
        }
        return extraPages.get(page);
    }

    /** Returns a copy of the last successfully burned page, or null before its first burn. */
    @Nullable
    public synchronized byte[] getBurnedPage(int page) {
        byte[] content = burnedPages.get(page);
        return content == null ? null : content.clone();
    }

    /**
     * Queues console output for the next TS_GET_TEXT
     */
    public synchronized void appendText(String text) {
        pendingText.append(text);
    }

    public synchronized List<String> getExecutedCommands() {
        return new ArrayList<>(executedCommands);
    }

    /**
     * @return subsystem and index pairs of the received TS_IO_TEST_COMMAND requests
     */
    public synchronized List<int[]> getIoTestCommands() {
        return Collections.unmodifiableList(new ArrayList<>(ioTestCommands));
    }

    public synchronized int getBurnCount() {
        return burnCount;
    }

    public synchronized boolean isToothLoggerEnabled() {
        return toothLoggerEnabled;
    }

    public int getUnknownCommandsCount() {
        return unknownCommands.get();
    }

    /**
     * Serves one client connection until the stream fails or the client stays silent for the timeout
     */
    public void runSession(IoStream stream, int timeoutMs) throws IOException {
        IncomingDataBuffer in = stream.getDataBuffer();
        while (!stream.isClosed()) {
            byte first = in.readByte(timeoutMs);
            Response plain = handlePlainCommand(first);
            if (plain != null) {
                plain.send(stream);
                continue;
            }
            byte second = in.readByte(timeoutMs);
            int length = ((first & 0xFF) << 8) | (second & 0xFF);
            if (length == 0) {
                error(Integration.TS_RESPONSE_OUT_OF_RANGE).send(stream);
                continue;
            }
            byte[] packet = new byte[length];
            in.read(packet);
            int crc = in.readInt();
            if (crc != IoHelper.getCrc32(packet)) {
                error(Integration.TS_RESPONSE_CRC_FAILURE).send(stream);
                continue;
            }
            in.onPacketArrived();
            handleCrcCommand(packet).send(stream);
        }
    }

    /**
     * @return response to a command which arrives without size and CRC, null if this byte starts a framed packet
     */
    @Nullable
    public synchronized Response handlePlainCommand(byte command) {
        if (command == Integration.TS_HELLO_COMMAND || command == Integration.TS_QUERY_COMMAND) {
            // TunerStudio uses a hardcoded 'Q' while it scans serial ports
            return new Response(withTerminator(signature), false);
        } else if (command == Integration.TS_TEST_COMMAND || command == 'T') {
            return testResponse();
        } else if (command == Integration.TS_COMMAND_F) {
            return new Response(ascii(Integration.TS_PROTOCOL), false);
        }
        return null;
    }

    /**
     * @param packet command byte followed by arguments, as it arrives inside of the size and CRC frame
     */
    @NotNull
    public synchronized Response handleCrcCommand(byte[] packet) {
        if (packet.length == 0) {
            return error(Integration.TS_RESPONSE_OUT_OF_RANGE);
        }
        char command = (char) (packet[0] & 0xFF);
        if (log.debugEnabled()) {
            log.debug("Got command " + BinaryProtocol.findCommand(packet[0]));
        }
        switch (command) {
            case Integration.TS_OUTPUT_COMMAND:
                if (packet.length == 1) {
                    return outputs(0, -1);
                }
                if (packet.length < 5) {
                    return error(Integration.TS_RESPONSE_UNDERRUN);
                }
                return outputs(u16(packet, 1), u16(packet, 3));
            case Integration.TS_OUTPUT_ALL_COMMAND:
                return outputs(0, -1);
            case Integration.TS_GET_SCATTERED_GET_COMMAND:
                return scatteredRead();
            case Integration.TS_HELLO_COMMAND:
                return ok(withTerminator(signature));
            case Integration.TS_GET_FIRMWARE_VERSION:
                return ok(withTerminator(firmwareVersion));
            case Integration.TS_GET_TEXT: {
                byte[] text = ascii(pendingText.toString());
                pendingText.setLength(0);
                return ok(text);
            }
            case Integration.TS_EXECUTE:
                executedCommands.add(new String(packet, 1, packet.length - 1, StandardCharsets.US_ASCII).trim());
                return ok();
            case Integration.TS_CHUNK_WRITE_COMMAND:
                return write(packet);
            case Integration.TS_CRC_CHECK_COMMAND:
                return crc16BitArguments(packet);
            case Integration.TS_CRC32_CHECK_COMMAND:
                if (packet.length < 13) {
                    return error(Integration.TS_RESPONSE_UNDERRUN);
                }
                return crc(u32(packet, 1), u32(packet, 5), u32(packet, 9));
            case Integration.TS_BURN_COMMAND:
                return burn(packet.length >= 3 ? u16(packet, 1) : PAGE_SETTINGS);
            case Integration.TS_READ_COMMAND:
                return read16BitArguments(packet);
            case Integration.TS_READ32_COMMAND:
                if (packet.length < 13) {
                    return error(Integration.TS_RESPONSE_UNDERRUN);
                }
                return read(u32(packet, 1), u32(packet, 5), u32(packet, 9));
            case Integration.TS_TEST_COMMAND:
            case 'T':
                return testResponse();
            case Integration.TS_GET_CONFIG_ERROR:
                return ok(ascii(configError));
            case Integration.TS_SIMULATE_CAN:
                // there is no CAN bus here: number of response frames is zero
                return ok(new byte[2]);
            case Integration.TS_IO_TEST_COMMAND:
                if (packet.length >= 5) {
                    // unlike the rest of the protocol those two are big-endian
                    ioTestCommands.add(new int[]{u16be(packet, 1), u16be(packet, 3)});
                }
                return ok();
            case Integration.TS_SET_LOGGER_SWITCH:
                return loggerSwitch(packet);
            case Integration.TS_GET_COMPOSITE_BUFFER_DONE_DIFFERENTLY:
                toothLoggerEnabled = true;
                return ok(syntheticEvents(Integration.COMPOSITE_PACKET_SIZE));
            case Integration.TS_PERF_TRACE_BEGIN:
                perfTraceEnabled = true;
                return ok();
            case Integration.TS_PERF_TRACE_GET_BUFFER: {
                byte[] trace = perfTraceEnabled ? syntheticPerfTrace() : new byte[0];
                perfTraceEnabled = false;
                return ok(trace);
            }
            case Integration.TS_QUERY_BOOTLOADER:
                return ok(new byte[]{(byte) bootloader});
            default:
                return boardCommand(packet);
        }
    }

    private Response boardCommand(byte[] packet) {
        if (boardCommandHandler != null) {
            byte[] data = boardCommandHandler.handle(Arrays.copyOfRange(packet, 1, packet.length));
            if (data != null) {
                return ok(data);
            }
        }
        unknownCommands.incrementAndGet();
        log.info("Error: unexpected " + BinaryProtocol.findCommand(packet[0]));
        return error(Integration.TS_RESPONSE_UNRECOGNIZED_COMMAND);
    }

    private Response testResponse() {
        testCommandCounter++;
        ByteArrayOutputStream response = new ByteArrayOutputStream();
        // firmware sends sizeof() of the hash literal: terminator is part of the response
        byte[] hash = withTerminator(SIGNATURE_HASH);
        response.write(hash, 0, hash.length);
        String text = " 0 " + testCommandCounter
            + " uptime=" + (System.currentTimeMillis() - startTime) / 1000 + "s "
            + "Java " + Integration.PROTOCOL_TEST_RESPONSE_TAG + "\r\n";
        byte[] textBytes = ascii(text);
        response.write(textBytes, 0, textBytes.length);
        return new Response(response.toByteArray(), false);
    }

    private Response outputs(int offset, int count) {
        byte[] outputs = getOutputs();
        if (count < 0) {
            count = outputs.length;
        }
        if (offset + count > outputs.length) {
            return error(Integration.TS_RESPONSE_OUT_OF_RANGE);
        }
        return ok(Arrays.copyOfRange(outputs, offset, offset + count));
    }

    private byte[] getOutputs() {
        byte[] outputs = state.getCurrentOutputs();
        if (outputs == null) {
            return new byte[0];
        }
        if (outputsUpdater != null) {
            outputsUpdater.update(outputs, System.currentTimeMillis() - startTime);
        }
        return outputs;
    }

    private Response scatteredRead() {
        byte[] offsets = extraPages.get(PAGE_SCATTER_OFFSETS);
        byte[] outputs = getOutputs();
        ByteArrayOutputStream response = new ByteArrayOutputStream();
        for (int i = 0; i + 1 < offsets.length; i += 2) {
            int packed = u16(offsets, i);
            int type = packed >> 13;
            int offset = packed & 0x1FFF;
            if (type > SCATTER_MAX_TYPE) {
                // this page is host-writable: reject malformed entries before anything goes out
                return error(Integration.TS_RESPONSE_OUT_OF_RANGE);
            }
            if (type == 0) {
                continue;
            }
            int size = 1 << (type - 1);
            for (int j = 0; j < size; j++) {
                // like firmware copyRange(): bytes beyond the live data are zero
                response.write(offset + j < outputs.length ? outputs[offset + j] : 0);
            }
        }
        return ok(response.toByteArray());
    }

    private int getPageSize(long page) {
        if (page == (FsImageReader.TS_PAGE_FS_IMAGE_SIZE & 0xFFFFFFFFL)) {
            return fsImage == null ? 0 : 4;
        }
        if (page == (FsImageReader.TS_PAGE_FS_IMAGE_DATA & 0xFFFFFFFFL)) {
            return fsImage == null ? 0 : fsImage.length;
        }
        byte[] content = page > MAX_PACKET_SIZE ? null : getPage((int) page);
        return content == null ? 0 : content.length;
    }

    /**
     * @return page content including the read-only pages, null for an unknown page
     */
    @Nullable
    private byte[] getReadablePage(long page) {
        if (fsImage != null && page == (FsImageReader.TS_PAGE_FS_IMAGE_SIZE & 0xFFFFFFFFL)) {
            byte[] size = new byte[4];
            for (int i = 0; i < 4; i++) {
                size[i] = (byte) (fsImage.length >> (8 * i));
            }
            return size;
        }
        if (fsImage != null && page == (FsImageReader.TS_PAGE_FS_IMAGE_DATA & 0xFFFFFFFFL)) {
            return fsImage;
        }
        return page > MAX_PACKET_SIZE ? null : getPage((int) page);
    }

    private boolean isOutOfRange(long page, long offset, long count) {
        return offset + count > getPageSize(page);
    }

    private Response read16BitArguments(byte[] packet) {
        if (packet.length == 5) {
            // older single-page firmware: offset and count only
            return read(PAGE_SETTINGS, u16(packet, 1), u16(packet, 3));
        }
        if (packet.length < 7) {
            return error(Integration.TS_RESPONSE_UNDERRUN);
        }
        return read(u16(packet, 1), u16(packet, 3), u16(packet, 5));
    }

    private Response read(long page, long offset, long count) {
        if (isOutOfRange(page, offset, count) || count > MAX_PACKET_SIZE || count > maxResponseSize) {
            return error(Integration.TS_RESPONSE_OUT_OF_RANGE);
        }
        byte[] content = getReadablePage(page);
        if (content == null) {
            return error(Integration.TS_RESPONSE_OUT_OF_RANGE);
        }
        return ok(Arrays.copyOfRange(content, (int) offset, (int) (offset + count)));
    }

    private Response crc16BitArguments(byte[] packet) {
        if (packet.length == 1) {
            return crc(PAGE_SETTINGS, 0, getPageSize(PAGE_SETTINGS));
        }
        if (packet.length == 5) {
            // older single-page firmware: offset and count only
            return crc(PAGE_SETTINGS, u16(packet, 1), u16(packet, 3));
        }
        if (packet.length < 7) {
            return error(Integration.TS_RESPONSE_UNDERRUN);
        }
        return crc(u16(packet, 1), u16(packet, 3), u16(packet, 5));
    }

    private Response crc(long page, long offset, long count) {
        if (isOutOfRange(page, offset, count)) {
            return error(Integration.TS_RESPONSE_OUT_OF_RANGE);
        }
        byte[] content = getReadablePage(page);
        if (content == null) {
            return error(Integration.TS_RESPONSE_OUT_OF_RANGE);
        }
        int crc = IoHelper.getCrc32(Arrays.copyOfRange(content, (int) offset, (int) (offset + count)));
        byte[] data = new byte[4];
        // that's unusual - most of the protocol is little-endian
        IoHelper.putInt(data, 0, crc);
        return ok(data);
    }

    private Response write(byte[] packet) {
        int page;
        int offset;
        int count;
        int dataOffset;
        // current firmware uses page + offset + count; older single-page firmware uses offset + count.
        // The request does not say which one this is, so recognize the form by its exact length.
        if (packet.length >= 7 && 7 + u16(packet, 5) == packet.length) {
            page = u16(packet, 1);
            offset = u16(packet, 3);
            count = u16(packet, 5);
            dataOffset = 7;
        } else if (packet.length >= 5 && 5 + u16(packet, 3) == packet.length) {
            page = PAGE_SETTINGS;
            offset = u16(packet, 1);
            count = u16(packet, 3);
            dataOffset = 5;
        } else {
            // [tag:ts_chunk_write_payload_bound] count has to fit in the received content
            return error(Integration.TS_RESPONSE_UNDERRUN);
        }
        if (isOutOfRange(page, offset, count)) {
            return error(Integration.TS_RESPONSE_OUT_OF_RANGE);
        }
        if (page == PAGE_SETTINGS) {
            state.setRange(packet, dataOffset, offset, count);
        } else {
            byte[] content = extraPages.get(page);
            if (content == null) {
                return error(Integration.TS_RESPONSE_OUT_OF_RANGE);
            }
            System.arraycopy(packet, dataOffset, content, offset, count);
        }
        return ok();
    }

    private Response burn(int page) {
        if (page != PAGE_SETTINGS && page != PAGE_SCATTER_OFFSETS
            && !((page == PAGE_SECOND_TABLES || page == PAGE_LUA) && extraPages.containsKey(page))) {
            return error(Integration.TS_RESPONSE_OUT_OF_RANGE);
        }
        byte[] content = getPage(page);
        if (content != null) {
            burnedPages.put(page, content.clone());
        }
        burnCount++;
        return new Response(new byte[]{Integration.TS_RESPONSE_BURN_OK}, true);
    }

    private Response loggerSwitch(byte[] packet) {
        if (packet.length < 2) {
            return error(Integration.TS_RESPONSE_UNDERRUN);
        }
        switch (packet[1]) {
            case Integration.TS_COMPOSITE_ENABLE:
            case Integration.TS_COMPOSITE_PRI_ENABLE:
                toothLoggerEnabled = true;
                return ok();
            case Integration.TS_COMPOSITE_DISABLE:
                toothLoggerEnabled = false;
                return ok();
            case Integration.TS_COMPOSITE_READ:
                // no buffer to give while the logger is off
                return toothLoggerEnabled
                    ? ok(syntheticEvents(Integration.COMPOSITE_PACKET_SIZE))
                    : error(Integration.TS_RESPONSE_OUT_OF_RANGE);
            case Integration.TS_TRIGGER_SCOPE_ENABLE:
                triggerScopeEnabled = true;
                return ok();
            case Integration.TS_TRIGGER_SCOPE_DISABLE:
                triggerScopeEnabled = false;
                return ok();
            case Integration.TS_TRIGGER_SCOPE_READ:
                return triggerScopeEnabled
                    ? ok(syntheticEvents(Integration.COMPOSITE_PACKET_SIZE))
                    : error(Integration.TS_RESPONSE_OUT_OF_RANGE);
            default:
                return error(Integration.TS_RESPONSE_UNRECOGNIZED_COMMAND);
        }
    }

    /**
     * @return square wave on the primary trigger: big-endian timestamp followed by the flags byte
     */
    private byte[] syntheticEvents(int entrySize) {
        byte[] buffer = new byte[SYNTHETIC_EVENT_COUNT * entrySize];
        for (int i = 0; i < SYNTHETIC_EVENT_COUNT; i++) {
            syntheticTimestamp += 1000;
            IoHelper.putInt(buffer, i * entrySize, syntheticTimestamp);
            buffer[i * entrySize + 4] = (byte) (i & 1);
        }
        return buffer;
    }

    /**
     * @return begin/end pairs: type, phase, isr, thread and little-endian timestamp
     */
    private byte[] syntheticPerfTrace() {
        byte[] buffer = new byte[SYNTHETIC_EVENT_COUNT * PERF_TRACE_ENTRY_SIZE];
        for (int i = 0; i < SYNTHETIC_EVENT_COUNT; i++) {
            int base = i * PERF_TRACE_ENTRY_SIZE;
            syntheticTimestamp += 1000;
            buffer[base] = 2;
            buffer[base + 1] = (byte) (i & 1);
            for (int j = 0; j < 4; j++) {
                buffer[base + 4 + j] = (byte) (syntheticTimestamp >> (8 * j));
            }
        }
        return buffer;
    }

    private static Response ok() {
        return ok(new byte[0]);
    }

    private static Response ok(byte[] data) {
        byte[] bytes = new byte[1 + data.length];
        bytes[0] = Integration.TS_RESPONSE_OK;
        System.arraycopy(data, 0, bytes, 1, data.length);
        return new Response(bytes, true);
    }

    private static Response error(int code) {
        return new Response(new byte[]{(byte) code}, true);
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] withTerminator(String text) {
        byte[] bytes = ascii(text);
        return Arrays.copyOf(bytes, bytes.length + 1);
    }

    private static int u16(byte[] packet, int offset) {
        return (packet[offset] & 0xFF) | ((packet[offset + 1] & 0xFF) << 8);
    }

    private static int u16be(byte[] packet, int offset) {
        return ((packet[offset] & 0xFF) << 8) | (packet[offset + 1] & 0xFF);
    }

    private static long u32(byte[] packet, int offset) {
        return u16(packet, offset) | ((long) u16(packet, offset + 2) << 16);
    }
}
