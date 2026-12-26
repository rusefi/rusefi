package com.rusefi.binaryprotocol.test;

import com.rusefi.binaryprotocol.IncomingDataBuffer;
import com.rusefi.binaryprotocol.IoHelper;
import com.rusefi.config.generated.Integration;
import com.rusefi.io.IoStream;
import com.rusefi.io.serial.AbstractIoStream;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ObdCodeReaderSandboxTest {
    @Test
    void readsOnlyTheHistoryMatchingItsRequest() throws Exception {
        IoStream stream = mock(IoStream.class);
        IncomingDataBuffer input = new IncomingDataBuffer("obd history test", mock(AbstractIoStream.StreamStats.class));
        when(stream.getDataBuffer()).thenReturn(input);
        String[] request = new String[1];
        doAnswer(call -> {
            byte[] packet = call.getArgument(0);
            if (request[0] == null) {
                assertEquals((byte) Integration.TS_EXECUTE, packet[0]);
                String command = new String(packet, 1, packet.length - 1, StandardCharsets.US_ASCII);
                assertTrue(command.startsWith("dtc_read "));
                request[0] = command.substring("dtc_read ".length());
                input.addData(IoHelper.makeCrc32Packet(new byte[]{Integration.TS_RESPONSE_OK}));
                return null;
            }
            assertEquals((byte) Integration.TS_GET_TEXT, packet[0]);
            byte[] text = ("\0msg`dtc 0 0 0 .`msg`dtc " + request[0]
                + " 1 1 014f000000001770ffffffff.`").getBytes(StandardCharsets.US_ASCII);
            input.addData(IoHelper.makeCrc32Packet(text));
            return null;
        }).when(stream).sendPacket(any(byte[].class));

        List<String> output = new ArrayList<>();
        ObdCodeReaderSandbox.readHistory(stream, output::add);

        assertEquals(3, output.size());
        assertEquals("History ready: true, persistence pending: true", output.get(0));
        assertTrue(output.get(1).startsWith("P0335 "));
        assertTrue(output.get(1).endsWith("(first seen unknown)"));
        assertTrue(output.get(2).startsWith("6000 "));
        assertTrue(output.get(2).endsWith("(first seen 2106-02-07T06:28:15Z)"));
    }
}
