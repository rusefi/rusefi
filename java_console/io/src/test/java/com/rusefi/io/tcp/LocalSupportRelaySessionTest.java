package com.rusefi.io.tcp;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class LocalSupportRelaySessionTest {
    private static String credential(char value) {
        char[] chars = new char[43];
        Arrays.fill(chars, value);
        return new String(chars);
    }

    @Test
    void createsIndependentGuestCredentialsWithoutPuttingThemInUrls() throws Exception {
        HttpServer backend = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> requestBody = new AtomicReference<>();
        backend.createContext("/sessions", exchange -> {
            requestBody.set(new BufferedReader(new InputStreamReader(
                exchange.getRequestBody(), StandardCharsets.UTF_8)).readLine());
            byte[] reply = ("{\"code\":\"123-456-789\",\"ownerSecret\":\""
                + credential('O') + "\",\"expiresAt\":\"" + Instant.now().plusSeconds(3600) + "\"}")
                .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(201, reply.length);
            exchange.getResponseBody().write(reply);
            exchange.close();
        });
        backend.start();
        try {
            URI origin = URI.create("http://localhost:" + backend.getAddress().getPort());
            LocalSupportRelaySession session = LocalSupportRelaySession.create(origin);
            assertEquals("123-456-789", session.getCode());
            assertEquals(credential('O'), session.getOwnerSecret());
            assertTrue(session.getPassword().matches("[ACDEFHJKMNPRTUVWXY0-9]{3}-[ACDEFHJKMNPRTUVWXY0-9]{3}"));
            assertTrue(requestBody.get().contains(session.getPassword()));
            assertFalse(session.getPassword().equals(session.getOwnerSecret()));
            URI owner = LocalSupportRelaySession.socketUri(origin, session.getCode(), "owner");
            assertEquals("ws", owner.getScheme());
            assertFalse(owner.toString().contains(session.getPassword()));
            assertFalse(owner.toString().contains(session.getOwnerSecret()));
        } finally {
            backend.stop(0);
        }
    }

    @Test
    void refusesPlainHttpToNonLocalHost() {
        assertThrows(java.io.IOException.class, () ->
            LocalSupportRelaySession.create(URI.create("http://example.com")));
        assertThrows(IllegalArgumentException.class, () ->
            LocalSupportRelaySession.socketUri(URI.create("http://example.com"),
                "123-456-789", "operator"));
    }
}
