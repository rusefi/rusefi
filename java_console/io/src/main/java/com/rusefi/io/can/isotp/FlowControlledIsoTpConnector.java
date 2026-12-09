package com.rusefi.io.can.isotp;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.rusefi.core.net.PropertiesHolder;

/** ISO-TP sender for streams with a separate CAN reader thread. */
public abstract class FlowControlledIsoTpConnector extends IsoTpConnector {
    private static final String FLOW_CONTROL_TIMEOUT_PROPERTY = "isotp_flow_control_timeout_ms";
    private static final int DEFAULT_FLOW_CONTROL_TIMEOUT_MS = 200;
    private final Object writeLock = new Object();
    private volatile CompletableFuture<Void> pending;
    private boolean closed;

    protected FlowControlledIsoTpConnector(int canId) {
        super(canId);
    }

    public void write(byte[] bytes) throws IOException {
        synchronized (writeLock) {
            synchronized (this) {
                if (closed) {
                    throw new IOException("CAN stream is closed");
                }
                // The reader can receive CTS before the first frame's send call returns.
                pending = bytes.length > 7 ? new CompletableFuture<>() : null;
            }
            try {
                sendStrategy(bytes, this);
            } catch (UncheckedIOException e) {
                close();
                throw e.getCause();
            } catch (RuntimeException e) {
                close();
                throw e;
            } finally {
                pending = null;
            }
        }
    }

    @Override
    public void receiveData() {
        try {
            pending.get(configuredFlowControlTimeoutMs(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new UncheckedIOException(new IOException("ISO-TP Flow Control timeout", e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UncheckedIOException(new IOException("ISO-TP Flow Control wait interrupted", e));
        } catch (ExecutionException e) {
            throw new UncheckedIOException((IOException) e.getCause());
        }
    }

    static int configuredFlowControlTimeoutMs() {
        String value = PropertiesHolder.getOverridableProperty(FLOW_CONTROL_TIMEOUT_PROPERTY,
                Integer.toString(DEFAULT_FLOW_CONTROL_TIMEOUT_MS)).trim();
        try {
            int milliseconds = Integer.parseInt(value);
            if (milliseconds >= 1 && milliseconds <= 60_000) {
                return milliseconds;
            }
        } catch (NumberFormatException ignored) {
            // Report the property name and invalid value below.
        }
        throw new IllegalArgumentException(FLOW_CONTROL_TIMEOUT_PROPERTY
                + " must be an integer from 1 through 60000: " + value);
    }

    /** Consumes control frames, including late replies when no write is pending. */
    public boolean acceptFlowControl(byte[] payload) {
        if (payload.length == 0 || (payload[0] & 0xf0) != 0x30) {
            return false;
        }
        CompletableFuture<Void> reply = pending;
        if (reply == null) {
            return true;
        }
        if (payload.length < 3) {
            reply.completeExceptionally(new IOException("Malformed ISO-TP Flow Control"));
        } else if (payload[0] == 0x30) {
            // The shared segmenter supports unlimited blocks and zero negotiated STmin.
            if (payload[1] != 0) {
                reply.completeExceptionally(new IOException("Unsupported ISO-TP block size: " + (payload[1] & 0xff)));
            } else if (payload[2] != 0) {
                reply.completeExceptionally(new IOException("Unsupported ISO-TP STmin: " + (payload[2] & 0xff)));
            } else {
                reply.complete(null);
            }
        } else if (payload[0] == 0x32) {
            reply.completeExceptionally(new IOException("ECU aborted ISO-TP transfer"));
        } else if (payload[0] != 0x31) {
            reply.completeExceptionally(new IOException("Unknown ISO-TP Flow Control status: " + (payload[0] & 0xf)));
        }
        return true;
    }

    public synchronized void close() {
        closed = true;
        CompletableFuture<Void> reply = pending;
        if (reply != null) {
            reply.completeExceptionally(new IOException("CAN closed during Flow Control wait"));
        }
    }
}
