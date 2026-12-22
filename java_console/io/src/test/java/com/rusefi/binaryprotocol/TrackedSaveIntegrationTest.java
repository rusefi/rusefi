package com.rusefi.binaryprotocol;

import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.rusefi.config.generated.Integration;
import com.rusefi.io.IoStream;
import com.rusefi.io.LinkManager;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TrackedSaveIntegrationTest {
    private static final int LUA = 0x0400;

    @Test void saves38KiBLuaWithEitherControllerByteOrder() {
        for (ByteOrder order : new ByteOrder[]{ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN}) {
            try (Fixture fixture = new Fixture(order)) {
                byte[] script = new byte[38 * 1024];
                for (int i = 0; i < script.length; i++) script[i] = (byte) ('a' + i % 26);
                fixture.protocol.writeInBlocks(script, 0, 0, script.length, LUA);
                assertArrayEquals(script, fixture.ram);
                assertTrue(fixture.protocol.burnPage(LUA));
                assertEquals(1, fixture.begins.get());
                assertEquals(0, fixture.legacyBurns.get());
            }
        }
    }

    @Test void changedLuaRamIsRejectedBeforeStartingTheSave() {
        try (Fixture fixture = new Fixture(ByteOrder.BIG_ENDIAN)) {
            fixture.protocol.writeInBlocks(new byte[fixture.ram.length], 0, 0, fixture.ram.length, LUA);
            fixture.ram[17] = 1;
            assertThrows(IllegalStateException.class, () -> fixture.protocol.burnPage(LUA));
            assertEquals(0, fixture.begins.get());
            assertEquals(0, fixture.legacyBurns.get());
        }
    }

    private static class Fixture implements AutoCloseable {
        final LinkManager link = new LinkManager();
        final byte[] ram = new byte[38 * 1024];
        final AtomicInteger begins = new AtomicInteger(), legacyBurns = new AtomicInteger();
        final BinaryProtocol protocol;

        Fixture(ByteOrder order) {
            IniFileModel ini = mock(IniFileModel.class);
            IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
            when(ini.getMetaInfo()).thenReturn(meta);
            when(meta.getByteOrder()).thenReturn(order);
            when(meta.getnPages()).thenReturn(2);
            when(meta.getPageIdentifier(1)).thenReturn(LUA);
            when(meta.getPageSize(0)).thenReturn(8);
            when(meta.getPageSize(1)).thenReturn(ram.length);
            protocol = spy(new BinaryProtocol(link, mock(IoStream.class)));
            protocol.setIniFileForUnitTest(ini);
            doReturn(1024).when(protocol).getBlockingFactor();
            doReturn(false).when(protocol).isSinglePageController();
            doAnswer(call -> ram.clone()).when(protocol).readFromPage(LUA, 0, ram.length);
            doAnswer(call -> {
                char command = call.getArgument(0);
                byte[] payload = call.getArgument(1);
                if (command == Integration.TS_CHUNK_WRITE_COMMAND) {
                    ByteBuffer header = ByteBuffer.wrap(payload).order(order);
                    assertEquals(LUA, Short.toUnsignedInt(header.getShort()));
                    int offset = Short.toUnsignedInt(header.getShort());
                    int size = Short.toUnsignedInt(header.getShort());
                    System.arraycopy(payload, 6, ram, offset, size);
                    return new byte[]{0};
                }
                if (command == TrackedSaveClient.STATUS) {
                    return TrackedSaveClientTest.reply(123, 0, 0, 0, 0, 0, 0, false);
                }
                if (command == TrackedSaveClient.BEGIN) {
                    begins.incrementAndGet();
                    ByteBuffer begin = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN);
                    assertEquals(LUA, begin.getInt(20));
                    assertEquals(TrackedSaveClient.crc(ram), begin.getInt(24));
                    return TrackedSaveClientTest.reply(123, begin.getLong(8), 1, LUA,
                        TrackedSaveClient.crc(ram), TrackedSaveClient.SAVED, 0, false);
                }
                if (command == Integration.TS_BURN_COMMAND) legacyBurns.incrementAndGet();
                fail("Unexpected command " + command);
                return null;
            }).when(protocol).executeCommand(anyChar(), any(), anyString());
        }

        @Override public void close() { link.close(); }
    }
}
