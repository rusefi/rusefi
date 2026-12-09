package com.rusefi.tune_manifest;

import com.rusefi.AvailableHardware;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertFalse;

public class TuneManifestHelperTest {
    @Test
    public void test() {
        assertEquals("docsimp123_-aonscomtunes", TuneManifestHelper.trimUrlToLocalName("https://docs.imp123_-aons.com/tunes/"));
    }

    @Test
    public void customParsingAndFiltering(@TempDir Path tempDir) throws Exception {
        Path manifest = tempDir.resolve("manifest.json");
        Files.write(manifest, ("["
            + "{\"MapID\":\"0001\",\"Notes\":\"one\",\"Url\":\"https://example.com/one.msq\",\"EngineSize\":\"1\",\"FileName\":\"One\",\"Variant\":\"skip\"},"
            + "{\"MapID\":\"0002\",\"Notes\":\"two\",\"Url\":\"https://example.com/two.msq\",\"EngineSize\":\"2\",\"FileName\":\"Two\",\"Variant\":\"keep\"}"
            + "]").getBytes(StandardCharsets.UTF_8));

        assertEquals(2, TuneManifestHelper.parseManifest(manifest.toString()).size());

        AvailableHardware hardware = new AvailableHardware(Collections.emptyList(), false, false, false);
        TuneManifestExtension extension = new TuneManifestExtension() {
            @Override
            public TuneModel parse(org.json.simple.JSONObject source, TuneModel standardModel) {
                return new ExtendedTuneModel(standardModel, (String) source.get("Variant"));
            }

            @Override
            public boolean includeTune(TuneModel tune, AvailableHardware receivedHardware) {
                assertSame(hardware, receivedHardware);
                return "keep".equals(((ExtendedTuneModel) tune).variant);
            }
        };
        List<TuneModel> tunes = TuneManifestHelper.parseManifest(manifest.toString(), extension, hardware);

        assertEquals(1, tunes.size());
        assertEquals("0002", tunes.get(0).getMapId());
    }

    @Test
    public void selectionSnapshotDownloadsAllParsedTunesBeforeFiltering() throws Exception {
        assertSelectionSnapshot(false);
    }

    @Test
    public void unavailablePayloadDoesNotDiscardSelectionSnapshot() throws Exception {
        assertSelectionSnapshot(true);
    }

    private void assertSelectionSnapshot(boolean failUnusedTune) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/" + UUID.randomUUID() + "/";
        String manifest = "["
            + "{\"MapID\":\"1\",\"Notes\":\"one\",\"Url\":\"" + baseUrl + "one.msq\",\"EngineSize\":\"1\",\"FileName\":\"One\",\"Variant\":\"skip\"},"
            + "{\"MapID\":\"2\",\"Notes\":\"two\",\"Url\":\"" + baseUrl + "two.msq\",\"EngineSize\":\"2\",\"FileName\":\"Two\",\"Variant\":\"keep\"}]";
        AtomicInteger requests = new AtomicInteger();
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            byte[] bytes = (exchange.getRequestURI().getPath().endsWith("manifest.json")
                ? manifest : "captured tune").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(failUnusedTune && exchange.getRequestURI().getPath().endsWith("one.msq")
                ? 503 : 200, bytes.length);
            try (java.io.OutputStream output = exchange.getResponseBody()) {
                output.write(bytes);
            } finally {
                exchange.close();
            }
        });
        TuneManifestExtension extension = new TuneManifestExtension() {
            @Override
            public TuneModel parse(org.json.simple.JSONObject source, TuneModel standardModel) {
                return new ExtendedTuneModel(standardModel, (String) source.get("Variant"));
            }

            @Override
            public boolean includeTune(TuneModel tune, AvailableHardware hardware) {
                throw new AssertionError("Snapshot must not filter before downloading");
            }
        };
        Path cache = java.nio.file.Paths.get(TuneManifestHelper.getLocalFolder(baseUrl));
        Path staleTune = cache.resolve(TuneManifestHelper.trimUrlToLocalName(baseUrl + "one.msq"));
        Files.write(staleTune, "old cached tune".getBytes(StandardCharsets.UTF_8));
        server.start();
        try {
            List<TuneModel> tunes = new ArrayList<>();
            TuneManifestHelper.downloadAllTunesForSelectionSnapshot(baseUrl, extension, () -> true, tunes::addAll);
            assertEquals(2, tunes.size());
            assertEquals("skip", ((ExtendedTuneModel) tunes.get(0)).variant);
            assertEquals("keep", ((ExtendedTuneModel) tunes.get(1)).variant);
            assertEquals(failUnusedTune, tunes.get(0).isError(),
                "a failing payload must not discard the other tunes in the snapshot");
            if (failUnusedTune) {
                assertEquals("old cached tune", new String(Files.readAllBytes(staleTune), StandardCharsets.UTF_8),
                    "the error flag must remain set even when an older cached file exists");
            }
            assertFalse(tunes.get(1).isError());
            assertEquals(3, requests.get(), "one manifest and both payloads must be fetched");
        } finally {
            server.stop(0);
            Files.deleteIfExists(cache.resolve("manifest.json"));
            Files.deleteIfExists(cache.resolve(TuneManifestHelper.trimUrlToLocalName(baseUrl + "one.msq")));
            Files.deleteIfExists(cache.resolve(TuneManifestHelper.trimUrlToLocalName(baseUrl + "two.msq")));
            Files.deleteIfExists(cache);
        }
    }

    private static class ExtendedTuneModel extends TuneModel {
        private final String variant;

        private ExtendedTuneModel(TuneModel standardModel, String variant) {
            super(standardModel.getNotes(), standardModel.getUrl(), standardModel.getSize(),
                standardModel.getMapId(), standardModel.getFileName());
            this.variant = variant;
        }
    }
}
