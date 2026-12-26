package com.rusefi.io.can.isotp;

import com.devexperts.logging.Logging;
import com.rusefi.util.HexBinary;

import java.util.Arrays;

import static com.rusefi.util.HexBinary.printHexBinary;

/**
 * ISO 15765-2 or ISO-TP (Transport Layer) CAN multi-frame decoder state
 *
 * @see IsoTpConnector
 */
public abstract class IsoTpCanDecoder {
    public static final byte[] FLOW_CONTROL = {0x30, 0, 0, 0, 0, 0, 0, 0};
    private static final Logging log = Logging.getLogging(IsoTpCanDecoder.class);

    static {
        log.configureDebugEnabled(false);
    }

    private final static int ISO_TP_FRAME_FLOW_CONTROL = 3;

    private final static int FC_ContinueToSend = 0;
    private final int isoHeaderByteIndex;

    private int waitingForNumBytes = 0;
    private int waitingForFrameIndex = 0;
    private int framesInBlock = 0;
    private boolean isComplete;
    private byte[] lastSegmentFrame;
    private int duplicateFrames;

    /** Retransmitted first/consecutive frames dropped so far. */
    public int getDuplicateFrames() {
        return duplicateFrames;
    }

    public IsoTpCanDecoder() {
        this(0);
    }

    public IsoTpCanDecoder(int isoHeaderByteIndex) {
        this.isoHeaderByteIndex = isoHeaderByteIndex;
    }

    @Deprecated // warning: PCAN driver is an example of larger data buffer
    public byte[] decodePacket(byte[] data) {
        return decodePacket(data, data.length);
    }

