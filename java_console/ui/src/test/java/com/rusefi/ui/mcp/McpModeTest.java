package com.rusefi.ui.mcp;

import com.rusefi.io.LinkManager;
import com.rusefi.mcp.EcuMcpServer;
import org.json.simple.JSONArray;
import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static com.rusefi.TestHelper.assertLatch;
import static org.junit.jupiter.api.Assertions.*;

/** [tag:mcp_mode] Tools > Switch to MCP mode. */
class McpModeTest {
    private static final String PORT = "COM7";

    /** Records what the mode asks of the Console. */
    private static final class FakeConsole implements McpMode.Environment {
        final List<String> calls = Collections.synchronizedList(new ArrayList<>());
        JComponent shown;
        boolean panelClosed;

        @Override
        public void disconnectEcu() {
            calls.add("disconnect");
        }

        @Override
        public void reconnectEcu(String port) {
            calls.add("reconnect " + port);
        }

        @Override
        public Runnable suspendScanning() {
            calls.add("suspend scanning");
            return () -> calls.add("resume scanning");
        }

        @Override
        public String clientConfig(String port) {
            return "config for " + port;
        }

        Runnable host(JComponent panel) {
            shown = panel;
            return () -> panelClosed = true;
        }
    }

    @Test
    void offeredForAnyConnectedEcu() {
        assertTrue(McpMode.isAvailable("COM7", true));
        assertTrue(McpMode.isAvailable(LinkManager.PCAN, true));
        assertFalse(McpMode.isAvailable("COM7", false), "not connected");
        assertFalse(McpMode.isAvailable(null, true));
    }

    @Test
    void releasesTheEcuShowsClientConfigAndReturnsToTuning() throws Exception {
        FakeConsole console = new FakeConsole();
        CountDownLatch finished = new CountDownLatch(1);
        AtomicReference<McpMode> mode = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> mode.set(McpMode.start(PORT, console::host, console, finished::countDown)));
        assertNotNull(mode.get());
        McpModePanel panel = mode.get().getPanel();
        assertSame(panel, console.shown, "the panel replaces the tabs");

        waitFor(() -> text(panel).contains(McpModePanel.READY_TEXT));
        assertEquals(Arrays.asList("disconnect", "suspend scanning"), console.calls,
            "the Console lets go of the port before the client is told to use it");
        assertEquals("config for " + PORT, panel.getConfigTextForUnitTest());
        assertTrue(text(panel).contains("ECU on " + PORT), text(panel).toString());
        assertFalse(console.panelClosed);

        SwingUtilities.invokeAndWait(() -> panel.getBackButtonForUnitTest().doClick());
        assertLatch("Back to tuning", finished);
        assertTrue(console.panelClosed);
        assertEquals(Arrays.asList("disconnect", "suspend scanning", "resume scanning", "reconnect " + PORT),
            console.calls);
    }

    @Test
    void nothingChangesWhenThePanelCannotBeShown() throws Exception {
        FakeConsole console = new FakeConsole();
        SwingUtilities.invokeAndWait(() ->
            assertNull(McpMode.start(PORT, panel -> null, console, () -> fail("never started"))));
        Thread.sleep(200);
        assertTrue(console.calls.isEmpty(), console.calls.toString());
    }

    @Test
    void clientConfigStartsTheServerFromTheConsoleJar() throws Exception {
        String java = "C:\\Program Files\\Java\\bin\\java.exe";
        String jar = "C:\\rusefi \"bundle\"\\console\\rusefi_console.jar";
        String json = McpClientConfig.json(McpClientConfig.command(java, jar, "C:\\rusefi\\console", PORT));
        JSONObject server = (JSONObject) ((JSONObject) ((JSONObject) new JSONParser().parse(json))
            .get("mcpServers")).get(McpClientConfig.SERVER_NAME);
        assertEquals(java, server.get("command"));
        assertEquals(Arrays.asList("-Djava.library.path=C:\\rusefi\\console", "-cp", jar,
            EcuMcpServer.class.getName(), "--port", PORT), new ArrayList<>((JSONArray) server.get("args")));
    }

    @Test
    void clientConfigWithoutPortOrNativeLibraries() {
        assertEquals(Arrays.asList("java", "-cp", "classes", EcuMcpServer.class.getName()),
            McpClientConfig.command("java", "classes", null, null));
    }

    @Test
    void clientConfigForThisConsoleNamesThePort() throws Exception {
        JSONObject server = (JSONObject) ((JSONObject) ((JSONObject) new JSONParser()
            .parse(McpClientConfig.forThisConsole(PORT))).get("mcpServers")).get(McpClientConfig.SERVER_NAME);
        JSONArray args = (JSONArray) server.get("args");
        assertEquals(PORT, args.get(args.size() - 1));
        assertTrue(args.contains(EcuMcpServer.class.getName()), args.toString());
    }

    private static void waitFor(BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        boolean[] met = {false};
        while (!met[0] && System.nanoTime() < deadline) {
            SwingUtilities.invokeAndWait(() -> met[0] = condition.getAsBoolean());
            if (!met[0]) {
                Thread.sleep(50);
            }
        }
        assertTrue(met[0], "condition not met in time");
    }

    private static List<String> text(Container container) {
        List<String> lines = new ArrayList<>();
        for (Component component : container.getComponents()) {
            if (component instanceof JLabel) {
                lines.add(((JLabel) component).getText());
            } else if (component instanceof Container) {
                lines.addAll(text((Container) component));
            }
        }
        return lines;
    }
}
