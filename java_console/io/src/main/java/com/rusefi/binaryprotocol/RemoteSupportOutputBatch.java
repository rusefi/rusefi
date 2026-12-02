package com.rusefi.binaryprotocol;

import com.rusefi.Timeouts;
import com.rusefi.binaryprotocol.OutputChannelPollPlan.Range;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/** Console-to-Console telemetry: big-endian offset/length pairs, followed by a packed reply in range order. */
public final class RemoteSupportOutputBatch {
    public static final char COMMAND = 0xf0;
    public static final String CAPABILITY = "{\"type\":\"control\",\"outputBatch\":1}";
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
}
