package com.rusefi.mcp;

import java.util.Collection;

/**
 * Optional standalone MCP tools, discovered through {@link java.util.ServiceLoader}.
 * Providers must have a public no-argument constructor. Construction and tool
 * discovery must not connect to or modify an ECU. Keep per-call state in the handler.
 */
public interface McpToolProvider {
    Collection<McpTool> getTools();
}
