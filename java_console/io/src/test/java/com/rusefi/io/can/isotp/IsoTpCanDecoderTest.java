package com.rusefi.io.can.isotp;

import com.rusefi.io.can.IsoTpConnectorTest;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * @see IsoTpConnectorTest for opposite
 */
public class IsoTpCanDecoderTest {
    private static class SingleFrameBlockDecoder extends TestIsoTpCanDecoder {
        int clearToSend;
        int errors;

        @Override
        protected int flowControlBlockSize() {
            return 1;
        }

        @Override
        protected void onTpFirstFrame() {
            clearToSend++;
        }

        @Override
        protected void onTpDecodeError(String message) {
            errors++;
        }
    }

    @Test
    void smallFirstFrameCurrentlyDeliversDataAndSendsClearToSend() {
        SingleFrameBlockDecoder decoder = new SingleFrameBlockDecoder();
        byte[] frame = {0x10, 3, 1, 2, 3, 0, 0, 0};
        assertArrayEquals(new byte[]{1, 2, 3}, decoder.decodePacket(frame, frame.length));
        assertEquals(1, decoder.clearToSend);
        assertEquals(0, decoder.errors);
        assertFalse(decoder.isComplete());
    }

    @Test
    void headerOnlyConsecutiveFrameCurrentlyConsumesSequenceAndBlockCredit() {
        assertShortMiddleFrameAccepted(1, new byte[0]);
    }

    @Test
    void shortNonFinalConsecutiveFrameCurrentlyConsumesSequenceAndBlockCredit() {
        assertShortMiddleFrameAccepted(2, new byte[]{7});
    }

    private static void assertShortMiddleFrameAccepted(int dlc, byte[] expectedChunk) {
        SingleFrameBlockDecoder decoder = new SingleFrameBlockDecoder();
        decoder.decodePacket(new byte[]{0x10, 12, 1, 2, 3, 4, 5, 6}, 8);
        // Only DLC bytes are valid even when the driver supplies a larger backing array.
        assertArrayEquals(expectedChunk, decoder.decodePacket(new byte[]{0x21, 7, 99, 99, 99, 99, 99, 99}, dlc));
        assertEquals(2, decoder.clearToSend);
        byte[] finalFrame = {0x22, 10, 11, 12, 13, 14, 15, 99};
        int remaining = 6 - expectedChunk.length;
        assertArrayEquals(Arrays.copyOfRange(finalFrame, 1, remaining + 1),
            decoder.decodePacket(finalFrame, remaining + 1));
        assertTrue(decoder.isComplete());
        assertEquals(0, decoder.errors);
        assertEquals(2, decoder.clearToSend);
    }

    @Test
    void retransmittedFramesAreDroppedWithoutBreakingTheMessage() {
        class CountingDecoder extends IsoTpCanDecoder {
            int flowControls;

            @Override
            protected void onTpFirstFrame() {
                flowControls++;
            }
        }
        // [tag:isotp_duplicate_frame] GPEC2A on a PCAN adapter with one-Tq SJW repeats frames
        // that were already delivered.
        CountingDecoder decoder = new CountingDecoder();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[][] frames = {
            {0x10, 20, 1, 2, 3, 4, 5, 6},
            {0x10, 20, 1, 2, 3, 4, 5, 6},
            {0x21, 7, 8, 9, 10, 11, 12, 13},
            {0x21, 7, 8, 9, 10, 11, 12, 13},
            {0x21, 7, 8, 9, 10, 11, 12, 13},
            {0x22, 14, 15, 16, 17, 18, 19, 20},
            {0x22, 14, 15, 16, 17, 18, 19, 20},
        };
        for (byte[] frame : frames) {
            byte[] decoded = decoder.decodePacket(frame);
            out.write(decoded, 0, decoded.length);
        }
        byte[] expected = new byte[20];
        for (int i = 0; i < expected.length; i++) {
            expected[i] = (byte) (i + 1);
        }
        assertArrayEquals(expected, out.toByteArray());
        assertEquals(1, decoder.flowControls);
        assertEquals(4, decoder.getDuplicateFrames());
        // Equal payload under the next index is new data, not a repeat.
        decoder.decodePacket(new byte[]{0x10, 20, 9, 9, 9, 9, 9, 9});
        assertEquals(7, decoder.decodePacket(new byte[]{0x21, 9, 9, 9, 9, 9, 9, 9}).length);
        assertEquals(7, decoder.decodePacket(new byte[]{0x22, 9, 9, 9, 9, 9, 9, 9}).length);
    }

