package com.rusefi.tools;

import com.rusefi.io.tcp.LocalSupportRelaySession;
import com.rusefi.io.tcp.LocalSupportRelayOwner;
import com.rusefi.io.tcp.LocalSupportRelayTunnel;
import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.json.simple.parser.ParseException;

import java.io.Console;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.concurrent.TimeUnit;

/** Terminal entry points for connecting to the ECU support relay. */
public final class LocalSupportRelayConsole {
    private LocalSupportRelayConsole() {
    }

    public static void owner(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException("Usage: support_owner <backend HTTPS origin> <local support port>");
        }
        Console console = requireConsole();
        URI backend = URI.create(args[1]);
        int port = Integer.parseInt(args[2]);
        LocalSupportRelaySession session = LocalSupportRelaySession.create(backend);
        try (LocalSupportRelayOwner tunnel = new LocalSupportRelayOwner(
                LocalSupportRelaySession.socketUri(backend, session.getCode(), "owner"),
                session.getOwnerSecret(), port, System.out::println)) {
            console.printf("Session code: %s%nPassword: %s%nExpires: %s%n",
                session.getCode(), session.getPassword(), session.getExpiresAt());
            console.readLine("Press Enter to revoke support: ");
            if (!tunnel.revokeAndAwait(5, TimeUnit.SECONDS)) {
                throw new java.io.IOException("Support relay did not confirm revocation");
            }
        }
    }

    public static void operator(String[] args) throws Exception {
        if (args.length != 4) {
            throw new IllegalArgumentException("Usage: support_operator <backend HTTPS origin> <code> <local TCP port>");
        }
        Console console = requireConsole();
        URI backend = URI.create(args[1]);
        char[] password = console.readPassword("Session password: ");
        if (password == null || password.length == 0) {
            throw new IllegalArgumentException("Session password is required");
        }
        try (ServerSocket listener = LocalSupportRelayTunnel.listenForOperator(Integer.parseInt(args[3]))) {
            console.printf("Remote ECU support: connect the second Console to 127.0.0.1:%d%n", listener.getLocalPort());
            try (Socket localConsole = listener.accept();
                 LocalSupportRelayTunnel tunnel = LocalSupportRelayTunnel.connectOperator(
                     LocalSupportRelaySession.socketUri(backend, args[2], "operator"),
                      new String(password), localConsole, message -> showOperatorStatus(console, message))) {
                java.util.Arrays.fill(password, '\0');
                console.readLine("Press Enter to detach: ");
            }
        } finally {
            java.util.Arrays.fill(password, '\0');
        }
    }

    private static void showOperatorStatus(Console console, String message) {
        if ("relay-connected".equals(message)) {
            console.printf("Connected to the support relay. Waiting for the ECU owner.%n");
        } else if ("relay-closed".equals(message) || "relay-error".equals(message)) {
            console.printf("Remote ECU support disconnected.%n");
        } else {
            try {
                Object parsed = new JSONParser().parse(message);
                if (!(parsed instanceof JSONObject)) {
                    return;
                }
                JSONObject status = (JSONObject) parsed;
                if ("lease".equals(status.get("type"))) {
                    if (Boolean.TRUE.equals(status.get("active")) && status.get("requestId") instanceof String
                            && status.get("expiresAt") instanceof String) {
                        Instant expiry = Instant.parse((String) status.get("expiresAt"));
                        console.printf("Tuning available until %s.%n", LocalSupportRelaySession.formatEndTime(expiry));
                    } else {
                        console.printf("Remote ECU access is read-only.%n");
                    }
                } else if ("status".equals(status.get("type")) && status.get("peerConnected") instanceof Boolean) {
                    console.printf(Boolean.TRUE.equals(status.get("peerConnected"))
                        ? "ECU owner connected.%n" : "ECU owner disconnected.%n");
                }
            } catch (ParseException | DateTimeParseException ignored) {
                // Other relay status messages are not operator notifications.
            }
        }
    }

    private static Console requireConsole() {
        Console console = System.console();
        if (console == null) {
            throw new IllegalStateException("Support pairing requires an interactive terminal");
        }
        return console;
    }
}
