package com.rusefi.mcp;

/** Standalone tool access to the server's existing connection; no second port is opened. */
@FunctionalInterface
public interface McpToolContext {
    /**
     * Connect lazily and capture one ECU connection. Keep the returned handle for
     * every chunk of a multi-request operation; it rejects disconnect/reconnect.
     * Tool discovery and offline tools need not call this method.
     */
    McpEcuConnection connect() throws Exception;
}