    @Test
    void requestsAnotherFlowControlAtEachConfiguredBlockBoundary() {
        class BlockDecoder extends IsoTpCanDecoder {
            int flowControls;

            @Override
            protected void onTpFirstFrame() {
                flowControls++;
            }

            @Override
            protected int flowControlBlockSize() {
                return 2;
            }
        }

        BlockDecoder decoder = new BlockDecoder();
        decoder.decodePacket(new byte[]{0x10, 28, 1, 2, 3, 4, 5, 6});
        assertEquals(1, decoder.flowControls);
        decoder.decodePacket(new byte[]{0x21, 7, 8, 9, 10, 11, 12, 13});
        assertEquals(1, decoder.flowControls);
        decoder.decodePacket(new byte[]{0x22, 14, 15, 16, 17, 18, 19, 20});
        assertEquals(2, decoder.flowControls);
        decoder.decodePacket(new byte[]{0x23, 21, 22, 23, 24, 25, 26, 27});
        decoder.decodePacket(new byte[]{0x24, 28});
        assertEquals(2, decoder.flowControls);
    }

    @Test
    public void firstFrameLengthLowByteIsUnsigned() {
        // #10138: treat 128 as an unsigned ISO-TP length.
        IsoTpCanDecoder decoder = new TestIsoTpCanDecoder();
        assertArrayEquals(new byte[]{1, 2, 3, 4, 5, 6},
            decoder.decodePacket(new byte[]{0x10, (byte) 0x80, 1, 2, 3, 4, 5, 6}));
    }

    @Test
    public void shortSingleFrameDoesNotInventMissingPayloadBytes() {
        // #10138: reject malformed lengths instead of padding them.
        IsoTpCanDecoder decoder = new TestIsoTpCanDecoder();
        assertArrayEquals(new byte[0], decoder.decodePacket(new byte[]{0x02, 0x12}));
    }

    @Test
    public void consecutiveFrameWithoutFirstFrameIsIgnoredAndDecoderRecovers() {
        IsoTpCanDecoder decoder = new TestIsoTpCanDecoder();

        assertArrayEquals(new byte[0],
            decoder.decodePacket(new byte[]{0x21, 1, 2, 3, 4, 5, 6, 7}));
        assertArrayEquals(new byte[]{0x12, 0x34},
            decoder.decodePacket(new byte[]{0x02, 0x12, 0x34}));
    }

    @Test
    public void duplicateConsecutiveFrameAfterCompletedMessageIsIgnored() {
        IsoTpCanDecoder decoder = new TestIsoTpCanDecoder();
        decoder.decodePacket(new byte[]{0x10, 0x0B, 1, 2, 3, 4, 5, 6});
        decoder.decodePacket(new byte[]{0x21, 7, 8, 9, 10, 11, 0, 0});

        assertArrayEquals(new byte[0],
            decoder.decodePacket(new byte[]{0x21, 7, 8, 9, 10, 11, 0, 0}));
        assertArrayEquals(new byte[]{0x12, 0x34},
            decoder.decodePacket(new byte[]{0x02, 0x12, 0x34}));
    }

