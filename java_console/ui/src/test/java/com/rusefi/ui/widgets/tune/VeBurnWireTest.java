package com.rusefi.ui.widgets.tune;

import com.opensr5.io.DataListener;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.IncomingDataBuffer;
import com.rusefi.binaryprotocol.IoHelper;
import com.rusefi.config.generated.Integration;
import com.rusefi.io.serial.AbstractIoStream;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises Burn refusals and retries at the protocol boundary, including a subsequent explicit Burn. */
class VeBurnWireTest {
    static final class Wire extends AbstractIoStream {
        final IncomingDataBuffer buffer = createDataBuffer();
        final ExecutorService replies = Executors.newSingleThreadExecutor();
        DataListener listener;
        int writes;
        int unchangedBytes;
        boolean rejectFirstWrite;
        boolean disconnectOnRejection;
        final java.util.concurrent.CountDownLatch awaitingAck = new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.CountDownLatch releaseAck = new java.util.concurrent.CountDownLatch(1);
        boolean delayWrite;
        volatile int refused;
        volatile int packets;
        volatile int accepted;
        byte[] ram;
        byte[] flash;

        @Override
        public void setInputListener(DataListener listener) {
            this.listener = listener;
        }

        @Override
        public IncomingDataBuffer getDataBuffer() {
            return buffer;
        }

        @Override
        public void write(byte[] bytes) throws IOException {
            super.write(bytes);
            if (bytes[2] == Integration.TS_SAVE_STATUS_V1) {
                // This simulated controller supports the classic Burn command only.
                byte[] unsupported = {(byte) Integration.TS_RESPONSE_UNRECOGNIZED_COMMAND};
                replies.execute(() -> listener.onDataArrived(IoHelper.makeCrc32Packet(unsupported)));
                return;
            }
            if (bytes[2] == Integration.TS_CHUNK_WRITE_COMMAND || bytes[2] == Integration.TS_READ_COMMAND) {
                java.nio.ByteBuffer packet = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                assertEquals(0, packet.getShort(3));
                int offset = packet.getShort(5);
                int count = packet.getShort(7);
                boolean write = bytes[2] == Integration.TS_CHUNK_WRITE_COMMAND;
                byte[] response = new byte[write ? 1 : count + 1];
                response[0] = (byte) Integration.TS_RESPONSE_OK;
                if (write) {
                    writes++;
                    if (rejectFirstWrite && writes == 1) {
                        response[0] = (byte) Integration.TS_RESPONSE_UNRECOGNIZED_COMMAND;
                        if (disconnectOnRejection) {
                            close();
                        }
                    } else {
                        for (int i = 0; i < count; i++) {
                            if (ram[offset + i] == bytes[9 + i]) {
                                unchangedBytes++;
                            }
                        }
                        System.arraycopy(bytes, 9, ram, offset, count);
                    }
                } else {
                    System.arraycopy(ram, offset, response, 1, count);
                }
                replies.execute(() -> {
                    if (write && delayWrite && response[0] == Integration.TS_RESPONSE_OK) {
                        awaitingAck.countDown();
                        try {
                            releaseAck.await(5, java.util.concurrent.TimeUnit.SECONDS);
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                    listener.onDataArrived(IoHelper.makeCrc32Packet(response));
                });
                return;
            }
            assertEquals(Integration.TS_BURN_COMMAND, bytes[2]);
            assertEquals(0, bytes[3]);
            assertEquals(0, bytes[4]);
            packets++;
            boolean take = packets > refused;
            if (take) {
                accepted++;
                if (ram != null) {
                    flash = ram.clone();
                }
            }
            byte code = (byte) (take ? Integration.TS_RESPONSE_BURN_OK : Integration.TS_RESPONSE_UNRECOGNIZED_COMMAND);
            replies.execute(() -> listener.onDataArrived(IoHelper.makeCrc32Packet(new byte[]{code})));
        }
    }

    @Test
    void refusalRetriesOnlyOnceAndANewExplicitBurnCanSucceed() throws Exception {
        UIContext context = new UIContext();
        Wire wire = new Wire();
        BinaryProtocol link = new BinaryProtocol(context.getLinkManager(), wire) {
            @Override
            public boolean isSinglePageController() {
                return false;
            }
        };
        try {
            context.getLinkManager().setBinaryProtocolForTests(link);
            context.getLinkManager().submit(() -> {
                wire.refused = 3;
                assertThrows(IllegalStateException.class, () -> TuningToolbarWidget.sendBurn(link, true, () -> 0));
                assertEquals(2, wire.packets);
                assertEquals(0, wire.accepted);
                assertFalse(link.isClosed());
                TuningToolbarWidget.sendBurn(link, true, () -> 0);
                assertEquals(4, wire.packets);
                assertEquals(1, wire.accepted);
                wire.refused = 6;
                assertThrows(IllegalStateException.class, () -> TuningToolbarWidget.sendBurn(link, false, () -> 0));
                assertEquals(5, wire.packets);
                assertEquals(1, wire.accepted);
            }).get(10, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            wire.replies.shutdownNow();
            wire.close();
        }
    }
}
