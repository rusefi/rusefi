package com.rusefi.io.tcp;

import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.json.simple.parser.ParseException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.concurrent.TimeUnit;

/** Pairing credentials and deadline for one remote ECU support session. */
public final class LocalSupportRelaySession {
    public static final long MAX_SESSION_MILLIS = TimeUnit.HOURS.toMillis(5);
    private static final int MAX_RESPONSE_BYTES = 4096;
    // Keep every digit and omit letters that look like digits in a shared password.
    private static final char[] PASSWORD_CHARS = "ACDEFHJKMNPRTUVWXY0123456789".toCharArray();
    private final String code;
    private final String password;
    private final String ownerSecret;
    private final Instant expiresAt;

    private LocalSupportRelaySession(String code, String password, String ownerSecret, Instant expiresAt) {
        this.code = code;
        this.password = password;
        this.ownerSecret = ownerSecret;
        this.expiresAt = expiresAt;
    }

    public static LocalSupportRelaySession create(URI backend) throws IOException {
        String host = backend.getHost();
        if (!"https".equalsIgnoreCase(backend.getScheme())
            && !("http".equalsIgnoreCase(backend.getScheme()) && "localhost".equalsIgnoreCase(host))) {
            throw new IOException("Support session creation requires HTTPS");
        }
        if (host == null || backend.getRawUserInfo() != null || backend.getRawQuery() != null
            || backend.getRawFragment() != null || !backend.getPath().isEmpty()
            && !"/".equals(backend.getPath())) {
            throw new IOException("Support backend must be an HTTPS origin");
        }
        SecureRandom random = new SecureRandom();
        StringBuilder generated = new StringBuilder(7);
        for (int i = 0; i < 6; i++) {
            if (i == 3) {
                generated.append('-');
            }
            generated.append(PASSWORD_CHARS[random.nextInt(PASSWORD_CHARS.length)]);
        }
        String password = generated.toString();
        HttpURLConnection connection = (HttpURLConnection) backend.resolve("/sessions").toURL().openConnection();
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(5000);
        connection.setDoOutput(true);
        connection.setUseCaches(false);
        try {
            byte[] body = ("{\"password\":\"" + password + "\"}").getBytes(StandardCharsets.US_ASCII);
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body);
            }
            if (connection.getResponseCode() != 201) {
                throw new IOException("Support session creation failed (HTTP " + connection.getResponseCode() + ")");
            }
            try (InputStream input = connection.getInputStream()) {
                byte[] response = new byte[MAX_RESPONSE_BYTES + 1];
                int length = 0;
                int count;
                while (length < response.length &&
                    (count = input.read(response, length, response.length - length)) != -1) {
                    length += count;
                }
                if (length == response.length) {
                    throw new IOException("Support session response too large");
                }
                JSONObject data = (JSONObject) new JSONParser().parse(
                    new String(response, 0, length, StandardCharsets.UTF_8));
                String code = (String) data.get("code");
                String ownerSecret = (String) data.get("ownerSecret");
                Instant expiresAt = Instant.parse((String) data.get("expiresAt"));
                if (!code.matches("[0-9]{3}-[0-9]{3}-[0-9]{3}")
                    || !ownerSecret.matches("[A-Za-z0-9_-]{43}")
                    || !expiresAt.isAfter(Instant.now())) {
                    throw new IOException("Invalid support session response");
                }
                return new LocalSupportRelaySession(code, password, ownerSecret, expiresAt);
            } catch (RuntimeException | ParseException e) {
                throw new IOException("Invalid support session response", e);
            }
        } finally {
            connection.disconnect();
        }
    }

    public static URI socketUri(URI backend, String code, String role) {
        String host = backend.getHost();
        if (host == null || backend.getRawUserInfo() != null || backend.getRawQuery() != null
            || backend.getRawFragment() != null || backend.getPath() != null
            && !backend.getPath().isEmpty() && !"/".equals(backend.getPath())
            || !("https".equalsIgnoreCase(backend.getScheme())
                || "http".equalsIgnoreCase(backend.getScheme())
                && "localhost".equalsIgnoreCase(host))) {
            throw new IllegalArgumentException("Support backend must be an HTTPS origin");
        }
        if (!code.matches("[0-9]{3}-[0-9]{3}-[0-9]{3}") ||
            !("owner".equals(role) || "operator".equals(role))) {
            throw new IllegalArgumentException("Invalid support session endpoint");
        }
        String scheme = "https".equalsIgnoreCase(backend.getScheme()) ? "wss" : "ws";
        return URI.create(scheme + "://" + backend.getRawAuthority() + "/sessions/" + code + "/" + role);
    }

    public String getCode() {
        return code;
    }

    public String getPassword() {
        return password;
    }

    public String getOwnerSecret() {
        return ownerSecret;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public static String formatEndTime(Instant expiry) {
        return DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
            .withZone(ZoneId.systemDefault()).format(expiry);
    }
}