    @Test
    public void wrongSequenceAbortsCurrentMessageAndAllowsANewOne() {
        IsoTpCanDecoder decoder = new TestIsoTpCanDecoder();
        byte[] firstFrame = new byte[]{0x10, 0x08, 1, 2, 3, 4, 5, 6};
        byte[] firstConsecutiveFrame = new byte[]{0x21, 7, 8, 0, 0, 0, 0, 0};
        decoder.decodePacket(firstFrame);

        assertArrayEquals(new byte[0],
            decoder.decodePacket(new byte[]{0x22, 7, 8, 0, 0, 0, 0, 0}));
        assertArrayEquals(new byte[0], decoder.decodePacket(firstConsecutiveFrame));

        assertArrayEquals(new byte[]{1, 2, 3, 4, 5, 6}, decoder.decodePacket(firstFrame));
        assertArrayEquals(new byte[]{7, 8}, decoder.decodePacket(firstConsecutiveFrame));
        assertTrue(decoder.isComplete());
    }

    @Test
    public void decodeSingleFrame() {
        IsoTpCanDecoder decoder = new TestIsoTpCanDecoder();
        byte[] result1 = decoder.decodePacket(new byte[]{0x4, 1, 2, 3, 4});
        assertArrayEquals(new byte[]{1, 2, 3, 4}, result1);
    }

    @Test
    public void decodeMultiFrame() {
        IsoTpCanDecoder decoder = new TestIsoTpCanDecoder();
        byte[] result1 = decoder.decodePacket(new byte[]{0x10, 0x0B, 0x59, 0x02, (byte) 0x89, (byte) 0xA1, 0x41, 0x00});
        assertArrayEquals(new byte[]{0x59, 0x02, (byte) 0x89, (byte) 0xA1, 0x41, 0x00}, result1);

        byte[] result2 = decoder.decodePacket(new byte[]{0x21, 0x08, (byte) 0xA1, 0x46, 0x00, 0x08, 0x00, 0x00});
        assertArrayEquals(new byte[]{0x08, (byte) 0xA1, 0x46, 0x00, 0x08}, result2);
    }

    @Test
    public void decode1031ByteResponseAcrossSixAndSevenByteFrames() {
        IsoTpCanDecoder decoder = new TestIsoTpCanDecoder();
        byte[] expected = new byte[1031];
        for (int i = 0; i < expected.length; i++) {
            expected[i] = (byte) i;
        }

        ByteArrayOutputStream decoded = new ByteArrayOutputStream();
        decoded.writeBytes(decoder.decodePacket(new byte[]{0x14, 0x07,
            expected[0], expected[1], expected[2], expected[3], expected[4], expected[5]}));
        int offset = 6;
        int sequence = 1;
        while (offset < expected.length) {
            int length = Math.min(7, expected.length - offset);
            byte[] frame = new byte[length + 1];
            frame[0] = (byte) (0x20 | (sequence & 0x0f));
            System.arraycopy(expected, offset, frame, 1, length);
            decoded.writeBytes(decoder.decodePacket(frame));
            offset += length;
            sequence++;
        }

        // #10138: verify a 1031-byte response split into 6/7-byte chunks.
        assertArrayEquals(expected, decoded.toByteArray());
    }

    @Test
    public void decodeSingleFrameExt() {
        IsoTpCanDecoder decoder = new TestIsoTpCanDecoder(1);
        byte[] result1 = decoder.decodePacket(new byte[]{0x18, 0x03, 0x22, (byte) 0xF1, (byte) 0x90, 0x00, 0, 0});
        assertArrayEquals(new byte[]{0x22, (byte) 0xF1, (byte) 0x90}, result1);
    }

    @Test
    public void decodeMultiFrameExt() {
        IsoTpCanDecoder decoder = new TestIsoTpCanDecoder(1);
        byte[] result1 = decoder.decodePacket(new byte[]{(byte) 0xF1, 0x10, 0x14, 0x62, (byte) 0xF1, (byte) 0x90, 0x57, 0x42});
        assertArrayEquals(new byte[]{0x62, (byte) 0xF1, (byte) 0x90, 0x57, 0x42}, result1);

        byte[] result2 = decoder.decodePacket(new byte[]{(byte) 0xF1, 0x21, 0x41, 0x33, 0x43, 0x31, 0x43, 0x35});
        assertArrayEquals(new byte[]{0x41, 0x33, 0x43, 0x31, 0x43, 0x35}, result2);
    }
}
