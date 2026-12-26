package com.rusefi.binaryprotocol.test;

import com.rusefi.binaryprotocol.IncomingDataBuffer;
import com.rusefi.binaryprotocol.IoHelper;
import com.rusefi.config.generated.Integration;
import com.rusefi.io.IoStream;
import com.rusefi.io.can.CanAddress;
import com.rusefi.io.can.ClassicCanFrame;
import com.rusefi.io.can.RawCanPort;
import com.rusefi.io.serial.AbstractIoStream;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

class ObdCodeReaderSandboxTest {
    @Test
    void requestsMode03AndDecodesAnIsoTpReply() throws Exception {
        RawCanPort port = mock(RawCanPort.class);
        CanAddress response = new CanAddress(0x7E8, false);
        when(port.receive(anyInt()))
            .thenReturn(Optional.of(new ClassicCanFrame(response, new byte[]{2, 0x47, 0})))
            .thenReturn(Optional.of(new ClassicCanFrame(response, new byte[]{0x10, 8, 0x43, 3, 0x03, 0x35, 0x01, 0x23})))
            .thenReturn(Optional.of(new ClassicCanFrame(response, new byte[]{0x21, (byte) 0xC1, (byte) 0xAB, 0, 0, 0, 0, 0})));

        assertEquals(Arrays.asList("P0335", "P0123", "U01AB"), ObdCodeReaderSandbox.readObdCodes(port, 3));
        InOrder order = inOrder(port);
        order.verify(port).send(new ClassicCanFrame(new CanAddress(0x7DF, false), new byte[]{1, 3, 0, 0, 0, 0, 0, 0}));
        order.verify(port, times(2)).receive(anyInt());
        order.verify(port).send(new ClassicCanFrame(new CanAddress(0x7E0, false), new byte[]{0x30, 0, 0, 0, 0, 0, 0, 0}));
        order.verify(port).receive(anyInt());
    }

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
