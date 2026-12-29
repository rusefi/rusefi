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

class VeBurnWireTest {
    private static final class Wire extends AbstractIoStream {
        final IncomingDataBuffer buffer = createDataBuffer();
        final ExecutorService replies = Executors.newSingleThreadExecutor();
        DataListener listener;
        volatile int refused;
        volatile int packets;
        volatile int accepted;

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
            assertEquals(Integration.TS_BURN_COMMAND, bytes[2]);
            assertEquals(0, bytes[3]);
            assertEquals(0, bytes[4]);
            packets++;
            boolean take = packets > refused;
            if (take) {
                accepted++;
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
