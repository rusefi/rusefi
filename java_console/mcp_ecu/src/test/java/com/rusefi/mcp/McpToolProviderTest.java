package com.rusefi.mcp;

import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.io.LinkManager;
import org.json.simple.JSONArray;
import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.StringReader;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SuppressWarnings("unchecked")
class McpToolProviderTest {
    @TempDir Path directory;

    public static class BoardProvider implements McpToolProvider {
        @Override public Collection<McpTool> getTools() {
            return Arrays.asList(new McpTool(definition("board_echo"), (context, args) -> args),
                    new McpTool(definition("board_fail"), (context, args) -> {
                        throw new IOException("board operation failed");
                    }));
        }
    }

    static JSONObject definition(String name) {
        JSONObject schema = new JSONObject();
        schema.put("type", "object");
        schema.put("properties", new JSONObject());
        JSONObject definition = new JSONObject();
        definition.put("name", name);
        definition.put("description", "Board test tool");
        definition.put("inputSchema", schema);
        definition.put("annotations", Collections.singletonMap("readOnlyHint", true));
        return definition;
    }

    @Test
    void serviceProviderListsAndDispatchesThroughJsonRpcWithoutAnEcu() throws Exception {
        Path service = directory.resolve("META-INF/services/" + McpToolProvider.class.getName());
        Files.createDirectories(service.getParent());
        Files.write(service, Collections.singletonList(BoardProvider.class.getName()), StandardCharsets.UTF_8);
        String input = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}\n"
                + "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{\"name\":\"board_echo\",\"arguments\":{\"value\":17}}}\n"
                + "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"board_fail\"}}\n"
                + "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\",\"params\":{\"name\":\"read_messages\"}}\n"
                + "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\",\"params\":{\"name\":\"board_unknown\"}}\n";
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (URLClassLoader loader = new URLClassLoader(new URL[]{directory.toUri().toURL()}, getClass().getClassLoader())) {
            ClassLoader previous = Thread.currentThread().getContextClassLoader();
            Thread.currentThread().setContextClassLoader(loader);
            try {
                EcuMcpServer server = new EcuMcpServer(null, new BufferedReader(new StringReader(input)),
                        new PrintStream(output, true, "UTF-8"));
                server.runForTests();
                // The same provider is on the classpath, but the borrowed Console
                // server must not construct it or add its tools to the catalog.
                LinkManager link = mock(LinkManager.class);
                EcuMcpServer embedded = new EcuMcpServer(link, mock(BinaryProtocol.class));
                try {
                    JSONArray embeddedTools = (JSONArray) embedded.toolsList().get("tools");
                    assertFalse(embeddedTools.stream().anyMatch(value ->
                            "board_echo".equals(((JSONObject) value).get("name"))));
                } finally {
                    embedded.shutdown();
                }
                verify(link, never()).close();
            } finally {
                Thread.currentThread().setContextClassLoader(previous);
            }
        }
        String[] responses = output.toString("UTF-8").trim().split("\n");
        assertEquals(5, responses.length);
        JSONArray catalog = (JSONArray) result(responses[0]).get("tools");
        assertTrue(catalog.stream().anyMatch(value -> "board_echo".equals(((JSONObject) value).get("name"))));
        assertTrue(catalog.stream().anyMatch(value -> "ecu_info".equals(((JSONObject) value).get("name"))));
        JSONObject echo = result(responses[1]);
        assertEquals(false, echo.get("isError"));
        assertEquals(17L, ((JSONObject) echo.get("structuredContent")).get("value"));
        JSONObject part = (JSONObject) ((JSONArray) echo.get("content")).get(0);
        assertEquals(echo.get("structuredContent"), new JSONParser().parse((String) part.get("text")));
        assertEquals(true, result(responses[2]).get("isError"));
        assertTrue(result(responses[2]).toJSONString().contains("board operation failed"));
        assertEquals(false, result(responses[3]).get("isError"));
        assertEquals(true, result(responses[4]).get("isError"));
    }

    @Test
    void rejectsBuiltInAndProviderNameCollisionsBeforeDispatch() {
        McpToolProvider override = () -> Collections.singletonList(new McpTool(definition("ecu_info"), (c, a) -> a));
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> server(Collections.singletonList(override))).getMessage().contains("ecu_info"));
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> server(Arrays.asList(new BoardProvider(), new BoardProvider())))
                .getMessage().contains("board_echo"));
    }

    @Test
    void definitionsAreSnapshotsAndPreserveAnnotations() {
        JSONObject definition = definition("board_echo");
        McpTool tool = new McpTool(definition, (c, a) -> a);
        ((JSONObject) definition.get("inputSchema")).put("type", "string");
        definition.put("name", "ecu_info");
        EcuMcpServer server = server(Collections.singletonList(() -> Collections.singletonList(tool)));
        JSONArray first = (JSONArray) server.toolsList().get("tools");
        JSONObject registered = (JSONObject) first.get(first.size() - 1);
        assertEquals("board_echo", registered.get("name"));
        assertEquals("object", ((JSONObject) registered.get("inputSchema")).get("type"));
        assertEquals(true, ((JSONObject) registered.get("annotations")).get("readOnlyHint"));
        registered.put("name", "changed");
        JSONArray second = (JSONArray) server.toolsList().get("tools");
        assertEquals("board_echo", ((JSONObject) second.get(second.size() - 1)).get("name"));
    }

    @Test
    void rejectsMalformedToolDefinitions() {
        for (String name : new String[]{"", "spaces in name", "bad/name"}) {
            assertThrows(IllegalArgumentException.class, () -> new McpTool(definition(name), (c, a) -> a));
        }
        JSONObject missingSchema = definition("board_tool");
        missingSchema.remove("inputSchema");
        assertThrows(IllegalArgumentException.class, () -> new McpTool(missingSchema, (c, a) -> a));
    }

    private static EcuMcpServer server(Iterable<McpToolProvider> providers) {
        return new EcuMcpServer(null, new BufferedReader(new StringReader("")), System.out, providers);
    }

    private static JSONObject result(String line) throws Exception {
        return (JSONObject) ((JSONObject) new JSONParser().parse(line)).get("result");
    }
}
