package com.rusefi.io.can;

import org.junit.jupiter.api.Test;
import tel.schich.javacan.CanFrame;
import tel.schich.javacan.RawCanChannel;

import java.io.IOException;
import java.util.concurrent.ExecutorService;

import static com.rusefi.config.generated.VariableRegistryValues.CAN_ECU_SERIAL_TX_ID;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SocketCANIoStreamTest {
    @Test
    void segmentedRequestStopsAtFirstFrameWithoutFlowControl() throws IOException {
        RawCanChannel socket = mock(RawCanChannel.class);
        SocketCANIoStream stream = new SocketCANIoStream(socket, mock(ExecutorService.class));
        try {
            assertThrows(IOException.class, () -> stream.write(new byte[11]));
            verify(socket, times(1)).write(any(CanFrame.class));
        } finally {
            stream.close();
        }
    }

    @Test
    void clearToSendArrivingDuringFirstFrameWriteReleasesSender() throws IOException {
        RawCanChannel socket = mock(RawCanChannel.class);
        SocketCANIoStream stream = new SocketCANIoStream(socket, mock(ExecutorService.class));
        try {
            when(socket.read()).thenReturn(CanFrame.create(CAN_ECU_SERIAL_TX_ID,
                CanFrame.FD_NO_FLAGS, new byte[]{0x30, 0, 0}));
            when(socket.write(any(CanFrame.class))).thenAnswer(call -> {
                stream.readOnePacket(bytes -> { throw new AssertionError("CTS reached the input buffer"); });
                return socket;
            }).thenReturn(socket);
            stream.write(new byte[11]);
            verify(socket, times(2)).write(any(CanFrame.class));
        } finally {
            stream.close();
        }
    }
}
