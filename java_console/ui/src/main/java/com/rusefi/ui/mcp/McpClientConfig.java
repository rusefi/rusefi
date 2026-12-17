package com.rusefi.ui.mcp;

import com.rusefi.mcp.EcuMcpServer;

import java.io.File;
import java.net.URISyntaxException;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.List;

/**
 * [tag:mcp_mode] The MCP client entry which starts {@link EcuMcpServer} out of this Console's own jar.
 * The server speaks MCP over stdio, so it is the MCP client which starts it; {@code Launcher} is
 * bypassed since it prints to stdout.
 */
public final class McpClientConfig {
    static final String SERVER_NAME = "rusefi";

    private McpClientConfig() {
    }

    /** For the Console which is running right now. */
    public static String forThisConsole(String port) {
        File javaHome = new File(System.getProperty("java.home"), "bin");
        File javaExe = new File(javaHome, "java.exe");
        String java = (javaExe.exists() ? javaExe : new File(javaHome, "java")).getAbsolutePath();
        File jar = consoleJar();
        if (jar == null) {
            // classes folders of a development run
            return json(command(java, System.getProperty("java.class.path"), null, port));
        }
        // PCAN native libraries ship next to the jar
        return json(command(java, jar.getAbsolutePath(), jar.getAbsoluteFile().getParent(), port));
    }

    private static File consoleJar() {
        CodeSource source = EcuMcpServer.class.getProtectionDomain().getCodeSource();
        if (source == null) {
            return null;
        }
        try {
            File file = new File(source.getLocation().toURI());
            return file.isFile() ? file : null;
        } catch (URISyntaxException | IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * @param libraryPath null for none
     * @param port null to let the server find the ECU
     */
    static List<String> command(String java, String classpath, String libraryPath, String port) {
        List<String> command = new ArrayList<>();
        command.add(java);
        if (libraryPath != null) {
            command.add("-Djava.library.path=" + libraryPath);
        }
        command.add("-cp");
        command.add(classpath);
        command.add(EcuMcpServer.class.getName());
        if (port != null) {
            command.add("--port");
            command.add(port);
        }
        return command;
    }

    /** The {@code mcpServers} form which Claude Desktop, Claude Code, Cursor and others read. */
    static String json(List<String> command) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n  \"mcpServers\": {\n    \"").append(SERVER_NAME).append("\": {\n");
        sb.append("      \"command\": ").append(quote(command.get(0))).append(",\n");
        sb.append("      \"args\": [");
        for (int i = 1; i < command.size(); i++) {
            sb.append(i == 1 ? "\n        " : ",\n        ").append(quote(command.get(i)));
        }
        sb.append("\n      ]\n    }\n  }\n}\n");
        return sb.toString();
    }

    private static String quote(String value) {
        return '"' + value.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    }
}
