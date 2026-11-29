package com.rusefi.io.can;

import org.junit.jupiter.api.Test;
import tel.schich.javacan.CanFrame;
import tel.schich.javacan.RawCanChannel;

import java.io.IOException;
import java.util.concurrent.ExecutorService;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SocketCANIoStreamTest {
    @Test
    void segmentedRequestContinuesWithoutFlowControl() throws IOException {
        RawCanChannel socket = mock(RawCanChannel.class);
        SocketCANIoStream stream = new SocketCANIoStream(socket, mock(ExecutorService.class));
        try {
            stream.write(new byte[11]);
            verify(socket, times(2)).write(any(CanFrame.class));
        } finally {
            stream.close();
        }
    }
}
