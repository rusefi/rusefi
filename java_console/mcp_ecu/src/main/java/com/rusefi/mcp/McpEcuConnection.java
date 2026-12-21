package com.rusefi.mcp;

import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.io.LinkManager;

import java.io.IOException;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** A pinned ECU handle. Each exchange yields the communication queue between requests. */
public final class McpEcuConnection {
    private final LinkManager link;
    private final BinaryProtocol protocol;
    private final BooleanSupplier current;

    McpEcuConnection(LinkManager link, BinaryProtocol protocol, BooleanSupplier current) throws IOException {
        this.link = Objects.requireNonNull(link, "link");
        this.protocol = Objects.requireNonNull(protocol, "protocol");
        this.current = Objects.requireNonNull(current, "current");
        checkCurrent();
    }

    private void checkCurrent() throws IOException {
        if (!current.getAsBoolean() || link.getBinaryProtocol() != protocol || protocol.isClosed()) {
            throw new IOException("ECU connection changed; start a new tool operation");
        }
    }

    /** Cached HELLO identity for this connection. Check the board before sending board commands. */
    public String getSignature() throws IOException {
        checkCurrent();
        return protocol.signature;
    }

    /**
     * Send a TS command byte plus payload and return the CRC-checked response,
     * including its response code. Invoke from the tool handler, never from the
     * communication thread. No automatic retries or reconnects are performed here.
     */
    public byte[] exchange(byte[] request, int timeoutMs) throws Exception {
        if (request == null || request.length == 0 || request.length > 65535) {
            throw new IllegalArgumentException("TS request must contain 1..65535 bytes");
        }
        if (timeoutMs < 1 || timeoutMs > 120000) {
            throw new IllegalArgumentException("timeoutMs must be between 1 and 120000");
        }
        checkCurrent();
        byte[] packet = request.clone();
        FutureTask<byte[]> operation = new FutureTask<>(() -> {
            checkCurrent();
            byte[] response = protocol.executeCommand((char) (packet[0] & 0xff),
                    Arrays.copyOfRange(packet, 1, packet.length), "MCP board tool", timeoutMs);
            checkCurrent();
            return response;
        });
        link.submit(operation);
        try {
            // Bound queue wait as well as wire time. Cancellation never interrupts
            // a transaction already on the wire or retries an ambiguous write.
            return operation.get(timeoutMs + 5000L, TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception) {
                throw (Exception) cause;
            }
            throw new IOException("MCP board exchange failed", cause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw e;
        } finally {
            operation.cancel(false);
        }
    }
}