   public byte[] decodePacket(byte[] data, int dataSize) {
        if (dataSize > data.length || dataSize <= isoHeaderByteIndex) {
            return malformedFrame("Invalid ISO-TP frame length: " + dataSize);
        }
//        log.info("Decoding " + printHexBinary(data));
        int frameType = (data[isoHeaderByteIndex] >> 4) & 0xf;
        byte[] segment = null;
        if (frameType == IsoTpConstants.ISO_TP_FRAME_FIRST || frameType == IsoTpConstants.ISO_TP_FRAME_CONSECUTIVE) {
            // [tag:isotp_duplicate_frame] A sender that misses our acknowledgement retransmits a frame
            // we already accepted. The repeat is byte-identical and directly follows the original;
            // a genuine next frame always differs in its index nibble. Drop it without touching state.
            segment = Arrays.copyOf(data, dataSize);
            if (Arrays.equals(segment, lastSegmentFrame)) {
                duplicateFrames++;
                if (log.debugEnabled())
                    log.debug("Ignoring duplicated ISO-TP frame");
                return new byte[0];
            }
        }
        // A tuning reader may already have delivered the prefix to its binary-protocol caller.
        // Check after duplicate suppression so a retransmitted first frame is still harmless.
        if (waitingForNumBytes > 0 && (frameType == IsoTpConstants.ISO_TP_FRAME_SINGLE
                || frameType == IsoTpConstants.ISO_TP_FRAME_FIRST)) {
            if (!discardIncompleteMessage()) {
                return malformedFrame("New ISO-TP message with " + waitingForNumBytes + " bytes outstanding");
            }
            reset();
        }
        lastSegmentFrame = segment;
        int numBytesAvailable;
        int frameIdx;
        int dataOffset;
        switch (frameType) {
            case IsoTpConstants.ISO_TP_FRAME_SINGLE:
                numBytesAvailable = data[isoHeaderByteIndex] & 0xf;
                dataOffset = isoHeaderByteIndex + 1;
                if (numBytesAvailable > Math.min(7 - isoHeaderByteIndex, dataSize - dataOffset)) {
                    return malformedFrame("ISO-TP payload exceeds frame length");
                }
                this.waitingForNumBytes = 0;
                if (log.debugEnabled())
                    log.debug("ISO_TP_FRAME_SINGLE " + numBytesAvailable);
                setComplete(true);
                break;
            case IsoTpConstants.ISO_TP_FRAME_FIRST:
                if (dataSize < isoHeaderByteIndex + 2) {
                    return malformedFrame("Truncated ISO-TP first-frame header");
                }
                this.waitingForNumBytes = ((data[isoHeaderByteIndex] & 0xf) << 8) | (data[isoHeaderByteIndex + 1] & 0xff);
                setComplete(false);
                if (log.debugEnabled())
                    log.debug("Total expected: " + waitingForNumBytes);
                this.waitingForFrameIndex = 1;
                this.framesInBlock = 0;
                numBytesAvailable = Math.min(this.waitingForNumBytes, dataSize - 2 - isoHeaderByteIndex);
                waitingForNumBytes -= numBytesAvailable;
                dataOffset = isoHeaderByteIndex + 2;
                onTpFirstFrame();
                break;
            case IsoTpConstants.ISO_TP_FRAME_CONSECUTIVE:
                frameIdx = data[isoHeaderByteIndex] & 0xf;
                if (this.waitingForNumBytes <= 0) {
                    if (log.debugEnabled())
                        log.debug("Ignoring ISO-TP consecutive frame while no message is active: frameIdx=" + frameIdx);
                    onTpDecodeError("Unexpected ISO-TP consecutive frame: index=" + frameIdx);
                    reset();
                    return new byte[0];
                }
                if (this.waitingForFrameIndex != frameIdx) {
                    String message = "ISO-TP sequence error: expected=" + waitingForFrameIndex
                        + " received=" + frameIdx + " bytesRemaining=" + waitingForNumBytes;
                    log.warn(message);
                    onTpDecodeError(message);
                    reset();
                    return new byte[0];
                }
                this.waitingForFrameIndex = (this.waitingForFrameIndex + 1) & 0xf;
                numBytesAvailable = Math.min(this.waitingForNumBytes, dataSize - 1 - isoHeaderByteIndex);
                dataOffset = isoHeaderByteIndex + 1;
                waitingForNumBytes -= numBytesAvailable;
                framesInBlock++;
                int configuredBlockSize = flowControlBlockSize();
                if (waitingForNumBytes > 0 && configuredBlockSize > 0 && framesInBlock >= configuredBlockSize) {
                    framesInBlock = 0;
                    onTpBlockBoundary();
                }
                if (log.debugEnabled())
                    log.debug("ISO_TP_FRAME_CONSECUTIVE Got " + numBytesAvailable + " byte(s), still expecting: " + waitingForNumBytes + " byte(s)");
                setComplete(waitingForNumBytes == 0);
                break;
            case ISO_TP_FRAME_FLOW_CONTROL:
                if (dataSize < isoHeaderByteIndex + 3) {
                    return malformedFrame("Truncated ISO-TP flow-control header");
                }
                int flowStatus = data[isoHeaderByteIndex] & 0xf;
                int blockSize = data[isoHeaderByteIndex + 1];
                int separationTime = data[isoHeaderByteIndex + 2];
                if (flowStatus == FC_ContinueToSend && blockSize == 0 && separationTime == 0)
                    return new byte[0];
                throw new IllegalStateException("ISO_TP_FRAME_FLOW_CONTROL: should we just ignore the FC frame? " + flowStatus + " " + blockSize + " " + separationTime);
            default:
                throw new IllegalStateException("Unknown frame type");
        }
        byte[] bytes = Arrays.copyOfRange(data, dataOffset, dataOffset + numBytesAvailable);
        if (log.debugEnabled())
            log.debug(numBytesAvailable + " bytes(s) arrived in this packet: " + HexBinary.printByteArray(bytes));
        return bytes;
    }

    /** Only a consumer that has withheld the whole prefix can safely accept a replacement. */
    protected boolean discardIncompleteMessage() {
        return false;
    }

    protected abstract void onTpFirstFrame();

    /** Zero means the sender may finish without another flow-control frame. */
    protected int flowControlBlockSize() {
        return 0;
    }

    /** Upper bound on consecutive frames still in flight when a sequence gap is detected. */
    protected int remainingBlockFrames() {
        int capacity = 7 - isoHeaderByteIndex;
        int frames = (waitingForNumBytes + capacity - 1) / capacity;
        int block = flowControlBlockSize();
        return block == 0 ? frames : Math.min(frames, block - framesInBlock);
    }

    protected void onTpBlockBoundary() {
        onTpFirstFrame();
    }

    private byte[] malformedFrame(String message) {
        reset();
        log.warn(message);
        onTpDecodeError(message);
        return new byte[0];
    }

    /** Override to fail the connection instead of discarding malformed data. */
    protected void onTpDecodeError(String message) {
    }

    public void setComplete(boolean isComplete) {
        this.isComplete = isComplete;
    }

    public boolean isComplete() {
        return isComplete;
    }

    private void reset() {
        lastSegmentFrame = null;
        waitingForNumBytes = 0;
        waitingForFrameIndex = 0;
        framesInBlock = 0;
        setComplete(false);
    }
}
