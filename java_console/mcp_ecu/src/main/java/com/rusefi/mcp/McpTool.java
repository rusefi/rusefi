package com.rusefi.mcp;

import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.json.simple.parser.ParseException;

import java.util.Objects;

/** A tool definition and its handler. The handler returns a body, not an MCP envelope. */
public final class McpTool {
    @FunctionalInterface
    public interface Handler {
        /** Validate arguments and the connected board before any hardware operation. */
        JSONObject execute(McpToolContext context, JSONObject arguments) throws Exception;
    }

    private final String name;
    private final String definitionJson;
    private final Handler handler;

    /** Definition contains name, description and an object inputSchema; MCP annotations are optional. */
    public McpTool(JSONObject definition, Handler handler) {
        Object candidate = definition.get("name");
        if (!(candidate instanceof String) || !((String) candidate).matches("[A-Za-z0-9_.-]{1,128}")) {
            throw new IllegalArgumentException("Invalid MCP tool name: " + candidate);
        }
        if (!(definition.get("description") instanceof String)
                || ((String) definition.get("description")).trim().isEmpty()
                || !(definition.get("inputSchema") instanceof JSONObject)
                || !"object".equals(((JSONObject) definition.get("inputSchema")).get("type"))) {
            throw new IllegalArgumentException("MCP tool requires a description and object inputSchema: " + candidate);
        }
        name = (String) candidate;
        definitionJson = definition.toJSONString();
        this.handler = Objects.requireNonNull(handler, "handler");
    }

    public String getName() {
        return name;
    }

    /** Return a fresh definition so callers cannot change the registered catalog. */
    public JSONObject getDefinition() {
        try {
            return (JSONObject) new JSONParser().parse(definitionJson);
        } catch (ParseException e) {
            throw new IllegalStateException("Invalid stored MCP definition", e);
        }
    }

    JSONObject execute(McpToolContext context, JSONObject arguments) throws Exception {
        return Objects.requireNonNull(handler.execute(context, arguments), "MCP tool returned no result");
    }
}
