package com.rusefi.binaryprotocol;

import com.rusefi.Timeouts;
import com.rusefi.binaryprotocol.OutputChannelPollPlan.Range;
import com.rusefi.config.generated.Integration;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Console-to-Console telemetry: big-endian offset/length pairs, followed by a packed reply in range order. */
public final class RemoteSupportOutputBatch {
    public static final char COMMAND = 0xf0;
    public static final String CAPABILITY = "{\"type\":\"control\",\"outputBatch\":1}";
    public static final char TEXT_COMMAND = 0xf1;
    public static final String TEXT_CAPABILITY = "{\"type\":\"control\",\"outputBatchText\":1}";
    // The streaming relay carries base64 inside its existing 4 KiB text frame limit.
    public static final int MAX_STREAM_DATA_BYTES = 2400;
    // Private reply code: preserve an already-drained text packet if the outputs won't fit beside it.
    static final byte TEXT_ONLY = 1;
    static final int MAX_REPLY_BYTES = IncomingDataBuffer.BUFFER_SIZE - Short.BYTES - Integer.BYTES;
    // An ECU read started just before the batch deadline must still finish before we reply.
    public static final int OWNER_REPLY_TIMEOUT_MS = Timeouts.COMMAND_TIMEOUT_SEC * 1000 + Timeouts.BINARY_IO_TIMEOUT;
    private static final int RANGE_BYTES = 2 * Short.BYTES;
    private static final int MAX_RANGES = 64;
    // Keep the reply, including the status byte and TS envelope, within a 4096-byte relay chunk.
    private static final int MAX_DATA_BYTES = 4096 - 7;

    private RemoteSupportOutputBatch() {
    }

    static byte[] encode(List<Range> ranges) {
        if (ranges.isEmpty() || ranges.size() > MAX_RANGES || dataSize(ranges) > MAX_DATA_BYTES) {
            return null;
        }
        ByteBuffer request = ByteBuffer.allocate(ranges.size() * RANGE_BYTES);
        for (Range range : ranges) {
            if (range.getSize() == 0 || (long) range.getOffset() + range.getSize() > 0x10000L) {
                return null;
            }
            request.putShort((short) range.getOffset()).putShort((short) range.getSize());
        }
        return request.array();
    }

    static List<Range> decode(byte[] arguments, int blockSize) {
        if (arguments.length == 0 || arguments.length > MAX_RANGES * RANGE_BYTES
                || arguments.length % RANGE_BYTES != 0) {
            return null;
        }
        ByteBuffer request = ByteBuffer.wrap(arguments);
        List<Range> ranges = new ArrayList<>(arguments.length / RANGE_BYTES);
        int previousEnd = 0;
        int dataSize = 0;
        while (request.hasRemaining()) {
            int offset = Short.toUnsignedInt(request.getShort());
            int size = Short.toUnsignedInt(request.getShort());
            int end = offset + size;
            dataSize += size;
            if (size == 0 || offset < previousEnd || end > blockSize || end > 0x10000 || dataSize > MAX_DATA_BYTES) {
                return null;
            }
            ranges.add(new Range(offset, size));
            previousEnd = end;
        }
        return ranges;
    }

    static int dataSize(List<Range> ranges) {
        return ranges.stream().mapToInt(Range::getSize).sum();
    }

    /** Wire-level validation before the owner checks the ranges against its actual ECU definition. */
    public static int packedStreamSize(byte[] request) {
        List<Range> ranges = request == null ? null : decode(request, 0x10000);
        if (ranges == null) {
            return -1;
        }
        int size = dataSize(ranges);
        return size <= MAX_STREAM_DATA_BYTES ? size : -1;
    }

    // Success: [OK, packed outputs, optional TS_GET_TEXT response (status + bytes)].
    static byte[] appendText(byte[] outputs, byte[] text) {
        if (text == null || text.length == 0 || text[0] != Integration.TS_RESPONSE_OK) {
            return outputs;
        }
        if (outputs.length + text.length > MAX_REPLY_BYTES) {
            byte[] textOnly = text.clone();
            textOnly[0] = TEXT_ONLY;
            return textOnly;
        }
        byte[] reply = Arrays.copyOf(outputs, outputs.length + text.length);
        System.arraycopy(text, 0, reply, outputs.length, text.length);
        return reply;
    }
}
